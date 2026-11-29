param(
    [ValidateSet('install', 'start', 'stop', 'refresh', 'restart', 'status', 'uninstall', 'help')]
    [string]$Action = 'start'
)

$ErrorActionPreference = 'Stop'
$serviceName = 'FocusTracker'
$wrapper = Join-Path $PSScriptRoot 'FocusService.exe'
$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$jar = Join-Path $root 'bin/focus.jar'
$configPath = Join-Path $PSScriptRoot 'FocusService.xml'
$postgresData = Join-Path $root 'productivity-app\postgres-data'
$artifact = Join-Path $root 'productivity-app/target/productivity-app-1.0.0-SNAPSHOT.jar'

function Get-FocusService {
    Get-Service -Name $serviceName -ErrorAction SilentlyContinue
}

function Invoke-Wrapper([string]$Command) {
    if (-not (Test-Path -LiteralPath $wrapper -PathType Leaf)) {
        throw "Missing $wrapper. Run focus.bat start to download WinSW."
    }

    & $wrapper $Command
    if ($LASTEXITCODE -ne 0) {
        throw "WinSW $Command failed with exit code $LASTEXITCODE."
    }
}

function Get-FocusJava([string]$ConfiguredExecutable) {
    $java = [Environment]::ExpandEnvironmentVariables($ConfiguredExecutable)
    if (-not (Test-Path -LiteralPath $java -PathType Leaf)) {
        $javaHome = $env:JAVA_HOME
        if (-not $javaHome) { $javaHome = [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Machine') }
        if ($javaHome) { $java = Join-Path $javaHome 'bin\java.exe' }
    }
    if (-not (Test-Path -LiteralPath $java -PathType Leaf)) {
        $java = (Get-Command java.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1).Source
    }
    if (-not $java) { throw 'Install Java 17 and set JAVA_HOME, or specify java.exe in FocusService.xml.' }
    (Resolve-Path -LiteralPath $java).ProviderPath
}

function Build-FocusJar {
    $maven = Get-Command mvn.cmd -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $maven) { throw 'Install Maven and add its bin directory to PATH, then run focus.bat start again.' }

    [xml]$config = Get-Content -LiteralPath $configPath -Raw
    $java = Get-FocusJava $config.service.executable
    $javaBin = Split-Path $java -Parent
    if (Test-Path -LiteralPath (Join-Path $javaBin 'javac.exe') -PathType Leaf) {
        $env:JAVA_HOME = Split-Path $javaBin -Parent
    }

    Write-Host 'Building the Windows Focus JAR.'
    Push-Location -LiteralPath $root
    try {
        & $maven.Source -B -Pwindows-x64 -DskipTests clean package
        if ($LASTEXITCODE -ne 0) { throw "Maven build failed with exit code $LASTEXITCODE." }
    } finally {
        Pop-Location
    }

    if (-not (Test-Path -LiteralPath $artifact -PathType Leaf)) {
        throw "Maven completed but the expected JAR was missing: $artifact"
    }
}

function Publish-FocusJar {
    $temporary = "$jar.$PID.tmp"
    try {
        [IO.File]::Copy($artifact, $temporary, $true)
        if ([IO.File]::Exists($jar)) {
            [IO.File]::Replace($temporary, $jar, [NullString]::Value)
        } else {
            [IO.File]::Move($temporary, $jar)
        }
    } finally {
        [IO.File]::Delete($temporary)
    }
}

function Install-FocusWrapper {
    $url = 'https://github.com/winsw/winsw/releases/download/v2.12.0/WinSW-x64.exe'
    $sha256 = '05b82d46ad331cc16bdc00de5c6332c1ef818df8ceefcd49c726553209b3a0da'
    $temporary = "$wrapper.$PID.tmp"

    Write-Host 'Downloading WinSW 2.12.0 from GitHub.'
    $protocols = [Net.ServicePointManager]::SecurityProtocol
    try {
        [Net.ServicePointManager]::SecurityProtocol = $protocols -bor [Net.SecurityProtocolType]::Tls12
        Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 120 -OutFile $temporary
        $hash = (Get-FileHash -LiteralPath $temporary -Algorithm SHA256).Hash
        if ($hash -ne $sha256) {
            throw 'The WinSW download failed SHA-256 verification. Retry from a trusted network.'
        }
        [IO.File]::Move($temporary, $wrapper)
    } finally {
        [Net.ServicePointManager]::SecurityProtocol = $protocols
        [IO.File]::Delete($temporary)
    }
}

function Stop-FocusPostgres {
    $pidFile = Join-Path $postgresData 'postmaster.pid'
    try {
        $lines = [IO.File]::ReadAllLines($pidFile)
    } catch [IO.FileNotFoundException], [IO.DirectoryNotFoundException] {
        return
    }
    $postgresPid = 0
    $startedAt = 0L
    if ($lines.Length -lt 3 -or -not [int]::TryParse($lines[0], [ref]$postgresPid) -or
        $postgresPid -le 0 -or -not [long]::TryParse($lines[2], [ref]$startedAt) -or
        [IO.Path]::GetFullPath($lines[1]) -ne $postgresData) {
        throw "Could not verify the PostgreSQL instance recorded in $pidFile."
    }

    $postgres = Get-Process -Id $postgresPid -ErrorAction SilentlyContinue
    if (-not $postgres -or $postgres.ProcessName -ne 'postgres') { return }
    $processStart = ([DateTimeOffset]$postgres.StartTime).ToUnixTimeSeconds()
    if ([Math]::Abs($processStart - $startedAt) -gt 5) { return }

    $pgCtl = Join-Path (Split-Path -Parent $postgres.Path) 'pg_ctl.exe'
    Write-Host 'Stopping the PostgreSQL instance for this Focus checkout.'
    & $pgCtl stop -D $postgresData -m fast -w -t 60
    if ($LASTEXITCODE -ne 0) { throw "Bundled PostgreSQL did not stop. See $pidFile." }
}

function Remove-FocusService([System.ServiceProcess.ServiceController]$Service) {
    Set-FocusServiceState $Service $false
    $Service.Dispose()
    Stop-FocusPostgres
    Invoke-Wrapper 'uninstall'

    $deadline = [DateTime]::UtcNow.AddSeconds(30)
    while ($registered = Get-FocusService) {
        $registered.Dispose()
        if ([DateTime]::UtcNow -ge $deadline) { throw 'Windows has not released the old FocusTracker registration.' }
        Start-Sleep -Milliseconds 250
    }
}

function Install-FocusService {
    if (Get-FocusService) { return }

    [xml]$config = Get-Content -LiteralPath $configPath -Raw
    $java = Get-FocusJava $config.service.executable
    $config.service.executable = (Resolve-Path -LiteralPath $java).ProviderPath
    $config.Save($configPath)

    foreach ($relativePath in 'logs', '..\..\productivity-app\storage', '..\..\productivity-app\postgres-data') {
        $directory = Join-Path $PSScriptRoot $relativePath
        [IO.Directory]::CreateDirectory($directory) | Out-Null
        & icacls.exe $directory /grant '*S-1-5-19:(OI)(CI)M' /T /Q | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Could not grant LocalService access to $directory." }
    }
    Invoke-Wrapper 'install'
}

function Set-FocusServiceState([System.ServiceProcess.ServiceController]$Service, [bool]$Running) {
    $wait = [TimeSpan]::FromSeconds(90)
    $Service.Refresh()
    if ($Service.Status -eq 'StartPending') { $Service.WaitForStatus('Running', $wait) }
    if ($Service.Status -eq 'StopPending') { $Service.WaitForStatus('Stopped', $wait) }

    if ($Running -and $Service.Status -ne 'Running') {
        Start-Service -InputObject $Service
        $Service.WaitForStatus('Running', $wait)
    } elseif (-not $Running -and $Service.Status -ne 'Stopped') {
        Stop-Service -InputObject $Service
        $Service.WaitForStatus('Stopped', $wait)
    }
}

try {
    if ($Action -eq 'help') {
        Write-Output 'Usage: focus.bat [install|start|stop|refresh|restart|status|uninstall]'
        exit 0
    }

    if ($Action -eq 'status') {
        $service = Get-FocusService
        if ($service) { Write-Output "${serviceName}: $($service.Status)" }
        else { Write-Output "${serviceName}: Not installed" }
        exit 0
    }

    if ($Action -in 'install', 'start') {
        $runtime = Join-Path ([Environment]::SystemDirectory) 'VCRUNTIME140.dll'
        if (-not (Test-Path -LiteralPath $runtime -PathType Leaf)) {
            throw 'Bundled PostgreSQL requires the Microsoft Visual C++ Redistributable (x64). Install it from https://aka.ms/vc14/vc_redist.x64.exe and retry.'
        }
    }

    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = [Security.Principal.WindowsPrincipal]::new($identity)
    if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        $powerShell = Join-Path $PSHOME 'powershell.exe'
        $arguments = '-NoLogo -NoProfile -ExecutionPolicy Bypass -File "{0}" -Action {1}' -f $PSCommandPath, $Action
        $process = Start-Process -FilePath $powerShell -ArgumentList $arguments -Verb RunAs -Wait -PassThru
        exit $process.ExitCode
    }

    $lock = [IO.File]::Open("$wrapper.bootstrap.lock", 'OpenOrCreate', 'ReadWrite', 'None')
    $service = Get-FocusService
    if ($Action -in 'install', 'start') {
        $publishJar = $Action -eq 'start' -or -not [IO.File]::Exists($jar)
        if ($publishJar) { Build-FocusJar }
        if (-not [IO.File]::Exists($wrapper)) { Install-FocusWrapper }
        if ($Action -eq 'start') {
            if ($service) {
                Remove-FocusService $service
            } else {
                Stop-FocusPostgres
            }
        }
        if ($publishJar) { Publish-FocusJar }
        Install-FocusService
        $service = Get-FocusService
    }
    if (-not $service) {
        if ($Action -in 'stop', 'uninstall') {
            Write-Output "${serviceName}: Not installed"
            exit 0
        }
        throw 'FocusTracker is not installed. Run focus.bat start first.'
    }

    switch ($Action) {
        { $_ -in 'start', 'install' } { Set-FocusServiceState $service $true }
        'stop' { Set-FocusServiceState $service $false }
        { $_ -in 'refresh', 'restart' } {
            Set-FocusServiceState $service $false
            Set-FocusServiceState $service $true
        }
        'uninstall' {
            Remove-FocusService $service
            Write-Output "${serviceName}: Uninstalled"
            exit 0
        }
    }

    $service.Refresh()
    Write-Output "${serviceName}: $($service.Status)"
} catch {
    [Console]::Error.WriteLine($_.Exception.Message)
    exit 1
} finally {
    if ($lock) { $lock.Dispose() }
}

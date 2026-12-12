$script:ServiceName = 'FocusTracker'
$script:WrapperPath = Join-Path $PSScriptRoot 'FocusService.exe'
$script:RepoRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$script:JarPath = Join-Path $script:RepoRoot 'bin\focus.jar'
$script:BackupJarPath = Join-Path $script:RepoRoot 'bin\focus.jar.bak'
$script:ConfigPath = Join-Path $PSScriptRoot 'FocusService.xml'
$script:PostgresDataDir = Join-Path $script:RepoRoot 'productivity-app\postgres-data'
$script:PostgresBackupDir = "$($script:PostgresDataDir).backups"
$script:StorageDir = Join-Path $script:RepoRoot 'productivity-app\storage'
$script:ArtifactPath = Join-Path $script:RepoRoot 'productivity-app\target\productivity-app-1.0.0-SNAPSHOT.jar'
$script:ErrorLogPath = Join-Path $PSScriptRoot 'logs\error.log'

function Write-FocusErrorLog([string]$Message) {
    try {
        [IO.Directory]::CreateDirectory((Split-Path -Parent $script:ErrorLogPath)) | Out-Null
        $entry = '[{0}] {1}{2}' -f [DateTimeOffset]::Now.ToString('o'), $Message, [Environment]::NewLine
        [IO.File]::AppendAllText($script:ErrorLogPath, $entry)
    } catch {
        [Console]::Error.WriteLine("Could not write $($script:ErrorLogPath): $($_.Exception.Message)")
    }
}

function Get-FocusService {
    Get-Service -Name $script:ServiceName -ErrorAction SilentlyContinue
}

function Test-IsAdministrator {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = [Security.Principal.WindowsPrincipal]::new($identity)
    $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

function Test-FocusRuntimeRequirements {
    $runtime = Join-Path ([Environment]::SystemDirectory) 'VCRUNTIME140.dll'
    if (-not (Test-Path -LiteralPath $runtime -PathType Leaf)) {
        throw 'Bundled PostgreSQL requires the Microsoft Visual C++ Redistributable (x64). Install it from https://aka.ms/vc14/vc_redist.x64.exe and retry.'
    }
}

function Invoke-FocusWrapper([string]$Command) {
    if (-not (Test-Path -LiteralPath $script:WrapperPath -PathType Leaf)) {
        throw "Missing $($script:WrapperPath). Run focus.bat start to download WinSW."
    }

    & $script:WrapperPath $Command
    if ($LASTEXITCODE -ne 0) {
        throw "WinSW $Command failed with exit code $LASTEXITCODE."
    }
}

function Get-FocusJava([string]$ConfiguredExecutable) {
    $java = ''
    if ($ConfiguredExecutable) {
        $java = [Environment]::ExpandEnvironmentVariables($ConfiguredExecutable)
    }
    if (-not $java -or -not (Test-Path -LiteralPath $java -PathType Leaf)) {
        $javaHome = $env:JAVA_HOME
        if (-not $javaHome) { $javaHome = [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Machine') }
        if ($javaHome) { $java = Join-Path $javaHome 'bin\java.exe' }
    }
    if (-not $java -or -not (Test-Path -LiteralPath $java -PathType Leaf)) {
        $cmd = Get-Command java.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($cmd) { $java = $cmd.Source }
    }
    if (-not $java -or -not (Test-Path -LiteralPath $java -PathType Leaf)) {
        throw 'Install Java 17 and set JAVA_HOME, or specify java.exe in FocusService.xml.'
    }
    (Resolve-Path -LiteralPath $java).ProviderPath
}

function Build-FocusJarFromDirectory([string]$BuildRoot, [string]$ExpectedArtifact) {
    $maven = Get-Command mvn.cmd -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $maven) { throw 'Install Maven and add its bin directory to PATH, then run focus.bat start again.' }

    if (Test-Path -LiteralPath $script:ConfigPath -PathType Leaf) {
        [xml]$config = Get-Content -LiteralPath $script:ConfigPath -Raw
        $java = Get-FocusJava $config.service.executable
    } else {
        $java = Get-FocusJava ''
    }
    $javaBin = Split-Path $java -Parent
    if (Test-Path -LiteralPath (Join-Path $javaBin 'javac.exe') -PathType Leaf) {
        $env:JAVA_HOME = Split-Path $javaBin -Parent
    }

    Write-Host 'Building the Windows Focus JAR.'
    Push-Location -LiteralPath $BuildRoot
    try {
        $buildOutput = [Collections.Generic.List[string]]::new()
        # Windows PowerShell wraps redirected native stderr in error records.
        $ErrorActionPreference = 'Continue'
        & $maven.Source -B -Pwindows-x64 -DskipTests clean package 2>&1 | ForEach-Object {
            $line = $_.ToString()
            $buildOutput.Add($line)
            Write-Host $line
        }
        $buildExitCode = $LASTEXITCODE
        $ErrorActionPreference = 'Stop'
        if ($buildExitCode -ne 0) {
            Write-FocusErrorLog ("Maven output from $BuildRoot" + [Environment]::NewLine + ($buildOutput -join [Environment]::NewLine))
            throw "Maven build failed with exit code $buildExitCode. See $($script:ErrorLogPath)."
        }
    } finally {
        Pop-Location
    }

    if (-not (Test-Path -LiteralPath $ExpectedArtifact -PathType Leaf)) {
        throw "Maven completed but the expected JAR was missing: $ExpectedArtifact"
    }
}

function Test-FocusJarArchive([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
        throw "JAR file not found: $Path"
    }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [IO.Compression.ZipFile]::OpenRead($Path)
    try {
        $manifest = $archive.GetEntry('META-INF/MANIFEST.MF')
        if (-not $manifest -or $archive.Entries.Count -eq 0) {
            throw "Invalid or corrupted JAR archive: $Path"
        }
    } finally {
        $archive.Dispose()
    }
}

function Remove-TempDirectory([string]$Path) {
    if (-not $Path -or -not (Test-Path -LiteralPath $Path)) { return }
    try {
        Get-ChildItem -LiteralPath $Path -Recurse -Force -ErrorAction SilentlyContinue | ForEach-Object {
            if ($_.Attributes -band [IO.FileAttributes]::ReadOnly) {
                $_.Attributes = $_.Attributes -band (-bnot [IO.FileAttributes]::ReadOnly)
            }
        }
        Remove-Item -LiteralPath $Path -Recurse -Force -ErrorAction SilentlyContinue
    } catch {
        # Best-effort temporary clone cleanup.
    }
}

function Copy-FocusDatabase([string]$Source, [string]$Destination) {
    if (-not [IO.File]::Exists((Join-Path $Source 'PG_VERSION'))) {
        throw "Could not verify a bundled PostgreSQL cluster at $Source."
    }
    $links = Get-ChildItem -LiteralPath $Source -Force -Attributes ReparsePoint
    $tablespaces = Get-ChildItem -LiteralPath (Join-Path $Source 'pg_tblspc') -Force
    if ($links -or $tablespaces) { throw "Cannot snapshot PostgreSQL with relocated files or tablespaces at $Source." }
    Copy-FocusDirectory $Source $Destination @('/XF', 'postmaster.pid')
}

function Copy-FocusDirectory([string]$Source, [string]$Destination, [string[]]$Exclusions) {
    [IO.Directory]::CreateDirectory($Destination) | Out-Null
    & robocopy.exe $Source $Destination /E /COPY:DAT /DCOPY:DAT /XJ /R:2 /W:1 @Exclusions | Out-Host
    if ($LASTEXITCODE -ge 8) { throw "Could not copy $Source (Robocopy exit code $LASTEXITCODE)." }
}

function Save-FocusSnapshot([string]$Destination, [switch]$IncludeStorage) {
    Test-FocusJarArchive $script:JarPath
    $id = '{0}-{1}' -f [DateTime]::UtcNow.ToString('yyyyMMddHHmmssfffffff'), [Guid]::NewGuid().ToString('N')
    $snapshot = Join-Path $Destination $id
    $staging = "$snapshot.partial"
    try {
        [IO.Directory]::CreateDirectory($staging) | Out-Null
        [IO.File]::Copy($script:JarPath, (Join-Path $staging 'focus.jar'))
        Write-Host 'Backing up the stopped PostgreSQL database.'
        Copy-FocusDatabase $script:PostgresDataDir (Join-Path $staging 'postgres-data')
        if ($IncludeStorage) {
            if ([IO.Directory]::Exists($script:StorageDir)) {
                Copy-FocusDirectory $script:StorageDir (Join-Path $staging 'storage') @('/XD', (Join-Path $script:StorageDir 'postgres-data'))
            }
            foreach ($name in 'FocusService.xml', 'focus-modules.properties') {
                $configuration = Join-Path $PSScriptRoot $name
                if ([IO.File]::Exists($configuration)) {
                    [IO.File]::Copy($configuration, (Join-Path $staging $name))
                }
            }
        }
        [IO.Directory]::Move($staging, $snapshot)
        return $snapshot
    } finally {
        Remove-TempDirectory $staging
    }
}

function Publish-FocusJar([string]$SourcePath = $script:ArtifactPath, [switch]$CreateBackup) {
    $jarDir = Split-Path $script:JarPath -Parent
    [IO.Directory]::CreateDirectory($jarDir) | Out-Null

    if ($CreateBackup -and [IO.File]::Exists($script:JarPath)) {
        Write-Host "Creating backup -> $($script:BackupJarPath)"
        [IO.File]::Copy($script:JarPath, $script:BackupJarPath, $true)
    }

    $temporary = "$($script:JarPath).$PID.tmp"
    try {
        [IO.File]::Copy($SourcePath, $temporary, $true)
        if ([IO.File]::Exists($script:JarPath)) {
            [IO.File]::Replace($temporary, $script:JarPath, [NullString]::Value)
        } else {
            [IO.File]::Move($temporary, $script:JarPath)
        }
    } finally {
        if ([IO.File]::Exists($temporary)) { [IO.File]::Delete($temporary) }
    }
}

function Install-FocusWrapper {
    $url = 'https://github.com/winsw/winsw/releases/download/v2.12.0/WinSW-x64.exe'
    $sha256 = '05b82d46ad331cc16bdc00de5c6332c1ef818df8ceefcd49c726553209b3a0da'
    $temporary = "$($script:WrapperPath).$PID.tmp"

    Write-Host 'Downloading WinSW 2.12.0 from GitHub.'
    $protocols = [Net.ServicePointManager]::SecurityProtocol
    try {
        [Net.ServicePointManager]::SecurityProtocol = $protocols -bor [Net.SecurityProtocolType]::Tls12
        Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 120 -OutFile $temporary
        $hash = (Get-FileHash -LiteralPath $temporary -Algorithm SHA256).Hash
        if ($hash -ne $sha256) {
            throw 'The WinSW download failed SHA-256 verification. Retry from a trusted network.'
        }
        [IO.File]::Move($temporary, $script:WrapperPath)
    } finally {
        [Net.ServicePointManager]::SecurityProtocol = $protocols
        if ([IO.File]::Exists($temporary)) { [IO.File]::Delete($temporary) }
    }
}

function Stop-FocusPostgres([string]$DataDirectory = $script:PostgresDataDir) {
    $pidFile = Join-Path $DataDirectory 'postmaster.pid'
    try {
        $lines = [IO.File]::ReadAllLines($pidFile)
    } catch [IO.FileNotFoundException], [IO.DirectoryNotFoundException] {
        return
    }
    $postgresPid = 0
    $startedAt = 0L
    if ($lines.Length -lt 3 -or -not [int]::TryParse($lines[0], [ref]$postgresPid) -or
        $postgresPid -le 0 -or -not [long]::TryParse($lines[2], [ref]$startedAt) -or
        [IO.Path]::GetFullPath($lines[1]) -ne [IO.Path]::GetFullPath($DataDirectory)) {
        throw "Could not verify the PostgreSQL instance recorded in $pidFile."
    }

    $postgres = Get-Process -Id $postgresPid -ErrorAction SilentlyContinue
    if (-not $postgres -or $postgres.ProcessName -ne 'postgres') { return }
    $processStart = ([DateTimeOffset]$postgres.StartTime).ToUnixTimeSeconds()
    if ([Math]::Abs($processStart - $startedAt) -gt 5) { return }

    $pgCtl = Join-Path (Split-Path -Parent $postgres.Path) 'pg_ctl.exe'
    Write-Host 'Stopping the PostgreSQL instance for this Focus checkout.'
    & $pgCtl stop -D $DataDirectory -m fast -w -t 60
    if ($LASTEXITCODE -ne 0) { throw "Bundled PostgreSQL did not stop. See $pidFile." }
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

function Assert-FocusServiceCheckout {
    $registration = Get-CimInstance -ClassName Win32_Service -Filter "Name='$($script:ServiceName)'"
    $actual = [Environment]::ExpandEnvironmentVariables($registration.PathName).Trim()
    $expected = [IO.Path]::GetFullPath($script:WrapperPath)
    if ($actual -ne $expected -and $actual -ne ('"{0}"' -f $expected)) {
        throw "FocusTracker points to another wrapper: $actual. Run this command from the installed Focus directory."
    }
}

function Remove-FocusService([System.ServiceProcess.ServiceController]$Service) {
    Assert-FocusServiceCheckout
    Set-FocusServiceState $Service $false
    $Service.Dispose()
    Stop-FocusPostgres
    Invoke-FocusWrapper 'uninstall'

    $deadline = [DateTime]::UtcNow.AddSeconds(30)
    while ($registered = Get-FocusService) {
        $registered.Dispose()
        if ([DateTime]::UtcNow -ge $deadline) { throw 'Windows has not released the old FocusTracker registration.' }
        Start-Sleep -Milliseconds 250
    }
}

function Remove-FocusInstallation([switch]$All) {
    Stop-FocusPostgres
    $legacyDatabase = Join-Path $script:StorageDir 'postgres-data'
    Stop-FocusPostgres $legacyDatabase

    $directories = @($script:PostgresDataDir, $script:PostgresBackupDir)
    if ($All) {
        $directories += $script:StorageDir
    } else {
        $directories += $legacyDatabase
        $directories += Join-Path $script:StorageDir 'security'
    }
    $directories += @(Get-ChildItem -LiteralPath (Split-Path -Parent $script:PostgresDataDir) -Directory -Filter 'postgres-data.restore-*' |
        Where-Object { $_.Name -match '^postgres-data\.restore-[0-9a-f]{32}$' } |
        ForEach-Object { $_.FullName })

    foreach ($directory in $directories) {
        if ([IO.Directory]::Exists($directory)) { [IO.Directory]::Delete($directory, $true) }
    }
    $modules = Join-Path $PSScriptRoot 'focus-modules.properties'
    foreach ($file in @($script:JarPath, $script:BackupJarPath, $script:WrapperPath, $modules)) {
        [IO.File]::Delete($file)
    }
}

function Install-FocusService {
    if (Get-FocusService) { return }
    if (-not (Test-Path -LiteralPath $script:ConfigPath -PathType Leaf)) {
        throw "Missing service configuration: $($script:ConfigPath)"
    }

    [xml]$config = Get-Content -LiteralPath $script:ConfigPath -Raw
    $java = Get-FocusJava $config.service.executable
    $config.service.executable = (Resolve-Path -LiteralPath $java).ProviderPath
    $config.Save($script:ConfigPath)

    foreach ($relativePath in 'logs', '..\..\productivity-app\storage', '..\..\productivity-app\postgres-data') {
        $directory = Join-Path $PSScriptRoot $relativePath
        [IO.Directory]::CreateDirectory($directory) | Out-Null
        & icacls.exe $directory /grant '*S-1-5-19:(OI)(CI)M' /T /Q | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Could not grant LocalService access to $directory." }
    }
    Invoke-FocusWrapper 'install'
}

function Get-FocusPort {
    if ($env:SERVER_PORT -and ($env:SERVER_PORT -as [int])) {
        return [int]$env:SERVER_PORT
    }
    if (Test-Path -LiteralPath $script:ConfigPath -PathType Leaf) {
        $raw = Get-Content -LiteralPath $script:ConfigPath -Raw
        if ($raw -match '--server\.port=(\d+)') {
            return [int]$Matches[1]
        }
    }
    return 8484
}

function Wait-FocusHealth([int]$Port = (Get-FocusPort), [int]$TimeoutSeconds = 60) {
    Write-Host "Verifying Focus health at http://127.0.0.1:$Port..."
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $deadline) {
        foreach ($path in '/actuator/health', '/dashboard', '/') {
            try {
                $response = Invoke-WebRequest -UseBasicParsing -Uri "http://127.0.0.1:$Port$path" -TimeoutSec 5
                if ($response.StatusCode -ge 200 -and $response.StatusCode -lt 400) {
                    return $true
                }
            } catch {
                # Service may still be starting PostgreSQL and Spring context.
            }
        }
        Start-Sleep -Seconds 2
    }
    return $false
}

param([ValidateSet('install','start','stop','restart','status','uninstall')][string]$Action='status')
$ErrorActionPreference='Stop'
$wrapper=Join-Path $PSScriptRoot 'FocusService.exe'
$xmlPath=Join-Path $PSScriptRoot 'FocusService.xml'
$root=Split-Path (Split-Path $PSScriptRoot -Parent) -Parent

if ($Action -eq 'status') {
    $svc = Get-Service FocusTracker -ErrorAction SilentlyContinue
    if ($svc) {
        $svc | Format-Table -AutoSize
        Write-Host ("Status: {0}" -f $svc.Status)
    } else {
        Write-Host "FocusTracker service is not installed. Run 'focus.bat install' to register it." -ForegroundColor Yellow
    }
    exit 0
}

$admin=([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if (!$admin) {
    $p=Start-Process powershell.exe -Verb RunAs -WindowStyle Hidden -ArgumentList ('-NoProfile -ExecutionPolicy Bypass -File "{0}" -Action {1}' -f $PSCommandPath,$Action) -PassThru -Wait
    exit $p.ExitCode
}
Start-Transcript -Path (Join-Path $PSScriptRoot 'service-management.log') -Append
try {
    if ($Action -eq 'install') {
        $jar = Join-Path (Split-Path $PSScriptRoot -Parent) 'focus.jar'
        if (!(Test-Path -LiteralPath $jar)) {
            throw "The application binary '$jar' was not found. Please build the project or place focus.jar in bin/."
        }

        # Resolve Java Executable if configured path is invalid or missing
        if (Test-Path -LiteralPath $xmlPath) {
            [xml]$xml = Get-Content -LiteralPath $xmlPath -Raw
            $currentExe = $xml.service.executable
            if (-not (Test-Path -LiteralPath $currentExe)) {
                $detectedJava = $null
                if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) {
                    $detectedJava = (Join-Path $env:JAVA_HOME 'bin\java.exe')
                } else {
                    $cmd = Get-Command java.exe -ErrorAction SilentlyContinue
                    if ($cmd) { $detectedJava = $cmd.Source }
                }
                if ($detectedJava) {
                    $xml.service.executable = $detectedJava
                    $xml.Save($xmlPath)
                    Write-Host "Updated Java executable in FocusService.xml to: $detectedJava"
                } else {
                    throw "Java executable not found at '$currentExe', and no java.exe was found in PATH or JAVA_HOME."
                }
            }
        }

        # Disable and stop legacy scheduled task if present
        $task=Get-ScheduledTask -TaskName 'Focus Productivity Tracker' -ErrorAction SilentlyContinue
        if ($task) { Disable-ScheduledTask -InputObject $task | Out-Null; Stop-ScheduledTask -InputObject $task }
        Start-Sleep -Seconds 2

        # Ensure directories exist and grant permissions to LocalService
        $logDir = Join-Path $PSScriptRoot 'logs'
        if (!(Test-Path -LiteralPath $logDir)) { New-Item -ItemType Directory -Force -Path $logDir | Out-Null }
        $data=Join-Path $root 'productivity-app\postgres-data'
        $storage=Join-Path $root 'productivity-app\storage'
        foreach ($dir in @($logDir, $data, $storage)) {
            if (Test-Path -LiteralPath $dir) {
                try { icacls $dir /grant "NT AUTHORITY\LocalService:(OI)(CI)F" /T /Q 2>$null } catch {}
            }
        }

        $pg=Get-CimInstance Win32_Process -Filter "name = 'postgres.exe'" | Where-Object { $_.CommandLine -and $_.CommandLine.Replace('/','\').Contains($data) } | Select-Object -First 1
        if ($pg) {
            & (Join-Path (Split-Path $pg.ExecutablePath) 'pg_ctl.exe') stop -D $data -m fast -w
            if ($LASTEXITCODE -ne 0) { throw 'Could not cleanly stop the existing database.' }
        }
        if (!(Get-Service FocusTracker -ErrorAction SilentlyContinue)) {
            & $wrapper install
            if ($LASTEXITCODE -ne 0) { throw 'Service installation failed.' }
        }
        & $wrapper start
        if ($LASTEXITCODE -ne 0) { throw 'Service start failed.' }
    } else {
        & $wrapper $Action
        if ($LASTEXITCODE -ne 0) { throw "Service $Action failed." }
    }
} finally {
    try { Stop-Transcript -ErrorAction SilentlyContinue } catch {}
}

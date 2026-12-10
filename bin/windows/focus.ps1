param(
    [string]$Action = 'start'
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'service-common.ps1')

try {
    if ($Action -notin 'install', 'start', 'stop', 'refresh', 'restart', 'status', 'uninstall', 'help') {
        throw "Unknown action '$Action'. Run focus.bat help for usage."
    }
    if ($Action -eq 'help') {
        Write-Output 'Usage: focus.bat [install|start|stop|refresh|restart|status|uninstall|help]'
        Write-Output '       focus.bat update [--branch <branch>] [--repo <url>] [--no-restart]'
        Write-Output '       focus.bat update [status|rollback|help]'
        exit 0
    }

    if ($Action -eq 'status') {
        $service = Get-FocusService
        if ($service) { Write-Output "$($script:ServiceName): $($service.Status)" }
        else { Write-Output "$($script:ServiceName): Not installed" }
        exit 0
    }

    if ($Action -in 'install', 'start') {
        Test-FocusRuntimeRequirements
    }

    if (-not (Test-IsAdministrator)) {
        $powerShell = Join-Path $PSHOME 'powershell.exe'
        $arguments = '-NoLogo -NoProfile -ExecutionPolicy Bypass -File "{0}" -Action {1}' -f $PSCommandPath, $Action
        $process = Start-Process -FilePath $powerShell -ArgumentList $arguments -Verb RunAs -Wait -PassThru
        exit $process.ExitCode
    }

    $lock = [IO.File]::Open("$($script:WrapperPath).bootstrap.lock", 'OpenOrCreate', 'ReadWrite', 'None')
    $service = Get-FocusService
    if ($Action -in 'install', 'start') {
        $publishJar = $Action -eq 'start' -or -not [IO.File]::Exists($script:JarPath)
        if ($publishJar) {
            Build-FocusJarFromDirectory -BuildRoot $script:RepoRoot -ExpectedArtifact $script:ArtifactPath
        }
        if (-not [IO.File]::Exists($script:WrapperPath)) { Install-FocusWrapper }
        if ($Action -eq 'start') {
            if ($service) {
                Remove-FocusService $service
            } else {
                Stop-FocusPostgres
            }
        }
        if ($publishJar) { Publish-FocusJar -SourcePath $script:ArtifactPath }
        Install-FocusService
        $service = Get-FocusService
    }
    if (-not $service) {
        if ($Action -in 'stop', 'uninstall') {
            Write-Output "$($script:ServiceName): Not installed"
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
            Write-Output "$($script:ServiceName): Uninstalled"
            exit 0
        }
    }

    $service.Refresh()
    Write-Output "$($script:ServiceName): $($service.Status)"
} catch {
    Write-FocusErrorLog "focus.bat $Action failed: $($_.Exception.Message)"
    [Console]::Error.WriteLine($_.Exception.Message)
    exit 1
} finally {
    if ($lock) { $lock.Dispose() }
}

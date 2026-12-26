param(
    [string]$Action = 'start',
    [switch]$All,
    [string]$DesktopConfiguration,
    [string]$WorkspaceDocuments
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'service-common.ps1')

try {
    if ($Action -notin 'install', 'start', 'stop', 'refresh', 'restart', 'status', 'backup', 'unregister', 'uninstall', 'tray', 'service-start', 'help') {
        throw "Unknown action '$Action'. Run focus.bat help for usage."
    }
    if ($WorkspaceDocuments -and $Action -notin 'install', 'start') {
        throw 'Use -WorkspaceDocuments with focus.bat install or start.'
    }
    if ($All -and $Action -ne 'uninstall') { throw 'Use -all only with focus.bat uninstall.' }
    if ($Action -eq 'help') {
        Write-Output 'Usage: focus.bat [install|start|stop|refresh|restart|status|backup|unregister|tray|help]'
        Write-Output '       focus.bat install -WorkspaceDocuments <folder>'
        Write-Output '       focus.bat uninstall [-all]'
        Write-Output '       focus.bat update [--branch <branch>] [--repo <url>] [--no-restart]'
        Write-Output '       focus.bat update [status|rollback|help]'
        Write-Output '       focus.bat modules [list|hide <module|all>|show <module|all>|help]'
        exit 0
    }

    if ($Action -eq 'tray') {
        $java = Get-FocusJava '' -RequireJdk
        $javaw = Join-Path (Split-Path -Parent $java) 'javaw.exe'
        $source = Join-Path $script:RepoRoot 'bin\desktop\FocusTray.java'
        $logo = Join-Path $script:RepoRoot 'productivity-framework\src\main\resources\static\favicon-32x32.png'
        $port = Get-FocusPort
        $arguments = '"-Dfocus.tray.icon={4}" "{0}" http://localhost:{1} "{2}" -NoProfile -ExecutionPolicy Bypass -File "{3}"' -f
            $source, $port, (Join-Path $PSHOME 'powershell.exe'), $PSCommandPath, $logo
        Start-Process -FilePath $javaw -ArgumentList $arguments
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
        [void](Get-FocusJava '' -RequireJdk)
    }

    if ($Action -in 'install', 'start', 'backup' -and -not $DesktopConfiguration) {
        $DesktopConfiguration = Get-FocusDesktopConfiguration
    }
    if ($WorkspaceDocuments -and ($WorkspaceDocuments -notmatch '^[A-Za-z]:\\' -or $WorkspaceDocuments -match '["\r\n]')) {
        throw 'Enter a full local Windows path for -WorkspaceDocuments.'
    }
    if (-not (Test-IsAdministrator)) {
        $powerShell = Join-Path $PSHOME 'powershell.exe'
        $arguments = '-NoLogo -NoProfile -ExecutionPolicy Bypass -File "{0}" -Action {1}' -f $PSCommandPath, $Action
        if ($All) { $arguments += ' -All' }
        if ($DesktopConfiguration) { $arguments += ' -DesktopConfiguration ' + $DesktopConfiguration }
        if ($WorkspaceDocuments) {
            $arguments += ' -WorkspaceDocuments "{0}"' -f ($WorkspaceDocuments -replace '(\\+)$', '$1$1')
        }
        $process = Start-Process -FilePath $powerShell -ArgumentList $arguments -Verb RunAs -Wait -PassThru
        exit $process.ExitCode
    }
    Import-FocusUserEnvironment

    $lock = [IO.File]::Open("$($script:WrapperPath).bootstrap.lock", 'OpenOrCreate', 'ReadWrite', 'None')
    $service = Get-FocusService
    if ($Action -eq 'backup') {
        if ($service) { Assert-FocusServiceCheckout }
        $destination = Get-FocusServiceBackupDirectory $DesktopConfiguration
        [IO.Directory]::CreateDirectory($destination) | Out-Null
        $restart = $service -and $service.Status -ne 'Stopped'
        $snapshot = $null
        try {
            if ($restart) { Set-FocusServiceState $service $false }
            Stop-FocusPostgres
            $snapshot = Save-FocusSnapshot $destination -IncludeStorage
            Write-Output "Backup saved to $snapshot"
        } finally {
            if ($restart) {
                try {
                    Set-FocusServiceState $service $true
                    if (-not (Wait-FocusHealth)) { throw 'Focus did not respond after the backup.' }
                } catch {
                    if ($snapshot) { throw }
                    Write-FocusErrorLog "Could not restart after the failed backup: $($_.Exception.Message)"
                    Write-Warning "Could not restart after the failed backup: $($_.Exception.Message)"
                }
            }
        }
        exit 0
    }
    if ($Action -in 'unregister', 'uninstall') {
        if ($service) { Remove-FocusService $service }
        if ($Action -eq 'uninstall') {
            Remove-FocusInstallation -All:$All
            Write-Output "$($script:ServiceName): Uninstalled"
        } elseif ($service) {
            Write-Output "$($script:ServiceName): Unregistered"
        } else {
            Write-Output "$($script:ServiceName): Not installed"
        }
        exit 0
    }
    if ($Action -eq 'install') {
        [void](Initialize-FocusGit)
        [void](Initialize-FocusMaven)
    }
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
        Install-FocusService $DesktopConfiguration $WorkspaceDocuments
        $service = Get-FocusService
    }
    if (-not $service) {
        if ($Action -eq 'stop') {
            Write-Output "$($script:ServiceName): Not installed"
            exit 0
        }
        throw 'FocusTracker is not installed. Run focus.bat start first.'
    }

    switch ($Action) {
        { $_ -in 'start', 'install' } {
            if ($service.Status -eq 'Stopped') { Clear-FocusDefaultPort }
            Set-FocusServiceState $service $true
        }
        'service-start' { Set-FocusServiceState $service $true }
        'stop' { Set-FocusServiceState $service $false }
        { $_ -in 'refresh', 'restart' } {
            Set-FocusServiceState $service $false
            Set-FocusServiceState $service $true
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

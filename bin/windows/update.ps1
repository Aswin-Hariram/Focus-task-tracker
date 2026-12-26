param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$CliArgs
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'service-common.ps1')
. (Join-Path $PSScriptRoot 'maintenance.ps1')

trap {
    Write-FocusErrorLog "Focus updater failed: $($_.Exception.Message)"
    [Console]::Error.WriteLine($_.Exception.Message)
    exit 1
}

$defaultRepoUrl = $env:FOCUS_UPDATE_REPO
$defaultBranch = if ($env:FOCUS_UPDATE_BRANCH) { $env:FOCUS_UPDATE_BRANCH } else { '' }

$Action = 'update'
$RepoUrl = $defaultRepoUrl
$Branch = $defaultBranch
$NoRestart = $false
$DesktopConfiguration = ''

for ($i = 0; $i -lt $CliArgs.Count; $i++) {
    $arg = $CliArgs[$i]
    switch -Regex ($arg) {
        '^(-h|--help|-Help|/\?|help)$' {
            $Action = 'help'
        }
        '^(-Action)$' {
            if ($i + 1 -ge $CliArgs.Count) { throw "Missing value for $arg." }
            $i++
            $Action = $CliArgs[$i].ToLowerInvariant()
        }
        '^(update|status)$' {
            $Action = $arg.ToLowerInvariant()
        }
        '^(rollback|--rollback|-Rollback)$' {
            $Action = 'rollback'
        }
        '^(--repo|-RepoUrl)$' {
            if ($i + 1 -ge $CliArgs.Count) { throw "Missing value for $arg." }
            $i++
            $RepoUrl = $CliArgs[$i]
        }
        '^(--branch|-Branch)$' {
            if ($i + 1 -ge $CliArgs.Count) { throw "Missing value for $arg." }
            $i++
            $Branch = $CliArgs[$i]
        }
        '^(--no-restart|-NoRestart)$' {
            $NoRestart = $true
        }
        '^-DesktopConfiguration$' {
            if ($i + 1 -ge $CliArgs.Count) { throw "Missing value for $arg." }
            $i++
            $DesktopConfiguration = $CliArgs[$i]
        }
        '^--build-from-source$' {
            # Retained for callers of the previous updater. Updates always build source.
        }
        default {
            throw "Unknown argument: $arg. Run focus.bat update help for usage."
        }
    }
}

if ($Action -notin 'update', 'rollback', 'status', 'help') {
    throw "Unsupported action '$Action'. Run focus.bat update help for usage."
}

function Show-UpdateUsage {
    Write-Output @"
Focus Productivity Tracker - Windows Updater

Usage:
  focus.bat update [rollback|status|help] [options]

Options:
  --repo <url>         Source repository (default: this checkout's origin)
  --branch <branch>    Source branch to clone (default: last installed branch, then remote default)
  --rollback           Restore the previous JAR and its matching database snapshot
  --no-restart         Install update without starting the FocusTracker service
  -h, --help           Show this help message
"@
}

function Stop-ServiceForJarUpdate {
    $service = Get-FocusService
    if ($service) {
        Assert-FocusServiceCheckout
        Set-FocusServiceState $service $false
        $service.Dispose()
    }
}

function Move-DirectoryWithRetry([string]$Source, [string]$Destination, [int]$Attempts = 10) {
    for ($attempt = 1; $attempt -le $Attempts; $attempt++) {
        try {
            [IO.Directory]::Move($Source, $Destination)
            return
        } catch {
            if ($attempt -eq $Attempts) { throw }
            Start-Sleep -Milliseconds 500
        }
    }
}

function Restore-FocusUpdateSnapshot([string]$Snapshot, [switch]$DiscardDisplaced) {
    if (-not $Snapshot -or -not [IO.Directory]::Exists($Snapshot)) {
        throw "Recovery snapshot is missing: $Snapshot"
    }

    $hasPriorJar = -not [IO.File]::Exists((Join-Path $Snapshot 'no-prior-jar.marker'))
    $jar = Join-Path $Snapshot 'focus.jar'
    if ($hasPriorJar) { Test-FocusJarArchive $jar }

    $hasDatabase = -not [IO.File]::Exists((Join-Path $Snapshot 'no-embedded-db.marker'))
    $database = Join-Path $Snapshot 'postgres-data'
    if ($hasDatabase -and -not [IO.Directory]::Exists($database)) {
        throw "Database snapshot is missing: $database"
    }

    $id = [Guid]::NewGuid().ToString('N')
    $staging = "$($script:PostgresDataDir).restore-$id"
    $displaced = Join-Path $snapshotRoot "displaced-$id"
    $movedDatabase = $false
    $installedDatabase = $false
    try {
        if ($hasDatabase) {
            Copy-FocusDatabase $database $staging
            & icacls.exe $staging /grant '*S-1-5-19:(OI)(CI)M' /T /Q | Out-Null
            if ($LASTEXITCODE -ne 0) { throw "Could not grant LocalService access to $staging." }
            if ([IO.Directory]::Exists($script:PostgresDataDir)) {
                Move-DirectoryWithRetry $script:PostgresDataDir $displaced
                $movedDatabase = $true
            }
            Move-DirectoryWithRetry $staging $script:PostgresDataDir
            $installedDatabase = $true
        }
        if ($hasPriorJar) {
            Publish-FocusJar -SourcePath $jar
        }
        foreach ($name in 'FocusService.xml', 'focus-modules.properties') {
            $savedConfig = Join-Path $Snapshot $name
            if ([IO.File]::Exists($savedConfig)) {
                [IO.File]::Copy($savedConfig, (Join-Path $script:WindowsDir $name), $true)
            }
        }
    } catch {
        if ($installedDatabase) {
            try { Move-DirectoryWithRetry $script:PostgresDataDir $staging } catch {}
        }
        if ($movedDatabase) {
            try { Move-DirectoryWithRetry $displaced $script:PostgresDataDir } catch {}
        }
        throw
    } finally {
        Remove-TempDirectory $staging
    }

    if ($movedDatabase) {
        if ($DiscardDisplaced) {
            Remove-TempDirectory $displaced
        } else {
            Write-Host "Preserved the replaced database at $displaced."
        }
    }
}

function Sync-FocusCheckoutScripts([string]$SourceRepo) {
    if (-not $SourceRepo -or -not [IO.Directory]::Exists($SourceRepo)) { return }
    $mappings = @(
        @{ Src = 'focus.bat'; Dst = (Join-Path $script:RepoRoot 'focus.bat') },
        @{ Src = 'bin\desktop\FocusTray.java'; Dst = (Join-Path $script:RepoRoot 'bin\desktop\FocusTray.java') },
        @{ Src = 'bin\windows\focus.bat'; Dst = (Join-Path $script:WindowsDir 'focus.bat') },
        @{ Src = 'bin\windows\focus.ps1'; Dst = (Join-Path $script:WindowsDir 'focus.ps1') },
        @{ Src = 'bin\windows\update.ps1'; Dst = (Join-Path $script:WindowsDir 'update.ps1') },
        @{ Src = 'bin\windows\service-common.ps1'; Dst = (Join-Path $script:WindowsDir 'service-common.ps1') },
        @{ Src = 'bin\windows\maintenance.ps1'; Dst = (Join-Path $script:WindowsDir 'maintenance.ps1') },
        @{ Src = 'bin\windows\modules.ps1'; Dst = (Join-Path $script:WindowsDir 'modules.ps1') },
        @{ Src = 'bin\windows\README.md'; Dst = (Join-Path $script:WindowsDir 'README.md') },
        @{ Src = 'bin\windows\BATCH-COMMANDS.md'; Dst = (Join-Path $script:WindowsDir 'BATCH-COMMANDS.md') }
    )
    foreach ($entry in $mappings) {
        $srcFile = Join-Path $SourceRepo $entry.Src
        if ([IO.File]::Exists($srcFile)) {
            [void][IO.Directory]::CreateDirectory((Split-Path -Parent $entry.Dst))
            [IO.File]::Copy($srcFile, $entry.Dst, $true)
        }
    }
    $revisionPath = Join-Path $script:WindowsDir '.focus-installed-revision'
    [IO.File]::WriteAllLines($revisionPath, [string[]]@($sourceRevision, $sourceBranch, $sourceRepoId))
    $trayTaskName = 'FocusTracker-Tray'
    if (Get-ScheduledTask -TaskName $trayTaskName -ErrorAction SilentlyContinue) {
        try {
            Stop-ScheduledTask -TaskName $trayTaskName -ErrorAction SilentlyContinue
            $deadline = [DateTime]::UtcNow.AddSeconds(5)
            while ((Get-ScheduledTask -TaskName $trayTaskName).State -eq 'Running') {
                if ([DateTime]::UtcNow -ge $deadline) { throw 'The old tray process is still running.' }
                Start-Sleep -Milliseconds 200
            }
            Start-ScheduledTask -TaskName $trayTaskName -ErrorAction Stop
        } catch {
            Write-Warning "The Focus tray could not restart: $($_.Exception.Message)"
        }
    }
}

function Complete-FocusUpdate {
    if ($Action -eq 'rollback') {
        [IO.File]::Delete($rollbackPointer)
        [IO.File]::Delete((Join-Path $script:WindowsDir '.focus-installed-revision'))
        return
    }

    $snapshotLeaf = Split-Path -Leaf $recoverySnapshot
    $temporary = "$rollbackPointer.$PID.tmp"
    try {
        [IO.File]::WriteAllText($temporary, $snapshotLeaf)
        if ([IO.File]::Exists($rollbackPointer)) {
            [IO.File]::Replace($temporary, $rollbackPointer, [NullString]::Value)
        } else {
            [IO.File]::Move($temporary, $rollbackPointer)
        }
    } finally {
        [IO.File]::Delete($temporary)
    }
    Prune-FocusSnapshots $snapshotRoot @($snapshotLeaf) 5
}

function Invoke-ElevatedUpdate {
    $powerShell = Join-Path $PSHOME 'powershell.exe'
    $arguments = '-NoLogo -NoProfile -ExecutionPolicy Bypass -File "{0}" -Action {1}' -f $PSCommandPath, $Action
    foreach ($option in @(@{ Name = 'RepoUrl'; Value = $RepoUrl }, @{ Name = 'Branch'; Value = $Branch })) {
        if (-not $option.Value) { continue }
        if ($option.Value -match '["\r\n]') { throw "Invalid value for $($option.Name)." }
        $quotedValue = $option.Value -replace '(\\+)$', '$1$1'
        $arguments += ' -{0} "{1}"' -f $option.Name, $quotedValue
    }
    if ($NoRestart) { $arguments += ' -NoRestart' }
    $arguments += ' -DesktopConfiguration ' + (Get-FocusDesktopConfiguration)
    $process = Start-Process -FilePath $powerShell -ArgumentList $arguments -Verb RunAs -Wait -PassThru
    exit $process.ExitCode
}

$cloneDir = ''
$lock = $null
$maintenance = $null
$restoreRunningService = $false
$published = $false
$recoverySnapshot = $null

try {
    if ($Action -eq 'help') {
        Show-UpdateUsage
        exit 0
    }

    $installedWrapper = Get-FocusRegisteredWrapperPath
    if ($installedWrapper) {
        Set-FocusInstallationPaths (Split-Path -Parent $installedWrapper)
    }
    $snapshotRoot = $script:PostgresBackupDir
    $rollbackPointer = Join-Path $snapshotRoot 'rollback.txt'

    if ($Action -eq 'status') {
        $service = Get-FocusService
        if ($service) { Write-Output "$($script:ServiceName): $($service.Status)" }
        else { Write-Output "$($script:ServiceName): Not installed" }

        $jarState = if (Test-Path -LiteralPath $script:JarPath -PathType Leaf) { 'Present' } else { 'Missing' }
        $bakState = if (Test-Path -LiteralPath $script:BackupJarPath -PathType Leaf) { 'Present' } else { 'Missing' }
        Write-Output "Active JAR: $jarState ($($script:JarPath))"
        Write-Output "Backup JAR: $bakState ($($script:BackupJarPath))"
        Write-Output "Database snapshots: $snapshotRoot"
        exit 0
    }

    Write-Host "Focus installation: $($script:RepoRoot)"
    Import-FocusUserEnvironment
    Test-FocusRuntimeRequirements

    if ($Action -eq 'update' -and -not $RepoUrl) {
        $preGit = Find-FocusGit
        if ($preGit) {
            $originUrl = & $preGit -C $script:RepoRoot config --get remote.origin.url 2>$null
            if ($LASTEXITCODE -eq 0 -and $originUrl) { $RepoUrl = $originUrl.Trim() }
        }
    }

    if (-not (Test-IsAdministrator)) { Invoke-ElevatedUpdate }
    Import-FocusUserEnvironment

    if ($Action -eq 'update') {
        $git = Initialize-FocusGit
        [void](Initialize-FocusMaven)
        if (-not $RepoUrl) {
            $originUrl = & $git -C $script:RepoRoot config --get remote.origin.url 2>$null
            if ($LASTEXITCODE -eq 0 -and $originUrl) { $RepoUrl = $originUrl.Trim() }
            if (-not $RepoUrl) { $RepoUrl = 'https://github.com/Aswin-Hariram/Focus-task-tracker.git' }
        }
        $sourceRepoHash = [Security.Cryptography.SHA256]::Create()
        try {
            $sourceRepoId = [BitConverter]::ToString($sourceRepoHash.ComputeHash([Text.Encoding]::UTF8.GetBytes($RepoUrl)))
        } finally {
            $sourceRepoHash.Dispose()
        }
        $revisionPath = Join-Path $script:WindowsDir '.focus-installed-revision'
        if (-not $Branch -and [IO.File]::Exists($revisionPath)) {
            $installedRevision = [IO.File]::ReadAllLines($revisionPath)
            if ($installedRevision.Length -ge 3 -and $installedRevision[2] -ceq $sourceRepoId) {
                $Branch = $installedRevision[1].Trim()
            }
        }
        if (-not [IO.File]::Exists($script:ConfigPath)) { throw "Missing service configuration: $($script:ConfigPath)" }
        [xml]$config = Get-Content -LiteralPath $script:ConfigPath -Raw
        [void](Get-FocusJava $config.service.executable -RequireJdk)
    } else {
        if (-not [IO.File]::Exists($script:ConfigPath)) { throw "Missing service configuration: $($script:ConfigPath)" }
        [xml]$config = Get-Content -LiteralPath $script:ConfigPath -Raw
        [void](Get-FocusJava $config.service.executable)
    }

    $lock = [IO.File]::Open("$($script:WrapperPath).bootstrap.lock", 'OpenOrCreate', 'ReadWrite', 'None')
    if ($Action -eq 'rollback') {
        if (-not [IO.File]::Exists($rollbackPointer)) { throw 'No paired JAR and database snapshot is available for rollback.' }
        $snapshotId = ([IO.File]::ReadAllText($rollbackPointer)).Trim()
        if ($snapshotId -notmatch '^\d{21}-[0-9a-f]{32}$') { throw "Invalid rollback snapshot ID in $rollbackPointer." }
        $rollbackSnapshot = Join-Path $snapshotRoot $snapshotId
        if (-not [IO.File]::Exists((Join-Path $rollbackSnapshot 'no-prior-jar.marker'))) {
            Test-FocusJarArchive (Join-Path $rollbackSnapshot 'focus.jar')
        }
    }
    if (-not [IO.File]::Exists($script:WrapperPath)) { Install-FocusWrapper }
    $port = Get-FocusPort
    $service = Get-FocusService
    if ($service) { Assert-FocusServiceCheckout }
    $wasRunning = $service -and $service.Status -ne 'Stopped'

    # Fetch, build, and validate before stopping the live service.
    if ($Action -eq 'update') {
        $shortId = [Guid]::NewGuid().ToString('N').Substring(0, 12)
        $cloneDir = Join-Path ([IO.Path]::GetTempPath()) "fu-$PID-$shortId"
        $branchArgs = @(if ($Branch) { '--branch'; $Branch })
        Write-Host 'Fetching the Focus source from Git.'
        & $git -c core.longpaths=true clone --single-branch --depth 1 @branchArgs -- $RepoUrl $cloneDir
        if ($LASTEXITCODE -ne 0) { throw "Could not fetch the Focus source from Git (exit code $LASTEXITCODE)." }
        $sourceRevision = & $git -C $cloneDir rev-parse HEAD
        if ($LASTEXITCODE -ne 0) { throw 'Could not identify the fetched Focus revision.' }
        $sourceBranch = & $git -C $cloneDir branch --show-current
        if ($LASTEXITCODE -ne 0 -or -not $sourceBranch) { throw 'Could not identify the fetched Focus branch.' }
        Write-Host "Fetched Focus source revision $sourceRevision."
        $artifact = Join-Path $cloneDir 'productivity-app\target\productivity-app-1.0.0-SNAPSHOT.jar'
        Build-FocusJarFromDirectory -BuildRoot $cloneDir -ExpectedArtifact $artifact
        Test-FocusJarArchive $artifact
    }

    $staticPath = 'productivity-app\src\main\resources\static'
    $localStaticRoot = Join-Path $script:RepoRoot $staticPath
    $noticeRoots = @(if ($Action -eq 'update') { Join-Path $cloneDir $staticPath }; $localStaticRoot)
    $staticRoot = $null
    foreach ($noticeRoot in $noticeRoots) {
        $noticePath = Join-Path $noticeRoot 'maintenance.html'
        if (-not [IO.File]::Exists($noticePath)) { continue }
        if (-not $staticRoot) { $staticRoot = $noticeRoot }
        if ([IO.File]::ReadAllText($noticePath).Contains('id="update-progress"')) {
            $staticRoot = $noticeRoot
            break
        }
    }
    if (-not $staticRoot) {
        throw 'Could not find the Focus maintenance page in the fetched or local checkout.'
    }
    Write-Host "Using maintenance page from $staticRoot."

    Write-Host 'Stopping Focus for maintenance.'
    $restoreRunningService = $wasRunning
    Stop-ServiceForJarUpdate
    Clear-FocusDefaultPort -Port $port
    [void](Wait-FocusPortFree -Port $port -TimeoutSeconds 15)
    $maintenance = Start-FocusMaintenance -Port $port -StaticRoot $staticRoot
    $maintenanceElapsed = [Diagnostics.Stopwatch]::StartNew()
    Write-Host "Maintenance page is available at http://localhost:$port/maintenance."
    Stop-FocusPostgres

    Set-FocusMaintenanceStage $maintenance 2
    if ($Action -eq 'update') {
        $recoverySnapshot = Save-FocusSnapshot $snapshotRoot
        Set-FocusMaintenanceStage $maintenance 3
        Publish-FocusJar -SourcePath $artifact -CreateBackup
    } else {
        $recoverySnapshot = Save-FocusSnapshot $snapshotRoot
        Set-FocusMaintenanceStage $maintenance 3
        Restore-FocusUpdateSnapshot $rollbackSnapshot
    }
    $published = $true
    Set-FocusMaintenanceStage $maintenance 4

    if (-not $DesktopConfiguration) { $DesktopConfiguration = Get-FocusDesktopConfiguration }
    if ($Action -eq 'update') {
        # Configure the service with the release being installed, even before its scripts are published.
        & {
            param([string]$ReleaseRoot, [string]$InstalledWindowsDir, [string]$Desktop)
            . (Join-Path $ReleaseRoot 'bin\windows\service-common.ps1')
            Set-FocusInstallationPaths $InstalledWindowsDir
            Install-FocusService $Desktop
        } $cloneDir $script:WindowsDir $DesktopConfiguration
    } else {
        Install-FocusService $DesktopConfiguration
    }
    $service = Get-FocusService
    if (-not $service) { throw 'FocusTracker service installation failed.' }

    # Give open workspace pages a chance to see the maintenance response after a fast install.
    $remainingNoticeMs = 4000 - $maintenanceElapsed.ElapsedMilliseconds
    if ($remainingNoticeMs -gt 0) {
        Start-Sleep -Milliseconds $remainingNoticeMs
    }
    Stop-FocusMaintenance $maintenance
    $maintenance = $null
    [void](Wait-FocusPortFree -Port $port -TimeoutSeconds 10)
    if ($NoRestart) {
        if ($Action -eq 'update') { Sync-FocusCheckoutScripts $cloneDir }
        Complete-FocusUpdate
        Write-Host 'JAR installed. Run focus.bat refresh to start Focus.'
        exit 0
    }

    Clear-FocusDefaultPort -Port $port
    Set-FocusServiceState $service $true
    if (-not (Wait-FocusHealth -Port $port -TimeoutSeconds 120)) {
        throw "Focus did not respond after starting on port $port. Check bin\windows\logs\focus.log."
    }
    if ($Action -eq 'update') { Sync-FocusCheckoutScripts $cloneDir }
    Complete-FocusUpdate
    Write-Host "Focus is running at http://localhost:$port."
} catch {
    Write-FocusErrorLog "Focus updater ($Action) failed: $($_.Exception.Message)"
    [Console]::Error.WriteLine($_.Exception.Message)
    if ($restoreRunningService -or $published) {
        Stop-FocusMaintenance $maintenance
        $maintenance = $null
        try {
            if ($published -and $recoverySnapshot) {
                $service = Get-FocusService
                $startupMode = $null
                if ($service) {
                    Assert-FocusServiceCheckout
                    $serviceKey = "HKLM:\SYSTEM\CurrentControlSet\Services\$($script:ServiceName)"
                    $settings = Get-ItemProperty -LiteralPath $serviceKey
                    $startupMode = switch ($settings.Start) {
                        2 { if ($settings.PSObject.Properties['DelayedAutoStart'] -and $settings.DelayedAutoStart -eq 1) { 'delayed-auto' } else { 'auto' } }
                        3 { 'demand' }
                        4 { 'disabled' }
                        default { throw "Unexpected Focus service startup mode: $($settings.Start)." }
                    }
                    # A restart already queued by Windows could reopen the failed JAR during recovery.
                    & sc.exe config $script:ServiceName 'start=' 'disabled' | Out-Host
                    if ($LASTEXITCODE -ne 0) { throw 'Could not disable Focus service startup for recovery.' }
                }
                try {
                    Stop-ServiceForJarUpdate
                    Stop-FocusPostgres
                    Restore-FocusUpdateSnapshot $recoverySnapshot -DiscardDisplaced
                } finally {
                    if ($startupMode) {
                        & sc.exe config $script:ServiceName 'start=' $startupMode | Out-Host
                        if ($LASTEXITCODE -ne 0) { throw 'Could not restore the Focus service startup mode.' }
                    }
                }
                Write-Warning 'Restored the pre-operation JAR and PostgreSQL database.'
            }
            $service = Get-FocusService
            if ($restoreRunningService -and $service) {
                Set-FocusServiceState $service $true
                if (Wait-FocusHealth -Port $port -TimeoutSeconds 120) {
                    if ($published) {
                        Write-Warning 'Update failed after replacing files. The previous Focus version was restored and is running.'
                    } else {
                        Write-Warning 'Update stopped before replacing files. The installed Focus version was restarted.'
                    }
                } else {
                    Write-Warning 'The previous Focus service started but did not pass its health check.'
                }
            }
        } catch {
            Write-FocusErrorLog "Focus recovery failed: $($_.Exception.Message)"
            Write-Warning "Focus recovery failed: $($_.Exception.Message)"
        }
    }
    exit 1
} finally {
    Stop-FocusMaintenance $maintenance
    if ($lock) { $lock.Dispose() }
    if ($cloneDir) { Remove-TempDirectory $cloneDir }
}

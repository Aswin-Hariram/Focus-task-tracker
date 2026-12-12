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
        '^--build-from-source$' {
            # Retained for callers of the previous updater. Updates always build source.
        }
        default {
            throw "Unknown argument: $arg. Run update.bat help for usage."
        }
    }
}

if ($Action -notin 'update', 'rollback', 'status', 'help') {
    throw "Unsupported action '$Action'. Run update.bat help for usage."
}

function Show-UpdateUsage {
    Write-Output @"
Focus Productivity Tracker - Windows Updater

Usage:
  focus.bat update [rollback|status|help] [options]
  update.bat [update|rollback|status|help] [options]

Options:
  --repo <url>         Source repository (default: this checkout's origin)
  --branch <branch>    Source branch to clone (default: remote default branch)
  --rollback           Restore the previous JAR and its matching database snapshot
  --no-restart         Install update without starting the FocusTracker service
  -h, --help           Show this help message
"@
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

function Stop-ServiceForJarUpdate {
    $service = Get-FocusService
    if ($service) {
        Assert-FocusServiceCheckout
        Set-FocusServiceState $service $false
        $service.Dispose()
    }
}

function Copy-FocusDatabase([string]$Source, [string]$Destination) {
    if (-not [IO.File]::Exists((Join-Path $Source 'PG_VERSION'))) {
        throw "Could not verify a bundled PostgreSQL cluster at $Source."
    }
    $links = Get-ChildItem -LiteralPath $Source -Force -Attributes ReparsePoint
    $tablespaces = Get-ChildItem -LiteralPath (Join-Path $Source 'pg_tblspc') -Force
    if ($links -or $tablespaces) { throw "Cannot snapshot PostgreSQL with relocated files or tablespaces at $Source." }
    [IO.Directory]::CreateDirectory($Destination) | Out-Null
    & robocopy.exe $Source $Destination /E /COPY:DAT /DCOPY:DAT /XJ /R:2 /W:1 /XF postmaster.pid | Out-Host
    if ($LASTEXITCODE -ge 8) { throw "PostgreSQL copy failed with Robocopy exit code $LASTEXITCODE." }
}

function Save-FocusUpdateSnapshot {
    Test-FocusJarArchive $script:JarPath
    $id = '{0}-{1}' -f [DateTime]::UtcNow.ToString('yyyyMMddHHmmssfffffff'), [Guid]::NewGuid().ToString('N')
    $snapshot = Join-Path $snapshotRoot $id
    $staging = "$snapshot.partial"
    try {
        [IO.Directory]::CreateDirectory($staging) | Out-Null
        [IO.File]::Copy($script:JarPath, (Join-Path $staging 'focus.jar'))
        Write-Host 'Backing up the stopped PostgreSQL database.'
        Copy-FocusDatabase $script:PostgresDataDir (Join-Path $staging 'postgres-data')
        [IO.Directory]::Move($staging, $snapshot)
        return $snapshot
    } finally {
        Remove-TempDirectory $staging
    }
}

function Restore-FocusUpdateSnapshot([string]$Snapshot) {
    $jar = Join-Path $Snapshot 'focus.jar'
    Test-FocusJarArchive $jar
    $database = Join-Path $Snapshot 'postgres-data'
    if (-not [IO.Directory]::Exists($database)) { throw "Database snapshot is missing: $database" }

    $id = [Guid]::NewGuid().ToString('N')
    $staging = "$($script:PostgresDataDir).restore-$id"
    $displaced = Join-Path $snapshotRoot "displaced-$id"
    $movedDatabase = $false
    $installedDatabase = $false
    try {
        Copy-FocusDatabase $database $staging
        & icacls.exe $staging /grant '*S-1-5-19:(OI)(CI)M' /T /Q | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Could not grant LocalService access to $staging." }
        if ([IO.Directory]::Exists($script:PostgresDataDir)) {
            [IO.Directory]::Move($script:PostgresDataDir, $displaced)
            $movedDatabase = $true
        }
        [IO.Directory]::Move($staging, $script:PostgresDataDir)
        $installedDatabase = $true
        Publish-FocusJar -SourcePath $jar
    } catch {
        if ($installedDatabase) { [IO.Directory]::Move($script:PostgresDataDir, $staging) }
        if ($movedDatabase) { [IO.Directory]::Move($displaced, $script:PostgresDataDir) }
        throw
    } finally {
        Remove-TempDirectory $staging
    }
    if ($movedDatabase) { Write-Host "Preserved the replaced database at $displaced." }
}

function Complete-FocusUpdate {
    if ($Action -eq 'rollback') {
        [IO.File]::Delete($rollbackPointer)
        return
    }

    $temporary = "$rollbackPointer.$PID.tmp"
    try {
        [IO.File]::WriteAllText($temporary, (Split-Path -Leaf $recoverySnapshot))
        if ([IO.File]::Exists($rollbackPointer)) {
            [IO.File]::Replace($temporary, $rollbackPointer, [NullString]::Value)
        } else {
            [IO.File]::Move($temporary, $rollbackPointer)
        }
    } finally {
        [IO.File]::Delete($temporary)
    }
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
    $process = Start-Process -FilePath $powerShell -ArgumentList $arguments -Verb RunAs -Wait -PassThru
    exit $process.ExitCode
}

$cloneDir = ''
$lock = $null
$maintenance = $null
$restoreRunningService = $false
$published = $false
$snapshotRoot = $script:PostgresBackupDir
$rollbackPointer = Join-Path $snapshotRoot 'rollback.txt'
$recoverySnapshot = $null

try {
    if ($Action -eq 'help') {
        Show-UpdateUsage
        exit 0
    }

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

    Test-FocusRuntimeRequirements
    if (-not (Test-IsAdministrator)) { Invoke-ElevatedUpdate }

    if ($Action -eq 'update') {
        $git = Get-Command git.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        $maven = Get-Command mvn.cmd -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if (-not $git -or -not $maven) { throw 'Install Git for Windows and Maven and make them available on PATH.' }
        if (-not $RepoUrl) {
            $RepoUrl = & $git.Source -C $script:RepoRoot config --get remote.origin.url
            if (-not $RepoUrl) { $RepoUrl = 'https://github.com/Aswin-Hariram/Focus-task-tracker.git' }
        }
        if (-not [IO.File]::Exists($script:ConfigPath)) { throw "Missing service configuration: $($script:ConfigPath)" }
        [xml]$config = Get-Content -LiteralPath $script:ConfigPath -Raw
        Get-FocusJava $config.service.executable | Out-Null
    }

    $lock = [IO.File]::Open("$($script:WrapperPath).bootstrap.lock", 'OpenOrCreate', 'ReadWrite', 'None')
    if ($Action -eq 'rollback') {
        if (-not [IO.File]::Exists($rollbackPointer)) { throw 'No paired JAR and database snapshot is available for rollback.' }
        $snapshotId = [IO.File]::ReadAllText($rollbackPointer)
        if ($snapshotId -notmatch '^\d{21}-[0-9a-f]{32}$') { throw "Invalid rollback snapshot ID in $rollbackPointer." }
        $rollbackSnapshot = Join-Path $snapshotRoot $snapshotId
        Test-FocusJarArchive (Join-Path $rollbackSnapshot 'focus.jar')
    }
    if (-not [IO.File]::Exists($script:WrapperPath)) { Install-FocusWrapper }
    $port = Get-FocusPort
    $service = Get-FocusService
    $wasRunning = $service -and $service.Status -ne 'Stopped'
    if ($Action -eq 'update') {
        $cloneDir = Join-Path ([IO.Path]::GetTempPath()) ("focus-source-{0}-{1}" -f $PID, [Guid]::NewGuid().ToString('N'))
        $branchArgs = @(if ($Branch) { '--branch'; $Branch })
        Write-Host 'Fetching the Focus source from Git.'
        & $git.Source clone --single-branch --depth 1 @branchArgs -- $RepoUrl $cloneDir
        if ($LASTEXITCODE -ne 0) { throw "Could not fetch the Focus source from Git (exit code $LASTEXITCODE)." }
    }

    $staticRoot = if ($Action -eq 'update') {
        Join-Path $cloneDir 'productivity-app\src\main\resources\static'
    } else {
        Join-Path $script:RepoRoot 'productivity-app\src\main\resources\static'
    }
    if (-not (Test-Path -LiteralPath (Join-Path $staticRoot 'maintenance.html') -PathType Leaf)) {
        throw "Could not find the maintenance page in $staticRoot."
    }

    Write-Host 'Stopping Focus for maintenance.'
    Stop-ServiceForJarUpdate
    $restoreRunningService = $wasRunning
    $maintenance = Start-FocusMaintenance -Port $port -StaticRoot $staticRoot
    Write-Host "Maintenance page is available at http://localhost:$port/maintenance."
    Stop-FocusPostgres

    if ($Action -eq 'update') {
        $artifact = Join-Path $cloneDir 'productivity-app\target\productivity-app-1.0.0-SNAPSHOT.jar'
        Build-FocusJarFromDirectory -BuildRoot $cloneDir -ExpectedArtifact $artifact
        Test-FocusJarArchive $artifact
        $recoverySnapshot = Save-FocusUpdateSnapshot
        Publish-FocusJar -SourcePath $artifact -CreateBackup
    } else {
        $recoverySnapshot = Save-FocusUpdateSnapshot
        Restore-FocusUpdateSnapshot $rollbackSnapshot
    }
    $published = $true

    Install-FocusService
    $service = Get-FocusService
    if (-not $service) { throw 'FocusTracker service installation failed.' }

    Stop-FocusMaintenance $maintenance
    $maintenance = $null
    if ($NoRestart) {
        Complete-FocusUpdate
        Write-Host 'JAR installed. Run focus.bat refresh to start Focus.'
        exit 0
    }

    Set-FocusServiceState $service $true
    if (-not (Wait-FocusHealth -Port $port -TimeoutSeconds 60)) {
        throw "Focus did not respond after starting on port $port. Check bin\windows\logs\focus.log."
    }
    Complete-FocusUpdate
    Write-Host "Focus is running at http://localhost:$port."
} catch {
    Write-FocusErrorLog "Focus updater ($Action) failed: $($_.Exception.Message)"
    [Console]::Error.WriteLine($_.Exception.Message)
    if ($restoreRunningService -or $published) {
        Stop-FocusMaintenance $maintenance
        $maintenance = $null
        try {
            if ($published) {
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
                    Restore-FocusUpdateSnapshot $recoverySnapshot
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
                if (Wait-FocusHealth -Port $port -TimeoutSeconds 60) {
                    Write-Warning 'The previous Focus version is running again.'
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

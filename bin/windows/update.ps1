param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$CliArgs
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'service-common.ps1')

$defaultRepoUrl = if ($env:FOCUS_UPDATE_REPO) { $env:FOCUS_UPDATE_REPO } else { 'https://github.com/Aswin-Hariram/Focus-task-tracker.git' }
$defaultBranch = if ($env:FOCUS_UPDATE_BRANCH) { $env:FOCUS_UPDATE_BRANCH } else { 'builds' }

$Action = 'update'
$RepoUrl = $defaultRepoUrl
$Branch = $defaultBranch
$NoRestart = $false
$StagedJar = ''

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
        '^(-StagedJar)$' {
            if ($i + 1 -ge $CliArgs.Count) { throw "Missing value for $arg." }
            $i++
            $StagedJar = $CliArgs[$i]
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
  update.bat [update|rollback|status|help] [options]

Options:
  --repo <url>         Git repository URL to clone from
                       (default: $defaultRepoUrl)
  --branch <branch>    Branch to clone from (default: $defaultBranch)
  --rollback           Restore bin\focus.jar from bin\focus.jar.bak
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

function Resolve-BuildsJar([string]$CloneDir) {
    $candidates = @(
        (Join-Path $CloneDir 'bin\focus.jar'),
        (Join-Path $CloneDir 'focus.jar'),
        (Join-Path $CloneDir 'productivity-app\target\productivity-app-1.0.0-SNAPSHOT.jar')
    )
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            return $candidate
        }
    }

    $discovered = @()
    foreach ($searchDir in @((Join-Path $CloneDir 'bin'), $CloneDir)) {
        if (Test-Path -LiteralPath $searchDir -PathType Container) {
            $discovered += Get-ChildItem -LiteralPath $searchDir -Filter '*.jar' -File -ErrorAction SilentlyContinue |
                Where-Object { $_.Name -notmatch '-(sources|javadoc)\.jar$' }
        }
    }
    if ($discovered.Count -gt 0) {
        $preferred = $discovered | Where-Object { $_.Name -match '^(focus|productivity-app)' } | Select-Object -First 1
        if ($preferred) { return $preferred.FullName }
        return ($discovered | Sort-Object Length -Descending | Select-Object -First 1).FullName
    }

    $pomPath = Join-Path $CloneDir 'pom.xml'
    if (Test-Path -LiteralPath $pomPath -PathType Leaf) {
        $builtArtifact = Join-Path $CloneDir 'productivity-app\target\productivity-app-1.0.0-SNAPSHOT.jar'
        Build-FocusJarFromDirectory -BuildRoot $CloneDir -ExpectedArtifact $builtArtifact
        return $builtArtifact
    }

    throw "No Focus JAR or pom.xml found in branch '$Branch' of $RepoUrl."
}

function Sync-MissingServiceFiles([string]$CloneDir) {
    $fileMap = @{
        'FocusService.xml' = @(
            (Join-Path $CloneDir 'bin\windows\FocusService.xml'),
            (Join-Path $CloneDir 'windows\FocusService.xml'),
            (Join-Path $CloneDir 'FocusService.xml')
        )
        'focus.bat' = @(
            (Join-Path $CloneDir 'bin\windows\focus.bat'),
            (Join-Path $CloneDir 'windows\focus.bat')
        )
        'focus.ps1' = @(
            (Join-Path $CloneDir 'bin\windows\focus.ps1'),
            (Join-Path $CloneDir 'windows\focus.ps1')
        )
        'modules.bat' = @(
            (Join-Path $CloneDir 'bin\windows\modules.bat'),
            (Join-Path $CloneDir 'windows\modules.bat')
        )
        'modules.ps1' = @(
            (Join-Path $CloneDir 'bin\windows\modules.ps1'),
            (Join-Path $CloneDir 'windows\modules.ps1')
        )
    }

    foreach ($name in $fileMap.Keys) {
        $destination = Join-Path $PSScriptRoot $name
        if (Test-Path -LiteralPath $destination -PathType Leaf) { continue }
        foreach ($source in $fileMap[$name]) {
            if (Test-Path -LiteralPath $source -PathType Leaf) {
                [IO.File]::Copy($source, $destination, $false)
                break
            }
        }
    }
}

function Invoke-ElevatedUpdate([string]$TargetAction, [string]$TargetStagedJar) {
    $powerShell = Join-Path $PSHOME 'powershell.exe'
    $argParts = @(
        '-NoLogo',
        '-NoProfile',
        '-ExecutionPolicy', 'Bypass',
        '-File', ('"{0}"' -f $PSCommandPath),
        '-Action', $TargetAction
    )
    if ($TargetStagedJar) {
        $argParts += @('-StagedJar', ('"{0}"' -f $TargetStagedJar))
    }
    if ($NoRestart) {
        $argParts += '-NoRestart'
    }

    $process = Start-Process -FilePath $powerShell -ArgumentList ($argParts -join ' ') -Verb RunAs -Wait -PassThru
    exit $process.ExitCode
}

$ownsStagedJar = $false
$cloneDir = ''
$lock = $null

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
        exit 0
    }

    Test-FocusRuntimeRequirements

    if ($Action -eq 'rollback') {
        if (-not (Test-Path -LiteralPath $script:BackupJarPath -PathType Leaf)) {
            throw "No backup JAR found at $($script:BackupJarPath)."
        }
        Test-FocusJarArchive $script:BackupJarPath

        if (-not (Test-IsAdministrator)) {
            Invoke-ElevatedUpdate -TargetAction 'rollback' -TargetStagedJar ''
        }

        $lock = [IO.File]::Open("$($script:WrapperPath).bootstrap.lock", 'OpenOrCreate', 'ReadWrite', 'None')
        if (-not [IO.File]::Exists($script:WrapperPath)) { Install-FocusWrapper }

        $service = Get-FocusService
        if ($service) {
            Remove-FocusService $service
        } else {
            Stop-FocusPostgres
        }

        Write-Host "Restoring $($script:JarPath) from $($script:BackupJarPath)..."
        Publish-FocusJar -SourcePath $script:BackupJarPath
        Install-FocusService
        $service = Get-FocusService
        if (-not $service) { throw 'FocusTracker service installation failed.' }

        if (-not $NoRestart) {
            Set-FocusServiceState $service $true
        }

        $service.Refresh()
        Write-Output "$($script:ServiceName): $($service.Status)"
        if (-not $NoRestart) {
            $port = Get-FocusPort
            if (Wait-FocusHealth -Port $port -TimeoutSeconds 60) {
                Write-Host "Rollback completed. Focus is healthy at http://localhost:$port"
            } else {
                Write-Warning "Service is $($service.Status), but http://localhost:$port did not respond within 60s. Check bin\windows\logs\focus.log."
            }
        }
        exit 0
    }

    # Action: update
    if (-not $StagedJar) {
        $git = Get-Command git.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if (-not $git) { throw 'Install Git for Windows and add it to PATH, then run update.bat again.' }

        $cloneDir = Join-Path ([IO.Path]::GetTempPath()) ("focus-builds-{0}-{1}" -f $PID, [Guid]::NewGuid().ToString('N').Substring(0, 8))
        Write-Host "Cloning '$Branch' from $RepoUrl..."
        & $git.Source clone --branch $Branch --single-branch --depth 1 $RepoUrl $cloneDir
        if ($LASTEXITCODE -ne 0) {
            throw "Failed to clone branch '$Branch' from $RepoUrl (exit code $LASTEXITCODE)."
        }

        $resolvedJar = Resolve-BuildsJar -CloneDir $cloneDir
        Write-Host "Validating update JAR: $resolvedJar"
        Test-FocusJarArchive $resolvedJar
        Sync-MissingServiceFiles -CloneDir $cloneDir

        $binDir = Split-Path $script:JarPath -Parent
        [IO.Directory]::CreateDirectory($binDir) | Out-Null
        $StagedJar = "$($script:JarPath).$PID.staged.tmp"
        [IO.File]::Copy($resolvedJar, $StagedJar, $true)
        $ownsStagedJar = $true

        Remove-TempDirectory $cloneDir
        $cloneDir = ''
    } else {
        Test-FocusJarArchive $StagedJar
    }

    if (-not (Test-IsAdministrator)) {
        Invoke-ElevatedUpdate -TargetAction 'update' -TargetStagedJar $StagedJar
    }

    $lock = [IO.File]::Open("$($script:WrapperPath).bootstrap.lock", 'OpenOrCreate', 'ReadWrite', 'None')
    if (-not [IO.File]::Exists($script:WrapperPath)) { Install-FocusWrapper }

    $service = Get-FocusService
    if ($service) {
        Remove-FocusService $service
    } else {
        Stop-FocusPostgres
    }

    Write-Host "Installing updated Focus JAR to $($script:JarPath)..."
    Publish-FocusJar -SourcePath $StagedJar -CreateBackup

    Install-FocusService
    $service = Get-FocusService
    if (-not $service) { throw 'FocusTracker service installation failed.' }

    if (-not $NoRestart) {
        Set-FocusServiceState $service $true
    }

    $service.Refresh()
    Write-Output "$($script:ServiceName): $($service.Status)"

    if (-not $NoRestart) {
        $port = Get-FocusPort
        if (Wait-FocusHealth -Port $port -TimeoutSeconds 60) {
            Write-Host "Update completed. Focus is running and healthy at http://localhost:$port"
        } else {
            Write-Warning "Service is $($service.Status), but http://localhost:$port did not respond within 60s. Check bin\windows\logs\focus.log and bin\windows\logs\FocusService.err.log."
            Write-Host 'To revert to the previous JAR, run: update.bat rollback'
        }
    } else {
        Write-Host 'Update installed. Run focus.bat refresh or focus.bat start to launch.'
    }
} catch {
    [Console]::Error.WriteLine($_.Exception.Message)
    exit 1
} finally {
    if ($lock) { $lock.Dispose() }
    if ($cloneDir) { Remove-TempDirectory $cloneDir }
    if ($ownsStagedJar -and $StagedJar -and [IO.File]::Exists($StagedJar)) {
        try { [IO.File]::Delete($StagedJar) } catch {}
    }
}

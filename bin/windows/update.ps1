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

function Stop-ServiceForJarUpdate {
    $service = Get-FocusService
    if ($service) {
        $registration = Get-CimInstance -ClassName Win32_Service -Filter "Name='$($script:ServiceName)'"
        $actual = [Environment]::ExpandEnvironmentVariables($registration.PathName).Trim()
        $expected = [IO.Path]::GetFullPath($script:WrapperPath)
        if ($actual -ne $expected -and $actual -ne ('"{0}"' -f $expected)) {
            throw "FocusTracker points to another wrapper: $actual. Run the updater from the installed Focus directory."
        }
        Set-FocusServiceState $service $false
        $service.Dispose()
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
    } else {
        Test-FocusJarArchive $script:BackupJarPath
    }

    $lock = [IO.File]::Open("$($script:WrapperPath).bootstrap.lock", 'OpenOrCreate', 'ReadWrite', 'None')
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
        Publish-FocusJar -SourcePath $artifact -CreateBackup
    } else {
        Publish-FocusJar -SourcePath $script:BackupJarPath
    }
    $published = $true

    Install-FocusService
    $service = Get-FocusService
    if (-not $service) { throw 'FocusTracker service installation failed.' }

    Stop-FocusMaintenance $maintenance
    $maintenance = $null
    if ($NoRestart) {
        Write-Host 'JAR installed. Run focus.bat refresh to start Focus.'
        exit 0
    }

    Set-FocusServiceState $service $true
    if (-not (Wait-FocusHealth -Port $port -TimeoutSeconds 60)) {
        throw "Focus did not respond after starting on port $port. Check bin\windows\logs\focus.log."
    }
    Write-Host "Focus is running at http://localhost:$port."
} catch {
    Write-FocusErrorLog "Focus updater ($Action) failed: $($_.Exception.Message)"
    [Console]::Error.WriteLine($_.Exception.Message)
    if ($restoreRunningService -and -not $published) {
        Stop-FocusMaintenance $maintenance
        $maintenance = $null
        try {
            $service = Get-FocusService
            if ($service) {
                Set-FocusServiceState $service $true
                if (Wait-FocusHealth -Port $port -TimeoutSeconds 60) {
                    Write-Warning 'The update failed before installation. The previous Focus version is running again.'
                } else {
                    Write-Warning 'The previous Focus service started but did not pass its health check.'
                }
            }
        } catch {
            Write-Warning "Could not restart the previous Focus service: $($_.Exception.Message)"
        }
    }
    exit 1
} finally {
    Stop-FocusMaintenance $maintenance
    if ($lock) { $lock.Dispose() }
    if ($cloneDir) { Remove-TempDirectory $cloneDir }
}

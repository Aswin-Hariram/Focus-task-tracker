$script:ServiceName = 'FocusTracker'

function Set-FocusInstallationPaths([string]$WindowsDir) {
    $script:WindowsDir = $WindowsDir
    $script:WrapperPath = Join-Path $WindowsDir 'FocusService.exe'
    $script:RepoRoot = Split-Path (Split-Path $WindowsDir -Parent) -Parent
    $script:JarPath = Join-Path $script:RepoRoot 'bin\focus.jar'
    $script:BackupJarPath = Join-Path $script:RepoRoot 'bin\focus.jar.bak'
    $script:ConfigPath = Join-Path $WindowsDir 'FocusService.xml'
    $script:PostgresDataDir = Join-Path $script:RepoRoot 'productivity-app\postgres-data'
    $script:PostgresBackupDir = "$($script:PostgresDataDir).backups"
    $script:StorageDir = Join-Path $script:RepoRoot 'productivity-app\storage'
    $script:ArtifactPath = Join-Path $script:RepoRoot 'productivity-app\target\productivity-app-1.0.0-SNAPSHOT.jar'
    $script:ErrorLogPath = Join-Path $WindowsDir 'logs\error.log'
}

Set-FocusInstallationPaths $PSScriptRoot

function Write-FocusErrorLog([string]$Message) {
    try {
        [IO.Directory]::CreateDirectory((Split-Path -Parent $script:ErrorLogPath)) | Out-Null
        $entry = '[{0}] {1}{2}' -f [DateTimeOffset]::Now.ToString('o'), $Message, [Environment]::NewLine
        [IO.File]::AppendAllText($script:ErrorLogPath, $entry)
    } catch {
        [Console]::Error.WriteLine("Could not write $($script:ErrorLogPath): $($_.Exception.Message)")
    }
}

function Import-FocusUserEnvironment {
    # UAC elevation can drop User-scoped PATH entries and JAVA_HOME.
    $userPath = [Environment]::GetEnvironmentVariable('PATH', 'User')
    if ($userPath) {
        $existing = @($env:PATH -split ';' | Where-Object { $_ } | ForEach-Object { $_.TrimEnd('\').ToLowerInvariant() })
        $additions = [Collections.Generic.List[string]]::new()
        foreach ($segment in ($userPath -split ';')) {
            if (-not $segment -or [string]::IsNullOrWhiteSpace($segment)) { continue }
            $normalized = $segment.Trim().TrimEnd('\').ToLowerInvariant()
            if ($existing -notcontains $normalized) {
                $additions.Add($segment.Trim())
                $existing += $normalized
            }
        }
        if ($additions.Count -gt 0) {
            $env:PATH = ($env:PATH.TrimEnd(';') + ';' + ($additions -join ';')).Trim(';')
        }
    }
    if (-not $env:JAVA_HOME) {
        $userJavaHome = [Environment]::GetEnvironmentVariable('JAVA_HOME', 'User')
        if ($userJavaHome) { $env:JAVA_HOME = $userJavaHome }
    }
    if (-not $env:JAVA_HOME) {
        $machineJavaHome = [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Machine')
        if ($machineJavaHome) { $env:JAVA_HOME = $machineJavaHome }
    }
}

function Get-FocusTool([string]$CommandName, [string[]]$CandidatePaths) {
    Import-FocusUserEnvironment
    $cmd = Get-Command $CommandName -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) { return $cmd.Source }
    foreach ($pattern in $CandidatePaths) {
        if (-not $pattern) { continue }
        $resolved = Get-ChildItem -Path $pattern -File -ErrorAction SilentlyContinue | Sort-Object FullName -Descending | Select-Object -First 1
        if ($resolved) { return $resolved.FullName }
    }
    return $null
}

function Find-FocusGit {
    Get-FocusTool 'git.exe' @(
        "$env:ProgramFiles\Git\cmd\git.exe",
        "$env:LocalAppData\Programs\Git\cmd\git.exe"
    )
}

function Initialize-FocusGit {
    $git = Find-FocusGit
    if (-not $git) {
        $winget = Get-Command 'winget.exe' -CommandType Application -ErrorAction SilentlyContinue |
            Select-Object -First 1
        if (-not $winget) {
            throw 'Git is missing and Windows Package Manager is unavailable. Install Git for Windows or enable App Installer, then retry.'
        }
        Write-Host 'Installing Git for Windows.'
        & $winget.Source install --id Git.Git --exact --source winget --scope machine --silent `
            --disable-interactivity --accept-package-agreements --accept-source-agreements | Out-Host
        if ($LASTEXITCODE -ne 0) { throw "Git installation failed (winget exit code $LASTEXITCODE)." }
        $git = Find-FocusGit
        if (-not $git) { throw 'Windows Package Manager finished but Focus could not locate git.exe.' }
    }
    $env:PATH = "$(Split-Path -Parent $git);$env:PATH"
    return $git
}

function Initialize-FocusMaven {
    $version = '3.9.11'
    $base = Join-Path $env:ProgramFiles 'Focus Build Tools'
    $mavenHome = Join-Path $base "apache-maven-$version"
    $maven = Get-FocusTool 'mvn.cmd' @(
        (Join-Path $mavenHome 'bin\mvn.cmd'),
        "$env:ProgramFiles\Apache\maven*\bin\mvn.cmd",
        "$env:ProgramData\chocolatey\bin\mvn.cmd",
        "$env:LocalAppData\Programs\Apache\maven*\bin\mvn.cmd"
    )
    if (-not $maven) {
        Write-Host "Installing Apache Maven $version."
        $staging = Join-Path $base ([Guid]::NewGuid().ToString('N'))
        $archive = Join-Path $staging 'maven.zip'
        try {
            [void][IO.Directory]::CreateDirectory($staging)
            $uri = "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/$version/apache-maven-$version-bin.zip"
            Invoke-WebRequest -UseBasicParsing -Uri $uri -OutFile $archive -TimeoutSec 120
            $expected = '03e2d65d4483a3396980629f260e25cac0d8b6f7f2791e4dc20bc83f9514db8d0f05b0479e699a5f34679250c49c8e52e961262ded468a20de0be254d8207076'
            if ((Get-FileHash -LiteralPath $archive -Algorithm SHA512).Hash -ne $expected) {
                throw 'The Apache Maven download failed checksum verification.'
            }
            Expand-Archive -LiteralPath $archive -DestinationPath $staging
            $extracted = Join-Path $staging "apache-maven-$version"
            if (-not [IO.File]::Exists((Join-Path $extracted 'bin\mvn.cmd'))) {
                throw 'The Apache Maven archive is missing bin\mvn.cmd.'
            }
            $maven = Join-Path $mavenHome 'bin\mvn.cmd'
            try { [IO.Directory]::Move($extracted, $mavenHome) }
            catch { if (-not [IO.File]::Exists($maven)) { throw } }
        } finally {
            Remove-TempDirectory $staging
        }
    }
    $env:PATH = "$(Split-Path -Parent $maven);$env:PATH"
    return $maven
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

function Get-FocusJavaInfo([string]$JavaExecutable) {
    if (-not $JavaExecutable -or -not (Test-Path -LiteralPath $JavaExecutable -PathType Leaf)) {
        return $null
    }
    $resolved = (Resolve-Path -LiteralPath $JavaExecutable -ErrorAction SilentlyContinue)
    if (-not $resolved) { return $null }
    $path = $resolved.ProviderPath
    $previousPreference = $ErrorActionPreference
    $output = ''
    try {
        $ErrorActionPreference = 'Continue'
        $raw = & $path -XshowSettings:properties -version 2>&1
        $exitCode = $LASTEXITCODE
        if ($exitCode -ne 0) {
            $raw = & $path -version 2>&1
            $exitCode = $LASTEXITCODE
        }
        $output = ($raw | ForEach-Object { $_.ToString() }) -join "`n"
    } catch {
        return $null
    } finally {
        $ErrorActionPreference = $previousPreference
    }
    if ($exitCode -ne 0 -and -not $output) { return $null }

    $major = 0
    if ($output -match 'java\.specification\.version\s*=\s*([^\r\n]+)') {
        $spec = $Matches[1].Trim()
        if ($spec -match '^1\.(\d+)') { $major = [int]$Matches[1] }
        elseif ($spec -match '^(\d+)') { $major = [int]$Matches[1] }
    } elseif ($output -match 'version\s+"(\d+)(?:\.(\d+))?') {
        $first = [int]$Matches[1]
        if ($first -eq 1 -and $Matches[2]) { $major = [int]$Matches[2] } else { $major = $first }
    }
    if ($major -le 0) { return $null }

    $is64Bit = $true
    if ($output -match 'sun\.arch\.data\.model\s*=\s*(\d+)') {
        $is64Bit = ([int]$Matches[1]) -eq 64
    } elseif ($output -match '32-Bit' -and $output -notmatch '64-Bit') {
        $is64Bit = $false
    }

    $binDir = Split-Path -Parent $path
    $hasCompiler = Test-Path -LiteralPath (Join-Path $binDir 'javac.exe') -PathType Leaf
    [PSCustomObject]@{
        Path         = $path
        MajorVersion = $major
        Is64Bit      = $is64Bit
        HasCompiler  = $hasCompiler
    }
}

function Get-FocusJava([string]$ConfiguredExecutable, [switch]$RequireJdk) {
    Import-FocusUserEnvironment
    $candidates = [Collections.Generic.List[string]]::new()
    $seen = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)

    $addCandidate = {
        param([string]$CandidatePath)
        if (-not $CandidatePath) { return }
        $expanded = [Environment]::ExpandEnvironmentVariables($CandidatePath.Trim().Trim('"'))
        if (-not $expanded -or -not (Test-Path -LiteralPath $expanded -PathType Leaf)) { return }
        $resolved = (Resolve-Path -LiteralPath $expanded -ErrorAction SilentlyContinue)
        if ($resolved -and $seen.Add($resolved.ProviderPath)) {
            $candidates.Add($resolved.ProviderPath)
        }
    }

    foreach ($javaHome in @(
            $env:JAVA_HOME,
            [Environment]::GetEnvironmentVariable('JAVA_HOME', 'User'),
            [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Machine')
        )) {
        if ($javaHome) { & $addCandidate (Join-Path $javaHome 'bin\java.exe') }
    }

    if ($ConfiguredExecutable) { & $addCandidate $ConfiguredExecutable }

    foreach ($cmd in (Get-Command java.exe -CommandType Application -All -ErrorAction SilentlyContinue)) {
        & $addCandidate $cmd.Source
    }

    foreach ($root in @(
            $env:ProgramFiles,
            ${env:ProgramFiles(x86)},
            (Join-Path $env:LocalAppData 'Programs')
        )) {
        if (-not $root -or -not (Test-Path -LiteralPath $root)) { continue }
        foreach ($vendorDir in @('Eclipse Adoptium', 'Java', 'Microsoft', 'Amazon Corretto', 'Zulu', 'BellSoft', 'Semeru')) {
            $parent = Join-Path $root $vendorDir
            if (-not (Test-Path -LiteralPath $parent)) { continue }
            Get-ChildItem -LiteralPath $parent -Directory -ErrorAction SilentlyContinue |
                Sort-Object Name -Descending | ForEach-Object {
                    & $addCandidate (Join-Path $_.FullName 'bin\java.exe')
                }
        }
    }

    $inspected = [Collections.Generic.List[object]]::new()
    foreach ($candidate in $candidates) {
        $info = Get-FocusJavaInfo $candidate
        if ($info) { $inspected.Add($info) }
    }

    if ($inspected.Count -eq 0) {
        throw 'Java 17 JDK is not installed. Install a 64-bit Java 17 JDK, set JAVA_HOME, or specify java.exe in FocusService.xml.'
    }

    $require64Bit = [Environment]::Is64BitOperatingSystem
    $compatible = @($inspected | Where-Object {
        $_.MajorVersion -ge 17 -and
        (-not $require64Bit -or $_.Is64Bit) -and
        (-not $RequireJdk -or $_.HasCompiler)
    })

    if ($compatible.Count -eq 0) {
        $foundSummary = ($inspected | ForEach-Object {
            $kind = if ($_.HasCompiler) { 'JDK' } else { 'JRE' }
            $arch = if ($_.Is64Bit) { '64-bit' } else { '32-bit' }
            "Java $($_.MajorVersion) ($arch $kind) at $($_.Path)"
        }) -join '; '
        $requirement = if ($RequireJdk) { '64-bit Java 17+ JDK (with javac.exe)' } else { '64-bit Java 17+ runtime' }
        throw "Incompatible Java installation. Focus requires a $requirement (Java 17 recommended), but found: $foundSummary"
    }

    $preferred = $compatible |
        Sort-Object @{ Expression = { if ($_.MajorVersion -eq 17) { 0 } else { 1 } } },
                    @{ Expression = { if ($_.HasCompiler) { 0 } else { 1 } } },
                    @{ Expression = { $_.MajorVersion } } |
        Select-Object -First 1

    return $preferred.Path
}

function Build-FocusJarFromDirectory([string]$BuildRoot, [string]$ExpectedArtifact) {
    $maven = Initialize-FocusMaven

    $configuredJava = ''
    if (Test-Path -LiteralPath $script:ConfigPath -PathType Leaf) {
        [xml]$config = Get-Content -LiteralPath $script:ConfigPath -Raw
        $configuredJava = $config.service.executable
    }
    $java = Get-FocusJava $configuredJava -RequireJdk
    $javaBin = Split-Path $java -Parent
    $previousJavaHome = $env:JAVA_HOME
    $previousPath = $env:PATH
    $env:JAVA_HOME = Split-Path $javaBin -Parent
    $env:PATH = "$javaBin;$previousPath"

    Write-Host "Building the Windows Focus JAR using JDK at $($env:JAVA_HOME)."
    Push-Location -LiteralPath $BuildRoot
    try {
        $buildOutput = [Collections.Generic.List[string]]::new()
        # Windows PowerShell wraps redirected native stderr in error records.
        $ErrorActionPreference = 'Continue'
        & $maven -B -Pwindows-x64 -DskipTests clean package 2>&1 | ForEach-Object {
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
        $env:JAVA_HOME = $previousJavaHome
        $env:PATH = $previousPath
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

function Test-FocusPostgresCluster([string]$DataDirectory = $script:PostgresDataDir) {
    [IO.File]::Exists((Join-Path $DataDirectory 'PG_VERSION'))
}

function Copy-FocusDatabase([string]$Source, [string]$Destination) {
    if (-not (Test-FocusPostgresCluster $Source)) {
        throw "Could not verify a bundled PostgreSQL cluster at $Source."
    }
    $links = Get-ChildItem -LiteralPath $Source -Force -Attributes ReparsePoint
    $tablespaces = Get-ChildItem -LiteralPath (Join-Path $Source 'pg_tblspc') -Force -ErrorAction SilentlyContinue
    if ($links -or $tablespaces) { throw "Cannot snapshot PostgreSQL with relocated files or tablespaces at $Source." }
    Copy-FocusDirectory $Source $Destination @('/XF', 'postmaster.pid', 'epg-lock')
}

function Copy-FocusDirectory([string]$Source, [string]$Destination, [string[]]$Exclusions) {
    [IO.Directory]::CreateDirectory($Destination) | Out-Null
    # Use Windows' bundled copy tool even when an older Robocopy is on PATH.
    $robocopy = Join-Path ([Environment]::SystemDirectory) 'robocopy.exe'
    & $robocopy $Source $Destination /E /COPY:DAT /XJ /R:3 /W:2 @Exclusions | Out-Host
    $copyExitCode = $LASTEXITCODE
    if ($copyExitCode -ge 8) { throw "Could not copy $Source (Robocopy exit code $copyExitCode)." }
}

function Save-FocusSnapshot([string]$Destination, [switch]$IncludeStorage) {
    $hasJar = [IO.File]::Exists($script:JarPath)
    if ($hasJar) {
        Test-FocusJarArchive $script:JarPath
    } elseif ($IncludeStorage) {
        throw "JAR file not found: $($script:JarPath)"
    }

    $id = '{0}-{1}' -f [DateTime]::UtcNow.ToString('yyyyMMddHHmmssfffffff'), [Guid]::NewGuid().ToString('N')
    $snapshot = Join-Path $Destination $id
    $staging = "$snapshot.partial"
    try {
        [IO.Directory]::CreateDirectory($staging) | Out-Null
        if ($hasJar) {
            [IO.File]::Copy($script:JarPath, (Join-Path $staging 'focus.jar'))
        } else {
            [IO.File]::WriteAllText((Join-Path $staging 'no-prior-jar.marker'), '1')
        }

        $legacyDb = Join-Path $script:StorageDir 'postgres-data'
        $dbSource = if (Test-FocusPostgresCluster $script:PostgresDataDir) {
            $script:PostgresDataDir
        } elseif (Test-FocusPostgresCluster $legacyDb) {
            $legacyDb
        } else {
            $null
        }

        if ($dbSource) {
            Write-Host 'Backing up the stopped PostgreSQL database.'
            Copy-FocusDatabase $dbSource (Join-Path $staging 'postgres-data')
        } elseif ($IncludeStorage) {
            throw "Could not verify a bundled PostgreSQL cluster at $($script:PostgresDataDir)."
        } else {
            Write-Host 'No bundled PostgreSQL cluster present yet; recording schema-less snapshot.'
            [IO.File]::WriteAllText((Join-Path $staging 'no-embedded-db.marker'), '1')
        }

        foreach ($name in 'FocusService.xml', 'focus-modules.properties') {
            $configuration = Join-Path $script:WindowsDir $name
            if ([IO.File]::Exists($configuration)) {
                [IO.File]::Copy($configuration, (Join-Path $staging $name))
            }
        }
        if ($IncludeStorage -and [IO.Directory]::Exists($script:StorageDir)) {
            Copy-FocusDirectory $script:StorageDir (Join-Path $staging 'storage') @('/XD', (Join-Path $script:StorageDir 'postgres-data'))
        }

        [IO.Directory]::Move($staging, $snapshot)
        return $snapshot
    } finally {
        Remove-TempDirectory $staging
    }
}

function Prune-FocusSnapshots([string]$Destination, [string[]]$KeepNames, [int]$KeepCount = 5) {
    if (-not [IO.Directory]::Exists($Destination)) { return }
    $keepSet = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    foreach ($name in $KeepNames) {
        if ($name) { [void]$keepSet.Add($name) }
    }
    $snapshots = Get-ChildItem -LiteralPath $Destination -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -match '^\d{21}-[0-9a-f]{32}$' } |
        Sort-Object Name -Descending
    $index = 0
    foreach ($entry in $snapshots) {
        $index++
        if ($index -le $KeepCount -or $keepSet.Contains($entry.Name)) { continue }
        Remove-TempDirectory $entry.FullName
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

function Wait-FocusProcessExit([int]$ProcessId, [int]$TimeoutSeconds = 15) {
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $deadline) {
        if (-not (Get-Process -Id $ProcessId -ErrorAction SilentlyContinue)) { return $true }
        Start-Sleep -Milliseconds 250
    }
    return -not (Get-Process -Id $ProcessId -ErrorAction SilentlyContinue)
}

function Stop-FocusPostgres([string]$DataDirectory = $script:PostgresDataDir) {
    $pidFile = Join-Path $DataDirectory 'postmaster.pid'
    $expectedDir = [IO.Path]::GetFullPath($DataDirectory).TrimEnd('\', '/')
    if ([IO.File]::Exists($pidFile)) {
        try {
            $lines = [IO.File]::ReadAllLines($pidFile)
        } catch [IO.FileNotFoundException], [IO.DirectoryNotFoundException] {
            $lines = @()
        }
        $postgresPid = 0
        $startedAt = 0L
        $recordedDir = if ($lines.Length -ge 2) {
            try { [IO.Path]::GetFullPath($lines[1]).TrimEnd('\', '/') } catch { '' }
        } else { '' }

        if ($lines.Length -ge 3 -and [int]::TryParse($lines[0], [ref]$postgresPid) -and
            $postgresPid -gt 0 -and [long]::TryParse($lines[2], [ref]$startedAt) -and
            $recordedDir -eq $expectedDir) {
            $postgres = Get-Process -Id $postgresPid -ErrorAction SilentlyContinue
            if ($postgres -and $postgres.ProcessName -eq 'postgres') {
                $processStart = ([DateTimeOffset]$postgres.StartTime).ToUnixTimeSeconds()
                if ([Math]::Abs($processStart - $startedAt) -le 5) {
                    $pgCtl = Join-Path (Split-Path -Parent $postgres.Path) 'pg_ctl.exe'
                    Write-Host 'Stopping the PostgreSQL instance for this Focus checkout.'
                    & $pgCtl stop -D $DataDirectory -m fast -w -t 60
                    if ($LASTEXITCODE -ne 0 -and (Get-Process -Id $postgresPid -ErrorAction SilentlyContinue)) {
                        throw "Bundled PostgreSQL did not stop. See $pidFile."
                    }
                    [void](Wait-FocusProcessExit $postgresPid 15)
                    return
                }
            }
        }
    }

    # Check for any lingering postgres.exe referencing this exact data directory.
    $escaped = [regex]::Escape($expectedDir)
    $orphans = Get-CimInstance Win32_Process -Filter "Name='postgres.exe'" -ErrorAction SilentlyContinue |
        Where-Object { $_.CommandLine -and $_.CommandLine -match $escaped }
    foreach ($orphan in $orphans) {
        $pgCtl = Join-Path (Split-Path -Parent $orphan.ExecutablePath) 'pg_ctl.exe'
        if (Test-Path -LiteralPath $pgCtl -PathType Leaf) {
            Write-Host "Stopping orphaned PostgreSQL process $($orphan.ProcessId) for $expectedDir."
            & $pgCtl stop -D $DataDirectory -m fast -w -t 60
            [void](Wait-FocusProcessExit ([int]$orphan.ProcessId) 15)
        }
    }

    if ([IO.File]::Exists($pidFile)) {
        try { [IO.File]::Delete($pidFile) } catch {}
    }
}

function Set-FocusServiceState([System.ServiceProcess.ServiceController]$Service, [bool]$Running) {
    $wait = [TimeSpan]::FromSeconds(90)
    $Service.Refresh()
    if ($Service.Status -eq 'StartPending') { $Service.WaitForStatus('Running', $wait) }
    if ($Service.Status -eq 'StopPending') { $Service.WaitForStatus('Stopped', $wait) }

    if ($Running -and $Service.Status -ne 'Running') {
        Start-Service -InputObject $Service
        $Service.WaitForStatus('Running', $wait)
        try {
            $tray = Get-ScheduledTask -TaskName 'FocusTracker-Tray' -ErrorAction SilentlyContinue
            if ($tray.State -eq 'Ready') { $tray | Start-ScheduledTask }
        } catch {
            Write-Warning "Could not start the Focus tray in this session: $($_.Exception.Message)"
        }
    } elseif (-not $Running -and $Service.Status -ne 'Stopped') {
        Stop-Service -InputObject $Service
        $Service.WaitForStatus('Stopped', $wait)
    }
}

function Get-FocusRegisteredWrapperPath {
    $registration = Get-CimInstance -ClassName Win32_Service -Filter "Name='$($script:ServiceName)'"
    if (-not $registration) { return }
    $command = [Environment]::ExpandEnvironmentVariables($registration.PathName).Trim()
    $path = if ($command -match '^"([^"]+)"$') { $Matches[1] } else { $command }
    if ($path -notmatch '^(?:[A-Z]:[\\/]|\\\\)' -or $path -notmatch '[\\/]bin[\\/]windows[\\/]FocusService\.exe$' -or $path.Contains('"')) {
        throw "Unexpected FocusTracker service command: $command."
    }
    return [IO.Path]::GetFullPath($path)
}

function Assert-FocusServiceCheckout {
    $actual = Get-FocusRegisteredWrapperPath
    $expected = [IO.Path]::GetFullPath($script:WrapperPath)
    if ($actual -ne $expected) {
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
    $directories += @(Get-ChildItem -LiteralPath (Split-Path -Parent $script:PostgresDataDir) -Directory -Filter 'postgres-data.restore-*' -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -match '^postgres-data\.restore-[0-9a-f]{32}$' } |
        ForEach-Object { $_.FullName })

    foreach ($directory in $directories) {
        if ([IO.Directory]::Exists($directory)) { [IO.Directory]::Delete($directory, $true) }
    }
    Unregister-ScheduledTask -TaskName 'FocusTracker-OpenWorkspace' -Confirm:$false -ErrorAction SilentlyContinue
    Unregister-ScheduledTask -TaskName 'FocusTracker-Update' -Confirm:$false -ErrorAction SilentlyContinue
    Stop-ScheduledTask -TaskName 'FocusTracker-Tray' -ErrorAction SilentlyContinue
    Unregister-ScheduledTask -TaskName 'FocusTracker-Tray' -Confirm:$false -ErrorAction SilentlyContinue
    [IO.File]::Delete((Join-Path $script:WindowsDir 'focus-open-workspace.generated.ps1'))
    $modules = Join-Path $script:WindowsDir 'focus-modules.properties'
    foreach ($file in @($script:JarPath, $script:BackupJarPath, $script:WrapperPath, $modules)) {
        [IO.File]::Delete($file)
    }
}

function Grant-FocusServiceReadAccess([string]$Path, [switch]$DirectoryTree) {
    if (-not $Path -or -not (Test-Path -LiteralPath $Path)) { return }
    $rule = if ($DirectoryTree) { '*S-1-5-19:(OI)(CI)RX' } else { '*S-1-5-19:RX' }
    & icacls.exe $Path /grant $rule /Q | Out-Null
}

function Get-FocusDesktopConfiguration {
    $userSid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    $documents = [Environment]::GetFolderPath([Environment+SpecialFolder]::MyDocuments, [Environment+SpecialFolderOption]::DoNotVerify)
    if (-not $documents) { throw 'Windows could not locate your Documents folder.' }
    $desktop = @{ Sid = $userSid; Documents = $documents } | ConvertTo-Json -Compress
    return [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($desktop))
}

function Get-FocusServiceBackupDirectory([string]$DesktopConfiguration) {
    $documents = ''
    if (Test-Path -LiteralPath $script:ConfigPath -PathType Leaf) {
        [xml]$config = Get-Content -LiteralPath $script:ConfigPath -Raw
        $location = $config.SelectSingleNode('/service/env[@name="APP_STORAGE_DEFAULT_LOCATION"]')
        if ($location) { $documents = $location.GetAttribute('value') }
    }
    if (-not $documents) {
        $desktop = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($DesktopConfiguration)) | ConvertFrom-Json
        $documents = $desktop.Documents
    }
    return (Join-Path $documents 'focus\Backups\Windows Service')
}

function Register-FocusWorkspaceOpener([string]$UserSid) {
    $scheduler = New-Object -ComObject 'Schedule.Service'
    $scheduler.Connect()
    $task = $scheduler.NewTask(0)
    $task.RegistrationInfo.Description = 'Open a Focus workspace folder in File Explorer.'
    $task.Principal.UserId = $UserSid
    $task.Principal.LogonType = 3 # Existing interactive session
    $task.Principal.RunLevel = 0
    $task.Settings.DisallowStartIfOnBatteries = $false
    $task.Settings.StopIfGoingOnBatteries = $false
    $task.Settings.ExecutionTimeLimit = 'PT1M'
    $action = $task.Actions.Create(0)
    $action.Path = Join-Path $PSHOME 'powershell.exe'
    $scriptPath = Join-Path $script:WindowsDir 'focus-open-workspace.generated.ps1'
    $opener = @'
param([Parameter(Mandatory = $true)][string]$EncodedFolder)

$ErrorActionPreference = 'Stop'
$folder = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($EncodedFolder))
if ($folder -notmatch '^[A-Za-z]:\\' -or $folder.Contains('"') -or -not [IO.Directory]::Exists($folder)) {
    throw 'The workspace folder is unavailable in this Windows session.'
}
$explorer = Join-Path $env:SystemRoot 'explorer.exe'
Start-Process -FilePath $explorer -ArgumentList ('"{0}"' -f $folder)
'@
    [IO.File]::WriteAllText($scriptPath, $opener)
    $action.Arguments = '-NoProfile -NonInteractive -WindowStyle Hidden -ExecutionPolicy Bypass -File "{0}" "$(Arg0)"' -f $scriptPath
    # LocalService may run this task but cannot change its action or principal.
    $permissions = "D:(A;;GA;;;SY)(A;;GA;;;BA)(A;;GRGX;;;LS)(A;;GRGX;;;${UserSid})"
    [void]$scheduler.GetFolder('\').RegisterTaskDefinition('FocusTracker-OpenWorkspace', $task, 6, $UserSid, $null, 3, $permissions)
}

function Register-FocusDesktopUpdater([string]$UserSid) {
    $scheduler = New-Object -ComObject 'Schedule.Service'
    $scheduler.Connect()
    $task = $scheduler.NewTask(0)
    $task.RegistrationInfo.Description = 'Run the Focus updater in the signed-in Windows session.'
    $task.Principal.UserId = $UserSid
    $task.Principal.LogonType = 3
    $task.Principal.RunLevel = 0
    $task.Settings.DisallowStartIfOnBatteries = $false
    $task.Settings.StopIfGoingOnBatteries = $false
    $task.Settings.ExecutionTimeLimit = 'PT0S'
    $action = $task.Actions.Create(0)
    $action.Path = Join-Path $PSHOME 'powershell.exe'
    $action.WorkingDirectory = $script:RepoRoot
    $updater = Join-Path $script:WindowsDir 'update.ps1'
    $action.Arguments = '-NoProfile -ExecutionPolicy Bypass -File "{0}" update' -f $updater
    $permissions = "D:(A;;GA;;;SY)(A;;GA;;;BA)(A;;GRGX;;;LS)(A;;GRGX;;;${UserSid})"
    [void]$scheduler.GetFolder('\').RegisterTaskDefinition('FocusTracker-Update', $task, 6, $UserSid, $null, 3, $permissions)
}

function Register-FocusTray([string]$UserSid, [string]$JavaPath) {
    $scheduler = New-Object -ComObject 'Schedule.Service'
    $scheduler.Connect()
    $task = $scheduler.NewTask(0)
    $task.RegistrationInfo.Description = 'Show the Focus tray menu when the workspace owner signs in.'
    $task.Principal.UserId = $UserSid
    $task.Principal.LogonType = 3
    $task.Principal.RunLevel = 0
    $task.Settings.DisallowStartIfOnBatteries = $false
    $task.Settings.StopIfGoingOnBatteries = $false
    $task.Settings.ExecutionTimeLimit = 'PT0S'
    $trigger = $task.Triggers.Create(9) # Logon
    $trigger.UserId = $UserSid
    $action = $task.Actions.Create(0)
    $action.Path = Join-Path (Split-Path -Parent $JavaPath) 'javaw.exe'
    $action.WorkingDirectory = $script:RepoRoot
    $source = Join-Path $script:RepoRoot 'bin\desktop\FocusTray.java'
    $logo = Join-Path $script:RepoRoot 'productivity-framework\src\main\resources\static\favicon-32x32.png'
    # The update can run this installer from the fetched checkout before it syncs local scripts.
    $releaseSource = Join-Path $PSScriptRoot '..\desktop\FocusTray.java'
    if (-not [IO.File]::Exists($source) -and [IO.File]::Exists($releaseSource)) {
        [void][IO.Directory]::CreateDirectory((Split-Path -Parent $source))
        [IO.File]::Copy($releaseSource, $source, $false)
    }
    $controller = Join-Path $script:WindowsDir 'focus.ps1'
    $powerShell = Join-Path $PSHOME 'powershell.exe'
    $action.Arguments = '"-Dfocus.tray.icon={4}" "{0}" http://localhost:{1} "{2}" -NoProfile -ExecutionPolicy Bypass -File "{3}"' -f
        $source, (Get-FocusPort), $powerShell, $controller, $logo
    $permissions = "D:(A;;GA;;;SY)(A;;GA;;;BA)(A;;GRGX;;;LS)(A;;GRGX;;;${UserSid})"
    $registration = $scheduler.GetFolder('\').RegisterTaskDefinition('FocusTracker-Tray', $task, 6, $UserSid, $null, 3, $permissions)
    # A fetched release registers the task before the updater publishes its desktop files.
    # Sync-FocusCheckoutScripts starts it after the new Java source is in place.
    $installedScripts = [IO.Path]::GetFullPath($script:WindowsDir)
    $runningScripts = [IO.Path]::GetFullPath($PSScriptRoot)
    if ($runningScripts -ieq $installedScripts -and [IO.File]::Exists($source)) {
        try {
            if ($registration.State -eq 4) { $registration.Stop(0) }
            [void]$registration.Run($null)
        }
        catch { Write-Warning "Could not start the Focus tray in this session: $($_.Exception.Message)" }
    }
}

function Set-FocusWorkspaceDefaults([xml]$Config, [string]$DesktopConfiguration, [string]$WorkspaceDocuments) {
    $desktop = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($DesktopConfiguration)) | ConvertFrom-Json
    $location = $Config.SelectSingleNode('/service/env[@name="APP_STORAGE_DEFAULT_LOCATION"]')
    if (-not $location) {
        $location = $Config.CreateElement('env')
        $location.SetAttribute('name', 'APP_STORAGE_DEFAULT_LOCATION')
        $location.SetAttribute('value', $desktop.Documents)
        [void]$Config.DocumentElement.AppendChild($location)
    }
    if ($WorkspaceDocuments) {
        $location.SetAttribute('value', [IO.Path]::GetFullPath($WorkspaceDocuments))
    }
    $owner = $Config.SelectSingleNode('/service/env[@name="FOCUS_DESKTOP_SID"]')
    if (-not $owner) {
        $owner = $Config.CreateElement('env')
        $owner.SetAttribute('name', 'FOCUS_DESKTOP_SID')
        $owner.SetAttribute('value', $desktop.Sid)
        [void]$Config.DocumentElement.AppendChild($owner)
    }
    $userSid = [Security.Principal.SecurityIdentifier]::new($owner.GetAttribute('value')).Value
    $documents = $location.GetAttribute('value')
    if ($documents -notmatch '^[A-Za-z]:\\') {
        throw 'The Windows service requires a local folder for the default Focus workspace.'
    }
    $focusDirectory = Join-Path $documents 'focus'
    [IO.Directory]::CreateDirectory($focusDirectory) | Out-Null
    if ((Get-Item -LiteralPath $focusDirectory -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) {
        throw "The default Focus folder cannot be a link: $focusDirectory"
    }
    # Java checks the base directory before it writes under focus. Do not grant access to other Documents files.
    & icacls.exe $documents /grant '*S-1-5-19:(RA,X)' /Q | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Could not grant Focus permission to reach $focusDirectory." }
    & icacls.exe $focusDirectory /grant '*S-1-5-19:(OI)(CI)M' "*${userSid}:(OI)(CI)M" /Q | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Could not grant Focus access to $focusDirectory." }

    Register-FocusWorkspaceOpener $userSid
    Register-FocusDesktopUpdater $userSid
}

function Install-FocusService([string]$DesktopConfiguration = (Get-FocusDesktopConfiguration), [string]$WorkspaceDocuments) {
    if (-not (Test-Path -LiteralPath $script:ConfigPath -PathType Leaf)) {
        throw "Missing service configuration: $($script:ConfigPath)"
    }

    [xml]$config = Get-Content -LiteralPath $script:ConfigPath -Raw
    $java = Get-FocusJava $config.service.executable
    $resolvedJava = (Resolve-Path -LiteralPath $java).ProviderPath
    $machineJavaHome = [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Machine')
    $machineJava = if ($machineJavaHome) { Join-Path $machineJavaHome 'bin\java.exe' } else { '' }
    $machineJavaResolved = if ($machineJava -and (Test-Path -LiteralPath $machineJava -PathType Leaf)) {
        (Resolve-Path -LiteralPath $machineJava).ProviderPath
    } else { '' }

    $targetExecutable = if ($machineJavaResolved -and $machineJavaResolved -eq $resolvedJava) {
        '%JAVA_HOME%\bin\java.exe'
    } else {
        $resolvedJava
    }
    $config.service.executable = $targetExecutable
    Set-FocusWorkspaceDefaults $config $DesktopConfiguration $WorkspaceDocuments
    $config.Save($script:ConfigPath)
    $desktopOwner = $config.SelectSingleNode('/service/env[@name="FOCUS_DESKTOP_SID"]').GetAttribute('value')
    try { Register-FocusTray $desktopOwner $resolvedJava }
    catch { Write-Warning "Could not register Focus tray startup: $($_.Exception.Message)" }

    foreach ($relativePath in 'logs', '..\..\productivity-app\storage', '..\..\productivity-app\postgres-data') {
        $directory = Join-Path $script:WindowsDir $relativePath
        [IO.Directory]::CreateDirectory($directory) | Out-Null
        & icacls.exe $directory /grant '*S-1-5-19:(OI)(CI)M' /T /Q | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Could not grant LocalService access to $directory." }
    }

    # Ensure LocalService can read bin\, FocusService.xml, focus.jar, and the JDK when cloned inside a user profile.
    Grant-FocusServiceReadAccess (Split-Path $script:JarPath -Parent)
    Grant-FocusServiceReadAccess $script:JarPath
    Grant-FocusServiceReadAccess $script:WindowsDir -DirectoryTree
    Grant-FocusServiceReadAccess (Split-Path (Split-Path $resolvedJava -Parent) -Parent) -DirectoryTree

    if (-not (Get-FocusService)) {
        Invoke-FocusWrapper 'install'
    }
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

function Wait-FocusPortFree([int]$Port, [int]$TimeoutSeconds = 15) {
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $deadline) {
        try {
            $listeners = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners()
            if (-not ($listeners | Where-Object { $_.Port -eq $Port })) { return $true }
        } catch {
            return $true
        }
        Start-Sleep -Milliseconds 250
    }
    return $false
}

function Clear-FocusDefaultPort([int]$Port = (Get-FocusPort)) {
    if ($Port -ne 8484 -or (Wait-FocusPortFree -Port $Port -TimeoutSeconds 2)) { return }

    $listeners = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue |
        Where-Object { $_.OwningProcess -gt 4 -and $_.OwningProcess -ne $PID } |
        Select-Object -ExpandProperty OwningProcess -Unique
    foreach ($listenerId in $listeners) {
        Write-Host "Stopping process $listenerId listening on TCP port $Port."
        Stop-Process -Id $listenerId -Force -ErrorAction SilentlyContinue
    }
    if (-not (Wait-FocusPortFree -Port $Port -TimeoutSeconds 5)) {
        throw "Port $Port is still occupied. Check the listener and your permissions."
    }
}

function Wait-FocusHealth([int]$Port = (Get-FocusPort), [int]$TimeoutSeconds = 120) {
    Write-Host "Verifying Focus health at http://127.0.0.1:$Port..."
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $deadline) {
        foreach ($path in '/login', '/dashboard', '/') {
            try {
                $response = Invoke-WebRequest -UseBasicParsing -Uri "http://127.0.0.1:$Port$path" -TimeoutSec 5
                if ($response.StatusCode -ge 200 -and $response.StatusCode -lt 400) {
                    return $true
                }
            } catch {
                # Service may still be starting PostgreSQL, migrating Flyway schemas, or warming Spring context.
            }
        }
        Start-Sleep -Seconds 2
    }
    return $false
}

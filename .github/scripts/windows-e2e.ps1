$ErrorActionPreference = 'Stop'

function Invoke-FocusCommand([string[]]$Arguments) {
  & '.\focus.bat' @Arguments
  if ($LASTEXITCODE -ne 0) {
    throw "focus.bat $Arguments failed with exit code $LASTEXITCODE."
  }
}

function Wait-ForDashboard($Session = $null) {
  for ($attempt = 0; $attempt -lt 60; $attempt++) {
    $response = $null
    try {
      $params = @{
        UseBasicParsing = $true
        Uri             = 'http://127.0.0.1:8484/dashboard'
        TimeoutSec      = 5
      }
      if ($Session) { $params.WebSession = $Session }
      $response = Invoke-WebRequest @params
    } catch {
      Start-Sleep -Seconds 2
      continue
    }
    if ($response.StatusCode -eq 200) {
      $expected = if ($Session) { '/dashboard' } else { '/login' }
      if ($response.BaseResponse.ResponseUri.AbsolutePath -eq $expected) { return }
    }
    Start-Sleep -Seconds 2
  }
  throw 'Focus did not serve the dashboard after starting the service.'
}

function Invoke-FixtureGit([string[]]$Arguments) {
  & git.exe @Arguments
  if ($LASTEXITCODE -ne 0) { throw "Git fixture command failed: git $Arguments" }
}

function Save-FixtureCommit([string]$Message) {
  Invoke-FixtureGit @('-C', $sourceRepo, 'add', '--all')
  Invoke-FixtureGit @('-C', $sourceRepo, '-c', 'user.name=Focus Windows CI', '-c', 'user.email=windows-ci@example.invalid', 'commit', '-m', $Message)
}

function Invoke-ExpectedUpdateFailure([string]$Branch) {
  $ErrorActionPreference = 'Continue'
  & '.\focus.bat' update --repo $sourceRepo --branch $Branch
  if ($LASTEXITCODE -ne 1) { throw "Expected the $Branch update to exit with status 1, got $LASTEXITCODE." }
}

function Assert-TaskAvailable {
  $response = Invoke-WebRequest -UseBasicParsing -Uri $taskUri -WebSession $session -TimeoutSec 10
  if ($response.BaseResponse.ResponseUri.AbsolutePath -ne $taskUri.AbsolutePath -or $response.Content -notmatch $taskName) {
    throw 'The saved task is missing after restarting Focus.'
  }
  $file = Invoke-WebRequest -UseBasicParsing -Uri $attachmentUri -WebSession $session -TimeoutSec 10
  $content = if ($file.Content -is [byte[]]) { [Text.Encoding]::UTF8.GetString($file.Content) } else { $file.Content }
  if ($content.Trim() -ne $attachmentText) { throw 'The saved attachment could not be downloaded intact.' }
}

function Initialize-DatabaseProbe {
  $archive = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath '.\bin\focus.jar').Path)
  try {
    $driver = $archive.Entries | Where-Object FullName -Match '^BOOT-INF/lib/postgresql-[^/]+\.jar$' | Select-Object -First 1
    if (-not $driver) { throw 'The built Windows JAR is missing the PostgreSQL JDBC driver.' }
    [IO.Compression.ZipFileExtensions]::ExtractToFile($driver, $jdbcDriver, $true)
  } finally {
    $archive.Dispose()
  }
  @'
import java.sql.DriverManager;

class WindowsDatabaseProbe {
    public static void main(String[] args) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:5436/postgres", "postgres", "");
             var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT to_regclass('public.focus_ci_windows_update') IS NOT NULL")) {
            if (!result.next() || result.getBoolean(1) != Boolean.parseBoolean(args[0])) {
                throw new IllegalStateException("Expected the CI migration table to exist: " + args[0]);
            }
        }
    }
}
'@ | Set-Content -LiteralPath $databaseProbe -Encoding Ascii
}

function Assert-MigrationState([bool]$Applied) {
  & java.exe -cp $jdbcDriver $databaseProbe ($Applied.ToString())
  if ($LASTEXITCODE -ne 0) { throw 'Unexpected database schema after running the updater.' }
}

function Assert-RecoveredApplication {
  Wait-ForDashboard $session
  if ((Get-FileHash -LiteralPath '.\bin\focus.jar').Hash -ne $previousHash) {
    throw 'The updater did not restore the previous JAR after failure.'
  }
  Assert-MigrationState $false
  Assert-TaskAvailable
}

Write-Host 'Testing clean installation and service replacement'
Invoke-FocusCommand @('install')
Wait-ForDashboard
$pidFile = '.\productivity-app\postgres-data\postmaster.pid'
$oldPostgres = Get-Content -LiteralPath $pidFile
if ($oldPostgres[3] -ne '5436') { throw 'Expected bundled PostgreSQL on port 5436.' }
Invoke-FocusCommand @('start')
Wait-ForDashboard
$newPostgres = Get-Content -LiteralPath $pidFile
if ($newPostgres[0] -eq $oldPostgres[0] -or $newPostgres[3] -ne '5436') {
  throw 'The replacement service did not start a new PostgreSQL process on port 5436.'
}
Write-Host 'Testing workspace registration, task creation, attachments, and Excel export'
$registerPage = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:8484/register' -SessionVariable session -TimeoutSec 10
if ($registerPage.Content -notmatch 'name="_csrf"\s+value="([^"]+)"') {
  throw 'Registration page did not include a CSRF token.'
}
Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:8484/register' -WebSession $session -Method Post -Body @{
  _csrf           = $Matches[1]
  fullName        = 'Focus CI'
  email           = 'ci@example.com'
  password        = 'FocusCi123'
  confirmPassword = 'FocusCi123'
} -TimeoutSec 10 | Out-Null
$jwtCookie = $session.Cookies.GetCookies('http://127.0.0.1:8484')['FOCUS_JWT']
if (-not $jwtCookie -or -not $jwtCookie.Value) {
  throw 'Registration did not issue a workspace JWT cookie.'
}
$board = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:8484/board' -WebSession $session -TimeoutSec 10
if ($board.BaseResponse.ResponseUri.AbsolutePath -ne '/board') {
  throw "Expected /board to render when authenticated, got $($board.BaseResponse.ResponseUri.AbsolutePath)."
}
$settings = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:8484/settings' -WebSession $session -TimeoutSec 10
if ($settings.BaseResponse.ResponseUri.AbsolutePath -ne '/settings') {
  throw "Expected /settings to render when authenticated, got $($settings.BaseResponse.ResponseUri.AbsolutePath)."
}
$folderInput = [regex]::Match($settings.Content, '<input\b[^>]*\bid="workspaceFolderInput"[^>]*>').Value
$folderValue = [regex]::Match($folderInput, '\svalue="([^"]+)"').Groups[1].Value
if ($folderInput -notmatch '\sreadonly\b' -or
    $folderValue -notmatch '\\focus\\Users\\Focus CI \[[0-9a-f-]{36}\]$' -or
    $settings.Content -match 'id="chooseWorkspaceFolder"') {
  throw 'Expected the private Focus CI workspace path in a read-only field and no native folder picker.'
}
$taskForm = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:8484/tasks/new' -WebSession $session -TimeoutSec 10
$csrf = [regex]::Match($taskForm.Content, 'name="_csrf"\s+value="([^"]+)"')
if (-not $csrf.Success) { throw 'The new task form did not include a CSRF token.' }
$category = Invoke-RestMethod -UseBasicParsing -Uri 'http://127.0.0.1:8484/categories/quick-create' -WebSession $session `
  -Method Post -ContentType 'application/json' -Headers @{ 'X-CSRF-TOKEN' = $csrf.Groups[1].Value } `
  -Body '{"name":"Windows CI","color":"#336699"}' -TimeoutSec 10
if (-not $category.id) { throw 'The task category was not created.' }
$taskName = 'Windows CI persistent task'
$task = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:8484/tasks/save' -WebSession $session -Method Post -Body @{
  _csrf = $csrf.Groups[1].Value
  name = $taskName
  plannedDate = (Get-Date -Format yyyy-MM-dd)
  priority = 'MEDIUM'
  categoryId = $category.id
} -TimeoutSec 10
$taskUri = $task.BaseResponse.ResponseUri
if ($taskUri.AbsolutePath -notmatch '^/tasks/[0-9]+$' -or $task.Content -notmatch $taskName) {
  throw 'The new task was not persisted.'
}
$attachmentName = 'focus-ci-attachment.txt'
$attachmentPath = Join-Path $env:RUNNER_TEMP $attachmentName
$attachmentText = 'Windows CI attachment contents'
Set-Content -LiteralPath $attachmentPath -Value $attachmentText -Encoding Ascii
$cookies = $session.Cookies.GetCookieHeader($taskUri)
$upload = & curl.exe --fail --silent --show-error --max-time 15 --cookie $cookies `
  --header 'X-Requested-With: XMLHttpRequest' --header "X-CSRF-TOKEN: $($csrf.Groups[1].Value)" `
  --form "files=@$attachmentPath" "$taskUri/attachments"
if ($LASTEXITCODE -ne 0 -or -not ($upload | ConvertFrom-Json).success) { throw 'The attachment upload failed.' }
$task = Invoke-WebRequest -UseBasicParsing -Uri $taskUri -WebSession $session -TimeoutSec 10
$download = [regex]::Match($task.Content, ('href="({0}/attachments/\d+)"' -f [regex]::Escape($taskUri.AbsolutePath)))
if (-not $download.Success) { throw 'The task page is missing the attachment download link.' }
$attachmentUri = [uri]::new($taskUri, $download.Groups[1].Value)
Assert-TaskAvailable
$export = Join-Path $env:RUNNER_TEMP 'focus-tasks.xlsx'
Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:8484/settings/data/tasks.xlsx' -WebSession $session -TimeoutSec 10 -OutFile $export
Add-Type -AssemblyName System.IO.Compression.FileSystem
$workbook = [IO.Compression.ZipFile]::OpenRead($export)
try {
  if (-not $workbook.GetEntry('xl/workbook.xml')) { throw 'The Excel export is missing its workbook.' }
} finally {
  $workbook.Dispose()
}

Write-Host 'Preparing isolated update fixtures'
Invoke-FocusCommand @('update', 'help')
$sourceRepo = Join-Path $env:RUNNER_TEMP 'Focus update fixtures'
Invoke-FixtureGit @('clone', '--no-local', (Get-Location).Path, $sourceRepo)
Invoke-FixtureGit @('-C', $sourceRepo, 'switch', '-c', 'focus-ci-source-update')
$migrations = Join-Path $sourceRepo 'productivity-app\src\main\resources\db\migration'
$migration = Join-Path $migrations 'V999900__windows_ci_update.sql'
Set-Content -LiteralPath $migration -Value 'CREATE TABLE focus_ci_windows_update (id integer PRIMARY KEY);' -Encoding Ascii
$maintenanceHtml = Join-Path $sourceRepo 'productivity-app\src\main\resources\static\maintenance.html'
Add-Content -LiteralPath $maintenanceHtml -Value '<!-- WINDOWS_CI_FETCHED_PAGE -->' -Encoding Ascii
$releaseServiceSetup = Join-Path $sourceRepo 'bin\windows\service-common.ps1'
$releaseSetupText = [IO.File]::ReadAllText($releaseServiceSetup).Replace(
  'Open a Focus workspace folder in File Explorer.', 'WINDOWS_CI_FETCHED_SERVICE_SETUP')
[IO.File]::WriteAllText($releaseServiceSetup, $releaseSetupText)
Save-FixtureCommit 'Add a PostgreSQL migration and release setup markers'

Invoke-FixtureGit @('-C', $sourceRepo, 'switch', '-c', 'focus-ci-migration-failure')
Set-Content -LiteralPath (Join-Path $migrations 'V999901__windows_ci_migration_failure.sql') -Value 'SELECT 1 / 0;' -Encoding Ascii
Save-FixtureCommit 'Add an intentionally failing migration'

Invoke-FixtureGit @('-C', $sourceRepo, 'switch', '-c', 'focus-ci-build-failure')
Set-Content -LiteralPath (Join-Path $sourceRepo 'productivity-app\src\main\java\WindowsCiBrokenBuild.java') -Value 'intentional compile failure' -Encoding Ascii
Save-FixtureCommit 'Add an intentionally failing build'

$previousHash = (Get-FileHash -LiteralPath '.\bin\focus.jar').Hash
$dataDirectoryBefore = (Get-Content -LiteralPath $pidFile)[1]
$attachmentHash = (Get-FileHash -LiteralPath $attachmentPath).Hash
$storedAttachment = Get-ChildItem -LiteralPath '.\productivity-app\storage' -Recurse -File -Filter '*.txt' |
  Where-Object { (Get-FileHash -LiteralPath $_.FullName).Hash -eq $attachmentHash } | Select-Object -First 1
if (-not $storedAttachment) { throw 'The uploaded attachment is missing from local storage.' }

Write-Host 'Testing standalone backup and service restart'
Invoke-FocusCommand @('backup')
Wait-ForDashboard $session
Assert-TaskAvailable
[xml]$serviceConfig = Get-Content -LiteralPath '.\bin\windows\FocusService.xml' -Raw
$documents = [Environment]::GetFolderPath([Environment+SpecialFolder]::MyDocuments)
$defaultStorage = $serviceConfig.SelectSingleNode('/service/env[@name="APP_STORAGE_DEFAULT_LOCATION"]').GetAttribute('value')
if ($defaultStorage -ne $documents) { throw 'Focus did not use the Documents folder for the Windows account.' }
$backupRoot = Join-Path $documents 'focus\Backups\Windows Service'
$backup = Get-ChildItem -LiteralPath $backupRoot -Directory | Sort-Object Name -Descending | Select-Object -First 1
if (-not $backup -or $backup.Name -like '*.partial' -or
    -not (Test-Path -LiteralPath (Join-Path $backup.FullName 'postgres-data\PG_VERSION')) -or
    (Get-FileHash -LiteralPath (Join-Path $backup.FullName 'focus.jar')).Hash -ne $previousHash) {
  throw 'The standalone backup is missing the database or the matching JAR.'
}
$backupAttachment = Get-ChildItem -LiteralPath (Join-Path $backup.FullName 'storage') -Recurse -File -Filter $storedAttachment.Name |
  Where-Object { (Get-FileHash -LiteralPath $_.FullName).Hash -eq $attachmentHash }
if (-not $backupAttachment) { throw 'The standalone backup is missing the uploaded attachment.' }

Write-Host 'Testing the saved account backup and browser download'
$downloadedBackup = Join-Path $env:RUNNER_TEMP 'focus-ci-account-backup.zip'
Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:8484/settings/data/backup' -WebSession $session -OutFile $downloadedBackup -TimeoutSec 60
$downloadHash = (Get-FileHash -LiteralPath $downloadedBackup).Hash
$accountBackup = Get-ChildItem -LiteralPath (Join-Path $documents 'focus\Backups') -Recurse -File -Filter 'focus-backup-*.zip' |
  Where-Object { (Get-FileHash -LiteralPath $_.FullName).Hash -eq $downloadHash } | Select-Object -First 1
if (-not $accountBackup) { throw 'The downloaded account ZIP was not saved under Documents.' }

Write-Host 'Testing failed Maven builds and database migration recovery'
$jdbcDriver = Join-Path $env:RUNNER_TEMP 'focus-ci-postgresql.jar'
$databaseProbe = Join-Path $env:RUNNER_TEMP 'WindowsDatabaseProbe.java'
Initialize-DatabaseProbe
Assert-MigrationState $false
$beforeFailedBuild = (Get-CimInstance Win32_Service -Filter "Name='FocusTracker'").ProcessId
Invoke-ExpectedUpdateFailure 'focus-ci-build-failure'
$afterFailedBuild = (Get-CimInstance Win32_Service -Filter "Name='FocusTracker'").ProcessId
if ($beforeFailedBuild -eq 0 -or $afterFailedBuild -ne $beforeFailedBuild) {
  throw 'The updater restarted the live service after a failed build.'
}
Assert-RecoveredApplication
if (-not (Select-String -LiteralPath '.\bin\windows\logs\error.log' -Pattern 'WindowsCiBrokenBuild.java' -Quiet)) {
  throw 'The failed compilation was not captured in error.log.'
}
Invoke-ExpectedUpdateFailure 'focus-ci-migration-failure'
Assert-RecoveredApplication
if (-not (Select-String -LiteralPath '.\bin\windows\logs\focus.log' -Pattern 'division by zero' -Quiet)) {
  throw 'The migrated replacement did not fail for the expected SQL error.'
}
$serviceProcessBefore = (Get-CimInstance Win32_Service -Filter "Name='FocusTracker'").ProcessId

Remove-Item -LiteralPath '.\bin\windows\focus-open-workspace.generated.ps1'
Write-Host 'Testing source update, maintenance response, and schema migration'
$maintenanceProbe = Start-Job -ScriptBlock {
  for ($i = 0; $i -lt 90; $i++) {
    try {
      $response = & curl.exe --silent --show-error --include --max-time 2 'http://127.0.0.1:8484/maintenance' 2>$null
      $message = $response -join "`n"
      if ($LASTEXITCODE -eq 0 -and $message -match '(?m)^HTTP/[\d.]+ 503\b' -and
          $message -match '(?m)^Retry-After:[ \t]*[1-9]\d*\s*$' -and
          $message -match '(?m)^X-Focus-Maintenance:[ \t]*1\s*$' -and
          $message -match 'WINDOWS_CI_FETCHED_PAGE' -and
          $message -match '<time id="return-time" datetime="[^"]+">[^<]+</time>' -and
          $message -match 'src="/images/auth/maintenance\.svg"') {
        $image = & curl.exe --silent --show-error --include --max-time 2 'http://127.0.0.1:8484/images/auth/maintenance.svg'
        $imageResponse = $image -join "`n"
        if ($LASTEXITCODE -eq 0 -and $imageResponse -match '(?m)^HTTP/[\d.]+ 200\b' -and
            $imageResponse -match '(?im)^Content-Type: image/svg\+xml\b' -and
            $imageResponse -match '<svg\b') {
          $browserPage = (& curl.exe --silent --show-error --include --max-time 2 'http://127.0.0.1:8484/maintenance.html?update=ci') -join "`n"
          $browserProbe = (& curl.exe --silent --show-error --head --max-time 2 'http://127.0.0.1:8484/maintenance.html') -join "`n"
          if ($LASTEXITCODE -eq 0 -and $browserPage -match '(?m)^HTTP/[\d.]+ 503\b' -and
              $browserPage -match 'WINDOWS_CI_FETCHED_PAGE' -and $browserProbe -match '(?m)^HTTP/[\d.]+ 503\b' -and
              $browserProbe -match '(?im)^X-Focus-Maintenance:[ \t]*1\s*$') {
            return 'new maintenance page seen'
          }
        }
      }
    } catch {
      # The service may be transitioning before the maintenance listener is ready.
    }
    Start-Sleep -Seconds 1
  }
}
try {
  & '.\focus.bat' update --repo $sourceRepo --branch focus-ci-source-update
  if ($LASTEXITCODE -ne 0) { throw "Source update failed with exit code $LASTEXITCODE." }
  Wait-ForDashboard $session
  Wait-Job -Job $maintenanceProbe -Timeout 15 | Out-Null
  if ((Receive-Job -Job $maintenanceProbe) -notcontains 'new maintenance page seen') {
    throw 'The updater did not serve the redesigned maintenance page.'
  }
} finally {
  Remove-Job -Job $maintenanceProbe -Force
}
if ((Get-FileHash -LiteralPath '.\bin\focus.jar.bak').Hash -ne $previousHash) {
  throw 'The updater did not preserve the previous JAR.'
}
if ((Get-CimInstance Win32_Service -Filter "Name='FocusTracker'").ProcessId -eq $serviceProcessBefore) {
  throw 'FocusTracker did not restart after the Git source update.'
}
$openerTask = Get-ScheduledTask -TaskName 'FocusTracker-OpenWorkspace' -ErrorAction SilentlyContinue
if (-not (Test-Path -LiteralPath '.\bin\windows\focus-open-workspace.generated.ps1' -PathType Leaf) -or
    -not $openerTask -or $openerTask.Description -ne 'WINDOWS_CI_FETCHED_SERVICE_SETUP') {
  throw 'The source update did not provision the Windows Explorer launcher using the fetched service setup.'
}
$updatedPostgres = Get-Content -LiteralPath $pidFile
if ($updatedPostgres[1] -ne $dataDirectoryBefore -or $updatedPostgres[3] -ne '5436') {
  throw 'The updated service did not start using the existing PostgreSQL location.'
}
if (-not (Test-Path -LiteralPath $storedAttachment.FullName)) {
  throw 'The update changed the existing storage directory.'
}

Assert-MigrationState $true
Assert-TaskAvailable

Write-Host 'Testing rollback of the JAR and database together'
$databaseMarker = Join-Path $dataDirectoryBefore 'ci-after-update.txt'
Set-Content -LiteralPath $databaseMarker -Value 'Written after the update.'
Invoke-FocusCommand @('update', 'rollback')
Wait-ForDashboard $session
if ((Get-FileHash -LiteralPath '.\bin\focus.jar').Hash -ne $previousHash -or
    (Test-Path -LiteralPath $databaseMarker)) {
  throw 'Rollback did not restore the previous JAR and database snapshot together.'
}
$preservedDatabase = Get-ChildItem -LiteralPath "$dataDirectoryBefore.backups" -Directory -Filter 'displaced-*' |
  Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'ci-after-update.txt') }
if (-not $preservedDatabase) { throw 'Rollback did not preserve the replaced database.' }

Assert-MigrationState $false
Assert-TaskAvailable

Write-Host 'Testing stop, refresh, and module visibility'
Invoke-FocusCommand @('stop')
if ((Get-Service -Name FocusTracker).Status -ne 'Stopped') { throw 'FocusTracker did not stop.' }
$moduleList = Invoke-FocusCommand @('modules')
if ($moduleList -notcontains 'board: shown') { throw 'Expected the modules command to list visible modules by default.' }
Invoke-FocusCommand @('modules', 'hide', 'board')
Invoke-FocusCommand @('modules', 'hide', 'history')
Invoke-FocusCommand @('refresh')
Wait-ForDashboard $session
foreach ($route in 'board', 'history') {
  $status = curl.exe --silent --show-error --output NUL --write-out '%{http_code}' --max-time 10 -H "Authorization: Bearer $($jwtCookie.Value)" "http://127.0.0.1:8484/$route"
  if ($LASTEXITCODE -ne 0 -or $status -ne '404') {
    throw "Expected /$route to return 404 after disabling it. Received $status."
  }
}

Write-Host 'Testing unregister, reinstall, uninstall, and complete storage removal'
Invoke-FocusCommand @('unregister')
if ((Get-Service FocusTracker -ErrorAction SilentlyContinue) -or
    -not (Test-Path -LiteralPath (Join-Path $dataDirectoryBefore 'PG_VERSION')) -or
    -not (Test-Path -LiteralPath '.\bin\focus.jar')) {
  throw 'Unregister did not remove only the service registration.'
}
Invoke-FocusCommand @('install')
Wait-ForDashboard $session
Invoke-FocusCommand @('uninstall')
if ((Get-Service FocusTracker -ErrorAction SilentlyContinue) -or
    (Test-Path -LiteralPath $dataDirectoryBefore) -or
    (Test-Path -LiteralPath "$dataDirectoryBefore.backups") -or
    (Test-Path -LiteralPath '.\bin\focus.jar') -or
    -not (Test-Path -LiteralPath $storedAttachment.FullName)) {
  throw 'Uninstall did not remove the service, database, and application while preserving storage.'
}
Invoke-FocusCommand @('uninstall', '-all')
if (Test-Path -LiteralPath '.\productivity-app\storage') {
  throw 'Uninstall -all did not remove local attachment storage.'
}
if (-not (Test-Path -LiteralPath $backupAttachment.FullName)) {
  throw 'Uninstall -all removed the standalone backup.'
}

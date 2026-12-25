$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
$stage = Join-Path ([System.IO.Path]::GetTempPath()) ("focus-" + [guid]::NewGuid())
try {
    mvn -B -Pwindows-x64 -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw 'The Focus JAR build failed.' }

    $inputDir = Join-Path $stage 'input'
    $outputDir = Join-Path $stage 'output'
    New-Item -ItemType Directory -Path $inputDir, $outputDir -Force | Out-Null
    Copy-Item 'productivity-app/target/productivity-app-1.0.0-SNAPSHOT.jar' (Join-Path $inputDir 'focus.jar')

    Copy-Item 'LICENSE' $inputDir

    $packageArgs = @(
        '--type', 'exe', '--name', 'Focus', '--app-version', '1.0.0',
        '--input', $inputDir, '--dest', $outputDir,
        '--main-jar', 'focus.jar',
        '--main-class', 'org.springframework.boot.loader.launch.JarLauncher',
        '--java-options', '-Dfocus.packaged=true',
        '--java-options', '-Dserver.address=127.0.0.1',
        '--icon', 'packaging/icon.ico',
        '--win-per-user-install', '--win-menu', '--win-shortcut'
    )
    jpackage @packageArgs
    if ($LASTEXITCODE -ne 0) { throw 'Windows installer packaging failed.' }

    $downloads = 'download-site/public/downloads'
    New-Item -ItemType Directory -Path $downloads -Force | Out-Null
    Copy-Item (Join-Path $outputDir 'Focus-1.0.0.exe') (Join-Path $downloads 'Focus-1.0.0-windows-x64.exe') -Force
} finally {
    if (Test-Path -LiteralPath $stage) { Remove-Item -LiteralPath $stage -Recurse -Force }
    Pop-Location
}

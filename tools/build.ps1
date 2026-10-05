param([switch]$Check)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$jdkFolder = Get-ChildItem -LiteralPath (Join-Path $projectRoot '.tools/jdk') -Directory | Select-Object -First 1
$gradleFolder = Get-ChildItem -LiteralPath (Join-Path $projectRoot '.tools/gradle') -Directory | Select-Object -First 1
if (!$jdkFolder -or !$gradleFolder) { throw 'Run tools/bootstrap.py first, or open this project in Android Studio.' }
$env:JAVA_HOME = $jdkFolder.FullName
$env:ANDROID_HOME = Join-Path $projectRoot '.tools/android-sdk'
$env:GRADLE_USER_HOME = Join-Path $projectRoot '.tools/gradle-home'
$env:ANDROID_USER_HOME = Join-Path $projectRoot '.tools/android-user'
$env:PATH = (Join-Path $env:JAVA_HOME 'bin') + ';' + $env:PATH
Push-Location $projectRoot
try {
    $tasks = @('wrapper', 'assembleDebug')
    if ($Check) { $tasks = @('wrapper', 'testDebugUnitTest', 'lintDebug', 'assembleDebug') }
    & (Join-Path $gradleFolder.FullName 'bin/gradle.bat') @tasks --console=plain --no-daemon
    if ($LASTEXITCODE -ne 0) { throw "Build failed ($LASTEXITCODE)." }
} finally { Pop-Location }

<#
.SYNOPSIS
  Tests, builds and publishes a new version on GitHub. TVs pick it up by themselves.
.DESCRIPTION
  Raise appVersion in gradle.properties, commit and push, then run this. Needs the GitHub
  CLI (gh), and release.jks with keystore.properties: TVs refuse an update that is signed
  with any other key.
.EXAMPLE
  .\tools\release.ps1 -Notes "Fixes the clock"
#>
param([string] $Notes)
$ErrorActionPreference = 'Stop'
Set-Location "$PSScriptRoot\.."
function Assert-Ok($What) { if ($LASTEXITCODE -ne 0) { throw "$What failed" } }

if (-not (Test-Path keystore.properties)) { throw 'keystore.properties is missing, so TVs would refuse this update.' }
if (git status --porcelain) { throw 'Commit your changes first.' }
git fetch -q; Assert-Ok 'git fetch'
if ((git rev-parse HEAD) -ne (git rev-parse '@{u}')) { throw 'Push (or pull) first, so the release matches GitHub.' }

$version = (Select-String -Path gradle.properties -Pattern '^appVersion=(\d+\.\d+\.\d+)\s*$').Matches[0].Groups[1].Value
if ((gh release list --limit 100 --json tagName -q '.[].tagName') -contains "v$version") {
    throw "v$version is already released. Raise appVersion in gradle.properties."
}

.\gradlew.bat testDebugUnitTest assembleRelease --console=plain -q; Assert-Ok 'The build'
$apk = 'app\build\outputs\apk\release\PCV2-TV.apk'
Copy-Item app\build\outputs\apk\release\app-release.apk $apk -Force

$text = if ($Notes) { @('--notes', $Notes) } else { @('--generate-notes') }
gh release create "v$version" $apk --title "PCV2 TV $version" --target (git rev-parse HEAD) @text; Assert-Ok 'Publishing'

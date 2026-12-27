<#
.SYNOPSIS
  Installs PCV2 TV on an Android / Google TV over the network and switches its guard on.
.EXAMPLE
  .\tools\setup-tv.ps1 -Tv 192.168.1.50
.EXAMPLE
  .\tools\setup-tv.ps1 -Tv 192.168.1.50 -Uninstall
#>
param(
    # "192.168.1.50" (port 5555 is added) or a serial from "adb devices"
    [Parameter(Mandatory)] [string] $Tv,
    [string] $Apk = "$PSScriptRoot\..\app\build\outputs\apk\release\app-release.apk",
    [string] $Adb,
    [switch] $Uninstall
)
$ErrorActionPreference = 'Stop'
$pkg = 'tv.pcv2.launcher'
$guard = "$pkg/$pkg.GuardService"

if (-not $Adb) {
    $Adb = @(
        (Get-Command adb -ErrorAction SilentlyContinue).Source,
        "$env:ANDROID_HOME\platform-tools\adb.exe",
        "$env:USERPROFILE\AndroidSdk\platform-tools\adb.exe",
        "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
    ) | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
    if (-not $Adb) { throw 'adb was not found. Pass its path with -Adb.' }
}
if ($Tv -match '^[\d.]+$') { $Tv = "${Tv}:5555" }
if ($Tv -match ':') { & $Adb connect $Tv | Out-Host }

function Invoke-Tv {
    $out = & $Adb -s $Tv @args 2>&1
    if ($LASTEXITCODE -ne 0) { throw "adb $args failed: $out" }
    "$out".Trim()
}

if ((Invoke-Tv get-state) -ne 'device') { throw 'The TV is not ready. Accept the debugging prompt on its screen and run this again.' }

if ($Uninstall) {
    Invoke-Tv uninstall $pkg
    Write-Host 'Removed. The TV uses its own home screen again.' -ForegroundColor Green
    return
}

if (-not (Test-Path $Apk)) {
    Write-Host 'No local build, downloading the latest release...'
    $Apk = Join-Path ([IO.Path]::GetTempPath()) 'PCV2-TV.apk'
    Invoke-WebRequest 'https://github.com/MelihAydinYanibol/PCV2-AndroTVLauncher/releases/latest/download/PCV2-TV.apk' -OutFile $Apk
}
Write-Host 'Installing...'
Invoke-Tv install -r $Apk | Out-Null

# Lets the launcher switch its own guard back on if someone turns it off
Invoke-Tv shell pm grant $pkg android.permission.WRITE_SECURE_SETTINGS | Out-Null

# Lets the launcher install its own updates
Invoke-Tv shell appops set $pkg REQUEST_INSTALL_PACKAGES allow | Out-Null

# Keep other accessibility services that are already on
$now = Invoke-Tv shell settings get secure enabled_accessibility_services
$list = @($now -split ':' | Where-Object { $_ -and $_ -ne 'null' -and $_ -notlike "$pkg/*" }) + $guard
Invoke-Tv shell settings put secure enabled_accessibility_services ($list -join ':') | Out-Null
Invoke-Tv shell settings put secure accessibility_enabled 1 | Out-Null

# Google TV often keeps its own default; the guard then replaces that home screen by itself
try { Invoke-Tv shell cmd package set-home-activity "$pkg/.MainActivity" | Out-Null } catch { }
$homeApp = Invoke-Tv shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
if ($homeApp -notlike "*$pkg/*") { Write-Host 'The TV kept its own default home app; the guard covers it.' -ForegroundColor Yellow }

Invoke-Tv shell am start -n "$pkg/.MainActivity" | Out-Null
Write-Host 'Done. Choose an admin PIN on the TV, then turn off network debugging in its developer options.' -ForegroundColor Green

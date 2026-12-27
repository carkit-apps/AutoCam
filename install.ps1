#requires -Version 5.1
<#
.SYNOPSIS
  Installs AutoCam in the car and gives it what it needs. Your settings and videos stay when you update.
.EXAMPLE
  .\install.ps1 -Apk AutoCam.apk                          the car is already in "adb devices"
  .\install.ps1 -Apk AutoCam.apk -Car 192.0.2.10:5566     connects over Wi-Fi first (put your car's address there)
#>
param([Parameter(Mandatory)][string]$Apk, [string]$Car, [string]$Adb = 'adb')

$app = 'com.github.autocam'
if (-not (Get-Command $Adb -ErrorAction SilentlyContinue)) { throw 'adb was not found. Install the Android platform tools, or pass -Adb with the path of adb.exe.' }
if (-not (Test-Path -LiteralPath $Apk)) { throw "No such file: $Apk" }

function Invoke-Adb { $out = & $Adb @args; if ($LASTEXITCODE -ne 0) { throw "adb $($args -join ' ') failed: $out" }; $out }

if ($Car) {
    Invoke-Adb connect $Car
    $to = '-s', $Car
} else {
    $found = @(& $Adb devices | Where-Object { $_ -match '^(\S+)\s+device$' } | ForEach-Object { ($_ -split '\s+')[0] })
    if ($found.Count -ne 1) { throw "adb sees $($found.Count) devices. Connect the car alone, or pass -Car with its address." }
    $to = '-s', $found[0]
}

Write-Host "Installing on $((Invoke-Adb @to shell getprop ro.product.model)) ..."
Invoke-Adb @to install -r -g --user current $Apk
foreach ($what in 'SYSTEM_ALERT_WINDOW', 'MANAGE_EXTERNAL_STORAGE', 'GET_USAGE_STATS') { Invoke-Adb @to shell appops set --user current $app $what allow | Out-Null }
Invoke-Adb @to shell dumpsys deviceidle whitelist "+$app" | Out-Null
Write-Host 'Done. Open AutoCam once in the car: from then on it starts by itself.'

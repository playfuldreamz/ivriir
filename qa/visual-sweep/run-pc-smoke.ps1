$ErrorActionPreference = 'Continue'
. (Join-Path $PSScriptRoot 'lib.ps1')

# Smoke test of the PC emulator target: real APK, real Compose TV UI, real ExoPlayer, real WebView,
# real network. Prints what it verified so parity gaps can be measured rather than assumed.
'=== target ==='
'  serial        : ' + $Global:Serial
'  is emulator   : ' + ($Global:Serial -match '^emulator-')
''
'=== device identity ==='
foreach ($p in @('ro.build.version.sdk','ro.build.version.release','ro.product.cpu.abi','ro.build.characteristics')) {
  $v = (Adb shell getprop $p 2>&1 | Out-String).Trim()
  '  ' + $p.PadRight(32) + $v
}
''
'=== display ==='
'  size    : ' + (Adb shell wm size 2>&1 | Out-String).Trim()
'  density : ' + (Adb shell wm density 2>&1 | Out-String).Trim()
''
'=== installed app ==='
$pkg = Adb shell dumpsys package com.ivriir.tv 2>&1 | Out-String
$ver = [regex]::Match($pkg, 'versionName=(\S+)').Groups[1].Value
'  versionName : ' + $ver
''
'=== launch the real launcher intent (no QA hooks) ==='
Adb shell am force-stop com.ivriir.tv 2>&1 | Out-Null
ClearLog
Adb shell monkey -p com.ivriir.tv -c android.intent.category.LEANBACK_LAUNCHER 1 2>&1 | Out-Null
Start-Sleep -Seconds 18
$fg = Adb shell dumpsys activity activities 2>&1 | Select-String 'mResumedActivity' | Select-Object -First 1
'  foreground : ' + ($fg -replace '.*mResumedActivity:\s*','').Trim()
''
'=== Home screen renders? ==='
Cap (Join-Path 'C:\Users\obose\Documents\Projects\Ivriir\qa\pc-emulator' 'smoke-home.png')
'  saved smoke-home.png'
UiTexts | Where-Object { $_ -match 'IVRIIR|Trending|Popular|Search' } | Select-Object -First 6 | ForEach-Object { '    ' + $_ }
''
'=== decoder capability (the key parity number) ==='
$d = Diag
($d -split "`r?`n") | Where-Object { $_ -match 'decoderCaps' } | ForEach-Object { '  ' + $_.Trim() }

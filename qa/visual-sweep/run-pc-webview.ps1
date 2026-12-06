$ErrorActionPreference = 'Continue'
. (Join-Path $PSScriptRoot 'lib.ps1')

# Does VidfastDirect's WebView mint work on the PC emulator? This is the single most
# version-sensitive path: it depends on the site's JS and on WebView behaviour.
'=== target ==='
'  ' + $Global:Serial
''
'=== WebView engine ==='
$wv = Adb shell dumpsys webviewupdate 2>&1 | Out-String
($wv -split "`r?`n") | Where-Object { $_ -match 'Current WebView package' } | Select-Object -First 1 | ForEach-Object { '  ' + $_.Trim() }
''
'=== run the vidfast QA probe (mint only, no playback) ==='
Adb shell am force-stop com.ivriir.tv 2>&1 | Out-Null
ClearLog
Adb shell am start -n com.ivriir.tv/.MainActivity --ei vidfastProbe 278 --es type movie 2>&1 | Out-Null
'  waiting up to 60s for the mint...'
$sw = [System.Diagnostics.Stopwatch]::StartNew()
$done = $false
while ($sw.Elapsed.TotalSeconds -lt 60) {
  Start-Sleep -Seconds 3
  $d = Diag
  if ($d -match 'PROBE DONE') { $done = $true; break }
}
'  probe finished: ' + $done + ' after ' + [int]$sw.Elapsed.TotalSeconds + 's'
''
'=== mint + probe result ==='
$d = Diag
($d -split "`r?`n") | Where-Object { $_ -match 'vidfast: (mint|probe)|_protection' } |
  Select-Object -Last 8 | ForEach-Object { '  ' + $_.Trim() }
''
'=== console errors from the site JS (would reveal a WebView version gap) ==='
($d -split "`r?`n") | Where-Object { $_ -match 'vidfast-console' } | Select-Object -Last 5 | ForEach-Object { '  ' + $_.Trim() }

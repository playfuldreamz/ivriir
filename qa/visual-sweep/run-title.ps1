# run-title.ps1 - full per-title QA sequence, ONE title.
# Real Home navigation only (no --es hls / direct player hooks).
param(
  [Parameter(Mandatory)][string]$Folder,
  [Parameter(Mandatory)][int]$Down,
  [Parameter(Mandatory)][int]$Card,
  [Parameter(Mandatory)][string]$Title,
  [string]$Type = 'movie'
)
$ErrorActionPreference = 'Continue'
. (Join-Path $PSScriptRoot 'lib.ps1')

$dir = Join-Path $qaRoot $Folder
New-Item -ItemType Directory -Force -Path $dir | Out-Null
$log = Join-Path $dir 'notes.md'
function Note { param([string]$s) Add-Content -Path $log -Value $s -Encoding utf8 }

Set-Content -Path $log -Value "# $Title`n" -Encoding utf8
Note "type: $Type"
Note "source: Home row (DOWN x$Down, RIGHT x$($Card-1))"
Note "started: $((Get-Date).ToUniversalTime().ToString('o'))"
Note ''

# ---------- 1. Auto quality, fresh Home -------------------------------------
LaunchHome 0
Cap (Join-Path $dir '01-home.png')

# ---------- 2. Card -> Detail ----------------------------------------------
for ($i = 0; $i -lt $Down; $i++) { Sh 20 800 }
Start-Sleep -Milliseconds 500
for ($i = 1; $i -lt $Card; $i++) { Sh 22 450 }
Start-Sleep -Milliseconds 600
Sh 23 1000                       # OK -> Detail
Start-Sleep -Seconds 4
Cap (Join-Path $dir '02-detail.png')
$dt = UiTexts
$dt | Where-Object { $_ } | ForEach-Object { Note "detail: $_" }
Note ''

# ---------- 3. PLAY ---------------------------------------------------------
Sh 23 1200
Start-Sleep -Seconds 18
$adv = IsAdvancing
CapOsd (Join-Path $dir '03-start.png')
$m = Metrics
Note '## startup @ Auto'
Note "advancing: $($adv.advancing) (frame diff $($adv.ratio))"
Note "rend: $($m.lastRend)   distinct: $($m.distinct)"
Note "rebuffers: $($m.rebuffers)  errors: $($m.errs)  403: $($m.forbidden)"
Note "lastLoad: $($m.lastLoad)"
Note ''

if (-not $adv.advancing) {
  Note '**FLAW: playback did not advance at Auto (spinner/black/failure).**'
  Cap (Join-Path $dir '99-flaw-no-playback.png')
  Filmstrip -folder $dir -out (Join-Path $dir 'filmstrip.png')
  exit 0
}

# ---------- 4. Quality menu ------------------------------------------------
Sh 19 700; Start-Sleep -Milliseconds 600
Sh 20 800                      # into buttons
Sh 22 800                      # Quality
Sh 23 1000                     # open menu
Start-Sleep -Seconds 3
Cap (Join-Path $dir '04-menu.png')
$menu = UiTexts
$tiers = @()
foreach ($t in $menu) {
  if ($t -match '^\s*(Auto|480p|720p|1080p|2160p)') { $tiers += $t; Note "tier: $t" }
}
Note ''

# Menu rows are ordered [Auto, <heights desc>]. Step DOWN from Auto to each tier.
# Find index of each tier label we care about.
$want = @(
  @{ h = 480;  file = '05-480p.png'  },
  @{ h = 720;  file = '06-720p.png'  },
  @{ h = 1080; file = '07-1080p.png' },
  @{ h = 2160; file = '08-4k.png'    }
)

# Map tier -> row index in the menu (Auto is row 0).
$rowOf = @{}
for ($i = 0; $i -lt $tiers.Count; $i++) {
  if ($tiers[$i] -match '^(480|720|1080|2160)p') { $rowOf[[int]$Matches[1]] = $i }
  elseif ($tiers[$i] -match '^2160') { $rowOf[2160] = $i }
}

$cur = 0
foreach ($w in $want) {
  $target = $rowOf[$w.h]
  $label = "${($w.h)}p"
  Note "--- tier $($w.h)p ---"
  if ($null -eq $target) {
    Note "**TIER ABSENT: this stream offers no $($w.h)p. Not faked.**"
    Cap (Join-Path $dir ($w.file -replace '\.png$', '-ABSENT.png'))
    continue
  }
  # move from current row to target row
  while ($cur -lt $target) { Sh 20 500; $cur++ }
  while ($cur -gt $target) { Sh 19 500; $cur-- }
  Sh 23 1200                   # select
  # 1080p/2160p go through applyQuality(), which WARMS the target rendition and only switches
  # once it has 12 segments of lead (waiting up to 90 s). Capturing after a fixed 9 s therefore
  # caught the pre-switch state every time and looked like the selection failed. Poll the OSD's
  # quality readout instead, and record how long the switch actually took.
  $switchSw = [System.Diagnostics.Stopwatch]::StartNew()
  $applied = $false
  $q = ''
  while ($switchSw.Elapsed.TotalSeconds -lt 110) {
    Start-Sleep -Milliseconds 500
    $q = OsdLine 'quality:'          # re-shows the OSD each poll, else it auto-hides
    if ($q -and $q -match "quality:\s*$($w.h)") { $applied = $true; break }
    if ($q -and $w.h -lt 1080 -and $q -match 'quality:\s*auto') { $applied = $true; break }
  }
  $switchMs = [int]$switchSw.Elapsed.TotalMilliseconds
  CapOsd (Join-Path $dir $w.file)
  $adv2 = IsAdvancing
  $m2 = Metrics
  Note "  switch took: ${switchMs} ms   applied: $applied   OSD: $q"
  $via = (Diag -split "`r?`n" | Where-Object { $_ -match 'via ' } | Select-Object -Last 1)
  Note "rend: $($m2.lastRend)   advancing: $($adv2.advancing) (diff $($adv2.ratio))"
  Note "rebuffers: $($m2.rebuffers)  errors: $($m2.errs)  403: $($m2.forbidden)"
  Note "lastLoad: $($m2.lastLoad)"
  if (-not $adv2.advancing) { Note "**FLAW: no advance at $($w.h)p**" }
  Note ''
  # reopen menu for the next tier
  Sh 19 700; Start-Sleep -Milliseconds 500
  Sh 20 800; Sh 22 800; Sh 23 1000
  Start-Sleep -Seconds 2
  # The reopened menu always starts at Auto (index 0), so the cursor must reset too. Without this
  # the next tier's DOWN count was measured from the previous position and landed on the wrong
  # row (or in the video, after the menu had closed) - which is why the sweep reported 2160p
  # failing on all 15 titles: the 4K row was never actually selected.
  $cur = 0
}

Filmstrip -folder $dir -out (Join-Path $dir 'filmstrip.png')
Note 'sequence complete'

# lib.ps1 - helpers for the visual QA sweep. Dot-sourced by run-style scripts
# invoked with: powershell -NoProfile -ExecutionPolicy Bypass -File <script>

# TARGET ISOLATION. Resolve-AdbTarget throws unless a serial is named, so a sweep can never
# silently drive the living-room Fire TV. Set -Target on the run script, or export
# IVRIIR_ADB_TARGET=emulator-5554.
. (Join-Path (Split-Path -Parent $PSScriptRoot) 'adb-target.ps1')

$Global:Adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
$Global:qaRoot = 'C:\Users\obose\Documents\Projects\Ivriir\qa\visual-sweep'

# The one device this process may talk to. Every adb call below is qualified with it.
$Global:Serial = Resolve-AdbTarget -Target $env:IVRIIR_ADB_TARGET
# Note: `Adb` is a function, so a bare word after it is parsed as a PowerShell argument list, not
# as native argv. Every call here quotes the path explicitly, and pull errors are surfaced rather
# than being piped to Out-Null (a silent failure is what hid this for several runs).
function Adb {
  param([Parameter(ValueFromRemainingArguments = $true)]$Args)
  & $Global:Adb -s $Global:Serial @Args
}

function Sh { param([int]$c, [int]$ms = 700) Adb shell input keyevent $c 2>&1 | Out-Null; Start-Sleep -Milliseconds $ms }
function Tap { param([int]$x, [int]$y) Adb shell input tap $x $y 2>&1 | Out-Null; Start-Sleep -Milliseconds 900 }

function Cap {
  param([string]$path)
  # Resolve to an ABSOLUTE path before pulling.
  #
  # A relative path made `adb pull` write beside the shell's cwd, which is not the caller's and is
  # not obvious after a dot-source. The capture reported success while no file appeared in the
  # expected folder - measured while driving BACK/OK navigation on the emulator.
  if (-not [System.IO.Path]::IsPathRooted($path)) {
    $path = Join-Path (Get-Location).Path $path
  }
  $dir = Split-Path -Parent $path
  if ($dir -and -not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
  # Capture the PNG BYTES, not through PowerShell's text pipeline.
  #
  # Two traps, both hit for real:
  #  1. `screencap -p /sdcard/x` + `adb pull` intermittently wrote NO file after a navigation key
  #     event on the emulator while still returning exit 0 - frames 1-2 captured, every later one
  #     silently empty.
  #  2. `adb exec-out screencap -p > file.png` LOOKS right and produces a large file, but PowerShell's
  #     text redirection re-encodes the stream, so the PNG is corrupt (PIL: "cannot identify image
  #     file") even though the size looks plausible.
  # RedirectStandardOutput with a raw FileStream avoids both: bytes go straight to disk.
  $ok = $false
  for ($attempt = 0; $attempt -lt 3 -and -not $ok; $attempt++) {
    try {
      $psi = New-Object System.Diagnostics.ProcessStartInfo
      $psi.FileName = $Global:Adb
      $psi.Arguments = "-s $($Global:Serial) exec-out screencap -p"
      $psi.UseShellExecute = $false
      $psi.RedirectStandardOutput = $true
      $psi.CreateNoWindow = $true
      $p = [System.Diagnostics.Process]::Start($psi)
      $fs = [System.IO.File]::Create($path)
      $p.StandardOutput.BaseStream.CopyTo($fs)
      $fs.Close()
      $p.WaitForExit(15000) | Out-Null
      $len = (Get-Item $path -ErrorAction SilentlyContinue).Length
      # A valid PNG starts with the 8-byte signature; check it rather than trusting the length.
      if ($len -gt 1000) {
        $head = [System.IO.File]::ReadAllBytes($path)[0..7]
        $sig = ($head -join ',')
        $ok = ($sig -eq '137,80,78,71,13,10,26,10')
      }
    } catch { $ok = $false }
    if (-not $ok) { Start-Sleep -Milliseconds 500 }
  }
  if (-not $ok) { Write-Warning "Cap: no valid PNG produced for $path" }
}

function Diag { (Adb logcat -d -s IvriirDiag 2>&1 | Out-String) }
function ClearLog { Adb logcat -c 2>&1 | Out-Null }

function LaunchHome {
  param([int]$quality = 0)
  Adb shell am force-stop com.ivriir.tv 2>&1 | Out-Null
  Start-Sleep -Seconds 3
  ClearLog
  Adb shell am start -n com.ivriir.tv/.MainActivity --ei setQuality $quality 2>&1 | Out-Null
  Start-Sleep -Seconds 10
}

function UiTexts {
  Adb shell uiautomator dump /sdcard/u.xml 2>&1 | Out-Null
  $x = (Adb shell cat /sdcard/u.xml 2>&1 | Out-String)
  [regex]::Matches($x, 'text="([^"]{1,60})"') | ForEach-Object { $_.Groups[1].Value } |
    Where-Object { $_.Trim() } | Select-Object -Unique
}

function IsAdvancing {
  # Compare two screenshots of the video area. posMs is only logged when a SEGMENT loads, so with
  # a 90 s buffer it stays unchanged for 90+ s while playback is healthy - measured as a false
  # stall on Shawshank. Pixels are the only continuously-updating truth.
  $py = 'C:\Users\obose\ivriir-build\venv\Scripts\python.exe'
  $diff = Join-Path $Global:qaRoot 'frame_diff.py'
  $a = Join-Path $env:TEMP 'frame_a.png'
  $b = Join-Path $env:TEMP 'frame_b.png'
  Cap $a
  Start-Sleep -Seconds 3
  Cap $b
  $ratio = (& $py $diff $a $b 2>&1) -as [double]
  if ($null -eq $ratio) { $ratio = 0 }
  $pos = [regex]::Matches((Diag), 'posMs=(\d+)') | ForEach-Object { [long]$_.Groups[1].Value } | Select-Object -Last 1
  [pscustomobject]@{ advancing = ($ratio -gt 0.002); ratio = $ratio; lastPosMs = $pos }
}

function Metrics {
  $d = Diag
  $rend = [regex]::Matches($d, 'rend=(\d+x\d+)') | ForEach-Object { $_.Groups[1].Value }
  $loads = ($d -split "`r?`n") | Where-Object { $_ -match 'load#\d+ host=' }
  $lastLoad = $loads | Select-Object -Last 1
  [pscustomobject]@{
    lastRend  = ($rend | Select-Object -Last 1)
    distinct  = (@($rend | Select-Object -Unique) -join ',')
    rebuffers = ([regex]::Matches($d, 'rebufferStart')).Count
    errs      = ([regex]::Matches($d, 'PlaybackException')).Count
    forbidden = ([regex]::Matches($d, 'BAD_HTTP_STATUS')).Count
    lastLoad  = if ($lastLoad) { ($lastLoad -replace '^.*load#', '') } else { '' }
  }
}

function CapOsd {
  param([string]$path)
  # Show the OSD with UP, capture, then hide it by WAITING for the auto-hide (4 s) rather than
  # pressing BACK. BACK only dismisses the OSD while it is actually up; if the auto-hide already
  # fired, that same BACK exits the player and the rest of the run measures the Home screen.
  Sh 19 600
  Start-Sleep -Seconds 2
  Cap $path
  Start-Sleep -Seconds 5
}

# The OSD auto-hides after 4 s and a uiautomator dump takes ~2 s, so a poll loop must RE-SHOW the
# OSD each iteration or it reads an empty tree (measured: every tier reported "OSD: " empty).
function OsdLine {
  param([string]$pattern = 'quality:')
  Sh 19 350
  Start-Sleep -Milliseconds 700
  $t = UiTexts
  ($t | Where-Object { $_ -match $pattern }) -join ' | '
}

# Stitch a title's screenshots into one filmstrip (2 per row for readability).
function Filmstrip {
  param([string]$folder, [string]$out)
  $py = 'C:\Users\obose\ivriir-build\venv\Scripts\python.exe'
  $script = Join-Path $Global:qaRoot 'filmstrip.py'
  & $py $script $folder $out 2>&1 | Out-Null
}

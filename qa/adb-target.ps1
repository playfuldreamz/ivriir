# adb-target.ps1 — resolve which Android device a QA/install script may talk to.
#
# DOT-SOURCE this file, then use Resolve-AdbTarget. The point is a hard guarantee: a script that
# does not name its target must FAIL, not silently pick a device. That is what keeps a living-room
# Fire TV out of a dev loop — `adb install` with no -s picks the only connected device, so the
# moment the emulator is not running it would install onto the TV instead.
#
# Usage in a script:
#     . (Join-Path $PSScriptRoot 'adb-target.ps1')
#     $Serial = Resolve-AdbTarget -Target $Target        # -Target is the script's own parameter
#     & $Adb -s $Serial install -r $apk
#
# Rules, in order:
#   1. -Target given  -> that exact serial, and it must be attached and online.
#   2. No -Target     -> use $env:IVRIIR_ADB_TARGET if set.
#   3. Neither        -> THROW. Never guess.

$Global:Adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'

# Any serial matching this is a physical device we must not touch without an explicit request.
$Global:PhysicalDevicePattern = '^\d{1,3}(\.\d{1,3}){3}:\d+$'

function Get-AdbDevices {
    param([string]$Adb = $Global:Adb)
    $out = & $Adb devices 2>&1 | Out-String
    $devices = @()
    foreach ($line in ($out -split "`r?`n")) {
        if ($line -match '^(\S+)\s+(device|offline|unauthorized|no permissions)') {
            $devices += [pscustomobject]@{
                Serial = $Matches[1]
                State  = $Matches[2]
                # An emulator serial is emulator-5554 / emulator-5556 etc.
                IsEmulator = ($Matches[1] -match '^emulator-\d+$')
                IsPhysical = ($Matches[1] -match $Global:PhysicalDevicePattern)
            }
        }
    }
    return $devices
}

function Resolve-AdbTarget {
    param(
        [string]$Target,
        # Set this when a script legitimately means the real hardware (final sign-off only).
        [switch]$AllowPhysical
    )
    $explicit = $Target
    if (-not $explicit) { $explicit = $env:IVRIIR_ADB_TARGET }

    if (-not $explicit) {
        $attached = (Get-AdbDevices | ForEach-Object { "$($_.Serial) [$($_.State)]" }) -join ', '
        throw "No -Target given and IVRIIR_ADB_TARGET is unset. Refusing to guess between devices ($attached). " +
              "Pass -Target <adb-serial>, e.g. -Target emulator-5554, or set `$env:IVRIIR_ADB_TARGET."
    }

    $match = Get-AdbDevices | Where-Object { $_.Serial -eq $explicit } | Select-Object -First 1
    if (-not $match) {
        $attached = (Get-AdbDevices | ForEach-Object { $_.Serial }) -join ', '
        throw "Target '$explicit' is not attached. Attached: $attached"
    }
    if ($match.State -ne 'device') {
        throw "Target '$explicit' is '$($match.State)', not ready."
    }
    if ($match.IsPhysical -and -not $AllowPhysical) {
        throw "Target '$explicit' is a PHYSICAL device. Pass -AllowPhysical if this really is final " +
              "hardware sign-off. Dev and QA sweeps belong on the emulator."
    }
    return $match.Serial
}

# Convenience: the emulator serial if one is attached and booted, else $null. Used by launch scripts
# to pick a dev target without hardcoding a port.
function Get-EmulatorSerial {
    $emu = Get-AdbDevices | Where-Object { $_.IsEmulator -and $_.State -eq 'device' } | Select-Object -First 1
    if ($emu) { return $emu.Serial }
    return $null
}

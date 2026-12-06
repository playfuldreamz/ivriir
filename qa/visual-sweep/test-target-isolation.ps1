$ErrorActionPreference = 'Continue'
. 'C:\Users\obose\Documents\Projects\Ivriir\qa\adb-target.ps1'

'=== attached devices ==='
Get-AdbDevices | ForEach-Object { '  ' + $_.Serial.PadRight(22) + $_.State.PadRight(10) + 'emu=' + $_.IsEmulator + ' physical=' + $_.IsPhysical }

''
'=== TEST 1: no target given, env unset -> must THROW ==='
Remove-Item Env:\IVRIIR_ADB_TARGET -ErrorAction SilentlyContinue
try {
    $r = Resolve-AdbTarget
    '  FAIL: it guessed and returned ' + $r
} catch {
    '  PASS: ' + $_.Exception.Message.Substring(0, [Math]::Min(110, $_.Exception.Message.Length))
}

''
'=== TEST 2: physical TV without -AllowPhysical -> must THROW ==='
try {
    $r = Resolve-AdbTarget -Target '192.168.1.195:5555'
    '  FAIL: it allowed the physical TV and returned ' + $r
} catch {
    '  PASS: ' + $_.Exception.Message.Substring(0, [Math]::Min(110, $_.Exception.Message.Length))
}

''
'=== TEST 3: emulator -> must resolve ==='
try {
    '  PASS: ' + (Resolve-AdbTarget -Target 'emulator-5554')
} catch {
    '  FAIL: ' + $_.Exception.Message
}

''
'=== TEST 4: env var fallback works ==='
$env:IVRIIR_ADB_TARGET = 'emulator-5554'
try {
    '  PASS: ' + (Resolve-AdbTarget)
} catch {
    '  FAIL: ' + $_.Exception.Message
}

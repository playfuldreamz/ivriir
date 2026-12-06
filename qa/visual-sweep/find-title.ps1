# find-title.ps1 — locate a title on Home by NAME, not by a hardcoded row offset.
#
# The old harness drove `DOWN x N, RIGHT x M`, which broke whenever the Continue Watching row
# changed length: measured, DOWN x4 landed on Rings of Power when the intent was Breaking Bad.
#
# uiautomator is NOT usable here: Compose TV cards do not expose focus, and the dump reports the
# header ("IVRIIR") as the focused node no matter which card has focus. So this locates a title
# PHOTOGRAPHICALLY and CONFIRMS it through the Detail screen, which does expose text:
#   1. walk row/column positions with the D-pad,
#   2. tap the card to open Detail,
#   3. read the Detail title,
#   4. go back and continue if it is not the wanted title.
# Slower than a coordinate guess, but it cannot silently test the wrong title.
#
# Requires lib.ps1 already dot-sourced (Adb, Sh, Cap, UiTexts).

function Get-DetailTitle {
    # Read the Detail screen's title from the accessibility tree.
    #
    # IMPORTANT: the dump path must be UNIQUE per call. Writing to one fixed /sdcard/u.xml meant a
    # stale file was read whenever `uiautomator dump` failed silently, so every probe returned the
    # same title no matter which card was open - measured: an entire 6x10 walk reported "Avengers:
    # Doomsday" for all 60 positions. A fresh name per call makes a stale read impossible.
    $tmp = "/sdcard/u_$(Get-Random).xml"
    $dumpOut = Adb shell uiautomator dump $tmp 2>&1 | Out-String
    if ($dumpOut -notmatch 'dumped to') { return '' }
    $x = (Adb shell cat $tmp 2>&1 | Out-String)
    Adb shell rm $tmp 2>&1 | Out-Null

    $texts = [regex]::Matches($x, 'text="([^"]{2,90})"') | ForEach-Object { $_.Groups[1].Value }
    foreach ($t in $texts) {
        $v = $t.Trim()
        if ($v.Length -lt 2) { continue }
        if ($v -eq 'PLAY' -or $v -eq 'WORKING...') { continue }
        if ($v -match '^BACK = home') { continue }
        if ($v -match '^(SEASON|EPISODE)$') { continue }
        if ($v -match '^<|^>$') { continue }
        if ($v -match 'episodes in season') { continue }
        if ($v -match '^\d{4}\s+-\s+(MOVIE|TV)') { continue }
        if ($v -match '^(IVRIIR|Search once\.)') { continue }
        # First remaining node IS the title on this screen.
        return $v
    }
    return ''
}

function Find-TitleOnHome {
    param(
        [Parameter(Mandatory)][string]$Title,
        [int]$MaxRows = 6,
        [int]$MaxRight = 10
    )
    # Start at the top of Home and at the LEFT edge of the first row.
    #
    # Walking left with an exact count over-shoots: a LazyRow that has scrolled keeps moving and the
    # highlight can end up past the first card, which left the grid in a state where OK kept
    # reopening the same title (measured). Pressing a generous number of LEFTs is harmless because
    # the row clamps at its first card.
    Sh 19 500; Sh 19 500; Sh 19 500
    for ($c = 0; $c -lt 15; $c++) { Sh 21 90 }
    Start-Sleep -Milliseconds 400

    $examined = @()
    for ($row = 0; $row -lt $MaxRows; $row++) {
        for ($col = 0; $col -lt $MaxRight; $col++) {
            Sh 23 900                                  # OK -> Detail
            Start-Sleep -Seconds 3
            $got = Get-DetailTitle
            $examined += "$row/$col=$got"

            if ($got -and ($got -eq $Title -or $got -like "*$Title*")) {
                # Leave it ON Detail: the caller's next step is PLAY.
                return [pscustomobject]@{
                    Found = $true; Row = $row; Col = $col; MatchedText = $got; Examined = $examined
                }
            }

            # BACK, then WAIT. This is the load-bearing detail: Home recomposes when it regains
            # focus and re-requests focus on its first card, so a RIGHT sent too soon is either
            # swallowed or applied before the grid is interactive. Measured on the emulator: with a
            # 900 ms wait the walk advanced one card and then stuck forever; with a 4 s settle the
            # same walk advanced every time. The wait is not flakiness, it is the focus hand-off.
            Sh 4 900
            Start-Sleep -Seconds 4
            Sh 22 500                                  # RIGHT one card
            Start-Sleep -Seconds 2
        }
        # Next row: clamp left with extra presses (harmless), then DOWN.
        for ($c = 0; $c -lt 15; $c++) { Sh 21 90 }
        Sh 20 550
        Start-Sleep -Milliseconds 400
    }
    return [pscustomobject]@{ Found = $false; Row = -1; Col = -1; MatchedText = ''; Examined = $examined }
}

package com.ivriir.tv

/**
 * Every user-facing string of the Ivriir TV UI lives here, in one catalogue.
 *
 * WHY: before G7 the copy was scattered as literals across MainActivity.kt, ProfileScreens.kt and
 * UpdateUi.kt, so a translation could only be done by editing every screen. Call sites now read
 * [Str.*]; adding a locale later means providing a locale-specific catalogue with the same names.
 *
 * VOICE: Signal Guide labels are the uppercase mono label voice (visible in [SgLabel]); prose
 * (titles, descriptions, release notes) comes from TMDB/the engine and is not in this file. Quality
 * labels keep their "1080p"/"2160p" tokens because the QA harness parses them from `IvriirDiag`
 * logs (`qualitymenu labels=`, `quality pick label=`); the OSD uppercases them only for display.
 */
internal object Str {
    // ---- shared chrome ----------------------------------------------------------------
    const val appName = "IVRIIR"
    const val engineLive = "ENGINE LIVE"
    const val update = "UPDATE"
    const val home = "HOME"
    const val search = "SEARCH"
    fun engineError(message: String): String = "ENGINE: ${message.uppercase()}"
    fun homeError(message: String): String = engineError(message)
    fun searching(): String = "SEARCHING"
    fun results(n: Int): String = "$n RESULTS"
    const val noResults = "NO RESULTS"
    const val loading = "LOADING"
    const val searchingEllipsis = "SEARCHING..."
    const val loadingEpisodes = "LOADING EPISODES..."
    const val yes = "YES"
    const val noValue = "-"
    const val separator = "  \u00b7  "
    const val dotSeparator = " \u00b7 "
    const val wideSeparator = "   \u00b7   "

    // ---- navigation rail --------------------------------------------------------------
    const val railHome = "HOME"
    const val railSearch = "SEARCH"
    const val railContinue = "CONTINUE"
    const val railTop10 = "TOP 10"
    const val railPopular = "POPULAR"
    const val railTopRated = "TOP RATED"
    const val railSeries = "SERIES"
    const val railProfiles = "PROFILES"
    const val railProfile = "PROFILE"
    const val railCollapse = "Collapse navigation rail"
    const val railExpand = "Expand navigation rail"
    // Internal Home scroll targets (row-title keys, never displayed). Kept out of the catalogue
    // logic on purpose: the engine's row titles are English and matched case-insensitively.
    const val targetTop = "top"
    const val targetContinue = "continue"
    const val targetTopWeek = "Top 10 this week"
    const val targetPopularMovies = "Popular movies"
    const val targetTopRated = "Top rated"
    const val targetPopularSeries = "Popular series"

    // ---- home -------------------------------------------------------------------------
    const val now = "NOW"
    const val specYear = "YEAR"
    const val specScore = "SCORE"
    const val specKind = "KIND"
    const val specReady = "READY"
    const val open = "\u25b6 OPEN"
    const val continueHeader = "CONTINUE"
    const val menuRemove = "MENU = REMOVE"
    const val colIndex = "\u2116"
    const val colTitle = "TITLE"
    const val colEpisode = "EPISODE"
    const val colProgress = "PROGRESS"
    const val colLeft = "LEFT"
    const val noCatalogueRows = "NO CATALOG ROWS - THE ENGINE RETURNED NOTHING"
    const val myList = "MY LIST"
    const val film = "FILM"
    const val series = "SERIES"
    const val newBadge = "NEW"
    fun rank(n: Int): String = "#$n"
    fun episodeCode(season: Int, episode: Int): String = "S$season E$episode"
    fun percent(p: Int): String = "$p%"
    fun episodeOrFilm(isTv: Boolean, season: Int, episode: Int): String =
        if (isTv) episodeCode(season, episode) else film
    fun remainingLine(isTv: Boolean, season: Int, episode: Int, remaining: String): String =
        buildString {
            if (isTv) append("S$season E$episode  -  ")
            append("$remaining left")
        }
    fun continueA11y(
        title: String,
        kind: String,
        percent: Int,
        remaining: String,
    ): String = "$continueHeader $title, $kind, $percent% watched, $remaining left. " +
        "Press OK to resume, MENU to remove."
    fun posterA11y(
        title: String,
        kind: String,
        year: String?,
        rating: Double?,
        rank: Int?,
        isNew: Boolean,
    ): String = buildString {
        append(title)
        append(", ").append(kind.lowercase())
        year?.let { append(", ").append(it) }
        rating?.let { append(", rated ").append("%.1f".format(it)) }
        rank?.let { append(", number ").append(it).append(" in the top 10") }
        if (isNew) append(", new")
        append(". Press OK to open.")
    }
    fun resumeLineA11y(
        title: String,
        kind: String,
        percent: Int,
        remaining: String,
    ): String = "$title, $kind, $percent% watched, $remaining left. Press OK to resume, MENU to remove."

    // ---- detail -----------------------------------------------------------------------
    fun tmdb(id: Int): String = "TMDB $id"
    const val play = "\u25b6 PLAY"
    fun playEpisode(season: Int, episode: Int): String = "\u25b6 PLAY S$season E$episode"
    const val trailer = "\u25b6 TRAILER"
    const val myListAdd = "+ MY LIST"
    const val myListSaved = "\u2713 MY LIST"
    const val savedState = "Saved"
    const val resolvingSource = "\u2026 RESOLVING SOURCE"
    const val checkingSource = "CHECKING SOURCE"
    const val checkingLink = "CHECKING LINK\u2026"
    const val checkAgain = "CHECK AGAIN"
    const val loadingButton = "\u2026 LOADING"
    const val blockedPill = "BLOCKED"
    const val noCachedSource = "NO CACHED SOURCE"
    const val playable = "\u2713 PLAYABLE"
    const val quality720 = "720P"
    const val quality1080 = "1080P"
    const val quality4k = "4K"
    fun qualityAvailable(label: String): String = "\u2713 $label"
    fun qualityAbsent(label: String): String = "$label \u2014"
    fun resolvingSourceElapsed(seconds: Int): String =
        "RESOLVING SOURCE" + if (seconds > 0) "  \u00b7  ${seconds}s" else ""
    const val resume = "RESUME"
    const val startOver = "START OVER"
    fun resumeAt(startOverOn: Boolean, position: String): String =
        "${if (startOverOn) startOver else resume} $position"
    const val resumeToggleStartOver = "Start over from the beginning"
    const val resumeToggleResume = "Resume playback"
    const val blockedInProfile = "BLOCKED IN"
    const val profileWord = "PROFILE"
    const val switchProfileHint = "SWITCH PROFILE FROM THE RAIL TO WATCH"
    const val blockedNoCert = "RATING UNAVAILABLE \u2014 BLOCKED IN KIDS PROFILE"
    fun blockedOverCap(cert: String, cap: String): String =
        "$cert IS ABOVE THE KIDS PROFILE LIMIT ($cap)"
    const val loadingEpisodesShort = "LOADING EPISODES..."
    fun noEpisodeList(error: String): String = "NO EPISODE LIST ($error)"
    const val noEpisodesInSeason = "NO EPISODES IN THIS SEASON"
    fun episodeListUnavailable(error: String): String = "EPISODE LIST UNAVAILABLE ($error)"
    const val trailerFailed = "NO YOUTUBE OR BROWSER ON THIS DEVICE FOR THE TRAILER"
    const val detailHintTv = "DOWN = EPISODES   \u00b7   BACK = HOME"
    const val detailHintMovie = "BACK = HOME"
    const val moreLikeThis = "MORE LIKE THIS"
    const val cast = "CAST"
    const val seasonPrefix = "SEASON"
    fun seasonLabel(season: Int): String = "$seasonPrefix $season"
    const val seasonCellEpisodesSuffix = "EP"
    const val episodesSuffix = "EPISODES"
    fun episodesCount(n: Int): String = "$n $episodesSuffix"
    fun seasonCellLabel(season: Int): String = "S$season"
    fun seasonEpisodesLabel(count: Int): String = "$count $seasonCellEpisodesSuffix"
    const val seasonHintOpen = "OK = SELECT   \u00b7   BACK = CLOSE"
    const val seasonHintClosed = "OK = PLAY EPISODE"
    fun seasonA11y(season: Int, episodes: Int, selected: Boolean): String =
        "Season $season, $episodes episodes" + if (selected) ", selected" else ""
    fun episodeFallbackName(number: Int): String = "Episode $number"
    fun minutesShort(minutes: Int): String = "${minutes}M"
    fun episodeRowA11y(number: Int, name: String, runtimeMin: Int, stateLabel: String?): String =
        buildString {
            append("Episode ").append(number)
            if (name.isNotBlank()) append(", ").append(name)
            if (runtimeMin > 0) append(", ").append(runtimeMin).append(" minutes")
            if (!stateLabel.isNullOrBlank()) append(", ").append(stateLabel.lowercase())
            append(". Press OK to play.")
        }
    const val next = "NEXT"
    const val watched = "WATCHED"
    const val queuedPreparing = "preparing this title (first time only)..."
    const val queuedReady = "ready"
    const val queuedStillPreparing = "still preparing - playing the fallback now"
    const val queuedSearchBg = "resolving in background - this may use the fallback player"
    fun noPlayableSource(): String = "no playable source"
    fun noPlayableSourceFor(title: String): String = "no playable source for $title"

    // ---- search -----------------------------------------------------------------------
    const val searchTagline = "SEARCH ONCE. IT PLAYS."
    const val searchPlaceholder = "TYPE A TITLE"
    const val searchFieldA11y = "Search field. Type a title."
    const val recent = "RECENT"
    const val okSearchAgain = "OK = SEARCH AGAIN"
    const val clearRecents = "CLEAR RECENT SEARCHES"
    const val clearRecentsA11y = "Clear recent searches"
    fun recentA11y(query: String): String = "Recent search: $query. Press OK to search again."
    fun noMatches(query: String): String = "NO MATCHES FOR \u201c${query.uppercase()}\u201d"
    const val okType = "OK = TYPE"
    const val downResults = "DOWN = RESULTS"
    const val downRecent = "DOWN = RECENT"
    const val backHome = "BACK = HOME"
    const val okClear = "OK = CLEAR"
    const val upRecent = "UP = RECENT"
    const val upQuery = "UP = QUERY"
    const val okPlay = "OK = PLAY"
    fun searchFooterType(down: String?): String =
        "$okType" + (down?.let { "   \u00b7   $it" } ?: "") + "   \u00b7   $backHome"
    fun searchFooterRecent(clearFocused: Boolean): String =
        if (clearFocused) "$okClear   \u00b7   $upRecent   \u00b7   $backHome"
        else "$okSearchAgain   \u00b7   $upQuery   \u00b7   $backHome"
    const val searchFooterResults = "$okPlay   \u00b7   $upQuery   \u00b7   $backHome"
    fun resultA11y(title: String, kind: String, year: String?, rating: Double?): String =
        buildString {
            append(title).append(", ").append(kind.lowercase())
            year?.let { append(", ").append(it) }
            rating?.let { append(", rated ").append("%.1f".format(it)) }
            append(". Press OK to open.")
        }

    // ---- player -----------------------------------------------------------------------
    const val via = "VIA"
    const val backExit = "BACK = EXIT"
    const val upNext = "UP NEXT"
    fun upNextTitle(season: Int, episode: Int): String =
        "UP NEXT  -  S$season E$episode"
    fun upNextPlaying(countdown: Int): String =
        "PLAYING IN ${countdown}S  -  OK = PLAY NOW  -  BACK = STAY HERE"
    const val upNextCredits = "CREDITS ARE ROLLING  -  OK = NEXT EPISODE  -  BACK = KEEP WATCHING"
    fun upNextPlayingA11y(season: Int, episode: Int, countdown: Int): String =
        "Up next, season $season episode $episode. Playing in $countdown seconds. " +
            "Press OK to play now, Back to stay here."
    fun upNextCreditsA11y(season: Int, episode: Int): String =
        "Up next, season $season episode $episode. Credits are rolling. " +
            "Press OK for the next episode, Back to keep watching."
    const val playNow = "PLAY NOW"
    const val playNowA11y = "Play next episode now"
    const val osdQuality = "QUALITY"
    const val osdSubtitles = "SUBTITLES"
    const val osdAudio = "AUDIO"
    const val osdResolving = "RESOLVING SOURCE"
    const val off = "Off"
    const val pause = "PAUSE"
    const val playPill = "PLAY"
    const val pausePill = "\u2016  PAUSE"
    const val playPillLabel = "\u25b6  PLAY"
    const val back10 = "BACK 10s"
    const val fwd10 = "FWD 10s"
    const val subtitlesOnSuffix = "  ON"
    const val auto = "AUTO"
    const val adaptive = "adaptive"
    const val bufferHealthy = "HEALTHY"
    const val bufHealthyUpper = "HEALTHY"
    const val osdLegend = "UP = VIDEO   \u00b7   BACK = EXIT"
    const val skipRecap = "SKIP RECAP"
    const val skipIntro = "SKIP INTRO"
    const val ok = "OK"
    const val skipRecapA11y = "Skip recap. Press OK to skip."
    const val skipIntroA11y = "Skip intro. Press OK to skip."
    const val qaOsdPinned = "QA \u00b7 OSD PINNED"
    const val qaRebufferHint = "1080P/4K CAN RE-BUFFER ON WIFI"
    const val osdSwitching = "SWITCHING"
    const val osdSwitchingTo = "SWITCHING TO"
    const val osdPreparing = "PREPARING"
    const val osdSourceActive = "SOURCE ACTIVE"
    const val osdPlaying = "PLAYING"
    const val osdLoading = "LOADING"
    const val osdPaused = "PAUSED"
    const val osdBufferPrefix = "BUF"
    const val osdSwitchFailed = "Couldn't switch to"
    fun switchFailedFor(target: String): String = "$osdSwitchFailed $target"
    fun switchingLead(targetShort: String): String = "$osdSwitching" + if (targetShort.isNotEmpty()) " $targetShort" else ""
    fun bufValue(aheadSec: Long): String = if (aheadSec >= 10) bufHealthyUpper else "${aheadSec}S"
    fun osdFooterVisible(
        lead: String,
        quality: String,
        backend: String,
        aheadSec: Long,
    ): String = "$lead$separator$quality$separator$backend$separator$osdBufferPrefix ${bufValue(aheadSec)}"
    fun osdFooterA11y(
        lead: String,
        quality: String,
        backend: String,
        healthy: Boolean,
    ): String = "$lead. $quality, $backend, buffer ${if (healthy) "healthy" else "low"}."
    // Root player-surface label: the one focus stop when the OSD is hidden, and a live region so
    // every state change (playing/paused/loading/skip available/up next) is announced.
    const val playerOkPause = "Press OK to pause"
    const val playerOkPlay = "Press OK to play"
    const val playerOkNext = "Press OK for the next episode"
    fun playerSurfaceA11y(
        title: String,
        episode: String,
        lead: String,
        quality: String,
        backend: String,
        healthy: Boolean,
        actionHint: String,
    ): String = "$title, $episode. $lead. $quality, $backend, buffer " +
        "${if (healthy) "healthy" else "low"}. $actionHint. Up for video controls."
    fun audioQualityOrAuto(quality: String?): String = quality ?: auto
    fun offA11y(): String = "Off"
    fun seasonChoiceA11y(label: String): String = label
    fun audioPillLabel(lang: String): String =
        "AUDIO" + if (lang.isBlank() || lang == "?") "" else "  ${lang.uppercase()}"
    fun subtitlesPillLabel(subsOn: Boolean): String = "SUBTITLES" + if (subsOn) subtitlesOnSuffix else ""
    fun qualityPillLabel(active: String?): String = "QUALITY  ${active ?: auto}"
    fun pauseA11y(paused: Boolean): String = if (paused) "Play" else "Pause"
    const val back10A11y = "Back 10 seconds"
    const val fwd10A11y = "Forward 10 seconds"
    fun subtitlesA11y(subsOn: Boolean): String = "Subtitles, ${if (subsOn) "on" else "off"}"
    fun audioA11y(lang: String): String =
        if (lang.isBlank() || lang == "?") "Audio" else "Audio, $lang"
    fun qualityA11y(active: String?): String =
        if (active == null) "Quality, automatic" else "Quality, $active"
    fun menuRowA11y(label: String): String = label
    // Quality menu rows (also written verbatim to the `qualitymenu labels=` log QA parses).
    fun qualityAuto(active: String?): String = "Auto" + (active?.let { " \u00b7 $it" } ?: " \u00b7 $adaptive")
    fun qualityPlaying(active: String): String = " \u00b7 playing $active"
    fun qualityVariant(rungLabel: String, codecTag: String, kbps: Int): String =
        "$rungLabel$codecTag ($kbps kbps)"
    const val switchRow1080 = "1080p - switch source (~12s)"
    const val switchRow2160 = "2160p (4K) - vidfast (~12s)"
    const val codecHevcTag = " HEVC"
    const val codecAv1Tag = " AV1"
    const val codecAvcTag = " AVC"
    // Player statuses (logs / error panel) - native only; the dead 7movies WebView fallback is gone.
    const val playbackUnavailable = "PLAYBACK UNAVAILABLE"
    fun source4kFound(seconds: Int): String = "4K source found (${seconds}s) - playing..."
    const val cachedFailedResolving = "cached source failed - resolving on this device..."
    const val resolving4k = "Resolving 4K (~12s)..."
    fun nativeFailed(message: String): String = "playback failed ($message)"
    fun no4kAvailable(detail: String): String = "4K unavailable ($detail)"
    const val deviceSourceRetry = "device source found - retrying natively..."
    const val sourceFoundPlaying = "source found - playing..."
    fun sourceFoundSec(seconds: Int): String = "source found (${seconds}s) - playing..."
    fun resolvingSourceSwitch(height: String): String = "resolving $height source (~12s)..."
    const val sourceStalledSwitching = "source stalled - switching source..."
    fun sourceStalledResolving(height: String): String = "source stalled - resolving $height source..."
    const val sourceStalledVixsrc = "source stalled - trying vixsrc..."
    const val switchedToVixsrc = "switched to vixsrc - playing..."
    const val sourceFailedNext = "source failed - trying next backend..."
    fun settleUnavailable(playing: String, target: String): String =
        "Playing $playing - $target is not available on this source"
    const val notCachedQueued = "not cached yet - queued"
    const val buffering = "buffering..."
    const val fallbackPlayer = "fallback player"

    // ---- profiles ---------------------------------------------------------------------
    const val whosWatching = "WHO'S WATCHING"
    const val profilesLocal = "PROFILES STAY ON THIS DEVICE"
    const val kidsPrefix = "KIDS \u00b7 "
    const val teenPrefix = "TEEN \u00b7 "
    fun tierPrefix(cap: String): String = if (cap == Profiles.CAP_PG13) teenPrefix else kidsPrefix
    const val adultNoCap = "ADULT \u00b7 NO CAP"
    const val activeDot = "\u25cf ACTIVE"
    const val okSwitch = "OK = SWITCH"
    const val kidsCapSummary = "MOVIES \u2264 PG \u00b7 SERIES \u2264 TV-PG"
    const val teenCapSummary = "MOVIES \u2264 PG-13 \u00b7 SERIES \u2264 TV-14"
    const val profileCardName = "Name"
    const val profileCardKids = "KIDS"
    const val profileCardTeen = "TEEN"
    const val profileCardAdult = "ADULT"
    fun profileCardA11y(name: String, cap: String?, active: Boolean): String {
        val prefix = when (cap) {
            Profiles.CAP_PG -> "Kids profile "
            Profiles.CAP_PG13 -> "Teen profile "
            else -> "Profile "
        }
        return prefix + name + (if (active) ", active" else "") + ". Press OK to switch."
    }
    const val newProfile = "NEW PROFILE"
    const val editProfile = "EDIT PROFILE"
    const val deleteProfile = "DELETE PROFILE"
    const val saveChanges = "SAVE CHANGES"
    fun editProfileButton(name: String): String = "EDIT \u00b7 ${name.uppercase()}"
    fun deleteProfileButton(name: String): String = "DELETE \u00b7 ${name.uppercase()}"
    fun editProfileA11y(name: String): String = "Edit profile $name"
    fun deleteProfileA11y(name: String): String = "Delete profile $name"
    fun deleteConfirmTitle(name: String): String = "DELETE ${name.uppercase()}?"
    const val deleteWarning =
        "THIS PERMANENTLY REMOVES THE PROFILE AND ITS CONTINUE WATCHING, MY LIST AND SAVED QUALITY FROM THIS DEVICE."
    const val deleteHint = "PERMANENT \u00b7 REMOVES THIS PROFILE'S DATA"
    const val mainProfileNoCap = "MAIN PROFILE \u00b7 NO CAP"
    const val mainProfileNote = "MAIN PROFILE CANNOT BE DELETED OR CAPPED"
    const val profilesActionHint = "HIGHLIGHT A PROFILE TO EDIT OR DELETE IT BELOW"
    const val backCancel = "BACK = CANCEL"
    const val avatarHint = "AVATAR \u00b7 OK = NEXT"
    const val avatarA11y = "Avatar. Press OK to choose the next avatar."
    const val nameLabel = "NAME"
    const val nameFieldA11y = "Profile name"
    const val maturityProfile = "MATURITY"
    const val tierTeen = "TEEN \u00b7 MOVIES \u2264 PG-13 \u00b7 SERIES \u2264 TV-14"
    const val tierKids = "KIDS \u00b7 MOVIES \u2264 PG \u00b7 SERIES \u2264 TV-PG"
    fun tierText(cap: String?): String = when (cap) {
        Profiles.CAP_PG -> tierKids
        Profiles.CAP_PG13 -> tierTeen
        else -> adultNoCap
    }
    fun tierToggleA11y(cap: String?): String {
        val state = when (cap) {
            Profiles.CAP_PG -> "Kids. Movies up to PG, series up to TV-PG"
            Profiles.CAP_PG13 -> "Teen. Movies up to PG-13, series up to TV-14"
            else -> "Adult, no maturity cap"
        }
        return "Maturity: $state. Press OK to change."
    }
    const val saveProfile = "SAVE PROFILE"
    const val cancel = "CANCEL"
    const val pinNewTitle = "SET A NEW 4-DIGIT PIN"
    const val pinClearTitle = "ENTER PIN TO TURN THE PIN OFF"
    fun pinSwitchTitle(name: String): String = "ENTER PIN TO SWITCH TO ${name.uppercase()}"
    fun pinEditTitle(name: String): String = "ENTER PIN TO EDIT ${name.uppercase()}"
    const val pinCreateTitle = "ENTER PIN TO CREATE A PROFILE"
    const val wrongPin = "WRONG PIN"
    const val pinDigitsHint = "4 DIGITS"
    fun pinEntryA11y(title: String, entered: Int, error: String?): String =
        "$title. $entered of 4 digits entered." + (error?.let { " $it." } ?: "")
    const val pinDelete = "DEL"
    const val pinDeleteA11y = "Delete digit"
    const val pin0A11y = "Digit 0"
    const val pinCancel = "CANCEL"
    const val pinCancelA11y = "Cancel PIN entry"
    fun pinDigitA11y(digit: String): String = "Digit $digit"
    const val newProfileButton = "+ NEW PROFILE"
    const val pinOn = "PIN \u00b7 ON"
    const val pinOff = "PIN \u00b7 OFF"
    const val pinHintOn = "OK ON PIN = TURN OFF (ASKS PIN)"
    const val pinHintOff = "OK ON PIN = SET 4-DIGIT PIN"
    const val profilesFooterHint = "OK = SWITCH PROFILE   \u00b7   BACK = HOME"
    const val profilesFootnote =
        "KIDS PROFILES SHOW MOVIES UP TO PG AND SERIES UP TO TV-PG; TEEN PROFILES UP TO PG-13 AND TV-14. " +
            "EACH PROFILE KEEPS ITS OWN CONTINUE WATCHING, MY LIST AND SAVED QUALITY."
    const val profilesFootnoteShort =
        "EACH PROFILE KEEPS ITS OWN CONTINUE WATCHING, MY LIST AND SAVED QUALITY."
    fun defaultProfileName(index: Int): String = "PROFILE $index"
    const val defaultKidsName = "KIDS"
    const val defaultTeenName = "TEEN"
    fun defaultProfileNameForTier(cap: String?, index: Int): String = when (cap) {
        Profiles.CAP_PG -> defaultKidsName
        Profiles.CAP_PG13 -> defaultTeenName
        else -> defaultProfileName(index)
    }

    // ---- update -----------------------------------------------------------------------
    const val updateAvailable = "UPDATE AVAILABLE"
    fun updateTo(version: String): String = "Update to $version"
    fun updateSubtitle(sizeMb: Long?): String = buildString {
        if (sizeMb != null && sizeMb > 0) append("$sizeMb MB  \u00b7  ")
        append("downloads, then the TV installer opens")
    }
    fun downloading(percent: Int): String = "Downloading $percent%"
    const val updateNow = "UPDATE NOW"
    const val later = "LATER"
    const val downloadFailed = "download failed"
    const val allowInstallsThenUpdate = "allow installs from Ivriir, then Update again"
}

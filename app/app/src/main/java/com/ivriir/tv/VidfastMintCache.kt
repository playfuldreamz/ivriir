package com.ivriir.tv

import android.content.Context
import android.util.Log
import org.json.JSONObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Concurrent vidfast mint cache / queue.
 *
 * vidfast streams are IP-bound and need a WebView (~11-25 s per mint). Series Detail now checks
 * and pre-mints EVERY episode of EVERY season concurrently, so this cache:
 *  - runs a bounded pool of 3 mint workers (each on its own parked WebView slot);
 *  - deduplicates requests per (tmdbId, type, season, episode);
 *  - pre-empts warm prefetch when the user selects/plays an episode (priority jumps queue);
 *  - keeps up to 160 session entries so a full show's episodes stay ready while browsing;
 *  - only writes media-segment prefetch for explicit Detail/Play/Next/Search mints, not for
 *    every show-wide prefetch episode (avoids 40 x multi-MB SwapCache churn).
 */
/** A vidfast candidate is only usable when its media segment answers 200/206 with bytes. */
internal fun vidfastSegmentHealthy(status: Int, bytes: Int): Boolean =
    (status == 200 || status == 206) && bytes > 0

internal object VidfastMintCache {
    private const val TAG = "IvriirDiag"
    private const val TTL_MS = 20 * 60_000L
    private const val MAX_ENTRIES = 160
    // Two separate Android processes (:mint0/:mint1), each hosting one WebView/Chromium renderer.
    // All WebViews in ONE process share a single renderer (measured 2026-12-17: 2 in-process
    // slots stretched 19-25 s mints to 33-43 s each, no aggregate gain). Separate processes let
    // protection JS actually run in parallel across cores — but Chromium only supports WebView
    // in multiple processes with distinct data directories on Android 9+ (API 28); Fire TV AFTMM
    // is Android 7.1 (API 25), so it stays on the serial in-process worker. In-process fallback
    // remains if binding fails on newer devices.
    // P2: warming is never serial. API 28+: two internal bound services (:mint0/:mint1) each
    // with a distinct WebView data-directory suffix. Fire TV API 25: slot 0 = this app's local
    // in-process WebView, slot 1 = the installed companion package com.ivriir.tv.mint (separate
    // package => its own WebView data directory/renderer on the TV, no PC helper).
    private const val POOL_SIZE = 2
    private const val SHOW_PREFETCH_MAX_ATTEMPTS = 2

    data class Entry(
        val tmdbId: Int,
        val type: String,
        val season: Int,
        val episode: Int,
        val url: String,
        val referer: String,
        val headers: Map<String, String>,
        val top: Int,
        val at: Long,
        /** Target the mint was asked for, so a proved 1080 top is not re-minted for 1080 or 4K. */
        val requested: Int = 0,
        /** Normalized rungs present in the captured master (e.g. [2160,1080,720,480]). */
        val rungs: List<Int> = emptyList(),
    )

    private data class Key(val tmdbId: Int, val type: String, val season: Int, val episode: Int)

    private class MintJob(
        val key: Key,
        val context: Context,
        val target: Int,
        @Volatile var source: String,
        @Volatile var priority: Boolean,
        val createdAt: Long = System.currentTimeMillis(),
        @Volatile var retries: Int = 0,
        val deferred: CompletableDeferred<Entry?> = CompletableDeferred(),
        val cancelled: AtomicBoolean = AtomicBoolean(false),
        val dropped: AtomicBoolean = AtomicBoolean(false),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val entries = object : LinkedHashMap<Key, Entry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Entry>?): Boolean =
            size > MAX_ENTRIES
    }
    private val jobs = HashMap<Key, MintJob>()
    private val pending = ArrayDeque<MintJob>()
    private val running = HashSet<MintJob>()
    private val failedAt = HashMap<Key, Long>()
    private val preferredSeason = HashMap<Pair<Int, String>, Int>()
    private val wake = Channel<Unit>(Channel.UNLIMITED)
    private val workers = List(POOL_SIZE) { slot -> scope.launch { workerLoop(slot) } }

    private fun log(msg: String) = Log.i(TAG, msg)

    private suspend fun workerLoop(slot: Int) {
        while (currentCoroutineContext().isActive) {
            val job = synchronized(lock) { pickNextLocked() }
            if (job == null) {
                runCatching { wake.receive() }
                continue
            }
            runJob(slot, job)
        }
    }

    private fun pickNextLocked(): MintJob? {
        if (pending.isEmpty()) return null
        val idx = pending.indexOfFirst { it.priority }
        val job = if (idx >= 0) pending.removeAt(idx) else pending.removeFirst()
        running.add(job)
        return job
    }

    fun status(tmdbId: Int, type: String, season: Int, episode: Int): Pair<Int, Int> {
        val key = Key(tmdbId, type, season, episode)
        synchronized(lock) {
            peekLocked(key)?.let { return 2 to it.top }
            if (jobs.containsKey(key)) return 1 to 0
            val failed = failedAt[key]?.let { System.currentTimeMillis() - it < 5 * 60_000L } == true
            if (failed) return 3 to 0
            return 0 to 0
        }
    }

    fun isActive(tmdbId: Int, type: String, season: Int, episode: Int): Boolean {
        val key = Key(tmdbId, type, season, episode)
        return synchronized(lock) { jobs.containsKey(key) }
    }

    fun anyActive(): Boolean = synchronized(lock) { jobs.isNotEmpty() }

    /**
     * Drop every in-flight/queued mint except [keep] (or all when keep is null). Completed entries
     * stay cached. Used when leaving Detail for playback so background show prefetch stops and
     * frees WebViews/CPU while the selected episode's mint (if needed) survives.
     */
    fun cancelAllExcept(
        tmdbId: Int? = null,
        type: String? = null,
        season: Int? = null,
        episode: Int? = null,
    ) {
        val keepKey = if (tmdbId != null && type != null && season != null && episode != null)
            Key(tmdbId, type, season, episode) else null
        val dropped = synchronized(lock) {
            val list = jobs.values.filter { keepKey == null || it.key != keepKey }
            list.forEach { job ->
                job.dropped.set(true)
                job.cancelled.set(true)
                if (jobs[job.key] === job) jobs.remove(job.key)
            }
            pending.removeAll { it.dropped.get() }
            list
        }
        dropped.forEach { it.deferred.complete(null) }
        if (dropped.isNotEmpty()) {
            log("premint cancel (dropped=${dropped.size} keep=${keepKey ?: "-"})")
        }
    }

    /** Back-out to Home/Search: cancel every in-flight mint; completed entries are kept. */
    fun cancel() = cancelAllExcept()

    /** Drop low-priority search/next/show prefetch (Detail needs no mint there). */
    fun cancelWarm() {
        val dropped = synchronized(lock) {
            val list = jobs.values.filter { it.source == "search" || it.source == "next" || it.source == "show" }
            list.forEach { job ->
                job.dropped.set(true)
                job.cancelled.set(true)
                if (jobs[job.key] === job) jobs.remove(job.key)
            }
            pending.removeAll { it.dropped.get() }
            list
        }
        dropped.forEach { it.deferred.complete(null) }
        if (dropped.isNotEmpty()) {
            log("premint cancel warm (dropped=${dropped.size})")
        }
    }

    /** Detail/Player request: high priority; joins/promotes an existing request for the same key. */
    fun start(
        context: Context,
        tmdbId: Int,
        type: String,
        season: Int,
        episode: Int,
        target: Int,
        source: String = "detail",
    ) = request(context, tmdbId, type, season, episode, target, priority = true, source = source)

    /** Search / next-episode / show-wide prefetch: joins the concurrent pool at lower priority. */
    fun warm(
        context: Context,
        tmdbId: Int,
        type: String,
        season: Int,
        episode: Int,
        target: Int,
        source: String = "search",
    ) = request(context, tmdbId, type, season, episode, target, priority = false, source = source)

    /**
     * Promote the currently browsed season's show-prefetch jobs so its episode tiles finish
     * first. Does not touch explicit Detail/Play requests.
     */
    fun preferSeason(tmdbId: Int, type: String, season: Int) {
        synchronized(lock) {
            preferredSeason[tmdbId to type] = season
            for (job in jobs.values) {
                if (job.source == "show") job.priority = job.key.season == season
            }
            val pendingMatch = pending.any { it.source == "show" && it.key.season == season }
            if (pendingMatch) {
                val victim = running.firstOrNull { it.source == "show" && it.key.season != season }
                if (victim != null) {
                    victim.cancelled.set(true)
                    log("premint preempt season=${season} victim=${victim.key.season}/${victim.key.episode}")
                }
            }
            wake.trySend(Unit)
        }
    }

    /**
     * Promote the focused episode's queued show-prefetch job to the front of the pending list
     * without cancelling the currently running mint (rapid D-pad focus changes must not thrash
     * the WebView). Completed entries and running jobs are no-ops.
     */
    fun focusEpisode(tmdbId: Int, type: String, season: Int, episode: Int) {
        val key = Key(tmdbId, type, season, episode)
        synchronized(lock) {
            if (peekLocked(key) != null) return
            if (running.any { it.key == key }) return
            val job = pending.firstOrNull { it.key == key && it.source == "show" } ?: return
            pending.remove(job)
            val explicit = pending.indexOfFirst { it.priority && it.source != "show" }
            if (explicit >= 0) pending.add(explicit, job) else pending.addFirst(job)
            log("premint focus tmdb=$tmdbId ep=$season/$episode")
            wake.trySend(Unit)
        }
    }

    private fun request(
        context: Context,
        tmdbId: Int,
        type: String,
        season: Int,
        episode: Int,
        target: Int,
        priority: Boolean,
        source: String,
    ) {
        val key = Key(tmdbId, type, season, episode)
        val want = QualityMenuPolicy.normalizeRung(target.coerceAtLeast(1))
        synchronized(lock) {
            val cached = peekLocked(key)
            if (cached != null) {
                val have = QualityMenuPolicy.normalizeRung(cached.top)
                if (have >= want || cached.requested >= want) {
                    log(
                        "premint cache tmdb=$tmdbId ep=$season/$episode top=${cached.top}p " +
                            "asked=${cached.requested}p age=${System.currentTimeMillis() - cached.at}ms src=$source",
                    )
                    if (priority && source != "show") {
                        // Promote a previously warm-sourced entry's prefetch? Entry is already ready;
                        // nothing to mint. Keep log cheap.
                    }
                    return
                }
            }
            failedAt.remove(key)
            val existing = jobs[key]
            if (existing != null) {
                if (priority && source != "show") {
                    existing.priority = true
                    existing.source = source
                    log(
                        "premint promote tmdb=$tmdbId ep=$season/$episode src=$source",
                    )
                    preemptIfNeededLocked(existing)
                } else {
                    log(
                        "premint join tmdb=$tmdbId ep=$season/$episode src=$source queued=${pending.any { it === existing }}",
                    )
                }
                wake.trySend(Unit)
                return
            }
            val showPreferred = source == "show" && preferredSeason[tmdbId to type] == season
            val job = MintJob(
                key = key,
                context = context,
                target = target,
                source = source,
                priority = priority || showPreferred,
            )
            jobs[key] = job
            pending.addLast(job)
            log(
                "premint queued tmdb=$tmdbId ep=$season/$episode target=${target}p " +
                    "src=$source priority=${job.priority} pending=${pending.size}",
            )
            if (job.priority) preemptIfNeededLocked(job)
            wake.trySend(Unit)
        }
    }

    private fun preemptIfNeededLocked(job: MintJob) {
        if (running.size < POOL_SIZE) return
        val victim = running.firstOrNull { it !== job && it.key != job.key && !it.cancelled.get() && when {
            job.source == "show" -> it.source == "show" && it.key.season != job.key.season
            else -> it.source == "show" || !it.priority
        } } ?: return
        victim.cancelled.set(true)
        log(
            "premint preempt tmdb=${victim.key.tmdbId} ep=${victim.key.season}/${victim.key.episode} " +
                "for=${job.key.season}/${job.key.episode} src=${job.source}",
        )
    }

    private fun runJob(slot: Int, job: MintJob) {
        val key = job.key
        val t0 = System.currentTimeMillis()
        val activeNow = synchronized(lock) { running.size }
        log(
            "premint start tmdb=${key.tmdbId} ep=${key.season}/${key.episode} " +
                "target=${job.target}p src=${job.source} slot=$slot conc=$activeNow",
        )
        log("premint mint-begin tmdb=${key.tmdbId} src=${job.source} slot=$slot")
        val timeoutMs = when (job.source) {
            "show" -> 60_000L
            // Playback-time proactive 1080p mints share the Fire TV with active video;
            // measured 2026-12-17: Alcatraz S1E3 took >25 s under playback and the old
            // 25 s default timed out before the playlist arrived.
            "play", "detail", "player" -> 45_000L
            else -> VidfastDirect.TIMEOUT_MS
        }
        val attempt = runCatching {
            // Real parallelism: one worker process per slot (own Chromium renderer). Null when
            // binding fails, in which case the local in-process WebView keeps working.
            val remote = VidfastRemoteMint.resolve(
                context = job.context,
                slot = slot,
                tmdbId = key.tmdbId,
                type = key.type,
                season = key.season,
                episode = key.episode,
                timeoutMs = timeoutMs,
                cancel = { job.cancelled.get() || job.dropped.get() },
            )
            remote ?: VidfastDirect.resolveAttempt(
                context = job.context,
                tmdbId = key.tmdbId,
                type = key.type,
                season = key.season,
                episode = key.episode,
                // Show-wide prefetch runs 2 separate-process workers; each protection JS pass
                // gets its own renderer. Explicit tap/play mints keep the tighter budget because
                // they preempt the pool and run solo.
                timeoutMs = timeoutMs,
                cancel = { job.cancelled.get() || job.dropped.get() },
                slot = slot,
            )
        }.getOrNull()

        if (job.dropped.get()) {
            synchronized(lock) {
                running.remove(job)
                if (jobs[key] === job) jobs.remove(key)
            }
            job.deferred.complete(null)
            log("premint dropped tmdb=${key.tmdbId} ep=${key.season}/${key.episode}")
            return
        }
        if (job.cancelled.get()) {
            job.cancelled.set(false)
            var requeued = false
            synchronized(lock) {
                running.remove(job)
                if (!job.dropped.get() && jobs[key] === job) {
                    pending.addFirst(job)
                    requeued = true
                }
            }
            if (!requeued) {
                job.deferred.complete(null)
            } else {
                android.util.Log.i(
                    TAG,
                    "premint preempted-requeue tmdb=${key.tmdbId} ep=${key.season}/${key.episode} " +
                        "src=${job.source} dt=${System.currentTimeMillis() - t0}ms",
                )
                wake.trySend(Unit)
            }
            return
        }

        val firstStream = attempt?.stream
        val probeCandidates = buildList {
            firstStream?.let(::add)
            addAll(attempt?.alternatives.orEmpty())
        }
        if (firstStream != null) {
            // Probe the captured playlist(s). The WebView page can retry a failed upstream host
            // (sun1 500 -> sun2 within ms); prefer the newest URL and fall back across the grace
            // window's candidates. Single-rendition captures get their real rung from the first
            // segment's H.264 SPS inside VidfastDirect.probe.
            var st: VidfastDirect.Stream? = null
            var chosenProbe: JSONObject? = null
            var lastProbe: JSONObject? = null
            var rungList: List<Int> = emptyList()
            for (cand in probeCandidates) {
                val p = runCatching {
                    VidfastDirect.probe(cand.url, cand.headers, validate = true)
                }.getOrNull()
                lastProbe = p ?: lastProbe
                val rungs = p?.optString("rungs", "")
                    ?.split(',')
                    ?.mapNotNull { it.trim().toIntOrNull() }
                    ?.filter { it > 0 }
                    ?.distinct()
                    ?.sortedDescending()
                    ?: emptyList()
                if (rungs.isNotEmpty() &&
                    vidfastSegmentHealthy(
                        p?.optInt("segmentStatus", 0) ?: 0,
                        p?.optInt("segmentBytes", 0) ?: 0,
                    )
                ) {
                    st = cand
                    chosenProbe = p
                    rungList = rungs
                    break
                }
                if (rungs.isNotEmpty()) {
                    log(
                        "premint reject tmdb=${key.tmdbId} ep=${key.season}/${key.episode} " +
                            "rungs=${rungs.joinToString("/")} segmentStatus=${p?.optInt("segmentStatus", 0)} " +
                            "segmentBytes=${p?.optInt("segmentBytes", 0)} " +
                            "host=${runCatching { java.net.URI(cand.url).host }.getOrNull() ?: "-"}",
                    )
                }
            }
            val top = rungList.maxOrNull() ?: 0
            if (st == null || top <= 0) {
                if (job.source == "show" && job.retries + 1 < SHOW_PREFETCH_MAX_ATTEMPTS) {
                    job.retries += 1
                    synchronized(lock) {
                        running.remove(job)
                        // Retry at the tail so one failing episode never delays the rest of the
                        // selected season's first pass (badges are already shown by vixsrc).
                        if (jobs[key] === job) pending.addLast(job)
                    }
                    log(
                        "premint retry tmdb=${key.tmdbId} ep=${key.season}/${key.episode} " +
                            "attempt=${job.retries + 1} reason=probe_no_rungs " +
                            "cands=${probeCandidates.size} dt=${System.currentTimeMillis() - t0}ms",
                    )
                    wake.trySend(Unit)
                    return
                }
                synchronized(lock) {
                    running.remove(job)
                    if (jobs[key] === job) jobs.remove(key)
                    failedAt[key] = System.currentTimeMillis()
                }
                log(
                    "premint failed tmdb=${key.tmdbId} ep=${key.season}/${key.episode} " +
                        "dt=${System.currentTimeMillis() - t0}ms stage=probe_no_rungs " +
                        "detail=captured playlist had no playable variant/segment src=${job.source} slot=$slot " +
                        "cands=${probeCandidates.size} " +
                        "probe=${lastProbe?.toString()?.take(520)} urlPath=" +
                        "${runCatching { java.net.URI(firstStream.url).path }.getOrNull()?.takeLast(90)} " +
                        "host=${runCatching { java.net.URI(firstStream.url).host }.getOrNull()} " +
                        "urlTail=${firstStream.url.takeLast(30)}",
                )
                job.deferred.complete(null)
                return
            }
            val e = Entry(
                tmdbId = key.tmdbId,
                type = key.type,
                season = key.season,
                episode = key.episode,
                url = st.url,
                referer = st.referer,
                headers = st.headers,
                top = top,
                at = System.currentTimeMillis(),
                requested = job.target,
                rungs = rungList,
            )
            synchronized(lock) {
                entries[key] = e
                running.remove(job)
                if (jobs[key] === job) jobs.remove(key)
                failedAt.remove(key)
            }
            log(
                "premint done tmdb=${key.tmdbId} ep=${key.season}/${key.episode} top=${top}p " +
                    "rungs=${rungList.joinToString("/")} dt=${System.currentTimeMillis() - t0}ms " +
                    "src=${job.source} slot=$slot cands=${probeCandidates.size} " +
                    "detected=${chosenProbe?.optString("detected", "")} " +
                    "host=${runCatching { java.net.URI(st.url).host }.getOrNull() ?: "-"}",
            )
            job.deferred.complete(e)
            // Background segment prefetch removed: for a "play" mint it raced the player with a
            // hardcoded 4K first segment (14.5 MB) — catastrophic on a 4 Mbps link where the
            // player had correctly chosen 720p. Master/playlist reads are tiny; the player loads
            // its sustainably chosen rung itself.
        } else {
            if (job.source == "show" && job.retries + 1 < SHOW_PREFETCH_MAX_ATTEMPTS) {
                job.retries += 1
                synchronized(lock) {
                    running.remove(job)
                    // Retry at the tail so one failing episode never delays the rest of the
                    // selected season's first pass.
                    if (jobs[key] === job) pending.addLast(job)
                }
                log(
                    "premint retry tmdb=${key.tmdbId} ep=${key.season}/${key.episode} " +
                        "attempt=${job.retries + 1} reason=${attempt?.stage} " +
                        "detail=${attempt?.detail} dt=${System.currentTimeMillis() - t0}ms",
                )
                wake.trySend(Unit)
                return
            }
            synchronized(lock) {
                running.remove(job)
                if (jobs[key] === job) jobs.remove(key)
                failedAt[key] = System.currentTimeMillis()
            }
            log(
                "premint failed tmdb=${key.tmdbId} ep=${key.season}/${key.episode} " +
                    "dt=${System.currentTimeMillis() - t0}ms stage=${attempt?.stage} " +
                    "detail=${attempt?.detail} src=${job.source} slot=$slot",
            )
            job.deferred.complete(null)
        }
    }

    /**
     * Wait for this exact episode's mint. timeoutMs <= 0 waits indefinitely (show prefetch queue);
     * a bounded timeout returns null if the mint has not settled in time. Returns a cached entry
     * immediately when one already exists.
     */
    suspend fun await(
        tmdbId: Int,
        type: String,
        season: Int,
        episode: Int,
        timeoutMs: Long,
    ): Entry? {
        val key = Key(tmdbId, type, season, episode)
        peek(tmdbId, type, season, episode)?.let { return it }
        val job = synchronized(lock) { jobs[key] } ?: return peek(tmdbId, type, season, episode)
        return if (timeoutMs <= 0L) {
            job.deferred.await()
        } else {
            withTimeoutOrNull(timeoutMs) { job.deferred.await() }
                ?: peek(tmdbId, type, season, episode)
        }
    }

    private fun peekLocked(key: Key): Entry? {
        val e = entries[key] ?: return null
        if (System.currentTimeMillis() - e.at > TTL_MS) {
            entries.remove(key)
            return null
        }
        return e
    }

    fun peek(tmdbId: Int, type: String, season: Int, episode: Int): Entry? {
        val key = Key(tmdbId, type, season, episode)
        return synchronized(lock) { peekLocked(key) }
    }

    /** Adopt the ready stream for this title; entry stays in the session LRU. */
    fun take(tmdbId: Int, type: String, season: Int, episode: Int): Entry? =
        peek(tmdbId, type, season, episode)
}

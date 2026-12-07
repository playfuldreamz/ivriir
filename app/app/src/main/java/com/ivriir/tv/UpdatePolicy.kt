package com.ivriir.tv

/**
 * Pure self-update policy: version parsing/comparison and release/asset selection.
 *
 * No Android and no HTTP here on purpose — every rule that decides "is this an update, and which
 * file would we install" is unit-testable. The caller supplies already-parsed JSON.
 */
object UpdatePolicy {

    /** Semver triple. [encoded] is monotonic so ordering never depends on list order. */
    data class Version(val major: Int, val minor: Int, val patch: Int) : Comparable<Version> {
        val encoded: Int get() = major * 10_000 + minor * 100 + patch
        override fun compareTo(other: Version): Int = encoded.compareTo(other.encoded)
    }

    /**
     * Parse `v1.2.3` or `1.2.3`. Returns null for anything else (junk, extra segments, `-rc1`
     * suffixes), so a malformed tag can never win by accident.
     */
    fun parseVersion(tag: String?): Version? {
        val t = tag?.trim()?.removePrefix("v") ?: return null
        val parts = t.split(".")
        if (parts.size != 3) return null
        val nums = parts.map { p -> p.toIntOrNull() ?: return null }
        if (nums.any { it < 0 }) return null
        return Version(nums[0], nums[1], nums[2])
    }

    /** Strictly newer only: equal or older is not an update (no downgrades, no re-installs). */
    fun isNewer(candidate: Version, current: Version): Boolean = candidate > current

    data class Release(
        val tagName: String?,
        val name: String?,
        val body: String?,
        val draft: Boolean,
        val prerelease: Boolean,
        /** Asset names offered by this release. */
        val assets: List<String>,
        /** Size in bytes per asset name, for the size check. */
        val assetSizes: Map<String, Long>,
    )

    /** The single `.apk` asset, deterministically first by name; null when there is none. */
    fun pickAsset(release: Release): Pair<String, Long>? =
        release.assets.filter { it.endsWith(".apk", ignoreCase = true) }
            .sorted()
            .firstOrNull()
            ?.let { it to (release.assetSizes[it] ?: -1L) }

    /**
     * Best installable release, or null when nothing is newer.
     *
     * Skips drafts and pre-releases, skips tags that do not parse or are not strictly newer, and
     * requires an APK asset. The highest surviving version wins, so a mis-ordered list is harmless.
     */
    fun pickRelease(releases: List<Release>, current: Version): Release? =
        releases.asSequence()
            .filter { !it.draft && !it.prerelease }
            .mapNotNull { r -> parseVersion(r.tagName)?.let { v -> r to v } }
            .filter { (_, v) -> isNewer(v, current) }
            .filter { (r, _) -> pickAsset(r) != null }
            .maxByOrNull { (_, v) -> v.encoded }
            ?.first

    /** Human "1.2.3" for a tag, or the raw tag when it does not parse. */
    fun displayVersion(tag: String?): String =
        parseVersion(tag)?.let { "${it.major}.${it.minor}.${it.patch}" } ?: (tag ?: "?")
}

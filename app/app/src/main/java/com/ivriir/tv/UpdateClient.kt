package com.ivriir.tv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Talks to GitHub Releases: fetch, pick, download, verify, and hand off to the installer.
 *
 * All Android/IO lives here; the deciding rules are in [UpdatePolicy] so they stay unit-testable.
 */
object UpdateClient {
    private const val TAG = "IvriirDiag"
    private const val REPO = "playfuldreamz/ivriir"
    private const val UA = "Ivriir-AndroidTV"

    sealed interface Check {
        data object UpToDate : Check
        data class Available(
            val versionCode: Int,
            val versionName: String,
            val notes: String,
            val assetUrl: String,
            val assetSize: Long,
        ) : Check
        /** Offline, rate-limited, no release, or a build that cannot self-update. */
        data class Unavailable(val reason: String) : Check
    }

    fun installedVersionCode(context: Context): Int =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionCode }
            .getOrDefault(0)

    /**
     * QA only: point the check at a local/alternate releases endpoint instead of GitHub.
     *
     * Set by the `updateUrl` intent extra so the emulator can be driven against a local server
     * before a real release exists. Reset to the default (null) on a normal launch.
     */
    var qaReleasesUrl: String? = null

    fun releasesUrl(): String = qaReleasesUrl ?: "https://api.github.com/repos/$REPO/releases?per_page=10"

    fun installedVersionName(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrDefault("?") ?: "?"

    /** Ask GitHub. Never throws; offline and rate limits degrade to [Check.Unavailable]. */
    suspend fun check(context: Context): Check = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(releasesUrl())
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", UA)
                .build()
            val (code, body) = HttpEngine.client.newCall(req).execute().use { r ->
                r.code to (r.body?.string() ?: "")
            }
            if (code != 200) return@runCatching Check.Unavailable("http $code")

            val releases = parseReleases(body)
            val current = UpdatePolicy.displayVersion(installedVersionName(context))
                .let(UpdatePolicy::parseVersion) ?: return@runCatching Check.Unavailable("no version")
            val best = UpdatePolicy.pickRelease(releases, current)
                ?: return@runCatching Check.UpToDate
            val asset = parseAsset(best, body) ?: return@runCatching Check.Unavailable("no apk")

            val v = UpdatePolicy.parseVersion(best.tagName)!!
            Check.Available(
                versionCode = v.encoded,
                versionName = UpdatePolicy.displayVersion(best.tagName),
                notes = best.body.orEmpty().take(1500),
                assetUrl = asset.first,
                assetSize = asset.second,
            )
        }.getOrElse { Check.Unavailable(it.javaClass.simpleName) }
    }

    private fun parseReleases(json: String): List<UpdatePolicy.Release> {
        val arr = JSONArray(json)
        val out = ArrayList<UpdatePolicy.Release>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val assets = o.optJSONArray("assets") ?: JSONArray()
            val names = ArrayList<String>(assets.length())
            val sizes = HashMap<String, Long>()
            for (j in 0 until assets.length()) {
                val a = assets.getJSONObject(j)
                val n = a.optString("name")
                names.add(n)
                sizes[n] = a.optLong("size", -1L)
            }
            out.add(
                UpdatePolicy.Release(
                    tagName = o.optString("tag_name"),
                    name = o.optString("name"),
                    body = o.optString("body"),
                    draft = o.optBoolean("draft"),
                    prerelease = o.optBoolean("prerelease"),
                    assets = names,
                    assetSizes = sizes,
                ),
            )
        }
        return out
    }

    /** Resolve the chosen asset to (downloadUrl, size) from the raw JSON. */
    private fun parseAsset(release: UpdatePolicy.Release, json: String): Pair<String, Long>? {
        val pick = UpdatePolicy.pickAsset(release) ?: return null
        val arr = JSONArray(json)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("tag_name") != release.tagName) continue
            val assets = o.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val a = assets.getJSONObject(j)
                if (a.optString("name") == pick.first) {
                    val url = a.optString("browser_download_url")
                    if (url.isNotEmpty()) return url to a.optLong("size", -1L)
                }
            }
        }
        return null
    }

    /** Directory the APKs land in. Cleared of old files after a successful handoff. */
    fun updatesDir(context: Context): File = File(context.cacheDir, "updates").apply { mkdirs() }

    /**
     * Download [url] to `updates/<versionCode>.apk`, reporting 0..100.
     *
     * Returns the file, or null on any failure (caller shows a message). Cancellation-safe: a
     * partially written file is deleted.
     */
    suspend fun download(
        context: Context,
        url: String,
        versionCode: Int,
        onProgress: (Int) -> Unit,
    ): File? = withContext(Dispatchers.IO) {
        val target = File(updatesDir(context), "$versionCode.apk")
        // Start from zero: a same-named file from an earlier attempt (e.g. a different build of the
        // same version) would otherwise be appended to, and the installer could take the stale copy
        // (measured on the TV: a re-published same-version APK installed as a no-op).
        target.delete()
        runCatching {
            val req = Request.Builder().url(url).header("User-Agent", UA).build()
            HttpEngine.client.newCall(req).execute().use { r ->
                if (r.code != 200) return@runCatching null
                val total = r.body?.contentLength() ?: -1L
                val sink = target.outputStream()
                var read = 0L
                val buf = ByteArray(64 * 1024)
                r.body!!.byteStream().use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        sink.write(buf, 0, n)
                        read += n
                        if (total > 0) onProgress(((read * 100) / total).toInt().coerceIn(0, 100))
                    }
                }
                sink.close()
                onProgress(100)
            }
            target
        }.getOrElse {
            android.util.Log.w(TAG, "update download failed ${it.javaClass.simpleName}")
            target.delete()
            null
        }
    }

    /**
     * Verify a downloaded APK is really this app, from the same signer, and newer.
     *
     * Returns null when good, else a user-facing reason. The signer check is what turns a
     * debug-signed install refusing a release APK into a readable message instead of a cryptic
     * installer failure.
     */
    fun verify(context: Context, apk: File, expectedSize: Long): String? {
        if (!apk.exists() || apk.length() < 1024) return "download incomplete"
        if (expectedSize > 0 && apk.length() != expectedSize) {
            return "size mismatch (${apk.length()} vs $expectedSize)"
        }
        val pm = context.packageManager
        val archive = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageArchiveInfo(
                    apk.path,
                    PackageManager.PackageInfoFlags.of(
                        PackageManager.GET_SIGNING_CERTIFICATES.toLong(),
                    ),
                )
            } else {
                // The signature flag must be passed to the ARCHIVE read too, or archive.signatures
                // is null on the API 25 path and verification dies with "could not read signatures"
                // (measured on the Fire TV: flag 0 gave no certs).
                @Suppress("DEPRECATION")
                val flag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
                           else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
                pm.getPackageArchiveInfo(apk.path, flag)
            }
        }.getOrNull() ?: return "not a valid apk"

        if (archive.packageName != context.packageName) return "wrong package ${archive.packageName}"

        val newCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode.toInt()
                      else @Suppress("DEPRECATION") archive.versionCode
        if (newCode <= installedVersionCode(context)) return "not newer ($newCode)"

        // Same signer as the installed build. API 28+ uses the cert set; Fire OS 7 (API 25) only has
        // the deprecated signatures array.
        val installedSigs = signerDigests(pm, context.packageName, archive = null)
        val archiveSigs = signerDigests(pm, context.packageName, archive = archive)
        if (installedSigs.isEmpty() || archiveSigs.isEmpty()) return "could not read signatures"
        if (installedSigs != archiveSigs) return "different signing key (debug vs release build?)"

        return null
    }

    /** SHA-256 of each signer cert, sorted, so set-equal is a plain string compare. */
    private fun signerDigests(
        pm: PackageManager,
        pkg: String,
        archive: android.content.pm.PackageInfo?,
    ): List<String> {
        val raw: Array<android.content.pm.Signature> = runCatching {
            if (Build.VERSION.SDK_INT >= 28) {
                val info = archive?.signingInfo
                    ?: pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
                info?.apkContentsSigners ?: emptyArray()
            } else {
                @Suppress("DEPRECATION")
                val info = archive ?: pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION") info.signatures ?: emptyArray()
            }
        }.getOrDefault(emptyArray())
        return raw.map {
            MessageDigest.getInstance("SHA-256").digest(it.toByteArray())
                .joinToString("") { b -> "%02x".format(b) }
        }.sorted()
    }

    /**
     * Hand the APK to the system installer via FileProvider (never `file://`).
     *
     * Returns false when API 26+ has not granted unknown-source installs, in which case
     * [unknownSourcesIntent] should be shown first. API 25 has no such gate.
     */
    fun install(context: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            return false
        }
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            android.util.Log.w(TAG, "install intent failed ${it.javaClass.simpleName}")
            return false
        }
        return true
    }

    /** Settings page for the unknown-sources gate (API 26+ only). */
    fun unknownSourcesIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < 26) return null
        return Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
            .setData(Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Delete every cached APK except [keep] (the one just handed to the installer). */
    fun cleanOld(context: Context, keep: File?) {
        updatesDir(context).listFiles()?.forEach { f ->
            if (keep == null || f.name != keep.name) runCatching { f.delete() }
        }
    }

    /** Remove any cached APK whose version is already installed (called once at launch). */
    fun cleanInstalled(context: Context) {
        // Files are named by the ENCODED version (see Check.Available.versionCode), so compare in
        // that same unit: the installed versionName encoded. Comparing against the platform
        // versionCode never matched and the upgraded APK was left behind (measured: 202.apk sat
        // next to a versionCode-4 install).
        val installed = UpdatePolicy.parseVersion(installedVersionName(context))?.encoded ?: return
        updatesDir(context).listFiles()?.forEach { f ->
            val code = f.name.substringBefore('.').toIntOrNull()
            if (code != null && code <= installed) runCatching { f.delete() }
        }
    }
}

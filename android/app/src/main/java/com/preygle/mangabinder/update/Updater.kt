package com.preygle.mangabinder.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.preygle.mangabinder.data.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

data class Release(val version: String, val notes: String, val url: String)

sealed interface UpdateState {
    data object Idle : UpdateState
    data class Downloading(val progress: Float) : UpdateState
    data object Verifying : UpdateState
    data object Installing : UpdateState
    data class Failed(val message: String) : UpdateState
}

/** -1, 0 or 1 comparing dotted versions ("0.10.0" > "0.9.3"). */
fun compareVersions(a: String, b: String): Int {
    val pa = a.split(".").map { it.toIntOrNull() ?: 0 }
    val pb = b.split(".").map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val d = pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 }
        if (d != 0) return if (d > 0) 1 else -1
    }
    return 0
}

/** The SHA-256 a `sha256sum` listing gives for one file, or null. */
fun checksumFor(listing: String, file: String): String? =
    listing.lineSequence()
        .map { it.trim().split(Regex("\\s+")) }
        .firstOrNull { it.size == 2 && it[1].removePrefix("*") == file }
        ?.get(0)?.lowercase()?.takeIf { it.length == 64 }

/** "…/releases/tag/v1.2.3" -> "1.2.3" */
fun versionFromReleaseUrl(url: String?): String? =
    url?.let { Regex("/releases/tag/v(\\d+\\.\\d+\\.\\d+)$").find(it)?.groupValues?.get(1) }

/**
 * In-app updates from this project's GitHub releases. The latest release is checked at start-up
 * (at most every few hours); when it is newer, its APK is downloaded, checked against the release's
 * SHA256SUMS.txt and handed to Android's package installer, which asks the user to confirm. Android
 * itself refuses an APK signed with a different key, so only our own builds can be installed.
 */
class Updater(context: Context, private val http: OkHttpClient, val currentVersion: String) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _latest = MutableStateFlow(savedRelease())
    /** The newest release seen, if it's newer than this app. */
    val latest = _latest.asStateFlow()
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = _state.asStateFlow()
    private val _dismissed = MutableStateFlow(prefs.getString(KEY_DISMISSED, "").orEmpty())
    /** The version the user chose "Later" for; its banner stays hidden. */
    val dismissed = _dismissed.asStateFlow()
    private val _checking = MutableStateFlow(false)
    val checking = _checking.asStateFlow()

    init {
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    // Android's "Update this app?" screen (and, the first time, the switch that
                    // allows MangaBinder to install apps)
                    PackageInstaller.STATUS_PENDING_USER_ACTION ->
                        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                            ?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    PackageInstaller.STATUS_SUCCESS -> _state.value = UpdateState.Idle // the app restarts on the new version
                    PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = UpdateState.Failed("Update cancelled.")
                    else -> _state.value = UpdateState.Failed(
                        "The update couldn't be installed" +
                            (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)?.let { ": $it" } ?: ".")
                    )
                }
            }
        }, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun isNewer(release: Release?): Boolean = release != null && compareVersions(release.version, currentVersion) > 0

    /** Looks for a newer release; without [force], at most once every [CHECK_EVERY_MS]. */
    suspend fun check(force: Boolean = false): Result<Release?> {
        if (!force && System.currentTimeMillis() - prefs.getLong(KEY_CHECKED_AT, 0) < CHECK_EVERY_MS) {
            return Result.success(_latest.value)
        }
        if (_checking.value) return Result.success(_latest.value)
        _checking.value = true
        return try {
            val release = runCatching { fromApi() }.getOrElse { fromRedirect() }
            prefs.edit()
                .putLong(KEY_CHECKED_AT, System.currentTimeMillis())
                .putString(KEY_LATEST, release?.let { json.encodeToString(Saved.serializer(), Saved(it.version, it.notes, it.url)) })
                .apply()
            _latest.value = release
            Result.success(release)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            _checking.value = false
        }
    }

    fun dismiss(version: String) {
        prefs.edit().putString(KEY_DISMISSED, version).apply()
        _dismissed.value = version
        _state.value = UpdateState.Idle // also clears a failed or cancelled attempt, so the banner goes away
    }

    /** Downloads, verifies and hands the release's APK to Android's installer. */
    suspend fun install(release: Release) {
        val busy = _state.value
        if (busy is UpdateState.Downloading || busy is UpdateState.Verifying || busy is UpdateState.Installing) return
        val apk = File(app.cacheDir, "update.apk")
        try {
            download(release.version, apk)
            _state.value = UpdateState.Installing
            commit(apk)
        } catch (e: Exception) {
            _state.value = UpdateState.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            apk.delete()
        }
    }

    /** GitHub's API gives the notes too, but allows only 60 requests an hour per network address. */
    private suspend fun fromApi(): Release? {
        val body = get("https://api.github.com/repos/$REPO/releases/latest", "application/vnd.github+json")
        val dto = json.decodeFromString(ApiRelease.serializer(), body)
        val version = dto.tag_name.removePrefix("v").takeIf { VERSION.matches(it) } ?: return null
        // A release without the Android app (e.g. a desktop-only fix) isn't an update for us
        if (dto.assets.none { it.name == APK }) return null
        return Release(version, dto.body.orEmpty(), dto.html_url ?: "https://github.com/$REPO/releases/tag/v$version")
    }

    /** When the API refuses, the version is where github.com/…/releases/latest redirects to. */
    private suspend fun fromRedirect(): Release? {
        val noRedirects = http.newBuilder().followRedirects(false).build()
        val response = noRedirects.newCall(Request.Builder().url("https://github.com/$REPO/releases/latest").build()).await()
        val version = response.use { versionFromReleaseUrl(it.header("Location")) } ?: return null
        return Release(version, "", "https://github.com/$REPO/releases/tag/v$version")
    }

    private suspend fun download(version: String, dest: File) = withContext(Dispatchers.IO) {
        val dir = "https://github.com/$REPO/releases/download/v$version"
        _state.value = UpdateState.Downloading(0f)
        val want = checksumFor(get("$dir/SHA256SUMS.txt"), APK)
            ?: throw IOException("This release has no checksum for the app, so it can't be installed safely.")

        val sha = MessageDigest.getInstance("SHA-256")
        http.newCall(Request.Builder().url("$dir/$APK").build()).await().use { response ->
            if (response.code == 404) throw IOException("This release has no Android app.")
            if (!response.isSuccessful) throw IOException("Download failed (HTTP ${response.code}).")
            val body = response.body ?: throw IOException("Download failed.")
            val total = body.contentLength()
            var got = 0L
            body.byteStream().use { input ->
                dest.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        got += n
                        if (got > MAX_APK_BYTES) throw IOException("The download is larger than expected.")
                        out.write(buffer, 0, n)
                        sha.update(buffer, 0, n)
                        if (total > 0) _state.value = UpdateState.Downloading(got / total.toFloat())
                    }
                }
            }
        }
        _state.value = UpdateState.Verifying
        val hex = sha.digest().joinToString("") { "%02x".format(it) }
        if (hex != want) throw IOException("The download didn't match the release's checksum, so it wasn't installed.")
    }

    private suspend fun commit(apk: File) = withContext(Dispatchers.IO) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            .apply { setAppPackageName(app.packageName) }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite(APK, 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val status = Intent(ACTION).setPackage(app.packageName)
            // Mutable: the installer adds the status and the confirmation intent to it
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(app, id, status, flags).intentSender)
        }
    }

    private suspend fun get(url: String, accept: String? = null): String {
        val request = Request.Builder().url(url).apply { if (accept != null) header("Accept", accept) }.build()
        return http.newCall(request).await().use {
            if (!it.isSuccessful) throw IOException("GitHub returned ${it.code}")
            it.body?.string().orEmpty()
        }
    }

    private fun savedRelease(): Release? = prefs.getString(KEY_LATEST, null)?.let {
        runCatching { json.decodeFromString(Saved.serializer(), it) }.getOrNull()?.let { s -> Release(s.version, s.notes, s.url) }
    }

    @Serializable
    private class Saved(val version: String, val notes: String, val url: String)

    @Suppress("PropertyName")
    @Serializable
    private class ApiRelease(val tag_name: String, val body: String? = null, val html_url: String? = null, val assets: List<Asset> = emptyList())

    @Serializable
    private class Asset(val name: String)

    companion object {
        const val REPO = "Preygle/manga-downloader"
        const val APK = "MangaBinder.apk"
        private const val ACTION = "com.preygle.mangabinder.UPDATE_STATUS"
        private const val KEY_CHECKED_AT = "checked_at"
        private const val KEY_LATEST = "latest"
        private const val KEY_DISMISSED = "dismissed"
        private const val CHECK_EVERY_MS = 6 * 3600_000L
        private const val MAX_APK_BYTES = 128L shl 20
        private val VERSION = Regex("^\\d+\\.\\d+\\.\\d+$")
    }
}

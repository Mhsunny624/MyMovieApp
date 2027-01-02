package com.mymovieapp.app.data

import android.content.Context
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Looks for a newer version on GitHub (the latest release), downloads its APK and hands it to the system installer. */
object Updater {
    private const val REPO = "Mhsunny624/MyMovieApp"

    class Current(val code: Long, val name: String)
    class Release(val code: Long, val name: String, val apkUrl: String, val size: Long, val notes: String)

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    fun current(ctx: Context): Current {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return Current(PackageInfoCompat.getLongVersionCode(pi), pi.versionName ?: "")
    }

    /** null = nothing has been published yet. Throws IOException with a readable message. */
    suspend fun latest(): Release? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("https://api.github.com/repos/$REPO/releases/latest")
            .header("Accept", "application/vnd.github+json").build()
        http.newCall(req).execute().use { r ->
            if (r.code == 404) return@use null
            if (!r.isSuccessful) throw IOException(
                if (r.code == 403 || r.code == 429) "GitHub is limiting requests right now. Try again in a few minutes."
                else "GitHub answered with error ${r.code}."
            )
            val o = try { JSONObject(r.body?.string().orEmpty()) } catch (e: org.json.JSONException) { throw IOException("GitHub's answer couldn't be read.") }
            val tag = o.optString("tag_name")
            val code = tag.removePrefix("v").toLongOrNull() ?: throw IOException("The latest release has an unexpected name ($tag).")
            val assets = o.optJSONArray("assets")
            var url: String? = null
            var size = 0L
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk", true)) { url = a.optString("browser_download_url"); size = a.optLong("size"); break }
            }
            if (url.isNullOrBlank()) throw IOException("The latest release has no app file attached.")
            Release(code, o.optString("name").ifBlank { tag }, url, size, o.optString("body").trim())
        }
    }

    /** What the background download is doing. The update screen and the notification both follow it. */
    sealed interface Dl {
        object Idle : Dl
        class Running(val r: Release, val done: Long, val total: Long, val bps: Long) : Dl
        class Done(val file: File) : Dl
        class Err(val msg: String) : Dl
    }
    val dl = kotlinx.coroutines.flow.MutableStateFlow<Dl>(Dl.Idle)

    /**
     * Downloads the APK and can pick up where it stopped: a dropped connection (phone in the background, Wi-Fi hiccup) keeps
     * the part already saved and carries on, instead of starting over.
     */
    suspend fun download(ctx: Context, r: Release, onProgress: (done: Long, total: Long, bytesPerSec: Long) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "MyMovieApp-${r.code}.apk")
        val part = File(dir, "MyMovieApp-${r.code}.apk.part")
        dir.listFiles()?.filter { it.name != out.name && it.name != part.name }?.forEach { it.delete() }
        if (out.exists() && out.length() > 1_000_000 && (r.size <= 0 || out.length() == r.size)) { onProgress(out.length(), out.length(), 0L); return@withContext out }
        out.delete()
        var fails = 0
        while (true) {
            try {
                val have = if (part.exists()) part.length() else 0L
                val b = Request.Builder().url(r.apkUrl)
                if (have > 0) b.header("Range", "bytes=$have-")
                http.newCall(b.build()).execute().use { resp ->
                    if (resp.code == 416) return@use          // already have everything
                    if (!resp.isSuccessful) throw IOException("The download failed (error ${resp.code}).")
                    val body = resp.body ?: throw IOException("The download was empty.")
                    val resume = resp.code == 206 && have > 0
                    val start = if (resume) have else 0L
                    val total = (body.contentLength().takeIf { it > 0 }?.let { it + start }) ?: r.size
                    body.byteStream().use { ins ->
                        java.io.FileOutputStream(part, resume).use { os ->
                            val buf = ByteArray(64 * 1024)
                            var n = start
                            var last = 0L
                            val t0 = System.currentTimeMillis()
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val k = ins.read(buf)
                                if (k < 0) break
                                os.write(buf, 0, k)
                                n += k
                                val now = System.currentTimeMillis()
                                if (now - last > 150) { last = now; onProgress(n, total, (n - start) * 1000 / maxOf(1L, now - t0)) }
                            }
                        }
                    }
                }
                if (r.size > 0 && part.length() < r.size) throw IOException("The connection dropped.")
                break
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: IOException) {
                fails++
                if (fails > 60) throw IOException("The download kept stopping. Check the connection and try again; it will carry on from where it got to.")
                kotlinx.coroutines.delay(minOf(fails * 2000L, 15000L))
            }
        }
        if (part.length() < 1_000_000) { part.delete(); throw IOException("The download looks incomplete. Try again.") }
        if (!part.renameTo(out)) throw IOException("Couldn't save the downloaded file.")
        onProgress(out.length(), out.length(), 0L)
        out
    }

    /** false = Android first needs "Install unknown apps" switched on for this app; its settings page was opened. */
    fun install(ctx: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {}
            return false
        }
        try {
            val pi = ctx.packageManager.packageInstaller
            val params = android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(android.content.pm.PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            val id = pi.createSession(params)
            pi.openSession(id).use { sess ->
                apk.inputStream().use { ins -> sess.openWrite("app.apk", 0, apk.length()).use { os -> ins.copyTo(os); sess.fsync(os) } }
                val cb = PendingIntent.getBroadcast(
                    ctx, id, Intent(ctx, InstallResultReceiver::class.java).setPackage(ctx.packageName),
                    PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                )
                sess.commit(cb.intentSender)
            }
        } catch (_: Exception) {
            viewInstall(ctx, apk)
        }
        return true
    }

    /** The plain system installer ("open with"): the fallback when the session installer can't do it. */
    fun viewInstall(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** The newest downloaded update, if one is waiting in the cache. */
    fun lastDownloaded(ctx: Context): File? =
        File(ctx.cacheDir, "updates").listFiles { f -> f.name.endsWith(".apk") }?.maxByOrNull { it.lastModified() }
}

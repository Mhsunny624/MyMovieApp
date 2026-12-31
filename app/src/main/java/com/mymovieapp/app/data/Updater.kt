package com.mymovieapp.app.data

import android.content.Context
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

    suspend fun download(ctx: Context, r: Release, onProgress: (done: Long, total: Long, bytesPerSec: Long) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, "MyMovieApp-${r.code}.apk")
        http.newCall(Request.Builder().url(r.apkUrl).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("The download failed (error ${resp.code}).")
            val body = resp.body ?: throw IOException("The download was empty.")
            val total = body.contentLength().takeIf { it > 0 } ?: r.size
            body.byteStream().use { ins ->
                out.outputStream().use { os ->
                    val buf = ByteArray(64 * 1024)
                    var n = 0L
                    var last = 0L
                    val t0 = System.currentTimeMillis()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val k = ins.read(buf)
                        if (k < 0) break
                        os.write(buf, 0, k)
                        n += k
                        val now = System.currentTimeMillis()
                        if (now - last > 150) { last = now; onProgress(n, total, n * 1000 / maxOf(1L, now - t0)) }
                    }
                }
            }
        }
        if (out.length() < 1_000_000) { out.delete(); throw IOException("The download looks incomplete. Try again.") }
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
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return true
    }
}

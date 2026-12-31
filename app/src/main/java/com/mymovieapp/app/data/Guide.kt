package com.mymovieapp.app.data

import android.content.Context
import android.net.Uri
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

/** What is on now and next for channels whose playlist has a program guide (XMLTV). */
object Guide {
    /** tvg-id -> "Now: … · Next: …" */
    val now = MutableStateFlow<Map<String, String>>(emptyMap())

    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()
    private val fmtZ = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
    private val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }

    /** The guide address that goes with an Xtream-style playlist address (…/get.php?username=…&password=…). */
    fun guideUrl(playlistUrl: String): String? {
        val u = Uri.parse(playlistUrl.substringBefore('|'))
        val path = u.path ?: return null
        if (!path.endsWith("get.php")) return null
        val user = u.getQueryParameter("username")
        val pass = u.getQueryParameter("password")
        if (user.isNullOrBlank() || pass == null) return null
        return u.buildUpon().path(path.removeSuffix("get.php") + "xmltv.php").clearQuery()
            .appendQueryParameter("username", user).appendQueryParameter("password", pass).build().toString()
    }

    private fun time(s: String?): Long = try {
        if (s == null) 0L else if (s.length > 14) fmtZ.parse(s)?.time ?: 0L else fmt.parse(s)?.time ?: 0L
    } catch (_: Exception) { 0L }

    /** Downloads each playlist's guide (if it has one) and keeps the next 8 hours for the channels you have. */
    suspend fun refresh(ctx: Context, dao: LibraryDao, playlistUrls: List<String>, force: Boolean): Int = withContext(Dispatchers.IO) {
        val sp = ctx.getSharedPreferences("guide", Context.MODE_PRIVATE)
        val nowMs = System.currentTimeMillis()
        if (!force && nowMs - sp.getLong("at", 0L) < 6 * 3600_000L) return@withContext 0
        val urls = playlistUrls.mapNotNull { guideUrl(it) }.distinct()
        if (urls.isEmpty()) return@withContext 0
        val ids = dao.tvgIds().toHashSet()
        if (ids.isEmpty()) return@withContext 0
        val rows = ArrayList<Program>()
        for (url in urls) {
            try {
                http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) return@use
                    val p = Xml.newPullParser()
                    p.setInput(r.body!!.byteStream(), null)
                    var ch: String? = null; var st = 0L; var en = 0L; var title: String? = null
                    var ev = p.eventType
                    val horizon = nowMs + 8 * 3600_000L
                    while (ev != XmlPullParser.END_DOCUMENT) {
                        if (ev == XmlPullParser.START_TAG) {
                            if (p.name == "programme") {
                                ch = p.getAttributeValue(null, "channel"); st = time(p.getAttributeValue(null, "start")); en = time(p.getAttributeValue(null, "stop")); title = null
                            } else if (p.name == "title" && ch != null && title == null) title = p.nextText()
                        } else if (ev == XmlPullParser.END_TAG && p.name == "programme") {
                            val c = ch; val t = title
                            if (c != null && t != null && c in ids && en > nowMs && st < horizon) rows.add(Program(tvgId = c, start = st, stop = en, title = t.trim()))
                            ch = null
                        }
                        ev = p.next()
                    }
                }
            } catch (_: Throwable) { }
        }
        if (rows.isEmpty()) return@withContext 0
        dao.clearPrograms()
        rows.chunked(500).forEach { dao.insertPrograms(it) }
        sp.edit().putLong("at", nowMs).apply()
        rows.size
    }

    suspend fun reload(dao: LibraryDao) = withContext(Dispatchers.IO) {
        val t = System.currentTimeMillis()
        val by = dao.programsWindow(t, t + 4 * 3600_000L).groupBy { it.tvgId }
        val out = HashMap<String, String>()
        by.forEach { (id, l) ->
            val cur = l.firstOrNull { it.start <= t && it.stop > t }
            val nxt = l.filter { it.start >= (cur?.stop ?: t) }.minByOrNull { it.start }
            val s = listOfNotNull(cur?.let { "Now: ${it.title}" }, nxt?.let { "Next: ${it.title}" }).joinToString(" · ")
            if (s.isNotBlank()) out[id] = s
        }
        now.value = out
    }
}

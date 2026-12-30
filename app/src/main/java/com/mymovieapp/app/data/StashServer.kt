package com.mymovieapp.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class StashServerCfg(val url: String, val key: String)

/** Where the Stash server is (address + API key). The key is kept encrypted, like share passwords. */
class StashServerPrefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("stash_server", Context.MODE_PRIVATE)

    fun load(): StashServerCfg? {
        val u = sp.getString("url", null)?.takeIf { it.isNotBlank() } ?: return null
        val k = sp.getString("key", null)?.takeIf { it.isNotBlank() }?.let { runCatching { Secrets.decrypt(it) }.getOrNull() }.orEmpty()
        return StashServerCfg(u, k)
    }

    /** A blank key keeps the saved one. */
    fun save(url: String, key: String) {
        val e = sp.edit().putString("url", normalize(url)).remove("sig")
        if (key.isNotBlank()) e.putString("key", Secrets.encrypt(key.trim()))
        e.apply()
    }

    fun clear() { sp.edit().clear().apply() }

    /** Fingerprint of the Stash data last imported, so an unchanged Stash isn't read again. */
    var sig: String?
        get() = sp.getString("sig", null)
        set(v) { sp.edit().apply { if (v == null) remove("sig") else putString("sig", v) }.apply() }

    companion object {
        /** "192.168.0.184" -> "http://192.168.0.184:9999" (Stash's usual port when none is typed). */
        fun normalize(u: String): String {
            var s = u.trim().trimEnd('/').removeSuffix("/graphql").trimEnd('/')
            if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
            val hostPart = s.substringAfter("://").substringBefore('/')
            if (s.startsWith("http://", true) && !hostPart.contains(':')) s = s.replaceFirst(hostPart, "$hostPart:9999")
            return s
        }
    }
}

/** Talks to a running Stash: its GraphQL API and its picture addresses. */
object StashServer {
    /** What the app needs from Stash, in the same shape as the exported stash.json. */
    class Pack(val json: String, val photoUrls: Map<Int, String>, val sceneIds: List<Int>)

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    private fun builder(cfg: StashServerCfg, path: String): Request.Builder =
        Request.Builder().url(cfg.url + path).apply { if (cfg.key.isNotBlank()) header("ApiKey", cfg.key) }

    private fun JSONObject.nul(k: String): Any = if (isNull(k)) JSONObject.NULL else opt(k)

    private fun gql(cfg: StashServerCfg, query: String): JSONObject {
        val body = JSONObject().put("query", query).toString().toRequestBody("application/json".toMediaType())
        val req = try { builder(cfg, "/graphql").post(body).build() } catch (e: IllegalArgumentException) { throw IOException("That address doesn't look right.") }
        http.newCall(req).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw IOException("Stash refused the login. Check the API key.")
            if (!r.isSuccessful) throw IOException("Stash answered with error ${r.code}.")
            val text = r.body?.string().orEmpty()
            val o = try { JSONObject(text) } catch (e: org.json.JSONException) { throw IOException("That isn't a Stash address, or Stash needs an API key.") }
            o.optJSONArray("errors")?.let { if (it.length() > 0) throw IOException(it.getJSONObject(0).optString("message", "Stash reported an error.")) }
            return o.getJSONObject("data")
        }
    }

    /** Cheap check run on every app start: changes whenever scenes or performers are added, removed or edited. */
    fun signature(cfg: StashServerCfg): String {
        val d = gql(cfg, "{ findScenes(filter:{per_page:1, sort:\"updated_at\", direction:DESC}) { count scenes { updated_at } } findPerformers(filter:{per_page:1, sort:\"updated_at\", direction:DESC}) { count performers { updated_at } } }")
        val s = d.getJSONObject("findScenes"); val p = d.getJSONObject("findPerformers")
        return "${s.optInt("count")}:${s.optJSONArray("scenes")?.optJSONObject(0)?.optString("updated_at")}|${p.optInt("count")}:${p.optJSONArray("performers")?.optJSONObject(0)?.optString("updated_at")}"
    }

    fun pack(cfg: StashServerCfg): Pack {
        val d = gql(cfg, "{ findScenes(filter:{per_page:-1}) { scenes { id title date rating100 studio { name } tags { name } performers { id } files { basename size } } } findPerformers(filter:{per_page:-1}) { performers { id name image_path gender } } }")
        val perfs = HashMap<Int, JSONObject>()
        d.getJSONObject("findPerformers").getJSONArray("performers").let { a ->
            for (i in 0 until a.length()) a.getJSONObject(i).let { perfs[it.getString("id").toInt()] = it }
        }
        val rows = JSONArray(); val used = LinkedHashSet<Int>(); val ids = ArrayList<Int>()
        val sa = d.getJSONObject("findScenes").getJSONArray("scenes")
        for (i in 0 until sa.length()) {
            val s = sa.getJSONObject(i)
            val f = s.optJSONArray("files")?.optJSONObject(0) ?: continue
            val sid = s.getString("id").toInt()
            val pids = JSONArray()
            s.optJSONArray("performers")?.let { a -> for (k in 0 until a.length()) { val pid = a.getJSONObject(k).getString("id").toInt(); pids.put(pid); used += pid } }
            val tags = JSONArray()
            s.optJSONArray("tags")?.let { a -> for (k in 0 until a.length()) tags.put(a.getJSONObject(k).optString("name")) }
            rows.put(
                JSONObject().put("id", sid).put("title", s.nul("title")).put("date", s.nul("date")).put("rating", s.nul("rating100"))
                    .put("studio", s.optJSONObject("studio")?.optString("name") ?: JSONObject.NULL)
                    .put("tags", tags).put("performers", pids)
                    .put("file", f.getString("basename")).put("size", f.optLong("size"))
            )
            ids += sid
        }
        val pj = JSONArray(); val photoUrls = LinkedHashMap<Int, String>()
        for (pid in used) {
            val p = perfs[pid] ?: continue
            pj.put(JSONObject().put("id", pid).put("name", p.optString("name")).put("gender", p.nul("gender")))
            val ip = p.optString("image_path")
            if (ip.isNotBlank() && ip != "null" && !ip.contains("default=true")) photoUrls[pid] = ip
        }
        return Pack(JSONObject().put("version", 1).put("scenes", rows).put("performers", pj).toString(), photoUrls, ids)
    }

    /** null = couldn't get it (try again later); empty = Stash has nothing there. */
    private fun download(cfg: StashServerCfg, path: String): ByteArray? = try {
        http.newCall(builder(cfg, path).build()).execute().use { r ->
            if (r.code == 404) ByteArray(0) else if (r.isSuccessful) r.body?.bytes() else null
        }
    } catch (e: Exception) { null }

    /** A performer photo shrunk to the size the app keeps. */
    fun photo(cfg: StashServerCfg, imagePath: String): ByteArray? {
        val u = imagePath.toHttpUrlOrNull() ?: return ByteArray(0)
        val raw = download(cfg, u.encodedPath + (u.encodedQuery?.let { "?$it" } ?: "")) ?: return null
        if (raw.isEmpty()) return raw
        return shrink(raw, 360, false, 82) ?: ByteArray(0)
    }

    /** A scene cover shrunk to the size the app keeps. Stash answers with a tiny placeholder when it has no cover. */
    fun cover(cfg: StashServerCfg, sceneId: Int): ByteArray? {
        val raw = download(cfg, "/scene/$sceneId/screenshot") ?: return null
        if (raw.size < 3000) return ByteArray(0)
        return shrink(raw, 480, true, 80) ?: ByteArray(0)
    }

    private fun shrink(src: ByteArray, max: Int, byWidth: Boolean, quality: Int): ByteArray? {
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(src, 0, src.size, b)
        if (b.outWidth <= 0 || b.outHeight <= 0) return null
        fun side(w: Int, h: Int) = if (byWidth) w else maxOf(w, h)
        var sample = 1
        while (side(b.outWidth, b.outHeight) / (sample * 2) >= max) sample *= 2
        val bm = BitmapFactory.decodeByteArray(src, 0, src.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val k = minOf(1f, max.toFloat() / side(bm.width, bm.height))
        val out = if (k < 1f) Bitmap.createScaledBitmap(bm, (bm.width * k).toInt().coerceAtLeast(1), (bm.height * k).toInt().coerceAtLeast(1), true) else bm
        return ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
    }
}

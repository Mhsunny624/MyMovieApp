package com.mymovieapp.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.mymovieapp.app.data.Thumbs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.videolan.libvlc.Media
import java.util.Locale

/** Picture looks for the video player. Numbers are VLC "adjust" filter values (1.0 = unchanged). */
enum class PicturePreset(val label: String, val brightness: Float, val contrast: Float, val saturation: Float, val gamma: Float) {
    NORMAL("Normal", 1f, 1f, 1f, 1f),
    LIVELY("Lively", 1f, 1.10f, 1.35f, 1f),
    VIVID("Vivid", 1.02f, 1.25f, 1.80f, 1f),
    CINEMA("Cinema", 0.94f, 1.22f, 0.85f, 0.92f),
    DARK_ROOM("Dark room", 1.22f, 1.10f, 1.10f, 1.70f),
    WASHED_FIX("Washed-out fix", 0.95f, 1.55f, 1.60f, 0.90f);

    val hint: String get() = when (this) {
        NORMAL -> "Untouched picture"
        LIVELY -> "Slightly richer colour"
        VIVID -> "Strong colour and punch"
        CINEMA -> "Calmer, a little darker"
        DARK_ROOM -> "Lifts shadows in dark scenes"
        WASHED_FIX -> "More contrast and colour for flat video"
    }
}

/** The preset as an Android colour matrix (brightness, contrast, saturation; gamma is approximated by lifting or lowering shadows). */
fun PicturePreset.colorMatrix(): android.graphics.ColorMatrix {
    val sat = android.graphics.ColorMatrix().apply { setSaturation(saturation) }
    val c = contrast
    val lift = (1f - 1f / gamma) * 0.25f * 255f
    val t = 128f * (1f - c) + lift
    val cb = android.graphics.ColorMatrix(floatArrayOf(
        c * brightness, 0f, 0f, 0f, t,
        0f, c * brightness, 0f, 0f, t,
        0f, 0f, c * brightness, 0f, t,
        0f, 0f, 0f, 1f, 0f
    ))
    cb.postConcat(sat)
    return cb
}

/** Looks at a few pictures from the video and suggests a preset. Careful on purpose: when unsure it says Normal. */
object PictureAuto {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, PicturePreset>()
    private val hdrName = Regex("""hdr|dolby[ ._-]?vision|\bdv\b|\bhlg\b""", RegexOption.IGNORE_CASE)

    suspend fun choose(ctx: Context, uri: String): PicturePreset = withContext(Dispatchers.IO) {
        cache[uri]?.let { return@withContext it }
        val result = try {
            if (hdrName.containsMatchIn(uri)) PicturePreset.NORMAL else decide(ctx, uri)
        } catch (_: Throwable) { PicturePreset.NORMAL }
        cache[uri] = result
        result
    }

    private fun frames(ctx: Context, uri: String): Pair<List<Bitmap>, Boolean> {
        val network = uri.startsWith("smb://") || uri.startsWith("ftp://") || uri.startsWith("http")
        if (network) {
            // a share is slow: only use the still the app already made, if any
            val f = Thumbs.cached(ctx, uri) ?: return emptyList<Bitmap>() to false
            val o = BitmapFactory.Options().apply { inSampleSize = 4 }
            return listOfNotNull(BitmapFactory.decodeFile(f.path, o)) to false
        }
        val m = MediaMetadataRetriever()
        try {
            if (uri.startsWith("/")) m.setDataSource(uri) else m.setDataSource(ctx, Uri.parse(uri))
            val dur = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return emptyList<Bitmap>() to false
            if (dur < 60_000) return emptyList<Bitmap>() to false
            val out = ArrayList<Bitmap>()
            for (fr in floatArrayOf(0.2f, 0.35f, 0.5f, 0.65f, 0.8f)) {
                val t = (dur * fr).toLong() * 1000
                val b = if (android.os.Build.VERSION.SDK_INT >= 27) m.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 90)
                else m.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (b != null) out.add(b)
            }
            return out to true
        } finally { try { m.release() } catch (_: Throwable) {} }
    }

    private fun decide(ctx: Context, uri: String): PicturePreset {
        val (bmps, many) = frames(ctx, uri)
        if (bmps.isEmpty()) return PicturePreset.NORMAL
        val hist = IntArray(256)
        var n = 0; var satSum = 0.0
        val means = ArrayList<Double>()
        for (b in bmps) {
            val w = b.width; val h = b.height
            val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
            fun luma(c: Int) = (0.299 * ((c shr 16) and 255) + 0.587 * ((c shr 8) and 255) + 0.114 * (c and 255)).toInt()
            // skip black letterbox bars (rows that are almost entirely black)
            fun rowBlack(y: Int): Boolean { for (x in 0 until w step 3) if (luma(px[y * w + x]) > 12) return false; return true }
            var top = 0; while (top < h - 1 && rowBlack(top)) top++
            var bot = h - 1; while (bot > top && rowBlack(bot)) bot--
            var s = 0.0; var c = 0
            for (y in top..bot) for (x in 0 until w step 2) {
                val p = px[y * w + x]
                val l = luma(p); hist[l]++; n++; s += l; c++
                val r = (p shr 16) and 255; val g = (p shr 8) and 255; val bl = p and 255
                val mx = maxOf(r, g, bl); val mn = minOf(r, g, bl)
                if (mx > 0) satSum += (mx - mn).toDouble() / mx
            }
            if (c > 0) means.add(s / c)
        }
        if (n < 200) return PicturePreset.NORMAL
        fun pct(q: Double): Int { var acc = 0; val t = (n * q).toInt(); for (i in 0..255) { acc += hist[i]; if (acc >= t) return i }; return 255 }
        val mean = means.sorted()[means.size / 2]
        val p5 = pct(0.05); val p95 = pct(0.95)
        val range = p95 - p5
        val sat = satSum / n
        // with only one still, act only when it is clearly wrong
        val strict = if (many) 0 else 15
        return when {
            mean < 60 - strict && p95 < 170 -> PicturePreset.DARK_ROOM
            range < 100 - strict && mean in 80.0..190.0 -> PicturePreset.WASHED_FIX
            sat < 0.20 - strict / 100.0 && sat > 0.04 && range >= 100 -> PicturePreset.LIVELY
            else -> PicturePreset.NORMAL
        }
    }
}

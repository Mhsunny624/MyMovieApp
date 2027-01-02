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

/** Picture looks for the video player. 1.0 = unchanged; vibrance boosts dull colours more than strong ones; warmth > 0 is warmer (less blue). */
enum class PicturePreset(
    val label: String, val brightness: Float, val contrast: Float, val saturation: Float, val gamma: Float,
    val vibrance: Float = 0f, val warmth: Float = 0f
) {
    NORMAL("Normal", 1f, 1f, 1f, 1f),
    LIVELY("Lively", 1f, 1.06f, 1f, 1f, vibrance = 0.55f),
    VIVID("Vivid", 1.0f, 1.18f, 1.22f, 1f, vibrance = 0.75f),
    CINEMA("Cinema", 0.95f, 1.15f, 0.90f, 0.95f, warmth = 0.04f),
    DARK_ROOM("Dark room", 1.0f, 1.05f, 1.05f, 1.65f),
    WASHED_FIX("Washed-out fix", 0.97f, 1.38f, 1.18f, 0.95f, vibrance = 0.45f),
    NIGHT("Night", 0.90f, 1.0f, 0.95f, 1.10f, warmth = 0.16f);

    val hint: String get() = when (this) {
        NORMAL -> "Untouched picture"
        LIVELY -> "Richer colour, skin stays natural"
        VIVID -> "Strong colour and punch"
        CINEMA -> "Calmer, a little darker and warmer"
        DARK_ROOM -> "Lifts shadows in dark scenes"
        WASHED_FIX -> "More contrast and colour for flat video"
        NIGHT -> "Warm and dim, less blue light"
    }
}

/** Real tone curve + vibrance + warmth + optional sharpen, done on the GPU (Android 13+). */
private const val AGSL = """
uniform shader content;
uniform float bright; uniform float contrast; uniform float sat; uniform float gam;
uniform float vib; uniform float warm; uniform float sharp;
half4 main(float2 c) {
  half4 s = content.eval(c);
  float3 rgb = float3(s.rgb);
  if (sharp > 0.0) {
    float3 blur = (float3(content.eval(c + float2(1.0, 0.0)).rgb) + float3(content.eval(c - float2(1.0, 0.0)).rgb)
                 + float3(content.eval(c + float2(0.0, 1.0)).rgb) + float3(content.eval(c - float2(0.0, 1.0)).rgb)) * 0.25;
    rgb = rgb + (rgb - blur) * sharp;
  }
  rgb = clamp(rgb, 0.0, 1.0);
  rgb = pow(rgb, float3(1.0 / gam));
  rgb = (rgb - 0.5) * contrast + 0.5;
  rgb = rgb * bright;
  float l = dot(rgb, float3(0.299, 0.587, 0.114));
  float mx = max(rgb.r, max(rgb.g, rgb.b));
  float mn = min(rgb.r, min(rgb.g, rgb.b));
  float cs = mx > 0.0 ? (mx - mn) / mx : 0.0;
  float k = sat + vib * (1.0 - cs);
  rgb = float3(l) + (rgb - float3(l)) * k;
  rgb.r = rgb.r * (1.0 + warm);
  rgb.b = rgb.b * (1.0 - warm);
  return half4(half3(clamp(rgb, 0.0, 1.0)), s.a);
}
"""

/** Puts the look on the video view: the GPU shader on Android 13+, a plain colour matrix before that. */
fun applyLook(tv: android.view.TextureView, p: PicturePreset, sharpen: Boolean) {
    val off = p == PicturePreset.NORMAL && !sharpen
    if (android.os.Build.VERSION.SDK_INT >= 33) {
        if (off) { tv.setRenderEffect(null); return }
        val sh = android.graphics.RuntimeShader(AGSL)
        sh.setFloatUniform("bright", p.brightness); sh.setFloatUniform("contrast", p.contrast)
        sh.setFloatUniform("sat", p.saturation); sh.setFloatUniform("gam", p.gamma)
        sh.setFloatUniform("vib", p.vibrance); sh.setFloatUniform("warm", p.warmth)
        sh.setFloatUniform("sharp", if (sharpen) 0.6f else 0f)
        tv.setRenderEffect(android.graphics.RenderEffect.createRuntimeShaderEffect(sh, "content"))
    } else {
        if (off) tv.setLayerType(android.view.View.LAYER_TYPE_NONE, null)
        else tv.setLayerType(android.view.View.LAYER_TYPE_HARDWARE, android.graphics.Paint().apply { colorFilter = android.graphics.ColorMatrixColorFilter(p.colorMatrix()) })
    }
}

/** Colour-matrix version of a look (used before Android 13; gamma is approximated by lifting or lowering shadows). */
fun PicturePreset.colorMatrix(): android.graphics.ColorMatrix {
    val sat = android.graphics.ColorMatrix().apply { setSaturation(saturation + vibrance * 0.5f) }
    val c = contrast
    val lift = (1f - 1f / gamma) * 0.25f * 255f
    val t = 128f * (1f - c) + lift
    val cb = android.graphics.ColorMatrix(floatArrayOf(
        c * brightness * (1f + warmth), 0f, 0f, 0f, t,
        0f, c * brightness, 0f, 0f, t,
        0f, 0f, c * brightness * (1f - warmth), 0f, t,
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

    /** One frame from the playing video: a preset to switch to, or null when the frame says nothing (a black fade, bars only). */
    fun live(b: Bitmap): PicturePreset? {
        val w = b.width; val h = b.height
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        val hist = IntArray(256); var n = 0; var satSum = 0.0; var sum = 0.0
        for (i in px.indices step 2) {
            val p = px[i]; val r = (p shr 16) and 255; val g = (p shr 8) and 255; val bl = p and 255
            val l = (0.299 * r + 0.587 * g + 0.114 * bl).toInt()
            if (l <= 12) continue                       // letterbox bars and fades
            hist[l]++; n++; sum += l
            val mx = maxOf(r, g, bl); val mn = minOf(r, g, bl)
            if (mx > 0) satSum += (mx - mn).toDouble() / mx
        }
        if (n < w * h / 5) return null
        fun pct(q: Double): Int { var acc = 0; val t = (n * q).toInt(); for (i in 0..255) { acc += hist[i]; if (acc >= t) return i }; return 255 }
        val mean = sum / n; val p5 = pct(0.05); val p95 = pct(0.95); val range = p95 - p5; val sat = satSum / n
        return when {
            mean < 45 && p95 < 150 -> PicturePreset.DARK_ROOM
            range < 85 && mean in 80.0..190.0 -> PicturePreset.WASHED_FIX
            sat < 0.16 && sat > 0.04 && range >= 100 -> PicturePreset.LIVELY
            else -> PicturePreset.NORMAL
        }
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

package com.mymovieapp.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mymovieapp.app.data.FtpMediaSource
import com.mymovieapp.app.data.SmbMediaSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Pulls small still frames out of a video. Frames are made in the background after playback starts, so dragging shows one at once. */
class SeekFrames(private val ctx: Context, private val uri: String) {
    private val lock = Mutex()
    private var r: MediaMetadataRetriever? = null
    private var src: MediaDataSource? = null
    @Volatile private var ok = true
    private val cache = java.util.concurrent.ConcurrentHashMap<Int, Bitmap>()
    @Volatile private var step = 10_000L

    /** Local files only: reading a network share in the background could slow the video down. */
    val isNetwork: Boolean get() = uri.startsWith("smb://") || uri.startsWith("ftp://")
    val canPrefetch: Boolean get() = true

    private fun open(): MediaMetadataRetriever {
        r?.let { return it }
        val m = MediaMetadataRetriever()
        try {
            when {
                uri.startsWith("smb://") -> src = SmbMediaSource(Uri.parse(uri)).also { m.setDataSource(it) }
                uri.startsWith("ftp://") -> src = FtpMediaSource(Uri.parse(uri)).also { m.setDataSource(it) }
                uri.startsWith("/") -> m.setDataSource(uri)
                else -> m.setDataSource(ctx, Uri.parse(uri))
            }
        } catch (e: Throwable) { try { m.release() } catch (_: Exception) {}; throw e }
        r = m
        return m
    }

    private fun grab(ms: Long): Bitmap? {
        val m = open()
        val t = ms * 1000
        var b: Bitmap? = if (android.os.Build.VERSION.SDK_INT >= 27)
            try { m.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 256, 144) } catch (_: Throwable) { null }
        else null
        if (b == null) {
            b = m.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { f ->
                if (f.width > 256) Bitmap.createScaledBitmap(f, 256, (f.height * 256f / f.width).toInt().coerceAtLeast(1), true) else f
            }
        }
        return b
    }

    /** The picture nearest to this time that is already made (instant), or null. */
    fun nearest(ms: Long): Bitmap? {
        val k = (ms / step).toInt()
        for (d in 0..6) {
            cache[k - d]?.let { return it }
            cache[k + d]?.let { return it }
        }
        return null
    }

    /** The exact picture for this time (made now if needed). */
    suspend fun frame(ms: Long): Bitmap? = withContext(Dispatchers.IO) {
        val key = (ms / step).toInt()
        cache[key]?.let { return@withContext it }
        lock.withLock {
            cache[key]?.let { return@withLock it }
            if (!ok) return@withLock null
            try {
                val b = grab(key * step + step / 2)
                if (b != null) cache[key] = b
                b
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                ok = false
                null
            }
        }
    }

    /** Makes pictures across the whole video, spread out first, then filled in. Stops when cancelled. */
    suspend fun prefetch(durMs: Long) = withContext(Dispatchers.IO) {
        if (durMs <= 0) return@withContext
        step = maxOf(10_000L, durMs / 150)
        val n = (durMs / step).toInt() + 1
        // A share is read slowly and gently (about 30 pictures) so the video itself never stutters.
        for (stride in if (isNetwork) intArrayOf(16, 8) else intArrayOf(16, 8, 4, 2, 1)) {
            var i = 0
            while (i < n) {
                kotlinx.coroutines.currentCoroutineContext().let { if (!it.isActive) return@withContext }
                if (!ok) return@withContext
                if (cache[i] == null) {
                    lock.withLock {
                        if (cache[i] == null && ok) {
                            try { grab(i * step + step / 2)?.let { cache[i] = it } }
                            catch (e: Throwable) { if (e is CancellationException) throw e; ok = false }
                        }
                    }
                    delay(if (isNetwork) 900 else 30)
                }
                i += stride
            }
        }
    }

    fun close() {
        try { r?.release() } catch (_: Exception) {}
        try { src?.close() } catch (_: Exception) {}
        r = null; src = null; cache.clear()
    }
}

/** The small picture above the seek bar. Stays composed (and keeps its pictures) while hidden; pass ms = null to hide. */
@Composable
fun SeekPreviewBubble(uri: String?, ms: Long?, frac: Float, durMs: Long = 0L) {
    val ctx = LocalContext.current
    val usable = uri != null && (uri.startsWith("content://") || uri.startsWith("file://") || uri.startsWith("smb://") || uri.startsWith("ftp://") || uri.startsWith("/"))
    val frames = remember(uri) { if (usable) SeekFrames(ctx, uri!!) else null }
    DisposableEffect(frames) { onDispose { frames?.close() } }
    LaunchedEffect(frames, durMs > 0) {
        if (frames != null && durMs > 0 && frames.canPrefetch) { delay(if (frames.isNetwork) 8000 else 2500); frames.prefetch(durMs) }
    }
    var bmp by remember(frames) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(frames, ms) {
        if (frames != null && ms != null) {
            frames.nearest(ms)?.let { bmp = it }        // instant: the closest picture already made
            delay(80)
            frames.frame(ms)?.let { bmp = it }          // then the exact one
        }
    }
    if (ms == null) return
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        val w = 160.dp
        Column(
            Modifier.offset(x = (maxWidth - w) * frac.coerceIn(0f, 1f)).width(w),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (frames != null) Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
                bmp?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
            Text(fmtTime(ms), color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
    }
}

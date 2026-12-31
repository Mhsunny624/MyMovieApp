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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Pulls small still frames out of a video at any position, for the picture that follows the seek bar. */
class SeekFrames(private val ctx: Context, private val uri: String) {
    private val lock = Mutex()
    private var r: MediaMetadataRetriever? = null
    private var src: MediaDataSource? = null
    private var ok = true
    private val cache = HashMap<Long, Bitmap>()

    suspend fun frame(ms: Long): Bitmap? = withContext(Dispatchers.IO) {
        val key = ms / 5000
        cache[key]?.let { return@withContext it }
        lock.withLock {
            cache[key]?.let { return@withLock it }
            if (!ok) return@withLock null
            try {
                if (r == null) {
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
                }
                val m = r!!
                val t = ms * 1000
                var bmp = if (android.os.Build.VERSION.SDK_INT >= 27)
                    try { m.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180) } catch (_: Throwable) { null }
                else null
                if (bmp == null) {
                    bmp = m.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { f ->
                        if (f.width > 320) Bitmap.createScaledBitmap(f, 320, (f.height * 320f / f.width).toInt().coerceAtLeast(1), true) else f
                    }
                }
                if (bmp != null) cache[key] = bmp
                bmp
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                ok = false
                null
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
fun SeekPreviewBubble(uri: String?, ms: Long?, frac: Float) {
    val ctx = LocalContext.current
    val usable = uri != null && (uri.startsWith("content://") || uri.startsWith("file://") || uri.startsWith("smb://") || uri.startsWith("ftp://") || uri.startsWith("/"))
    val frames = remember(uri) { if (usable) SeekFrames(ctx, uri!!) else null }
    DisposableEffect(frames) { onDispose { frames?.close() } }
    var bmp by remember(frames) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(frames, ms?.div(5000)) {
        if (frames != null && ms != null) { delay(120); frames.frame(ms)?.let { bmp = it } }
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

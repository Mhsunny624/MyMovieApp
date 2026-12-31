package com.mymovieapp.app.ui

import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A lively colour taken from the artwork, or null while it loads or if there isn't one. */
@Composable
fun rememberPosterColor(url: String?): Color? {
    val ctx = LocalContext.current
    return produceState<Color?>(null, url) {
        if (url == null) return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                val r = ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(url).allowHardware(false).size(160).build())
                val bmp = ((r as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap ?: return@withContext null
                val p = Palette.from(bmp).generate()
                val sw = p.vibrantSwatch ?: p.lightVibrantSwatch ?: p.dominantSwatch
                sw?.rgb?.let { Color(it or 0xFF000000.toInt()) }
            } catch (_: Throwable) { null }
        }
    }.value
}

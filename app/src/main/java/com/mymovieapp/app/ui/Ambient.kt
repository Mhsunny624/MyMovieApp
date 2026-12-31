package com.mymovieapp.app.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.mymovieapp.app.LibraryViewModel
import kotlinx.coroutines.delay

/** Last time anything was pressed or touched; the TV shows the backdrop slideshow when this gets old. */
object IdleClock {
    @Volatile var last = System.currentTimeMillis()
    fun touch() { last = System.currentTimeMillis() }
}

@Composable
fun AmbientScreen(vm: LibraryViewModel, onDone: () -> Unit) {
    val shelf by vm.shelf.collectAsStateWithLifecycle()
    val pics = remember(shelf) { shelf.items.mapNotNull { i -> i.title.backdropUrl?.let { it to i.title.name } }.shuffled().take(40) }
    var i by remember { mutableIntStateOf(0) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { try { fr.requestFocus() } catch (_: Throwable) {} }
    LaunchedEffect(pics) { while (pics.size > 1) { delay(9000); i = (i + 1) % pics.size } }
    val ctx = LocalContext.current
    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black).focusRequester(fr).focusable()
                .onPreviewKeyEvent { onDone(); true }
        ) {
            if (pics.isNotEmpty()) Crossfade(targetState = i, animationSpec = androidx.compose.animation.core.tween(1500), label = "ambient") { idx ->
                val (url, name) = pics[idx % pics.size]
                Box(Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = ImageRequest.Builder(ctx).data(url).crossfade(true).build(), contentDescription = null,
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                    )
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))))
                    Text(name, color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.BottomStart).padding(48.dp))
                }
            }
        }
    }
}

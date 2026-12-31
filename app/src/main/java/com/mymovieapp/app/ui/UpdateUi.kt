package com.mymovieapp.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mymovieapp.app.data.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

private sealed interface UpState {
    object Checking : UpState
    object UpToDate : UpState
    class Available(val r: Updater.Release) : UpState
    class Downloading(val r: Updater.Release, val done: Long, val total: Long, val bps: Long) : UpState {
        val p: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    }
    class Ready(val file: File, val needsPermission: Boolean) : UpState
    class Failed(val msg: String) : UpState
}

/** "Check for updates": looks at the latest GitHub release, asks, downloads it and opens the system installer. */
@Composable
fun UpdateDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cur = remember { Updater.current(ctx) }
    var state by remember { mutableStateOf<UpState>(UpState.Checking) }

    fun check() {
        state = UpState.Checking
        scope.launch {
            state = try {
                val r = Updater.latest()
                if (r == null) UpState.Failed("No version has been published on GitHub yet.")
                else if (r.code > cur.code) UpState.Available(r) else UpState.UpToDate
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                UpState.Failed(e.message ?: "Couldn't reach GitHub. Check the internet connection.")
            }
        }
    }
    LaunchedEffect(Unit) { check() }

    fun download(r: Updater.Release) {
        state = UpState.Downloading(r, 0L, r.size, 0L)
        scope.launch {
            state = try {
                val f = Updater.download(ctx, r) { d, t, v -> state = UpState.Downloading(r, d, t, v) }
                UpState.Ready(f, needsPermission = !Updater.install(ctx, f))
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                UpState.Failed(e.message ?: "The download failed.")
            }
        }
    }

    val s = state
    AlertDialog(
        modifier = Modifier.dialogWidth(),
        onDismissRequest = { if (s !is UpState.Downloading) onClose() },
        title = { Text("App updates") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("This version: ${cur.name}", color = Muted, style = MaterialTheme.typography.bodySmall)
                when (s) {
                    is UpState.Checking -> { LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent); Text("Checking GitHub…") }
                    is UpState.UpToDate -> Text("You have the latest version.", fontWeight = FontWeight.SemiBold)
                    is UpState.Available -> {
                        Text("A new version is available: ${s.r.name}", fontWeight = FontWeight.SemiBold)
                        if (s.r.size > 0) Text("Download size: ${s.r.size / 1_000_000} MB", color = Muted, style = MaterialTheme.typography.bodySmall)
                        if (s.r.notes.isNotBlank()) Text(s.r.notes, color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 8, overflow = TextOverflow.Ellipsis)
                        Text("Download it now and install it over this app? Your data stays.", style = MaterialTheme.typography.bodyMedium)
                    }
                    is UpState.Downloading -> {
                        Box(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(13.dp)).background(Raised), contentAlignment = Alignment.CenterStart) {
                            Box(Modifier.fillMaxWidth(s.p.coerceAtLeast(0.03f)).fillMaxHeight().clip(RoundedCornerShape(13.dp)).background(Accent))
                            Text(
                                "${(s.p * 100).toInt()}%", color = Color.White, fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelMedium, modifier = Modifier.align(Alignment.Center)
                            )
                        }
                        val mb = { b: Long -> "%.1f".format(b / 1_000_000.0) }
                        val speed = if (s.bps > 0) " · ${mb(s.bps)} MB/s" else ""
                        val left = if (s.bps > 0 && s.total > s.done) { val sec = (s.total - s.done) / s.bps; " · ${if (sec >= 60) "${sec / 60} min ${sec % 60} s" else "$sec s"} left" } else ""
                        Text("${mb(s.done)} / ${if (s.total > 0) mb(s.total) else "?"} MB$speed$left", color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    is UpState.Ready -> {
                        if (s.needsPermission) Text("Android needs your OK first: switch on \"Allow from this source\" for this app in the page that opened, go back, then press Install.")
                        else Text("The installer is open. Confirm it to finish updating.")
                    }
                    is UpState.Failed -> Text(s.msg, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            when (s) {
                is UpState.Available -> TextButton(onClick = { download(s.r) }) { Text("Download and install") }
                is UpState.Ready -> TextButton(onClick = { state = UpState.Ready(s.file, needsPermission = !Updater.install(ctx, s.file)) }) { Text("Install") }
                is UpState.Failed -> TextButton(onClick = { check() }) { Text("Try again") }
                else -> {}
            }
        },
        dismissButton = {
            TextButton(enabled = s !is UpState.Downloading, onClick = onClose) { Text(if (s is UpState.Available) "Not now" else "Close") }
        }
    )
}

package com.mymovieapp.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mymovieapp.app.LibraryViewModel

private fun hours(ms: Long): String {
    val m = ms / 60_000
    return if (m < 60) "$m min" else "%d h %02d min".format(m / 60, m % 60)
}

@Composable
fun StatsScreen(vm: LibraryViewModel, nav: NavController) {
    val s by produceState<LibraryViewModel.Stats?>(null) { value = vm.stats() }
    SettingsPage("Watch stats", nav) {
        val st = s
        if (st == null) { Text("Counting…", color = Muted); return@SettingsPage }
        @Composable fun Tile(big: String, small: String) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardBg).padding(18.dp)) {
                Text(big, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold, color = Accent)
                Text(small, color = Muted)
            }
        }
        val yr = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        if (st.yearMs > 0) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Accent.copy(alpha = 0.18f)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Your $yr in film", fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge)
                Text(hours(st.yearMs), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.ExtraBold, color = Accent)
                Text("${st.yearFilms} films and ${st.yearEps} episodes finished", color = Muted)
                st.topYear.take(3).forEachIndexed { i, (n, _) -> Text("${i + 1}. $n") }
                val ctx = androidx.compose.ui.platform.LocalContext.current
                TextButton(onClick = {
                    val msg = "My $yr in film: " + hours(st.yearMs) + " watched, ${st.yearFilms} films and ${st.yearEps} episodes. Top: " + st.topYear.take(3).joinToString { it.first }
                    ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, msg), "Share"))
                }) { Text("Share") }
            }
        }
        Tile(hours(st.monthMs), "watched this month")
        Tile(hours(st.totalMs), "watched in total")
        Tile("${st.films}", "films finished")
        Tile("${st.episodes}", "episodes finished")
        if (st.top.isNotEmpty()) {
            Text("Most watched", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
            st.top.forEachIndexed { i, (name, ms) ->
                Text("${i + 1}. $name · ${hours(ms)}")
            }
        }
        Text("Counted from your watch progress on this device.", color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}

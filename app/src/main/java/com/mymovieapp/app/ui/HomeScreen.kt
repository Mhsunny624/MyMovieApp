package com.mymovieapp.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.mymovieapp.app.LibraryItem
import com.mymovieapp.app.LibraryViewModel
import com.mymovieapp.app.data.isSeries

/** The big banner at the top of Films / Series: the title you were watching, or the newest one. */
@Composable
fun HeroBanner(vm: LibraryViewModel, nav: NavController, item: LibraryItem, resume: Boolean) {
    val shape = RoundedCornerShape(22.dp)
    Box(
        Modifier.fillMaxWidth().height(if (LocalIsTv.current) 300.dp else 230.dp).clip(shape).background(CardBg)
            .rememberFocus("hero").focusHighlight(shape)
            .clickable { vm.openTitle(item.title) { nav.navigate(it) } }
    ) {
        val url = item.title.backdropUrl ?: item.title.posterUrl
        val ctx = androidx.compose.ui.platform.LocalContext.current
        if (url != null) AsyncImage(
            model = coil.request.ImageRequest.Builder(ctx).data(url).crossfade(300).build(),
            contentDescription = item.title.name, contentScale = ContentScale.Crop,
            alignment = if (item.title.backdropUrl != null) Alignment.Center else Alignment.TopCenter, modifier = Modifier.fillMaxSize()
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x22000000), Color(0xF2000000)))))
        Column(Modifier.align(Alignment.BottomStart).padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (resume) "CONTINUE WATCHING" else "NEWEST", color = Accent,
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold
            )
            Text(
                item.title.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            val meta = listOfNotNull(item.title.year?.toString(), if (item.title.isSeries) "${item.files} episodes" else null).joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta, color = Muted, style = MaterialTheme.typography.bodyMedium)
            Row(
                Modifier.padding(top = 4.dp).clip(RoundedCornerShape(50)).background(Accent).padding(horizontal = 18.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (resume) "Resume" else "Play", color = Color.Black, fontWeight = FontWeight.SemiBold)
            }
        }
        if (resume && item.progress > 0f) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).background(Color(0x66FFFFFF))) {
                Box(Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).height(4.dp).background(Accent))
            }
        }
    }
}

@Composable
fun HomeSectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
}


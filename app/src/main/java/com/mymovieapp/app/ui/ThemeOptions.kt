package com.mymovieapp.app.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Accent colour and true-black choices, remembered on the device. */
object ThemeOptions {
    val accents = listOf(
        "Amber" to 0xFFF59E42, "Sky" to 0xFF4FA3F7, "Mint" to 0xFF3DD6A0,
        "Rose" to 0xFFF2668B, "Violet" to 0xFFA98BFF, "Lime" to 0xFFB5E04B
    )
    var accentIdx by mutableIntStateOf(0); private set
    var trueBlack by mutableStateOf(false); private set

    fun load(ctx: Context) {
        val sp = ctx.getSharedPreferences("theme", Context.MODE_PRIVATE)
        accentIdx = sp.getInt("accent", 0).coerceIn(0, accents.lastIndex)
        trueBlack = sp.getBoolean("black", false)
        apply()
    }

    fun save(ctx: Context, idx: Int, black: Boolean) {
        accentIdx = idx; trueBlack = black
        ctx.getSharedPreferences("theme", Context.MODE_PRIVATE).edit().putInt("accent", idx).putBoolean("black", black).apply()
        apply()
    }

    private fun apply() {
        Accent = Color(accents[accentIdx].second)
        Bg = if (trueBlack) Color(0xFF000000) else Color(0xFF0C0C0E)
        CardBg = if (trueBlack) Color(0xFF121214) else Color(0xFF1A1A1F)
    }
}

@Composable
fun AppearanceDialog(onDismiss: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Appearance") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Accent colour", color = Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ThemeOptions.accents.forEachIndexed { i, (name, c) ->
                        Box(
                            Modifier.size(38.dp).clip(CircleShape).background(Color(c))
                                .border(if (i == ThemeOptions.accentIdx) 3.dp else 0.dp, Color.White, CircleShape)
                                .focusHighlight(CircleShape)
                                .clickable { ThemeOptions.save(ctx, i, ThemeOptions.trueBlack) }
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("True black")
                        Text("Pure black background (saves power on OLED)", color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = ThemeOptions.trueBlack, onCheckedChange = { ThemeOptions.save(ctx, ThemeOptions.accentIdx, it) })
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

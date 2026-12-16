package com.wayncyper.chat

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

class AppPalette(
    val name: String, val dark: Boolean,
    val accent: Color, val onAccent: Color,
    val bg: Color, val surface: Color, val variant: Color,
    val mine: Color, val other: Color,
    val text: Color, val muted: Color
)

/** All app colours & fonts live here, so a theme/font change repaints everything immediately. */
object Pal {
    val all = listOf(
        AppPalette("Cyber Teal", true, Color(0xFF5CE1C8), Color(0xFF00201B), Color(0xFF06121A), Color(0xFF0C1F2A),
            Color(0xFF14283A), Color(0xFF14594F), Color(0xFF14283A), Color.White, Color(0xFFB0BEC5)),
        AppPalette("Midnight Blue", true, Color(0xFF64B5F6), Color(0xFF00203A), Color(0xFF0A1020), Color(0xFF111A30),
            Color(0xFF1B2745), Color(0xFF1F4E8C), Color(0xFF1B2745), Color.White, Color(0xFFAFBBD6)),
        AppPalette("AMOLED Black", true, Color(0xFF00E676), Color(0xFF00210F), Color(0xFF000000), Color(0xFF0D0D0D),
            Color(0xFF1A1A1A), Color(0xFF0B5D2E), Color(0xFF1A1A1A), Color.White, Color(0xFFB0B0B0)),
        AppPalette("Emerald", true, Color(0xFF4CAF50), Color(0xFF002204), Color(0xFF07140A), Color(0xFF102214),
            Color(0xFF1A3420), Color(0xFF1B5E20), Color(0xFF1A3420), Color.White, Color(0xFFB7D1BA)),
        AppPalette("Purple Haze", true, Color(0xFFCE93D8), Color(0xFF2B0A33), Color(0xFF120A1A), Color(0xFF1C1128),
            Color(0xFF2A1B3D), Color(0xFF5B2A86), Color(0xFF2A1B3D), Color.White, Color(0xFFC9B5D6)),
        AppPalette("Sunset", true, Color(0xFFFFB74D), Color(0xFF2E1A00), Color(0xFF1A0F0A), Color(0xFF261710),
            Color(0xFF36231A), Color(0xFF8A4B14), Color(0xFF36231A), Color.White, Color(0xFFD7C0B0)),
        AppPalette("Rose", true, Color(0xFFF48FB1), Color(0xFF3A0A1C), Color(0xFF1A0A10), Color(0xFF26111A),
            Color(0xFF38202B), Color(0xFF8E2F55), Color(0xFF38202B), Color.White, Color(0xFFD9B8C4)),
        AppPalette("Light", false, Color(0xFF00796B), Color.White, Color(0xFFF4F7F8), Color(0xFFFFFFFF),
            Color(0xFFE6EEF0), Color(0xFFC8F0E8), Color(0xFFE3EAEC), Color(0xFF102027), Color(0xFF607D8B))
    )

    var index by mutableIntStateOf(0)
    val current: AppPalette get() = all[index.coerceIn(0, all.lastIndex)]
    val accent: Color get() = current.accent
    val onAccent: Color get() = current.onAccent
    val bg: Color get() = current.bg
    val surface: Color get() = current.surface
    val mine: Color get() = current.mine
    val other: Color get() = current.other
    val outBubble: Color get() = current.mine
    val inBubble: Color get() = current.other
    val text: Color get() = current.text
    val muted: Color get() = current.muted

    fun init(c: Context) { index = c.getSharedPreferences("wayncyper", 0).getInt("theme", 0) }

    fun set(c: Context, i: Int) {
        index = i
        c.getSharedPreferences("wayncyper", 0).edit().putInt("theme", i).apply()
    }
}

fun wayncyperTypography(key: String): Typography {
    val ff = when (key) {
        "serif" -> FontFamily.Serif
        "mono" -> FontFamily.Monospace
        "script" -> FontFamily.Cursive
        else -> FontFamily.SansSerif
    }
    val base = Typography()
    return Typography(
        displayLarge = base.displayLarge.copy(fontFamily = ff),
        displayMedium = base.displayMedium.copy(fontFamily = ff),
        displaySmall = base.displaySmall.copy(fontFamily = ff),
        headlineLarge = base.headlineLarge.copy(fontFamily = ff),
        headlineMedium = base.headlineMedium.copy(fontFamily = ff),
        headlineSmall = base.headlineSmall.copy(fontFamily = ff),
        titleLarge = base.titleLarge.copy(fontFamily = ff),
        titleMedium = base.titleMedium.copy(fontFamily = ff),
        titleSmall = base.titleSmall.copy(fontFamily = ff),
        bodyLarge = base.bodyLarge.copy(fontFamily = ff),
        bodyMedium = base.bodyMedium.copy(fontFamily = ff),
        bodySmall = base.bodySmall.copy(fontFamily = ff),
        labelLarge = base.labelLarge.copy(fontFamily = ff),
        labelMedium = base.labelMedium.copy(fontFamily = ff),
        labelSmall = base.labelSmall.copy(fontFamily = ff)
    )
}

@Composable
fun ThemeSwatchRow() {
    val ctx = LocalContext.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Pal.all.forEachIndexed { i, p ->
            val selected = Pal.index == i
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(p.bg)
                    .border(if (selected) 2.5.dp else 1.dp, if (selected) p.accent else Color.Gray, CircleShape)
                    .clickable { Pal.set(ctx, i) },
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(16.dp).clip(CircleShape).background(p.accent))
            }
        }
    }
}

@Composable
fun ThemePicker(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text("Done") } },
        title = { Text("Theme") },
        text = {
            Column {
                Pal.all.forEachIndexed { i, p ->
                    Row(
                        Modifier.fillMaxWidth().clickable { Pal.set(ctx, i) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(p.bg).border(1.dp, Color.Gray, CircleShape),
                            contentAlignment = Alignment.Center
                        ) { Box(Modifier.size(16.dp).clip(CircleShape).background(p.accent)) }
                        Spacer(Modifier.width(12.dp))
                        Text(p.name, modifier = Modifier.weight(1f))
                        if (Pal.index == i) Icon(Icons.Default.Check, null)
                    }
                }
            }
        }
    )
}

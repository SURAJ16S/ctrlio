package com.gamepadlink.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * Two looks. "Minimal" is the default: near-black with one blue accent. "Classic" is the warm grey of the
 * original Touch app. Colours are read through state, so switching in the menu repaints everything.
 */
object Palette {
    var minimal by mutableStateOf(true)
    fun apply(theme: String) { minimal = theme != "classic" }

    private fun p(min: Long, classic: Long) = Color(if (minimal) min else classic)
    val bg get() = p(0xFF0F1217, 0xFF333132)
    val card get() = p(0xFF171B22, 0xFF3F3D3E)
    val bar get() = p(0xFF0F1217, 0xFF4A4949)
    val ink get() = p(0xFFE9ECF2, 0xFFD7D0C6)
    val muted get() = p(0xFF8B93A3, 0xFF9A948E)
    val tile get() = p(0xFF232A36, 0xFFA9A8A8)
    val tileInk get() = p(0xFF8FB0FF, 0xFF3A3838)
    val button get() = p(0xFF262E3C, 0xFFA9A8A8)
    val buttonInk get() = p(0xFFE9ECF2, 0xFF3A3838)
    val accent get() = p(0xFF6C8CFF, 0xFFD7D0C6)
    val onAccent get() = p(0xFF0B1020, 0xFF262425)
    val fab get() = p(0xFF2A3345, 0xFF5A5858)
    val play get() = p(0xFF0A0C10, 0xFF262425)
    val hair get() = p(0x1FFFFFFF, 0x22FFFFFF)

    // play-surface controls (ints for the Canvas painter)
    val surface get() = if (minimal) 0xFF2A3140.toInt() else 0xFF817C7B.toInt()
    val surfaceOn get() = if (minimal) 0xFF6C8CFF.toInt() else 0xFFC9C3BF.toInt()
    val disc get() = if (minimal) 0xFF161A22.toInt() else 0xFF3D3D3D.toInt()
    val ring get() = if (minimal) 0xFF3B4558.toInt() else 0xFF7B7777.toInt()
    val text get() = if (minimal) 0xFFE9ECF2.toInt() else 0xFFD7D0C6.toInt()
    val caption get() = if (minimal) 0xFFE9ECF2.toInt() else 0xFF262425.toInt()
    val glyph get() = if (minimal) 0xFF9AA4B8.toInt() else 0xFFB8B2AF.toInt()
    val glyphOn get() = if (minimal) 0xFFE9ECF2.toInt() else 0xFFE0DAD3.toInt()
    val gyroDisc get() = if (minimal) 0xFF161A22.toInt() else 0xFF2E2D2E.toInt()
}

val Accent: Color get() = Palette.accent
val Bg: Color get() = Palette.bg
val Card: Color get() = Palette.card
val BarBg: Color get() = Palette.bar
val Ink: Color get() = Palette.ink
val Muted: Color get() = Palette.muted
val TileBg: Color get() = Palette.tile
val TileInk: Color get() = Palette.tileInk
val Good = Color(0xFF4ADE80)
val Warn = Color(0xFFFFCA28)
val Bad = Color(0xFFEF5350)

@Composable
fun GlpTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.accent, onPrimary = Palette.onAccent, background = Palette.bg, surface = Palette.card, surfaceVariant = Palette.button,
            onSurface = Palette.ink, onBackground = Palette.ink, onSurfaceVariant = Palette.muted, error = Bad, secondary = Palette.accent,
        ),
        content = content,
    )
}

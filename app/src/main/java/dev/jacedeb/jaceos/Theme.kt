package dev.jacedeb.jaceos

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** The Jace OS look (this app is "Jace"): dark, rounded, Jace green (concepts/jace-mobile/jace-os-mobile.html). */
object Jace {
    val accent = Color(0xFF3DDC84)
    val accentDark = Color(0xFF1F9D5A)
    val onAccent = Color(0xFF0B130E)
    val bg = Color(0xFF0F1114)
    val card = Color(0xFF1B1E24)
    val card2 = Color(0xFF23272F)
    val line = Color(0x12FFFFFF)
    val text = Color(0xFFECEEF1)
    val dim = Color(0xFF8C929B)
    val soft = Color(0xFFC9CCD2)
    val warn = Color(0xFFFF9F43)
    val danger = Color(0xFFFF6B6B)
    val wallA = Color(0xFF17304F)
    val wallB = Color(0xFF17804A)
}

@Composable
fun JaceTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Jace.accent,
            onPrimary = Jace.onAccent,
            background = Jace.bg,
            surface = Jace.card,
            onSurface = Jace.text,
            onBackground = Jace.text,
            surfaceVariant = Jace.card2,
            onSurfaceVariant = Jace.dim,
        ),
        content = content,
    )
}

package com.nciautomation.tvcontrol.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

object Nci {
    val Oled = Color(0xFF04060A)
    val Surface = Color(0xFF0B1018)
    val SurfaceHi = Color(0xFF141C28)
    val Line = Color(0xFF222C3C)
    val Electric = Color(0xFF2F7BFF)
    val Sky = Color(0xFF5AA2FF)
    val Ice = Color(0xFFA8DCFF)
    val Aurora = Color(0xFF7C5CFF)
    val Pearl = Color(0xFFEEF3FB)
    val Subtle = Color(0xFF8995A9)
    val Ok = Color(0xFF34D8A0)
    val Danger = Color(0xFFFF5D70)
    val Warn = Color(0xFFFFB84D)

    val Cyan = Color(0xFF3FE0E8)
    val Violet = Color(0xFF9B6BFF)

    // Teclas de color (rojo/verde/amarillo/azul) — saturadas para leerse sobre vidrio oscuro.
    val KeyRed = Color(0xFFFF4D5E)
    val KeyGreen = Color(0xFF2FD68A)
    val KeyYellow = Color(0xFFFFC53D)
    val KeyBlue = Color(0xFF3D8BFF)
    val KeyColors = listOf(KeyRed, KeyGreen, KeyYellow, KeyBlue)

    val Accent = Brush.linearGradient(listOf(Electric, Sky))
    /** Acento firma: aurora azul → violeta → cian. */
    val AuroraBrush = Brush.linearGradient(listOf(Electric, Violet, Cyan))
}

private val scheme = darkColorScheme(
    primary = Nci.Electric, onPrimary = Color.White,
    secondary = Nci.Ice, onSecondary = Nci.Oled,
    background = Nci.Oled, onBackground = Nci.Pearl,
    surface = Nci.Surface, onSurface = Nci.Pearl,
    surfaceVariant = Nci.SurfaceHi, onSurfaceVariant = Nci.Subtle,
    error = Nci.Danger, outline = Nci.Line,
)

@Composable
fun NciTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}

/**
 * Marca NCI TV Control: una "N" trazada de una sola línea dentro de una pantalla.
 * El trazo termina en un nodo luminoso: el punto de control único ("Every TV. One Control.").
 * Misma geometría que el icono adaptable (viewport 108).
 */
@Composable
fun NciMark(size: Dp = 40.dp, modifier: Modifier = Modifier, withBackground: Boolean = false) {
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 108f
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        if (withBackground) {
            drawRoundRect(Color(0xFF04060A), size = this.size, cornerRadius = CornerRadius(24f * u))
        }
        val screenBrush = Brush.linearGradient(listOf(Color(0xFFC9EAFF), Color(0xFF2F7BFF)), start = p(30f, 32f), end = p(78f, 76f))
        drawRoundRect(
            screenBrush, topLeft = p(30f, 32f), size = Size(48f * u, 44f * u),
            cornerRadius = CornerRadius(12f * u), style = Stroke(width = 4.5f * u),
        )
        val n = Path().apply {
            moveTo(42f * u, 64f * u); lineTo(42f * u, 44f * u); lineTo(66f * u, 64f * u); lineTo(66f * u, 44f * u)
        }
        drawPath(n, Color.White, style = Stroke(width = 5.5f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(Color(0xFF2F7BFF).copy(alpha = 0.28f), radius = 8.5f * u, center = p(66f, 44f))
        drawCircle(Color(0xFF2F7BFF), radius = 4.6f * u, center = p(66f, 44f))
    }
}

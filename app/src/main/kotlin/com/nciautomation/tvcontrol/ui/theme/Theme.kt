package com.nciautomation.tvcontrol.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

object Nci {
    val Oled = Color(0xFF05070B)
    val Surface = Color(0xFF0D121A)
    val SurfaceHi = Color(0xFF151C27)
    val Line = Color(0xFF232C3B)
    val Electric = Color(0xFF2F7BFF)
    val Ice = Color(0xFF9FD8FF)
    val Pearl = Color(0xFFEAF1FB)
    val Subtle = Color(0xFF8A97AB)
    val Ok = Color(0xFF35D39A)
    val Danger = Color(0xFFFF5C6C)
    val Warn = Color(0xFFFFB84D)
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

/** Marca provisional: pantalla con señal que converge en un punto. Misma geometría que el icono. */
@Composable
fun NciMark(size: Dp = 40.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 108f
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        drawRoundRect(
            Nci.Ice, topLeft = p(28f, 30f), size = Size(52f * u, 42f * u),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f * u),
            style = Stroke(width = 4f * u),
        )
        drawLine(Nci.Ice, p(46f, 80f), p(62f, 80f), strokeWidth = 4f * u, cap = StrokeCap.Round)
        drawCircle(Nci.Electric, radius = 4f * u, center = p(54f, 56f))
        for (r in listOf(8f, 15f, 22f)) {
            val d = 0.7071f * r
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo((54f - d) * u, (56f - d) * u)
                arcTo(
                    androidx.compose.ui.geometry.Rect(Offset((54f - r) * u, (56f - r) * u), Size(2 * r * u, 2 * r * u)),
                    startAngleDegrees = 225f, sweepAngleDegrees = 90f, forceMoveTo = false,
                )
            }
            drawPath(path, Nci.Electric, style = Stroke(width = 3.5f * u, cap = StrokeCap.Round))
        }
    }
}

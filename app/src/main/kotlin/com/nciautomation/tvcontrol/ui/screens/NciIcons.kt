package com.nciautomation.tvcontrol.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Iconos propios dibujados en vectores (no dependen de emojis ni de librerías de iconos). */
enum class NciIcon { Power, Home, Back, Menu, Info, Volume, Mute, Play, Pause, Stop, Rewind, Forward, Plus, Minus, ChevUp, ChevDown, ChevLeft, ChevRight, Dots }

@Composable
fun NciIconView(icon: NciIcon, tint: Color, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Canvas(modifier.size(size)) { drawNciIcon(icon, tint) }
}

fun DrawScope.drawNciIcon(icon: NciIcon, c: Color) {
    val u = size.minDimension / 24f
    fun p(x: Float, y: Float) = Offset(x * u, y * u)
    val st = Stroke(width = 2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun poly(vararg pts: Float, close: Boolean = false, fill: Boolean = false) {
        val path = Path().apply {
            moveTo(pts[0] * u, pts[1] * u)
            var i = 2
            while (i < pts.size) { lineTo(pts[i] * u, pts[i + 1] * u); i += 2 }
            if (close) close()
        }
        drawPath(path, c, style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else st)
    }
    when (icon) {
        NciIcon.Power -> {
            drawArc(c, -55f, 290f, false, p(5f, 5.5f), Size(14f * u, 14f * u), style = st)
            drawLine(c, p(12f, 3f), p(12f, 11.5f), 2f * u, StrokeCap.Round)
        }
        NciIcon.Home -> { poly(4f, 11f, 12f, 4.5f, 20f, 11f); poly(6.5f, 9.5f, 6.5f, 19.5f, 17.5f, 19.5f, 17.5f, 9.5f) }
        NciIcon.Back -> {
            poly(9f, 6.5f, 4f, 11.5f, 9f, 16.5f)
            val path = Path().apply { moveTo(4.5f * u, 11.5f * u); lineTo(14f * u, 11.5f * u); cubicTo(18f * u, 11.5f * u, 20f * u, 13.5f * u, 20f * u, 17.5f * u) }
            drawPath(path, c, style = st)
        }
        NciIcon.Menu -> { poly(5f, 7f, 19f, 7f); poly(5f, 12f, 19f, 12f); poly(5f, 17f, 14f, 17f) }
        NciIcon.Info -> {
            drawCircle(c, 9f * u, p(12f, 12f), style = st)
            drawCircle(c, 1.2f * u, p(12f, 7.8f)); drawLine(c, p(12f, 11f), p(12f, 16.5f), 2f * u, StrokeCap.Round)
        }
        NciIcon.Volume, NciIcon.Mute -> {
            poly(4f, 9.5f, 8f, 9.5f, 13f, 5.5f, 13f, 18.5f, 8f, 14.5f, 4f, 14.5f, close = true)
            if (icon == NciIcon.Mute) { poly(16.5f, 9.5f, 21f, 14.5f); poly(21f, 9.5f, 16.5f, 14.5f) }
            else {
                drawArc(c, -40f, 80f, false, p(8f, 7f), Size(10f * u, 10f * u), style = st)
                drawArc(c, -50f, 100f, false, p(5f, 4f), Size(16f * u, 16f * u), style = st)
            }
        }
        NciIcon.Play -> poly(8f, 5f, 19f, 12f, 8f, 19f, close = true, fill = true)
        NciIcon.Pause -> {
            drawRoundRect(c, p(6.5f, 5f), Size(4f * u, 14f * u), CornerRadius(1.2f * u))
            drawRoundRect(c, p(13.5f, 5f), Size(4f * u, 14f * u), CornerRadius(1.2f * u))
        }
        NciIcon.Stop -> drawRoundRect(c, p(6f, 6f), Size(12f * u, 12f * u), CornerRadius(2f * u))
        NciIcon.Rewind -> { poly(12f, 6f, 12f, 18f, 3f, 12f, close = true, fill = true); poly(21f, 6f, 21f, 18f, 12f, 12f, close = true, fill = true) }
        NciIcon.Forward -> { poly(12f, 6f, 12f, 18f, 21f, 12f, close = true, fill = true); poly(3f, 6f, 3f, 18f, 12f, 12f, close = true, fill = true) }
        NciIcon.Plus -> { poly(12f, 5f, 12f, 19f); poly(5f, 12f, 19f, 12f) }
        NciIcon.Minus -> poly(5f, 12f, 19f, 12f)
        NciIcon.ChevUp -> poly(6f, 15f, 12f, 8.5f, 18f, 15f)
        NciIcon.ChevDown -> poly(6f, 9f, 12f, 15.5f, 18f, 9f)
        NciIcon.ChevLeft -> poly(15f, 6f, 8.5f, 12f, 15f, 18f)
        NciIcon.ChevRight -> poly(9f, 6f, 15.5f, 12f, 9f, 18f)
        NciIcon.Dots -> { for (x in listOf(5f, 12f, 19f)) drawCircle(c, 1.7f * u, p(x, 12f)) }
    }
}

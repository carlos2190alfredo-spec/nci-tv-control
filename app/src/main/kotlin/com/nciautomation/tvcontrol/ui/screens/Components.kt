package com.nciautomation.tvcontrol.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nciautomation.tvcontrol.core.RemoteKey
import com.nciautomation.tvcontrol.ui.theme.Nci
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

@Composable
fun KeyButton(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    size: Dp = 56.dp, tint: Color = Nci.Pearl, fill: Color = Nci.SurfaceHi, description: String = label,
) {
    val haptic = LocalHapticFeedback.current
    Box(
        modifier
            .size(size).clip(CircleShape).background(fill).border(1.dp, Nci.Line, CircleShape)
            .semantics { contentDescription = description }
            .clickable { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() },
        contentAlignment = Alignment.Center,
    ) { Text(label, color = tint, fontSize = 18.sp, fontWeight = FontWeight.Medium) }
}

@Composable
fun PillButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true) {
    val haptic = LocalHapticFeedback.current
    Box(
        modifier
            .heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
            .background(if (!enabled) Nci.Surface else if (primary) Nci.Electric else Nci.SurfaceHi)
            .border(1.dp, if (primary && enabled) Nci.Electric else Nci.Line, RoundedCornerShape(24.dp))
            .clickable(enabled = enabled) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (enabled) Color.White else Nci.Subtle, fontWeight = FontWeight.Medium) }
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Nci.Surface)
            .border(1.dp, Nci.Line, RoundedCornerShape(20.dp)).padding(16.dp),
        content = content,
    )
}

/**
 * Cruceta circular: arriba/abajo/izquierda/derecha con repetición al mantener pulsado
 * y OK en el centro. Las zonas se calculan por ángulo para que sea cómoda con una mano.
 */
@Composable
fun DPad(onKey: (RemoteKey) -> Unit, modifier: Modifier = Modifier, size: Dp = 230.dp) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val r = this.size.minDimension / 2f
            drawCircle(Nci.Surface, r)
            drawCircle(Nci.Line, r, style = Stroke(2f))
            drawCircle(Nci.SurfaceHi, r * 0.36f)
            drawCircle(Nci.Electric, r * 0.36f, style = Stroke(3f))
            val a = r * 0.12f
            fun tri(dx: Float, dy: Float) {
                val px = c.x + dx * r * 0.68f; val py = c.y + dy * r * 0.68f
                val path = Path().apply {
                    moveTo(px + dx * a, py + dy * a)
                    lineTo(px - dy * a - dx * a, py + dx * a - dy * a)
                    lineTo(px + dy * a - dx * a, py - dx * a - dy * a)
                    close()
                }
                drawPath(path, Nci.Ice)
            }
            tri(0f, -1f); tri(0f, 1f); tri(-1f, 0f); tri(1f, 0f)
        }
        Box(
            Modifier.fillMaxSize().semantics { contentDescription = "Cruceta de navegación" }.pointerInput(Unit) {
                val w = this.size.width.toFloat()
                val h = this.size.height.toFloat()
                detectTapGestures(onPress = { o ->
                    val key = zone(o, Offset(w / 2f, h / 2f), w / 2f)
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onKey(key)
                    if (key != RemoteKey.OK) {
                        val rep = scope.launch { delay(450); while (true) { onKey(key); delay(110) } }
                        tryAwaitRelease(); rep.cancel()
                    }
                })
            },
        )
        Text("OK", color = Nci.Pearl, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}

private fun zone(p: Offset, c: Offset, r: Float): RemoteKey {
    val dx = p.x - c.x; val dy = p.y - c.y
    if (hypot(dx, dy) < r * 0.36f) return RemoteKey.OK
    return if (abs(dx) > abs(dy)) { if (dx > 0) RemoteKey.RIGHT else RemoteKey.LEFT } else { if (dy > 0) RemoteKey.DOWN else RemoteKey.UP }
}

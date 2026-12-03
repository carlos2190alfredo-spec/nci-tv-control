package com.nciautomation.tvcontrol.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import com.nciautomation.tvcontrol.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.nciautomation.tvcontrol.core.RemoteKey
import com.nciautomation.tvcontrol.ui.theme.Nci
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Joystick de navegación.
 * - Arrastra la perilla: la dirección dominante envía UP/DOWN/LEFT/RIGHT; cuanto más lejos del
 *   centro, más rápido se repite (380 ms → 70 ms).
 * - Un toque sin arrastrar (en cualquier punto central) = OK / Enter.
 * - Al soltar, la perilla vuelve al centro con un resorte.
 */
@Composable
fun Joystick(onKey: (RemoteKey) -> Unit, modifier: Modifier = Modifier, speed: Float = 1f) {
    val spd by rememberUpdatedState(speed.coerceIn(0.4f, 2.5f))
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    val knobX = remember { Animatable(0f) }
    val knobY = remember { Animatable(0f) }
    var dir by remember { mutableStateOf<RemoteKey?>(null) }
    var okFlash by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f
            val c = center
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(0.09f), Color.White.copy(0.015f)), c, r), r)
            drawCircle(Brush.sweepGradient(listOf(Nci.Electric.copy(0.55f), Nci.Violet.copy(0.4f), Nci.Cyan.copy(0.5f), Nci.Electric.copy(0.55f)), c), r - 1.5f, style = Stroke(2.5f))
            // Anillos guía
            drawCircle(Color.White.copy(0.05f), r * 0.66f, style = Stroke(1.5f))
            drawCircle(Color.White.copy(0.04f), r * 0.33f, style = Stroke(1.5f))
            // Sector activo
            val sector = when (dir) { RemoteKey.RIGHT -> -45f; RemoteKey.DOWN -> 45f; RemoteKey.LEFT -> 135f; RemoteKey.UP -> 225f; else -> null }
            if (sector != null) drawArc(
                Brush.radialGradient(listOf(Nci.Electric.copy(0.0f), Nci.Electric.copy(0.45f)), c, r),
                sector, 90f, true, Offset.Zero, Size(size.width, size.height),
            )
            // Marcas de dirección
            for (d in listOf(Offset(0f, -1f), Offset(0f, 1f), Offset(-1f, 0f), Offset(1f, 0f))) {
                drawCircle(Nci.Ice.copy(alpha = 0.55f), r * 0.025f, Offset(c.x + d.x * r * 0.84f, c.y + d.y * r * 0.84f))
            }
            // Perilla
            val k = Offset(c.x + knobX.value * r, c.y + knobY.value * r)
            drawCircle(Color.Black.copy(alpha = 0.45f), r * 0.33f, k + Offset(0f, r * 0.04f))
            drawCircle(Brush.radialGradient(listOf(if (okFlash) Nci.Ice else Nci.Sky, Nci.Electric, Nci.Violet), k - Offset(r * 0.08f, r * 0.1f), r * 0.42f), r * 0.31f, k)
            drawCircle(Color.White.copy(alpha = 0.35f), r * 0.31f, k, style = Stroke(1.5f))
        }
        Text("OK", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, letterSpacing = 1.sp,
            modifier = Modifier.offset(x = maxWidth / 2 * knobX.value, y = maxHeight / 2 * knobY.value))

        Box(
            Modifier.fillMaxSize().semantics { contentDescription = com.nciautomation.tvcontrol.ui.i18n.I18n.tr("Joystick de navegación. Toca para OK") }.pointerInput(Unit) {
                val radius = min(size.width, size.height) / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var pos = down.position
                    var moved = false
                    var repeater: Job? = null
                    var mag = 0f
                    fun startRepeat() {
                        if (repeater?.isActive == true) return
                        repeater = scope.launch {
                            var first = true
                            while (true) {
                                val d = dir ?: break
                                onKey(d); tick()
                                // Primer paso inmediato; luego una pausa corta (como mantener una tecla) y
                                // repetición más rápida cuanto más se inclina la perilla, escalada por la velocidad elegida.
                                val t = ((mag - 0.35f) / 0.65f).coerceIn(0f, 1f)
                                val base = if (first) 300f - 120f * t else 300f - 250f * t
                                first = false
                                delay((base / spd).toLong().coerceAtLeast(35L))
                            }
                        }
                    }
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        pos += ch.positionChange()
                        ch.consume()
                        val v = (pos - center) / radius
                        val len = hypot(v.x, v.y)
                        val clamped = if (len > 0.62f) v * (0.62f / len) else v
                        if (!moved && (pos - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                        if (moved) {
                            scope.launch { knobX.snapTo(clamped.x); knobY.snapTo(clamped.y) }
                            mag = (len / 0.62f).coerceAtMost(1f)
                            val nd = if (mag < 0.35f) null else if (abs(v.x) > abs(v.y)) (if (v.x > 0) RemoteKey.RIGHT else RemoteKey.LEFT) else (if (v.y > 0) RemoteKey.DOWN else RemoteKey.UP)
                            if (nd != dir) { dir = nd; repeater?.cancel(); repeater = null; if (nd != null) startRepeat() }
                        }
                    }
                    repeater?.cancel()
                    dir = null
                    if (!moved) {
                        onKey(RemoteKey.OK); tick()
                        scope.launch { okFlash = true; delay(140); okFlash = false }
                    }
                    scope.launch { knobX.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow)) }
                    scope.launch { knobY.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow)) }
                }
            },
        )
    }
}

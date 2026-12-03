package com.nciautomation.tvcontrol.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import com.nciautomation.tvcontrol.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.nciautomation.tvcontrol.core.RemoteKey
import com.nciautomation.tvcontrol.ui.theme.Nci
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class PadMode { IDLE, MOVE, SCROLL }

private const val DOUBLE_TAP_MS = 230L
private const val PAGE_POINTER_UNITS = 13 // ×3 en la pestaña = 39, como el botón «Subir/Bajar»
private const val PAGE_KEY_STEPS = 4
/** Unidades de puntero de la TV por dp de dedo con sensibilidad 1 (antes ≈ 4,4 px a 1,6 en xxhdpi). */
private const val POINTER_GAIN = 2.6f

/**
 * Superficie táctil universal.
 * - Con puntero (LG): 1 dedo mueve el cursor; toque = clic.
 * - Sin puntero (Google TV, Roku, Fire TV, Samsung…): deslizar = cruceta (un paso cada ~44 dp),
 *   toque = OK.
 * - Desplazar la pantalla: DOS DEDOS, o DOBLE TOQUE y arrastrar, o el riel de la derecha.
 *   [onScroll] recibe dy > 0 = subir (hacia el inicio) y dy < 0 = bajar.
 *   «Desplazamiento natural» = como en el teléfono: arrastrar hacia abajo sube la página.
 */
@Composable
fun TouchpadSurface(
    pointer: Boolean,
    naturalScroll: Boolean,
    sensitivity: Float,
    acceleration: Boolean = true,
    scrollSpeed: Float = 1f,
    onMove: (Int, Int) -> Unit,
    onClick: () -> Unit,
    onScroll: (Int) -> Unit,
    onKey: (RemoteKey) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tick = rememberTick()
    val scope = rememberCoroutineScope()
    var pendingClick by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    var mode by remember { mutableStateOf(PadMode.IDLE) }
    var lastUpTime by remember { mutableLongStateOf(0L) }
    var lastUpPos by remember { mutableStateOf(Offset.Zero) }
    val sens by rememberUpdatedState(sensitivity)
    val accel by rememberUpdatedState(acceleration)
    val scrollK by rememberUpdatedState(scrollSpeed)
    val natural by rememberUpdatedState(naturalScroll)
    val hasPointer by rememberUpdatedState(pointer)

    fun scrollValue(fingerDy: Float): Float = if (natural) fingerDy else -fingerDy

    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.weight(1f).fillMaxHeight().glass(RoundedCornerShape(30.dp), strong = true)
                .semantics { contentDescription = com.nciautomation.tvcontrol.ui.i18n.I18n.tr("Touchpad. Dos dedos, o doble toque arriba o abajo, o doble toque y arrastrar, para desplazar") }
                .pointerInput(Unit) {
                    val stepPx = 44.dp.toPx()
                    val scrollStepPx = 56.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val doubleTapDrag = down.uptimeMillis - lastUpTime < DOUBLE_TAP_MS && (down.position - lastUpPos).getDistance() < 80.dp.toPx()
                        // Un 2.º toque cancela el clic pendiente del 1.º: así el doble toque no «pulsa» nada en la TV.
                        if (doubleTapDrag) { pendingClick?.cancel(); pendingClick = null }
                        touch = down.position
                        var m = if (doubleTapDrag) PadMode.SCROLL else PadMode.IDLE
                        mode = m
                        var travelled = 0f
                        var maxPointers = 1
                        var accX = 0f; var accY = 0f; var accScroll = 0f
                        var upUptime = down.uptimeMillis
                        // Restos fraccionarios: sin ellos los movimientos lentos (< 1 px por evento) se perdían
                        // y el cursor se sentía lento y a saltos.
                        var remX = 0f; var remY = 0f
                        var lastT = down.uptimeMillis
                        while (true) {
                            val ev = awaitPointerEvent()
                            ev.changes.firstOrNull()?.let { upUptime = it.uptimeMillis }
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            maxPointers = maxOf(maxPointers, pressed.size)
                            if (pressed.size >= 2) m = PadMode.SCROLL
                            val delta = pressed.fold(Offset.Zero) { a, c -> a + c.positionChange() } / pressed.size.toFloat()
                            ev.changes.forEach { it.consume() }
                            travelled += delta.getDistance()
                            touch = pressed.first().position
                            if (m == PadMode.IDLE && travelled > viewConfiguration.touchSlop) m = PadMode.MOVE
                            mode = m
                            when (m) {
                                PadMode.MOVE -> if (hasPointer) {
                                    // Ganancia en dp (igual en cualquier pantalla) + aceleración por velocidad,
                                    // como el trackpad de un portátil: lento = preciso, rápido = cruza la TV.
                                    val now = upUptime
                                    val dt = (now - lastT).coerceIn(4L, 50L).toFloat(); lastT = now
                                    val dDp = delta / density
                                    val speed = dDp.getDistance() / dt // dp/ms
                                    val boost = if (accel) 1f + 1.6f * ((speed - 0.12f) / 1.4f).coerceIn(0f, 1f) else 1f
                                    val g = sens * POINTER_GAIN * boost
                                    remX += dDp.x * g; remY += dDp.y * g
                                    val ix = remX.toInt(); val iy = remY.toInt()
                                    if (ix != 0 || iy != 0) { remX -= ix; remY -= iy; onMove(ix, iy) }
                                } else {
                                    accX += delta.x * sens / 1.6f; accY += delta.y * sens / 1.6f
                                    while (abs(accX) >= stepPx || abs(accY) >= stepPx) {
                                        if (abs(accX) >= abs(accY)) {
                                            onKey(if (accX > 0) RemoteKey.RIGHT else RemoteKey.LEFT); accX -= stepPx * Math.signum(accX)
                                        } else {
                                            onKey(if (accY > 0) RemoteKey.DOWN else RemoteKey.UP); accY -= stepPx * Math.signum(accY)
                                        }
                                        tick()
                                    }
                                }
                                PadMode.SCROLL -> {
                                    if (hasPointer) {
                                        accScroll += scrollValue(delta.y) / density * 2.6f * scrollK
                                        val units = accScroll.toInt()
                                        if (units != 0) { onScroll(units); accScroll -= units }
                                    } else {
                                        accScroll += scrollValue(delta.y)
                                        while (abs(accScroll) >= scrollStepPx) {
                                            onScroll(if (accScroll > 0) 1 else -1); accScroll -= scrollStepPx * Math.signum(accScroll); tick()
                                        }
                                    }
                                }
                                PadMode.IDLE -> Unit
                            }
                        }
                        if (m == PadMode.IDLE && maxPointers == 1 && !doubleTapDrag) {
                            lastUpTime = upUptime; lastUpPos = down.position
                            pendingClick = scope.launch { kotlinx.coroutines.delay(DOUBLE_TAP_MS); onClick(); tick() }
                        } else {
                            lastUpTime = 0L
                            // Doble toque sin arrastrar: zona superior = subir una página, inferior = bajar.
                            if (doubleTapDrag && travelled < viewConfiguration.touchSlop) {
                                val h = size.height.toFloat()
                                val dir = when { down.position.y < h * 0.4f -> 1; down.position.y > h * 0.6f -> -1; else -> 0 }
                                if (dir != 0) {
                                    tick()
                                    if (hasPointer) onScroll(dir * PAGE_POINTER_UNITS) else repeat(PAGE_KEY_STEPS) { onScroll(dir) }
                                }
                            }
                        }
                        touch = null; mode = PadMode.IDLE
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val step = 26.dp.toPx()
                var x = step / 2
                while (x < size.width) { var y = step / 2; while (y < size.height) { drawCircle(Color.White.copy(alpha = 0.06f), 1.5f, Offset(x, y)); y += step }; x += step }
                touch?.let {
                    val col = if (mode == PadMode.SCROLL) Nci.Cyan else Nci.Electric
                    drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.55f), Color.Transparent), it, 100.dp.toPx()), 100.dp.toPx(), it)
                    drawCircle(Nci.Ice, 6.dp.toPx(), it)
                }
            }
            androidx.compose.animation.AnimatedVisibility(mode == PadMode.SCROLL, Modifier.align(Alignment.TopCenter).padding(14.dp), enter = fadeIn(), exit = fadeOut()) {
                StatusPill("Desplazando", Nci.Cyan)
            }
            if (touch == null) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (pointer) "Desliza para mover · toca para elegir" else "Desliza para navegar · toca para OK", color = Nci.Pearl.copy(alpha = 0.75f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text("Dos dedos · doble toque arriba/abajo · doble toque y arrastra: subir y bajar la pantalla", color = Nci.Subtle, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
            }
        }
        ScrollRail(Modifier.width(52.dp).fillMaxHeight(), pointer, natural = naturalScroll, speed = scrollSpeed, onScroll = onScroll)
    }
}

/** Riel de desplazamiento tipo portátil: arrastra arriba/abajo para mover la pantalla. */
@Composable
private fun ScrollRail(modifier: Modifier, pointer: Boolean, natural: Boolean, speed: Float, onScroll: (Int) -> Unit) {
    val tick = rememberTick()
    var active by remember { mutableStateOf(false) }
    var thumb by remember { mutableFloatStateOf(0.5f) }
    val nat by rememberUpdatedState(natural)
    val spd by rememberUpdatedState(speed)
    Box(
        modifier.glass(RoundedCornerShape(26.dp)).semantics { contentDescription = com.nciautomation.tvcontrol.ui.i18n.I18n.tr("Riel de desplazamiento") }
            .pointerInput(pointer) {
                val step = 40.dp.toPx()
                var acc = 0f
                detectVerticalDragGestures(
                    onDragStart = { active = true; acc = 0f },
                    onDragEnd = { active = false; thumb = 0.5f },
                    onDragCancel = { active = false; thumb = 0.5f },
                ) { ch, dy ->
                    ch.consume()
                    thumb = (thumb + dy / size.height).coerceIn(0.08f, 0.92f)
                    val v = if (nat) dy else -dy
                    if (pointer) { acc += v / density * 2.2f * spd; val u = acc.toInt(); if (u != 0) { onScroll(u); acc -= u } }
                    else { acc += v * spd; while (abs(acc) >= step) { onScroll(if (acc > 0) 1 else -1); acc -= step * Math.signum(acc); tick() } }
                }
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(vertical = 14.dp)) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
                NciIconView(NciIcon.ChevUp, Nci.Subtle, size = 18.dp)
                NciIconView(NciIcon.ChevDown, Nci.Subtle, size = 18.dp)
            }
            Box(
                Modifier.align(Alignment.TopCenter).offset(y = maxHeight * thumb - 28.dp).width(8.dp).height(56.dp)
                    .clip(RoundedCornerShape(50)).background(if (active) Nci.Cyan else Nci.Line),
            )
        }
    }
}

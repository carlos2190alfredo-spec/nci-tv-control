package com.nciautomation.tvcontrol.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.nciautomation.tvcontrol.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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

/** Fondo ambiental: negro OLED con dos resplandores suaves (sin blur: barato en GPU). */
@Composable
fun AmbientBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    // Los resplandores «respiran» al abrir (continuidad con el video de bienvenida) y luego quedan
    // quietos: nada se redibuja en reposo, así el fondo no gasta batería.
    val bloom = remember { Animatable(0f) }
    LaunchedEffect(Unit) { bloom.animateTo(1f, tween(1600, easing = FastOutSlowInEasing)) }
    Box(
        modifier.background(Nci.Oled).drawBehind {
            val b = bloom.value
            drawRect(Brush.radialGradient(listOf(Nci.Electric.copy(alpha = 0.26f * b), Color.Transparent), Offset(size.width * 0.12f * (1 - b), -size.height * 0.04f * (1 - b)), size.width * (0.7f + 0.25f * b)))
            drawRect(Brush.radialGradient(listOf(Nci.Aurora.copy(alpha = 0.16f * b), Color.Transparent), Offset(size.width, size.height * (0.95f - 0.07f * b)), size.width * (0.6f + 0.25f * b)))
            drawRect(Brush.radialGradient(listOf(Nci.Cyan.copy(alpha = 0.05f * b), Color.Transparent), Offset(size.width * 0.2f, size.height * 0.62f), size.width * 0.55f))
        },
        content = content,
    )
}

fun Modifier.glass(shape: Shape = RoundedCornerShape(24.dp), strong: Boolean = false): Modifier = this
    .clip(shape)
    .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (strong) 0.13f else 0.075f), Color.White.copy(alpha = 0.025f))))
    .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.04f), Nci.Electric.copy(alpha = 0.28f))), shape)

/** Hápticos activados por el usuario (Más → Ajustes). */
val LocalHapticsEnabled = staticCompositionLocalOf { true }

/** Vibración corta si el usuario la tiene activada. */
@Composable
fun rememberTick(): () -> Unit {
    val haptic = LocalHapticFeedback.current
    val on = LocalHapticsEnabled.current
    return remember(on) { { if (on) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) } }
}

/** Pulsación con rebote elástico y respuesta háptica. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Modifier.tap(onClick: () -> Unit, enabled: Boolean = true, onLongClick: (() -> Unit)? = null): Modifier {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, spring(dampingRatio = 0.5f, stiffness = 700f), label = "press")
    val haptic = LocalHapticFeedback.current
    val on = LocalHapticsEnabled.current
    return this.graphicsLayer { scaleX = scale; scaleY = scale }
        .combinedClickable(
            interactionSource = src, indication = null, enabled = enabled,
            onLongClick = onLongClick?.let { lc -> { if (on) haptic.performHapticFeedback(HapticFeedbackType.LongPress); lc() } },
        ) { if (on) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() }
}

/** Color firma de cada plataforma (chips y tarjetas). */
fun brandColor(b: com.nciautomation.tvcontrol.core.TvBrand): Color = when (b) {
    com.nciautomation.tvcontrol.core.TvBrand.LG -> Color(0xFFE6175C)
    com.nciautomation.tvcontrol.core.TvBrand.SAMSUNG -> Color(0xFF3F7BFF)
    com.nciautomation.tvcontrol.core.TvBrand.ANDROID_TV, com.nciautomation.tvcontrol.core.TvBrand.CHROMECAST -> Color(0xFF34C77B)
    com.nciautomation.tvcontrol.core.TvBrand.FIRE_TV -> Color(0xFFFF9F1C)
    com.nciautomation.tvcontrol.core.TvBrand.ROKU -> Color(0xFF8E4DFF)
    com.nciautomation.tvcontrol.core.TvBrand.APPLE_TV -> Color(0xFFC9CED8)
    com.nciautomation.tvcontrol.core.TvBrand.SONY -> Color(0xFF5AA2FF)
    com.nciautomation.tvcontrol.core.TvBrand.UNKNOWN -> Nci.Subtle
}

/**
 * Dock inferior flotante: cápsula de vidrio con indicador aurora que se desliza con resorte;
 * el elemento activo muestra su etiqueta.
 */
@Composable
fun BottomDock(items: List<Pair<NciIcon, String>>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val tick = rememberTick()
    BoxWithConstraints(modifier.fillMaxWidth().height(64.dp).glass(RoundedCornerShape(32.dp), strong = true).padding(6.dp)) {
        val w = maxWidth / items.size
        val x by animateDpAsState(w * selected, spring(dampingRatio = 0.72f, stiffness = 420f), label = "dock")
        Box(Modifier.offset(x = x).width(w).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(Nci.AuroraBrush))
        Row(Modifier.fillMaxSize()) {
            items.forEachIndexed { i, (icon, label) ->
                val sel = i == selected
                Column(
                    Modifier.width(w).fillMaxHeight()
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { if (!sel) tick(); onSelect(i) }
                        .semantics { contentDescription = com.nciautomation.tvcontrol.ui.i18n.I18n.tr(label) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    NciIconView(icon, if (sel) Color.White else Nci.Subtle, size = 21.dp)
                    Text(label, color = if (sel) Color.White else Nci.Subtle, fontSize = 10.5.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, strong: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), strong).padding(18.dp), content = content)
}

@Composable
fun IconKey(
    icon: NciIcon, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 56.dp,
    tint: Color = Nci.Pearl, accent: Boolean = false, description: String,
) {
    Box(
        modifier.size(size).tap(onClick)
            .then(if (accent) Modifier.clip(CircleShape).background(Nci.Accent) else Modifier.glass(CircleShape))
            .semantics { contentDescription = com.nciautomation.tvcontrol.ui.i18n.I18n.tr(description) },
        contentAlignment = Alignment.Center,
    ) { NciIconView(icon, if (accent) Color.White else tint, size = size * 0.42f) }
}

@Composable
fun PrimaryButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier.heightIn(min = 48.dp).tap(onClick, enabled).clip(RoundedCornerShape(24.dp))
            .background(if (enabled) Nci.Accent else Brush.linearGradient(listOf(Nci.SurfaceHi, Nci.SurfaceHi)))
            .padding(horizontal = 24.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (enabled) Color.White else Nci.Subtle, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
}

@Composable
fun GhostButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = Nci.Pearl) {
    Box(
        modifier.heightIn(min = 48.dp).tap(onClick, enabled).glass(RoundedCornerShape(24.dp)).padding(horizontal = 22.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (enabled) tint else Nci.Subtle, fontWeight = FontWeight.Medium, fontSize = 15.sp) }
}

@Composable
fun StatusPill(text: String, color: Color, pulse: Boolean = false, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "pill")
    val a by t.animateFloat(1f, if (pulse) 0.35f else 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Row(
        modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color.copy(alpha = a)))
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp)
    }
}

@Composable
fun Tag(text: String, color: Color = Nci.Ice, modifier: Modifier = Modifier) {
    Text(
        text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).background(color.copy(alpha = 0.10f)).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** Radar: anillos que se expanden desde el centro mientras se busca. */
@Composable
fun Radar(modifier: Modifier = Modifier, size: Dp = 120.dp, active: Boolean = true) {
    val t = rememberInfiniteTransition(label = "radar")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2200, easing = LinearEasing)), label = "ph")
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2f
        drawCircle(Nci.Electric.copy(alpha = 0.12f), r * 0.28f)
        drawCircle(Brush.linearGradient(listOf(Nci.Ice, Nci.Electric)), r * 0.17f)
        if (active) for (k in 0..2) {
            val f = (phase + k / 3f) % 1f
            drawCircle(Nci.Electric.copy(alpha = (1f - f) * 0.55f), r * (0.2f + 0.8f * f), style = Stroke(2.5f))
        } else {
            drawCircle(Nci.Line, r * 0.6f, style = Stroke(2f)); drawCircle(Nci.Line, r * 0.95f, style = Stroke(2f))
        }
    }
}

@Composable
fun SegmentedTabs(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth().glass(RoundedCornerShape(50)).padding(4.dp)) {
        val w = maxWidth / options.size
        val x by animateDpAsState(w * selected, spring(dampingRatio = 0.8f, stiffness = 500f), label = "tab")
        Box(Modifier.offset(x = x).width(w).height(40.dp).clip(RoundedCornerShape(50)).background(Nci.Accent))
        Row {
            options.forEachIndexed { i, label ->
                Box(Modifier.width(w).height(40.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(i) }, contentAlignment = Alignment.Center) {
                    Text(label, color = if (i == selected) Color.White else Nci.Subtle, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** Balancín vertical (volumen / canales): una sola cápsula con + arriba y − abajo. */
@Composable
fun Rocker(label: String, value: String, onUp: () -> Unit, onDown: () -> Unit, upDesc: String, downDesc: String, modifier: Modifier = Modifier) {
    Column(modifier.width(68.dp).height(204.dp).glass(RoundedCornerShape(34.dp), strong = true), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth().tap(onUp).semantics { contentDescription = com.nciautomation.tvcontrol.ui.i18n.I18n.tr(upDesc) }, contentAlignment = Alignment.Center) { NciIconView(NciIcon.Plus, Nci.Pearl, size = 26.dp) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, color = Nci.Ice, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(label, color = Nci.Subtle, fontSize = 10.sp, letterSpacing = 1.sp)
        }
        Box(Modifier.weight(1f).fillMaxWidth().tap(onDown).semantics { contentDescription = com.nciautomation.tvcontrol.ui.i18n.I18n.tr(downDesc) }, contentAlignment = Alignment.Center) { NciIconView(NciIcon.Minus, Nci.Pearl, size = 26.dp) }
    }
}

/**
 * Cruceta circular con resalte del sector pulsado, OK central luminoso y repetición al mantener.
 */
@Composable
fun DPad(onKey: (RemoteKey) -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    var pressed by remember { mutableStateOf<RemoteKey?>(null) }
    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f
            val c = center
            drawCircle(Brush.verticalGradient(listOf(Color.White.copy(0.10f), Color.White.copy(0.02f))), r)
            drawCircle(Brush.linearGradient(listOf(Color.White.copy(0.30f), Color.White.copy(0.03f), Nci.Electric.copy(0.4f))), r - 1f, style = Stroke(2f))
            val sector = when (pressed) {
                RemoteKey.RIGHT -> -45f; RemoteKey.DOWN -> 45f; RemoteKey.LEFT -> 135f; RemoteKey.UP -> 225f; else -> null
            }
            if (sector != null) drawArc(Brush.radialGradient(listOf(Nci.Electric.copy(0.55f), Nci.Electric.copy(0.08f)), c, r), sector, 90f, true, Offset(0f, 0f), Size(size.width, size.height))
            drawCircle(Nci.Oled, r * 0.40f)
            val dirs = listOf(RemoteKey.UP to Offset(0f, -1f), RemoteKey.DOWN to Offset(0f, 1f), RemoteKey.LEFT to Offset(-1f, 0f), RemoteKey.RIGHT to Offset(1f, 0f))
            for ((k, d) in dirs) {
                val col = if (pressed == k) Color.White else Nci.Ice.copy(alpha = 0.85f)
                val a = r * 0.09f
                val pc = Offset(c.x + d.x * r * 0.70f, c.y + d.y * r * 0.70f)
                val px = -d.y; val py = d.x
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(pc.x - d.x * a * 0.8f + px * a * 1.5f, pc.y - d.y * a * 0.8f + py * a * 1.5f)
                    lineTo(pc.x + d.x * a * 1.2f, pc.y + d.y * a * 1.2f)
                    lineTo(pc.x - d.x * a * 0.8f - px * a * 1.5f, pc.y - d.y * a * 0.8f - py * a * 1.5f)
                }
                drawPath(path, col, style = Stroke(width = r * 0.045f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
            val okPressed = pressed == RemoteKey.OK
            drawCircle(Brush.radialGradient(listOf(if (okPressed) Nci.Ice else Nci.Sky, Nci.Electric), c, r * 0.36f), r * 0.34f)
            drawCircle(Color.White.copy(alpha = 0.35f), r * 0.34f, style = Stroke(1.5f))
        }
        Box(
            Modifier.fillMaxSize().semantics { contentDescription = com.nciautomation.tvcontrol.ui.i18n.I18n.tr("Cruceta de navegación") }.pointerInput(Unit) {
                val w = this.size.width.toFloat(); val h = this.size.height.toFloat()
                detectTapGestures(onPress = { o ->
                    val key = zone(o, Offset(w / 2f, h / 2f), w / 2f)
                    tick()
                    pressed = key; onKey(key)
                    val rep = if (key != RemoteKey.OK) scope.launch { delay(450); while (true) { onKey(key); tick(); delay(110) } } else null
                    tryAwaitRelease(); rep?.cancel(); pressed = null
                })
            },
        )
        Text("OK", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = 1.sp)
    }
}

private fun zone(p: Offset, c: Offset, r: Float): RemoteKey {
    val dx = p.x - c.x; val dy = p.y - c.y
    if (hypot(dx, dy) < r * 0.40f) return RemoteKey.OK
    return if (abs(dx) > abs(dy)) { if (dx > 0) RemoteKey.RIGHT else RemoteKey.LEFT } else { if (dy > 0) RemoteKey.DOWN else RemoteKey.UP }
}

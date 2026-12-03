package com.nciautomation.tvcontrol.ui.screens

import android.content.ActivityNotFoundException
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import com.nciautomation.tvcontrol.ui.i18n.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nciautomation.tvcontrol.ui.MainViewModel
import com.nciautomation.tvcontrol.ui.theme.Nci
import com.nciautomation.tvcontrol.update.UpdateChecker
import com.nciautomation.tvcontrol.update.UpdateState
import kotlin.math.roundToInt

/**
 * Deslizador propio: pista con degradado aurora, perilla luminosa que crece al tocarla,
 * respuesta inmediata en cualquier punto de la pista y vibración en cada paso.
 */
@Composable
fun NciSlider(
    value: Float,
    onChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    onDone: () -> Unit = {},
    description: String = "",
) {
    val tick = rememberTick()
    var active by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(if (active) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 600f), label = "thumb")
    val cur by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val frac = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    Box(
        modifier.height(40.dp).semantics { contentDescription = com.nciautomation.tvcontrol.ui.i18n.I18n.tr(description) }.pointerInput(range, steps) {
            fun valueAt(x: Float): Float {
                val f = ((x - 14.dp.toPx()) / (size.width - 28.dp.toPx())).coerceIn(0f, 1f)
                var v = range.start + f * (range.endInclusive - range.start)
                if (steps > 0) {
                    val st = (range.endInclusive - range.start) / (steps + 1)
                    v = range.start + ((v - range.start) / st).roundToInt() * st
                }
                return v
            }
            awaitEachGesture {
                val d = awaitFirstDown()
                active = true
                var last = valueAt(d.position.x)
                if (last != cur) { change(last); if (steps > 0) tick() }
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull() ?: break
                    if (!c.pressed) break
                    c.consume()
                    val v = valueAt(c.position.x)
                    if (v != last) { last = v; change(v); if (steps > 0) tick() }
                }
                active = false
                done()
            }
        },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.fillMaxWidth().height(40.dp)) {
            val pad = 14.dp.toPx()
            val h = 6.dp.toPx()
            val y = size.height / 2
            val w = size.width - pad * 2
            drawRoundRect(Nci.Line, Offset(pad, y - h / 2), Size(w, h), CornerRadius(h))
            if (frac > 0f) drawRoundRect(
                Brush.horizontalGradient(listOf(Nci.Electric, Nci.Violet, Nci.Cyan), startX = pad, endX = pad + w),
                Offset(pad, y - h / 2), Size(w * frac, h), CornerRadius(h),
            )
            val cx = pad + w * frac
            drawCircle(Brush.radialGradient(listOf(Nci.Electric.copy(alpha = 0.45f * (0.4f + grow)), Color.Transparent), Offset(cx, y), 26.dp.toPx()), 26.dp.toPx(), Offset(cx, y))
            drawCircle(Color.White, (9f + 3f * grow) * density, Offset(cx, y))
            drawCircle(Nci.Electric, (4f + 1f * grow) * density, Offset(cx, y))
        }
    }
}

/** Fila de ajuste con título, valor legible y deslizador. */
@Composable
fun SliderSetting(title: String, valueLabel: String, hint: String?, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = Nci.Pearl, fontSize = 14.sp)
            Text(valueLabel, color = Nci.Ice, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        hint?.let { Text(it, color = Nci.Subtle, fontSize = 11.sp) }
        NciSlider(value, onChange, range, Modifier.fillMaxWidth(), steps = steps, description = title)
    }
}

fun speedLabel(v: Float, normal: Float): String {
    val r = v / normal
    return when {
        r < 0.7f -> "Lenta"
        r < 0.92f -> "Suave"
        r <= 1.1f -> "Normal"
        r <= 1.45f -> "Rápida"
        else -> "Muy rápida"
    } + " · ${"%.1f".format(r)}×"
}

/** Tarjeta de sensibilidad del touchpad y del joystick (Más › Sensibilidad). */
@Composable
fun SensitivityCard(vm: MainViewModel) {
    val ui by vm.ui.collectAsState()
    GlassCard {
        SectionTitle("Sensibilidad")
        SliderSetting("Velocidad del cursor", speedLabel(ui.sensitivity, 1.6f), "Touchpad: cuánto se mueve el puntero de la TV", ui.sensitivity, 0.6f..3.5f) { v -> vm.updatePrefs { it.copy(sensitivity = v) } }
        SettingSwitch("Aceleración inteligente", "Lento = preciso · rápido = cruza la pantalla", ui.pointerAccel) { v -> vm.updatePrefs { it.copy(pointerAccel = v) } }
        SliderSetting("Velocidad de desplazamiento", speedLabel(ui.scrollSpeed, 1f), "Dos dedos, riel y doble toque y arrastrar", ui.scrollSpeed, 0.4f..2.5f) { v -> vm.updatePrefs { it.copy(scrollSpeed = v) } }
        SliderSetting("Velocidad del joystick", speedLabel(ui.joystickSpeed, 1f), "Rapidez con que se repite la dirección al mantenerlo", ui.joystickSpeed, 0.5f..2.2f) { v -> vm.updatePrefs { it.copy(joystickSpeed = v) } }
        Spacer(Modifier.height(4.dp))
        GhostButton("Restablecer valores", { vm.updatePrefs { it.copy(sensitivity = 1.6f, pointerAccel = true, scrollSpeed = 1f, joystickSpeed = 1f) } })
    }
}

/** Tarjeta Más › Aplicación: versión, buscar actualizaciones, video de bienvenida. */
@Composable
fun AppCard(vm: MainViewModel) {
    val ui by vm.ui.collectAsState()
    val st by vm.updates.state.collectAsState()
    GlassCard {
        SectionTitle("Aplicación")
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("NCI TV Control ${vm.updates.currentVersion}", color = Nci.Pearl, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    when (val s = st) {
                        UpdateState.Checking -> "Buscando actualizaciones…"
                        UpdateState.UpToDate -> "Tienes la última versión"
                        is UpdateState.Available -> "Nueva versión ${s.release.version} disponible"
                        is UpdateState.Downloading -> "Descargando ${(s.progress * 100).toInt()} %"
                        is UpdateState.ReadyToInstall -> "Lista para instalar"
                        is UpdateState.Error -> s.message
                        UpdateState.Idle -> "Se comprueba sola al abrir la app"
                    },
                    color = when (st) { is UpdateState.Available, is UpdateState.ReadyToInstall -> Nci.Ok; is UpdateState.Error -> Nci.Warn; else -> Nci.Subtle },
                    fontSize = 12.sp,
                )
            }
            if (st is UpdateState.Available || st is UpdateState.ReadyToInstall || st is UpdateState.Downloading) PrimaryButton("Ver", vm.updates::show)
            else GhostButton("Buscar", { vm.updates.check(manual = true) }, enabled = st !is UpdateState.Checking)
        }
        SettingSwitch("Video de bienvenida", "Animación de 6 s al abrir la app", ui.showIntro) { v -> vm.updatePrefs { it.copy(showIntro = v) } }
    }
}

/** Hoja de actualización: novedades, descarga con progreso e instalación. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateSheet(vm: MainViewModel) {
    val visible by vm.updates.visible.collectAsState()
    if (!visible) return
    val st by vm.updates.state.collectAsState()
    val ctx = LocalContext.current
    fun install(apk: java.io.File) {
        try {
            if (!vm.updates.canInstall()) ctx.startActivity(vm.updates.installPermissionIntent())
            else ctx.startActivity(vm.updates.installIntent(apk))
        } catch (_: ActivityNotFoundException) {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(UpdateChecker.RELEASES_PAGE)))
        }
    }
    // Ventana centrada (no se cierra por accidente mientras se descarga).
    val busy = st is UpdateState.Downloading
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { if (!busy) vm.updates.hide() },
        properties = androidx.compose.ui.window.DialogProperties(dismissOnBackPress = !busy, dismissOnClickOutside = !busy),
    ) {
      Box(Modifier.fillMaxWidth().heightIn(max = 560.dp).clip(RoundedCornerShape(28.dp)).background(Nci.Surface)) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(54.dp).clip(RoundedCornerShape(16.dp)).background(Nci.Oled), contentAlignment = Alignment.Center) {
                    com.nciautomation.tvcontrol.ui.theme.NciMark(size = 40.dp)
                }
                Column {
                    Text("Nueva versión", color = Nci.Subtle, fontSize = 11.sp, letterSpacing = 1.4.sp)
                    val v = when (val s = st) {
                        is UpdateState.Available -> s.release.version; is UpdateState.Downloading -> s.release.version
                        is UpdateState.ReadyToInstall -> s.release.version; is UpdateState.Error -> s.release?.version; else -> null
                    }
                    Text(v?.let { "NCI TV Control $it" } ?: "NCI TV Control", color = Nci.Pearl, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Instalada: ${vm.updates.currentVersion}", color = Nci.Subtle, fontSize = 12.sp)
                }
            }
            val notes = when (val s = st) { is UpdateState.Available -> s.release.notes; is UpdateState.Downloading -> s.release.notes; is UpdateState.ReadyToInstall -> s.release.notes; else -> "" }
            if (notes.isNotBlank()) GlassCard(Modifier.weight(1f, fill = false)) {
                SectionTitle("Novedades")
                Spacer(Modifier.height(6.dp))
                // Solo las novedades se desplazan: los botones quedan siempre a la vista.
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(UpdateChecker.plainNotes(notes), color = Nci.Pearl.copy(alpha = 0.85f), fontSize = 13.sp, lineHeight = 19.sp)
                }
            }
            AnimatedContent(st, transitionSpec = { fadeIn().togetherWith(fadeOut()) }, contentKey = { it::class }, label = "upd") { s ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (s) {
                        is UpdateState.Available -> {
                            PrimaryButton("Descargar e instalar", vm.updates::download, Modifier.fillMaxWidth())
                            GhostButton("Cerrar", vm.updates::later, Modifier.fillMaxWidth())
                        }
                        is UpdateState.Downloading -> {
                            Text("Descargando… ${(s.progress * 100).toInt()} %", color = Nci.Ice, fontSize = 13.sp)
                            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(Nci.Line)) {
                                Box(Modifier.fillMaxWidth(s.progress.coerceIn(0.02f, 1f)).fillMaxHeight().clip(RoundedCornerShape(50)).background(Nci.AuroraBrush))
                            }
                        }
                        is UpdateState.ReadyToInstall -> {
                            // Se re-evalúa al volver de Ajustes (el permiso se concede fuera de la app).
                            var allowed by remember { mutableStateOf(vm.updates.canInstall()) }
                            LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(700); allowed = vm.updates.canInstall() } }
                            if (!allowed) Text(
                                "Android pedirá permitir instalaciones de «NCI TV Control» una sola vez. Actívalo y vuelve aquí.",
                                color = Nci.Warn, fontSize = 12.sp, lineHeight = 17.sp,
                            )
                            PrimaryButton(if (allowed) "Instalar ahora" else "Permitir e instalar", { install(s.apk) }, Modifier.fillMaxWidth())
                            Text("Tus televisores y ajustes se conservan.", color = Nci.Subtle, fontSize = 12.sp)
                        }
                        is UpdateState.Error -> {
                            Text(s.message, color = Nci.Danger, fontSize = 13.sp)
                            if (s.release != null) PrimaryButton("Reintentar", vm.updates::download, Modifier.fillMaxWidth())
                            GhostButton("Cerrar", vm.updates::hide, Modifier.fillMaxWidth())
                        }
                        UpdateState.Checking -> Text("Buscando…", color = Nci.Subtle)
                        UpdateState.UpToDate -> {
                            Text("Ya tienes la última versión.", color = Nci.Ok)
                            GhostButton("Cerrar", vm.updates::hide, Modifier.fillMaxWidth())
                        }
                        UpdateState.Idle -> GhostButton("Cerrar", vm.updates::hide, Modifier.fillMaxWidth())
                    }
                }
            }
        }
      }
    }
}

// ---------------------------------------------------------------- idioma, pantalla y apagado de la TV (v0.4.0)

/** Más › Idioma: automático (el del teléfono), español o inglés. */
@Composable
fun LanguageCard(vm: MainViewModel) {
    val ui by vm.ui.collectAsState()
    GlassCard {
        SectionTitle("Idioma")
        Spacer(Modifier.height(8.dp))
        val prefs = com.nciautomation.tvcontrol.ui.i18n.LanguagePref.entries
        SegmentedTabs(listOf("Auto", "Español", "English"), prefs.indexOf(ui.language), onSelect = { i -> vm.updatePrefs { it.copy(language = prefs[i]) } })
        if (ui.language == com.nciautomation.tvcontrol.ui.i18n.LanguagePref.AUTO) {
            Spacer(Modifier.height(6.dp))
            Text("Automático (idioma del teléfono)", color = Nci.Subtle, fontSize = 11.sp)
        }
    }
}

/** Más › Pantalla del teléfono: atenúa tras 5/10/15 min sin tocar y deja que se bloquee a los 20 min. */
@Composable
fun ScreenCard(vm: MainViewModel) {
    val ui by vm.ui.collectAsState()
    val opts = com.nciautomation.tvcontrol.data.DIM_OPTIONS
    GlassCard {
        SectionTitle("Pantalla del teléfono")
        Spacer(Modifier.height(2.dp))
        Text(
            "Con la app abierta, baja el brillo tras un rato sin tocar. El teléfono se bloquea a los 20 min sin actividad.",
            color = Nci.Subtle, fontSize = 11.sp,
        )
        Spacer(Modifier.height(10.dp))
        Text("Atenuar la pantalla", color = Nci.Pearl, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        SegmentedTabs(opts.map { if (it == 0) "Nunca" else "$it min" }, opts.indexOf(ui.dimMinutes).coerceAtLeast(0), onSelect = { i -> vm.updatePrefs { it.copy(dimMinutes = opts[i]) } })
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Bloqueo del teléfono", Modifier.weight(1f), color = Nci.Pearl, fontSize = 14.sp)
            Text("A los 20 min sin actividad", color = Nci.Ice, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

private val SLEEP_PRESETS = listOf(15, 30, 45, 60, 120)
private fun presetLabel(m: Int) = if (m >= 60) "${m / 60} h" else "$m min"

/** Más › Apagado automático de la TV: por inactividad o por temporizador. */
@Composable
fun SleepCard(vm: MainViewModel, canPowerOff: Boolean) {
    val sleep by vm.sleep.collectAsState()
    val ctx = LocalContext.current
    var mode by remember { mutableIntStateOf(if (sleep.mode == com.nciautomation.tvcontrol.data.SleepMode.TIMER) 1 else 0) }
    var preset by remember { mutableIntStateOf(SLEEP_PRESETS.indexOf(sleep.minutes).takeIf { it >= 0 } ?: 1) }
    LaunchedEffect(Unit) { while (true) { vm.refreshSleep(); kotlinx.coroutines.delay(15_000) } }
    GlassCard {
        SectionTitle("Apagado automático de la TV")
        Spacer(Modifier.height(2.dp))
        if (!canPowerOff) {
            Text("Esta TV no se puede apagar por red.", color = Nci.Subtle, fontSize = 12.sp)
            return@GlassCard
        }
        Text("La TV se apagará aunque cierres la app. Necesita que el teléfono siga en el mismo Wi-Fi.", color = Nci.Subtle, fontSize = 11.sp)
        Spacer(Modifier.height(10.dp))
        SegmentedTabs(listOf("Por inactividad", "Temporizador"), mode, onSelect = { mode = it })
        Spacer(Modifier.height(8.dp))
        Text(if (mode == 0) "Apagar la TV tras no usar el control durante…" else "Apagar la TV en…", color = Nci.Pearl, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        SegmentedTabs(SLEEP_PRESETS.map(::presetLabel), preset, onSelect = { preset = it })
        Spacer(Modifier.height(10.dp))
        if (sleep.mode != com.nciautomation.tvcontrol.data.SleepMode.OFF) {
            val at = remember(sleep.dueAtMs) { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(sleep.dueAtMs)) }
            Text("Se apagará a las $at", color = Nci.Ok, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Programar", {
                vm.startSleep(if (mode == 0) com.nciautomation.tvcontrol.data.SleepMode.IDLE else com.nciautomation.tvcontrol.data.SleepMode.TIMER, SLEEP_PRESETS[preset])
            })
            if (sleep.mode != com.nciautomation.tvcontrol.data.SleepMode.OFF) GhostButton("Cancelar apagado", vm::cancelSleep)
        }
        if (!vm.canExactAlarms()) {
            Spacer(Modifier.height(8.dp))
            Text("Para que apague a la hora exacta, permite «Alarmas y recordatorios». Sin eso puede tardar unos minutos más.", color = Nci.Subtle, fontSize = 11.sp)
            Spacer(Modifier.height(6.dp))
            GhostButton("Permitir alarmas exactas", {
                runCatching {
                    ctx.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:" + ctx.packageName))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            })
        }
    }
}

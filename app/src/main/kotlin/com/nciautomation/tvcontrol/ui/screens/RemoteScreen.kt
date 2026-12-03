package com.nciautomation.tvcontrol.ui.screens

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import com.nciautomation.tvcontrol.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.nciautomation.tvcontrol.core.*
import com.nciautomation.tvcontrol.data.ControlStyle
import com.nciautomation.tvcontrol.ui.MainViewModel
import com.nciautomation.tvcontrol.ui.Shortcut
import com.nciautomation.tvcontrol.ui.theme.Nci

private val TABS = listOf(NciIcon.Remote to "Control", NciIcon.Touch to "Touchpad", NciIcon.Grid to "Apps", NciIcon.Sliders to "Más")

@Composable
fun RemoteScreen(vm: MainViewModel, tv: SavedTv?) {
    val conn by vm.conn.collectAsState()
    val ui by vm.ui.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var everConnected by remember { mutableStateOf(false) }
    if (conn == ConnectionState.Connected) everConnected = true

    CompositionLocalProvider(LocalHapticsEnabled provides ui.haptics) {
        Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Column(Modifier.fillMaxSize()) {
                Header(vm, tv, conn)
                ReconnectBanner(conn)
                NowPlaying(vm) { tab = 2 }
                AnimatedContent(
                    tab, Modifier.weight(1f).fillMaxWidth(),
                    transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (slideInHorizontally(spring(stiffness = Spring.StiffnessMediumLow)) { it / 5 * dir } + fadeIn(tween(180)))
                            .togetherWith(slideOutHorizontally(tween(160)) { -it / 5 * dir } + fadeOut(tween(120)))
                    },
                    label = "tab",
                ) { t ->
                    when (t) {
                        0 -> ControlTab(vm)
                        1 -> TouchpadTab(vm)
                        2 -> AppsTab(vm)
                        else -> MoreTab(vm, tv)
                    }
                }
                val kbOpen by vm.keyboardVisible.collectAsState()
                if (kbOpen) LiveKeyboard(vm)
                else BottomDock(TABS, tab, { tab = it }, Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            }
            // Pantalla completa solo para la primera conexión o vinculación; las caídas posteriores
            // se recuperan solas con el aviso no bloqueante.
            val blocking = when (conn) {
                ConnectionState.PairingRequired, is ConnectionState.PinRequired -> true
                ConnectionState.Connecting, is ConnectionState.Failed, ConnectionState.Disconnected -> !everConnected
                else -> false
            }
            AnimatedVisibility(blocking, enter = fadeIn(), exit = fadeOut()) { ConnectionOverlay(conn, tv, vm) }
        }
    }
}

@Composable
private fun Header(vm: MainViewModel, tv: SavedTv?, conn: ConnectionState) {
    val latency by vm.latency.collectAsState()
    val online by vm.online.collectAsState()
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        IconKey(NciIcon.ChevLeft, vm::back, size = 44.dp, description = "Volver")
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(tv?.customName ?: "Televisor", fontWeight = FontWeight.Bold, fontSize = 19.sp, color = Nci.Pearl, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    !online -> StatusPill("Sin Wi-Fi", Nci.Danger)
                    conn == ConnectionState.Connected -> StatusPill("En vivo" + (latency?.let { " · $it ms" } ?: ""), Nci.Ok, pulse = true)
                    conn is ConnectionState.Reconnecting -> StatusPill("Reconectando", Nci.Warn, pulse = true)
                    conn == ConnectionState.Connecting -> StatusPill("Conectando", Nci.Warn, pulse = true)
                    conn == ConnectionState.PairingRequired || conn is ConnectionState.PinRequired -> StatusPill("Vinculando", Nci.Warn, pulse = true)
                    conn is ConnectionState.Failed -> StatusPill("Sin conexión", Nci.Danger)
                    else -> StatusPill("Desconectado", Nci.Subtle)
                }
                tv?.let { Text(it.brand.label, color = brandColor(it.brand), fontSize = 11.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
        val features by vm.features.collectAsState()
        if (Feature.POWER_OFF in features) IconKey(NciIcon.Power, vm::powerOff, size = 44.dp, tint = Nci.Danger, description = "Apagar")
    }
}

/** Aviso fino y animado mientras la conexión se recupera sola. No bloquea el control. */
@Composable
private fun ReconnectBanner(conn: ConnectionState) {
    AnimatedVisibility(conn is ConnectionState.Reconnecting, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        val r = conn as? ConnectionState.Reconnecting
        val t = rememberInfiniteTransition(label = "rb")
        val x by t.animateFloat(-0.3f, 1.3f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "x")
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp).fillMaxWidth().glass(RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 9.dp)) {
            Text(
                (r?.reason ?: "Reconectando") + if ((r?.attempt ?: 0) > 1) " · intento ${r?.attempt}" else "",
                color = Nci.Warn, fontSize = 12.sp, fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(6.dp))
            BoxWithConstraints(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50)).background(Nci.Line)) {
                Box(Modifier.offset(x = maxWidth * x).width(maxWidth * 0.3f).fillMaxHeight().background(Brush.horizontalGradient(listOf(Color.Transparent, Nci.Warn, Color.Transparent))))
            }
        }
    }
}

/**
 * «En pantalla» con datos reales del dispositivo:
 *  - Reproduciendo / En pausa / Cargando solo cuando el propio dispositivo lo informa (Cast, Roku).
 *  - LG, Samsung, Android TV y Fire TV no exponen el estado de reproducción de las apps de streaming:
 *    ahí solo se muestra «Abierta en la TV» (sin ecualizador ni «reproduciendo»), que sí es cierto.
 *  - TV en reposo → aviso de pantalla apagada. Nada abierto → no se muestra.
 */
@Composable
private fun NowPlaying(vm: MainViewModel, onOpenApps: () -> Unit) {
    val fg by vm.foreground.collectAsState()
    val apps by vm.apps.collectAsState()
    val np by vm.nowPlaying.collectAsState()
    val screenOn by vm.screenOn.collectAsState()
    val app = fg?.let { id -> apps.firstOrNull { it.id == id } }
    val asleep = screenOn == false
    val visible = asleep || app != null || np != null
    AnimatedVisibility(visible, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        val state = if (asleep) null else np?.state
        val label = when {
            asleep -> "TV EN REPOSO"
            state == PlayState.PLAYING -> "REPRODUCIENDO"
            state == PlayState.PAUSED -> "EN PAUSA"
            state == PlayState.BUFFERING -> "CARGANDO"
            else -> "ABIERTA EN LA TV"
        }
        val title = when {
            asleep -> "Pantalla apagada"
            !np?.title.isNullOrBlank() -> np?.title!!
            else -> app?.title ?: np?.subtitle ?: ""
        }
        val sub = if (!asleep && !np?.title.isNullOrBlank()) (np?.subtitle ?: app?.title) else null
        Row(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp).fillMaxWidth().glass(RoundedCornerShape(20.dp)).tap(onOpenApps).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (app != null && !asleep) AppIcon(app, vm, 38.dp)
            else Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Nci.Subtle.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                NciIconView(if (asleep) NciIcon.Power else NciIcon.Play, Nci.Subtle, size = 18.dp)
            }
            Column(Modifier.weight(1f)) {
                Text(label, color = Nci.Subtle, fontSize = 9.5.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold)
                Text(title, color = Nci.Pearl, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub != null) Text(sub, color = Nci.Subtle, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            when (state) {
                PlayState.PLAYING -> Equalizer()
                PlayState.PAUSED -> NciIconView(NciIcon.Pause, Nci.Subtle, size = 18.dp)
                PlayState.BUFFERING -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Nci.Subtle)
                else -> Unit
            }
            Spacer(Modifier.width(6.dp))
        }
    }
}

@Composable
private fun Equalizer() {
    val t = rememberInfiniteTransition(label = "eq")
    Row(Modifier.height(16.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        listOf(520, 680, 430).forEachIndexed { i, d ->
            val h by t.animateFloat(0.3f, 1f, infiniteRepeatable(tween(d, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "b$i")
            Box(Modifier.width(3.dp).fillMaxHeight(h).clip(RoundedCornerShape(50)).background(Nci.AuroraBrush))
        }
    }
}

/** Teclado en vivo: lo que se escribe aparece en la TV al instante; «Enter/Buscar» lo envía y cierra el teclado. */
@Composable
private fun LiveKeyboard(vm: MainViewModel) {
    val text by vm.keyboardText.collectAsState()
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val kb = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus(); kb?.show() }
    Row(
        Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth()
            .clip(RoundedCornerShape(22.dp)).background(Nci.Oled).glass(RoundedCornerShape(22.dp), strong = true).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            text, vm::onKeyboardText,
            Modifier.weight(1f).focusRequester(focus),
            label = { Text("Escribir en la TV") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
            keyboardActions = KeyboardActions(onSearch = { vm.submitKeyboard(); kb?.hide() }, onDone = { vm.submitKeyboard(); kb?.hide() }, onSend = { vm.submitKeyboard(); kb?.hide() }),
        )
        Box(Modifier.size(44.dp).clip(CircleShape).tap({ vm.closeKeyboard(); kb?.hide() }), contentAlignment = Alignment.Center) {
            Text("✕", color = Nci.Subtle, fontSize = 18.sp)
        }
    }
}

// ---------------------------------------------------------------- conexión / vinculación

@Composable
private fun ConnectionOverlay(conn: ConnectionState, tv: SavedTv?, vm: MainViewModel) {
    Box(Modifier.fillMaxSize().background(Nci.Oled.copy(alpha = 0.94f)).clickable(enabled = false) {}, contentAlignment = Alignment.Center) {
        GlassCard(Modifier.padding(24.dp), strong = true) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (conn) {
                    is ConnectionState.Failed -> {
                        Text("No se pudo conectar", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Nci.Pearl)
                        Text(conn.reason, color = Nci.Danger, fontSize = 13.sp, textAlign = TextAlign.Center)
                        Text(tvHint(tv), color = Nci.Subtle, fontSize = 13.sp, lineHeight = 19.sp, textAlign = TextAlign.Center)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PrimaryButton("Reintentar", vm::retry)
                            GhostButton("Volver", vm::back)
                        }
                        if (tv?.mac != null) GhostButton("Encender por Wi-Fi", { vm.wake(tv) })
                    }
                    ConnectionState.PairingRequired -> {
                        Radar(size = 130.dp)
                        Text("Acepta en tu televisor", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Nci.Pearl)
                        Text("Verás un aviso en la pantalla de la TV. Elige «Permitir» o «Sí» con el control original.", color = Nci.Subtle, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
                        GhostButton("Cancelar", vm::back)
                    }
                    is ConnectionState.PinRequired -> PinEntry(conn, vm)
                    else -> {
                        Radar(size = 130.dp)
                        Text("Conectando…", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Nci.Pearl)
                        tv?.let { Text("${it.brand.label} · ${it.ip}", color = Nci.Subtle, fontSize = 12.sp) }
                        GhostButton("Cancelar", vm::back)
                    }
                }
            }
        }
    }
}

private fun tvHint(tv: SavedTv?): String = when (tv?.brand) {
    TvBrand.ROKU -> "En el Roku: Configuración › Sistema › Configuración avanzada › Control por apps móviles › Activado."
    TvBrand.FIRE_TV -> "Comprueba que el Fire TV esté encendido (pulsa una tecla en su control) y en tu mismo Wi-Fi."
    TvBrand.ANDROID_TV, TvBrand.SONY -> "Comprueba que el dispositivo esté encendido y en tu mismo Wi-Fi."
    else -> "Comprueba que la TV esté encendida y en la misma red Wi-Fi."
}

@Composable
private fun PinEntry(s: ConnectionState.PinRequired, vm: MainViewModel) {
    var code by remember { mutableStateOf("") }
    val valid = code.length == s.digits
    Radar(size = 96.dp)
    Text("Escribe el código de la TV", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Nci.Pearl)
    Text("Tu televisor muestra un código de ${s.digits} ${if (s.hexadecimal) "caracteres" else "dígitos"}.", color = Nci.Subtle, fontSize = 14.sp, textAlign = TextAlign.Center)
    // Casillas de código
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(s.digits) { i ->
            val ch = code.getOrNull(i)?.toString() ?: ""
            val focus = i == code.length
            Box(
                Modifier.size(width = 42.dp, height = 52.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (focus) Nci.Electric.copy(alpha = 0.18f) else Nci.SurfaceHi),
                contentAlignment = Alignment.Center,
            ) { Text(ch, color = Nci.Pearl, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
        }
    }
    OutlinedTextField(
        code,
        { v -> code = v.uppercase().filter { if (s.hexadecimal) it in "0123456789ABCDEF" else it.isDigit() }.take(s.digits) },
        singleLine = true, label = { Text("Código") },
        keyboardOptions = KeyboardOptions(
            keyboardType = if (s.hexadecimal) KeyboardType.Ascii else KeyboardType.NumberPassword,
            capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { if (valid) vm.submitPin(code) }),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PrimaryButton("Vincular", { vm.submitPin(code) }, enabled = valid)
        GhostButton("Cancelar", vm::back)
    }
}

// ---------------------------------------------------------------- control

@Composable
private fun ControlTab(vm: MainViewModel) {
    val volume by vm.volume.collectAsState()
    val features by vm.features.collectAsState()
    val ui by vm.ui.collectAsState()
    val shortcuts by vm.shortcuts.collectAsState()
    val active by vm.foreground.collectAsState()
    var numpad by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<Int?>(null) }
    val vol = Feature.VOLUME_STEP in features
    val ch = Feature.CHANNELS in features

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Selector de estilo: botones / joystick
        StyleSwitch(ui.controlStyle) { vm.setControlStyle(it) }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (vol) Rocker("VOL", volume?.let { if (it.second) "×" else "${it.first}" } ?: "–", vm::volumeUp, vm::volumeDown, "Subir volumen", "Bajar volumen")
            AnimatedContent(ui.controlStyle, Modifier.weight(1f), transitionSpec = { (scaleIn(initialScale = 0.9f) + fadeIn()).togetherWith(scaleOut(targetScale = 0.9f) + fadeOut()) }, label = "pad") { s ->
                if (s == ControlStyle.JOYSTICK) Joystick(onKey = vm::key, modifier = Modifier.fillMaxWidth(), speed = ui.joystickSpeed)
                else DPad(onKey = vm::key, modifier = Modifier.fillMaxWidth())
            }
            if (ch) Rocker("CH", "", vm::channelUp, vm::channelDown, "Canal siguiente", "Canal anterior")
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconKey(NciIcon.Back, { vm.key(RemoteKey.BACK) }, description = "Atrás")
            IconKey(NciIcon.Home, { vm.key(RemoteKey.HOME) }, description = "Inicio", accent = true)
            IconKey(NciIcon.Menu, { vm.key(RemoteKey.MENU) }, description = "Menú")
            IconKey(NciIcon.Gear, { vm.key(RemoteKey.SETTINGS) }, description = "Ajustes de la TV")
            if (Feature.MUTE in features) IconKey(if (volume?.second == true) NciIcon.Mute else NciIcon.Volume, vm::toggleMute, description = "Silencio")
        }

        if (Feature.VOLUME_SET in features) VolumeSlider(volume?.first, vm::setVolume)

        // Botones de color = accesos directos a apps de ESTA TV
        if (shortcuts.any { it.app != null } || Feature.COLOR_KEYS in features) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("Accesos directos", Modifier.weight(1f))
                    Text("Mantén pulsado para cambiar", color = Nci.Subtle, fontSize = 11.sp)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    shortcuts.forEach { s -> ColorShortcut(s, vm, active == s.app?.id, Modifier.weight(1f)) { picking = s.slot } }
                }
            }
        }

        if (Feature.MEDIA in features) Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(50)).padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            listOf(
                Triple(NciIcon.Rewind, MediaAction.REWIND, "Retroceder"), Triple(NciIcon.Play, MediaAction.PLAY, "Reproducir"),
                Triple(NciIcon.Pause, MediaAction.PAUSE, "Pausar"), Triple(NciIcon.Stop, MediaAction.STOP, "Detener"),
                Triple(NciIcon.Forward, MediaAction.FAST_FORWARD, "Adelantar"),
            ).forEach { (i, a, d) ->
                Box(Modifier.size(52.dp).tap({ vm.media(a) }).semantics { contentDescription = com.nciautomation.tvcontrol.ui.i18n.I18n.tr(d) }, contentAlignment = Alignment.Center) { NciIconView(i, Nci.Pearl, size = 24.dp) }
            }
        }

        if (Feature.NUMPAD in features) {
            GhostButton(if (numpad) "Ocultar teclado numérico" else "Teclado numérico", { numpad = !numpad })
            AnimatedVisibility(numpad, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                GlassCard {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9)).forEach { r ->
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { r.forEach { n -> NumKey(n, vm) } }
                        }
                        NumKey(0, vm)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    picking?.let { slot -> ShortcutPicker(slot, vm) { picking = null } }
}

@Composable
private fun StyleSwitch(style: ControlStyle, onChange: (ControlStyle) -> Unit) {
    Row(Modifier.glass(RoundedCornerShape(50)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(ControlStyle.BUTTONS to ("Botones" to NciIcon.Remote), ControlStyle.JOYSTICK to ("Joystick" to NciIcon.Joystick)).forEach { (s, p) ->
            val sel = s == style
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(if (sel) Nci.AuroraBrush else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)))
                    .tap({ onChange(s) }).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                NciIconView(p.second, if (sel) Color.White else Nci.Subtle, size = 16.dp)
                Text(p.first, color = if (sel) Color.White else Nci.Subtle, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun VolumeSlider(level: Int?, onSet: (Int) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val v = drag ?: (level ?: 0).toFloat()
    Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        NciIconView(NciIcon.Volume, Nci.Subtle, size = 18.dp)
        // El volumen se envía mientras se arrastra (máx. cada ~120 ms) para oírlo cambiar en tiempo real.
        var lastSent by remember { mutableLongStateOf(0L) }
        NciSlider(
            v, { x -> drag = x; val now = System.currentTimeMillis(); if (now - lastSent > 120) { lastSent = now; onSet(x.roundToInt()) } },
            0f..100f, Modifier.weight(1f),
            onDone = { drag?.let { onSet(it.roundToInt()) }; drag = null }, description = "Volumen",
        )
        Text("${v.toInt()}", color = Nci.Ice, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(28.dp), textAlign = TextAlign.End)
    }
}

@Composable
private fun ColorShortcut(s: Shortcut, vm: MainViewModel, active: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val color = Nci.KeyColors[s.slot]
    val key = listOf(RemoteKey.RED, RemoteKey.GREEN, RemoteKey.YELLOW, RemoteKey.BLUE)[s.slot]
    val app = s.app
    Column(
        modifier.clip(RoundedCornerShape(20.dp))
            .background(Brush.verticalGradient(listOf(color.copy(alpha = if (active) 0.32f else 0.18f), color.copy(alpha = 0.05f))))
            .tap({ if (app != null) vm.launch(app) else vm.key(key) }, onLongClick = onPick)
            .padding(vertical = 10.dp)
            .semantics { contentDescription = app?.let { "Abrir ${it.title}" } ?: "Tecla de color" },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.width(26.dp).height(4.dp).clip(RoundedCornerShape(50)).background(color))
        if (app != null) {
            AppIcon(app, vm, 44.dp, active)
            Text(app.title, color = Nci.Pearl, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
        } else {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
                NciIconView(NciIcon.Plus, color, size = 20.dp)
            }
            Text("Asignar", color = Nci.Subtle, fontSize = 10.5.sp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShortcutPicker(slot: Int, vm: MainViewModel, onDismiss: () -> Unit) {
    val apps by vm.apps.collectAsState()
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Nci.Surface) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(14.dp).clip(CircleShape).background(Nci.KeyColors[slot]))
                Text("Botón ${listOf("rojo", "verde", "amarillo", "azul")[slot]}", color = Nci.Pearl, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Text("Elige la app que abrirá este botón en esta TV.", color = Nci.Subtle, fontSize = 13.sp)
            LazyVerticalGrid(GridCells.Fixed(4), Modifier.heightIn(max = 420.dp)) {
                items(apps, key = { it.id }) { a ->
                    Column(
                        Modifier.tap({ vm.setShortcut(slot, a); onDismiss() }).padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AppIcon(a, vm, 54.dp)
                        Text(a.title, color = Nci.Pearl, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            GhostButton("Usar como tecla de color de la TV", { vm.setShortcut(slot, null); onDismiss() }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun NumKey(n: Int, vm: MainViewModel) {
    Box(Modifier.size(58.dp).tap({ vm.key(RemoteKey.valueOf("D$n")) }).glass(CircleShape), contentAlignment = Alignment.Center) {
        Text("$n", color = Nci.Pearl, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    }
}

// ---------------------------------------------------------------- touchpad

@Composable
private fun TouchpadTab(vm: MainViewModel) {
    val ui by vm.ui.collectAsState()
    val features by vm.features.collectAsState()
    val pointer = Feature.POINTER in features
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TouchpadSurface(
            pointer = pointer, naturalScroll = ui.naturalScroll, sensitivity = ui.sensitivity,
            acceleration = ui.pointerAccel, scrollSpeed = ui.scrollSpeed,
            onMove = vm::movePointer, onClick = vm::click, onScroll = { vm.scroll(if (pointer) it * 3 else it) }, onKey = vm::key,
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            // dy > 0 = subir la pantalla; dy < 0 = bajar (sentido unificado y corregido)
            GhostButton("▲  Subir", { vm.scroll(if (pointer) 40 else 1) }, Modifier.weight(1f))
            PrimaryButton(if (pointer) "Clic" else "OK", vm::click, Modifier.weight(1f))
            GhostButton("▼  Bajar", { vm.scroll(if (pointer) -40 else -1) }, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconKey(NciIcon.Back, { vm.key(RemoteKey.BACK) }, size = 48.dp, description = "Atrás")
            IconKey(NciIcon.Home, { vm.key(RemoteKey.HOME) }, size = 48.dp, description = "Inicio")
            IconKey(NciIcon.Menu, { vm.key(RemoteKey.MENU) }, size = 48.dp, description = "Menú")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(104.dp)) {
                Text("VELOCIDAD", color = Nci.Subtle, fontSize = 10.sp, letterSpacing = 2.sp)
                Text(speedLabel(ui.sensitivity, 1.6f).substringBefore(" ·"), color = Nci.Ice, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            NciSlider(ui.sensitivity, { v -> vm.updatePrefs { it.copy(sensitivity = v) } }, 0.6f..3.5f, Modifier.weight(1f), description = "Velocidad del cursor")
        }
        Spacer(Modifier.height(4.dp))
    }
}

// ---------------------------------------------------------------- apps

@Composable
private fun AppsTab(vm: MainViewModel) {
    val apps by vm.apps.collectAsState()
    val favs by vm.favorites.collectAsState()
    val active by vm.foreground.collectAsState()
    val verified by vm.appsVerified.collectAsState()
    val loading by vm.appsLoading.collectAsState()
    var query by remember { mutableStateOf("") }
    var menuFor by remember { mutableStateOf<TvApp?>(null) }
    LaunchedEffect(Unit) { vm.loadApps() } // al abrir la pestaña: lista fresca de la TV
    val filtered = remember(apps, query) { apps.filter { it.title.contains(query, ignoreCase = true) } }
    val favApps = favs.mapNotNull { id -> filtered.firstOrNull { it.id == id } }

    LazyVerticalGrid(
        GridCells.Adaptive(82.dp), Modifier.fillMaxSize().padding(horizontal = 12.dp),
        contentPadding = PaddingValues(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        query, { query = it }, Modifier.weight(1f), singleLine = true,
                        leadingIcon = { NciIconView(NciIcon.Search, Nci.Subtle, size = 18.dp) },
                        placeholder = { Text("Buscar entre ${apps.size} apps") }, shape = RoundedCornerShape(18.dp),
                    )
                    IconKey(NciIcon.Refresh, vm::loadApps, size = 50.dp, description = "Actualizar apps")
                }
                if (loading && apps.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Nci.Electric, trackColor = Nci.Line)
                if (apps.isNotEmpty()) {
                    if (verified) StatusPill("Instaladas en esta TV · ${apps.size}", Nci.Ok)
                    else Text(
                        "Este dispositivo no comparte su lista de apps por la red. Se muestran las principales y se añaden solas las que abras en la TV.",
                        color = Nci.Warn, fontSize = 12.sp, lineHeight = 17.sp,
                    )
                } else if (!loading) Text("La TV aún no ha informado sus aplicaciones.", color = Nci.Subtle)
            }
        }
        if (favApps.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Favoritas", Modifier.padding(4.dp)) }
            items(favApps, key = { "f_" + it.id }) { a -> AppTile(a, vm, active == a.id, true) { menuFor = a } }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Todas · ${filtered.size}", Modifier.padding(4.dp)) }
        items(filtered, key = { it.id }) { a -> AppTile(a, vm, active == a.id, a.id in favs) { menuFor = a } }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text("Mantén pulsada una app para fijarla o asignarla a un botón de color.", color = Nci.Subtle, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
        }
    }
    menuFor?.let { app -> AppMenu(app, vm, app.id in favs) { menuFor = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppMenu(app: TvApp, vm: MainViewModel, fav: Boolean, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Nci.Surface) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AppIcon(app, vm, 56.dp)
                Text(app.title, color = Nci.Pearl, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            }
            PrimaryButton("Abrir en la TV", { vm.launch(app); onDismiss() }, Modifier.fillMaxWidth())
            GhostButton(if (fav) "Quitar de favoritas" else "Añadir a favoritas", { vm.toggleFavorite(app.id); onDismiss() }, Modifier.fillMaxWidth())
            SectionTitle("Asignar a botón de color")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Nci.KeyColors.forEachIndexed { i, c ->
                    Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp)).background(c.copy(alpha = 0.85f)).tap({ vm.setShortcut(i, app); onDismiss() }))
                }
            }
        }
    }
}

// ---------------------------------------------------------------- más

@Composable
private fun MoreTab(vm: MainViewModel, tv: SavedTv?) {
    val inputs by vm.inputs.collectAsState()
    val caps by vm.caps.collectAsState()
    val info by vm.info.collectAsState()
    val features by vm.features.collectAsState()
    val ui by vm.ui.collectAsState()
    var text by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (Feature.TEXT in features) GlassCard {
            SectionTitle("Teclado")
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Texto para la TV") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (text.isNotEmpty()) { vm.sendText(text); text = "" } }),
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Enviar", { vm.sendText(text); text = "" }, enabled = text.isNotEmpty())
                GhostButton("⌫", vm::deleteChar)
                GhostButton("Enter", vm::enter)
            }
            Spacer(Modifier.height(8.dp))
            GhostButton("Escribir en vivo", vm::openKeyboard)
        }
        if (inputs.isNotEmpty()) GlassCard {
            SectionTitle("Entradas")
            inputs.forEach { i ->
                Row(Modifier.fillMaxWidth().clickable { vm.setInput(i) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    NciIconView(NciIcon.Input, Nci.Subtle, size = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(i.label, Modifier.weight(1f), color = Nci.Pearl)
                    if (i.connected) StatusPill("Con señal", Nci.Ok) else Text("Sin señal", color = Nci.Subtle, fontSize = 12.sp)
                }
            }
        }
        SensitivityCard(vm)
        GlassCard {
            SectionTitle("Preferencias del control")
            Spacer(Modifier.height(4.dp))
            SettingSwitch("Joystick en lugar de botones", "El centro del joystick es OK", ui.controlStyle == ControlStyle.JOYSTICK) {
                vm.setControlStyle(if (it) ControlStyle.JOYSTICK else ControlStyle.BUTTONS)
            }
            SettingSwitch("Desplazamiento natural", "Arrastrar hacia abajo sube la pantalla, como en el teléfono", ui.naturalScroll) { v -> vm.updatePrefs { it.copy(naturalScroll = v) } }
            SettingSwitch("Vibración al pulsar", null, ui.haptics) { v -> vm.updatePrefs { it.copy(haptics = v) } }
        }
        SleepCard(vm, Feature.POWER_OFF in features)
        ScreenCard(vm)
        LanguageCard(vm)
        AppCard(vm)
        GlassCard {
            SectionTitle("Información")
            Spacer(Modifier.height(6.dp))
            listOf(
                "Plataforma" to tv?.brand?.label, "Protocolo" to tv?.protocol?.label,
                "Modelo" to (info?.modelName ?: tv?.model), "Sistema" to info?.productName,
                "Firmware" to info?.firmware, "IP" to tv?.ip, "MAC" to (info?.mac ?: tv?.mac),
            ).forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(k, Modifier.weight(1f), color = Nci.Subtle, fontSize = 13.sp)
                    Text(v ?: "desconocido", color = Nci.Pearl, fontSize = 13.sp, textAlign = TextAlign.End)
                }
            }
            if (Feature.TOAST in features) {
                Spacer(Modifier.height(10.dp))
                GhostButton("Mostrar aviso en la TV", { vm.toast("NCI TV Control conectado") })
            }
        }
        if (caps.isNotEmpty()) GlassCard {
            SectionTitle("Capacidades · estado real")
            Spacer(Modifier.height(6.dp))
            caps.values.sortedBy { it.category }.forEach { c ->
                val col = when (c.state) {
                    CapabilityState.VERIFIED_DIRECT -> Nci.Ok
                    CapabilityState.COMPATIBLE_PENDING_TEST, CapabilityState.EXPERIMENTAL -> Nci.Warn
                    else -> Nci.Danger
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(c.name, color = Nci.Pearl, fontSize = 14.sp)
                        Text(c.category, color = Nci.Subtle, fontSize = 11.sp)
                    }
                    StatusPill(c.state.label.substringBefore(",").substringBefore(" ·"), col)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun SettingSwitch(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Nci.Pearl, fontSize = 14.sp)
            sub?.let { Text(it, color = Nci.Subtle, fontSize = 11.sp) }
        }
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = Nci.Electric, checkedThumbColor = Color.White, uncheckedTrackColor = Nci.SurfaceHi))
    }
}

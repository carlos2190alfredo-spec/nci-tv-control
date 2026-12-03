package com.nciautomation.tvcontrol.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nciautomation.tvcontrol.core.*
import com.nciautomation.tvcontrol.ui.MainViewModel
import com.nciautomation.tvcontrol.ui.theme.Nci
import kotlin.math.roundToInt

@Composable
fun RemoteScreen(vm: MainViewModel, tv: SavedTv?) {
    val conn by vm.conn.collectAsState()
    var tab by remember { mutableIntStateOf(0) }

    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconKey(NciIcon.ChevLeft, vm::back, size = 46.dp, description = "Volver")
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tv?.customName ?: "Televisor", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Nci.Pearl, maxLines = 1)
                    when (conn) {
                        ConnectionState.Connected -> StatusPill("Conectado", Nci.Ok)
                        ConnectionState.Connecting -> StatusPill("Conectando", Nci.Warn, pulse = true)
                        ConnectionState.PairingRequired -> StatusPill("Vinculación requerida", Nci.Warn, pulse = true)
                        ConnectionState.Disconnected -> StatusPill("Desconectado", Nci.Subtle)
                        is ConnectionState.Failed -> StatusPill("Sin conexión", Nci.Danger)
                        else -> StatusPill("Reconectando", Nci.Warn, pulse = true)
                    }
                }
                IconKey(NciIcon.Power, vm::powerOff, size = 46.dp, tint = Nci.Danger, description = "Apagar televisor")
            }
            SegmentedTabs(listOf("Control", "Touchpad", "Apps", "Más"), tab, { tab = it }, Modifier.padding(horizontal = 16.dp))
            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> ControlTab(vm)
                    1 -> TouchpadTab(vm)
                    2 -> AppsTab(vm)
                    else -> MoreTab(vm, tv)
                }
            }
        }
        if (conn != ConnectionState.Connected) ConnectionOverlay(conn, tv, vm)
    }
}

@Composable
private fun ConnectionOverlay(conn: ConnectionState, tv: SavedTv?, vm: MainViewModel) {
    Box(Modifier.fillMaxSize().background(Nci.Oled.copy(alpha = 0.92f)).clickable(enabled = false) {}, contentAlignment = Alignment.Center) {
        GlassCard(Modifier.padding(24.dp), strong = true) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (conn) {
                    is ConnectionState.Failed -> {
                        Text("No se pudo conectar", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Nci.Pearl)
                        Text(conn.reason, color = Nci.Danger, fontSize = 13.sp)
                        Text("Comprueba que la TV esté encendida y en la misma red Wi-Fi.", color = Nci.Subtle, fontSize = 13.sp, lineHeight = 19.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PrimaryButton("Reintentar", vm::retry)
                            GhostButton("Volver", vm::back)
                        }
                        tv?.let { GhostButton("Encender por Wi-Fi", { vm.wake(it) }) }
                    }
                    ConnectionState.PairingRequired -> {
                        Radar(size = 130.dp)
                        Text("Acepta en tu televisor", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Nci.Pearl)
                        Text("Verás un aviso en la pantalla de la TV. Elige «Sí» con el control original.", color = Nci.Subtle, fontSize = 14.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        GhostButton("Cancelar", vm::back)
                    }
                    else -> {
                        Radar(size = 130.dp)
                        Text("Conectando…", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Nci.Pearl)
                        GhostButton("Cancelar", vm::back)
                    }
                }
            }
        }
    }
}

@Composable
private fun ControlTab(vm: MainViewModel) {
    val volume by vm.volume.collectAsState()
    var numpad by remember { mutableStateOf(false) }
    val apps by vm.apps.collectAsState()
    val favs by vm.favorites.collectAsState()
    val active by vm.foreground.collectAsState()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        FavoritesStrip(favs.mapNotNull { id -> apps.firstOrNull { it.id == id } }, active, vm)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Rocker("VOL", volume?.let { if (it.second) "×" else "${it.first}" } ?: "–", vm::volumeUp, vm::volumeDown, "Subir volumen", "Bajar volumen")
            DPad(onKey = vm::key, modifier = Modifier.weight(1f))
            Rocker("CH", "", vm::channelUp, vm::channelDown, "Canal siguiente", "Canal anterior")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconKey(NciIcon.Back, { vm.key(RemoteKey.BACK) }, description = "Atrás")
            IconKey(NciIcon.Home, { vm.key(RemoteKey.HOME) }, description = "Inicio", accent = true)
            IconKey(NciIcon.Menu, { vm.key(RemoteKey.MENU) }, description = "Menú")
            IconKey(NciIcon.Info, { vm.key(RemoteKey.INFO) }, description = "Información")
            IconKey(if (volume?.second == true) NciIcon.Mute else NciIcon.Volume, { vm.setMute(!(volume?.second ?: false)) }, description = "Silencio")
        }
        Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(50)).padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            listOf(
                Triple(NciIcon.Rewind, MediaAction.REWIND, "Retroceder"), Triple(NciIcon.Play, MediaAction.PLAY, "Reproducir"),
                Triple(NciIcon.Pause, MediaAction.PAUSE, "Pausar"), Triple(NciIcon.Stop, MediaAction.STOP, "Detener"),
                Triple(NciIcon.Forward, MediaAction.FAST_FORWARD, "Adelantar"),
            ).forEach { (i, a, d) ->
                Box(Modifier.size(52.dp).tap({ vm.media(a) }), contentAlignment = Alignment.Center) { NciIconView(i, Nci.Pearl, size = 24.dp) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf(RemoteKey.RED to Nci.Danger, RemoteKey.GREEN to Nci.Ok, RemoteKey.YELLOW to Nci.Warn, RemoteKey.BLUE to Nci.Electric).forEach { (k, c) ->
                Box(Modifier.width(64.dp).height(14.dp).tap({ vm.key(k) }).clip(RoundedCornerShape(50)).background(Brush.horizontalGradient(listOf(c.copy(alpha = 0.55f), c))))
            }
        }
        GhostButton(if (numpad) "Ocultar teclado numérico" else "Teclado numérico", { numpad = !numpad })
        if (numpad) {
            GlassCard {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9)).forEach { r ->
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { r.forEach { n -> NumKey(n, vm) } }
                    }
                    NumKey(0, vm)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun NumKey(n: Int, vm: MainViewModel) {
    Box(Modifier.size(58.dp).tap({ vm.key(RemoteKey.valueOf("D$n")) }).glass(CircleShape), contentAlignment = Alignment.Center) {
        Text("$n", color = Nci.Pearl, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun TouchpadTab(vm: MainViewModel) {
    var sens by remember { mutableFloatStateOf(1.6f) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.fillMaxWidth().weight(1f).glass(RoundedCornerShape(30.dp), strong = true)
                .pointerInput(sens) {
                    detectDragGestures(onDragEnd = { touch = null }, onDragCancel = { touch = null }) { change, drag ->
                        change.consume(); touch = change.position
                        vm.movePointer((drag.x * sens).roundToInt(), (drag.y * sens).roundToInt())
                    }
                }
                .pointerInput(Unit) { detectTapGestures(onTap = { vm.click() }, onDoubleTap = { vm.click(); vm.click() }) },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val step = 28.dp.toPx()
                var x = step / 2
                while (x < size.width) { var y = step / 2; while (y < size.height) { drawCircle(Color.White.copy(alpha = 0.07f), 1.6f, Offset(x, y)); y += step }; x += step }
                touch?.let {
                    drawCircle(Brush.radialGradient(listOf(Nci.Electric.copy(alpha = 0.55f), Color.Transparent), it, 90.dp.toPx()), 90.dp.toPx(), it)
                    drawCircle(Nci.Ice, 6.dp.toPx(), it)
                }
            }
            Text("Desliza para mover  ·  toca para elegir", color = Nci.Subtle, fontSize = 13.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            PrimaryButton("Clic", vm::click, Modifier.weight(1f))
            GhostButton("Arriba", { vm.scroll(-40) }, Modifier.weight(1f))
            GhostButton("Abajo", { vm.scroll(40) }, Modifier.weight(1f))
        }
        Text("SENSIBILIDAD", color = Nci.Subtle, fontSize = 10.sp, letterSpacing = 2.sp)
        Slider(
            value = sens, onValueChange = { sens = it }, valueRange = 0.6f..3.5f,
            colors = SliderDefaults.colors(thumbColor = Nci.Ice, activeTrackColor = Nci.Electric, inactiveTrackColor = Nci.Line),
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun AppsTab(vm: MainViewModel) {
    val apps by vm.apps.collectAsState()
    val favs by vm.favorites.collectAsState()
    val active by vm.foreground.collectAsState()
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { while (true) { vm.refreshForeground(); kotlinx.coroutines.delay(5000) } }
    val filtered = apps.filter { it.title.contains(query, ignoreCase = true) }
    val favApps = favs.mapNotNull { id -> filtered.firstOrNull { it.id == id } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (apps.isEmpty()) {
            GlassCard { Text("La TV aún no ha informado sus aplicaciones.", color = Nci.Subtle) }
        } else {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Buscar entre ${apps.size} apps") })
            if (favApps.isNotEmpty()) {
                SectionTitle("Favoritas")
                AppGrid(favApps, vm, active, favs)
            }
            SectionTitle("Todas · ${filtered.size}")
            AppGrid(filtered, vm, active, favs)
            Text("Mantén pulsada una app para fijarla como acceso directo.", color = Nci.Subtle, fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun AppGrid(list: List<TvApp>, vm: MainViewModel, active: String?, favs: List<String>) {
    list.chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { a -> AppTile(a, vm, active == a.id, a.id in favs, Modifier.weight(1f)) }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun MoreTab(vm: MainViewModel, tv: SavedTv?) {
    val inputs by vm.inputs.collectAsState()
    val caps by vm.caps.collectAsState()
    val info by vm.info.collectAsState()
    var text by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        GlassCard {
            SectionTitle("Teclado")
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Texto para la TV") })
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Enviar", { vm.sendText(text); text = "" }, enabled = text.isNotEmpty())
                GhostButton("⌫", vm::deleteChar)
                GhostButton("Enter", vm::enter)
            }
        }
        if (inputs.isNotEmpty()) GlassCard {
            SectionTitle("Entradas")
            inputs.forEach { i ->
                Row(Modifier.fillMaxWidth().clickable { vm.setInput(i) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(i.label, Modifier.weight(1f), color = Nci.Pearl)
                    if (i.connected) StatusPill("Con señal", Nci.Ok) else Text("Sin señal", color = Nci.Subtle, fontSize = 12.sp)
                }
            }
        }
        GlassCard {
            SectionTitle("Información")
            Spacer(Modifier.height(6.dp))
            listOf(
                "Modelo" to (info?.modelName ?: tv?.model), "Sistema" to info?.productName,
                "Firmware" to info?.firmware, "MAC" to (info?.mac ?: tv?.mac),
            ).forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(k, Modifier.weight(1f), color = Nci.Subtle, fontSize = 13.sp)
                    Text(v ?: "desconocido", color = Nci.Pearl, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            GhostButton("Mostrar aviso en la TV", { vm.toast("NCI TV Control conectado") })
        }
        GlassCard {
            SectionTitle("Capacidades · estado real")
            Spacer(Modifier.height(6.dp))
            caps.values.sortedBy { it.category }.forEach { c ->
                val col = when (c.state) {
                    CapabilityState.VERIFIED_DIRECT -> Nci.Ok
                    CapabilityState.COMPATIBLE_PENDING_TEST -> Nci.Warn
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
        Spacer(Modifier.height(12.dp))
    }
}

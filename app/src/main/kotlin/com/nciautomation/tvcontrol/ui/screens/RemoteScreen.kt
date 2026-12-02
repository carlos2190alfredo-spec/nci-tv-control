package com.nciautomation.tvcontrol.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = vm::back) { Text("‹", fontSize = 28.sp, color = Nci.Pearl) }
                Column(Modifier.weight(1f)) {
                    Text(tv?.customName ?: "Televisor", fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = Nci.Pearl)
                    val (label, color) = when (conn) {
                        ConnectionState.Connected -> "Conectado" to Nci.Ok
                        ConnectionState.Connecting -> "Conectando…" to Nci.Warn
                        ConnectionState.PairingRequired -> "Vinculación requerida" to Nci.Warn
                        ConnectionState.Disconnected -> "Desconectado" to Nci.Subtle
                        is ConnectionState.Failed -> "Sin conexión" to Nci.Danger
                    }
                    Text(label, color = color, fontSize = 12.sp)
                }
                KeyButton("⏻", vm::powerOff, tint = Nci.Danger, size = 48.dp, description = "Apagar televisor")
            }
            TabRow(selectedTabIndex = tab, containerColor = Nci.Oled, contentColor = Nci.Electric) {
                listOf("Control", "Touchpad", "Apps", "Más").forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) })
                }
            }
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
    Box(Modifier.fillMaxSize().background(Nci.Oled.copy(alpha = 0.94f)).clickable(enabled = false) {}, contentAlignment = Alignment.Center) {
        Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            when (conn) {
                is ConnectionState.Failed -> {
                    Text("No se pudo conectar", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Nci.Pearl)
                    Text(conn.reason, color = Nci.Subtle)
                    Text("Comprueba que la TV esté encendida y en la misma red Wi-Fi. Si estaba apagada, usa «Encender por Wi-Fi» en el menú del televisor.", color = Nci.Subtle, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PillButton("Reintentar", vm::retry, primary = true)
                        PillButton("Volver", vm::back)
                    }
                    tv?.let { PillButton("Encender por Wi-Fi", { vm.wake(it) }) }
                }
                ConnectionState.PairingRequired -> {
                    CircularProgressIndicator(color = Nci.Electric)
                    Text("Acepta la conexión en tu televisor", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Nci.Pearl)
                    Text("Aparecerá un aviso en la pantalla de la TV. Selecciona «Sí» con el control original.", color = Nci.Subtle)
                    PillButton("Cancelar", vm::back)
                }
                else -> {
                    CircularProgressIndicator(color = Nci.Electric)
                    Text("Conectando…", fontSize = 18.sp, color = Nci.Pearl)
                    PillButton("Cancelar", vm::back)
                }
            }
        }
    }
}

@Composable
private fun ControlTab(vm: MainViewModel) {
    val volume by vm.volume.collectAsState()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyButton("+", vm::volumeUp, size = 60.dp, description = "Subir volumen")
                Text(volume?.let { if (it.second) "Mute" else "${it.first}" } ?: "VOL", color = Nci.Subtle, fontSize = 12.sp)
                KeyButton("−", vm::volumeDown, size = 60.dp, description = "Bajar volumen")
            }
            DPad(onKey = vm::key, size = 220.dp)
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyButton("▲", vm::channelUp, size = 60.dp, description = "Canal siguiente")
                Text("CH", color = Nci.Subtle, fontSize = 12.sp)
                KeyButton("▼", vm::channelDown, size = 60.dp, description = "Canal anterior")
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            KeyButton("⌂", { vm.key(RemoteKey.HOME) }, description = "Inicio")
            KeyButton("↩", { vm.key(RemoteKey.BACK) }, description = "Atrás")
            KeyButton("☰", { vm.key(RemoteKey.MENU) }, description = "Menú")
            KeyButton("i", { vm.key(RemoteKey.INFO) }, description = "Información")
            KeyButton("🔇", { vm.setMute(!(volume?.second ?: false)) }, description = "Silencio")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            KeyButton("⏪", { vm.media(MediaAction.REWIND) }, size = 52.dp, description = "Retroceder")
            KeyButton("▶", { vm.media(MediaAction.PLAY) }, size = 52.dp, description = "Reproducir")
            KeyButton("⏸", { vm.media(MediaAction.PAUSE) }, size = 52.dp, description = "Pausar")
            KeyButton("⏹", { vm.media(MediaAction.STOP) }, size = 52.dp, description = "Detener")
            KeyButton("⏩", { vm.media(MediaAction.FAST_FORWARD) }, size = 52.dp, description = "Adelantar")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf(RemoteKey.RED to Nci.Danger, RemoteKey.GREEN to Nci.Ok, RemoteKey.YELLOW to Nci.Warn, RemoteKey.BLUE to Nci.Electric).forEach { (k, c) ->
                KeyButton("", { vm.key(k) }, size = 40.dp, fill = c, description = "Botón ${k.name.lowercase()}")
            }
        }
        val rows = listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9))
        rows.forEach { r ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                r.forEach { n -> KeyButton("$n", { vm.key(RemoteKey.valueOf("D$n")) }, size = 52.dp) }
            }
        }
        KeyButton("0", { vm.key(RemoteKey.D0) }, size = 52.dp)
    }
}

@Composable
private fun TouchpadTab(vm: MainViewModel) {
    var sens by remember { mutableFloatStateOf(1.6f) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(24.dp)).background(Nci.Surface)
                .border(1.dp, Nci.Line, RoundedCornerShape(24.dp))
                .pointerInput(sens) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        vm.movePointer((drag.x * sens).roundToInt(), (drag.y * sens).roundToInt())
                    }
                }
                .pointerInput(Unit) { detectTapGestures(onTap = { vm.click() }, onDoubleTap = { vm.click(); vm.click() }) },
            contentAlignment = Alignment.Center,
        ) { Text("Desliza para mover · toca para hacer clic", color = Nci.Subtle) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("Clic", vm::click, Modifier.weight(1f), primary = true)
            PillButton("Scroll ▲", { vm.scroll(-40) }, Modifier.weight(1f))
            PillButton("Scroll ▼", { vm.scroll(40) }, Modifier.weight(1f))
        }
        Text("Sensibilidad", color = Nci.Subtle, fontSize = 12.sp)
        Slider(value = sens, onValueChange = { sens = it }, valueRange = 0.6f..3.5f)
    }
}

@Composable
private fun AppsTab(vm: MainViewModel) {
    val apps by vm.apps.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (apps.isEmpty()) Text("La TV no ha informado aplicaciones (aún o sin permiso).", color = Nci.Subtle)
        apps.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { a ->
                    Box(
                        Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).background(Nci.Surface)
                            .border(1.dp, Nci.Line, RoundedCornerShape(16.dp)).clickable { vm.launch(a) }.padding(12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) { Text(a.title, color = Nci.Pearl, maxLines = 2) }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MoreTab(vm: MainViewModel, tv: SavedTv?) {
    val inputs by vm.inputs.collectAsState()
    val caps by vm.caps.collectAsState()
    val info by vm.info.collectAsState()
    var text by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Card {
            Text("Teclado", color = Nci.Subtle, fontSize = 13.sp)
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Texto para la TV") })
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Enviar", { vm.sendText(text); text = "" }, primary = true, enabled = text.isNotEmpty())
                PillButton("⌫", vm::deleteChar)
                PillButton("Enter", vm::enter)
            }
        }
        if (inputs.isNotEmpty()) Card {
            Text("Entradas", color = Nci.Subtle, fontSize = 13.sp)
            inputs.forEach { i ->
                Row(Modifier.fillMaxWidth().clickable { vm.setInput(i) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(i.label, Modifier.weight(1f), color = Nci.Pearl)
                    Text(if (i.connected) "Conectada" else "Sin señal", color = if (i.connected) Nci.Ok else Nci.Subtle, fontSize = 12.sp)
                }
            }
        }
        Card {
            Text("Información", color = Nci.Subtle, fontSize = 13.sp)
            Text("Modelo: ${info?.modelName ?: tv?.model ?: "desconocido"}", color = Nci.Pearl)
            Text("Sistema: ${info?.productName ?: "desconocido"}", color = Nci.Pearl)
            Text("Firmware: ${info?.firmware ?: "desconocido"}", color = Nci.Pearl)
            Text("MAC: ${info?.mac ?: tv?.mac ?: "desconocida"}", color = Nci.Pearl)
            Spacer(Modifier.height(8.dp))
            PillButton("Mostrar aviso en la TV", { vm.toast("NCI TV Control conectado") })
        }
        Card {
            Text("Capacidades (estado real)", color = Nci.Subtle, fontSize = 13.sp)
            caps.values.sortedBy { it.category }.forEach { c ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(c.name, color = Nci.Pearl, fontSize = 14.sp)
                        Text(c.category, color = Nci.Subtle, fontSize = 11.sp)
                    }
                    val col = when (c.state) {
                        CapabilityState.VERIFIED_DIRECT -> Nci.Ok
                        CapabilityState.COMPATIBLE_PENDING_TEST -> Nci.Warn
                        else -> Nci.Danger
                    }
                    Text(c.state.label, color = col, fontSize = 11.sp)
                }
            }
        }
    }
}

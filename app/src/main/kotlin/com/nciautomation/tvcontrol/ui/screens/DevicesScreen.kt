package com.nciautomation.tvcontrol.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import com.nciautomation.tvcontrol.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nciautomation.tvcontrol.core.*
import com.nciautomation.tvcontrol.ui.MainViewModel
import com.nciautomation.tvcontrol.ui.theme.Nci
import com.nciautomation.tvcontrol.ui.theme.NciMark

@Composable
fun DevicesScreen(vm: MainViewModel) {
    val saved by vm.saved.collectAsState()
    val found by vm.discovered.collectAsState()
    val scanning by vm.scanning.collectAsState()
    val uri = LocalUriHandler.current
    var renaming by remember { mutableStateOf<SavedTv?>(null) }
    var forgetting by remember { mutableStateOf<SavedTv?>(null) }
    var manualOpen by remember { mutableStateOf(false) }
    var manualIp by remember { mutableStateOf("") }
    // Presencia en vivo: re-escaneo silencioso mientras esta pantalla está visible.
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(20_000); vm.scan(quiet = true) } }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            NciMark(60.dp, withBackground = true)
            Column {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, color = Nci.Pearl)) { append("NCI ") }
                        withStyle(SpanStyle(fontWeight = FontWeight.Light, color = Nci.Ice)) { append("TV Control") }
                    },
                    fontSize = 28.sp, letterSpacing = 0.5.sp,
                )
                Text("EVERY TV. ONE CONTROL.", color = Nci.Subtle, fontSize = 10.sp, letterSpacing = 2.4.sp, fontWeight = FontWeight.Medium)
            }
        }

        if (saved.isEmpty()) {
            GlassCard(strong = true) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Radar(size = 150.dp, active = scanning)
                    Spacer(Modifier.height(8.dp))
                    Text("Encuentra tu televisor", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Nci.Pearl)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "LG, Samsung, Google TV, Chromecast, Fire TV, Roku y más. Conecta el teléfono al mismo Wi-Fi y vincula en un toque. Sin cuentas ni anuncios.",
                        color = Nci.Subtle, fontSize = 14.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    PrimaryButton(if (scanning) "Buscando…" else "Buscar televisores", vm::scan, enabled = !scanning)
                }
            }
        } else {
            SectionTitle("Mis televisores")
            saved.forEach { tv ->
                val visible = vm.isPresent(tv, found)
                GlassCard(strong = true) {
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Tag(tv.brand.label.uppercase(), brandColor(tv.brand))
                                if (tv.isDefault) Tag("PRINCIPAL", Nci.Warn)
                            }
                            Text(tv.customName, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Nci.Pearl)
                            Text(listOfNotNull(tv.model, tv.ip).joinToString(" · "), color = Nci.Subtle, fontSize = 13.sp)
                            if (tv.customName != tv.originalName) Text("Original: ${tv.originalName}", color = Nci.Subtle, fontSize = 11.sp)
                        }
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            Box(Modifier.size(40.dp).tap({ menu = true }), contentAlignment = Alignment.Center) { NciIconView(NciIcon.Dots, Nci.Subtle) }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Renombrar") }, onClick = { menu = false; renaming = tv })
                                DropdownMenuItem(text = { Text("Hacer principal") }, onClick = { menu = false; vm.setDefault(tv.id) })
                                DropdownMenuItem(text = { Text("Encender por Wi-Fi") }, onClick = { menu = false; vm.wake(tv) })
                                DropdownMenuItem(text = { Text("Olvidar vinculación", color = Nci.Danger) }, onClick = { menu = false; forgetting = tv })
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (visible) StatusPill("En la red", Nci.Ok, pulse = true) else StatusPill("No detectada", Nci.Subtle)
                        Spacer(Modifier.weight(1f))
                        PrimaryButton("Controlar", { vm.open(tv) })
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(if (saved.isEmpty()) "Detectados" else "Cerca de ti", Modifier.weight(1f))
            if (scanning) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Nci.Electric)
            else if (saved.isNotEmpty() || found.isNotEmpty()) Text("Buscar de nuevo", color = Nci.Sky, fontSize = 13.sp, modifier = Modifier.tap(vm::scan))
        }
        val fresh = found.filter { d -> saved.none { it.id == d.id || it.ip == d.ip } }
            .sortedWith(compareByDescending<DiscoveredTv> { it.supported }.thenByDescending { it.protocol.priority })
        val deep by vm.deepScan.collectAsState()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (deep != null) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = Nci.Electric)
                Text("Buscando en toda la red… ${deep!!.first}/${deep!!.second}", color = Nci.Subtle, fontSize = 12.sp)
            } else if (!scanning) {
                Column {
                    Text("Búsqueda profunda", color = Nci.Sky, fontSize = 13.sp, modifier = Modifier.tap(vm::deepScan))
                    Text("Revisa tu red completa si tu TV no aparece", color = Nci.Subtle, fontSize = 11.sp)
                }
            }
        }
        if (fresh.isEmpty() && !scanning && saved.isNotEmpty()) {
            Text("No hay televisores nuevos. Comprueba que la TV esté encendida y en tu mismo Wi-Fi.", color = Nci.Subtle, fontSize = 13.sp)
        }
        fresh.forEach { d ->
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Tag(d.brand.label.uppercase(), brandColor(d.brand))
                        Text(d.friendlyName, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Nci.Pearl)
                        Text(listOfNotNull(d.modelName, d.ip).joinToString(" · "), color = Nci.Subtle, fontSize = 12.sp)
                        if (!d.supported) Text(
                            if (d.brand == TvBrand.APPLE_TV) "Detectado · control de Apple TV en desarrollo" else "Detectado · sin control disponible",
                            color = Nci.Warn, fontSize = 11.sp,
                        )
                    }
                    PrimaryButton("Vincular", { vm.pair(d) }, enabled = d.supported)
                }
            }
        }

        Column(Modifier.fillMaxWidth().glass(androidx.compose.foundation.shape.RoundedCornerShape(22.dp)).padding(16.dp)) {
            Row(Modifier.fillMaxWidth().clickable { manualOpen = !manualOpen }, verticalAlignment = Alignment.CenterVertically) {
                Text("Conexión manual por IP", Modifier.weight(1f), color = Nci.Pearl, fontSize = 14.sp)
                NciIconView(if (manualOpen) NciIcon.ChevUp else NciIcon.ChevDown, Nci.Subtle)
            }
            if (manualOpen) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = manualIp, onValueChange = { manualIp = it }, singleLine = true, label = { Text("IP del televisor") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
                    )
                    GhostButton("Probar", { vm.addManual(manualIp) }, enabled = manualIp.isNotBlank())
                }
            }
        }

        Column(Modifier.fillMaxWidth().clickable { uri.openUri("https://nciautomation.com") }.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Desarrollado por NCI Automation", color = Nci.Subtle, fontSize = 12.sp)
            Text("nciautomation.com", color = Nci.Sky, fontSize = 12.sp)
            Text("© NCI Automation. All rights reserved.", color = Nci.Subtle.copy(alpha = 0.6f), fontSize = 10.sp)
        }
    }

    renaming?.let { tv ->
        var text by remember(tv.id) { mutableStateOf(tv.customName) }
        AlertDialog(
            onDismissRequest = { renaming = null }, containerColor = Nci.Surface,
            title = { Text("Nombre del televisor") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Ej.: TV de la sala") }) },
            confirmButton = { TextButton({ vm.rename(tv.id, text); renaming = null }) { Text("Guardar") } },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancelar") } },
        )
    }
    forgetting?.let { tv ->
        AlertDialog(
            onDismissRequest = { forgetting = null }, containerColor = Nci.Surface,
            title = { Text("¿Olvidar ${tv.customName}?") },
            text = { Text("Se borrarán la vinculación y las credenciales de este teléfono. Para volver a usarlo tendrás que aceptar la conexión de nuevo en la TV.") },
            confirmButton = { TextButton({ vm.forget(tv.id); forgetting = null }) { Text("Olvidar", color = Nci.Danger) } },
            dismissButton = { TextButton({ forgetting = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(com.nciautomation.tvcontrol.ui.i18n.I18n.tr(text, com.nciautomation.tvcontrol.ui.i18n.LocalLang.current).uppercase(), modifier, color = Nci.Subtle, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)
}

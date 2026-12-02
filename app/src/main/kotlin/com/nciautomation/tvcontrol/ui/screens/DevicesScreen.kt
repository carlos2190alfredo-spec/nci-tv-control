package com.nciautomation.tvcontrol.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
    var manualIp by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NciMark(48.dp)
            Column {
                Text("NCI TV Control", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Nci.Pearl)
                Text("Every TV. One Control.", color = Nci.Ice, fontSize = 13.sp)
            }
        }

        Text("Mis televisores", color = Nci.Subtle, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        if (saved.isEmpty()) {
            Card { Text("Aún no has vinculado ningún televisor. Búscalo abajo y vincúlalo.", color = Nci.Subtle) }
        }
        saved.forEach { tv ->
            Card(Modifier.clickable { vm.open(tv) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tv.customName, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Nci.Pearl)
                        Text(
                            buildString {
                                append(tv.brand.label); tv.model?.let { append(" · $it") }; append(" · ${tv.ip}")
                                if (tv.isDefault) append(" · Principal")
                            },
                            color = Nci.Subtle, fontSize = 12.sp,
                        )
                        if (tv.customName != tv.originalName) Text("Nombre original: ${tv.originalName}", color = Nci.Subtle, fontSize = 11.sp)
                    }
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { menu = true }) { Text("⋯", fontSize = 22.sp, color = Nci.Pearl) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Renombrar") }, onClick = { menu = false; renaming = tv })
                            DropdownMenuItem(text = { Text("Hacer principal") }, onClick = { menu = false; vm.setDefault(tv.id) })
                            DropdownMenuItem(text = { Text("Encender por Wi-Fi") }, onClick = { menu = false; vm.wake(tv) })
                            DropdownMenuItem(text = { Text("Olvidar vinculación") }, onClick = { menu = false; forgetting = tv })
                        }
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Cerca de ti", color = Nci.Subtle, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (scanning) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Nci.Electric)
            else TextButton(onClick = vm::scan) { Text("Buscar de nuevo", color = Nci.Electric) }
        }
        val fresh = found.filter { d -> saved.none { it.id == d.id } }
        if (fresh.isEmpty() && !scanning) {
            Card { Text("No se encontraron televisores nuevos. Comprueba que el teléfono y la TV estén en la misma red Wi-Fi y que la TV esté encendida.", color = Nci.Subtle) }
        }
        fresh.forEach { d ->
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.friendlyName, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Nci.Pearl)
                        Text("${d.brand.label} · ${d.ip}" + (d.modelName?.let { " · $it" } ?: ""), color = Nci.Subtle, fontSize = 12.sp)
                        if (!d.supported) Text("Integración pendiente", color = Nci.Warn, fontSize = 11.sp)
                    }
                    PillButton("Vincular", { vm.pair(d) }, primary = true, enabled = d.supported)
                }
            }
        }

        Text("Conexión manual (alternativa)", color = Nci.Subtle, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = manualIp, onValueChange = { manualIp = it }, singleLine = true,
                label = { Text("IP del televisor") }, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
            PillButton("Probar", { vm.addManual(manualIp) }, enabled = manualIp.isNotBlank())
        }

        HorizontalDivider(color = Nci.Line)
        Column(Modifier.clickable { uri.openUri("https://nciautomation.com") }) {
            Text("Desarrollado por NCI Automation", color = Nci.Pearl, fontSize = 13.sp)
            Text("nciautomation.com", color = Nci.Electric, fontSize = 12.sp)
            Text("© NCI Automation. All rights reserved.", color = Nci.Subtle, fontSize = 11.sp)
        }
    }

    renaming?.let { tv ->
        var text by remember(tv.id) { mutableStateOf(tv.customName) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Nombre del televisor") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Ej.: TV de la sala") }) },
            confirmButton = { TextButton({ vm.rename(tv.id, text); renaming = null }) { Text("Guardar") } },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancelar") } },
        )
    }
    forgetting?.let { tv ->
        AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text("¿Olvidar ${tv.customName}?") },
            text = { Text("Se borrarán la vinculación y las credenciales de este teléfono. Para volver a usarlo tendrás que aceptar la conexión de nuevo en la TV.") },
            confirmButton = { TextButton({ vm.forget(tv.id); forgetting = null }) { Text("Olvidar", color = Nci.Danger) } },
            dismissButton = { TextButton({ forgetting = null }) { Text("Cancelar") } },
        )
    }
}

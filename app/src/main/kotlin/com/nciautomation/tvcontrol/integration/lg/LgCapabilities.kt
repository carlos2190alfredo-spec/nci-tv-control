package com.nciautomation.tvcontrol.integration.lg

import com.nciautomation.tvcontrol.core.Capability
import com.nciautomation.tvcontrol.core.CapabilityState

/**
 * Catálogo de capacidades LG. Todas nacen como COMPATIBLE_PENDING_TEST: solo pasan a
 * VERIFIED_DIRECT cuando el televisor responde con éxito a esa llamada en la sesión actual.
 */
object LgCapabilities {
    private data class Def(val id: String, val name: String, val category: String, val uris: List<String>)

    private val defs = listOf(
        Def("power.off", "Apagar", "Alimentación", listOf("ssap://system/turnOff")),
        Def("audio.volume", "Volumen", "Audio", listOf("ssap://audio/volumeUp", "ssap://audio/volumeDown", "ssap://audio/setVolume", "ssap://audio/getVolume")),
        Def("audio.mute", "Silencio", "Audio", listOf("ssap://audio/setMute")),
        Def("tv.channels", "Cambio de canal", "Televisión", listOf("ssap://tv/channelUp", "ssap://tv/channelDown")),
        Def("media.controls", "Controles multimedia", "Multimedia", listOf("ssap://media.controls/play", "ssap://media.controls/pause", "ssap://media.controls/stop", "ssap://media.controls/rewind", "ssap://media.controls/fastForward")),
        Def("apps.list", "Lista de aplicaciones", "Aplicaciones", listOf("ssap://com.webos.applicationManager/listLaunchPoints")),
        Def("apps.foreground", "App activa en la TV", "Aplicaciones", listOf("ssap://com.webos.applicationManager/getForegroundAppInfo")),
        Def("apps.launch", "Abrir aplicaciones", "Aplicaciones", listOf("ssap://system.launcher/launch")),
        Def("input.list", "Entradas externas", "Entradas", listOf("ssap://tv/getExternalInputList")),
        Def("input.switch", "Cambiar de entrada", "Entradas", listOf("ssap://tv/switchInput")),
        Def("keyboard.text", "Teclado de texto", "Teclado", listOf("ssap://com.webos.service.ime/insertText", "ssap://com.webos.service.ime/deleteCharacters", "ssap://com.webos.service.ime/sendEnterKey")),
        Def("pointer.socket", "Navegación, mouse virtual y touchpad", "Navegación", listOf("ssap://com.webos.service.networkinput/getPointerInputSocket")),
        Def("system.info", "Información del sistema", "Sistema", listOf("ssap://system/getSystemInfo", "ssap://com.webos.service.update/getCurrentSWInformation")),
        Def("system.toast", "Notificaciones en pantalla", "Sistema", listOf("ssap://system.notifications/createToast")),
    )

    private val byUri: Map<String, String> = defs.flatMap { d -> d.uris.map { it to d.id } }.toMap()

    fun idForUri(uri: String): String? = byUri[uri]

    fun initial(): Map<String, Capability> = defs.associate {
        it.id to Capability(it.id, it.name, it.category, "SSAP/WebSocket", CapabilityState.COMPATIBLE_PENDING_TEST)
    }
}

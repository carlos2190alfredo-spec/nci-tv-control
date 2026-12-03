package com.nciautomation.tvcontrol.integration.androidtv

import com.nciautomation.tvcontrol.core.Capability
import com.nciautomation.tvcontrol.core.CapabilityState

/**
 * Capacidades de Android TV Remote v2. Todas nacen COMPATIBLE_PENDING_TEST y solo pasan a
 * VERIFIED_DIRECT cuando el televisor responde o envía datos en la sesión actual.
 * El protocolo NO confirma cada tecla/lanzamiento: esas capacidades quedan «pendientes»
 * hasta una prueba en hardware (la app no puede saber si la TV obedeció).
 */
object AndroidTvCapabilities {
    const val PROTOCOL = "Android TV Remote v2 (TLS)"

    const val SESSION = "session"
    const val KEYS = "nav.keys"
    const val VOLUME = "audio.volume"
    const val VOLUME_READ = "audio.volume.read"
    const val MUTE = "audio.mute"
    const val CHANNELS = "tv.channels"
    const val MEDIA = "media.controls"
    const val POWER_OFF = "power.off"
    const val POWER_STATE = "power.state"
    const val APP_LAUNCH = "apps.launch"
    const val APP_FOREGROUND = "apps.foreground"
    const val TEXT = "keyboard.text"

    private val defs = listOf(
        Triple(SESSION, "Sesión remota vinculada", "Conexión"),
        Triple(KEYS, "Cruceta, números y teclas de color", "Navegación"),
        Triple(VOLUME, "Subir/bajar volumen", "Audio"),
        Triple(VOLUME_READ, "Nivel de volumen en vivo", "Audio"),
        Triple(MUTE, "Silencio", "Audio"),
        Triple(CHANNELS, "Cambio de canal", "Televisión"),
        Triple(MEDIA, "Controles multimedia", "Multimedia"),
        Triple(POWER_OFF, "Apagar", "Alimentación"),
        Triple(POWER_STATE, "Estado encendido/apagado", "Alimentación"),
        Triple(APP_LAUNCH, "Abrir aplicaciones (enlace de app)", "Aplicaciones"),
        Triple(APP_FOREGROUND, "App activa en la TV", "Aplicaciones"),
        Triple(TEXT, "Teclado de texto", "Teclado"),
    )

    fun initial(): Map<String, Capability> = defs.associate { (id, name, cat) ->
        id to Capability(id, name, cat, PROTOCOL, CapabilityState.COMPATIBLE_PENDING_TEST)
    }
}

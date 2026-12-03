package com.nciautomation.tvcontrol.core

import kotlinx.coroutines.flow.StateFlow

/** Plataforma del dispositivo (lo que ve el usuario). */
enum class TvBrand(val label: String) {
    LG("LG webOS"),
    SAMSUNG("Samsung Tizen"),
    ANDROID_TV("Google TV · Android TV"),
    FIRE_TV("Amazon Fire TV"),
    ROKU("Roku"),
    CHROMECAST("Chromecast"),
    APPLE_TV("Apple TV"),
    SONY("Sony BRAVIA"),
    UNKNOWN("Dispositivo"),
}

/** Protocolo de control que habla la app con ese dispositivo. */
enum class TvProtocol(val label: String, val implemented: Boolean) {
    LG_SSAP("LG SSAP (WebSocket)", true),
    SAMSUNG_WS("Samsung Smart View (WebSocket)", true),
    ANDROID_TV_REMOTE("Android TV Remote v2 (TLS)", true),
    FIRE_TV_REST("Fire TV Remote API (HTTPS)", true),
    ROKU_ECP("Roku External Control (HTTP)", true),
    CAST_V2("Google Cast v2 (TLS)", true),
    APPLE_COMPANION("Apple Companion/MRP", false),
    NONE("Sin protocolo de control", false),
    ;

    /** Puerto por defecto del canal de control. */
    val defaultPort: Int
        get() = when (this) {
            LG_SSAP -> 3001; SAMSUNG_WS -> 8002; ANDROID_TV_REMOTE -> 6466; FIRE_TV_REST -> 8080
            ROKU_ECP -> 8060; CAST_V2 -> 8009; APPLE_COMPANION -> 49153; NONE -> 0
        }

    /** Prioridad al fusionar dispositivos vistos por varias vías (mayor = mejor control). */
    val priority: Int
        get() = when (this) {
            LG_SSAP, SAMSUNG_WS, ROKU_ECP -> 90; ANDROID_TV_REMOTE -> 85; FIRE_TV_REST -> 80
            CAST_V2 -> 40; APPLE_COMPANION -> 30; NONE -> 0
        }
}

/** Estado de validación de una integración (ver DEVICE_COMPATIBILITY.md). */
enum class ValidationLevel(val label: String) {
    VERIFIED_HARDWARE("Verificada en hardware real"),
    VERIFIED_SIMULATION("Verificada mediante simulación"),
    IMPLEMENTED_UNTESTED("Implementada, pendiente de prueba"),
    EXPERIMENTAL("Experimental"),
    RESTRICTED("Restringida"),
    UNSUPPORTED("No compatible"),
}

data class DiscoveredTv(
    val id: String,
    val ip: String,
    val friendlyName: String,
    val manufacturer: String?,
    val modelName: String?,
    val brand: TvBrand,
    val serverHeader: String? = null,
    val protocol: TvProtocol = TvProtocol.NONE,
    val port: Int = protocol.defaultPort,
    /** Vía por la que se detectó (SSDP, mDNS, manual). Informativo. */
    val source: String = "SSDP",
) {
    val supported: Boolean get() = protocol.implemented
}

data class SavedTv(
    val id: String,
    val ip: String,
    val originalName: String,
    val customName: String,
    val brand: TvBrand,
    val model: String? = null,
    val mac: String? = null,
    val room: String? = null,
    val isDefault: Boolean = false,
    val protocol: TvProtocol = TvProtocol.LG_SSAP,
    val port: Int = protocol.defaultPort,
)

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    /** El televisor muestra un aviso: el usuario debe aceptarlo con su control original. */
    data object PairingRequired : ConnectionState
    /** El televisor muestra un código que el usuario debe escribir en la app ([TvAdapter.submitPin]). */
    data class PinRequired(val digits: Int, val hexadecimal: Boolean = false) : ConnectionState
    data object Connected : ConnectionState
    /** Se perdió la conexión y se está recuperando sola (no bloquea la interfaz). */
    data class Reconnecting(val attempt: Int, val reason: String) : ConnectionState
    data class Failed(val reason: String) : ConnectionState
}

enum class CapabilityState(val label: String) {
    VERIFIED_DIRECT("Control directo verificado"),
    ASSISTED_NAVIGATION("Navegación asistida"),
    COMPATIBLE_PENDING_TEST("Compatible, pendiente de prueba"),
    EXPERIMENTAL("Experimental"),
    UNAVAILABLE("No disponible"),
    RESTRICTED("Restringida por el fabricante"),
}

data class Capability(
    val id: String,
    val name: String,
    val category: String,
    val protocol: String,
    val state: CapabilityState,
    val lastVerifiedMs: Long? = null,
)

/**
 * App del dispositivo. [iconUrl] es una URL HTTP(S) del icono (servida por el propio dispositivo
 * o, para catálogos, por la tienda oficial). Si el icono se obtiene por el canal de control
 * (p. ej. Samsung, base64), el adaptador lo entrega en [TvAdapter.appIcon].
 */
data class TvApp(val id: String, val title: String, val iconUrl: String? = null)
data class TvInput(val id: String, val label: String, val connected: Boolean)

data class TvInfo(
    val modelName: String?,
    val productName: String?,
    val firmware: String?,
    val mac: String?,
)

enum class RemoteKey(val lgButton: String) {
    UP("UP"), DOWN("DOWN"), LEFT("LEFT"), RIGHT("RIGHT"), OK("ENTER"),
    BACK("BACK"), HOME("HOME"), MENU("MENU"), EXIT("EXIT"), INFO("INFO"),
    RED("RED"), GREEN("GREEN"), YELLOW("YELLOW"), BLUE("BLUE"),
    D0("0"), D1("1"), D2("2"), D3("3"), D4("4"), D5("5"), D6("6"), D7("7"), D8("8"), D9("9"),
    SETTINGS("QMENU"), SEARCH("SEARCH"), PLAY_PAUSE("PLAY"), INPUT_SOURCE("INPUT"),
}

/** Funciones que un adaptador declara; la interfaz solo muestra lo que existe. */
enum class Feature {
    DPAD, NUMPAD, COLOR_KEYS, POINTER, SCROLL, VOLUME_STEP, VOLUME_SET, VOLUME_READ, MUTE,
    CHANNELS, MEDIA, POWER_OFF, APPS_LIST, APP_LAUNCH, FOREGROUND_APP, INPUTS, TEXT, TOAST, INFO,
}

enum class MediaAction { PLAY, PAUSE, STOP, REWIND, FAST_FORWARD, PLAY_PAUSE }

/** Secretos por dispositivo (cifrados con Keystore en Android; en memoria en pruebas). */
interface DeviceSecrets {
    operator fun get(key: String): String?
    operator fun set(key: String, value: String?)
}

class InMemorySecrets : DeviceSecrets {
    private val m = java.util.concurrent.ConcurrentHashMap<String, String>()
    override fun get(key: String) = m[key]
    override fun set(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
}

/** Estado de reproducción que informa el propio dispositivo (nunca se supone). */
enum class PlayState { PLAYING, PAUSED, BUFFERING, STOPPED }

/** Lo que el dispositivo dice que está reproduciendo ahora mismo. [title] puede ser null si el protocolo no lo entrega. */
data class NowPlaying(val state: PlayState, val title: String? = null, val subtitle: String? = null)

private fun unsupported(what: String): Result<Nothing> =
    Result.failure(UnsupportedOperationException("$what no está disponible en este dispositivo"))

/**
 * Contrato común de adaptadores (NCI Universal Control Engine).
 * - Toda operación devuelve Result: nunca se reintenta automáticamente un comando tipo toggle.
 * - Las operaciones opcionales tienen implementación por defecto «no disponible»; cada adaptador
 *   declara en [features] lo que soporta para que la UI no muestre controles muertos.
 * - [liveVolume] / [liveForegroundApp] se actualizan por empuje (suscripción) cuando el protocolo
 *   lo permite; si no, el motor de sesión los sondea.
 */
interface TvAdapter {
    val state: StateFlow<ConnectionState>
    val capabilities: StateFlow<Map<String, Capability>>
    val features: Set<Feature>
    val liveVolume: StateFlow<Pair<Int, Boolean>?>? get() = null
    val liveForegroundApp: StateFlow<String?>? get() = null
    /** Reproducción real (estado + título) cuando el protocolo la informa; null = el dispositivo no lo dice. */
    val liveNowPlaying: StateFlow<NowPlaying?>? get() = null
    /** true mientras la TV muestra un campo de texto enfocado (barra de búsqueda…), si el protocolo lo avisa. */
    val liveKeyboardFocus: StateFlow<Boolean>? get() = null
    /** false si el televisor está apagado o en reposo (se oculta «en pantalla»); null = no informa. */
    val liveScreenOn: StateFlow<Boolean?>? get() = null

    suspend fun connect(): Result<Unit>
    fun close()

    /** Código mostrado en la TV (Android TV: 6 hex; Fire TV: 4 dígitos). */
    suspend fun submitPin(pin: String): Result<Unit> = unsupported("La vinculación por código")

    /** Comprobación ligera de vida (latido). Debe fallar rápido si la conexión murió. */
    suspend fun ping(): Result<Unit>

    suspend fun key(key: RemoteKey): Result<Unit>
    suspend fun volumeUp(): Result<Unit> = unsupported("Subir volumen")
    suspend fun volumeDown(): Result<Unit> = unsupported("Bajar volumen")
    suspend fun setVolume(level: Int): Result<Unit> = unsupported("Fijar volumen")
    suspend fun setMute(mute: Boolean): Result<Unit> = unsupported("Silencio")
    suspend fun getVolume(): Result<Pair<Int, Boolean>> = unsupported("Leer volumen")
    suspend fun channelUp(): Result<Unit> = unsupported("Canales")
    suspend fun channelDown(): Result<Unit> = unsupported("Canales")
    suspend fun media(action: MediaAction): Result<Unit> = unsupported("Multimedia")
    suspend fun powerOff(): Result<Unit> = unsupported("Apagar")

    suspend fun listApps(): Result<List<TvApp>> = unsupported("La lista de apps")
    suspend fun launchApp(id: String): Result<Unit> = unsupported("Abrir apps")
    suspend fun foregroundApp(): Result<String?> = unsupported("La app activa")
    /** Bytes del icono cuando se obtienen por el canal de control (no por URL). */
    suspend fun appIcon(app: TvApp): ByteArray? = null
    suspend fun listInputs(): Result<List<TvInput>> = unsupported("Entradas")
    suspend fun setInput(id: String): Result<Unit> = unsupported("Entradas")

    suspend fun sendText(text: String): Result<Unit> = unsupported("El teclado")
    suspend fun deleteChars(count: Int): Result<Unit> = unsupported("Borrar")
    suspend fun sendEnter(): Result<Unit> = key(RemoteKey.OK)
    /** Sustituye TODO el texto del campo de la TV por [text] (escritura en tiempo real). */
    suspend fun setText(text: String): Result<Unit> = unsupported("El teclado")
    /** Consulta puntual de la reproducción (para protocolos sin suscripción). */
    suspend fun nowPlaying(): Result<NowPlaying?> = Result.success(null)

    suspend fun pointerMove(dx: Int, dy: Int): Result<Unit> = unsupported("El puntero")
    suspend fun pointerClick(): Result<Unit> = key(RemoteKey.OK)
    /** dy > 0 desplaza el contenido hacia ARRIBA; dy < 0 hacia ABAJO (sentido unificado de la app). */
    suspend fun pointerScroll(dy: Int): Result<Unit> = key(if (dy > 0) RemoteKey.UP else RemoteKey.DOWN)

    suspend fun toast(message: String): Result<Unit> = unsupported("Avisos en pantalla")
    suspend fun info(): Result<TvInfo> = unsupported("Información")
}

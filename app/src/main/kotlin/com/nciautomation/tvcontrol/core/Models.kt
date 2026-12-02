package com.nciautomation.tvcontrol.core

import kotlinx.coroutines.flow.StateFlow

enum class TvBrand(val label: String) {
    LG("LG webOS"),
    SAMSUNG("Samsung"),
    ANDROID_TV("Android TV"),
    SONY("Sony"),
    ROKU("Roku"),
    UNKNOWN("Desconocido"),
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

fun TvBrand.validationLevel(): ValidationLevel = when (this) {
    TvBrand.LG -> ValidationLevel.VERIFIED_SIMULATION
    else -> ValidationLevel.UNSUPPORTED
}

data class DiscoveredTv(
    val id: String,
    val ip: String,
    val friendlyName: String,
    val manufacturer: String?,
    val modelName: String?,
    val brand: TvBrand,
    val serverHeader: String? = null,
) {
    val supported: Boolean get() = brand == TvBrand.LG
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
)

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    /** El televisor muestra un aviso: el usuario debe aceptar la vinculación. */
    data object PairingRequired : ConnectionState
    data object Connected : ConnectionState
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
}

/**
 * Contrato común de adaptadores por fabricante (NCI Universal Control Engine).
 * Toda operación devuelve Result: nunca se reintenta automáticamente un comando
 * con efecto de alternancia (toggle).
 */
interface TvAdapter {
    val state: StateFlow<ConnectionState>
    val capabilities: StateFlow<Map<String, Capability>>

    suspend fun connect(): Result<Unit>
    fun close()

    suspend fun key(key: RemoteKey): Result<Unit>
    suspend fun volumeUp(): Result<Unit>
    suspend fun volumeDown(): Result<Unit>
    suspend fun setVolume(level: Int): Result<Unit>
    suspend fun setMute(mute: Boolean): Result<Unit>
    suspend fun getVolume(): Result<Pair<Int, Boolean>>
    suspend fun channelUp(): Result<Unit>
    suspend fun channelDown(): Result<Unit>
    suspend fun media(action: MediaAction): Result<Unit>
    suspend fun powerOff(): Result<Unit>

    suspend fun listApps(): Result<List<TvApp>>
    suspend fun launchApp(id: String): Result<Unit>
    suspend fun foregroundApp(): Result<String?>
    suspend fun listInputs(): Result<List<TvInput>>
    suspend fun setInput(id: String): Result<Unit>

    suspend fun sendText(text: String): Result<Unit>
    suspend fun deleteChars(count: Int): Result<Unit>
    suspend fun sendEnter(): Result<Unit>

    suspend fun pointerMove(dx: Int, dy: Int): Result<Unit>
    suspend fun pointerClick(): Result<Unit>
    suspend fun pointerScroll(dy: Int): Result<Unit>

    suspend fun toast(message: String): Result<Unit>
    suspend fun info(): Result<TvInfo>
}

enum class MediaAction { PLAY, PAUSE, STOP, REWIND, FAST_FORWARD }

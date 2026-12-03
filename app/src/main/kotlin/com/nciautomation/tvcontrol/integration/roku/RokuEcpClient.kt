package com.nciautomation.tvcontrol.integration.roku

import com.nciautomation.tvcontrol.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** El Roku rechazó la orden por su configuración («Control por apps móviles»). */
class RokuRestrictedException(message: String) : IOException(message)

/** Datos relevantes de `GET /query/device-info`. */
data class RokuDeviceInfo(
    val modelName: String?,
    val modelNumber: String?,
    val friendlyName: String?,
    val softwareVersion: String?,
    val powerMode: String?,
    val isTv: Boolean,
    val supportsTvPowerControl: Boolean,
    val supportsAudioVolumeControl: Boolean,
    val supportsFindRemote: Boolean,
    val mac: String?,
)

/**
 * Cliente del protocolo oficial Roku External Control Protocol (ECP), HTTP en el puerto 8060.
 * Ver docs/protocols/roku.md (fuentes y qué está verificado).
 * - Sin vinculación: Roku OS 14.1+ exige «Control por apps móviles» = Activado para keypress
 *   y query/icon; si no, responde con error HTTP (403) y lo explicamos al usuario.
 * - Un único OkHttpClient (keep-alive) derivado del inyectado; ping con tiempo límite de 2 s.
 * - Las órdenes tipo toggle (silencio, play/pausa, apagar) usan un cliente sin reintento.
 * - Solo se contacta la IP local indicada (LanGuard) y no se siguen redirecciones.
 */
class RokuEcpClient(
    private val ip: String,
    private val port: Int = 8060,
    http: OkHttpClient = OkHttpClient(),
    private val log: (String) -> Unit = {},
) : TvAdapter {

    private val client: OkHttpClient = http.newBuilder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false)
        .build()
    /** Mismo pool de conexiones; sin reintento automático (comandos toggle). */
    private val toggleClient: OkHttpClient = client.newBuilder().retryOnConnectionFailure(false).build()
    /** Latido: falla rápido si el dispositivo desapareció. */
    private val pingClient: OkHttpClient = client.newBuilder()
        .connectTimeout(2, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS).callTimeout(2, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).build()

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state

    private val _caps = MutableStateFlow(RokuCapabilities.initial())
    override val capabilities: StateFlow<Map<String, Capability>> = _caps

    @Volatile private var deviceInfo: RokuDeviceInfo? = null
    @Volatile private var _features: Set<Feature> = BASE_FEATURES
    override val features: Set<Feature> get() = _features

    // ---------- conexión ----------

    override suspend fun connect(): Result<Unit> {
        if (!LanGuard.isLocal(ip)) return fail(IOException("Dirección fuera de la red local: $ip"))
        _state.value = ConnectionState.Connecting
        val r = get("/query/device-info", RokuCapabilities.INFO)
        return r.fold(
            onSuccess = { xml ->
                val info = RokuXml.deviceInfo(xml)
                deviceInfo = info
                _features = featuresFor(info)
                if (!info.isTv) RokuCapabilities.TV_ONLY.forEach { mark(it, CapabilityState.UNAVAILABLE) }
                if (!(info.isTv || info.supportsAudioVolumeControl)) mark(RokuCapabilities.VOLUME, CapabilityState.UNAVAILABLE)
                if (!(info.isTv || info.supportsTvPowerControl)) mark(RokuCapabilities.POWER, CapabilityState.UNAVAILABLE)
                _state.value = ConnectionState.Connected
                Result.success(Unit)
            },
            onFailure = { fail(it) },
        )
    }

    private fun fail(e: Throwable): Result<Nothing> {
        _state.value = ConnectionState.Failed(e.message ?: "Sin conexión")
        return Result.failure(e)
    }

    override fun close() {
        _state.value = ConnectionState.Disconnected
    }

    override suspend fun ping(): Result<Unit> =
        call(pingClient, request("/query/active-app"), RokuCapabilities.FOREGROUND).map { }

    internal fun featuresFor(i: RokuDeviceInfo): Set<Feature> = buildSet {
        addAll(BASE_FEATURES)
        if (i.isTv || i.supportsAudioVolumeControl) { add(Feature.VOLUME_STEP); add(Feature.MUTE) }
        if (i.isTv || i.supportsTvPowerControl) add(Feature.POWER_OFF)
        if (i.isTv) { add(Feature.CHANNELS); add(Feature.INPUTS) }
    }

    // ---------- HTTP ----------

    private fun url(path: String): HttpUrl =
        HttpUrl.Builder().scheme("http").host(ip).port(port).encodedPath(path).build()

    private fun request(path: String, post: Boolean = false): Request {
        val b = Request.Builder().url(url(path))
        if (post) b.post(ByteArray(0).toRequestBody(null))
        return b.build()
    }

    private suspend fun get(path: String, capId: String?): Result<String> = call(client, request(path), capId)

    private suspend fun post(path: String, capId: String?, toggle: Boolean = false): Result<Unit> =
        call(if (toggle) toggleClient else client, request(path, post = true), capId).map { }

    private suspend fun call(c: OkHttpClient, req: Request, capId: String?): Result<String> {
        if (!LanGuard.isLocal(ip)) return Result.failure(IOException("Dirección fuera de la red local: $ip"))
        return try {
            val (code, body) = c.execute(req)
            when {
                code in 200..299 -> { mark(capId, CapabilityState.VERIFIED_DIRECT); Result.success(body) }
                code == 401 || code == 403 -> {
                    mark(capId, CapabilityState.RESTRICTED)
                    Result.failure(RokuRestrictedException(RESTRICTED_MESSAGE))
                }
                else -> {
                    if (code == 404 || code == 501) mark(capId, CapabilityState.UNAVAILABLE)
                    Result.failure(IOException("El Roku respondió HTTP $code"))
                }
            }
        } catch (e: IOException) {
            log("ECP ${req.url.encodedPath}: ${e.message}")
            Result.failure(IOException("Sin respuesta del Roku (${e.message ?: "red"})", e))
        }
    }

    private fun mark(id: String?, st: CapabilityState) {
        if (id == null) return
        _caps.value = _caps.value.toMutableMap().also { m ->
            val c = m[id] ?: return
            m[id] = c.copy(state = st, lastVerifiedMs = System.currentTimeMillis())
        }
    }

    /** `POST /keypress/<tecla>`; [encodedKey] ya debe venir codificada para la ruta. */
    private suspend fun keypress(encodedKey: String, capId: String = RokuCapabilities.KEYS, toggle: Boolean = false) =
        post("/keypress/$encodedKey", capId, toggle)

    // ---------- TvAdapter ----------

    override suspend fun key(key: RemoteKey): Result<Unit> {
        val k = RokuKeys.of(key) ?: return Result.failure(UnsupportedOperationException("Tecla no disponible en Roku"))
        return keypress(k, toggle = k == "Play")
    }

    override suspend fun volumeUp() = keypress("VolumeUp", RokuCapabilities.VOLUME)
    override suspend fun volumeDown() = keypress("VolumeDown", RokuCapabilities.VOLUME)
    /** ECP solo tiene «VolumeMute» (alterna): no se conoce el estado real, se envía una vez. */
    override suspend fun setMute(mute: Boolean) = keypress("VolumeMute", RokuCapabilities.VOLUME, toggle = true)
    override suspend fun channelUp() = keypress("ChannelUp", RokuCapabilities.CHANNELS)
    override suspend fun channelDown() = keypress("ChannelDown", RokuCapabilities.CHANNELS)
    override suspend fun powerOff() = keypress("PowerOff", RokuCapabilities.POWER, toggle = true)

    override suspend fun media(action: MediaAction): Result<Unit> = when (action) {
        // «Play» de Roku alterna reproducir/pausar.
        MediaAction.PLAY, MediaAction.PAUSE, MediaAction.PLAY_PAUSE -> keypress("Play", RokuCapabilities.MEDIA, toggle = true)
        MediaAction.REWIND -> keypress("Rev", RokuCapabilities.MEDIA)
        MediaAction.FAST_FORWARD -> keypress("Fwd", RokuCapabilities.MEDIA)
        MediaAction.STOP -> Result.failure(UnsupportedOperationException("Roku no tiene orden de detener"))
    }

    override suspend fun listApps(): Result<List<TvApp>> = get("/query/apps", RokuCapabilities.APPS).map { xml ->
        RokuXml.apps(xml).filter { it.type != "tvin" }.distinctBy { it.id }.map { a ->
            TvApp(a.id, a.name.ifEmpty { a.id }, iconUrl(a.id))
        }
    }

    /** Icono oficial servido por el propio Roku (requiere «Control por apps móviles»). */
    internal fun iconUrl(appId: String): String? {
        if (appId.isEmpty()) return null
        val u = HttpUrl.Builder().scheme("http").host(ip).port(port)
            .addPathSegment("query").addPathSegment("icon").addPathSegment(appId).build()
        return if (u.host == ip) u.toString() else null
    }

    override suspend fun launchApp(id: String): Result<Unit> {
        if (id.isEmpty()) return Result.failure(IllegalArgumentException("Id vacío"))
        return post("/launch/${segment(id)}", RokuCapabilities.LAUNCH)
    }

    override suspend fun foregroundApp(): Result<String?> =
        get("/query/active-app", RokuCapabilities.FOREGROUND).map { RokuXml.activeApp(it) }

    /** Roku informa el estado del reproductor, pero no el título: se muestra el nombre de la app. */
    override suspend fun nowPlaying(): Result<NowPlaying?> {
        val player = get("/query/media-player", null).getOrElse { return Result.failure(it) }
        val state = RokuXml.playerState(player) ?: return Result.success(null)
        val name = get("/query/active-app", null).getOrNull()?.let(RokuXml::activeAppName)
        return Result.success(NowPlaying(state, title = null, subtitle = name))
    }

    override suspend fun listInputs(): Result<List<TvInput>> = get("/query/apps", RokuCapabilities.INPUTS).map { xml ->
        RokuXml.apps(xml).filter { it.type == "tvin" }.map { TvInput(it.id, it.name.ifEmpty { it.id }, connected = true) }
    }

    override suspend fun setInput(id: String): Result<Unit> {
        // Teclas oficiales cuando existen (InputTuner, InputHDMI1-4, InputAV1); si no, se lanza la entrada como app.
        val k = RokuKeys.inputKey(id)
        return if (k != null) keypress(k, RokuCapabilities.INPUTS) else post("/launch/${segment(id)}", RokuCapabilities.INPUTS)
    }

    override suspend fun sendText(text: String): Result<Unit> {
        for (ch in text.codePointsList()) {
            val r = keypress("Lit_" + RokuKeys.encodeLiteral(ch), RokuCapabilities.TEXT)
            if (r.isFailure) return r
        }
        return Result.success(Unit)
    }

    override suspend fun deleteChars(count: Int): Result<Unit> {
        repeat(count.coerceIn(0, MAX_DELETE)) {
            val r = keypress("Backspace", RokuCapabilities.TEXT)
            if (r.isFailure) return r
        }
        return Result.success(Unit)
    }

    override suspend fun sendEnter() = keypress("Enter", RokuCapabilities.TEXT)

    override suspend fun info(): Result<TvInfo> {
        val i = deviceInfo ?: get("/query/device-info", RokuCapabilities.INFO).getOrElse { return Result.failure(it) }
            .let(RokuXml::deviceInfo).also { deviceInfo = it }
        return Result.success(TvInfo(i.modelName ?: i.modelNumber, i.friendlyName, i.softwareVersion, i.mac))
    }

    /** Último device-info leído (útil para el estado de energía o el nombre). */
    fun lastDeviceInfo(): RokuDeviceInfo? = deviceInfo

    private fun segment(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun String.codePointsList(): List<String> {
        val out = ArrayList<String>(length)
        var i = 0
        while (i < length) {
            val cp = codePointAt(i)
            val n = Character.charCount(cp)
            out += substring(i, i + n)
            i += n
        }
        return out
    }

    companion object {
        const val MAX_DELETE = 200
        val RESTRICTED_MESSAGE =
            "El Roku rechazó la orden. En el Roku ve a Configuración > Sistema > Configuración avanzada del sistema > " +
                "Control por aplicaciones móviles y elige «Activado» (o «Permisivo»); después vuelve a intentarlo."
        private val BASE_FEATURES = setOf(
            Feature.DPAD, Feature.MEDIA, Feature.APPS_LIST, Feature.APP_LAUNCH, Feature.FOREGROUND_APP,
            Feature.TEXT, Feature.INFO,
        )
    }
}

/** Correspondencia de teclas de la app con los nombres oficiales de ECP. */
internal object RokuKeys {
    fun of(k: RemoteKey): String? = when (k) {
        RemoteKey.UP -> "Up"; RemoteKey.DOWN -> "Down"; RemoteKey.LEFT -> "Left"; RemoteKey.RIGHT -> "Right"
        RemoteKey.OK -> "Select"; RemoteKey.BACK -> "Back"; RemoteKey.HOME -> "Home"
        RemoteKey.EXIT -> "Back"
        // La tecla «*» (opciones) del mando Roku se llama «Info» en ECP.
        RemoteKey.MENU, RemoteKey.INFO, RemoteKey.SETTINGS -> "Info"
        RemoteKey.SEARCH -> "Search"
        RemoteKey.PLAY_PAUSE -> "Play"
        RemoteKey.D0, RemoteKey.D1, RemoteKey.D2, RemoteKey.D3, RemoteKey.D4,
        RemoteKey.D5, RemoteKey.D6, RemoteKey.D7, RemoteKey.D8, RemoteKey.D9 -> "Lit_" + k.lgButton
        RemoteKey.RED, RemoteKey.GREEN, RemoteKey.YELLOW, RemoteKey.BLUE, RemoteKey.INPUT_SOURCE -> null
    }

    fun inputKey(inputId: String): String? {
        val id = inputId.lowercase()
        return when {
            id == "tvinput.dtv" -> "InputTuner"
            id == "tvinput.cvbs" || id == "tvinput.av1" -> "InputAV1"
            Regex("^tvinput\\.hdmi([1-4])$").matches(id) -> "InputHDMI" + id.last()
            else -> null
        }
    }

    /** Carácter para «Lit_»: UTF-8 codificado para URL (doc. oficial: «Lit_%E2%82%AC» para €). */
    fun encodeLiteral(ch: String): String = URLEncoder.encode(ch, "UTF-8").replace("+", "%20")
}

/**
 * Lectura tolerante del XML plano de ECP sin analizador DOM (sin DTD ni entidades externas:
 * nada de XXE). Solo se extraen etiquetas simples y atributos.
 */
internal object RokuXml {
    data class App(val id: String, val type: String?, val name: String)

    private val appRe = Regex("<app\\b([^>]*)>([^<]*)</app>")
    private val attrRe = Regex("([A-Za-z_][\\w.-]*)\\s*=\\s*\"([^\"]*)\"")

    fun tag(xml: String, name: String): String? =
        Regex("<${Regex.escape(name)}>([^<]*)</${Regex.escape(name)}>").find(xml)?.groupValues?.get(1)
            ?.let(::decode)?.trim()?.ifEmpty { null }

    private fun bool(xml: String, name: String) = tag(xml, name).equals("true", ignoreCase = true)

    fun deviceInfo(xml: String): RokuDeviceInfo {
        val network = tag(xml, "network-type")
        val wifi = tag(xml, "wifi-mac")
        val eth = tag(xml, "ethernet-mac")
        return RokuDeviceInfo(
            modelName = tag(xml, "model-name"),
            modelNumber = tag(xml, "model-number"),
            friendlyName = tag(xml, "friendly-device-name") ?: tag(xml, "user-device-name") ?: tag(xml, "default-device-name"),
            softwareVersion = listOfNotNull(tag(xml, "software-version"), tag(xml, "software-build")?.let { "build $it" })
                .joinToString(" ").ifEmpty { null },
            powerMode = tag(xml, "power-mode"),
            isTv = bool(xml, "is-tv"),
            supportsTvPowerControl = bool(xml, "supports-tv-power-control"),
            supportsAudioVolumeControl = bool(xml, "supports-audio-volume-control"),
            supportsFindRemote = bool(xml, "supports-find-remote"),
            mac = if (network == "ethernet") eth ?: wifi else wifi ?: eth,
        )
    }

    fun apps(xml: String): List<App> = appRe.findAll(xml).mapNotNull { m ->
        val attrs = attrs(m.groupValues[1])
        val id = attrs["id"]?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        App(id, attrs["type"], decode(m.groupValues[2]).trim())
    }.toList()

    /** Id de la app en primer plano; null en la pantalla de inicio (`<app>Roku</app>` sin id). */
    fun activeApp(xml: String): String? {
        val m = appRe.find(xml) ?: return null
        return attrs(m.groupValues[1])["id"]?.ifEmpty { null }
    }

    /** Nombre de la app en primer plano; null en la pantalla de inicio. */
    fun activeAppName(xml: String): String? {
        val m = appRe.find(xml) ?: return null
        if (attrs(m.groupValues[1])["id"].isNullOrEmpty()) return null
        return decode(m.groupValues[2]).trim().ifEmpty { null }
    }

    /** Estado de `/query/media-player` (`<player state="play">`); null si no hay reproductor activo. */
    fun playerState(xml: String): PlayState? {
        val m = Regex("<player\\b([^>]*)>").find(xml) ?: return null
        return when (attrs(m.groupValues[1])["state"]?.lowercase()) {
            "play" -> PlayState.PLAYING
            "pause" -> PlayState.PAUSED
            "buffer", "startup", "open" -> PlayState.BUFFERING
            else -> null // none / close / desconocido: no se supone nada
        }
    }

    private fun attrs(s: String): Map<String, String> =
        attrRe.findAll(s).associate { it.groupValues[1] to decode(it.groupValues[2]) }

    fun decode(s: String): String {
        if (!s.contains('&')) return s
        return Regex("&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos);").replace(s) { m ->
            val e = m.groupValues[1]
            when {
                e == "amp" -> "&"; e == "lt" -> "<"; e == "gt" -> ">"; e == "quot" -> "\""; e == "apos" -> "'"
                e.startsWith("#x") -> e.substring(2).toIntOrNull(16)?.let { cp -> runCatching { String(Character.toChars(cp)) }.getOrNull() } ?: m.value
                else -> e.substring(1).toIntOrNull()?.let { cp -> runCatching { String(Character.toChars(cp)) }.getOrNull() } ?: m.value
            }
        }
    }
}

/** Catálogo de capacidades Roku: nacen «pendiente de prueba» y se confirman por respuesta real. */
internal object RokuCapabilities {
    const val KEYS = "nav.keys"; const val VOLUME = "audio.volume"; const val CHANNELS = "tv.channels"
    const val MEDIA = "media.controls"; const val POWER = "power.off"; const val APPS = "apps.list"
    const val LAUNCH = "apps.launch"; const val FOREGROUND = "apps.foreground"; const val INPUTS = "input.switch"
    const val TEXT = "keyboard.text"; const val INFO = "system.info"
    val TV_ONLY = listOf(CHANNELS, INPUTS)
    private const val PROTOCOL = "Roku ECP/HTTP"

    fun initial(): Map<String, Capability> = listOf(
        Triple(KEYS, "Navegación (teclas del mando)", "Navegación"),
        Triple(VOLUME, "Volumen y silencio", "Audio"),
        Triple(CHANNELS, "Cambio de canal", "Televisión"),
        Triple(MEDIA, "Controles multimedia", "Multimedia"),
        Triple(POWER, "Apagar", "Alimentación"),
        Triple(APPS, "Lista de aplicaciones", "Aplicaciones"),
        Triple(LAUNCH, "Abrir aplicaciones", "Aplicaciones"),
        Triple(FOREGROUND, "App activa", "Aplicaciones"),
        Triple(INPUTS, "Entradas de TV", "Entradas"),
        Triple(TEXT, "Teclado de texto", "Teclado"),
        Triple(INFO, "Información del sistema", "Sistema"),
    ).associate { (id, n, c) -> id to Capability(id, n, c, PROTOCOL, CapabilityState.COMPATIBLE_PENDING_TEST) }
}

/** Ejecuta la petición sin bloquear el hilo llamante; devuelve (código, cuerpo ≤ 1 MB). */
internal suspend fun OkHttpClient.execute(req: Request, maxBytes: Long = 1_048_576): Pair<Int, String> =
    suspendCancellableCoroutine { cont ->
        val call = newCall(req)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                val r = runCatching { response.use { it.code to it.readLimited(maxBytes) } }
                r.onSuccess { if (cont.isActive) cont.resume(it) }
                    .onFailure { if (cont.isActive) cont.resumeWithException(it as? IOException ?: IOException(it)) }
            }
        })
    }

private fun Response.readLimited(maxBytes: Long): String {
    val src = body.source()
    src.request(maxBytes + 1)
    if (src.buffer.size > maxBytes) throw IOException("Respuesta demasiado grande")
    return src.buffer.readUtf8()
}

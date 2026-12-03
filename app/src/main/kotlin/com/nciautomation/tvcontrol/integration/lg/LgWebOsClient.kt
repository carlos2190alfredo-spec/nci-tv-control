package com.nciautomation.tvcontrol.integration.lg

import com.nciautomation.tvcontrol.core.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

class PairingRejectedException(message: String) : IOException(message)

data class LgEndpoint(val secure: Boolean, val port: Int) {
    companion object {
        /** webOS recientes: wss 3001 (certificado autofirmado). webOS antiguos: ws 3000. */
        val DEFAULTS = listOf(LgEndpoint(true, 3001), LgEndpoint(false, 3000))
    }
}

/**
 * Cliente SSAP para LG webOS. Sin dependencias de Android (probado en JVM con un servidor simulado).
 * - Una sesión WebSocket persistente por televisor.
 * - TLS: no se desactiva la validación; se fija la huella del certificado en el primer contacto
 *   iniciado por el usuario y se exige igual en adelante (ver SECURITY.md).
 * - El socket de puntero solo se abre hacia la misma IP del televisor.
 */
class LgWebOsClient(
    private val ip: String,
    private val credentials: LgCredentials,
    private val baseClient: OkHttpClient = OkHttpClient(),
    private val endpoints: List<LgEndpoint> = LgEndpoint.DEFAULTS,
    private val pairingTimeoutMs: Long = 90_000,
    private val requestTimeoutMs: Long = 5_000,
    private val log: (String) -> Unit = {},
) : TvAdapter {

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state

    private val _caps = MutableStateFlow(LgCapabilities.initial())
    override val capabilities: StateFlow<Map<String, Capability>> = _caps

    override val features: Set<Feature> = setOf(
        Feature.DPAD, Feature.NUMPAD, Feature.COLOR_KEYS, Feature.POINTER, Feature.SCROLL,
        Feature.VOLUME_STEP, Feature.VOLUME_SET, Feature.VOLUME_READ, Feature.MUTE, Feature.CHANNELS,
        Feature.MEDIA, Feature.POWER_OFF, Feature.APPS_LIST, Feature.APP_LAUNCH, Feature.FOREGROUND_APP,
        Feature.INPUTS, Feature.TEXT, Feature.TOAST, Feature.INFO,
    )

    private val _liveVolume = MutableStateFlow<Pair<Int, Boolean>?>(null)
    override val liveVolume: StateFlow<Pair<Int, Boolean>?> = _liveVolume
    private val _liveForeground = MutableStateFlow<String?>(null)
    override val liveForegroundApp: StateFlow<String?> = _liveForeground

    private val _kbFocus = MutableStateFlow(false)
    override val liveKeyboardFocus: StateFlow<Boolean> = _kbFocus
    private val _screenOn = MutableStateFlow<Boolean?>(null)
    override val liveScreenOn: StateFlow<Boolean?> = _screenOn

    private val connectMutex = Mutex()
    private val pointerMutex = Mutex()
    private val seq = AtomicInteger()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<SsapCodec.Incoming>>()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var pointerSocket: WebSocket? = null
    @Volatile private var activeClient: OkHttpClient? = null
    @Volatile private var activeEndpoint: LgEndpoint? = null

    // ---------- conexión ----------

    override suspend fun connect(): Result<Unit> = connectMutex.withLock {
        if (_state.value == ConnectionState.Connected && socket != null) return Result.success(Unit)
        if (!LanGuard.isLocal(ip)) {
            val e = IOException("Dirección fuera de la red local: $ip")
            _state.value = ConnectionState.Failed(e.message!!)
            return Result.failure(e)
        }
        _state.value = ConnectionState.Connecting
        var last: Throwable? = null
        for (ep in endpoints) {
            val r = tryEndpoint(ep)
            if (r.isSuccess) return r
            last = r.exceptionOrNull()
            log("endpoint ${ep.port} falló: ${last?.message}")
            if (last is PairingRejectedException) break
        }
        val msg = last?.message ?: "Sin conexión"
        _state.value = ConnectionState.Failed(msg)
        Result.failure(last ?: IOException(msg))
    }

    private suspend fun tryEndpoint(ep: LgEndpoint): Result<Unit> {
        val client = clientFor(ep)
        val registered = CompletableDeferred<String>()
        val url = "${if (ep.secure) "wss" else "ws"}://$ip:${ep.port}"
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(SsapCodec.registerMessage(credentials.clientKey))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                when (val m = SsapCodec.parse(text)) {
                    is SsapCodec.Incoming.Registered -> {
                        credentials.clientKey = m.clientKey
                        registered.complete(m.clientKey)
                    }
                    SsapCodec.Incoming.PairingPrompt -> _state.value = ConnectionState.PairingRequired
                    is SsapCodec.Incoming.Response -> when (m.id) {
                        SUB_VOLUME -> parseVolume(m.payload)?.let { _liveVolume.value = it }
                        SUB_FOREGROUND -> _liveForeground.value = m.payload.optString("appId").ifEmpty { null }
                        SUB_IME -> m.payload.optJSONObject("currentWidget")?.let { _kbFocus.value = it.optBoolean("focus", false) }
                        SUB_POWER -> parsePower(m.payload)?.let { _screenOn.value = it }
                        else -> pending.remove(m.id)?.complete(m)
                    }
                    is SsapCodec.Incoming.Error -> {
                        val id = m.id
                        if (id == SsapCodec.REGISTER_ID) registered.completeExceptionally(PairingRejectedException(m.text))
                        else if (id != null) pending.remove(id)?.complete(m)
                    }
                    SsapCodec.Incoming.Unknown -> Unit
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                registered.completeExceptionally(t)
                if (socket === webSocket) onSocketLost(t.message ?: "conexión perdida")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                registered.completeExceptionally(IOException("cerrado: $code"))
                if (socket === webSocket) onSocketLost("conexión cerrada")
            }
        }
        val ws = client.newWebSocket(Request.Builder().url(url).build(), listener)
        return try {
            withTimeout(pairingTimeoutMs) { registered.await() }
            socket = ws
            activeClient = client
            activeEndpoint = ep
            _state.value = ConnectionState.Connected
            // Empuje en tiempo real: la TV avisa cada cambio de volumen y de app activa.
            ws.send(SsapCodec.subscribe(SUB_VOLUME, "ssap://audio/getVolume"))
            ws.send(SsapCodec.subscribe(SUB_FOREGROUND, "ssap://com.webos.applicationManager/getForegroundAppInfo"))
            // Teclado remoto: la TV avisa cuando un campo de texto recibe/pierde el foco.
            ws.send(SsapCodec.subscribe(SUB_IME, "ssap://com.webos.service.ime/registerRemoteKeyboard"))
            ws.send(SsapCodec.subscribe(SUB_POWER, "ssap://com.webos.service.tvpower/power/getPowerState"))
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            ws.cancel()
            Result.failure(PairingRejectedException("Tiempo agotado: no se aceptó la vinculación en el televisor"))
        } catch (e: Throwable) {
            ws.cancel()
            Result.failure(e)
        }
    }

    private fun onSocketLost(reason: String) {
        socket = null
        pointerSocket?.cancel(); pointerSocket = null
        val err = IOException(reason)
        pending.values.forEach { it.completeExceptionally(err) }
        pending.clear()
        _state.value = ConnectionState.Failed(reason)
    }

    override fun close() {
        socket?.close(1000, null)
        pointerSocket?.close(1000, null)
        socket = null; pointerSocket = null
        _state.value = ConnectionState.Disconnected
    }

    /** Olvida la vinculación (revocación local). El usuario debe volver a aceptar en la TV. */
    fun forgetPairing() {
        credentials.clientKey = null
        credentials.certPin = null
    }

    private fun clientFor(ep: LgEndpoint): OkHttpClient {
        val b = baseClient.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
        if (ep.secure) {
            val tm = PinningTrustManager()
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf(tm), SecureRandom())
            b.sslSocketFactory(ctx.socketFactory, tm)
            b.hostnameVerifier { host, _ -> host == ip }
        }
        return b.build()
    }

    private inner class PinningTrustManager : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            throw CertificateException("certificados de cliente no soportados")

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            if (chain.isEmpty()) throw CertificateException("cadena vacía")
            val fp = sha256Hex(chain[0].encoded)
            val pinned = credentials.certPin
            if (pinned == null) credentials.certPin = fp
            else if (!MessageDigest.isEqual(pinned.toByteArray(), fp.toByteArray()))
                throw CertificateException("La huella TLS del televisor cambió (posible suplantación o restablecimiento)")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    // ---------- peticiones ----------

    internal suspend fun request(uri: String, payload: JSONObject? = null): Result<JSONObject> {
        val ws = socket ?: return Result.failure(IOException("No conectado"))
        val id = "nci_${seq.incrementAndGet()}"
        val d = CompletableDeferred<SsapCodec.Incoming>()
        pending[id] = d
        if (!ws.send(SsapCodec.request(id, uri, payload))) {
            pending.remove(id)
            return Result.failure(IOException("No se pudo enviar"))
        }
        val capId = LgCapabilities.idForUri(uri)
        return try {
            when (val m = withTimeout(requestTimeoutMs) { d.await() }) {
                is SsapCodec.Incoming.Response -> {
                    if (m.payload.has("returnValue") && !m.payload.optBoolean("returnValue", true)) {
                        val text = m.payload.optString("errorText", "rechazado por el televisor")
                        markCapability(capId, CapabilityState.UNAVAILABLE)
                        Result.failure(IOException(text))
                    } else {
                        markCapability(capId, CapabilityState.VERIFIED_DIRECT)
                        Result.success(m.payload)
                    }
                }
                is SsapCodec.Incoming.Error -> {
                    markCapability(capId, if (m.text.startsWith("401")) CapabilityState.RESTRICTED else CapabilityState.UNAVAILABLE)
                    Result.failure(IOException(m.text))
                }
                else -> Result.failure(IOException("respuesta inesperada"))
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IOException("Sin respuesta del televisor"))
        } catch (e: Throwable) {
            Result.failure(e)
        } finally {
            pending.remove(id)
        }
    }

    private fun markCapability(id: String?, st: CapabilityState) {
        if (id == null) return
        _caps.value = _caps.value.toMutableMap().also { m ->
            val c = m[id] ?: return
            m[id] = c.copy(state = st, lastVerifiedMs = System.currentTimeMillis())
        }
    }

    private suspend fun call(uri: String, payload: JSONObject? = null): Result<Unit> = request(uri, payload).map { }

    // ---------- socket de puntero ----------

    private suspend fun pointer(): WebSocket? = pointerMutex.withLock {
        pointerSocket?.let { return it }
        val path = request("ssap://com.webos.service.networkinput/getPointerInputSocket")
            .getOrNull()?.optString("socketPath").orEmpty()
        val uri = runCatching { URI(path) }.getOrNull() ?: return null
        if (uri.host != ip || uri.scheme !in listOf("ws", "wss")) {
            log("socketPath rechazado: $path")
            return null
        }
        val client = activeClient ?: return null
        val opened = CompletableDeferred<Unit>()
        val ws = client.newWebSocket(Request.Builder().url(path).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                opened.completeExceptionally(t); if (pointerSocket === webSocket) pointerSocket = null
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (pointerSocket === webSocket) pointerSocket = null
            }
        })
        try { withTimeout(requestTimeoutMs) { opened.await() } } catch (e: Throwable) { ws.cancel(); return null }
        pointerSocket = ws
        ws
    }

    private suspend fun pointerSend(text: String): Result<Unit> {
        val ws = pointer() ?: return Result.failure(IOException("Socket de puntero no disponible"))
        return if (ws.send(text)) Result.success(Unit) else Result.failure(IOException("No se pudo enviar"))
    }

    // ---------- TvAdapter ----------

    override suspend fun key(key: RemoteKey) = pointerSend(SsapCodec.pointerButton(key.lgButton)).also {
        if (it.isSuccess) markCapability("pointer.socket", CapabilityState.VERIFIED_DIRECT)
    }
    override suspend fun volumeUp() = call("ssap://audio/volumeUp")
    override suspend fun volumeDown() = call("ssap://audio/volumeDown")
    override suspend fun setVolume(level: Int) = call("ssap://audio/setVolume", JSONObject().put("volume", level.coerceIn(0, 100)))
    override suspend fun setMute(mute: Boolean) = call("ssap://audio/setMute", JSONObject().put("mute", mute))
    override suspend fun getVolume(): Result<Pair<Int, Boolean>> = request("ssap://audio/getVolume").mapCatching { p ->
        parseVolume(p) ?: throw IOException("volumen no informado")
    }.onSuccess { _liveVolume.value = it }

    private fun parseVolume(p: JSONObject): Pair<Int, Boolean>? {
        val vs = p.optJSONObject("volumeStatus")
        val v = vs?.optInt("volume", -1) ?: p.optInt("volume", -1)
        if (v < 0) return null
        val m = vs?.optBoolean("muteStatus", false) ?: p.optBoolean("mute", p.optBoolean("muted", false))
        return v to m
    }

    /** Latido: petición ligera; si el socket murió falla de inmediato. */
    override suspend fun ping(): Result<Unit> =
        if (socket == null) Result.failure(IOException("Sin conexión"))
        else request("ssap://audio/getVolume").map { p ->
            parseVolume(p)?.let { _liveVolume.value = it }
        }
    override suspend fun channelUp() = call("ssap://tv/channelUp")
    override suspend fun channelDown() = call("ssap://tv/channelDown")
    override suspend fun media(action: MediaAction) = call(
        when (action) {
            MediaAction.PLAY_PAUSE -> if (paused) "ssap://media.controls/play".also { paused = false } else "ssap://media.controls/pause".also { paused = true }
            MediaAction.PLAY -> "ssap://media.controls/play"
            MediaAction.PAUSE -> "ssap://media.controls/pause"
            MediaAction.STOP -> "ssap://media.controls/stop"
            MediaAction.REWIND -> "ssap://media.controls/rewind"
            MediaAction.FAST_FORWARD -> "ssap://media.controls/fastForward"
        },
    )
    @Volatile private var paused = false
    override suspend fun powerOff() = call("ssap://system/turnOff")

    override suspend fun listApps(): Result<List<TvApp>> =
        request("ssap://com.webos.applicationManager/listLaunchPoints").map { p ->
            val arr = p.optJSONArray("launchPoints")
            val out = LinkedHashMap<String, TvApp>()
            if (arr != null) for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isEmpty() || (o.has("visible") && !o.optBoolean("visible", true))) continue
                val icon = LgIcons.resolve(ip, o.optString("largeIcon").ifEmpty { o.optString("icon") })
                out.putIfAbsent(id, TvApp(id, o.optString("title", id), icon))
            }
            out.values.toList()
        }

    override suspend fun foregroundApp(): Result<String?> =
        request("ssap://com.webos.applicationManager/getForegroundAppInfo").map { it.optString("appId").ifEmpty { null } }
            .onSuccess { id -> _liveForeground.value = id }

    override suspend fun launchApp(id: String) = call("ssap://system.launcher/launch", JSONObject().put("id", id))

    override suspend fun listInputs(): Result<List<TvInput>> =
        request("ssap://tv/getExternalInputList").map { p ->
            val arr = p.optJSONArray("devices")
            buildList {
                if (arr != null) for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    if (id.isNotEmpty()) add(TvInput(id, o.optString("label", id), o.optBoolean("connected", false)))
                }
            }
        }

    override suspend fun setInput(id: String) = call("ssap://tv/switchInput", JSONObject().put("inputId", id))

    /** true = pantalla encendida; false = apagada/en reposo; null = estado no reconocido. */
    private fun parsePower(p: JSONObject): Boolean? {
        val st = p.optString("state").ifEmpty { p.optString("processing") }.lowercase()
        return when {
            st.isEmpty() -> null
            "active" == st || st == "on" -> true
            "off" in st || "suspend" in st || "standby" in st -> false
            else -> null
        }
    }

    override suspend fun setText(text: String) =
        call("ssap://com.webos.service.ime/insertText", JSONObject().put("text", text).put("replace", 1))

    override suspend fun sendText(text: String) =
        call("ssap://com.webos.service.ime/insertText", JSONObject().put("text", text).put("replace", 0))
    override suspend fun deleteChars(count: Int) =
        call("ssap://com.webos.service.ime/deleteCharacters", JSONObject().put("count", count))
    override suspend fun sendEnter() = call("ssap://com.webos.service.ime/sendEnterKey")

    override suspend fun pointerMove(dx: Int, dy: Int) = pointerSend(SsapCodec.pointerMove(dx, dy))
    override suspend fun pointerClick() = pointerSend(SsapCodec.pointerClick())
    override suspend fun pointerScroll(dy: Int) = pointerSend(SsapCodec.pointerScroll(dy))

    override suspend fun toast(message: String) =
        call("ssap://system.notifications/createToast", JSONObject().put("message", message))

    override suspend fun info(): Result<TvInfo> {
        val sys = request("ssap://system/getSystemInfo").getOrNull()
        val sw = request("ssap://com.webos.service.update/getCurrentSWInformation").getOrNull()
        val mac = request("ssap://com.webos.service.connectionmanager/getinfo").getOrNull()?.let { p ->
            p.optJSONObject("wifiInfo")?.optString("macAddress")?.takeIf { it.isNotEmpty() }
                ?: p.optJSONObject("wiredInfo")?.optString("macAddress")?.takeIf { it.isNotEmpty() }
        }
        if (sys == null && sw == null) return Result.failure(IOException("Información no disponible"))
        val fw = sw?.let { listOf(it.optString("major_ver"), it.optString("minor_ver")).filter { s -> s.isNotEmpty() }.joinToString(".") }
        return Result.success(
            TvInfo(
                modelName = sw?.optString("model_name")?.ifEmpty { null } ?: sys?.optString("modelName")?.ifEmpty { null },
                productName = sw?.optString("product_name")?.ifEmpty { null },
                firmware = fw?.ifEmpty { null },
                mac = mac,
            ),
        )
    }

    private companion object {
        const val SUB_VOLUME = "sub_volume"
        const val SUB_FOREGROUND = "sub_foreground"
        const val SUB_IME = "sub_ime"
        const val SUB_POWER = "sub_power"
    }

    private fun sha256Hex(b: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}

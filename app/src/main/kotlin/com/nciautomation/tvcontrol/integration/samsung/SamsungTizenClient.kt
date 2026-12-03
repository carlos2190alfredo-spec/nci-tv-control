package com.nciautomation.tvcontrol.integration.samsung

import com.nciautomation.tvcontrol.core.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** El televisor denegó el control remoto (ms.channel.unauthorized). */
class SamsungUnauthorizedException(message: String) : IOException(message)

/**
 * Cliente Samsung Tizen (2016+) por el canal «samsung.remote.control» de Smart View, el mismo
 * que usan la librería samsungtvws y la integración `samsungtv` de Home Assistant.
 * Ver docs/protocols/samsung.md (fuentes, verificado frente a supuesto).
 *
 * - wss://ip:8002 con token (TLS autofirmado → huella fijada en el primer contacto, TOFU, «ss_pin»);
 *   si el TLS no está disponible, ws://ip:8001 sin token (Tizen antiguos).
 * - Primera conexión: la TV muestra «Permitir/Denegar» → [ConnectionState.PairingRequired];
 *   al aceptar llega `ms.channel.connect` con el token («ss_token»).
 * - REST http://ip:8001/api/v2/ para información, latido y abrir apps; UPnP RenderingControl
 *   (puerto 9197) para leer/fijar el volumen si el televisor lo expone.
 * - Las órdenes por WebSocket no tienen acuse de recibo: nunca se reintentan.
 */
class SamsungTizenClient internal constructor(
    private val ip: String,
    private val port: Int,
    private val secrets: DeviceSecrets,
    http: OkHttpClient,
    private val appName: String,
    private val log: (String) -> Unit,
    /** Solo pruebas: false = ws:// sin TLS en [port]. Producción siempre wss. */
    private val tls: Boolean,
    private val restPort: Int,
    private val upnpPort: Int,
    private val upnpPath: String,
    private val pairingTimeoutMs: Long,
    private val replyTimeoutMs: Long,
) : TvAdapter {

    constructor(
        ip: String,
        port: Int = 8002,
        secrets: DeviceSecrets,
        http: OkHttpClient = OkHttpClient(),
        appName: String = "NCI TV Control",
        log: (String) -> Unit = {},
    ) : this(ip, port, secrets, http, appName, log, tls = true, restPort = 8001, upnpPort = 9197,
        upnpPath = "/upnp/control/RenderingControl1", pairingTimeoutMs = 60_000, replyTimeoutMs = 4_000)

    private val base: OkHttpClient = http.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false)
        .build()
    /** REST/UPnP: mismo pool (keep-alive), sin reintentos implícitos. */
    private val rest: OkHttpClient = base.newBuilder()
        .readTimeout(4, TimeUnit.SECONDS).callTimeout(5, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).build()
    private val pingClient: OkHttpClient = rest.newBuilder()
        .connectTimeout(2, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS).callTimeout(2, TimeUnit.SECONDS).build()
    private val wsPlain: OkHttpClient = base.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS).build() // sin ping automático: el latido de la sesión vigila la vida
    private val wsSecure: OkHttpClient by lazy {
        val tm = PinningTrustManager()
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), SecureRandom()) }
        wsPlain.newBuilder().sslSocketFactory(ctx.socketFactory, tm).hostnameVerifier { host, _ -> host == ip }.build()
    }

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state
    private val _caps = MutableStateFlow(SamsungCapabilities.initial())
    override val capabilities: StateFlow<Map<String, Capability>> = _caps

    @Volatile private var upnpVolume = false
    override val features: Set<Feature>
        get() = if (upnpVolume) BASE_FEATURES + setOf(Feature.VOLUME_SET, Feature.VOLUME_READ) else BASE_FEATURES

    private val _liveVolume = MutableStateFlow<Pair<Int, Boolean>?>(null)
    override val liveVolume: StateFlow<Pair<Int, Boolean>?> = _liveVolume

    private val connectMutex = Mutex()
    private val appsMutex = Mutex()
    private val iconMutex = Mutex()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var appsReply: CompletableDeferred<JSONArray>? = null
    @Volatile private var iconReply: CompletableDeferred<JSONObject>? = null
    /** appId → (app_type, ruta del icono) según `ed.installedApp.get`. */
    private val appMeta = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, String?>>()
    private val iconCache = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > ICON_CACHE_ENTRIES
    }
    @Volatile private var lastLaunched: String? = null
    @Volatile private var paused = false
    private val textBuffer = StringBuilder()
    @Volatile private var textSessionStarted = false

    private data class Endpoint(val secure: Boolean, val port: Int, val useToken: Boolean)

    // ---------- conexión ----------

    override suspend fun connect(): Result<Unit> = connectMutex.withLock {
        if (_state.value == ConnectionState.Connected && socket != null) return Result.success(Unit)
        if (!LanGuard.isLocal(ip)) return fail(IOException("Dirección fuera de la red local: $ip"))
        _state.value = ConnectionState.Connecting
        // Los Tizen 2016-2017 no usan token (TokenAuthSupport ausente/false) → canal ws 8001.
        val device = restJson("/api/v2/", pingClient, SamsungCapabilities.INFO).getOrNull()?.optJSONObject("device")
        val tokenAuth = device?.optString("TokenAuthSupport")?.lowercase()
        val endpoints = buildList {
            if (!tls) add(Endpoint(false, port, useToken = true))
            else {
                if (tokenAuth != "false") add(Endpoint(true, port, useToken = true))
                add(Endpoint(false, restPort, useToken = false))
            }
        }
        var last: Throwable? = null
        for (ep in endpoints) {
            val r = tryEndpoint(ep)
            if (r.isSuccess) {
                probeUpnp()
                return Result.success(Unit)
            }
            last = r.exceptionOrNull()
            log("Samsung ${ep.port}: ${last?.message}")
            if (last is SamsungUnauthorizedException || last is PairingTimeoutException) break
        }
        fail(last ?: IOException("Sin conexión"))
    }

    private class PairingTimeoutException(m: String) : IOException(m)

    private fun fail(e: Throwable): Result<Nothing> {
        _state.value = ConnectionState.Failed(e.message ?: "Sin conexión")
        return Result.failure(e)
    }

    private fun channelUrl(ep: Endpoint): HttpUrl {
        val b = HttpUrl.Builder().scheme(if (ep.secure) "https" else "http").host(ip).port(ep.port)
            .encodedPath("/api/v2/channels/samsung.remote.control")
            .addQueryParameter("name", appName.encodeUtf8().base64())
        val token = secrets[KEY_TOKEN]
        if (ep.useToken && !token.isNullOrBlank()) b.addQueryParameter("token", token)
        return b.build()
    }

    private suspend fun tryEndpoint(ep: Endpoint): Result<Unit> {
        val handshake = CompletableDeferred<Unit>()
        val hadToken = !secrets[KEY_TOKEN].isNullOrBlank()
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                // Sin token, la TV muestra el aviso «Permitir» en pantalla.
                if (!hadToken) _state.value = ConnectionState.PairingRequired
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val o = runCatching { JSONObject(text) }.getOrNull() ?: return
                val data = o.opt("data")
                when (o.optString("event")) {
                    EV_CONNECT -> {
                        (data as? JSONObject)?.optString("token")?.takeIf { it.isNotBlank() }?.let { secrets[KEY_TOKEN] = it }
                        handshake.complete(Unit)
                    }
                    EV_UNAUTHORIZED -> {
                        mark(SamsungCapabilities.KEYS, CapabilityState.RESTRICTED)
                        handshake.completeExceptionally(SamsungUnauthorizedException(UNAUTHORIZED_MESSAGE))
                    }
                    EV_TIMEOUT -> handshake.completeExceptionally(
                        PairingTimeoutException("No se respondió al aviso del televisor a tiempo. Vuelve a intentarlo y elige «Permitir»."),
                    )
                    EV_INSTALLED_APPS -> {
                        val list = (data as? JSONObject)?.optJSONArray("data") ?: (data as? JSONArray) ?: JSONArray()
                        appsReply?.complete(list)
                    }
                    EV_ICON -> (data as? JSONObject)?.let { iconReply?.complete(it) }
                    EV_IME_START, EV_IME_END -> synchronized(textBuffer) { textBuffer.setLength(0); textSessionStarted = false }
                    "ms.error" -> log("Samsung ms.error: ${(data as? JSONObject)?.optString("message")}")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                handshake.completeExceptionally(IOException(t.message ?: "fallo de conexión", t))
                if (socket === webSocket) onSocketLost(t.message ?: "conexión perdida")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                handshake.completeExceptionally(IOException("cerrado: $code"))
                if (socket === webSocket) onSocketLost("conexión cerrada")
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
            }
        }
        val client = if (ep.secure) wsSecure else wsPlain
        val ws = client.newWebSocket(Request.Builder().url(channelUrl(ep)).build(), listener)
        return try {
            withTimeout(pairingTimeoutMs) { handshake.await() }
            socket = ws
            _state.value = ConnectionState.Connected
            mark(SamsungCapabilities.KEYS, CapabilityState.VERIFIED_DIRECT)
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            ws.cancel()
            Result.failure(PairingTimeoutException("Tiempo agotado: no se aceptó el control remoto en el televisor"))
        } catch (e: Throwable) {
            ws.cancel()
            Result.failure(e)
        }
    }

    private fun onSocketLost(reason: String) {
        socket = null
        appsReply?.completeExceptionally(IOException(reason))
        iconReply?.completeExceptionally(IOException(reason))
        _state.value = ConnectionState.Failed(reason)
    }

    override fun close() {
        val s = socket
        socket = null
        s?.close(1000, null)
        _state.value = ConnectionState.Disconnected
    }

    /** Olvida token y huella TLS. La TV volverá a preguntar. */
    fun forgetPairing() {
        secrets[KEY_TOKEN] = null
        secrets[KEY_PIN] = null
    }

    private inner class PinningTrustManager : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            throw CertificateException("certificados de cliente no soportados")

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            if (chain.isEmpty()) throw CertificateException("cadena vacía")
            val fp = sha256Hex(chain[0].encoded)
            val pinned = secrets[KEY_PIN]
            if (pinned == null) secrets[KEY_PIN] = fp
            else if (!MessageDigest.isEqual(pinned.toByteArray(), fp.toByteArray()))
                throw CertificateException("La huella TLS del televisor cambió (posible suplantación o restablecimiento)")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    // ---------- envío ----------

    private fun send(o: JSONObject, capId: String?): Result<Unit> {
        val ws = socket ?: return Result.failure(IOException("No conectado"))
        return if (ws.send(o.toString())) {
            mark(capId, CapabilityState.VERIFIED_DIRECT); Result.success(Unit)
        } else Result.failure(IOException("No se pudo enviar"))
    }

    private fun remote(params: JSONObject) = JSONObject().put("method", "ms.remote.control").put("params", params)

    private fun emit(event: String, data: JSONObject? = null, to: String = "host") =
        JSONObject().put("method", "ms.channel.emit").put(
            "params", JSONObject().put("event", event).put("to", to).also { p -> if (data != null) p.put("data", data) },
        )

    private fun click(code: String, capId: String = SamsungCapabilities.KEYS): Result<Unit> = send(
        remote(JSONObject().put("Cmd", "Click").put("DataOfCmd", code).put("Option", "false").put("TypeOfRemote", "SendRemoteKey")),
        capId,
    )

    private fun mark(id: String?, st: CapabilityState) {
        if (id == null) return
        _caps.value = _caps.value.toMutableMap().also { m ->
            val c = m[id] ?: return
            m[id] = c.copy(state = st, lastVerifiedMs = System.currentTimeMillis())
        }
    }

    // ---------- REST / UPnP ----------

    private fun restUrl(path: String): HttpUrl =
        HttpUrl.Builder().scheme("http").host(ip).port(restPort).encodedPath(path).build()

    private suspend fun restCall(req: Request, c: OkHttpClient, capId: String?): Result<Pair<Int, String>> {
        if (!LanGuard.isLocal(ip)) return Result.failure(IOException("Dirección fuera de la red local: $ip"))
        return try {
            val (code, body) = c.await(req)
            when (code) {
                in 200..299 -> mark(capId, CapabilityState.VERIFIED_DIRECT)
                401, 403 -> mark(capId, CapabilityState.RESTRICTED)
            }
            Result.success(code to body)
        } catch (e: IOException) {
            Result.failure(IOException("Sin respuesta del televisor (${e.message ?: "red"})", e))
        }
    }

    private suspend fun restJson(path: String, c: OkHttpClient = rest, capId: String? = null): Result<JSONObject> =
        restCall(Request.Builder().url(restUrl(path)).build(), c, capId).mapCatching { (code, body) ->
            if (code !in 200..299) throw IOException("El televisor respondió HTTP $code")
            JSONObject(body)
        }

    private suspend fun soap(method: String, extra: String = "", c: OkHttpClient = rest): Result<String> {
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>" +
            "<u:$method xmlns:u=\"$RC_SERVICE\"><InstanceID>0</InstanceID><Channel>Master</Channel>$extra</u:$method>" +
            "</s:Body></s:Envelope>"
        val req = Request.Builder()
            .url(HttpUrl.Builder().scheme("http").host(ip).port(upnpPort).encodedPath(upnpPath).build())
            .header("SOAPACTION", "\"$RC_SERVICE#$method\"")
            .post(body.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
            .build()
        return restCall(req, c, SamsungCapabilities.UPNP).mapCatching { (code, xml) ->
            if (code !in 200..299) throw IOException("UPnP HTTP $code")
            xml
        }
    }

    private fun soapValue(xml: String, tag: String): String? =
        Regex("<(?:\\w+:)?$tag>\\s*([^<]*?)\\s*</(?:\\w+:)?$tag>").find(xml)?.groupValues?.get(1)?.ifEmpty { null }

    private suspend fun probeUpnp() {
        upnpVolume = soap("GetVolume", c = pingClient).getOrNull()?.let { soapValue(it, "CurrentVolume")?.toIntOrNull() } != null
        if (!upnpVolume) mark(SamsungCapabilities.UPNP, CapabilityState.UNAVAILABLE)
    }

    // ---------- TvAdapter ----------

    override suspend fun ping(): Result<Unit> {
        if (socket == null) return Result.failure(IOException("Sin conexión"))
        return restJson("/api/v2/", pingClient).map { }
    }

    override suspend fun key(key: RemoteKey): Result<Unit> {
        val code = SamsungKeys.of(key) ?: return Result.failure(UnsupportedOperationException("Tecla no disponible en Samsung"))
        return click(code)
    }

    override suspend fun volumeUp() = click("KEY_VOLUP", SamsungCapabilities.VOLUME)
    override suspend fun volumeDown() = click("KEY_VOLDOWN", SamsungCapabilities.VOLUME)

    override suspend fun setMute(mute: Boolean): Result<Unit> {
        if (upnpVolume) {
            val r = soap("SetMute", "<DesiredMute>${if (mute) 1 else 0}</DesiredMute>")
            if (r.isSuccess) return Result.success(Unit)
        }
        // Sin UPnP solo existe KEY_MUTE (alterna): se envía una vez, nunca se reintenta.
        return click("KEY_MUTE", SamsungCapabilities.VOLUME)
    }

    override suspend fun setVolume(level: Int): Result<Unit> {
        if (!upnpVolume) return Result.failure(UnsupportedOperationException("Este televisor no expone el volumen por UPnP"))
        return soap("SetVolume", "<DesiredVolume>${level.coerceIn(0, 100)}</DesiredVolume>").map { }
    }

    override suspend fun getVolume(): Result<Pair<Int, Boolean>> {
        if (!upnpVolume) return Result.failure(UnsupportedOperationException("Este televisor no expone el volumen por UPnP"))
        val v = soap("GetVolume").mapCatching { soapValue(it, "CurrentVolume")?.toIntOrNull() ?: throw IOException("Volumen no informado") }
        val vol = v.getOrElse { return Result.failure(it) }
        val mute = soap("GetMute").getOrNull()?.let { soapValue(it, "CurrentMute") }.let { it == "1" || it.equals("true", true) }
        return Result.success((vol to mute).also { _liveVolume.value = it })
    }

    override suspend fun channelUp() = click("KEY_CHUP", SamsungCapabilities.CHANNELS)
    override suspend fun channelDown() = click("KEY_CHDOWN", SamsungCapabilities.CHANNELS)
    /** KEY_POWER alterna encendido/apagado: con la sesión activa la TV está encendida. */
    override suspend fun powerOff() = click("KEY_POWER", SamsungCapabilities.POWER)

    override suspend fun media(action: MediaAction): Result<Unit> = click(
        when (action) {
            MediaAction.PLAY -> "KEY_PLAY".also { paused = false }
            MediaAction.PAUSE -> "KEY_PAUSE".also { paused = true }
            MediaAction.PLAY_PAUSE -> (if (paused) "KEY_PLAY" else "KEY_PAUSE").also { paused = !paused }
            MediaAction.STOP -> "KEY_STOP"
            MediaAction.REWIND -> "KEY_REWIND"
            MediaAction.FAST_FORWARD -> "KEY_FF"
        },
        SamsungCapabilities.MEDIA,
    )

    override suspend fun listApps(): Result<List<TvApp>> = appsMutex.withLock {
        if (socket == null) return Result.failure(IOException("No conectado"))
        val reply = CompletableDeferred<JSONArray>()
        appsReply = reply
        val viaSocket = try {
            send(emit(EV_INSTALLED_APPS), null).getOrThrow()
            withTimeout(replyTimeoutMs) { reply.await() }
        } catch (e: TimeoutCancellationException) {
            null
        } catch (e: IOException) {
            null
        } finally {
            appsReply = null
        }
        if (viaSocket != null) {
            val apps = parseInstalledApps(viaSocket)
            mark(SamsungCapabilities.APPS, CapabilityState.VERIFIED_DIRECT)
            return Result.success(apps)
        }
        // Modelos 2020+: ed.installedApp.get no responde. Se consulta por REST una lista corta de ids conocidos.
        log("Samsung: sin lista de apps por WebSocket; sondeo REST de apps conocidas")
        val found = probeKnownApps()
        if (found.isEmpty()) {
            mark(SamsungCapabilities.APPS, CapabilityState.UNAVAILABLE)
            Result.failure(IOException("Este televisor no publica su lista de apps"))
        } else {
            mark(SamsungCapabilities.APPS, CapabilityState.ASSISTED_NAVIGATION)
            Result.success(found)
        }
    }

    internal fun parseInstalledApps(arr: JSONArray): List<TvApp> {
        val out = LinkedHashMap<String, TvApp>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("appId").trim()
            if (id.isEmpty() || out.containsKey(id)) continue
            val icon = o.optString("icon").trim().takeIf { it.startsWith("/") && !it.startsWith("//") && it.length < 512 }
            appMeta[id] = o.optInt("app_type", APP_TYPE_WEB) to icon
            out[id] = TvApp(id, o.optString("name").ifBlank { id }, null)
        }
        return out.values.toList()
    }

    private suspend fun probeKnownApps(): List<TvApp> = coroutineScope {
        KNOWN_APPS.map { (fallbackName, ids) ->
            async {
                for (id in ids) {
                    val o = restJson("/api/v2/applications/$id", pingClient).getOrNull() ?: continue
                    if (o.optString("id").isNotEmpty() || o.optString("name").isNotEmpty())
                        return@async TvApp(id, o.optString("name").ifBlank { fallbackName }, null)
                }
                null
            }
        }.awaitAll().filterNotNull()
    }

    /**
     * Icono por el canal de control (`ed.apps.icon`, imagen base64). Caché en memoria (LRU)
     * y límite de 1 MB por icono. Si la TV no responde (modelos recientes), null.
     */
    override suspend fun appIcon(app: TvApp): ByteArray? {
        synchronized(iconCache) { iconCache[app.id] }?.let { return it }
        val path = appMeta[app.id]?.second ?: return null
        if (socket == null) return null
        return iconMutex.withLock {
            synchronized(iconCache) { iconCache[app.id] }?.let { return@withLock it }
            val reply = CompletableDeferred<JSONObject>()
            iconReply = reply
            val data = try {
                send(emit(EV_ICON, JSONObject().put("iconPath", path)), null).getOrThrow()
                withTimeout(replyTimeoutMs) {
                    var d = reply.await()
                    // Si la respuesta indica otra ruta, es tardía de una petición anterior: se ignora.
                    while (d.optString("iconPath").let { it.isNotEmpty() && it != path }) {
                        val next = CompletableDeferred<JSONObject>(); iconReply = next; d = next.await()
                    }
                    d
                }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException && e !is TimeoutCancellationException) throw e
                null
            } finally {
                iconReply = null
            }
            val bytes = data?.let { decodeIcon(it.optString("imageBase64")) }
            if (bytes != null) {
                mark(SamsungCapabilities.ICONS, CapabilityState.VERIFIED_DIRECT)
                synchronized(iconCache) { iconCache[app.id] = bytes }
            }
            bytes
        }
    }

    internal fun decodeIcon(b64: String): ByteArray? {
        val raw = b64.substringAfter("base64,").trim()
        if (raw.isEmpty() || raw.length > MAX_ICON_BYTES / 3 * 4 + 8) return null
        val bytes = raw.decodeBase64()?.toByteArray() ?: return null
        return bytes.takeIf { it.isNotEmpty() && it.size <= MAX_ICON_BYTES }
    }

    override suspend fun launchApp(id: String): Result<Unit> {
        if (id.isEmpty() || id.length > 200 || id.contains('/')) return Result.failure(IllegalArgumentException("Id de app no válido"))
        // REST primero: es la vía con respuesta comprobable (la del canal WS no tiene acuse).
        val r = restCall(Request.Builder().url(restUrl("/api/v2/applications/$id")).post(ByteArray(0).toRequestBody(null)).build(), rest, null)
        val ok = (r.getOrNull()?.first ?: 0) in 200..299
        val result = if (ok) {
            mark(SamsungCapabilities.LAUNCH, CapabilityState.VERIFIED_DIRECT); Result.success(Unit)
        } else {
            val type = appMeta[id]?.first ?: APP_TYPE_WEB
            send(
                emit(
                    "ed.apps.launch",
                    JSONObject().put("appId", id).put("action_type", if (type == APP_TYPE_WEB) "DEEP_LINK" else "NATIVE_LAUNCH").put("metaTag", ""),
                ),
                SamsungCapabilities.LAUNCH,
            )
        }
        if (result.isSuccess) lastLaunched = id
        return result
    }

    /**
     * No hay API de «app en primer plano». Se comprueba por REST si la última app abierta desde
     * esta app sigue visible (`visible: true`); en otro caso, null (desconocida).
     */
    override suspend fun foregroundApp(): Result<String?> {
        val id = lastLaunched ?: return Result.success(null)
        return restJson("/api/v2/applications/$id", pingClient).map { o -> if (o.optBoolean("visible", false)) id else null }
    }

    override suspend fun sendText(text: String): Result<Unit> {
        if (text.isEmpty()) return Result.success(Unit)
        // SendInputString REEMPLAZA el campo: se mantiene el texto acumulado y se envía completo.
        val full = synchronized(textBuffer) { textBuffer.append(text).toString() }
        if (!textSessionStarted) {
            send(emit("custom.remote.textReceived", to = "broadcast"), null) // algunos modelos lo exigen
            textSessionStarted = true
        }
        return sendInputString(full)
    }

    override suspend fun deleteChars(count: Int): Result<Unit> {
        val full = synchronized(textBuffer) {
            val n = count.coerceIn(0, textBuffer.length)
            textBuffer.setLength(textBuffer.length - n); textBuffer.toString()
        }
        return sendInputString(full)
    }

    private fun sendInputString(full: String) = send(
        remote(JSONObject().put("Cmd", full.encodeUtf8().base64()).put("DataOfCmd", "base64").put("TypeOfRemote", "SendInputString")),
        SamsungCapabilities.TEXT,
    )

    override suspend fun sendEnter(): Result<Unit> {
        synchronized(textBuffer) { textBuffer.setLength(0) }
        textSessionStarted = false
        return send(remote(JSONObject().put("TypeOfRemote", "SendInputEnd")), SamsungCapabilities.TEXT)
    }

    override suspend fun pointerMove(dx: Int, dy: Int) = send(
        remote(
            JSONObject().put("Cmd", "Move")
                .put("Position", JSONObject().put("x", dx).put("y", dy).put("Time", "0"))
                .put("TypeOfRemote", "ProcessMouseDevice"),
        ),
        SamsungCapabilities.POINTER,
    )

    override suspend fun pointerClick() =
        send(remote(JSONObject().put("Cmd", "LeftClick").put("TypeOfRemote", "ProcessMouseDevice")), SamsungCapabilities.POINTER)

    override suspend fun info(): Result<TvInfo> = restJson("/api/v2/", rest, SamsungCapabilities.INFO).mapCatching { o ->
        val d = o.optJSONObject("device") ?: throw IOException("Información no disponible")
        fun s(k: String) = d.optString(k).trim().ifEmpty { null }
        TvInfo(
            modelName = s("modelName") ?: s("model"),
            productName = s("name")?.let(::htmlDecode),
            firmware = s("firmwareVersion") ?: listOfNotNull(s("OS"), o.optString("version").ifEmpty { null }).joinToString(" ").ifEmpty { null },
            mac = s("wifiMac")?.lowercase(),
        )
    }

    private fun htmlDecode(s: String) =
        s.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    companion object {
        const val KEY_TOKEN = "ss_token"
        const val KEY_PIN = "ss_pin"
        const val MAX_ICON_BYTES = 1_048_576
        private const val ICON_CACHE_ENTRIES = 48
        private const val APP_TYPE_WEB = 2
        private const val RC_SERVICE = "urn:schemas-upnp-org:service:RenderingControl:1"
        const val EV_CONNECT = "ms.channel.connect"
        const val EV_UNAUTHORIZED = "ms.channel.unauthorized"
        const val EV_TIMEOUT = "ms.channel.timeOut"
        const val EV_INSTALLED_APPS = "ed.installedApp.get"
        const val EV_ICON = "ed.apps.icon"
        const val EV_IME_START = "ms.remote.imeStart"
        const val EV_IME_END = "ms.remote.imeEnd"

        val UNAUTHORIZED_MESSAGE =
            "El televisor denegó el control. En la TV ve a Configuración > General > Administrador de dispositivos externos > " +
                "Administrador de conexión de dispositivos, elimina «NCI TV Control» de la lista de denegados y vuelve a conectar eligiendo «Permitir»."

        private val BASE_FEATURES = setOf(
            Feature.DPAD, Feature.NUMPAD, Feature.COLOR_KEYS, Feature.POINTER, Feature.VOLUME_STEP, Feature.MUTE,
            Feature.CHANNELS, Feature.MEDIA, Feature.POWER_OFF, Feature.APPS_LIST, Feature.APP_LAUNCH, Feature.TEXT, Feature.INFO,
        )

        /** Ids de tienda recopilados por la comunidad (cambian por año/región); el primero que la TV reconoce gana. */
        internal val KNOWN_APPS: List<Pair<String, List<String>>> = listOf(
            "Netflix" to listOf("3201907018807", "11101200001", "org.tizen.netflix-app"),
            "YouTube" to listOf("111299001912"),
            "Prime Video" to listOf("3201910019365", "3201512006785"),
            "Disney+" to listOf("3201901017640", "MCmYXNxgcu.DisneyPlus"),
            "Apple TV" to listOf("3201807016597"),
            "Max" to listOf("3202301029760"),
            "Spotify" to listOf("3201606009684"),
            "Plex" to listOf("3201512006963"),
            "Internet" to listOf("org.tizen.browser"),
        )
    }
}

/** Códigos KEY_* del canal remoto Samsung. */
internal object SamsungKeys {
    fun of(k: RemoteKey): String? = when (k) {
        RemoteKey.UP -> "KEY_UP"; RemoteKey.DOWN -> "KEY_DOWN"; RemoteKey.LEFT -> "KEY_LEFT"; RemoteKey.RIGHT -> "KEY_RIGHT"
        RemoteKey.OK -> "KEY_ENTER"; RemoteKey.BACK -> "KEY_RETURN"; RemoteKey.HOME -> "KEY_HOME"; RemoteKey.MENU -> "KEY_MENU"
        RemoteKey.EXIT -> "KEY_EXIT"; RemoteKey.INFO -> "KEY_INFO"
        RemoteKey.RED -> "KEY_RED"; RemoteKey.GREEN -> "KEY_GREEN"; RemoteKey.YELLOW -> "KEY_YELLOW"
        RemoteKey.BLUE -> "KEY_CYAN" // en el mando Samsung la tecla azul se llama KEY_CYAN
        RemoteKey.D0, RemoteKey.D1, RemoteKey.D2, RemoteKey.D3, RemoteKey.D4,
        RemoteKey.D5, RemoteKey.D6, RemoteKey.D7, RemoteKey.D8, RemoteKey.D9 -> "KEY_" + k.lgButton
        RemoteKey.SETTINGS -> "KEY_TOOLS"
        RemoteKey.PLAY_PAUSE -> "KEY_PLAY"
        RemoteKey.INPUT_SOURCE -> "KEY_SOURCE"
        RemoteKey.SEARCH -> null
    }
}

internal object SamsungCapabilities {
    const val KEYS = "nav.keys"; const val VOLUME = "audio.volume"; const val UPNP = "audio.volume.read"
    const val CHANNELS = "tv.channels"; const val MEDIA = "media.controls"; const val POWER = "power.off"
    const val APPS = "apps.list"; const val ICONS = "apps.icons"; const val LAUNCH = "apps.launch"
    const val TEXT = "keyboard.text"; const val POINTER = "pointer"; const val INFO = "system.info"

    fun initial(): Map<String, Capability> = listOf(
        Triple(KEYS, "Navegación (teclas del mando)", "Navegación"),
        Triple(VOLUME, "Volumen por teclas y silencio", "Audio"),
        Triple(UPNP, "Leer y fijar volumen (UPnP)", "Audio"),
        Triple(CHANNELS, "Cambio de canal", "Televisión"),
        Triple(MEDIA, "Controles multimedia", "Multimedia"),
        Triple(POWER, "Apagar", "Alimentación"),
        Triple(APPS, "Lista de aplicaciones", "Aplicaciones"),
        Triple(ICONS, "Iconos de aplicaciones", "Aplicaciones"),
        Triple(LAUNCH, "Abrir aplicaciones", "Aplicaciones"),
        Triple(TEXT, "Teclado de texto", "Teclado"),
        Triple(POINTER, "Puntero (mouse virtual)", "Navegación"),
        Triple(INFO, "Información del sistema", "Sistema"),
    ).associate { (id, n, c) ->
        id to Capability(id, n, c, if (id == UPNP) "UPnP RenderingControl" else "Samsung Smart View (WebSocket/REST)", CapabilityState.COMPATIBLE_PENDING_TEST)
    }
}

private fun sha256Hex(b: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

/** Petición asíncrona: (código, cuerpo ≤ 1 MB). */
private suspend fun OkHttpClient.await(req: Request, maxBytes: Long = 1_048_576): Pair<Int, String> =
    suspendCancellableCoroutine { cont ->
        val call = newCall(req)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                runCatching {
                    response.use { r ->
                        val src = r.body.source()
                        src.request(maxBytes + 1)
                        if (src.buffer.size > maxBytes) throw IOException("Respuesta demasiado grande")
                        r.code to src.buffer.readUtf8()
                    }
                }.onSuccess { if (cont.isActive) cont.resume(it) }
                    .onFailure { if (cont.isActive) cont.resumeWithException(it as? IOException ?: IOException(it)) }
            }
        })
    }

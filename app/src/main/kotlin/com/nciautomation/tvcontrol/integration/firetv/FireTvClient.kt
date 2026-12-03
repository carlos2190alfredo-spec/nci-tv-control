package com.nciautomation.tvcontrol.integration.firetv

import com.nciautomation.tvcontrol.core.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** La TV revocó o no reconoce el token del cliente (HTTP 401/403). */
class FireTvUnauthorizedException(message: String) : IOException(message)

/**
 * EXPERIMENTAL. Cliente de la API local «Fire TV Remote» (servicio *Turnstile*, HTTPS 8080) que usa
 * la app oficial Amazon Fire TV. No hay documentación oficial: el protocolo procede de ingeniería
 * inversa publicada por la comunidad (ver docs/protocols/firetv.md).
 *
 * Flujo: DIAL `POST http://ip:8009/apps/FireTVRemote` (despierta el servicio) →
 * `POST /v1/FireTV/pin/display` → la TV muestra un PIN de 4 dígitos ([ConnectionState.PinRequired]) →
 * [submitPin] → `POST /v1/FireTV/pin/verify` → token («ftv_token»). [connect] queda suspendido
 * hasta que se introduce el PIN o vence el plazo.
 * TLS: certificado de la TV fijado en el primer contacto (TOFU, «ftv_pin»).
 */
class FireTvClient internal constructor(
    private val ip: String,
    private val port: Int,
    private val secrets: DeviceSecrets,
    http: OkHttpClient,
    private val friendlyName: String,
    private val log: (String) -> Unit,
    /** Solo pruebas: false = http:// en [port]. Producción siempre https. */
    private val tls: Boolean,
    private val dialPort: Int,
    private val pinTimeoutMs: Long,
) : TvAdapter {

    constructor(
        ip: String,
        port: Int = 8080,
        secrets: DeviceSecrets,
        http: OkHttpClient = OkHttpClient(),
        friendlyName: String = "NCI TV Control",
        log: (String) -> Unit = {},
    ) : this(ip, port, secrets, http, friendlyName, log, tls = true, dialPort = 8009, pinTimeoutMs = 120_000)

    private val client: OkHttpClient = http.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false)
        .also { b ->
            if (tls) {
                val tm = PinningTrustManager()
                val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), SecureRandom()) }
                b.sslSocketFactory(ctx.socketFactory, tm).hostnameVerifier { host, _ -> host == ip }
            }
        }
        .build()
    /** Teclas y toggles: 3 s como la app oficial y sin reintento automático. */
    private val keyClient: OkHttpClient = client.newBuilder().callTimeout(3, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
    private val pingClient: OkHttpClient = client.newBuilder()
        .connectTimeout(2, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS).callTimeout(2, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).build()

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state
    private val _caps = MutableStateFlow(FireTvCapabilities.initial())
    override val capabilities: StateFlow<Map<String, Capability>> = _caps

    @Volatile private var volumeSupported = false
    override val features: Set<Feature>
        get() = if (volumeSupported) BASE_FEATURES + setOf(Feature.VOLUME_STEP, Feature.MUTE) else BASE_FEATURES

    private val connectMutex = Mutex()
    @Volatile private var pinWait: CompletableDeferred<Unit>? = null
    @Volatile private var v2 = true
    @Volatile private var lastStatus: JSONObject? = null
    private val shortcuts = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val textBuffer = StringBuilder()
    @Volatile private var keyboardV2: Boolean? = null

    // ---------- conexión y vinculación ----------

    override suspend fun connect(): Result<Unit> = connectMutex.withLock {
        if (_state.value == ConnectionState.Connected) return Result.success(Unit)
        if (!LanGuard.isLocal(ip)) return fail(IOException("Dirección fuera de la red local: $ip"))
        _state.value = ConnectionState.Connecting
        dialWake()
        var status: JSONObject? = null
        if (!secrets[KEY_TOKEN].isNullOrBlank()) {
            val r = getJson(apiUrl("/v1/FireTV/status"), FireTvCapabilities.INFO)
            status = r.getOrNull()
            val e = r.exceptionOrNull()
            if (e is FireTvUnauthorizedException) secrets[KEY_TOKEN] = null // token revocado → vincular de nuevo
            else if (e != null) return fail(e)
        }
        if (status == null) {
            pair().onFailure { return fail(it) }
            status = getJson(apiUrl("/v1/FireTV/status"), FireTvCapabilities.INFO).getOrElse { return fail(it) }
        }
        lastStatus = status
        // turnstileVersion vacío = API «v1» (rutas /v1/FireTV y /v1/FireTV/apps).
        v2 = status.optString("turnstileVersion").isNotEmpty()
        val dev = getJson(apiUrl(if (v2) "/v1/FireTV2" else "/v1/FireTV"), null).getOrNull()
        volumeSupported = dev?.optBoolean("isVolumeControlsSupported", false) == true
        if (!volumeSupported) mark(FireTvCapabilities.VOLUME, CapabilityState.UNAVAILABLE)
        _state.value = ConnectionState.Connected
        Result.success(Unit)
    }

    private suspend fun pair(): Result<Unit> {
        val shown = post(apiUrl("/v1/FireTV/pin/display"), JSONObject().put("friendlyName", friendlyName), client, FireTvCapabilities.PAIRING, auth = false)
        shown.onFailure { return Result.failure(it) }
        val wait = CompletableDeferred<Unit>()
        pinWait = wait
        _state.value = ConnectionState.PinRequired(digits = 4)
        return try {
            withTimeout(pinTimeoutMs) { wait.await() }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            cancelPin()
            Result.failure(IOException("Tiempo agotado: no se introdujo el PIN que muestra el televisor"))
        } finally {
            pinWait = null
        }
    }

    /** Envía el PIN de 4 dígitos mostrado en la TV. Nunca se reintenta solo. */
    override suspend fun submitPin(pin: String): Result<Unit> {
        val wait = pinWait ?: return Result.failure(IllegalStateException("No hay una vinculación en curso"))
        val p = pin.trim()
        if (!Regex("^[0-9]{4}$").matches(p)) return Result.failure(IllegalArgumentException("El PIN debe tener 4 dígitos"))
        val r = call(
            Request.Builder().url(apiUrl("/v1/FireTV/pin/verify")).headers(false)
                .post(JSONObject().put("pin", p).toString().toRequestBody(JSON)).build(),
            client, FireTvCapabilities.PAIRING,
        )
        val (code, body) = r.getOrElse { return Result.failure(it) }
        if (code == 429) return Result.failure(IOException("Demasiados intentos. Espera un momento antes de volver a probar."))
        if (code !in 200..299) return Result.failure(IOException("El televisor respondió HTTP $code"))
        val token = runCatching { JSONObject(body).optString("description") }.getOrNull().orEmpty()
        if (token.isBlank()) {
            // PIN incorrecto: la TV lo descarta; se pide uno nuevo en pantalla.
            post(apiUrl("/v1/FireTV/pin/display"), JSONObject().put("friendlyName", friendlyName), client, null, auth = false)
            return Result.failure(IOException("PIN incorrecto. El televisor muestra un código nuevo."))
        }
        secrets[KEY_TOKEN] = token
        mark(FireTvCapabilities.PAIRING, CapabilityState.VERIFIED_DIRECT)
        wait.complete(Unit)
        return Result.success(Unit)
    }

    private suspend fun cancelPin() {
        runCatching {
            call(
                Request.Builder().url(apiUrl("/v1/FireTV/pin/verify")).headers(false)
                    .post(JSONObject().put("pin", "-1").toString().toRequestBody(JSON)).build(),
                pingClient, null,
            )
        }
    }

    /** DIAL: (re)inicia el servicio de control, que se cierra tras un rato sin uso. Fallo ignorado. */
    private suspend fun dialWake() {
        val url = HttpUrl.Builder().scheme("http").host(ip).port(dialPort).encodedPath("/apps/FireTVRemote").build()
        val r = call(Request.Builder().url(url).post(ByteArray(0).toRequestBody("text/plain".toMediaType())).build(), pingClient, null)
        if (r.isFailure) log("Fire TV DIAL: ${r.exceptionOrNull()?.message}")
    }

    private fun fail(e: Throwable): Result<Nothing> {
        _state.value = ConnectionState.Failed(e.message ?: "Sin conexión")
        return Result.failure(e)
    }

    override fun close() {
        pinWait?.completeExceptionally(IOException("Vinculación cancelada"))
        _state.value = ConnectionState.Disconnected
    }

    /** Olvida token y huella TLS; la próxima conexión mostrará un PIN nuevo. */
    fun forgetPairing() {
        secrets[KEY_TOKEN] = null
        secrets[KEY_PIN] = null
    }

    private inner class PinningTrustManager : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            throw CertificateException("certificados de cliente no soportados")

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            if (chain.isEmpty()) throw CertificateException("cadena vacía")
            val fp = MessageDigest.getInstance("SHA-256").digest(chain[0].encoded).joinToString("") { "%02x".format(it) }
            val pinned = secrets[KEY_PIN]
            if (pinned == null) secrets[KEY_PIN] = fp
            else if (!MessageDigest.isEqual(pinned.toByteArray(), fp.toByteArray()))
                throw CertificateException("La huella TLS del Fire TV cambió (posible suplantación o restablecimiento)")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    // ---------- HTTP ----------

    private fun apiUrl(path: String, action: String? = null): HttpUrl =
        HttpUrl.Builder().scheme(if (tls) "https" else "http").host(ip).port(port).encodedPath(path)
            .also { if (action != null) it.addQueryParameter("action", action) }.build()

    private fun Request.Builder.headers(auth: Boolean): Request.Builder {
        header("x-api-key", API_KEY)
        header("x-amzn-request-id", UUID.randomUUID().toString())
        header("Content-Type", "application/json; charset=utf-8")
        if (auth) secrets[KEY_TOKEN]?.takeIf { it.isNotBlank() }?.let { header("x-client-token", it) }
        return this
    }

    private suspend fun call(req: Request, c: OkHttpClient, capId: String?): Result<Pair<Int, String>> {
        if (!LanGuard.isLocal(ip)) return Result.failure(IOException("Dirección fuera de la red local: $ip"))
        return try {
            val (code, body) = c.await(req)
            when (code) {
                in 200..299 -> mark(capId, CapabilityState.VERIFIED_DIRECT)
                401, 403 -> mark(capId, CapabilityState.RESTRICTED)
                404, 405, 501 -> mark(capId, CapabilityState.UNAVAILABLE)
            }
            Result.success(code to body)
        } catch (e: IOException) {
            log("Fire TV ${req.url.encodedPath}: ${e.message}")
            Result.failure(IOException("Sin respuesta del Fire TV (${e.message ?: "red"})", e))
        }
    }

    /** Petición autenticada; 401/403 = token revocado (se olvida y se pide volver a vincular). */
    private suspend fun authed(req: Request, c: OkHttpClient, capId: String?): Result<String> =
        call(req, c, capId).mapCatching { (code, body) ->
            when {
                code in 200..299 -> body
                code == 401 || code == 403 -> {
                    if (req.url.encodedPath != "/v1/FireTV/pin/display") secrets[KEY_TOKEN] = null
                    if (_state.value == ConnectionState.Connected) _state.value = ConnectionState.Failed(REVOKED_MESSAGE)
                    throw FireTvUnauthorizedException(REVOKED_MESSAGE)
                }
                else -> throw IOException("El Fire TV respondió HTTP $code")
            }
        }

    private suspend fun getJson(url: HttpUrl, capId: String?, c: OkHttpClient = client): Result<JSONObject> =
        authed(Request.Builder().url(url).headers(true).get().build(), c, capId).mapCatching { b ->
            runCatching { JSONObject(b) }.getOrElse { JSONObject() }
        }

    private suspend fun post(
        url: HttpUrl, body: JSONObject?, c: OkHttpClient, capId: String?, auth: Boolean = true,
    ): Result<Unit> = authed(
        Request.Builder().url(url).headers(auth).post((body?.toString() ?: "").toRequestBody(JSON)).build(), c, capId,
    ).map { }

    private fun mark(id: String?, st: CapabilityState) {
        if (id == null) return
        _caps.value = _caps.value.toMutableMap().also { m ->
            val c = m[id] ?: return
            m[id] = c.copy(state = st, lastVerifiedMs = System.currentTimeMillis())
        }
    }

    private suspend fun action(a: String, capId: String = FireTvCapabilities.KEYS) =
        post(apiUrl("/v1/FireTV", a), null, keyClient, capId)

    // ---------- TvAdapter ----------

    override suspend fun ping(): Result<Unit> = getJson(apiUrl("/v1/FireTV/status"), null, pingClient).map { lastStatus = it }

    override suspend fun key(key: RemoteKey): Result<Unit> = when (key) {
        RemoteKey.SETTINGS -> post(apiUrl("/v1/FireTV/app/settings"), null, keyClient, FireTvCapabilities.KEYS)
        RemoteKey.PLAY_PAUSE -> media(MediaAction.PLAY_PAUSE)
        else -> FireTvKeys.action(key)?.let { action(it) }
            ?: Result.failure(UnsupportedOperationException("Tecla no disponible en Fire TV"))
    }

    override suspend fun volumeUp() = action("volume_up", FireTvCapabilities.VOLUME)
    override suspend fun volumeDown() = action("volume_down", FireTvCapabilities.VOLUME)
    /** Solo existe «mute» (alterna): se envía una vez, nunca se reintenta. */
    override suspend fun setMute(mute: Boolean) = action("mute", FireTvCapabilities.VOLUME)
    /** «sleep» suspende el Fire TV (con HDMI-CEC suele apagar también la TV). EXPERIMENTAL. */
    override suspend fun powerOff() = action("sleep", FireTvCapabilities.POWER)

    override suspend fun media(action: MediaAction): Result<Unit> = when (action) {
        // «play» alterna reproducir/pausar; no existe pausa ni stop por separado.
        MediaAction.PLAY, MediaAction.PAUSE, MediaAction.PLAY_PAUSE ->
            post(apiUrl("/v1/media", "play"), null, keyClient, FireTvCapabilities.MEDIA)
        MediaAction.FAST_FORWARD, MediaAction.REWIND -> post(
            apiUrl("/v1/media", "scan"),
            JSONObject().put("direction", if (action == MediaAction.FAST_FORWARD) "forward" else "back")
                .put("durationInSeconds", "10").put("speed", "1"),
            keyClient, FireTvCapabilities.MEDIA,
        )
        MediaAction.STOP -> Result.failure(UnsupportedOperationException("Fire TV no tiene orden de detener"))
    }

    override suspend fun listApps(): Result<List<TvApp>> =
        authed(Request.Builder().url(apiUrl(if (v2) "/v1/FireTV/appsV2" else "/v1/FireTV/apps")).headers(true).get().build(), client, FireTvCapabilities.APPS)
            .mapCatching { body -> parseApps(JSONArray(body)) }

    internal fun parseApps(arr: JSONArray): List<TvApp> {
        val out = LinkedHashMap<String, TvApp>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("appId").trim()
            if (id.isEmpty() || out.containsKey(id)) continue
            if (o.has("isInstalled") && !o.optBoolean("isInstalled", true)) continue
            if (o.optBoolean("isShortcutApp", false)) {
                o.optString("appShortcutLaunchIntent").takeIf { it.isNotBlank() }?.let { shortcuts[id] = it }
            }
            val icon = FireTvIcons.resolve(ip, o.optString("tvIconArt").ifBlank { o.optString("iconArtSmallUri") })
            out[id] = TvApp(id, o.optString("name").ifBlank { id }, icon)
        }
        return out.values.toList()
    }

    override suspend fun launchApp(id: String): Result<Unit> {
        if (!APP_ID.matches(id)) return Result.failure(IllegalArgumentException("Id de app no válido"))
        val intent = shortcuts[id]
        val path = if (intent != null) "/v1/FireTV/shortcut/" + URLEncoder.encode(intent, "UTF-8").replace("+", "%20")
        else "/v1/FireTV/app/$id"
        return post(apiUrl(path), null, client, FireTvCapabilities.LAUNCH)
    }

    override suspend fun sendText(text: String): Result<Unit> {
        if (text.isEmpty()) return Result.success(Unit)
        val v2kb = keyboardMode()
        if (v2kb) {
            // Modo v2: se envía el texto completo del campo en cada cambio.
            val full = synchronized(textBuffer) { textBuffer.append(text).toString() }
            return post(apiUrl("/v1/FireTV/keyboard"), JSONObject().put("text", full), client, FireTvCapabilities.TEXT)
        }
        var i = 0
        while (i < text.length) {
            val n = Character.charCount(text.codePointAt(i))
            val r = post(apiUrl("/v1/FireTV/text"), JSONObject().put("text", text.substring(i, i + n)), client, FireTvCapabilities.TEXT)
            if (r.isFailure) return r
            i += n
        }
        return Result.success(Unit)
    }

    override suspend fun deleteChars(count: Int): Result<Unit> {
        if (keyboardV2 == true) {
            val full = synchronized(textBuffer) {
                textBuffer.setLength(textBuffer.length - count.coerceIn(0, textBuffer.length)); textBuffer.toString()
            }
            return post(apiUrl("/v1/FireTV/keyboard"), JSONObject().put("text", full), client, FireTvCapabilities.TEXT)
        }
        repeat(count.coerceIn(0, 200)) {
            val r = action("backspace", FireTvCapabilities.TEXT)
            if (r.isFailure) return r
        }
        return Result.success(Unit)
    }

    override suspend fun sendEnter(): Result<Unit> {
        synchronized(textBuffer) { textBuffer.setLength(0) }
        keyboardV2 = null
        return action("select")
    }

    private suspend fun keyboardMode(): Boolean {
        keyboardV2?.let { return it }
        val st = getJson(apiUrl("/v1/FireTV/keyboard"), null).getOrNull()?.optString("state").orEmpty()
        return (st == "visible" || st == "text").also { keyboardV2 = it }
    }

    override suspend fun info(): Result<TvInfo> {
        val status = getJson(apiUrl("/v1/FireTV/status"), FireTvCapabilities.INFO).getOrElse { return Result.failure(it) }
        lastStatus = status
        val props = getJson(apiUrl("/v1/FireTV/properties"), null).getOrNull()
        fun s(o: JSONObject?, k: String) = o?.optString(k)?.trim()?.ifEmpty { null }
        return Result.success(
            TvInfo(
                modelName = s(props, "deviceType"),
                productName = "Amazon Fire TV",
                firmware = s(status, "osVersion") ?: s(props, "osVersion"),
                mac = null,
            ),
        )
    }

    companion object {
        const val KEY_TOKEN = "ftv_token"
        const val KEY_PIN = "ftv_pin"
        /** Valor fijo y público que envía la app oficial (no es un secreto). */
        internal const val API_KEY = "0987654321"
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val APP_ID = Regex("^[A-Za-z0-9._:-]{1,200}$")
        val REVOKED_MESSAGE = "El Fire TV no reconoce esta app (vinculación revocada). Vuelve a conectar para introducir un nuevo PIN."
        private val BASE_FEATURES = setOf(
            Feature.DPAD, Feature.MEDIA, Feature.POWER_OFF, Feature.APPS_LIST, Feature.APP_LAUNCH, Feature.TEXT, Feature.INFO,
        )
    }
}

internal object FireTvKeys {
    fun action(k: RemoteKey): String? = when (k) {
        RemoteKey.UP -> "dpad_up"; RemoteKey.DOWN -> "dpad_down"; RemoteKey.LEFT -> "dpad_left"; RemoteKey.RIGHT -> "dpad_right"
        RemoteKey.OK -> "select"; RemoteKey.BACK, RemoteKey.EXIT -> "back"; RemoteKey.HOME -> "home"
        RemoteKey.MENU, RemoteKey.INFO -> "menu"
        else -> null
    }
}

/**
 * Iconos: la API devuelve URLs del CDN de imágenes de Amazon (`https://m.media-amazon.com/...`).
 * Solo se aceptan: http(s) cuyo host sea la IP del Fire TV, o https en ese CDN exacto.
 * Para el CDN se pide la variante de 210 px (sufijo `._SX210_`, como la app oficial).
 */
object FireTvIcons {
    val AMAZON_IMAGE_HOSTS = setOf("m.media-amazon.com")

    fun resolve(deviceIp: String, raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty() || s.length > 2048) return null
        val u = runCatching { URI(s) }.getOrNull() ?: return null
        val scheme = u.scheme?.lowercase() ?: return null
        val host = u.host ?: return null
        if (u.userInfo != null) return null
        return when {
            host == deviceIp && (scheme == "http" || scheme == "https") -> s
            scheme == "https" && host.lowercase() in AMAZON_IMAGE_HOSTS && (u.port == -1 || u.port == 443) -> sized(s)
            else -> null
        }
    }

    private fun sized(url: String): String {
        val m = Regex("^(.*?)(\\.(?:jpg|jpeg|png|gif))$", RegexOption.IGNORE_CASE).find(url) ?: return url
        if (m.groupValues[1].contains("._")) return url
        return m.groupValues[1] + "._SX210_" + m.groupValues[2]
    }
}

internal object FireTvCapabilities {
    const val PAIRING = "pairing.pin"; const val KEYS = "nav.keys"; const val VOLUME = "audio.volume"
    const val MEDIA = "media.controls"; const val POWER = "power.off"; const val APPS = "apps.list"
    const val LAUNCH = "apps.launch"; const val TEXT = "keyboard.text"; const val INFO = "system.info"

    fun initial(): Map<String, Capability> = listOf(
        Triple(PAIRING, "Vinculación por PIN", "Sistema"),
        Triple(KEYS, "Navegación (teclas del mando)", "Navegación"),
        Triple(VOLUME, "Volumen y silencio (HDMI-CEC/IR)", "Audio"),
        Triple(MEDIA, "Reproducir/pausar y saltos de 10 s", "Multimedia"),
        Triple(POWER, "Suspender", "Alimentación"),
        Triple(APPS, "Lista de aplicaciones", "Aplicaciones"),
        Triple(LAUNCH, "Abrir aplicaciones", "Aplicaciones"),
        Triple(TEXT, "Teclado de texto", "Teclado"),
        Triple(INFO, "Estado del dispositivo", "Sistema"),
    ).associate { (id, n, c) ->
        // Todo el protocolo es ingeniería inversa: nace EXPERIMENTAL hasta que el dispositivo responde.
        id to Capability(id, n, c, "Fire TV Remote API (HTTPS, experimental)", CapabilityState.EXPERIMENTAL)
    }
}

/** Petición asíncrona: (código, cuerpo ≤ 2 MB). */
private suspend fun OkHttpClient.await(req: Request, maxBytes: Long = 2_097_152): Pair<Int, String> =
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

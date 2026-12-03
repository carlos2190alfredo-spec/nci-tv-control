package com.nciautomation.tvcontrol.integration.cast

import com.nciautomation.tvcontrol.core.*
import com.nciautomation.tvcontrol.integration.androidtv.PinnedTls
import com.nciautomation.tvcontrol.integration.androidtv.ProtoFraming
import com.nciautomation.tvcontrol.integration.androidtv.ProtoMessage
import com.nciautomation.tvcontrol.integration.androidtv.ProtoWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import kotlin.math.roundToInt

/** Capacidades Google Cast v2 (nacen pendientes; VERIFIED_DIRECT cuando el receptor responde). */
object CastCapabilities {
    const val PROTOCOL = "Google Cast v2 (TLS)"
    const val SESSION = "session"
    const val VOLUME = "audio.volume"
    const val MUTE = "audio.mute"
    const val APP_LAUNCH = "apps.launch"
    const val APP_FOREGROUND = "apps.foreground"
    const val APP_STOP = "apps.stop"
    const val MEDIA = "media.controls"

    private val defs = listOf(
        Triple(SESSION, "Sesión con el receptor", "Conexión"),
        Triple(VOLUME, "Volumen del Chromecast", "Audio"),
        Triple(MUTE, "Silencio", "Audio"),
        Triple(APP_LAUNCH, "Abrir apps Cast", "Aplicaciones"),
        Triple(APP_FOREGROUND, "App activa", "Aplicaciones"),
        Triple(APP_STOP, "Cerrar la app activa («apagar»)", "Alimentación"),
        Triple(MEDIA, "Reproducir/pausar/detener", "Multimedia"),
    )

    fun initial(): Map<String, Capability> = defs.associate { (id, name, cat) ->
        id to Capability(id, name, cat, PROTOCOL, CapabilityState.COMPATIBLE_PENDING_TEST)
    }
}

/**
 * Cliente Google Cast v2 para Chromecast clásicos y dispositivos solo-Cast (sin cruceta).
 * TLS al puerto 8009 (certificado autofirmado → huella fijada en "cast_pin"); cada mensaje es
 * una longitud de 4 bytes big-endian + CastMessage protobuf con carga JSON (payload_utf8).
 * Sin dependencias de Android: probado en JVM contra un receptor simulado.
 *
 * «Apagar» no existe en Cast: [powerOff] detiene la app en ejecución (el dispositivo vuelve al
 * fondo de pantalla y el televisor puede entrar en reposo por su cuenta).
 */
class CastClient(
    private val ip: String,
    private val port: Int = 8009,
    private val secrets: DeviceSecrets,
    private val socketFactory: SocketFactory = SocketFactory.getDefault(),
    private val log: (String) -> Unit = {},
) : TvAdapter {

    companion object {
        const val SECRET_PIN = "cast_pin"
        const val SENDER = "sender-0"
        const val RECEIVER = "receiver-0"
        const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
        const val VOLUME_STEP = 5
        const val SEEK_STEP_S = 10.0
        private val ERROR_TYPES = setOf("LAUNCH_ERROR", "INVALID_REQUEST", "LOAD_FAILED", "LOAD_CANCELLED", "INVALID_PLAYER_STATE")

        /** CastMessage: 1 protocol_version(0), 2 source_id, 3 destination_id, 4 namespace, 5 payload_type(0=STRING), 6 payload_utf8. */
        fun encode(source: String, destination: String, namespace: String, payload: String): ByteArray =
            ProtoWriter().int(1, 0).string(2, source).string(3, destination).string(4, namespace).int(5, 0)
                .string(6, payload).toByteArray()
    }

    data class Incoming(val source: String, val destination: String, val namespace: String, val payload: JSONObject)

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state
    private val _caps = MutableStateFlow(CastCapabilities.initial())
    override val capabilities: StateFlow<Map<String, Capability>> = _caps

    override val features: Set<Feature> = setOf(
        Feature.VOLUME_STEP, Feature.VOLUME_SET, Feature.VOLUME_READ, Feature.MUTE, Feature.MEDIA,
        Feature.POWER_OFF, Feature.APP_LAUNCH, Feature.FOREGROUND_APP,
    )

    private val _liveVolume = MutableStateFlow<Pair<Int, Boolean>?>(null)
    override val liveVolume: StateFlow<Pair<Int, Boolean>?> = _liveVolume
    private val _liveForeground = MutableStateFlow<String?>(null)
    /** appId de la app Cast en ejecución (null = pantalla de espera). */
    override val liveForegroundApp: StateFlow<String?> = _liveForeground
    private val _foregroundName = MutableStateFlow<String?>(null)
    /** Nombre visible (displayName) de la app en ejecución. */
    val foregroundAppName: StateFlow<String?> = _foregroundName

    internal var livenessWindowMs = 15_000L
    internal var heartbeatIntervalMs = 5_000L
    internal var requestTimeoutMs = 5_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectMutex = Mutex()
    private val writeLock = Any()
    private val reqId = AtomicInteger(0)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val connectedTransports = ConcurrentHashMap.newKeySet<String>()

    @Volatile private var socket: SSLSocket? = null
    @Volatile private var heartbeat: Job? = null
    @Volatile private var lastRxMs = 0L
    @Volatile private var volumeLevel: Double? = null
    @Volatile private var sessionId: String? = null
    @Volatile private var transportId: String? = null
    @Volatile private var mediaSessionId: Int? = null
    @Volatile private var playerState: String? = null
    @Volatile private var currentTime: Double? = null

    // ---------- conexión ----------

    override suspend fun connect(): Result<Unit> = connectMutex.withLock {
        if (_state.value == ConnectionState.Connected && socket != null) return Result.success(Unit)
        if (!LanGuard.isLocal(ip)) return fail(IOException("Dirección fuera de la red local: $ip"))
        _state.value = ConnectionState.Connecting
        val s = try {
            withContext(Dispatchers.IO) { PinnedTls.open(socketFactory, PinnedTls.context(secrets, SECRET_PIN, null), ip, port) }
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { return fail(t) }
        socket = s
        connectedTransports.clear()
        lastRxMs = System.currentTimeMillis()
        scope.launch { readLoop(s) }
        val r = runCatching {
            withContext(Dispatchers.IO) { writeMsg(s, RECEIVER, NS_CONNECTION, JSONObject().put("type", "CONNECT")) }
            request(NS_RECEIVER, RECEIVER, JSONObject().put("type", "GET_STATUS"), requireConnected = false).getOrThrow()
        }
        if (r.isFailure) {
            val e = r.exceptionOrNull()!!
            drop(s)
            if (e is CancellationException) throw e
            return fail(e)
        }
        _state.value = ConnectionState.Connected
        mark(CastCapabilities.SESSION)
        heartbeat = scope.launch {
            while (isActive && socket === s) {
                delay(heartbeatIntervalMs)
                runCatching { writeMsg(s, RECEIVER, NS_HEARTBEAT, JSONObject().put("type", "PING")) }
            }
        }
        Result.success(Unit)
    }

    private fun drop(s: SSLSocket) {
        if (socket === s) { socket = null; heartbeat?.cancel(); heartbeat = null }
        runCatching { s.close() }
    }

    /** No bloquea: el CLOSE y el cierre TLS se hacen en segundo plano (nunca red en el hilo principal). */
    override fun close() {
        socket?.let { s ->
            socket = null; heartbeat?.cancel(); heartbeat = null
            scope.launch {
                runCatching { writeMsg(s, RECEIVER, NS_CONNECTION, JSONObject().put("type", "CLOSE")) }
                runCatching { s.close() }
            }
        }
        failPending(IOException("Conexión cerrada"))
        _state.value = ConnectionState.Disconnected
    }

    /** Olvida la huella TLS guardada (p. ej. tras un restablecimiento de fábrica legítimo). */
    fun forgetPin() { secrets[SECRET_PIN] = null }

    private fun fail(t: Throwable): Result<Unit> {
        val msg = friendly(t)
        _state.value = ConnectionState.Failed(msg)
        return Result.failure(IOException(msg, t))
    }

    private fun friendly(t: Throwable): String = when {
        PinnedTls.isPinMismatch(t) -> "La huella TLS del Chromecast cambió (posible suplantación o restablecimiento de fábrica)."
        t is ConnectException || t is SocketTimeoutException -> "No se pudo conectar con el Chromecast. ¿Está encendido y en la misma red Wi-Fi?"
        t is EOFException -> t.message ?: "El Chromecast cerró la conexión"
        t is SSLException -> "El Chromecast rechazó la conexión segura"
        else -> t.message ?: "Se perdió la conexión con el Chromecast"
    }

    private fun readLoop(s: SSLSocket) {
        try {
            val input = s.inputStream
            while (true) {
                val raw = ProtoFraming.readInt32Delimited(input) ?: throw EOFException("El Chromecast cerró la conexión")
                lastRxMs = System.currentTimeMillis()
                val m = ProtoMessage.parse(raw)
                val payload = m.string(6) ?: continue // carga binaria: no se usa
                val json = runCatching { JSONObject(payload) }.getOrNull() ?: continue
                handle(s, Incoming(m.string(2).orEmpty(), m.string(3).orEmpty(), m.string(4).orEmpty(), json))
            }
        } catch (t: Throwable) {
            if (socket === s) {
                drop(s)
                failPending(t)
                val reason = friendly(t)
                log("conexión perdida: $reason")
                _state.value = ConnectionState.Failed(reason)
            }
        }
    }

    private fun failPending(t: Throwable) {
        val e = t as? IOException ?: IOException(friendly(t), t)
        pending.values.forEach { it.completeExceptionally(e) }
        pending.clear()
    }

    private fun handle(s: SSLSocket, m: Incoming) {
        val type = m.payload.optString("type")
        when (m.namespace) {
            NS_HEARTBEAT -> if (type == "PING") runCatching { writeMsg(s, m.source, NS_HEARTBEAT, JSONObject().put("type", "PONG")) }
            NS_CONNECTION -> if (type == "CLOSE") {
                if (m.source == RECEIVER) { runCatching { s.close() } } // el lector detecta el cierre
                else { connectedTransports.remove(m.source); if (m.source == transportId) mediaSessionId = null }
            }
            NS_RECEIVER -> if (type == "RECEIVER_STATUS") parseReceiverStatus(m.payload)
            NS_MEDIA -> if (type == "MEDIA_STATUS") parseMediaStatus(m.payload)
        }
        val id = m.payload.optInt("requestId", 0)
        if (id != 0) pending.remove(id)?.complete(m.payload)
    }

    private fun parseReceiverStatus(p: JSONObject) {
        val st = p.optJSONObject("status") ?: return
        st.optJSONObject("volume")?.let { v ->
            val level = if (v.has("level")) v.optDouble("level") else volumeLevel ?: return@let
            volumeLevel = level
            _liveVolume.value = (level * 100).roundToInt().coerceIn(0, 100) to v.optBoolean("muted", false)
        }
        val app = st.optJSONArray("applications")?.optJSONObject(0)
        if (app == null) {
            sessionId = null; transportId = null; mediaSessionId = null; _nowPlaying.value = null
            _liveForeground.value = null; _foregroundName.value = null
        } else {
            sessionId = app.optString("sessionId").ifEmpty { null }
            val t = app.optString("transportId").ifEmpty { null }
            if (t != transportId) { mediaSessionId = null; _nowPlaying.value = null }
            transportId = t
            val idle = app.optBoolean("isIdleScreen", false)
            _liveForeground.value = if (idle) null else app.optString("appId").ifEmpty { null }
            _foregroundName.value = if (idle) null else app.optString("displayName").ifEmpty { null }
        }
        mark(CastCapabilities.APP_FOREGROUND)
    }

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    override val liveNowPlaying: StateFlow<NowPlaying?> = _nowPlaying

    private fun parseMediaStatus(p: JSONObject) {
        val st = p.optJSONArray("status")?.optJSONObject(0)
        if (st == null) { mediaSessionId = null; _nowPlaying.value = null; return }
        run {
            val md = st.optJSONObject("media")?.optJSONObject("metadata")
            val prev = _nowPlaying.value
            val title = md?.optString("title")?.ifEmpty { null } ?: prev?.title
            val sub = md?.optString("subtitle")?.ifEmpty { null } ?: md?.optString("artist")?.ifEmpty { null } ?: prev?.subtitle
            _nowPlaying.value = when (st.optString("playerState")) {
                "PLAYING" -> NowPlaying(PlayState.PLAYING, title, sub)
                "PAUSED" -> NowPlaying(PlayState.PAUSED, title, sub)
                "BUFFERING" -> NowPlaying(PlayState.BUFFERING, title, sub)
                "IDLE" -> null
                else -> prev
            }
        }
        if (st.has("mediaSessionId")) mediaSessionId = st.optInt("mediaSessionId")
        st.optString("playerState").ifEmpty { null }?.let { playerState = it }
        if (st.has("currentTime")) currentTime = st.optDouble("currentTime")
        if (playerState == "IDLE") mediaSessionId = null
    }

    private fun writeMsg(s: SSLSocket, destination: String, namespace: String, payload: JSONObject) {
        val frame = ProtoFraming.int32Delimited(encode(SENDER, destination, namespace, payload.toString()))
        synchronized(writeLock) {
            val out = s.outputStream
            out.write(frame); out.flush()
        }
    }

    /** Envía una petición con requestId y espera la respuesta que lo repite. */
    private suspend fun request(
        namespace: String,
        destination: String,
        payload: JSONObject,
        requireConnected: Boolean = true,
    ): Result<JSONObject> {
        val s = socket
        if (s == null || (requireConnected && _state.value != ConnectionState.Connected))
            return Result.failure(IOException("No conectado al Chromecast"))
        val id = reqId.incrementAndGet()
        payload.put("requestId", id)
        val d = CompletableDeferred<JSONObject>()
        pending[id] = d
        return try {
            withContext(Dispatchers.IO) { writeMsg(s, destination, namespace, payload) }
            val reply = withTimeout(requestTimeoutMs) { d.await() }
            val type = reply.optString("type")
            if (type in ERROR_TYPES) {
                val reason = reply.optString("reason").ifEmpty { type }
                Result.failure(IOException("El Chromecast rechazó la orden ($reason)"))
            } else Result.success(reply)
        } catch (e: TimeoutCancellationException) {
            Result.failure(IOException("Sin respuesta del Chromecast"))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t as? IOException ?: IOException(friendly(t), t))
        } finally {
            pending.remove(id)
        }
    }

    /** Atómico (CAS): lo llaman a la vez el hilo lector y el llamante; no debe perder marcas. */
    private fun mark(id: String, st: CapabilityState = CapabilityState.VERIFIED_DIRECT) {
        _caps.update { caps ->
            val c = caps[id] ?: return@update caps
            if (c.state == st && c.lastVerifiedMs != null) caps
            else caps + (id to c.copy(state = st, lastVerifiedMs = System.currentTimeMillis()))
        }
    }

    private suspend fun refreshStatus(): Result<Unit> =
        request(NS_RECEIVER, RECEIVER, JSONObject().put("type", "GET_STATUS")).map { }

    // ---------- TvAdapter ----------

    override suspend fun ping(): Result<Unit> {
        val s = socket
        if (s == null || s.isClosed || _state.value != ConnectionState.Connected) return Result.failure(IOException("Sin conexión con el Chromecast"))
        runCatching { withContext(Dispatchers.IO) { writeMsg(s, RECEIVER, NS_HEARTBEAT, JSONObject().put("type", "PING")) } }
            .onFailure { return Result.failure(IOException("Se perdió la conexión con el Chromecast", it)) }
        val idle = System.currentTimeMillis() - lastRxMs
        return if (idle < livenessWindowMs) Result.success(Unit)
        else Result.failure(IOException("El Chromecast no responde desde hace ${idle / 1000} s"))
    }

    /** Cast no tiene cruceta ni teclas: solo PLAY_PAUSE se traduce (a la sesión multimedia activa). */
    override suspend fun key(key: RemoteKey): Result<Unit> = when (key) {
        RemoteKey.PLAY_PAUSE -> media(MediaAction.PLAY_PAUSE)
        else -> Result.failure(UnsupportedOperationException("Este dispositivo solo admite Google Cast: no tiene cruceta ni teclas de control remoto"))
    }

    override suspend fun setVolume(level: Int): Result<Unit> =
        request(NS_RECEIVER, RECEIVER, JSONObject().put("type", "SET_VOLUME").put("volume", JSONObject().put("level", level.coerceIn(0, 100) / 100.0)))
            .map { }.onSuccess { mark(CastCapabilities.VOLUME) }

    private suspend fun stepVolume(delta: Int): Result<Unit> {
        if (volumeLevel == null) refreshStatus().onFailure { return Result.failure(it) }
        val cur = volumeLevel ?: return Result.failure(IOException("Volumen desconocido"))
        return setVolume((cur * 100).roundToInt() + delta)
    }

    override suspend fun volumeUp() = stepVolume(VOLUME_STEP)
    override suspend fun volumeDown() = stepVolume(-VOLUME_STEP)

    override suspend fun setMute(mute: Boolean): Result<Unit> =
        request(NS_RECEIVER, RECEIVER, JSONObject().put("type", "SET_VOLUME").put("volume", JSONObject().put("muted", mute)))
            .map { }.onSuccess { mark(CastCapabilities.MUTE) }

    override suspend fun getVolume(): Result<Pair<Int, Boolean>> = refreshStatus().mapCatching {
        _liveVolume.value ?: throw IOException("El Chromecast no informó el volumen")
    }

    /** Lanza una app Cast por su appId (p. ej. "233637DE" YouTube). El catálogo vive en la capa de app. */
    override suspend fun launchApp(id: String): Result<Unit> {
        val appId = id.trim()
        if (!Regex("^[A-Za-z0-9_.-]{1,64}$").matches(appId)) return Result.failure(IllegalArgumentException("Identificador de app Cast inválido"))
        return request(NS_RECEIVER, RECEIVER, JSONObject().put("type", "LAUNCH").put("appId", appId))
            .map { }.onSuccess { mark(CastCapabilities.APP_LAUNCH) }
    }

    override suspend fun foregroundApp(): Result<String?> = refreshStatus().map { _liveForeground.value }

    override suspend fun listApps(): Result<List<TvApp>> = Result.failure(
        UnsupportedOperationException("Google Cast no permite leer la lista de apps del dispositivo. Usa el catálogo de apps Cast de NCI TV Control."),
    )

    /** No hay apagado en Cast: se detiene la app en ejecución (STOP con su sessionId). */
    override suspend fun powerOff(): Result<Unit> {
        if (sessionId == null) refreshStatus()
        val sid = sessionId ?: return Result.failure(
            IOException("No hay ninguna app abierta. Los dispositivos Cast no se pueden apagar por red; entran en reposo solos."),
        )
        return request(NS_RECEIVER, RECEIVER, JSONObject().put("type", "STOP").put("sessionId", sid))
            .map { }.onSuccess { mark(CastCapabilities.APP_STOP) }
    }

    /** Conecta con el transporte de la app activa y obtiene su mediaSessionId. */
    private suspend fun mediaTarget(): Result<Pair<String, Int>> {
        if (transportId == null) refreshStatus()
        val t = transportId ?: return Result.failure(IOException("No hay ninguna app reproduciendo contenido"))
        val s = socket ?: return Result.failure(IOException("No conectado al Chromecast"))
        if (t !in connectedTransports) {
            runCatching { withContext(Dispatchers.IO) { writeMsg(s, t, NS_CONNECTION, JSONObject().put("type", "CONNECT")) } }
                .onFailure { return Result.failure(IOException("No se pudo enviar", it)) }
            connectedTransports += t
        }
        request(NS_MEDIA, t, JSONObject().put("type", "GET_STATUS")).onFailure { return Result.failure(it) }
        val ms = mediaSessionId ?: return Result.failure(IOException("La app abierta no está reproduciendo nada"))
        return Result.success(t to ms)
    }

    override suspend fun media(action: MediaAction): Result<Unit> {
        val (t, ms) = mediaTarget().getOrElse { return Result.failure(it) }
        val cmd = JSONObject().put("mediaSessionId", ms)
        when (action) {
            MediaAction.PLAY -> cmd.put("type", "PLAY")
            MediaAction.PAUSE -> cmd.put("type", "PAUSE")
            MediaAction.STOP -> cmd.put("type", "STOP")
            MediaAction.PLAY_PAUSE -> cmd.put("type", if (playerState == "PLAYING" || playerState == "BUFFERING") "PAUSE" else "PLAY")
            MediaAction.REWIND, MediaAction.FAST_FORWARD -> {
                val now = currentTime ?: return Result.failure(IOException("Posición de reproducción desconocida"))
                val delta = if (action == MediaAction.REWIND) -SEEK_STEP_S else SEEK_STEP_S
                cmd.put("type", "SEEK").put("currentTime", (now + delta).coerceAtLeast(0.0))
            }
        }
        return request(NS_MEDIA, t, cmd).map { }.onSuccess { mark(CastCapabilities.MEDIA) }
    }
}

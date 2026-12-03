package com.nciautomation.tvcontrol.integration.androidtv

import com.nciautomation.tvcontrol.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.EOFException
import java.io.IOException
import java.math.BigInteger
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.util.Locale
import javax.net.SocketFactory
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

/** Código de vinculación incorrecto: la app sigue en PinRequired y el usuario puede reintentar. */
class WrongPinException(message: String) : IOException(message)

/** El televisor respondió a la vinculación con un estado distinto de 200 (STATUS_OK). */
class PairingStatusException(val status: Int) : IOException("El televisor rechazó la vinculación (estado $status)")

/**
 * Mensajes y secreto de vinculación del protocolo «polo» (puerto 6467).
 * Campos verificados contra polo.proto de androidtvremote2 (ver docs/protocols/android-tv-remote-v2.md).
 */
object AndroidTvPairing {
    const val PROTOCOL_VERSION = 2
    const val STATUS_OK = 200
    const val STATUS_BAD_SECRET = 402
    const val ENCODING_HEXADECIMAL = 3
    const val ROLE_INPUT = 1
    const val SERVICE_NAME = "atvremote"

    // OuterMessage: 1 protocol_version, 2 status, 10 pairing_request, 11 pairing_request_ack,
    // 20 options, 30 configuration, 31 configuration_ack, 40 secret, 41 secret_ack.
    fun outer(status: Int = STATUS_OK, block: ProtoWriter.() -> Unit = {}): ByteArray =
        ProtoWriter().int(1, PROTOCOL_VERSION).int(2, status).apply(block).toByteArray()

    fun pairingRequest(clientName: String) = outer { message(10) { string(1, SERVICE_NAME); string(2, clientName) } }
    fun options() = outer { message(20) { message(1) { int(1, ENCODING_HEXADECIMAL); int(2, 6) }; int(3, ROLE_INPUT) } }
    fun configuration() = outer { message(30) { message(1) { int(1, ENCODING_HEXADECIMAL); int(2, 6) }; int(2, ROLE_INPUT) } }
    fun secretMessage(secret: ByteArray) = outer { message(40) { bytes(1, secret) } }

    /** Entero sin signo big-endian de longitud mínima (sin el 0x00 de signo de BigInteger). */
    fun unsigned(v: BigInteger): ByteArray {
        val a = v.toByteArray()
        return if (a.size > 1 && a[0] == 0.toByte()) a.copyOfRange(1, a.size) else a
    }

    /** SHA-256(módulo cliente ‖ exponente cliente ‖ módulo TV ‖ exponente TV ‖ bytes(código[2..6])). */
    fun secret(client: RSAPublicKey, server: RSAPublicKey, code: String): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(unsigned(client.modulus)); md.update(unsigned(client.publicExponent))
        md.update(unsigned(server.modulus)); md.update(unsigned(server.publicExponent))
        md.update(hex(code.substring(2)))
        return md.digest()
    }

    /** El primer byte del secreto debe coincidir con los 2 primeros caracteres del código. */
    fun codeMatches(secret: ByteArray, code: String) = (secret[0].toInt() and 0xFF) == code.substring(0, 2).toInt(16)

    fun hex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/**
 * Cliente Android TV Remote Service v2 (Google TV, Android TV, Chromecast con Google TV, Shield…).
 * - Vinculación TLS en [pairingPort] (6467) con código hexadecimal de 6 caracteres mostrado en la TV.
 * - Canal de control TLS en [port] (6466): mensajes protobuf con prefijo de longitud varint.
 * - Identidad de cliente: RSA-2048 + certificado autofirmado propio, guardado en [secrets].
 * - Certificado de la TV fijado en el primer contacto (TOFU, clave "atv_pin").
 * Sin dependencias de Android: probado en JVM contra un televisor simulado.
 */
class AndroidTvRemoteClient(
    private val ip: String,
    private val port: Int = 6466,
    private val secrets: DeviceSecrets,
    private val socketFactory: SocketFactory = SocketFactory.getDefault(),
    private val clientName: String = "NCI TV Control",
    private val pairingPort: Int = 6467,
    private val log: (String) -> Unit = {},
) : TvAdapter {

    companion object {
        const val SECRET_KEY = "atv_key"
        const val SECRET_CERT = "atv_cert"
        const val SECRET_PIN = "atv_pin"
        const val SECRET_PAIRED = "atv_paired"

        // Máscara de funciones (remote.py de androidtvremote2): PING 1, KEY 2, IME 4, VOICE 8, POWER 32, VOLUME 64, APP_LINK 512.
        const val FEATURES = 1 or 2 or 4 or 32 or 64 or 512 // 615: todo menos voz

        const val DIRECTION_SHORT = 3

        // Códigos KeyEvent de Android.
        const val KEY_HOME = 3; const val KEY_BACK = 4; const val KEY_0 = 7
        const val KEY_DPAD_UP = 19; const val KEY_DPAD_DOWN = 20; const val KEY_DPAD_LEFT = 21
        const val KEY_DPAD_RIGHT = 22; const val KEY_DPAD_CENTER = 23
        const val KEY_VOLUME_UP = 24; const val KEY_VOLUME_DOWN = 25; const val KEY_POWER = 26
        const val KEY_DEL = 67; const val KEY_MENU = 82; const val KEY_SEARCH = 84
        const val KEY_MEDIA_PLAY_PAUSE = 85; const val KEY_MEDIA_STOP = 86
        const val KEY_MEDIA_REWIND = 89; const val KEY_MEDIA_FAST_FORWARD = 90
        const val KEY_MEDIA_PLAY = 126; const val KEY_MEDIA_PAUSE = 127
        const val KEY_VOLUME_MUTE = 164; const val KEY_INFO = 165
        const val KEY_CHANNEL_UP = 166; const val KEY_CHANNEL_DOWN = 167
        const val KEY_SETTINGS = 176; const val KEY_TV_INPUT = 178
        const val KEY_PROG_RED = 183; const val KEY_PROG_GREEN = 184; const val KEY_PROG_YELLOW = 185; const val KEY_PROG_BLUE = 186

        fun keyCode(k: RemoteKey): Int = when (k) {
            RemoteKey.UP -> KEY_DPAD_UP; RemoteKey.DOWN -> KEY_DPAD_DOWN
            RemoteKey.LEFT -> KEY_DPAD_LEFT; RemoteKey.RIGHT -> KEY_DPAD_RIGHT; RemoteKey.OK -> KEY_DPAD_CENTER
            RemoteKey.BACK, RemoteKey.EXIT -> KEY_BACK
            RemoteKey.HOME -> KEY_HOME; RemoteKey.MENU -> KEY_MENU; RemoteKey.INFO -> KEY_INFO
            RemoteKey.RED -> KEY_PROG_RED; RemoteKey.GREEN -> KEY_PROG_GREEN
            RemoteKey.YELLOW -> KEY_PROG_YELLOW; RemoteKey.BLUE -> KEY_PROG_BLUE
            RemoteKey.D0 -> KEY_0; RemoteKey.D1 -> KEY_0 + 1; RemoteKey.D2 -> KEY_0 + 2; RemoteKey.D3 -> KEY_0 + 3
            RemoteKey.D4 -> KEY_0 + 4; RemoteKey.D5 -> KEY_0 + 5; RemoteKey.D6 -> KEY_0 + 6
            RemoteKey.D7 -> KEY_0 + 7; RemoteKey.D8 -> KEY_0 + 8; RemoteKey.D9 -> KEY_0 + 9
            RemoteKey.SETTINGS -> KEY_SETTINGS; RemoteKey.SEARCH -> KEY_SEARCH
            RemoteKey.PLAY_PAUSE -> KEY_MEDIA_PLAY_PAUSE; RemoteKey.INPUT_SOURCE -> KEY_TV_INPUT
        }

        /** Paquete o URI → enlace de app. Sin esquema se usa market://launch?id= (igual que androidtvremote2). */
        fun appLink(id: String): String {
            val t = id.trim()
            return if (Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(t)) t else "market://launch?id=$t"
        }

        private const val WRONG_PIN = "Código incorrecto. Revisa los 6 caracteres que muestra el televisor e inténtalo de nuevo."
    }

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state

    private val _caps = MutableStateFlow(AndroidTvCapabilities.initial())
    override val capabilities: StateFlow<Map<String, Capability>> = _caps

    override val features: Set<Feature> = setOf(
        Feature.DPAD, Feature.NUMPAD, Feature.COLOR_KEYS, Feature.VOLUME_STEP, Feature.VOLUME_READ, Feature.MUTE,
        Feature.CHANNELS, Feature.MEDIA, Feature.POWER_OFF, Feature.APP_LAUNCH, Feature.FOREGROUND_APP, Feature.TEXT,
    )

    private val _liveVolume = MutableStateFlow<Pair<Int, Boolean>?>(null)
    override val liveVolume: StateFlow<Pair<Int, Boolean>?> = _liveVolume
    private val _liveForeground = MutableStateFlow<String?>(null)
    override val liveForegroundApp: StateFlow<String?> = _liveForeground

    /** Ventana de vida: la TV envía ping_request cada ~5 s. Ajustable solo en pruebas. */
    internal var livenessWindowMs = 15_000L
    internal var handshakeTimeoutMs = 10_000L
    internal var pairingReadTimeoutMs = 10_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectMutex = Mutex()
    private val writeLock = Any()

    private class PairingSession(val socket: SSLSocket, val identity: ClientIdentity, val serverKey: RSAPublicKey)

    @Volatile private var pairing: PairingSession? = null
    @Volatile private var remote: SSLSocket? = null
    @Volatile private var handshake: CompletableDeferred<Unit>? = null
    @Volatile private var lastRxMs = 0L
    @Volatile private var activeFeatures = FEATURES
    @Volatile private var isOn: Boolean? = null
    @Volatile private var imeCounter = 0
    @Volatile private var imeFieldCounter = 0
    @Volatile private var imeFieldActive = false
    @Volatile private var model: String? = null
    @Volatile private var vendor: String? = null
    @Volatile private var tvAppVersion: String? = null

    // ---------- conexión y vinculación ----------

    /**
     * Si ya está vinculado abre el canal de control. Si no, inicia la vinculación: devuelve éxito con
     * el estado [ConnectionState.PinRequired]; la app pide el código y llama a [submitPin].
     */
    override suspend fun connect(): Result<Unit> = connectMutex.withLock {
        if (_state.value == ConnectionState.Connected && remote != null) return Result.success(Unit)
        if (_state.value is ConnectionState.PinRequired && pairing != null) return Result.success(Unit)
        if (!LanGuard.isLocal(ip)) return fail(IOException("Dirección fuera de la red local: $ip"))
        _state.value = ConnectionState.Connecting
        val id = try {
            withContext(Dispatchers.IO) { SelfSignedCert.loadOrCreate(secrets, SECRET_KEY, SECRET_CERT, clientName) }
        } catch (e: CancellationException) { throw e } catch (t: Throwable) {
            return fail(IOException("No se pudo crear la identidad del control remoto", t))
        }
        if (secrets[SECRET_PAIRED] == "1") {
            val r = openRemote(id)
            if (r.isSuccess) return r
            val cause = r.exceptionOrNull()?.cause
            // Solo un rechazo TLS (la TV ya no reconoce nuestro certificado) provoca re-vinculación;
            // una huella cambiada NUNCA (posible suplantación).
            if (PinnedTls.isPinMismatch(cause) || cause !is SSLException) return r
            log("el televisor no reconoce este control; se inicia una nueva vinculación")
            secrets[SECRET_PAIRED] = null
            _state.value = ConnectionState.Connecting
        }
        startPairing(id)
    }

    private suspend fun startPairing(id: ClientIdentity): Result<Unit> {
        closePairing()
        return withContext(Dispatchers.IO) {
            var s: SSLSocket? = null
            try {
                s = PinnedTls.open(socketFactory, PinnedTls.context(secrets, SECRET_PIN, id), ip, pairingPort)
                val serverKey = s.session.peerCertificates.firstOrNull()?.publicKey as? RSAPublicKey
                    ?: throw IOException("El televisor no presenta una clave RSA")
                pairSend(s, AndroidTvPairing.pairingRequest(clientName)); pairRead(s, 11)
                pairSend(s, AndroidTvPairing.options()); pairRead(s, 20)
                pairSend(s, AndroidTvPairing.configuration()); pairRead(s, 31)
                s.soTimeout = 0
                pairing = PairingSession(s, id, serverKey)
                _state.value = ConnectionState.PinRequired(6, hexadecimal = true)
                Result.success(Unit)
            } catch (e: CancellationException) {
                runCatching { s?.close() }; throw e
            } catch (t: Throwable) {
                runCatching { s?.close() }
                fail(t)
            }
        }
    }

    override suspend fun submitPin(pin: String): Result<Unit> = connectMutex.withLock {
        val p = pairing ?: return Result.failure(IllegalStateException("No hay ninguna vinculación en curso. Vuelve a conectar con el televisor."))
        val code = pin.trim().uppercase(Locale.ROOT)
        if (!Regex("^[0-9A-F]{6}$").matches(code))
            return Result.failure(WrongPinException("El código tiene 6 caracteres: números del 0 al 9 y letras de la A a la F."))
        val clientKey = p.identity.certificate.publicKey as RSAPublicKey
        val secret = AndroidTvPairing.secret(clientKey, p.serverKey, code)
        // Comprobación local: descarta el 99,6 % de códigos mal escritos sin gastar el intento en la TV.
        if (!AndroidTvPairing.codeMatches(secret, code)) return Result.failure(WrongPinException(WRONG_PIN))
        val sent = withContext(Dispatchers.IO) {
            runCatching { pairSend(p.socket, AndroidTvPairing.secretMessage(secret)); pairRead(p.socket, 41) }
        }
        closePairing()
        sent.exceptionOrNull()?.let { e ->
            if (e is PairingStatusException) {
                // La TV rechazó el secreto: se pide un código nuevo.
                val again = startPairing(p.identity)
                return if (again.isSuccess) Result.failure(WrongPinException("El televisor rechazó el código. Escribe el código nuevo que aparece en pantalla."))
                else again
            }
            return fail(e)
        }
        secrets[SECRET_PAIRED] = "1"
        _state.value = ConnectionState.Connecting
        openRemote(p.identity)
    }

    private fun pairSend(s: SSLSocket, msg: ByteArray) {
        val out = s.outputStream
        out.write(ProtoFraming.varintDelimited(msg)); out.flush()
    }

    private fun pairRead(s: SSLSocket, expectField: Int): ProtoMessage {
        s.soTimeout = pairingReadTimeoutMs
        val raw = ProtoFraming.readVarintDelimited(s.inputStream) ?: throw EOFException("El televisor cerró la vinculación")
        val m = ProtoMessage.parse(raw)
        val st = m.int(2) ?: AndroidTvPairing.STATUS_OK
        if (st != AndroidTvPairing.STATUS_OK) throw PairingStatusException(st)
        if (!m.has(expectField)) throw IOException("Respuesta de vinculación inesperada")
        return m
    }

    private fun closePairing() {
        pairing?.let { runCatching { it.socket.close() } }
        pairing = null
    }

    private suspend fun openRemote(id: ClientIdentity): Result<Unit> {
        val s = try {
            withContext(Dispatchers.IO) { PinnedTls.open(socketFactory, PinnedTls.context(secrets, SECRET_PIN, id), ip, port) }
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { return fail(t) }
        val hs = CompletableDeferred<Unit>()
        handshake = hs
        isOn = null; imeFieldActive = false; imeCounter = 0; imeFieldCounter = 0
        lastRxMs = System.currentTimeMillis()
        remote = s
        scope.launch { readLoop(s) }
        return try {
            withTimeout(handshakeTimeoutMs) { hs.await() }
            _state.value = ConnectionState.Connected
            mark(AndroidTvCapabilities.SESSION)
            Result.success(Unit)
        } catch (t: Throwable) {
            drop(s)
            if (t is CancellationException && t !is TimeoutCancellationException) throw t
            fail(if (t is TimeoutCancellationException) IOException("El televisor no completó el saludo inicial") else t)
        }
    }

    private fun drop(s: SSLSocket) {
        if (remote === s) remote = null
        runCatching { s.close() }
    }

    /** Cierre sin bloquear al llamante (close_notify de TLS escribe en la red). */
    private fun dropAsync(s: SSLSocket) {
        if (remote === s) remote = null
        scope.launch { runCatching { s.close() } }
    }

    private fun readLoop(s: SSLSocket) {
        try {
            val input = s.inputStream
            while (true) {
                val raw = ProtoFraming.readVarintDelimited(input) ?: throw EOFException("El televisor cerró la conexión")
                lastRxMs = System.currentTimeMillis()
                handle(s, ProtoMessage.parse(raw))
            }
        } catch (t: Throwable) {
            if (remote === s) onLost(s, t)
        }
    }

    private fun onLost(s: SSLSocket, t: Throwable) {
        drop(s)
        handshake?.completeExceptionally(t)
        val reason = friendly(t)
        log("conexión perdida: $reason")
        _state.value = ConnectionState.Failed(reason)
    }

    override fun close() {
        pairing?.let { p -> scope.launch { runCatching { p.socket.close() } } }
        pairing = null
        remote?.let { dropAsync(it) }
        handshake?.cancel()
        _state.value = ConnectionState.Disconnected
    }

    /** Olvida la vinculación (revocación local). La identidad se conserva; se pedirá un código nuevo. */
    fun forgetPairing() {
        secrets[SECRET_PAIRED] = null
        secrets[SECRET_PIN] = null
    }

    private fun fail(t: Throwable): Result<Unit> {
        val msg = friendly(t)
        _state.value = ConnectionState.Failed(msg)
        return Result.failure(IOException(msg, t))
    }

    private fun friendly(t: Throwable): String = when {
        PinnedTls.isPinMismatch(t) -> "La huella TLS del televisor cambió (posible suplantación o restablecimiento de fábrica). Olvida el televisor y vuelve a vincularlo."
        t is ConnectException || t is SocketTimeoutException || t is UnknownHostException ->
            "No se pudo conectar con el televisor. ¿Está encendido y en la misma red Wi-Fi?"
        t is EOFException -> t.message ?: "El televisor cerró la conexión"
        t is SSLException -> "El televisor rechazó la conexión segura"
        else -> t.message ?: "Se perdió la conexión con el televisor"
    }

    // ---------- canal de control ----------

    private fun writeFrame(s: SSLSocket, msg: ByteArray) {
        val frame = ProtoFraming.varintDelimited(msg)
        synchronized(writeLock) {
            val out = s.outputStream
            out.write(frame); out.flush()
        }
    }

    private suspend fun send(msg: ByteArray): Result<Unit> {
        val s = remote
        if (s == null || _state.value != ConnectionState.Connected) return Result.failure(IOException("No conectado al televisor"))
        return withContext(Dispatchers.IO) {
            try {
                writeFrame(s, msg)
                Result.success(Unit)
            } catch (e: IOException) {
                if (remote === s) onLost(s, e)
                Result.failure(IOException("No se pudo enviar: se perdió la conexión con el televisor", e))
            }
        }
    }

    /** RemoteMessage: 1 configure, 2 set_active, 3 error, 8 ping_request, 9 ping_response, 10 key_inject,
     *  20 ime_key_inject, 21 ime_batch_edit, 22 ime_show_request, 40 start, 50 set_volume_level, 90 app_link_launch. */
    private fun handle(s: SSLSocket, m: ProtoMessage) {
        m.message(1)?.let { cfg ->
            val server = cfg.int(1) ?: 0
            activeFeatures = if (server != 0) FEATURES and server else FEATURES
            cfg.message(2)?.let { di -> model = di.string(1); vendor = di.string(2); tvAppVersion = di.string(6) }
            writeFrame(s, ProtoWriter().message(1) {
                int(1, activeFeatures)
                message(2) { int(3, 1); string(4, "1"); string(5, "atvremote"); string(6, "1.0.0") }
            }.toByteArray())
        }
        if (m.has(2)) writeFrame(s, ProtoWriter().message(2) { int(1, activeFeatures) }.toByteArray())
        m.message(3)?.let { log("remote_error del televisor") }
        m.message(8)?.let { p -> writeFrame(s, ProtoWriter().message(9) { int(1, p.int(1) ?: 0) }.toByteArray()) }
        m.message(20)?.let { ime ->
            ime.message(1)?.let { app ->
                app.string(12)?.takeIf { it.isNotEmpty() }?.let {
                    _liveForeground.value = it
                    mark(AndroidTvCapabilities.APP_FOREGROUND)
                }
                app.int(1)?.takeIf { it != 0 }?.let { imeCounter = it }
            }
            ime.message(2)?.int(1)?.takeIf { it != 0 }?.let { imeFieldCounter = it; imeFieldActive = true }
        }
        m.message(21)?.let { be ->
            if (imeCounter == 0) be.int(1)?.let { imeCounter = it }
            if (imeFieldCounter == 0) be.int(2)?.let { imeFieldCounter = it }
        }
        m.message(22)?.let { show ->
            show.message(2)?.let { st ->
                imeFieldCounter = st.int(1) ?: imeFieldCounter
                imeFieldActive = true
                mark(AndroidTvCapabilities.TEXT)
            }
        }
        m.message(40)?.let { st ->
            isOn = st.bool(1) ?: false
            mark(AndroidTvCapabilities.POWER_STATE)
            handshake?.complete(Unit)
        }
        m.message(50)?.let { v ->
            val level = v.int(7) ?: 0
            val max = v.int(6) ?: 0
            val scaled = if (max > 0) ((level * 100L + max / 2) / max).toInt() else level
            _liveVolume.value = scaled.coerceIn(0, 100) to (v.bool(8) ?: false)
            mark(AndroidTvCapabilities.VOLUME_READ)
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

    private suspend fun sendKey(code: Int): Result<Unit> =
        send(ProtoWriter().message(10) { int(1, code); int(2, DIRECTION_SHORT) }.toByteArray())

    // ---------- TvAdapter ----------

    /** Vivo si el socket sigue abierto y la TV habló (ping cada ~5 s) en los últimos 15 s. */
    override suspend fun ping(): Result<Unit> {
        val s = remote
        if (s == null || s.isClosed || _state.value != ConnectionState.Connected) return Result.failure(IOException("Sin conexión con el televisor"))
        val idle = System.currentTimeMillis() - lastRxMs
        return if (idle < livenessWindowMs) Result.success(Unit)
        else Result.failure(IOException("El televisor no responde desde hace ${idle / 1000} s"))
    }

    override suspend fun key(key: RemoteKey) = sendKey(keyCode(key))
    override suspend fun volumeUp() = sendKey(KEY_VOLUME_UP)
    override suspend fun volumeDown() = sendKey(KEY_VOLUME_DOWN)

    override suspend fun getVolume(): Result<Pair<Int, Boolean>> =
        _liveVolume.value?.let { Result.success(it) }
            ?: Result.failure(IOException("El televisor aún no ha informado el volumen"))

    /** El protocolo solo tiene «alternar silencio»: se envía únicamente si el estado conocido difiere. */
    override suspend fun setMute(mute: Boolean): Result<Unit> {
        val current = _liveVolume.value
            ?: return Result.failure(IOException("Estado de silencio desconocido: no se alterna a ciegas"))
        if (current.second == mute) return Result.success(Unit)
        return sendKey(KEY_VOLUME_MUTE)
    }

    override suspend fun channelUp() = sendKey(KEY_CHANNEL_UP)
    override suspend fun channelDown() = sendKey(KEY_CHANNEL_DOWN)

    override suspend fun media(action: MediaAction) = sendKey(
        when (action) {
            MediaAction.PLAY -> KEY_MEDIA_PLAY
            MediaAction.PAUSE -> KEY_MEDIA_PAUSE
            MediaAction.STOP -> KEY_MEDIA_STOP
            MediaAction.REWIND -> KEY_MEDIA_REWIND
            MediaAction.FAST_FORWARD -> KEY_MEDIA_FAST_FORWARD
            MediaAction.PLAY_PAUSE -> KEY_MEDIA_PLAY_PAUSE
        },
    )

    /** POWER es un toggle: solo se envía si remote_start informó que la TV está encendida. */
    override suspend fun powerOff(): Result<Unit> = when (isOn) {
        true -> sendKey(KEY_POWER)
        false -> Result.success(Unit)
        null -> Result.failure(IOException("Estado de encendido desconocido: no se envía POWER a ciegas"))
    }

    override suspend fun listApps(): Result<List<TvApp>> = Result.failure(
        UnsupportedOperationException("Android TV no permite leer la lista de apps instaladas por este protocolo. Usa el catálogo de apps de NCI TV Control."),
    )

    override suspend fun launchApp(id: String): Result<Unit> {
        val link = appLink(id)
        if (link.length > 2048 || link.any { it.isWhitespace() || it.isISOControl() })
            return Result.failure(IllegalArgumentException("Identificador de app inválido"))
        return send(ProtoWriter().message(90) { string(1, link) }.toByteArray())
    }

    override suspend fun foregroundApp(): Result<String?> = Result.success(_liveForeground.value)

    /** Escribe en el campo de texto activo de la TV (remote_ime_batch_edit). */
    override suspend fun sendText(text: String): Result<Unit> {
        if (text.isEmpty()) return Result.success(Unit)
        if (!imeFieldActive) return Result.failure(
            IOException("No hay ningún campo de texto activo en el televisor. Abre un buscador o un campo de texto e inténtalo de nuevo."),
        )
        val msg = ProtoWriter().message(21) {
            int(1, imeCounter)
            int(2, imeFieldCounter)
            message(3) {
                int(1, 1)
                message(2) { int(1, text.length); int(2, text.length); string(3, text) }
            }
        }.toByteArray()
        return send(msg)
    }

    override suspend fun deleteChars(count: Int): Result<Unit> {
        repeat(count.coerceIn(0, 200)) { val r = sendKey(KEY_DEL); if (r.isFailure) return r }
        return Result.success(Unit)
    }

    override suspend fun info(): Result<TvInfo> {
        if (model == null && vendor == null) return Result.failure(IOException("Información no disponible"))
        return Result.success(TvInfo(modelName = model, productName = vendor, firmware = tvAppVersion, mac = null))
    }
}

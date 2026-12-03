package com.nciautomation.tvcontrol.ui

import com.nciautomation.tvcontrol.core.ConnectionState
import com.nciautomation.tvcontrol.core.TvAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min

/**
 * Motor de sesión en tiempo real (independiente de la pestaña visible):
 *  - Latido cada [HEARTBEAT_MS] con medición de latencia (RTT) → la conexión se vigila SIEMPRE,
 *    no solo cuando la pestaña Apps consulta la TV.
 *  - Caída detectada por el socket, por el latido o por un comando fallido → reconexión
 *    automática con retroceso exponencial, sin bloquear la interfaz (estado Reconnecting).
 *  - Tras varios fallos se pide redescubrir por si la TV cambió de IP.
 *  - El Wi-Fi que vuelve o la app que vuelve a primer plano reconectan de inmediato.
 * Solo la PRIMERA conexión (o una vinculación) muestra la pantalla completa de estado.
 */
class SessionEngine(
    private val scope: CoroutineScope,
    private val factory: () -> TvAdapter?,
    private val onAdapter: (TvAdapter) -> Unit,
    private val onConnected: suspend (TvAdapter, first: Boolean) -> Unit,
    private val rediscover: suspend () -> Boolean,
    private val log: (String) -> Unit = {},
) {
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state
    private val _latency = MutableStateFlow<Long?>(null)
    val latencyMs: StateFlow<Long?> = _latency

    @Volatile var adapter: TvAdapter? = null; private set
    @Volatile private var everConnected = false
    @Volatile private var paused = false
    private var stateJob: Job? = null
    private var heartbeatJob: Job? = null
    private var recoverJob: Job? = null
    private var connectJob: Job? = null
    @Volatile private var closed = false
    @Volatile private var awaitingPinAdapter: TvAdapter? = null

    fun start() {
        closed = false
        connectJob = scope.launch { connectFresh(first = true) }
    }

    /** Conexión con una instancia nueva del adaptador (los adaptadores no se reutilizan tras cerrar). */
    private suspend fun connectFresh(first: Boolean): Boolean {
        val a = factory() ?: run { _state.value = ConnectionState.Failed("Este dispositivo aún no se puede controlar"); return false }
        adapter?.close()
        adapter = a
        onAdapter(a)
        stateJob?.cancel()
        stateJob = scope.launch {
            a.state.collect { s ->
                if (adapter !== a || closed) return@collect
                log("adapter state: $s")
                when {
                    // Código aceptado: ahora sí se completa la conexión (latido, datos).
                    s is ConnectionState.Connected && awaitingPinAdapter === a -> {
                        awaitingPinAdapter = null
                        scope.launch { finishConnected(a) }
                    }
                    // Durante una recuperación no se muestra «Conectando…» del adaptador: se mantiene Reconnecting.
                    recoverJob?.isActive == true && (s is ConnectionState.Connecting || s is ConnectionState.Failed) -> Unit
                    s is ConnectionState.Failed && everConnected -> recover("Se perdió la conexión")
                    else -> _state.value = s
                }
            }
        }
        if (!first && _state.value !is ConnectionState.Reconnecting) _state.value = ConnectionState.Connecting
        log("connect first=$first")
        val r = a.connect()
        if (adapter !== a || closed) return false
        // Android TV: connect() vuelve con «código requerido»; la sesión continúa cuando el usuario lo escribe.
        if (r.isSuccess && a.state.value is ConnectionState.PinRequired) {
            _state.value = a.state.value
            awaitingPinAdapter = a
            return false
        }
        return if (r.isSuccess) {
            val wasFirst = !everConnected
            everConnected = true
            _state.value = ConnectionState.Connected
            startHeartbeat(a)
            onConnected(a, wasFirst)
            true
        } else {
            if (!everConnected && a.state.value !is ConnectionState.PinRequired) {
                _state.value = ConnectionState.Failed(r.exceptionOrNull()?.message ?: "No se pudo conectar")
            }
            false
        }
    }

    private suspend fun finishConnected(a: TvAdapter) {
        if (adapter !== a || closed) return
        val wasFirst = !everConnected
        everConnected = true
        _state.value = ConnectionState.Connected
        startHeartbeat(a)
        onConnected(a, wasFirst)
    }

    private fun startHeartbeat(a: TvAdapter) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            var misses = 0
            while (isActive && adapter === a && !closed) {
                delay(if (paused) PAUSED_HEARTBEAT_MS else HEARTBEAT_MS)
                if (recoverJob?.isActive == true) continue
                val t0 = System.nanoTime()
                val ok = withTimeoutOrNull(PING_TIMEOUT_MS) { a.ping().isSuccess } == true
                if (ok) { misses = 0; _latency.value = (System.nanoTime() - t0) / 1_000_000 }
                else if (++misses >= 2) { log("heartbeat: 2 misses"); _latency.value = null; recover("La TV dejó de responder"); return@launch }
            }
        }
    }

    /** Un comando falló por E/S: se verifica la conexión al instante en vez de esperar al latido. */
    fun commandFailed(t: Throwable) {
        if (t is UnsupportedOperationException || closed || !everConnected) return
        scope.launch {
            val a = adapter ?: return@launch
            val ok = withTimeoutOrNull(PING_TIMEOUT_MS) { a.ping().isSuccess } == true
            if (!ok) recover("La TV dejó de responder")
        }
    }

    fun recover(reason: String) {
        if (closed || recoverJob?.isActive == true) return
        heartbeatJob?.cancel()
        recoverJob = scope.launch {
            var attempt = 0
            while (isActive && !closed) {
                attempt++
                log("recover attempt=$attempt reason=$reason")
                _state.value = ConnectionState.Reconnecting(attempt, reason)
                if (attempt == 3 || attempt % 6 == 0) rediscover()
                if (connectFresh(first = false)) return@launch
                delay(min(BACKOFF_BASE_MS shl min(attempt - 1, 4), BACKOFF_MAX_MS))
            }
        }
    }

    /** Wi-Fi recuperado / app en primer plano: verificar y reconectar sin esperar el retroceso. */
    fun nudge() {
        if (closed || !everConnected) return
        paused = false
        val rj = recoverJob
        if (rj?.isActive == true) { rj.cancel(); recoverJob = null; recover("Reconectando"); return }
        scope.launch {
            val a = adapter ?: return@launch
            val ok = withTimeoutOrNull(PING_TIMEOUT_MS) { a.ping().isSuccess } == true
            if (!ok) recover("Reconectando")
            else if (_state.value != ConnectionState.Connected) { _state.value = ConnectionState.Connected; startHeartbeat(a) }
        }
    }

    fun networkLost() { if (everConnected && !closed) { heartbeatJob?.cancel(); _state.value = ConnectionState.Reconnecting(0, "Sin Wi-Fi") } }

    fun setPaused(p: Boolean) { paused = p; if (!p) nudge() }

    /** Reintento manual desde la pantalla de error. */
    fun retry() { if (!closed) { connectJob?.cancel(); connectJob = scope.launch { connectFresh(first = !everConnected) } } }

    fun close() {
        closed = true
        listOf(stateJob, heartbeatJob, recoverJob, connectJob).forEach { it?.cancel() }
        adapter?.close(); adapter = null
        _state.value = ConnectionState.Disconnected
        _latency.value = null
    }

    companion object {
        const val HEARTBEAT_MS = 3_000L
        const val PAUSED_HEARTBEAT_MS = 20_000L
        const val PING_TIMEOUT_MS = 2_500L
        const val BACKOFF_BASE_MS = 600L
        const val BACKOFF_MAX_MS = 8_000L
    }
}

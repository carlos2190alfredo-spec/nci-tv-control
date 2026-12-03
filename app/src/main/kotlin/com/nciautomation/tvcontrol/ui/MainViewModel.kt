package com.nciautomation.tvcontrol.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nciautomation.tvcontrol.core.*
import androidx.compose.ui.graphics.ImageBitmap
import com.nciautomation.tvcontrol.data.FavoritesStore
import com.nciautomation.tvcontrol.data.IconCache
import com.nciautomation.tvcontrol.data.LocalNetwork
import com.nciautomation.tvcontrol.data.TvRepository
import com.nciautomation.tvcontrol.discovery.PortProbe
import com.nciautomation.tvcontrol.discovery.SsdpScanner
import com.nciautomation.tvcontrol.integration.lg.LgWebOsClient
import com.nciautomation.tvcontrol.integration.lg.WakeOnLan
import com.nciautomation.tvcontrol.security.KeystoreLgCredentials
import com.nciautomation.tvcontrol.security.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Devices : Screen
    data class Remote(val tvId: String) : Screen
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = TvRepository(app)
    private val secrets = SecretStore(app)
    private val net = LocalNetwork(app)
    private val iconCache = IconCache(app) { net.httpClient() }
    private val favStore = FavoritesStore(app)

    val saved: StateFlow<List<SavedTv>> = repo.tvs

    private val _discovered = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    val discovered: StateFlow<List<DiscoveredTv>> = _discovered
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning
    private val _screen = MutableStateFlow<Screen>(Screen.Devices)
    val screen: StateFlow<Screen> = _screen
    private val _conn = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val conn: StateFlow<ConnectionState> = _conn
    private val _apps = MutableStateFlow<List<TvApp>>(emptyList())
    val apps: StateFlow<List<TvApp>> = _apps
    private val _inputs = MutableStateFlow<List<TvInput>>(emptyList())
    val inputs: StateFlow<List<TvInput>> = _inputs
    private val _volume = MutableStateFlow<Pair<Int, Boolean>?>(null)
    val volume: StateFlow<Pair<Int, Boolean>?> = _volume
    private val _info = MutableStateFlow<TvInfo?>(null)
    val info: StateFlow<TvInfo?> = _info
    private val _caps = MutableStateFlow<Map<String, Capability>>(emptyMap())
    val caps: StateFlow<Map<String, Capability>> = _caps
    private val _favorites = MutableStateFlow<List<String>>(emptyList())
    val favorites: StateFlow<List<String>> = _favorites
    private val _foreground = MutableStateFlow<String?>(null)
    val foreground: StateFlow<String?> = _foreground
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private var client: LgWebOsClient? = null
    private var sessionTvId: String? = null
    private var sessionJobs = mutableListOf<Job>()
    private var scanJob: Job? = null
    private var sessionJob: Job? = null

    init { scan() }

    fun consumeMessage() { _message.value = null }
    private fun say(m: String) { _message.value = m }

    // ---------- descubrimiento ----------

    fun scan() {
        if (scanJob?.isActive == true) return
        if (!net.isOnLocalNetwork()) { say("Conéctate a la red Wi-Fi del televisor"); return }
        scanJob = viewModelScope.launch {
            _scanning.value = true
            _discovered.value = emptyList()
            net.acquireMulticast()
            try {
                SsdpScanner(net.httpClient(), net::bind).scan().collect { tv ->
                    _discovered.value = _discovered.value.filterNot { it.id == tv.id } + tv
                    // Reconciliación de IP: mismo UDN, distinta IP → actualizar registro
                    repo.tvs.value.firstOrNull { it.id == tv.id && it.ip != tv.ip }?.let { repo.updateIp(it.id, tv.ip) }
                }
            } finally {
                net.releaseMulticast()
                _scanning.value = false
            }
        }
    }

    fun addManual(ip: String) {
        val clean = ip.trim()
        viewModelScope.launch {
            if (!LanGuard.isLocal(clean)) { say("Introduce una IP de tu red local (p. ej. 192.168.1.20)"); return@launch }
            val found = PortProbe.classify(clean)
            if (found == null) { say("No se encontró un televisor compatible en $clean"); return@launch }
            val tv = DiscoveredTv("ip:$clean", clean, "${found.first.label} $clean", null, null, found.first, protocol = found.second, source = "Manual")
            _discovered.value = _discovered.value.filterNot { it.ip == clean } + tv
        }
    }

    // ---------- sesión ----------

    fun pair(d: DiscoveredTv) {
        if (!d.supported) { say("Integración de ${d.brand.label} pendiente"); return }
        startSession(d.id, d.ip) { c ->
            val info = c.info().getOrNull()
            _info.value = info
            val existing = repo.tvs.value.firstOrNull { it.id == d.id }
            repo.upsert(
                SavedTv(
                    id = d.id, ip = d.ip, originalName = d.friendlyName,
                    customName = existing?.customName ?: d.friendlyName,
                    brand = d.brand, model = info?.modelName ?: d.modelName,
                    mac = info?.mac ?: existing?.mac, room = existing?.room,
                    isDefault = existing?.isDefault ?: repo.tvs.value.isEmpty(),
                ),
            )
        }
    }

    fun open(tv: SavedTv) = startSession(tv.id, tv.ip, retryByDiscovery = true) { c ->
        _info.value = c.info().getOrNull()?.also { i ->
            if (i.mac != null && i.mac != tv.mac) repo.upsert(tv.copy(mac = i.mac, model = i.modelName ?: tv.model))
        }
    }

    fun retry() { sessionTvId?.let { id -> repo.tvs.value.firstOrNull { it.id == id }?.let(::open) } }

    private fun startSession(
        id: String, ip: String, retryByDiscovery: Boolean = false,
        onConnected: suspend (LgWebOsClient) -> Unit,
    ) {
        closeSession()
        sessionTvId = id
        _favorites.value = favStore.get(id)
        _screen.value = Screen.Remote(id)
        val c = LgWebOsClient(ip, KeystoreLgCredentials(secrets, id), net.httpClient())
        client = c
        sessionJobs += viewModelScope.launch { c.state.collect { _conn.value = it } }
        sessionJobs += viewModelScope.launch { c.capabilities.collect { _caps.value = it } }
        sessionJob = viewModelScope.launch {
            var r = c.connect()
            if (r.isFailure && retryByDiscovery && client === c) {
                // ¿Cambió la IP? Reintento único tras redescubrir por identificador persistente.
                net.acquireMulticast()
                try {
                    SsdpScanner(net.httpClient(), net::bind).scan(2_500).collect { tv ->
                        if (tv.id == id && tv.ip != ip) { repo.updateIp(id, tv.ip); say("IP actualizada: ${tv.ip}") }
                    }
                } finally { net.releaseMulticast() }
                val newIp = repo.tvs.value.firstOrNull { it.id == id }?.ip
                if (newIp != null && newIp != ip && client === c) {
                    val c2 = LgWebOsClient(newIp, KeystoreLgCredentials(secrets, id), net.httpClient())
                    closeSession(keepScreen = true)
                    client = c2; sessionTvId = id
                    sessionJobs += viewModelScope.launch { c2.state.collect { _conn.value = it } }
                    sessionJobs += viewModelScope.launch { c2.capabilities.collect { _caps.value = it } }
                    r = c2.connect()
                }
            }
            val active = client ?: return@launch
            if (r.isSuccess) {
                onConnected(active)
                refreshData(active)
            } else say(r.exceptionOrNull()?.message ?: "No se pudo conectar")
        }
    }

    private suspend fun refreshData(c: LgWebOsClient) {
        c.getVolume().onSuccess { _volume.value = it }
        c.listApps().onSuccess { _apps.value = it }
        c.listInputs().onSuccess { _inputs.value = it }
        c.foregroundApp().onSuccess { _foreground.value = it }
    }

    private fun closeSession(keepScreen: Boolean = false) {
        sessionJobs.forEach { it.cancel() }; sessionJobs.clear()
        sessionJob?.cancel()
        client?.close(); client = null
        _apps.value = emptyList(); _foreground.value = null; _favorites.value = emptyList(); _inputs.value = emptyList(); _volume.value = null; _info.value = null
        _conn.value = ConnectionState.Disconnected
        if (!keepScreen) { sessionTvId = null; _screen.value = Screen.Devices }
    }

    fun back() = closeSession()

    // ---------- administración ----------

    fun rename(id: String, name: String) = repo.rename(id, name)
    fun setDefault(id: String) = repo.setDefault(id)
    fun forget(id: String) {
        if (sessionTvId == id) closeSession()
        secrets.removeAllFor(id)
        favStore.clear(id)
        iconCache.clearFor(id)
        repo.remove(id)
    }

    // ---------- control ----------

    private fun act(block: suspend (LgWebOsClient) -> Result<*>) {
        val c = client ?: return
        viewModelScope.launch {
            block(c).onFailure { say(it.message ?: "Comando rechazado") }
        }
    }

    fun key(k: RemoteKey) = act { it.key(k) }
    fun volumeUp() = act { c -> c.volumeUp().also { c.getVolume().onSuccess { _volume.value = it } } }
    fun volumeDown() = act { c -> c.volumeDown().also { c.getVolume().onSuccess { _volume.value = it } } }
    fun setMute(m: Boolean) = act { c -> c.setMute(m).also { r -> if (r.isSuccess) _volume.value = (_volume.value?.first ?: 0) to m } }
    fun channelUp() = act { it.channelUp() }
    fun channelDown() = act { it.channelDown() }
    fun media(a: MediaAction) = act { it.media(a) }
    fun powerOff() = act { it.powerOff() }
    fun launch(app: TvApp) {
        act { c -> c.launchApp(app.id).also { r -> if (r.isSuccess) { _foreground.value = app.id; delay(2000); c.foregroundApp().onSuccess { _foreground.value = it } } } }
    }

    fun refreshForeground() { val c = client ?: return; viewModelScope.launch { c.foregroundApp().onSuccess { _foreground.value = it } } }

    fun toggleFavorite(appId: String) { val id = sessionTvId ?: return; _favorites.value = favStore.toggle(id, appId) }

    /** Icono oficial servido por la propia TV (caché local); null → se muestra la letra de respaldo. */
    suspend fun icon(app: TvApp): ImageBitmap? {
        val url = app.iconUrl ?: return null
        return iconCache.load(sessionTvId ?: return null, app.id, url)
    }
    fun setInput(i: TvInput) = act { it.setInput(i.id) }
    fun sendText(t: String) = act { it.sendText(t) }
    fun deleteChar() = act { it.deleteChars(1) }
    fun enter() = act { it.sendEnter() }
    fun click() = act { it.pointerClick() }
    fun scroll(dy: Int) = act { it.pointerScroll(dy) }
    fun toast(m: String) = act { it.toast(m) }

    private var accDx = 0
    private var accDy = 0
    private var moveJob: Job? = null

    /** Agrupa movimientos del touchpad (~60 Hz) para no saturar el socket del televisor. */
    fun movePointer(dx: Int, dy: Int) {
        synchronized(this) { accDx += dx; accDy += dy }
        if (moveJob?.isActive == true) return
        moveJob = viewModelScope.launch {
            while (true) {
                val (x, y) = synchronized(this@MainViewModel) { (accDx to accDy).also { accDx = 0; accDy = 0 } }
                if (x == 0 && y == 0) break
                client?.pointerMove(x, y)
                delay(16)
            }
        }
    }

    /** Encendido por Wi-Fi (Wake-on-LAN). Requiere MAC conocida y la opción activada en la TV. */
    fun wake(tv: SavedTv) {
        val mac = tv.mac
        if (mac == null) { say("Aún no se conoce la MAC de este televisor. Conéctalo una vez con la TV encendida."); return }
        viewModelScope.launch(Dispatchers.IO) {
            val ok = WakeOnLan.send(mac, bind = net::bind)
            withContext(Dispatchers.Main) {
                say(if (ok) "Señal de encendido enviada. Si no enciende, activa «Encender por Wi-Fi» en la TV." else "No se pudo enviar la señal")
            }
        }
    }

    override fun onCleared() { closeSession() }
}

package com.nciautomation.tvcontrol.ui

import android.app.Application
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nciautomation.tvcontrol.core.*
import com.nciautomation.tvcontrol.data.ControlStyle
import com.nciautomation.tvcontrol.data.FavoritesStore
import com.nciautomation.tvcontrol.data.IconCache
import com.nciautomation.tvcontrol.data.LocalNetwork
import com.nciautomation.tvcontrol.data.Prefs
import com.nciautomation.tvcontrol.data.TvRepository
import com.nciautomation.tvcontrol.data.UiPrefs
import com.nciautomation.tvcontrol.discovery.DeviceMerger
import com.nciautomation.tvcontrol.discovery.MdnsScanner
import com.nciautomation.tvcontrol.discovery.PortProbe
import com.nciautomation.tvcontrol.discovery.SsdpScanner
import com.nciautomation.tvcontrol.integration.AdapterFactory
import com.nciautomation.tvcontrol.integration.lg.WakeOnLan
import com.nciautomation.tvcontrol.security.KeystoreLgCredentials
import com.nciautomation.tvcontrol.security.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

sealed interface Screen {
    data object Devices : Screen
    data class Remote(val tvId: String) : Screen
}

/** Atajo de un botón de color: la app asignada (o null si la TV no tiene apps aún). */
data class Shortcut(val slot: Int, val app: TvApp?)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = TvRepository(app)
    private val secrets = SecretStore(app)
    private val net = LocalNetwork(app)
    private val iconCache = IconCache(app) { net.httpClient() }
    private val favStore = FavoritesStore(app)
    private val prefs = Prefs(app)
    private val mdns = MdnsScanner(app)
    /** Actualizaciones de la app desde GitHub Releases. */
    val updates = com.nciautomation.tvcontrol.update.UpdateController(app, viewModelScope)

    val saved: StateFlow<List<SavedTv>> = repo.tvs
    val ui: StateFlow<UiPrefs> = prefs.ui
    val online: StateFlow<Boolean> = net.online

    private val _discovered = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    val discovered: StateFlow<List<DiscoveredTv>> = _discovered
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning
    private val _screen = MutableStateFlow<Screen>(Screen.Devices)
    val screen: StateFlow<Screen> = _screen
    private val _conn = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val conn: StateFlow<ConnectionState> = _conn
    private val _latency = MutableStateFlow<Long?>(null)
    val latency: StateFlow<Long?> = _latency
    private val _apps = MutableStateFlow<List<TvApp>>(emptyList())
    val apps: StateFlow<List<TvApp>> = _apps
    /** true = lista leída de la propia TV (instaladas); false = catálogo + apps vistas. */
    private val _appsVerified = MutableStateFlow(true)
    val appsVerified: StateFlow<Boolean> = _appsVerified
    private val _appsLoading = MutableStateFlow(false)
    val appsLoading: StateFlow<Boolean> = _appsLoading
    private val _inputs = MutableStateFlow<List<TvInput>>(emptyList())
    val inputs: StateFlow<List<TvInput>> = _inputs
    private val _volume = MutableStateFlow<Pair<Int, Boolean>?>(null)
    val volume: StateFlow<Pair<Int, Boolean>?> = _volume
    private val _info = MutableStateFlow<TvInfo?>(null)
    val info: StateFlow<TvInfo?> = _info
    private val _caps = MutableStateFlow<Map<String, Capability>>(emptyMap())
    val caps: StateFlow<Map<String, Capability>> = _caps
    private val _features = MutableStateFlow<Set<Feature>>(emptySet())
    val features: StateFlow<Set<Feature>> = _features
    private val _favorites = MutableStateFlow<List<String>>(emptyList())
    val favorites: StateFlow<List<String>> = _favorites
    private val _shortcuts = MutableStateFlow<List<Shortcut>>((0..3).map { Shortcut(it, null) })
    val shortcuts: StateFlow<List<Shortcut>> = _shortcuts
    private val _foreground = MutableStateFlow<String?>(null)
    val foreground: StateFlow<String?> = _foreground
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    // ---- Estado real de reproducción / pantalla (solo lo que el propio dispositivo informa) ----
    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    /** null = el dispositivo no informa (o no hay reproducción). Nunca se supone «reproduciendo». */
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying
    private val _screenOn = MutableStateFlow<Boolean?>(null)
    /** false = la TV está en reposo / pantalla apagada; null = desconocido. */
    val screenOn: StateFlow<Boolean?> = _screenOn

    // ---- Apagado automático de la TV ----
    private val _sleep = MutableStateFlow(com.nciautomation.tvcontrol.data.TvSleepTimer.state(app))
    val sleep: StateFlow<com.nciautomation.tvcontrol.data.SleepState> = _sleep
    fun refreshSleep() { _sleep.value = com.nciautomation.tvcontrol.data.TvSleepTimer.state(getApplication()) }
    fun startSleep(mode: com.nciautomation.tvcontrol.data.SleepMode, minutes: Int) {
        val tv = session ?: return
        _sleep.value = com.nciautomation.tvcontrol.data.TvSleepTimer.start(getApplication(), tv.id, mode, minutes)
    }
    fun cancelSleep() { com.nciautomation.tvcontrol.data.TvSleepTimer.cancel(getApplication()); refreshSleep(); say("Apagado programado cancelado") }
    fun canExactAlarms() = com.nciautomation.tvcontrol.data.TvSleepTimer.canExact(getApplication())
    /** Modo «por inactividad»: cada toque del usuario en el control retrasa el apagado. */
    fun noteActivity() {
        val tv = session ?: return
        if (_sleep.value.mode != com.nciautomation.tvcontrol.data.SleepMode.IDLE) return
        com.nciautomation.tvcontrol.data.TvSleepTimer.touch(getApplication(), tv.id)?.let { _sleep.value = it }
    }

    // ---- Teclado en vivo ----
    private val _kbVisible = MutableStateFlow(false)
    val keyboardVisible: StateFlow<Boolean> = _kbVisible
    private val _kbText = MutableStateFlow("")
    val keyboardText: StateFlow<String> = _kbText
    private val kbLock = Mutex()
    private val kbQueue = Channel<String>(Channel.CONFLATED)
    /** Última cadena que la TV ya tiene (para enviar solo la diferencia cuando no hay «reemplazar todo»). */
    private var kbSent = ""
    private var kbReplaceSupported: Boolean? = null
    private var kbDismissedForFocus = false

    private var engine: SessionEngine? = null
    private var session: SavedTv? = null
    private val sessionJobs = mutableListOf<Job>()
    private var scanJob: Job? = null

    init {
        scan()
        updates.autoCheck()
        viewModelScope.launch { net.generation.drop(1).collect { engine?.nudge(); if (_screen.value == Screen.Devices) scan() } }
        viewModelScope.launch { net.online.collect { if (!it) engine?.networkLost() } }
    }

    fun consumeMessage() { _message.value = null }
    private fun say(m: String) { _message.value = com.nciautomation.tvcontrol.ui.i18n.I18n.tr(m) }

    // ---------- descubrimiento (SSDP + mDNS en paralelo) ----------

    fun scan(quiet: Boolean = false) {
        if (scanJob?.isActive == true) return
        if (!net.isOnLocalNetwork()) { if (!quiet) say("Conéctate a la red Wi-Fi del televisor"); return }
        scanJob = viewModelScope.launch {
            _scanning.value = true
            if (!quiet) _discovered.value = _discovered.value.filter { it.source == "Manual" }
            net.acquireMulticast()
            try {
                merge(
                    SsdpScanner(net.httpClient(), net::bind).scan(3_500),
                    mdns.scan(4_000),
                ).onEach(::onFound).collect()
            } catch (_: Throwable) {
            } finally {
                net.releaseMulticast()
                _scanning.value = false
            }
        }
    }

    private val _deep = MutableStateFlow<Pair<Int, Int>?>(null)
    /** Progreso (hechos, total) de la búsqueda profunda; null si no está en curso. */
    val deepScan: StateFlow<Pair<Int, Int>?> = _deep
    private var deepJob: Job? = null

    /** Búsqueda profunda a petición del usuario: recorre la /24 de su propia red buscando puertos de control. */
    fun deepScan() {
        if (deepJob?.isActive == true) return
        val me = net.localIpv4()
        val hosts = me?.let(com.nciautomation.tvcontrol.discovery.SubnetSweep::hosts).orEmpty()
        if (hosts.isEmpty()) { say("Conéctate a la red Wi-Fi del televisor"); return }
        deepJob = viewModelScope.launch {
            _deep.value = 0 to hosts.size
            try {
                com.nciautomation.tvcontrol.discovery.SubnetSweep.sweep(hosts, onProgress = { d, t -> _deep.value = d to t }) { ip, brand, proto ->
                    viewModelScope.launch(Dispatchers.Main) {
                        onFound(DiscoveredTv("ip:$ip", ip, "${brand.label} · $ip", null, null, brand, protocol = proto, source = "Búsqueda profunda"))
                    }
                }
            } finally { _deep.value = null }
        }
    }

    private fun onFound(tv: DiscoveredTv) {
        _discovered.value = DeviceMerger.merge(_discovered.value, tv)
        // Reconciliación de IP: mismo identificador persistente, distinta IP → actualizar registro
        repo.tvs.value.firstOrNull { it.id == tv.id && it.ip != tv.ip }?.let { repo.updateIp(it.id, tv.ip) }
    }

    /** ¿Está este televisor guardado visible ahora mismo en la red? */
    fun isPresent(tv: SavedTv, found: List<DiscoveredTv>) = found.any { it.id == tv.id || it.ip == tv.ip }

    fun addManual(ip: String) {
        val clean = ip.trim()
        viewModelScope.launch {
            if (!LanGuard.isLocal(clean)) { say("Introduce una IP de tu red local (p. ej. 192.168.1.20)"); return@launch }
            val found = PortProbe.classify(clean)
            if (found == null) { say("No se encontró un televisor compatible en $clean"); return@launch }
            val tv = DiscoveredTv("ip:$clean", clean, "${found.first.label} · $clean", null, null, found.first, protocol = found.second, source = "Manual")
            _discovered.value = _discovered.value.filterNot { it.ip == clean } + tv
        }
    }

    // ---------- sesión ----------

    fun pair(d: DiscoveredTv) {
        if (!d.supported) {
            say(
                if (d.brand == TvBrand.APPLE_TV) "Apple TV usa un protocolo cifrado de Apple que aún no está disponible en esta versión."
                else "Todavía no hay control para ${d.brand.label}",
            )
            return
        }
        val existing = repo.tvs.value.firstOrNull { it.id == d.id || it.ip == d.ip }
        val tv = SavedTv(
            id = existing?.id ?: d.id, ip = d.ip, originalName = d.friendlyName,
            customName = existing?.customName ?: d.friendlyName, brand = d.brand, model = d.modelName ?: existing?.model,
            mac = existing?.mac, room = existing?.room, isDefault = existing?.isDefault ?: repo.tvs.value.isEmpty(),
            protocol = d.protocol, port = d.port,
        )
        startSession(tv, saveOnConnect = true)
    }

    fun open(tv: SavedTv) = startSession(tv, saveOnConnect = false)

    fun retry() { engine?.retry() }

    private fun startSession(tv: SavedTv, saveOnConnect: Boolean) {
        closeSession()
        session = tv
        _favorites.value = favStore.get(tv.id)
        _screen.value = Screen.Remote(tv.id)
        val e = SessionEngine(
            scope = viewModelScope,
            factory = {
                val cur = repo.tvs.value.firstOrNull { it.id == tv.id } ?: session ?: tv
                AdapterFactory.create(
                    cur.protocol, cur.ip, cur.port,
                    AdapterFactory.Deps(
                        http = net.httpClient(), socketFactory = net.socketFactory(),
                        secrets = secrets.scoped(tv.id), lgCredentials = KeystoreLgCredentials(secrets, tv.id),
                        clientName = "NCI TV Control (${Build.MODEL})",
                    ),
                )
            },
            onAdapter = ::bindAdapter,
            onConnected = { a, first -> onConnected(tv, a, first, saveOnConnect) },
            rediscover = { rediscover(tv) },
            log = { android.util.Log.d("NciSession", it) },
        )
        engine = e
        sessionJobs += viewModelScope.launch { e.state.collect { _conn.value = it } }
        sessionJobs += viewModelScope.launch { e.latencyMs.collect { _latency.value = it } }
        e.start()
    }

    private var adapterJobs = mutableListOf<Job>()

    /** Engancha los flujos en vivo del adaptador (se rehace en cada reconexión). */
    private fun bindAdapter(a: TvAdapter) {
        adapterJobs.forEach { it.cancel() }; adapterJobs.clear()
        _features.value = a.features
        adapterJobs += viewModelScope.launch { a.capabilities.collect { _caps.value = it } }
        a.liveVolume?.let { f -> adapterJobs += viewModelScope.launch { f.collect { v -> if (v != null) _volume.value = v } } }
        a.liveForegroundApp?.let { f -> adapterJobs += viewModelScope.launch { f.collect { id -> if (id != null) onForegroundApp(id) } } }
        a.liveNowPlaying?.let { f -> adapterJobs += viewModelScope.launch { f.collect { _nowPlaying.value = it } } }
        a.liveScreenOn?.let { f -> adapterJobs += viewModelScope.launch { f.collect { on -> _screenOn.value = on; if (on == false) _nowPlaying.value = null } } }
        a.liveKeyboardFocus?.let { f ->
            adapterJobs += viewModelScope.launch {
                f.collect { focused ->
                    if (focused) { if (!kbDismissedForFocus) openKeyboard() }
                    else { kbDismissedForFocus = false; closeKeyboard() }
                }
            }
        }
        kbReplaceSupported = null
        adapterJobs += viewModelScope.launch { for (t in kbQueue) kbLock.withLock { pushText(a, t) } }
        if (a.liveNowPlaying == null) {
            // Sin aviso en vivo (p. ej. Roku): se consulta el estado real cada 3 s; los que no lo soportan responden null sin red.
            adapterJobs += viewModelScope.launch {
                while (true) {
                    delay(3_000)
                    if (_conn.value != ConnectionState.Connected || _screenOn.value == false) continue
                    a.nowPlaying().onSuccess { _nowPlaying.value = it }
                }
            }
        }
    }

    // ---------- teclado en vivo ----------

    fun openKeyboard() { kbSent = ""; _kbText.value = ""; _kbVisible.value = true }

    /** Cierra el teclado de la app; si la TV sigue con el campo enfocado no se vuelve a abrir solo hasta que lo suelte. */
    fun closeKeyboard() {
        if (_kbVisible.value && (engine?.adapter?.liveKeyboardFocus?.value == true)) kbDismissedForFocus = true
        _kbVisible.value = false; _kbText.value = ""; kbSent = ""
    }

    /** Cada cambio del cuadro de texto se refleja en la TV al instante (se agrupan los cambios más rápidos que la red). */
    fun onKeyboardText(t: String) {
        _kbText.value = t
        kbQueue.trySend(t)
    }

    /** «Enter» del teclado de la app: envía lo pendiente, pulsa Enter en la TV y cierra el teclado. */
    fun submitKeyboard() {
        val a = engine?.adapter ?: return
        val t = _kbText.value
        viewModelScope.launch {
            kbLock.withLock {
                pushText(a, t)
                a.sendEnter().onFailure { engine?.commandFailed(it) }
            }
        }
        closeKeyboard()
    }

    private suspend fun pushText(a: TvAdapter, text: String) {
        if (text == kbSent) return
        if (kbReplaceSupported != false) {
            val r = a.setText(text)
            if (r.isSuccess) { kbReplaceSupported = true; kbSent = text; return }
            if (r.exceptionOrNull() is UnsupportedOperationException) kbReplaceSupported = false
            else { engine?.commandFailed(r.exceptionOrNull()!!); return }
        }
        // Sin «reemplazar todo»: se envía solo la diferencia (borrar lo que sobra + escribir lo nuevo).
        val (del, add) = textDiff(kbSent, text)
        if (del > 0 && a.deleteChars(del).isFailure) return
        if (add.isNotEmpty() && a.sendText(add).isFailure) return
        kbSent = text
    }

    private suspend fun onConnected(tv: SavedTv, a: TvAdapter, first: Boolean, saveOnConnect: Boolean) {
        val info = if (Feature.INFO in a.features) a.info().getOrNull() else null
        if (info != null) _info.value = info
        val cur = repo.tvs.value.firstOrNull { it.id == tv.id }
        if (saveOnConnect && cur == null) {
            repo.upsert(tv.copy(model = info?.modelName ?: tv.model, mac = info?.mac ?: tv.mac))
        } else if (cur != null && info != null && (info.mac != null && info.mac != cur.mac || info.modelName != null && info.modelName != cur.model)) {
            repo.upsert(cur.copy(mac = info.mac ?: cur.mac, model = info.modelName ?: cur.model))
        }
        if (first) { loadApps(); if (_screen.value is Screen.Remote) say("Conectado a ${cur?.customName ?: tv.customName}") }
        if (Feature.VOLUME_READ in a.features && a.liveVolume?.value == null) a.getVolume().onSuccess { _volume.value = it }
        if (Feature.INPUTS in a.features) a.listInputs().onSuccess { _inputs.value = it }
        if (Feature.FOREGROUND_APP in a.features) a.foregroundApp().onSuccess { it?.let(::onForegroundApp) }
        // Red de seguridad: aunque la TV avise por suscripción, se consulta cada 6 s por si algún aviso se pierde.
        if (first && Feature.FOREGROUND_APP in a.features) startForegroundPolling()
    }

    private fun startForegroundPolling() {
        sessionJobs += viewModelScope.launch {
            while (true) {
                delay(6_000)
                val a = engine?.adapter ?: continue
                if (_conn.value == ConnectionState.Connected) a.foregroundApp().onSuccess { it?.let(::onForegroundApp) }
            }
        }
    }

    private fun onForegroundApp(id: String) {
        _foreground.value = id
        val tv = session ?: return
        // Google TV / Chromecast: sin lista de instaladas → se aprende de lo que la TV abre.
        if (!_appsVerified.value && _apps.value.none { it.id == id } && id.contains('.')) {
            prefs.addSeenApp(tv.id, id)
            _apps.value = _apps.value + appFromPackage(id)
            refreshShortcuts()
        }
    }

    private fun appFromPackage(pkg: String): TvApp {
        val k = KnownApps.all.firstOrNull { it.tvPackage == pkg || it.iconPackage == pkg }
        val title = k?.title ?: pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        return TvApp(pkg, title)
    }

    fun loadApps() {
        val a = engine?.adapter ?: return
        val tv = session ?: return
        viewModelScope.launch {
            _appsLoading.value = true
            val r = if (Feature.APPS_LIST in a.features) a.listApps() else Result.failure(UnsupportedOperationException())
            r.onSuccess { list ->
                _apps.value = list
                _appsVerified.value = true
            }.onFailure {
                if (Feature.APP_LAUNCH in a.features) {
                    val cast = tv.protocol == TvProtocol.CAST_V2
                    val catalog = KnownApps.asTvApps(cast)
                    val seen = prefs.seenApps(tv.id).filter { s -> catalog.none { it.id == s } }.map(::appFromPackage)
                    _apps.value = catalog + seen
                    _appsVerified.value = false
                } else if (it !is UnsupportedOperationException) say(it.message ?: "No se pudieron leer las apps")
            }
            _appsLoading.value = false
            refreshShortcuts()
        }
    }

    private suspend fun rediscover(tv: SavedTv): Boolean {
        if (!net.isOnLocalNetwork()) return false
        val before = repo.tvs.value.firstOrNull { it.id == tv.id }?.ip ?: tv.ip
        net.acquireMulticast()
        try {
            merge(SsdpScanner(net.httpClient(), net::bind).scan(2_500), mdns.scan(3_000)).collect { d ->
                onFound(d)
                if (d.id != tv.id && d.brand == tv.brand && d.friendlyName == tv.originalName && d.ip != before) repo.updateIp(tv.id, d.ip)
            }
        } catch (_: Throwable) {
        } finally { net.releaseMulticast() }
        val after = repo.tvs.value.firstOrNull { it.id == tv.id }?.ip
        if (after != null && after != before) { session = session?.copy(ip = after); say("La TV cambió de IP: $after") }
        return after != before
    }

    private fun closeSession() {
        sessionJobs.forEach { it.cancel() }; sessionJobs.clear()
        adapterJobs.forEach { it.cancel() }; adapterJobs.clear()
        engine?.close(); engine = null
        session = null
        _apps.value = emptyList(); _appsVerified.value = true; _foreground.value = null; _favorites.value = emptyList()
        _nowPlaying.value = null; _screenOn.value = null; _kbVisible.value = false; _kbText.value = ""; kbSent = ""; kbDismissedForFocus = false
        _inputs.value = emptyList(); _volume.value = null; _info.value = null; _caps.value = emptyMap(); _features.value = emptySet()
        _shortcuts.value = (0..3).map { Shortcut(it, null) }
        _conn.value = ConnectionState.Disconnected; _latency.value = null
    }

    fun back() { closeSession(); _screen.value = Screen.Devices; scan(quiet = true) }

    fun onAppForeground() { engine?.setPaused(false) }
    fun onAppBackground() { engine?.setPaused(true) }

    // ---------- administración ----------

    fun rename(id: String, name: String) = repo.rename(id, name)
    fun setDefault(id: String) = repo.setDefault(id)
    fun forget(id: String) {
        if (session?.id == id) back()
        secrets.removeAllFor(id)
        favStore.clear(id)
        prefs.clear(id)
        iconCache.clearFor(id)
        repo.remove(id)
    }

    fun updatePrefs(f: (UiPrefs) -> UiPrefs) = prefs.update(f)
    fun setControlStyle(s: ControlStyle) = prefs.update { it.copy(controlStyle = s) }

    // ---------- control ----------

    private fun act(block: suspend (TvAdapter) -> Result<*>) {
        val a = engine?.adapter ?: return
        viewModelScope.launch {
            block(a).onFailure { t ->
                if (t is UnsupportedOperationException) say(t.message ?: "No disponible")
                else { engine?.commandFailed(t); if (t !is IOException) say(t.message ?: "Comando rechazado") }
            }
        }
    }

    fun submitPin(pin: String) {
        val a = engine?.adapter ?: return
        viewModelScope.launch {
            a.submitPin(pin.trim()).onFailure { say(it.message ?: "Código incorrecto") }
        }
    }

    fun key(k: RemoteKey) = act { it.key(k) }

    fun volumeUp() {
        _volume.value?.let { (v, m) -> _volume.value = (v + 1).coerceAtMost(100) to m } // respuesta visual inmediata
        act { a -> a.volumeUp().also { if (a.liveVolume == null && Feature.VOLUME_READ in a.features) a.getVolume().onSuccess { _volume.value = it } } }
    }
    fun volumeDown() {
        _volume.value?.let { (v, m) -> _volume.value = (v - 1).coerceAtLeast(0) to m }
        act { a -> a.volumeDown().also { if (a.liveVolume == null && Feature.VOLUME_READ in a.features) a.getVolume().onSuccess { _volume.value = it } } }
    }
    fun setVolume(level: Int) {
        _volume.value = level to (_volume.value?.second ?: false)
        act { it.setVolume(level) }
    }
    fun toggleMute() {
        val m = !(_volume.value?.second ?: false)
        // Sin lectura de volumen (Roku, Fire TV…) solo se alterna: no se muestra un nivel inventado.
        _volume.value?.let { _volume.value = it.first to m }
        act { it.setMute(m) }
    }
    fun channelUp() = act { it.channelUp() }
    fun channelDown() = act { it.channelDown() }
    fun media(m: MediaAction) = act { it.media(m) }
    fun powerOff() = act { it.powerOff() }

    fun launch(app: TvApp) {
        _foreground.value = app.id
        act { a -> a.launchApp(app.id) }
    }

    fun toggleFavorite(appId: String) { val id = session?.id ?: return; _favorites.value = favStore.toggle(id, appId) }

    fun setShortcut(slot: Int, app: TvApp?) {
        val id = session?.id ?: return
        prefs.setShortcut(id, slot, app?.id)
        refreshShortcuts()
    }

    /** Asigna los 4 botones de color: lo elegido por el usuario o, por defecto, las apps más populares instaladas. */
    private fun refreshShortcuts() {
        val tv = session ?: return
        val list = _apps.value
        val chosen = prefs.shortcuts(tv.id).map { id -> id?.let { i -> list.firstOrNull { it.id == i } } }
        val used = chosen.filterNotNull().map { it.id }.toMutableSet()
        val defaults = ArrayDeque(
            (KnownApps.defaultShortcuts.mapNotNull { key -> list.firstOrNull { KnownApps.match(it)?.key == key } } +
                list.filter { KnownApps.match(it) != null } + list).distinctBy { it.id }.filter { it.id !in used },
        )
        _shortcuts.value = chosen.mapIndexed { i, a -> Shortcut(i, a ?: defaults.removeFirstOrNull()?.also { used += it.id }) }
    }

    /** Logo oficial: el de la propia TV (protocolo o URL) y, si no hay, el de su ficha pública de Google Play. */
    suspend fun icon(app: TvApp): ImageBitmap? {
        val tvId = session?.id ?: return null
        val a = engine?.adapter
        val known = KnownApps.match(app)
        // Apps conocidas (Netflix, Prime Video, Disney+…): primero el logo OFICIAL de su ficha de Google Play
        // (nítido, cuadrado, el mismo que en el teléfono); la imagen de la TV queda como respaldo sin internet.
        val sources = buildList<suspend () -> ByteArray?> {
            known?.let { k -> add { iconCache.playStoreIcon(k.iconPackage) } }
            if (a != null) add { a.appIcon(app) }
            app.iconUrl?.let { u -> add { iconCache.fetch(u) } }
            if (known == null && app.id.count { it == '.' } >= 1 && !app.id.contains(':')) add { iconCache.playStoreIcon(app.id) }
        }
        return iconCache.load("v3|$tvId|${app.id}", sources)
    }

    fun cachedIcon(app: TvApp): ImageBitmap? = session?.id?.let { iconCache.cached("v3|$it|${app.id}") }

    fun setInput(i: TvInput) = act { it.setInput(i.id) }
    fun sendText(t: String) = act { it.sendText(t) }
    fun deleteChar() = act { it.deleteChars(1) }
    fun enter() = act { it.sendEnter() }
    fun click() = act { it.pointerClick() }
    /** dy > 0 sube el contenido, dy < 0 lo baja (mismo sentido en todas las plataformas). */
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
                engine?.adapter?.pointerMove(x, y)
                delay(10)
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
            if (ok && session?.id == tv.id) { delay(6_000); engine?.nudge() }
        }
    }

    override fun onCleared() { closeSession() }
}

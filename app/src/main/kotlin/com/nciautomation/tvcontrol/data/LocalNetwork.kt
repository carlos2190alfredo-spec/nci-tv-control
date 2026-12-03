package com.nciautomation.tvcontrol.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.net.DatagramSocket
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/**
 * Enlaza el tráfico hacia el televisor a la red Wi-Fi/Ethernet aunque los datos móviles
 * sigan activos, gestiona el MulticastLock (SSDP/mDNS) y avisa en tiempo real de cambios de red.
 *
 * Rendimiento: un único OkHttpClient por red (pool keep-alive compartido) en lugar de uno por
 * llamada; las pulsaciones HTTP (Roku, Fire TV, Samsung REST) reutilizan la conexión abierta.
 */
class LocalNetwork(context: Context) {
    private val app = context.applicationContext
    private val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var lock: WifiManager.MulticastLock? = null

    private val pool = ConnectionPool(8, 2, TimeUnit.MINUTES)
    @Volatile private var cached: Pair<Network?, OkHttpClient>? = null

    private val _online = MutableStateFlow(localNetwork() != null)
    /** true mientras haya Wi-Fi/Ethernet. Se actualiza al instante con el callback del sistema. */
    val online: StateFlow<Boolean> = _online

    /** Se incrementa cada vez que aparece una red local nueva (para reconectar de inmediato). */
    private val _generation = MutableStateFlow(0)
    val generation: StateFlow<Int> = _generation

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            cached = null; _online.value = true; _generation.value++
        }
        override fun onLost(network: Network) {
            cached = null; _online.value = localNetwork() != null
        }
    }

    init {
        runCatching {
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build()
            cm.registerNetworkCallback(req, callback)
        }
    }

    /** Libera el aviso de red (para usos puntuales fuera de la app, p. ej. el apagado programado). */
    fun close() { runCatching { cm.unregisterNetworkCallback(callback) } }

    @Suppress("DEPRECATION")
    fun localNetwork(): Network? = cm.allNetworks.firstOrNull {
        val c = cm.getNetworkCapabilities(it) ?: return@firstOrNull false
        c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun isOnLocalNetwork(): Boolean = localNetwork() != null

    /** IPv4 del teléfono en la red local (para la búsqueda profunda); null si no hay. */
    fun localIpv4(): String? {
        val n = localNetwork() ?: return null
        return cm.getLinkProperties(n)?.linkAddresses?.map { it.address }
            ?.firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }?.hostAddress
    }

    /** Fábrica de sockets TCP enlazada a la red local (para protocolos TLS crudos). */
    fun socketFactory(): SocketFactory = NoDelaySocketFactory(localNetwork()?.socketFactory ?: SocketFactory.getDefault())

    fun httpClient(): OkHttpClient {
        val n = localNetwork()
        cached?.let { (net, client) -> if (net == n) return client }
        val b = OkHttpClient.Builder()
            .connectionPool(pool)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            // retryOnConnectionFailure queda activo: solo recupera conexiones keep-alive que la TV ya cerró
            // (la petición no llegó a procesarse); los comandos tipo toggle nunca se reenvían a nivel de app.
        b.socketFactory(NoDelaySocketFactory(n?.socketFactory ?: SocketFactory.getDefault()))
        return b.build().also { cached = n to it }
    }

    fun bind(socket: DatagramSocket) { localNetwork()?.bindSocket(socket) }

    fun acquireMulticast() {
        if (lock == null) lock = wifi.createMulticastLock("nci-discovery").apply { setReferenceCounted(true) }
        runCatching { lock?.acquire() }
    }

    fun releaseMulticast() { runCatching { lock?.takeIf { it.isHeld }?.release() } }
}

package com.nciautomation.tvcontrol.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import okhttp3.OkHttpClient
import java.net.DatagramSocket

/**
 * Enlaza el tráfico hacia el televisor a la red Wi-Fi/Ethernet aunque los datos móviles
 * sigan activos, y gestiona el MulticastLock necesario para SSDP.
 */
class LocalNetwork(context: Context) {
    private val app = context.applicationContext
    private val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var lock: WifiManager.MulticastLock? = null

    @Suppress("DEPRECATION")
    fun localNetwork(): Network? = cm.allNetworks.firstOrNull {
        val c = cm.getNetworkCapabilities(it) ?: return@firstOrNull false
        c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun isOnLocalNetwork(): Boolean = localNetwork() != null

    fun httpClient(): OkHttpClient {
        val n = localNetwork()
        return if (n != null) OkHttpClient.Builder().socketFactory(n.socketFactory).build() else OkHttpClient()
    }

    fun bind(socket: DatagramSocket) { localNetwork()?.bindSocket(socket) }

    fun acquireMulticast() {
        if (lock == null) lock = wifi.createMulticastLock("nci-ssdp").apply { setReferenceCounted(false) }
        lock?.takeIf { !it.isHeld }?.acquire()
    }

    fun releaseMulticast() { lock?.takeIf { it.isHeld }?.release() }
}

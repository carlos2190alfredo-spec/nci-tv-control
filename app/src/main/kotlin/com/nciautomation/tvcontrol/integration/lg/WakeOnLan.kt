package com.nciautomation.tvcontrol.integration.lg

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

object WakeOnLan {
    fun magicPacket(mac: String): ByteArray {
        val m = parseMac(mac) ?: throw IllegalArgumentException("MAC inválida")
        val out = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) out[i] = 0xFF.toByte()
        for (r in 0 until 16) System.arraycopy(m, 0, out, 6 + r * 6, 6)
        return out
    }

    fun parseMac(mac: String): ByteArray? {
        val parts = mac.trim().split(':', '-')
        if (parts.size != 6) return null
        return runCatching { ByteArray(6) { parts[it].toInt(16).toByte() } }.getOrNull()
    }

    /** Envía el paquete mágico por broadcast UDP (puertos 9 y 7). Devuelve true si se envió. */
    fun send(mac: String, broadcast: String = "255.255.255.255", bind: (DatagramSocket) -> Unit = {}): Boolean =
        runCatching {
            val data = magicPacket(mac)
            DatagramSocket().use { s ->
                bind(s)
                s.broadcast = true
                val addr = InetAddress.getByName(broadcast)
                for (port in intArrayOf(9, 7)) s.send(DatagramPacket(data, data.size, addr, port))
            }
            true
        }.getOrDefault(false)
}

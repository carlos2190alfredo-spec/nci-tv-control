package com.nciautomation.tvcontrol.core

import java.net.InetAddress

/**
 * Los televisores solo se contactan dentro de la red local. Rechaza direcciones
 * públicas o inesperadas (p. ej. un LOCATION SSDP malicioso que apunte a Internet).
 */
object LanGuard {
    fun isLocal(host: String): Boolean {
        val literal = Regex("^[0-9]{1,3}(\\.[0-9]{1,3}){3}$").matches(host) || host.contains(':')
        if (!literal) return false
        val a = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
        if (a.isLoopbackAddress) return true
        return a.isSiteLocalAddress || a.isLinkLocalAddress || isUniqueLocalV6(a)
    }

    private fun isUniqueLocalV6(a: InetAddress): Boolean {
        val b = a.address
        return b.size == 16 && (b[0].toInt() and 0xFE) == 0xFC
    }
}

package com.nciautomation.tvcontrol.discovery

import com.nciautomation.tvcontrol.core.DiscoveredTv
import com.nciautomation.tvcontrol.core.TvBrand

/**
 * Un mismo equipo puede anunciarse por varias vías (p. ej. un Google TV: servicio remoto v2 por
 * mDNS + Google Cast + DIAL por SSDP). Se fusiona por IP y se conserva el protocolo que da más
 * control; el nombre y la marca más específicos se mantienen.
 */
object DeviceMerger {
    fun merge(current: List<DiscoveredTv>, incoming: DiscoveredTv): List<DiscoveredTv> {
        val same = current.firstOrNull { it.ip == incoming.ip }
            ?: return current.filterNot { it.id == incoming.id } + incoming
        val best = pick(same, incoming)
        return current.map { if (it === same) best else it }
    }

    fun pick(a: DiscoveredTv, b: DiscoveredTv): DiscoveredTv {
        val (win, lose) = if (b.protocol.priority > a.protocol.priority) b to a else a to b
        val brand = when {
            win.brand != TvBrand.UNKNOWN && win.brand != TvBrand.CHROMECAST -> win.brand
            lose.brand != TvBrand.UNKNOWN && lose.brand != TvBrand.CHROMECAST -> lose.brand
            else -> win.brand
        }
        // Los nombres de mDNS/Cast suelen ser los que el usuario puso («TV Sala»); los de UPnP, genéricos.
        val name = listOf(win, lose).firstOrNull { "mDNS" in it.source }?.friendlyName ?: win.friendlyName
        return win.copy(
            brand = brand,
            friendlyName = name,
            modelName = win.modelName ?: lose.modelName,
            manufacturer = win.manufacturer ?: lose.manufacturer,
            source = (win.source.split(" + ") + lose.source.split(" + ")).distinct().joinToString(" + "),
        )
    }
}

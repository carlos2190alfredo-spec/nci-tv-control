package com.nciautomation.tvcontrol.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.nciautomation.tvcontrol.core.DiscoveredTv
import com.nciautomation.tvcontrol.core.LanGuard
import com.nciautomation.tvcontrol.core.TvBrand
import com.nciautomation.tvcontrol.core.TvProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address

/**
 * Descubrimiento mDNS/DNS-SD (NsdManager del sistema, sin librerías). Cubre lo que SSDP no ve:
 * Google TV / Android TV (servicio remoto v2), Chromecast, Fire TV y Apple TV.
 * Solo se aceptan direcciones IPv4 privadas (LanGuard).
 */
class MdnsScanner(context: Context) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager

    private data class Kind(val type: String, val brand: TvBrand, val protocol: TvProtocol)

    private val kinds = listOf(
        Kind("_androidtvremote2._tcp.", TvBrand.ANDROID_TV, TvProtocol.ANDROID_TV_REMOTE),
        Kind("_googlecast._tcp.", TvBrand.CHROMECAST, TvProtocol.CAST_V2),
        Kind("_amzn-wplay._tcp.", TvBrand.FIRE_TV, TvProtocol.FIRE_TV_REST),
        Kind("_companion-link._tcp.", TvBrand.APPLE_TV, TvProtocol.APPLE_COMPANION),
        Kind("_airplay._tcp.", TvBrand.APPLE_TV, TvProtocol.APPLE_COMPANION),
    )

    fun scan(timeoutMs: Long = 4_000): Flow<DiscoveredTv> = callbackFlow {
        // NsdManager (API < 34) solo resuelve un servicio a la vez: cola secuencial.
        val queue = Channel<Pair<NsdServiceInfo, Kind>>(Channel.UNLIMITED)
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        for (k in kinds) {
            val l = object : NsdManager.DiscoveryListener {
                override fun onServiceFound(info: NsdServiceInfo) { queue.trySend(info to k) }
                override fun onDiscoveryStarted(serviceType: String) = Unit
                override fun onDiscoveryStopped(serviceType: String) = Unit
                override fun onServiceLost(info: NsdServiceInfo) = Unit
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            }
            if (runCatching { nsd.discoverServices(k.type, NsdManager.PROTOCOL_DNS_SD, l) }.isSuccess) listeners += l
        }
        val resolver = launch {
            for ((info, kind) in queue) {
                val r = resolve(info) ?: continue
                toTv(r, kind)?.let { trySend(it) }
            }
        }
        launch { delay(timeoutMs); resolver.cancel(); close() }
        awaitClose {
            queue.close()
            listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(info: NsdServiceInfo): NsdServiceInfo? {
        val d = CompletableDeferred<NsdServiceInfo?>()
        runCatching {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { d.complete(null) }
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) { d.complete(serviceInfo) }
            })
        }.onFailure { return null }
        return withTimeoutOrNull(1_500) { d.await() }
    }

    @Suppress("DEPRECATION")
    private fun ipv4(i: NsdServiceInfo): String? {
        if (Build.VERSION.SDK_INT >= 34) {
            i.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress?.let { return it }
        }
        return (i.host as? Inet4Address)?.hostAddress ?: i.host?.hostAddress?.takeIf { '.' in it }
    }

    private fun txt(i: NsdServiceInfo, key: String): String? =
        runCatching { i.attributes[key]?.let { String(it, Charsets.UTF_8) } }.getOrNull()?.trim()?.ifEmpty { null }

    private fun toTv(i: NsdServiceInfo, k: Kind): DiscoveredTv? {
        val ip = ipv4(i) ?: return null
        if (!LanGuard.isLocal(ip)) return null
        val serviceName = i.serviceName.orEmpty()
        return when (k.protocol) {
            TvProtocol.CAST_V2 -> {
                val model = txt(i, "md")
                val name = txt(i, "fn") ?: serviceName
                // Grupos de altavoces y altavoces Nest no son pantallas: se descartan.
                val ca = txt(i, "ca")?.toIntOrNull()
                if (model != null && (model.contains("Group", true) || model.contains("Nest Mini", true) || model.contains("Home Mini", true))) return null
                if (ca != null && ca and 1 == 0 && model?.contains("Chromecast", true) != true && model?.contains("TV", true) != true) return null
                val isGoogleTv = model?.contains("Google TV", true) == true
                DiscoveredTv(
                    id = "cast:" + (txt(i, "id") ?: ip), ip = ip, friendlyName = name,
                    manufacturer = "Google", modelName = model,
                    brand = if (isGoogleTv) TvBrand.ANDROID_TV else BrandDetector.detect(null, null, null, null, model).takeIf { it != TvBrand.UNKNOWN } ?: TvBrand.CHROMECAST,
                    protocol = TvProtocol.CAST_V2, port = i.port.takeIf { it > 0 } ?: 8009, source = "mDNS",
                )
            }
            TvProtocol.APPLE_COMPANION -> {
                val model = txt(i, "model") ?: txt(i, "rpMd")
                if (model?.startsWith("AppleTV", true) != true) return null // Macs, HomePods, AirPlay de otras marcas
                DiscoveredTv(
                    id = "apple:" + (txt(i, "deviceid") ?: serviceName), ip = ip, friendlyName = serviceName,
                    manufacturer = "Apple", modelName = model, brand = TvBrand.APPLE_TV,
                    protocol = TvProtocol.APPLE_COMPANION, port = i.port, source = "mDNS",
                )
            }
            TvProtocol.FIRE_TV_REST -> DiscoveredTv(
                id = "ftv:$serviceName", ip = ip, friendlyName = txt(i, "n") ?: serviceName.substringBefore("-").ifEmpty { "Fire TV" },
                manufacturer = "Amazon", modelName = txt(i, "mn") ?: txt(i, "md"), brand = TvBrand.FIRE_TV,
                protocol = TvProtocol.FIRE_TV_REST, port = TvProtocol.FIRE_TV_REST.defaultPort, source = "mDNS",
            )
            else -> DiscoveredTv(
                id = "atv:$serviceName", ip = ip, friendlyName = serviceName.ifEmpty { "Google TV" },
                manufacturer = null, modelName = txt(i, "md"), brand = TvBrand.ANDROID_TV,
                protocol = TvProtocol.ANDROID_TV_REMOTE, port = i.port.takeIf { it > 0 } ?: 6466, source = "mDNS",
            )
        }
    }
}

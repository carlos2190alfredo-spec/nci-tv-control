package com.nciautomation.tvcontrol.discovery

import com.nciautomation.tvcontrol.core.LanGuard
import com.nciautomation.tvcontrol.core.TvBrand
import com.nciautomation.tvcontrol.core.TvProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Alternativa manual: comprueba EN PARALELO unos pocos puertos conocidos en UNA IP indicada por
 * el usuario (nunca barre la red). El orden de [PROBES] es la preferencia si hay varios abiertos.
 */
object PortProbe {
    private val PROBES = listOf(
        Triple(3001, TvBrand.LG, TvProtocol.LG_SSAP),
        Triple(3000, TvBrand.LG, TvProtocol.LG_SSAP),
        Triple(8060, TvBrand.ROKU, TvProtocol.ROKU_ECP),
        Triple(8002, TvBrand.SAMSUNG, TvProtocol.SAMSUNG_WS),
        Triple(8001, TvBrand.SAMSUNG, TvProtocol.SAMSUNG_WS),
        Triple(6466, TvBrand.ANDROID_TV, TvProtocol.ANDROID_TV_REMOTE),
        Triple(8080, TvBrand.FIRE_TV, TvProtocol.FIRE_TV_REST),
        Triple(8009, TvBrand.CHROMECAST, TvProtocol.CAST_V2),
        Triple(49153, TvBrand.APPLE_TV, TvProtocol.APPLE_COMPANION),
    )

    private fun open(ip: String, port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress(ip, port), 800); true }
    }.getOrDefault(false)

    suspend fun classify(ip: String): Pair<TvBrand, TvProtocol>? = withContext(Dispatchers.IO) {
        if (!LanGuard.isLocal(ip)) return@withContext null
        val open = coroutineScope { PROBES.map { p -> async { p.takeIf { open(ip, it.first) } } }.awaitAll() }.filterNotNull()
        val ports = open.map { it.first }.toSet()
        // Fire TV y Chromecast con Google TV también abren 8009 (Cast): el puerto específico manda.
        val best = when {
            8080 in ports && 8009 in ports && 6466 !in ports -> open.first { it.first == 8080 }
            else -> open.firstOrNull()
        } ?: return@withContext null
        best.second to best.third
    }
}

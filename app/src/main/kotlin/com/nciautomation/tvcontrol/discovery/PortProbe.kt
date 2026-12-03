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

    private val STRICT_PORTS = listOf(3000, 3001, 8060, 8001, 8002, 6466, 6467, 8009, 8080)

    private fun open(ip: String, port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress(ip, port), 800); true }
    }.getOrDefault(false)

    /** GET HTTP breve a un puerto de una IP local; null si falla. Solo para confirmar identidad en la búsqueda profunda. */
    private fun httpGet(ip: String, port: Int, path: String): String? = runCatching {
        val c = java.net.URL("http://$ip:$port$path").openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 800; c.readTimeout = 1200; c.instanceFollowRedirects = false
        try { if (c.responseCode == 200) c.inputStream.use { it.readNBytes(4096).toString(Charsets.UTF_8) } else null } finally { c.disconnect() }
    }.getOrNull()

    /**
     * Reglas estrictas para la búsqueda profunda (barrido de toda la subred): un puerto abierto suelto no basta
     * (3000 y 8080 los usan routers, NAS y servidores de desarrollo). Se exige más de una señal o una
     * confirmación HTTP de la identidad del equipo.
     */
    internal fun strictChoice(ports: Set<Int>, verify: (Int, String) -> String?): Pair<TvBrand, TvProtocol>? = when {
        3000 in ports && 3001 in ports -> TvBrand.LG to TvProtocol.LG_SSAP
        8060 in ports && verify(8060, "/query/device-info")?.contains("<device-info>") == true -> TvBrand.ROKU to TvProtocol.ROKU_ECP
        8001 in ports && verify(8001, "/api/v2/")?.contains("Samsung", ignoreCase = true) == true -> TvBrand.SAMSUNG to TvProtocol.SAMSUNG_WS
        6466 in ports && 6467 in ports -> TvBrand.ANDROID_TV to TvProtocol.ANDROID_TV_REMOTE
        8080 in ports && 8009 in ports && 6466 !in ports -> TvBrand.FIRE_TV to TvProtocol.FIRE_TV_REST
        8009 in ports -> TvBrand.CHROMECAST to TvProtocol.CAST_V2
        else -> null
    }

    suspend fun classify(ip: String, strict: Boolean = false): Pair<TvBrand, TvProtocol>? = withContext(Dispatchers.IO) {
        if (!LanGuard.isLocal(ip)) return@withContext null
        if (strict) {
            val ports = coroutineScope { (STRICT_PORTS).map { p -> async { p.takeIf { open(ip, it) } } }.awaitAll() }.filterNotNull().toSet()
            if (ports.isEmpty()) return@withContext null
            return@withContext strictChoice(ports) { port, path -> httpGet(ip, port, path) }
        }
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

package com.nciautomation.tvcontrol.discovery

import com.nciautomation.tvcontrol.core.LanGuard
import com.nciautomation.tvcontrol.core.TvBrand
import com.nciautomation.tvcontrol.core.TvProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * «Búsqueda profunda»: para TVs que no se anuncian por SSDP/mDNS (Wi-Fi con aislamiento multicast,
 * routers que filtran, equipos poco comunes). Solo se ejecuta cuando el usuario lo pide, solo recorre la
 * subred /24 de SU propio teléfono (red privada) y solo comprueba los puertos de control conocidos.
 */
object SubnetSweep {
    /** Hosts de la /24 del teléfono, sin la red, el broadcast ni el propio teléfono. Vacío si no es una IP privada. */
    fun hosts(localIp: String): List<String> {
        if (!LanGuard.isLocal(localIp)) return emptyList()
        val p = localIp.split('.')
        if (p.size != 4) return emptyList()
        val base = p.take(3).joinToString(".")
        return (1..254).map { "$base.$it" }.filter { it != localIp }
    }

    /** Clasifica cada host; llama a [onFound] por cada uno que responde como TV conocida y [onProgress] (hechos, total). */
    suspend fun sweep(
        ips: List<String>,
        concurrency: Int = 24,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        onFound: (String, TvBrand, TvProtocol) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val gate = Semaphore(concurrency)
        var done = 0
        coroutineScope {
            ips.map { ip ->
                async {
                    gate.withPermit {
                        PortProbe.classify(ip, strict = true)?.let { (b, pr) -> onFound(ip, b, pr) }
                        synchronized(gate) { done++ }
                        onProgress(done, ips.size)
                    }
                }
            }.awaitAll()
        }
    }
}

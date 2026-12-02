package com.nciautomation.tvcontrol.discovery

import com.nciautomation.tvcontrol.core.LanGuard
import com.nciautomation.tvcontrol.core.TvBrand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

/** Alternativa manual: comprueba unos pocos puertos conocidos en UNA IP indicada por el usuario. */
object PortProbe {
    private fun open(ip: String, port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress(ip, port), 700); true }
    }.getOrDefault(false)

    suspend fun classify(ip: String): TvBrand? = withContext(Dispatchers.IO) {
        if (!LanGuard.isLocal(ip)) return@withContext null
        when {
            open(ip, 3001) || open(ip, 3000) -> TvBrand.LG
            open(ip, 8060) -> TvBrand.ROKU
            open(ip, 8001) || open(ip, 8002) -> TvBrand.SAMSUNG
            open(ip, 6466) -> TvBrand.ANDROID_TV
            else -> null
        }
    }
}

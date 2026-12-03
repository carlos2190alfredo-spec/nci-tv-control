package com.nciautomation.tvcontrol.integration.lg

import java.net.URI

/**
 * Los iconos de las apps los sirve la propia TV por HTTP en la red local. Solo se aceptan URLs
 * cuyo host sea exactamente la IP del televisor (evita que una respuesta manipulada nos haga
 * descargar de otro destino). No se empaqueta ningún logo de terceros en la app.
 */
object LgIcons {
    fun resolve(tvIp: String, raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        val url = when {
            s.startsWith("//") -> return null
            s.startsWith("/") -> "http://$tvIp:3000$s"
            s.startsWith("http://") || s.startsWith("https://") -> s
            else -> return null
        }
        val u = runCatching { URI(url) }.getOrNull() ?: return null
        if (u.host == tvIp) return url
        // webOS suele anunciar sus iconos como http://lgsmarttv.lan:3000/... o 127.0.0.1: se piden SIEMPRE
        // a la IP de la TV (nunca a otro host), conservando solo puerto y ruta.
        val local = u.host == null || u.host == "127.0.0.1" || u.host == "localhost" || u.host.endsWith(".lan") || u.host.startsWith("lgsmarttv")
        if (!local || u.rawPath.isNullOrEmpty()) return null
        val port = if (u.port > 0) u.port else 3000
        return "http://$tvIp:$port${u.rawPath}" + (u.rawQuery?.let { "?$it" } ?: "")
    }
}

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
        return if (u.host == tvIp) url else null
    }
}

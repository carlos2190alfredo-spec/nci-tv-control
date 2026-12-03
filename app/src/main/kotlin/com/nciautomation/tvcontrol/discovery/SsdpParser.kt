package com.nciautomation.tvcontrol.discovery

import com.nciautomation.tvcontrol.core.TvBrand
import com.nciautomation.tvcontrol.core.TvProtocol

object SsdpParser {
    data class Response(val st: String?, val usn: String?, val location: String?, val server: String?)

    val SEARCH_TARGETS = listOf(
        "urn:lge-com:service:webos-second-screen:1",
        "urn:schemas-upnp-org:device:MediaRenderer:1",
        "urn:dial-multiscreen-org:service:dial:1",
        "roku:ecp",
        "urn:samsung.com:device:RemoteControlReceiver:1",
        "urn:schemas-upnp-org:device:tvdevice:1",
    )

    fun mSearch(st: String, mx: Int = 2): String =
        "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: $mx\r\nST: $st\r\n\r\n"

    fun parse(raw: String): Response? {
        val lines = raw.split("\r\n", "\n")
        if (lines.isEmpty() || !lines[0].startsWith("HTTP/1.1 200") && !lines[0].startsWith("NOTIFY")) return null
        val h = HashMap<String, String>()
        for (l in lines.drop(1)) {
            val i = l.indexOf(':')
            if (i > 0) h[l.substring(0, i).trim().uppercase()] = l.substring(i + 1).trim()
        }
        return Response(h["ST"] ?: h["NT"], h["USN"], h["LOCATION"], h["SERVER"])
    }

    /** UDN (uuid:...) extraído de USN, si existe. */
    fun udn(usn: String?): String? = usn?.substringBefore("::")?.takeIf { it.startsWith("uuid:") }
}

object UpnpDescription {
    data class Info(
        val friendlyName: String?,
        val manufacturer: String?,
        val modelName: String?,
        val modelNumber: String?,
        val udn: String?,
    )

    private fun tag(xml: String, name: String): String? =
        Regex("<$name>\\s*([^<]*?)\\s*</$name>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }

    fun parse(xml: String) = Info(
        friendlyName = tag(xml, "friendlyName"),
        manufacturer = tag(xml, "manufacturer"),
        modelName = tag(xml, "modelName"),
        modelNumber = tag(xml, "modelNumber"),
        udn = tag(xml, "UDN"),
    )
}

object BrandDetector {
    fun detect(manufacturer: String?, server: String?, st: String?, usn: String?, model: String? = null): TvBrand {
        val all = listOfNotNull(manufacturer, server, st, usn, model).joinToString(" ").lowercase()
        return when {
            "lge-com" in all || "webos" in all || Regex("\\blg\\b|lg electronics").containsMatchIn(all) -> TvBrand.LG
            "samsung" in all || "tizen" in all -> TvBrand.SAMSUNG
            "roku" in all -> TvBrand.ROKU
            "amazon" in all || "fire tv" in all || "firetv" in all || "aft" == model?.lowercase()?.take(3) -> TvBrand.FIRE_TV
            "apple" in all -> TvBrand.APPLE_TV
            "chromecast" in all && "google tv" !in all -> TvBrand.CHROMECAST
            "sony" in all || "bravia" in all -> TvBrand.SONY
            "android" in all || "google" in all -> TvBrand.ANDROID_TV
            else -> TvBrand.UNKNOWN
        }
    }

    /** Protocolo de control por defecto para una plataforma detectada por SSDP. */
    fun protocolFor(brand: TvBrand): TvProtocol = when (brand) {
        TvBrand.LG -> TvProtocol.LG_SSAP
        TvBrand.SAMSUNG -> TvProtocol.SAMSUNG_WS
        TvBrand.ROKU -> TvProtocol.ROKU_ECP
        TvBrand.FIRE_TV -> TvProtocol.FIRE_TV_REST
        // Sony BRAVIA y la mayoría de TV con Google TV/Android TV integran el servicio remoto v2.
        TvBrand.ANDROID_TV, TvBrand.SONY -> TvProtocol.ANDROID_TV_REMOTE
        TvBrand.CHROMECAST -> TvProtocol.CAST_V2
        TvBrand.APPLE_TV -> TvProtocol.APPLE_COMPANION
        TvBrand.UNKNOWN -> TvProtocol.NONE
    }
}

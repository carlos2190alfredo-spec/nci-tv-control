package com.nciautomation.tvcontrol.discovery

import com.nciautomation.tvcontrol.core.TvBrand

object SsdpParser {
    data class Response(val st: String?, val usn: String?, val location: String?, val server: String?)

    val SEARCH_TARGETS = listOf(
        "urn:lge-com:service:webos-second-screen:1",
        "urn:schemas-upnp-org:device:MediaRenderer:1",
        "urn:dial-multiscreen-org:service:dial:1",
        "roku:ecp",
        "urn:samsung.com:device:RemoteControlReceiver:1",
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
    fun detect(manufacturer: String?, server: String?, st: String?, usn: String?): TvBrand {
        val all = listOfNotNull(manufacturer, server, st, usn).joinToString(" ").lowercase()
        return when {
            "lge-com" in all || "webos" in all || Regex("\\blg\\b|lg electronics").containsMatchIn(all) -> TvBrand.LG
            "samsung" in all -> TvBrand.SAMSUNG
            "sony" in all || "bravia" in all -> TvBrand.SONY
            "roku" in all -> TvBrand.ROKU
            "android" in all || "google" in all -> TvBrand.ANDROID_TV
            else -> TvBrand.UNKNOWN
        }
    }
}

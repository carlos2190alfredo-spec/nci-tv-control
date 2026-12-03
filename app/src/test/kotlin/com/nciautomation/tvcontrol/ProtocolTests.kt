package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.core.LanGuard
import com.nciautomation.tvcontrol.core.TvBrand
import com.nciautomation.tvcontrol.discovery.BrandDetector
import com.nciautomation.tvcontrol.discovery.SsdpParser
import com.nciautomation.tvcontrol.discovery.UpnpDescription
import com.nciautomation.tvcontrol.integration.lg.LgIcons
import com.nciautomation.tvcontrol.integration.lg.SsapCodec
import com.nciautomation.tvcontrol.integration.lg.WakeOnLan
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProtocolTests {
    @Test fun lanGuard_acceptsPrivate_rejectsPublicAndHostnames() {
        assertTrue(LanGuard.isLocal("192.168.1.20"))
        assertTrue(LanGuard.isLocal("10.0.0.5"))
        assertTrue(LanGuard.isLocal("172.16.4.9"))
        assertTrue(LanGuard.isLocal("169.254.3.3"))
        assertFalse(LanGuard.isLocal("8.8.8.8"))
        assertFalse(LanGuard.isLocal("172.32.0.1"))
        assertFalse(LanGuard.isLocal("evil.example.com"))
        assertFalse(LanGuard.isLocal(""))
    }

    @Test fun ssdp_parsesResponse() {
        val raw = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nST: urn:lge-com:service:webos-second-screen:1\r\n" +
            "USN: uuid:abc-123::urn:lge-com:service:webos-second-screen:1\r\nLOCATION: http://192.168.1.20:1234/desc.xml\r\nSERVER: WebOS/4.0 UPnP/1.0\r\n\r\n"
        val r = SsdpParser.parse(raw)!!
        assertEquals("http://192.168.1.20:1234/desc.xml", r.location)
        assertEquals("uuid:abc-123", SsdpParser.udn(r.usn))
        assertNull(SsdpParser.parse("garbage"))
    }

    @Test fun upnpDescription_parses() {
        val xml = "<root><device><friendlyName>[LG] webOS TV</friendlyName><manufacturer>LG Electronics</manufacturer>" +
            "<modelName>LG TV</modelName><modelNumber>OLED55C1</modelNumber><UDN>uuid:abc-123</UDN></device></root>"
        val i = UpnpDescription.parse(xml)
        assertEquals("[LG] webOS TV", i.friendlyName)
        assertEquals("OLED55C1", i.modelNumber)
        assertEquals(TvBrand.LG, BrandDetector.detect(i.manufacturer, null, null, null))
    }

    @Test fun brandDetector_variousBrands() {
        assertEquals(TvBrand.SAMSUNG, BrandDetector.detect("Samsung Electronics", null, null, null))
        assertEquals(TvBrand.ROKU, BrandDetector.detect(null, "Roku/9.0", null, null))
        assertEquals(TvBrand.UNKNOWN, BrandDetector.detect("Acme Printers", null, null, null))
        assertEquals(TvBrand.LG, BrandDetector.detect(null, "WebOS/4.0 UPnP/1.0", null, null))
    }

    @Test fun ssapCodec_roundTrip() {
        val reg = JSONObject(SsapCodec.registerMessage("KEY1"))
        assertEquals("register", reg.getString("type"))
        assertEquals("KEY1", reg.getJSONObject("payload").getString("client-key"))
        assertFalse(JSONObject(SsapCodec.registerMessage(null)).getJSONObject("payload").has("client-key"))
        assertTrue(SsapCodec.parse("""{"type":"registered","id":"register_0","payload":{"client-key":"K"}}""") is SsapCodec.Incoming.Registered)
        assertTrue(SsapCodec.parse("""{"type":"response","id":"register_0","payload":{"pairingType":"PROMPT","returnValue":true}}""") is SsapCodec.Incoming.PairingPrompt)
        assertTrue(SsapCodec.parse("""{"type":"error","id":"x","error":"401 insufficient permissions"}""") is SsapCodec.Incoming.Error)
        assertTrue(SsapCodec.parse("no es json") is SsapCodec.Incoming.Unknown)
    }

    @Test fun pointerMessages() {
        assertEquals("type:button\nname:UP\n\n", SsapCodec.pointerButton("UP"))
        assertEquals("type:move\ndx:3\ndy:-2\ndown:0\n\n", SsapCodec.pointerMove(3, -2))
    }

    @Test fun wakeOnLan_magicPacket() {
        val p = WakeOnLan.magicPacket("AA:BB:CC:DD:EE:FF")
        assertEquals(102, p.size)
        assertEquals(0xFF.toByte(), p[0])
        assertEquals(0xAA.toByte(), p[6]); assertEquals(0xFF.toByte(), p[101])
        assertNull(WakeOnLan.parseMac("no-mac"))
    }

    @Test fun lgIcons_onlyAcceptsTvHost() {
        assertEquals("http://192.168.1.20:3000/resources/a.png", LgIcons.resolve("192.168.1.20", "/resources/a.png"))
        assertEquals("http://192.168.1.20:3000/x.png", LgIcons.resolve("192.168.1.20", "http://192.168.1.20:3000/x.png"))
        assertNull(LgIcons.resolve("192.168.1.20", "http://evil.example.com/x.png"))
        assertNull(LgIcons.resolve("192.168.1.20", "http://192.168.1.99/x.png"))
        assertNull(LgIcons.resolve("192.168.1.20", "//evil.com/x.png"))
        assertNull(LgIcons.resolve("192.168.1.20", "file:///usr/palm/a.png"))
        assertNull(LgIcons.resolve("192.168.1.20", ""))
        assertNull(LgIcons.resolve("192.168.1.20", null))
        // Nombres locales que anuncia webOS: se reescriben SIEMPRE a la IP de la TV.
        assertEquals("http://192.168.1.20:3000/resources/n.png", LgIcons.resolve("192.168.1.20", "http://lgsmarttv.lan:3000/resources/n.png"))
        assertEquals("http://192.168.1.20:3000/r/y.png?v=2", LgIcons.resolve("192.168.1.20", "http://127.0.0.1:3000/r/y.png?v=2"))
    }
}

package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.core.TvBrand
import com.nciautomation.tvcontrol.core.TvProtocol
import com.nciautomation.tvcontrol.discovery.PortProbe
import com.nciautomation.tvcontrol.discovery.SubnetSweep
import org.junit.Assert.*
import org.junit.Test

class SubnetSweepTest {
    @Test fun hosts_isOwnPrivateSlash24_withoutSelf() {
        val h = SubnetSweep.hosts("192.168.1.37")
        assertEquals(253, h.size)
        assertFalse("192.168.1.37" in h); assertFalse("192.168.1.0" in h); assertFalse("192.168.1.255" in h)
        assertTrue(h.all { it.startsWith("192.168.1.") })
    }

    @Test fun hosts_neverSweepsPublicRanges() {
        assertTrue(SubnetSweep.hosts("8.8.8.8").isEmpty())
        assertTrue(SubnetSweep.hosts("203.0.113.5").isEmpty())
        assertTrue(SubnetSweep.hosts("not-an-ip").isEmpty())
    }

    private val noHttp: (Int, String) -> String? = { _, _ -> null }

    @Test fun strict_singleOpenPortIsNotEnough() {
        assertNull(PortProbe.strictChoice(setOf(3000), noHttp))      // servidor de desarrollo
        assertNull(PortProbe.strictChoice(setOf(8080), noHttp))      // router / NAS
        assertNull(PortProbe.strictChoice(setOf(8060), noHttp))      // sin confirmar identidad
        assertNull(PortProbe.strictChoice(setOf(6466), noHttp))
    }

    @Test fun strict_recognisesEachFamily() {
        assertEquals(TvBrand.LG to TvProtocol.LG_SSAP, PortProbe.strictChoice(setOf(3000, 3001), noHttp))
        assertEquals(TvBrand.ROKU to TvProtocol.ROKU_ECP, PortProbe.strictChoice(setOf(8060)) { _, _ -> "<device-info></device-info>" })
        assertEquals(TvBrand.SAMSUNG to TvProtocol.SAMSUNG_WS, PortProbe.strictChoice(setOf(8001)) { _, _ -> """{"device":{"type":"Samsung SmartTV"}}""" })
        assertEquals(TvBrand.ANDROID_TV to TvProtocol.ANDROID_TV_REMOTE, PortProbe.strictChoice(setOf(6466, 6467, 8009), noHttp))
        assertEquals(TvBrand.FIRE_TV to TvProtocol.FIRE_TV_REST, PortProbe.strictChoice(setOf(8080, 8009), noHttp))
        assertEquals(TvBrand.CHROMECAST to TvProtocol.CAST_V2, PortProbe.strictChoice(setOf(8009), noHttp))
    }
}

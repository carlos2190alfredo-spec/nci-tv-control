package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.core.*
import com.nciautomation.tvcontrol.discovery.BrandDetector
import com.nciautomation.tvcontrol.discovery.DeviceMerger
import com.nciautomation.tvcontrol.ui.SessionEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class UniversalEngineTests {

    // ---------- descubrimiento ----------

    @Test fun merger_keepsBestProtocol_andFriendlyMdnsName() {
        val ssdp = DiscoveredTv("uuid:1", "192.168.1.30", "BRAVIA 4K", "Sony", "XR-55", TvBrand.SONY, protocol = TvProtocol.CAST_V2, source = "SSDP")
        val atv = DiscoveredTv("atv:Sala", "192.168.1.30", "TV Sala", null, null, TvBrand.ANDROID_TV, protocol = TvProtocol.ANDROID_TV_REMOTE, source = "mDNS")
        val merged = DeviceMerger.merge(listOf(ssdp), atv)
        assertEquals(1, merged.size)
        val m = merged.single()
        assertEquals(TvProtocol.ANDROID_TV_REMOTE, m.protocol)
        assertEquals("TV Sala", m.friendlyName)
        assertEquals("XR-55", m.modelName)
        assertTrue(m.supported)
        // Una tercera vía no degrada el resultado ni duplica fuentes
        val again = DeviceMerger.merge(merged, ssdp).single()
        assertEquals(TvProtocol.ANDROID_TV_REMOTE, again.protocol)
        assertEquals(2, again.source.split(" + ").size)
    }

    @Test fun merger_chromecastBrandYieldsToSpecificBrand() {
        val cast = DiscoveredTv("cast:x", "10.0.0.9", "Fire", null, null, TvBrand.CHROMECAST, protocol = TvProtocol.CAST_V2, source = "mDNS")
        val fire = DiscoveredTv("ftv:x", "10.0.0.9", "Fire TV", "Amazon", null, TvBrand.FIRE_TV, protocol = TvProtocol.FIRE_TV_REST, source = "mDNS")
        val m = DeviceMerger.merge(listOf(cast), fire).single()
        assertEquals(TvBrand.FIRE_TV, m.brand)
        assertEquals(TvProtocol.FIRE_TV_REST, m.protocol)
    }

    @Test fun brandDetector_mapsAllPlatforms() {
        assertEquals(TvBrand.FIRE_TV, BrandDetector.detect("Amazon", null, "urn:dial-multiscreen-org:service:dial:1", null, "AFTMM"))
        assertEquals(TvBrand.ROKU, BrandDetector.detect(null, "Roku/9.10 UPnP/1.0", "roku:ecp", null))
        assertEquals(TvBrand.SAMSUNG, BrandDetector.detect("Samsung Electronics", null, null, null))
        assertEquals(TvBrand.LG, BrandDetector.detect("LG Electronics", null, null, null))
        assertEquals(TvProtocol.ANDROID_TV_REMOTE, BrandDetector.protocolFor(TvBrand.SONY))
        assertEquals(TvProtocol.FIRE_TV_REST, BrandDetector.protocolFor(TvBrand.FIRE_TV))
        assertFalse(TvProtocol.APPLE_COMPANION.implemented)
    }

    // ---------- catálogo ----------

    @Test fun knownApps_matchAcrossPlatforms() {
        assertEquals("netflix", KnownApps.match(TvApp("netflix", "Netflix"))?.key)               // LG
        assertEquals("youtube", KnownApps.match(TvApp("837", "YouTube"))?.key)                    // Roku
        assertEquals("prime", KnownApps.match(TvApp("3201910019365", "Prime Video"))?.key)        // Samsung
        assertEquals("disney", KnownApps.match(TvApp("com.disney.disneyplus", "Disney+"))?.key)   // Android
        assertEquals("max", KnownApps.match(TvApp("x", "HBO Max"))?.key)
        assertNull(KnownApps.match(TvApp("com.example.unknown", "Mi App Rara")))
        assertTrue(KnownApps.asTvApps(cast = true).all { it.id.length == 8 })
    }

    // ---------- motor de sesión ----------

    private class FakeAdapter(var alive: Boolean = true, var connectOk: Boolean = true) : TvAdapter {
        val s = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
        override val state: StateFlow<ConnectionState> = s
        override val capabilities: StateFlow<Map<String, Capability>> = MutableStateFlow(emptyMap())
        override val features = setOf(Feature.DPAD)
        var pings = 0
        override suspend fun connect(): Result<Unit> =
            if (connectOk) { s.value = ConnectionState.Connected; Result.success(Unit) }
            else { s.value = ConnectionState.Failed("off"); Result.failure(IOException("off")) }
        override fun close() { s.value = ConnectionState.Disconnected }
        override suspend fun ping(): Result<Unit> { pings++; return if (alive) Result.success(Unit) else Result.failure(IOException("x")) }
        override suspend fun key(key: RemoteKey) = Result.success(Unit)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun engine_detectsSilentDeath_andReconnectsAutomatically() = runTest {
        val created = mutableListOf<FakeAdapter>()
        var tvOn = true
        val engine = SessionEngine(
            scope = backgroundScope,
            factory = { FakeAdapter(alive = tvOn, connectOk = tvOn).also { created += it } },
            onAdapter = {}, onConnected = { _, _ -> }, rediscover = { false },
        )
        engine.start(); runCurrent()
        assertEquals(ConnectionState.Connected, engine.state.value)

        // La TV muere sin cerrar el socket: solo el latido puede notarlo (pestaña Control, no Apps).
        tvOn = false; created.last().alive = false
        advanceTimeBy(SessionEngine.HEARTBEAT_MS * 2 + 100); runCurrent()
        assertTrue("debe pasar a Reconnecting", engine.state.value is ConnectionState.Reconnecting)

        // La TV vuelve: el motor reconecta solo con una instancia nueva.
        tvOn = true
        advanceTimeBy(SessionEngine.BACKOFF_MAX_MS * 2); runCurrent()
        assertEquals(ConnectionState.Connected, engine.state.value)
        assertTrue(created.size >= 2)
        engine.close()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun engine_firstConnectFailure_isShownAsFailed_notReconnecting() = runTest {
        val engine = SessionEngine(backgroundScope, { FakeAdapter(connectOk = false) }, {}, { _, _ -> }, { false })
        engine.start(); runCurrent()
        assertTrue(engine.state.value is ConnectionState.Failed)
        engine.close()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun engine_failedCommand_triggersImmediateCheck() = runTest {
        val created = mutableListOf<FakeAdapter>()
        var on = true
        val engine = SessionEngine(backgroundScope, { FakeAdapter(on, on).also { created += it } }, {}, { _, _ -> }, { false })
        engine.start(); runCurrent()
        on = false; created.last().alive = false
        engine.commandFailed(IOException("send failed")); runCurrent()
        assertTrue(engine.state.value is ConnectionState.Reconnecting) // sin esperar al latido
        engine.close()
    }
}

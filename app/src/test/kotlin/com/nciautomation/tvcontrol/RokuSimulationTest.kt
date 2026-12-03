package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.core.CapabilityState
import com.nciautomation.tvcontrol.core.ConnectionState
import com.nciautomation.tvcontrol.core.Feature
import com.nciautomation.tvcontrol.core.MediaAction
import com.nciautomation.tvcontrol.core.RemoteKey
import com.nciautomation.tvcontrol.integration.roku.RokuEcpClient
import com.nciautomation.tvcontrol.integration.roku.RokuRestrictedException
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * SIMULACIÓN de un Roku (no es hardware real). Respuestas modeladas sobre la documentación
 * oficial de ECP y los fixtures de python-rokuecp (ver docs/protocols/roku.md).
 */
class RokuSimulationTest {
    private lateinit var roku: MockWebServer
    private val posts = CopyOnWriteArrayList<String>()
    @Volatile private var isTv = true
    @Volatile private var blockKeys = false

    private val deviceInfo get() = """<?xml version="1.0" encoding="UTF-8" ?>
        <device-info>
          <vendor-name>Roku</vendor-name>
          <model-number>7000X</model-number>
          <model-name>TCL &amp; Roku TV</model-name>
          <wifi-mac>b0:a7:37:96:4d:fb</wifi-mac>
          <ethernet-mac>b0:a7:37:96:4d:fa</ethernet-mac>
          <network-type>wifi</network-type>
          <user-device-name>Sala</user-device-name>
          <friendly-device-name>TV Sala</friendly-device-name>
          <software-version>14.1.4</software-version>
          <software-build>4101</software-build>
          <power-mode>PowerOn</power-mode>
          <is-tv>$isTv</is-tv>
        </device-info>"""

    private val apps = """<?xml version="1.0" encoding="UTF-8" ?>
        <apps>
          <app id="tvinput.hdmi2" type="tvin" version="1.0.0">Consola</app>
          <app id="tvinput.dtv" type="tvin" version="1.0.0">Antena</app>
          <app id="12" type="appl" version="5.2.0">Netflix</app>
          <app id="837" type="appl" version="2.0">YouTube</app>
          <app id="12" type="appl" version="5.2.0">Duplicada</app>
          <app id="2213" type="appl" version="1.0">Roku &amp; Amigos</app>
        </apps>"""

    @Before fun setUp() {
        roku = MockWebServer()
        roku.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                if (request.method == "POST") posts += path
                return when {
                    path == "/query/device-info" -> ok(deviceInfo)
                    path == "/query/apps" -> ok(apps)
                    path == "/query/active-app" -> ok("""<active-app><app id="12" type="appl" version="5.2.0">Netflix</app></active-app>""")
                    path.startsWith("/keypress/") && blockKeys -> MockResponse.Builder().code(403).body("Forbidden").build()
                    path.startsWith("/keypress/") || path.startsWith("/launch/") -> ok("")
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        roku.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After fun tearDown() { runCatching { roku.close() } }

    private fun ok(body: String) = MockResponse.Builder().code(200).body(body).build()
    private fun client() = RokuEcpClient("127.0.0.1", roku.port, OkHttpClient())

    @Test fun connect_parsesDeviceInfo_andTvFeatures() = runBlocking {
        val c = client()
        assertTrue(c.connect().isSuccess)
        assertEquals(ConnectionState.Connected, c.state.value)
        assertTrue(Feature.CHANNELS in c.features && Feature.INPUTS in c.features && Feature.VOLUME_STEP in c.features)
        val info = c.info().getOrThrow()
        assertEquals("TCL & Roku TV", info.modelName)
        assertEquals("TV Sala", info.productName)
        assertEquals("b0:a7:37:96:4d:fb", info.mac) // red wifi → MAC wifi
        assertEquals("14.1.4 build 4101", info.firmware)
        assertEquals(CapabilityState.VERIFIED_DIRECT, c.capabilities.value["system.info"]!!.state)
    }

    @Test fun streamingStick_hidesTvOnlyFeatures() = runBlocking {
        isTv = false
        val c = client(); c.connect()
        assertFalse(Feature.CHANNELS in c.features)
        assertFalse(Feature.VOLUME_STEP in c.features)
        assertEquals(CapabilityState.UNAVAILABLE, c.capabilities.value["tv.channels"]!!.state)
    }

    @Test fun keys_textAndDelete_useOfficialNames() = runBlocking {
        val c = client(); c.connect()
        assertTrue(c.key(RemoteKey.UP).isSuccess)
        assertTrue(c.key(RemoteKey.OK).isSuccess)
        assertTrue(c.key(RemoteKey.D7).isSuccess)
        assertTrue(c.volumeUp().isSuccess)
        assertTrue(c.media(MediaAction.FAST_FORWARD).isSuccess)
        assertTrue(c.sendText("a b€").isSuccess)
        assertTrue(c.deleteChars(2).isSuccess)
        assertTrue(c.key(RemoteKey.RED).isFailure) // Roku no tiene teclas de color
        assertEquals(
            listOf(
                "/keypress/Up", "/keypress/Select", "/keypress/Lit_7", "/keypress/VolumeUp", "/keypress/Fwd",
                "/keypress/Lit_a", "/keypress/Lit_%20", "/keypress/Lit_b", "/keypress/Lit_%E2%82%AC",
                "/keypress/Backspace", "/keypress/Backspace",
            ),
            posts,
        )
        assertEquals(CapabilityState.VERIFIED_DIRECT, c.capabilities.value["nav.keys"]!!.state)
    }

    @Test fun apps_installedOnly_iconFromDevice_inputsSeparated() = runBlocking {
        val c = client(); c.connect()
        val list = c.listApps().getOrThrow()
        assertEquals(listOf("12", "837", "2213"), list.map { it.id })
        assertEquals("Roku & Amigos", list[2].title)
        assertEquals("http://127.0.0.1:${roku.port}/query/icon/12", list[0].iconUrl)
        list.forEach { assertTrue(it.iconUrl!!.startsWith("http://127.0.0.1:${roku.port}/")) }
        val inputs = c.listInputs().getOrThrow()
        assertEquals(listOf("tvinput.hdmi2", "tvinput.dtv"), inputs.map { it.id })
        assertTrue(c.setInput("tvinput.hdmi2").isSuccess)
        assertTrue(c.launchApp("12").isSuccess)
        assertEquals(listOf("/keypress/InputHDMI2", "/launch/12"), posts)
        assertEquals("12", c.foregroundApp().getOrThrow())
    }

    @Test fun keys403_restrictedWithClearMessage() = runBlocking {
        blockKeys = true
        val c = client(); c.connect()
        val r = c.key(RemoteKey.HOME)
        assertTrue(r.exceptionOrNull() is RokuRestrictedException)
        assertTrue(r.exceptionOrNull()!!.message!!.contains("Control por aplicaciones móviles"))
        assertEquals(CapabilityState.RESTRICTED, c.capabilities.value["nav.keys"]!!.state)
        assertEquals(1, posts.size) // nunca se reintenta
    }

    @Test fun ping_failsFast_afterDeviceGone() = runBlocking {
        val c = client(); c.connect()
        assertTrue(c.ping().isSuccess)
        roku.close()
        val t0 = System.currentTimeMillis()
        assertTrue(c.ping().isFailure)
        assertTrue("ping debe fallar en ≤ 2 s", System.currentTimeMillis() - t0 < 2_500)
    }

    @Test fun nonLocalAddress_isRefused() = runBlocking {
        val c = RokuEcpClient("8.8.8.8", 8060, OkHttpClient())
        assertTrue(c.connect().isFailure)
        assertTrue(c.state.value is ConnectionState.Failed)
    }
}

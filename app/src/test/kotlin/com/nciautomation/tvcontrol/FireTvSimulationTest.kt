package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.core.CapabilityState
import com.nciautomation.tvcontrol.core.ConnectionState
import com.nciautomation.tvcontrol.core.Feature
import com.nciautomation.tvcontrol.core.InMemorySecrets
import com.nciautomation.tvcontrol.core.MediaAction
import com.nciautomation.tvcontrol.core.RemoteKey
import com.nciautomation.tvcontrol.integration.firetv.FireTvClient
import com.nciautomation.tvcontrol.integration.firetv.FireTvIcons
import com.nciautomation.tvcontrol.integration.firetv.FireTvUnauthorizedException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * SIMULACIÓN de un Fire TV (no es hardware real). Modelo de la API «Turnstile» según la
 * ingeniería inversa publicada (docs/protocols/firetv.md); en la prueba corre sobre http.
 */
class FireTvSimulationTest {
    private lateinit var ftv: MockWebServer
    private val calls = CopyOnWriteArrayList<String>()
    private val bodies = CopyOnWriteArrayList<String>()
    @Volatile private var revoked = false
    @Volatile private var keyboardState = "hidden"
    @Volatile private var badApiKey = false

    @Before fun setUp() {
        ftv = MockWebServer()
        ftv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                val q = request.url.query?.let { "?$it" } ?: ""
                calls += "${request.method} $path$q"
                bodies += request.body?.utf8().orEmpty()
                if (path == "/apps/FireTVRemote") return MockResponse.Builder().code(201).build()
                if (request.headers["x-api-key"] != "0987654321") badApiKey = true
                if (path == "/v1/FireTV/pin/display") return json("""{"description":"OK"}""")
                if (path == "/v1/FireTV/pin/verify") {
                    val pin = JSONObject(request.body!!.utf8()).getString("pin")
                    return json(if (pin == "1234") """{"description":"TOK-abc"}""" else """{"description":""}""")
                }
                if (revoked || request.headers["x-client-token"] != "TOK-abc") return MockResponse.Builder().code(403).build()
                return when {
                    path == "/v1/FireTV/status" -> json("""{"osVersion":"0030468475268","platformType":"android","turnstileVersion":"0.1.52452"}""")
                    path == "/v1/FireTV2" -> json("""{"isVolumeControlsSupported":true,"isPropertiesApiSupported":true}""")
                    path == "/v1/FireTV/properties" -> json("""{"osVersion":"0030468475268","deviceType":"AFTSSS"}""")
                    path == "/v1/FireTV/appsV2" -> json(
                        """[{"appId":"com.netflix.ninja","name":"Netflix","isInstalled":true,"isShortcutApp":false,"tvIconArt":"https://m.media-amazon.com/images/I/416aTengF1L.png"},
                           {"appId":"com.local","name":"Local","tvIconArt":"http://127.0.0.1:${ftv.port}/icon.png"},
                           {"appId":"com.evil","name":"Evil","tvIconArt":"https://evil.example.com/x.png"},
                           {"appId":"com.plain","name":"Plano","tvIconArt":"http://m.media-amazon.com/x.png"},
                           {"appId":"com.gone","name":"Desinstalada","isInstalled":false},
                           {"appId":"shortcut.x","name":"Atajo","isShortcutApp":true,"appShortcutLaunchIntent":"amazon.intent.x"}]""",
                    )
                    path == "/v1/FireTV/keyboard" && request.method == "GET" -> json("""{"state":"$keyboardState"}""")
                    else -> json("""{"description":"OK"}""")
                }
            }
        }
        ftv.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After fun tearDown() { runCatching { ftv.close() } }

    private fun json(b: String) = MockResponse.Builder().code(200).body(b).build()

    private fun client(secrets: InMemorySecrets = InMemorySecrets().apply { set(FireTvClient.KEY_TOKEN, "TOK-abc") }) = FireTvClient(
        "127.0.0.1", ftv.port, secrets, OkHttpClient(), "NCI TV Control", {},
        tls = false, dialPort = ftv.port, pinTimeoutMs = 5_000,
    )

    @Test fun pairing_pinRequired_wrongPin_thenToken() = runBlocking {
        val secrets = InMemorySecrets()
        val c = client(secrets)
        val conn = async { c.connect() }
        withTimeout(3_000) { while (c.state.value !is ConnectionState.PinRequired) delay(20) }
        assertEquals(ConnectionState.PinRequired(4), c.state.value)
        assertTrue(c.submitPin("12a4").isFailure) // formato inválido: no se envía
        val wrong = c.submitPin("0000")
        assertTrue(wrong.exceptionOrNull()!!.message!!.contains("PIN incorrecto"))
        assertTrue(c.submitPin("1234").isSuccess)
        assertTrue(conn.await().isSuccess)
        assertEquals(ConnectionState.Connected, c.state.value)
        assertEquals("TOK-abc", secrets[FireTvClient.KEY_TOKEN])
        assertEquals("POST /apps/FireTVRemote", calls[0]) // DIAL primero
        assertEquals(2, calls.count { it == "POST /v1/FireTV/pin/display" }) // PIN nuevo tras el erróneo
        assertTrue(bodies[calls.indexOf("POST /v1/FireTV/pin/display")].contains("NCI TV Control"))
        assertFalse(badApiKey)
        assertEquals(CapabilityState.VERIFIED_DIRECT, c.capabilities.value["pairing.pin"]!!.state)
    }

    @Test fun storedToken_connectsWithoutPin_andDeclaresVolume() = runBlocking {
        val c = client()
        assertTrue(c.connect().isSuccess)
        assertFalse(calls.any { it.contains("pin/") })
        assertTrue(Feature.VOLUME_STEP in c.features)
    }

    @Test fun keys_media_volume_actions() = runBlocking {
        val c = client(); c.connect()
        calls.clear()
        assertTrue(c.key(RemoteKey.UP).isSuccess)
        assertTrue(c.key(RemoteKey.OK).isSuccess)
        assertTrue(c.key(RemoteKey.HOME).isSuccess)
        assertTrue(c.key(RemoteKey.SETTINGS).isSuccess)
        assertTrue(c.volumeUp().isSuccess)
        assertTrue(c.media(MediaAction.PLAY_PAUSE).isSuccess)
        assertTrue(c.media(MediaAction.REWIND).isSuccess)
        assertTrue(c.key(RemoteKey.RED).isFailure)
        assertEquals(
            listOf(
                "POST /v1/FireTV?action=dpad_up", "POST /v1/FireTV?action=select", "POST /v1/FireTV?action=home",
                "POST /v1/FireTV/app/settings", "POST /v1/FireTV?action=volume_up", "POST /v1/media?action=play",
                "POST /v1/media?action=scan",
            ),
            calls,
        )
        val scan = JSONObject(bodies.last())
        assertEquals("back", scan.getString("direction"))
        assertEquals("10", scan.getString("durationInSeconds"))
        assertEquals(CapabilityState.VERIFIED_DIRECT, c.capabilities.value["nav.keys"]!!.state)
    }

    @Test fun apps_iconHostValidation_launch_andShortcut() = runBlocking {
        val c = client(); c.connect()
        val apps = c.listApps().getOrThrow()
        assertEquals(listOf("com.netflix.ninja", "com.local", "com.evil", "com.plain", "shortcut.x"), apps.map { it.id })
        assertEquals("https://m.media-amazon.com/images/I/416aTengF1L._SX210_.png", apps[0].iconUrl)
        assertEquals("http://127.0.0.1:${ftv.port}/icon.png", apps[1].iconUrl)
        assertNull(apps[2].iconUrl) // host ajeno
        assertNull(apps[3].iconUrl) // CDN sin https
        assertNull(FireTvIcons.resolve("127.0.0.1", "https://user@m.media-amazon.com/x.png"))
        assertNull(FireTvIcons.resolve("127.0.0.1", "https://m.media-amazon.com.evil.com/x.png"))
        calls.clear()
        assertTrue(c.launchApp("com.netflix.ninja").isSuccess)
        assertTrue(c.launchApp("shortcut.x").isSuccess)
        assertTrue(c.launchApp("../../v1/FireTV/clearTokens").isFailure)
        assertEquals(listOf("POST /v1/FireTV/app/com.netflix.ninja", "POST /v1/FireTV/shortcut/amazon.intent.x"), calls)
    }

    @Test fun text_legacyPerChar_andV2WholeField() = runBlocking {
        val c = client(); c.connect()
        calls.clear(); bodies.clear()
        assertTrue(c.sendText("ab").isSuccess)
        assertTrue(c.deleteChars(1).isSuccess)
        assertEquals(listOf("GET /v1/FireTV/keyboard", "POST /v1/FireTV/text", "POST /v1/FireTV/text", "POST /v1/FireTV?action=backspace"), calls)
        assertTrue(c.sendEnter().isSuccess)
        keyboardState = "visible"
        calls.clear(); bodies.clear()
        c.sendText("ho"); c.sendText("la"); c.deleteChars(1)
        assertEquals(listOf("GET /v1/FireTV/keyboard", "POST /v1/FireTV/keyboard", "POST /v1/FireTV/keyboard", "POST /v1/FireTV/keyboard"), calls)
        assertEquals(listOf("ho", "hola", "hol"), bodies.drop(1).map { JSONObject(it).getString("text") })
    }

    @Test fun revokedToken_403_clearsTokenAndRestricts() = runBlocking {
        val secrets = InMemorySecrets().apply { set(FireTvClient.KEY_TOKEN, "TOK-abc") }
        val c = client(secrets); c.connect()
        revoked = true
        val r = c.key(RemoteKey.DOWN)
        assertTrue(r.exceptionOrNull() is FireTvUnauthorizedException)
        assertNull(secrets[FireTvClient.KEY_TOKEN])
        assertEquals(CapabilityState.RESTRICTED, c.capabilities.value["nav.keys"]!!.state)
        assertTrue(c.state.value is ConnectionState.Failed)
        assertEquals(1, calls.count { it == "POST /v1/FireTV?action=dpad_down" }) // sin reintento
    }

    @Test fun ping_and_info_thenFailsAfterShutdown() = runBlocking {
        val c = client(); c.connect()
        assertTrue(c.ping().isSuccess)
        val info = c.info().getOrThrow()
        assertEquals("AFTSSS", info.modelName)
        assertEquals("0030468475268", info.firmware)
        ftv.close()
        val t0 = System.currentTimeMillis()
        assertTrue(c.ping().isFailure)
        assertTrue(System.currentTimeMillis() - t0 < 2_500)
    }

    @Test fun nonLocalAddress_isRefused() = runBlocking {
        val c = FireTvClient("8.8.8.8", secrets = InMemorySecrets())
        assertTrue(c.connect().isFailure)
    }
}

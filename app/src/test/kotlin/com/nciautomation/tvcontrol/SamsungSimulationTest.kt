package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.core.CapabilityState
import com.nciautomation.tvcontrol.core.ConnectionState
import com.nciautomation.tvcontrol.core.Feature
import com.nciautomation.tvcontrol.core.InMemorySecrets
import com.nciautomation.tvcontrol.core.MediaAction
import com.nciautomation.tvcontrol.core.RemoteKey
import com.nciautomation.tvcontrol.core.TvApp
import com.nciautomation.tvcontrol.integration.samsung.SamsungTizenClient
import com.nciautomation.tvcontrol.integration.samsung.SamsungUnauthorizedException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * SIMULACIÓN de un Samsung Tizen (no es hardware real): canal samsung.remote.control (ws, sin TLS
 * en la prueba), REST /api/v2 y UPnP RenderingControl en un mismo servidor simulado.
 */
class SamsungSimulationTest {
    private lateinit var tv: MockWebServer
    private val wsReceived = CopyOnWriteArrayList<JSONObject>()
    private val restCalls = CopyOnWriteArrayList<String>()
    private val wsUrls = CopyOnWriteArrayList<String>()
    @Volatile private var deny = false
    @Volatile private var silentApps = false
    @Volatile private var restLaunchOk = true
    private val iconBytes = ByteArray(300) { (it % 251).toByte() }

    private val ws = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
            val token = wsUrls.last().substringAfter("token=", "").substringBefore('&')
            Thread {
                when {
                    deny -> webSocket.send("""{"event":"ms.channel.unauthorized"}""")
                    token == "TOKEN-1" -> webSocket.send("""{"event":"ms.channel.connect","data":{"id":"x","clients":[]}}""")
                    else -> {
                        Thread.sleep(300) // el usuario pulsa «Permitir»
                        webSocket.send("""{"event":"ed.edenTV.update","data":{}}""")
                        webSocket.send("""{"event":"ms.channel.connect","data":{"id":"x","token":"TOKEN-1","clients":[]}}""")
                    }
                }
            }.start()
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val o = JSONObject(text)
            wsReceived += o
            val p = o.optJSONObject("params") ?: return
            if (o.optString("method") != "ms.channel.emit") return
            when (p.optString("event")) {
                "ed.installedApp.get" -> if (!silentApps) webSocket.send(
                    """{"event":"ed.installedApp.get","from":"host","data":{"data":[
                      {"appId":"111299001912","app_type":2,"icon":"/opt/share/webappservice/apps_icon/FirstScreen/111299001912/250x250.png","is_lock":0,"name":"YouTube"},
                      {"appId":"3201907018807","app_type":4,"icon":"/opt/share/webappservice/apps_icon/FirstScreen/3201907018807/250x250.png","is_lock":0,"name":"Netflix"},
                      {"appId":"evil","app_type":2,"icon":"http://evil.example.com/x.png","name":"Evil"},
                      {"appId":"111299001912","app_type":2,"name":"Duplicada"}]}}""",
                )
                "ed.apps.icon" -> {
                    val path = p.getJSONObject("data").getString("iconPath")
                    webSocket.send(
                        JSONObject().put("event", "ed.apps.icon").put(
                            "data", JSONObject().put("iconPath", path).put("imageBase64", "data:image/png;base64," + iconBytes.toByteString().base64()),
                        ).toString(),
                    )
                }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, reason) }
    }

    @Before fun setUp() {
        tv = MockWebServer()
        tv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                if (path.startsWith("/api/v2/channels/")) {
                    wsUrls += request.url.toString()
                    return MockResponse.Builder().webSocketUpgrade(ws).build()
                }
                restCalls += "${request.method} $path"
                return when {
                    path == "/api/v2/" -> json(
                        """{"device":{"name":"[TV] Sala &amp; Co","modelName":"QE55Q65AAUXXC","OS":"Tizen","TokenAuthSupport":"true",
                           "wifiMac":"8C:EA:48:63:07:28","PowerState":"on","firmwareVersion":"T-NKMDEUC-1234"},"version":"2.0.25"}""",
                    )
                    path == "/api/v2/applications/111299001912" && request.method == "GET" ->
                        json("""{"id":"111299001912","name":"YouTube","running":true,"version":"2.1","visible":true}""")
                    path.startsWith("/api/v2/applications/") && request.method == "POST" ->
                        if (restLaunchOk) json("true") else MockResponse.Builder().code(403).build()
                    path == "/upnp/control/RenderingControl1" -> {
                        val action = request.headers["SOAPACTION"].orEmpty()
                        when {
                            action.contains("#GetVolume") -> soap("<CurrentVolume>12</CurrentVolume>")
                            action.contains("#GetMute") -> soap("<CurrentMute>0</CurrentMute>")
                            else -> soap("")
                        }
                    }
                    else -> MockResponse.Builder().code(404).body("""{"code":404}""").build()
                }
            }
        }
        tv.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After fun tearDown() { runCatching { tv.close() } }

    private fun json(b: String) = MockResponse.Builder().code(200).body(b).build()
    private fun soap(inner: String) = MockResponse.Builder().code(200)
        .body("""<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:R xmlns:u="urn:schemas-upnp-org:service:RenderingControl:1">$inner</u:R></s:Body></s:Envelope>""")
        .build()

    private fun client(secrets: InMemorySecrets = InMemorySecrets()) = SamsungTizenClient(
        "127.0.0.1", tv.port, secrets, OkHttpClient(), "NCI TV Control", {},
        tls = false, restPort = tv.port, upnpPort = tv.port, upnpPath = "/upnp/control/RenderingControl1",
        pairingTimeoutMs = 4_000, replyTimeoutMs = 800,
    )

    private fun sent(type: String) = wsReceived.mapNotNull { it.optJSONObject("params") }.filter { it.optString("TypeOfRemote") == type }

    @Test fun firstConnection_showsPairing_thenSavesToken_andReuses() = runBlocking {
        val secrets = InMemorySecrets()
        val c = client(secrets)
        val states = CopyOnWriteArrayList<ConnectionState>()
        val job = launch { c.state.collect { states += it } }
        assertTrue(c.connect().isSuccess)
        job.cancel()
        assertTrue(ConnectionState.PairingRequired in states)
        assertEquals(ConnectionState.Connected, c.state.value)
        assertEquals("TOKEN-1", secrets[SamsungTizenClient.KEY_TOKEN])
        assertTrue(wsUrls[0].contains("name=TkNJIFRWIENvbnRyb2w")) // base64("NCI TV Control")
        assertFalse(wsUrls[0].contains("token="))
        c.close()
        val c2 = client(secrets)
        assertTrue(c2.connect().isSuccess)
        assertTrue(wsUrls[1].contains("token=TOKEN-1"))
        c2.close()
    }

    @Test fun unauthorized_failsWithClearMessage() = runBlocking {
        deny = true
        val c = client()
        val r = c.connect()
        assertTrue(r.exceptionOrNull() is SamsungUnauthorizedException)
        assertTrue((c.state.value as ConnectionState.Failed).reason.contains("Administrador de dispositivos externos"))
        assertEquals(CapabilityState.RESTRICTED, c.capabilities.value["nav.keys"]!!.state)
    }

    @Test fun keys_text_pointer_payloads() = runBlocking {
        val c = client(InMemorySecrets().apply { set(SamsungTizenClient.KEY_TOKEN, "TOKEN-1") }); c.connect()
        assertTrue(c.key(RemoteKey.UP).isSuccess)
        assertTrue(c.key(RemoteKey.BLUE).isSuccess)
        assertTrue(c.key(RemoteKey.D5).isSuccess)
        assertTrue(c.media(MediaAction.FAST_FORWARD).isSuccess)
        assertTrue(c.sendText("ho").isSuccess)
        assertTrue(c.sendText("la").isSuccess)
        assertTrue(c.deleteChars(1).isSuccess)
        assertTrue(c.sendEnter().isSuccess)
        assertTrue(c.pointerMove(10, -4).isSuccess)
        assertTrue(c.pointerClick().isSuccess)
        Thread.sleep(300)
        assertEquals(listOf("KEY_UP", "KEY_CYAN", "KEY_5", "KEY_FF"), sent("SendRemoteKey").map { it.getString("DataOfCmd") })
        sent("SendRemoteKey").forEach { assertEquals("Click", it.getString("Cmd")) }
        // SendInputString reemplaza el campo: se envía el texto completo acumulado.
        assertEquals(listOf("ho", "hola", "hol"), sent("SendInputString").map { String(it.getString("Cmd").decodeBase64()!!.toByteArray()) })
        assertEquals(1, sent("SendInputEnd").size)
        val mouse = sent("ProcessMouseDevice")
        assertEquals("Move", mouse[0].getString("Cmd"))
        assertEquals(10, mouse[0].getJSONObject("Position").getInt("x"))
        assertEquals("LeftClick", mouse[1].getString("Cmd"))
        c.close()
    }

    @Test fun apps_overWebSocket_withIconBytes_cachedAndCapped() = runBlocking {
        val c = client(InMemorySecrets().apply { set(SamsungTizenClient.KEY_TOKEN, "TOKEN-1") }); c.connect()
        val apps = c.listApps().getOrThrow()
        assertEquals(listOf("111299001912", "3201907018807", "evil"), apps.map { it.id })
        apps.forEach { assertNull(it.iconUrl) } // los iconos llegan por el canal, no por URL
        assertArrayEquals(iconBytes, c.appIcon(apps[0]))
        assertArrayEquals(iconBytes, c.appIcon(apps[0])) // caché: no se vuelve a pedir
        assertEquals(1, wsReceived.count { it.optJSONObject("params")?.optString("event") == "ed.apps.icon" })
        assertNull(c.appIcon(apps[2])) // ruta de icono ajena (URL externa) → no se pide
        assertNull(c.appIcon(TvApp("desconocida", "X")))
        assertEquals(CapabilityState.VERIFIED_DIRECT, c.capabilities.value["apps.icons"]!!.state)
        // Límite de 1 MB por icono.
        val big = ByteArray(SamsungTizenClient.MAX_ICON_BYTES + 1).toByteString().base64()
        assertNull(c.decodeIcon(big))
        assertNotNull(c.decodeIcon(iconBytes.toByteString().base64()))
        c.close()
    }

    @Test fun apps_fallbackToRestProbe_whenTvSilent() = runBlocking {
        silentApps = true
        val c = client(InMemorySecrets().apply { set(SamsungTizenClient.KEY_TOKEN, "TOKEN-1") }); c.connect()
        val apps = c.listApps().getOrThrow()
        assertEquals(listOf("111299001912"), apps.map { it.id })
        assertEquals("YouTube", apps[0].title)
        assertEquals(CapabilityState.ASSISTED_NAVIGATION, c.capabilities.value["apps.list"]!!.state)
        c.close()
    }

    @Test fun launch_restFirst_thenWsFallback_andForeground() = runBlocking {
        val c = client(InMemorySecrets().apply { set(SamsungTizenClient.KEY_TOKEN, "TOKEN-1") }); c.connect()
        c.listApps()
        assertTrue(c.launchApp("111299001912").isSuccess)
        assertTrue("POST /api/v2/applications/111299001912" in restCalls)
        assertEquals("111299001912", c.foregroundApp().getOrThrow())
        restLaunchOk = false
        assertTrue(c.launchApp("3201907018807").isSuccess)
        Thread.sleep(200)
        val launch = wsReceived.mapNotNull { it.optJSONObject("params") }.last { it.optString("event") == "ed.apps.launch" }
        assertEquals("NATIVE_LAUNCH", launch.getJSONObject("data").getString("action_type")) // app_type 4
        assertTrue(c.launchApp("../x").isFailure)
        c.close()
    }

    @Test fun upnpVolume_andInfo() = runBlocking {
        val c = client(InMemorySecrets().apply { set(SamsungTizenClient.KEY_TOKEN, "TOKEN-1") }); c.connect()
        assertTrue(Feature.VOLUME_READ in c.features)
        assertEquals(12 to false, c.getVolume().getOrThrow())
        assertTrue(c.setVolume(20).isSuccess)
        assertTrue(c.setMute(true).isSuccess)
        val info = c.info().getOrThrow()
        assertEquals("QE55Q65AAUXXC", info.modelName)
        assertEquals("[TV] Sala & Co", info.productName)
        assertEquals("8c:ea:48:63:07:28", info.mac)
        assertEquals("T-NKMDEUC-1234", info.firmware)
        c.close()
    }

    @Test fun ping_failsAfterShutdown() = runBlocking {
        val c = client(InMemorySecrets().apply { set(SamsungTizenClient.KEY_TOKEN, "TOKEN-1") }); c.connect()
        assertTrue(c.ping().isSuccess)
        tv.close()
        val t0 = System.currentTimeMillis()
        assertTrue(c.ping().isFailure)
        assertTrue(System.currentTimeMillis() - t0 < 2_500)
        c.close()
    }

    @Test fun nonLocalAddress_isRefused() = runBlocking {
        val c = SamsungTizenClient("8.8.8.8", secrets = InMemorySecrets())
        assertTrue(c.connect().isFailure)
    }
}

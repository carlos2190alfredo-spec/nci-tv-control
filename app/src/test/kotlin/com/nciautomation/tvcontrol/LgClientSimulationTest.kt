package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.core.ConnectionState
import com.nciautomation.tvcontrol.core.RemoteKey
import com.nciautomation.tvcontrol.integration.lg.InMemoryLgCredentials
import com.nciautomation.tvcontrol.integration.lg.LgEndpoint
import com.nciautomation.tvcontrol.integration.lg.LgWebOsClient
import com.nciautomation.tvcontrol.core.CapabilityState
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * SIMULACIÓN de un LG webOS (no es hardware real). Valida el flujo SSAP: registro, aviso de
 * vinculación, peticiones/respuestas, errores y socket de puntero.
 */
class LgClientSimulationTest {
    private lateinit var tv: MockWebServer
    private lateinit var pointerTv: MockWebServer
    private val received = CopyOnWriteArrayList<String>()
    private val pointerReceived = CopyOnWriteArrayList<String>()
    @Volatile private var sawKey: String? = null
    @Volatile private var rejectPairing = false

    @Before fun setUp() {
        pointerTv = MockWebServer().apply {
            enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) { pointerReceived += text }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, reason) }
            }).build())
            start()
        }
        tv = MockWebServer().apply {
            enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, reason) }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    received += text
                    val o = JSONObject(text)
                    when (o.getString("type")) {
                        "register" -> {
                            sawKey = o.getJSONObject("payload").optString("client-key").ifEmpty { null }
                            if (rejectPairing) {
                                webSocket.send("""{"type":"error","id":"register_0","error":"403 User denied access"}""")
                            } else {
                                webSocket.send("""{"type":"response","id":"register_0","payload":{"pairingType":"PROMPT","returnValue":true}}""")
                                webSocket.send("""{"type":"registered","id":"register_0","payload":{"client-key":"CLIENTKEY-XYZ"}}""")
                            }
                        }
                        "request" -> {
                            val id = o.getString("id")
                            when (o.getString("uri")) {
                                "ssap://audio/getVolume" ->
                                    webSocket.send("""{"type":"response","id":"$id","payload":{"returnValue":true,"volumeStatus":{"volume":17,"muteStatus":false}}}""")
                                "ssap://system/turnOff" ->
                                    webSocket.send("""{"type":"error","id":"$id","error":"401 insufficient permissions"}""")
                                "ssap://com.webos.applicationManager/listLaunchPoints" ->
                                    webSocket.send("""{"type":"response","id":"$id","payload":{"returnValue":true,"launchPoints":[
                                      {"id":"netflix","title":"Netflix","icon":"/resources/n.png"},
                                      {"id":"yt","title":"YouTube","largeIcon":"http://127.0.0.1:3000/resources/y.png","icon":"/resources/y-small.png"},
                                      {"id":"evil","title":"Evil","icon":"http://evil.example.com/e.png"},
                                      {"id":"hid","title":"Oculta","visible":false},
                                      {"id":"netflix","title":"Duplicada"}]}}""")
                                "ssap://com.webos.applicationManager/getForegroundAppInfo" ->
                                    webSocket.send("""{"type":"response","id":"$id","payload":{"returnValue":true,"appId":"netflix"}}""")
                                "ssap://tv/channelUp" ->
                                    webSocket.send("""{"type":"response","id":"$id","payload":{"returnValue":false,"errorText":"no tuner"}}""")
                                "ssap://com.webos.service.networkinput/getPointerInputSocket" ->
                                    webSocket.send("""{"type":"response","id":"$id","payload":{"returnValue":true,"socketPath":"ws://127.0.0.1:${pointerTv.port}/"}}""")
                                else ->
                                    webSocket.send("""{"type":"response","id":"$id","payload":{"returnValue":true}}""")
                            }
                        }
                    }
                }
            }).build())
            start()
        }
    }

    @After fun tearDown() { tv.close(); pointerTv.close() }

    private fun client(creds: InMemoryLgCredentials) = LgWebOsClient(
        ip = "127.0.0.1", credentials = creds,
        endpoints = listOf(LgEndpoint(secure = false, port = tv.port)),
        pairingTimeoutMs = 5_000, requestTimeoutMs = 2_000,
    )

    @Test fun pairing_storesClientKey_andConnects() = runBlocking {
        val creds = InMemoryLgCredentials()
        val c = client(creds)
        assertTrue(c.connect().isSuccess)
        assertEquals(ConnectionState.Connected, c.state.value)
        assertEquals("CLIENTKEY-XYZ", creds.clientKey)
        assertNull(sawKey) // primer registro: sin client-key previa
        c.close()
    }

    @Test fun reconnect_sendsStoredClientKey() = runBlocking {
        val creds = InMemoryLgCredentials(clientKey = "OLD-KEY")
        val c = client(creds)
        assertTrue(c.connect().isSuccess)
        assertEquals("OLD-KEY", sawKey)
        c.close()
    }

    @Test fun pairingRejected_failsWithoutRetryLoop() = runBlocking {
        rejectPairing = true
        val c = client(InMemoryLgCredentials())
        val r = c.connect()
        assertTrue(r.isFailure)
        assertTrue(c.state.value is ConnectionState.Failed)
    }

    @Test fun requests_successErrorsAndCapabilityStates() = runBlocking {
        val c = client(InMemoryLgCredentials()); c.connect()
        assertEquals(17 to false, c.getVolume().getOrThrow())
        assertEquals(CapabilityState.VERIFIED_DIRECT, c.capabilities.value["audio.volume"]!!.state)
        val off = c.powerOff()
        assertTrue(off.isFailure)
        assertEquals(CapabilityState.RESTRICTED, c.capabilities.value["power.off"]!!.state)
        assertTrue(c.channelUp().isFailure)
        assertEquals(CapabilityState.UNAVAILABLE, c.capabilities.value["tv.channels"]!!.state)
        assertEquals(CapabilityState.COMPATIBLE_PENDING_TEST, c.capabilities.value["input.list"]!!.state) // nunca probada
        c.close()
    }

    @Test fun pointerSocket_buttonsMovesAndHostValidation() = runBlocking {
        val c = client(InMemoryLgCredentials()); c.connect()
        assertTrue(c.key(RemoteKey.UP).isSuccess)
        assertTrue(c.pointerMove(5, -3).isSuccess)
        Thread.sleep(300)
        assertTrue(pointerReceived.any { it.startsWith("type:button\nname:UP") })
        assertTrue(pointerReceived.any { it.contains("dx:5") && it.contains("dy:-3") })
        c.close()
    }

    @Test fun nonLocalAddress_isRefused() = runBlocking {
        val c = LgWebOsClient("8.8.8.8", InMemoryLgCredentials(), endpoints = listOf(LgEndpoint(false, 3000)))
        assertTrue(c.connect().isFailure)
    }

    @Test fun requestWithoutConnection_fails() = runBlocking {
        val c = client(InMemoryLgCredentials())
        assertTrue(c.setVolume(10).isFailure)
    }

    @Test fun apps_parsedWithTrustedIconsOnly_hiddenAndDuplicatesDropped() = runBlocking {
        val c = client(InMemoryLgCredentials()); c.connect()
        val apps = c.listApps().getOrThrow()
        assertEquals(listOf("netflix", "yt", "evil"), apps.map { it.id })
        assertEquals("http://127.0.0.1:3000/resources/n.png", apps[0].iconUrl)
        assertEquals("http://127.0.0.1:3000/resources/y.png", apps[1].iconUrl) // prefiere largeIcon
        assertNull(apps[2].iconUrl) // host ajeno: sin icono, no se descarga
        assertEquals("netflix", c.foregroundApp().getOrThrow())
        c.close()
    }
}

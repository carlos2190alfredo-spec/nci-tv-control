package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.core.CapabilityState
import com.nciautomation.tvcontrol.core.ConnectionState
import com.nciautomation.tvcontrol.core.Feature
import com.nciautomation.tvcontrol.core.InMemorySecrets
import com.nciautomation.tvcontrol.core.MediaAction
import com.nciautomation.tvcontrol.core.RemoteKey
import com.nciautomation.tvcontrol.integration.androidtv.ProtoFraming
import com.nciautomation.tvcontrol.integration.androidtv.ProtoMessage
import com.nciautomation.tvcontrol.integration.cast.CastCapabilities
import com.nciautomation.tvcontrol.integration.cast.CastClient
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket

/**
 * SIMULACIÓN de un receptor Google Cast (no es hardware real). Mensajes y espacios de nombres según
 * cast_channel.proto (Chromium/Open Screen) y pychromecast; ver docs/protocols/google-cast-v2.md.
 */
class CastSimulationTest {

    data class Msg(val src: String, val dst: String, val ns: String, val json: JSONObject)

    class SimCast {
        val received = LinkedBlockingQueue<Msg>()
        @Volatile var level = 0.25
        @Volatile var muted = false
        @Volatile var appRunning = true
        @Volatile var playerState = "PLAYING"
        @Volatile private var sock: SSLSocket? = null
        val server = SimTlsServer(wantClientCert = false) { s -> handler(s) }

        private fun send(s: SSLSocket, src: String, dst: String, ns: String, json: JSONObject) = synchronized(s) {
            s.outputStream.write(ProtoFraming.int32Delimited(CastClient.encode(src, dst, ns, json.toString())))
            s.outputStream.flush()
        }

        fun status(reqId: Int) = JSONObject().put("type", "RECEIVER_STATUS").put("requestId", reqId).put(
            "status",
            JSONObject().put("volume", JSONObject().put("level", level).put("muted", muted)).apply {
                put("applications", JSONArray().apply {
                    if (appRunning) put(
                        JSONObject().put("appId", "233637DE").put("displayName", "YouTube").put("sessionId", "s-1")
                            .put("transportId", "t-1").put("isIdleScreen", false),
                    )
                })
            },
        )

        private fun handler(s: SSLSocket) {
            sock = s
            while (true) {
                val raw = ProtoFraming.readInt32Delimited(s.inputStream) ?: return
                val p = ProtoMessage.parse(raw)
                val m = Msg(p.string(2)!!, p.string(3)!!, p.string(4)!!, JSONObject(p.string(6)!!))
                received += m
                val id = m.json.optInt("requestId")
                when (m.ns to m.json.optString("type")) {
                    CastClient.NS_HEARTBEAT to "PING" -> send(s, m.dst, m.src, m.ns, JSONObject().put("type", "PONG"))
                    CastClient.NS_RECEIVER to "GET_STATUS" -> send(s, "receiver-0", m.src, m.ns, status(id))
                    CastClient.NS_RECEIVER to "SET_VOLUME" -> {
                        val v = m.json.getJSONObject("volume")
                        if (v.has("level")) level = v.getDouble("level")
                        if (v.has("muted")) muted = v.getBoolean("muted")
                        send(s, "receiver-0", m.src, m.ns, status(id))
                    }
                    CastClient.NS_RECEIVER to "LAUNCH" ->
                        if (m.json.getString("appId") == "BADBAD00")
                            send(s, "receiver-0", m.src, m.ns, JSONObject().put("type", "LAUNCH_ERROR").put("requestId", id).put("reason", "NOT_FOUND"))
                        else { appRunning = true; send(s, "receiver-0", m.src, m.ns, status(id)) }
                    CastClient.NS_RECEIVER to "STOP" -> { appRunning = false; send(s, "receiver-0", m.src, m.ns, status(id)) }
                    CastClient.NS_MEDIA to "GET_STATUS", CastClient.NS_MEDIA to "PLAY", CastClient.NS_MEDIA to "PAUSE",
                    CastClient.NS_MEDIA to "SEEK" -> {
                        when (m.json.optString("type")) { "PLAY" -> playerState = "PLAYING"; "PAUSE" -> playerState = "PAUSED" }
                        send(s, "t-1", m.src, m.ns, JSONObject().put("type", "MEDIA_STATUS").put("requestId", id).put(
                            "status", JSONArray().put(JSONObject().put("mediaSessionId", 5).put("playerState", playerState).put("currentTime", 42.0)),
                        ))
                    }
                }
            }
        }

        fun push(src: String, ns: String, json: JSONObject) = send(sock!!, src, "*", ns, json)

        fun next(pred: (Msg) -> Boolean): Msg {
            val end = System.currentTimeMillis() + 6_000
            while (System.currentTimeMillis() < end) {
                val m = received.poll(100, TimeUnit.MILLISECONDS) ?: continue
                if (pred(m)) return m
            }
            throw AssertionError("el receptor simulado no recibió el mensaje esperado")
        }
    }

    private lateinit var cast: SimCast
    private lateinit var secrets: InMemorySecrets

    @Before fun setUp() { cast = SimCast(); secrets = InMemorySecrets() }
    @After fun tearDown() { cast.server.close() }

    private fun client(ip: String = "127.0.0.1") = CastClient(ip = ip, port = cast.server.port, secrets = secrets)
        .apply { requestTimeoutMs = 5_000 }

    private fun waitUntil(cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 6_000
        while (!cond()) { if (System.currentTimeMillis() > end) throw AssertionError("condición no alcanzada"); Thread.sleep(10) }
    }

    private suspend fun connected(): CastClient {
        val c = client()
        val r = c.connect()
        assertTrue(r.exceptionOrNull()?.message, r.isSuccess)
        assertEquals(ConnectionState.Connected, c.state.value)
        return c
    }

    @Test fun connect_readsStatus_andPinsCertificate() = runBlocking {
        val c = connected()
        val first = cast.next { true }
        assertEquals(CastClient.NS_CONNECTION, first.ns); assertEquals("CONNECT", first.json.getString("type"))
        assertEquals("sender-0", first.src); assertEquals("receiver-0", first.dst)
        assertEquals(25 to false, c.liveVolume.value)
        assertEquals("233637DE", c.liveForegroundApp.value)
        assertEquals("YouTube", c.foregroundAppName.value)
        assertNotNull(secrets[CastClient.SECRET_PIN])
        assertFalse(Feature.DPAD in c.features)
        assertEquals(CapabilityState.VERIFIED_DIRECT, c.capabilities.value[CastCapabilities.SESSION]!!.state)
        c.close()
    }

    @Test fun volume_stepSetMute() = runBlocking {
        val c = connected()
        assertTrue(c.volumeUp().isSuccess)
        assertEquals(0.30, cast.next { it.json.optString("type") == "SET_VOLUME" }.json.getJSONObject("volume").getDouble("level"), 1e-9)
        waitUntil { c.liveVolume.value == (30 to false) }
        assertTrue(c.setVolume(80).isSuccess)
        assertTrue(c.setMute(true).isSuccess)
        assertTrue(cast.next { it.json.optString("type") == "SET_VOLUME" && it.json.getJSONObject("volume").has("muted") }
            .json.getJSONObject("volume").getBoolean("muted"))
        assertEquals(80 to true, c.getVolume().getOrNull())
        c.close()
    }

    @Test fun launch_ok_and_launchError() = runBlocking {
        val c = connected()
        assertTrue(c.launchApp("CC1AD845").isSuccess)
        assertEquals("CC1AD845", cast.next { it.json.optString("type") == "LAUNCH" }.json.getString("appId"))
        val bad = c.launchApp("BADBAD00")
        assertTrue(bad.isFailure)
        assertTrue(bad.exceptionOrNull()!!.message!!.contains("NOT_FOUND"))
        assertTrue(c.launchApp("../etc").isFailure)
        assertTrue(c.listApps().isFailure)
        c.close()
    }

    @Test fun media_connectsToTransport_andUsesMediaSessionId() = runBlocking {
        val c = connected()
        assertTrue(c.media(MediaAction.PLAY_PAUSE).isSuccess) // estaba PLAYING → PAUSE
        val conn = cast.next { it.ns == CastClient.NS_CONNECTION && it.dst == "t-1" }
        assertEquals("CONNECT", conn.json.getString("type"))
        val pause = cast.next { it.ns == CastClient.NS_MEDIA && it.json.optString("type") != "GET_STATUS" }
        assertEquals("PAUSE", pause.json.getString("type"))
        assertEquals(5, pause.json.getInt("mediaSessionId"))
        assertEquals("t-1", pause.dst)
        assertTrue(c.media(MediaAction.FAST_FORWARD).isSuccess)
        assertEquals(52.0, cast.next { it.json.optString("type") == "SEEK" }.json.getDouble("currentTime"), 1e-9)
        assertTrue(c.key(RemoteKey.PLAY_PAUSE).isSuccess)
        assertTrue(c.key(RemoteKey.UP).isFailure) // Cast no tiene cruceta
        c.close()
    }

    @Test fun powerOff_stopsRunningApp() = runBlocking {
        val c = connected()
        assertTrue(c.powerOff().isSuccess)
        assertEquals("s-1", cast.next { it.json.optString("type") == "STOP" }.json.getString("sessionId"))
        waitUntil { c.liveForegroundApp.value == null }
        assertTrue(c.powerOff().isFailure) // nada abierto: no se finge un apagado
        c.close()
    }

    @Test fun heartbeat_answersPing_andPushedStatusUpdates() = runBlocking {
        val c = connected()
        cast.push("receiver-0", CastClient.NS_HEARTBEAT, JSONObject().put("type", "PING"))
        val pong = cast.next { it.ns == CastClient.NS_HEARTBEAT && it.json.optString("type") == "PONG" }
        assertEquals("receiver-0", pong.dst)
        cast.level = 0.6; cast.appRunning = false
        cast.push("receiver-0", CastClient.NS_RECEIVER, cast.status(0))
        waitUntil { c.liveVolume.value == (60 to false) && c.liveForegroundApp.value == null }
        assertTrue(c.ping().isSuccess)
        c.close()
    }

    @Test fun disconnect_setsFailed() = runBlocking {
        val c = connected()
        cast.server.dropClients()
        waitUntil { c.state.value is ConnectionState.Failed }
        assertTrue(c.setVolume(10).isFailure)
        assertTrue(c.ping().isFailure)
    }

    @Test fun changedFingerprint_andPublicIp_refused() = runBlocking {
        secrets[CastClient.SECRET_PIN] = "ff".repeat(32)
        val c = client()
        assertTrue(c.connect().isFailure)
        assertTrue((c.state.value as ConnectionState.Failed).reason.contains("huella"))
        assertTrue(client(ip = "1.1.1.1").connect().isFailure)
    }
}

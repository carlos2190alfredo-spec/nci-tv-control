package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.core.CapabilityState
import com.nciautomation.tvcontrol.core.ConnectionState
import com.nciautomation.tvcontrol.core.InMemorySecrets
import com.nciautomation.tvcontrol.core.RemoteKey
import com.nciautomation.tvcontrol.integration.androidtv.AndroidTvCapabilities
import com.nciautomation.tvcontrol.integration.androidtv.AndroidTvPairing
import com.nciautomation.tvcontrol.integration.androidtv.AndroidTvRemoteClient
import com.nciautomation.tvcontrol.integration.androidtv.ProtoFraming
import com.nciautomation.tvcontrol.integration.androidtv.ProtoMessage
import com.nciautomation.tvcontrol.integration.androidtv.ProtoWriter
import com.nciautomation.tvcontrol.integration.androidtv.WrongPinException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket

/**
 * SIMULACIÓN de un televisor Android TV / Google TV (no es hardware real). El simulador sigue los
 * mensajes de polo.proto y remotemessage.proto de androidtvremote2; valida vinculación por código,
 * saludo configure/set_active, ping, inyección de teclas, volumen empujado y desconexión.
 */
class AndroidTvRemoteSimulationTest {

    /** Televisor simulado: servidor de vinculación (6467) y de control (6466). */
    class SimAndroidTv {
        private val serverKey = SimTlsServer.SERVER_IDENTITY.certificate.publicKey as RSAPublicKey
        private val rnd = SecureRandom()
        @Volatile var currentCode: String? = null
        @Volatile var clientKey: RSAPublicKey? = null
        val pairingRequests = AtomicInteger()
        val secretsAccepted = AtomicInteger()
        val remoteReceived = LinkedBlockingQueue<Pair<ByteArray, ProtoMessage>>()
        @Volatile private var remoteSocket: SSLSocket? = null

        val pairing = SimTlsServer(wantClientCert = true) { s -> pairingHandler(s) }
        val remote = SimTlsServer(wantClientCert = true) { s -> remoteHandler(s) }

        private fun write(s: SSLSocket, msg: ByteArray) = synchronized(s) {
            s.outputStream.write(ProtoFraming.varintDelimited(msg)); s.outputStream.flush()
        }

        private fun pairingHandler(s: SSLSocket) {
            val ck = s.session.peerCertificates[0].publicKey as RSAPublicKey
            clientKey = ck
            var expected: ByteArray? = null
            while (true) {
                val m = ProtoMessage.parse(ProtoFraming.readVarintDelimited(s.inputStream) ?: return)
                assertEquals(2, m.int(1)) // protocol_version
                assertEquals(200, m.int(2))
                when {
                    m.has(10) -> {
                        pairingRequests.incrementAndGet()
                        assertEquals("atvremote", m.message(10)!!.string(1))
                        write(s, AndroidTvPairing.outer { message(11) { string(1, "TV simulada") } })
                    }
                    m.has(20) -> {
                        val enc = m.message(20)!!.messages(1).single()
                        assertEquals(3, enc.int(1)); assertEquals(6, enc.int(2))
                        write(s, AndroidTvPairing.outer { message(20) { message(1) { int(1, 3); int(2, 6) }; int(3, 1) } })
                    }
                    m.has(30) -> {
                        val r = ByteArray(2).also { rnd.nextBytes(it) }
                        val suffix = r.joinToString("") { "%02X".format(it) }
                        val h = AndroidTvPairing.secret(ck, serverKey, "00$suffix")
                        expected = h
                        currentCode = "%02X".format(h[0]) + suffix
                        write(s, AndroidTvPairing.outer { message(31) {} })
                    }
                    m.has(40) -> {
                        val got = m.message(40)!!.bytes(1)
                        if (expected != null && got.contentEquals(expected)) {
                            secretsAccepted.incrementAndGet()
                            write(s, AndroidTvPairing.outer { message(41) { bytes(1, got!!) } })
                        } else {
                            write(s, AndroidTvPairing.outer(status = 402))
                        }
                    }
                }
            }
        }

        /** Código que supera la comprobación local del primer byte pero no es el de la pantalla. */
        fun decoyCode(): String {
            val ck = clientKey!!
            while (true) {
                val r = ByteArray(2).also { rnd.nextBytes(it) }
                val suffix = r.joinToString("") { "%02X".format(it) }
                val code = "%02X".format(AndroidTvPairing.secret(ck, serverKey, "00$suffix")[0]) + suffix
                if (code != currentCode) return code
            }
        }

        private fun remoteHandler(s: SSLSocket) {
            remoteSocket = s
            val inp = s.inputStream
            fun next(): ProtoMessage {
                val raw = ProtoFraming.readVarintDelimited(inp) ?: throw java.io.EOFException()
                return ProtoMessage.parse(raw).also { remoteReceived += raw to it }
            }
            write(s, ProtoWriter().message(1) {
                int(1, 622)
                message(2) { string(1, "SimTV 4K"); string(2, "NCI Sim"); string(6, "6.0") }
            }.toByteArray())
            val cfg = next().message(1)!!
            assertEquals(AndroidTvRemoteClient.FEATURES and 622, cfg.int(1))
            write(s, ProtoWriter().message(2) { int(1, 622) }.toByteArray())
            assertTrue(next().has(2))
            write(s, ProtoWriter().message(40) { bool(1, true) }.toByteArray())
            write(s, ProtoWriter().message(50) { int(6, 100); int(7, 12); bool(8, false) }.toByteArray())
            write(s, ProtoWriter().message(20) { message(1) { string(12, "com.netflix.ninja") } }.toByteArray())
            while (true) next()
        }

        fun push(msg: ByteArray) = write(remoteSocket!!, msg)

        fun nextRemote(timeoutMs: Long = 6_000): Pair<ByteArray, ProtoMessage> =
            remoteReceived.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: throw AssertionError("la TV simulada no recibió nada")

        fun close() { pairing.close(); remote.close() }
    }

    private lateinit var tv: SimAndroidTv
    private lateinit var secrets: InMemorySecrets

    @Before fun setUp() { tv = SimAndroidTv(); secrets = InMemorySecrets() }
    @After fun tearDown() { tv.close() }

    private fun client(ip: String = "127.0.0.1") = AndroidTvRemoteClient(
        ip = ip, port = tv.remote.port, secrets = secrets, pairingPort = tv.pairing.port,
    ).apply { pairingReadTimeoutMs = 6_000; handshakeTimeoutMs = 6_000 }

    private fun waitUntil(timeoutMs: Long = 6_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw AssertionError("condición no alcanzada")
            Thread.sleep(10)
        }
    }

    /** Vincula y deja la sesión lista, descartando los dos mensajes del saludo. */
    private suspend fun paired(): AndroidTvRemoteClient {
        val c = client()
        assertTrue(c.connect().isSuccess)
        assertEquals(ConnectionState.PinRequired(6, hexadecimal = true), c.state.value)
        val r = c.submitPin(tv.currentCode!!.lowercase())
        assertTrue(r.exceptionOrNull()?.message, r.isSuccess)
        assertEquals(ConnectionState.Connected, c.state.value)
        assertTrue(tv.nextRemote().second.has(1))
        assertTrue(tv.nextRemote().second.has(2))
        return c
    }

    private fun keyBytes(code: Int) = ProtoWriter().message(10) { int(1, code); int(2, 3) }.toByteArray()

    @Test fun pairing_correctCode_connects_andPersistsIdentity() = runBlocking {
        val c = paired()
        assertEquals("1", secrets[AndroidTvRemoteClient.SECRET_PAIRED])
        assertNotNull(secrets[AndroidTvRemoteClient.SECRET_KEY])
        assertNotNull(secrets[AndroidTvRemoteClient.SECRET_CERT])
        assertNotNull(secrets[AndroidTvRemoteClient.SECRET_PIN])
        waitUntil { c.liveVolume.value != null && c.liveForegroundApp.value != null }
        assertEquals(12 to false, c.liveVolume.value)
        assertEquals("com.netflix.ninja", c.foregroundApp().getOrNull())
        assertEquals(CapabilityState.VERIFIED_DIRECT, c.capabilities.value[AndroidTvCapabilities.SESSION]!!.state)
        assertEquals(CapabilityState.COMPATIBLE_PENDING_TEST, c.capabilities.value[AndroidTvCapabilities.KEYS]!!.state)
        assertEquals("SimTV 4K", c.info().getOrNull()?.modelName)
        c.close()

        // Segunda sesión: misma identidad, sin volver a pedir código.
        val c2 = client()
        assertTrue(c2.connect().isSuccess)
        assertEquals(ConnectionState.Connected, c2.state.value)
        assertEquals(1, tv.pairingRequests.get())
        c2.close()
    }

    @Test fun pairing_wrongFirstByte_staysPinRequired_thenCorrectCodeWorks() = runBlocking {
        val c = client()
        assertTrue(c.connect().isSuccess)
        val good = tv.currentCode!!
        val badFirst = "%02X".format((good.substring(0, 2).toInt(16) + 1) and 0xFF) + good.substring(2)
        val r = c.submitPin(badFirst)
        assertTrue(r.exceptionOrNull() is WrongPinException)
        assertTrue(r.exceptionOrNull()!!.message!!.contains("Código incorrecto"))
        assertTrue(c.state.value is ConnectionState.PinRequired)
        assertEquals(0, tv.secretsAccepted.get())
        assertTrue(c.submitPin("XYZ").exceptionOrNull() is WrongPinException) // formato inválido
        assertTrue(c.submitPin(good).isSuccess)
        assertEquals(ConnectionState.Connected, c.state.value)
        c.close()
    }

    @Test fun pairing_rejectedByTv_requestsNewCode() = runBlocking {
        val c = client()
        assertTrue(c.connect().isSuccess)
        val r = c.submitPin(tv.decoyCode())
        assertTrue(r.exceptionOrNull() is WrongPinException)
        assertTrue(r.exceptionOrNull()!!.message!!.contains("código nuevo"))
        assertTrue(c.state.value is ConnectionState.PinRequired)
        assertEquals(2, tv.pairingRequests.get()) // la vinculación se reinició
        assertNull(secrets[AndroidTvRemoteClient.SECRET_PAIRED])
        assertTrue(c.submitPin(tv.currentCode!!).isSuccess)
        assertEquals(ConnectionState.Connected, c.state.value)
        c.close()
    }

    @Test fun keyInject_exactBytes_andFastWrite() = runBlocking {
        val c = paired()
        assertTrue(c.key(RemoteKey.UP).isSuccess)
        assertArrayEquals(keyBytes(19), tv.nextRemote().first)
        val expected = mapOf(
            RemoteKey.OK to 23, RemoteKey.BACK to 4, RemoteKey.EXIT to 4, RemoteKey.HOME to 3, RemoteKey.D0 to 7,
            RemoteKey.D9 to 16, RemoteKey.RED to 183, RemoteKey.BLUE to 186, RemoteKey.SETTINGS to 176,
            RemoteKey.INPUT_SOURCE to 178, RemoteKey.PLAY_PAUSE to 85,
        )
        val times = ArrayList<Double>()
        for ((k, code) in expected) {
            val t0 = System.nanoTime()
            assertTrue(c.key(k).isSuccess)
            val ms = (System.nanoTime() - t0) / 1e6
            times += ms
            assertTrue("escritura lenta: $ms ms", ms < 200) // objetivo < 5 ms (medido abajo); margen amplio para CI cargada
            val m = tv.nextRemote().second.message(10)!!
            assertEquals(code, m.int(1)); assertEquals(3, m.int(2))
        }
        println("latencia key(): mediana %.2f ms, máx %.2f ms".format(times.sorted()[times.size / 2], times.max()))
        assertTrue(c.channelUp().isSuccess); assertEquals(166, tv.nextRemote().second.message(10)!!.int(1))
        assertTrue(c.volumeDown().isSuccess); assertEquals(25, tv.nextRemote().second.message(10)!!.int(1))
        assertTrue(c.powerOff().isSuccess); assertEquals(26, tv.nextRemote().second.message(10)!!.int(1)) // remote_start dijo encendida
        c.close()
    }

    @Test fun pingRequest_isAnswered_andLivenessWindow() = runBlocking {
        val c = paired()
        assertTrue(c.ping().isSuccess)
        c.livenessWindowMs = 300
        Thread.sleep(450)
        assertTrue(c.ping().isFailure) // la TV dejó de hablar
        tv.push(ProtoWriter().message(8) { int(1, 7); int(2, 1) }.toByteArray())
        val resp = tv.nextRemote().second.message(9)!!
        assertEquals(7, resp.int(1))
        assertTrue(c.ping().isSuccess)
        c.close()
    }

    @Test fun volumePush_updatesLiveVolume_andMuteOnlyTogglesWhenNeeded() = runBlocking {
        val c = paired()
        tv.push(ProtoWriter().message(50) { int(6, 60); int(7, 30); bool(8, true) }.toByteArray())
        waitUntil { c.liveVolume.value == (50 to true) }
        assertEquals(50 to true, c.getVolume().getOrNull())
        assertTrue(c.setMute(true).isSuccess) // ya silenciado: no se envía nada
        assertTrue(c.setMute(false).isSuccess)
        assertEquals(164, tv.nextRemote().second.message(10)!!.int(1))
        assertEquals(CapabilityState.VERIFIED_DIRECT, c.capabilities.value[AndroidTvCapabilities.VOLUME_READ]!!.state)
        c.close()
    }

    @Test fun launchApp_packageAndUri() = runBlocking {
        val c = paired()
        assertTrue(c.launchApp("com.netflix.ninja").isSuccess)
        assertEquals("market://launch?id=com.netflix.ninja", tv.nextRemote().second.message(90)!!.string(1))
        assertTrue(c.launchApp("https://www.netflix.com/title").isSuccess)
        assertEquals("https://www.netflix.com/title", tv.nextRemote().second.message(90)!!.string(1))
        assertTrue(c.launchApp("bad id").isFailure)
        assertTrue(c.listApps().isFailure)
        c.close()
    }

    @Test fun sendText_requiresActiveField_thenBatchEdit() = runBlocking {
        val c = paired()
        val none = c.sendText("hola")
        assertTrue(none.isFailure)
        assertTrue(none.exceptionOrNull()!!.message!!.contains("campo de texto"))
        tv.push(ProtoWriter().message(20) {
            message(1) { int(1, 3); string(12, "com.google.android.youtube.tv") }
            message(2) { int(1, 5) }
        }.toByteArray())
        tv.push(ProtoWriter().message(22) { message(2) { int(1, 5); string(2, "") } }.toByteArray())
        waitUntil { c.liveForegroundApp.value == "com.google.android.youtube.tv" }
        waitUntil { c.capabilities.value[AndroidTvCapabilities.TEXT]!!.state == CapabilityState.VERIFIED_DIRECT }
        assertTrue(c.sendText("hola").isSuccess)
        val expected = ProtoWriter().message(21) {
            int(1, 3); int(2, 5)
            message(3) { int(1, 1); message(2) { int(1, 4); int(2, 4); string(3, "hola") } }
        }.toByteArray()
        assertArrayEquals(expected, tv.nextRemote().first)
        c.close()
    }

    @Test fun disconnect_setsFailed_andFailsOps() = runBlocking {
        val c = paired()
        tv.remote.dropClients()
        waitUntil { c.state.value is ConnectionState.Failed }
        assertTrue(c.key(RemoteKey.UP).isFailure)
        assertTrue(c.ping().isFailure)
    }

    @Test fun changedTlsFingerprint_isRejected_withoutRepairing() = runBlocking {
        secrets[AndroidTvRemoteClient.SECRET_PIN] = "00".repeat(32)
        val c = client()
        val r = c.connect()
        assertTrue(r.isFailure)
        assertTrue((c.state.value as ConnectionState.Failed).reason.contains("huella"))
        assertEquals(0, tv.pairingRequests.get())
    }

    @Test fun publicAddress_isRefused() = runBlocking {
        val r = client(ip = "8.8.8.8").connect()
        assertTrue(r.isFailure)
        assertEquals(0, tv.pairingRequests.get())
    }

    @Test fun pairingSecret_matchesReferenceFormula() {
        // Secreto = SHA-256(mod_c ‖ exp_c ‖ mod_s ‖ exp_s ‖ código[2..]) con enteros sin signo mínimos.
        val ck = SimTlsServer.OTHER_IDENTITY.certificate.publicKey as RSAPublicKey
        val sk = SimTlsServer.SERVER_IDENTITY.certificate.publicKey as RSAPublicKey
        val md = java.security.MessageDigest.getInstance("SHA-256")
        fun u(b: java.math.BigInteger) = b.toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        md.update(u(ck.modulus)); md.update(u(ck.publicExponent)); md.update(u(sk.modulus)); md.update(u(sk.publicExponent))
        md.update(byteArrayOf(0xAB.toByte(), 0xCD.toByte()))
        val ref = md.digest()
        assertArrayEquals(ref, AndroidTvPairing.secret(ck, sk, "00ABCD"))
        assertEquals(256, AndroidTvPairing.unsigned(ck.modulus).size) // RSA-2048 sin byte de signo
        assertArrayEquals(byteArrayOf(1, 0, 1), AndroidTvPairing.unsigned(ck.publicExponent))
    }
}

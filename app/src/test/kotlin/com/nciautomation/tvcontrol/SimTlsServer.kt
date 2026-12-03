package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.integration.androidtv.ClientIdentity
import com.nciautomation.tvcontrol.integration.androidtv.SelfSignedCert
import com.nciautomation.tvcontrol.integration.androidtv.StaticKeyManager
import java.net.InetAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Servidor TLS en proceso para SIMULAR un dispositivo (no es hardware real). Usa un certificado
 * autofirmado de [SelfSignedCert]; si [wantClientCert], exige certificado de cliente y lo acepta
 * sin validar (como hace el Android TV Remote Service, que identifica por la clave).
 */
class SimTlsServer(
    private val wantClientCert: Boolean,
    identity: ClientIdentity = SERVER_IDENTITY,
    private val handler: (SSLSocket) -> Unit,
) : AutoCloseable {
    private val server: SSLServerSocket
    private val clients = CopyOnWriteArrayList<Socket>()
    val port: Int get() = server.localPort

    init {
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(arrayOf(StaticKeyManager(identity)), arrayOf(trustAll), SecureRandom()) }
        server = ctx.serverSocketFactory.createServerSocket(0, 10, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        if (wantClientCert) server.needClientAuth = true
        Thread({
            while (!server.isClosed) {
                val s = runCatching { server.accept() as SSLSocket }.getOrNull() ?: break
                clients += s
                Thread({ runCatching { s.startHandshake(); handler(s) }; runCatching { s.close() } }, "sim-client").apply { isDaemon = true }.start()
            }
        }, "sim-accept").apply { isDaemon = true }.start()
    }

    /** Corta todas las conexiones abiertas (simula apagado o caída de red). */
    fun dropClients() { clients.forEach { runCatching { it.close() } } }

    override fun close() { runCatching { server.close() }; dropClients() }

    companion object {
        val SERVER_IDENTITY: ClientIdentity by lazy { SelfSignedCert.generate("TV simulada") }
        val OTHER_IDENTITY: ClientIdentity by lazy { SelfSignedCert.generate("TV impostora") }
    }
}

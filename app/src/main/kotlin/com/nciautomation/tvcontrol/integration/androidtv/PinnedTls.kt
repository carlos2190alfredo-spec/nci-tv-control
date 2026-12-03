package com.nciautomation.tvcontrol.integration.androidtv

import com.nciautomation.tvcontrol.core.DeviceSecrets
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.SocketFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

/** La huella TLS guardada no coincide: no se reintenta ni se re-vincula automáticamente. */
class TlsPinMismatchException(message: String) : CertificateException(message)

/**
 * Confianza «en el primer uso» (TOFU): la validación TLS no se desactiva. En el primer contacto
 * iniciado por el usuario se guarda la huella SHA-256 del certificado del dispositivo en
 * [secrets] bajo [pinKey]; en adelante se exige exactamente esa huella (ver SECURITY.md).
 */
internal class TofuTrustManager(private val secrets: DeviceSecrets, private val pinKey: String) : X509ExtendedTrustManager() {
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        if (chain.isEmpty()) throw CertificateException("cadena vacía")
        val fp = PinnedTls.sha256Hex(chain[0].encoded)
        val pinned = secrets[pinKey]
        if (pinned == null) secrets[pinKey] = fp
        else if (!MessageDigest.isEqual(pinned.toByteArray(), fp.toByteArray()))
            throw TlsPinMismatchException("La huella TLS del dispositivo cambió (posible suplantación o restablecimiento de fábrica)")
    }
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) = checkServerTrusted(chain, authType)
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) = checkServerTrusted(chain, authType)
    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
        throw CertificateException("certificados de cliente no soportados")
    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) = checkClientTrusted(chain, authType)
    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) = checkClientTrusted(chain, authType)
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/** Presenta siempre la misma identidad (cliente o, en las pruebas, servidor simulado). */
internal class StaticKeyManager(private val id: ClientIdentity) : X509ExtendedKeyManager() {
    private val alias = "nci"
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = alias
    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = alias
    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) = alias
    override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?) = alias
    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(alias)
    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(alias)
    override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(id.certificate)
    override fun getPrivateKey(alias: String?): PrivateKey = id.privateKey
}

internal object PinnedTls {
    fun context(secrets: DeviceSecrets, pinKey: String, identity: ClientIdentity?): SSLContext =
        SSLContext.getInstance("TLS").apply {
            init(identity?.let { arrayOf(StaticKeyManager(it)) }, arrayOf(TofuTrustManager(secrets, pinKey)), SecureRandom())
        }

    /** Abre TCP con [socketFactory] (permite redes/sockets inyectados) y lo envuelve en TLS. Bloqueante. */
    fun open(
        socketFactory: SocketFactory,
        ctx: SSLContext,
        ip: String,
        port: Int,
        connectTimeoutMs: Int = 3_000,
        handshakeTimeoutMs: Int = 6_000,
    ): SSLSocket {
        val plain = socketFactory.createSocket()
        try {
            plain.tcpNoDelay = true // teclas: sin Nagle, cada pulsación sale de inmediato
            plain.connect(InetSocketAddress(ip, port), connectTimeoutMs)
            val tls = ctx.socketFactory.createSocket(plain, ip, port, true) as SSLSocket
            tls.soTimeout = handshakeTimeoutMs
            tls.startHandshake()
            tls.soTimeout = 0
            return tls
        } catch (t: Throwable) {
            runCatching { plain.close() }
            throw t
        }
    }

    fun isPinMismatch(t: Throwable?): Boolean {
        var c = t
        var depth = 0
        while (c != null && depth++ < 10) {
            if (c is TlsPinMismatchException) return true
            c = c.cause
        }
        return false
    }

    fun sha256Hex(b: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}

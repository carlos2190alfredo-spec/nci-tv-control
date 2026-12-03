package com.nciautomation.tvcontrol.integration.androidtv

import com.nciautomation.tvcontrol.core.DeviceSecrets
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Identidad TLS de cliente: clave privada RSA + certificado X.509 autofirmado. */
class ClientIdentity(val privateKey: PrivateKey, val certificate: X509Certificate)

/**
 * Genera un certificado X.509 v3 autofirmado (RSA-2048, SHA256withRSA) solo con el JDK:
 * se codifica a mano el TBSCertificate en DER y se firma con [Signature].
 * Funciona en Android API 24+ y en JVM (no usa java.util.Base64 ni APIs ocultas).
 *
 * Esta clave NO es una clave de firma de la app: es la identidad del control remoto ante
 * el televisor (como hace la app oficial Google TV), y se guarda en [DeviceSecrets].
 */
object SelfSignedCert {
    private const val OID_SHA256_RSA = "1.2.840.113549.1.1.11"
    private const val OID_CN = "2.5.4.3"
    private const val OID_BASIC_CONSTRAINTS = "2.5.29.19"

    fun generate(commonName: String, validityDays: Int = 3650, random: SecureRandom = SecureRandom()): ClientIdentity {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, random)
        val kp = kpg.generateKeyPair()

        val serial = BigInteger(63, random).add(BigInteger.ONE) // positivo y no nulo
        val name = Der.seq(Der.set(Der.seq(Der.oid(OID_CN), Der.utf8(commonName.take(64)))))
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 24L * 3600 * 1000) // margen por relojes desajustados
        val notAfter = Date(now + validityDays * 24L * 3600 * 1000)
        val algId = Der.seq(Der.oid(OID_SHA256_RSA), Der.nul())
        // BasicConstraints cA=true (no crítica), igual que el certificado de androidtvremote2.
        val extensions = Der.explicit(3, Der.seq(Der.seq(Der.oid(OID_BASIC_CONSTRAINTS), Der.octet(Der.seq(Der.bool(true))))))
        val tbs = Der.seq(
            Der.explicit(0, Der.int(BigInteger.valueOf(2))), // v3
            Der.int(serial),
            algId,
            name,
            Der.seq(Der.time(notBefore), Der.time(notAfter)),
            name,
            kp.public.encoded, // SubjectPublicKeyInfo ya viene en DER
            extensions,
        )
        val sig = Signature.getInstance("SHA256withRSA").run {
            initSign(kp.private); update(tbs); sign()
        }
        val der = Der.seq(tbs, algId, Der.bitString(sig))
        return ClientIdentity(kp.private, parseCert(der))
    }

    fun parseCert(der: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate

    fun parsePrivateKey(pkcs8: ByteArray): PrivateKey =
        KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8))

    /** Carga la identidad guardada o crea una nueva y la persiste (PKCS#8 + DER en base64). */
    fun loadOrCreate(secrets: DeviceSecrets, keyName: String, certName: String, commonName: String): ClientIdentity {
        val k = secrets[keyName]
        val c = secrets[certName]
        if (k != null && c != null) {
            val loaded = runCatching { ClientIdentity(parsePrivateKey(B64.decode(k)), parseCert(B64.decode(c))) }.getOrNull()
            if (loaded != null) return loaded
        }
        val id = generate(commonName)
        secrets[keyName] = B64.encode(id.privateKey.encoded)
        secrets[certName] = B64.encode(id.certificate.encoded)
        return id
    }
}

/** Codificador DER mínimo para el certificado. */
internal object Der {
    fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val n = content.size
        when {
            n < 0x80 -> out.write(n)
            n < 0x100 -> { out.write(0x81); out.write(n) }
            n < 0x10000 -> { out.write(0x82); out.write(n ushr 8); out.write(n and 0xFF) }
            else -> { out.write(0x83); out.write(n ushr 16); out.write((n ushr 8) and 0xFF); out.write(n and 0xFF) }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun cat(parts: Array<out ByteArray>): ByteArray =
        ByteArrayOutputStream().also { o -> parts.forEach { o.write(it) } }.toByteArray()

    fun seq(vararg parts: ByteArray) = tlv(0x30, cat(parts))
    fun set(vararg parts: ByteArray) = tlv(0x31, cat(parts))
    fun explicit(n: Int, content: ByteArray) = tlv(0xA0 + n, content)
    fun int(v: BigInteger) = tlv(0x02, v.toByteArray())
    fun nul() = byteArrayOf(0x05, 0x00)
    fun bool(v: Boolean) = tlv(0x01, byteArrayOf(if (v) 0xFF.toByte() else 0))
    fun utf8(s: String) = tlv(0x0C, s.toByteArray(Charsets.UTF_8))
    fun octet(b: ByteArray) = tlv(0x04, b)
    fun bitString(b: ByteArray) = tlv(0x03, byteArrayOf(0) + b)

    fun oid(dotted: String): ByteArray {
        val arcs = dotted.split('.').map { it.toLong() }
        val out = ByteArrayOutputStream()
        out.write((arcs[0] * 40 + arcs[1]).toInt())
        for (a in arcs.drop(2)) {
            val stack = ArrayList<Int>()
            var v = a
            stack += (v and 0x7F).toInt()
            v = v ushr 7
            while (v > 0) { stack += ((v and 0x7F) or 0x80).toInt(); v = v ushr 7 }
            stack.reversed().forEach { out.write(it) }
        }
        return tlv(0x06, out.toByteArray())
    }

    /** RFC 5280: UTCTime hasta 2049, GeneralizedTime desde 2050. */
    fun time(d: Date): ByteArray {
        val cal = java.util.Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { time = d }
        val generalized = cal.get(java.util.Calendar.YEAR) >= 2050
        val f = SimpleDateFormat(if (generalized) "yyyyMMddHHmmss'Z'" else "yyMMddHHmmss'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return tlv(if (generalized) 0x18 else 0x17, f.format(d).toByteArray(Charsets.US_ASCII))
    }
}

/** Base64 estándar (RFC 4648) propio: java.util.Base64 exige API 26 y android.util.Base64 no existe en JVM. */
internal object B64 {
    private const val ALPHA = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val REV = IntArray(128) { -1 }.also { r -> ALPHA.forEachIndexed { i, c -> r[c.code] = i } }

    fun encode(b: ByteArray): String {
        val sb = StringBuilder((b.size + 2) / 3 * 4)
        var i = 0
        while (i < b.size) {
            val b0 = b[i].toInt() and 0xFF
            val b1 = if (i + 1 < b.size) b[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < b.size) b[i + 2].toInt() and 0xFF else 0
            sb.append(ALPHA[b0 ushr 2]).append(ALPHA[((b0 and 3) shl 4) or (b1 ushr 4)])
            sb.append(if (i + 1 < b.size) ALPHA[((b1 and 0xF) shl 2) or (b2 ushr 6)] else '=')
            sb.append(if (i + 2 < b.size) ALPHA[b2 and 0x3F] else '=')
            i += 3
        }
        return sb.toString()
    }

    fun decode(s: String): ByteArray {
        val clean = s.filter { !it.isWhitespace() }.trimEnd('=')
        val out = ByteArrayOutputStream(clean.length * 3 / 4)
        var acc = 0
        var bits = 0
        for (c in clean) {
            val v = if (c.code < 128) REV[c.code] else -1
            require(v >= 0) { "base64 inválido" }
            acc = (acc shl 6) or v
            bits += 6
            if (bits >= 8) { bits -= 8; out.write((acc ushr bits) and 0xFF) }
        }
        return out.toByteArray()
    }
}

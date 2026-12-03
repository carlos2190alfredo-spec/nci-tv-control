package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.core.InMemorySecrets
import com.nciautomation.tvcontrol.integration.androidtv.ProtoException
import com.nciautomation.tvcontrol.integration.androidtv.ProtoFraming
import com.nciautomation.tvcontrol.integration.androidtv.ProtoMessage
import com.nciautomation.tvcontrol.integration.androidtv.ProtoWriter
import com.nciautomation.tvcontrol.integration.androidtv.SelfSignedCert
import com.nciautomation.tvcontrol.integration.cast.CastClient
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

/** Codificador protobuf propio y certificado autofirmado (pruebas unitarias puras). */
class ProtoAndCertTest {

    @Test fun varint_knownEncodings() {
        assertArrayEquals(byteArrayOf(0), ProtoWriter.varintBytes(0))
        assertArrayEquals(byteArrayOf(1), ProtoWriter.varintBytes(1))
        assertArrayEquals(byteArrayOf(0x7F), ProtoWriter.varintBytes(127))
        assertArrayEquals(byteArrayOf(0xAC.toByte(), 0x02), ProtoWriter.varintBytes(300)) // ejemplo de la doc. de protobuf
        assertEquals(10, ProtoWriter.varintBytes(-1).size) // int32 negativo = 10 bytes
        // Campo 1 = 150 → 08 96 01 (ejemplo clásico de protobuf).
        assertArrayEquals(byteArrayOf(0x08, 0x96.toByte(), 0x01), ProtoWriter().int(1, 150).toByteArray())
        // Campo 2 = "testing" → 12 07 74 65 73 74 69 6e 67.
        assertArrayEquals(
            byteArrayOf(0x12, 0x07, 0x74, 0x65, 0x73, 0x74, 0x69, 0x6e, 0x67),
            ProtoWriter().string(2, "testing").toByteArray(),
        )
    }

    @Test fun roundTrip_nested_repeated_andLargeValues() {
        val bytes = ProtoWriter()
            .int(1, 622)
            .varint(2, Long.MAX_VALUE)
            .int(3, -5)
            .bool(4, true)
            .string(5, "ñandú ✓")
            .message(6) { int(1, 19); int(2, 3); message(9) { string(1, "hondo") } }
            .message(7) { int(1, 1) }
            .message(7) { int(1, 2) }
            .bytes(8, ByteArray(300) { it.toByte() })
            .toByteArray()
        val m = ProtoMessage.parse(bytes)
        assertEquals(622, m.int(1))
        assertEquals(Long.MAX_VALUE, m.long(2))
        assertEquals(-5, m.int(3))
        assertEquals(true, m.bool(4))
        assertEquals("ñandú ✓", m.string(5))
        assertEquals(19, m.message(6)!!.int(1))
        assertEquals("hondo", m.message(6)!!.message(9)!!.string(1))
        assertEquals(listOf(1, 2), m.messages(7).map { it.int(1) })
        assertEquals(300, m.bytes(8)!!.size)
        assertNull(m.int(99))
        assertFalse(m.has(99))
    }

    @Test fun parse_skipsFixedFields_andRejectsGarbage() {
        // Campo 1 fixed64 (tipo 1) + campo 2 fixed32 (tipo 5) + campo 3 varint.
        val b = byteArrayOf(0x09, 1, 2, 3, 4, 5, 6, 7, 8, 0x15, 1, 2, 3, 4, 0x18, 0x05)
        assertEquals(5, ProtoMessage.parse(b).int(3))
        assertThrows(ProtoException::class.java) { ProtoMessage.parse(byteArrayOf(0x12, 0x10, 0x01)) } // longitud > datos
        assertThrows(ProtoException::class.java) { ProtoMessage.parse(byteArrayOf(0x08)) } // varint truncado
        assertThrows(ProtoException::class.java) { ProtoMessage.parse(byteArrayOf(0x0B)) } // grupo (tipo 3)
    }

    @Test fun framing_varintAndInt32() {
        val a = ProtoWriter().int(1, 1).toByteArray()
        val b = ProtoWriter().bytes(2, ByteArray(200)).toByteArray()
        val stream = ByteArrayInputStream(ProtoFraming.varintDelimited(a) + ProtoFraming.varintDelimited(b))
        assertArrayEquals(a, ProtoFraming.readVarintDelimited(stream))
        assertArrayEquals(b, ProtoFraming.readVarintDelimited(stream))
        assertNull(ProtoFraming.readVarintDelimited(stream))

        val framed = ProtoFraming.int32Delimited(b)
        assertArrayEquals(byteArrayOf(0, 0, 0, b.size.toByte()), framed.copyOfRange(0, 4))
        val s2 = ByteArrayInputStream(framed)
        assertArrayEquals(b, ProtoFraming.readInt32Delimited(s2))
        assertNull(ProtoFraming.readInt32Delimited(s2))
        // Longitud hostil (2 GiB) rechazada sin reservar memoria.
        assertThrows(ProtoException::class.java) {
            ProtoFraming.readInt32Delimited(ByteArrayInputStream(byteArrayOf(0x7F, -1, -1, -1)))
        }
    }

    @Test fun castMessage_encoding() {
        val m = ProtoMessage.parse(CastClient.encode("sender-0", "receiver-0", CastClient.NS_HEARTBEAT, """{"type":"PING"}"""))
        assertEquals(0, m.int(1)); assertEquals("sender-0", m.string(2)); assertEquals("receiver-0", m.string(3))
        assertEquals("urn:x-cast:com.google.cast.tp.heartbeat", m.string(4)); assertEquals(0, m.int(5))
        assertEquals("""{"type":"PING"}""", m.string(6))
    }

    @Test fun selfSignedCert_isValid_andPersisted() {
        val id = SimTlsServer.OTHER_IDENTITY
        val c = id.certificate
        c.checkValidity()
        c.verify(c.publicKey) // autofirmado: la firma valida con su propia clave
        assertEquals("SHA256withRSA", c.sigAlgName)
        assertEquals(3, c.version)
        assertTrue(c.subjectX500Principal.name.contains("CN=TV impostora"))
        assertEquals(2048, (c.publicKey as java.security.interfaces.RSAPublicKey).modulus.bitLength())

        val secrets = InMemorySecrets()
        val a = SelfSignedCert.loadOrCreate(secrets, "k", "c", "NCI TV Control")
        val b = SelfSignedCert.loadOrCreate(secrets, "k", "c", "otro nombre")
        assertArrayEquals(a.certificate.encoded, b.certificate.encoded)
        assertArrayEquals(a.privateKey.encoded, b.privateKey.encoded)
        // La clave guardada firma y la clave pública del certificado verifica.
        val sig = java.security.Signature.getInstance("SHA256withRSA")
        sig.initSign(b.privateKey); sig.update(byteArrayOf(1, 2, 3)); val s = sig.sign()
        sig.initVerify(a.certificate.publicKey); sig.update(byteArrayOf(1, 2, 3))
        assertTrue(sig.verify(s))
    }
}

package com.nciautomation.tvcontrol.integration.androidtv

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Codificador/decodificador protobuf mínimo escrito a mano (sin dependencias).
 * Solo lo necesario para Android TV Remote v2 y Google Cast v2: varint (tipo 0),
 * longitud delimitada (tipo 2: bytes, cadenas y mensajes anidados) y se saltan
 * fixed64/fixed32 (tipos 1 y 5). Los grupos (tipos 3/4, obsoletos) se rechazan.
 */
class ProtoException(message: String) : IOException(message)

class ProtoWriter {
    private val out = ByteArrayOutputStream()

    private fun tag(field: Int, wireType: Int) = writeVarint(out, ((field shl 3) or wireType).toLong())

    /** int32/int64/uint32/enum. Un int32 negativo ocupa 10 bytes (extensión de signo), como en protobuf. */
    fun varint(field: Int, value: Long) = apply { tag(field, 0); writeVarint(out, value) }
    fun int(field: Int, value: Int) = varint(field, value.toLong())
    fun bool(field: Int, value: Boolean) = varint(field, if (value) 1 else 0)
    fun bytes(field: Int, value: ByteArray) = apply {
        tag(field, 2); writeVarint(out, value.size.toLong()); out.write(value)
    }
    fun string(field: Int, value: String) = bytes(field, value.toByteArray(Charsets.UTF_8))
    fun message(field: Int, block: ProtoWriter.() -> Unit) = bytes(field, ProtoWriter().apply(block).toByteArray())

    fun toByteArray(): ByteArray = out.toByteArray()

    companion object {
        fun writeVarint(out: OutputStream, value: Long) {
            var v = value
            while (v and 0x7FL.inv() != 0L) {
                out.write(((v and 0x7F) or 0x80).toInt())
                v = v ushr 7
            }
            out.write(v.toInt())
        }

        fun varintBytes(value: Long): ByteArray = ByteArrayOutputStream().also { writeVarint(it, value) }.toByteArray()
    }
}

/** Mensaje protobuf decodificado (solo lectura). Si un campo se repite, los accesores simples devuelven el último. */
class ProtoMessage private constructor(private val fields: List<Field>) {
    class Field(val number: Int, val wireType: Int, val varint: Long, val data: ByteArray?)

    fun has(n: Int) = fields.any { it.number == n }
    private fun last(n: Int, wire: Int) = fields.lastOrNull { it.number == n && it.wireType == wire }

    fun long(n: Int): Long? = last(n, 0)?.varint
    fun int(n: Int): Int? = long(n)?.toInt()
    fun bool(n: Int): Boolean? = long(n)?.let { it != 0L }
    fun bytes(n: Int): ByteArray? = last(n, 2)?.data
    fun string(n: Int): String? = bytes(n)?.toString(Charsets.UTF_8)
    fun message(n: Int): ProtoMessage? = bytes(n)?.let { parse(it) }
    fun messages(n: Int): List<ProtoMessage> = fields.filter { it.number == n && it.wireType == 2 }.map { parse(it.data!!) }
    val fieldNumbers: Set<Int> get() = fields.map { it.number }.toSet()

    companion object {
        fun parse(b: ByteArray): ProtoMessage {
            val out = ArrayList<Field>()
            var p = 0
            fun readVarint(): Long {
                var result = 0L
                var shift = 0
                while (true) {
                    if (p >= b.size) throw ProtoException("varint truncado")
                    if (shift >= 64) throw ProtoException("varint demasiado largo")
                    val x = b[p++].toInt() and 0xFF
                    result = result or ((x and 0x7F).toLong() shl shift)
                    if (x and 0x80 == 0) return result
                    shift += 7
                }
            }
            while (p < b.size) {
                val key = readVarint()
                val number = (key ushr 3).toInt()
                val wire = (key and 7).toInt()
                if (number <= 0) throw ProtoException("número de campo inválido")
                when (wire) {
                    0 -> out += Field(number, 0, readVarint(), null)
                    1 -> { if (p + 8 > b.size) throw ProtoException("fixed64 truncado"); p += 8 }
                    2 -> {
                        val len = readVarint()
                        if (len < 0 || len > b.size - p) throw ProtoException("longitud inválida")
                        out += Field(number, 2, 0, b.copyOfRange(p, p + len.toInt()))
                        p += len.toInt()
                    }
                    5 -> { if (p + 4 > b.size) throw ProtoException("fixed32 truncado"); p += 4 }
                    else -> throw ProtoException("tipo de cable no soportado: $wire")
                }
            }
            return ProtoMessage(out)
        }
    }
}

/** Enmarcado de mensajes sobre el flujo TLS. */
object ProtoFraming {
    const val MAX_MESSAGE = 256 * 1024

    /** Android TV Remote v2: longitud como varint + mensaje. */
    fun varintDelimited(payload: ByteArray): ByteArray = ProtoWriter.varintBytes(payload.size.toLong()) + payload

    /** Devuelve null si el flujo termina limpiamente entre mensajes. */
    fun readVarintDelimited(input: InputStream, max: Int = MAX_MESSAGE): ByteArray? {
        var len = 0L
        var shift = 0
        var first = true
        while (true) {
            val x = input.read()
            if (x < 0) { if (first) return null; throw EOFException("longitud truncada") }
            first = false
            len = len or ((x and 0x7F).toLong() shl shift)
            if (x and 0x80 == 0) break
            shift += 7
            if (shift > 28) throw ProtoException("longitud demasiado grande")
        }
        if (len > max) throw ProtoException("mensaje demasiado grande ($len bytes)")
        return readFully(input, len.toInt())
    }

    /** Google Cast v2: longitud de 4 bytes big-endian + mensaje. */
    fun int32Delimited(payload: ByteArray): ByteArray {
        val n = payload.size
        return byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()) + payload
    }

    fun readInt32Delimited(input: InputStream, max: Int = MAX_MESSAGE): ByteArray? {
        val h = ByteArray(4)
        var r = 0
        while (r < 4) {
            val n = input.read(h, r, 4 - r)
            if (n < 0) { if (r == 0) return null; throw EOFException("cabecera truncada") }
            r += n
        }
        val len = ((h[0].toLong() and 0xFF) shl 24) or ((h[1].toLong() and 0xFF) shl 16) or
            ((h[2].toLong() and 0xFF) shl 8) or (h[3].toLong() and 0xFF)
        if (len > max) throw ProtoException("mensaje demasiado grande ($len bytes)")
        return readFully(input, len.toInt())
    }

    private fun readFully(input: InputStream, len: Int): ByteArray {
        val buf = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(buf, off, len - off)
            if (n < 0) throw EOFException("mensaje truncado")
            off += n
        }
        return buf
    }
}

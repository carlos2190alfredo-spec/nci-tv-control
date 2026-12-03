package com.nciautomation.tvcontrol.data

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Caché de logos de apps: memoria (LRU) + disco (7 días). Fuentes, en orden:
 *  1. bytes entregados por el canal de control (p. ej. Samsung),
 *  2. URL servida por la propia TV,
 *  3. logo oficial de la ficha pública de Google Play (por nombre de paquete).
 * Si una fuente falla se prueba la siguiente; si la TV no responde se usa la copia en disco.
 */
class IconCache(context: Context, private val http: () -> OkHttpClient) {
    private val dir = File(context.applicationContext.filesDir, "app_icons").apply { mkdirs() }
    private val mem = LruCache<String, ImageBitmap>(160)
    /** Fallos recientes (clave → instante): se reintenta pasado [RETRY_MS] (red caída, TV apagada…). */
    private val failed = ConcurrentHashMap<String, Long>()
    private val gate = Semaphore(4) // no saturar la TV ni la red con 60 descargas simultáneas

    fun cached(key: String): ImageBitmap? = mem.get(key)

    suspend fun load(key: String, sources: List<suspend () -> ByteArray?>): ImageBitmap? = withContext(Dispatchers.IO) {
        mem.get(key)?.let { return@withContext it }
        failed[key]?.let { if (System.currentTimeMillis() - it < RETRY_MS) return@withContext null else failed.remove(key) }
        val f = File(dir, sha1(key) + ".img")
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < MAX_AGE_MS
        var bmp = if (fresh) decode(f.readBytes()) else null
        if (bmp == null) gate.withPermit {
            for (src in sources) {
                val bytes = runCatching { src() }.getOrNull() ?: continue
                val d = decode(bytes) ?: continue
                runCatching { f.writeBytes(bytes) }
                bmp = d
                break
            }
            if (bmp == null && f.exists()) bmp = decode(f.readBytes())
        }
        bmp?.also { mem.put(key, it) } ?: run { failed[key] = System.currentTimeMillis(); android.util.Log.d("NciIcons", "sin logo: $key"); null }
    }

    fun clearFailures() = failed.clear()
    fun clearFor(@Suppress("UNUSED_PARAMETER") tvId: String) { mem.evictAll(); failed.clear() /* los ficheros caducan solos */ }

    fun fetch(url: String): ByteArray? = runCatching {
        http().newBuilder().callTimeout(6, TimeUnit.SECONDS).build()
            .newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                val body = r.body
                if (!r.isSuccessful || body.contentLength() > MAX_BYTES) null
                else body.bytes().takeIf { it.size <= MAX_BYTES }
            }
    }.getOrNull()

    /** Logo oficial publicado en Google Play (og:image de la ficha). Solo se envía el nombre del paquete. */
    fun playStoreIcon(pkg: String): ByteArray? {
        if (!PKG.matches(pkg)) return null
        // La etiqueta og:image está a ~1 MB dentro de la página: se lee en flujo y se corta en cuanto aparece.
        val img = runCatching {
            http().newBuilder().callTimeout(12, TimeUnit.SECONDS).build()
                .newCall(Request.Builder().url("https://play.google.com/store/apps/details?id=$pkg&hl=es").header("User-Agent", UA).build())
                .execute().use { r -> if (r.isSuccessful) findOgImage(r.body.source()) else null }
        }.getOrNull() ?: return null
        if (!img.startsWith("https://play-lh.googleusercontent.com/")) return null
        return fetch(img.substringBefore('=') + "=s256")
    }

    private fun findOgImage(src: okio.BufferedSource): String? {
        val window = StringBuilder()
        var read = 0L
        while (read < MAX_PAGE && !src.exhausted()) {
            val n = if (src.request(64L * 1024)) 64L * 1024 else src.buffer.size
            if (n == 0L) break
            val chunk = src.readUtf8(n) // la etiqueta es ASCII: un carácter multibyte partido no la afecta
            read += chunk.length
            window.append(chunk)
            OG.find(window)?.let { return it.groupValues[1] }
            if (window.length > 4096) window.delete(0, window.length - 1024) // solapamiento para no partir la etiqueta
        }
        return null
    }

    private fun decode(bytes: ByteArray): ImageBitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0 || o.outWidth > 4096 || o.outHeight > 4096) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= 192 && o.outHeight / (sample * 2) >= 192) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }

    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAX_BYTES = 2_000_000L
        const val MAX_AGE_MS = 7L * 24 * 3600 * 1000
        const val RETRY_MS = 45_000L
        const val MAX_PAGE = 3_000_000L
        val OG = Regex("""<meta\s+property="og:image"\s+content="([^"]+)""")
        const val UA = "Mozilla/5.0 (Linux; Android 14) NCI-TV-Control"
        val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    }
}

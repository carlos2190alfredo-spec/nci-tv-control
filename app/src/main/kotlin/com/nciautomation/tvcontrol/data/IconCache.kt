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
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val gate = Semaphore(4) // no saturar la TV ni la red con 60 descargas simultáneas

    fun cached(key: String): ImageBitmap? = mem.get(key)

    suspend fun load(key: String, sources: List<suspend () -> ByteArray?>): ImageBitmap? = withContext(Dispatchers.IO) {
        mem.get(key)?.let { return@withContext it }
        if (failed.contains(key)) return@withContext null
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
        bmp?.also { mem.put(key, it) } ?: run { failed.add(key); null }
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
        val html = runCatching {
            http().newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
                .newCall(Request.Builder().url("https://play.google.com/store/apps/details?id=$pkg&hl=es").header("User-Agent", UA).build())
                .execute().use { r -> if (r.isSuccessful) r.body.source().readUtf8(400_000) else null }
        }.getOrNull() ?: return null
        val img = Regex("""<meta\s+property="og:image"\s+content="([^"]+)"""").find(html)?.groupValues?.get(1) ?: return null
        if (!img.startsWith("https://play-lh.googleusercontent.com/")) return null
        return fetch(img.substringBefore('=') + "=s256")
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
        const val UA = "Mozilla/5.0 (Linux; Android 14) NCI-TV-Control"
        val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    }
}

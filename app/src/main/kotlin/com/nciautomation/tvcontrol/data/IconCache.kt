package com.nciautomation.tvcontrol.data

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Caché de iconos de apps descargados de la propia TV: memoria (LRU) + disco (7 días).
 * Si la TV no responde, se usa la copia en disco aunque haya caducado.
 */
class IconCache(context: Context, private val http: () -> OkHttpClient) {
    private val dir = File(context.applicationContext.filesDir, "app_icons").apply { mkdirs() }
    private val mem = LruCache<String, ImageBitmap>(96)
    private val failed = ConcurrentHashMap.newKeySet<String>()

    suspend fun load(tvId: String, appId: String, url: String): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = "$tvId|$appId"
        mem.get(key)?.let { return@withContext it }
        if (failed.contains("$key|$url")) return@withContext null
        val f = File(dir, sha1(key) + ".img")
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < MAX_AGE_MS
        var bmp = if (fresh) decode(f.readBytes()) else null
        if (bmp == null) {
            val bytes = fetch(url)
            val decoded = bytes?.let(::decode)
            if (decoded != null) { runCatching { f.writeBytes(bytes) }; bmp = decoded }
            else if (f.exists()) bmp = decode(f.readBytes())
        }
        if (bmp != null) mem.put(key, bmp) else failed.add("$key|$url")
        bmp
    }

    fun clearFor(tvId: String) { mem.evictAll(); failed.clear() /* los ficheros caducan solos */ }

    private fun fetch(url: String): ByteArray? = runCatching {
        http().newBuilder().callTimeout(4, java.util.concurrent.TimeUnit.SECONDS).build()
            .newCall(Request.Builder().url(url).build()).execute().use { r ->
                val body = r.body
                if (!r.isSuccessful || body.contentLength() > MAX_BYTES) null
                else body.bytes().takeIf { it.size <= MAX_BYTES }
            }
    }.getOrNull()

    private fun decode(bytes: ByteArray): ImageBitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0 || o.outWidth > 1024 || o.outHeight > 1024) return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }

    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAX_BYTES = 1_000_000L
        const val MAX_AGE_MS = 7L * 24 * 3600 * 1000
    }
}

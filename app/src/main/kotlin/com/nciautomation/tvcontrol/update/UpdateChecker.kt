package com.nciautomation.tvcontrol.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Versión publicada en GitHub Releases. */
data class AppRelease(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val sizeBytes: Long,
    /** sha256 en hex publicado por GitHub para el asset (si existe se verifica la descarga). */
    val sha256: String?,
)

/**
 * Actualizaciones dentro de la app, desde las publicaciones del repositorio oficial en GitHub.
 *  - Consulta `releases/latest` (sin cuenta ni token) como máximo cada [CHECK_EVERY_MS] o a demanda.
 *  - Descarga el APK SOLO de github.com / *.githubusercontent.com, verifica su SHA-256 cuando GitHub lo
 *    publica y abre el instalador del sistema: Android exige que el usuario confirme y que el APK esté
 *    firmado con la MISMA clave que la versión instalada, así que nadie puede colar otra app.
 */
class UpdateChecker(private val context: Context) {
    private val app = context.applicationContext
    private val sp = app.getSharedPreferences("nci_update", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true).followSslRedirects(false) // nunca bajar a http
        .build()

    val currentVersion: String =
        runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "0"

    fun shouldAutoCheck(now: Long = System.currentTimeMillis()) = now - sp.getLong("last", 0L) > CHECK_EVERY_MS

    /** Versión más nueva que la instalada, o null si ya está al día. */
    suspend fun check(): Result<AppRelease?> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(LATEST)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "NCI-TV-Control-Updater")
                .build()
            val json = http.newCall(req).execute().use { r ->
                if (r.code == 404) return@runCatching null
                if (!r.isSuccessful) throw IOException("GitHub respondió ${r.code}")
                r.body.string()
            }
            sp.edit().putLong("last", System.currentTimeMillis()).apply()
            parse(json)?.takeIf { isNewer(it.version, currentVersion) }
        }
    }

    fun wasNotified(v: String) = sp.getString("notified", null) == v
    fun markNotified(v: String) = sp.edit().putString("notified", v).apply()
    fun isDismissed(v: String) = sp.getString("skip", null) == v
    fun dismiss(v: String) = sp.edit().putString("skip", v).apply()

    /** Descarga el APK con progreso 0..1. Devuelve el archivo verificado. */
    suspend fun download(r: AppRelease, onProgress: (Float) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(trustedHost(r.apkUrl)) { "Origen de descarga no confiable" }
            val dir = File(app.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
            val out = File(dir, "nci-tv-control-${r.version}.apk")
            val md = MessageDigest.getInstance("SHA-256")
            http.newCall(Request.Builder().url(r.apkUrl).header("User-Agent", "NCI-TV-Control-Updater").build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Descarga fallida (${resp.code})")
                if (!trustedHost(resp.request.url.toString())) throw IOException("Redirección no confiable")
                val total = resp.body.contentLength().takeIf { it > 0 } ?: r.sizeBytes
                if (total > MAX_APK) throw IOException("Archivo demasiado grande")
                resp.body.byteStream().use { input ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024); var done = 0L; var n: Int
                        while (input.read(buf).also { n = it } >= 0) {
                            o.write(buf, 0, n); md.update(buf, 0, n); done += n
                            if (done > MAX_APK) throw IOException("Archivo demasiado grande")
                            if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (r.sha256 != null && !r.sha256.equals(hex, ignoreCase = true)) { out.delete(); throw IOException("La verificación del archivo falló") }
            onProgress(1f)
            out
        }
    }

    /** Android 8+: la app necesita permiso del usuario para abrir el instalador. */
    fun canInstall(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || app.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun installIntent(apk: File): Intent {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", apk)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    companion object {
        const val REPO = "carlos2190alfredo-spec/nci-tv-control"
        const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
        const val RELEASES_PAGE = "https://github.com/$REPO/releases/latest"
        const val CHECK_EVERY_MS = 6L * 3600 * 1000
        const val MAX_APK = 150L * 1024 * 1024

        fun trustedHost(url: String): Boolean {
            val h = runCatching { Uri.parse(url) }.getOrNull()?.takeIf { it.scheme == "https" }?.host ?: return false
            return h == "github.com" || h == "api.github.com" || h.endsWith(".githubusercontent.com")
        }

        /** Extrae la versión y el APK de la respuesta de `releases/latest`. */
        fun parse(json: String): AppRelease? {
            val o = JSONObject(json)
            if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
            val version = o.optString("tag_name").removePrefix("v").ifBlank { return null }
            val assets = o.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                val url = a.optString("browser_download_url")
                if (!url.startsWith("https://github.com/")) continue
                val digest = a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
                return AppRelease(version, o.optString("body").trim(), url, name, a.optLong("size"), digest)
            }
            return null
        }

        /** Notas de GitHub (Markdown) a texto simple: sin #, ** ni `; las viñetas «- » pasan a «• ». */
        fun plainNotes(md: String): String = md.lineSequence()
            .map { it.trim().removePrefix("#").trimStart('#').trim() }
            .joinToString("\n") { l -> (if (l.startsWith("- ") || l.startsWith("* ")) "• " + l.drop(2) else l).replace("**", "").replace("`", "") }
            .replace(Regex("\n{3,}"), "\n\n").trim().take(1500)

        /** Compara versiones tipo 0.2.10 > 0.2.9 (ignora sufijos como -beta). */
        fun isNewer(remote: String, local: String): Boolean {
            fun parts(v: String) = v.trim().removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val r = parts(remote); val l = parts(local)
            for (i in 0 until maxOf(r.size, l.size)) {
                val a = r.getOrElse(i) { 0 }; val b = l.getOrElse(i) { 0 }
                if (a != b) return a > b
            }
            return false
        }
    }
}

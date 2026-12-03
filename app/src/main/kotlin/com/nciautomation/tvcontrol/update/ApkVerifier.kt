package com.nciautomation.tvcontrol.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * Comprobación propia antes de abrir el instalador (defensa en profundidad; Android igualmente rechaza
 * una actualización con firma distinta): el APK descargado debe ser de este mismo paquete, de versión
 * mayor y estar firmado con el MISMO certificado que la app instalada.
 */
object ApkVerifier {
    sealed interface Verdict {
        data object Ok : Verdict
        data class Rejected(val reason: String) : Verdict
    }

    /** Lógica pura (probada sin Android). */
    internal fun decide(
        ownPackage: String, apkPackage: String?, ownVersion: Long, apkVersion: Long,
        ownSigners: Set<String>, apkSigners: Set<String>,
    ): Verdict = when {
        apkPackage != ownPackage -> Verdict.Rejected("Esta versión no coincide con la app instalada (firma o paquete distintos).")
        apkVersion <= ownVersion -> Verdict.Rejected("Esta versión no es más reciente que la instalada.")
        ownSigners.isEmpty() || apkSigners.isEmpty() || ownSigners != apkSigners ->
            Verdict.Rejected("Esta versión no coincide con la app instalada (firma o paquete distintos).")
        else -> Verdict.Ok
    }

    fun verify(ctx: Context, apk: File): Verdict {
        val pm = ctx.packageManager
        return try {
            val own = pm.getPackageInfo(ctx.packageName, flags())
            val theirs = pm.getPackageArchiveInfo(apk.absolutePath, flags())
                ?: return Verdict.Rejected("No se pudo leer el archivo descargado. Intenta de nuevo.")
            decide(
                ctx.packageName, theirs.packageName, version(own), version(theirs), signers(own), signers(theirs),
            )
        } catch (_: Throwable) {
            Verdict.Rejected("No se pudo verificar el archivo descargado. Intenta de nuevo.")
        }
    }

    /** Pide a la vez las firmas modernas y las clásicas: `getPackageArchiveInfo` no rellena siempre las modernas. */
    @Suppress("DEPRECATION")
    private fun flags() = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun version(i: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) i.longVersionCode else i.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signers(i: PackageInfo): Set<String> {
        val modern = if (Build.VERSION.SDK_INT >= 28) i.signingInfo?.apkContentsSigners else null
        val sigs = if (modern != null && modern.isNotEmpty()) modern else i.signatures
        return sigs.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }.toSet()
    }
}

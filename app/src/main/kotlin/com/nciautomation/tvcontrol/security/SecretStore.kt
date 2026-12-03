package com.nciautomation.tvcontrol.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Almacén de secretos: AES-256-GCM con clave no exportable en Android Keystore.
 * Los valores se guardan cifrados (IV + texto cifrado) en SharedPreferences privadas.
 */
class SecretStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nci_secrets", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    fun put(name: String, value: String?) {
        if (value == null) { prefs.edit().remove(name).apply(); return }
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.ENCRYPT_MODE, key())
        val blob = c.iv + c.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(name, Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
    }

    fun get(name: String): String? {
        val s = prefs.getString(name, null) ?: return null
        return runCatching {
            val blob = Base64.decode(s, Base64.NO_WRAP)
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 0, IV_LEN))
            String(c.doFinal(blob, IV_LEN, blob.size - IV_LEN), Charsets.UTF_8)
        }.getOrNull() // clave invalidada o dato corrupto: se trata como "sin credencial"
    }

    fun removeAllFor(deviceId: String) {
        val e = prefs.edit().remove("ck_$deviceId").remove("pin_$deviceId")
        val prefix = "d_${deviceId}_"
        prefs.all.keys.filter { it.startsWith(prefix) }.forEach { e.remove(it) }
        e.apply()
    }

    /** Vista de secretos de UN dispositivo para los adaptadores (claves con prefijo propio). */
    fun scoped(deviceId: String): com.nciautomation.tvcontrol.core.DeviceSecrets = object : com.nciautomation.tvcontrol.core.DeviceSecrets {
        override fun get(key: String) = this@SecretStore.get("d_${deviceId}_$key")
        override fun set(key: String, value: String?) = put("d_${deviceId}_$key", value)
    }

    private companion object {
        const val ALIAS = "nci_tv_control_master"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_LEN = 12
    }
}

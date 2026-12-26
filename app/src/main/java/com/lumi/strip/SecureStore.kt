package com.lumi.strip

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
 * Токени й паролі: AES-GCM із ключем в Android Keystore. Ключ не покидає телефон,
 * а файл виключено з резервних копій (див. res/xml/backup_*.xml).
 */
class SecureStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("lumi_secret", Context.MODE_PRIVATE)
    private val cache = HashMap<String, String>()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return g.generateKey()
    }

    @Synchronized
    fun get(name: String): String {
        cache[name]?.let { return it }
        val raw = sp.getString(name, null) ?: return ""
        val v = try {
            val b = Base64.decode(raw, Base64.NO_WRAP)
            val c = Cipher.getInstance(ALGO)
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
            String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
        } catch (_: Exception) {
            "" // ключ утрачено: значення треба ввести знову
        }
        cache[name] = v
        return v
    }

    /** false, якщо сховище телефона не працює: тоді значення живе лише до закриття додатка. */
    @Synchronized
    fun put(name: String, value: String): Boolean {
        cache[name] = value
        if (value.isEmpty()) return sp.edit().remove(name).commit()
        return try {
            val c = Cipher.getInstance(ALGO)
            c.init(Cipher.ENCRYPT_MODE, key())
            val out = c.iv + c.doFinal(value.toByteArray(Charsets.UTF_8))
            sp.edit().putString(name, Base64.encodeToString(out, Base64.NO_WRAP)).commit()
        } catch (_: Exception) {
            false
        }
    }

    private companion object {
        const val ALIAS = "lumi_prefs"
        const val ALGO = "AES/GCM/NoPadding"
    }
}

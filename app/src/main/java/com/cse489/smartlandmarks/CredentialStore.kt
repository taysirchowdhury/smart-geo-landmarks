package com.cse489.smartlandmarks

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One validated faculty identity per installation. Never expose or log the key. */
internal class CredentialStore(context: Context) {
    private val prefs = context.getSharedPreferences("student", Context.MODE_PRIVATE)
    private val alias = "smart_landmarks_faculty_key_v1"
    @Volatile private var cached = ""
    @Volatile var unavailable = false
        private set
    @Volatile var rejected = prefs.getBoolean("rejected", false)
        private set
    val key: String get() = cached

    init {
        try {
            val legacy = prefs.getString("key", "").orEmpty()
            if (prefs.contains("ciphertext") || prefs.contains("iv")) {
                val ciphertext = prefs.getString("ciphertext", null) ?: error("Missing credential")
                val iv = prefs.getString("iv", null) ?: error("Missing credential IV")
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, secret(false), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
                cached = String(cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)), Charsets.UTF_8)
                require(cached.isNotBlank())
                if (prefs.contains("key")) check(prefs.edit().remove("key").commit())
            } else if (legacy.isNotBlank()) {
                // Migrate the original validated preference, without changing identity.
                save(legacy)
            }
        } catch (_: Exception) {
            cached = ""
            unavailable = true // Fail closed, never bind old records to a replacement identity.
        }
    }

    private fun secret(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create) { "Credential unavailable" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    @Synchronized fun save(value: String) {
        check(!unavailable && value.isNotBlank() && (cached.isBlank() || cached == value))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret(true)) // Keystore generates a fresh random IV.
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        check(prefs.edit()
            .putString("ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .remove("key").putBoolean("rejected", false).commit())
        cached = value
        rejected = false
    }

    @Synchronized fun markRejected(value: Boolean) {
        rejected = value
        prefs.edit().putBoolean("rejected", value).apply()
    }
}

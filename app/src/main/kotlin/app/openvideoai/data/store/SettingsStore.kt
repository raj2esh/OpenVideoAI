package app.openvideoai.data.store

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class ServerConfig(val url: String = "", val token: String = "", val mediaUploadAcknowledged: Boolean = false)

/** Server URL in plain prefs; the access token is encrypted with an Android Keystore AES-GCM key (never stored or logged in clear). */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("ovai_settings", Context.MODE_PRIVATE)

    fun load(): ServerConfig = ServerConfig(prefs.getString("url", "") ?: "", decrypt(prefs.getString("token", null)), prefs.getBoolean("ack", false))
    fun save(c: ServerConfig) { prefs.edit().putString("url", c.url).putString("token", encrypt(c.token)).putBoolean("ack", c.mediaUploadAcknowledged).apply() }
    fun clear() { prefs.edit().clear().apply() }

    var theme: String get() = prefs.getString("theme", "system") ?: "system"; set(v) { prefs.edit().putString("theme", v).apply() }
    var renderer: String get() = prefs.getString("renderer", "DEVICE") ?: "DEVICE"; set(v) { prefs.edit().putString("renderer", v).apply() }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return g.generateKey()
    }
    private fun encrypt(plain: String): String? {
        if (plain.isEmpty()) return null
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }
    private fun decrypt(enc: String?): String {
        if (enc == null) return ""
        return runCatching {
            val raw = Base64.decode(enc, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
            String(c.doFinal(raw, 12, raw.size - 12))
        }.getOrDefault("")
    }
    private companion object { const val ALIAS = "ovai_token_key" }
}

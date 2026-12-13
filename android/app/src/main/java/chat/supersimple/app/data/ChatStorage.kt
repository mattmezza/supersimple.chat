package chat.supersimple.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import okhttp3.HttpUrl

internal class ChatStorage(context: Context) {
    private val preferences = context.getSharedPreferences("chat", Context.MODE_PRIVATE)

    var server: String
        get() = preferences.getString("server", DefaultServer) ?: DefaultServer
        set(value) { preferences.edit().putString("server", value).apply() }

    fun workspace(server: HttpUrl): Long = preferences.getLong("workspace:$server", 0)
    fun saveWorkspace(server: HttpUrl, id: Long) {
        preferences.edit().putLong("workspace:$server", id).apply()
    }

    fun get(server: HttpUrl, name: String): String? {
        val key = "$server$name"
        val encoded = preferences.getString(key, null) ?: return null
        return runCatching {
            val input = Base64.decode(encoded, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(128, input.copyOf(12)))
            cipher.updateAAD(key.toByteArray())
            cipher.doFinal(input, 12, input.size - 12).decodeToString()
        }.getOrElse {
            preferences.edit().remove(key).apply()
            null
        }
    }

    fun put(server: HttpUrl, name: String, value: String?) {
        val key = "$server$name"
        val editor = preferences.edit()
        if (value == null) {
            editor.remove(key).apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey())
        cipher.updateAAD(key.toByteArray())
        val encrypted = cipher.iv + cipher.doFinal(value.toByteArray())
        editor.putString(key, Base64.encodeToString(encrypted, Base64.NO_WRAP)).apply()
    }

    fun clear(server: HttpUrl) {
        val prefix = server.toString()
        val editor = preferences.edit()
        preferences.all.keys.filter { it.startsWith(prefix) }.forEach { editor.remove(it) }
        editor.apply()
    }

    var notifications: Boolean
        get() = preferences.getBoolean("notifications", true)
        set(value) { preferences.edit().putBoolean("notifications", value).apply() }

    private fun encryptionKey(): SecretKey = synchronized(keyLock) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KeyAlias, null) as? SecretKey) ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        ).apply {
            init(
                KeyGenParameterSpec.Builder(
                    KeyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
        }.generateKey()
    }

    private companion object {
        const val KeyAlias = "supersimple.chat.storage"
        val keyLock = Any()
    }
}

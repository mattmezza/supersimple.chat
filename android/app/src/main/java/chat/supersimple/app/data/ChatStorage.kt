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
import org.json.JSONArray

internal class ChatStorage(context: Context) {
    private val preferences = context.getSharedPreferences("chat", Context.MODE_PRIVATE)

    var server: String
        get() = preferences.getString("server", DefaultServer) ?: DefaultServer
        set(value) { preferences.edit().putString("server", value).apply() }

    fun workspace(server: HttpUrl): Long = preferences.getLong("workspace:$server", 0)
    fun saveWorkspace(server: HttpUrl, id: Long) {
        preferences.edit().putLong("workspace:$server", id).apply()
    }

    fun servers(current: String): List<String> {
        val list = preferences.getString("servers", null)?.let { runCatching { JSONArray(it) }.getOrNull() }
        return (listOf(current, DefaultServer) + list.strings()).distinct().take(5)
    }

    fun rememberServer(server: String) {
        preferences.edit().putString("servers", JSONArray(servers(server)).toString()).apply()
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
        }.getOrNull()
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

    @Synchronized
    fun cache(server: HttpUrl, name: String, value: String) {
        put(server, name, value)
        val group = name.substringBefore(':')
        val prefix = "${server}last-cache:$group:"
        val key = "${server}last-cache:$name"
        val limit = when (group) {
            "timeline" -> 12
            "workspace" -> 4
            else -> return
        }
        val editor = preferences.edit().putLong(key, System.currentTimeMillis())
        preferences.all.entries
            .filter { it.key.startsWith(prefix) && it.key != key }
            .sortedByDescending { it.value as? Long ?: 0L }
            .drop(limit - 1)
            .forEach {
                editor.remove(it.key)
                editor.remove("${server}${it.key.substringAfter("last-cache:")}")
            }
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

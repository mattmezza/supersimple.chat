package chat.supersimple.app.data

import android.content.Context
import android.content.Intent
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.FileProvider
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import okhttp3.HttpUrl
import org.json.JSONArray

internal class ChatStorage(private val context: Context) {
    private val preferences = context.getSharedPreferences("chat", Context.MODE_PRIVATE)
    internal val imageCacheRoot: File get() = File(context.cacheDir, "chat-image-http")

    internal fun imageCacheDirectory(server: HttpUrl): File =
        File(imageCacheRoot, UUID.nameUUIDFromBytes(server.toString().toByteArray()).toString())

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

    fun get(server: HttpUrl, name: String): String? = readSecret("$server$name")

    fun put(server: HttpUrl, name: String, value: String?) = writeSecret("$server$name", value)

    // Keep the browser handoff when startup clears cached account data for a signed-out server.
    fun pendingSignIn(server: HttpUrl): String? = readSecret("android-sign-in:$server")

    fun savePendingSignIn(server: HttpUrl, value: String?) = writeSecret("android-sign-in:$server", value)

    private fun readSecret(key: String): String? {
        val encoded = preferences.getString(key, null) ?: return null
        return runCatching {
            val input = Base64.decode(encoded, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(128, input.copyOf(12)))
            cipher.updateAAD(key.toByteArray())
            cipher.doFinal(input, 12, input.size - 12).decodeToString()
        }.getOrNull()
    }

    private fun writeSecret(key: String, value: String?) {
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

    @Synchronized
    fun bindSession(server: HttpUrl, binding: String) {
        if (boundTo(server, binding)) return
        clear(server, keepCookie = true)
        put(server, SessionOwner, binding)
    }

    @Synchronized
    fun boundTo(server: HttpUrl, binding: String?): Boolean =
        binding != null && get(server, SessionOwner) == binding

    @Synchronized
    fun draft(server: HttpUrl, binding: String?, key: String): String =
        if (boundTo(server, binding)) get(server, "draft:$key").orEmpty() else ""

    @Synchronized
    fun saveDraft(server: HttpUrl, binding: String?, key: String, text: String) {
        if (boundTo(server, binding) && text != get(server, "draft:$key").orEmpty()) {
            put(server, "draft:$key", text.ifEmpty { null })
        }
    }

    @Synchronized
    fun clear(server: HttpUrl, keepCookie: Boolean = false) {
        val prefix = server.toString()
        val cookie = "${prefix}session"
        val editor = preferences.edit()
        preferences.all.keys.filter { it.startsWith(prefix) && (!keepCookie || it != cookie) }.forEach { editor.remove(it) }
        editor.remove("workspace:$server")
        editor.apply()

        val legacyDrafts = context.getSharedPreferences("chat-drafts", Context.MODE_PRIVATE)
        val legacyPrefix = server.toString().removeSuffix("/") + ":"
        val drafts = legacyDrafts.edit()
        legacyDrafts.all.keys.filter { it.startsWith(legacyPrefix) }.forEach { drafts.remove(it) }
        drafts.apply()
        imageCacheDirectory(server).deleteRecursively()
        clearMedia()
    }

    private fun clearMedia() {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        for (name in arrayOf("attachments", "chat-recordings")) {
            val directory = File(context.cacheDir, name)
            directory.walkBottomUp().forEach { file ->
                if (file.isFile) runCatching {
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                    context.revokeUriPermission(uri, flags)
                }
                file.delete()
            }
        }
    }

    @Synchronized
    fun saveAccountValue(server: HttpUrl, binding: String?, name: String, value: String): Boolean {
        if (!boundTo(server, binding)) return false
        put(server, name, value)
        return true
    }

    @Synchronized
    fun cache(server: HttpUrl, binding: String?, name: String, value: String) {
        if (!boundTo(server, binding)) return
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
        const val SessionOwner = "session-owner"
        val keyLock = Any()
    }
}

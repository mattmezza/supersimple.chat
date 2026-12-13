package chat.supersimple.app.chat

import java.util.UUID

internal class ChatUploadRetries(snapshot: List<String> = emptyList()) {
    private data class Attempt(val signature: String, val nonce: String)

    private val pending = snapshot.chunked(3).filter { it.size == 3 }
        .associateTo(mutableMapOf()) { (file, signature, nonce) -> file to Attempt(signature, nonce) }

    fun nonce(file: String, signature: String): String {
        val attempt = pending[file]?.takeIf { it.signature == signature }
            ?: Attempt(signature, UUID.randomUUID().toString()).also { pending[file] = it }
        return attempt.nonce
    }

    fun discard(file: String) { pending.remove(file) }

    fun snapshot() = ArrayList(pending.flatMap { (file, attempt) -> listOf(file, attempt.signature, attempt.nonce) })
}

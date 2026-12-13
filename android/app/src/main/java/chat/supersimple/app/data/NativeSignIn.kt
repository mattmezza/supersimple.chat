package chat.supersimple.app.data

import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom

internal class NativeSignInAttempt(
    val api: ChatApi,
    val requestId: String,
    val browserUrl: String,
    private val verifier: String,
    val expiresAt: Long,
) {
    suspend fun exchange(callback: NativeSignInCallback): String? {
        require(callback.requestId == requestId && expiresAt > System.currentTimeMillis()) {
            "This sign-in attempt has expired. Start sign-in again."
        }
        return api.exchangeNativeSso(obj("request" to requestId, "code" to callback.code, "verifier" to verifier))
    }
}

internal class NativeSignInCallback(val requestId: String, val code: String) {
    companion object {
        fun fromUri(uri: Uri): NativeSignInCallback? {
            if (!uri.isHierarchical || uri.scheme != "chat.supersimple.app" || uri.encodedAuthority != "auth" ||
                uri.encodedPath != "/callback" || uri.encodedFragment != null || uri.queryParameterNames != setOf("request", "code")) {
                return null
            }
            val request = uri.getQueryParameters("request").singleOrNull()?.takeIf(HexSecret::matches) ?: return null
            val code = uri.getQueryParameters("code").singleOrNull()?.takeIf(HexSecret::matches) ?: return null
            return NativeSignInCallback(request, code)
        }
    }
}

internal suspend fun ChatApi.beginNativeSso(webPath: String, loginPath: String): NativeSignInAttempt? {
    val broker = server.resolve(webPath)
    val destination = broker?.queryParameter("rd")?.let(server::resolve)
    require(broker != null && destination != null && server.sameOrigin(broker) && server.sameOrigin(destination) &&
        broker.encodedPath == "/oauth2/start" && destination.encodedPath == "/auth/sso") {
        "This server returned an unexpected sign-in link."
    }
    val random = ByteArray(32).also(SecureRandom()::nextBytes)
    val verifier = Base64.encodeToString(random, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    val challenge = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    val body = obj("challenge" to challenge)
    destination.queryParameter("invitation")?.let { body.put("invitation", it) }
    destination.queryParameter("join")?.let { body.put("join", it) }
    if (destination.queryParameter("verify") != null) {
        val verify = server.resolve(loginPath)?.takeIf(server::sameOrigin)?.queryParameter("verify")
        require(verify != null && HexSecret.matches(verify)) { "Open your email confirmation link and try again." }
        body.put("verify", verify)
    }
    val reply = try {
        startNativeSso(body)
    } catch (failure: ChatApiException) {
        if (failure.status == 404 || failure.status == 405) return null
        throw failure
    }
    val request = reply.optString("request")
    val browser = server.resolve(reply.optString("browser"))
    val expires = reply.optLong("expires") * 1000L
    if (!HexSecret.matches(request) || browser == null || !server.sameOrigin(browser) || browser.username.isNotEmpty() ||
        browser.password.isNotEmpty() || browser.fragment != null || browser.encodedPath != "/oauth2/start" ||
        browser.queryParameterNames != setOf("rd") || browser.queryParameterValues("rd") != listOf("/auth/sso?android=$request") ||
        expires <= System.currentTimeMillis()) throw IOException("This server returned an unexpected sign-in response.")
    return NativeSignInAttempt(this, request, browser.toString(), verifier, expires)
}

private val HexSecret = Regex("[a-f0-9]{64}")

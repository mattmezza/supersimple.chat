package chat.supersimple.app.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

const val DefaultServer = "https://app.supersimple.chat"

fun serverUrl(input: String): HttpUrl {
    val text = input.trim()
    require(text.isNotEmpty()) { "Enter your server address." }
    val candidate = if ("://" in text) text else "https://$text"
    val url = requireNotNull(candidate.toHttpUrlOrNull()) { "Enter a valid HTTP or HTTPS server address." }
    require(url.username.isEmpty() && url.password.isEmpty() && url.query == null &&
        url.fragment == null && url.encodedPath == "/") {
        "Enter the server address without a path, credentials, or query."
    }
    require(url.isHttps || localHost(url.host)) {
        "Use HTTPS for servers outside your local network."
    }
    return url
}

internal fun HttpUrl.sameOrigin(other: HttpUrl): Boolean =
    scheme == other.scheme && host == other.host && port == other.port

internal fun localHost(host: String): Boolean {
    if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return true
    if (':' in host) return host == "::1" || host.startsWith("fc") || host.startsWith("fd") ||
        host.startsWith("fe8") || host.startsWith("fe9") || host.startsWith("fea") || host.startsWith("feb")
    val octets = host.split('.').mapNotNull(String::toIntOrNull)
    if (octets.size != 4 || octets.any { it !in 0..255 }) return false
    val (first, second) = octets
    return first == 10 || first == 127 || first == 192 && second == 168 ||
        first == 172 && second in 16..31 || first == 169 && second == 254
}

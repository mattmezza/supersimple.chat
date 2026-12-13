package chat.supersimple.app.data

import android.text.Html

internal data class SignInPage(
    val title: String = "Welcome back.",
    val subtitle: String = "Pick up the conversation where you left off.",
    val notice: String = "",
    val intent: String = "login",
    val action: String = "Sign in",
    val email: String = "",
    val invite: String = "",
    val verify: String = "",
    val reset: String = "",
    val join: String = "",
    val showForm: Boolean = false,
    val canJoin: Boolean = false,
    val openSignup: Boolean = false,
    val demo: Boolean = false,
    val ssoUrl: String = "",
    val ssoLabel: String = "",
) {
    companion object {
        private val login = Regex("""<[^>]+\bdata-auth-screen="login"[^>]*>""")
        private val data = Regex("""\bdata-([a-z-]+)="([^"]*)"""")

        fun from(html: String): SignInPage {
            val element = login.find(html)?.value
                ?: throw IllegalArgumentException("This address did not return a Super Simple Chat sign-in page.")
            val fields = data.findAll(element).associate { match ->
                match.groupValues[1] to Html.fromHtml(match.groupValues[2], Html.FROM_HTML_MODE_LEGACY).toString()
            }
            fun value(key: String) = fields[key].orEmpty()
            return SignInPage(
                value("title"), value("subtitle"), value("notice"), value("intent"), value("action"),
                value("email"), value("invite"), value("verify"), value("reset"), value("join"),
                value("show-form") == "1", value("can-join") == "1", value("open-signup") == "1",
                value("demo") == "1", value("sso-url"), value("sso-label"),
            )
        }
    }
}

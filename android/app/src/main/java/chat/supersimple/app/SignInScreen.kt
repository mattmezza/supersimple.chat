package chat.supersimple.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import chat.supersimple.app.data.obj
import chat.supersimple.app.data.serverUrl

@Composable
internal fun SignInScreen(
    state: AppState,
    model: ChatViewModel,
    onSso: (String) -> Unit,
) {
    val page = state.signIn
    val focus = LocalFocusManager.current
    var email by rememberSaveable(state.server, state.authPath, page.email) { mutableStateOf(page.email) }
    var password by remember(state.server, state.authPath) { mutableStateOf("") }
    var confirmation by remember(state.server, state.authPath) { mutableStateOf("") }
    var name by rememberSaveable(state.server, state.authPath) { mutableStateOf("") }
    var code by remember(state.server, state.authPath) { mutableStateOf("") }
    val registering = page.intent == "register"
    val resetting = page.intent == "reset"
    val invite = page.intent == "use-invite"
    val mail = page.intent.startsWith("request-")
    val submit = {
        focus.clearFocus()
        if (invite) model.useInvite(code) else {
            val fields = obj()
            if (!resetting) fields.put("email", email.trim())
            if (registering) fields.put("name", name.trim())
            if (!mail) fields.put("password", password)
            if (resetting) fields.put("confirm", confirmation)
            if (page.invite.isNotEmpty()) fields.put("invite", page.invite)
            if (page.verify.isNotEmpty()) fields.put("verify", page.verify)
            if (page.reset.isNotEmpty()) fields.put("reset", page.reset)
            if (page.join.isNotEmpty()) fields.put("join", page.join)
            model.authenticate(page.intent, fields)
        }
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Column(Modifier.widthIn(max = 410.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Image(painterResource(R.drawable.brand_mark), null, Modifier.size(40.dp))
                        Text("Super Simple Chat", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(page.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    if (page.subtitle.isNotEmpty()) {
                        Text(page.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (page.notice.isNotEmpty()) Text(page.notice)
                    if (state.authError.isNotEmpty() && !state.choosingServer) {
                        Text(state.authError, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.error)
                    }
                    if (!page.showForm && state.authError.isNotEmpty() && !state.busy) {
                        TextButton({ model.openAuth(state.authPath) }) { Text("Try again") }
                    }
                    if (state.authMessage.isNotEmpty()) {
                        Text(state.authMessage, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    if (state.ready && page.showForm && state.authMessage.isEmpty()) {
                        if (invite) {
                            OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), singleLine = true,
                                label = { Text("Signup link or invitation code") },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { if (code.isNotBlank() && !state.busy) submit() }))
                        } else {
                            if (registering) {
                                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                                    label = { Text("Full name") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
                            }
                            if (!resetting) {
                                OutlinedTextField(
                                    email, { email = it }, Modifier.fillMaxWidth().semantics { contentType = ContentType.EmailAddress },
                                    label = { Text("Email address") }, singleLine = true, readOnly = page.email.isNotEmpty(),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Email, imeAction = if (mail) ImeAction.Done else ImeAction.Next),
                                    keyboardActions = KeyboardActions(onDone = { if (email.isNotBlank() && !state.busy) submit() }),
                                )
                            }
                            if (!mail) {
                                PasswordEntry(password, { password = it }, if (resetting) "New password" else "Password",
                                    resetting || registering, if (resetting) ImeAction.Next else ImeAction.Done,
                                    submit = { if (email.isNotBlank() && password.isNotBlank() && !state.busy) submit() })
                            }
                            if (resetting) {
                                PasswordEntry(confirmation, { confirmation = it }, "Confirm new password", true, ImeAction.Done,
                                    submit = { if (confirmation.isNotBlank() && !state.busy) submit() })
                            }
                        }
                        val valid = when {
                            invite -> code.isNotBlank()
                            resetting -> password.isNotBlank() && confirmation.isNotBlank()
                            registering -> name.isNotBlank() && email.isNotBlank() && password.isNotBlank()
                            mail -> email.isNotBlank()
                            else -> email.isNotBlank() && password.isNotBlank()
                        }
                        Button(submit, Modifier.fillMaxWidth(), enabled = valid && !state.busy) { Text(page.action) }
                    }
                    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (page.ssoUrl.isNotEmpty()) {
                        OutlinedButton({ onSso(page.ssoUrl) }, Modifier.fillMaxWidth(), enabled = !state.busy) {
                            Text(page.ssoLabel.ifBlank { "Continue with single sign-on" })
                        }
                    }
                    if (page.demo) {
                        OutlinedButton({ model.authenticate("demo-member", obj()) }, Modifier.fillMaxWidth(), enabled = !state.busy) {
                            Text("Try the demo")
                        }
                    }
                    if (page.intent == "login" && page.showForm) {
                        TextButton({ model.openAuth("/login?view=forgot") }) { Text("Forgot your password?") }
                    }
                    if (page.canJoin) {
                        if (page.openSignup) TextButton({ model.openAuth("/login?view=register") }) { Text("Create an account") }
                        TextButton({ model.openAuth("/login?view=signup") }) { Text("Sign up or join a workspace") }
                    } else if (state.authPath != "/login") {
                        TextButton({ model.openAuth() }) { Text("Back to sign in") }
                    }
                    TextButton({ model.chooseServer(true) }) {
                        Icon(Icons.Outlined.Dns, null, Modifier.padding(end = 8.dp).size(18.dp))
                        Text(state.server)
                    }
                }
            }
        }
    }
}

@Composable
private fun PasswordEntry(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    isNew: Boolean,
    imeAction: ImeAction,
    submit: () -> Unit,
) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onValueChange,
        Modifier.fillMaxWidth().semantics { contentType = if (isNew) ContentType.NewPassword else ContentType.Password },
        label = { Text(label) }, singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        trailingIcon = {
            IconButton({ visible = !visible }) {
                Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    if (visible) "Hide password" else "Show password")
            }
        },
    )
}

@Composable
internal fun ServerDialog(state: AppState, model: ChatViewModel, connect: (String) -> Unit) {
    var address by rememberSaveable(state.server, state.suggestedServer) {
        mutableStateOf(state.suggestedServer.ifBlank { state.server })
    }
    var confirmHttp by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { model.chooseServer(false) },
        title = { Text("Chat server") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(address, { address = it; confirmHttp = false }, singleLine = true,
                    label = { Text("Server address") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                if (state.servers.size > 1) {
                    Column(
                        Modifier.heightIn(max = 135.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        state.servers.filter { it != address }.forEach { server ->
                            TextButton(onClick = { address = server; confirmHttp = false }) { Text(server) }
                        }
                    }
                }
                if (confirmHttp) Text("This HTTP server sends chat and sign-in data over an unencrypted connection.",
                    color = MaterialTheme.colorScheme.error)
                if (state.authError.isNotEmpty()) Text(state.authError, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button({
                val insecure = runCatching { serverUrl(address).scheme == "http" }.getOrDefault(false)
                if (insecure && !confirmHttp && address.trim().trimEnd('/') != state.server) confirmHttp = true
                else connect(address)
            }, enabled = address.isNotBlank()) { Text(if (confirmHttp) "Use HTTP" else "Connect") }
        },
        dismissButton = { TextButton({ model.chooseServer(false) }) { Text("Cancel") } },
    )
}

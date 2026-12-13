package chat.supersimple.app.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import chat.supersimple.app.chat.ChatNavy
import chat.supersimple.app.chat.ChatOnNavy
import chat.supersimple.app.chat.ChatToolbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun WhatsNewScreen(title: String, onBack: () -> Unit) {
    val assets = LocalContext.current.assets
    val release by produceState<JSONObject?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            runCatching { assets.open("release-notes.json").bufferedReader().use { JSONObject(it.readText()) } }
                .getOrElse { JSONObject() }
        }
    }
    val notes = release
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        ChatToolbar(onBack = onBack, title = {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        })
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                notes == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                notes.length() == 0 -> Text(
                    "No release notes yet.", Modifier.align(Alignment.Center).padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> ReleaseNotes(notes)
            }
        }
        HorizontalDivider()
        Button(onClick = onBack, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text("Done")
        }
    }
}

@Composable
private fun ReleaseNotes(notes: JSONObject) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                color = ChatNavy, contentColor = ChatOnNavy,
            ) {
                Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Newspaper, null, Modifier.size(17.dp))
                        Text("Release notes · ${notes.panelText("version")}", style = MaterialTheme.typography.labelLarge)
                    }
                    Text(
                        notes.panelText("title"), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                    )
                    val summary = notes.panelText("summary")
                    if (summary.isNotBlank()) Text(summary, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        val sections = listOf(
            Triple("new", "New", Icons.Outlined.AutoAwesome),
            Triple("improved", "Improved", Icons.Outlined.TrendingUp),
            Triple("fixed", "Fixed", Icons.Outlined.CheckCircleOutline),
        )
        for ((key, label, icon) in sections) {
            val entries = notes.optJSONArray(key).objects()
            if (entries.isEmpty()) continue
            item(key) {
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, null, Modifier.size(21.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(label, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                        }
                        for (entry in entries) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(entry.panelText("title"), style = MaterialTheme.typography.titleSmall)
                                val description = entry.panelText("description")
                                if (description.isNotBlank()) Text(
                                    description, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

package chat.supersimple.app.chat

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

private data class ChatEmoji(val glyph: String, val name: String, val tones: List<String> = emptyList()) {
    fun glyphFor(tone: Int): String = tones.getOrNull(tone - 1)?.ifBlank { glyph } ?: glyph
}

@Composable
internal fun ChatEmojiPicker(title: String, dismiss: () -> Unit, pick: (String) -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("chat-emoji", Context.MODE_PRIVATE) }
    val catalog by produceState(FallbackEmoji, context) { value = withContext(Dispatchers.IO) { loadEmoji(context) } }
    val allEmoji = remember(catalog) { catalog.values.flatten() }
    var tone by remember { mutableIntStateOf(preferences.getInt("tone", 0).coerceIn(0, 5)) }
    val recent = remember {
        runCatching {
            val entries = JSONArray(preferences.getString("recent", "[]"))
            List(entries.length()) { entries.getString(it) }
        }.getOrDefault(emptyList())
    }
    var category by remember { mutableStateOf(if (recent.isNotEmpty()) "Recent" else "Smileys & Emotion") }
    var query by remember { mutableStateOf("") }
    var toneMenu by remember { mutableStateOf(false) }
    val results = remember(category, query, catalog) {
        val needle = normalized(query)
        when {
            needle.isNotBlank() -> {
                val words = needle.split(Regex("""\s+"""))
                allEmoji.mapNotNull { emoji ->
                    val name = normalized(emoji.name)
                    val terms = EmojiAliases[emoji.glyph].orEmpty()
                    val matches = when {
                        emoji.glyph == query.trim() || query.trim() in emoji.tones || name == needle -> 3
                        name.startsWith(needle) || terms.split(' ').contains(needle) -> 2
                        words.all { "$name $terms".contains(it) } -> 1
                        else -> 0
                    }
                    if (matches == 0) null else emoji to matches
                }.sortedByDescending { it.second }.take(120).map { it.first }
            }
            category == "Recent" -> recent.mapNotNull { glyph -> allEmoji.firstOrNull { it.glyph == glyph } }
            else -> catalog[category].orEmpty()
        }
    }
    Dialog(onDismissRequest = dismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 5.dp) {
            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    ChatIconButton(Icons.Outlined.Close, "Close emoji picker", dismiss)
                }
                OutlinedTextField(
                    query, { query = it.take(80) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Search emoji") },
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    (if (recent.isNotEmpty()) listOf("Recent") + catalog.keys else catalog.keys.toList()).forEach { name ->
                        FilterChip(
                            selected = category == name && query.isBlank(),
                            onClick = {
                                category = name
                                query = ""
                            },
                            label = {
                                Text(
                                    EmojiCategories[name] ?: name,
                                    Modifier.semantics { contentDescription = name },
                                    fontSize = 18.sp,
                                )
                            },
                        )
                    }
                }
                if (results.isEmpty()) {
                    Text("No matching emoji", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(43.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 224.dp),
                    ) {
                        items(results, key = { it.glyph }) { emoji ->
                            IconButton(
                                onClick = {
                                    val updated = (listOf(emoji.glyph) + recent.filterNot { it == emoji.glyph }).take(24)
                                    preferences.edit().putString("recent", JSONArray(updated).toString()).apply()
                                    pick(emoji.glyphFor(tone))
                                },
                                modifier = Modifier.size(46.dp),
                            ) {
                                Text(
                                    emoji.glyphFor(tone),
                                    Modifier.semantics { contentDescription = emoji.name },
                                    fontSize = 23.sp,
                                )
                            }
                        }
                    }
                }
                Box {
                    TextButton(onClick = { toneMenu = true }) { Text("Skin tone  ${ToneGlyphs[tone]}") }
                    DropdownMenu(toneMenu, { toneMenu = false }) {
                        ToneGlyphs.forEachIndexed { index, glyph ->
                            DropdownMenuItem(
                                text = { Text("$glyph  ${ToneNames[index]}") },
                                onClick = {
                                    tone = index
                                    toneMenu = false
                                    preferences.edit().putInt("tone", index).apply()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun loadEmoji(context: Context): Map<String, List<ChatEmoji>> = runCatching {
    val json = context.assets.open("emoji-catalog.json").bufferedReader().use { JSONObject(it.readText()) }
    val groups = EmojiCategories.keys.filter { json.has(it) }
    groups.associateWith { group ->
        val entries = json.getJSONArray(group)
        List(entries.length()) { index ->
            val item = entries.getJSONArray(index)
            val tones = item.optJSONArray(2)
            ChatEmoji(item.getString(0), item.getString(1), List(tones?.length() ?: 0) { tones!!.optString(it) })
        }.distinctBy { it.glyph }
    }.takeIf { it.isNotEmpty() } ?: FallbackEmoji
}.getOrDefault(FallbackEmoji)

private fun normalized(value: String): String = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
    .replace(Regex("""\p{M}"""), "").replace(Regex("""[-_:]+"""), " ").trim()

private val EmojiCategories = linkedMapOf(
    "Recent" to "🕘", "Smileys & Emotion" to "😀", "People & Body" to "👋", "Animals & Nature" to "🌿",
    "Food & Drink" to "🍎", "Travel & Places" to "🌍", "Activities" to "⚽", "Objects" to "💡",
    "Symbols" to "🔣", "Flags" to "🏳️",
)
private val ToneGlyphs = listOf("👋", "👋🏻", "👋🏼", "👋🏽", "👋🏾", "👋🏿")
private val ToneNames = listOf("Default", "Light", "Medium-light", "Medium", "Medium-dark", "Dark")
private val EmojiAliases = mapOf(
    "👍" to "thumbsup +1 like agree approve", "👎" to "thumbsdown 1 disagree", "😂" to "lol joy laugh",
    "🤣" to "rofl lol laugh", "❤️" to "love heart", "🎉" to "tada celebrate party confetti", "👏" to "applause",
    "🙌" to "hooray praise raised hands", "🙏" to "thanks thank you pray", "✅" to "done yes checkmark",
    "🔥" to "fire hot", "🚀" to "ship launch", "👀" to "look watching", "💯" to "100 perfect",
    "😄" to "happy smile", "😊" to "happy blush", "🤔" to "thinking hmm", "💀" to "skull dead",
    "💩" to "poop", "🤝" to "deal agreement handshake", "👋" to "hi hello goodbye wave", "😭" to "cry sad",
)

private val FallbackEmoji = mapOf(
    "Smileys & Emotion" to listOf(
        ChatEmoji("😀", "grinning face"), ChatEmoji("😊", "smiling face"), ChatEmoji("😂", "tears of joy"),
        ChatEmoji("❤️", "red heart"), ChatEmoji("🤔", "thinking face"), ChatEmoji("🎉", "party popper"),
        ChatEmoji("👀", "eyes"), ChatEmoji("✅", "check mark"), ChatEmoji("🔥", "fire"),
        ChatEmoji("👍", "thumbs up", listOf("👍🏻", "👍🏼", "👍🏽", "👍🏾", "👍🏿")),
        ChatEmoji("🙌", "raising hands", listOf("🙌🏻", "🙌🏼", "🙌🏽", "🙌🏾", "🙌🏿")),
        ChatEmoji("🙏", "folded hands", listOf("🙏🏻", "🙏🏼", "🙏🏽", "🙏🏾", "🙏🏿")),
    ),
)

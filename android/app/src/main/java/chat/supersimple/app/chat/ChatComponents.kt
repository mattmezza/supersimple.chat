package chat.supersimple.app.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val ChatNavy = Color(0xFF14283E)
internal val ChatOnNavy = Color(0xFFF1F6FC)

@Composable
internal fun ChatToolbar(
    onBack: (() -> Unit)? = null,
    dark: Boolean = true,
    title: @Composable RowScope.() -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = if (dark) ChatNavy else colors.surface,
        contentColor = if (dark) ChatOnNavy else colors.onSurface,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                ChatIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onBack)
            }
            Row(
                modifier = Modifier.weight(1f).padding(start = if (onBack == null) 8.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = title,
            )
            actions()
        }
    }
}

@Composable
internal fun ChatIconButton(
    imageVector: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    IconButton(onClick = onClick, modifier = modifier, enabled = enabled) {
        Icon(imageVector, contentDescription = label, modifier = Modifier.size(22.dp))
    }
}

@Composable
internal fun ChatAvatar(
    person: ChatPerson,
    size: Dp = 36.dp,
    showPresence: Boolean = false,
    icon: ImageVector? = null,
    shape: Shape = RoundedCornerShape(9.dp),
) {
    val scheme = MaterialTheme.colorScheme
    val (background, foreground) = when (person.color) {
        "pink" -> Color(0xFFF8DCE9) to Color(0xFF873658)
        "violet" -> Color(0xFFE7DAFA) to Color(0xFF5D3E8F)
        "teal" -> Color(0xFFD0F0EA) to Color(0xFF225F57)
        "peach" -> Color(0xFFF9E0CB) to Color(0xFF784928)
        "blue" -> Color(0xFFDCEAFB) to Color(0xFF2D548D)
        "green" -> Color(0xFFD7F1E1) to Color(0xFF2B6243)
        else -> Color(0xFFE8E2F7) to Color(0xFF51437E)
    }
    Box(Modifier.size(size)) {
        Box(
            modifier = Modifier.matchParentSize().clip(shape).background(background),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(size * 0.55f), tint = foreground)
            } else {
                Text(
                    person.initials.ifBlank { initials(person.name.removeSuffix(" (you)")) },
                    color = foreground,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = (size.value * 0.37f).sp,
                    maxLines = 1,
                )
                if (person.avatarUrl.isNotBlank()) ChatPhoto(person.avatarUrl, Modifier.matchParentSize())
            }
        }
        if (showPresence && person.presence.isNotBlank()) {
            val presence = when (person.presence.lowercase(Locale.ROOT)) {
                "active", "online", "available" -> Color(0xFF2AA676)
                "away", "idle" -> Color(0xFFD79B25)
                "busy", "dnd" -> Color(0xFFDE5E7A)
                else -> scheme.outline
            }
            Box(
                Modifier.align(Alignment.BottomEnd).size(11.dp)
                    .background(presence, CircleShape)
                    .border(2.dp, scheme.surface, CircleShape),
            )
        }
        if (icon == null && person.statusEmoji.isNotBlank()) {
            AvatarStatus(person, Modifier.align(Alignment.BottomStart).offset(x = (-3).dp, y = 2.dp))
        }
    }
}

@Composable
private fun AvatarStatus(person: ChatPerson, modifier: Modifier) {
    if (isStatusActive(person.statusUntil)) {
        val colors = MaterialTheme.colorScheme
        Box(
            modifier.size(18.dp).background(colors.surface, CircleShape).border(1.dp, colors.outlineVariant, CircleShape)
                .clearAndSetSemantics { contentDescription = person.statusText.ifBlank { person.statusEmoji } },
            contentAlignment = Alignment.Center,
        ) {
            Text(person.statusEmoji, color = colors.onSurface, fontSize = 11.sp, lineHeight = 13.sp,
                maxLines = 1, softWrap = false)
        }
    }
}

@Composable
internal fun isStatusActive(expiry: Long): Boolean {
    var visible by remember(expiry) { mutableStateOf(expiry == 0L || expiry > System.currentTimeMillis() / 1000L) }
    if (expiry > 0L && visible) {
        LaunchedEffect(expiry) {
            delay((expiry * 1000L - System.currentTimeMillis()).coerceAtLeast(0L))
            visible = false
        }
    }
    return visible
}

@Composable
internal fun ChatConversationIcon(conversation: ChatConversation, size: Dp = 36.dp) {
    val person = conversation.directPerson
    if (conversation.kind == ChatKind.Direct && person != null) {
        ChatAvatar(person, size, showPresence = true)
        return
    }
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.size(size).background(scheme.primaryContainer, RoundedCornerShape(9.dp)),
        contentAlignment = Alignment.Center,
    ) {
        when (conversation.kind) {
            ChatKind.Channel -> Text(
                "#",
                color = scheme.onPrimaryContainer,
                fontWeight = FontWeight.SemiBold,
                fontSize = (size.value * 0.52f).sp,
            )
            ChatKind.Private -> Icon(Icons.Outlined.Lock, null, Modifier.size(size * 0.52f), scheme.onPrimaryContainer)
            ChatKind.Direct -> Icon(Icons.Outlined.Group, null, Modifier.size(size * 0.58f), scheme.onPrimaryContainer)
        }
    }
}

@Composable
internal fun ChatWorkspaceIcon(workspace: ChatWorkspace, size: Dp = 34.dp) {
    val looksLikeImage = workspace.icon.startsWith("/") || workspace.icon.startsWith("http") ||
        workspace.icon.startsWith("data:image/")
    var failed by remember(workspace.icon) { mutableStateOf(false) }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(9.dp)).background(ChatNavy.copy(red = 0.19f, green = 0.28f, blue = 0.39f)),
        contentAlignment = Alignment.Center,
    ) {
        if (looksLikeImage) {
            ChatPhoto(workspace.icon, Modifier.matchParentSize()) { failed = true }
        }
        if (!looksLikeImage || failed) {
            Text(
                workspace.icon.takeIf { it.isNotBlank() && !looksLikeImage } ?: initials(workspace.name),
                color = ChatOnNavy,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun ChatBadge(count: Int, modifier: Modifier = Modifier) {
    if (count > 0) {
        val colors = MaterialTheme.colorScheme
        Badge(
            modifier = modifier,
            containerColor = colors.primary,
            contentColor = colors.onPrimary,
        ) {
            Text(if (count > 99) "99+" else count.toString())
        }
    }
}

@Composable
internal fun ChatEmpty(
    icon: ImageVector,
    title: String,
    description: String = "",
    actionLabel: String = "",
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier.size(52.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(15.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(26.dp), MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (description.isNotBlank()) {
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (onAction != null) {
            TextButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

private fun initials(name: String): String = name.trim().split(Regex("\\s+")).take(2)
    .mapNotNull { it.codePoints().findFirst().orElse(-1).takeIf { codePoint -> codePoint != -1 } }
    .joinToString("") { String(Character.toChars(it)) }
    .uppercase(Locale.getDefault()).ifBlank { "·" }

internal fun chatTime(seconds: Long, clock: String = "locale"): String {
    val format = when (clock) {
        "12", "24" -> {
            val locale = Locale.getDefault()
            val skeleton = if (clock == "12") "hm" else "Hm"
            SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale)
        }
        else -> DateFormat.getTimeInstance(DateFormat.SHORT)
    }
    return format.format(Date(seconds * 1000))
}

internal fun chatDate(seconds: Long): String =
    DateFormat.getDateInstance(DateFormat.LONG).format(Date(seconds * 1000))

internal fun chatDateTime(seconds: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(seconds * 1000))

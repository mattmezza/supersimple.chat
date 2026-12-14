package chat.supersimple.app.chat

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

internal fun replaceSelection(value: TextFieldValue, insert: String): TextFieldValue {
    val start = value.selection.min
    return TextFieldValue(value.text.replaceRange(start, value.selection.max, insert), TextRange(start + insert.length))
}

internal fun wrapSelection(value: TextFieldValue, before: String, after: String, example: String): TextFieldValue {
    val selected = value.text.substring(value.selection.min, value.selection.max).ifEmpty { example }
    val start = value.selection.min + before.length
    return replaceSelection(value, "$before$selected$after").copy(selection = TextRange(start, start + selected.length))
}

internal fun prefixLines(value: TextFieldValue, prefix: (Int) -> String): TextFieldValue {
    val start = value.text.lastIndexOf('\n', value.selection.min - 1) + 1
    val end = value.selection.max
    val current = value.text.substring(start, end)
    val replacement = current.split('\n').mapIndexed { index, line -> prefix(index) + line }.joinToString("\n")
    return replaceSelection(value.copy(selection = TextRange(start, end)), replacement)
}

internal fun mentionAt(value: TextFieldValue): MatchResult? {
    if (!value.selection.collapsed || value.selection.start == 0) return null
    val before = value.text.take(value.selection.start)
    return MentionQuery.find(before)
}

internal fun preserveMentions(previous: TextFieldValue, next: TextFieldValue): TextFieldValue {
    if (previous.text == next.text) return next
    val before = previous.text
    val after = next.text
    val start = before.commonPrefixWith(after).length
    var oldEnd = before.length
    var newEnd = after.length
    while (oldEnd > start && newEnd > start && before[oldEnd - 1] == after[newEnd - 1]) {
        oldEnd--
        newEnd--
    }
    val touches = MentionPayload.findAll(before).filter { token ->
        token.range.first < oldEnd && token.range.last + 1 > start &&
            (token.range.first < start || token.range.last + 1 > oldEnd)
    }.toList()
    if (touches.isEmpty()) return next
    val replaceFrom = minOf(start, touches.first().range.first)
    val replaceThrough = maxOf(oldEnd, touches.last().range.last + 1)
    return replaceSelection(
        previous.copy(selection = TextRange(replaceFrom, replaceThrough)),
        after.substring(start, newEnd),
    )
}

internal class MentionTransformation(private val highlight: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val tokens = MentionPayload.findAll(text.text).toList()
        if (tokens.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val original = IntArray(text.length + 1)
        val transformed = mutableListOf(0)
        var cursor = 0
        val visible = buildAnnotatedString {
            tokens.forEach { token ->
                val start = token.range.first
                val end = token.range.last + 1
                while (cursor < start) {
                    append(text[cursor])
                    original[++cursor] = length
                    transformed.add(cursor)
                }
                val visibleStart = length
                val label = "@${token.groupValues[1]}"
                withStyle(SpanStyle(color = highlight)) { append(label) }
                for (offset in start + 1 until end) {
                    original[offset] = if (offset - start < (end - start) / 2) visibleStart else length
                }
                for (offset in 1..label.length) {
                    transformed.add(if (offset <= label.length / 2) start else end)
                }
                original[end] = length
                cursor = end
            }
            while (cursor < text.length) {
                append(text[cursor])
                original[++cursor] = length
                transformed.add(cursor)
            }
        }
        return TransformedText(visible, object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = original[offset.coerceIn(original.indices)]
            override fun transformedToOriginal(offset: Int): Int = transformed[offset.coerceIn(transformed.indices)]
        })
    }
}

private val MentionQuery = Regex("""(?<![\p{L}\p{N}_])@[\p{L}\p{N}_.' -]{0,30}$""")

internal fun nextWorkday(): ZonedDateTime {
    var day = LocalDate.now().plusDays(1)
    while (day.dayOfWeek in listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)) day = day.plusDays(1)
    return day.atTime(9, 0).atZone(ZoneId.systemDefault())
}

@Composable
internal fun ChatSchedulePicker(
    initial: Long,
    editing: Boolean,
    dismiss: () -> Unit,
    picked: (Long) -> Unit,
    title: String = if (editing) "Change send time" else "Schedule message",
    description: String = "Your message will send even if you’re offline.",
) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val initialTime = remember(initial) { Instant.ofEpochSecond(initial).atZone(zone) }
    var date by remember { mutableStateOf(initialTime.toLocalDate()) }
    var time by remember { mutableStateOf(initialTime.toLocalTime().withSecond(0).withNano(0)) }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(description)
                TextButton(onClick = {
                    DatePickerDialog(
                        context,
                        { _, year, month, day ->
                            date = LocalDate.of(year, month + 1, day)
                            error = false
                        },
                        date.year, date.monthValue - 1, date.dayOfMonth,
                    ).apply { datePicker.minDate = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli() }.show()
                }) { Text(chatDate(date.atStartOfDay(zone).toEpochSecond())) }
                TextButton(onClick = {
                    TimePickerDialog(
                        context,
                        { _, hour, minute ->
                            time = LocalTime.of(hour, minute)
                            error = false
                        },
                        time.hour, time.minute, android.text.format.DateFormat.is24HourFormat(context),
                    ).show()
                }) { Text(chatTime(date.atTime(time).atZone(zone).toEpochSecond())) }
                if (error) Text("Choose a future date and time.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val instant = date.atTime(time).atZone(zone).toInstant()
                if (!instant.isAfter(Instant.now())) error = true else picked(instant.epochSecond)
            }) { Text(if (editing) "Set time" else "Schedule send") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

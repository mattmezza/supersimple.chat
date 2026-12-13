package chat.supersimple.app.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import chat.supersimple.app.ChatApplication
import chat.supersimple.app.MainActivity
import chat.supersimple.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

internal object ActivityNotifications {
    const val OpenAction = "chat.supersimple.app.OPEN_NOTIFICATION"
    private const val ReplyAction = "chat.supersimple.app.REPLY_NOTIFICATION"
    private const val MarkReadAction = "chat.supersimple.app.READ_NOTIFICATION"
    private const val ReplyKey = "chat-notification-reply"
    private const val Work = "chat-activity-poll"
    private const val Route = "/notifications/activity"
    private const val Notice = 37
    private const val MaxNotices = 24
    private const val TargetStorage = "notificationTargets"
    private const val DirectChannel = "direct-messages"
    private const val GroupChannel = "group-messages"
    private const val MentionChannel = "mentions-and-threads"
    private const val OtherChannel = "chat-activity"
    private val refreshLock = Mutex()
    private val targetLock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tokenFormat = Regex("[0-9a-f]{32}")

    internal data class Target(
        val activity: Long,
        val workspace: Long,
        val conversation: Long,
        val thread: Long,
        val message: Long,
        val token: String,
        val until: Long,
        val reply: Boolean,
    ) {
        val tag get() = "$workspace:$conversation:$thread"

        fun link(origin: String): Uri = Uri.parse(origin).buildUpon()
            .appendQueryParameter("w", workspace.toString())
            .appendQueryParameter("c", conversation.toString())
            .appendQueryParameter("m", message.toString())
            .apply { if (thread > 0) appendQueryParameter("t", thread.toString()) }
            .build()

        fun json() = JSONObject().put("id", activity).put("workspace", workspace)
            .put("conversation", conversation).put("thread", thread).put("message", message)
            .put("token", token).put("until", until).put("reply", reply)

        fun valid(now: Long): Boolean = activity > 0 && workspace > 0 && conversation > 0 && message > 0 &&
            thread >= 0 && tokenFormat.matches(token) && until > now && until - now <= 86400

        companion object {
            fun from(value: JSONObject) = Target(value.optLong("id"), value.optLong("workspace"),
                value.optLong("conversation"), value.optLong("thread"), value.optLong("message"),
                value.optString("token"), value.optLong("until"), value.optBoolean("reply"))
        }
    }

    fun schedule(context: Context, enabled: Boolean) {
        val manager = WorkManager.getInstance(context)
        if (!enabled) {
            manager.cancelUniqueWork(Work)
            return
        }
        createChannels(context)
        UnifiedPushNotifications.createCallChannel(context)
        val request = PeriodicWorkRequestBuilder<ActivityNotificationWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        manager.enqueueUniquePeriodicWork(Work, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun allowed(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED)

    fun dismiss(app: ChatApplication) {
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.id == Notice }.forEach { manager.cancel(it.tag, it.id) }
    }

    private fun now() = System.currentTimeMillis() / 1_000L

    private fun current(app: ChatApplication, api: ChatApi, binding: String?): Boolean =
        app.api.value === api && api.sessionBinding == binding && app.storage.boundTo(api.server, binding)

    private fun noticeEnabled(app: ChatApplication, api: ChatApi, binding: String?): Boolean =
        app.storage.notifications && allowed(app) && current(app, api, binding)

    suspend fun refresh(app: ChatApplication, api: ChatApi) = withContext(Dispatchers.IO) {
        refreshLock.withLock { checkActivity(app, api) }
    }

    private suspend fun checkActivity(app: ChatApplication, api: ChatApi) {
        val binding = api.sessionBinding ?: return
        if (!noticeEnabled(app, api, binding)) return
        val previous = app.storage.get(api.server, "notificationCursor")?.toLongOrNull()?.coerceAtLeast(0)
        val data = try {
            api.get(if (previous == null || app.foreground) Route else "$Route?after=$previous")
        } catch (error: ChatApiException) {
            if (error.status != 404 && error.status != 405) throw error
            legacyActivity(app, api, binding, previous)
            return
        }
        if (!noticeEnabled(app, api, binding)) return
        val latest = data.optLong("latest")
        if (previous != null && latest <= previous) return
        val rows = data.optJSONArray("rows").objects()
        if (!app.storage.saveAccountValue(api.server, binding, "notificationCursor", latest.toString())) return
        if (previous == null || app.foreground || rows.isEmpty()) return
        val groups = rows.mapNotNull { row ->
            val target = Target(row.optLong("id"), row.optLong("workspace_id"), row.optLong("channel_id"),
                row.optLong("thread_id"), row.optLong("message_id"), UUID.randomUUID().toString().replace("-", ""),
                now() + 86400, row.optBoolean("reply"))
            if (target.valid(now()) && target.activity > previous) target to row else null
        }.groupBy { it.first.tag }.values.take(MaxNotices)
        for (group in groups.asReversed()) {
            val latestRow = group.first()
            val target = latestRow.first
            postTarget(app, api, binding, target, group.map { it.second })
        }
    }

    private suspend fun legacyActivity(app: ChatApplication, api: ChatApi, binding: String, previous: Long?) {
        val data = api.get("/activity?data=1&unread=1")
        val latest = data.optLong("latest")
        if (!noticeEnabled(app, api, binding) || (previous != null && latest <= previous)) return
        if (!app.storage.saveAccountValue(api.server, binding, "notificationCursor", latest.toString())) return
        if (previous == null || app.foreground) return
        for ((workspace, list) in data.optJSONArray("rows").objects().filter { it.optLong("id") > previous }
            .groupBy { it.optLong("workspace_id") }) {
            if (workspace <= 0 || !noticeEnabled(app, api, binding)) return
            val me = api.get("/w/$workspace/state?presence=0").optJSONObject("me") ?: continue
            val preference = me.optString("notify", "mentions")
            if (preference == "nothing" || me.optInt("push", 1) == 0 ||
                maxOf(me.optLong("paused_until"), me.optLong("snoozed_until")) > now()) continue
            val row = list.firstOrNull { preference == "all" || it.optInt("reason") > 1 } ?: continue
            val target = Target(row.optLong("id"), workspace, row.optLong("channel_id"), row.optLong("thread_id"),
                row.optLong("message_id"), UUID.randomUUID().toString().replace("-", ""), now() + 86400, false)
            if (!target.valid(now())) continue
            postTarget(app, api, binding, target, emptyList())
        }
    }

    private fun storedTargets(app: ChatApplication, api: ChatApi): JSONObject =
        runCatching { JSONObject(app.storage.get(api.server, TargetStorage).orEmpty()) }.getOrNull() ?: JSONObject()

    private fun saveTargets(app: ChatApplication, api: ChatApi, binding: String, targets: JSONObject): Boolean {
        val keep = targets.keys().asSequence().mapNotNull { key ->
            targets.optJSONObject(key)?.let(Target::from)?.takeIf { it.valid(now()) }
        }.sortedByDescending(Target::activity).take(MaxNotices).toList()
        val clean = JSONObject()
        keep.forEach { clean.put(it.tag, it.json()) }
        return app.storage.saveAccountValue(api.server, binding, TargetStorage, clean.toString())
    }

    private fun postTarget(app: ChatApplication, api: ChatApi, binding: String, target: Target, rows: List<JSONObject>) {
        synchronized(targetLock) {
            val targets = storedTargets(app, api).put(target.tag, target.json())
            if (saveTargets(app, api, binding, targets)) show(app, api, binding, target, rows)
        }
    }

    private fun pending(app: ChatApplication, target: Target, action: String): PendingIntent {
        val data = Uri.Builder().scheme("ssc-notification").authority("actions")
            .appendPath(target.tag).appendPath(target.token).build()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (action == ReplyAction)
            PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE
        return if (action == OpenAction) {
            PendingIntent.getActivity(app, 0, Intent(action, data, app, MainActivity::class.java), flags)
        } else {
            PendingIntent.getBroadcast(app, 0, Intent(action, data, app, NotificationActionReceiver::class.java), flags)
        }
    }

    private fun fromIntent(app: ChatApplication, api: ChatApi, binding: String?, intent: Intent): Target? {
        if (!current(app, api, binding)) return null
        val uri = intent.data ?: return null
        if (uri.scheme != "ssc-notification" || uri.authority != "actions" || uri.pathSegments.size != 2) return null
        val (tag, token) = uri.pathSegments
        val target = storedTargets(app, api).optJSONObject(tag)?.let(Target::from) ?: return null
        return target.takeIf { it.valid(now()) && it.tag == tag && it.token == token }
    }

    fun takeOpen(app: ChatApplication, intent: Intent): Uri? {
        val api = app.api.value
        return if (intent.action == OpenAction) fromIntent(app, api, api.sessionBinding, intent)?.link(api.origin) else null
    }

    private fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(listOf(
            NotificationChannel(DirectChannel, "Direct messages", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(GroupChannel, "Group messages", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(MentionChannel, "Mentions and followed threads", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(OtherChannel, "Other chat activity", NotificationManager.IMPORTANCE_DEFAULT),
        ))
    }

    private fun channel(row: JSONObject?): String = when {
        row?.optString("conversation") == "Group message" -> GroupChannel
        row?.optString("kind") == "dm" -> DirectChannel
        (row?.optInt("reason") ?: 0) > 1 -> MentionChannel
        else -> OtherChannel
    }

    private fun notice(app: ChatApplication, channel: String, target: Target): NotificationCompat.Builder =
        NotificationCompat.Builder(app, channel)
            .setSmallIcon(R.drawable.ic_chat_notification)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(app, channel)
                .setSmallIcon(R.drawable.ic_chat_notification)
                .setContentTitle("Super Simple Chat")
                .setContentText("New chat activity")
                .build())
            .setContentIntent(pending(app, target, OpenAction))
            .setAutoCancel(true)
            .setAllowSystemGeneratedContextualActions(false)
            .setTimeoutAfter(86_400_000L)

    private fun show(app: ChatApplication, api: ChatApi, binding: String, target: Target, rows: List<JSONObject>) {
        val first = rows.firstOrNull()
        createChannels(app)
        val channel = channel(first)
        val conversation = first?.optString("conversation").orEmpty().ifBlank { "New chat activity" }
        val summary = if (rows.size <= 1) "New message" else "${rows.size} new messages"
        val builder = notice(app, channel, target)
            .setContentTitle(conversation).setContentText(summary).setCategory(NotificationCompat.CATEGORY_MESSAGE)
        if (first?.optString("preview").orEmpty().isNotBlank()) {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(conversation)
                .setGroupConversation(first?.optString("conversation") != "Direct message")
            for (row in rows.take(8).asReversed()) {
                val sender = Person.Builder().setName(row.optString("author").ifBlank { "Chat member" }).build()
                style.addMessage(row.optString("preview").ifBlank { "New message" }, row.optLong("created") * 1000L, sender)
            }
            builder.setStyle(style)
        }
        if (rows.isNotEmpty()) {
            if (target.reply) {
                val reply = RemoteInput.Builder(ReplyKey).setLabel("Write a reply").build()
                builder.addAction(NotificationCompat.Action.Builder(0, "Reply", pending(app, target, ReplyAction))
                    .addRemoteInput(reply).setAuthenticationRequired(true).setShowsUserInterface(false)
                    .setAllowGeneratedReplies(false)
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY).build())
            }
            builder.addAction(NotificationCompat.Action.Builder(0, "Mark read", pending(app, target, MarkReadAction))
                .setAuthenticationRequired(true).setShowsUserInterface(false)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ).build())
        }
        if (!app.foreground && noticeEnabled(app, api, binding)) {
            NotificationManagerCompat.from(app).notify(target.tag, Notice, builder.build())
        }
    }

    fun action(app: ChatApplication, intent: Intent, finish: () -> Unit) {
        scope.launch {
            try {
                runAction(app, intent)
            } catch (_: SecurityException) {
                // Android may disable notification delivery while an action is running.
            } finally {
                finish()
            }
        }
    }

    private suspend fun runAction(app: ChatApplication, intent: Intent) {
        val api = app.api.value
        val binding = api.sessionBinding ?: return
        if (!noticeEnabled(app, api, binding)) return
        val target = fromIntent(app, api, binding, intent) ?: return
        val (operation, body) = when (intent.action) {
            MarkReadAction -> "read" to JSONObject()
            ReplyAction -> {
                if (!target.reply) return
                val line = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(ReplyKey)?.toString()?.trim()
                    ?.takeIf { it.isNotEmpty() && it.toByteArray(Charsets.UTF_8).size <= 32_000 } ?: return
                "reply" to JSONObject().put("body", line).put("nonce", target.token)
            }
            else -> return
        }
        val written = withTimeoutOrNull(7_500L) {
            try {
                api.post("$Route/${target.activity}/$operation", body)
                true
            } catch (_: IOException) {
                false
            }
        } ?: false
        synchronized(targetLock) {
            if (!noticeEnabled(app, api, binding) || fromIntent(app, api, binding, intent) != target) return
            val manager = NotificationManagerCompat.from(app)
            if (written) {
                manager.cancel(target.tag, Notice)
                val targets = storedTargets(app, api)
                targets.remove(target.tag)
                saveTargets(app, api, binding, targets)
            } else {
                val message = if (intent.action == ReplyAction) "Couldn’t confirm your reply." else "Could not mark as read."
                manager.notify(target.tag, Notice, notice(app, OtherChannel, target)
                    .setSilent(true).setContentTitle(message).setContentText("Open the conversation to check.").build())
            }
        }
    }
}

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        ActivityNotifications.action(context.applicationContext as ChatApplication, intent, pending::finish)
    }
}

class ActivityNotificationWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as ChatApplication
        return try {
            ActivityNotifications.refresh(app, app.api.value)
            Result.success()
        } catch (error: ChatApiException) {
            if (error.status < 500) Result.success() else Result.retry()
        } catch (_: IOException) {
            Result.retry()
        }
    }
}

package chat.supersimple.app.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object ActivityNotifications {
    private const val Channel = "chat-activity"
    private const val Work = "chat-activity-poll"
    private const val ActivityNotification = 37
    private val refreshLock = Mutex()

    fun schedule(context: Context, enabled: Boolean) {
        val manager = WorkManager.getInstance(context)
        if (!enabled) {
            manager.cancelUniqueWork(Work)
            return
        }
        val request = PeriodicWorkRequestBuilder<ActivityNotificationWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        manager.enqueueUniquePeriodicWork(Work, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun dismiss(app: ChatApplication) {
        NotificationManagerCompat.from(app).cancel(ActivityNotification)
    }

    suspend fun refresh(app: ChatApplication, api: ChatApi) = withContext(Dispatchers.IO) {
        refreshLock.withLock { checkActivity(app, api) }
    }

    private suspend fun checkActivity(app: ChatApplication, api: ChatApi) {
        val binding = api.sessionBinding ?: return
        fun sameSession() = app.api.value === api && api.sessionBinding == binding && app.storage.boundTo(api.server, binding)
        if (!app.storage.notifications || !allowed(app) || !sameSession()) return
        val activity = api.get("/activity?data=1&unread=1")
        if (!sameSession()) return
        val latest = activity.optLong("latest")
        val previous = app.storage.get(api.server, "notificationCursor")?.toLongOrNull()
        if (previous == null || app.foreground || activity.optLong("snoozed_until") > System.currentTimeMillis() / 1_000L) {
            if (latest > (previous ?: -1)) app.storage.saveAccountValue(api.server, binding, "notificationCursor", latest.toString())
            return
        }
        if (latest <= previous) return
        val me = api.get("/state").optJSONObject("me") ?: return
        if (!sameSession() || !app.storage.notifications) return
        if (!app.storage.saveAccountValue(api.server, binding, "notificationCursor", latest.toString())) return
        val preference = me.text("notify", "mentions")
        if (preference == "nothing" || me.optLong("paused_until") > System.currentTimeMillis() / 1_000L) return
        val rows = activity.optJSONArray("rows").objects().filter {
            it.optLong("id") > previous && (it.optInt("reason") > 1 || preference == "all")
        }
        if (rows.isEmpty()) return
        val row = rows.first()
        val workspace = row.optLong("workspace_id")
        val channel = row.optLong("channel_id")
        val thread = row.optLong("thread_id")
        val message = row.optLong("message_id")
        val link = Uri.parse(api.origin).buildUpon().appendQueryParameter("w", workspace.toString())
            .appendQueryParameter("c", channel.toString()).appendQueryParameter("t", thread.toString())
            .appendQueryParameter("m", message.toString()).build()
        val open = Intent(Intent.ACTION_VIEW, link, app, MainActivity::class.java)
        val target = PendingIntent.getActivity(app, 36, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(Channel, "Chat activity", NotificationManager.IMPORTANCE_DEFAULT))
        val title = if (rows.size == 1) "New chat activity" else "${rows.size} new chat updates"
        val notice = NotificationCompat.Builder(app, Channel)
            .setSmallIcon(R.drawable.ic_chat_notification)
            .setContentTitle(title)
            .setContentText("Tap to open Super Simple Chat.")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(target)
            .setAutoCancel(true)
            .build()
        if (!app.foreground && allowed(app) && sameSession()) NotificationManagerCompat.from(app).notify(ActivityNotification, notice)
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

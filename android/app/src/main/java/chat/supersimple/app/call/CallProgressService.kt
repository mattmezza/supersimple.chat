package chat.supersimple.app.call

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import chat.supersimple.app.MainActivity
import chat.supersimple.app.R

internal const val RETURN_TO_CALL = "chat.supersimple.app.RETURN_TO_CALL"

/** Owns the foreground lifetime of an active call's audio. */
class CallProgressService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val call = active
        if (intent == null || call == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent.getStringExtra(Instance) != call.instance) return START_NOT_STICKY
        if (intent.action == HangUp) {
            call.hangUp()
            return START_NOT_STICKY
        }
        val manager = checkNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(Channel, "Ongoing calls", NotificationManager.IMPORTANCE_LOW))
        val open = Intent(this, MainActivity::class.java).setAction(RETURN_TO_CALL)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val hangup = Intent(this, CallProgressService::class.java).setAction(HangUp)
            .setData(Uri.fromParts("ssc-call", call.instance, null)).putExtra(Instance, call.instance)
        val pendingFlags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val notification = NotificationCompat.Builder(this, Channel)
            .setSmallIcon(R.drawable.ic_chat_notification)
            .setContentTitle(call.title)
            .setContentText("Call in progress")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(PendingIntent.getActivity(this, 6101, open, pendingFlags))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Hang up", PendingIntent.getService(this, 6102, hangup, pendingFlags))
            .build()
        val playback = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        val microphone = if (Build.VERSION.SDK_INT >= 30 && call.microphone) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        try {
            ServiceCompat.startForeground(this, 6100, notification, playback or microphone)
        } catch (_: SecurityException) {
            // The user can revoke microphone permission while Android starts the service.
            ServiceCompat.startForeground(this, 6100, notification, playback)
        }
        return START_NOT_STICKY
    }

    private data class ActiveCall(val instance: String, val title: String, val microphone: Boolean, val hangUp: () -> Unit)

    internal companion object {
        private const val Channel = "ongoing-call"
        private const val HangUp = "chat.supersimple.app.HANG_UP_CALL"
        private const val Instance = "call_instance"
        private var active: ActiveCall? = null

        fun update(context: Context, instance: String, title: String, microphone: Boolean, hangUp: () -> Unit): Boolean {
            val previous = active
            if (previous?.instance == instance && previous.microphone == microphone) return true
            active = ActiveCall(instance, title, microphone, hangUp)
            val intent = Intent(context, CallProgressService::class.java).putExtra(Instance, instance)
            return try {
                context.startService(intent)
                true
            } catch (_: IllegalStateException) {
                active = previous
                false
            } catch (_: SecurityException) {
                active = previous
                false
            }
        }

        fun stop(context: Context, instance: String?) {
            val current = active ?: return
            if (current.instance != instance) return
            active = null
            context.stopService(Intent(context, CallProgressService::class.java))
        }
    }
}

package chat.supersimple.app.data

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import chat.supersimple.app.ChatApplication
import chat.supersimple.app.MainActivity
import chat.supersimple.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage
import java.io.IOException
import java.util.UUID

internal enum class PushStatus {
    OFF, UNAVAILABLE, NO_DISTRIBUTOR, CHOOSE_DISTRIBUTOR, REGISTERING, ACTIVE, FAILED,
}

internal object UnifiedPushNotifications {
    const val AnswerCallAction = "chat.supersimple.app.ANSWER_PUSH_CALL"
    const val DeclineCallAction = "chat.supersimple.app.DECLINE_PUSH_CALL"
    private const val AnswerToken = "call.answer.token"
    private const val Preferences = "unified-push"
    private const val CallChannel = "incoming-calls"
    private const val CallNotification = 38
    private const val PushRoute = "/notifications/push"
    private const val CallbackTimeout = 4_300L
    private val identifier = Regex("[0-9a-f]{32}")
    private val vapid = Regex("[A-Za-z0-9_-]{87}")
    private val registrationLock = Mutex()
    private val callLock = Mutex()
    private val actionLock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableStatus = MutableStateFlow(PushStatus.OFF)
    val status = mutableStatus.asStateFlow()

    private data class Registration(
        val origin: String,
        val user: Long,
        val session: String,
        val instance: String,
        val distributor: String,
    )

    internal data class CallInvite(val workspace: Long, val channel: Long, val room: String, val expires: Long) {
        fun valid(now: Long): Boolean = workspace > 0 && channel > 0 && identifier.matches(room) &&
            expires > now && expires - now <= 50
    }

    private fun prefs(app: ChatApplication) = app.getSharedPreferences(Preferences, Context.MODE_PRIVATE)
    private fun token() = UUID.randomUUID().toString().replace("-", "")
    private fun now() = System.currentTimeMillis() / 1_000L
    private fun canNotify(app: ChatApplication) = app.storage.notifications && ActivityNotifications.allowed(app)

    fun createCallChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CallChannel, "Incoming calls", NotificationManager.IMPORTANCE_HIGH)
                .apply {
                    setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
                })
    }

    private fun registration(app: ChatApplication): Registration? {
        val settings = prefs(app)
        val instance = settings.getString("instance", null) ?: return null
        return Registration(
            settings.getString("origin", null) ?: return null,
            settings.getLong("user", 0),
            settings.getString("session", null) ?: return null,
            instance,
            settings.getString("distributor", null) ?: return null,
        )
    }

    private fun matches(app: ChatApplication, api: ChatApi, current: Registration): Boolean =
        app.api.value === api && api.origin == current.origin && api.sessionBinding == current.session &&
            app.storage.boundTo(api.server, current.session) && registration(app) == current

    suspend fun sync(app: ChatApplication, api: ChatApi, userId: Long, enabled: Boolean) =
        withContext(Dispatchers.IO) {
            registrationLock.withLock {
                if (app.api.value !== api) return@withLock
                val session = api.sessionBinding
                if (!enabled || !canNotify(app) || session == null || userId <= 0) {
                    removeRegistration(app, api)
                    ActivityNotifications.dismiss(app)
                    mutableStatus.value = PushStatus.OFF
                    return@withLock
                }
                val configured = try {
                    withTimeoutOrNull(CallbackTimeout) { api.get(PushRoute) }
                } catch (_: IOException) {
                    null
                }
                if (app.api.value !== api || api.sessionBinding != session) return@withLock
                if (configured == null) {
                    if (mutableStatus.value != PushStatus.ACTIVE) mutableStatus.value = PushStatus.FAILED
                    return@withLock
                }
                val key = configured.optString("key")
                if (!configured.optBoolean("unified_push") || !vapid.matches(key)) {
                    removeRegistration(app, api)
                    mutableStatus.value = PushStatus.UNAVAILABLE
                    return@withLock
                }

                val distributors = UnifiedPush.getDistributors(app)
                val preferred = distributors.filterNot { it == app.packageName }.ifEmpty { distributors }
                val distributor = UnifiedPush.getSavedDistributor(app)?.takeIf { it in distributors }
                    ?: preferred.singleOrNull()
                if (distributor == null) {
                    removeRegistration(app, api)
                    mutableStatus.value = if (distributors.isEmpty()) PushStatus.NO_DISTRIBUTOR
                    else PushStatus.CHOOSE_DISTRIBUTOR
                    return@withLock
                }
                val previous = registration(app)
                val current = if (previous?.origin == api.origin && previous.user == userId && previous.session == session &&
                    previous.distributor == distributor && prefs(app).getString("key", null) == key) {
                    previous
                } else {
                    removeRegistration(app, api)
                    Registration(api.origin, userId, session, token(), distributor).also {
                        prefs(app).edit().putString("origin", it.origin).putLong("user", it.user)
                            .putString("session", it.session).putString("instance", it.instance).putString("distributor", it.distributor)
                            .putString("key", key).apply()
                    }
                }
                if (!matches(app, api, current) || !canNotify(app)) return@withLock
                mutableStatus.value = if (prefs(app).getBoolean("registered", false)) PushStatus.ACTIVE
                else PushStatus.REGISTERING
                UnifiedPush.saveDistributor(app, distributor)
                UnifiedPush.register(app, current.instance, "Super Simple Chat", key)
            }
        }

    fun pick(activity: Activity, api: ChatApi, userId: Long) {
        val app = activity.application as ChatApplication
        if (app.api.value !== api || !canNotify(app) || !api.hasSession || userId <= 0) return
        if (UnifiedPush.getDistributors(app).isEmpty()) {
            mutableStatus.value = PushStatus.NO_DISTRIBUTOR
            return
        }
        UnifiedPush.tryPickDistributor(activity) { picked ->
            if (picked) scope.launch { sync(app, api, userId, true) }
        }
    }

    suspend fun unregister(app: ChatApplication, api: ChatApi) = withContext(Dispatchers.IO) {
        registrationLock.withLock {
            if (app.api.value !== api) return@withLock
            removeRegistration(app, api)
            ActivityNotifications.dismiss(app)
            mutableStatus.value = PushStatus.OFF
        }
    }

    private suspend fun removeRegistration(app: ChatApplication, api: ChatApi) {
        val saved = registration(app) ?: return
        synchronized(actionLock) {
            prefs(app).edit().clear().apply()
            val manager = app.getSystemService(NotificationManager::class.java)
            manager.activeNotifications.filter { it.id == CallNotification }.forEach { manager.cancel(it.tag, it.id) }
        }
        UnifiedPush.unregister(app, saved.instance)
        if (saved.origin == api.origin && api.hasSession) {
            try {
                withTimeoutOrNull(2_500L) {
                    api.post(PushRoute, JSONObject().put("instance", saved.instance).put("remove", true))
                }
            } catch (_: IOException) {
                // The connector has already dropped this installation, including its decryption key.
            }
        }
    }

    fun onEndpoint(app: ChatApplication, endpoint: PushEndpoint, instance: String) = inCallback(app) {
        if (endpoint.temporary || !endpoint.url.startsWith("https://")) return@inCallback
        val keys = endpoint.pubKeySet ?: return@inCallback
        registrationLock.withLock {
            val current = registration(app)?.takeIf { it.instance == instance } ?: return@withLock
            val api = app.api.value
            if (!matches(app, api, current) || !canNotify(app)) return@withLock
            try {
                val me = api.get("/state").optJSONObject("me")
                if (me?.optLong("id") != current.user || !matches(app, api, current)) return@withLock
                api.post(PushRoute, JSONObject().put("instance", instance).put("endpoint", endpoint.url)
                    .put("keys", JSONObject().put("p256dh", keys.pubKey).put("auth", keys.auth)))
                if (!matches(app, api, current)) return@withLock
                prefs(app).edit().putBoolean("registered", true).apply()
                mutableStatus.value = PushStatus.ACTIVE
            } catch (_: IOException) {
                if (matches(app, api, current)) mutableStatus.value = PushStatus.FAILED
            }
        }
    }

    fun onUnavailable(app: ChatApplication, instance: String, remove: Boolean) = inCallback(app) {
        registrationLock.withLock {
            if (registration(app)?.instance != instance) return@withLock
            if (remove) removeRegistration(app, app.api.value)
            prefs(app).edit().remove("registered").apply()
            mutableStatus.value = PushStatus.FAILED
        }
    }

    fun onMessage(app: ChatApplication, message: PushMessage, instance: String) {
        if (!message.decrypted || message.content.size !in 2..1400) return
        val notice = try {
            JSONObject(message.content.decodeToString())
        } catch (_: JSONException) {
            return
        }
        val current = registration(app)?.takeIf { it.instance == instance } ?: return
        val api = app.api.value
        if (!matches(app, api, current) || !canNotify(app)) return
        when (notice.optString("kind")) {
            "call", "call_cancel" -> {
                val invite = CallInvite(notice.optLong("workspace"), notice.optLong("channel"),
                    notice.optString("room"), notice.optLong("expires"))
                if (!invite.valid(now())) return
                if (notice.optString("kind") == "call") {
                    if (app.foreground) return
                    enqueueCallBackup(app, invite, instance)
                    inCallback(app) { notifyCall(app, api, current, invite) }
                } else {
                    cancelCall(app, api, current, invite)
                }
            }
            "activity" -> inCallback(app) { ActivityNotifications.refresh(app, api) }
        }
    }

    private fun enqueueCallBackup(app: ChatApplication, invite: CallInvite, instance: String) {
        val request = OneTimeWorkRequestBuilder<IncomingPushCallWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf("workspace" to invite.workspace, "channel" to invite.channel,
                "room" to invite.room, "expires" to invite.expires, "instance" to instance))
        if (Build.VERSION.SDK_INT >= 31) request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        WorkManager.getInstance(app).enqueueUniqueWork("incoming-push-${invite.room}", ExistingWorkPolicy.KEEP, request.build())
    }

    suspend fun retryCall(app: ChatApplication, work: Data) {
        val instance = work.getString("instance") ?: return
        val invite = CallInvite(work.getLong("workspace", 0), work.getLong("channel", 0),
            work.getString("room").orEmpty(), work.getLong("expires", 0))
        if (!invite.valid(now())) return
        val current = registration(app)?.takeIf { it.instance == instance } ?: return
        val api = app.api.value
        if (matches(app, api, current) && canNotify(app))
            withTimeoutOrNull(8_000L) { notifyCall(app, api, current, invite) }
    }

    private suspend fun fetchCall(api: ChatApi, current: Registration, invite: CallInvite): JSONObject? {
        val state = api.get("/w/${invite.workspace}/state?presence=0")
        if (state.optJSONObject("me")?.optLong("id") != current.user) return null
        return state.optJSONArray("incoming_calls").objects().firstOrNull {
            it.optString("room") == invite.room && it.optLong("channel") == invite.channel &&
                it.optLong("expires") == invite.expires && invite.valid(now())
        }
    }

    private suspend fun notifyCall(app: ChatApplication, api: ChatApi, current: Registration, invite: CallInvite) {
        if (app.foreground) return
        callLock.withLock {
            if (!invite.valid(now()) || !matches(app, api, current) || hasCallProof(app, invite)) return@withLock
            val manager = app.getSystemService(NotificationManager::class.java)
            if (manager.activeNotifications.any { it.tag == invite.room && it.id == CallNotification }) return@withLock
            val entry = fetchCall(api, current, invite) ?: return@withLock
            val localRemaining = invite.expires - now()
            val remaining = minOf(localRemaining, entry.optLong("remaining", localRemaining), 45L)
            if (remaining <= 0 || app.foreground || !matches(app, api, current) || !canNotify(app)) return@withLock
            val base = Uri.parse(api.origin).buildUpon().appendQueryParameter("w", invite.workspace.toString())
                .appendQueryParameter("c", invite.channel.toString()).build()
            val link = base.buildUpon().appendQueryParameter("call", invite.room).build()
            val answerToken = token()
            val answer = PendingIntent.getActivity(app, 0,
                Intent(AnswerCallAction, link, app, MainActivity::class.java).putExtra(AnswerToken, answerToken),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val decline = PendingIntent.getBroadcast(app, 0,
                Intent(DeclineCallAction, link, app, DeclinePushCallReceiver::class.java)
                    .putExtra(AnswerToken, answerToken), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val open = PendingIntent.getActivity(app, 0, Intent(Intent.ACTION_VIEW, base, app, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            createCallChannel(app)
            val caller = entry.optString("name").ifBlank { "Super Simple Chat" }
            val mode = if (entry.optString("mode") == "video") "video" else "voice"
            val conversation = if (entry.optInt("group_dm") == 1) "group " else ""
            // A background invitation precedes the foreground service for the joined call.
            val notice = NotificationCompat.Builder(app, CallChannel)
                .setSmallIcon(R.drawable.ic_chat_notification)
                .setContentTitle(caller)
                .setContentText("Incoming ${conversation}$mode call")
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(open)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Decline", decline)
                .addAction(android.R.drawable.sym_action_call, "Answer", answer)
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(NotificationCompat.Builder(app, CallChannel)
                    .setSmallIcon(R.drawable.ic_chat_notification)
                    .setContentTitle("Incoming Super Simple Chat call")
                    .build())
                .setSilent(entry.optString("call_sound") == "off")
                .setOnlyAlertOnce(true)
                .setTimeoutAfter(remaining * 1_000)
                .build()
            synchronized(actionLock) {
                if (!matches(app, api, current) || !invite.valid(now()) || !canNotify(app) || hasCallProof(app, invite))
                    return@withLock
                // A live token suppresses duplicate alerts, including after the notification is dismissed.
                NotificationManagerCompat.from(app).notify(invite.room, CallNotification, notice)
                saveCallProof(app, invite, "${current.instance}:$answerToken")
            }
        }
    }

    private fun hasCallProof(app: ChatApplication, invite: CallInvite): Boolean =
        prefs(app).getString("answer:${invite.room}", null) != null

    private fun saveCallProof(app: ChatApplication, invite: CallInvite, proof: String) {
        val settings = prefs(app)
        val editor = settings.edit()
        settings.all.forEach { (key, value) ->
            if (key.startsWith("answer:") && (value as? String)?.substringBefore(':')?.toLongOrNull()
                    ?.let { it <= now() } != false) editor.remove(key)
        }
        editor.putString("answer:${invite.room}", "${invite.expires}:$proof").apply()
    }

    private fun cancelCall(app: ChatApplication, api: ChatApi, current: Registration, invite: CallInvite) {
        synchronized(actionLock) {
            if (matches(app, api, current) && invite.valid(now())) {
                // The cancel can arrive before the initial invitation on another delivery path.
                saveCallProof(app, invite, "cancelled")
                dismissCall(app, invite.room)
            }
        }
    }

    fun takeAnswer(app: ChatApplication, intent: Intent): Uri? =
        takeAction(app, intent, AnswerCallAction)?.first

    private fun takeAction(app: ChatApplication, intent: Intent, action: String): Pair<Uri, CallInvite>? {
        if (intent.action != action || !canNotify(app)) return null
        val api = app.api.value
        val current = registration(app) ?: return null
        if (!matches(app, api, current)) return null
        val link = intent.data?.takeIf { it.isHierarchical } ?: return null
        val presented = intent.getStringExtra(AnswerToken)?.takeIf(identifier::matches) ?: return null
        val room = link.getQueryParameter("call")?.takeIf(identifier::matches) ?: return null
        val workspace = link.getQueryParameter("w")?.toLongOrNull() ?: return null
        val channel = link.getQueryParameter("c")?.toLongOrNull() ?: return null
        val invite = synchronized(actionLock) {
            val proof = prefs(app).getString("answer:$room", null) ?: return null
            val expires = proof.substringBefore(':').toLongOrNull() ?: return null
            val candidate = CallInvite(workspace, channel, room, expires)
            val expected = Uri.parse(api.origin).buildUpon().appendQueryParameter("w", workspace.toString())
                .appendQueryParameter("c", channel.toString()).appendQueryParameter("call", room).build()
            if (link != expected || !candidate.valid(now()) || proof != "$expires:${current.instance}:$presented") return null
            saveCallProof(app, candidate, "consumed")
            candidate
        }
        dismissCall(app, room)
        return link to invite
    }

    fun dismissCall(app: ChatApplication, room: String) {
        if (identifier.matches(room)) NotificationManagerCompat.from(app).cancel(room, CallNotification)
    }

    fun decline(app: ChatApplication, intent: Intent, finished: () -> Unit) {
        val invite = takeAction(app, intent, DeclineCallAction)?.second
        if (invite == null) {
            finished()
            return
        }
        val api = app.api.value
        val current = registration(app)
        inCallback(app, finished) {
            if (current != null && matches(app, api, current) && fetchCall(api, current, invite) != null &&
                matches(app, api, current)) {
                api.post("/w/${invite.workspace}/c/${invite.channel}/meeting/decline", JSONObject().put("room", invite.room))
            }
        }
    }

    private fun inCallback(app: ChatApplication, finished: () -> Unit = {}, work: suspend () -> Unit) {
        // The connector binds the service briefly. End the request before that window closes.
        val lock = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
            "${app.packageName}:notifications").apply { acquire(5_000L) }
        scope.launch {
            try {
                withTimeoutOrNull(CallbackTimeout) { work() }
            } catch (_: IOException) {
                // The periodic activity worker still catches up after connectivity returns.
            } catch (_: SecurityException) {
                // Notification permission may have changed since the callback arrived.
            } finally {
                if (lock.isHeld) lock.release()
                finished()
            }
        }
    }
}

class ChatPushService : PushService() {
    private val app get() = application as ChatApplication

    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) =
        UnifiedPushNotifications.onEndpoint(app, endpoint, instance)

    override fun onMessage(message: PushMessage, instance: String) =
        UnifiedPushNotifications.onMessage(app, message, instance)

    override fun onRegistrationFailed(reason: FailedReason, instance: String) =
        UnifiedPushNotifications.onUnavailable(app, instance, remove = false)

    override fun onUnregistered(instance: String) = UnifiedPushNotifications.onUnavailable(app, instance, remove = true)

    override fun onTempUnavailable(instance: String) = UnifiedPushNotifications.onUnavailable(app, instance, remove = false)
}

class DeclinePushCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        UnifiedPushNotifications.decline(context.applicationContext as ChatApplication, intent, pending::finish)
    }
}

class IncomingPushCallWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as ChatApplication
        try {
            UnifiedPushNotifications.retryCall(app, inputData)
        } catch (_: IOException) {
            // The short invitation window supersedes WorkManager's normal retry schedule.
        } catch (_: SecurityException) {
            // Notification permission may have changed since the push was received.
        }
        return Result.success()
    }
}

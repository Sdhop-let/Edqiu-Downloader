package com.ed.edqiu.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.ed.edqiu.BuildConfig
import com.ed.edqiu.R
import com.ed.edqiu.data.preferences.ProxyPreferences
import com.ed.edqiu.data.xapi.XApiClient
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** FCM carries only this allow-listed invalidation event, never remote configuration values. */
internal data class CloudControlPushEvent(val revision: String?)

internal object CloudControlPushPolicy {
    const val EVENT_TYPE = "author_cloud_control_invalidated"
    private val revisionPattern = Regex("^[0-9a-fA-F]{7,40}$")

    fun parse(data: Map<String, String>): CloudControlPushEvent? {
        if (data["type"] != EVENT_TYPE) return null
        val revision = data["revision"]?.takeIf(revisionPattern::matches) ?: return null
        return CloudControlPushEvent(revision)
    }
}

/**
 * FCM topic client and local system notification channel for author-controlled config updates.
 * Firebase client IDs are public app configuration; server credentials must remain in GitHub/GCP.
 */
object AuthorCloudControlPush {
    const val TOPIC = "author-cloud-control-v1"
    const val CHANNEL_ID = "author_cloud_control_updates"
    private const val NOTIFICATION_ID = 0xC10D

    fun initialize(context: Context) {
        val appContext = context.applicationContext
        ensureNotificationChannel(appContext)
        val firebaseApp = firebaseApp(appContext) ?: run {
            android.util.Log.i("CloudControlPush", "FCM client config absent; cloud-control polling remains enabled")
            return
        }
        subscribe()
    }

    fun subscribe(context: Context) {
        if (firebaseApp(context.applicationContext) == null) return
        subscribe()
    }

    private fun subscribe() {
        FirebaseMessaging.getInstance().subscribeToTopic(TOPIC)
            .addOnFailureListener { android.util.Log.w("CloudControlPush", "FCM topic subscription failed", it) }
    }

    private fun firebaseApp(context: Context): FirebaseApp? {
        runCatching { FirebaseApp.getInstance() }.getOrNull()?.let { return it }
        val values = listOf(
            BuildConfig.FIREBASE_API_KEY,
            BuildConfig.FIREBASE_APP_ID,
            BuildConfig.FIREBASE_PROJECT_ID,
            BuildConfig.FIREBASE_SENDER_ID,
        )
        if (values.any(String::isBlank)) return null
        return runCatching {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApiKey(BuildConfig.FIREBASE_API_KEY)
                    .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                    .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                    .setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID)
                    .build(),
            )
        }.onFailure { android.util.Log.e("CloudControlPush", "Firebase app initialization failed", it) }
            .getOrNull()
    }

    internal fun handleInvalidation(context: Context, event: CloudControlPushEvent) {
        val appContext = context.applicationContext
        ensureNotificationChannel(appContext)
        showNotification(appContext, "收到云控更新，正在拉取最新配置${event.revision?.take(8)?.let { "（$it）" }.orEmpty()}")
        val request = OneTimeWorkRequestBuilder<CloudControlRefreshWorker>()
            .setInputData(workDataOf(CloudControlRefreshWorker.KEY_REVISION to event.revision))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            CloudControlRefreshWorker.WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "作者云控更新", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "作者发布新的云控配置并已同步到本机时提醒"
            },
        )
    }

    internal fun showNotification(context: Context, text: String) {
        ensureNotificationChannel(context)
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val pendingIntent = launchIntent?.let {
            PendingIntent.getActivity(
                context,
                0xC10D,
                it.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_cloud_control)
            .setContentTitle("作者云控配置")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (security: SecurityException) {
            // Notification permission can be revoked after the check; cloud refresh itself still succeeds.
            android.util.Log.i("CloudControlPush", "Notification not shown (permission revoked)", security)
        }
    }
}

/** Receives a data-only FCM invalidation hint, then fetches signed-off public config from GitHub. */
class AuthorCloudControlMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        // Never log or transmit this device token to the author; FCM topic membership is managed by Firebase.
        AuthorCloudControlPush.subscribe(applicationContext)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val event = CloudControlPushPolicy.parse(message.data) ?: return
        AuthorCloudControlPush.handleInvalidation(applicationContext, event)
    }

    override fun onDeletedMessages() {
        // FCM may coalesce/drop pending hints; refresh the current authoritative config, not a stale payload.
        AuthorCloudControlPush.handleInvalidation(applicationContext, CloudControlPushEvent(null))
    }
}

class CloudControlRefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val revision = inputData.getString(KEY_REVISION).orEmpty().take(8)
        return try {
            XApiClient.init(applicationContext)
            val refreshed = withContext(Dispatchers.IO) {
                val proxyUrl = ProxyPreferences(applicationContext).getProxySettings().toProxyUrl()
                XApiClient.refreshCloudControlsNow(proxyUrl)
            }
            if (!refreshed.anyUpdated) {
                AuthorCloudControlPush.showNotification(applicationContext, "收到配置变更通知，但网络拉取失败；稍后将自动重试")
                Result.retry()
            } else {
                val text = when {
                    refreshed.manifestUpdated && refreshed.cloudConfigUpdated -> "云控配置已实时同步（${revision.ifBlank { "最新" }}）"
                    else -> "云控部分配置已同步；失败文件会继续重试（${revision.ifBlank { "最新" }}）"
                }
                AuthorCloudControlPush.showNotification(applicationContext, text)
                if (refreshed.manifestUpdated && refreshed.cloudConfigUpdated) Result.success() else Result.retry()
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("CloudControlPush", "Push-triggered cloud refresh failed", error)
            AuthorCloudControlPush.showNotification(applicationContext, "云控更新通知已收到，当前网络不可用；稍后将重试")
            Result.retry()
        }
    }

    companion object {
        const val WORK_NAME = "author_cloud_control_refresh"
        const val KEY_REVISION = "revision"
    }
}

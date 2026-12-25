package dev.jacedeb.jaceos

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * About once a day, on Wi-Fi, Jace looks for updates of the Jace apps on this phone and shows a
 * notification when there are new ones. It only tells you: updating is up to you (tap it, or
 * Update all), and each version is only announced once.
 */
class UpdateCheck(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val apps = try {
            AppCatalog(applicationContext).load()
        } catch (e: Exception) {
            return Result.retry()
        }
        notify(applicationContext, apps.filter { it.updateAvailable })
        return Result.success()
    }

    companion object {
        private const val WORK = "update-check"
        private const val CHANNEL = "updates"
        private const val NOTIFICATION = 1

        /** Starts the daily check (keeps the one already scheduled). */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<UpdateCheck>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Debug builds: one check right now (adb shell am start -n dev.jacedeb.jaceos/.MainActivity --ez check_updates_now true). */
        fun runNow(context: Context) {
            WorkManager.getInstance(context).enqueue(androidx.work.OneTimeWorkRequestBuilder<UpdateCheck>().build())
        }

        /** A notification for [updates] not announced before; clears it when there are none. */
        fun notify(context: Context, updates: List<JaceApp>) {
            val nm = context.getSystemService(NotificationManager::class.java)
            val prefs = context.getSharedPreferences("update-check", Context.MODE_PRIVATE)
            if (updates.isEmpty()) {
                nm.cancel(NOTIFICATION)
                prefs.edit().remove("announced").apply()
                return
            }
            val key = updates.map { "${it.name}=${it.release?.version}" }.sorted().joinToString(";")
            if (key == prefs.getString("announced", null)) return
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return

            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "When a Jace app on this phone has a new version"
                }
            )
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val title = if (updates.size == 1) "${updates[0].name} ${updates[0].release?.version} is out"
                        else "${updates.size} Jace app updates"
            val text = updates.joinToString(", ") { "${it.name} ${it.installedVersion} → ${it.release?.version}" }
            val n = android.app.Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_update)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(android.app.Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIFICATION, n)
            prefs.edit().putString("announced", key).apply()
        }
    }
}

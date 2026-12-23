package com.example.resourcesearch

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class SearchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val keywords = Store.getKeywords(ctx)
        val type = Store.getAutoType(ctx)
        if (keywords.isBlank()) return Result.success()

        val all = mutableListOf<ResourceItem>()
        keywords.split(",", "，", "\n")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .forEach { kw ->
                all.addAll(Aggregator.search(ctx, kw, type))
            }

        val result = Store.addOrUpdateFavorites(ctx, all)
        if (result.added > 0 || result.updated > 0) {
            sendNotification(ctx, result)
        }
        return Result.success()
    }

    private fun sendNotification(ctx: Context, res: SyncResult) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return

        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                android.app.NotificationChannel(
                    "search",
                    "资源自动发现",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }

        val intent = Intent(ctx, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            ctx, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val n = NotificationCompat.Builder(ctx, "search")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("每日资源任务完成")
            .setContentText("新增 ${res.added} 条，更新 ${res.updated} 条，共 ${res.total} 条")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()

        nm.notify(1001, n)
    }
}

class DailyAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "alarm_resource_search",
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<SearchWorker>().build()
        )
        AlarmHelper.scheduleNextDaily(context)
    }
}

object AlarmHelper {
    private const val REQ_CODE = 2001

    fun scheduleDaily(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        val req = PeriodicWorkRequestBuilder<SearchWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(1, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(
            "daily_resource_search",
            ExistingPeriodicWorkPolicy.UPDATE,
            req
        )
        scheduleNextDaily(ctx)
    }

    fun scheduleNextDaily(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(ctx, DailyAlarmReceiver::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx,
            REQ_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAt = System.currentTimeMillis() + 24 * 60 * 60 * 1000L
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } catch (_: Exception) {}
    }
}

package com.dat.danthings

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

object Notifier {
    private const val CHANNEL = "updates"

    fun createChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Cập nhật app", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    fun notifyUpdate(ctx: Context, info: Updater.Info) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        // Mỗi phiên bản chỉ báo 1 lần
        val prefs = ctx.getSharedPreferences("updater", Context.MODE_PRIVATE)
        if (prefs.getInt("notified_code", 0) >= info.versionCode) return
        prefs.edit().putInt("notified_code", info.versionCode).apply()

        val pi = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).putExtra("page", "update"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Danthings có bản cập nhật ${info.versionName}")
            .setContentText(info.notes.ifBlank { "Mở app để cập nhật." })
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(ctx).notify(1001, n)
    }
}

class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Updater.check(applicationContext).onSuccess { info ->
            UpdateState.savePending(applicationContext, info)
            if (info != null) Notifier.notifyUpdate(applicationContext, info)
        }
        return Result.success()
    }
}

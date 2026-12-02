package com.dat.danthings

import android.app.Notification
import android.content.Context
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class WakeNotificationService : NotificationListenerService() {

    private var lastWake = 0L

    @Suppress("DEPRECATION")
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!FeatureStore.isEnabled(this, Features.WAKE_ON_NOTIFICATION)) return
        if (sbn.packageName == packageName) return
        if (sbn.isOngoing) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isInteractive) return // màn hình đang sáng rồi

        val now = System.currentTimeMillis()
        if (now - lastWake < 3000) return // chống wake liên tục
        lastWake = now

        val wl = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "Danthings:wake"
        )
        wl.acquire(4000) // tự nhả sau 4 giây
    }
}

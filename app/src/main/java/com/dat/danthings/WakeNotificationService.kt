package com.dat.danthings

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Nguồn dữ liệu: đánh thức màn hình khi có thông báo, và đẩy thông báo + nhạc cho island.
 * (Giữ nguyên tên lớp để không mất quyền Truy cập thông báo đã cấp.)
 */
class WakeNotificationService : NotificationListenerService() {

    private var lastWake = 0L

    /** key -> postTime đã hiện. Cùng key cùng postTime là bản đăng lại y hệt (cập nhật xếp hạng...), bỏ qua. */
    private val shown = HashMap<String, Long>()

    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = Runnable { refreshActive() }

    /** Gom nhiều thay đổi dồn dập thành một lần đọc lại danh sách. */
    private fun scheduleActiveRefresh() {
        handler.removeCallbacks(refreshRunnable)
        handler.postDelayed(refreshRunnable, 150)
    }

    /** Island gọi khi vừa bật để có ngay danh sách thay vì đợi thông báo kế tiếp. */
    fun requestRefresh() = scheduleActiveRefresh()

    private fun refreshActive() {
        if (!FeatureStore.isEnabled(this, Features.DYNAMIC_ISLAND)) {
            IslandHub.active(emptyList())
            return
        }
        val all = try { activeNotifications } catch (e: Exception) { null } ?: return
        val blocked = IslandPrefs.blocked(this)
        val items = all.asSequence()
            .mapNotNull { IslandNotifParser.parse(this, it, blocked, withLargeIcon = false) }
            .sortedByDescending { it.postTime }
            .take(30)
            .toList()
        IslandHub.active(items)
    }

    fun dismiss(key: String) {
        try { cancelNotification(key) } catch (e: Exception) {}
    }

    fun dismissKeys(keys: List<String>) {
        keys.forEach { dismiss(it) }
    }
    private var media: MediaWatcher? = null

    override fun onListenerConnected() {
        super.onListenerConnected()
        media?.stop()
        media = MediaWatcher(this, ComponentName(this, WakeNotificationService::class.java)).also { it.start() }
        IslandHub.listener = this
        scheduleActiveRefresh()
    }

    override fun onListenerDisconnected() {
        media?.stop()
        media = null
        if (IslandHub.listener === this) IslandHub.listener = null
        handler.removeCallbacks(refreshRunnable)
        // Hệ thống ngắt kết nối (hay gặp trên One UI): xin kết nối lại ngay
        try { requestRebind(ComponentName(this, WakeNotificationService::class.java)) } catch (e: Exception) {}
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        scheduleActiveRefresh()
        if (sbn.isOngoing) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        wakeScreen()
        if (FeatureStore.isEnabled(this, Features.DYNAMIC_ISLAND)) {
            if (shown[sbn.key] == sbn.postTime) return
            val n = IslandHub.parse(this, sbn) ?: return
            if (shown.size > 200) shown.clear()
            shown[sbn.key] = sbn.postTime
            IslandHub.notif(n)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        shown.remove(sbn.key)
        scheduleActiveRefresh()
    }

    @Suppress("DEPRECATION")
    private fun wakeScreen() {
        if (!FeatureStore.isEnabled(this, Features.WAKE_ON_NOTIFICATION)) return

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

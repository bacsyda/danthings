package com.dat.danthings

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.media.session.MediaController
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.StatusBarNotification

/** Độ lệch do người dùng tự căn chỉnh (dp), cộng lên vị trí tự đo từ lỗ camera. */
object IslandPrefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("island", Context.MODE_PRIVATE)
    fun dx(ctx: Context) = p(ctx).getFloat("dx", 0f)
    fun dy(ctx: Context) = p(ctx).getFloat("dy", 0f)
    fun dw(ctx: Context) = p(ctx).getFloat("dw", 0f)
    /** Gói ứng dụng người dùng không muốn hiện trên island. */
    fun blocked(ctx: Context): Set<String> = p(ctx).getStringSet("blocked", emptySet()) ?: emptySet()
    fun setBlocked(ctx: Context, pkgs: Set<String>) {
        p(ctx).edit().putStringSet("blocked", pkgs.toSet()).apply()
    }
    fun set(ctx: Context, dx: Float, dy: Float, dw: Float) {
        p(ctx).edit().putFloat("dx", dx).putFloat("dy", dy).putFloat("dw", dw).apply()
    }
}

class IslandNotif(
    val key: String,
    val pkg: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val icon: Drawable?,
    val intent: PendingIntent?,
    /** Ảnh đại diện người gửi (nếu thông báo có). */
    val largeIcon: Drawable? = null,
    val postTime: Long = 0L
)

class IslandMusic(
    val controller: MediaController,
    val title: String,
    val artist: String,
    val art: Bitmap?,
    val playing: Boolean
)

/**
 * Cầu nối trong cùng tiến trình:
 *  - NotificationListenerService (nguồn dữ liệu: thông báo, nhạc) đẩy vào đây
 *  - IslandAccessibilityService (nơi vẽ island) nhận ra
 */
object IslandHub {
    @Volatile var service: IslandAccessibilityService? = null
    @Volatile var lastMusic: IslandMusic? = null

    /** Dịch vụ nghe thông báo đang chạy (để island yêu cầu xóa thông báo). */
    @Volatile var listener: WakeNotificationService? = null

    /** Các thông báo đang có trong ngăn thông báo (đã lọc), mới nhất trước. */
    @Volatile var active: List<IslandNotif> = emptyList()
    private val main = Handler(Looper.getMainLooper())

    fun notif(n: IslandNotif) {
        main.post { service?.overlay?.onNotif(n) }
    }

    fun active(list: List<IslandNotif>) {
        active = list
        main.post { service?.overlay?.onActive(list) }
    }

    fun dismiss(key: String) {
        listener?.dismiss(key)
    }

    /** Chỉ xóa những thông báo đang liệt kê trên island, không đụng các thông báo đã bị lọc. */
    fun dismissAll() {
        val keys = active.map { it.key }
        listener?.dismissKeys(keys)
    }

    fun music(m: IslandMusic?) {
        lastMusic = m
        main.post { service?.overlay?.onMusic(m) }
    }

    fun parse(ctx: Context, sbn: StatusBarNotification, withLargeIcon: Boolean = true): IslandNotif? =
        IslandNotifParser.parse(ctx, sbn, IslandPrefs.blocked(ctx), withLargeIcon)
}

object IslandAccess {
    /** Dịch vụ Trợ năng của Danthings đã được bật trong Cài đặt chưa. */
    fun accessibilityEnabled(ctx: Context): Boolean {
        val cn = ComponentName(ctx, IslandAccessibilityService::class.java)
        val list = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        return list.split(':').any {
            it.equals(cn.flattenToString(), true) || it.equals(cn.flattenToShortString(), true)
        }
    }
}

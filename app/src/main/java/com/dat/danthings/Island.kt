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
    val intent: PendingIntent?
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
    private val main = Handler(Looper.getMainLooper())

    fun notif(n: IslandNotif) {
        main.post { service?.overlay?.onNotif(n) }
    }

    fun music(m: IslandMusic?) {
        lastMusic = m
        main.post { service?.overlay?.onMusic(m) }
    }

    fun parse(ctx: Context, sbn: StatusBarNotification): IslandNotif? {
        val nt = sbn.notification
        val cat = nt.category
        if (cat == Notification.CATEGORY_TRANSPORT || cat == Notification.CATEGORY_CALL ||
            cat == Notification.CATEGORY_PROGRESS
        ) return null
        val ex = nt.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return null
        val pm = ctx.packageManager
        val icon = try { pm.getApplicationIcon(sbn.packageName) } catch (e: Exception) { null }
        val label = try {
            pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (e: Exception) { sbn.packageName }
        return IslandNotif(sbn.key, sbn.packageName, label, title, text, icon, nt.contentIntent)
    }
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

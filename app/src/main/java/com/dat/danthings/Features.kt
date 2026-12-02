package com.dat.danthings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

/**
 * Mô tả 1 tính năng hiển thị trong danh sách.
 * Logic chạy thật của tính năng nằm ở file riêng (Service/Worker...),
 * và chỉ cần hỏi FeatureStore.isEnabled(ctx, id) để biết đang bật hay tắt.
 */
data class Feature(
    val id: String,
    val title: String,
    val description: String,
    val isPermissionGranted: (Context) -> Boolean = { true },
    val permissionIntent: () -> Intent? = { null },
    val permissionHint: String = ""
)

object Features {
    const val WAKE_ON_NOTIFICATION = "wake_on_notification"

    val all: List<Feature> = listOf(
        Feature(
            id = WAKE_ON_NOTIFICATION,
            title = "Đánh thức màn hình khi có thông báo",
            description = "Bật sáng màn hình vài giây mỗi khi có thông báo mới.",
            isPermissionGranted = { ctx ->
                NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
            },
            permissionIntent = { Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) },
            permissionHint = "Cần cấp quyền Truy cập thông báo (bấm công tắc để mở cài đặt)"
        )
        // , Feature(id = "...", title = "...", description = "...")
    )
}

object FeatureStore {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("features", Context.MODE_PRIVATE)
    fun isEnabled(ctx: Context, id: String) = prefs(ctx).getBoolean(id, false)
    fun setEnabled(ctx: Context, id: String, value: Boolean) =
        prefs(ctx).edit().putBoolean(id, value).apply()
}

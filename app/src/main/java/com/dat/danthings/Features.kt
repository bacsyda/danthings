package com.dat.danthings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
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
    val icon: ImageVector = Icons.Rounded.Settings,
    val isPermissionGranted: (Context) -> Boolean = { true },
    val permissionIntent: () -> Intent? = { null },
    val permissionHint: String = ""
)

object Features {
    const val WAKE_ON_NOTIFICATION = "wake_on_notification"

    val all: List<Feature> = listOf(
        Feature(
            id = WAKE_ON_NOTIFICATION,
            title = "Đánh thức màn hình",
            description = "Bật sáng màn hình vài giây mỗi khi có thông báo mới.",
            icon = Icons.Rounded.Notifications,
            isPermissionGranted = { ctx ->
                NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
            },
            permissionIntent = { Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) },
            permissionHint = "Cần cấp quyền Truy cập thông báo, bấm công tắc để mở cài đặt"
        )
        // , Feature(id = "...", title = "...", description = "...", icon = Icons.Rounded.XXX)
    )
}

object FeatureStore {
    /** Tăng mỗi khi có công tắc đổi, để giao diện tự cập nhật số liệu tổng hợp. */
    var changes by mutableIntStateOf(0)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("features", Context.MODE_PRIVATE)
    fun isEnabled(ctx: Context, id: String) = prefs(ctx).getBoolean(id, false)
    fun setEnabled(ctx: Context, id: String, value: Boolean) {
        prefs(ctx).edit().putBoolean(id, value).apply()
        changes++
    }
}

package com.dat.danthings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat

/** Icon viên thuốc cho tính năng Dynamic Island. */
val IslandIcon: ImageVector = ImageVector.Builder(
    name = "Island",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).path(
    stroke = SolidColor(Color.Black),
    strokeLineWidth = 2f,
    strokeLineCap = StrokeCap.Round,
    strokeLineJoin = StrokeJoin.Round
) {
    moveTo(7f, 8f)
    horizontalLineToRelative(10f)
    arcToRelative(4f, 4f, 0f, false, true, 0f, 8f)
    horizontalLineToRelative(-10f)
    arcToRelative(4f, 4f, 0f, false, true, 0f, -8f)
    close()
}.build()

/**
 * Mô tả 1 tính năng hiển thị trong danh sách.
 * Logic chạy thật của tính năng nằm ở file riêng (Service/Worker...),
 * và chỉ cần hỏi FeatureStore.isEnabled(ctx, id) để biết đang bật hay tắt.
 * `page` != null: bấm vào thẻ sẽ mở trang riêng của tính năng đó.
 */
data class Feature(
    val id: String,
    val title: String,
    val description: String,
    val icon: ImageVector = Icons.Rounded.Settings,
    val isPermissionGranted: (Context) -> Boolean = { true },
    val permissionIntent: (Context) -> Intent? = { null },
    val permissionHint: String = "",
    val page: Page? = null
)

object Features {
    const val WAKE_ON_NOTIFICATION = "wake_on_notification"
    const val DYNAMIC_ISLAND = "dynamic_island"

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
        ),
        Feature(
            id = DYNAMIC_ISLAND,
            title = "Dynamic Island",
            description = "Hiện thông báo và nhạc dạng viên thuốc quanh camera.",
            icon = IslandIcon,
            isPermissionGranted = { ctx ->
                Settings.canDrawOverlays(ctx) &&
                    NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
            },
            permissionIntent = { ctx ->
                if (!Settings.canDrawOverlays(ctx)) {
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                } else {
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                }
            },
            permissionHint = "Cần cấp quyền Hiển thị trên các ứng dụng khác, bấm công tắc để mở cài đặt",
            page = Page.Island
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

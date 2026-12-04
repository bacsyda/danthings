package com.dat.danthings

import android.app.Notification
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.service.notification.StatusBarNotification

/**
 * Đọc và lọc thông báo cho island.
 *
 * Ý tưởng lấy từ cách SmartIsland xử lý (lọc gói hệ thống / danh mục hệ thống / tóm tắt nhóm / thông báo
 * đồng bộ tin nhắn / đang chạy nền; đọc nội dung từ cả kiểu Messaging, Inbox, BigText), nhưng mã được viết lại
 * độc lập cho Danthings, không sao chép từ SmartIsland (SmartIsland dùng GPLv3).
 */
object IslandNotifParser {

    /** Gói hệ thống không bao giờ hiện trên island. */
    private val SYSTEM_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.bluetooth",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller"
    )

    /** Ứng dụng có cờ hệ thống nhưng là app người dùng thật sự dùng, vẫn cho hiện. */
    private val USER_FACING_SYSTEM = setOf(
        "com.android.chrome",
        "com.android.providers.downloads",
        "com.android.vending"
    )

    private val SYSTEM_PREFIXES = listOf(
        "com.android.systemui",
        "com.android.settings",
        "com.android.keyguard",
        "com.android.permissioncontroller"
    )

    /** Thông báo kiểu "đang đồng bộ tin nhắn..." chỉ là tiếng ồn. */
    private val SYNC_PHRASES = listOf(
        "syncing messages", "syncing chats", "checking for new messages", "checking for messages",
        "waiting for messages", "updating messages", "refreshing messages", "message sync",
        "sync in progress", "đang đồng bộ", "đang kiểm tra tin nhắn"
    )

    private val labelCache = HashMap<String, String>()
    private val iconCache = HashMap<String, Drawable?>()

    class Content(val title: String, val text: String)

    // ───────────────────────── lọc ─────────────────────────

    /** Lý do thông báo bị bỏ qua, hoặc null nếu được hiện. Tên lý do để ghi log khi gỡ lỗi. */
    fun skipReason(ctx: Context, sbn: StatusBarNotification, blocked: Set<String> = emptySet()): String? {
        val n = sbn.notification
        val pkg = sbn.packageName
        if (pkg == ctx.packageName) return "own-package"
        if (pkg in blocked) return "blocked-by-user"
        if (pkg in SYSTEM_PACKAGES) return "system-package"
        if (isSystemApp(ctx, pkg)) return "system-app"

        when (n.category) {
            // Nhạc đã có MediaWatcher, cuộc gọi đã có giao diện gọi, tiến trình thì island này không vẽ
            Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_CALL, Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SYSTEM, Notification.CATEGORY_ERROR,
            Notification.CATEGORY_STATUS, Notification.CATEGORY_SERVICE -> return "category(${n.category})"
        }

        // Một cuộc trò chuyện thường có 2 thông báo: tin con + tóm tắt nhóm. Chỉ lấy tin con.
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return "group-summary"
        // Đang chạy nền / dịch vụ foreground (không phải tin mới)
        if (n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0) {
            return "ongoing"
        }
        if (n.extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0) return "progress"

        val c = extract(n) ?: return "empty"
        val low = (c.title + " " + c.text).lowercase()
        if (SYNC_PHRASES.any { low.contains(it) }) return "message-sync"
        return null
    }

    private fun isSystemApp(ctx: Context, pkg: String): Boolean {
        if (pkg in USER_FACING_SYSTEM) return false
        val flags = try {
            ctx.packageManager.getApplicationInfo(pkg, 0).flags
        } catch (e: Exception) {
            0
        }
        if (flags and ApplicationInfo.FLAG_SYSTEM == 0) return false
        return SYSTEM_PREFIXES.any { pkg.startsWith(it) }
    }

    // ───────────────────────── đọc nội dung ─────────────────────────

    private fun Bundle.cs(key: String): String? = getCharSequence(key)?.toString()?.takeIf { it.isNotBlank() }

    /**
     * Lấy tiêu đề + nội dung hiển thị. Thứ tự ưu tiên:
     * 1) kiểu Messaging: tin mới nhất (nhóm thì ghi "người gửi: nội dung")
     * 2) tiêu đề/nội dung thường, rơi về BigText, SubText, InfoText, ticker
     * 3) kiểu Inbox: dòng cuối
     */
    fun extract(n: Notification): Content? {
        val ex = n.extras

        val raw = ex.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (!raw.isNullOrEmpty()) {
            val last = Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw).lastOrNull()
            val body = last?.text?.toString()?.takeIf { it.isNotBlank() }
            if (body != null) {
                val sender = last?.senderPerson?.name?.toString()?.takeIf { it.isNotBlank() }
                val convo = ex.cs(Notification.EXTRA_CONVERSATION_TITLE)
                return if (convo != null) {
                    Content(convo, if (sender != null) "$sender: $body" else body)
                } else {
                    Content(sender ?: ex.cs(Notification.EXTRA_TITLE) ?: "", body)
                }
            }
        }

        val title = ex.cs(Notification.EXTRA_TITLE)
            ?: ex.cs(Notification.EXTRA_TITLE_BIG)
            ?: ex.cs(Notification.EXTRA_CONVERSATION_TITLE)
            ?: ex.cs(Notification.EXTRA_SUB_TEXT)
        val text = ex.cs(Notification.EXTRA_TEXT)
            ?: ex.cs(Notification.EXTRA_BIG_TEXT)
            ?: ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.lastOrNull()?.toString()?.takeIf { it.isNotBlank() }
            ?: ex.cs(Notification.EXTRA_SUB_TEXT)
            ?: ex.cs(Notification.EXTRA_INFO_TEXT)
            ?: n.tickerText?.toString()?.takeIf { it.isNotBlank() }
        if (title == null && text == null) return null
        return Content(title.orEmpty(), if (text == title) "" else text.orEmpty())
    }

    // ───────────────────────── dựng IslandNotif ─────────────────────────

    fun parse(
        ctx: Context,
        sbn: StatusBarNotification,
        blocked: Set<String> = emptySet(),
        withLargeIcon: Boolean = true
    ): IslandNotif? {
        if (skipReason(ctx, sbn, blocked) != null) return null
        val n = sbn.notification
        val c = extract(n) ?: return null
        val pkg = sbn.packageName
        val large: Drawable? = if (!withLargeIcon) null else try {
            n.getLargeIcon()?.loadDrawable(ctx)
        } catch (e: Exception) {
            null
        }
        return IslandNotif(
            key = sbn.key,
            pkg = pkg,
            appLabel = labelOf(ctx, pkg),
            title = c.title,
            text = c.text,
            icon = iconOf(ctx, pkg),
            intent = n.contentIntent,
            largeIcon = large,
            postTime = sbn.postTime
        )
    }

    private fun labelOf(ctx: Context, pkg: String): String = labelCache.getOrPut(pkg) {
        try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
    }

    private fun iconOf(ctx: Context, pkg: String): Drawable? {
        if (iconCache.size > 64) iconCache.clear()
        return iconCache.getOrPut(pkg) {
            try { ctx.packageManager.getApplicationIcon(pkg) } catch (e: Exception) { null }
        }
    }
}

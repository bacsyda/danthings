package com.dat.danthings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Trạng thái cập nhật dùng chung cho badge, menu và trang Cập nhật. */
object UpdateState {
    var info by mutableStateOf<Updater.Info?>(null)
    var status by mutableStateOf("")
    var busy by mutableStateOf(false)
    var progress by mutableIntStateOf(-1)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updater", Context.MODE_PRIVATE)

    /** Lưu bản mới tìm thấy để lần mở app sau hiện badge ngay, không cần chờ mạng. */
    fun savePending(ctx: Context, i: Updater.Info?) {
        val e = prefs(ctx).edit()
        if (i == null) {
            e.remove("p_code").remove("p_name").remove("p_url").remove("p_notes")
        } else {
            e.putInt("p_code", i.versionCode).putString("p_name", i.versionName)
                .putString("p_url", i.apkUrl).putString("p_notes", i.notes)
        }
        e.apply()
    }

    fun loadPending(ctx: Context): Updater.Info? {
        val p = prefs(ctx)
        val code = p.getInt("p_code", 0)
        if (code <= Updater.currentCode(ctx)) return null
        return Updater.Info(
            code,
            p.getString("p_name", "") ?: "",
            p.getString("p_url", "") ?: "",
            p.getString("p_notes", "") ?: ""
        )
    }

    fun load(ctx: Context) {
        info = loadPending(ctx)
    }

    suspend fun check(ctx: Context) {
        if (busy) return
        busy = true
        status = "Đang kiểm tra..."
        Updater.check(ctx)
            .onSuccess {
                info = it
                savePending(ctx, it)
                status = if (it == null) "Bạn đang dùng bản mới nhất" else "Có bản mới ${it.versionName}"
            }
            .onFailure { status = "Không kiểm tra được: ${it.message}" }
        busy = false
    }

    suspend fun install(ctx: Context) {
        val i = info ?: return
        if (busy) return
        busy = true
        progress = 0
        try {
            val apk = Updater.download(ctx, i) { progress = it }
            status = "Đã tải xong, đang mở trình cài đặt"
            Updater.install(ctx, apk)
        } catch (e: Exception) {
            status = "Lỗi tải: ${e.message}"
        }
        progress = -1
        busy = false
    }
}

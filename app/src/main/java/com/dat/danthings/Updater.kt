package com.dat.danthings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object Updater {
    // TODO: đổi USER/REPO thành repo GitHub của bạn (repo phải public)
    const val UPDATE_URL = "https://github.com/bacsyda/danthings/releases/latest/download/update.json"

    data class Info(val versionCode: Int, val versionName: String, val apkUrl: String, val notes: String)

    private fun pkgInfo(ctx: Context) = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    fun currentCode(ctx: Context): Int = pkgInfo(ctx).longVersionCode.toInt()
    fun currentName(ctx: Context): String = pkgInfo(ctx).versionName ?: "?"

    /** Trả về Info nếu có bản mới, null nếu đang là bản mới nhất, failure nếu lỗi mạng/JSON. */
    suspend fun check(ctx: Context): Result<Info?> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = URL(UPDATE_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val j = JSONObject(text)
            val info = Info(
                j.getInt("versionCode"),
                j.getString("versionName"),
                j.getString("apkUrl"),
                j.optString("notes")
            )
            if (info.versionCode > currentCode(ctx)) info else null
        }
    }

    suspend fun download(ctx: Context, info: Info, onProgress: (Int) -> Unit): File =
        withContext(Dispatchers.IO) {
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
            val out = File(dir, "update.apk")
            val conn = URL(info.apkUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            val total = conn.contentLength.toLong()
            conn.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(32 * 1024)
                    var done = 0L
                    var last = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val p = (done * 100 / total).toInt()
                            if (p != last) { last = p; onProgress(p) }
                        }
                    }
                }
            }
            conn.disconnect()
            out
        }

    /** Mở trình cài đặt. Lần đầu sẽ chuyển tới màn hình cho phép "Cài app không rõ nguồn". */
    fun install(ctx: Context, apk: File) {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

package com.dat.danthings

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Độ lệch do người dùng tự căn chỉnh (đơn vị dp), cộng lên vị trí tự đo từ lỗ camera. */
object IslandPrefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("island", Context.MODE_PRIVATE)
    fun dx(ctx: Context) = p(ctx).getFloat("dx", 0f)
    fun dy(ctx: Context) = p(ctx).getFloat("dy", 0f)
    fun dw(ctx: Context) = p(ctx).getFloat("dw", 0f)
    fun set(ctx: Context, dx: Float, dy: Float, dw: Float) {
        p(ctx).edit().putFloat("dx", dx).putFloat("dy", dy).putFloat("dw", dw).apply()
    }
}

/** Cầu nối giữa trang Căn chỉnh (Activity) và island đang chạy trong service (cùng tiến trình). */
object IslandBridge {
    @Volatile
    var controller: IslandController? = null
}

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
private val LIME = 0xFFD1E56C.toInt()
private val DARK = 0xFF1F2600.toInt()
private val MUTED = 0xFF9C9E8D.toInt()
private val SOFT = 0xFFC9CBBD.toInt()

private class Notif(
    val title: String,
    val text: String,
    val icon: Drawable?,
    val intent: PendingIntent?
)

class IslandController(private val service: Service) {

    private enum class State { Hidden, Small, Notif, Music, Calibrate }

    private val handler = Handler(Looper.getMainLooper())
    private val dm = service.getSystemService(DisplayManager::class.java)
    private val display: Display = dm.getDisplay(Display.DEFAULT_DISPLAY)
    private val wctx: Context = service.createDisplayContext(display)
        .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    private val wm: WindowManager = wctx.getSystemService(WindowManager::class.java)
    private val density = wctx.resources.displayMetrics.density

    private var state = State.Hidden
    private var root: View? = null
    private var count = 0
    private var lastNotif: Notif? = null
    private var lastSig = ""
    private var lastSigTime = 0L

    // nhạc
    private val msm = service.getSystemService(MediaSessionManager::class.java)
    private val listenerComp = ComponentName(service, WakeNotificationService::class.java)
    private val callbacks = mutableListOf<Pair<MediaController, MediaController.Callback>>()
    private var musicCtl: MediaController? = null
    private var lastMusicKey: String? = null
    private var lastPlaying = false
    private var coverView: ImageView? = null
    private var playBtn: ImageView? = null
    private var fillView: View? = null
    private var fillMaxW = 0
    private var curTv: TextView? = null
    private var totTv: TextView? = null

    private val hideRunnable = Runnable { hide() }
    private val collapseRunnable = Runnable { showSmall() }
    private val tick = object : Runnable {
        override fun run() {
            if (state == State.Music) {
                updateProgress()
                handler.postDelayed(this, 500)
            }
        }
    }

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { list -> updateControllers(list.orEmpty()) }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY && !isPortrait()) hide()
        }
    }

    private val featurePrefs: SharedPreferences =
        service.getSharedPreferences("features", Context.MODE_PRIVATE)
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Features.DYNAMIC_ISLAND && !FeatureStore.isEnabled(service, Features.DYNAMIC_ISLAND)) {
            handler.post { if (state != State.Calibrate) hide() }
        }
    }

    // ───────────── vòng đời ─────────────

    fun start() {
        dm.registerDisplayListener(displayListener, handler)
        featurePrefs.registerOnSharedPreferenceChangeListener(prefListener)
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, listenerComp)
            updateControllers(msm.getActiveSessions(listenerComp))
        } catch (e: SecurityException) {
            // chưa có quyền Truy cập thông báo: bỏ qua phần nhạc
        }
    }

    fun destroy() {
        handler.removeCallbacksAndMessages(null)
        removeRoot()
        state = State.Hidden
        try { msm.removeOnActiveSessionsChangedListener(sessionsListener) } catch (e: Exception) {}
        callbacks.forEach { (c, cb) -> try { c.unregisterCallback(cb) } catch (e: Exception) {} }
        callbacks.clear()
        try { dm.unregisterDisplayListener(displayListener) } catch (e: Exception) {}
        featurePrefs.unregisterOnSharedPreferenceChangeListener(prefListener)
    }

    // ───────────── tiện ích ─────────────

    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun dpf(v: Float): Float = v * density
    private fun isPortrait() = display.rotation == Surface.ROTATION_0

    private fun enabled() =
        FeatureStore.isEnabled(service, Features.DYNAMIC_ISLAND) &&
            Settings.canDrawOverlays(service) && isPortrait()

    private fun expandedW(): Int =
        minOf(dp(366), wctx.resources.displayMetrics.widthPixels - dp(24))

    private fun smallW(): Int =
        (dp(156) + dpf(IslandPrefs.dw(service)).roundToInt()).coerceAtLeast(dp(80))

    /** Tâm lỗ camera đọc từ hệ thống; không có thì lấy giữa màn hình, cách mép trên 24dp. */
    private fun cutoutCenter(): Pair<Float, Float> {
        val r = display.cutout?.boundingRectTop
        return if (r != null && !r.isEmpty) Pair(r.exactCenterX(), r.exactCenterY())
        else Pair(wctx.resources.displayMetrics.widthPixels / 2f, dpf(24f))
    }

    private fun layoutParams(w: Int, h: Int): WindowManager.LayoutParams {
        val lp = WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        val (cx, cy) = cutoutCenter()
        lp.x = (cx - w / 2f + dpf(IslandPrefs.dx(service))).roundToInt()
        lp.y = (cy - dpf(16f) + dpf(IslandPrefs.dy(service))).roundToInt()
        lp.title = "Danthings Island"
        return lp
    }

    private fun removeRoot() {
        root?.let { try { wm.removeViewImmediate(it) } catch (e: Exception) {} }
        root = null
    }

    private fun present(v: View, w: Int, h: Int) {
        removeRoot()
        try {
            wm.addView(v, layoutParams(w, h))
            root = v
            v.pivotX = w / 2f
            v.pivotY = 0f
            v.alpha = 0f
            v.scaleX = 0.7f
            v.scaleY = 0.7f
            v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()
        } catch (e: Exception) {
            root = null
        }
    }

    private fun cancelTimers() {
        handler.removeCallbacks(hideRunnable)
        handler.removeCallbacks(collapseRunnable)
        handler.removeCallbacks(tick)
    }

    fun hide() {
        cancelTimers()
        removeRoot()
        state = State.Hidden
        count = 0
    }

    private fun rounded(color: Int, radiusDp: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dpf(radiusDp)
    }

    private fun pill(radiusDp: Float) = FrameLayout(wctx).apply { background = rounded(Color.BLACK, radiusDp) }

    private fun tv(s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(wctx).apply {
        text = s
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun iconView(d: Drawable?): ImageView = ImageView(wctx).apply {
        setImageDrawable(d)
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFF3D7EFF.toInt())
        }
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
    }

    // ───────────── thông báo ─────────────

    fun onNotification(sbn: StatusBarNotification) {
        handler.post {
            if (!enabled() || state == State.Calibrate) return@post
            val n = parse(sbn) ?: return@post
            val sig = sbn.key + n.title + n.text
            val now = SystemClock.elapsedRealtime()
            if (sig == lastSig && now - lastSigTime < 3000) return@post
            lastSig = sig
            lastSigTime = now
            count++
            lastNotif = n
            showNotif(n)
        }
    }

    private fun parse(sbn: StatusBarNotification): Notif? {
        val nt = sbn.notification
        val cat = nt.category
        if (cat == Notification.CATEGORY_TRANSPORT || cat == Notification.CATEGORY_CALL ||
            cat == Notification.CATEGORY_PROGRESS
        ) return null
        val ex = nt.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return null
        val icon = try { service.packageManager.getApplicationIcon(sbn.packageName) } catch (e: Exception) { null }
        return Notif(title, text, icon, nt.contentIntent)
    }

    private fun showNotif(n: Notif) {
        cancelTimers()
        state = State.Notif
        present(buildNotif(n), expandedW(), dp(112))
        handler.postDelayed(collapseRunnable, 4000)
    }

    private fun showSmall() {
        cancelTimers()
        state = State.Small
        present(buildSmall(false), smallW(), dp(32))
        handler.postDelayed(hideRunnable, 3500)
    }

    private fun buildNotif(n: Notif): View {
        val f = pill(36f)
        val row = LinearLayout(wctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(iconView(n.icon), LinearLayout.LayoutParams(dp(44), dp(44)))
        val col = LinearLayout(wctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(n.title, 16f, Color.WHITE, true))
        col.addView(tv(n.text, 14f, SOFT))
        row.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) })
        row.addView(tv("bây giờ", 12f, MUTED).apply { setPadding(dp(8), 0, 0, 0) })
        f.addView(row, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP).apply {
            topMargin = dp(44)
            marginStart = dp(20)
            marginEnd = dp(20)
        })
        f.setOnClickListener { open(n) }
        return f
    }

    private fun buildSmall(calibrate: Boolean): View {
        val f = pill(16f)
        if (calibrate) {
            f.addView(View(wctx).apply { background = rounded(LIME, 11f) },
                FrameLayout.LayoutParams(dp(22), dp(22), Gravity.START or Gravity.CENTER_VERTICAL)
                    .apply { marginStart = dp(5) })
            f.addView(View(wctx).apply { background = rounded(LIME, 5f) },
                FrameLayout.LayoutParams(dp(10), dp(10), Gravity.END or Gravity.CENTER_VERTICAL)
                    .apply { marginEnd = dp(12) })
        } else {
            f.addView(iconView(lastNotif?.icon),
                FrameLayout.LayoutParams(dp(22), dp(22), Gravity.START or Gravity.CENTER_VERTICAL)
                    .apply { marginStart = dp(5) })
            f.addView(tv(count.toString(), 13f, LIME, true),
                FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.CENTER_VERTICAL)
                    .apply { marginEnd = dp(12) })
            f.setOnClickListener { lastNotif?.let { showNotif(it) } }
        }
        return f
    }

    private fun open(n: Notif) {
        try {
            val pi = n.intent
            if (pi != null) {
                if (Build.VERSION.SDK_INT >= 34) {
                    val opts = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                    pi.send(service, 0, null, null, null, null, opts.toBundle())
                } else {
                    pi.send()
                }
            }
        } catch (e: Exception) {
        }
        hide()
    }

    // ───────────── nhạc ─────────────

    private fun updateControllers(list: List<MediaController>) {
        callbacks.forEach { (c, cb) -> try { c.unregisterCallback(cb) } catch (e: Exception) {} }
        callbacks.clear()
        list.forEach { c ->
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(s: PlaybackState?) { mediaChanged(c) }
                override fun onMetadataChanged(m: MediaMetadata?) { mediaChanged(c) }
            }
            c.registerCallback(cb, handler)
            callbacks.add(c to cb)
        }
        // nhạc đang phát sẵn lúc kết nối: chỉ ghi nhận, không bật island
        list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }?.let { c ->
            musicCtl = c
            lastPlaying = true
            lastMusicKey = c.packageName + "|" + c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
        }
    }

    private fun mediaChanged(c: MediaController) {
        val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
        if (!playing) {
            if (musicCtl == c) {
                lastPlaying = false
                if (state == State.Music) refreshMusic()
            }
            return
        }
        val title = c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val key = c.packageName + "|" + title
        val shouldShow = !lastPlaying || key != lastMusicKey || musicCtl != c
        musicCtl = c
        lastPlaying = true
        lastMusicKey = key
        if (shouldShow && title != null) showMusic()
        else if (state == State.Music) refreshMusic()
    }

    private fun showMusic() {
        if (!enabled() || state == State.Calibrate || musicCtl == null) return
        cancelTimers()
        state = State.Music
        val w = expandedW()
        present(buildMusic(w), w, dp(180))
        handler.post(tick)
        handler.postDelayed(hideRunnable, 6000)
    }

    private fun extendMusic() {
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, 6000)
    }

    private fun refreshMusic() {
        val c = musicCtl ?: return
        playBtn?.setImageResource(
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) android.R.drawable.ic_media_pause
            else android.R.drawable.ic_media_play
        )
        val md = c.metadata
        val bmp = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        if (bmp != null) coverView?.setImageBitmap(bmp)
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }

    private fun updateProgress() {
        val c = musicCtl ?: return
        val st = c.playbackState ?: return
        val dur = c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        var pos = st.position
        if (st.state == PlaybackState.STATE_PLAYING) {
            pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        }
        if (dur > 0) pos = pos.coerceIn(0L, dur)
        fillView?.let { v ->
            v.layoutParams.width = if (dur > 0) (fillMaxW * pos / dur).toInt() else 0
            v.requestLayout()
        }
        curTv?.text = fmt(pos)
        totTv?.text = if (dur > 0) fmt(dur) else ""
    }

    private fun buildMusic(w: Int): View {
        val c = musicCtl
        val md = c?.metadata
        val f = pill(40f)

        val cover = ImageView(wctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(LIME, 0xFF3B4A12.toInt())
            ).apply { cornerRadius = dpf(14f) }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            val bmp = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            if (bmp != null) setImageBitmap(bmp)
        }
        coverView = cover

        val row = LinearLayout(wctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(cover, LinearLayout.LayoutParams(dp(56), dp(56)))
        val col = LinearLayout(wctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Đang phát", 16f, Color.WHITE, true))
        col.addView(tv(md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "", 14f, MUTED))
        row.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(14) })
        f.addView(row, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP).apply {
            topMargin = dp(44)
            marginStart = dp(22)
            marginEnd = dp(22)
        })

        // thanh tiến trình
        val track = FrameLayout(wctx).apply { background = rounded(0xFF2A2C24.toInt(), 2f) }
        val fill = View(wctx).apply { background = rounded(LIME, 2f) }
        track.addView(fill, FrameLayout.LayoutParams(0, MATCH))
        f.addView(track, FrameLayout.LayoutParams(MATCH, dp(4), Gravity.TOP).apply {
            topMargin = dp(112)
            marginStart = dp(22)
            marginEnd = dp(22)
        })
        fillView = fill
        fillMaxW = w - dp(44)

        val times = LinearLayout(wctx).apply { orientation = LinearLayout.HORIZONTAL }
        val cur = tv("0:00", 11f, MUTED)
        val tot = tv("", 11f, MUTED)
        times.addView(cur, LinearLayout.LayoutParams(0, WRAP, 1f))
        times.addView(tot)
        f.addView(times, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP).apply {
            topMargin = dp(119)
            marginStart = dp(22)
            marginEnd = dp(22)
        })
        curTv = cur
        totTv = tot

        // nút điều khiển
        val controls = LinearLayout(wctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun ctl(res: Int, sizeDp: Int): ImageView = ImageView(wctx).apply {
            setImageResource(res)
            setColorFilter(Color.WHITE)
        }
        val prev = ctl(android.R.drawable.ic_media_previous, 28)
        val next = ctl(android.R.drawable.ic_media_next, 28)
        val play = ImageView(wctx).apply {
            setImageResource(
                if (c?.playbackState?.state == PlaybackState.STATE_PLAYING) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play
            )
            setColorFilter(DARK)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = rounded(LIME, 20f)
        }
        playBtn = play
        controls.addView(prev, LinearLayout.LayoutParams(dp(28), dp(28)).apply {
            marginStart = dp(17); marginEnd = dp(17)
        })
        controls.addView(play, LinearLayout.LayoutParams(dp(40), dp(40)).apply {
            marginStart = dp(17); marginEnd = dp(17)
        })
        controls.addView(next, LinearLayout.LayoutParams(dp(28), dp(28)).apply {
            marginStart = dp(17); marginEnd = dp(17)
        })
        f.addView(controls, FrameLayout.LayoutParams(MATCH, dp(40), Gravity.TOP).apply { topMargin = dp(134) })

        prev.setOnClickListener { musicCtl?.transportControls?.skipToPrevious(); extendMusic() }
        next.setOnClickListener { musicCtl?.transportControls?.skipToNext(); extendMusic() }
        play.setOnClickListener {
            val mc = musicCtl
            if (mc != null) {
                if (mc.playbackState?.state == PlaybackState.STATE_PLAYING) mc.transportControls.pause()
                else mc.transportControls.play()
            }
            extendMusic()
        }
        f.setOnClickListener { extendMusic() }
        return f
    }

    // ───────────── căn chỉnh (trang Dynamic Island trong app) ─────────────

    fun startCalibration() {
        handler.post {
            if (!Settings.canDrawOverlays(service) || !isPortrait()) return@post
            cancelTimers()
            state = State.Calibrate
            present(buildSmall(true), smallW(), dp(32))
        }
    }

    fun refreshCalibration() {
        handler.post {
            if (state == State.Calibrate) {
                root?.let {
                    try { wm.updateViewLayout(it, layoutParams(smallW(), dp(32))) } catch (e: Exception) {}
                }
            }
        }
    }

    fun endCalibration() {
        handler.post { if (state == State.Calibrate) hide() }
    }
}

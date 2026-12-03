package com.dat.danthings

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Display
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
private val LIME = 0xFFD1E56C.toInt()
private val DARK = 0xFF1F2600.toInt()
private val MUTED = 0xFF9C9E8D.toInt()
private val SOFT = 0xFFC9CBBD.toInt()

/** Hiệu ứng nảy nhẹ khi viên thuốc giãn ra / thu lại. */
private class SpringInterpolator(
    private val damping: Float = 6.5f,
    private val frequency: Float = 9f
) : TimeInterpolator {
    override fun getInterpolation(t: Float): Float = 1f - exp(-damping * t) * cos(frequency * t)
}

/**
 * Viên thuốc island. MỘT cửa sổ duy nhất, gắn một lần và không bao giờ gỡ ra rồi gắn lại giữa các
 * trạng thái: chỉ đổi kích thước (có hiệu ứng nảy) rồi ẩn đi khi hết việc. Cách này loại bỏ
 * hiện tượng chập chờn do liên tục add/remove cửa sổ.
 *
 * Hình học lấy từ chính lỗ camera (Display.cutout), có kiểm tra chéo với chiều cao thanh trạng thái
 * vì một số ROM đệm thêm vào vùng cutout.
 */
class IslandOverlay(private val service: AccessibilityService) {

    private enum class Mode { HIDDEN, COMPACT, NOTIF, MUSIC, CALIBRATE }

    private class Geo(
        val screenW: Int,
        val screenH: Int,
        val cx: Int,
        val top: Int,
        val camD: Int,
        val compactH: Int,
        val expandedW: Int
    )

    private val wm: WindowManager = service.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val density = service.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun dpf(v: Float): Float = v * density

    // ───── view ─────
    private val root = FrameLayout(service).apply { clipChildren = false; clipToPadding = false }
    private val pillBg = GradientDrawable().apply { setColor(Color.BLACK) }
    private val pill = FrameLayout(service).apply {
        background = pillBg
        clipToOutline = true
        contentDescription = "Dynamic Island"
    }
    private val compactRow = LinearLayout(service).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val compactLeft = FrameLayout(service)
    private val compactGap = View(service)
    private val compactRight = FrameLayout(service)
    private val expandedHost = FrameLayout(service)

    private val params = WindowManager.LayoutParams(
        1, 1,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "DanthingsIsland"
    }

    // ───── trạng thái ─────
    private var attached = false
    private lateinit var geo: Geo
    private var mode = Mode.HIDDEN
    private var calibrate = false
    private var curW = 1
    private var curH = 1
    private var curR = 0f
    private var animator: ValueAnimator? = null

    private var count = 0
    private var lastNotif: IslandNotif? = null
    private var lastSig = ""
    private var lastSigAt = 0L

    private var music: IslandMusic? = null
    private var wasPlaying = false
    private var lastMusicKey: String? = null
    private var coverView: ImageView? = null
    private var playBtn: ImageView? = null
    private var fillView: View? = null
    private var fillMaxW = 0
    private var curTv: TextView? = null
    private var totTv: TextView? = null

    private val hideRunnable = Runnable { goHidden() }
    private val collapseRunnable = Runnable { showCompact() }
    private val tick = object : Runnable {
        override fun run() {
            if (mode == Mode.MUSIC) {
                updateProgress()
                handler.postDelayed(this, 500)
            }
        }
    }

    // ───────────────────────── vòng đời ─────────────────────────

    fun attach() {
        if (attached) return
        geo = computeGeo()
        compactRow.addView(compactLeft, LinearLayout.LayoutParams(0, MATCH, 1f))
        compactRow.addView(compactGap, LinearLayout.LayoutParams(geo.camD + dp(10), 1))
        compactRow.addView(compactRight, LinearLayout.LayoutParams(0, MATCH, 1f))
        pill.addView(compactRow, FrameLayout.LayoutParams(MATCH, MATCH))
        pill.addView(expandedHost, FrameLayout.LayoutParams(MATCH, WRAP))
        compactRow.visibility = View.GONE
        expandedHost.visibility = View.GONE
        root.addView(
            pill,
            FrameLayout.LayoutParams(geo.camD, geo.camD, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        )
        curW = geo.camD
        curH = geo.camD
        curR = geo.camD / 2f
        pillBg.cornerRadius = curR

        val detector = GestureDetector(service, gestures)
        pill.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) extendTimer()
            detector.onTouchEvent(e)
            true
        }

        root.visibility = View.INVISIBLE
        try {
            wm.addView(root, params)
            attached = true
        } catch (e: Exception) {
            return
        }
        setWindow(1, 1)
        // Ghi nhận nhạc đang phát sẵn, không bật island chỉ vì mới kết nối
        val m = IslandHub.lastMusic
        music = m
        wasPlaying = m?.playing == true
        lastMusicKey = m?.let { keyOf(it) }
    }

    fun detach() {
        handler.removeCallbacksAndMessages(null)
        animator?.cancel()
        if (attached) {
            try { wm.removeView(root) } catch (e: Exception) {}
        }
        attached = false
    }

    // ───────────────────────── môi trường ─────────────────────────

    private fun isLandscape() =
        service.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun featureOn() = FeatureStore.isEnabled(service, Features.DYNAMIC_ISLAND)

    private fun reducedMotion(): Boolean =
        !ValueAnimator.areAnimatorsEnabled() ||
            Settings.Global.getFloat(service.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    private fun statusBarHeight(): Int {
        val id = service.resources.getIdentifier("status_bar_height", "dimen", "android")
        val h = if (id > 0) service.resources.getDimensionPixelSize(id) else 0
        return if (h in dp(16)..dp(64)) h else dp(28)
    }

    private fun computeGeo(): Geo {
        val bounds = wm.maximumWindowMetrics.bounds
        val sw = bounds.width()
        val sh = bounds.height()
        val sbH = statusBarHeight()
        val display = service.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        // Chỉ nhận vùng cutout hợp lý (gần giữa, nhỏ, nằm trong thanh trạng thái)
        val cut = try {
            display?.cutout?.boundingRects
                ?.filter { it.top < sbH && it.width() in 1 until sw / 4 && it.height() in 1..sbH * 2 }
                ?.minByOrNull { abs(it.centerX() - sw / 2) }
        } catch (e: Exception) {
            null
        }
        val maxCam = (sbH * 0.6f).roundToInt()
        val camD = (cut?.let { minOf(it.width(), it.height()) }?.takeIf { it >= dp(5) }
            ?: (sbH * 0.5f).roundToInt()).coerceAtMost(maxCam)
        val cx = cut?.centerX() ?: (sw / 2)
        val camCy = if (cut != null && cut.height() <= cut.width() * 1.3f) cut.centerY()
        else (cut?.let { it.top + camD / 2 } ?: (sbH / 2))
        val compactH = (camD + dp(10)).coerceIn(dp(20), (sbH * 0.95f).roundToInt().coerceAtLeast(dp(20)))
        val top = max(0, camCy - compactH / 2)
        return Geo(sw, sh, cx, top, camD, compactH, sw - dp(16))
    }

    private fun compactW(): Int =
        (geo.compactH * 5.4f + dpf(IslandPrefs.dw(service))).roundToInt()
            .coerceIn(geo.camD + dp(24), geo.screenW - dp(24))

    private fun refreshGeo() {
        geo = computeGeo()
        (compactGap.layoutParams as LinearLayout.LayoutParams).width = geo.camD + dp(10)
        compactGap.requestLayout()
    }

    fun onSettingsChanged() {
        if (!attached) return
        refreshGeo()
        if (mode == Mode.CALIBRATE) {
            curW = compactW()
            curH = geo.compactH
            curR = geo.compactH / 2f
            applyPill(curW, curH, curR)
            setWindow(curW, curH)
        } else if (mode != Mode.HIDDEN) {
            setWindow(curW, curH)
        }
    }

    fun onConfigChanged() {
        if (!attached) return
        refreshGeo()
        if (isLandscape()) {
            hideNow()
        } else if (calibrate) {
            setCalibrate(true)
        } else if (mode != Mode.HIDDEN) {
            setWindow(curW, curH)
        } else {
            setWindow(1, 1)
        }
    }

    // ───────────────────────── cửa sổ + hiệu ứng ─────────────────────────

    /**
     * Cửa sổ có chiều ngang và vị trí X CỐ ĐỊNH (rộng bằng màn hình, tâm đặt tại lỗ camera) suốt đời overlay.
     * Chỉ chiều cao đổi, mà viên thuốc bám mép trên nên chiều cao trễ một nhịp cũng không làm nó xê dịch.
     * Trước đây cửa sổ co/giãn ngang theo viên thuốc: hệ thống đổi kích thước cửa sổ chậm hơn vài khung hình
     * so với lúc view bố cục lại, nên viên thuốc bị "nảy" sang trái rồi sang phải mỗi lần giãn ra/thu vào.
     */
    private var appliedW = -1
    private var appliedH = -1
    private var appliedX = Int.MIN_VALUE
    private var appliedY = Int.MIN_VALUE
    private var appliedFlags = -1

    @Suppress("UNUSED_PARAMETER")
    private fun setWindow(pillW: Int, pillH: Int) {
        if (!attached) return
        val w = geo.screenW
        val h = max(pillH, geo.compactH)
        val x = geo.cx - w / 2 + dpf(IslandPrefs.dx(service)).roundToInt()
        val y = geo.top + dpf(IslandPrefs.dy(service)).roundToInt()
        // Bỏ qua khi không có gì đổi: mỗi lần updateViewLayout là một vòng IPC + bố cục lại
        if (w == appliedW && h == appliedH && x == appliedX && y == appliedY && params.flags == appliedFlags) return
        params.width = w
        params.height = h
        params.x = x
        params.y = y
        try {
            wm.updateViewLayout(root, params)
            appliedW = w; appliedH = h; appliedX = x; appliedY = y; appliedFlags = params.flags
        } catch (e: Exception) {
        }
    }

    private fun applyPill(w: Int, h: Int, r: Float) {
        val lp = pill.layoutParams as FrameLayout.LayoutParams
        lp.width = w.coerceAtMost(geo.screenW)
        lp.height = h
        lp.topMargin = max(0, (geo.compactH - h) / 2)
        pill.layoutParams = lp
        pillBg.cornerRadius = r
    }

    private fun animateTo(w: Int, h: Int, r: Float, onEnd: (() -> Unit)? = null) {
        animator?.cancel()
        val fw = curW
        val fh = curH
        val fr = curR
        if (fw == w && fh == h) {
            applyPill(w, h, r)
            curR = r
            setWindow(w, h)
            onEnd?.invoke()
            return
        }
        val slack = dp(24)
        setWindow(max(fw, w) + slack, max(fh, h) + slack)
        val a = ValueAnimator.ofFloat(0f, 1f)
        if (reducedMotion()) {
            a.duration = 160
            a.interpolator = DecelerateInterpolator()
        } else {
            a.duration = 520
            a.interpolator = SpringInterpolator()
        }
        a.addUpdateListener {
            val t = it.animatedValue as Float
            curW = (fw + (w - fw) * t).roundToInt().coerceAtLeast(1)
            curH = (fh + (h - fh) * t).roundToInt().coerceAtLeast(1)
            curR = fr + (r - fr) * t
            applyPill(curW, curH, curR)
        }
        a.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (cancelled) return
                curW = w
                curH = h
                curR = r
                applyPill(w, h, r)
                setWindow(w, h)
                onEnd?.invoke()
            }
        })
        animator = a
        a.start()
    }

    private fun fadeIn(v: View) {
        v.animate().cancel()
        v.alpha = 0f
        v.animate().alpha(1f).setStartDelay(140).setDuration(220).start()
    }

    /** Hiện nội dung: bắt đầu từ lỗ camera rồi giãn ra. */
    private fun present(w: Int, h: Int, r: Float, compact: Boolean, content: View?, fade: Boolean) {
        if (!attached) return
        val wasHidden = root.visibility != View.VISIBLE
        if (wasHidden) {
            animator?.cancel()
            curW = geo.camD
            curH = geo.camD
            curR = geo.camD / 2f
            applyPill(curW, curH, curR)
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            root.visibility = View.VISIBLE
        }
        compactRow.visibility = if (compact) View.VISIBLE else View.GONE
        expandedHost.visibility = if (compact) View.GONE else View.VISIBLE
        expandedHost.removeAllViews()
        if (content != null) expandedHost.addView(content)
        val shown = if (compact) compactRow else expandedHost
        shown.animate().cancel()
        if (fade || wasHidden) fadeIn(shown) else shown.alpha = 1f
        animateTo(w, h, r)
    }

    private fun hideNow() {
        animator?.cancel()
        cancelTimers()
        mode = Mode.HIDDEN
        count = 0
        compactRow.animate().cancel()
        expandedHost.animate().cancel()
        root.visibility = View.INVISIBLE
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        curW = geo.camD
        curH = geo.camD
        curR = geo.camD / 2f
        applyPill(curW, curH, curR)
        setWindow(1, 1)
    }

    private fun goHidden() {
        cancelTimers()
        mode = Mode.HIDDEN
        count = 0
        if (!attached || root.visibility != View.VISIBLE) return
        if (reducedMotion()) {
            hideNow()
            return
        }
        compactRow.animate().alpha(0f).setStartDelay(0).setDuration(120).start()
        expandedHost.animate().alpha(0f).setStartDelay(0).setDuration(120).start()
        animateTo(geo.camD, geo.camD, geo.camD / 2f) {
            if (mode == Mode.HIDDEN) hideNow()
        }
    }

    private fun cancelTimers() {
        handler.removeCallbacks(hideRunnable)
        handler.removeCallbacks(collapseRunnable)
        handler.removeCallbacks(tick)
    }

    /** Chạm vào island thì gia hạn thời gian hiển thị. */
    private fun extendTimer() {
        when (mode) {
            Mode.NOTIF -> {
                handler.removeCallbacks(collapseRunnable)
                handler.postDelayed(collapseRunnable, 4000)
            }
            Mode.COMPACT -> {
                handler.removeCallbacks(hideRunnable)
                handler.postDelayed(hideRunnable, 3500)
            }
            Mode.MUSIC -> {
                handler.removeCallbacks(hideRunnable)
                handler.postDelayed(hideRunnable, 6000)
            }
            else -> {}
        }
    }

    // ───────────────────────── thông báo ─────────────────────────

    fun onNotif(n: IslandNotif) {
        if (!attached || calibrate || !featureOn() || isLandscape()) return
        // Cùng app, cùng nội dung trong 10 giây (tóm tắt nhóm + tin con): chỉ hiện một lần
        val sig = n.pkg + "|" + n.title + "|" + n.text
        val now = SystemClock.elapsedRealtime()
        if (sig == lastSig && now - lastSigAt < 10_000) return
        lastSig = sig
        lastSigAt = now
        count++
        lastNotif = n
        showNotif(n)
    }

    private fun showNotif(n: IslandNotif) {
        cancelTimers()
        val swap = mode != Mode.NOTIF
        mode = Mode.NOTIF
        val content = buildNotif(n)
        val h = measureContent(content)
        present(geo.expandedW, h, dpf(30f), false, content, swap)
        handler.postDelayed(collapseRunnable, 4000)
    }

    private fun showCompact() {
        cancelTimers()
        mode = Mode.COMPACT
        bindCompact(false)
        present(compactW(), geo.compactH, geo.compactH / 2f, true, null, true)
        handler.postDelayed(hideRunnable, 3500)
    }

    private fun measureContent(c: View): Int {
        c.measure(
            View.MeasureSpec.makeMeasureSpec(geo.expandedW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(geo.screenH / 2, View.MeasureSpec.AT_MOST)
        )
        return max(c.measuredHeight, geo.compactH * 2)
    }

    private fun bindCompact(cal: Boolean) {
        compactLeft.removeAllViews()
        compactRight.removeAllViews()
        val sz = (geo.compactH * 0.74f).roundToInt()
        compactLeft.setPadding((geo.compactH * 0.18f).roundToInt(), 0, 0, 0)
        compactRight.setPadding(0, 0, dp(12), 0)
        if (cal) {
            compactLeft.addView(
                View(service).apply { background = rounded(LIME, 100f) },
                FrameLayout.LayoutParams(sz, sz, Gravity.START or Gravity.CENTER_VERTICAL)
            )
            compactRight.addView(
                View(service).apply { background = rounded(LIME, 100f) },
                FrameLayout.LayoutParams(dp(10), dp(10), Gravity.END or Gravity.CENTER_VERTICAL)
            )
        } else {
            compactLeft.addView(
                iconView(lastNotif?.icon),
                FrameLayout.LayoutParams(sz, sz, Gravity.START or Gravity.CENTER_VERTICAL)
            )
            compactRight.addView(
                tv(count.toString(), 13f, LIME, true),
                FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.CENTER_VERTICAL)
            )
        }
    }

    private fun buildNotif(n: IslandNotif): View {
        val locked = service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val title = if (locked) n.appLabel else n.title
        val text = if (locked) "Thông báo mới" else n.text
        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), geo.compactH + dp(4), dp(20), dp(18))
        }
        row.addView(iconView(n.largeIcon ?: n.icon), LinearLayout.LayoutParams(dp(44), dp(44)))
        val col = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(title, 16f, Color.WHITE, true))
        col.addView(tv(text, 14f, SOFT))
        row.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) })
        row.addView(tv("bây giờ", 12f, MUTED).apply { setPadding(dp(8), 0, 0, 0) })
        return row
    }

    private fun open(n: IslandNotif) {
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
        goHidden()
    }

    // ───────────────────────── nhạc ─────────────────────────

    private fun keyOf(m: IslandMusic) = m.controller.packageName + "|" + m.title

    fun onMusic(m: IslandMusic?) {
        music = m
        if (!attached) return
        if (m == null || !m.playing) {
            wasPlaying = false
            if (mode == Mode.MUSIC) refreshMusic()
            return
        }
        val key = keyOf(m)
        val fresh = !wasPlaying || key != lastMusicKey
        wasPlaying = true
        lastMusicKey = key
        if (!featureOn() || isLandscape() || calibrate) return
        if (fresh) {
            // Thông báo đang hiện thì không giành chỗ
            if (mode != Mode.NOTIF && mode != Mode.COMPACT) showMusic()
        } else if (mode == Mode.MUSIC) {
            refreshMusic()
        }
    }

    private fun showMusic() {
        val m = music ?: return
        cancelTimers()
        val swap = mode != Mode.MUSIC
        mode = Mode.MUSIC
        val content = buildMusic(m)
        val h = measureContent(content)
        present(geo.expandedW, h, dpf(34f), false, content, swap)
        handler.post(tick)
        handler.postDelayed(hideRunnable, 6000)
    }

    private fun refreshMusic() {
        val m = music ?: return
        playBtn?.setImageResource(
            if (m.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
        if (m.art != null) coverView?.setImageBitmap(m.art)
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }

    private fun updateProgress() {
        val c = music?.controller ?: return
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

    private fun buildMusic(m: IslandMusic): View {
        val box = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), geo.compactH + dp(4), dp(22), dp(16))
        }
        val cover = ImageView(service).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(LIME, 0xFF3B4A12.toInt())
            ).apply { cornerRadius = dpf(14f) }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            if (m.art != null) setImageBitmap(m.art)
        }
        coverView = cover

        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(cover, LinearLayout.LayoutParams(dp(56), dp(56)))
        val col = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(m.title, 16f, Color.WHITE, true))
        col.addView(tv(m.artist, 14f, MUTED))
        row.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(14) })
        box.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))

        val track = FrameLayout(service).apply { background = rounded(0xFF2A2C24.toInt(), 2f) }
        val fill = View(service).apply { background = rounded(LIME, 2f) }
        track.addView(fill, FrameLayout.LayoutParams(0, MATCH))
        box.addView(track, LinearLayout.LayoutParams(MATCH, dp(4)).apply { topMargin = dp(12) })
        fillView = fill
        fillMaxW = geo.expandedW - dp(44)

        val times = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
        val cur = tv("0:00", 11f, MUTED)
        val tot = tv("", 11f, MUTED)
        times.addView(cur, LinearLayout.LayoutParams(0, WRAP, 1f))
        times.addView(tot)
        box.addView(times, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        curTv = cur
        totTv = tot

        val controls = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val prev = ImageView(service).apply {
            setImageResource(android.R.drawable.ic_media_previous)
            setColorFilter(Color.WHITE)
        }
        val next = ImageView(service).apply {
            setImageResource(android.R.drawable.ic_media_next)
            setColorFilter(Color.WHITE)
        }
        val play = ImageView(service).apply {
            setImageResource(
                if (m.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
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
        box.addView(controls, LinearLayout.LayoutParams(MATCH, dp(40)).apply { topMargin = dp(8) })

        prev.setOnClickListener { music?.controller?.transportControls?.skipToPrevious(); extendTimer() }
        next.setOnClickListener { music?.controller?.transportControls?.skipToNext(); extendTimer() }
        play.setOnClickListener {
            val c = music?.controller
            if (c != null) {
                if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause()
                else c.transportControls.play()
            }
            extendTimer()
        }
        return box
    }

    private fun openPlayer() {
        try { music?.controller?.sessionActivity?.send() } catch (e: Exception) {}
        goHidden()
    }

    // ───────────────────────── căn chỉnh ─────────────────────────

    fun setCalibrate(on: Boolean) {
        calibrate = on
        if (!attached) return
        if (on) {
            if (isLandscape()) return
            cancelTimers()
            mode = Mode.CALIBRATE
            bindCompact(true)
            present(compactW(), geo.compactH, geo.compactH / 2f, true, null, true)
        } else if (mode == Mode.CALIBRATE) {
            goHidden()
        }
    }

    // ───────────────────────── cử chỉ ─────────────────────────

    private val gestures = object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            when (mode) {
                Mode.COMPACT -> lastNotif?.let { showNotif(it) }
                Mode.NOTIF -> lastNotif?.let { open(it) }
                Mode.MUSIC -> openPlayer()
                else -> {}
            }
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            // Vuốt lên để đóng
            if (mode != Mode.CALIBRATE && mode != Mode.HIDDEN && velocityY < -800f) {
                goHidden()
                return true
            }
            return false
        }
    }

    // ───────────────────────── tiện ích view ─────────────────────────

    private fun rounded(color: Int, radiusDp: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dpf(radiusDp)
    }

    private fun tv(s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(service).apply {
        text = s
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun iconView(d: Drawable?): ImageView = ImageView(service).apply {
        setImageDrawable(d)
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFF3D7EFF.toInt())
        }
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
    }
}

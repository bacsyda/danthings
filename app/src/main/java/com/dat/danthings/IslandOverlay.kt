package com.dat.danthings

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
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
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
private const val MAX_ICONS = 3
private val LIME = 0xFFD1E56C.toInt()
private val DARK = 0xFF1F2600.toInt()
private val MUTED = 0xFF9C9E8D.toInt()
private val SOFT = 0xFFC9CBBD.toInt()

/** Hiệu ứng nảy nhẹ khi island giãn ra / thu lại. */
private class SpringInterpolator(
    private val damping: Float = 6.5f,
    private val frequency: Float = 9f
) : TimeInterpolator {
    override fun getInterpolation(t: Float): Float = 1f - exp(-damping * t) * cos(frequency * t)
}

/** Hình island kiểu notch: dính sát mép trên màn hình, chỉ bo hai góc dưới. */
private class NotchPill(ctx: Context) : FrameLayout(ctx) {
    private val bg = GradientDrawable().apply { setColor(Color.BLACK) }

    init {
        background = bg
        clipToOutline = true
    }

    fun setBottomRadius(r: Float) {
        bg.cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
    }
}

/** Biểu tượng 3 thanh nhấp nháy khi đang phát nhạc. */
private class EqView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LIME }
    private val rect = RectF()
    private var phase = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 900
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    fun setPlaying(on: Boolean) {
        if (on) {
            if (!anim.isStarted) anim.start()
        } else {
            anim.cancel()
            phase = 0f
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val barW = w / 5f
        for (i in 0 until 3) {
            val s = abs(sin((phase + i / 3f) * Math.PI)).toFloat()
            val bh = h * (0.3f + 0.7f * s)
            val l = i * 2 * barW
            rect.set(l, (h - bh) / 2f, l + barW, (h + bh) / 2f)
            c.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
        }
    }
}

/**
 * Island kiểu "iPhone Notch": hình đen dính mép trên màn hình, đáy ngang đáy camera, LUÔN hiện.
 *
 * HAI cửa sổ, kích thước cố định, không bao giờ co giãn theo viên thuốc (co giãn cửa sổ là nguyên nhân
 * gây giật trái-phải trước đây):
 *  - restWin: hẹp, luôn hiện. Vẽ notch lúc rảnh: icon các app đang có thông báo (trái), biểu tượng nhạc (phải).
 *    Bấm vào để mở danh sách thông báo / trình phát nhạc.
 *  - expWin: rộng bằng màn hình, chỉ hiện khi island mở rộng (thông báo mới, danh sách, nhạc). Chỉ đổi chiều
 *    cao; viên thuốc bám mép trên nên chiều cao trễ một nhịp không làm nó xê dịch. Lúc đóng thì vô hình và
 *    không nhận chạm nên không chặn thanh trạng thái.
 *
 * Hình học lấy từ chính lỗ camera (Display.cutout), có kiểm tra chéo với chiều cao thanh trạng thái.
 */
class IslandOverlay(private val service: AccessibilityService) {

    private enum class Mode { OFF, REST, NOTIF, MUSIC, LIST, CALIBRATE }

    private class Geo(
        val screenW: Int,
        val screenH: Int,
        val cx: Int,
        val camD: Int,
        val camCy: Int,
        val notchH: Int,
        val expandedW: Int
    )

    private val wm: WindowManager = service.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val density = service.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun dpf(v: Float): Float = v * density

    /** Một cửa sổ overlay. Có nhớ lần đặt trước để bỏ qua updateViewLayout thừa. */
    private inner class Win(name: String) {
        val root = FrameLayout(service).apply {
            clipChildren = false
            clipToPadding = false
            visibility = View.INVISIBLE
        }
        val params = WindowManager.LayoutParams(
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
            title = name
        }
        var attached = false
        private var aw = -1
        private var ah = -1
        private var ax = Int.MIN_VALUE
        private var ay = Int.MIN_VALUE
        private var af = -1

        fun attach() {
            attached = try {
                wm.addView(root, params)
                true
            } catch (e: Exception) {
                false
            }
        }

        fun detach() {
            if (attached) {
                try { wm.removeView(root) } catch (e: Exception) {}
            }
            attached = false
        }

        fun setTouchable(on: Boolean) {
            params.flags = if (on) {
                params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } else {
                params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
        }

        fun place(x: Int, y: Int, w: Int, h: Int) {
            if (!attached) return
            if (w == aw && h == ah && x == ax && y == ay && params.flags == af) return
            params.width = w
            params.height = h
            params.x = x
            params.y = y
            try {
                wm.updateViewLayout(root, params)
                aw = w; ah = h; ax = x; ay = y; af = params.flags
            } catch (e: Exception) {
            }
        }
    }

    private val restWin = Win("DanthingsIslandRest")
    private val expWin = Win("DanthingsIslandExpand")

    // ───── view: notch lúc rảnh ─────
    private val restPill = NotchPill(service).apply { contentDescription = "Dynamic Island" }
    private val restRow = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
    private val restLeft = FrameLayout(service)
    private val restGap = View(service)
    private val restRight = FrameLayout(service)
    private val eq by lazy { EqView(service) }

    // ───── view: phần mở rộng ─────
    private val expPill = NotchPill(service)
    private val expHost = FrameLayout(service)

    // ───── trạng thái ─────
    private var attached = false
    private lateinit var geo: Geo
    private var mode = Mode.OFF
    private var calibrate = false

    private var restCurW = 1
    private var restAnim: ValueAnimator? = null
    private var expCurW = 1
    private var expCurH = 1
    private var expCurR = 0f
    private var expAnim: ValueAnimator? = null

    private var lastNotif: IslandNotif? = null
    private var lastSig = ""
    private var lastSigAt = 0L

    private var music: IslandMusic? = null
    private var coverView: ImageView? = null
    private var playBtn: ImageView? = null
    private var fillView: View? = null
    private var fillMaxW = 0
    private var curTv: TextView? = null
    private var totTv: TextView? = null

    private val restRunnable = Runnable { enterRest() }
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

        restRow.addView(restLeft, LinearLayout.LayoutParams(0, MATCH, 1f))
        restRow.addView(restGap, LinearLayout.LayoutParams(gapCam(), 1))
        restRow.addView(restRight, LinearLayout.LayoutParams(0, MATCH, 1f))
        restPill.addView(restRow, FrameLayout.LayoutParams(MATCH, MATCH))
        restWin.root.addView(
            restPill,
            FrameLayout.LayoutParams(1, geo.notchH, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        )
        expPill.addView(expHost, FrameLayout.LayoutParams(MATCH, WRAP))
        expWin.root.addView(
            expPill,
            FrameLayout.LayoutParams(1, 1, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        )

        val restDetector = GestureDetector(service, restGestures)
        restWin.root.setOnTouchListener { _, e ->
            restDetector.onTouchEvent(e)
            true
        }
        val expDetector = GestureDetector(service, expGestures)
        expPill.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) extendTimer()
            expDetector.onTouchEvent(e)
            true
        }
        // Chạm ra ngoài phần mở rộng thì thu lại
        expWin.root.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) enterRest()
            true
        }

        restWin.attach()
        expWin.attach()
        if (!restWin.attached || !expWin.attached) {
            restWin.detach()
            expWin.detach()
            return
        }
        attached = true
        placeWindows()
        music = IslandHub.lastMusic
        enterRest()
    }

    fun detach() {
        handler.removeCallbacksAndMessages(null)
        restAnim?.cancel()
        expAnim?.cancel()
        restWin.detach()
        expWin.detach()
        attached = false
    }

    // ───────────────────────── môi trường ─────────────────────────

    private fun isLandscape() =
        service.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun featureOn() = FeatureStore.isEnabled(service, Features.DYNAMIC_ISLAND)

    private fun canShow() = attached && !calibrate && featureOn() && !isLandscape()

    private fun reducedMotion(): Boolean =
        !ValueAnimator.areAnimatorsEnabled() ||
            Settings.Global.getFloat(service.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    private fun statusBarHeight(): Int {
        val id = service.resources.getIdentifier("status_bar_height", "dimen", "android")
        val h = if (id > 0) service.resources.getDimensionPixelSize(id) else 0
        return if (h in dp(16)..dp(64)) h else dp(28)
    }

    /**
     * Notch dính mép trên, đáy ngang đáy lỗ camera. Thanh "Dọc" ở trang căn chỉnh cộng/trừ vào độ cao này.
     */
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
        val notchH = (camCy + camD / 2 + dpf(IslandPrefs.dy(service)).roundToInt()).coerceIn(dp(16), dp(80))
        return Geo(sw, sh, cx, camD, camCy, notchH, sw - dp(16))
    }

    private fun refreshGeo() {
        geo = computeGeo()
        (restGap.layoutParams as LinearLayout.LayoutParams).width = gapCam()
        restGap.requestLayout()
        (restPill.layoutParams as FrameLayout.LayoutParams).height = geo.notchH
    }

    fun onSettingsChanged() {
        if (!attached) return
        refreshGeo()
        placeWindows()
        when (mode) {
            Mode.CALIBRATE -> {
                bindRest(true)
                applyRest(restW(), restR())
            }
            Mode.REST -> applyRest(restW(), restR())
            else -> {}
        }
    }

    fun onConfigChanged() {
        if (!attached) return
        refreshGeo()
        placeWindows()
        when {
            isLandscape() -> goOff()
            calibrate -> setCalibrate(true)
            mode == Mode.OFF -> enterRest()
            else -> {}
        }
    }

    // ───────────────────────── kích thước notch + cửa sổ ─────────────────────────

    private fun gapCam() = geo.camD + dp(8)

    /** Cỡ icon: vừa trong phần notch nằm dưới tâm camera, để đáy notch vẫn ngang đáy camera. */
    private fun iconSz() = (2 * (geo.notchH - geo.camCy) - dp(1)).coerceIn(dp(10), dp(22))

    private fun apps(): List<IslandNotif> = IslandHub.active.distinctBy { it.pkg }

    private fun musicPlaying() = music?.playing == true

    private fun leftContentW(): Int {
        val n = min(apps().size, MAX_ICONS)
        return if (n == 0) 0 else n * iconSz() + (n - 1) * dp(4)
    }

    private fun rightContentW(): Int = when {
        musicPlaying() -> iconSz()
        apps().size > MAX_ICONS -> dp(24)
        else -> 0
    }

    private fun wingW(cal: Boolean = mode == Mode.CALIBRATE): Int {
        val content = if (cal) iconSz() else max(leftContentW(), rightContentW())
        return if (content > 0) content + dp(15) else dp(10)
    }

    private fun dwPx() = dpf(IslandPrefs.dw(service)).roundToInt()

    /** Bề ngang notch lúc rảnh: ôm lỗ camera + hai cánh chứa icon. */
    private fun restW(): Int =
        (gapCam() + 2 * wingW() + dwPx()).coerceIn(geo.camD + dp(16), restWinW())

    private fun restR(): Float = min(geo.notchH * 0.5f, restW() / 2f)

    /** Cửa sổ hẹp cố định, đủ chứa notch đầy icon nhất. */
    private fun restWinW(): Int {
        val maxWing = dp(15) + MAX_ICONS * iconSz() + (MAX_ICONS - 1) * dp(4)
        return min(geo.screenW - dp(8), gapCam() + 2 * maxWing + max(0, dwPx()) + dp(8))
    }

    private fun dxPx() = dpf(IslandPrefs.dx(service)).roundToInt()
    private fun restX() = geo.cx - restWinW() / 2 + dxPx()
    private fun expX() = geo.cx - geo.screenW / 2 + dxPx()

    private fun syncRestWin() = restWin.place(restX(), 0, restWinW(), geo.notchH)

    private fun setExpWindowH(h: Int) = expWin.place(expX(), 0, geo.screenW, max(h, geo.notchH))

    private fun placeWindows() {
        syncRestWin()
        val shown = expWin.root.visibility == View.VISIBLE
        setExpWindowH(if (shown) max(expCurH, geo.notchH) + dp(24) else geo.notchH)
    }

    // ───────────────────────── notch lúc rảnh ─────────────────────────

    private fun applyRest(w: Int, r: Float) {
        val lp = restPill.layoutParams as FrameLayout.LayoutParams
        lp.width = w.coerceAtMost(restWinW())
        lp.height = geo.notchH
        lp.topMargin = 0
        restPill.layoutParams = lp
        restPill.setBottomRadius(r)
        restCurW = w
    }

    private fun animateRest(w: Int, r: Float) {
        restAnim?.cancel()
        val fw = restCurW
        if (restWin.root.visibility != View.VISIBLE || fw == w || reducedMotion()) {
            applyRest(w, r)
            return
        }
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 380
        a.interpolator = SpringInterpolator()
        a.addUpdateListener {
            val t = it.animatedValue as Float
            applyRest((fw + (w - fw) * t).roundToInt().coerceAtLeast(1), r)
        }
        a.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) {
                if (!cancelled) applyRest(w, r)
            }
        })
        restAnim = a
        a.start()
    }

    /** Dựng lại hai cánh: icon app đang có thông báo (trái), nhạc hoặc "+N" (phải). */
    private fun bindRest(cal: Boolean) {
        restLeft.removeAllViews()
        restRight.removeAllViews()
        val sz = iconSz()
        val top = (geo.camCy - sz / 2).coerceAtLeast(0)
        restLeft.setPadding(dp(9), 0, 0, 0)
        restRight.setPadding(0, 0, dp(9), 0)
        if (cal) {
            restLeft.addView(
                View(service).apply { background = rounded(LIME, 100f) },
                FrameLayout.LayoutParams(sz, sz, Gravity.START or Gravity.TOP).apply { topMargin = top }
            )
            restRight.addView(
                View(service).apply { background = rounded(LIME, 100f) },
                FrameLayout.LayoutParams(sz, sz, Gravity.END or Gravity.TOP).apply { topMargin = top }
            )
            return
        }
        val list = apps()
        val shown = list.take(MAX_ICONS)
        if (shown.isNotEmpty()) {
            val row = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
            shown.forEachIndexed { i, n ->
                row.addView(iconView(n.icon), LinearLayout.LayoutParams(sz, sz).apply {
                    if (i > 0) marginStart = dp(4)
                })
            }
            restLeft.addView(
                row,
                FrameLayout.LayoutParams(WRAP, WRAP, Gravity.START or Gravity.TOP).apply { topMargin = top }
            )
        }
        when {
            musicPlaying() -> {
                eq.setPlaying(true)
                restRight.addView(
                    eq,
                    FrameLayout.LayoutParams(sz, sz, Gravity.END or Gravity.TOP).apply { topMargin = top }
                )
            }
            list.size > shown.size -> restRight.addView(
                tv("+${list.size - shown.size}", 11f, LIME, true).apply { gravity = Gravity.CENTER_VERTICAL },
                FrameLayout.LayoutParams(WRAP, sz, Gravity.END or Gravity.TOP).apply { topMargin = top }
            )
        }
    }

    /** Vào trạng thái nghỉ: notch luôn hiện, thu phần mở rộng (nếu có). */
    private fun enterRest() {
        if (!attached) return
        if (!featureOn() || isLandscape()) {
            goOff()
            return
        }
        cancelTimers()
        mode = Mode.REST
        bindRest(false)
        val firstShow = restWin.root.visibility != View.VISIBLE
        restWin.setTouchable(true)
        restWin.root.visibility = View.VISIBLE
        syncRestWin()
        if (firstShow) applyRest(restW(), restR()) else animateRest(restW(), restR())
        closeExp()
    }

    private fun goOff() {
        cancelTimers()
        restAnim?.cancel()
        mode = Mode.OFF
        restWin.root.visibility = View.INVISIBLE
        restWin.setTouchable(false)
        syncRestWin()
        hideExpNow()
    }

    // ───────────────────────── phần mở rộng ─────────────────────────

    private fun applyExp(w: Int, h: Int, r: Float) {
        val lp = expPill.layoutParams as FrameLayout.LayoutParams
        lp.width = w.coerceAtMost(geo.screenW)
        lp.height = h
        lp.topMargin = 0
        expPill.layoutParams = lp
        expPill.setBottomRadius(r)
    }

    private fun animateExp(w: Int, h: Int, r: Float, onEnd: (() -> Unit)? = null) {
        expAnim?.cancel()
        val fw = expCurW
        val fh = expCurH
        val fr = expCurR
        if (fw == w && fh == h) {
            applyExp(w, h, r)
            expCurR = r
            setExpWindowH(h)
            onEnd?.invoke()
            return
        }
        // Mở cửa sổ đủ cao TRƯỚC khi viên thuốc giãn ra (chỉ chiều cao, ngang giữ nguyên)
        setExpWindowH(max(fh, h) + dp(24))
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
            expCurW = (fw + (w - fw) * t).roundToInt().coerceAtLeast(1)
            expCurH = (fh + (h - fh) * t).roundToInt().coerceAtLeast(1)
            expCurR = fr + (r - fr) * t
            applyExp(expCurW, expCurH, expCurR)
        }
        a.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) {
                if (cancelled) return
                expCurW = w
                expCurH = h
                expCurR = r
                applyExp(w, h, r)
                setExpWindowH(h)
                onEnd?.invoke()
            }
        })
        expAnim = a
        a.start()
    }

    private fun fadeIn(v: View) {
        v.animate().cancel()
        v.alpha = 0f
        v.animate().alpha(1f).setStartDelay(140).setDuration(220).start()
    }

    /** Mở rộng từ chính hình notch đang có, giãn xuống + sang hai bên. */
    private fun openExp(content: View, h: Int, r: Float, fade: Boolean) {
        val fresh = expWin.root.visibility != View.VISIBLE
        if (fresh) {
            expAnim?.cancel()
            expCurW = restCurW
            expCurH = geo.notchH
            expCurR = restR()
            applyExp(expCurW, expCurH, expCurR)
            expWin.setTouchable(true)
            setExpWindowH(geo.notchH + dp(24))
            expWin.root.visibility = View.VISIBLE
        }
        expHost.animate().cancel()
        expHost.removeAllViews()
        expHost.addView(content)
        if (fresh || fade) fadeIn(expHost) else expHost.alpha = 1f
        animateExp(geo.expandedW, h, r)
    }

    /** Thu về đúng hình notch lúc rảnh rồi ẩn cửa sổ mở rộng; notch bên dưới giống hệt nên không chớp. */
    private fun closeExp() {
        if (expWin.root.visibility != View.VISIBLE) return
        expHost.animate().cancel()
        expHost.animate().alpha(0f).setStartDelay(0).setDuration(100).start()
        animateExp(restW(), geo.notchH, restR()) { hideExpNow() }
    }

    private fun hideExpNow() {
        expAnim?.cancel()
        expHost.animate().cancel()
        expHost.removeAllViews()
        expHost.alpha = 1f
        expWin.root.visibility = View.INVISIBLE
        expWin.setTouchable(false)
        expCurH = geo.notchH
        setExpWindowH(geo.notchH)
    }

    private fun cancelTimers() {
        handler.removeCallbacks(restRunnable)
        handler.removeCallbacks(tick)
    }

    /** Chạm vào island thì gia hạn thời gian hiển thị. */
    private fun extendTimer() {
        val ms = when (mode) {
            Mode.NOTIF -> 4000L
            Mode.MUSIC -> 6000L
            Mode.LIST -> 10000L
            else -> return
        }
        handler.removeCallbacks(restRunnable)
        handler.postDelayed(restRunnable, ms)
    }

    // ───────────────────────── thông báo mới ─────────────────────────

    fun onNotif(n: IslandNotif) {
        if (!canShow()) return
        // Cùng app, cùng nội dung trong 10 giây (tóm tắt nhóm + tin con): chỉ hiện một lần
        val sig = n.pkg + "|" + n.title + "|" + n.text
        val now = SystemClock.elapsedRealtime()
        if (sig == lastSig && now - lastSigAt < 10_000) return
        lastSig = sig
        lastSigAt = now
        lastNotif = n
        // Đang xem danh sách thì để danh sách tự cập nhật (qua onActive), không bung thẻ chồng lên
        if (mode == Mode.LIST) return
        showNotif(n)
    }

    private fun showNotif(n: IslandNotif) {
        cancelTimers()
        val swap = mode != Mode.NOTIF
        mode = Mode.NOTIF
        val content = buildNotif(n)
        val h = measureContent(content)
        openExp(content, h, dpf(30f), swap)
        handler.postDelayed(restRunnable, 4000)
    }

    private fun measureContent(c: View): Int {
        c.measure(
            View.MeasureSpec.makeMeasureSpec(geo.expandedW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(min(geo.screenH / 2, dp(460)), View.MeasureSpec.AT_MOST)
        )
        return max(c.measuredHeight, geo.notchH * 2)
    }

    private fun buildNotif(n: IslandNotif): View {
        val locked = service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val title = if (locked) n.appLabel else n.title
        val text = if (locked) "Thông báo mới" else n.text
        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), geo.notchH + dp(4), dp(20), dp(18))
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
        enterRest()
    }

    // ───────────────────────── danh sách thông báo ─────────────────────────

    /** Danh sách thông báo đang có thay đổi (do service đẩy sang). */
    fun onActive(list: List<IslandNotif>) {
        if (!attached) return
        when (mode) {
            Mode.REST -> {
                bindRest(false)
                animateRest(restW(), restR())
            }
            Mode.LIST -> if (list.isEmpty()) enterRest() else showList(true)
            Mode.NOTIF, Mode.MUSIC -> bindRest(false)
            else -> {}
        }
    }

    private fun showList(refresh: Boolean) {
        val items = IslandHub.active
        if (items.isEmpty()) {
            enterRest()
            return
        }
        cancelTimers()
        val swap = !refresh && mode != Mode.LIST
        mode = Mode.LIST
        val content = buildList(items)
        val h = measureContent(content)
        openExp(content, h, dpf(30f), swap)
        handler.postDelayed(restRunnable, 10000)
    }

    private fun buildList(items: List<IslandNotif>): View {
        val locked = service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val box = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), geo.notchH + dp(6), dp(16), dp(14))
        }
        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            tv("Thông báo · ${items.size}", 15f, Color.WHITE, true),
            LinearLayout.LayoutParams(0, WRAP, 1f)
        )
        header.addView(tv("Xóa tất cả", 13f, LIME, true).apply {
            setPadding(dp(10), dp(6), dp(2), dp(6))
            setOnClickListener { IslandHub.dismissAll() }
        })
        box.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))

        val col = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        items.take(30).forEach { col.addView(listRow(it, locked)) }
        val scroll = ScrollView(service).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(col)
        }
        box.addView(scroll, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
        return box
    }

    private fun listRow(n: IslandNotif, locked: Boolean): View {
        val title = if (locked) n.appLabel else n.title.ifBlank { n.appLabel }
        val text = if (locked) "Thông báo mới" else n.text
        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(7), 0, dp(7))
            isClickable = true
            setOnClickListener { open(n) }
        }
        row.addView(iconView(n.icon), LinearLayout.LayoutParams(dp(34), dp(34)))
        val col = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(title, 14f, Color.WHITE, true))
        if (text.isNotBlank()) col.addView(tv(text, 13f, SOFT))
        row.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(10) })
        row.addView(tv("✕", 14f, MUTED).apply {
            setPadding(dp(12), dp(8), dp(4), dp(8))
            setOnClickListener { IslandHub.dismiss(n.key) }
        })
        return row
    }

    // ───────────────────────── nhạc ─────────────────────────

    /**
     * Nhạc/video đang phát CHỈ đổi biểu tượng ở cánh phải của notch, KHÔNG tự bung thẻ to nữa
     * (trước đây mỗi lần phát/đổi video YouTube là bung thẻ che nội dung). Bấm vào mới mở trình phát.
     */
    fun onMusic(m: IslandMusic?) {
        music = m
        if (!attached) return
        when (mode) {
            Mode.REST -> {
                bindRest(false)
                animateRest(restW(), restR())
            }
            Mode.MUSIC -> if (m == null) enterRest() else refreshMusic()
            Mode.NOTIF, Mode.LIST -> bindRest(false)
            else -> {}
        }
    }

    private fun showMusic() {
        val m = music ?: return
        cancelTimers()
        val swap = mode != Mode.MUSIC
        mode = Mode.MUSIC
        val content = buildMusic(m)
        val h = measureContent(content)
        openExp(content, h, dpf(34f), swap)
        handler.post(tick)
        handler.postDelayed(restRunnable, 6000)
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
            setPadding(dp(22), geo.notchH + dp(4), dp(22), dp(16))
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
        enterRest()
    }

    // ───────────────────────── căn chỉnh ─────────────────────────

    fun setCalibrate(on: Boolean) {
        calibrate = on
        if (!attached) return
        if (on) {
            if (isLandscape()) return
            cancelTimers()
            hideExpNow()
            mode = Mode.CALIBRATE
            bindRest(true)
            restWin.setTouchable(false)
            restWin.root.visibility = View.VISIBLE
            syncRestWin()
            applyRest(restW(), restR())
        } else if (mode == Mode.CALIBRATE) {
            enterRest()
        }
    }

    // ───────────────────────── cử chỉ ─────────────────────────

    /** Notch lúc rảnh: bấm nửa phải khi đang phát nhạc -> trình phát; còn lại -> danh sách thông báo. */
    private val restGestures = object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (mode != Mode.REST) return true
            val right = e.x >= restWin.root.width / 2f
            when {
                right && musicPlaying() -> showMusic()
                IslandHub.active.isNotEmpty() -> showList(false)
                music != null -> showMusic()
            }
            return true
        }
    }

    private val expGestures = object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            when (mode) {
                Mode.NOTIF -> lastNotif?.let { open(it) }
                Mode.MUSIC -> openPlayer()
                else -> {}
            }
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            // Vuốt lên để thu lại
            if ((mode == Mode.NOTIF || mode == Mode.MUSIC || mode == Mode.LIST) && velocityY < -800f) {
                enterRest()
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
        // Drawable dùng chung giữa nhiều view sẽ tranh nhau callback, nên mỗi view lấy một bản riêng
        setImageDrawable(d?.constantState?.newDrawable(service.resources)?.mutate() ?: d)
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFF3D7EFF.toInt())
        }
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
    }
}

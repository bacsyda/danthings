package com.dat.danthings

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.view.accessibility.AccessibilityEvent

/**
 * Nơi vẽ island. Cửa sổ TYPE_ACCESSIBILITY_OVERLAY nằm trên cả thanh trạng thái và màn hình khóa,
 * không cần quyền "Hiển thị trên các ứng dụng khác" và được hệ thống giữ sống bền hơn.
 * Dịch vụ này KHÔNG đọc nội dung màn hình (canRetrieveWindowContent = false).
 */
class IslandAccessibilityService : AccessibilityService() {

    var overlay: IslandOverlay? = null
        private set
    private var calibrating = false

    private val featurePrefs: SharedPreferences by lazy {
        getSharedPreferences("features", MODE_PRIVATE)
    }
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Features.DYNAMIC_ISLAND) apply()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        IslandHub.service = this
        featurePrefs.registerOnSharedPreferenceChangeListener(prefListener)
        apply()
    }

    /** Bật/tắt island theo công tắc tính năng (hoặc khi đang ở trang Căn chỉnh). */
    private fun apply() {
        val want = FeatureStore.isEnabled(this, Features.DYNAMIC_ISLAND) || calibrating
        if (want && overlay == null) {
            overlay = IslandOverlay(this).also {
                it.attach()
                if (calibrating) it.setCalibrate(true)
            }
            IslandHub.listener?.requestRefresh()
        } else if (!want) {
            overlay?.detach()
            overlay = null
        }
    }

    fun setCalibrating(on: Boolean) {
        calibrating = on
        if (on) {
            apply()
            overlay?.setCalibrate(true)
        } else {
            overlay?.setCalibrate(false)
            apply()
        }
    }

    fun refreshGeometry() {
        overlay?.onSettingsChanged()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.onConfigChanged()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        try { featurePrefs.unregisterOnSharedPreferenceChangeListener(prefListener) } catch (e: Exception) {}
        overlay?.detach()
        overlay = null
        if (IslandHub.service === this) IslandHub.service = null
    }
}

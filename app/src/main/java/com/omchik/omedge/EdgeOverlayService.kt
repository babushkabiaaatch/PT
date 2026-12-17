package com.omchik.omedge

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.*
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.*
import androidx.savedstate.*

/** Compose needs these owners; a Service has none, so it crashes without them. */
private class OverlayOwner : SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry get() = saved.savedStateRegistry
    init { saved.performRestore(null); registry.currentState = Lifecycle.State.RESUMED }
}

class EdgeOverlayService : Service() {
    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private var handle: View? = null
    private var panel: View? = null
    private var probe: View? = null
    private var snooker: View? = null
    private var snookerLp: LayoutParams? = null

    private fun setHandles(v: Int) { handle?.visibility = v; snooker?.visibility = v }
    private fun snookerY(y: Int) = y + dp(prefs().getInt("hh", 110) / 2 + 40)

    /** Green handle under the main one: opens Snooker Centre directly. */
    private fun showSnookerHandle() {
        if (snooker != null) return
        val view = View(this)
        val r = dp(6).toFloat()
        val green = GradientDrawable().apply {
            setColor(0xCC22A45D.toInt())
            cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
        }
        view.background = InsetDrawable(green, dp(14), 0, 0, 0)
        val lp = LayoutParams(dp(prefs().getInt("hw", 6) + 14), dp(56), LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        lp.y = snookerY(prefs().getInt("y", 0))
        var downX = 0f
        view.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) downX = e.rawX
            if (e.actionMasked == MotionEvent.ACTION_UP && e.rawX - downX < dp(10)) showPanel(true)
            true
        }
        if (Build.VERSION.SDK_INT >= 29) view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            v.systemGestureExclusionRects = listOf(Rect(0, 0, v.width, v.height))
        }
        wm.addView(view, lp)
        snooker = view
        snookerLp = lp
    }
    private var fullscreen = false

    /** Invisible 1px strip: it is told when the app underneath hides the status bar. */
    private fun watchFullscreen() {
        if (probe != null || Build.VERSION.SDK_INT < 30) return
        val view = View(this)
        val lp = LayoutParams(1, LayoutParams.MATCH_PARENT, LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.START
        lp.alpha = 0f
        lp.fitInsetsTypes = 0
        view.setOnApplyWindowInsetsListener { _, insets ->
            fullscreen = !insets.isVisible(WindowInsets.Type.statusBars())
            if (panel == null) setHandles(handleVisibility())
            insets
        }
        wm.addView(view, lp)
        probe = view
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("edge", "Edge handle", NotificationManager.IMPORTANCE_LOW))
        if (intent?.action == "toggle") prefs().edit().putBoolean("hidden", !hidden()).apply()
        fun send(code: Int, name: String) = PendingIntent.getService(this, code,
            Intent(this, javaClass).setAction(name), PendingIntent.FLAG_IMMUTABLE)
        fun button(label: String, code: Int, name: String) = Notification.Action.Builder(null, label, send(code, name)).build()
        val note = Notification.Builder(this, "edge").setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Edge panel is on").setContentText("Tap to open").setContentIntent(send(1, "open"))
            .addAction(button(if (hidden()) "Show handle" else "Hide handle", 2, "toggle"))
            .addAction(button("Turn off", 3, "stop")).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, note)
        if (intent?.action == "stop" || !Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }
        if (intent?.action == "refresh") {
            snooker?.let { runCatching { wm.removeView(it) } }
            snooker = null
            handle?.let { runCatching { wm.removeView(it) } }
            handle = null
        }
        showHandle()
        showSnookerHandle()
        watchFullscreen()
        if (panel == null) setHandles(handleVisibility())
        if (intent?.action == "open") showPanel()
        return START_STICKY
    }

    private fun prefs() = getSharedPreferences("edge", MODE_PRIVATE)
    private fun hidden() = prefs().getBoolean("hidden", false)
    private fun handleVisibility() = if (hidden() || fullscreen) View.GONE else View.VISIBLE

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun showHandle() {
        if (handle != null) return
        val prefs = getSharedPreferences("edge", MODE_PRIVATE)
        val view = View(this)
        val r = dp(6).toFloat()
        val glass = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x66181818, 0x66181818)).apply {
            cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
            setStroke(dp(1), 0x40FFFFFF)
        }
        val thick = prefs.getInt("hw", 6)
        view.background = InsetDrawable(glass, dp(14), 0, 0, 0)
        val lp = LayoutParams(dp(thick + 14), dp(prefs.getInt("hh", 110)), LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        lp.y = prefs.getInt("y", 0)
        var downX = 0f; var downY = 0f; var startY = 0; var moved = false
        view.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startY = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    // Inward swipe opens at once; a mostly vertical drag moves the handle.
                    if (!moved && dx < -dp(12) && -dx > kotlin.math.abs(dy)) showPanel()
                    else if (panel == null && (moved || kotlin.math.abs(dy) > dp(10))) {
                        moved = true; lp.y = startY + dy.toInt(); wm.updateViewLayout(view, lp)
                        snookerLp?.let { s -> s.y = snookerY(lp.y); snooker?.let { wm.updateViewLayout(it, s) } }
                    }
                }
                MotionEvent.ACTION_UP -> if (moved) prefs.edit().putInt("y", lp.y).apply()
                    else if (e.rawX - downX < dp(10)) showPanel()
            }
            true
        }
        // Stops the system back gesture from stealing swipes on the handle.
        if (Build.VERSION.SDK_INT >= 29) view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            v.systemGestureExclusionRects = listOf(Rect(0, 0, v.width, v.height))
        }
        wm.addView(view, lp)
        handle = view
    }

    private fun showPanel(snookerCentre: Boolean = false) {
        if (panel != null) return
        val root = object : FrameLayout(this) {
            override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                if (e.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
                if (e.action == KeyEvent.ACTION_UP) closePanel()
                return true
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) closePanel()
                return super.onTouchEvent(e)
            }
        }
        val owner = OverlayOwner()
        root.setViewTreeLifecycleOwner(owner)
        root.setViewTreeSavedStateRegistryOwner(owner)
        root.addView(ComposeView(this).apply { setContent { if (snookerCentre) SnookerPanel(::closePanel) else EdgePanel(onClose = ::closePanel) } })
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, LayoutParams.TYPE_APPLICATION_OVERLAY,
            0, PixelFormat.TRANSLUCENT)
        // Real frosted blur where the phone allows it; the tint alone otherwise.
        if (Build.VERSION.SDK_INT >= 31) {
            lp.flags = LayoutParams.FLAG_BLUR_BEHIND
            lp.blurBehindRadius = dp(40)
        }
        lp.softInputMode = LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        wm.addView(root, lp)
        panel = root
        setHandles(View.GONE)
    }

    private fun closePanel() {
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
        setHandles(handleVisibility())
    }

    override fun onDestroy() {
        closePanel()
        handle?.let { runCatching { wm.removeView(it) } }
        handle = null
        snooker?.let { runCatching { wm.removeView(it) } }
        snooker = null
        probe?.let { runCatching { wm.removeView(it) } }
        probe = null
        super.onDestroy()
    }
}

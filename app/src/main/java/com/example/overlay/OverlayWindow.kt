package com.example.overlay

import android.app.AppOpsManager
import android.content.Context
import android.graphics.PixelFormat
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/** Whether LiveSub may show its window over other apps. */
fun hasOverlayPermission(context: Context): Boolean {
    if (Settings.canDrawOverlays(context)) return true
    val appOps = context.getSystemService(AppOpsManager::class.java)
    @Suppress("DEPRECATION") // its replacement needs a newer Android than the oldest one supported
    return appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
}

/**
 * What Compose needs around it inside a service's window. Lives as long as the service, so
 * remembered state survives closing and opening the window.
 */
class OverlayLifecycleOwner : ViewModelStoreOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore = ViewModelStore()
    override val savedStateRegistry: SavedStateRegistry get() = savedStateRegistryController.savedStateRegistry

    fun onCreate() {
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    fun onDestroy() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}

/** The floating window itself: opening, moving and resizing it, always fully on screen. */
class OverlayWindow(private val context: Context, private val owner: OverlayLifecycleOwner) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var view: View? = null
    private val params = WindowManager.LayoutParams(
        0, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    val isOpen: Boolean get() = view != null
    var isResizing = false
        private set

    /** Throws if the phone refuses the window. [widthDp] 0 means the default width. */
    fun open(widthDp: Int, content: @Composable () -> Unit) {
        params.width = if (widthDp > 0) clampWidth(px(widthDp)) else (screenWidth * 0.92f).toInt().coerceAtMost(px(440))
        params.x = px(12)
        params.y = px(120)
        val composeView = ComposeView(context).apply {
            // Tapjacking guard: ignore touches while another window obscures the overlay
            filterTouchesWhenObscured = true
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent(content)
        }
        // More lines make the window taller, which could push it past the bottom of the screen
        composeView.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) moveBy(0, 0)
        }
        windowManager.addView(composeView, params)
        view = composeView
    }

    fun close() {
        val closing = view ?: return
        view = null
        try {
            windowManager.removeView(closing)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "The window is already gone: ${e.message}")
        }
    }

    fun moveBy(dx: Int, dy: Int) {
        val view = view ?: return
        val height = view.height.takeIf { it > 0 } ?: px(120)
        params.x = (params.x + dx).coerceIn(px(SIDE_MARGIN_DP), maxX())
        params.y = (params.y + dy).coerceIn(px(24), (context.resources.displayMetrics.heightPixels - height - px(24)).coerceAtLeast(px(24)))
        applyLayout()
    }

    /** How far the window can get longer without being pushed up. */
    fun roomBelowPx(): Int {
        val height = view?.height ?: return 0
        return (context.resources.displayMetrics.heightPixels - px(24) - params.y - height).coerceAtLeast(0)
    }

    /** After a drag, a window released close to a side edge sticks to it. */
    fun snapToEdges() {
        val minX = px(SIDE_MARGIN_DP)
        val snapMargin = px(24)
        if (params.x < minX + snapMargin) params.x = minX else if (params.x > maxX() - snapMargin) params.x = maxX()
        applyLayout()
    }

    /** Resizing from the bottom-right corner: the left edge stays, the width follows the finger. */
    fun resizeBy(dx: Int) {
        isResizing = true
        setWidth((params.width + dx).coerceAtMost(screenWidth - params.x - px(SIDE_MARGIN_DP)))
    }

    /** The user let go of the grip. Returns the new width in dp. */
    fun endResize(): Int {
        isResizing = false
        return (params.width / context.resources.displayMetrics.density).toInt()
    }

    fun setWidthDp(widthDp: Int) = setWidth(px(widthDp))

    /** The screen was turned. [widthDp]: the chosen width, so turning it twice doesn't leave the window narrow. */
    fun onScreenChanged(widthDp: Int) {
        params.width = clampWidth(if (widthDp > 0) px(widthDp) else params.width)
        moveBy(0, 0)
    }

    private fun setWidth(widthPx: Int) {
        val width = clampWidth(widthPx)
        if (width == params.width) return
        params.width = width
        // Keep the right edge on screen
        params.x = params.x.coerceAtMost((screenWidth - width - px(SIDE_MARGIN_DP)).coerceAtLeast(px(SIDE_MARGIN_DP)))
        applyLayout()
    }

    private fun applyLayout() {
        val view = view ?: return
        try {
            windowManager.updateViewLayout(view, params)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "The window is already gone: ${e.message}")
        }
    }

    private val screenWidth: Int get() = context.resources.displayMetrics.widthPixels

    private fun maxX(): Int {
        val width = view?.width?.takeIf { it > 0 } ?: params.width
        return (screenWidth - width - px(SIDE_MARGIN_DP)).coerceAtLeast(px(SIDE_MARGIN_DP))
    }

    private fun clampWidth(widthPx: Int): Int {
        val max = screenWidth - px(8)
        return widthPx.coerceIn(px(MIN_WIDTH_DP).coerceAtMost(max), max)
    }

    private fun px(dp: Int): Int = (dp * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val TAG = "FloatingSubtitleService"
        const val SIDE_MARGIN_DP = 4
        // Fits the four buttons, the status and the grip
        const val MIN_WIDTH_DP = 224
    }
}

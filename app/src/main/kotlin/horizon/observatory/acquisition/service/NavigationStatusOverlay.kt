package horizon.observatory.acquisition.service

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import horizon.observatory.resilience.ContinuityServiceSnapshot
import horizon.observatory.resilience.ContinuityStatusHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Small, user-visible status overlay for use while another navigation app is foregrounded.
 * It never injects coordinates into that app and never changes Android's location provider.
 */
internal class NavigationStatusOverlay(
    context: Context,
    private val scope: CoroutineScope,
    private val onDismiss: () -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(WindowManager::class.java)
    private var view: TextView? = null
    private var collector: Job? = null

    val isShowing: Boolean get() = view != null

    fun show(): Boolean {
        if (!Settings.canDrawOverlays(appContext) || windowManager == null) return false
        if (view?.isAttachedToWindow == true) return true
        if (view != null) {
            collector?.cancel()
            collector = null
            view = null
            ContinuityStatusHub.reportOverlayVisible(false)
        }
        val label = TextView(appContext).apply {
            textSize = 12f
            setTextColor(android.graphics.Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(14, 10, 14, 10)
            background = GradientDrawable().apply {
                setColor(0xE6222934.toInt())
                cornerRadius = 18f
                setStroke(1, 0xFF6F9FCB.toInt())
            }
            contentDescription = "Horizon GNSS status overlay. Tap to dismiss."
            setOnClickListener {
                hide()
                onDismiss()
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 12
            y = 112
        }
        return runCatching {
            windowManager.addView(label, params)
            view = label
            ContinuityStatusHub.reportOverlayVisible(true)
            collector = scope.launch {
                ContinuityStatusHub.state.collect { snapshot ->
                    view?.post { updateLabel(snapshot) }
                }
            }
            true
        }.getOrElse {
            view = null
            false
        }
    }

    fun hide() {
        collector?.cancel()
        collector = null
        val old = view
        view = null
        ContinuityStatusHub.reportOverlayVisible(false)
        if (old != null && windowManager != null) {
            runCatching { windowManager.removeView(old) }
        }
    }

    private fun updateLabel(snapshot: ContinuityServiceSnapshot) {
        val status = snapshot.status.name.replace('_', ' ')
        val navigation = snapshot.navigationState?.name?.replace('_', ' ') ?: "WAITING FOR GNSS"
        view?.text = "HORIZON  •  $status\n$navigation\nTap to dismiss"
    }
}

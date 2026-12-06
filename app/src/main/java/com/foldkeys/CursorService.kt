package com.foldkeys

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Deseneaza cursorul peste tot ecranul si transforma miscarile din touchpad
 * in gesturi (tap, long-press, drag, scroll) prin dispatchGesture().
 * Ruleaza in acelasi proces cu tastatura, deci KeyboardService / TouchpadView
 * il acceseaza direct prin CursorService.instance.
 */
class CursorService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: CursorService? = null
            private set
    }

    private lateinit var wm: WindowManager
    private var cursorView: CursorView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var hotspot = 0

    var x = 0f
        private set
    var y = 0f
        private set

    // scroll
    private var swiping = false

    // drag
    private var dragActive = false
    private var dragReady = false
    private var dragEndRequested = false
    private var dragStroke: StrokeDescription? = null
    private var dragLastX = 0f
    private var dragLastY = 0f
    private var dragTargetX = 0f
    private var dragTargetY = 0f

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val s = screenSize()
        x = s.x / 2f
        y = s.y / 2f

        val view = CursorView(this)
        hotspot = view.hotspotPx
        view.visibility = View.GONE

        val params = WindowManager.LayoutParams(
            view.sizeW,
            view.sizeH,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = (x - hotspot).toInt()
        params.y = (y - hotspot).toInt()

        wm.addView(view, params)
        cursorView = view
        lp = params
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (cursorView == null) return
        val s = screenSize()
        x = x.coerceIn(0f, (s.x - 1).toFloat())
        y = y.coerceIn(0f, (s.y - 1).toFloat())
        updateCursorPosition()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        removeCursor()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeCursor()
        instance = null
        super.onDestroy()
    }

    private fun removeCursor() {
        val v = cursorView ?: return
        try {
            wm.removeView(v)
        } catch (e: Exception) {
            // deja scos
        }
        cursorView = null
    }

    // ---------------------------------------------------------------- cursor

    fun show() {
        val v = cursorView ?: return
        v.visibility = View.VISIBLE
        updateCursorPosition()
    }

    fun hide() {
        cursorView?.visibility = View.GONE
    }

    fun moveBy(dx: Float, dy: Float) {
        val s = screenSize()
        x = (x + dx).coerceIn(0f, (s.x - 1).toFloat())
        y = (y + dy).coerceIn(0f, (s.y - 1).toFloat())
        updateCursorPosition()
    }

    private fun updateCursorPosition() {
        val v = cursorView ?: return
        val p = lp ?: return
        p.x = (x - hotspot).toInt()
        p.y = (y - hotspot).toInt()
        if (v.isAttachedToWindow) {
            wm.updateViewLayout(v, p)
        }
    }

    private fun screenSize(): Point {
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            Point(b.width(), b.height())
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Point(dm.widthPixels, dm.heightPixels)
        }
    }

    // ---------------------------------------------------------------- click

    fun click() = tap(x, y, 50)

    fun longClick() = tap(x, y, 700)

    fun back() {
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private fun tap(px: Float, py: Float, durationMs: Long) {
        val path = Path()
        path.moveTo(px, py)
        val g = GestureDescription.Builder()
            .addStroke(StrokeDescription(path, 0, durationMs))
            .build()
        dispatchGesture(g, null, null)
    }

    // ---------------------------------------------------------------- scroll

    /**
     * Swipe scurt pornind din pozitia cursorului. Degetele pe touchpad se misca
     * (dx, dy) => continutul se misca la fel (scroll "natural").
     * Returneaza true daca gestul a fost consumat (trimis sau nu era nimic de derulat).
     */
    fun swipe(dx: Float, dy: Float): Boolean {
        if (swiping || dragActive) return false
        val s = screenSize()
        val margin = 24 * resources.displayMetrics.density

        var vx = dx
        var vy = dy
        val len = hypot(vx, vy)
        val maxLen = 0.4f * min(s.x, s.y)
        if (len > maxLen) {
            vx *= maxLen / len
            vy *= maxLen / len
        }

        val sx = x.coerceIn(margin, s.x - margin)
        val sy = y.coerceIn(margin, s.y - margin)
        val ex = (sx + vx).coerceIn(margin, s.x - margin)
        val ey = (sy + vy).coerceIn(margin, s.y - margin)
        if (hypot(ex - sx, ey - sy) < 8f) return true

        val path = Path()
        path.moveTo(sx, sy)
        path.lineTo(ex, ey)
        val g = GestureDescription.Builder()
            .addStroke(StrokeDescription(path, 0, 160))
            .build()

        swiping = true
        val ok = dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                swiping = false
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                swiping = false
            }
        }, null)
        if (!ok) swiping = false
        return ok
    }

    // ---------------------------------------------------------------- drag

    private val dragCallback = object : AccessibilityService.GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            dragReady = true
            pumpDrag()
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            dragActive = false
            dragReady = false
            dragEndRequested = false
            dragStroke = null
        }
    }

    fun dragStart() {
        if (dragActive) return
        dragActive = true
        dragEndRequested = false
        dragReady = false
        dragLastX = x
        dragLastY = y
        dragTargetX = x
        dragTargetY = y

        val path = Path()
        path.moveTo(x, y)
        val stroke = StrokeDescription(path, 0, 50, true)
        dragStroke = stroke
        val g = GestureDescription.Builder().addStroke(stroke).build()
        if (!dispatchGesture(g, dragCallback, null)) {
            dragActive = false
            dragStroke = null
        }
    }

    /** Apelata dupa moveBy() cat timp drag-ul e activ. */
    fun dragMove() {
        if (!dragActive) return
        dragTargetX = x
        dragTargetY = y
        pumpDrag()
    }

    fun dragEnd() {
        if (!dragActive) return
        dragEndRequested = true
        dragTargetX = x
        dragTargetY = y
        pumpDrag()
    }

    private fun pumpDrag() {
        if (!dragActive || !dragReady) return
        val prev = dragStroke ?: return
        val last = dragEndRequested
        val moved = abs(dragTargetX - dragLastX) > 0.5f || abs(dragTargetY - dragLastY) > 0.5f
        if (!moved && !last) return

        val path = Path()
        path.moveTo(dragLastX, dragLastY)
        if (moved) path.lineTo(dragTargetX, dragTargetY)

        val next = prev.continueStroke(path, 0, 16, !last)
        dragStroke = next
        dragLastX = dragTargetX
        dragLastY = dragTargetY
        dragReady = false
        if (last) {
            dragActive = false
            dragEndRequested = false
        }
        val g = GestureDescription.Builder().addStroke(next).build()
        if (!dispatchGesture(g, dragCallback, null)) {
            dragActive = false
            dragEndRequested = false
            dragStroke = null
        }
    }

    // ---------------------------------------------------------------- view

    private class CursorView(context: Context) : View(context) {
        private val d = resources.displayMetrics.density
        val sizeW = (24 * d).toInt()
        val sizeH = (28 * d).toInt()
        val hotspotPx = (2 * d).toInt()

        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * d
            strokeJoin = Paint.Join.ROUND
        }
        private val arrow = Path()

        init {
            arrow.moveTo(2 * d, 2 * d)
            arrow.lineTo(2 * d, 20 * d)
            arrow.lineTo(6.5f * d, 16 * d)
            arrow.lineTo(10 * d, 24 * d)
            arrow.lineTo(13.5f * d, 22.5f * d)
            arrow.lineTo(10 * d, 15 * d)
            arrow.lineTo(16 * d, 15 * d)
            arrow.close()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawPath(arrow, fill)
            canvas.drawPath(arrow, edge)
        }
    }
}

package com.foldkeys

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Serviciul de accesibilitate:
 *  - deseneaza panoul permanent (tastatura + touchpad) peste ecran, fara sa fure focusul
 *    din campul de text, si un buton mic "KB" cand panoul e ascuns;
 *  - deseneaza cursorul si transforma miscarile din touchpad in gesturi
 *    (tap, long-press, drag, scroll) prin dispatchGesture().
 * Ruleaza in acelasi proces cu tastatura (KeyboardService), deci se acceseaza direct
 * prin CursorService.instance.
 */
class CursorService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: CursorService? = null
            private set
    }

    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences
    private val mainHandler = Handler(Looper.getMainLooper())

    // cursor
    private var cursorView: CursorView? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var hotspot = 0

    var x = 0f
        private set
    var y = 0f
        private set

    // panou + buton
    private var panel: KeyboardPanel? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelAttached = false
    private var handleView: TextView? = null
    private var handleParams: WindowManager.LayoutParams? = null
    private var handleAttached = false
    private var handleSize = 0

    private var panelWanted = true
    private var imeShown = false
    private var imeLeft = -1
    private var imeRight = -1
    private var imeBottom = -1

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

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // pozitia raportata de tastatura poate fi nesigura dupa blocare / deblocare: o recitim
            imeLeft = -1
            imeRight = -1
            imeBottom = -1
            refreshUi()
            // starea ecranului de blocare se schimba cu intarziere: reverificam de cateva ori
            mainHandler.postDelayed({ refreshUi() }, 400)
            mainHandler.postDelayed({ refreshUi() }, 1500)
        }
    }

    private val imeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refreshUi()
        }
    }

    private val prefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshUi() }

    // ---------------------------------------------------------------- ciclul de viata

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences("foldkeys", MODE_PRIVATE)

        // in modul "doar cu KB" panoul porneste ascuns (se vede doar butonul KB)
        panelWanted = !manualOpen()

        val s = fullScreenSize(this)
        x = s.x / 2f
        y = s.y / 2f

        // cursor (nu se poate atinge)
        val cv = CursorView(this)
        hotspot = cv.hotspotPx
        cv.visibility = View.GONE
        val cp = WindowManager.LayoutParams(
            cv.sizeW,
            cv.sizeH,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        cp.gravity = Gravity.TOP or Gravity.START
        cp.x = (x - hotspot).toInt()
        cp.y = (y - hotspot).toInt()
        wm.addView(cv, cp)
        cursorView = cv
        cursorParams = cp

        // panoul (se ataseaza doar cand trebuie afisat); nu primeste focus, deci
        // campul de text ramane activ cand tastezi
        panel = KeyboardPanel(this, prefs) { userHidePanel() }
        val pp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        pp.gravity = Gravity.TOP or Gravity.START
        panelParams = pp

        // butonul mic "KB" care readuce panoul
        val d = resources.displayMetrics.density
        handleSize = (48 * d).toInt()
        val hv = TextView(this)
        hv.text = "KB"
        hv.setTextColor(Color.WHITE)
        hv.textSize = 13f
        hv.gravity = Gravity.CENTER
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.OVAL
        bg.setColor(0xCC3B82F6.toInt())
        hv.background = bg
        hv.setOnClickListener {
            panelWanted = true
            refreshUi()
        }
        handleView = hv
        val hp = WindowManager.LayoutParams(
            handleSize,
            handleSize,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        hp.gravity = Gravity.TOP or Gravity.START
        handleParams = hp

        // ecran stins / blocat
        val filter = IntentFilter()
        filter.addAction(Intent.ACTION_SCREEN_OFF)
        filter.addAction(Intent.ACTION_SCREEN_ON)
        filter.addAction(Intent.ACTION_USER_PRESENT)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenReceiver, filter)
        }

        // schimbarea tastaturii implicite si a setarilor
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD),
            false,
            imeObserver
        )
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)

        instance = this
        refreshUi()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (cursorView == null) return
        // plierea / desfacerea schimba ecranul: pozitia raportata de tastatura nu mai e valabila
        imeLeft = -1
        imeRight = -1
        imeBottom = -1
        val s = fullScreenSize(this)
        x = x.coerceIn(0f, (s.x - 1).toFloat())
        y = y.coerceIn(0f, (s.y - 1).toFloat())
        updateCursorPosition()
        refreshUi()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun teardown() {
        instance = null
        if (!::wm.isInitialized) return
        try {
            unregisterReceiver(screenReceiver)
        } catch (e: Exception) {
            // nu era inregistrat
        }
        try {
            contentResolver.unregisterContentObserver(imeObserver)
        } catch (e: Exception) {
            // nu era inregistrat
        }
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        mainHandler.removeCallbacks(watchdog)
        setPanelAttached(false)
        setHandleAttached(false)
        val cv = cursorView
        if (cv != null) {
            try {
                wm.removeView(cv)
            } catch (e: Exception) {
                // deja scos
            }
        }
        cursorView = null
    }

    // ---------------------------------------------------------------- panou permanent

    private fun keepVisible() = prefs.getBoolean("keep_visible", true)

    /** True daca panoul se deschide doar la apasarea butonului KB (nu si la focus pe un camp de text). */
    fun manualOpen(): Boolean = prefs.getBoolean("manual_open", true)

    /**
     * Cat timp panoul e ascuns in modul "doar cu KB", fereastra tastaturii ramane minuscula
     * (1px), ca sa nu lase un gol pe ecran cand atingi un camp de text.
     */
    fun spacerFull(): Boolean = !manualOpen() || panelWanted

    fun isWide() = resources.configuration.screenWidthDp >= 600

    private fun ourImeCurrent(): Boolean {
        val cur = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: ""
        return cur.startsWith("$packageName/")
    }

    /** True daca tastatura + touchpad-ul se afiseaza ca panou permanent peste ecran. */
    fun overlayActive(): Boolean = keepVisible() && isWide() && ourImeCurrent()

    /**
     * Tastatura (fereastra IME) a aparut (ex. focus pe un camp de text). In modul normal
     * aducem panoul inapoi; in modul "doar cu KB" il lasam cum e.
     */
    fun onImeShown() {
        imeShown = true
        if (!manualOpen()) panelWanted = true
        refreshUi()
    }

    /** Tastatura s-a ascuns. Daca a ascuns-o Android singur, panoul ramane pe ecran. */
    fun onImeHidden(byUser: Boolean) {
        imeShown = false
        if (byUser) panelWanted = false
        refreshUi()
    }

    /** Utilizatorul a apasat sageata de ascundere din bara de navigare. */
    fun onUserHideRequested() {
        panelWanted = false
        refreshUi()
    }

    /** Tasta ▼ din panou. */
    private fun userHidePanel() {
        panelWanted = false
        refreshUi()
        val ime = KeyboardService.instance
        if (ime != null && ime.isInputViewShown) ime.requestHideSelf(0)
    }

    fun setImeRect(left: Int, right: Int, bottom: Int) {
        if (left == imeLeft && right == imeRight && bottom == imeBottom) return
        imeLeft = left
        imeRight = right
        imeBottom = bottom
        refreshUi()
    }

    private fun navBarHeight(): Int {
        val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    /** [left, right, bottom] al zonei in care sta panoul, in coordonate de ecran. */
    private fun areaBounds(): IntArray {
        val s = fullScreenSize(this)
        // o pozitie raportata gresit (ex. in timpul deblocarii, cand fereastra tastaturii nu e
        // inca asezata) ar scoate panoul / butonul KB din ecran: o ignoram
        val left = if (imeLeft in 0 until s.x) imeLeft else 0
        val right = if (imeRight > left && imeRight <= s.x) imeRight else s.x
        val bottom = if (imeBottom >= s.y / 2 && imeBottom <= s.y) imeBottom else s.y - navBarHeight()
        return intArrayOf(left, right, bottom)
    }

    private val watchdog = Runnable { refreshUi() }

    private fun refreshUi() {
        try {
            refreshUiInner()
        } catch (e: Exception) {
            // o eroare aici nu trebuie sa opreasca serviciul de accesibilitate
            Log.e("FoldKeys", "refreshUi a esuat", e)
        }
    }

    private fun refreshUiInner() {
        if (!::prefs.isInitialized || cursorView == null) return
        mainHandler.removeCallbacks(watchdog)

        // starea ecranului se citeste direct, nu din broadcast-uri (care pot lipsi sau veni prea devreme)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val interactive = pm.isInteractive
        val suspended = !interactive || km.isKeyguardLocked
        // cat timp ecranul e pornit dar blocat, verificam din 1s in 1s pana la deblocare
        if (suspended && interactive) mainHandler.postDelayed(watchdog, 1000)

        val overlay = overlayActive()
        val showPanel = overlay && panelWanted && !suspended
        val showHandle = overlay && !panelWanted && !suspended
        setPanelAttached(showPanel)
        setHandleAttached(showHandle)

        val showCursor = !suspended &&
            ((overlay && panelWanted) || (!overlay && imeShown && isWide()))
        cursorView?.visibility = if (showCursor) View.VISIBLE else View.GONE
        if (showCursor) updateCursorPosition()

        // fereastra tastaturii isi ajusteaza inaltimea (plina / 1px) dupa starea panoului
        KeyboardService.instance?.refreshHost()
    }

    private fun setPanelAttached(show: Boolean) {
        val v = panel ?: return
        val p = panelParams ?: return
        if (show) {
            val b = areaBounds()
            val h = panelHeightPx(this)
            p.width = b[1] - b[0]
            p.height = h
            p.x = b[0]
            p.y = b[2] - h
            try {
                if (panelAttached) {
                    wm.updateViewLayout(v, p)
                } else {
                    wm.addView(v, p)
                    panelAttached = true
                }
            } catch (e: Exception) {
                // fereastra nu a putut fi adaugata acum
            }
        } else if (panelAttached) {
            try {
                wm.removeView(v)
            } catch (e: Exception) {
                // deja scos
            }
            panelAttached = false
            v.resetModifiers()
        }
    }

    private fun setHandleAttached(show: Boolean) {
        val v = handleView ?: return
        val p = handleParams ?: return
        if (show) {
            val b = areaBounds()
            val margin = (16 * resources.displayMetrics.density).toInt()
            p.x = b[1] - handleSize - margin
            p.y = b[2] - handleSize - margin
            try {
                if (handleAttached) {
                    wm.updateViewLayout(v, p)
                } else {
                    wm.addView(v, p)
                    handleAttached = true
                }
            } catch (e: Exception) {
                // fereastra nu a putut fi adaugata acum
            }
        } else if (handleAttached) {
            try {
                wm.removeView(v)
            } catch (e: Exception) {
                // deja scos
            }
            handleAttached = false
        }
    }

    // ---------------------------------------------------------------- cursor

    fun moveBy(dx: Float, dy: Float) {
        val s = fullScreenSize(this)
        x = (x + dx).coerceIn(0f, (s.x - 1).toFloat())
        y = (y + dy).coerceIn(0f, (s.y - 1).toFloat())
        updateCursorPosition()
    }

    private fun updateCursorPosition() {
        val v = cursorView ?: return
        val p = cursorParams ?: return
        p.x = (x - hotspot).toInt()
        p.y = (y - hotspot).toInt()
        if (v.isAttachedToWindow) {
            wm.updateViewLayout(v, p)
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
        val s = fullScreenSize(this)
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

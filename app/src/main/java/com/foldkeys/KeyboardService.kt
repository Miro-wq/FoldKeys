package com.foldkeys

import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout

/**
 * Tastatura (IME). Cand "panoul permanent" e activ, fereastra tastaturii contine doar
 * un spatiu transparent (ca aplicatiile sa se micsoreze deasupra lui cand scrii),
 * iar tastatura + touchpad-ul reale sunt desenate de CursorService peste el si raman
 * pe ecran chiar si fara camp de text activ. Textul ajunge in camp prin
 * KeyboardService.instance.currentInputConnection.
 *
 * Daca panoul permanent nu e disponibil (setare oprita, serviciul de accesibilitate
 * oprit, ecran mic), tastatura se afiseaza aici, ca o tastatura obisnuita.
 */
class KeyboardService : InputMethodService() {

    companion object {
        @Volatile
        var instance: KeyboardService? = null
            private set
    }

    private val handler = Handler(Looper.getMainLooper())

    private var host: FrameLayout? = null
    private var spacer: View? = null
    private var hostedPanel: KeyboardPanel? = null
    private var hostMode = -1
    private var hostHeight = -1

    private var userHide = false
    private val clearUserHide = Runnable { userHide = false }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        handler.removeCallbacks(clearUserHide)
        CursorService.instance?.onImeHidden(false)
        instance = null
        super.onDestroy()
    }

    private fun isWide() = resources.configuration.screenWidthDp >= 600

    // ------------------------------------------------------------ fereastra tastaturii

    override fun onCreateInputView(): View {
        val frame = FrameLayout(this)
        host = frame
        hostMode = -1
        updateHost()
        return frame
    }

    /** Apelata de CursorService cand se schimba starea panoului (apare / se ascunde). */
    fun refreshHost() {
        updateHost()
    }

    /** mod 1 = spatiu transparent (panoul e overlay); mod 2 = tastatura afisata aici. */
    private fun updateHost() {
        val frame = host ?: return
        val svc = CursorService.instance
        val overlay = svc?.overlayActive() == true
        val mode = if (overlay) 1 else 2
        // panou ascuns in modul "doar cu KB": 1px, fara gol pe ecran; altfel inaltimea setata
        val h = if (overlay && !svc!!.spacerFull()) 1 else panelHeightPx(this)
        if (mode == hostMode && h == hostHeight) {
            hostedPanel?.setTouchpadVisible(isWide())
            return
        }
        hostMode = mode
        hostHeight = h

        frame.removeAllViews()
        hostedPanel = null
        spacer = null

        if (overlay) {
            val s = View(this)
            s.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> reportRect() }
            spacer = s
            frame.addView(s, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h))
        } else {
            val prefs = getSharedPreferences("foldkeys", MODE_PRIVATE)
            val panel = KeyboardPanel(this, prefs) { requestHideSelf(0) }
            panel.setTouchpadVisible(isWide())
            hostedPanel = panel
            frame.addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h))
        }
        frame.requestLayout()
    }

    /** Spune serviciului unde se afla fereastra tastaturii, ca panoul sa se aseze exact peste ea. */
    private fun reportRect() {
        val s = spacer ?: return
        if (s.width <= 0 || s.height <= 0) return
        val loc = IntArray(2)
        s.getLocationOnScreen(loc)
        CursorService.instance?.setImeRect(loc[0], loc[0] + s.width, loc[1] + s.height)
    }

    // ------------------------------------------------------------ ciclul de viata

    override fun onEvaluateInputViewShown(): Boolean = true

    // Fara modul "ecran complet" al tastaturii (apare in landscape / flex mode)
    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        updateHost()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        hostedPanel?.resetModifiers()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        userHide = false
        updateHost()
        CursorService.instance?.onImeShown()
        spacer?.post { reportRect() }
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        hostedPanel?.resetModifiers()
        val byUser = userHide
        userHide = false
        handler.removeCallbacks(clearUserHide)
        CursorService.instance?.onImeHidden(byUser)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateHost()
    }

    // ------------------------------------------------------------ ascundere ceruta de utilizator

    private fun markUserHide() {
        userHide = true
        handler.removeCallbacks(clearUserHide)
        handler.postDelayed(clearUserHide, 2000)
    }

    // Sageata din bara de navigare / tasta ▼ => ascunde si panoul
    override fun requestHideSelf(flags: Int) {
        markUserHide()
        CursorService.instance?.onUserHideRequested()
        super.requestHideSelf(flags)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && isInputViewShown) {
            markUserHide()
            CursorService.instance?.onUserHideRequested()
        }
        return super.onKeyDown(keyCode, event)
    }
}

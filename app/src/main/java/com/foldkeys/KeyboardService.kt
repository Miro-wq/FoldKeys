package com.foldkeys

import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView

private val C_BG = 0xFF10151F.toInt()
private val C_KEY = 0xFF2C3649.toInt()
private val C_SPECIAL = 0xFF222B3C.toInt()
private val C_PRESSED = 0xFF53668A.toInt()
private val C_ACTIVE = 0xFF3B82F6.toInt()
private val C_TEXT = 0xFFE8ECF4.toInt()

// AltGr + litera => diacritice romanesti (ca in layout-ul "Romanian Programmers")
private val RO = mapOf("a" to "ă", "q" to "â", "i" to "î", "s" to "ș", "t" to "ț")

class KeyboardService : InputMethodService() {

    private enum class Kind { CHAR, SPECIAL, SHIFT, CTRL, ALT, ALTGR, CAPS }

    private class Key(
        val label: String,
        val text: String,
        val shiftText: String?,
        val code: Int,
        val weight: Float,
        val kind: Kind,
        val repeat: Boolean = false
    )

    private val handler = Handler(Looper.getMainLooper())
    private val keyViews = mutableListOf<Pair<Key, TextView>>()
    private var rootView: LinearLayout? = null
    private var padView: View? = null

    private var shiftOn = false
    private var ctrlOn = false
    private var altOn = false
    private var altGrOn = false
    private var capsOn = false

    private var repeatKey: Key? = null
    private val repeatRunnable = object : Runnable {
        override fun run() {
            val k = repeatKey ?: return
            onKey(k)
            handler.postDelayed(this, 45)
        }
    }

    // ------------------------------------------------------------ layout

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun ch(t: String, s: String, code: Int, w: Float = 1f) =
        Key(t, t, s, code, w, Kind.CHAR)

    private fun sp(label: String, code: Int, w: Float = 1f, repeat: Boolean = false) =
        Key(label, "", null, code, w, Kind.SPECIAL, repeat)

    private fun mod(label: String, kind: Kind, w: Float) =
        Key(label, "", null, 0, w, kind)

    private fun letters(s: String): List<Key> =
        s.map { c -> ch(c.toString(), c.uppercase(), KeyEvent.KEYCODE_A + (c - 'a')) }

    private fun buildRows(): List<List<Key>> {
        val digits = "1234567890"
        val digitsShift = "!@#\$%^&*()"

        val row0 = mutableListOf<Key>()
        row0.add(sp("Esc", KeyEvent.KEYCODE_ESCAPE, 1.3f))
        digits.forEachIndexed { i, c ->
            row0.add(ch(c.toString(), digitsShift[i].toString(), KeyEvent.KEYCODE_0 + (c - '0')))
        }
        row0.add(ch("-", "_", KeyEvent.KEYCODE_MINUS))
        row0.add(ch("=", "+", KeyEvent.KEYCODE_EQUALS))
        row0.add(sp("⌫", KeyEvent.KEYCODE_DEL, 1.5f, true))

        val row1 = listOf(sp("Tab", KeyEvent.KEYCODE_TAB, 1.6f)) +
            letters("qwertyuiop") +
            listOf(
                ch("[", "{", KeyEvent.KEYCODE_LEFT_BRACKET),
                ch("]", "}", KeyEvent.KEYCODE_RIGHT_BRACKET),
                ch("\\", "|", KeyEvent.KEYCODE_BACKSLASH, 1.2f)
            )

        val row2 = listOf(mod("Caps", Kind.CAPS, 1.9f)) +
            letters("asdfghjkl") +
            listOf(
                ch(";", ":", KeyEvent.KEYCODE_SEMICOLON),
                ch("'", "\"", KeyEvent.KEYCODE_APOSTROPHE),
                sp("Enter", KeyEvent.KEYCODE_ENTER, 1.9f)
            )

        val row3 = listOf(mod("Shift", Kind.SHIFT, 2.3f)) +
            letters("zxcvbnm") +
            listOf(
                ch(",", "<", KeyEvent.KEYCODE_COMMA),
                ch(".", ">", KeyEvent.KEYCODE_PERIOD),
                ch("/", "?", KeyEvent.KEYCODE_SLASH),
                sp("↑", KeyEvent.KEYCODE_DPAD_UP, 1f, true),
                mod("Shift", Kind.SHIFT, 1.5f)
            )

        val row4 = listOf(
            mod("Ctrl", Kind.CTRL, 1.5f),
            mod("Alt", Kind.ALT, 1.3f),
            Key("Space", " ", null, KeyEvent.KEYCODE_SPACE, 6.2f, Kind.CHAR),
            mod("AltGr", Kind.ALTGR, 1.3f),
            mod("Ctrl", Kind.CTRL, 1.5f),
            sp("←", KeyEvent.KEYCODE_DPAD_LEFT, 1f, true),
            sp("↓", KeyEvent.KEYCODE_DPAD_DOWN, 1f, true),
            sp("→", KeyEvent.KEYCODE_DPAD_RIGHT, 1f, true)
        )

        return listOf(row0, row1, row2, row3, row4)
    }

    override fun onCreateInputView(): View {
        keyViews.clear()
        val prefs = getSharedPreferences("foldkeys", MODE_PRIVATE)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.HORIZONTAL
        root.setBackgroundColor(C_BG)
        root.setPadding(dp(4), dp(4), dp(4), dp(4))

        val board = LinearLayout(this)
        board.orientation = LinearLayout.VERTICAL
        board.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2.7f)

        for (row in buildRows()) {
            val rowView = LinearLayout(this)
            rowView.orientation = LinearLayout.HORIZONTAL
            rowView.layoutParams =
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            for (key in row) {
                rowView.addView(makeKey(key))
            }
            board.addView(rowView)
        }
        root.addView(board)

        val pad = TouchpadView(this, prefs)
        val padLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        padLp.setMargins(dp(6), dp(2), dp(2), dp(2))
        pad.layoutParams = padLp
        root.addView(pad)

        rootView = root
        padView = pad
        updateForScreen()
        refresh()
        return root
    }

    private fun makeKey(key: Key): View {
        val tv = TextView(this)
        tv.gravity = Gravity.CENTER
        tv.setTextColor(C_TEXT)
        val size = when {
            key.label.length >= 3 -> 13f
            key.kind == Kind.SPECIAL -> 20f
            else -> 18f
        }
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        tv.text = key.label

        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, key.weight)
        lp.setMargins(dp(2), dp(2), dp(2), dp(2))
        tv.layoutParams = lp
        style(key, tv, false)

        tv.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onKey(key)
                    if (key.repeat) startRepeat(key)
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    if (key.repeat) stopRepeat()
                }
            }
            true
        }

        keyViews.add(Pair(key, tv))
        return tv
    }

    private fun keyBg(base: Int): StateListDrawable {
        val r = dp(8).toFloat()
        val normal = GradientDrawable()
        normal.setColor(base)
        normal.cornerRadius = r
        val pressed = GradientDrawable()
        pressed.setColor(C_PRESSED)
        pressed.cornerRadius = r
        val sl = StateListDrawable()
        sl.addState(intArrayOf(android.R.attr.state_pressed), pressed)
        sl.addState(intArrayOf(), normal)
        return sl
    }

    private fun style(key: Key, tv: TextView, active: Boolean) {
        val base = when {
            active -> C_ACTIVE
            key.kind == Kind.CHAR -> C_KEY
            else -> C_SPECIAL
        }
        tv.background = keyBg(base)
    }

    /** Actualizeaza etichetele (Shift/Caps/AltGr) si culoarea modificatorilor. */
    private fun refresh() {
        val upperLetters = shiftOn != capsOn
        for ((key, tv) in keyViews) {
            when (key.kind) {
                Kind.CHAR -> {
                    if (key.text != " ") {
                        tv.text = charFor(key, upperLetters)
                    }
                }

                Kind.SHIFT -> style(key, tv, shiftOn)
                Kind.CTRL -> style(key, tv, ctrlOn)
                Kind.ALT -> style(key, tv, altOn)
                Kind.ALTGR -> style(key, tv, altGrOn)
                Kind.CAPS -> style(key, tv, capsOn)
                Kind.SPECIAL -> {}
            }
        }
    }

    private fun charFor(key: Key, upperLetters: Boolean): String {
        val isLetter = key.text[0].isLetter()
        val up = if (isLetter) upperLetters else shiftOn
        var out = if (up) (key.shiftText ?: key.text) else key.text
        if (altGrOn) {
            val m = RO[key.text]
            if (m != null) out = if (up) m.uppercase() else m
        }
        return out
    }

    // ------------------------------------------------------------ input

    private fun metaState(): Int {
        var m = 0
        if (shiftOn) m = m or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        if (ctrlOn) m = m or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        if (altOn) m = m or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        return m
    }

    private fun sendKey(code: Int, meta: Int) {
        val ic = currentInputConnection ?: return
        val now = SystemClock.uptimeMillis()
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta))
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta))
    }

    private fun pressEnter() {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo
        val meta = metaState()
        if (info != null && meta == 0) {
            val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
            val noAction = (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
            if (!noAction &&
                action != EditorInfo.IME_ACTION_NONE &&
                action != EditorInfo.IME_ACTION_UNSPECIFIED
            ) {
                ic.performEditorAction(action)
                return
            }
        }
        sendKey(KeyEvent.KEYCODE_ENTER, meta)
    }

    private fun typeChar(k: Key) {
        val ic = currentInputConnection ?: return
        if (ctrlOn || altOn) {
            // scurtaturi: Ctrl+C, Ctrl+V, Alt+Tab etc. merg ca taste reale
            sendKey(k.code, metaState())
            return
        }
        ic.commitText(charFor(k, shiftOn != capsOn), 1)
    }

    private fun onKey(k: Key) {
        when (k.kind) {
            Kind.SHIFT -> {
                shiftOn = !shiftOn
                refresh()
            }

            Kind.CTRL -> {
                ctrlOn = !ctrlOn
                refresh()
            }

            Kind.ALT -> {
                altOn = !altOn
                refresh()
            }

            Kind.ALTGR -> {
                altGrOn = !altGrOn
                refresh()
            }

            Kind.CAPS -> {
                capsOn = !capsOn
                refresh()
            }

            Kind.SPECIAL -> {
                if (k.code == KeyEvent.KEYCODE_ENTER) pressEnter() else sendKey(k.code, metaState())
                clearOneShots()
            }

            Kind.CHAR -> {
                typeChar(k)
                clearOneShots()
            }
        }
    }

    private fun clearOneShots() {
        if (shiftOn || ctrlOn || altOn || altGrOn) {
            shiftOn = false
            ctrlOn = false
            altOn = false
            altGrOn = false
            refresh()
        }
    }

    private fun startRepeat(k: Key) {
        repeatKey = k
        handler.removeCallbacks(repeatRunnable)
        handler.postDelayed(repeatRunnable, 400)
    }

    private fun stopRepeat() {
        repeatKey = null
        handler.removeCallbacks(repeatRunnable)
    }

    // ------------------------------------------------------------ lifecycle

    private fun isWide() = resources.configuration.screenWidthDp >= 600

    private fun updateForScreen() {
        val root = rootView ?: return
        val prefs = getSharedPreferences("foldkeys", MODE_PRIVATE)
        val pct = prefs.getInt("height_pct", 45)
        root.minimumHeight = (resources.displayMetrics.heightPixels * pct / 100f).toInt()
        padView?.visibility = if (isWide()) View.VISIBLE else View.GONE
        root.requestLayout()
    }

    override fun onEvaluateInputViewShown(): Boolean = true

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        updateForScreen()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        stopRepeat()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        if (isWide()) CursorService.instance?.show()
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        stopRepeat()
        CursorService.instance?.hide()
        shiftOn = false
        ctrlOn = false
        altOn = false
        altGrOn = false
        refresh()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateForScreen()
        if (isWide()) CursorService.instance?.show() else CursorService.instance?.hide()
    }

    override fun onDestroy() {
        stopRepeat()
        CursorService.instance?.hide()
        super.onDestroy()
    }
}

package com.foldkeys

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var status: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String, size: Float, top: Int = 12): TextView {
        val tv = TextView(this)
        tv.text = t
        tv.textSize = size
        tv.setPadding(0, dp(top), 0, dp(4))
        return tv
    }

    private fun button(t: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = t
        b.isAllCaps = false
        b.setOnClickListener { onClick() }
        return b
    }

    private fun slider(max: Int, start: Int, onChange: (Int) -> Unit): SeekBar {
        val s = SeekBar(this)
        s.max = max
        s.progress = start
        s.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) onChange(p)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}

            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        return s
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("foldkeys", MODE_PRIVATE)

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(20), dp(32), dp(20), dp(24))

        col.addView(label("FoldKeys", 28f, 0))
        col.addView(label("Tastatură PC + touchpad pentru Z Fold 5", 15f, 0))

        status = label("", 15f, 16)
        col.addView(status)

        col.addView(button("1. Activează tastatura FoldKeys") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        col.addView(button("2. Alege FoldKeys ca tastatură") {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        })
        col.addView(button("3. Pornește serviciul de accesibilitate (cursor)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        col.addView(label("Sensibilitate cursor", 16f, 20))
        val sensStart = ((prefs.getFloat("sens", 2f) - 0.5f) * 10f).toInt()
        col.addView(slider(40, sensStart) { p ->
            prefs.edit().putFloat("sens", 0.5f + p / 10f).apply()
        })

        col.addView(label("Înălțime tastatură (% din ecran)", 16f, 16))
        val heightStart = prefs.getInt("height_pct", 45) - 30
        col.addView(slider(30, heightStart) { p ->
            prefs.edit().putInt("height_pct", 30 + p).apply()
        })
        col.addView(label("Se aplică data viitoare când apare tastatura.", 12f, 0))

        val keep = Switch(this)
        keep.text = "Panou permanent (tastatura și touchpad-ul rămân pe ecran până le ascund cu ▼ sau cu săgeata din bara de navigare; revin cu butonul KB)"
        keep.isChecked = prefs.getBoolean("keep_visible", true)
        keep.setPadding(0, dp(16), 0, dp(4))
        col.addView(keep)

        val manual = Switch(this)
        manual.text = "Deschide panoul doar cu butonul KB (nu mai apare singur la focus pe un câmp de text; dacă e oprit, apare și la focus)"
        manual.isChecked = prefs.getBoolean("manual_open", true)
        manual.isEnabled = keep.isChecked
        manual.setPadding(0, dp(12), 0, dp(4))
        manual.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("manual_open", checked).apply()
        }
        col.addView(manual)

        keep.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("keep_visible", checked).apply()
            manual.isEnabled = checked
        }

        col.addView(label("Câmp de test", 16f, 20))
        val test = EditText(this)
        test.hint = "Atinge aici ca să apară tastatura"
        test.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        col.addView(test)

        col.addView(
            label(
                "Gesturi touchpad: 1 deget = mișcare • tap = click • tap lung = click lung • " +
                    "tap + țin apăsat = drag • 2 degete = scroll • tap cu 2 degete = Înapoi.\n\n" +
                    "AltGr + a/q/i/s/t = ă â î ș ț.",
                13f,
                20
            )
        )

        val scroll = ScrollView(this)
        scroll.addView(col)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: ""
        val selected = current.startsWith("$packageName/")
        val a11y = (Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: "").split(':').any { it.startsWith("$packageName/") }

        fun mark(ok: Boolean) = if (ok) "✓" else "✗"
        status.text = "${mark(enabled)} Tastatură activată\n" +
            "${mark(selected)} Tastatură selectată\n" +
            "${mark(a11y)} Serviciu de accesibilitate pornit"
    }
}

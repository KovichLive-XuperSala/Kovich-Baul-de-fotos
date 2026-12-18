package com.kovich.baul

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class PinActivity : Activity() {
    private var first: String? = null
    private lateinit var title: TextView
    private lateinit var info: TextView
    private lateinit var input: EditText
    private val handler = Handler(Looper.getMainLooper())

    /** Cuenta regresiva cuando hay espera por demasiados intentos. */
    private val tick = object : Runnable {
        override fun run() {
            val rem = Pin.remainingLockMs(this@PinActivity)
            if (rem > 0) {
                info.text = "Demasiados intentos. Espera ${Pin.fmt(rem)}"
                input.isEnabled = false
                handler.postDelayed(this, 1000)
            } else {
                info.text = ""
                if (!input.isEnabled) { input.isEnabled = true; input.requestFocus() }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        Session.unlocked = false
        Crypto.init(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
        }
        title = TextView(this).apply {
            textSize = 20f
            gravity = Gravity.CENTER
            text = if (Pin.isSet(this@PinActivity)) "Ingresa tu PIN" else "Crea tu PIN de 4 dígitos"
        }
        input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(4))
            gravity = Gravity.CENTER
            textSize = 32f
        }
        info = TextView(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8)) }
        root.addView(title)
        root.addView(input, LinearLayout.LayoutParams(dp(200), LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(info)
        if (!Pin.isSet(this)) {
            val restore = Button(this).apply {
                text = "Restaurar llave de respaldo"
                textSize = 12f
                setOnClickListener {
                    startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 301
                    )
                }
            }
            root.addView(restore)
        }
        setContentView(root)

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (s != null && s.length == 4) submit(s.toString())
            }
        })
        input.requestFocus()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)

        if (Pin.isSet(this)) {
            tick.run()
            if (Pin.bioEnabled(this) && Bio.available(this)) {
                input.post { Bio.prompt(this) { enter() } }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(tick)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 301 && resultCode == RESULT_OK) {
            data?.data?.let { KeyUi.import(this, it) { } }
        }
    }

    private fun clear() { input.post { input.setText("") } }

    private fun submit(pin: String) {
        if (!Pin.isSet(this)) {
            val f = first
            if (f == null) {
                first = pin
                title.text = "Confirma tu PIN"
                clear()
            } else if (f == pin) {
                Pin.set(this, pin)
                enter()
            } else {
                first = null
                title.text = "No coinciden. Crea tu PIN de nuevo"
                clear()
            }
            return
        }
        if (Pin.remainingLockMs(this) > 0) { clear(); tick.run(); return }
        if (Pin.check(this, pin)) {
            enter()
        } else {
            val lock = Pin.registerFail(this)
            if (lock > 0) tick.run()
            else Toast.makeText(this, "PIN incorrecto", Toast.LENGTH_SHORT).show()
            clear()
        }
    }

    private fun enter() {
        Pin.registerSuccess(this)
        Crypto.ensureKey()
        Session.unlocked = true
        startActivity(Intent(this, GalleryActivity::class.java))
        finish()
    }
}

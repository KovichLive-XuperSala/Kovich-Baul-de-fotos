package com.kovich.baul

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class PinActivity : Activity() {
    private var first: String? = null
    private lateinit var title: TextView
    private lateinit var input: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        Session.unlocked = false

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
        root.addView(title)
        root.addView(input, LinearLayout.LayoutParams(dp(200), LinearLayout.LayoutParams.WRAP_CONTENT))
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
        } else if (Pin.check(this, pin)) {
            enter()
        } else {
            Toast.makeText(this, "PIN incorrecto", Toast.LENGTH_SHORT).show()
            clear()
        }
    }

    private fun enter() {
        Session.unlocked = true
        startActivity(Intent(this, GalleryActivity::class.java))
        finish()
    }
}

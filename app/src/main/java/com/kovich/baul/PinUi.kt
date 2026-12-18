package com.kovich.baul

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.Toast

object Bio {
    fun available(c: Context): Boolean {
        val bm = c.getSystemService(BiometricManager::class.java) ?: return false
        val r = if (Build.VERSION.SDK_INT >= 30)
            bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        else bm.canAuthenticate()
        return r == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun prompt(a: Activity, onOk: () -> Unit) {
        val b = BiometricPrompt.Builder(a)
            .setTitle("Kovich Baul Familiar")
            .setSubtitle("Desbloquea con tu huella")
            .setNegativeButton("Usar PIN", a.mainExecutor) { _, _ -> }
        if (Build.VERSION.SDK_INT >= 30) {
            b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        }
        b.build().authenticate(CancellationSignal(), a.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { onOk() }
            })
    }
}

object PinUi {
    private fun toast(a: Activity, t: String) = Toast.makeText(a, t, Toast.LENGTH_LONG).show()

    private fun ask(a: Activity, title: String, ok: (String) -> Unit) {
        val et = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(4))
            gravity = Gravity.CENTER
            textSize = 28f
        }
        AlertDialog.Builder(a).setTitle(title).setView(et)
            .setPositiveButton("OK") { _, _ ->
                val p = et.text.toString()
                if (p.length == 4) ok(p) else toast(a, "Son 4 dígitos")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    fun change(a: Activity) {
        val rem = Pin.remainingLockMs(a)
        if (rem > 0) { toast(a, "Demasiados intentos. Espera ${Pin.fmt(rem)}"); return }
        ask(a, "PIN actual") { cur ->
            if (!Pin.check(a, cur)) {
                val lock = Pin.registerFail(a)
                toast(a, if (lock > 0) "PIN incorrecto. Espera ${Pin.fmt(lock)}" else "PIN incorrecto")
                return@ask
            }
            Pin.registerSuccess(a)
            ask(a, "PIN nuevo") { n1 ->
                ask(a, "Repite el PIN nuevo") { n2 ->
                    if (n1 != n2) toast(a, "No coinciden")
                    else { Pin.set(a, n1); toast(a, "PIN cambiado") }
                }
            }
        }
    }

    fun toggleBio(a: Activity) {
        if (Pin.bioEnabled(a)) {
            Pin.setBio(a, false)
            toast(a, "Huella desactivada")
            return
        }
        if (!Bio.available(a)) {
            toast(a, "No hay huella configurada en este cel (Ajustes del cel > Seguridad)")
            return
        }
        Bio.prompt(a) { Pin.setBio(a, true); toast(a, "Huella activada") }
    }
}

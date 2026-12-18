package com.kovich.baul

import android.app.Activity
import android.app.AlertDialog
import android.net.Uri
import android.text.InputType
import android.widget.EditText
import android.widget.Toast

object KeyUi {
    private fun toast(a: Activity, t: String) = Toast.makeText(a, t, Toast.LENGTH_LONG).show()

    private fun ask(a: Activity, title: String, msg: String, ok: (String) -> Unit) {
        val et = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(a)
            .setTitle(title).setMessage(msg).setView(et)
            .setPositiveButton("OK") { _, _ -> ok(et.text.toString()) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    fun export(a: Activity, uri: Uri) {
        ask(a, "Contraseña del respaldo",
            "Elige una contraseña (mínimo 6 caracteres). Sin ella el respaldo no sirve, y yo no puedo recuperarla.") { p1 ->
            if (p1.length < 6) { toast(a, "Mínimo 6 caracteres"); return@ask }
            ask(a, "Repite la contraseña", "") { p2 ->
                if (p1 != p2) { toast(a, "No coinciden"); return@ask }
                try {
                    a.contentResolver.openOutputStream(uri)!!.use { it.write(Crypto.exportKeys(p1.toCharArray())) }
                    Crypto.markBackedUp()
                    toast(a, "Respaldo guardado. Guárdalo fuera del cel (correo, Drive, otra compu).")
                } catch (e: Exception) {
                    toast(a, "No se pudo guardar el respaldo")
                }
            }
        }
    }

    fun import(a: Activity, uri: Uri, done: () -> Unit) {
        val data = try {
            a.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        } catch (e: Exception) { toast(a, "No se pudo leer el archivo"); return }
        ask(a, "Contraseña del respaldo", "") { p ->
            try {
                val n = Crypto.importKeys(data, p.toCharArray())
                toast(a, "Llaves restauradas: $n")
                done()
            } catch (e: Exception) {
                toast(a, "Contraseña incorrecta o archivo inválido")
            }
        }
    }
}

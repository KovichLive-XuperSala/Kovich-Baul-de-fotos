package com.kovich.baul

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Environment
import java.io.File
import java.security.MessageDigest
import java.util.UUID

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

object Session {
    @Volatile var unlocked = false
}

/** Si la app se reabrió sin pasar por el PIN, regresa al PIN. */
fun Activity.requireUnlocked(): Boolean {
    if (!Session.unlocked) {
        startActivity(Intent(this, PinActivity::class.java))
        finish()
        return false
    }
    return true
}

object Util {
    fun vaultDir(): File = File(Environment.getExternalStorageDirectory(), "Kovich/Camera")

    fun ensureVault(): File {
        val d = vaultDir()
        d.mkdirs()
        val nm = File(d, ".nomedia")
        if (!nm.exists()) nm.createNewFile()
        d.parentFile?.let { p ->
            val nm2 = File(p, ".nomedia")
            if (!nm2.exists()) nm2.createNewFile()
        }
        return d
    }

    /** Mayor número de serie ya usado en la carpeta para una fecha (yyyyMMdd). */
    fun maxSerial(dir: File, ds: String): Int {
        val names = dir.list() ?: return 0
        var max = 0
        for (n in names) {
            if (n.startsWith(ds + "_")) {
                val s = n.removePrefix(ds + "_").substringBefore('_').toIntOrNull()
                if (s != null && s > max) max = s
            }
        }
        return max
    }
}

object Pin {
    private fun prefs(c: Context) = c.getSharedPreferences("baul", Context.MODE_PRIVATE)

    fun isSet(c: Context) = prefs(c).contains("hash")

    private fun hash(salt: String, pin: String): String =
        MessageDigest.getInstance("SHA-256").digest((salt + pin).toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun set(c: Context, pin: String) {
        val salt = UUID.randomUUID().toString()
        prefs(c).edit().putString("salt", salt).putString("hash", hash(salt, pin)).apply()
    }

    fun check(c: Context, pin: String): Boolean {
        val p = prefs(c)
        val salt = p.getString("salt", "") ?: ""
        return p.getString("hash", null) == hash(salt, pin)
    }
}

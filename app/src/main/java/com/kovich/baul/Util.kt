package com.kovich.baul

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.os.SystemClock
import android.view.WindowManager
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

object Session {
    @Volatile var unlocked = false
    @Volatile var lastWorkEnd = 0L
    private val working = AtomicInteger(0)

    fun beginWork() { working.incrementAndGet() }
    fun endWork() {
        if (working.decrementAndGet() < 0) working.set(0)
        lastWorkEnd = SystemClock.elapsedRealtime()
    }
    fun isWorking() = working.get() > 0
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

/** Operación larga: pantalla encendida y sin bloqueo automático mientras dure. */
fun Activity.workStart() {
    Session.beginWork()
    runOnUiThread { window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
}

fun Activity.workEnd() {
    Session.endWork()
    runOnUiThread { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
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
    private const val MAX_LOCK = 3_600_000L

    private fun prefs(c: Context) = c.getSharedPreferences("baul", Context.MODE_PRIVATE)

    fun isSet(c: Context) = prefs(c).contains("hash")

    private fun hash(salt: String, pin: String): String =
        MessageDigest.getInstance("SHA-256").digest((salt + pin).toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun set(c: Context, pin: String) {
        val salt = UUID.randomUUID().toString()
        prefs(c).edit().putString("salt", salt).putString("hash", hash(salt, pin))
            .putInt("fails", 0).putLong("lockUntil", 0L).apply()
    }

    fun check(c: Context, pin: String): Boolean {
        val p = prefs(c)
        val salt = p.getString("salt", "") ?: ""
        return p.getString("hash", null) == hash(salt, pin)
    }

    /** Milisegundos que faltan para poder volver a intentar (0 = ya se puede). */
    fun remainingLockMs(c: Context): Long {
        val p = prefs(c)
        val now = System.currentTimeMillis()
        var rem = p.getLong("lockUntil", 0L) - now
        if (rem > MAX_LOCK) {            // reloj movido hacia atrás
            p.edit().putLong("lockUntil", now + MAX_LOCK).apply()
            rem = MAX_LOCK
        }
        return if (rem > 0) rem else 0L
    }

    /** Registra un PIN incorrecto. Desde el 3.º seguido hay espera: 30 s, 1 min, 2 min... hasta 1 hora. */
    fun registerFail(c: Context): Long {
        val p = prefs(c)
        val fails = p.getInt("fails", 0) + 1
        var lock = 0L
        val e = p.edit().putInt("fails", fails)
        if (fails >= 3) {
            lock = minOf(MAX_LOCK, 30_000L shl minOf(fails - 3, 7))
            e.putLong("lockUntil", System.currentTimeMillis() + lock)
        }
        e.commit()
        return lock
    }

    fun registerSuccess(c: Context) {
        prefs(c).edit().putInt("fails", 0).putLong("lockUntil", 0L).apply()
    }

    fun bioEnabled(c: Context) = prefs(c).getBoolean("bio", false)
    fun setBio(c: Context, on: Boolean) { prefs(c).edit().putBoolean("bio", on).apply() }

    fun fmt(ms: Long): String {
        val s = (ms + 999) / 1000
        return if (s >= 60) "${s / 60} min ${s % 60} s" else "$s s"
    }
}

package com.kovich.baul

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock

/** Si la app estuvo fuera de pantalla 1 minuto o más, vuelve a pedir el PIN. */
class App : Application() {
    companion object { const val LOCK_MS = 60_000L }

    private var started = 0
    private var bgSince = 0L

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) {
                if (started == 0 && bgSince > 0 && Session.unlocked && a !is PinActivity &&
                    !Session.isWorking() &&
                    SystemClock.elapsedRealtime() - maxOf(bgSince, Session.lastWorkEnd) >= LOCK_MS
                ) {
                    Session.unlocked = false
                    a.startActivity(
                        Intent(a, PinActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    )
                }
                started++
            }

            override fun onActivityStopped(a: Activity) {
                started--
                if (started <= 0) {
                    started = 0
                    bgSince = SystemClock.elapsedRealtime()
                }
            }

            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }
}

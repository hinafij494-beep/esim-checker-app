package com.esimfreeglobal.checker

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate

/** التطبيق دايماً داكن — زي هوية الجروب. */
class CheckerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
    }
}

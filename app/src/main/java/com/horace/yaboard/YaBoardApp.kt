package com.horace.yaboard

import android.app.Application
import com.google.android.material.color.DynamicColors

/** Applies Material You wallpaper colors to the settings screens on Android 12+. */
class YaBoardApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}

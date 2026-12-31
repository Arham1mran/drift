package com.arham.drift

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    const val NAME = "drift_prefs"

    const val STYLE = "style"              // one of Style.key
    const val DENSITY = "density"          // 0..100
    const val SPEED = "speed"              // 0..100
    const val GLOW = "glow"                // 0..100
    const val TILT = "react_tilt"          // bool
    const val BATTERY = "react_battery"    // bool
    const val LINKS = "constellation"      // bool
    const val SAVER = "battery_saver"      // bool, default OFF

    const val DEFAULT_DENSITY = 55
    const val DEFAULT_SPEED = 45
    const val DEFAULT_GLOW = 60

    fun get(context: Context): SharedPreferences =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
}

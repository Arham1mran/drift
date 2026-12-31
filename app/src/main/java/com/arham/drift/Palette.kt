package com.arham.drift

import android.graphics.Color
import java.util.Calendar

/**
 * The sky the particles drift in. Colours are chosen by wall-clock time and
 * cross-faded between the stops below, so the wallpaper is never the same
 * colour at breakfast as it is at midnight.
 */
object Palette {

    class Scheme(var top: Int, var bottom: Int, var accent: Int)

    private class Stop(val hour: Float, val top: Int, val bottom: Int, val accent: Int)

    private val stops = listOf(
        Stop(0f, 0xFF05060F.toInt(), 0xFF0D1B3E.toInt(), 0xFF5B8CFF.toInt()),   // deep night
        Stop(5f, 0xFF141033.toInt(), 0xFF4A2B5C.toInt(), 0xFFB06AB3.toInt()),   // pre-dawn
        Stop(7f, 0xFF3B2A4A.toInt(), 0xFFE8846B.toInt(), 0xFFFFC48C.toInt()),   // dawn
        Stop(10f, 0xFF1E4C8A.toInt(), 0xFF7FB2E5.toInt(), 0xFFFFFFFF.toInt()),  // morning
        Stop(14f, 0xFF14406E.toInt(), 0xFF5E9BD6.toInt(), 0xFFEAF4FF.toInt()),  // afternoon
        Stop(18f, 0xFF4A2A5E.toInt(), 0xFFE0715C.toInt(), 0xFFFFB07C.toInt()),  // dusk
        Stop(21f, 0xFF0B0D24.toInt(), 0xFF2A1B4A.toInt(), 0xFF7A6BFF.toInt()),  // evening
        Stop(24f, 0xFF05060F.toInt(), 0xFF0D1B3E.toInt(), 0xFF5B8CFF.toInt()),  // wraps to night
    )

    /** Hours since midnight, as a fraction. */
    fun currentHour(): Float {
        val c = Calendar.getInstance()
        return c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f
    }

    fun schemeAt(hour: Float, out: Scheme) {
        var lo = stops[0]
        var hi = stops[stops.size - 1]
        for (i in 0 until stops.size - 1) {
            if (hour >= stops[i].hour && hour <= stops[i + 1].hour) {
                lo = stops[i]
                hi = stops[i + 1]
                break
            }
        }
        val span = hi.hour - lo.hour
        val t = if (span <= 0f) 0f else ((hour - lo.hour) / span).coerceIn(0f, 1f)
        // Smoothstep so colour changes ease in and out rather than ramping linearly.
        val e = t * t * (3f - 2f * t)
        out.top = blend(lo.top, hi.top, e)
        out.bottom = blend(lo.bottom, hi.bottom, e)
        out.accent = blend(lo.accent, hi.accent, e)
    }

    fun blend(a: Int, b: Int, t: Float): Int {
        val inv = 1f - t
        return Color.argb(
            (Color.alpha(a) * inv + Color.alpha(b) * t).toInt(),
            (Color.red(a) * inv + Color.red(b) * t).toInt(),
            (Color.green(a) * inv + Color.green(b) * t).toInt(),
            (Color.blue(a) * inv + Color.blue(b) * t).toInt(),
        )
    }
}

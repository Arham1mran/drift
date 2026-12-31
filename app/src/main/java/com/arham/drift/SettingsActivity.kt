package com.arham.drift

import android.app.Activity
import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.IOException

class SettingsActivity : Activity() {

    private val styleChips = HashMap<Style, TextView>()
    private lateinit var preview: ScenePreviewView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        preview = findViewById(R.id.preview)
        buildStylePicker()

        bindSlider(R.id.density, Prefs.DENSITY, Prefs.DEFAULT_DENSITY)
        bindSlider(R.id.speed, Prefs.SPEED, Prefs.DEFAULT_SPEED)
        bindSlider(R.id.glow, Prefs.GLOW, Prefs.DEFAULT_GLOW)

        bindSwitch(R.id.tilt, Prefs.TILT)
        bindSwitch(R.id.battery, Prefs.BATTERY)
        bindSwitch(R.id.links, Prefs.LINKS)
        bindSwitch(R.id.saver, Prefs.SAVER, default = false)

        findViewById<Button>(R.id.setWallpaper).setOnClickListener { openPicker() }
        findViewById<Button>(R.id.fixLock).setOnClickListener { clearLockWallpaper() }
        findViewById<Button>(R.id.turnOff).setOnClickListener { turnOff() }
    }

    /**
     * Remove the live wallpaper entirely and fall back to the system default.
     *
     * A live wallpaper redraws whenever the home screen is visible, so the only way to spend
     * exactly zero power on it is to stop being the wallpaper. Battery saver throttles; this
     * unbinds. Nothing is uninstalled — "Set as wallpaper" puts it straight back.
     */
    private fun turnOff() {
        val wm = WallpaperManager.getInstance(this)
        try {
            wm.clear()
            Toast.makeText(this, R.string.turned_off, Toast.LENGTH_LONG).show()
        } catch (e: IOException) {
            Toast.makeText(
                this,
                getString(R.string.turn_off_failed, e.message ?: "unknown"),
                Toast.LENGTH_LONG,
            ).show()
        } catch (e: SecurityException) {
            Toast.makeText(
                this,
                getString(R.string.turn_off_failed, e.message ?: "blocked by system"),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    /**
     * A live wallpaper only reaches the lock screen if nothing else is bound there. MIUI/HyperOS
     * ships a separate lock wallpaper (the Pictorial carousel), which sits on top and wins.
     * Clearing FLAG_LOCK drops it, so the lock screen falls back to the system wallpaper — us.
     */
    private fun clearLockWallpaper() {
        val wm = WallpaperManager.getInstance(this)
        try {
            wm.clear(WallpaperManager.FLAG_LOCK)
            Toast.makeText(this, R.string.lock_cleared, Toast.LENGTH_LONG).show()
        } catch (e: IOException) {
            Toast.makeText(
                this,
                getString(R.string.lock_failed, e.message ?: "unknown"),
                Toast.LENGTH_LONG,
            ).show()
        } catch (e: SecurityException) {
            // Some OEM builds refuse outright rather than throwing IOException.
            Toast.makeText(
                this,
                getString(R.string.lock_failed, e.message ?: "blocked by system"),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun openPicker() {
        val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
            putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                ComponentName(this@SettingsActivity, DriftWallpaperService::class.java),
            )
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, R.string.no_picker, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** A row of tappable chips, one per style, built in code so adding a Style needs no XML. */
    private fun buildStylePicker() {
        val row = findViewById<LinearLayout>(R.id.styleRow)
        val prefs = Prefs.get(this)
        val current = Style.from(prefs.getString(Prefs.STYLE, Style.DRIFT.key))

        for (style in Style.entries) {
            val chip = TextView(this).apply {
                text = style.label
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
                setPadding(dp(18), dp(11), dp(18), dp(11))
                isClickable = true
                setOnClickListener {
                    prefs.edit().putString(Prefs.STYLE, style.key).apply()
                    paintChips(style)
                }
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            lp.rightMargin = dp(10)
            chip.layoutParams = lp
            styleChips[style] = chip
            row.addView(chip)
        }
        paintChips(current)
    }

    private fun paintChips(selected: Style) {
        for ((style, chip) in styleChips) {
            val on = style == selected
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(if (on) 0xFF6C5CE7.toInt() else 0x22FFFFFF)
                setStroke(dp(1), if (on) 0xFFB8AEFF.toInt() else 0x33FFFFFF)
            }
            chip.alpha = if (on) 1f else 0.75f
        }
        // Constellation lines only mean anything in Drift.
        findViewById<View>(R.id.links).visibility =
            if (selected == Style.DRIFT) View.VISIBLE else View.GONE

        preview.setStyle(selected)
    }

    private fun dp(v: Int): Int =
        (v * resources.displayMetrics.density).toInt()

    private fun bindSlider(id: Int, key: String, default: Int) {
        val prefs = Prefs.get(this)
        val bar = findViewById<SeekBar>(id)
        bar.max = 100
        bar.progress = prefs.getInt(key, default)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                if (fromUser) {
                    prefs.edit().putInt(key, value).apply()
                    preview.applyPrefs()
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })
    }

    private fun bindSwitch(id: Int, key: String, default: Boolean = true) {
        val prefs = Prefs.get(this)
        val sw = findViewById<Switch>(id)
        sw.isChecked = prefs.getBoolean(key, default)
        sw.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            prefs.edit().putBoolean(key, checked).apply()
            preview.applyPrefs()
        }
    }
}

package com.arham.drift

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Canvas
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.MotionEvent
import android.view.SurfaceHolder
import kotlin.math.hypot

/**
 * Owns the frame loop, the sensors and the settings. The actual look lives in a [Scene], swapped
 * out whenever the user picks a different style.
 */
class DriftWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = DriftEngine()

    private inner class DriftEngine :
        Engine(), SharedPreferences.OnSharedPreferenceChangeListener {

        private val handler = Handler(Looper.getMainLooper())
        private val drawRunner = Runnable { frame() }
        private var visible = false

        private val env = Env()
        private var scene: Scene = DriftScene()
        private var style = Style.DRIFT
        private val tilt = TiltTracker(this@DriftWallpaperService)

        private var lastFrameNanos = 0L
        private var lastTouchX = 0f
        private var lastTouchY = 0f
        private var useHardware = true
        private var batteryAttached = false

        private val batteryReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                intent ?: return
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) env.battery = level.toFloat() / scale
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                env.charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            }
        }

        private lateinit var prefs: SharedPreferences

        private fun loadPrefs() {
            env.density = prefs.getInt(Prefs.DENSITY, Prefs.DEFAULT_DENSITY) / 100f
            env.speed = prefs.getInt(Prefs.SPEED, Prefs.DEFAULT_SPEED) / 100f
            env.glow = prefs.getInt(Prefs.GLOW, Prefs.DEFAULT_GLOW) / 100f
            env.reactTilt = prefs.getBoolean(Prefs.TILT, true)
            env.reactBattery = prefs.getBoolean(Prefs.BATTERY, true)
            env.links = prefs.getBoolean(Prefs.LINKS, true)
            env.saver = prefs.getBoolean(Prefs.SAVER, false)

            val wanted = Style.from(prefs.getString(Prefs.STYLE, Style.DRIFT.key))
            if (wanted != style) {
                scene.release()
                style = wanted
                scene = Style.build(wanted)
                if (env.width > 0) scene.resize(env)
            }
        }

        override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
            loadPrefs()
            if (env.width > 0) scene.resize(env)
        }

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            setTouchEventsEnabled(true)
            env.dp = resources.displayMetrics.density
            prefs = Prefs.get(this@DriftWallpaperService)
            prefs.registerOnSharedPreferenceChangeListener(this)
            loadPrefs()
        }

        override fun onDestroy() {
            super.onDestroy()
            handler.removeCallbacks(drawRunner)
            prefs.unregisterOnSharedPreferenceChangeListener(this)
            detachSensors()
            scene.release()
        }

        override fun onVisibilityChanged(vis: Boolean) {
            visible = vis
            if (vis) {
                // Re-assert on every resume. Coming back from the lock screen can leave touch
                // delivery switched off, which is why taps stopped registering after unlocking.
                setTouchEventsEnabled(true)
                // Stale touches from before the lock would otherwise pop the instant we resume.
                env.touches.clear()
                attachSensors()
                lastFrameNanos = System.nanoTime()
                handler.post(drawRunner)
            } else {
                // Nothing is on screen, so burn no CPU and no battery.
                handler.removeCallbacks(drawRunner)
                detachSensors()
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder?, format: Int, w: Int, h: Int) {
            super.onSurfaceChanged(holder, format, w, h)
            setTouchEventsEnabled(true)
            env.width = w
            env.height = h
            tilt.readRotation()
            tilt.resetBaseline()
            scene.resize(env)
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder?) {
            super.onSurfaceDestroyed(holder)
            visible = false
            handler.removeCallbacks(drawRunner)
            detachSensors()
        }

        override fun onOffsetsChanged(
            xOffset: Float, yOffset: Float,
            xStep: Float, yStep: Float,
            xPixels: Int, yPixels: Int,
        ) {
            // A launcher that doesn't scroll the wallpaper reports xOffset = 0 with a step of 0
            // or 1. Taking (xOffset - 0.5) at face value then pins this at -0.5 forever, which
            // shoves every scene permanently to one side — it's why Neon Grid sat off-centre.
            // Only trust the offset when there are genuinely multiple pages to scroll through.
            env.pageOffset = if (xStep > 0f && xStep < 1f) xOffset - 0.5f else 0f
        }

        override fun onTouchEvent(event: MotionEvent?) {
            event ?: return
            env.fingerX = event.x
            env.fingerY = event.y
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    env.fingerDown = true
                    addTouch(event.x, event.y, tap = true)
                }
                MotionEvent.ACTION_MOVE -> {
                    // Drop a trail point as the finger travels. These are NOT taps — they stir
                    // the scene without firing another impact ring.
                    if (hypot(event.x - lastTouchX, event.y - lastTouchY) > 40f * env.dp) {
                        addTouch(event.x, event.y, tap = false)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> env.fingerDown = false
            }
        }

        private fun addTouch(x: Float, y: Float, tap: Boolean) {
            if (env.touches.size >= 8) env.touches.removeAt(0)
            env.touches.add(Touch(x, y, tap))
            lastTouchX = x
            lastTouchY = y
        }

        private fun attachSensors() {
            tilt.attach()
            if (!batteryAttached) {
                registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                batteryAttached = true
            }
        }

        private fun detachSensors() {
            tilt.detach()
            if (batteryAttached) {
                try {
                    unregisterReceiver(batteryReceiver)
                } catch (_: IllegalArgumentException) {
                    // Already gone.
                }
                batteryAttached = false
            }
        }

        /**
         * Prefer a GPU-backed canvas — Rain on Glass fills every droplet with a bitmap shader,
         * which is painful in software. Falls back permanently the first time it's refused, since
         * not every surface will hand one over.
         */
        private fun lock(holder: SurfaceHolder): Canvas? {
            if (useHardware) {
                try {
                    val c = holder.lockHardwareCanvas()
                    if (c != null) return c
                } catch (_: Throwable) {
                    // Fall through and never ask again.
                }
                useHardware = false
            }
            return holder.lockCanvas()
        }

        private fun frame() {
            val now = System.nanoTime()
            var dt = (now - lastFrameNanos) / 1_000_000_000f
            lastFrameNanos = now
            if (dt <= 0f || dt > 0.05f) dt = 0.016f   // guard against pauses / first frame
            env.clock += dt

            tilt.update(env, dt)

            val it = env.touches.iterator()
            while (it.hasNext()) {
                val t = it.next()
                t.age += dt
                if (t.age > Touch.LIFETIME) it.remove()
            }

            scene.update(env, dt)

            val holder = surfaceHolder
            var canvas: Canvas? = null
            try {
                canvas = lock(holder)
                if (canvas != null) scene.render(env, canvas)
            } finally {
                if (canvas != null) {
                    try {
                        holder.unlockCanvasAndPost(canvas)
                    } catch (_: IllegalArgumentException) {
                        // Surface vanished mid-frame.
                    }
                }
            }

            handler.removeCallbacks(drawRunner)
            if (visible) {
                // Frame rate is by far the biggest lever on power and thermals, and a drifting
                // background is the last thing on a phone that needs 60fps. 30 is the default;
                // the eye can't tell on this content, and it halves the GPU work forever.
                val delay = when {
                    env.saver -> 66L                                                       // ~15fps
                    env.reactBattery && !env.charging && env.battery < 0.15f -> 50L        // ~20fps
                    else -> 33L                                                            // ~30fps
                }
                // Subtract the time this frame actually took, so a slow frame doesn't stack on
                // top of a full delay and drag the effective rate down further.
                val spent = (System.nanoTime() - now) / 1_000_000L
                handler.postDelayed(drawRunner, (delay - spent).coerceAtLeast(4L))
            }
        }
    }
}

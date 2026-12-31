package com.arham.drift

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Turns the gravity sensor into the two tilt signals scenes actually want. Shared by the wallpaper
 * engine and the settings preview so the maths exists in exactly one place.
 *
 * The subtlety: the sensor reports the REACTION force, so a phone held upright reads +9.81 on y.
 * Using that raw value as "tilt" pins it at 1.0 whenever you're holding the phone normally, which
 * applies a permanent phantom force to every scene. So there are two outputs:
 *
 *  - absolute gravity (which way is really down), for anything that should physically fall
 *  - relative tilt (deviation from how you've *just* been holding it), for parallax and lean
 */
class TiltTracker(private val context: Context) : SensorEventListener {

    private val sensorManager by lazy {
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    }
    private val sensor: Sensor? by lazy {
        sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    }

    @Suppress("DEPRECATION")
    private val windowManager by lazy {
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    private var rotation = Surface.ROTATION_0
    private var rawGx = 0f
    private var rawGy = 1f

    private var baseX = 0f
    private var baseY = 1f
    private var baseInit = false
    private var prevGx = 0f
    private var prevGy = 1f

    private var attached = false

    fun attach() {
        if (attached) return
        readRotation()
        sensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        attached = true
    }

    fun detach() {
        if (!attached) return
        sensorManager.unregisterListener(this)
        attached = false
    }

    @Suppress("DEPRECATION")
    fun readRotation() {
        rotation = windowManager.defaultDisplay?.rotation ?: Surface.ROTATION_0
    }

    /** The resting hold is meaningless in a new orientation — make it re-learn. */
    fun resetBaseline() {
        baseInit = false
    }

    fun update(env: Env, dt: Float) {
        // Smooth the raw reading so a jolt doesn't snap the whole scene sideways.
        val k = 1f - exp((-8f * dt).toDouble()).toFloat()
        env.gravX += (rawGx - env.gravX) * k
        env.gravY += (rawGy - env.gravY) * k

        if (!baseInit) {
            baseX = env.gravX
            baseY = env.gravY
            baseInit = true
        }
        // ~2.5s time constant: a deliberate tilt registers, then the scene eases back to neutral
        // rather than staying permanently shoved over.
        val bk = 1f - exp((-dt / 2.5f).toDouble()).toFloat()
        baseX += (env.gravX - baseX) * bk
        baseY += (env.gravY - baseY) * bk

        env.tiltX = ((env.gravX - baseX) * 2.6f).coerceIn(-1f, 1f)
        env.tiltY = ((env.gravY - baseY) * 2.6f).coerceIn(-1f, 1f)

        // Shake = how fast the down-vector is swinging around.
        val jolt = hypot(env.gravX - prevGx, env.gravY - prevGy) / dt.coerceAtLeast(0.001f)
        prevGx = env.gravX
        prevGy = env.gravY
        env.shake = maxOf(env.shake - dt * 1.5f, (jolt / 8f).coerceIn(0f, 1f))
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        // Sensor axes are fixed to the physical device, so they have to be rotated into screen
        // space or landscape swaps x and y.
        val vx = event.values[0]
        val vy = event.values[1]
        val ax: Float
        val ay: Float
        when (rotation) {
            Surface.ROTATION_90 -> { ax = -vy; ay = vx }
            Surface.ROTATION_180 -> { ax = -vx; ay = -vy }
            Surface.ROTATION_270 -> { ax = vy; ay = -vx }
            else -> { ax = vx; ay = vy }
        }
        // Screen y grows downward, so gravity-down is +ay and gravity-right is -ax.
        rawGx = (-ax / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
        rawGy = (ay / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

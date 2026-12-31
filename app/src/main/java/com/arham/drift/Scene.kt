package com.arham.drift

import android.graphics.Canvas

/**
 * A live touch. Scenes read these and decide what a poke means for them.
 *
 * [tap] separates the initial contact from the trail of points a drag leaves behind. Impact
 * effects — expanding rings, screen flashes, shockwaves — should fire only on a tap, or a single
 * swipe stacks eight sets of rings on top of each other. Continuous effects (pushing particles
 * around, sparks) can safely use every touch.
 */
class Touch(val x: Float, val y: Float, val tap: Boolean = true) {
    var age = 0f

    /**
     * Set by a scene once it has fired its one-off impact effect for this touch.
     *
     * Flagging the touch itself is deliberate: touches are removed from the FRONT of the list as
     * they expire, so any index-based "how many have I handled" counter desynchronises the moment
     * one is dropped — which is every swipe.
     */
    var burst = false

    /** 0 at the moment of contact, 1 when the burst has fully faded. */
    fun life(): Float = (age / LIFETIME).coerceIn(0f, 1f)

    companion object {
        const val LIFETIME = 1.1f
    }
}

/**
 * Everything the engine knows about the phone right now, handed to whichever scene is running.
 *
 * There are two different notions of tilt here, and picking the wrong one is what made the first
 * version feel broken:
 *
 *  - [gravX]/[gravY] is ABSOLUTE: which way is actually down, in screen coordinates. Held upright
 *    it's (0, 1); flat on a table it's (0, 0) because gravity is straight into the screen and has
 *    no component in the plane. Use this for anything that should physically fall.
 *
 *  - [tiltX]/[tiltY] is RELATIVE: how far you've tilted away from however you were *just* holding
 *    it. At rest it settles back to (0, 0) no matter the angle. Use this for parallax and lean,
 *    so a scene isn't permanently shoved sideways just because you hold your phone at 70°.
 */
class Env {
    var width = 0
    var height = 0
    var dp = 1f
    var clock = 0f

    /** Absolute down-vector in screen space: x right, y down. */
    var gravX = 0f
    var gravY = 1f

    /** Deviation from the resting hold. Recentres itself. */
    var tiltX = 0f
    var tiltY = 0f

    /** 0..1, spikes when the phone is physically shaken. */
    var shake = 0f

    var pageOffset = 0f
    var battery = 1f
    var charging = false

    var density = 0.55f
    var speed = 0.45f
    var glow = 0.6f

    var reactTilt = true
    var reactBattery = true
    var links = true

    /** User-forced low-power mode: fewer things on screen and a slower frame rate. */
    var saver = false

    val touches = ArrayList<Touch>()
    var fingerX = -1f
    var fingerY = -1f
    var fingerDown = false

    /** Relative tilt, gated on the user's preference. For parallax and lean. */
    val tx: Float get() = if (reactTilt) tiltX else 0f
    val ty: Float get() = if (reactTilt) tiltY else 0f

    /** Absolute gravity, gated on the preference — with tilt off, down is just down. */
    val gx: Float get() = if (reactTilt) gravX else 0f
    val gy: Float get() = if (reactTilt) gravY else 1f

    /**
     * How much the scene is allowed to draw: 1.0 at full charge, sagging toward 0.35 as the
     * battery drains, and hard-capped in saver mode. Scenes multiply their object counts by this.
     */
    fun energy(): Float {
        val fromBattery = if (reactBattery && !charging) 0.35f + 0.65f * battery else 1f
        return if (saver) minOf(fromBattery, 0.4f) else fromBattery
    }
}

interface Scene {
    fun resize(env: Env)
    fun update(env: Env, dt: Float)
    fun render(env: Env, canvas: Canvas)
    fun release() {}
}

enum class Style(val key: String, val label: String) {
    DRIFT("drift", "Drift"),
    AURORA("aurora", "Aurora"),
    WARP("warp", "Warp"),
    GLASS("glass", "Rain on Glass"),
    SNOW("snow", "Snow Globe"),
    SAKURA("sakura", "Sakura"),
    NEON("neon", "Neon Grid"),
    RAIN("rain", "Digital Rain"),
    BUBBLES("bubbles", "Bubble Pop");

    companion object {
        /** Unknown keys fall back to Drift, so a removed style just reverts rather than crashing. */
        fun from(key: String?): Style = entries.firstOrNull { it.key == key } ?: DRIFT

        fun build(style: Style): Scene = when (style) {
            DRIFT -> DriftScene()
            AURORA -> AuroraScene()
            WARP -> WarpScene()
            GLASS -> GlassRainScene()
            SNOW -> SnowScene()
            SAKURA -> SakuraScene()
            NEON -> NeonGridScene()
            RAIN -> DigitalRainScene()
            BUBBLES -> BubblesScene()
        }
    }
}

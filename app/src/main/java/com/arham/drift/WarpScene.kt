package com.arham.drift

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlin.math.abs
import kotlin.random.Random

/**
 * Flying through a star field.
 *
 * Real 3D: stars hold an (x, y, z) and get perspective-projected each frame. Drawing a line from
 * the previous projection to the current one gives motion streaks for free — the faster you go,
 * the longer they stretch. Tilt steers the direction of travel; a tap punches the throttle.
 */
class WarpScene : Scene {

    private class Star {
        var x = 0f; var y = 0f; var z = 0f
        var px = 0f; var py = 0f      // previous projection, for the streak
        var seeded = false
        var tint = 0
    }

    private val stars = ArrayList<Star>()
    private val rng = Random(System.nanoTime())

    private val bgPaint = Paint()
    private val streakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
    }
    private val flashPaint = Paint()

    private var warp = 0f       // extra throttle from taps, decays
    private val depth = 1400f

    private val tints = intArrayOf(
        0xFFFFFFFF.toInt(), 0xFFCFE3FF.toInt(), 0xFFFFE9C4.toInt(), 0xFFB9D4FF.toInt(),
    )

    override fun resize(env: Env) {
        stars.clear()
        repeat((90 + env.density * 260f).toInt()) { stars.add(spawn(env, true)) }
    }

    private fun spawn(env: Env, anywhere: Boolean) = Star().apply {
        val spread = (env.width + env.height) * 0.8f
        x = (rng.nextFloat() - 0.5f) * spread
        y = (rng.nextFloat() - 0.5f) * spread
        z = if (anywhere) rng.nextFloat() * depth + 1f else depth
        tint = tints[rng.nextInt(tints.size)]
        seeded = false
    }

    override fun update(env: Env, dt: Float) {
        warp = (warp - dt * 1.3f).coerceAtLeast(0f)
        // Only a tap slams the throttle; a drag would hold it pinned open the whole way.
        for (t in env.touches) if (t.tap && t.age < 0.1f) warp = 1f
        // Shaking the phone is the throttle too.
        if (env.shake > 0.3f) warp = maxOf(warp, env.shake)

        val speed = (170f + env.speed * 620f) * (1f + warp * 5.5f) * env.energy()
        val count = (90 + env.density * 260f).toInt()
        while (stars.size < count) stars.add(spawn(env, true))
        while (stars.size > count) stars.removeAt(stars.size - 1)

        for (s in stars) {
            s.z -= speed * dt
            // Steering: tilt slides the field sideways as it rushes past.
            s.x -= env.tx * 260f * dt
            s.y -= env.ty * 260f * dt
            if (s.z < 8f) {
                val fresh = spawn(env, false)
                s.x = fresh.x; s.y = fresh.y; s.z = depth
                s.tint = fresh.tint
                s.seeded = false
            }
        }
    }

    override fun render(env: Env, canvas: Canvas) {
        bgPaint.color = 0xFF01020A.toInt()
        canvas.drawRect(0f, 0f, env.width.toFloat(), env.height.toFloat(), bgPaint)

        val cx = env.width * 0.5f + env.pageOffset * 60f * env.dp
        val cy = env.height * 0.5f
        val f = env.width * 0.9f
        val bright = 0.5f + env.glow * 0.5f

        for (s in stars) {
            val sx = cx + (s.x / s.z) * f
            val sy = cy + (s.y / s.z) * f
            if (!s.seeded) {
                s.px = sx; s.py = sy
                s.seeded = true
            }
            // Near stars are bigger and brighter; far ones fade into the black.
            val near = (1f - s.z / depth).coerceIn(0f, 1f)
            val a = (near * near * 255f * bright).toInt().coerceIn(0, 255)
            if (a > 3 && sx > -50f && sx < env.width + 50f && sy > -50f && sy < env.height + 50f) {
                streakPaint.color = s.tint
                streakPaint.alpha = a
                streakPaint.strokeWidth = (0.7f + near * 2.4f) * env.dp
                if (abs(sx - s.px) + abs(sy - s.py) > 0.6f) {
                    canvas.drawLine(s.px, s.py, sx, sy, streakPaint)
                } else {
                    canvas.drawPoint(sx, sy, streakPaint)
                }
            }
            s.px = sx
            s.py = sy
        }

        if (warp > 0.01f) {
            flashPaint.color = Color.WHITE
            flashPaint.alpha = (warp * warp * 70f).toInt().coerceIn(0, 255)
            canvas.drawRect(0f, 0f, env.width.toFloat(), env.height.toFloat(), flashPaint)
        }
    }
}

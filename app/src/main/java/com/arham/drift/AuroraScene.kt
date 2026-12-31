package com.arham.drift

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * Northern lights: layered curtains of light rippling over a star field.
 *
 * Each ribbon is a filled path whose top edge is a sum of sine waves, faded out downward by a
 * vertical gradient. Tilt sways the curtains and slides the layers against each other; a touch
 * pushes a travelling bulge along them.
 */
class AuroraScene : Scene {

    private class Ribbon {
        var baseY = 0f
        var height = 0f
        var amp = 0f
        var speed = 0f
        var phase = 0f
        var color = 0
        var depth = 0f
        var shader: LinearGradient? = null
    }

    private class Star {
        var x = 0f; var y = 0f; var r = 0f; var twinkle = 0f
    }

    private val ribbons = ArrayList<Ribbon>()
    private val stars = ArrayList<Star>()
    private val rng = Random(System.nanoTime())

    private val skyPaint = Paint()
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var skyShader: LinearGradient? = null
    private var churn = 0f

    private val palette = intArrayOf(
        0xFF3DFFA8.toInt(), 0xFF23D5C8.toInt(), 0xFF6C7BFF.toInt(),
        0xFFB05CFF.toInt(), 0xFF2BFF7A.toInt(),
    )

    override fun resize(env: Env) {
        skyShader = null

        stars.clear()
        repeat((50 + env.density * 90f).toInt()) {
            stars.add(Star().apply {
                x = rng.nextFloat() * env.width
                y = rng.nextFloat() * env.height
                r = (0.6f + rng.nextFloat() * 1.4f) * env.dp
                twinkle = rng.nextFloat() * 6.283f
            })
        }

        ribbons.clear()
        val n = 3 + (env.density * 3f).toInt()
        repeat(n) { i ->
            ribbons.add(Ribbon().apply {
                depth = i / n.toFloat()
                baseY = env.height * (0.22f + 0.30f * rng.nextFloat())
                height = env.height * (0.30f + 0.34f * rng.nextFloat())
                amp = (26f + rng.nextFloat() * 60f) * env.dp
                speed = 0.16f + rng.nextFloat() * 0.34f
                phase = rng.nextFloat() * 6.283f
                color = palette[i % palette.size]
            })
        }
    }

    override fun update(env: Env, dt: Float) {
        // A shake sends the curtains churning, then they settle back.
        churn += (env.shake - churn) * (if (env.shake > churn) dt * 6f else dt * 0.8f)
        for (r in ribbons) {
            r.phase += r.speed * dt * (0.4f + env.speed * 1.6f + churn * 3f) * env.energy()
        }
    }

    override fun render(env: Env, canvas: Canvas) {
        val w = env.width.toFloat()
        val h = env.height.toFloat()

        if (skyShader == null) {
            skyShader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(0xFF01030E.toInt(), 0xFF06122B.toInt(), 0xFF0B2038.toInt()),
                floatArrayOf(0f, 0.6f, 1f),
                Shader.TileMode.CLAMP,
            )
            skyPaint.shader = skyShader
        }
        canvas.drawRect(0f, 0f, w, h, skyPaint)

        for (s in stars) {
            val tw = 0.5f + 0.5f * sin(env.clock * 1.8f + s.twinkle)
            starPaint.color = Color.WHITE
            starPaint.alpha = (tw * 190f).toInt().coerceIn(0, 255)
            canvas.drawCircle(s.x - env.tx * 8f * env.dp, s.y - env.ty * 8f * env.dp, s.r, starPaint)
        }

        val step = 10f * env.dp
        for (r in ribbons) {
            // Deeper ribbons move less — cheap parallax.
            val lean = env.tx * 60f * env.dp * (0.35f + r.depth)
            val rise = env.ty * 30f * env.dp * (0.35f + r.depth)
            val drift = env.pageOffset * 80f * env.dp * (0.3f + r.depth)

            if (r.shader == null) {
                r.shader = LinearGradient(
                    0f, r.baseY - r.amp, 0f, r.baseY + r.height,
                    intArrayOf(
                        (r.color and 0x00FFFFFF) or 0x00000000,
                        (r.color and 0x00FFFFFF) or 0x66000000,
                        (r.color and 0x00FFFFFF) or 0x00000000,
                    ),
                    floatArrayOf(0f, 0.28f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }

            path.reset()
            var x = -step
            var first = true
            while (x <= w + step) {
                val t = x + lean + drift
                val y = r.baseY + rise +
                    sin(t * 0.0042f + r.phase) * r.amp +
                    sin(t * 0.0111f - r.phase * 1.7f) * r.amp * 0.45f +
                    sin(t * 0.0026f + r.phase * 0.6f) * r.amp * 0.7f +
                    touchBulge(env, x, r)
                if (first) {
                    path.moveTo(x, y)
                    first = false
                } else {
                    path.lineTo(x, y)
                }
                x += step
            }
            path.lineTo(w + step, r.baseY + r.height + rise)
            path.lineTo(-step, r.baseY + r.height + rise)
            path.close()

            ribbonPaint.shader = r.shader
            ribbonPaint.alpha = (150f * (0.45f + env.glow * 0.75f)).toInt().coerceIn(0, 255)
            canvas.drawPath(path, ribbonPaint)
        }
        ribbonPaint.shader = null
    }

    /** A touch pushes a bump into the curtain that spreads outward and fades. */
    private fun touchBulge(env: Env, x: Float, r: Ribbon): Float {
        var sum = 0f
        for (t in env.touches) {
            val front = t.age * 700f
            val d = abs(x - t.x)
            val width = 190f * env.dp
            if (abs(d - front) < width) {
                val k = 1f - abs(d - front) / width
                sum -= k * k * (1f - t.life()) * 130f * env.dp * (0.4f + r.depth)
            }
        }
        return sum
    }
}

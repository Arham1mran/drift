package com.arham.drift

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Anime-flavoured: cherry blossom petals falling past a big soft moon.
 * Tilt is wind. A tap is a gust that blows the petals outward.
 */
class SakuraScene : Scene {

    private class Petal {
        var x = 0f; var y = 0f
        var vx = 0f; var vy = 0f
        var size = 0f
        var spin = 0f
        var spinRate = 0f
        var sway = 0f
        var swayRate = 0f
        var depth = 0f
        var tint = 0
    }

    private val petals = ArrayList<Petal>()
    private val rng = Random(System.nanoTime())

    private val bgPaint = Paint()
    private val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val petalPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gustPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val petalPath = Path()

    private var bgShader: LinearGradient? = null
    private var moonShader: RadialGradient? = null

    // Day and night versions of the same scene; the clock crossfades between them.
    private val dayTop = 0xFF6E4B7A.toInt()
    private val dayBottom = 0xFFF3A6A0.toInt()
    private val nightTop = 0xFF120B2E.toInt()
    private val nightBottom = 0xFF4A2A5E.toInt()

    private val tints = intArrayOf(
        0xFFFFD3E2.toInt(), 0xFFFFB7CE.toInt(), 0xFFFF9BBB.toInt(), 0xFFFFE9F1.toInt(),
    )

    private var top = 0
    private var bottom = 0
    private var moonAlpha = 0f

    override fun resize(env: Env) {
        bgShader = null
        moonShader = null
        rebuild(env)
    }

    private fun targetCount(env: Env): Int =
        ((26 + env.density * 90f) * env.energy()).toInt().coerceAtLeast(12)

    private fun rebuild(env: Env) {
        val want = targetCount(env)
        while (petals.size > want) petals.removeAt(petals.size - 1)
        while (petals.size < want) petals.add(spawn(env, true))
    }

    private fun spawn(env: Env, anywhere: Boolean) = Petal().apply {
        x = rng.nextFloat() * env.width
        y = if (anywhere) rng.nextFloat() * env.height else -20f * env.dp
        depth = 0.35f + rng.nextFloat() * 0.65f
        size = (5f + depth * 9f) * env.dp
        spin = rng.nextFloat() * 6.283f
        spinRate = (rng.nextFloat() - 0.5f) * 2.4f
        sway = rng.nextFloat() * 6.283f
        swayRate = 0.6f + rng.nextFloat() * 1.1f
        vx = 0f
        vy = (14f + rng.nextFloat() * 22f) * depth
        tint = tints[rng.nextInt(tints.size)]
    }

    /** One petal, drawn at the origin: two curves meeting at a point, with a notch at the tip. */
    private fun buildPetal(s: Float) {
        petalPath.reset()
        petalPath.moveTo(0f, -s)
        petalPath.cubicTo(s * 0.9f, -s * 0.5f, s * 0.7f, s * 0.6f, 0f, s)
        petalPath.cubicTo(-s * 0.7f, s * 0.6f, -s * 0.9f, -s * 0.5f, 0f, -s)
        petalPath.close()
    }

    override fun update(env: Env, dt: Float) {
        if (petals.size != targetCount(env)) rebuild(env)

        // 6am–6pm is day, and the two hours either side are the crossfade.
        val h = Palette.currentHour()
        val dayness = when {
            h < 4f || h > 20f -> 0f
            h in 7f..17f -> 1f
            h < 7f -> (h - 4f) / 3f
            else -> 1f - (h - 17f) / 3f
        }.coerceIn(0f, 1f)
        val nt = Palette.blend(nightTop, dayTop, dayness)
        val nb = Palette.blend(nightBottom, dayBottom, dayness)
        if (nt != top || nb != bottom) { top = nt; bottom = nb; bgShader = null }
        moonAlpha = 1f - dayness

        val wind = env.tx * 90f
        val fall = 0.5f + env.speed * 1.4f

        for (p in petals) {
            p.sway += p.swayRate * dt
            p.spin += p.spinRate * dt

            // A shake is a squall: petals get flung and spun instead of drifting.
            if (env.shake > 0.04f) {
                p.vx += (rng.nextFloat() - 0.5f) * env.shake * 900f * p.depth * dt
                p.vy += (rng.nextFloat() - 0.5f) * env.shake * 700f * p.depth * dt
                p.spinRate += (rng.nextFloat() - 0.5f) * env.shake * 14f * dt
            }

            // Petals scull side to side as they fall — that's the sway term.
            val target = wind * p.depth + sin(p.sway) * 26f * p.depth
            p.vx += (target - p.vx) * 2.2f * dt
            p.vy += ((14f + 22f * p.depth) * fall - p.vy) * 1.5f * dt
            p.vy += env.ty * 30f * p.depth * dt

            for (t in env.touches) {
                val dx = p.x - t.x
                val dy = p.y - t.y
                val d = hypot(dx, dy)
                val reach = 260f * env.dp
                if (d < reach && d > 1f) {
                    // A gust: push out from the finger, hardest at the centre, fading with age.
                    val f = (1f - d / reach) * (1f - t.life()) * 900f
                    p.vx += (dx / d) * f * dt
                    p.vy += (dy / d) * f * dt
                    p.spinRate += (rng.nextFloat() - 0.5f) * 6f * dt
                }
            }

            p.x += p.vx * dt
            p.y += p.vy * dt

            val m = 30f * env.dp
            if (p.y > env.height + m) {
                val fresh = spawn(env, false)
                p.x = fresh.x; p.y = -m; p.vx = 0f; p.vy = fresh.vy
            }
            if (p.x < -m) p.x = env.width + m
            if (p.x > env.width + m) p.x = -m
        }
    }

    override fun render(env: Env, canvas: Canvas) {
        if (bgShader == null && env.height > 0) {
            bgShader = LinearGradient(
                0f, 0f, 0f, env.height.toFloat(), top, bottom, Shader.TileMode.CLAMP,
            )
            bgPaint.shader = bgShader
        }
        canvas.drawRect(0f, 0f, env.width.toFloat(), env.height.toFloat(), bgPaint)

        // Moon drifts opposite the tilt, which sells it as far away.
        val mx = env.width * 0.72f - env.tx * 16f * env.dp + env.pageOffset * 40f * env.dp
        val my = env.height * 0.2f - env.ty * 10f * env.dp
        val mr = 74f * env.dp
        if (moonAlpha > 0.02f) {
            if (moonShader == null) {
                moonShader = RadialGradient(
                    0f, 0f, mr,
                    intArrayOf(0xFFFFF6E0.toInt(), 0x55FFE9C0, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.save()
            canvas.translate(mx, my)
            moonPaint.shader = moonShader
            moonPaint.alpha = (moonAlpha * 255).toInt().coerceIn(0, 255)
            canvas.drawCircle(0f, 0f, mr, moonPaint)
            canvas.restore()
        }

        for (p in petals) {
            val px = p.x + env.pageOffset * 70f * env.dp * p.depth
            canvas.save()
            canvas.translate(px, p.y)
            canvas.rotate(Math.toDegrees(p.spin.toDouble()).toFloat())
            // Squash on the spin axis so petals look like they're tumbling in 3D.
            canvas.scale(1f, 0.45f + 0.55f * kotlin.math.abs(cos(p.spin * 0.7f)))
            buildPetal(p.size)
            petalPaint.color = p.tint
            petalPaint.alpha = (150 + 105 * p.depth).toInt().coerceIn(0, 255)
            canvas.drawPath(petalPath, petalPaint)
            canvas.restore()
        }

        for (t in env.touches) {
            if (!t.tap) continue   // dragging still blows petals about, it just doesn't ring
            val l = t.life()
            gustPaint.color = 0xFFFFE3EE.toInt()
            gustPaint.alpha = ((1f - l) * 150f).toInt().coerceIn(0, 255)
            gustPaint.strokeWidth = 3f * env.dp * (1f - l)
            canvas.drawCircle(t.x, t.y, t.age * 620f, gustPaint)
        }
    }
}

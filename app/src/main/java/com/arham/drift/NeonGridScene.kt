package com.arham.drift

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * Synthwave: a neon grid running to the horizon under a banded sun.
 *
 * The thing that makes neon read as neon is BLOOM — light bleeding out around the tube. So every
 * line is drawn twice: a wide, faint pass for the glow and a thin, bright core on top. Flat 1px
 * strokes just look like a wireframe.
 *
 * Tilt swings the vanishing point and the horizon; a tap fires a shockwave across the grid.
 */
class NeonGridScene : Scene {

    private class Star {
        var x = 0f; var y = 0f; var r = 0f; var twinkle = 0f
    }

    private val stars = ArrayList<Star>()
    private val rng = Random(System.nanoTime())

    private val skyPaint = Paint()
    private val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ridgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scanPaint = Paint()

    private var skyShader: LinearGradient? = null
    private var sunShader: LinearGradient? = null
    private var sunGlow: RadialGradient? = null
    private var horizonGlow: RadialGradient? = null
    private var reflectGlow: RadialGradient? = null
    private var vignette: RadialGradient? = null
    private var scanShader: BitmapShader? = null
    private var scanBitmap: Bitmap? = null

    private val farRidge = Path()
    private val nearRidge = Path()

    private var scroll = 0f

    private val magenta = 0xFFFF2E88.toInt()
    private val cyan = 0xFF2DE2E6.toInt()
    private val violet = 0xFF7A2BE2.toInt()

    override fun resize(env: Env) {
        skyShader = null
        sunShader = null
        sunGlow = null
        horizonGlow = null
        reflectGlow = null
        vignette = null

        stars.clear()
        val n = (50 + env.density * 90f).toInt()
        repeat(n) {
            stars.add(Star().apply {
                x = rng.nextFloat() * env.width
                y = rng.nextFloat() * env.height * 0.5f
                // A few bright ones stop the sky reading as uniform noise.
                r = (if (rng.nextFloat() < 0.12f) 1.8f else 0.6f) *
                    (1f + rng.nextFloat()) * env.dp
                twinkle = rng.nextFloat() * 6.283f
            })
        }

        buildRidges(env)
        buildScanlines(env)
    }

    override fun release() {
        scanBitmap?.recycle()
        scanBitmap = null
        scanShader = null
    }

    /** Two wireframe ranges on the horizon: a far hazy one and a near dark one, for depth. */
    private fun buildRidges(env: Env) {
        val restHorizon = env.height * 0.52f
        val w = env.width.toFloat()

        fun build(path: Path, maxPeak: Float, step: Float) {
            path.reset()
            path.moveTo(0f, restHorizon)
            var x = 0f
            while (x < w) {
                val s = step * (0.6f + rng.nextFloat() * 0.8f)
                val peak = restHorizon - rng.nextFloat() * maxPeak
                path.lineTo(x + s * 0.5f, peak)
                path.lineTo(x + s, restHorizon)
                x += s
            }
            path.lineTo(w, restHorizon)
            path.lineTo(w, restHorizon + 4f * env.dp)
            path.lineTo(0f, restHorizon + 4f * env.dp)
            path.close()
        }

        build(farRidge, 54f * env.dp, 90f * env.dp)
        build(nearRidge, 34f * env.dp, 130f * env.dp)
    }

    /**
     * CRT scanlines as a 1×3 tiled bitmap. Drawing 800 individual lines a frame would be absurd;
     * this is one rect with a repeating shader.
     */
    private fun buildScanlines(env: Env) {
        scanBitmap?.recycle()
        val period = (3f * env.dp).toInt().coerceAtLeast(3)
        val bmp = Bitmap.createBitmap(1, period, Bitmap.Config.ARGB_8888)
        bmp.setPixel(0, 0, 0x30000000)
        for (i in 1 until period) bmp.setPixel(0, i, 0)
        scanBitmap = bmp
        scanShader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        scanPaint.shader = scanShader
    }

    override fun update(env: Env, dt: Float) {
        // Shake floors the accelerator: the grid rushes past.
        scroll += dt * (0.25f + env.speed * 0.9f + env.shake * 4f) * env.energy()
        if (scroll > 1f) scroll -= 1f
    }

    /**
     * A wide faint bloom, then a bright thin core. Two passes, not three — the third was costing
     * ~50 extra strokes a frame for a difference nobody can see.
     */
    private fun neon(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float,
                     color: Int, core: Float, alpha: Int) {
        gridPaint.color = color
        gridPaint.alpha = (alpha * 0.45f).toInt().coerceIn(0, 255)
        gridPaint.strokeWidth = core * 3.4f
        canvas.drawLine(x0, y0, x1, y1, gridPaint)
        gridPaint.color = Color.WHITE
        gridPaint.alpha = alpha.coerceIn(0, 255)
        gridPaint.strokeWidth = core
        canvas.drawLine(x0, y0, x1, y1, gridPaint)
    }

    override fun render(env: Env, canvas: Canvas) {
        val w = env.width.toFloat()
        val h = env.height.toFloat()
        // Shaders are built against the resting horizon and cached; only the geometry moves with
        // tilt, so the gradients stay put rather than sliding around underneath it.
        val restHorizon = h * 0.52f
        val horizon = restHorizon + env.ty * 26f * env.dp
        val shift = horizon - restHorizon
        val bright = 0.45f + env.glow * 0.55f

        if (skyShader == null) {
            skyShader = LinearGradient(
                0f, 0f, 0f, restHorizon,
                intArrayOf(0xFF05010F.toInt(), 0xFF1B0A3A.toInt(), violet, magenta),
                floatArrayOf(0f, 0.42f, 0.75f, 1f),
                Shader.TileMode.CLAMP,
            )
            skyPaint.shader = skyShader
        }
        canvas.drawRect(0f, 0f, w, horizon + 1f, skyPaint)

        cutPaint.shader = null
        cutPaint.color = 0xFF08010F.toInt()
        canvas.drawRect(0f, horizon, w, h, cutPaint)

        for (s in stars) {
            val sx = s.x - env.tx * 10f * env.dp + env.pageOffset * 30f * env.dp
            val fade = (1f - s.y / restHorizon).coerceIn(0f, 1f)
            val tw = 0.55f + 0.45f * sin(env.clock * 2f + s.twinkle)
            starPaint.color = Color.WHITE
            starPaint.alpha = (fade * tw * 210f).toInt().coerceIn(0, 255)
            canvas.drawCircle(sx, s.y + shift * 0.3f, s.r, starPaint)
        }

        val sunR = 92f * env.dp
        val sunX = w * 0.5f - env.tx * 30f * env.dp + env.pageOffset * 60f * env.dp
        val restSunY = restHorizon - sunR * 0.5f
        val sunY = horizon - sunR * 0.5f

        // Bloom around the sun, before the disc itself.
        if (sunGlow == null) {
            sunGlow = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(0x88FF5E8A.toInt(), 0x33FF2E88, 0x00FF2E88),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.save()
        canvas.clipRect(0f, 0f, w, horizon)
        canvas.translate(sunX, sunY)
        canvas.scale(sunR * 2.1f, sunR * 2.1f)
        glowPaint.shader = sunGlow
        glowPaint.alpha = (200 * bright).toInt().coerceIn(0, 255)
        canvas.drawCircle(0f, 0f, 1f, glowPaint)
        canvas.restore()
        glowPaint.shader = null
        glowPaint.alpha = 255

        if (sunShader == null) {
            sunShader = LinearGradient(
                0f, restSunY - sunR, 0f, restSunY + sunR,
                intArrayOf(0xFFFFF07A.toInt(), 0xFFFFA23F.toInt(), 0xFFFF4E6B.toInt(), magenta),
                floatArrayOf(0f, 0.42f, 0.72f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.save()
        canvas.clipRect(0f, 0f, w, horizon)
        // Clip in device space, then shift so the cached gradient rides along with the disc.
        canvas.translate(0f, sunY - restSunY)
        sunPaint.shader = sunShader
        canvas.drawCircle(sunX, restSunY, sunR, sunPaint)
        sunPaint.shader = null
        // Bands get thicker toward the bottom of the disc — classic retro sun.
        cutPaint.color = 0xFF1B0A3A.toInt()
        var band = 0
        var y = restSunY + sunR * 0.02f
        while (y < restSunY + sunR) {
            val th = (1.4f + band * 1.1f) * env.dp
            canvas.drawRect(sunX - sunR, y, sunX + sunR, y + th, cutPaint)
            y += th + 8f * env.dp
            band++
        }
        canvas.restore()

        // Mountains sit between the sun and the grid.
        canvas.save()
        canvas.translate(0f, shift)
        ridgePaint.style = Paint.Style.FILL
        ridgePaint.color = 0xFF160A33.toInt()
        canvas.drawPath(farRidge, ridgePaint)
        ridgePaint.style = Paint.Style.STROKE
        ridgePaint.strokeWidth = 1.6f * env.dp
        ridgePaint.color = violet
        ridgePaint.alpha = (170 * bright).toInt().coerceIn(0, 255)
        canvas.drawPath(farRidge, ridgePaint)

        ridgePaint.style = Paint.Style.FILL
        ridgePaint.color = 0xFF0A0320.toInt()
        ridgePaint.alpha = 255
        canvas.drawPath(nearRidge, ridgePaint)
        ridgePaint.style = Paint.Style.STROKE
        ridgePaint.color = magenta
        ridgePaint.alpha = (190 * bright).toInt().coerceIn(0, 255)
        canvas.drawPath(nearRidge, ridgePaint)
        canvas.restore()
        ridgePaint.alpha = 255

        // Horizon haze — cached at rest, translated to wherever the horizon is now.
        if (horizonGlow == null) {
            horizonGlow = RadialGradient(
                w * 0.5f, restHorizon, w * 0.8f,
                intArrayOf(0xAAFF2E88.toInt(), 0x22FF2E88, 0x00000000),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.save()
        canvas.translate(0f, shift)
        glowPaint.shader = horizonGlow
        canvas.drawRect(0f, restHorizon - 70f * env.dp, w, restHorizon + 70f * env.dp, glowPaint)
        glowPaint.shader = null
        canvas.restore()

        drawGrid(env, canvas, horizon, sunX, bright)

        // The sun's reflection, spilling down the grid toward the viewer.
        if (reflectGlow == null) {
            reflectGlow = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(0x66FF6B4A, 0x22FF2E88, 0x00FF2E88),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.save()
        canvas.clipRect(0f, horizon, w, h)
        canvas.translate(sunX, horizon)
        canvas.scale(sunR * 2.2f, (h - horizon) * 1.1f)
        glowPaint.shader = reflectGlow
        glowPaint.alpha = (150 * bright).toInt().coerceIn(0, 255)
        canvas.drawCircle(0f, 0f, 1f, glowPaint)
        canvas.restore()
        glowPaint.shader = null
        glowPaint.alpha = 255

        // Shockwave: taps only — a drag would fire one of these every 40dp.
        for (t in env.touches) {
            if (!t.tap) continue
            val l = t.life()
            val r = t.age * 1100f
            wavePaint.color = cyan
            wavePaint.alpha = ((1f - l) * 230f).toInt().coerceIn(0, 255)
            wavePaint.strokeWidth = (4f * env.dp) * (1f - l)
            canvas.drawCircle(t.x, t.y, r, wavePaint)
            wavePaint.color = magenta
            wavePaint.alpha = ((1f - l) * 150f).toInt().coerceIn(0, 255)
            canvas.drawCircle(t.x, t.y, r * 0.7f, wavePaint)
        }

        // CRT scanlines and a vignette, over everything, to tie it together.
        canvas.drawRect(0f, 0f, w, h, scanPaint)

        if (vignette == null) {
            vignette = RadialGradient(
                w * 0.5f, h * 0.5f, maxOf(w, h) * 0.72f,
                intArrayOf(0x00000000, 0x00000000, 0x88000000.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        glowPaint.shader = vignette
        canvas.drawRect(0f, 0f, w, h, glowPaint)
        glowPaint.shader = null
    }

    private fun drawGrid(env: Env, canvas: Canvas, horizon: Float, vanishX: Float, bright: Float) {
        val w = env.width.toFloat()
        val h = env.height.toFloat()
        val depth = (h - horizon) * 0.75f

        canvas.save()
        canvas.clipRect(0f, horizon, w, h)

        // Lines receding to the horizon: y = horizon + depth/z, so they bunch up as z grows.
        // The far ones pile into a solid band anyway, so drawing 26 of them was wasted work.
        for (i in 0 until 18) {
            val z = i + 1f - scroll
            val y = horizon + depth / z
            if (y < horizon || y > h) continue
            val near = ((y - horizon) / (h - horizon)).coerceIn(0f, 1f)
            val a = (near * 230f * bright).toInt()
            neon(canvas, 0f, y, w, y, cyan, (0.5f + near * 1.6f) * env.dp, a)
        }

        // Rails fanning out from the vanishing point. Ones near the centre are further away in
        // perspective terms, so they fade — that's what stops it looking like a flat starburst.
        val spread = w / 5.5f
        for (i in -10..10) {
            val bx = vanishX + i * spread
            val edge = (abs(i) / 10f).coerceIn(0f, 1f)
            val a = ((0.35f + edge * 0.65f) * 200f * bright).toInt()
            neon(canvas, vanishX, horizon, bx, h, magenta, 0.9f * env.dp, a)
        }

        // A tap makes the grid ring: lines near the wavefront flare white.
        for (t in env.touches) {
            if (!t.tap) continue
            val r = t.age * 1100f
            for (i in 0 until 18) {
                val z = i + 1f - scroll
                val y = horizon + depth / z
                if (y < horizon || y > h) continue
                if (abs(abs(y - t.y) - r) < 44f * env.dp) {
                    val a = ((1f - t.life()) * 235f).toInt()
                    neon(canvas, 0f, y, w, y, cyan, 1.8f * env.dp, a)
                }
            }
        }

        canvas.restore()
    }
}

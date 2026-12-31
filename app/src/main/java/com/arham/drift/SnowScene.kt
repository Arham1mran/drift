package com.arham.drift

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * An actual snow globe: glass sphere, wooden base, a little scene inside, and snow that settles
 * along the curve of the glass rather than on a flat screen bottom.
 *
 * Shake the phone and the drift lifts off the floor and swirls — that's the whole point of the
 * object, and it's the one input a screen has no other way to express. Tilt blows the snow
 * sideways as it falls.
 */
class SnowScene : Scene {

    private class Flake {
        var x = 0f; var y = 0f
        var vx = 0f; var vy = 0f
        var r = 0f
        var sway = 0f
        var swayRate = 0f
        var depth = 0f
    }

    private val flakes = ArrayList<Flake>()
    private val rng = Random(System.nanoTime())

    /** Settled drift height, one bucket per column across the globe. */
    private var pile = FloatArray(0)
    private var bucketW = 1f

    // Globe geometry
    private var gx = 0f
    private var gy = 0f
    private var gr = 0f

    private val roomPaint = Paint()
    private val globePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flakePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pilePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val treePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private val path = Path()
    private val rect = RectF()

    private var roomShader: LinearGradient? = null
    private var insideShader: RadialGradient? = null
    private var glassShader: RadialGradient? = null
    private var baseShader: LinearGradient? = null

    override fun resize(env: Env) {
        roomShader = null
        insideShader = null
        glassShader = null
        baseShader = null

        gr = minOf(env.width * 0.44f, env.height * 0.26f)
        gx = env.width * 0.5f
        gy = env.height * 0.42f

        bucketW = (gr * 2f) / 46f
        pile = FloatArray(48)

        flakes.clear()
        repeat(targetCount(env)) { flakes.add(spawn(env, true)) }
    }

    private fun targetCount(env: Env): Int =
        ((60 + env.density * 150f) * env.energy()).toInt().coerceAtLeast(25)

    private fun spawn(env: Env, anywhere: Boolean) = Flake().apply {
        depth = 0.3f + rng.nextFloat() * 0.7f
        r = (1.3f + depth * 3.2f) * env.dp
        // Spawn inside the sphere: pick a random point in the disc, biased to the top if falling.
        val a = rng.nextFloat() * 6.283f
        val rad = sqrt(rng.nextFloat()) * gr * 0.92f
        x = gx + kotlin.math.cos(a) * rad
        y = if (anywhere) gy + sin(a) * rad else gy - gr * (0.5f + rng.nextFloat() * 0.4f)
        vy = (20f + rng.nextFloat() * 34f) * depth
        sway = rng.nextFloat() * 6.283f
        swayRate = 0.5f + rng.nextFloat() * 1.3f
    }

    /** Inner surface of the glass directly below x — snow lands on a curve, not a flat line. */
    private fun floorAt(x: Float): Float {
        val dx = (x - gx).coerceIn(-gr, gr)
        return gy + sqrt((gr * gr - dx * dx).coerceAtLeast(0f))
    }

    private fun bucket(x: Float): Int =
        (((x - (gx - gr)) / bucketW).toInt()).coerceIn(0, pile.size - 1)

    override fun update(env: Env, dt: Float) {
        val want = targetCount(env)
        while (flakes.size < want) flakes.add(spawn(env, true))
        while (flakes.size > want) flakes.removeAt(flakes.size - 1)

        // A shake throws the whole drift back into the air.
        if (env.shake > 0.3f) {
            for (i in pile.indices) pile[i] *= (1f - env.shake * 0.8f)
        }

        val fall = 0.5f + env.speed * 1.6f

        for (f in flakes) {
            f.sway += f.swayRate * dt
            f.vx += env.gx * 220f * dt + sin(f.sway) * 14f * dt
            f.vy += env.gy * 220f * dt

            if (env.shake > 0.05f) {
                f.vx += (rng.nextFloat() - 0.5f) * env.shake * 1400f * dt
                f.vy += (rng.nextFloat() - 0.5f) * env.shake * 1400f * dt
            }

            for (t in env.touches) {
                val dx = f.x - t.x
                val dy = f.y - t.y
                val d = hypot(dx, dy)
                if (d < 240f * env.dp && d > 1f) {
                    val k = (1f - d / (240f * env.dp)) * (1f - t.life()) * 900f
                    f.vx += (dx / d) * k * dt
                    f.vy += (dy / d) * k * dt
                }
            }

            f.vx *= 0.97f
            f.vy = f.vy.coerceAtMost(260f * f.depth * fall)
            f.x += f.vx * dt
            f.y += f.vy * dt * fall

            // Keep it inside the glass: bounce gently off the inner surface.
            val dxg = f.x - gx
            val dyg = f.y - gy
            val dist = hypot(dxg, dyg)
            val limit = gr - f.r - 1f
            if (dist > limit && dist > 0.1f) {
                val nx = dxg / dist
                val ny = dyg / dist
                f.x = gx + nx * limit
                f.y = gy + ny * limit
                // Kill the outward component so it slides along the glass instead of sticking.
                val vn = f.vx * nx + f.vy * ny
                if (vn > 0f) {
                    f.vx -= nx * vn * 1.4f
                    f.vy -= ny * vn * 1.4f
                }
            }

            // Settle onto the drift, but only where gravity actually points down.
            val b = bucket(f.x)
            val floor = floorAt(f.x) - pile[b]
            if (f.y + f.r >= floor && env.gy > 0.3f && env.shake < 0.25f) {
                if (pile[b] < gr * 0.55f) {
                    pile[b] += f.r * 0.42f
                    // Bleed into neighbours so the drift slumps instead of spiking.
                    if (b > 0) pile[b - 1] += f.r * 0.16f
                    if (b < pile.size - 1) pile[b + 1] += f.r * 0.16f
                }
                val fresh = spawn(env, false)
                f.x = fresh.x; f.y = fresh.y
                f.vx = 0f; f.vy = fresh.vy
            }
        }

        // The drift relaxes: tall columns slump into their neighbours.
        if (pile.size > 2) {
            for (i in 1 until pile.size - 1) {
                val avg = (pile[i - 1] + pile[i + 1]) * 0.5f
                pile[i] += (avg - pile[i]) * dt * 0.9f
            }
        }
    }

    override fun render(env: Env, canvas: Canvas) {
        val w = env.width.toFloat()
        val h = env.height.toFloat()

        if (roomShader == null) {
            roomShader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(0xFF0C0A16.toInt(), 0xFF191428.toInt(), 0xFF2A1F33.toInt()),
                floatArrayOf(0f, 0.6f, 1f),
                Shader.TileMode.CLAMP,
            )
            roomPaint.shader = roomShader
        }
        canvas.drawRect(0f, 0f, w, h, roomPaint)

        // --- inside the glass -------------------------------------------------
        canvas.save()
        path.reset()
        path.addCircle(gx, gy, gr, Path.Direction.CW)
        canvas.clipPath(path)

        if (insideShader == null) {
            insideShader = RadialGradient(
                gx, gy - gr * 0.3f, gr * 1.5f,
                intArrayOf(0xFF2E4E80.toInt(), 0xFF16264A.toInt(), 0xFF0A1228.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        globePaint.shader = insideShader
        canvas.drawCircle(gx, gy, gr, globePaint)
        globePaint.shader = null

        drawScenery(env, canvas)

        val bright = 0.55f + env.glow * 0.45f
        for (f in flakes) {
            flakePaint.color = 0xFFFFFFFF.toInt()
            flakePaint.alpha = ((80 + 160 * f.depth) * bright).toInt().coerceIn(0, 255)
            canvas.drawCircle(f.x, f.y, f.r, flakePaint)
        }

        drawPile(canvas)
        canvas.restore()

        // --- the glass itself -------------------------------------------------
        if (glassShader == null) {
            // Bright at the top-left, dark at the rim: that reads as a sphere.
            glassShader = RadialGradient(
                gx - gr * 0.4f, gy - gr * 0.45f, gr * 1.6f,
                intArrayOf(0x44FFFFFF, 0x0EFFFFFF, 0x66000000),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        glassPaint.shader = glassShader
        canvas.drawCircle(gx, gy, gr, glassPaint)
        glassPaint.shader = null

        rimPaint.color = 0x66FFFFFF
        rimPaint.strokeWidth = 2.4f * env.dp
        canvas.drawCircle(gx, gy, gr - 1f * env.dp, rimPaint)

        // Specular streak, top-left.
        canvas.save()
        canvas.rotate(-38f, gx, gy)
        rect.set(gx - gr * 0.62f, gy - gr * 0.78f, gx - gr * 0.18f, gy - gr * 0.3f)
        glassPaint.color = 0x59FFFFFF
        canvas.drawOval(rect, glassPaint)
        rect.set(gx - gr * 0.52f, gy - gr * 0.2f, gx - gr * 0.38f, gy + gr * 0.24f)
        glassPaint.color = 0x30FFFFFF
        canvas.drawOval(rect, glassPaint)
        canvas.restore()

        drawBase(env, canvas)
    }

    /** A pine and a mound, so there's something for the snow to fall on. */
    private fun drawScenery(env: Env, canvas: Canvas) {
        val baseY = gy + gr * 0.62f
        // Ground mound
        pilePaint.color = 0xFFE8F2FF.toInt()
        rect.set(gx - gr, baseY - gr * 0.22f, gx + gr, baseY + gr)
        canvas.drawOval(rect, pilePaint)

        // Pine: three stacked triangles
        val treeH = gr * 0.86f
        val treeBase = baseY - gr * 0.02f
        treePaint.color = 0xFF15503A.toInt()
        for (i in 0 until 3) {
            val t = i / 3f
            val top = treeBase - treeH * (0.42f + t * 0.56f)
            val halfW = gr * (0.30f - t * 0.085f)
            val bottom = treeBase - treeH * t * 0.42f
            path.reset()
            path.moveTo(gx, top)
            path.lineTo(gx + halfW, bottom)
            path.lineTo(gx - halfW, bottom)
            path.close()
            canvas.drawPath(path, treePaint)
            // Snow caps on each tier
            treePaint.color = 0xFFDCEBFF.toInt()
            path.reset()
            path.moveTo(gx, top)
            path.lineTo(gx + halfW * 0.5f, bottom - (bottom - top) * 0.5f)
            path.lineTo(gx - halfW * 0.5f, bottom - (bottom - top) * 0.5f)
            path.close()
            canvas.drawPath(path, treePaint)
            treePaint.color = 0xFF15503A.toInt()
        }
        // Trunk
        treePaint.color = 0xFF3E2A1C.toInt()
        canvas.drawRect(gx - gr * 0.03f, treeBase - gr * 0.05f, gx + gr * 0.03f, treeBase + gr * 0.06f, treePaint)
    }

    private fun drawPile(canvas: Canvas) {
        path.reset()
        path.moveTo(gx - gr, gy + gr)
        for (i in pile.indices) {
            val x = gx - gr + i * bucketW + bucketW * 0.5f
            path.lineTo(x, floorAt(x) - pile[i])
        }
        path.lineTo(gx + gr, gy + gr)
        path.close()
        pilePaint.color = 0xFFF4F9FF.toInt()
        canvas.drawPath(path, pilePaint)
    }

    /** Wooden plinth under the sphere. */
    private fun drawBase(env: Env, canvas: Canvas) {
        val topY = gy + gr * 0.86f
        val botY = gy + gr * 1.42f
        val topHalf = gr * 0.62f
        val botHalf = gr * 0.82f

        if (baseShader == null) {
            baseShader = LinearGradient(
                0f, topY, 0f, botY,
                intArrayOf(0xFF6B4A2F.toInt(), 0xFF3E2A1A.toInt(), 0xFF241408.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        path.reset()
        path.moveTo(gx - topHalf, topY)
        path.lineTo(gx + topHalf, topY)
        path.lineTo(gx + botHalf, botY)
        path.lineTo(gx - botHalf, botY)
        path.close()
        basePaint.shader = baseShader
        canvas.drawPath(path, basePaint)
        basePaint.shader = null

        // Rounded lip where the glass meets the wood.
        rect.set(gx - topHalf, topY - gr * 0.10f, gx + topHalf, topY + gr * 0.10f)
        basePaint.color = 0xFF7A5636.toInt()
        canvas.drawOval(rect, basePaint)
        rect.set(gx - topHalf * 0.94f, topY - gr * 0.075f, gx + topHalf * 0.94f, topY + gr * 0.055f)
        basePaint.color = 0xFF8E663F.toInt()
        canvas.drawOval(rect, basePaint)

        // Highlight along the top edge of the plinth.
        rimPaint.color = 0x33FFFFFF
        rimPaint.strokeWidth = 1.6f * env.dp
        canvas.drawLine(gx - topHalf * 0.8f, topY - gr * 0.02f, gx + topHalf * 0.2f, topY - gr * 0.02f, rimPaint)
    }
}

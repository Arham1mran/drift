package com.arham.drift

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Raindrops on a window.
 *
 * The thing that makes this read as real is REFRACTION. A droplet is a lens: it shows an inverted,
 * magnified image of whatever is behind it. So the background is rendered once into an offscreen
 * bitmap, and each drop is filled with that bitmap through a shader matrix scaled by a NEGATIVE
 * factor about the drop's centre — which is exactly the inversion a lens performs. Without this,
 * drops are grey blobs; with it, they're glass.
 *
 * The physics is the other half:
 *  - Surface tension pins a drop until it's heavy enough to break loose, and only if gravity
 *    actually has a component in the plane of the glass. Lay the phone flat and everything stops.
 *  - A running drop ABSORBS the drops it passes over, merging by volume (r³), which makes it
 *    heavier, which makes it faster — the cascade you actually see on a car window.
 *  - Runners elongate into teardrops, meander, and stick-slip on their way down.
 *
 * Uses absolute gravity ([Env.gx]/[Env.gy]), so tipping the phone redirects a slide mid-run.
 */
class GlassRainScene : Scene {

    private class Drop {
        var x = 0f; var y = 0f
        var vx = 0f; var vy = 0f
        var r = 0f
        var sliding = false
        var alive = true
        var pin = 0f            // stick-slip: >0 means momentarily stuck
        var impact = -1f        // splash ring age; <0 = not splashing
        var wander = 0f

        /**
         * Every drop owns its lens. A hardware canvas defers draws into a display list and reads
         * the shader's matrix at replay, so sharing one Shader and re-setting its local matrix
         * per drop makes every drop replay with the LAST matrix — they all sample the same
         * far-away spot and come out dark. One shader each keeps the matrices independent.
         */
        var lens: BitmapShader? = null
    }

    /** Residue left behind a runner. Tiny, static, and absorbable by the next one through. */
    private class Bead {
        var x = 0f; var y = 0f
        var r = 0f
        var life = 1f
    }

    private class Light {
        var x = 0f; var y = 0f; var r = 0f; var color = 0
    }

    private val drops = ArrayList<Drop>()
    private val beads = ArrayList<Bead>()
    private val lights = ArrayList<Light>()
    private val rng = Random(System.nanoTime())

    private var bg: Bitmap? = null
    private var bgShader: BitmapShader? = null
    private val bgMatrix = Matrix()
    private val shaderMatrix = Matrix()
    private val dropMatrix = Matrix()

    private val bgPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val mistPaint = Paint()
    private val dropPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val beadPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val splashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private val dropPath = Path()
    private val arcRect = RectF()

    private val palette = intArrayOf(
        0xFFFF8A4A.toInt(), 0xFF4AC8FF.toInt(), 0xFFFFD166.toInt(),
        0xFF7A6BFF.toInt(), 0xFF4AFFB0.toInt(), 0xFFFF5E7A.toInt(),
    )

    private companion object {
        /** The background is out of focus anyway, so render it at half res: 4x less memory. */
        const val BG_SCALE = 0.5f
    }

    override fun resize(env: Env) {
        buildLights(env)
        buildBackground(env)
        drops.clear()
        beads.clear()
        repeat(targetCount(env)) { drops.add(spawn(env, true)) }
    }

    override fun release() {
        bg?.recycle()
        bg = null
        bgShader = null
    }

    private fun targetCount(env: Env): Int =
        ((60 + env.density * 110f) * env.energy()).toInt().coerceAtLeast(24)

    private fun buildLights(env: Env) {
        lights.clear()
        repeat(20) { i ->
            lights.add(Light().apply {
                x = rng.nextFloat() * env.width
                // Spread over the full height, not just a skyline. A drop is a lens: if there's
                // nothing bright behind it, it magnifies darkness and reads as a dead black blob.
                // Lights everywhere means every drop has something to catch.
                y = env.height * (0.06f + rng.nextFloat() * 0.94f)
                r = (16f + rng.nextFloat() * 40f) * env.dp
                // Mostly sodium-amber and cold white, like a real street at night; only the odd
                // one is a saturated colour. All-rainbow reads as a smear, not a city.
                color = if (i % 4 == 0) palette[rng.nextInt(palette.size)]
                else if (i % 2 == 0) 0xFFFFB066.toInt()
                else 0xFFCFE0FF.toInt()
            })
        }
    }

    /** The world behind the glass, drawn once. Blurred city lights over a night gradient. */
    private fun buildBackground(env: Env) {
        bg?.recycle()
        val w = (env.width * BG_SCALE).toInt().coerceAtLeast(1)
        val h = (env.height * BG_SCALE).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(0xFF04060D.toInt(), 0xFF0A1020.toInt(), 0xFF16233D.toInt()),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null

        // Each light gets a couple of overlapping falloffs — cheap fake bokeh.
        for (l in lights) {
            val lx = l.x * BG_SCALE
            val ly = l.y * BG_SCALE
            val lr = l.r * BG_SCALE
            // A tight bright core with a wide soft falloff — that's what an out-of-focus point
            // source looks like. A single broad gradient just washes the frame out.
            p.shader = RadialGradient(
                lx, ly, lr,
                intArrayOf(
                    (l.color and 0x00FFFFFF) or 0x99000000.toInt(),
                    (l.color and 0x00FFFFFF) or 0x22000000,
                    l.color and 0x00FFFFFF,
                ),
                floatArrayOf(0f, 0.3f, 1f),
                Shader.TileMode.CLAMP,
            )
            c.drawCircle(lx, ly, lr, p)
            p.shader = RadialGradient(
                lx, ly, lr * 0.32f,
                intArrayOf(
                    (l.color and 0x00FFFFFF) or 0xCC000000.toInt(),
                    l.color and 0x00FFFFFF,
                ),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            c.drawCircle(lx, ly, lr * 0.32f, p)
        }
        p.shader = null

        bg = bmp
        bgShader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }

    private fun spawn(env: Env, anywhere: Boolean) = Drop().apply {
        // Skew small: lots of mist-sized beads, a few fat ones that will actually run.
        val t = rng.nextFloat()
        r = (1.8f + t * t * 11f) * env.dp
        x = rng.nextFloat() * env.width
        y = rng.nextFloat() * env.height
        sliding = false
        alive = true
        impact = if (anywhere) -1f else 0f
        wander = rng.nextFloat() * 6.283f
    }

    override fun update(env: Env, dt: Float) {
        val want = targetCount(env)
        while (drops.size < want) drops.add(spawn(env, false).also { it.y = rng.nextFloat() * env.height })
        while (drops.size > want) drops.removeAt(drops.size - 1)

        val g = hypot(env.gx, env.gy)
        val speedK = 0.5f + env.speed * 1.8f
        // Critical radius: on a steeply held phone a small drop will run; near-flat, only a fat
        // one can, and at truly flat nothing moves at all.
        val crit = (3.6f + 7f * (1f - g)) * env.dp

        for (d in drops) {
            if (!d.alive) continue
            if (d.impact >= 0f) d.impact += dt

            if (!d.sliding) {
                // Condensation: clinging drops slowly fatten until they hit critical mass.
                d.r += dt * 0.42f * env.dp
                if (g > 0.16f && d.r > crit && rng.nextFloat() < dt * 1.9f) {
                    d.sliding = true
                }
                // Rap the glass and even drops under the critical size break loose.
                if (env.shake > 0.3f && g > 0.1f && d.r > 2.6f * env.dp) {
                    d.sliding = true
                    d.vx += (rng.nextFloat() - 0.5f) * env.shake * 300f
                    d.vy += (rng.nextFloat() - 0.5f) * env.shake * 300f
                }
            } else {
                if (d.pin > 0f) {
                    d.pin -= dt
                    d.vx *= 0.2f
                    d.vy *= 0.2f
                } else {
                    // Bigger drops fall faster: less drag per unit volume.
                    val pull = 1500f * speedK * (0.5f + d.r / (9f * env.dp))
                    d.vx += env.gx * pull * dt
                    d.vy += env.gy * pull * dt

                    // Meander, so runners don't fall in dead-straight lines.
                    d.wander += dt * 5f
                    val perpX = -env.gy
                    val perpY = env.gx
                    val jitter = kotlin.math.sin(d.wander) * 90f
                    d.vx += perpX * jitter * dt
                    d.vy += perpY * jitter * dt

                    // Stick-slip: glass isn't perfectly smooth.
                    if (rng.nextFloat() < dt * 0.7f) d.pin = 0.04f + rng.nextFloat() * 0.14f
                }

                d.vx *= 0.86f
                d.vy *= 0.86f
                d.x += d.vx * dt
                d.y += d.vy * dt

                val speed = hypot(d.vx, d.vy)
                if (speed > 12f && beads.size < 420 && rng.nextFloat() < dt * 40f) {
                    beads.add(Bead().apply {
                        x = d.x; y = d.y
                        r = d.r * (0.14f + rng.nextFloat() * 0.24f)
                        life = 1f
                    })
                    // Shedding residue costs the runner volume.
                    d.r = cbrt(d.r * d.r * d.r - (d.r * 0.2f) * (d.r * 0.2f) * (d.r * 0.2f))
                }
                // Ran out of mass, or gravity went away — it re-pins.
                if (d.r < 2.2f * env.dp || g < 0.12f) {
                    d.sliding = false
                    d.vx = 0f; d.vy = 0f
                }
            }

            for (t in env.touches) {
                if (t.age > 0.12f) continue
                if (hypot(d.x - t.x, d.y - t.y) < 200f * env.dp) d.alive = false
            }

            val m = 40f * env.dp
            if (!d.alive || d.x < -m || d.x > env.width + m || d.y < -m || d.y > env.height + m) {
                val fresh = spawn(env, false)
                d.x = fresh.x
                // Re-enter from whichever edge is "up", so drops arrive from the right side.
                d.y = if (env.gy > 0.2f) -m * 0.5f else rng.nextFloat() * env.height
                if (env.gy > 0.2f && rng.nextFloat() < 0.5f) {
                    d.x = rng.nextFloat() * env.width
                    d.y = rng.nextFloat() * env.height
                }
                d.r = fresh.r
                d.vx = 0f; d.vy = 0f
                d.sliding = false
                d.alive = true
                d.pin = 0f
                d.impact = 0f
            }
        }

        absorb(env)

        val it = beads.iterator()
        while (it.hasNext()) {
            val b = it.next()
            b.life -= dt * 0.28f
            for (u in env.touches) {
                if (u.age < 0.12f && hypot(b.x - u.x, b.y - u.y) < 200f * env.dp) b.life = 0f
            }
            if (b.life <= 0f) it.remove()
        }
    }

    /**
     * Runners swallow whatever they roll over, merging by volume so radius grows as the cube root.
     * Only sliding drops are tested against the rest, so this stays cheap.
     */
    private fun absorb(env: Env) {
        for (d in drops) {
            if (!d.alive || !d.sliding) continue
            for (o in drops) {
                if (o === d || !o.alive || o.sliding) continue
                if (hypot(d.x - o.x, d.y - o.y) < d.r + o.r * 0.6f) {
                    d.r = cbrt(d.r * d.r * d.r + o.r * o.r * o.r).coerceAtMost(16f * env.dp)
                    o.alive = false
                }
            }
            val bi = beads.iterator()
            while (bi.hasNext()) {
                val b = bi.next()
                if (hypot(d.x - b.x, d.y - b.y) < d.r) {
                    d.r = cbrt(d.r * d.r * d.r + b.r * b.r * b.r).coerceAtMost(16f * env.dp)
                    bi.remove()
                }
            }
        }
    }

    override fun render(env: Env, canvas: Canvas) {
        val bmp = bg ?: return
        val w = env.width.toFloat()
        val h = env.height.toFloat()
        val inv = 1f / BG_SCALE

        // The world behind the glass drifts a little with tilt, which sells the parallax.
        val ox = env.tx * 22f * env.dp + env.pageOffset * 36f * env.dp
        val oy = env.ty * 22f * env.dp

        bgMatrix.setScale(inv, inv)
        bgMatrix.postTranslate(ox, oy)
        canvas.drawBitmap(bmp, bgMatrix, bgPaint)

        // Condensation haze on the glass. Keep it light: drops sample the un-misted bitmap, so a
        // heavy veil makes every drop look like a dark hole punched in a bright sheet.
        mistPaint.color = 0x12FFFFFF
        canvas.drawRect(0f, 0f, w, h, mistPaint)

        // Residue beads: tiny, so a plain wet tint is enough — no lens maths needed.
        for (b in beads) {
            beadPaint.color = 0xFFDCEBFA.toInt()
            beadPaint.alpha = (b.life * 120f).toInt().coerceIn(0, 255)
            canvas.drawCircle(b.x, b.y, b.r, beadPaint)
        }

        for (d in drops) {
            if (!d.alive) continue
            dropPaint.shader = lensShader(d, ox, oy, env) ?: continue

            if (d.sliding) {
                val speed = hypot(d.vx, d.vy)
                val stretch = (speed / 1100f).coerceIn(0f, 0.75f)
                buildTeardrop(d.r, d.r * (1.02f + stretch * 1.5f))
                dropMatrix.setRotate(Math.toDegrees(atan2(d.vy, d.vx).toDouble()).toFloat())
                dropMatrix.postTranslate(d.x, d.y)
                dropPath.transform(dropMatrix)
                canvas.drawPath(dropPath, dropPaint)
                rimPaint.strokeWidth = (d.r * 0.16f).coerceAtLeast(0.7f)
                rimPaint.color = 0x55000000
                canvas.drawPath(dropPath, rimPaint)
            } else {
                canvas.drawCircle(d.x, d.y, d.r, dropPaint)
                rimPaint.strokeWidth = (d.r * 0.16f).coerceAtLeast(0.7f)
                rimPaint.color = 0x55000000
                canvas.drawCircle(d.x, d.y, d.r, rimPaint)
            }
            dropPaint.shader = null

            // Specular: a real bead catches the light on its uphill shoulder.
            if (d.r > 2.6f * env.dp) {
                shinePaint.color = 0xFFFFFFFF.toInt()
                shinePaint.alpha = 165
                canvas.drawCircle(
                    d.x - env.gx * d.r * 0.36f,
                    d.y - env.gy * d.r * 0.36f,
                    d.r * 0.2f,
                    shinePaint,
                )
            }

            if (d.impact in 0f..0.35f) {
                val k = 1f - d.impact / 0.35f
                splashPaint.color = 0xFFFFFFFF.toInt()
                splashPaint.alpha = (k * 90f).toInt().coerceIn(0, 255)
                splashPaint.strokeWidth = 1.4f * env.dp * k
                canvas.drawCircle(d.x, d.y, d.r + (1f - k) * 22f * env.dp, splashPaint)
            }
        }
    }

    /**
     * Point the background shader through a droplet lens.
     *
     * A drop shows the scene behind it inverted and magnified about its own centre. Sampling
     * canvas point p should read the displayed background at `q = c - (p - c)/m`. The background
     * bitmap is drawn at scale `1/BG_SCALE` offset by `o`, so folding that in gives a shader
     * matrix of `scale(-m/BG_SCALE)` translated to keep the drop's centre fixed.
     */
    private fun lensShader(
        d: Drop,
        ox: Float, oy: Float,
        env: Env,
    ): BitmapShader? {
        val bmp = bg ?: return null
        // MIRROR, not CLAMP: a drop near an edge magnifies a region that runs off the bitmap, and
        // CLAMP smears the last row/column of pixels into a streak. Mirroring folds the image back
        // on itself, which is invisible through a blurry lens.
        val shader = d.lens ?: BitmapShader(bmp, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR)
            .also { d.lens = it }
        // Smaller beads are stronger lenses — shorter focal length, wider field of view.
        val m = (2.6f - (d.r / (14f * env.dp)) * 1.1f).coerceIn(1.35f, 2.6f)
        val s = -m / BG_SCALE
        shaderMatrix.setScale(s, s)
        shaderMatrix.postTranslate(d.x * (1f + m) - m * ox, d.y * (1f + m) - m * oy)
        shader.setLocalMatrix(shaderMatrix)
        return shader
    }

    /** Round head pointing along +x, tapering to a tail at -x. Rotated into place by the caller. */
    private fun buildTeardrop(r: Float, tail: Float) {
        dropPath.reset()
        arcRect.set(-r, -r, r, r)
        dropPath.moveTo(0f, -r)
        dropPath.arcTo(arcRect, -90f, 180f)
        dropPath.quadTo(-tail * 0.45f, r * 0.82f, -tail, 0f)
        dropPath.quadTo(-tail * 0.45f, -r * 0.82f, 0f, -r)
        dropPath.close()
    }
}

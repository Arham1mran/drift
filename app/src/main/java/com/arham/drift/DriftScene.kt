package com.arham.drift

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** The original: a depth-layered particle field that leans with tilt and shifts colour with the clock. */
class DriftScene : Scene {

    private class Particle {
        var x = 0f; var y = 0f
        var vx = 0f; var vy = 0f
        var depth = 0f
        var radius = 0f
        var twinkle = 0f
    }

    private class Spark {
        var x = 0f; var y = 0f
        var vx = 0f; var vy = 0f
        var life = 0f
    }

    private val particles = ArrayList<Particle>()
    private val sparks = ArrayList<Spark>()
    private val rng = Random(System.nanoTime())

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bgPaint = Paint()
    private val linkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dst = RectF()
    private var dot: Bitmap? = null
    private var bgShader: LinearGradient? = null

    private val scheme = Palette.Scheme(0, 0, 0)
    private var top = 0
    private var bottom = 0
    private var accent = 0
    private var started = false
    private var lastShake = 0f

    override fun resize(env: Env) {
        bgShader = null
        buildDot(env)
        rebuild(env)
        linkPaint.strokeWidth = 0.9f * env.dp
        ringPaint.strokeWidth = 2.2f * env.dp
    }

    override fun release() {
        dot?.recycle()
        dot = null
    }

    private fun targetCount(env: Env): Int =
        ((40 + env.density * 200f) * env.energy()).toInt().coerceAtLeast(20)

    private fun rebuild(env: Env) {
        val want = targetCount(env)
        while (particles.size > want) particles.removeAt(particles.size - 1)
        while (particles.size < want) particles.add(spawn(env))
    }

    private fun spawn(env: Env) = Particle().apply {
        x = rng.nextFloat() * env.width
        y = rng.nextFloat() * env.height
        depth = rng.nextFloat()
        radius = (1.1f + depth * 3.4f) * env.dp
        twinkle = rng.nextFloat() * 6.283f
        vx = (rng.nextFloat() - 0.5f) * 6f
        vy = (rng.nextFloat() - 0.5f) * 6f
    }

    private fun buildDot(env: Env) {
        dot?.recycle()
        val size = (28 * env.dp).toInt().coerceAtLeast(8)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(
            r, r, r,
            intArrayOf(Color.WHITE, Color.argb(150, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.22f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawCircle(r, r, r, p)
        dot = bmp
    }

    private fun flowAngle(x: Float, y: Float, t: Float): Float {
        val a = sin(x * 0.0035f + t * 0.25f)
        val b = cos(y * 0.0031f - t * 0.19f)
        val c = sin((x + y) * 0.0017f + t * 0.11f)
        return (a + b + c) * 1.2f
    }

    override fun update(env: Env, dt: Float) {
        if (particles.size != targetCount(env)) rebuild(env)

        Palette.schemeAt(Palette.currentHour(), scheme)
        if (!started) {
            top = scheme.top; bottom = scheme.bottom; accent = scheme.accent
            started = true
            bgShader = null
        } else {
            val k = (dt * 0.6f).coerceIn(0f, 1f)
            val nt = Palette.blend(top, scheme.top, k)
            val nb = Palette.blend(bottom, scheme.bottom, k)
            if (nt != top || nb != bottom) bgShader = null
            top = nt; bottom = nb
            accent = Palette.blend(accent, scheme.accent, k)
        }

        // New touches throw off a burst of sparks so a tap is unmistakable. Flag each touch as it
        // is handled rather than counting them — the list shifts under us as touches expire.
        for (t in env.touches) {
            if (t.burst) continue
            t.burst = true
            // A tap pops; a drag just sheds a few sparks as it goes.
            repeat(if (t.tap) 14 else 5) {
                val a = rng.nextFloat() * 6.283f
                val sp = 120f + rng.nextFloat() * 320f
                sparks.add(Spark().apply {
                    x = t.x; y = t.y
                    vx = cos(a) * sp; vy = sin(a) * sp
                    life = 1f
                })
            }
        }

        // Shake scatters the field. Crossing the threshold hard also throws off sparks, so a
        // sharp jolt reads as an event rather than just noise.
        if (env.shake > 0.45f && lastShake <= 0.45f) {
            repeat(20) {
                val a = rng.nextFloat() * 6.283f
                val sp = 150f + rng.nextFloat() * 400f
                sparks.add(Spark().apply {
                    x = rng.nextFloat() * env.width
                    y = rng.nextFloat() * env.height
                    vx = cos(a) * sp; vy = sin(a) * sp
                    life = 1f
                })
            }
        }
        lastShake = env.shake

        val speed = 8f + env.speed * 42f
        val rising = if (env.reactBattery && env.charging) -14f else 0f
        // Nearer particles get thrown harder — the field comes apart in depth, not as a flat sheet.
        val jitter = env.shake * 1500f

        for (p in particles) {
            if (env.shake > 0.04f) {
                p.vx += (rng.nextFloat() - 0.5f) * jitter * (0.35f + p.depth) * dt
                p.vy += (rng.nextFloat() - 0.5f) * jitter * (0.35f + p.depth) * dt
            }
            val angle = flowAngle(p.x, p.y, env.clock)
            p.vx += cos(angle) * speed * dt
            p.vy += sin(angle) * speed * dt

            p.vx += env.tx * 26f * (0.3f + p.depth) * dt
            p.vy += env.ty * 26f * (0.3f + p.depth) * dt
            p.vy += rising * (0.3f + p.depth) * dt

            for (r in env.touches) {
                val dx = p.x - r.x
                val dy = p.y - r.y
                val d = hypot(dx, dy)
                if (d <= 1f) continue
                val push = if (r.tap) {
                    // Tap: an expanding wavefront that shoves particles as it sweeps past.
                    val front = r.age * 900f
                    val band = 60f * env.dp
                    if (abs(d - front) >= band) continue
                    (1f - abs(d - front) / band) * (1f - r.life()) * 1100f
                } else {
                    // Drag: a soft local wake. Wavefronts from every trail point would collide
                    // into each other and just look like noise.
                    val reach = 150f * env.dp
                    if (d >= reach) continue
                    (1f - d / reach) * (1f - r.life()) * 420f
                }
                p.vx += (dx / d) * push * dt
                p.vy += (dy / d) * push * dt
            }

            p.vx *= 0.96f; p.vy *= 0.96f
            p.x += p.vx * dt; p.y += p.vy * dt

            val m = 40f * env.dp
            if (p.x < -m) p.x = env.width + m
            if (p.x > env.width + m) p.x = -m
            if (p.y < -m) p.y = env.height + m
            if (p.y > env.height + m) p.y = -m
        }

        val it = sparks.iterator()
        while (it.hasNext()) {
            val s = it.next()
            s.life -= dt * 1.5f
            s.vx *= 0.93f; s.vy *= 0.93f
            s.x += s.vx * dt; s.y += s.vy * dt
            if (s.life <= 0f) it.remove()
        }
    }

    override fun render(env: Env, canvas: Canvas) {
        if (bgShader == null && env.width > 0 && env.height > 0) {
            bgShader = LinearGradient(
                0f, 0f, 0f, env.height.toFloat(), top, bottom, Shader.TileMode.CLAMP,
            )
            bgPaint.shader = bgShader
        }
        canvas.drawRect(0f, 0f, env.width.toFloat(), env.height.toFloat(), bgPaint)

        val bmp = dot ?: return
        val parallax = 34f * env.dp
        val shiftX = env.tx * parallax + env.pageOffset * 90f * env.dp
        val shiftY = env.ty * parallax * 0.6f

        if (env.links) drawLinks(env, canvas, shiftX, shiftY)

        dotPaint.colorFilter = PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN)
        for (p in particles) {
            val px = p.x + shiftX * p.depth
            val py = p.y + shiftY * p.depth
            val pulse = 0.75f + 0.25f * sin(env.clock * 1.4f + p.twinkle)
            val r = p.radius * pulse * (0.6f + env.glow * 0.9f)
            dst.set(px - r, py - r, px + r, py + r)
            val a = (30f + 200f * p.depth) * pulse * (0.4f + env.glow * 0.6f)
            dotPaint.alpha = a.toInt().coerceIn(0, 255)
            canvas.drawBitmap(bmp, null, dst, dotPaint)
        }

        // Sparks ride on top, bright and white-hot.
        dotPaint.colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
        for (s in sparks) {
            val r = 3.2f * env.dp * s.life
            dst.set(s.x - r, s.y - r, s.x + r, s.y + r)
            dotPaint.alpha = (s.life * 255f).toInt().coerceIn(0, 255)
            canvas.drawBitmap(bmp, null, dst, dotPaint)
        }
        dotPaint.colorFilter = null

        // Rings are an impact effect — only taps get them. A drag would otherwise stamp a fresh
        // pair every 40dp and the screen turns into a pile of overlapping circles.
        for (r in env.touches) {
            if (!r.tap) continue
            val t = r.life()
            ringPaint.color = accent
            ringPaint.alpha = ((1f - t) * 200f).toInt().coerceIn(0, 255)
            ringPaint.strokeWidth = (3.2f * env.dp) * (1f - t)
            canvas.drawCircle(r.x, r.y, r.age * 900f, ringPaint)
            // A second, tighter ring chasing the first reads as a real impact.
            ringPaint.alpha = ((1f - t) * 110f).toInt().coerceIn(0, 255)
            canvas.drawCircle(r.x, r.y, r.age * 620f, ringPaint)
        }
    }

    private fun drawLinks(env: Env, canvas: Canvas, shiftX: Float, shiftY: Float) {
        val maxDist = 110f * env.dp
        val front = ArrayList<Particle>(48)
        for (p in particles) {
            if (p.depth > 0.72f) {
                front.add(p)
                if (front.size >= 48) break
            }
        }
        for (i in front.indices) {
            val a = front[i]
            val ax = a.x + shiftX * a.depth
            val ay = a.y + shiftY * a.depth
            for (j in i + 1 until front.size) {
                val b = front[j]
                val bx = b.x + shiftX * b.depth
                val by = b.y + shiftY * b.depth
                val d = hypot(ax - bx, ay - by)
                if (d < maxDist) {
                    linkPaint.color = accent
                    linkPaint.alpha = ((1f - d / maxDist) * 46f * (0.3f + env.glow * 0.7f))
                        .toInt().coerceIn(0, 255)
                    canvas.drawLine(ax, ay, bx, by, linkPaint)
                }
            }
        }
    }
}

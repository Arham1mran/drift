package com.arham.drift

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Cartoon: fat outlined blobs rattling around inside the screen like marbles in a tray.
 *
 * These use ABSOLUTE gravity ([Env.gx]/[Env.gy]) rather than relative tilt — the whole point is
 * that down is really down, so they pile into the bottom corner you tip them toward and bounce
 * off the walls on the way. Lay the phone flat and gravity in the screen plane goes to zero, so
 * they drift like an air-hockey table.
 */
class BubblesScene : Scene {

    private class Blob {
        var x = 0f; var y = 0f
        var vx = 0f; var vy = 0f
        var r = 0f
        var fill = 0
        var squish = 0f
        var squishAng = 0f
        var spin = 0f
        var spinRate = 0f
        var alive = true
        var respawn = 0f
    }

    private class Bit {
        var x = 0f; var y = 0f
        var vx = 0f; var vy = 0f
        var r = 0f
        var life = 0f
        var fill = 0
    }

    private val blobs = ArrayList<Blob>()
    private val bits = ArrayList<Bit>()
    private val rng = Random(System.nanoTime())

    private val bgPaint = Paint()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val ink = 0xFF1B1033.toInt()
    private val colors = intArrayOf(
        0xFFFF5C7A.toInt(), 0xFFFFC93C.toInt(), 0xFF4ED8B0.toInt(),
        0xFF5C9DFF.toInt(), 0xFFC77DFF.toInt(), 0xFFFF8A3D.toInt(),
    )

    override fun resize(env: Env) {
        rebuild(env)
    }

    private fun targetCount(env: Env): Int =
        ((6 + env.density * 18f) * env.energy()).toInt().coerceAtLeast(4)

    private fun rebuild(env: Env) {
        val want = targetCount(env)
        while (blobs.size > want) blobs.removeAt(blobs.size - 1)
        while (blobs.size < want) blobs.add(spawn(env))
    }

    private fun spawn(env: Env) = Blob().apply {
        r = (18f + rng.nextFloat() * 30f) * env.dp
        x = r + rng.nextFloat() * (env.width - 2 * r).coerceAtLeast(1f)
        y = r + rng.nextFloat() * (env.height - 2 * r).coerceAtLeast(1f)
        vx = (rng.nextFloat() - 0.5f) * 200f
        vy = (rng.nextFloat() - 0.5f) * 200f
        fill = colors[rng.nextInt(colors.size)]
        spinRate = (rng.nextFloat() - 0.5f) * 3f
    }

    override fun update(env: Env, dt: Float) {
        if (blobs.size != targetCount(env)) rebuild(env)

        val g = 2100f * (0.45f + env.speed)
        val bounce = 0.72f

        for (b in blobs) {
            if (!b.alive) {
                b.respawn -= dt
                if (b.respawn <= 0f) {
                    val fresh = spawn(env)
                    b.x = fresh.x; b.y = fresh.y
                    b.vx = fresh.vx; b.vy = fresh.vy
                    b.r = fresh.r; b.fill = fresh.fill
                    b.alive = true
                    b.squish = 0.6f
                }
                continue
            }

            // Real gravity, in whatever direction the phone says is down.
            b.vx += env.gx * g * dt
            b.vy += env.gy * g * dt

            // A shake tosses them; otherwise they'd just settle in a corner and sit there.
            if (env.shake > 0.05f) {
                b.vx += (rng.nextFloat() - 0.5f) * env.shake * 2600f * dt
                b.vy += (rng.nextFloat() - 0.5f) * env.shake * 2600f * dt
            }

            b.vx *= 0.999f
            b.vy *= 0.999f
            b.x += b.vx * dt
            b.y += b.vy * dt
            b.spin += b.spinRate * dt

            // Walls: bounce, shed energy, squash along the axis of impact. Rolling friction on
            // contact stops them skating forever along the floor.
            if (b.x - b.r < 0f) {
                b.x = b.r; b.vx = -b.vx * bounce; b.vy *= 0.98f
                b.squish = hit(b.vx); b.squishAng = 0f
            }
            if (b.x + b.r > env.width) {
                b.x = env.width - b.r; b.vx = -b.vx * bounce; b.vy *= 0.98f
                b.squish = hit(b.vx); b.squishAng = 0f
            }
            if (b.y - b.r < 0f) {
                b.y = b.r; b.vy = -b.vy * bounce; b.vx *= 0.98f
                b.squish = hit(b.vy); b.squishAng = 1.5708f
            }
            if (b.y + b.r > env.height) {
                b.y = env.height - b.r; b.vy = -b.vy * bounce; b.vx *= 0.98f
                b.squish = hit(b.vy); b.squishAng = 1.5708f
            }

            b.squish = (b.squish - dt * 3.4f).coerceAtLeast(0f)

            for (t in env.touches) {
                if (t.age > 0.1f) continue
                val d = hypot(b.x - t.x, b.y - t.y)
                if (d < b.r + 12f * env.dp) {
                    pop(env, b)
                    break
                }
                if (d < b.r + 130f * env.dp && d > 0.5f) {
                    val f = (1f - d / (b.r + 130f * env.dp)) * 700f
                    b.vx += ((b.x - t.x) / d) * f
                    b.vy += ((b.y - t.y) / d) * f
                }
            }
        }

        collide(env)

        val it = bits.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.life -= dt * 1.6f
            p.vx += env.gx * 900f * dt
            p.vy += env.gy * 900f * dt
            p.x += p.vx * dt
            p.y += p.vy * dt
            if (p.life <= 0f) it.remove()
        }
    }

    /** Harder impacts squash more, but cap it so a fast blob doesn't turn into a pancake. */
    private fun hit(v: Float): Float = (kotlin.math.abs(v) / 900f).coerceIn(0.15f, 1f)

    /** Blob-on-blob: equal-mass elastic bounce, plus a nudge apart so they don't stick. */
    private fun collide(env: Env) {
        for (i in blobs.indices) {
            val a = blobs[i]
            if (!a.alive) continue
            for (j in i + 1 until blobs.size) {
                val b = blobs[j]
                if (!b.alive) continue
                val dx = b.x - a.x
                val dy = b.y - a.y
                val d = hypot(dx, dy)
                val min = a.r + b.r
                if (d >= min || d < 0.001f) continue

                val nx = dx / d
                val ny = dy / d
                val overlap = min - d
                a.x -= nx * overlap * 0.5f
                a.y -= ny * overlap * 0.5f
                b.x += nx * overlap * 0.5f
                b.y += ny * overlap * 0.5f

                // Relative velocity along the contact normal; ignore if they're already parting.
                val rel = (b.vx - a.vx) * nx + (b.vy - a.vy) * ny
                if (rel > 0f) continue
                val imp = -(1f + 0.68f) * rel * 0.5f
                a.vx -= imp * nx; a.vy -= imp * ny
                b.vx += imp * nx; b.vy += imp * ny

                val s = (kotlin.math.abs(rel) / 900f).coerceIn(0.1f, 0.8f)
                a.squish = maxOf(a.squish, s); a.squishAng = kotlin.math.atan2(ny, nx)
                b.squish = maxOf(b.squish, s); b.squishAng = a.squishAng
            }
        }
    }

    private fun pop(env: Env, b: Blob) {
        b.alive = false
        b.respawn = 0.5f + rng.nextFloat() * 0.9f
        repeat(12) {
            val a = rng.nextFloat() * 6.283f
            val sp = 160f + rng.nextFloat() * 380f
            bits.add(Bit().apply {
                x = b.x; y = b.y
                vx = cos(a) * sp; vy = sin(a) * sp
                r = (2.5f + rng.nextFloat() * 4f) * env.dp
                life = 1f
                fill = b.fill
            })
        }
    }

    override fun render(env: Env, canvas: Canvas) {
        bgPaint.color = 0xFF12203A.toInt()
        canvas.drawRect(0f, 0f, env.width.toFloat(), env.height.toFloat(), bgPaint)

        bgPaint.color = 0xFF17274A.toInt()
        val stripe = 46f * env.dp
        var sx = -env.height.toFloat() + (env.clock * 8f) % (stripe * 2f)
        while (sx < env.width) {
            canvas.save()
            canvas.translate(sx, 0f)
            canvas.skew(0.5f, 0f)
            canvas.drawRect(0f, 0f, stripe, env.height.toFloat(), bgPaint)
            canvas.restore()
            sx += stripe * 2f
        }

        linePaint.strokeWidth = 3.4f * env.dp
        linePaint.color = ink

        for (b in blobs) {
            if (!b.alive) continue
            canvas.save()
            canvas.translate(b.x, b.y)
            val deg = Math.toDegrees(b.squishAng.toDouble()).toFloat()
            canvas.rotate(deg)
            val s = 1f + b.squish * 0.3f
            canvas.scale(1f / s, s)      // squash along the impact normal
            canvas.rotate(-deg)

            fillPaint.color = b.fill
            canvas.drawCircle(0f, 0f, b.r, fillPaint)
            canvas.drawCircle(0f, 0f, b.r, linePaint)

            // Highlight rotates with the blob so it reads as rolling, not sliding.
            canvas.rotate(Math.toDegrees(b.spin.toDouble()).toFloat())
            shinePaint.color = 0x99FFFFFF.toInt()
            canvas.drawCircle(-b.r * 0.32f, -b.r * 0.34f, b.r * 0.19f, shinePaint)
            shinePaint.color = 0x55FFFFFF
            canvas.drawCircle(-b.r * 0.12f, -b.r * 0.5f, b.r * 0.09f, shinePaint)
            canvas.restore()
        }

        for (p in bits) {
            fillPaint.color = p.fill
            fillPaint.alpha = (p.life * 255f).toInt().coerceIn(0, 255)
            canvas.drawCircle(p.x, p.y, p.r * p.life, fillPaint)
        }
        fillPaint.alpha = 255

        for (t in env.touches) {
            if (!t.tap) continue
            val l = t.life()
            if (l > 0.5f) continue
            linePaint.color = 0xFFFFFFFF.toInt()
            linePaint.alpha = ((1f - l / 0.5f) * 190f).toInt().coerceIn(0, 255)
            linePaint.strokeWidth = 4f * env.dp * (1f - l / 0.5f)
            canvas.drawCircle(t.x, t.y, t.age * 700f, linePaint)
        }
        linePaint.alpha = 255
    }
}

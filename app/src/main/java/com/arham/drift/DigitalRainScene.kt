package com.arham.drift

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.random.Random

/**
 * Falling glyph columns.
 *
 * Two details matter here. The alphabet is filtered through [Paint.hasGlyph] at load, so a font
 * missing katakana degrades to digits instead of rendering a column of tofu boxes. And a tap
 * *disturbs* columns rather than teleporting them — they surge, brighten and tear sideways, then
 * recover, which reads as a glitch instead of a bug.
 */
class DigitalRainScene : Scene {

    private class Column {
        var x = 0f
        var head = 0f
        var speed = 0f
        var len = 0
        var glyphs = CharArray(0)
        var flash = 0f      // white-out right after a hit
        var boost = 0f      // temporary speed multiplier, decays back to 1
        var tear = 0f       // sideways displacement, decays
        var churn = 0f
    }

    private val columns = ArrayList<Column>()
    private val rng = Random(System.nanoTime())

    private val bgPaint = Paint()
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }
    private val barPaint = Paint()

    private var cell = 0f
    private var rows = 0
    private var alphabet = "0123456789"

    private val headColor = 0xFFE6FFEE.toInt()
    private val bodyColor = 0xFF39FF6A.toInt()
    private val deepColor = 0xFF0B4020.toInt()

    private companion object {
        // Katakana first (the look), digits as the guaranteed fallback.
        const val PREFERRED =
            "アイウエオカキクケコサシスセソタチツテトナニヌネノハヒフヘホマミムメモヤユヨラリルレロワヲン" +
                "0123456789"
    }

    override fun resize(env: Env) {
        cell = (13f + (1f - env.density) * 5f) * env.dp
        textPaint.textSize = cell * 1.05f

        // Keep only glyphs this device can actually draw.
        val usable = PREFERRED.filter { textPaint.hasGlyph(it.toString()) }
        alphabet = if (usable.length >= 10) usable else "0123456789"

        rows = (env.height / cell).toInt() + 2
        columns.clear()
        val n = (env.width / cell).toInt() + 1
        repeat(n) { i ->
            columns.add(Column().apply {
                x = i * cell + cell * 0.5f
                len = 8 + rng.nextInt(rows.coerceAtLeast(10))
                head = -rng.nextFloat() * env.height
                speed = (5f + rng.nextFloat() * 9f) * cell * 0.35f
                glyphs = CharArray(len) { alphabet[rng.nextInt(alphabet.length)] }
            })
        }
    }

    override fun update(env: Env, dt: Float) {
        val rate = (0.5f + env.speed * 1.6f) * env.energy()

        for (c in columns) {
            c.flash = (c.flash - dt * 2.2f).coerceAtLeast(0f)
            c.boost *= (1f - dt * 1.6f).coerceIn(0f, 1f)
            c.tear *= (1f - dt * 3f).coerceIn(0f, 1f)

            // A shake corrupts the whole feed: every column tears and surges at once.
            if (env.shake > 0.15f) {
                c.tear = (rng.nextFloat() - 0.5f) * env.shake * 70f * env.dp
                c.boost = maxOf(c.boost, env.shake * 2f)
                if (rng.nextFloat() < env.shake * dt * 8f) c.flash = env.shake
            }

            c.head += c.speed * rate * (1f + c.boost) * dt

            c.churn += dt
            if (c.churn > 0.06f) {
                c.churn = 0f
                if (c.glyphs.isNotEmpty()) {
                    c.glyphs[rng.nextInt(c.glyphs.size)] = alphabet[rng.nextInt(alphabet.length)]
                }
            }

            for (t in env.touches) {
                if (t.age > 0.1f) continue
                val d = abs(c.x - t.x)
                val reach = 200f * env.dp
                if (d < reach) {
                    // Disturb, don't teleport: the column speeds up, flares and shears.
                    val f = 1f - d / reach
                    c.flash = maxOf(c.flash, f)
                    c.boost = maxOf(c.boost, f * 2.4f)
                    c.tear = (rng.nextFloat() - 0.5f) * f * 46f * env.dp
                }
            }

            if (c.head - c.len * cell > env.height) {
                c.head = -rng.nextFloat() * env.height * 0.4f
                c.len = 8 + rng.nextInt(rows.coerceAtLeast(10))
                c.speed = (5f + rng.nextFloat() * 9f) * cell * 0.35f
                c.glyphs = CharArray(c.len) { alphabet[rng.nextInt(alphabet.length)] }
            }
        }
    }

    override fun render(env: Env, canvas: Canvas) {
        bgPaint.color = 0xFF01070A.toInt()
        canvas.drawRect(0f, 0f, env.width.toFloat(), env.height.toFloat(), bgPaint)

        val bright = 0.5f + env.glow * 0.5f
        // Gentle lean, from RELATIVE tilt, so it's upright at rest instead of permanently sheared.
        val slant = env.tx * 2.2f * env.dp
        val drift = env.tx * 26f * env.dp + env.pageOffset * 50f * env.dp

        for (c in columns) {
            for (i in 0 until c.len) {
                val y = c.head - i * cell
                if (y < -cell || y > env.height + cell) continue
                val x = c.x + drift + c.tear + slant * i

                val fade = 1f - i / c.len.toFloat()
                val base = when {
                    i == 0 -> headColor
                    i < 3 -> bodyColor
                    else -> Palette.blend(deepColor, bodyColor, fade)
                }
                textPaint.color = if (c.flash > 0.05f) {
                    Palette.blend(base, Color.WHITE, c.flash)
                } else {
                    base
                }
                val a = if (i == 0) 255f else fade * 235f * bright + c.flash * 60f
                textPaint.alpha = a.toInt().coerceIn(0, 255)
                canvas.drawText(c.glyphs[i].toString(), x, y, textPaint)
            }
        }

        // Scanline tear across the point of contact. Taps only — stacked tears look like noise.
        for (t in env.touches) {
            if (!t.tap) continue
            val l = t.life()
            if (l > 0.45f) continue
            val k = 1f - l / 0.45f
            barPaint.color = bodyColor
            barPaint.alpha = (k * 70f).toInt().coerceIn(0, 255)
            for (n in -1..1) {
                val by = t.y + n * 16f * env.dp
                canvas.drawRect(0f, by, env.width.toFloat(), by + 2.5f * env.dp, barPaint)
            }
            barPaint.color = Color.WHITE
            barPaint.alpha = (k * 70f).toInt().coerceIn(0, 255)
            canvas.drawRect(0f, t.y - 1.5f * env.dp, env.width.toFloat(), t.y + 1.5f * env.dp, barPaint)
        }
    }
}

package com.arham.drift

import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/**
 * Runs a [Scene] live inside the settings screen, so a style can be seen (and poked, and tilted)
 * before it's committed to the whole home screen.
 *
 * Same Scene classes and same [TiltTracker] as the wallpaper engine — this is the real thing at a
 * smaller size, not a mock-up.
 */
class ScenePreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val env = Env()
    private var scene: Scene = DriftScene()
    private var style = Style.DRIFT
    private val tilt = TiltTracker(context)

    private var lastNanos = 0L
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    private val clipPath = Path()
    private val clipRect = RectF()
    private var corner = 0f

    init {
        env.dp = resources.displayMetrics.density
        corner = 18f * env.dp
        isClickable = true
    }

    fun setStyle(next: Style) {
        if (next == style && width > 0) return
        scene.release()
        style = next
        scene = Style.build(next)
        if (width > 0 && height > 0) scene.resize(env)
        invalidate()
    }

    /** Pull the sliders/toggles across so the preview matches what the wallpaper would do. */
    fun applyPrefs() {
        val prefs = Prefs.get(context)
        env.density = prefs.getInt(Prefs.DENSITY, Prefs.DEFAULT_DENSITY) / 100f
        env.speed = prefs.getInt(Prefs.SPEED, Prefs.DEFAULT_SPEED) / 100f
        env.glow = prefs.getInt(Prefs.GLOW, Prefs.DEFAULT_GLOW) / 100f
        env.reactTilt = prefs.getBoolean(Prefs.TILT, true)
        env.reactBattery = prefs.getBoolean(Prefs.BATTERY, true)
        env.links = prefs.getBoolean(Prefs.LINKS, true)
        env.saver = prefs.getBoolean(Prefs.SAVER, false)
        if (width > 0) scene.resize(env)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        tilt.attach()
        lastNanos = System.nanoTime()
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        tilt.detach()
        scene.release()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        env.width = w
        env.height = h
        tilt.readRotation()
        tilt.resetBaseline()
        clipRect.set(0f, 0f, w.toFloat(), h.toFloat())
        clipPath.reset()
        clipPath.addRoundRect(clipRect, corner, corner, Path.Direction.CW)
        scene.resize(env)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)   // don't let the ScrollView steal it
                addTouch(event.x, event.y, tap = true)
            }
            MotionEvent.ACTION_MOVE ->
                if (hypot(event.x - lastTouchX, event.y - lastTouchY) > 30f * env.dp) {
                    addTouch(event.x, event.y, tap = false)
                }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    private fun addTouch(x: Float, y: Float, tap: Boolean) {
        if (env.touches.size >= 8) env.touches.removeAt(0)
        env.touches.add(Touch(x, y, tap))
        lastTouchX = x
        lastTouchY = y
    }

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        var dt = (now - lastNanos) / 1_000_000_000f
        lastNanos = now
        if (dt <= 0f || dt > 0.05f) dt = 0.016f
        env.clock += dt

        tilt.update(env, dt)

        val it = env.touches.iterator()
        while (it.hasNext()) {
            val t = it.next()
            t.age += dt
            if (t.age > Touch.LIFETIME) it.remove()
        }

        scene.update(env, dt)

        canvas.save()
        canvas.clipPath(clipPath)
        scene.render(env, canvas)
        canvas.restore()

        postInvalidateOnAnimation()
    }
}

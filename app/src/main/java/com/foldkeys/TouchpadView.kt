package com.foldkeys

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Touchpad in stil laptop:
 *  - 1 deget: muta cursorul (cu acceleratie)
 *  - tap: click        - atingere lunga (fara miscare): click lung
 *  - tap + tine apasat si muta: drag
 *  - 2 degete: scroll  - tap cu 2 degete: Inapoi (Back)
 */
class TouchpadView(context: Context, private val prefs: SharedPreferences) : View(context) {

    private enum class Mode { NONE, MOVE, SCROLL, DRAG }

    private val d = resources.displayMetrics.density
    private val tapSlop = 10 * d
    private val deadZone = 3 * d
    private val scrollStep = 22 * d
    private val scrollGain = 3.2f

    private var sensitivity = 2f
    private var mode = Mode.NONE

    private var downTime = 0L
    private var lastTapUp = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var lastT = 0L
    private var totalMove = 0f

    // doua degete
    private var twoStart = 0L
    private var twoMove = 0f
    private var cx = 0f
    private var cy = 0f
    private var accX = 0f
    private var accY = 0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1A2130.toInt()
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF3A465E.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * d
    }
    private val rect = RectF()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = getDefaultSize(suggestedMinimumWidth, widthMeasureSpec)
        val h = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.EXACTLY) {
            View.MeasureSpec.getSize(heightMeasureSpec)
        } else {
            (120 * d).toInt()
        }
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        rect.set(d, d, width - d, height - d)
        canvas.drawRoundRect(rect, 14 * d, 14 * d, fillPaint)
        canvas.drawRoundRect(rect, 14 * d, 14 * d, borderPaint)
    }

    private fun haptic() {
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun updateCentroid(e: MotionEvent) {
        cx = (e.getX(0) + e.getX(1)) / 2f
        cy = (e.getY(0) + e.getY(1)) / 2f
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val svc = CursorService.instance

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                sensitivity = prefs.getFloat("sens", 2f)
                downTime = e.eventTime
                lastX = e.x
                lastY = e.y
                lastT = e.eventTime
                totalMove = 0f
                val doubleTap = lastTapUp != 0L && e.eventTime - lastTapUp < 280
                lastTapUp = 0L
                if (doubleTap) {
                    mode = Mode.DRAG
                    svc?.dragStart()
                } else {
                    mode = Mode.MOVE
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.pointerCount == 2 && mode != Mode.DRAG) {
                    mode = Mode.SCROLL
                    twoStart = e.eventTime
                    twoMove = 0f
                    accX = 0f
                    accY = 0f
                    updateCentroid(e)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                when (mode) {
                    Mode.MOVE, Mode.DRAG -> {
                        val dx = e.x - lastX
                        val dy = e.y - lastY
                        val dt = max(1L, e.eventTime - lastT)
                        lastX = e.x
                        lastY = e.y
                        lastT = e.eventTime

                        val dist = hypot(dx, dy)
                        totalMove += dist
                        if (mode == Mode.MOVE && totalMove < deadZone) return true

                        val speed = dist / dt
                        val gain = sensitivity * (1f + min(speed, 3f) * 0.8f)
                        svc?.moveBy(dx * gain, dy * gain)
                        if (mode == Mode.DRAG) svc?.dragMove()
                    }

                    Mode.SCROLL -> {
                        if (e.pointerCount >= 2) {
                            val ncx = (e.getX(0) + e.getX(1)) / 2f
                            val ncy = (e.getY(0) + e.getY(1)) / 2f
                            val dx = ncx - cx
                            val dy = ncy - cy
                            cx = ncx
                            cy = ncy
                            twoMove += hypot(dx, dy)
                            if (twoMove > tapSlop) {
                                accX += dx
                                accY += dy
                                if (hypot(accX, accY) >= scrollStep) {
                                    if (svc?.swipe(accX * scrollGain, accY * scrollGain) == true) {
                                        accX = 0f
                                        accY = 0f
                                    }
                                }
                            }
                        }
                    }

                    else -> {}
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (mode == Mode.SCROLL && e.pointerCount == 2) {
                    if (e.eventTime - twoStart < 300 && twoMove < tapSlop) {
                        svc?.back()
                        haptic()
                    }
                    mode = Mode.NONE
                }
            }

            MotionEvent.ACTION_UP -> {
                when (mode) {
                    Mode.DRAG -> svc?.dragEnd()
                    Mode.MOVE -> {
                        val dur = e.eventTime - downTime
                        if (totalMove < tapSlop) {
                            if (dur < 280) {
                                svc?.click()
                                lastTapUp = e.eventTime
                                haptic()
                            } else if (dur >= 500) {
                                svc?.longClick()
                                haptic()
                            }
                        }
                    }

                    else -> {}
                }
                mode = Mode.NONE
            }

            MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.DRAG) svc?.dragEnd()
                mode = Mode.NONE
            }
        }
        return true
    }
}

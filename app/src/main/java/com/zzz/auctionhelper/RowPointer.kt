package com.zzz.auctionhelper

import android.content.Context
import android.graphics.*
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

internal data class PointerBox(val x: Int, val y: Int, val width: Int, val height: Int)

/** Inverse of normalize_frame. The pointer stops outside the PC button rectangle. */
internal fun positionPointer(w: Int, h: Int, frameRatio: Double, right: Double, centerY: Double): PointerBox? {
    if (h <= 0 || w <= h || !frameRatio.isFinite() || abs(w.toDouble() / h - frameRatio) > 0.04 ||
        right !in .85..0.95 || centerY !in .2..0.9) return null
    val gameWidth = min(w, (h * 16.0 / 9).roundToInt())
    val gameHeight = min(h, (w * 9.0 / 16).roundToInt())
    val x = (w - gameWidth) / 2 + (right * gameWidth).roundToInt() + (gameWidth * .008).roundToInt()
    val width = min((gameWidth * .069).roundToInt(), w - x - 2)
    if (width < 24) return null
    val height = (width * .53).roundToInt()
    val y = (h - gameHeight) / 2 + (centerY * gameHeight).roundToInt() - height / 2
    return PointerBox(x, y, width, height)
}

/** Tiny non-interactive window. Never place an input window over the game button. */
internal class RowPointer(context: Context, private val wm: WindowManager) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val shape = Path()
    private var slot = 0
    private var current: PointerBox? = null
    private val params = WindowManager.LayoutParams(
        1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        alpha = .79f
        if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30)
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    fun clear() {
        if (current != null) wm.removeViewImmediate(this)
        current = null
    }

    @Suppress("DEPRECATION")
    fun display(target: JSONObject?, ratio: Double) {
        val next = target?.optInt("slot") ?: 0
        val rect = target?.optJSONArray("rect")
        if (next !in 1..3 || rect == null || rect.length() != 4) return clear()
        val screen = android.util.DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(screen)
        val box = positionPointer(screen.widthPixels, screen.heightPixels, ratio, rect.optDouble(2),
            (rect.optDouble(1) + rect.optDouble(3)) / 2) ?: return clear()
        if (box == current && slot == next) return
        slot = next
        params.x = box.x
        params.y = box.y
        params.width = box.width
        params.height = box.height
        try {
            if (current == null) wm.addView(this, params) else wm.updateViewLayout(this, params)
            current = box
            invalidate()
        } catch (_: WindowManager.BadTokenException) {
            clear()
        } catch (_: SecurityException) {
            clear()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val edge = h * .05f
        shape.reset()
        shape.moveTo(edge, h / 2)
        shape.lineTo(w * .23f, edge)
        shape.lineTo(w - h * .3f, edge)
        shape.quadTo(w - edge, edge, w - edge, h * .3f)
        shape.lineTo(w - edge, h * .7f)
        shape.quadTo(w - edge, h - edge, w - h * .3f, h - edge)
        shape.lineTo(w * .23f, h - edge)
        shape.close()
        paint.color = Color.rgb(214, 255, 69)
        paint.style = Paint.Style.FILL
        canvas.drawPath(shape, paint)
        paint.color = Color.rgb(12, 15, 20)
        paint.style = Paint.Style.STROKE
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = edge * 1.65f
        canvas.drawPath(shape, paint)
        paint.style = Paint.Style.FILL
        paint.textSize = h * .64f
        canvas.drawText("选$slot", w * .57f, (h - paint.ascent() - paint.descent()) / 2, paint)
    }
}

package com.abhiproooo.cosmos

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * FlipaClip-style chrome: a slim top bar and a collapsible bottom tool drawer.
 *
 * Retained and event-driven — it repaints only when its own state changes.
 * Touches outside the bars are declined so they fall through to the canvas.
 */
class EditorChrome @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var activeTool: Tool = Tool.PAN
        set(value) {
            if (field == value) return
            field = value
            invalidate()
            onToolChanged?.invoke(value)
        }

    var onToolChanged: ((Tool) -> Unit)? = null
    var onFitRequested: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    private val accent = Color.parseColor("#2FA8FF")
    private val barColor = Color.parseColor("#F21A1D24")
    private val panelColor = Color.parseColor("#F2222630")
    private val dividerColor = Color.parseColor("#33FFFFFF")
    private val iconIdle = Color.parseColor("#B9C2CE")
    private val iconActive = Color.parseColor("#FFFFFF")
    private val textPrimary = Color.parseColor("#F2F5F8")
    private val textSecondary = Color.parseColor("#8D97A6")
    private val activePill = Color.parseColor("#332FA8FF")

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.6f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textPrimary
        textSize = dp(15f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondary
        textSize = dp(10.5f)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private val topBarHeight = dp(54f)
    private val drawerCollapsed = dp(56f)
    private val drawerExpanded = dp(104f)

    private var drawerOpen = true
    private var drawerT = 1f

    private val topRect = RectF()
    private val drawerRect = RectF()
    private val handleRect = RectF()
    private val fitRect = RectF()
    private val toolRects = LinkedHashMap<Tool, RectF>()

    private val path = Path()

    private var consuming = Consume.NONE
    private var pendingTool: Tool? = null

    private enum class Consume { NONE, HANDLE, TOOL, FIT }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutChrome()
    }

    private fun layoutChrome() {
        topRect.set(0f, 0f, width.toFloat(), topBarHeight)
        fitRect.set(width - dp(48f), dp(10f), width - dp(12f), dp(46f))

        val drawerHeight = drawerCollapsed + (drawerExpanded - drawerCollapsed) * drawerT
        drawerRect.set(0f, height - drawerHeight, width.toFloat(), height.toFloat())
        handleRect.set(
            width / 2f - dp(36f),
            drawerRect.top - dp(8f),
            width / 2f + dp(36f),
            drawerRect.top + dp(22f),
        )

        toolRects.clear()
        if (drawerT > 0.6f) {
            val cell = width.toFloat() / Tool.entries.size
            val size = dp(46f)
            val cy = drawerRect.top + drawerExpanded * 0.44f
            Tool.entries.forEachIndexed { index, tool ->
                val cx = cell * index + cell / 2f
                toolRects[tool] = RectF(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        layoutChrome()
        drawTopBar(canvas)
        drawDrawer(canvas)
    }

    private fun drawTopBar(canvas: Canvas) {
        fill.color = barColor
        canvas.drawRect(topRect, fill)

        fill.color = dividerColor
        canvas.drawRect(0f, topBarHeight - dp(0.5f), width.toFloat(), topBarHeight, fill)

        canvas.drawText("Cosmos", dp(16f), dp(24f), titlePaint)
        canvas.drawText("Untitled · 1080 × 1920", dp(16f), dp(41f), smallPaint)

        // Fit-to-screen: four corner brackets.
        stroke.color = iconIdle
        val l = fitRect.left + dp(6f)
        val t = fitRect.top + dp(6f)
        val r = fitRect.right - dp(6f)
        val b = fitRect.bottom - dp(6f)
        val arm = dp(7f)
        path.reset()
        path.moveTo(l, t + arm); path.lineTo(l, t); path.lineTo(l + arm, t)
        path.moveTo(r - arm, t); path.lineTo(r, t); path.lineTo(r, t + arm)
        path.moveTo(r, b - arm); path.lineTo(r, b); path.lineTo(r - arm, b)
        path.moveTo(l + arm, b); path.lineTo(l, b); path.lineTo(l, b - arm)
        canvas.drawPath(path, stroke)
    }

    private fun drawDrawer(canvas: Canvas) {
        path.reset()
        val radius = dp(18f)
        path.addRoundRect(
            drawerRect,
            floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f),
            Path.Direction.CW,
        )
        fill.color = panelColor
        canvas.drawPath(path, fill)

        fill.color = dividerColor
        canvas.drawRect(drawerRect.left, drawerRect.top, drawerRect.right,
            drawerRect.top + dp(0.5f), fill)

        // Drag handle.
        fill.color = Color.parseColor("#4A5464")
        canvas.drawRoundRect(
            width / 2f - dp(18f), drawerRect.top + dp(8f),
            width / 2f + dp(18f), drawerRect.top + dp(12f),
            dp(2f), dp(2f), fill,
        )

        if (drawerT > 0.02f) {
            drawTools(canvas)
        }
    }

    private fun drawTools(canvas: Canvas) {
        val alpha = (drawerT * 255f).toInt().coerceIn(0, 255)

        toolRects.forEach { (tool, rect) ->
            val selected = tool == activeTool
            if (selected) {
                fill.color = activePill
                canvas.drawRoundRect(rect, dp(13f), dp(13f), fill)
            }
            val base = if (selected) iconActive else iconIdle
            drawIcon(canvas, tool, rect.centerX(), rect.centerY(), dp(9f), withAlpha(base, alpha))
        }

        val caption = if (activeTool.isNavigation) {
            "Two fingers: drag · pinch · rotate   ·   double tap: fit"
        } else {
            "${activeTool.label} selected · ink arrives in Phase 2"
        }
        smallPaint.color = withAlpha(textSecondary, alpha)
        canvas.drawText(caption, dp(16f), height - dp(13f), smallPaint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    private fun drawIcon(canvas: Canvas, tool: Tool, cx: Float, cy: Float, s: Float, color: Int) {
        fill.color = color
        stroke.color = color

        when (tool) {
            Tool.PAN -> {
                val arm = s * 0.72f
                canvas.drawLine(cx, cy - arm, cx, cy + arm, stroke)
                canvas.drawLine(cx - arm, cy, cx + arm, cy, stroke)
                val head = s * 0.34f
                path.reset()
                path.moveTo(cx, cy - s)
                path.lineTo(cx - head, cy - s + head)
                path.lineTo(cx + head, cy - s + head)
                path.close()
                path.moveTo(cx, cy + s)
                path.lineTo(cx - head, cy + s - head)
                path.lineTo(cx + head, cy + s - head)
                path.close()
                path.moveTo(cx - s, cy)
                path.lineTo(cx - s + head, cy - head)
                path.lineTo(cx - s + head, cy + head)
                path.close()
                path.moveTo(cx + s, cy)
                path.lineTo(cx + s - head, cy - head)
                path.lineTo(cx + s - head, cy + head)
                path.close()
                canvas.drawPath(path, fill)
            }

            Tool.PENCIL -> {
                val half = s * 0.30f
                val tip = s * 0.55f
                canvas.save()
                canvas.rotate(-38f, cx, cy)
                canvas.drawRoundRect(
                    cx - half, cy - s, cx + half, cy + s - tip,
                    dp(1.5f), dp(1.5f), fill,
                )
                path.reset()
                path.moveTo(cx - half, cy + s - tip)
                path.lineTo(cx + half, cy + s - tip)
                path.lineTo(cx, cy + s)
                path.close()
                canvas.drawPath(path, fill)
                canvas.restore()
            }

            Tool.BRUSH -> {
                val half = s * 0.34f
                canvas.save()
                canvas.rotate(-38f, cx, cy)
                canvas.drawRoundRect(
                    cx - half, cy - s, cx + half, cy + s * 0.25f,
                    dp(3f), dp(3f), fill,
                )
                path.reset()
                path.moveTo(cx - half, cy + s * 0.25f)
                path.lineTo(cx + half, cy + s * 0.25f)
                path.lineTo(cx, cy + s)
                path.close()
                canvas.drawPath(path, fill)
                canvas.restore()
            }

            Tool.ERASER -> {
                canvas.save()
                canvas.rotate(-38f, cx, cy)
                canvas.drawRoundRect(
                    cx - s * 0.78f, cy - s * 0.5f,
                    cx + s * 0.78f, cy + s * 0.5f,
                    dp(3f), dp(3f), fill,
                )
                stroke.color = panelColor
                stroke.strokeWidth = dp(1.6f)
                canvas.drawLine(cx - s * 0.2f, cy - s * 0.5f, cx - s * 0.2f, cy + s * 0.5f, stroke)
                canvas.restore()
                stroke.color = color
                stroke.strokeWidth = dp(1.6f)
            }

            Tool.FILL -> {
                path.reset()
                path.moveTo(cx, cy - s)
                path.cubicTo(
                    cx + s * 0.95f, cy - s * 0.05f,
                    cx + s * 0.62f, cy + s * 0.72f,
                    cx, cy + s * 0.72f,
                )
                path.cubicTo(
                    cx - s * 0.62f, cy + s * 0.72f,
                    cx - s * 0.95f, cy - s * 0.05f,
                    cx, cy - s,
                )
                path.close()
                canvas.drawPath(path, fill)
            }

            Tool.SHAPE -> {
                val half = s * 0.8f
                canvas.drawRect(cx - half, cy - half, cx + half, cy + half, stroke)
            }

            Tool.TEXT -> {
                titlePaint.color = color
                titlePaint.textSize = dp(17f)
                val label = "T"
                val w = titlePaint.measureText(label)
                val baseline = cy - (titlePaint.ascent() + titlePaint.descent()) / 2f
                canvas.drawText(label, cx - w / 2f, baseline, titlePaint)
                titlePaint.color = textPrimary
                titlePaint.textSize = dp(15f)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = event.x
                val y = event.y
                consuming = when {
                    handleRect.contains(x, y) -> Consume.HANDLE
                    toolRects.entries.firstOrNull { it.value.contains(x, y) } != null -> {
                        pendingTool = toolRects.entries.first { it.value.contains(x, y) }.key
                        Consume.TOOL
                    }
                    fitRect.contains(x, y) -> Consume.FIT
                    else -> Consume.NONE
                }
                return consuming != Consume.NONE
            }

            MotionEvent.ACTION_UP -> {
                when (consuming) {
                    Consume.HANDLE -> toggleDrawer()
                    Consume.TOOL -> pendingTool?.let { activeTool = it }
                    Consume.FIT -> onFitRequested?.invoke()
                    Consume.NONE -> Unit
                }
                consuming = Consume.NONE
                pendingTool = null
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                consuming = Consume.NONE
                pendingTool = null
                return true
            }

            MotionEvent.ACTION_MOVE -> return consuming != Consume.NONE
        }
        return false
    }

    private fun toggleDrawer() {
        drawerOpen = !drawerOpen
        val from = drawerT
        val to = if (drawerOpen) 1f else 0f
        ValueAnimator.ofFloat(from, to).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                drawerT = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }
}

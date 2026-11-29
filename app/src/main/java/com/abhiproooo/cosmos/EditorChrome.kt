package com.abhiproooo.cosmos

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

/**
 * The editor chrome: top bar, brush sliders, tool row and the ibis-style
 * floating palette.
 *
 * Retained and event-driven — it repaints only when its own state changes.
 * Touches outside its bars are declined so they fall through to the canvas.
 */
class EditorChrome @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    // ------------------------------------------------------------- public state

    var activeTool: Tool = Tool.PENCIL
        private set

    var brushWidth: Float = Tool.PENCIL.defaultWidth
        private set

    var brushOpacity: Float = 1f
        private set

    var brushColor: Int = Color.parseColor("#101014")
        private set

    var selectionCount: Int = 0
        private set

    var strokeCount: Int = 0
        private set

    var glStatus: Int = 0
        private set

    var onToolChanged: ((Tool) -> Unit)? = null
    var onBrushChanged: ((Float, Float, Int) -> Unit)? = null
    var onUndo: (() -> Unit)? = null
    var onRedo: (() -> Unit)? = null
    var onFit: (() -> Unit)? = null
    var onClear: (() -> Unit)? = null
    var onDeleteSelection: (() -> Unit)? = null
    var onDeselect: (() -> Unit)? = null
    var onInsetsChanged: ((Int, Int) -> Unit)? = null

    fun selectTool(tool: Tool) {
        if (activeTool == tool) return
        activeTool = tool
        if (tool.hasSize) {
            brushWidth = tool.defaultWidth
        }
        popupOpen = false
        invalidate()
        notifyInsets()
        onToolChanged?.invoke(tool)
        pushBrush()
    }

    fun setColor(color: Int) {
        brushColor = color
        invalidate()
        pushBrush()
    }

    fun setSelectionCount(count: Int) {
        if (selectionCount == count) return
        selectionCount = count
        invalidate()
        notifyInsets()
    }

    fun setStrokeCount(count: Int) {
        if (strokeCount == count) return
        strokeCount = count
        invalidate()
    }

    /** Renderer diagnostics: 0 = ok, 1 = EGL, 2 = paper shader, 3 = ink shader. */
    fun setGlStatus(code: Int) {
        if (glStatus == code) return
        glStatus = code
        invalidate()
    }

    fun refresh() = invalidate()

    // ------------------------------------------------------------------ paints

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = Theme.dp(1.7f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.text
        textSize = Theme.dp(15f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.textDim
        textSize = Theme.dp(10f)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.icon
        textSize = Theme.dp(9.5f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val path = Path()
    private val arc = RectF()

    // ------------------------------------------------------------------ layout

    private val topH = Theme.dp(56f)
    private val rowH = Theme.dp(72f)
    private val panelH = Theme.dp(62f)
    private val pad = Theme.dp(14f)

    private val topRect = RectF()
    private val toolRect = RectF()
    private val panelRect = RectF()

    private val undoRect = RectF()
    private val redoRect = RectF()
    private val fitRect = RectF()
    private val moreRect = RectF()

    private val sizeTrack = RectF()
    private val opacityTrack = RectF()

    private val toolSlots = LinkedHashMap<Tool, RectF>()
    private val popupEntryRects = mutableListOf<RectF>()
    private val swatchRects = mutableListOf<RectF>()

    private val popupRect = RectF()
    private var popupOpen = false

    private val rowTools = listOf(
        Tool.PAN, Tool.PENCIL, Tool.BRUSH, Tool.MARKER,
        Tool.ERASER, Tool.LASSO, Tool.FILL,
    )

    private enum class Action { UNDO, REDO, FIT, CLEAR, DELETE, DESELECT }

    private data class Entry(val icon: Icon, val label: String, val tool: Tool?, val action: Action?)

    private val popupEntries = listOf(
        Entry(Icon.TEXT, "Text", Tool.TEXT, null),
        Entry(Icon.SHAPE, "Shape", Tool.SHAPE, null),
        Entry(Icon.EYEDROPPER, "Eyedropper", Tool.EYEDROPPER, null),
        Entry(Icon.LASSO, "Lasso", Tool.LASSO, null),
        Entry(Icon.UNDO, "Undo", null, Action.UNDO),
        Entry(Icon.REDO, "Redo", null, Action.REDO),
        Entry(Icon.FIT, "Fit", null, Action.FIT),
        Entry(Icon.TRASH, "Clear", null, Action.CLEAR),
    )

    private val panelVisible: Boolean
        get() = activeTool.hasSize || selectionCount > 0

    private var lastTop = -1
    private var lastBottom = -1

    // ------------------------------------------------------------------- input

    private enum class Press { NONE, UNDO, REDO, FIT, MORE, TOOL, DELETE, DESELECT, POPUP_ENTRY, SWATCH }

    private var press = Press.NONE
    private var pressedTool: Tool? = null
    private var pressedEntry = -1
    private var pressedSwatch = -1
    private var draggingSize = false
    private var draggingOpacity = false

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutChrome()
        notifyInsets()
    }

    private fun layoutChrome() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        topRect.set(0f, 0f, w, topH)
        toolRect.set(0f, h - rowH, w, h)
        panelRect.set(0f, h - rowH - panelH, w, h - rowH)

        val button = Theme.dp(44f)
        undoRect.set(Theme.dp(8f), Theme.dp(6f), Theme.dp(8f) + button, Theme.dp(6f) + button)
        redoRect.set(undoRect.right + Theme.dp(2f), undoRect.top, undoRect.right + Theme.dp(2f) + button, undoRect.bottom)
        moreRect.set(w - Theme.dp(8f) - button, undoRect.top, w - Theme.dp(8f), undoRect.bottom)
        fitRect.set(moreRect.left - button - Theme.dp(2f), undoRect.top, moreRect.left - Theme.dp(2f), undoRect.bottom)

        val trackLeft = panelRect.left + Theme.dp(74f)
        val trackRight = panelRect.right - Theme.dp(58f)
        sizeTrack.set(trackLeft, panelRect.top + Theme.dp(20f), trackRight, panelRect.top + Theme.dp(26f))
        opacityTrack.set(trackLeft, panelRect.top + Theme.dp(44f), trackRight, panelRect.top + Theme.dp(50f))

        toolSlots.clear()
        val cell = w / (rowTools.size + 1)
        rowTools.forEachIndexed { index, tool ->
            val left = cell * index
            toolSlots[tool] = RectF(left, toolRect.top, left + cell, toolRect.bottom)
        }

        layoutPopup()
    }

    private fun layoutPopup() {
        popupEntryRects.clear()
        swatchRects.clear()
        if (!popupOpen) return

        val w = width.toFloat()
        val cols = 2
        val cellH = Theme.dp(56f)
        val rows = (popupEntries.size + cols - 1) / cols
        val swatchH = Theme.dp(52f)
        val pw = minOf(w - Theme.dp(24f), Theme.dp(330f))
        val ph = pad * 2f + cellH * rows + swatchH
        val left = Theme.dp(12f)
        val bottom = toolRect.top - Theme.dp(10f)
        popupRect.set(left, bottom - ph, left + pw, bottom)

        val cellW = (pw - pad * 2f) / cols
        popupEntries.forEachIndexed { index, _ ->
            val r = index / cols
            val c = index % cols
            val l = popupRect.left + pad + c * cellW
            val t = popupRect.top + pad + r * cellH
            popupEntryRects.add(RectF(l, t, l + cellW, t + cellH))
        }

        val swatchTop = popupRect.top + pad + cellH * rows + Theme.dp(6f)
        val swatchW = (pw - pad * 2f) / Theme.swatches.size
        Theme.swatches.forEachIndexed { index, _ ->
            val l = popupRect.left + pad + index * swatchW
            swatchRects.add(
                RectF(l + swatchW * 0.18f, swatchTop, l + swatchW * 0.82f, swatchTop + Theme.dp(30f)),
            )
        }
    }

    private fun notifyInsets() {
        val top = topH.toInt()
        val bottom = (rowH + if (panelVisible) panelH else 0f).toInt()
        if (top == lastTop && bottom == lastBottom) return
        lastTop = top
        lastBottom = bottom
        onInsetsChanged?.invoke(top, bottom)
    }

    private fun pushBrush() {
        onBrushChanged?.invoke(brushWidth, brushOpacity, brushColor)
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        layoutChrome()
        drawTopBar(canvas)
        if (panelVisible) drawPanel(canvas)
        drawToolRow(canvas)
        if (popupOpen) drawPopup(canvas)
    }

    private fun drawTopBar(canvas: Canvas) {
        fill.color = Theme.surface
        canvas.drawRect(topRect, fill)
        fill.color = Theme.divider
        canvas.drawRect(0f, topH - Theme.dp(0.5f), width.toFloat(), topH, fill)

        Icons.draw(canvas, Icon.UNDO, undoRect.centerX(), undoRect.centerY(), Theme.dp(9f), Theme.icon, fill, stroke, path)
        Icons.draw(canvas, Icon.REDO, redoRect.centerX(), redoRect.centerY(), Theme.dp(9f), Theme.icon, fill, stroke, path)

        val titleLeft = redoRect.right + Theme.dp(6f)
        canvas.drawText("Cosmos", titleLeft, Theme.dp(24f), titlePaint)
        if (glStatus == 0) {
            val subtitle = "Untitled · 1080 × 1920 · $strokeCount"
            canvas.drawText(subtitle, titleLeft, Theme.dp(40f), smallPaint)
        } else {
            smallPaint.color = Theme.accent
            canvas.drawText(glStatusText(glStatus), titleLeft, Theme.dp(40f), smallPaint)
            smallPaint.color = Theme.textDim
        }

        Icons.draw(canvas, Icon.FIT, fitRect.centerX(), fitRect.centerY(), Theme.dp(8.5f), Theme.icon, fill, stroke, path)
        Icons.draw(canvas, Icon.MORE, moreRect.centerX(), moreRect.centerY(), Theme.dp(9f), Theme.icon, fill, stroke, path)
    }

    private fun glStatusText(code: Int): String = when (code) {
        1 -> "GL error: EGL surface unavailable"
        2 -> "GL error: paper shader failed"
        3 -> "GL error: ink shader failed"
        else -> "GL error: $code"
    }

    private fun drawPanel(canvas: Canvas) {
        fill.color = Theme.elevated
        canvas.drawRect(panelRect, fill)

        if (selectionCount > 0) {
            smallPaint.color = Theme.text
            canvas.drawText("$selectionCount selected", pad, panelRect.top + Theme.dp(26f), smallPaint)

            val deleteRect = RectF(
                panelRect.right - Theme.dp(196f), panelRect.top + Theme.dp(12f),
                panelRect.right - Theme.dp(112f), panelRect.top + Theme.dp(50f),
            )
            fill.color = Theme.accent
            canvas.drawRoundRect(deleteRect, Theme.dp(10f), Theme.dp(10f), fill)
            smallPaint.color = Color.WHITE
            canvas.drawText("Delete", deleteRect.centerX() - Theme.dp(16f), deleteRect.centerY() + Theme.dp(3.5f), smallPaint)

            val deselectRect = RectF(
                panelRect.right - Theme.dp(104f), panelRect.top + Theme.dp(12f),
                panelRect.right - Theme.dp(12f), panelRect.top + Theme.dp(50f),
            )
            stroke.color = Theme.iconDim
            canvas.drawRoundRect(deselectRect, Theme.dp(10f), Theme.dp(10f), stroke)
            smallPaint.color = Theme.textDim
            canvas.drawText("Done", deselectRect.centerX() - Theme.dp(12f), deselectRect.centerY() + Theme.dp(3.5f), smallPaint)
            smallPaint.color = Theme.textDim
            return
        }

        drawSlider(canvas, "Size", sizeTrack, (brushWidth - 1f) / 119f, brushWidth.toInt().toString())
        drawSlider(canvas, "Opacity", opacityTrack, (brushOpacity - 0.05f) / 0.95f,
            "${(brushOpacity * 100).toInt()}%")

        // Colour chip at the right of the size row.
        val chip = RectF(
            panelRect.right - Theme.dp(46f), panelRect.top + Theme.dp(10f),
            panelRect.right - Theme.dp(14f), panelRect.top + Theme.dp(42f),
        )
        fill.color = brushColor
        canvas.drawRoundRect(chip, Theme.dp(8f), Theme.dp(8f), fill)
        stroke.color = Theme.divider
        canvas.drawRoundRect(chip, Theme.dp(8f), Theme.dp(8f), stroke)
    }

    private fun drawSlider(canvas: Canvas, label: String, track: RectF, t: Float, value: String) {
        val clamped = t.coerceIn(0f, 1f)

        smallPaint.color = Theme.textDim
        canvas.drawText(label, pad, track.centerY() + Theme.dp(3.5f), smallPaint)

        fill.color = Theme.track
        canvas.drawRoundRect(track, track.height() / 2f, track.height() / 2f, fill)

        val knobX = track.left + track.width() * clamped
        fill.color = Theme.accent
        canvas.drawRoundRect(track.left, track.top, knobX, track.bottom, track.height() / 2f, track.height() / 2f, fill)
        canvas.drawCircle(knobX, track.centerY(), Theme.dp(8f), fill)

        smallPaint.color = Theme.icon
        canvas.drawText(value, track.right + Theme.dp(10f), track.centerY() + Theme.dp(3.5f), smallPaint)
    }

    private fun drawToolRow(canvas: Canvas) {
        fill.color = Theme.elevated
        canvas.drawRect(toolRect, fill)
        fill.color = Theme.divider
        canvas.drawRect(0f, toolRect.top, width.toFloat(), toolRect.top + Theme.dp(0.5f), fill)

        val iconCy = toolRect.top + Theme.dp(26f)
        toolSlots.forEach { (tool, rect) ->
            val selected = tool == activeTool
            if (selected) {
                fill.color = Theme.accent
                val pill = RectF(
                    rect.centerX() - Theme.dp(22f), rect.top + Theme.dp(6f),
                    rect.centerX() + Theme.dp(22f), rect.top + Theme.dp(50f),
                )
                canvas.drawRoundRect(pill, Theme.dp(13f), Theme.dp(13f), fill)
            }
            Icons.draw(
                canvas, iconFor(tool), rect.centerX(), iconCy, Theme.dp(9f),
                if (selected) Color.WHITE else Theme.icon, fill, stroke, path,
            )
            labelPaint.color = if (selected) Color.WHITE else Theme.textDim
            canvas.drawText(tool.label, rect.centerX(), toolRect.top + Theme.dp(64f), labelPaint)
        }

        // Overflow slot.
        val moreCx = toolRect.right - (width.toFloat() / (rowTools.size + 1)) / 2f
        Icons.draw(canvas, Icon.MORE, moreCx, iconCy, Theme.dp(9f), Theme.icon, fill, stroke, path)
        labelPaint.color = Theme.textDim
        canvas.drawText("More", moreCx, toolRect.top + Theme.dp(64f), labelPaint)
    }

    private fun drawPopup(canvas: Canvas) {
        fill.color = Color.parseColor("#99000000")
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)

        path.reset()
        val r = Theme.dp(18f)
        path.addRoundRect(popupRect, r, r, Path.Direction.CW)
        // Tail pointing at the overflow slot.
        val tailX = toolRect.right - (width.toFloat() / (rowTools.size + 1)) / 2f
        path.moveTo(tailX - Theme.dp(10f), popupRect.bottom - Theme.dp(1f))
        path.lineTo(tailX, popupRect.bottom + Theme.dp(12f))
        path.lineTo(tailX + Theme.dp(10f), popupRect.bottom - Theme.dp(1f))
        path.close()

        fill.color = Theme.elevatedHigh
        canvas.drawPath(path, fill)

        popupEntries.forEachIndexed { index, entry ->
            val rect = popupEntryRects[index]
            Icons.draw(
                canvas, entry.icon,
                rect.left + Theme.dp(24f), rect.centerY(), Theme.dp(9f),
                if (entry.tool == activeTool) Theme.accent else Theme.icon,
                fill, stroke, path,
            )
            smallPaint.color = Theme.text
            canvas.drawText(entry.label, rect.left + Theme.dp(46f), rect.centerY() + Theme.dp(3.5f), smallPaint)
        }

        swatchRects.forEachIndexed { index, rect ->
            fill.color = Theme.swatches[index]
            canvas.drawRoundRect(rect, Theme.dp(6f), Theme.dp(6f), fill)
            if (Theme.swatches[index] == brushColor) {
                stroke.color = Theme.accent
                stroke.strokeWidth = Theme.dp(2f)
                canvas.drawRoundRect(rect, Theme.dp(6f), Theme.dp(6f), stroke)
                stroke.strokeWidth = Theme.dp(1.7f)
            }
        }
    }

    // -------------------------------------------------------------------- touch

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (popupOpen) {
                    if (!popupRect.contains(x, y)) {
                        popupOpen = false
                        invalidate()
                        return true
                    }
                    popupEntryRects.forEachIndexed { index, rect ->
                        if (rect.contains(x, y)) {
                            press = Press.POPUP_ENTRY
                            pressedEntry = index
                            return true
                        }
                    }
                    swatchRects.forEachIndexed { index, rect ->
                        if (rect.contains(x, y)) {
                            press = Press.SWATCH
                            pressedSwatch = index
                            return true
                        }
                    }
                    return true
                }

                when {
                    undoRect.contains(x, y) -> { press = Press.UNDO; return true }
                    redoRect.contains(x, y) -> { press = Press.REDO; return true }
                    fitRect.contains(x, y) -> { press = Press.FIT; return true }
                    moreRect.contains(x, y) -> { press = Press.MORE; return true }
                }

                if (panelVisible && selectionCount > 0) {
                    if (y >= panelRect.top && y <= panelRect.bottom) {
                        if (x > panelRect.right - Theme.dp(196f) && x < panelRect.right - Theme.dp(112f)) {
                            press = Press.DELETE
                            return true
                        }
                        if (x > panelRect.right - Theme.dp(104f)) {
                            press = Press.DESELECT
                            return true
                        }
                    }
                } else if (panelVisible) {
                    if (sliderHit(sizeTrack, x, y)) {
                        draggingSize = true
                        applySize(x)
                        return true
                    }
                    if (sliderHit(opacityTrack, x, y)) {
                        draggingOpacity = true
                        applyOpacity(x)
                        return true
                    }
                }

                toolSlots.forEach { (tool, rect) ->
                    if (rect.contains(x, y)) {
                        press = Press.TOOL
                        pressedTool = tool
                        return true
                    }
                }

                val moreCx = toolRect.right - (width.toFloat() / (rowTools.size + 1)) / 2f
                if (toolRect.contains(x, y) && kotlin.math.abs(x - moreCx) < Theme.dp(28f)) {
                    press = Press.MORE
                    return true
                }

                // Bars swallow touches even between buttons, so a tap on the
                // chrome never draws on the canvas underneath it.
                if (topRect.contains(x, y) || toolRect.contains(x, y) ||
                    (panelVisible && panelRect.contains(x, y))
                ) {
                    return true
                }

                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (draggingSize) { applySize(x); return true }
                if (draggingOpacity) { applyOpacity(x); return true }
                return press != Press.NONE
            }

            MotionEvent.ACTION_UP -> {
                if (draggingSize || draggingOpacity) {
                    draggingSize = false
                    draggingOpacity = false
                    return true
                }
                when (press) {
                    Press.UNDO -> onUndo?.invoke()
                    Press.REDO -> onRedo?.invoke()
                    Press.FIT -> onFit?.invoke()
                    Press.MORE -> {
                        popupOpen = !popupOpen
                        invalidate()
                    }
                    Press.TOOL -> pressedTool?.let { selectTool(it) }
                    Press.DELETE -> onDeleteSelection?.invoke()
                    Press.DESELECT -> onDeselect?.invoke()
                    Press.POPUP_ENTRY -> {
                        val entry = popupEntries.getOrNull(pressedEntry)
                        popupOpen = false
                        invalidate()
                        if (entry != null) {
                            if (entry.tool != null) {
                                selectTool(entry.tool)
                            } else {
                                when (entry.action) {
                                    Action.UNDO -> onUndo?.invoke()
                                    Action.REDO -> onRedo?.invoke()
                                    Action.FIT -> onFit?.invoke()
                                    Action.CLEAR -> onClear?.invoke()
                                    Action.DELETE -> onDeleteSelection?.invoke()
                                    Action.DESELECT -> onDeselect?.invoke()
                                    null -> Unit
                                }
                            }
                        }
                    }
                    Press.SWATCH -> {
                        Theme.swatches.getOrNull(pressedSwatch)?.let { setColor(it) }
                        popupOpen = false
                        invalidate()
                    }
                    Press.NONE -> Unit
                }
                press = Press.NONE
                pressedTool = null
                pressedEntry = -1
                pressedSwatch = -1
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                press = Press.NONE
                pressedTool = null
                draggingSize = false
                draggingOpacity = false
                return true
            }
        }
        return false
    }

    private fun sliderHit(track: RectF, x: Float, y: Float): Boolean =
        x >= track.left - Theme.dp(12f) && x <= track.right + Theme.dp(12f) &&
            y >= track.top - Theme.dp(12f) && y <= track.bottom + Theme.dp(12f)

    private fun applySize(x: Float) {
        val t = ((x - sizeTrack.left) / sizeTrack.width()).coerceIn(0f, 1f)
        brushWidth = 1f + t * 119f
        invalidate()
        pushBrush()
    }

    private fun applyOpacity(x: Float) {
        val t = ((x - opacityTrack.left) / opacityTrack.width()).coerceIn(0f, 1f)
        brushOpacity = 0.05f + t * 0.95f
        invalidate()
        pushBrush()
    }
}

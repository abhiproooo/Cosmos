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
import kotlin.math.abs

/**
 * Editor chrome: top bar, brush sliders, quick tool row, an ibis-style
 * floating tool palette, and a brush library sheet.
 *
 * Retained and event-driven: it repaints only when its own state changes, and
 * declines touches outside its bars so gestures reach the canvas untouched.
 */
class EditorChrome @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    // ------------------------------------------------------------- public state

    var activeTool: Tool = Tool.PENCIL
        private set

    var brushWidth: Float = 4f
        private set

    var brushOpacity: Float = 0.85f
        private set

    var brushColor: Int = Color.parseColor("#101014")
        private set

    var brushHardness: Float = 0.35f
        private set

    var brushTaper: Float = 0.92f
        private set

    var selectionCount: Int = 0
        private set

    var strokeCount: Int = 0
        private set

    var glStatus: Int = 0
        private set

    var penPathOpen: Boolean = false
        private set

    var tuning: BrushTuning = BrushTuning()
        private set

    var onToolChanged: ((Tool) -> Unit)? = null
    var onBrushChanged: ((Float, Float, Int) -> Unit)? = null
    var onBrushStyleChanged: ((Float, Float) -> Unit)? = null
    var onTuningChanged: ((BrushTuning) -> Unit)? = null
    var onUndo: (() -> Unit)? = null
    var onRedo: (() -> Unit)? = null
    var onFit: (() -> Unit)? = null
    var onClear: (() -> Unit)? = null
    var onDeleteSelection: (() -> Unit)? = null
    var onDeselect: (() -> Unit)? = null
    var onFinishPath: (() -> Unit)? = null
    var onInsetsChanged: ((Int, Int) -> Unit)? = null

    fun selectTool(tool: Tool) {
        if (activeTool == tool) return
        activeTool = tool
        if (tool.hasSize) {
            brushWidth = tool.defaultWidth
        }
        toolPaletteOpen = false
        brushLibraryOpen = false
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

    fun applyPreset(index: Int) {
        val preset = BrushLibrary.presets.getOrNull(index) ?: return
        brushWidth = preset.width
        brushOpacity = preset.opacity
        brushHardness = preset.hardness
        brushTaper = preset.taper
        brushPresetIndex = index
        brushLibraryOpen = false
        invalidate()
        pushBrush()
        onBrushStyleChanged?.invoke(brushHardness, brushTaper)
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

    fun setGlStatus(code: Int) {
        if (glStatus == code) return
        glStatus = code
        invalidate()
    }

    fun setPenPathOpen(open: Boolean) {
        if (penPathOpen == open) return
        penPathOpen = open
        invalidate()
        notifyInsets()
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
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.icon
        textSize = Theme.dp(9f)
        textAlign = Paint.Align.CENTER
    }
    private val presetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val oval = RectF()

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
    private val brushChipRect = RectF()
    private val colorChipRect = RectF()
    private val deleteRect = RectF()
    private val deselectRect = RectF()
    private val finishRect = RectF()

    private val toolSlots = LinkedHashMap<Tool, RectF>()
    private val quickTools = listOf(
        Tool.PAN, Tool.PEN, Tool.BRUSH, Tool.ERASER, Tool.LASSO, Tool.ELLIPSE,
    )

    private val paletteRect = RectF()
    private val paletteCloseRect = RectF()
    private val paletteSlots = LinkedHashMap<Tool, RectF>()

    private val libraryRect = RectF()
    private val libraryCloseRect = RectF()
    private val libCategoryRects = mutableListOf<Pair<String, RectF>>()
    private val libPresetRects = mutableListOf<RectF>()
    private val libPrevRect = RectF()
    private val libNextRect = RectF()
    private val libSizeTrack = RectF()
    private val libOpacityTrack = RectF()
    private val libStabilizerTrack = RectF()
    private val libPressureTrack = RectF()
    private val toggleRects = LinkedHashMap<String, RectF>()

    private var toolPaletteOpen = false
    private var brushLibraryOpen = false
    private var brushPresetIndex = 0
    private var brushCategory = "All"
    private var libOffset = 0

    private var lastTop = -1
    private var lastBottom = -1

    // ------------------------------------------------------------------- input

    private enum class Press {
        NONE, UNDO, REDO, FIT, MORE, TOOL, DELETE, DESELECT, FINISH,
        PALETTE_TOOL, PALETTE_CLOSE, LIBRARY_CATEGORY, LIBRARY_PRESET,
        LIBRARY_CLOSE, LIB_PREV, LIB_NEXT, SIZE, OPACITY, LIB_SIZE, LIB_OPACITY,
        LIB_STABILIZER, LIB_PRESSURE, TOGGLE_SMOOTH, TOGGLE_SNAP, TOGGLE_TAPER,
        TOGGLE_FILL,
        BRUSH_CHIP, COLOUR_CHIP,
    }

    private var press = Press.NONE
    private var pressedTool: Tool? = null
    private var pressedIndex = -1
    private var draggingSize = false
    private var draggingOpacity = false
    private var draggingLibSize = false
    private var draggingLibOpacity = false
    private var draggingLibStabilizer = false
    private var draggingLibPressure = false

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
        redoRect.set(undoRect.right + Theme.dp(2f), undoRect.top,
            undoRect.right + Theme.dp(2f) + button, undoRect.bottom)
        moreRect.set(w - Theme.dp(8f) - button, undoRect.top, w - Theme.dp(8f), undoRect.bottom)
        fitRect.set(moreRect.left - button - Theme.dp(2f), undoRect.top,
            moreRect.left - Theme.dp(2f), undoRect.bottom)

        val trackLeft = panelRect.left + Theme.dp(64f)
        val trackRight = panelRect.right - Theme.dp(124f)
        sizeTrack.set(trackLeft, panelRect.top + Theme.dp(20f),
            trackRight, panelRect.top + Theme.dp(26f))
        opacityTrack.set(trackLeft, panelRect.top + Theme.dp(44f),
            trackRight, panelRect.top + Theme.dp(50f))

        brushChipRect.set(panelRect.right - Theme.dp(116f), panelRect.top + Theme.dp(7f),
            panelRect.right - Theme.dp(10f), panelRect.top + Theme.dp(55f))
        colorChipRect.set(panelRect.right - Theme.dp(116f), panelRect.top + Theme.dp(7f),
            panelRect.right - Theme.dp(10f), panelRect.top + Theme.dp(55f))

        finishRect.set(panelRect.right - Theme.dp(280f), panelRect.top + Theme.dp(12f),
            panelRect.right - Theme.dp(204f), panelRect.top + Theme.dp(50f))
        deleteRect.set(panelRect.right - Theme.dp(196f), panelRect.top + Theme.dp(12f),
            panelRect.right - Theme.dp(112f), panelRect.top + Theme.dp(50f))
        deselectRect.set(panelRect.right - Theme.dp(104f), panelRect.top + Theme.dp(12f),
            panelRect.right - Theme.dp(12f), panelRect.top + Theme.dp(50f))

        toolSlots.clear()
        val cell = w / (quickTools.size + 1)
        quickTools.forEachIndexed { index, tool ->
            val left = cell * index
            toolSlots[tool] = RectF(left, toolRect.top, left + cell, toolRect.bottom)
        }

        layoutPalette()
        layoutLibrary()
    }

    private fun layoutPalette() {
        paletteSlots.clear()
        if (!toolPaletteOpen) return
        val w = width.toFloat()
        val available = toolRect.top - topH - Theme.dp(20f)
        val cellH = Theme.dp(52f)
        val maxRows = maxOf(1, (available / cellH).toInt() - 1)
        val all = Tool.values().toList()
        val shown = all.take(maxRows * 2)
        val cols = 2
        val pw = minOf(w - Theme.dp(24f), Theme.dp(360f))
        val rows = (shown.size + cols - 1) / cols
        val ph = Theme.dp(36f) + Theme.dp(12f) + cellH * rows + Theme.dp(10f)
        val left = Theme.dp(12f)
        val bottom = toolRect.top - Theme.dp(10f)
        paletteRect.set(left, bottom - ph, left + pw, bottom)
        paletteCloseRect.set(paletteRect.right - Theme.dp(46f), paletteRect.top + Theme.dp(2f),
            paletteRect.right - Theme.dp(4f), paletteRect.top + Theme.dp(34f))

        val cellW = (pw - Theme.dp(24f)) / cols
        shown.forEachIndexed { index, tool ->
            val r = index / cols
            val c = index % cols
            val l = paletteRect.left + Theme.dp(12f) + c * cellW
            val t = paletteRect.top + Theme.dp(36f) + r * cellH
            paletteSlots[tool] = RectF(l, t, l + cellW, t + cellH)
        }
    }

    private fun layoutLibrary() {
        libCategoryRects.clear()
        libPresetRects.clear()
        if (!brushLibraryOpen) return
        val w = width.toFloat()
        val h = height.toFloat()
        libraryRect.set(Theme.dp(10f), topH + Theme.dp(10f),
            w - Theme.dp(10f), toolRect.top - Theme.dp(10f))

        val headerH = Theme.dp(44f)
        val sliderH = Theme.dp(168f)
        val toggleH = Theme.dp(40f)
        libraryCloseRect.set(libraryRect.right - Theme.dp(46f), libraryRect.top + Theme.dp(4f),
            libraryRect.right - Theme.dp(4f), libraryRect.top + Theme.dp(40f))
        libPrevRect.set(libraryRect.right - Theme.dp(146f), libraryRect.top + Theme.dp(4f),
            libraryRect.right - Theme.dp(106f), libraryRect.top + Theme.dp(40f))
        libNextRect.set(libraryRect.right - Theme.dp(102f), libraryRect.top + Theme.dp(4f),
            libraryRect.right - Theme.dp(62f), libraryRect.top + Theme.dp(40f))

        val listTop = libraryRect.top + headerH
        val listBottom = libraryRect.bottom - sliderH - toggleH
        BrushLibrary.categories.forEachIndexed { index, category ->
            val t = listTop + index * Theme.dp(46f)
            libCategoryRects.add(
                category to RectF(
                    libraryRect.left + Theme.dp(8f), t,
                    libraryRect.left + Theme.dp(96f), t + Theme.dp(42f),
                ),
            )
        }

        val rowH2 = Theme.dp(54f)
        val maxRows = maxOf(1, ((listBottom - listTop) / rowH2).toInt())
        val allVisible = BrushLibrary.visible(brushCategory)
        libOffset = libOffset.coerceIn(0, maxOf(0, allVisible.size - maxRows))
        val visible = allVisible.drop(libOffset).take(maxRows)
        visible.forEachIndexed { index, _ ->
            val t = listTop + index * rowH2
            libPresetRects.add(
                RectF(libraryRect.left + Theme.dp(104f), t, libraryRect.right - Theme.dp(8f), t + rowH2),
            )
        }

        val toggleNames = listOf("Smooth", "Snap", "Point ends", "Fill")
        toggleRects.clear()
        val toggleW = (libraryRect.width() - Theme.dp(20f)) / toggleNames.size
        toggleNames.forEachIndexed { index, name ->
            val left = libraryRect.left + Theme.dp(10f) + index * toggleW
            toggleRects[name] = RectF(
                left + Theme.dp(2f), listBottom + Theme.dp(4f),
                left + toggleW - Theme.dp(2f), listBottom + toggleH - Theme.dp(4f),
            )
        }

        val sliderTop = listBottom + toggleH
        val trackLeft = libraryRect.left + Theme.dp(112f)
        val trackRight = libraryRect.right - Theme.dp(24f)
        libSizeTrack.set(trackLeft, sliderTop + Theme.dp(18f), trackRight, sliderTop + Theme.dp(24f))
        libOpacityTrack.set(trackLeft, sliderTop + Theme.dp(56f), trackRight, sliderTop + Theme.dp(62f))
        libStabilizerTrack.set(trackLeft, sliderTop + Theme.dp(94f), trackRight, sliderTop + Theme.dp(100f))
        libPressureTrack.set(trackLeft, sliderTop + Theme.dp(132f), trackRight, sliderTop + Theme.dp(138f))
    }

    private fun notifyInsets() {
        val top = topH.toInt()
        val bottom = rowH.toInt() + if (panelVisible) panelH.toInt() else 0
        if (top == lastTop && bottom == lastBottom) return
        lastTop = top
        lastBottom = bottom
        onInsetsChanged?.invoke(top, bottom)
    }

    private fun pushBrush() {
        onBrushChanged?.invoke(brushWidth, brushOpacity, brushColor)
    }

    private fun updateTuning(block: (BrushTuning) -> BrushTuning) {
        tuning = block(tuning)
        invalidate()
        onTuningChanged?.invoke(tuning)
    }

    /** A toggle applies immediately and closes the sheet so you can draw. */
    private fun toggleAndClose(block: (BrushTuning) -> BrushTuning) {
        updateTuning(block)
        brushLibraryOpen = false
        invalidate()
    }

    private val panelVisible: Boolean
        get() = activeTool.hasSize || selectionCount > 0 || penPathOpen

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        layoutChrome()
        drawTopBar(canvas)
        if (panelVisible) drawPanel(canvas)
        drawToolRow(canvas)
        if (toolPaletteOpen) drawToolPalette(canvas)
        if (brushLibraryOpen) drawBrushLibrary(canvas)
    }

    private fun drawTopBar(canvas: Canvas) {
        fill.color = Theme.surface
        canvas.drawRect(topRect, fill)
        fill.color = Theme.divider
        canvas.drawRect(0f, topH - Theme.dp(0.5f), width.toFloat(), topH, fill)

        Icons.draw(canvas, Icon.UNDO, undoRect.centerX(), undoRect.centerY(),
            Theme.dp(9f), Theme.icon, fill, stroke, path)
        Icons.draw(canvas, Icon.REDO, redoRect.centerX(), redoRect.centerY(),
            Theme.dp(9f), Theme.icon, fill, stroke, path)

        val titleLeft = redoRect.right + Theme.dp(6f)
        canvas.drawText("Cosmos", titleLeft, Theme.dp(24f), titlePaint)
        if (glStatus == 0) {
            smallPaint.color = Theme.textDim
            canvas.drawText("Vector · $strokeCount paths · 1080 × 1920", titleLeft,
                Theme.dp(40f), smallPaint)
        } else {
            smallPaint.color = Theme.accent
            canvas.drawText(glStatusText(glStatus), titleLeft, Theme.dp(40f), smallPaint)
            smallPaint.color = Theme.textDim
        }

        Icons.draw(canvas, Icon.FIT, fitRect.centerX(), fitRect.centerY(),
            Theme.dp(8.5f), Theme.icon, fill, stroke, path)
        Icons.draw(canvas, Icon.MORE, moreRect.centerX(), moreRect.centerY(),
            Theme.dp(9f), Theme.icon, fill, stroke, path)
    }

    private fun drawPanel(canvas: Canvas) {
        fill.color = Theme.elevated
        canvas.drawRect(panelRect, fill)

        if (selectionCount > 0 || penPathOpen) {
            smallPaint.color = Theme.text
            val label = if (penPathOpen) "Path in progress" else "$selectionCount selected"
            canvas.drawText(label, pad, panelRect.centerY() + Theme.dp(3.5f), smallPaint)

            if (penPathOpen) {
                drawAction(canvas, finishRect, "Finish", Theme.selection)
            }
            drawAction(canvas, deleteRect, "Delete", Theme.accent)
            drawAction(canvas, deselectRect, "Done", Theme.elevatedHigh, Theme.iconDim)
            smallPaint.color = Theme.textDim
            return
        }

        drawSlider(canvas, "Size", sizeTrack, (brushWidth - 1f) / 119f,
            brushWidth.toInt().toString())
        drawSlider(canvas, "Opacity", opacityTrack, (brushOpacity - 0.05f) / 0.95f,
            "${(brushOpacity * 100).toInt()}%")

        fill.color = Theme.accentSoft
        canvas.drawRoundRect(brushChipRect, Theme.dp(10f), Theme.dp(10f), fill)
        stroke.color = Theme.accent
        canvas.drawRoundRect(brushChipRect, Theme.dp(10f), Theme.dp(10f), stroke)
        Icons.draw(canvas, Icon.BRUSH, brushChipRect.left + Theme.dp(18f),
            brushChipRect.centerY(), Theme.dp(8f), Theme.accent, fill, stroke, path)
        smallPaint.color = Theme.text
        smallPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("Brush", brushChipRect.right - Theme.dp(10f),
            brushChipRect.centerY() + Theme.dp(3.5f), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
        smallPaint.color = Theme.textDim
    }

    private fun drawAction(canvas: Canvas, rect: RectF, label: String,
                           bg: Int, textColor: Int = Color.WHITE) {
        fill.color = bg
        canvas.drawRoundRect(rect, Theme.dp(10f), Theme.dp(10f), fill)
        smallPaint.color = textColor
        smallPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(label, rect.centerX(), rect.centerY() + Theme.dp(3.5f), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawSlider(canvas: Canvas, label: String, track: RectF, t: Float, value: String) {
        val clamped = t.coerceIn(0f, 1f)
        smallPaint.color = Theme.textDim
        smallPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(label, pad, track.centerY() + Theme.dp(3.5f), smallPaint)

        fill.color = Theme.track
        canvas.drawRoundRect(track, track.height() / 2f, track.height() / 2f, fill)
        val knobX = track.left + track.width() * clamped
        fill.color = Theme.accent
        canvas.drawRoundRect(track.left, track.top, knobX, track.bottom,
            track.height() / 2f, track.height() / 2f, fill)
        canvas.drawCircle(knobX, track.centerY(), Theme.dp(8f), fill)

        smallPaint.color = Theme.icon
        smallPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(value, track.right - Theme.dp(6f), track.centerY() + Theme.dp(3.5f), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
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
                canvas.drawRoundRect(
                    rect.centerX() - Theme.dp(22f), rect.top + Theme.dp(6f),
                    rect.centerX() + Theme.dp(22f), rect.top + Theme.dp(50f),
                    Theme.dp(13f), Theme.dp(13f), fill,
                )
            }
            Icons.draw(canvas, iconFor(tool), rect.centerX(), iconCy, Theme.dp(9f),
                if (selected) Color.WHITE else Theme.icon, fill, stroke, path)
            labelPaint.color = if (selected) Color.WHITE else Theme.textDim
            canvas.drawText(tool.label, rect.centerX(), toolRect.top + Theme.dp(64f), labelPaint)
        }

        val moreCx = toolRect.right - (width.toFloat() / (quickTools.size + 1)) / 2f
        Icons.draw(canvas, Icon.MORE, moreCx, iconCy, Theme.dp(9f), Theme.icon, fill, stroke, path)
        labelPaint.color = if (toolPaletteOpen) Theme.accent else Theme.textDim
        canvas.drawText("Tools", moreCx, toolRect.top + Theme.dp(64f), labelPaint)
    }

    private fun drawToolPalette(canvas: Canvas) {
        fill.color = Color.parseColor("#99000000")
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)

        path.reset()
        path.addRoundRect(paletteRect, Theme.dp(18f), Theme.dp(18f), Path.Direction.CW)
        fill.color = Theme.elevatedHigh
        canvas.drawPath(path, fill)

        smallPaint.color = Theme.text
        canvas.drawText("Tools", paletteRect.left + Theme.dp(14f),
            paletteRect.top + Theme.dp(26f), smallPaint)
        Icons.draw(canvas, Icon.CLOSE, paletteCloseRect.centerX(), paletteCloseRect.centerY(),
            Theme.dp(7f), Theme.iconDim, fill, stroke, path)

        paletteSlots.forEach { (tool, rect) ->
            val selected = tool == activeTool
            if (selected) {
                fill.color = Theme.accent
                canvas.drawRoundRect(rect, Theme.dp(10f), Theme.dp(10f), fill)
            }
            Icons.draw(canvas, iconFor(tool), rect.left + Theme.dp(20f), rect.centerY(),
                Theme.dp(8f), if (selected) Color.WHITE else Theme.icon, fill, stroke, path)
            smallPaint.color = if (selected) Color.WHITE else Theme.text
            smallPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(tool.label, rect.left + Theme.dp(40f),
                rect.centerY() + Theme.dp(3.5f), smallPaint)
        }
    }

    private fun drawBrushLibrary(canvas: Canvas) {
        fill.color = Color.parseColor("#AA000000")
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)

        fill.color = Theme.elevatedHigh
        canvas.drawRoundRect(libraryRect, Theme.dp(18f), Theme.dp(18f), fill)

        titlePaint.color = Theme.text
        canvas.drawText("Brush (${BrushLibrary.presets.size})",
            libraryRect.left + Theme.dp(16f), libraryRect.top + Theme.dp(30f), titlePaint)
        Icons.draw(canvas, Icon.CLOSE, libraryCloseRect.centerX(), libraryCloseRect.centerY(),
            Theme.dp(7f), Theme.iconDim, fill, stroke, path)

        if (libOffset > 0) drawChevron(canvas, libPrevRect, up = true)
        if (libOffset + libPresetRects.size < BrushLibrary.visible(brushCategory).size) {
            drawChevron(canvas, libNextRect, up = false)
        }

        libCategoryRects.forEach { (category, rect) ->
            val active = category == brushCategory
            if (active) {
                fill.color = Theme.accent
                canvas.drawRoundRect(rect, Theme.dp(9f), Theme.dp(9f), fill)
            }
            smallPaint.color = if (active) Color.WHITE else Theme.textDim
            smallPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(category, rect.centerX(), rect.centerY() + Theme.dp(3.5f), smallPaint)
            smallPaint.textAlign = Paint.Align.LEFT
        }

        val visible = BrushLibrary.visible(brushCategory).drop(libOffset)
        libPresetRects.forEachIndexed { index, rect ->
            if (index >= visible.size) return@forEachIndexed
            val preset = visible[index]
            if (index == brushPresetIndex) {
                fill.color = Theme.accentSoft
                canvas.drawRoundRect(rect, Theme.dp(8f), Theme.dp(8f), fill)
            }

            presetPaint.color = if (BrushLibrary.presets.indexOf(preset) == brushPresetIndex)
                Theme.accent else Color.WHITE
            presetPaint.strokeWidth = preset.width.coerceIn(1f, Theme.dp(12f))
            path.reset()
            val y = rect.centerY()
            path.moveTo(rect.left + Theme.dp(12f), y)
            path.cubicTo(
                rect.left + rect.width() * 0.35f, y - Theme.dp(12f),
                rect.left + rect.width() * 0.65f, y + Theme.dp(12f),
                rect.right - Theme.dp(12f), y,
            )
            canvas.drawPath(path, presetPaint)

            smallPaint.color = Theme.text
            canvas.drawText(preset.name, rect.right - Theme.dp(10f),
                rect.centerY() - Theme.dp(3f), smallPaint)
            smallPaint.color = Theme.textDim
            smallPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText("${preset.width}", rect.right - Theme.dp(10f),
                rect.centerY() + Theme.dp(11f), smallPaint)
            smallPaint.textAlign = Paint.Align.LEFT
        }

        toggleRects.forEach { (name, rect) ->
            val on = when (name) {
                "Smooth" -> tuning.simplify
                "Snap" -> tuning.snap
                "Point ends" -> tuning.taperStart || tuning.taperEnd
                "Fill" -> tuning.fill
                else -> false
            }
            fill.color = if (on) Theme.accent else Theme.elevatedHigh
            canvas.drawRoundRect(rect, Theme.dp(9f), Theme.dp(9f), fill)
            smallPaint.color = if (on) Color.WHITE else Theme.textDim
            smallPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(name, rect.centerX(), rect.centerY() + Theme.dp(3.5f), smallPaint)
            smallPaint.textAlign = Paint.Align.LEFT
        }

        drawSlider(canvas, "Thickness", libSizeTrack, (brushWidth - 1f) / 119f,
            brushWidth.toInt().toString())
        drawSlider(canvas, "Opacity", libOpacityTrack, (brushOpacity - 0.05f) / 0.95f,
            "${(brushOpacity * 100).toInt()}%")
        drawSlider(canvas, "Steady", libStabilizerTrack, tuning.stabilizer / 0.95f,
            "${(tuning.stabilizer / 0.95f * 100).toInt()}%")
        drawSlider(canvas, "Pressure", libPressureTrack, tuning.pressureAmount,
            "${(tuning.pressureAmount * 100).toInt()}%")
    }

    private fun drawChevron(canvas: Canvas, rect: RectF, up: Boolean) {
        fill.color = Theme.elevatedHigh
        canvas.drawRoundRect(rect, Theme.dp(8f), Theme.dp(8f), fill)
        path.reset()
        if (up) {
            path.moveTo(rect.centerX() - Theme.dp(6f), rect.centerY() + Theme.dp(3f))
            path.lineTo(rect.centerX(), rect.centerY() - Theme.dp(4f))
            path.lineTo(rect.centerX() + Theme.dp(6f), rect.centerY() + Theme.dp(3f))
        } else {
            path.moveTo(rect.centerX() - Theme.dp(6f), rect.centerY() - Theme.dp(3f))
            path.lineTo(rect.centerX(), rect.centerY() + Theme.dp(4f))
            path.lineTo(rect.centerX() + Theme.dp(6f), rect.centerY() - Theme.dp(3f))
        }
        stroke.color = Theme.icon
        canvas.drawPath(path, stroke)
    }

    private fun glStatusText(code: Int): String = when (code) {
        1 -> "GL error: EGL surface unavailable"
        2 -> "GL error: paper shader failed"
        3 -> "GL error: ink shader failed"
        else -> "GL error: $code"
    }

    // -------------------------------------------------------------------- touch

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (brushLibraryOpen) return libraryDown(x, y)
                if (toolPaletteOpen) return paletteDown(x, y)

                when {
                    undoRect.contains(x, y) -> { press = Press.UNDO; return true }
                    redoRect.contains(x, y) -> { press = Press.REDO; return true }
                    fitRect.contains(x, y) -> { press = Press.FIT; return true }
                    moreRect.contains(x, y) -> { press = Press.MORE; return true }
                }

                if (panelVisible && y >= panelRect.top && y <= panelRect.bottom) {
                    if (selectionCount > 0 || penPathOpen) {
                        when {
                            penPathOpen && finishRect.contains(x, y) -> { press = Press.FINISH; return true }
                            deleteRect.contains(x, y) -> { press = Press.DELETE; return true }
                            deselectRect.contains(x, y) -> { press = Press.DESELECT; return true }
                        }
                    } else {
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
                        if (brushChipRect.contains(x, y)) {
                            brushLibraryOpen = true
                            layoutChrome()
                            invalidate()
                            return true
                        }
                        if (colorChipRect.contains(x, y)) {
                            press = Press.COLOUR_CHIP
                            return true
                        }
                    }
                    return true
                }

                toolSlots.forEach { (tool, rect) ->
                    if (rect.contains(x, y)) {
                        press = Press.TOOL
                        pressedTool = tool
                        return true
                    }
                }

                val moreCx = toolRect.right - (width.toFloat() / (quickTools.size + 1)) / 2f
                if (toolRect.contains(x, y) && abs(x - moreCx) < Theme.dp(28f)) {
                    openToolPalette()
                    return true
                }

                // Bars swallow touches even between buttons.
                if (topRect.contains(x, y) || toolRect.contains(x, y)) {
                    return true
                }
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (draggingSize) { applySize(x); return true }
                if (draggingOpacity) { applyOpacity(x); return true }
                if (draggingLibSize) { applyLibSize(x); return true }
                if (draggingLibOpacity) { applyLibOpacity(x); return true }
                if (draggingLibStabilizer) { applyStabilizer(x); return true }
                if (draggingLibPressure) { applyPressure(x); return true }
                return press != Press.NONE
            }

            MotionEvent.ACTION_UP -> {
                if (draggingSize || draggingOpacity || draggingLibSize ||
                    draggingLibOpacity || draggingLibStabilizer || draggingLibPressure
                ) {
                    draggingSize = false
                    draggingOpacity = false
                    draggingLibSize = false
                    draggingLibOpacity = false
                    draggingLibStabilizer = false
                    draggingLibPressure = false
                    return true
                }
                when (press) {
                    Press.UNDO -> onUndo?.invoke()
                    Press.REDO -> onRedo?.invoke()
                    Press.FIT -> onFit?.invoke()
                    Press.MORE -> openToolPalette()
                    Press.TOOL -> pressedTool?.let { selectTool(it) }
                    Press.DELETE -> onDeleteSelection?.invoke()
                    Press.DESELECT -> onDeselect?.invoke()
                    Press.FINISH -> onFinishPath?.invoke()
                    Press.BRUSH_CHIP -> {
                        brushLibraryOpen = true
                        layoutChrome()
                        invalidate()
                    }
                    Press.COLOUR_CHIP -> cycleColour()
                    Press.PALETTE_CLOSE -> {
                        toolPaletteOpen = false
                        invalidate()
                    }
                    Press.PALETTE_TOOL -> {
                        val tool = paletteSlots.keys.elementAtOrNull(pressedIndex)
                        toolPaletteOpen = false
                        invalidate()
                        tool?.let { selectTool(it) }
                    }
                    Press.LIB_PREV -> {
                        libOffset = maxOf(0, libOffset - 1)
                        layoutChrome()
                        invalidate()
                    }
                    Press.LIB_NEXT -> {
                        libOffset += 1
                        layoutChrome()
                        invalidate()
                    }
                    Press.LIBRARY_CATEGORY -> {
                        BrushLibrary.categories.getOrNull(pressedIndex)?.let {
                            brushCategory = it
                            libOffset = 0
                            layoutChrome()
                            invalidate()
                        }
                    }
                    Press.TOGGLE_SMOOTH -> toggleAndClose { it.copy(simplify = !it.simplify) }
                    Press.TOGGLE_SNAP -> toggleAndClose { it.copy(snap = !it.snap) }
                    Press.TOGGLE_TAPER -> toggleAndClose {
                        if (it.taperStart || it.taperEnd) {
                            it.copy(taperStart = false, taperEnd = false, taperAmount = 0f)
                        } else {
                            it.copy(taperStart = true, taperEnd = true, taperAmount = 1f)
                        }
                    }
                    Press.TOGGLE_FILL -> toggleAndClose { it.copy(fill = !it.fill) }
                    Press.LIBRARY_PRESET -> applyPresetAt(pressedIndex)
                    Press.LIBRARY_CLOSE -> {
                        brushLibraryOpen = false
                        invalidate()
                    }
                    Press.NONE -> Unit
                    else -> Unit
                }
                press = Press.NONE
                pressedTool = null
                pressedIndex = -1
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                press = Press.NONE
                pressedTool = null
                draggingSize = false
                draggingOpacity = false
                draggingLibSize = false
                draggingLibOpacity = false
                draggingLibStabilizer = false
                draggingLibPressure = false
                return true
            }
        }
        return false
    }

    private fun paletteDown(x: Float, y: Float): Boolean {
        if (!paletteRect.contains(x, y)) {
            toolPaletteOpen = false
            invalidate()
            return true
        }
        if (paletteCloseRect.contains(x, y)) {
            press = Press.PALETTE_CLOSE
            return true
        }
        paletteSlots.entries.forEachIndexed { index, entry ->
            if (entry.value.contains(x, y)) {
                press = Press.PALETTE_TOOL
                pressedIndex = index
                return true
            }
        }
        return true
    }

    private fun libraryDown(x: Float, y: Float): Boolean {
        if (!libraryRect.contains(x, y)) {
            brushLibraryOpen = false
            invalidate()
            return true
        }
        if (libraryCloseRect.contains(x, y)) {
            press = Press.LIBRARY_CLOSE
            return true
        }
        if (libPrevRect.contains(x, y)) {
            press = Press.LIB_PREV
            return true
        }
        if (libNextRect.contains(x, y)) {
            press = Press.LIB_NEXT
            return true
        }
        libCategoryRects.forEachIndexed { index, entry ->
            if (entry.second.contains(x, y)) {
                press = Press.LIBRARY_CATEGORY
                pressedIndex = index
                return true
            }
        }
        libPresetRects.forEachIndexed { index, rect ->
            if (rect.contains(x, y)) {
                press = Press.LIBRARY_PRESET
                pressedIndex = index
                return true
            }
        }
        toggleRects.forEach { (name, rect) ->
            if (rect.contains(x, y)) {
                press = when (name) {
                    "Smooth" -> Press.TOGGLE_SMOOTH
                    "Snap" -> Press.TOGGLE_SNAP
                    "Point ends" -> Press.TOGGLE_TAPER
                    "Fill" -> Press.TOGGLE_FILL
                    else -> Press.NONE
                }
                return@forEach
            }
        }
        if (press != Press.NONE) return true

        if (sliderHit(libSizeTrack, x, y)) {
            draggingLibSize = true
            applyLibSize(x)
            return true
        }
        if (sliderHit(libOpacityTrack, x, y)) {
            draggingLibOpacity = true
            applyLibOpacity(x)
            return true
        }
        if (sliderHit(libStabilizerTrack, x, y)) {
            draggingLibStabilizer = true
            applyStabilizer(x)
            return true
        }
        if (sliderHit(libPressureTrack, x, y)) {
            draggingLibPressure = true
            applyPressure(x)
            return true
        }
        return true
    }

    private fun openToolPalette() {
        toolPaletteOpen = !toolPaletteOpen
        brushLibraryOpen = false
        layoutChrome()
        invalidate()
    }

    private fun applyPresetAt(index: Int) {
        val preset = BrushLibrary.visible(brushCategory).getOrNull(index + libOffset) ?: return
        val realIndex = BrushLibrary.presets.indexOf(preset)
        if (realIndex < 0) return
        applyPreset(realIndex)
    }

    private fun cycleColour() {
        val current = Theme.swatches.indexOf(brushColor)
        setColor(Theme.swatches[(current + 1) % Theme.swatches.size])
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

    private fun applyLibSize(x: Float) {
        val t = ((x - libSizeTrack.left) / libSizeTrack.width()).coerceIn(0f, 1f)
        brushWidth = 1f + t * 119f
        invalidate()
        pushBrush()
    }

    private fun applyLibOpacity(x: Float) {
        val t = ((x - libOpacityTrack.left) / libOpacityTrack.width()).coerceIn(0f, 1f)
        brushOpacity = 0.05f + t * 0.95f
        invalidate()
        pushBrush()
    }

    private fun applyStabilizer(x: Float) {
        val t = ((x - libStabilizerTrack.left) / libStabilizerTrack.width()).coerceIn(0f, 1f)
        updateTuning { it.copy(stabilizer = t * 0.95f) }
    }

    private fun applyPressure(x: Float) {
        val t = ((x - libPressureTrack.left) / libPressureTrack.width()).coerceIn(0f, 1f)
        updateTuning { it.copy(pressureAmount = t) }
    }
}

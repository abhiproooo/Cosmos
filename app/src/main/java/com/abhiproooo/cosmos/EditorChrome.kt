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
 * Moho-style workspace, drawn with the platform canvas:
 *
 *   title strip + tool bar  (top)
 *   canvas                  (middle left)
 *   Layers panel            (middle right)
 *   tool settings           (above timeline)
 *   timeline                (bottom)
 *
 * Retained and event-driven. Touches on the chrome are swallowed; everything
 * else falls through to the canvas. Panels show placeholders until their
 * phases are implemented.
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

    var strokeColor: Int = Color.parseColor("#101014")
        private set

    var fillColor: Int = Color.parseColor("#88F5325B")
        private set

    var showPoints: Boolean = true
        private set

    var onToolChanged: ((Tool) -> Unit)? = null
    var onBrushChanged: ((Float, Float, Int) -> Unit)? = null
    var onBrushStyleChanged: ((Float, Float) -> Unit)? = null
    var onTuningChanged: ((BrushTuning) -> Unit)? = null
    var onStrokeColorChanged: ((Int) -> Unit)? = null
    var onFillColorChanged: ((Int) -> Unit)? = null
    var onShowPointsChanged: ((Boolean) -> Unit)? = null
    var onUndo: (() -> Unit)? = null
    var onRedo: (() -> Unit)? = null
    var onFit: (() -> Unit)? = null
    var onClear: (() -> Unit)? = null
    var onDeleteSelection: (() -> Unit)? = null
    var onDeselect: (() -> Unit)? = null
    var onFinishPath: (() -> Unit)? = null
    var onInsetsChanged: ((Int, Int, Int, Int) -> Unit)? = null

    fun selectTool(tool: Tool) {
        if (activeTool == tool) return
        activeTool = tool
        if (tool.hasSize) brushWidth = tool.defaultWidth
        toolPaletteOpen = false
        brushLibraryOpen = false
        invalidate()
        onToolChanged?.invoke(tool)
        pushBrush()
    }

    fun setColor(color: Int) {
        brushColor = color
        strokeColor = color
        invalidate()
        pushBrush()
        onStrokeColorChanged?.invoke(color)
    }

    fun setStrokeColor(color: Int) = setColor(color)

    fun setFillColorValue(color: Int) {
        fillColor = color
        invalidate()
        onFillColorChanged?.invoke(color)
    }

    fun setShowPointsValue(show: Boolean) {
        showPoints = show
        invalidate()
        onShowPointsChanged?.invoke(show)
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
        textSize = Theme.dp(13f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.textDim
        textSize = Theme.dp(9.5f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.icon
        textSize = Theme.dp(8.5f)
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

    private val pad = Theme.dp(12f)
    private val titleH = Theme.dp(28f)
    private val toolBarH = Theme.dp(48f)
    private val topH = titleH + toolBarH
    private val timelineH = Theme.dp(96f)
    private val rightW = Theme.dp(132f)
    private val settingsH = Theme.dp(62f)

    private val titleRect = RectF()
    private val toolBarRect = RectF()
    private val leftToolsRect = RectF()
    private val rightRect = RectF()
    private val settingsRect = RectF()
    private val timelineRect = RectF()

    private val undoRect = RectF()
    private val redoRect = RectF()
    private val fitRect = RectF()

    private val sizeTrack = RectF()
    private val opacityTrack = RectF()
    private val rightOpacityTrack = RectF()
    private val brushChipRect = RectF()
    private val strokeChipRect = RectF()
    private val fillChipRect = RectF()
    private val pointsToggleRect = RectF()
    private val swatchPopupRect = RectF()
    private val swatchRects = mutableListOf<RectF>()

    private val finishRect = RectF()
    private val deleteRect = RectF()
    private val deselectRect = RectF()

    private val playRect = RectF()
    private val frameRects = mutableListOf<RectF>()

    private val topTools = listOf(
        Tool.PAN, Tool.PEN, Tool.PENCIL, Tool.BRUSH, Tool.MARKER,
        Tool.ERASER, Tool.LASSO, Tool.FILL, Tool.RECT, Tool.ELLIPSE,
        Tool.LINE, Tool.EYEDROPPER,
    )
    private val toolSlots = LinkedHashMap<Tool, RectF>()
    private val moreRect = RectF()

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

    private var landscape = false
    private var swatchOpen = false
    private var colorTarget = 0  // 0 = stroke, 1 = fill

    private var toolPaletteOpen = false
    private var brushLibraryOpen = false
    private var brushPresetIndex = 0
    private var brushCategory = "All"
    private var libOffset = 0
    private var timelineHint = false
    private var playing = false

    private var lastInsets = ""
    private var currentLeftInset = 0f
    private var currentTopInset = 0f

    // ------------------------------------------------------------------- input

    private enum class Press {
        NONE, UNDO, REDO, FIT, MORE, TOOL, DELETE, DESELECT, FINISH,
        PALETTE_TOOL, PALETTE_CLOSE, LIBRARY_CATEGORY, LIBRARY_PRESET,
        LIBRARY_CLOSE, LIB_PREV, LIB_NEXT, SIZE, OPACITY, RIGHT_OPACITY,
        LIB_SIZE, LIB_OPACITY, LIB_STABILIZER, LIB_PRESSURE,
        TOGGLE_SMOOTH, TOGGLE_SNAP, TOGGLE_TAPER, TOGGLE_FILL,
        BRUSH_CHIP, PLAY, FRAME, STROKE_CHIP, FILL_CHIP, POINTS_TOGGLE, SWATCH,
    }

    private var press = Press.NONE
    private var pressedTool: Tool? = null
    private var pressedIndex = -1
    private var draggingSize = false
    private var draggingOpacity = false
    private var draggingRightOpacity = false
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

        landscape = w > h
        val toolColumnW = Theme.dp(56f)
        val leftInset = if (landscape) toolColumnW else 0f
        currentLeftInset = leftInset
        currentTopInset = if (landscape) titleH else topH

        titleRect.set(0f, 0f, w, titleH)
        toolBarRect.set(0f, titleH, w, topH)
        leftToolsRect.set(0f, titleH, toolColumnW, h - timelineH)
        rightRect.set(w - rightW, currentTopInset, w, h - timelineH)
        settingsRect.set(leftInset, h - timelineH - settingsH, w - rightW, h - timelineH)
        timelineRect.set(0f, h - timelineH, w, h)

        val button = Theme.dp(30f)
        undoRect.set(Theme.dp(6f), Theme.dp(2f), Theme.dp(6f) + button, Theme.dp(2f) + button)
        redoRect.set(undoRect.right + Theme.dp(4f), undoRect.top,
            undoRect.right + Theme.dp(4f) + button, undoRect.bottom)
        fitRect.set(w - Theme.dp(6f) - button, undoRect.top,
            w - Theme.dp(6f), undoRect.bottom)

        sizeTrack.set(settingsRect.left + Theme.dp(64f), settingsRect.top + Theme.dp(18f),
            settingsRect.right - Theme.dp(18f), settingsRect.top + Theme.dp(24f))
        opacityTrack.set(settingsRect.left + Theme.dp(64f), settingsRect.top + Theme.dp(44f),
            settingsRect.right - Theme.dp(18f), settingsRect.top + Theme.dp(50f))

        rightOpacityTrack.set(rightRect.left + Theme.dp(12f), rightRect.top + Theme.dp(64f),
            rightRect.right - Theme.dp(12f), rightRect.top + Theme.dp(70f))
        brushChipRect.set(rightRect.left + Theme.dp(12f), rightRect.top + Theme.dp(78f),
            rightRect.right - Theme.dp(12f), rightRect.top + Theme.dp(108f))
        strokeChipRect.set(rightRect.left + Theme.dp(12f), rightRect.top + Theme.dp(112f),
            rightRect.right - Theme.dp(12f), rightRect.top + Theme.dp(138f))
        fillChipRect.set(rightRect.left + Theme.dp(12f), rightRect.top + Theme.dp(142f),
            rightRect.right - Theme.dp(12f), rightRect.top + Theme.dp(168f))
        pointsToggleRect.set(rightRect.left + Theme.dp(12f), rightRect.top + Theme.dp(172f),
            rightRect.right - Theme.dp(12f), rightRect.top + Theme.dp(198f))

        finishRect.set(settingsRect.right - Theme.dp(216f), settingsRect.top + Theme.dp(10f),
            settingsRect.right - Theme.dp(144f), settingsRect.top + Theme.dp(50f))
        deleteRect.set(settingsRect.right - Theme.dp(138f), settingsRect.top + Theme.dp(10f),
            settingsRect.right - Theme.dp(72f), settingsRect.top + Theme.dp(50f))
        deselectRect.set(settingsRect.right - Theme.dp(66f), settingsRect.top + Theme.dp(10f),
            settingsRect.right - Theme.dp(8f), settingsRect.top + Theme.dp(50f))

        playRect.set(Theme.dp(10f), timelineRect.top + Theme.dp(8f),
            Theme.dp(50f), timelineRect.top + Theme.dp(44f))

        frameRects.clear()
        val cellW = (w - Theme.dp(24f)) / 12f
        for (i in 0 until 12) {
            val left = Theme.dp(12f) + i * cellW
            frameRects.add(
                RectF(left, timelineRect.top + Theme.dp(52f),
                    left + cellW - Theme.dp(3f), timelineRect.top + Theme.dp(86f)),
            )
        }

        toolSlots.clear()
        if (landscape) {
            val all = Tool.values().toList()
            val cols = 2
            val rows = (all.size + cols - 1) / cols
            val cellW = toolColumnW / cols
            val cellH = minOf(Theme.dp(34f), leftToolsRect.height() / (rows + 1))
            all.forEachIndexed { index, tool ->
                val r = index / cols
                val c = index % cols
                val l = c * cellW
                val t = leftToolsRect.top + r * cellH
                toolSlots[tool] = RectF(l, t, l + cellW, t + cellH)
            }
            moreRect.set(0f, leftToolsRect.bottom - cellH, toolColumnW, leftToolsRect.bottom)
        } else {
            val cell = w / (topTools.size + 1)
            topTools.forEachIndexed { index, tool ->
                val left = cell * index
                toolSlots[tool] = RectF(left, toolBarRect.top, left + cell, toolBarRect.bottom)
            }
            moreRect.set(w - cell, toolBarRect.top, w, toolBarRect.bottom)
        }

        layoutSwatches()
        layoutPalette()
        layoutLibrary()
    }

    private fun layoutSwatches() {
        swatchRects.clear()
        if (!swatchOpen) return
        val pw = Theme.dp(180f)
        val ph = Theme.dp(64f)
        val anchor = if (colorTarget == 0) strokeChipRect.top else fillChipRect.top
        val left = rightRect.left - pw + Theme.dp(10f)
        swatchPopupRect.set(left, anchor, left + pw, anchor + ph)
        val cw = (pw - Theme.dp(20f)) / Theme.swatches.size
        Theme.swatches.forEachIndexed { index, _ ->
            val x = left + Theme.dp(10f) + index * cw
            swatchRects.add(
                RectF(x + Theme.dp(2f), anchor + Theme.dp(16f),
                    x + cw - Theme.dp(2f), anchor + Theme.dp(48f)),
            )
        }
    }

    private fun layoutPalette() {
        paletteSlots.clear()
        if (!toolPaletteOpen) return
        val w = width.toFloat()
        val available = settingsRect.top - topH - Theme.dp(20f)
        val cellH = Theme.dp(48f)
        val maxRows = maxOf(1, (available / cellH).toInt() - 1)
        val shown = Tool.values().toList().take(maxRows * 2)
        val cols = 2
        val pw = minOf(w - Theme.dp(24f), Theme.dp(360f))
        val rows = (shown.size + cols - 1) / cols
        val ph = Theme.dp(36f) + Theme.dp(12f) + cellH * rows + Theme.dp(10f)
        val left = Theme.dp(12f)
        val bottom = settingsRect.top - Theme.dp(10f)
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
        libraryRect.set(Theme.dp(10f), topH + Theme.dp(10f),
            w - Theme.dp(10f), settingsRect.top - Theme.dp(10f))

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

        val rowH = Theme.dp(54f)
        val maxRows = maxOf(1, ((listBottom - listTop) / rowH).toInt())
        val allVisible = BrushLibrary.visible(brushCategory)
        libOffset = libOffset.coerceIn(0, maxOf(0, allVisible.size - maxRows))
        allVisible.drop(libOffset).take(maxRows).forEachIndexed { index, _ ->
            val t = listTop + index * rowH
            libPresetRects.add(
                RectF(libraryRect.left + Theme.dp(104f), t,
                    libraryRect.right - Theme.dp(8f), t + rowH),
            )
        }

        val toggleNames = listOf("Smooth", "Snap", "Point ends", "Auto fill")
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
        val key = "$currentLeftInset:$currentTopInset:$rightW:${(timelineH + settingsH).toInt()}"
        if (key == lastInsets) return
        lastInsets = key
        onInsetsChanged?.invoke(currentLeftInset.toInt(), currentTopInset.toInt(),
            rightW.toInt(), (timelineH + settingsH).toInt())
    }

    private fun pushBrush() {
        onBrushChanged?.invoke(brushWidth, brushOpacity, brushColor)
    }

    private fun updateTuning(block: (BrushTuning) -> BrushTuning) {
        tuning = block(tuning)
        invalidate()
        onTuningChanged?.invoke(tuning)
    }

    private fun toggleAndClose(block: (BrushTuning) -> BrushTuning) {
        updateTuning(block)
        brushLibraryOpen = false
        invalidate()
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        layoutChrome()
        drawTitle(canvas)
        if (landscape) drawLeftTools(canvas) else drawToolBar(canvas)
        drawRightPanel(canvas)
        drawSettings(canvas)
        drawTimeline(canvas)
        if (swatchOpen) drawSwatches(canvas)
        if (toolPaletteOpen) drawToolPalette(canvas)
        if (brushLibraryOpen) drawBrushLibrary(canvas)
    }

    private fun drawTitle(canvas: Canvas) {
        fill.color = Theme.surface
        canvas.drawRect(titleRect, fill)
        fill.color = Theme.divider
        canvas.drawRect(0f, titleH - Theme.dp(0.5f), width.toFloat(), titleH, fill)

        Icons.draw(canvas, Icon.UNDO, undoRect.centerX(), undoRect.centerY(),
            Theme.dp(6.5f), Theme.icon, fill, stroke, path)
        Icons.draw(canvas, Icon.REDO, redoRect.centerX(), redoRect.centerY(),
            Theme.dp(6.5f), Theme.icon, fill, stroke, path)

        smallPaint.color = Theme.text
        canvas.drawText("Cosmos", redoRect.right + Theme.dp(8f), titleH - Theme.dp(8f), titlePaint)
        smallPaint.color = if (glStatus == 0) Theme.textDim else Theme.accent
        val label = if (glStatus == 0) "Vector · $strokeCount paths · 1080 × 1920"
                    else glStatusText(glStatus)
        canvas.drawText(label, redoRect.right + Theme.dp(62f), titleH - Theme.dp(8f), smallPaint)

        Icons.draw(canvas, Icon.FIT, fitRect.centerX(), fitRect.centerY(),
            Theme.dp(6.5f), Theme.icon, fill, stroke, path)
    }

    private fun drawToolBar(canvas: Canvas) {
        fill.color = Theme.elevated
        canvas.drawRect(toolBarRect, fill)

        val iconCy = toolBarRect.centerY()
        toolSlots.forEach { (tool, rect) ->
            val selected = tool == activeTool
            if (selected) {
                fill.color = Theme.accent
                canvas.drawRoundRect(rect.left + Theme.dp(2f), rect.top + Theme.dp(4f),
                    rect.right - Theme.dp(2f), rect.bottom - Theme.dp(4f),
                    Theme.dp(9f), Theme.dp(9f), fill)
            }
            Icons.draw(canvas, iconFor(tool), rect.centerX(), iconCy, Theme.dp(7f),
                if (selected) Color.WHITE else Theme.icon, fill, stroke, path)
        }
        Icons.draw(canvas, Icon.MORE, moreRect.centerX(), iconCy, Theme.dp(7f),
            if (toolPaletteOpen) Theme.accent else Theme.icon, fill, stroke, path)
    }

    private fun drawLeftTools(canvas: Canvas) {
        fill.color = Theme.elevated
        canvas.drawRect(leftToolsRect, fill)
        toolSlots.forEach { (tool, rect) ->
            val selected = tool == activeTool
            if (selected) {
                fill.color = Theme.accent
                canvas.drawRoundRect(rect.left + Theme.dp(2f), rect.top + Theme.dp(2f),
                    rect.right - Theme.dp(2f), rect.bottom - Theme.dp(2f),
                    Theme.dp(6f), Theme.dp(6f), fill)
            }
            Icons.draw(canvas, iconFor(tool), rect.centerX(), rect.centerY(),
                Theme.dp(5f), if (selected) Color.WHITE else Theme.icon, fill, stroke, path)
        }
        Icons.draw(canvas, Icon.MORE, moreRect.centerX(), moreRect.centerY(),
            Theme.dp(5f), if (toolPaletteOpen) Theme.accent else Theme.icon,
            fill, stroke, path)
    }

    private fun drawSwatches(canvas: Canvas) {
        fill.color = Theme.elevatedHigh
        canvas.drawRoundRect(swatchPopupRect, Theme.dp(10f), Theme.dp(10f), fill)
        val current = if (colorTarget == 0) strokeColor else fillColor
        swatchRects.forEachIndexed { index, rect ->
            fill.color = Theme.swatches[index]
            canvas.drawRoundRect(rect, Theme.dp(5f), Theme.dp(5f), fill)
            if (Theme.swatches[index] == current) {
                stroke.color = Theme.accent
                stroke.strokeWidth = Theme.dp(2f)
                canvas.drawRoundRect(rect, Theme.dp(5f), Theme.dp(5f), stroke)
                stroke.strokeWidth = Theme.dp(1.7f)
            }
        }
    }

    private fun drawRightPanel(canvas: Canvas) {
        fill.color = Theme.elevated
        canvas.drawRect(rightRect, fill)
        fill.color = Theme.divider
        canvas.drawRect(rightRect.left, rightRect.top, rightRect.right,
            rightRect.top + Theme.dp(0.5f), fill)

        smallPaint.color = Theme.text
        canvas.drawText("Layers", rightRect.left + Theme.dp(10f),
            rightRect.top + Theme.dp(22f), titlePaint)

        val layerRect = RectF(rightRect.left + Theme.dp(6f), rightRect.top + Theme.dp(34f),
            rightRect.right - Theme.dp(6f), rightRect.top + Theme.dp(76f))
        fill.color = Theme.elevatedHigh
        canvas.drawRoundRect(layerRect, Theme.dp(8f), Theme.dp(8f), fill)
        fill.color = Theme.accent
        canvas.drawRoundRect(layerRect.left, layerRect.top, layerRect.left + Theme.dp(4f),
            layerRect.bottom, Theme.dp(2f), Theme.dp(2f), fill)
        smallPaint.color = Theme.text
        canvas.drawText("Layer 1", layerRect.left + Theme.dp(12f),
            layerRect.centerY() + Theme.dp(3f), smallPaint)
        Icons.draw(canvas, Icon.LAYERS, layerRect.right - Theme.dp(26f), layerRect.centerY(),
            Theme.dp(5f), Theme.iconDim, fill, stroke, path)

        smallPaint.color = Theme.textDim
        canvas.drawText("Opacity", rightRect.left + Theme.dp(10f),
            rightRect.top + Theme.dp(60f), smallPaint)
        drawSlider(canvas, "", rightOpacityTrack, (brushOpacity - 0.05f) / 0.95f,
            "${(brushOpacity * 100).toInt()}%")

        fill.color = Theme.accentSoft
        canvas.drawRoundRect(brushChipRect, Theme.dp(9f), Theme.dp(9f), fill)
        stroke.color = Theme.accent
        canvas.drawRoundRect(brushChipRect, Theme.dp(9f), Theme.dp(9f), stroke)
        Icons.draw(canvas, Icon.BRUSH, brushChipRect.left + Theme.dp(18f),
            brushChipRect.centerY(), Theme.dp(7f), Theme.accent, fill, stroke, path)
        smallPaint.color = Theme.text
        canvas.drawText("Brush", brushChipRect.left + Theme.dp(32f),
            brushChipRect.centerY() + Theme.dp(3.5f), smallPaint)

        drawColourChip(canvas, strokeChipRect, strokeColor, "Stroke")
        drawColourChip(canvas, fillChipRect, fillColor, "Fill")

        fill.color = if (showPoints) Theme.accent else Theme.elevatedHigh
        canvas.drawRoundRect(pointsToggleRect, Theme.dp(9f), Theme.dp(9f), fill)
        smallPaint.color = if (showPoints) Color.WHITE else Theme.textDim
        smallPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("Points", pointsToggleRect.centerX(),
            pointsToggleRect.centerY() + Theme.dp(3.5f), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
        smallPaint.color = Theme.textDim
    }

    private fun drawColourChip(canvas: Canvas, rect: RectF, color: Int, label: String) {
        fill.color = color
        canvas.drawRoundRect(rect, Theme.dp(8f), Theme.dp(8f), fill)
        stroke.color = Theme.divider
        canvas.drawRoundRect(rect, Theme.dp(8f), Theme.dp(8f), stroke)
        smallPaint.color = if (color == Color.WHITE || color == Color.parseColor("#FFD23F"))
            Color.parseColor("#222228") else Color.WHITE
        smallPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(label, rect.centerX(), rect.centerY() + Theme.dp(3.5f), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawSettings(canvas: Canvas) {
        fill.color = Theme.elevated
        canvas.drawRect(settingsRect, fill)
        fill.color = Theme.divider
        canvas.drawRect(settingsRect.left, settingsRect.top, settingsRect.right,
            settingsRect.top + Theme.dp(0.5f), fill)

        if (selectionCount > 0 || penPathOpen) {
            smallPaint.color = Theme.text
            val label = if (penPathOpen) "Path in progress" else "$selectionCount selected"
            canvas.drawText(label, pad, settingsRect.centerY() + Theme.dp(3.5f), smallPaint)
            if (penPathOpen) drawAction(canvas, finishRect, "Finish", Theme.selection)
            drawAction(canvas, deleteRect, "Delete", Theme.accent)
            drawAction(canvas, deselectRect, "Done", Theme.elevatedHigh, Theme.iconDim)
            smallPaint.color = Theme.textDim
            return
        }

        drawSlider(canvas, "Size", sizeTrack, (brushWidth - 1f) / 119f,
            brushWidth.toInt().toString())
        drawSlider(canvas, "Opacity", opacityTrack, (brushOpacity - 0.05f) / 0.95f,
            "${(brushOpacity * 100).toInt()}%")
    }

    private fun drawTimeline(canvas: Canvas) {
        fill.color = Theme.surface
        canvas.drawRect(timelineRect, fill)
        fill.color = Theme.divider
        canvas.drawRect(timelineRect.left, timelineRect.top, timelineRect.right,
            timelineRect.top + Theme.dp(0.5f), fill)

        fill.color = Theme.elevatedHigh
        canvas.drawRoundRect(playRect, Theme.dp(8f), Theme.dp(8f), fill)
        path.reset()
        if (playing) {
            path.moveTo(playRect.centerX() - Theme.dp(4f), playRect.centerY() - Theme.dp(6f))
            path.lineTo(playRect.centerX() - Theme.dp(4f), playRect.centerY() + Theme.dp(6f))
            path.lineTo(playRect.centerX() + Theme.dp(4f), playRect.centerY())
        } else {
            path.moveTo(playRect.centerX() - Theme.dp(3f), playRect.centerY() - Theme.dp(6f))
            path.lineTo(playRect.centerX() + Theme.dp(6f), playRect.centerY())
            path.lineTo(playRect.centerX() - Theme.dp(3f), playRect.centerY() + Theme.dp(6f))
        }
        path.close()
        fill.color = Theme.accent
        canvas.drawPath(path, fill)

        smallPaint.color = Theme.text
        canvas.drawText("Frame 1 / 1", playRect.right + Theme.dp(12f),
            timelineRect.top + Theme.dp(22f), smallPaint)
        smallPaint.color = Theme.textDim
        canvas.drawText(if (timelineHint) "Timeline arrives in Phase 4" else "12 fps",
            playRect.right + Theme.dp(12f), timelineRect.top + Theme.dp(38f), smallPaint)

        frameRects.forEachIndexed { index, rect ->
            fill.color = if (index == 0) Theme.accent else Theme.elevatedHigh
            canvas.drawRoundRect(rect, Theme.dp(5f), Theme.dp(5f), fill)
            stroke.color = if (index == 0) Theme.accent else Theme.iconDim
            canvas.drawRoundRect(rect, Theme.dp(5f), Theme.dp(5f), stroke)
        }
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
            if (BrushLibrary.presets.indexOf(preset) == brushPresetIndex) {
                fill.color = Theme.accentSoft
                canvas.drawRoundRect(rect, Theme.dp(8f), Theme.dp(8f), fill)
            }
            presetPaint.color = if (BrushLibrary.presets.indexOf(preset) == brushPresetIndex)
                Theme.accent else Color.WHITE
            presetPaint.strokeWidth = preset.width.coerceIn(1f, Theme.dp(12f))
            path.reset()
            val y = rect.centerY()
            path.moveTo(rect.left + Theme.dp(12f), y)
            path.cubicTo(rect.left + rect.width() * 0.35f, y - Theme.dp(12f),
                rect.left + rect.width() * 0.65f, y + Theme.dp(12f),
                rect.right - Theme.dp(12f), y)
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
                "Auto fill" -> tuning.fill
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

    private fun drawAction(canvas: Canvas, rect: RectF, label: String,
                           bg: Int, textColor: Int = Color.WHITE) {
        fill.color = bg
        canvas.drawRoundRect(rect, Theme.dp(9f), Theme.dp(9f), fill)
        smallPaint.color = textColor
        smallPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(label, rect.centerX(), rect.centerY() + Theme.dp(3.5f), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawSlider(canvas: Canvas, label: String, track: RectF, t: Float, value: String) {
        val clamped = t.coerceIn(0f, 1f)
        smallPaint.color = Theme.textDim
        smallPaint.textAlign = Paint.Align.LEFT
        if (label.isNotEmpty()) {
            canvas.drawText(label, pad, track.centerY() + Theme.dp(3.5f), smallPaint)
        }
        fill.color = Theme.track
        canvas.drawRoundRect(track, track.height() / 2f, track.height() / 2f, fill)
        val knobX = track.left + track.width() * clamped
        fill.color = Theme.accent
        canvas.drawRoundRect(track.left, track.top, knobX, track.bottom,
            track.height() / 2f, track.height() / 2f, fill)
        canvas.drawCircle(knobX, track.centerY(), Theme.dp(7f), fill)
        smallPaint.color = Theme.icon
        smallPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(value, track.right - Theme.dp(6f), track.centerY() + Theme.dp(3.5f), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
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
                if (swatchOpen) return swatchDown(x, y)
                if (brushLibraryOpen) return libraryDown(x, y)
                if (toolPaletteOpen) return paletteDown(x, y)

                if (titleRect.contains(x, y)) {
                    when {
                        undoRect.contains(x, y) -> { press = Press.UNDO; return true }
                        redoRect.contains(x, y) -> { press = Press.REDO; return true }
                        fitRect.contains(x, y) -> { press = Press.FIT; return true }
                    }
                    return true
                }

                if (toolBarRect.contains(x, y) || leftToolsRect.contains(x, y)) {
                    toolSlots.forEach { (tool, rect) ->
                        if (rect.contains(x, y)) {
                            press = Press.TOOL
                            pressedTool = tool
                            return@forEach
                        }
                    }
                    if (press == Press.NONE && moreRect.contains(x, y)) {
                        press = Press.MORE
                    }
                    return true
                }

                if (rightRect.contains(x, y)) {
                    when {
                        strokeChipRect.contains(x, y) -> {
                            colorTarget = 0
                            swatchOpen = true
                            layoutChrome()
                            invalidate()
                            return true
                        }
                        fillChipRect.contains(x, y) -> {
                            colorTarget = 1
                            swatchOpen = true
                            layoutChrome()
                            invalidate()
                            return true
                        }
                        pointsToggleRect.contains(x, y) -> { press = Press.POINTS_TOGGLE; return true }
                        brushChipRect.contains(x, y) -> { press = Press.BRUSH_CHIP; return true }
                        sliderHit(rightOpacityTrack, x, y) -> {
                            draggingRightOpacity = true
                            applyRightOpacity(x)
                            return true
                        }
                    }
                    return true
                }

                if (settingsRect.contains(x, y)) {
                    if (selectionCount > 0 || penPathOpen) {
                        when {
                            penPathOpen && finishRect.contains(x, y) -> { press = Press.FINISH }
                            deleteRect.contains(x, y) -> { press = Press.DELETE }
                            deselectRect.contains(x, y) -> { press = Press.DESELECT }
                        }
                    } else {
                        if (sliderHit(sizeTrack, x, y)) {
                            draggingSize = true
                            applySize(x)
                        } else if (sliderHit(opacityTrack, x, y)) {
                            draggingOpacity = true
                            applyOpacity(x)
                        }
                    }
                    return true
                }

                if (timelineRect.contains(x, y)) {
                    if (playRect.contains(x, y)) {
                        press = Press.PLAY
                    } else if (frameRects.any { it.contains(x, y) }) {
                        timelineHint = true
                        press = Press.FRAME
                        invalidate()
                    }
                    return true
                }

                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (draggingSize) { applySize(x); return true }
                if (draggingOpacity) { applyOpacity(x); return true }
                if (draggingRightOpacity) { applyRightOpacity(x); return true }
                if (draggingLibSize) { applyLibSize(x); return true }
                if (draggingLibOpacity) { applyLibOpacity(x); return true }
                if (draggingLibStabilizer) { applyStabilizer(x); return true }
                if (draggingLibPressure) { applyPressure(x); return true }
                return press != Press.NONE
            }

            MotionEvent.ACTION_UP -> {
                if (draggingSize || draggingOpacity || draggingRightOpacity ||
                    draggingLibSize || draggingLibOpacity ||
                    draggingLibStabilizer || draggingLibPressure
                ) {
                    draggingSize = false
                    draggingOpacity = false
                    draggingRightOpacity = false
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
                    Press.POINTS_TOGGLE -> setShowPointsValue(!showPoints)
                    Press.SWATCH -> {
                        Theme.swatches.getOrNull(pressedIndex)?.let {
                            if (colorTarget == 0) setStrokeColor(it) else setFillColorValue(it)
                        }
                        swatchOpen = false
                        invalidate()
                    }
                    Press.BRUSH_CHIP -> {
                        brushLibraryOpen = true
                        layoutChrome()
                        invalidate()
                    }
                    Press.PLAY -> {
                        playing = !playing
                        invalidate()
                    }
                    Press.FRAME -> Unit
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
                    Press.SIZE, Press.OPACITY, Press.RIGHT_OPACITY,
                    Press.LIB_SIZE, Press.LIB_OPACITY,
                    Press.LIB_STABILIZER, Press.LIB_PRESSURE,
                    Press.STROKE_CHIP, Press.FILL_CHIP, Press.NONE -> Unit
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
                draggingRightOpacity = false
                draggingLibSize = false
                draggingLibOpacity = false
                draggingLibStabilizer = false
                draggingLibPressure = false
                return true
            }
        }
        return false
    }

    private fun swatchDown(x: Float, y: Float): Boolean {
        if (!swatchPopupRect.contains(x, y)) {
            swatchOpen = false
            invalidate()
            return true
        }
        swatchRects.forEachIndexed { index, rect ->
            if (rect.contains(x, y)) {
                press = Press.SWATCH
                pressedIndex = index
                return@forEachIndexed
            }
        }
        return true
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
                return@forEachIndexed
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
                return@forEachIndexed
            }
        }
        libPresetRects.forEachIndexed { index, rect ->
            if (rect.contains(x, y)) {
                press = Press.LIBRARY_PRESET
                pressedIndex = index
                return@forEachIndexed
            }
        }
        toggleRects.forEach { (name, rect) ->
            if (rect.contains(x, y)) {
                press = when (name) {
                    "Smooth" -> Press.TOGGLE_SMOOTH
                    "Snap" -> Press.TOGGLE_SNAP
                    "Point ends" -> Press.TOGGLE_TAPER
                    "Auto fill" -> Press.TOGGLE_FILL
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
        if (realIndex >= 0) applyPreset(realIndex)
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

    private fun applyRightOpacity(x: Float) {
        val t = ((x - rightOpacityTrack.left) / rightOpacityTrack.width()).coerceIn(0f, 1f)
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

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
 * Moho-style workspace, locked to landscape.
 *
 *   left grouped toolbar | tool options | canvas | Style + Layers | timeline
 *
 * Draw tools are grouped: one expandable Freehand button replaces the old
 * pencil/brush/marker row, and one expandable Shape button opens rectangle /
 * oval / line. Retained and event-driven; only the chrome area consumes touch.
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

    var strokeEnabled: Boolean = true
        private set

    var orbitMode: Boolean = false
        private set

    var frameCount: Int = 1
        private set
    var currentFrame: Int = 0
        private set

    var onToolChanged: ((Tool) -> Unit)? = null
    var onBrushChanged: ((Float, Float, Int) -> Unit)? = null
    var onBrushStyleChanged: ((Float, Float) -> Unit)? = null
    var onTuningChanged: ((BrushTuning) -> Unit)? = null
    var onStrokeColorChanged: ((Int) -> Unit)? = null
    var onFillColorChanged: ((Int) -> Unit)? = null
    var onShowPointsChanged: ((Boolean) -> Unit)? = null
    var onStrokeEnabledChanged: ((Boolean) -> Unit)? = null
    var onTransformModeChanged: ((Int) -> Unit)? = null
    var onOrbitModeChanged: ((Boolean) -> Unit)? = null
    var onLayerZChanged: ((Float) -> Unit)? = null
    var onReset3D: (() -> Unit)? = null
    var onAddFrame: ((Boolean) -> Unit)? = null
    var onDeleteFrame: (() -> Unit)? = null
    var onSetFrame: ((Int) -> Unit)? = null
    var onExportGif: (() -> Unit)? = null
    var onPlayChanged: ((Boolean) -> Unit)? = null
    var onClear: (() -> Unit)? = null
    var onUndo: (() -> Unit)? = null
    var onRedo: (() -> Unit)? = null
    var onFit: (() -> Unit)? = null
    var onDeleteSelection: (() -> Unit)? = null
    var onDeselect: (() -> Unit)? = null
    var onFinishPath: (() -> Unit)? = null
    var onInsetsChanged: ((Int, Int, Int, Int) -> Unit)? = null

    fun selectTool(tool: Tool) {
        if (activeTool == tool) return
        activeTool = tool
        if (tool.hasSize) brushWidth = tool.defaultWidth
        flyout = Flyout.NONE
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

    fun setStrokeEnabledValue(on: Boolean) {
        strokeEnabled = on
        invalidate()
        onStrokeEnabledChanged?.invoke(on)
    }

    private fun applyStyleWidth(x: Float) {
        brushWidth = 1f + (((x - styleWidthTrack.left) / styleWidthTrack.width())
            .coerceIn(0f, 1f)) * 119f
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
        flyout = Flyout.NONE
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

    fun setFrameInfo(count: Int, current: Int) {
        if (frameCount == count && currentFrame == current) return
        frameCount = count
        currentFrame = current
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
        strokeWidth = Theme.dp(1.5f)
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
        textSize = Theme.dp(9f)
    }
    private val tinyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.textDim
        textSize = Theme.dp(7.5f)
        textAlign = Paint.Align.CENTER
    }
    private val path = Path()

    // ------------------------------------------------------------------ layout

    private val titleH = Theme.dp(28f)
    private val optionsH = Theme.dp(48f)
    private val toolW = Theme.dp(72f)
    private val rightW = Theme.dp(132f)
    private val timelineH = Theme.dp(96f)
    private val topH = titleH + optionsH

    private val titleRect = RectF()
    private val optionsRect = RectF()
    private val toolRect = RectF()
    private val rightRect = RectF()
    private val timelineRect = RectF()

    private val undoRect = RectF()
    private val redoRect = RectF()
    private val fitRect = RectF()
    private val resetRect = RectF()

    private val optionSizeTrack = RectF()
    private val optionOpacityTrack = RectF()
    private val optionSteadyTrack = RectF()

    private val layerRect = RectF()
    private val rightOpacityTrack = RectF()
    private val brushChipRect = RectF()
    private val strokeChipRect = RectF()
    private val fillChipRect = RectF()
    private val pointsToggleRect = RectF()

    private val finishRect = RectF()
    private val deleteRect = RectF()
    private val deselectRect = RectF()

    private val playbackRects = mutableListOf<RectF>()
    private val frameAddRect = RectF()
    private val frameDupRect = RectF()
    private val frameDelRect = RectF()
    private val exportRect = RectF()
    private val rulerRects = mutableListOf<RectF>()

    // Left grouped toolbar: direct buttons.
    private val toolButtons = LinkedHashMap<String, RectF>()
    private val groupLabels = mutableListOf<Pair<String, RectF>>()
    private var freehandRect = RectF()
    private var shapeRect = RectF()

    private enum class Flyout { NONE, FREEHAND, SHAPE }
    private var flyout = Flyout.NONE
    private val flyoutRect = RectF()
    private val flyoutRows = mutableListOf<Pair<String, RectF>>()

    private var brushLibraryOpen = false
    private var swatchOpen = false
    private var colorTarget = 0
    private var brushPresetIndex = 0
    private var brushCategory = "All"
    private var libOffset = 0
    private var timelineHint = false
    var playing: Boolean = false
        private set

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

    private val swatchPopupRect = RectF()
    private val swatchRects = mutableListOf<RectF>()

    // Style panel (top-right) and Layers panel (below it).
    private val styleFillCheck = RectF()
    private val styleStrokeCheck = RectF()
    private val styleFillSwatch = RectF()
    private val styleStrokeSwatch = RectF()
    private val styleWidthTrack = RectF()
    private val styleSwatchRects = mutableListOf<RectF>()
    private val styleBrushButton = RectF()
    private val styleResetButton = RectF()
    private val layersSearchRect = RectF()
    private val layerRowRect = RectF()
    private val layerEyeRect = RectF()
    private val layerLockRect = RectF()

    // Tool options bar checkboxes and shape shortcuts.
    private val optionAutoFillCheck = RectF()
    private val optionAutoStrokeCheck = RectF()
    private val optionShapeRects = mutableListOf<RectF>()

    private var lastInsets = ""

    // ------------------------------------------------------------------- input

    private enum class Press {
        NONE, UNDO, REDO, FIT, RESET, TOOL, FREEHAND, SHAPE, FLYOUT,
        DELETE, DESELECT, FINISH, BRUSH_CHIP, STROKE_CHIP, FILL_CHIP,
        POINTS_TOGGLE, SWATCH, PLAY, TIMELINE,
        OPTION_SIZE, OPTION_OPACITY, OPTION_STEADY, RIGHT_OPACITY,
        LIBRARY_CATEGORY, LIBRARY_PRESET, LIBRARY_CLOSE, LIB_PREV, LIB_NEXT,
        LIB_SIZE, LIB_OPACITY, LIB_STABILIZER, LIB_PRESSURE,
        TOGGLE_SMOOTH, TOGGLE_SNAP, TOGGLE_TAPER, TOGGLE_FILL,
        STYLE_FILL_CHECK, STYLE_STROKE_CHECK, STYLE_FILL_SWATCH,
        STYLE_STROKE_SWATCH, STYLE_WIDTH, STYLE_SWATCH, STYLE_BRUSH,
        STYLE_RESET, LAYER_ROW, OPTION_AUTO_FILL, OPTION_AUTO_STROKE,
        OPTION_SHAPE, TOOL_TRANSFORM, TOOL_SCALE, TOOL_ROTATE,
        ORBIT, Z_PLUS, Z_MINUS, FRONT, FRAME_ADD, FRAME_DUP, FRAME_DEL,
        EXPORT_GIF, FRAME_CELL,
    }

    private var press = Press.NONE
    private var pressedTool: Tool? = null
    private var pressedIndex = -1
    private var draggingOptionSize = false
    private var draggingOptionOpacity = false
    private var draggingOptionSteady = false
    private var draggingRightOpacity = false
    private var draggingStyleWidth = false
    private var draggingLibSize = false
    private var draggingLibOpacity = false
    private var draggingLibStabilizer = false
    private var draggingLibPressure = false

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutChrome()
    }

    private fun layoutChrome() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        titleRect.set(0f, 0f, w, titleH)
        optionsRect.set(toolW, titleH, w - rightW, topH)
        toolRect.set(0f, titleH, toolW, h - timelineH)
        rightRect.set(w - rightW, titleH, w, h - timelineH)
        timelineRect.set(0f, h - timelineH, w, h)

        val button = Theme.dp(26f)
        undoRect.set(Theme.dp(6f), Theme.dp(1f), Theme.dp(6f) + button, Theme.dp(1f) + button)
        redoRect.set(undoRect.right + Theme.dp(3f), undoRect.top,
            undoRect.right + Theme.dp(3f) + button, undoRect.bottom)
        fitRect.set(w - Theme.dp(6f) - button, undoRect.top, w - Theme.dp(6f), undoRect.bottom)
        resetRect.set(optionsRect.right - Theme.dp(62f), optionsRect.top + Theme.dp(6f),
            optionsRect.right - Theme.dp(8f), optionsRect.bottom - Theme.dp(6f))
        optionAutoFillCheck.set(optionsRect.left + Theme.dp(6f), optionsRect.top + Theme.dp(5f),
            optionsRect.left + Theme.dp(18f), optionsRect.top + Theme.dp(17f))
        optionAutoStrokeCheck.set(optionsRect.left + Theme.dp(6f), optionsRect.top + Theme.dp(27f),
            optionsRect.left + Theme.dp(18f), optionsRect.top + Theme.dp(39f))
        optionShapeRects.clear()
        val shapeNames = listOf(Tool.RECT, Tool.ELLIPSE, Tool.LINE, Tool.PEN)
        shapeNames.forEachIndexed { i, _ ->
            val l = optionsRect.left + Theme.dp(92f) + i * Theme.dp(28f)
            optionShapeRects.add(RectF(l, optionsRect.top + Theme.dp(7f),
                l + Theme.dp(24f), optionsRect.top + Theme.dp(41f)))
        }

        optionSizeTrack.set(optionsRect.left + Theme.dp(70f), optionsRect.top + Theme.dp(10f),
            resetRect.left - Theme.dp(12f), optionsRect.top + Theme.dp(16f))
        optionOpacityTrack.set(optionsRect.left + Theme.dp(70f), optionsRect.top + Theme.dp(26f),
            resetRect.left - Theme.dp(12f), optionsRect.top + Theme.dp(32f))
        optionSteadyTrack.set(optionsRect.left + Theme.dp(70f), optionsRect.top + Theme.dp(40f),
            resetRect.left - Theme.dp(12f), optionsRect.top + Theme.dp(44f))

        // Style panel: Fill / Stroke checkboxes + swatches + Width.
        styleFillCheck.set(rightRect.left + Theme.dp(8f), rightRect.top + Theme.dp(20f),
            rightRect.left + Theme.dp(20f), rightRect.top + Theme.dp(32f))
        styleFillSwatch.set(rightRect.left + Theme.dp(30f), rightRect.top + Theme.dp(19f),
            rightRect.left + Theme.dp(50f), rightRect.top + Theme.dp(33f))
        styleStrokeCheck.set(rightRect.left + Theme.dp(8f), rightRect.top + Theme.dp(38f),
            rightRect.left + Theme.dp(20f), rightRect.top + Theme.dp(50f))
        styleStrokeSwatch.set(rightRect.left + Theme.dp(30f), rightRect.top + Theme.dp(37f),
            rightRect.left + Theme.dp(50f), rightRect.top + Theme.dp(51f))
        styleWidthTrack.set(rightRect.left + Theme.dp(8f), rightRect.top + Theme.dp(66f),
            rightRect.right - Theme.dp(10f), rightRect.top + Theme.dp(72f))

        styleSwatchRects.clear()
        val sw = Theme.dp(26f)
        val sh = Theme.dp(10f)
        Theme.swatches.forEachIndexed { index, _ ->
            val c = index % 4
            val r = index / 4
            val x = rightRect.left + Theme.dp(8f) + c * sw
            val y = rightRect.top + Theme.dp(86f) + r * (sh + Theme.dp(3f))
            styleSwatchRects.add(RectF(x, y, x + sw - Theme.dp(3f), y + sh))
        }
        styleBrushButton.set(rightRect.left + Theme.dp(8f), rightRect.top + Theme.dp(112f),
            rightRect.right - Theme.dp(8f), rightRect.top + Theme.dp(130f))
        styleResetButton.set(rightRect.left + Theme.dp(8f), rightRect.top + Theme.dp(132f),
            rightRect.right - Theme.dp(8f), rightRect.top + Theme.dp(146f))

        // Layers panel below Style.
        layersSearchRect.set(rightRect.left + Theme.dp(8f), rightRect.top + Theme.dp(160f),
            rightRect.right - Theme.dp(8f), rightRect.top + Theme.dp(176f))
        layerRowRect.set(rightRect.left + Theme.dp(6f), rightRect.top + Theme.dp(180f),
            rightRect.right - Theme.dp(6f), rightRect.top + Theme.dp(208f))
        layerEyeRect.set(layerRowRect.right - Theme.dp(38f), layerRowRect.centerY() - Theme.dp(6f),
            layerRowRect.right - Theme.dp(24f), layerRowRect.centerY() + Theme.dp(6f))
        layerLockRect.set(layerRowRect.right - Theme.dp(20f), layerRowRect.centerY() - Theme.dp(6f),
            layerRowRect.right - Theme.dp(8f), layerRowRect.centerY() + Theme.dp(6f))

        val panelBottom = h - timelineH
        finishRect.set(optionsRect.right - Theme.dp(210f), optionsRect.top + Theme.dp(8f),
            optionsRect.right - Theme.dp(140f), optionsRect.bottom - Theme.dp(8f))
        deleteRect.set(optionsRect.right - Theme.dp(136f), optionsRect.top + Theme.dp(8f),
            optionsRect.right - Theme.dp(72f), optionsRect.bottom - Theme.dp(8f))
        deselectRect.set(optionsRect.right - Theme.dp(68f), optionsRect.top + Theme.dp(8f),
            optionsRect.right - Theme.dp(8f), optionsRect.bottom - Theme.dp(8f))

        playbackRects.clear()
        val pbSize = Theme.dp(26f)
        for (i in 0 until 5) {
            val l = Theme.dp(8f) + i * (pbSize + Theme.dp(2f))
            playbackRects.add(RectF(l, timelineRect.top + Theme.dp(26f), l + pbSize,
                timelineRect.top + Theme.dp(26f) + pbSize))
        }
        val bw = Theme.dp(38f)
        val bx = w - Theme.dp(8f) - bw * 4
        frameAddRect.set(bx, timelineRect.top + Theme.dp(26f), bx + bw, timelineRect.top + Theme.dp(50f))
        frameDupRect.set(bx + bw, frameAddRect.top, bx + bw * 2, frameAddRect.bottom)
        frameDelRect.set(bx + bw * 2, frameAddRect.top, bx + bw * 3, frameAddRect.bottom)
        exportRect.set(bx + bw * 3, frameAddRect.top, bx + bw * 4, frameAddRect.bottom)

        rulerRects.clear()
        val rulerW = (w - Theme.dp(20f)) / 24f
        for (i in 0 until 24) {
            val l = Theme.dp(10f) + i * rulerW
            rulerRects.add(RectF(l, timelineRect.top + Theme.dp(58f),
                l + rulerW - Theme.dp(1f), timelineRect.top + Theme.dp(74f)))
        }

        // Left grouped toolbar with Moho-style group labels.
        toolButtons.clear()
        groupLabels.clear()
        val cell = toolW / 2f
        val groups = listOf(
            "Draw" to listOf(
                "edit", "point", "freehand", "eraser", "shape",
                "transform", "scale", "rotate", "curvature",
            ),
            "Fill" to listOf("fill", "eyedropper", "lasso"),
            "Camera" to listOf("orbit", "zplus", "zminus", "front"),
            "Workspace" to listOf("pan", "fit", "points"),
        )
        val labelH = Theme.dp(9f)
        val totalRows = groups.sumOf { (_, names) -> (names.size + 1) / 2 }
        val available = panelBottom - titleH - groups.size * labelH
        val rowH = minOf(Theme.dp(30f), available / maxOf(1, totalRows))
        var y = titleH
        groups.forEach { (label, names) ->
            groupLabels.add(label to RectF(0f, y, toolW, y + labelH))
            y += labelH
            names.chunked(2).forEach { row ->
                row.forEachIndexed { c, name ->
                    val left = c * cell
                    toolButtons[name] = RectF(left, y, left + cell, y + rowH)
                }
                y += rowH
            }
        }
        freehandRect = toolButtons["freehand"] ?: RectF()
        shapeRect = toolButtons["shape"] ?: RectF()

        layoutFlyout()
        layoutSwatches()
        layoutLibrary()

        val key = "$toolW:$topH:$rightW:$timelineH"
        if (key != lastInsets) {
            lastInsets = key
            onInsetsChanged?.invoke(toolW.toInt(), topH.toInt(), rightW.toInt(),
                timelineH.toInt())
        }
    }

    private fun layoutFlyout() {
        flyoutRows.clear()
        if (flyout == Flyout.NONE) return
        val entries = if (flyout == Flyout.FREEHAND) {
            listOf("Pencil" to Tool.PENCIL, "Brush" to Tool.BRUSH, "Marker" to Tool.MARKER)
        } else {
            listOf("Rectangle" to Tool.RECT, "Ellipse" to Tool.ELLIPSE, "Line" to Tool.LINE)
        }
        val rowH = Theme.dp(36f)
        val ph = Theme.dp(12f) + rowH * entries.size + Theme.dp(8f)
        val anchor = if (flyout == Flyout.FREEHAND) freehandRect else shapeRect
        val left = toolW
        val top = (anchor.top - Theme.dp(20f)).coerceIn(titleH, height - timelineH - ph - Theme.dp(4f))
        flyoutRect.set(left, top, left + Theme.dp(132f), top + ph)
        entries.forEachIndexed { index, entry ->
            flyoutRows.add(entry.first to RectF(
                flyoutRect.left + Theme.dp(6f), flyoutRect.top + Theme.dp(6f) + index * rowH,
                flyoutRect.right - Theme.dp(6f), flyoutRect.top + Theme.dp(6f) + (index + 1) * rowH,
            ))
        }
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
            swatchRects.add(RectF(x + Theme.dp(2f), anchor + Theme.dp(16f),
                x + cw - Theme.dp(2f), anchor + Theme.dp(48f)))
        }
    }

    private fun layoutLibrary() {
        libCategoryRects.clear()
        libPresetRects.clear()
        if (!brushLibraryOpen) return
        val w = width.toFloat()
        libraryRect.set(toolW + Theme.dp(8f), titleH + Theme.dp(6f),
            w - rightW - Theme.dp(8f), height - timelineH - Theme.dp(6f))
        val headerH = Theme.dp(40f)
        val sliderH = Theme.dp(140f)
        val toggleH = Theme.dp(34f)
        libraryCloseRect.set(libraryRect.right - Theme.dp(40f), libraryRect.top + Theme.dp(2f),
            libraryRect.right - Theme.dp(4f), libraryRect.top + Theme.dp(34f))
        libPrevRect.set(libraryRect.right - Theme.dp(132f), libraryRect.top + Theme.dp(2f),
            libraryRect.right - Theme.dp(96f), libraryRect.top + Theme.dp(34f))
        libNextRect.set(libraryRect.right - Theme.dp(92f), libraryRect.top + Theme.dp(2f),
            libraryRect.right - Theme.dp(56f), libraryRect.top + Theme.dp(34f))

        val listTop = libraryRect.top + headerH
        val listBottom = libraryRect.bottom - sliderH - toggleH
        BrushLibrary.categories.forEachIndexed { index, category ->
            val t = listTop + index * Theme.dp(38f)
            libCategoryRects.add(category to RectF(libraryRect.left + Theme.dp(8f), t,
                libraryRect.left + Theme.dp(90f), t + Theme.dp(34f)))
        }
        val rowH = Theme.dp(46f)
        val maxRows = maxOf(1, ((listBottom - listTop) / rowH).toInt())
        val allVisible = BrushLibrary.visible(brushCategory)
        libOffset = libOffset.coerceIn(0, maxOf(0, allVisible.size - maxRows))
        allVisible.drop(libOffset).take(maxRows).forEachIndexed { index, _ ->
            val t = listTop + index * rowH
            libPresetRects.add(RectF(libraryRect.left + Theme.dp(98f), t,
                libraryRect.right - Theme.dp(8f), t + rowH))
        }

        val toggleNames = listOf("Smooth", "Snap", "Point ends", "Auto fill")
        toggleRects.clear()
        val toggleW = (libraryRect.width() - Theme.dp(20f)) / toggleNames.size
        toggleNames.forEachIndexed { index, name ->
            val left = libraryRect.left + Theme.dp(10f) + index * toggleW
            toggleRects[name] = RectF(left + Theme.dp(2f), listBottom + Theme.dp(2f),
                left + toggleW - Theme.dp(2f), listBottom + toggleH - Theme.dp(2f))
        }
        val sliderTop = listBottom + toggleH
        val left = libraryRect.left + Theme.dp(104f)
        val right = libraryRect.right - Theme.dp(20f)
        libSizeTrack.set(left, sliderTop + Theme.dp(14f), right, sliderTop + Theme.dp(20f))
        libOpacityTrack.set(left, sliderTop + Theme.dp(42f), right, sliderTop + Theme.dp(48f))
        libStabilizerTrack.set(left, sliderTop + Theme.dp(70f), right, sliderTop + Theme.dp(76f))
        libPressureTrack.set(left, sliderTop + Theme.dp(98f), right, sliderTop + Theme.dp(104f))
    }

    private fun pushBrush() {
        onBrushChanged?.invoke(brushWidth, brushOpacity, brushColor)
    }

    private fun updateTuning(block: (BrushTuning) -> BrushTuning) {
        tuning = block(tuning)
        invalidate()
        onTuningChanged?.invoke(tuning)
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        layoutChrome()
        drawTitle(canvas)
        drawToolColumn(canvas)
        drawOptions(canvas)
        drawRightPanel(canvas)
        drawTimeline(canvas)
        if (flyout != Flyout.NONE) drawFlyout(canvas)
        if (swatchOpen) drawSwatches(canvas)
        if (brushLibraryOpen) drawBrushLibrary(canvas)
    }

    private fun drawTitle(canvas: Canvas) {
        fill.color = Theme.surface
        canvas.drawRect(titleRect, fill)
        Icons.draw(canvas, Icon.UNDO, undoRect.centerX(), undoRect.centerY(),
            Theme.dp(5.5f), Theme.icon, fill, stroke, path)
        Icons.draw(canvas, Icon.REDO, redoRect.centerX(), redoRect.centerY(),
            Theme.dp(5.5f), Theme.icon, fill, stroke, path)
        smallPaint.color = Theme.text
        canvas.drawText("Cosmos", redoRect.right + Theme.dp(6f), titleH - Theme.dp(8f), titlePaint)
        smallPaint.color = if (glStatus == 0) Theme.textDim else Theme.accent
        val label = if (glStatus == 0) "Vector · $strokeCount paths · 1080 × 1920"
                    else glStatusText(glStatus)
        canvas.drawText(label, redoRect.right + Theme.dp(52f), titleH - Theme.dp(8f), smallPaint)
        Icons.draw(canvas, Icon.FIT, fitRect.centerX(), fitRect.centerY(),
            Theme.dp(5.5f), Theme.icon, fill, stroke, path)
    }

    private fun drawToolColumn(canvas: Canvas) {
        fill.color = Theme.elevated
        canvas.drawRect(toolRect, fill)
        val buttons = listOf(
            "edit" to Icon.NODE, "point" to Icon.PEN, "freehand" to Icon.BRUSH,
            "eraser" to Icon.ERASER, "shape" to Icon.SHAPE, "fill" to Icon.FILL,
            "eyedropper" to Icon.EYEDROPPER, "lasso" to Icon.LASSO,
            "pan" to Icon.MOVE, "fit" to Icon.FIT, "points" to Icon.SWATCH,
            "transform" to Icon.MOVE, "scale" to Icon.FIT,
            "rotate" to Icon.NODE, "curvature" to Icon.NODE,
            "orbit" to Icon.MOVE, "zplus" to Icon.PEN,
            "zminus" to Icon.ERASER, "front" to Icon.FIT,
        )
        buttons.forEach { (name, icon) ->
            val rect = toolButtons[name] ?: return@forEach
            val tool = when (name) {
                "edit" -> Tool.NODE
                "point" -> Tool.POINT
                "eraser" -> Tool.ERASER
                "fill" -> Tool.FILL
                "eyedropper" -> Tool.EYEDROPPER
                "lasso" -> Tool.LASSO
                "pan" -> Tool.PAN
                else -> null
            }
            val expanded = (name == "freehand" && flyout == Flyout.FREEHAND) ||
                (name == "shape" && flyout == Flyout.SHAPE)
            val selected = (tool != null && tool == activeTool) || expanded
            if (selected) {
                fill.color = if (expanded) Theme.selection else Theme.accent
                canvas.drawRoundRect(rect.left + Theme.dp(2f), rect.top + Theme.dp(2f),
                    rect.right - Theme.dp(2f), rect.bottom - Theme.dp(2f),
                    Theme.dp(6f), Theme.dp(6f), fill)
            }
            val textButton = when (name) {
                "orbit" -> "3D"
                "zplus" -> "Z+"
                "zminus" -> "Z-"
                "front" -> "FR"
                else -> null
            }
            if (textButton != null) {
                smallPaint.color = if (selected) Color.WHITE else Theme.icon
                smallPaint.textAlign = Paint.Align.CENTER
                canvas.drawText(textButton, rect.centerX(),
                    rect.centerY() + Theme.dp(2.5f), smallPaint)
                smallPaint.textAlign = Paint.Align.LEFT
            } else {
                Icons.draw(canvas, icon, rect.centerX(), rect.centerY(), Theme.dp(5f),
                    if (selected) Color.WHITE else Theme.icon, fill, stroke, path)
            }
        }
        groupLabels.forEach { (label, rect) ->
            fill.color = Theme.surface
            canvas.drawRect(rect, fill)
            fill.color = Theme.accentSoft
            canvas.drawRect(rect.left, rect.top, rect.left + Theme.dp(3f), rect.bottom, fill)
            smallPaint.color = Theme.textDim
            smallPaint.textAlign = android.graphics.Paint.Align.CENTER
            canvas.drawText(label, rect.centerX(), rect.bottom - Theme.dp(1f), smallPaint)
            smallPaint.textAlign = android.graphics.Paint.Align.LEFT
        }
    }

    private fun drawCheck(canvas: Canvas, rect: RectF, on: Boolean, label: String) {
        fill.color = if (on) Theme.accent else Theme.elevatedHigh
        canvas.drawRoundRect(rect, Theme.dp(3f), Theme.dp(3f), fill)
        if (on) {
            stroke.color = Color.WHITE
            stroke.strokeWidth = Theme.dp(1.7f)
            canvas.drawLine(rect.left + Theme.dp(2f), rect.centerY(),
                rect.centerX() - Theme.dp(1f), rect.bottom - Theme.dp(2f), stroke)
            canvas.drawLine(rect.centerX() - Theme.dp(1f), rect.bottom - Theme.dp(2f),
                rect.right - Theme.dp(2f), rect.top + Theme.dp(2f), stroke)
            stroke.strokeWidth = Theme.dp(1.5f)
        }
        smallPaint.color = Theme.text
        canvas.drawText(label, rect.right + Theme.dp(4f),
            rect.centerY() + Theme.dp(3f), smallPaint)
    }

    private fun drawOptions(canvas: Canvas) {
        fill.color = Theme.elevated
        canvas.drawRect(optionsRect, fill)

        drawCheck(canvas, optionAutoFillCheck, tuning.fill, "Auto-fill")
        drawCheck(canvas, optionAutoStrokeCheck, strokeEnabled, "Auto-stroke")

        val shapeTools = listOf(Tool.RECT, Tool.ELLIPSE, Tool.LINE, Tool.PEN)
        val shapeIcons = listOf(Icon.RECT, Icon.ELLIPSE, Icon.LINE, Icon.PEN)
        optionShapeRects.forEachIndexed { index, rect ->
            val selected = activeTool == shapeTools[index]
            if (selected) {
                fill.color = Theme.accent
                canvas.drawRoundRect(rect, Theme.dp(5f), Theme.dp(5f), fill)
            }
            Icons.draw(canvas, shapeIcons[index], rect.centerX(), rect.centerY(),
                Theme.dp(5f), if (selected) Color.WHITE else Theme.icon, fill, stroke, path)
        }

        smallPaint.color = Theme.textDim
        canvas.drawText("H: ${brushWidth.toInt()}", resetRect.left - Theme.dp(84f),
            optionsRect.top + Theme.dp(20f), smallPaint)
        canvas.drawText("V: ${brushWidth.toInt()}", resetRect.left - Theme.dp(84f),
            optionsRect.top + Theme.dp(36f), smallPaint)

        if (selectionCount > 0 || penPathOpen) {
            if (penPathOpen) drawAction(canvas, finishRect, "Finish", Theme.selection)
            drawAction(canvas, deleteRect, "Delete", Theme.accent)
            drawAction(canvas, deselectRect, "Done", Theme.elevatedHigh, Theme.iconDim)
            return
        }

        fill.color = Theme.elevatedHigh
        canvas.drawRoundRect(resetRect, Theme.dp(7f), Theme.dp(7f), fill)
        smallPaint.color = Theme.icon
        smallPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("Reset", resetRect.centerX(), resetRect.centerY() + Theme.dp(3f), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawRightPanel(canvas: Canvas) {
        fill.color = Theme.elevated
        canvas.drawRect(rightRect, fill)

        titlePaint.color = Theme.text
        canvas.drawText("Style", rightRect.left + Theme.dp(8f),
            rightRect.top + Theme.dp(14f), titlePaint)

        drawCheck(canvas, styleFillCheck, tuning.fill, "Fill")
        fill.color = fillColor
        canvas.drawRoundRect(styleFillSwatch, Theme.dp(3f), Theme.dp(3f), fill)
        stroke.color = Theme.divider
        canvas.drawRoundRect(styleFillSwatch, Theme.dp(3f), Theme.dp(3f), stroke)

        drawCheck(canvas, styleStrokeCheck, strokeEnabled, "Stroke")
        fill.color = strokeColor
        canvas.drawRoundRect(styleStrokeSwatch, Theme.dp(3f), Theme.dp(3f), fill)
        canvas.drawRoundRect(styleStrokeSwatch, Theme.dp(3f), Theme.dp(3f), stroke)

        smallPaint.color = Theme.textDim
        canvas.drawText("Width", rightRect.left + Theme.dp(8f),
            rightRect.top + Theme.dp(62f), smallPaint)
        drawSlider(canvas, "", styleWidthTrack, (brushWidth - 1f) / 119f, "")

        smallPaint.color = Theme.textDim
        canvas.drawText("Swatches", rightRect.left + Theme.dp(8f),
            rightRect.top + Theme.dp(82f), smallPaint)
        styleSwatchRects.forEachIndexed { index, rect ->
            fill.color = Theme.swatches[index]
            canvas.drawRoundRect(rect, Theme.dp(2f), Theme.dp(2f), fill)
            if (colorTarget == 0 && Theme.swatches[index] == strokeColor ||
                colorTarget == 1 && Theme.swatches[index] == fillColor
            ) {
                stroke.color = Theme.accent
                canvas.drawRoundRect(rect, Theme.dp(2f), Theme.dp(2f), stroke)
            }
        }

        fill.color = Theme.elevatedHigh
        canvas.drawRoundRect(styleBrushButton, Theme.dp(6f), Theme.dp(6f), fill)
        canvas.drawRoundRect(styleResetButton, Theme.dp(6f), Theme.dp(6f), fill)
        smallPaint.color = Theme.text
        smallPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("Brush", styleBrushButton.centerX(),
            styleBrushButton.centerY() + Theme.dp(3f), smallPaint)
        canvas.drawText("Reset", styleResetButton.centerX(),
            styleResetButton.centerY() + Theme.dp(3f), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT

        titlePaint.color = Theme.text
        canvas.drawText("Layers", rightRect.left + Theme.dp(8f),
            rightRect.top + Theme.dp(156f), titlePaint)
        fill.color = Theme.surface
        canvas.drawRoundRect(layersSearchRect, Theme.dp(5f), Theme.dp(5f), fill)
        smallPaint.color = Theme.textDim
        canvas.drawText("Name contains...", layersSearchRect.left + Theme.dp(6f),
            layersSearchRect.centerY() + Theme.dp(3f), smallPaint)

        fill.color = Theme.selection
        canvas.drawRoundRect(layerRowRect, Theme.dp(6f), Theme.dp(6f), fill)
        fill.color = Theme.audio
        canvas.drawRoundRect(layerRowRect.left + Theme.dp(6f), layerRowRect.centerY() - Theme.dp(5f),
            layerRowRect.left + Theme.dp(16f), layerRowRect.centerY() + Theme.dp(5f),
            Theme.dp(2f), Theme.dp(2f), fill)
        smallPaint.color = Color.WHITE
        canvas.drawText("Layer 1", layerRowRect.left + Theme.dp(22f),
            layerRowRect.centerY() + Theme.dp(3f), smallPaint)
        fill.color = Color.WHITE
        canvas.drawOval(layerEyeRect, fill)
        stroke.color = Color.WHITE
        canvas.drawRoundRect(layerLockRect, Theme.dp(2f), Theme.dp(2f), stroke)
        smallPaint.color = Theme.textDim
    }

    private fun drawTimeline(canvas: Canvas) {
        fill.color = Theme.surface
        canvas.drawRect(timelineRect, fill)

        // Moho timeline tabs and quick toggles.
        val tabs = listOf("Channels", "Sequencer", "Motion Graph")
        var tx = Theme.dp(8f)
        tabs.forEach { tab ->
            val tw = Theme.dp(64f)
            fill.color = if (tab == "Channels") Theme.accentSoft else Theme.elevated
            canvas.drawRoundRect(tx, timelineRect.top + Theme.dp(2f),
                tx + tw, timelineRect.top + Theme.dp(20f), Theme.dp(4f), Theme.dp(4f), fill)
            smallPaint.color = if (tab == "Channels") Theme.accent else Theme.textDim
            canvas.drawText(tab, tx + Theme.dp(5f), timelineRect.top + Theme.dp(15f), smallPaint)
            tx += tw + Theme.dp(4f)
        }
        smallPaint.color = Theme.textDim
        canvas.drawText("Onion Skin   Rel keys   Auto-freeze", tx + Theme.dp(8f),
            timelineRect.top + Theme.dp(15f), smallPaint)

        playbackRects.forEachIndexed { index, rect ->
            fill.color = if (index == 3 && playing) Theme.accent else Theme.elevatedHigh
            canvas.drawRoundRect(rect, Theme.dp(6f), Theme.dp(6f), fill)
            smallPaint.color = if (index == 3 && playing) Color.WHITE else Theme.icon
            smallPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(
                when (index) { 0 -> "|◀"; 1 -> "◀"; 2 -> "■"; 3 -> "▶"; else -> "▶|" },
                rect.centerX(), rect.centerY() + Theme.dp(3f), smallPaint,
            )
            smallPaint.textAlign = Paint.Align.LEFT
        }
        smallPaint.color = Theme.text
        val frameButtons = listOf(frameAddRect to "+", frameDupRect to "Dup",
            frameDelRect to "Del", exportRect to "GIF")
        frameButtons.forEach { (rect, label) ->
            fill.color = Theme.elevatedHigh
            canvas.drawRoundRect(rect, Theme.dp(5f), Theme.dp(5f), fill)
            smallPaint.color = Theme.icon
            smallPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(label, rect.centerX(), rect.centerY() + Theme.dp(3f), smallPaint)
            smallPaint.textAlign = Paint.Align.LEFT
        }

        canvas.drawText("Frame ${currentFrame + 1} / ${frameCount}", playbackRects.last().right + Theme.dp(10f),
            timelineRect.top + Theme.dp(34f), smallPaint)
        smallPaint.color = Theme.textDim
        canvas.drawText(if (timelineHint) "Export writes cosmos.gif" else "12 fps",
            playbackRects.last().right + Theme.dp(10f), timelineRect.top + Theme.dp(48f), smallPaint)

        rulerRects.forEachIndexed { index, rect ->
            fill.color = if (index == 0) Theme.accent else
                if (index % 5 == 0) Theme.iconDim else Theme.track
            canvas.drawRect(rect, fill)
        }
    }

    private fun drawFlyout(canvas: Canvas) {
        fill.color = Theme.elevatedHigh
        canvas.drawRoundRect(flyoutRect, Theme.dp(10f), Theme.dp(10f), fill)
        flyoutRows.forEach { (label, rect) ->
            val entryTool = when (label) {
                "Pencil" -> Tool.PENCIL; "Brush" -> Tool.BRUSH; "Marker" -> Tool.MARKER
                "Rectangle" -> Tool.RECT; "Ellipse" -> Tool.ELLIPSE; "Line" -> Tool.LINE
                else -> null
            }
            val selected = entryTool == activeTool
            if (selected) {
                fill.color = Theme.accent
                canvas.drawRoundRect(rect, Theme.dp(7f), Theme.dp(7f), fill)
            }
            smallPaint.color = if (selected) Color.WHITE else Theme.text
            canvas.drawText(label, rect.left + Theme.dp(10f),
                rect.centerY() + Theme.dp(3f), smallPaint)
        }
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
                canvas.drawRoundRect(rect, Theme.dp(5f), Theme.dp(5f), stroke)
            }
        }
    }

    private fun drawBrushLibrary(canvas: Canvas) {
        fill.color = Color.parseColor("#AA000000")
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        fill.color = Theme.elevatedHigh
        canvas.drawRoundRect(libraryRect, Theme.dp(14f), Theme.dp(14f), fill)

        titlePaint.color = Theme.text
        canvas.drawText("Brush (${BrushLibrary.presets.size})",
            libraryRect.left + Theme.dp(12f), libraryRect.top + Theme.dp(26f), titlePaint)
        Icons.draw(canvas, Icon.CLOSE, libraryCloseRect.centerX(), libraryCloseRect.centerY(),
            Theme.dp(5f), Theme.iconDim, fill, stroke, path)
        if (libOffset > 0) drawChevron(canvas, libPrevRect, true)
        if (libOffset + libPresetRects.size < BrushLibrary.visible(brushCategory).size) {
            drawChevron(canvas, libNextRect, false)
        }
        libCategoryRects.forEach { (category, rect) ->
            val on = category == brushCategory
            if (on) {
                fill.color = Theme.accent
                canvas.drawRoundRect(rect, Theme.dp(7f), Theme.dp(7f), fill)
            }
            smallPaint.color = if (on) Color.WHITE else Theme.textDim
            smallPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(category, rect.centerX(), rect.centerY() + Theme.dp(3f), smallPaint)
            smallPaint.textAlign = Paint.Align.LEFT
        }
        val visible = BrushLibrary.visible(brushCategory).drop(libOffset)
        libPresetRects.forEachIndexed { index, rect ->
            if (index >= visible.size) return@forEachIndexed
            val preset = visible[index]
            if (BrushLibrary.presets.indexOf(preset) == brushPresetIndex) {
                fill.color = Theme.accentSoft
                canvas.drawRoundRect(rect, Theme.dp(6f), Theme.dp(6f), fill)
            }
            smallPaint.color = Theme.text
            canvas.drawText(preset.name, rect.left + Theme.dp(10f),
                rect.centerY() + Theme.dp(3f), smallPaint)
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
            canvas.drawRoundRect(rect, Theme.dp(7f), Theme.dp(7f), fill)
            smallPaint.color = if (on) Color.WHITE else Theme.textDim
            smallPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(name, rect.centerX(), rect.centerY() + Theme.dp(3f), smallPaint)
            smallPaint.textAlign = Paint.Align.LEFT
        }
        drawSlider(canvas, "Thickness", libSizeTrack, (brushWidth - 1f) / 119f,
            brushWidth.toInt().toString())
        drawSlider(canvas, "Opacity", libOpacityTrack, (brushOpacity - 0.05f) / 0.95f,
            "${(brushOpacity * 100).toInt()}%")
        drawSlider(canvas, "Steady", libStabilizerTrack, tuning.stabilizer / 0.95f, "")
        drawSlider(canvas, "Pressure", libPressureTrack, tuning.pressureAmount, "")
    }

    private fun drawColourChip(canvas: Canvas, rect: RectF, color: Int, label: String) {
        fill.color = color
        canvas.drawRoundRect(rect, Theme.dp(7f), Theme.dp(7f), fill)
        stroke.color = Theme.divider
        canvas.drawRoundRect(rect, Theme.dp(7f), Theme.dp(7f), stroke)
        smallPaint.color = if (color == Color.WHITE || color == Color.parseColor("#FFD23F"))
            Color.parseColor("#222228") else Color.WHITE
        smallPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(label, rect.centerX(), rect.centerY() + Theme.dp(3f), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawAction(canvas: Canvas, rect: RectF, label: String, bg: Int,
                           textColor: Int = Color.WHITE) {
        fill.color = bg
        canvas.drawRoundRect(rect, Theme.dp(8f), Theme.dp(8f), fill)
        smallPaint.color = textColor
        smallPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(label, rect.centerX(), rect.centerY() + Theme.dp(3f), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawSlider(canvas: Canvas, label: String, track: RectF, t: Float, value: String) {
        val clamped = t.coerceIn(0f, 1f)
        smallPaint.color = Theme.textDim
        smallPaint.textAlign = Paint.Align.LEFT
        if (label.isNotEmpty()) {
            canvas.drawText(label, track.left - Theme.dp(56f), track.centerY() + Theme.dp(3f), smallPaint)
        }
        fill.color = Theme.track
        canvas.drawRoundRect(track, track.height() / 2f, track.height() / 2f, fill)
        val knob = track.left + track.width() * clamped
        fill.color = Theme.accent
        canvas.drawRoundRect(track.left, track.top, knob, track.bottom,
            track.height() / 2f, track.height() / 2f, fill)
        canvas.drawCircle(knob, track.centerY(), Theme.dp(6f), fill)
        if (value.isNotEmpty()) {
            smallPaint.color = Theme.icon
            smallPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(value, track.right - Theme.dp(4f),
                track.centerY() - Theme.dp(5f), smallPaint)
            smallPaint.textAlign = Paint.Align.LEFT
        }
    }

    private fun drawChevron(canvas: Canvas, rect: RectF, up: Boolean) {
        fill.color = Theme.elevated
        canvas.drawRoundRect(rect, Theme.dp(7f), Theme.dp(7f), fill)
        path.reset()
        if (up) {
            path.moveTo(rect.centerX() - Theme.dp(5f), rect.centerY() + Theme.dp(2f))
            path.lineTo(rect.centerX(), rect.centerY() - Theme.dp(3f))
            path.lineTo(rect.centerX() + Theme.dp(5f), rect.centerY() + Theme.dp(2f))
        } else {
            path.moveTo(rect.centerX() - Theme.dp(5f), rect.centerY() - Theme.dp(2f))
            path.lineTo(rect.centerX(), rect.centerY() + Theme.dp(3f))
            path.lineTo(rect.centerX() + Theme.dp(5f), rect.centerY() - Theme.dp(2f))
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
                if (flyout != Flyout.NONE) return flyoutDown(x, y)

                when {
                    undoRect.contains(x, y) -> { press = Press.UNDO; return true }
                    redoRect.contains(x, y) -> { press = Press.REDO; return true }
                    fitRect.contains(x, y) -> { press = Press.FIT; return true }
                }

                if (toolRect.contains(x, y)) {
                    when {
                        freehandRect.contains(x, y) -> flyout = Flyout.FREEHAND
                        shapeRect.contains(x, y) -> flyout = Flyout.SHAPE
                        else -> {
                            val name = toolButtons.entries.firstOrNull { it.value.contains(x, y) }?.key
                            press = when (name) {
                                "edit" -> { pressedTool = Tool.NODE; Press.TOOL }
                                "point" -> { pressedTool = Tool.POINT; Press.TOOL }
                                "eraser" -> { pressedTool = Tool.ERASER; Press.TOOL }
                                "fill" -> { pressedTool = Tool.FILL; Press.TOOL }
                                "eyedropper" -> { pressedTool = Tool.EYEDROPPER; Press.TOOL }
                                "lasso" -> { pressedTool = Tool.LASSO; Press.TOOL }
                                "pan" -> { pressedTool = Tool.PAN; Press.TOOL }
                                "fit" -> Press.FIT
                                "points" -> Press.POINTS_TOGGLE
                                "transform" -> { pressedTool = Tool.TRANSFORM; Press.TOOL_TRANSFORM }
                                "scale" -> { pressedTool = Tool.TRANSFORM; Press.TOOL_SCALE }
                                "rotate" -> { pressedTool = Tool.TRANSFORM; Press.TOOL_ROTATE }
                                "curvature" -> { pressedTool = Tool.CURVATURE; Press.TOOL }
                                "orbit" -> Press.ORBIT
                                "zplus" -> Press.Z_PLUS
                                "zminus" -> Press.Z_MINUS
                                "front" -> Press.FRONT
                                else -> Press.NONE
                            }
                        }
                    }
                    layoutChrome()
                    invalidate()
                    return true
                }

                if (optionsRect.contains(x, y)) {
                    if (selectionCount > 0 || penPathOpen) {
                        press = when {
                            penPathOpen && finishRect.contains(x, y) -> Press.FINISH
                            deleteRect.contains(x, y) -> Press.DELETE
                            deselectRect.contains(x, y) -> Press.DESELECT
                            else -> Press.NONE
                        }
                    } else {
                        when {
                            resetRect.contains(x, y) -> press = Press.RESET
                            optionAutoFillCheck.contains(x, y) -> press = Press.OPTION_AUTO_FILL
                            optionAutoStrokeCheck.contains(x, y) -> press = Press.OPTION_AUTO_STROKE
                            else -> {
                                val i = optionShapeRects.indexOfFirst { it.contains(x, y) }
                                if (i >= 0) {
                                    pressedIndex = i
                                    press = Press.OPTION_SHAPE
                                }
                            }
                        }
                    }
                    return true
                }

                if (rightRect.contains(x, y)) {
                    when {
                        styleFillCheck.contains(x, y) -> press = Press.STYLE_FILL_CHECK
                        styleStrokeCheck.contains(x, y) -> press = Press.STYLE_STROKE_CHECK
                        styleFillSwatch.contains(x, y) -> {
                            colorTarget = 1; press = Press.STYLE_FILL_SWATCH
                        }
                        styleStrokeSwatch.contains(x, y) -> {
                            colorTarget = 0; press = Press.STYLE_STROKE_SWATCH
                        }
                        sliderHit(styleWidthTrack, x, y) -> {
                            draggingStyleWidth = true; applyStyleWidth(x)
                        }
                        styleBrushButton.contains(x, y) -> press = Press.BRUSH_CHIP
                        styleResetButton.contains(x, y) -> press = Press.STYLE_RESET
                        layerRowRect.contains(x, y) -> press = Press.LAYER_ROW
                        else -> {
                            val i = styleSwatchRects.indexOfFirst { it.contains(x, y) }
                            if (i >= 0) {
                                pressedIndex = i
                                press = Press.STYLE_SWATCH
                            }
                        }
                    }
                    return true
                }

                if (timelineRect.contains(x, y)) {
                    timelineHint = true
                    press = when {
                        playbackRects.any { it.contains(x, y) } -> Press.PLAY
                        frameAddRect.contains(x, y) -> Press.FRAME_ADD
                        frameDupRect.contains(x, y) -> Press.FRAME_DUP
                        frameDelRect.contains(x, y) -> Press.FRAME_DEL
                        exportRect.contains(x, y) -> Press.EXPORT_GIF
                        rulerRects.any { it.contains(x, y) } -> {
                            pressedIndex = rulerRects.indexOfFirst { it.contains(x, y) }
                            Press.FRAME_CELL
                        }
                        else -> Press.TIMELINE
                    }
                    invalidate()
                    return true
                }
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (draggingOptionSize) { applyOptionSize(x); return true }
                if (draggingOptionOpacity) { applyOptionOpacity(x); return true }
                if (draggingOptionSteady) { applyOptionSteady(x); return true }
                if (draggingRightOpacity) { applyRightOpacity(x); return true }
                if (draggingStyleWidth) { applyStyleWidth(x); return true }
                if (draggingLibSize) { applyLibSize(x); return true }
                if (draggingLibOpacity) { applyLibOpacity(x); return true }
                if (draggingLibStabilizer) { applyLibStabilizer(x); return true }
                if (draggingLibPressure) { applyLibPressure(x); return true }
                return press != Press.NONE
            }

            MotionEvent.ACTION_UP -> {
                if (draggingOptionSize || draggingOptionOpacity || draggingOptionSteady ||
                    draggingRightOpacity || draggingLibSize || draggingLibOpacity ||
                    draggingLibStabilizer || draggingLibPressure
                ) {
                    draggingOptionSize = false; draggingOptionOpacity = false
                    draggingOptionSteady = false; draggingRightOpacity = false
                    draggingLibSize = false; draggingLibOpacity = false
                    draggingLibStabilizer = false; draggingLibPressure = false
                    return true
                }
                when (press) {
                    Press.UNDO -> onUndo?.invoke()
                    Press.REDO -> onRedo?.invoke()
                    Press.FIT, Press.RESET -> onFit?.invoke()
                    Press.TOOL -> pressedTool?.let { selectTool(it) }
                    Press.TOOL_TRANSFORM -> {
                        selectTool(Tool.TRANSFORM)
                        onTransformModeChanged?.invoke(0)
                    }
                    Press.TOOL_SCALE -> {
                        selectTool(Tool.TRANSFORM)
                        onTransformModeChanged?.invoke(1)
                    }
                    Press.TOOL_ROTATE -> {
                        selectTool(Tool.TRANSFORM)
                        onTransformModeChanged?.invoke(2)
                    }
                    Press.ORBIT -> {
                        orbitMode = !orbitMode
                        onOrbitModeChanged?.invoke(orbitMode)
                        invalidate()
                    }
                    Press.Z_PLUS -> onLayerZChanged?.invoke(320f)
                    Press.Z_MINUS -> onLayerZChanged?.invoke(-320f)
                    Press.FRONT -> onReset3D?.invoke()
                    Press.FINISH -> onFinishPath?.invoke()
                    Press.DELETE -> onDeleteSelection?.invoke()
                    Press.DESELECT -> onDeselect?.invoke()
                    Press.POINTS_TOGGLE -> setShowPointsValue(!showPoints)
                    Press.OPTION_AUTO_FILL, Press.STYLE_FILL_CHECK -> updateTuning {
                        it.copy(fill = !it.fill)
                    }
                    Press.OPTION_AUTO_STROKE, Press.STYLE_STROKE_CHECK ->
                        setStrokeEnabledValue(!strokeEnabled)
                    Press.OPTION_SHAPE -> {
                        listOf(Tool.RECT, Tool.ELLIPSE, Tool.LINE, Tool.PEN)
                            .getOrNull(pressedIndex)?.let { selectTool(it) }
                    }
                    Press.STYLE_FILL_SWATCH -> {
                        colorTarget = 1; swatchOpen = true; layoutChrome(); invalidate()
                    }
                    Press.STYLE_STROKE_SWATCH -> {
                        colorTarget = 0; swatchOpen = true; layoutChrome(); invalidate()
                    }
                    Press.STYLE_SWATCH -> {
                        Theme.swatches.getOrNull(pressedIndex)?.let {
                            if (colorTarget == 0) setColor(it) else setFillColorValue(it)
                        }
                        swatchOpen = false
                        invalidate()
                    }
                    Press.STYLE_RESET -> {
                        brushWidth = 4f
                        brushOpacity = 0.85f
                        setColor(Color.parseColor("#101014"))
                        setFillColorValue(Color.parseColor("#88F5325B"))
                        invalidate()
                        pushBrush()
                    }
                    Press.BRUSH_CHIP -> {
                        brushLibraryOpen = true; flyout = Flyout.NONE
                        layoutChrome(); invalidate()
                    }
                    Press.PLAY -> {
                        playing = !playing
                        onPlayChanged?.invoke(playing)
                        invalidate()
                    }
                    Press.FRAME_ADD -> onAddFrame?.invoke(false)
                    Press.FRAME_DUP -> onAddFrame?.invoke(true)
                    Press.FRAME_DEL -> onDeleteFrame?.invoke()
                    Press.EXPORT_GIF -> onExportGif?.invoke()
                    Press.FRAME_CELL -> onSetFrame?.invoke(pressedIndex)
                    Press.TIMELINE -> Unit
                    Press.SWATCH -> {
                        Theme.swatches.getOrNull(pressedIndex)?.let {
                            if (colorTarget == 0) setColor(it) else setFillColorValue(it)
                        }
                        swatchOpen = false
                        invalidate()
                    }
                    Press.FLYOUT -> {
                        val label = flyoutRows.getOrNull(pressedIndex)?.first
                        val tool = when (label) {
                            "Pencil" -> Tool.PENCIL; "Brush" -> Tool.BRUSH; "Marker" -> Tool.MARKER
                            "Rectangle" -> Tool.RECT; "Ellipse" -> Tool.ELLIPSE; "Line" -> Tool.LINE
                            else -> null
                        }
                        flyout = Flyout.NONE
                        invalidate()
                        tool?.let { selectTool(it) }
                    }
                    Press.LIBRARY_PRESET -> applyPresetAt(pressedIndex)
                    Press.LIBRARY_CATEGORY -> {
                        BrushLibrary.categories.getOrNull(pressedIndex)?.let {
                            brushCategory = it; libOffset = 0
                            layoutChrome(); invalidate()
                        }
                    }
                    Press.LIB_PREV -> { libOffset = maxOf(0, libOffset - 1); layoutChrome(); invalidate() }
                    Press.LIB_NEXT -> { libOffset += 1; layoutChrome(); invalidate() }
                    Press.LIBRARY_CLOSE -> { brushLibraryOpen = false; invalidate() }
                    Press.TOGGLE_SMOOTH -> updateTuning { it.copy(simplify = !it.simplify) }
                    Press.TOGGLE_SNAP -> updateTuning { it.copy(snap = !it.snap) }
                    Press.TOGGLE_TAPER -> updateTuning {
                        if (it.taperStart || it.taperEnd) {
                            it.copy(taperStart = false, taperEnd = false, taperAmount = 0f)
                        } else {
                            it.copy(taperStart = true, taperEnd = true, taperAmount = 1f)
                        }
                    }
                    Press.TOGGLE_FILL -> updateTuning { it.copy(fill = !it.fill) }
                    Press.STROKE_CHIP, Press.FILL_CHIP, Press.FREEHAND, Press.SHAPE,
                    Press.OPTION_SIZE, Press.OPTION_OPACITY, Press.OPTION_STEADY,
                    Press.RIGHT_OPACITY, Press.LIB_SIZE, Press.LIB_OPACITY,
                    Press.LIB_STABILIZER, Press.LIB_PRESSURE,
                    Press.STYLE_WIDTH, Press.LAYER_ROW, Press.POINTS_TOGGLE,
                    Press.STYLE_BRUSH, Press.TIMELINE, Press.NONE -> Unit
                }
                press = Press.NONE
                pressedTool = null
                pressedIndex = -1
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                press = Press.NONE
                pressedTool = null
                draggingOptionSize = false; draggingOptionOpacity = false
                draggingOptionSteady = false; draggingRightOpacity = false
                draggingLibSize = false; draggingLibOpacity = false
                draggingLibStabilizer = false; draggingLibPressure = false
                return true
            }
        }
        return false
    }

    private fun flyoutDown(x: Float, y: Float): Boolean {
        if (!flyoutRect.contains(x, y)) {
            flyout = Flyout.NONE
            invalidate()
            return true
        }
        flyoutRows.forEachIndexed { index, entry ->
            if (entry.second.contains(x, y)) {
                press = Press.FLYOUT
                pressedIndex = index
                return@forEachIndexed
            }
        }
        return true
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

    private fun libraryDown(x: Float, y: Float): Boolean {
        if (!libraryRect.contains(x, y)) {
            brushLibraryOpen = false
            invalidate()
            return true
        }
        when {
            libraryCloseRect.contains(x, y) -> press = Press.LIBRARY_CLOSE
            libPrevRect.contains(x, y) -> press = Press.LIB_PREV
            libNextRect.contains(x, y) -> press = Press.LIB_NEXT
            else -> {
                libCategoryRects.forEachIndexed { index, entry ->
                    if (entry.second.contains(x, y)) {
                        press = Press.LIBRARY_CATEGORY; pressedIndex = index
                        return@forEachIndexed
                    }
                }
                if (press == Press.NONE) {
                    libPresetRects.forEachIndexed { index, rect ->
                        if (rect.contains(x, y)) {
                            press = Press.LIBRARY_PRESET; pressedIndex = index
                            return@forEachIndexed
                        }
                    }
                }
                if (press == Press.NONE) {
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
                }
                if (press == Press.NONE) {
                    when {
                        sliderHit(libSizeTrack, x, y) -> { draggingLibSize = true; applyLibSize(x) }
                        sliderHit(libOpacityTrack, x, y) -> { draggingLibOpacity = true; applyLibOpacity(x) }
                        sliderHit(libStabilizerTrack, x, y) -> { draggingLibStabilizer = true; applyLibStabilizer(x) }
                        sliderHit(libPressureTrack, x, y) -> { draggingLibPressure = true; applyLibPressure(x) }
                    }
                }
            }
        }
        return true
    }

    private fun applyPresetAt(index: Int) {
        val preset = BrushLibrary.visible(brushCategory).getOrNull(index + libOffset) ?: return
        val real = BrushLibrary.presets.indexOf(preset)
        if (real >= 0) applyPreset(real)
    }

    private fun sliderHit(track: RectF, x: Float, y: Float): Boolean =
        x >= track.left - Theme.dp(10f) && x <= track.right + Theme.dp(10f) &&
            y >= track.top - Theme.dp(10f) && y <= track.bottom + Theme.dp(10f)

    private fun applyOptionSize(x: Float) {
        brushWidth = 1f + (((x - optionSizeTrack.left) / optionSizeTrack.width())
            .coerceIn(0f, 1f)) * 119f
        invalidate(); pushBrush()
    }

    private fun applyOptionOpacity(x: Float) {
        brushOpacity = 0.05f + (((x - optionOpacityTrack.left) / optionOpacityTrack.width())
            .coerceIn(0f, 1f)) * 0.95f
        invalidate(); pushBrush()
    }

    private fun applyOptionSteady(x: Float) {
        val t = ((x - optionSteadyTrack.left) / optionSteadyTrack.width()).coerceIn(0f, 1f)
        updateTuning { it.copy(stabilizer = t * 0.95f) }
    }

    private fun applyRightOpacity(x: Float) {
        brushOpacity = 0.05f + (((x - rightOpacityTrack.left) / rightOpacityTrack.width())
            .coerceIn(0f, 1f)) * 0.95f
        invalidate(); pushBrush()
    }

    private fun applyLibSize(x: Float) {
        brushWidth = 1f + (((x - libSizeTrack.left) / libSizeTrack.width())
            .coerceIn(0f, 1f)) * 119f
        invalidate(); pushBrush()
    }

    private fun applyLibOpacity(x: Float) {
        brushOpacity = 0.05f + (((x - libOpacityTrack.left) / libOpacityTrack.width())
            .coerceIn(0f, 1f)) * 0.95f
        invalidate(); pushBrush()
    }

    private fun applyLibStabilizer(x: Float) {
        val t = ((x - libStabilizerTrack.left) / libStabilizerTrack.width()).coerceIn(0f, 1f)
        updateTuning { it.copy(stabilizer = t * 0.95f) }
    }

    private fun applyLibPressure(x: Float) {
        val t = ((x - libPressureTrack.left) / libPressureTrack.width()).coerceIn(0f, 1f)
        updateTuning { it.copy(pressureAmount = t) }
    }
}

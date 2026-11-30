package com.abhiproooo.cosmos

import android.content.Context
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView

/**
 * Thin Android edge for the C++ canvas.
 *
 * Rendering contract: exactly one frame is drawn per invalidation, and only
 * when the native side reports that something actually changed. The
 * Choreographer callback never re-posts itself, so an idle canvas is 0 fps.
 *
 * Input contract: every historical sample of every move is forwarded, so the
 * ink engine never loses points between frames.
 */
class CanvasView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {

    /** Fires when the eyedropper changes the brush colour. */
    var onColorPicked: ((Int) -> Unit)? = null

    /** Fires after surface setup with the core's status code (0 = ok). */
    var onStatus: ((Int) -> Unit)? = null

    /** Fires after a completed gesture so the chrome can refresh counters. */
    var onStrokesChanged: (() -> Unit)? = null

    private var frameScheduled = false
    private var currentTool: Tool = Tool.PAN

    private val frameCallback = Choreographer.FrameCallback {
        frameScheduled = false
        nativeDraw()
    }

    init {
        holder.addCallback(this)
        isFocusable = true
        setWillNotDraw(true)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        nativeCreate(holder.surface, width, height)
        onStatus?.invoke(nativeStatus())
        requestFrame()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        nativeResize(w, h)
        onStatus?.invoke(nativeStatus())
        requestFrame()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        nativeDestroy()
    }

    // ------------------------------------------------------------------ commands

    /** Tells the core which tool owns a single finger. */
    fun setTool(tool: Tool) {
        currentTool = tool
        nativeSetTool(tool.nativeId)
        requestFrame()
    }

    fun setBrush(width: Float, opacity: Float, color: Int) {
        nativeSetBrush(width, opacity, color)
        requestFrame()
    }

    fun setBrushStyle(hardness: Float, taper: Float) {
        nativeSetBrushStyle(hardness, taper)
        requestFrame()
    }

    fun setFillColor(color: Int) {
        nativeSetFillColor(color)
        requestFrame()
    }

    fun frameCount(): Int = nativeFrameCount()
    fun currentFrame(): Int = nativeCurrentFrame()

    fun addFrame(duplicate: Boolean) {
        nativeAddFrame(duplicate)
        requestFrame()
    }

    fun deleteFrame() {
        nativeDeleteFrame()
        requestFrame()
    }

    fun setFrame(index: Int) {
        nativeSetFrame(index)
        requestFrame()
    }

    fun exportGif(path: String, width: Int, height: Int): Boolean =
        nativeExportGif(path, width, height)

    fun setOrbitMode(on: Boolean) {
        nativeSetOrbitMode(on)
        requestFrame()
    }

    fun addLayerZ(delta: Float) {
        nativeAddLayerZ(delta)
        requestFrame()
    }

    fun resetCamera3D() {
        nativeResetCamera3D()
        requestFrame()
    }

    fun setTransformMode(mode: Int) {
        nativeSetTransformMode(mode)
        requestFrame()
    }

    fun setStrokeEnabled(on: Boolean) {
        nativeSetStrokeEnabled(on)
        requestFrame()
    }

    fun setShowPoints(show: Boolean) {
        nativeSetShowPoints(show)
        requestFrame()
    }

    fun setTuning(tuning: BrushTuning) {
        nativeSetTuning(
            tuning.stabilizer, tuning.pressureAmount, tuning.simplify,
            tuning.snap, tuning.snapRadiusPx,
            tuning.taperStart, tuning.taperEnd, tuning.taperAmount, tuning.fill,
        )
        requestFrame()
    }

    /** Ends an open pen path as an editable vector stroke. */
    fun finishPath(): Boolean = nativeFinishPath().also { if (it) requestFrame() }

    fun setInsets(left: Int, top: Int, right: Int, bottom: Int) {
        nativeSetInsets(left, top, right, bottom)
        requestFrame()
    }

    fun undo(): Boolean = nativeUndo().also { if (it) requestFrame() }
    fun redo(): Boolean = nativeRedo().also { if (it) requestFrame() }
    fun clear(): Boolean = nativeClear().also { if (it) requestFrame() }
    fun deleteSelection(): Boolean = nativeDeleteSelection().also { if (it) requestFrame() }
    fun clearSelection(): Boolean = nativeClearSelection().also { if (it) requestFrame() }

    fun strokeCount(): Int = nativeStrokeCount()
    fun selectionCount(): Int = nativeSelectionCount()
    fun brushColor(): Int = nativeBrushColor()

    /** 0 = ok, 1 = EGL, 2 = paper shader, 3 = ink shader. */
    fun status(): Int = nativeStatus()

    /** True while the pen is collecting anchors for an open path. */
    fun hasPendingPath(): Boolean = nativeHasPendingPath()

    /** Discards the anchors collected by the pen so far. */
    fun discardPath(): Boolean = nativeDiscardPath().also { if (it) requestFrame() }

    fun fitToScreen() {
        nativeFit()
        requestFrame()
    }

    /** Schedules a single frame. Safe to call many times per gesture. */
    fun requestFrame() {
        if (frameScheduled) return
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    // --------------------------------------------------------------------- input

    override fun onTouchEvent(event: MotionEvent): Boolean {
        var changed = false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Bypass input batching: this is what keeps strokes from
                // losing samples.
                requestUnbufferedDispatch(event)
                changed = nativeTouch(
                    A_DOWN, 1,
                    event.getX(0), event.getY(0), 0f, 0f,
                    event.getPressure(0),
                )
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val count = event.pointerCount.coerceAtMost(2)
                changed = nativeTouch(
                    A_POINTER_DOWN, count,
                    event.getX(0), event.getY(0),
                    if (count > 1) event.getX(1) else 0f,
                    if (count > 1) event.getY(1) else 0f,
                    event.getPressure(0),
                )
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount == 1) {
                    // Replay every historical sample instead of only the newest.
                    for (h in 0 until event.historySize) {
                        if (nativeTouch(
                                A_MOVE, 1,
                                event.getHistoricalX(0, h), event.getHistoricalY(0, h),
                                0f, 0f,
                                event.getHistoricalPressure(0, h),
                            )
                        ) {
                            changed = true
                        }
                    }
                }
                val count = event.pointerCount.coerceAtMost(2)
                if (nativeTouch(
                        A_MOVE, count,
                        event.getX(0), event.getY(0),
                        if (count > 1) event.getX(1) else 0f,
                        if (count > 1) event.getY(1) else 0f,
                        event.getPressure(0),
                    )
                ) {
                    changed = true
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                // Report only the pointers that stay down.
                val keep = (0 until event.pointerCount)
                    .filter { it != event.actionIndex }
                    .take(2)
                val count = keep.size
                changed = nativeTouch(
                    A_POINTER_UP, count,
                    if (count > 0) event.getX(keep[0]) else 0f,
                    if (count > 0) event.getY(keep[0]) else 0f,
                    if (count > 1) event.getX(keep[1]) else 0f,
                    if (count > 1) event.getY(keep[1]) else 0f,
                    event.getPressure(0),
                )
            }

            MotionEvent.ACTION_UP -> {
                changed = nativeTouch(
                    A_UP, 0, event.getX(0), event.getY(0), 0f, 0f, event.getPressure(0),
                )
                if (currentTool == Tool.EYEDROPPER) {
                    val picked = nativeBrushColor()
                    if (picked != 0) onColorPicked?.invoke(picked)
                }
            }

            MotionEvent.ACTION_CANCEL -> changed = nativeTouch(A_CANCEL, 0, 0f, 0f, 0f, 0f, 1f)
        }

        if (changed) requestFrame()
        if (event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            onStrokesChanged?.invoke()
        }
        return true
    }

    private external fun nativeCreate(surface: Surface, width: Int, height: Int)
    private external fun nativeResize(width: Int, height: Int)
    private external fun nativeDestroy()
    private external fun nativeTouch(
        action: Int, count: Int,
        x0: Float, y0: Float, x1: Float, y1: Float,
        pressure: Float,
    ): Boolean
    private external fun nativeSetTool(tool: Int)
    private external fun nativeSetBrush(width: Float, opacity: Float, color: Int)
    private external fun nativeSetBrushStyle(hardness: Float, taper: Float)
    private external fun nativeSetFillColor(color: Int)
    private external fun nativeSetShowPoints(show: Boolean)
    private external fun nativeSetStrokeEnabled(on: Boolean)
    private external fun nativeFrameCount(): Int
    private external fun nativeCurrentFrame(): Int
    private external fun nativeAddFrame(duplicate: Boolean)
    private external fun nativeDeleteFrame()
    private external fun nativeSetFrame(index: Int)
    private external fun nativeExportGif(path: String, width: Int, height: Int): Boolean
    private external fun nativeSetTransformMode(mode: Int)
    private external fun nativeSetOrbitMode(on: Boolean)
    private external fun nativeAddLayerZ(delta: Float)
    private external fun nativeResetCamera3D()
    private external fun nativeSetTuning(
        stabilizer: Float, pressureAmount: Float, simplify: Boolean,
        snap: Boolean, snapRadiusPx: Float,
        taperStart: Boolean, taperEnd: Boolean, taperAmount: Float, fill: Boolean,
    )
    private external fun nativeSetInsets(left: Int, top: Int, right: Int, bottom: Int)
    private external fun nativeUndo(): Boolean
    private external fun nativeRedo(): Boolean
    private external fun nativeClear(): Boolean
    private external fun nativeDeleteSelection(): Boolean
    private external fun nativeClearSelection(): Boolean
    private external fun nativeStrokeCount(): Int
    private external fun nativeSelectionCount(): Int
    private external fun nativeBrushColor(): Int
    private external fun nativeStatus(): Int
    private external fun nativeFinishPath(): Boolean
    private external fun nativeHasPendingPath(): Boolean
    private external fun nativeDiscardPath(): Boolean
    private external fun nativeFit()
    private external fun nativeDraw()

    companion object {
        // Must match the constants in core canvas_view.cpp.
        private const val A_DOWN = 0
        private const val A_MOVE = 1
        private const val A_UP = 2
        private const val A_CANCEL = 3
        private const val A_POINTER_DOWN = 4
        private const val A_POINTER_UP = 5

        init {
            System.loadLibrary("cosmos")
        }
    }
}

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
 * when the native side reports that the camera actually changed. The
 * Choreographer callback never re-posts itself, so an idle canvas is 0 fps.
 */
class CanvasView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {

    private var frameScheduled = false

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
        requestFrame()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        nativeResize(w, h)
        requestFrame()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        nativeDestroy()
    }

    /** Tells the core whether one finger pans (navigation) or belongs to a tool. */
    fun setTool(tool: Tool) {
        nativeSetTool(if (tool.isNavigation) 0 else 1)
    }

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

    override fun onTouchEvent(event: MotionEvent): Boolean {
        var changed = false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Bypass input batching: this is what keeps gestures from
                // losing samples.
                requestUnbufferedDispatch(event)
                changed = nativeTouch(A_DOWN, 1, event.getX(0), event.getY(0), 0f, 0f)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val count = event.pointerCount.coerceAtMost(2)
                changed = nativeTouch(
                    A_POINTER_DOWN, count,
                    event.getX(0), event.getY(0),
                    if (count > 1) event.getX(1) else 0f,
                    if (count > 1) event.getY(1) else 0f,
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
                )
            }

            MotionEvent.ACTION_UP -> changed = nativeTouch(
                A_UP, 0, event.getX(0), event.getY(0), 0f, 0f,
            )

            MotionEvent.ACTION_CANCEL -> changed = nativeTouch(A_CANCEL, 0, 0f, 0f, 0f, 0f)
        }

        if (changed) requestFrame()
        return true
    }

    private external fun nativeCreate(surface: Surface, width: Int, height: Int)
    private external fun nativeResize(width: Int, height: Int)
    private external fun nativeDestroy()
    private external fun nativeTouch(
        action: Int, count: Int,
        x0: Float, y0: Float, x1: Float, y1: Float,
    ): Boolean
    private external fun nativeSetTool(tool: Int)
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

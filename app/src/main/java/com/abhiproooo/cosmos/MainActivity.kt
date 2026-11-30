package com.abhiproooo.cosmos

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * The canvas fills the screen; [EditorChrome] floats above it and declines
 * touches outside its bars, so gestures reach the canvas untouched.
 */
class MainActivity : Activity() {

    private lateinit var canvasView: CanvasView
    private lateinit var chrome: EditorChrome

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Belt and braces with the manifest: never allow portrait.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        canvasView = CanvasView(this)
        chrome = EditorChrome(this)

        chrome.onToolChanged = { tool ->
            canvasView.setTool(tool)
            syncState()
        }
        chrome.onBrushChanged = { width, opacity, color ->
            canvasView.setBrush(width, opacity, color)
        }
        chrome.onBrushStyleChanged = { hardness, taper ->
            canvasView.setBrushStyle(hardness, taper)
        }
        chrome.onTuningChanged = { tuning -> canvasView.setTuning(tuning) }
        chrome.onFillColorChanged = { color -> canvasView.setFillColor(color) }
        chrome.onShowPointsChanged = { show -> canvasView.setShowPoints(show) }
        chrome.onStrokeEnabledChanged = { on -> canvasView.setStrokeEnabled(on) }
        chrome.onTransformModeChanged = { mode -> canvasView.setTransformMode(mode) }
        chrome.onOrbitModeChanged = { on -> canvasView.setOrbitMode(on) }
        chrome.onLayerZChanged = { delta -> canvasView.addLayerZ(delta) }
        chrome.onReset3D = { canvasView.resetCamera3D() }
        chrome.onFinishPath = {
            canvasView.finishPath()
            syncState()
        }
        chrome.onUndo = {
            canvasView.undo()
            syncState()
        }
        chrome.onRedo = {
            canvasView.redo()
            syncState()
        }
        chrome.onFit = { canvasView.fitToScreen() }
        chrome.onClear = {
            canvasView.clear()
            syncState()
        }
        chrome.onDeleteSelection = {
            if (canvasView.hasPendingPath()) {
                canvasView.discardPath()
            } else {
                canvasView.deleteSelection()
            }
            syncState()
        }
        chrome.onDeselect = {
            if (canvasView.hasPendingPath()) {
                canvasView.finishPath()
            } else {
                canvasView.clearSelection()
            }
            syncState()
        }
        chrome.onInsetsChanged = { left, top, right, bottom ->
            canvasView.setInsets(left, top, right, bottom)
        }
        canvasView.onColorPicked = { color -> chrome.setColor(color) }
        canvasView.onStatus = { code -> chrome.setGlStatus(code) }
        canvasView.onStrokesChanged = { syncState() }

        val root = FrameLayout(this)
        root.addView(
            canvasView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        root.addView(
            chrome,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        setContentView(root)

        canvasView.setTool(chrome.activeTool)
        canvasView.setBrush(chrome.brushWidth, chrome.brushOpacity, chrome.brushColor)
        canvasView.setBrushStyle(chrome.brushHardness, chrome.brushTaper)
        canvasView.setFillColor(chrome.fillColor)
        canvasView.setShowPoints(chrome.showPoints)
        canvasView.setStrokeEnabled(chrome.strokeEnabled)
        canvasView.setTuning(chrome.tuning)
        syncState()
    }

    private fun syncState() {
        chrome.setStrokeCount(canvasView.strokeCount())
        chrome.setSelectionCount(canvasView.selectionCount())
        chrome.setPenPathOpen(canvasView.hasPendingPath())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveMode()
            canvasView.requestFrame()
        }
    }

    private fun applyImmersiveMode() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }
}

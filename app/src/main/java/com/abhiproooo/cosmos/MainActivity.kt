package com.abhiproooo.cosmos

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

/**
 * Phase 0 skeleton: proves Gradle + NDK + JNI + CI.
 * The real canvas (SurfaceView + EGL + Skia) lands in Phase 1.
 */
class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = TextView(this).apply {
            text = nativeHello() + "\n\nCosmos - Phase 0 skeleton"
            textSize = 20f
            setPadding(56, 120, 56, 56)
        }
        setContentView(view)
    }

    companion object {
        init {
            System.loadLibrary("cosmos")
        }

        @JvmStatic
        external fun nativeHello(): String
    }
}

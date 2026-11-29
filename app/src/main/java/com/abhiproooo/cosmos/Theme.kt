package com.abhiproooo.cosmos

import android.content.res.Resources
import android.graphics.Color

/** Single source of truth for the editor palette. */
object Theme {
    val surface: Int = Color.parseColor("#141416")
    val elevated: Int = Color.parseColor("#1E1E23")
    val elevatedHigh: Int = Color.parseColor("#2A2A31")

    val accent: Int = Color.parseColor("#F5325B")
    val accentSoft: Int = Color.parseColor("#33F5325B")
    val selection: Int = Color.parseColor("#7C5CFF")
    val audio: Int = Color.parseColor("#2E7D5B")

    val text: Int = Color.parseColor("#F2F2F4")
    val textDim: Int = Color.parseColor("#8A8A93")
    val icon: Int = Color.parseColor("#C9CBD3")
    val iconDim: Int = Color.parseColor("#6E7078")
    val divider: Int = Color.parseColor("#22FFFFFF")
    val track: Int = Color.parseColor("#3A3A42")

    val swatches: IntArray = intArrayOf(
        Color.parseColor("#101014"),
        Color.parseColor("#FFFFFF"),
        Color.parseColor("#F5325B"),
        Color.parseColor("#FF8A3D"),
        Color.parseColor("#FFD23F"),
        Color.parseColor("#3DDC84"),
        Color.parseColor("#2FA8FF"),
        Color.parseColor("#7C5CFF"),
    )

    fun dp(value: Float): Float = value * Resources.getSystem().displayMetrics.density
}

package com.abhiproooo.cosmos

/**
 * A brush preset is just numbers handed to the C++ core. Presets are app
 * settings, not document state, so they live on the Kotlin edge; the strokes
 * they produce are vector points and store their own width/taper.
 */
data class BrushPreset(
    val name: String,
    val category: String,
    val width: Float,
    val opacity: Float,
    val hardness: Float,
    val taper: Float,
)

/** Freehand behaviour settings. Mirrors CanvasView::setTuning in C++. */
data class BrushTuning(
    val stabilizer: Float = 0.77f,
    val pressureAmount: Float = 1.0f,
    val simplify: Boolean = true,
    val snap: Boolean = true,
    val snapRadiusPx: Float = 24f,
    val taperStart: Boolean = false,
    val taperEnd: Boolean = false,
    val taperAmount: Float = 0f,
    val fill: Boolean = false,
)

object BrushLibrary {
    val categories = listOf("All", "Sketch", "Ink", "Marker", "Vector", "Airbrush", "Fluid")

    val presets = listOf(
        BrushPreset("Pencil (Soft)", "Sketch", 3f, 0.85f, 0.35f, 0.92f),
        BrushPreset("Pencil (Hard)", "Sketch", 2f, 1.00f, 0.80f, 0.92f),
        BrushPreset("Graphite", "Sketch", 8f, 0.55f, 0.45f, 0.90f),
        BrushPreset("Dip Pen (Soft)", "Ink", 0.6f, 1.00f, 0.70f, 0.92f),
        BrushPreset("Dip Pen (Hard)", "Ink", 3f, 1.00f, 0.95f, 0.94f),
        BrushPreset("Ink Bleed", "Ink", 6f, 0.95f, 0.55f, 0.88f),
        BrushPreset("Felt Tip", "Marker", 8f, 1.00f, 0.85f, 0.55f),
        BrushPreset("Marker Soft", "Marker", 26f, 0.90f, 0.60f, 0.40f),
        BrushPreset("Highlighter", "Marker", 40f, 0.40f, 0.50f, 0.20f),
        BrushPreset("Vector Line", "Vector", 4f, 1.00f, 1.00f, 0.05f),
        BrushPreset("Vector Bold", "Vector", 16f, 1.00f, 1.00f, 0.05f),
        BrushPreset("Airbrush", "Airbrush", 48f, 0.35f, 0.05f, 0.00f),
        BrushPreset("Airbrush Fine", "Airbrush", 20f, 0.50f, 0.15f, 0.00f),
        BrushPreset("Watercolor", "Fluid", 52f, 0.45f, 0.10f, 0.10f),
        BrushPreset("Impasto", "Fluid", 36f, 0.95f, 0.30f, 0.25f),
    )

    fun visible(category: String): List<BrushPreset> =
        if (category == "All") presets else presets.filter { it.category == category }
}

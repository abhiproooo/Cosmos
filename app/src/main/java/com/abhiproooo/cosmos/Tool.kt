package com.abhiproooo.cosmos

/** How a tool behaves when a single finger lands on the canvas. */
enum class ToolKind {
    /** One finger pans; the canvas is not edited. */
    NAVIGATION,

    /** One finger draws a vector stroke. */
    INK,

    /** One finger erases whole strokes. */
    ERASE,

    /** One finger draws a lasso, then selects strokes inside it. */
    SELECT,

    /** One finger samples a colour from the nearest stroke. */
    PICK,

    /** One finger places/edits vector anchors and Bezier handles. */
    VECTOR,

    /** One finger rubber-bands a vector shape. */
    SHAPE,

    /** One finger fills a closed shape. */
    FILL,

    /** Present in the palette, arrives in a later phase. */
    LATER,
}

/**
 * Editor tools. [nativeId] is mirrored by `CanvasView::ToolId` in C++ and must
 * not be renumbered without changing both sides.
 */
enum class Tool(
    val label: String,
    val nativeId: Int,
    val kind: ToolKind,
    val defaultWidth: Float = 8f,
) {
    PAN("Move", 0, ToolKind.NAVIGATION),
    PENCIL("Pencil", 1, ToolKind.INK, 4f),
    BRUSH("Brush", 2, ToolKind.INK, 10f),
    MARKER("Marker", 3, ToolKind.INK, 26f),
    ERASER("Eraser", 4, ToolKind.ERASE, 18f),
    LASSO("Lasso", 5, ToolKind.SELECT),
    FILL("Fill", 6, ToolKind.FILL),
    TEXT("Text", 7, ToolKind.LATER),
    SHAPE("Shape", 8, ToolKind.LATER),
    EYEDROPPER("Eyedropper", 9, ToolKind.PICK),
    PEN("Pen", 10, ToolKind.VECTOR, 4f),
    NODE("Edit", 11, ToolKind.VECTOR),
    RECT("Rectangle", 12, ToolKind.SHAPE, 4f),
    ELLIPSE("Ellipse", 13, ToolKind.SHAPE, 4f),
    LINE("Line", 14, ToolKind.SHAPE, 4f),
    POINT("Add Point", 15, ToolKind.VECTOR),
    TRANSFORM("Transform", 16, ToolKind.VECTOR),
    CURVATURE("Curvature", 17, ToolKind.VECTOR),
    ;

    val isNavigation: Boolean get() = kind == ToolKind.NAVIGATION

    /** True when the size and opacity sliders apply. */
    val hasSize: Boolean get() = kind == ToolKind.INK || kind == ToolKind.ERASE ||
        kind == ToolKind.VECTOR || kind == ToolKind.SHAPE
}

package com.abhiproooo.cosmos

/**
 * Editor tools. Only [PAN] currently drives the canvas; the drawing tools are
 * selectable now and become live in Phase 2 (ink engine).
 */
enum class Tool(val label: String) {
    PAN("Move"),
    PENCIL("Pencil"),
    BRUSH("Brush"),
    ERASER("Eraser"),
    FILL("Fill"),
    SHAPE("Shape"),
    TEXT("Text"),
    ;

    val isNavigation: Boolean get() = this == PAN
}

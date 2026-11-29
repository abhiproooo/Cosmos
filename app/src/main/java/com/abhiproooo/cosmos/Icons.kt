package com.abhiproooo.cosmos

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/** Every glyph the chrome can draw. */
enum class Icon {
    MOVE, PENCIL, BRUSH, MARKER, ERASER, LASSO, FILL, TEXT, SHAPE, EYEDROPPER,
    PEN, NODE, RECT, ELLIPSE, LINE,
    UNDO, REDO, FIT, MORE, TRASH, CLOSE, DESELECT, LAYERS, SWATCH,
}

fun iconFor(tool: Tool): Icon = when (tool) {
    Tool.PAN -> Icon.MOVE
    Tool.PENCIL -> Icon.PENCIL
    Tool.BRUSH -> Icon.BRUSH
    Tool.MARKER -> Icon.MARKER
    Tool.ERASER -> Icon.ERASER
    Tool.LASSO -> Icon.LASSO
    Tool.FILL -> Icon.FILL
    Tool.TEXT -> Icon.TEXT
    Tool.SHAPE -> Icon.SHAPE
    Tool.EYEDROPPER -> Icon.EYEDROPPER
    Tool.PEN -> Icon.PEN
    Tool.NODE -> Icon.NODE
    Tool.RECT -> Icon.RECT
    Tool.ELLIPSE -> Icon.ELLIPSE
    Tool.LINE -> Icon.LINE
    Tool.POINT -> Icon.NODE
    Tool.TRANSFORM -> Icon.MOVE
    Tool.CURVATURE -> Icon.NODE
}

/**
 * Vector glyphs, drawn with the platform canvas so the chrome needs no assets
 * and scales crisply on every density.
 */
object Icons {

    fun draw(
        canvas: Canvas,
        icon: Icon,
        cx: Float,
        cy: Float,
        size: Float,
        color: Int,
        fill: Paint,
        stroke: Paint,
        path: Path,
    ) {
        val s = size
        fill.color = color
        fill.style = Paint.Style.FILL
        stroke.color = color
        stroke.style = Paint.Style.STROKE
        stroke.strokeWidth = Theme.dp(1.7f)
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeJoin = Paint.Join.ROUND
        path.reset()

        when (icon) {
            Icon.MOVE -> {
                val arm = s * 0.66f
                canvas.drawLine(cx, cy - arm, cx, cy + arm, stroke)
                canvas.drawLine(cx - arm, cy, cx + arm, cy, stroke)
                val head = s * 0.30f
                val tips = floatArrayOf(
                    cx, cy - s, cx - head, cy - s + head, cx + head, cy - s + head,
                    cx, cy + s, cx - head, cy + s - head, cx + head, cy + s - head,
                    cx - s, cy, cx - s + head, cy - head, cx - s + head, cy + head,
                    cx + s, cy, cx + s - head, cy - head, cx + s - head, cy + head,
                )
                var i = 0
                while (i < tips.size) {
                    path.moveTo(tips[i], tips[i + 1])
                    path.lineTo(tips[i + 2], tips[i + 3])
                    path.lineTo(tips[i + 4], tips[i + 5])
                    path.close()
                    i += 6
                }
                canvas.drawPath(path, fill)
            }

            Icon.PENCIL -> {
                canvas.save()
                canvas.rotate(-40f, cx, cy)
                val half = s * 0.26f
                canvas.drawRoundRect(
                    cx - half, cy - s * 0.95f, cx + half, cy + s * 0.25f,
                    Theme.dp(1.5f), Theme.dp(1.5f), fill,
                )
                path.moveTo(cx - half, cy + s * 0.25f)
                path.lineTo(cx + half, cy + s * 0.25f)
                path.lineTo(cx, cy + s * 0.95f)
                path.close()
                canvas.drawPath(path, fill)
                canvas.restore()
            }

            Icon.BRUSH -> {
                canvas.save()
                canvas.rotate(-40f, cx, cy)
                canvas.drawRoundRect(
                    cx - s * 0.20f, cy - s * 0.95f, cx + s * 0.20f, cy + s * 0.15f,
                    Theme.dp(2f), Theme.dp(2f), fill,
                )
                path.moveTo(cx - s * 0.34f, cy + s * 0.15f)
                path.lineTo(cx + s * 0.34f, cy + s * 0.15f)
                path.lineTo(cx + s * 0.16f, cy + s * 0.95f)
                path.quadTo(cx, cy + s * 1.05f, cx - s * 0.16f, cy + s * 0.95f)
                path.close()
                canvas.drawPath(path, fill)
                canvas.restore()
            }

            Icon.MARKER -> {
                canvas.save()
                canvas.rotate(-40f, cx, cy)
                canvas.drawRoundRect(
                    cx - s * 0.34f, cy - s * 0.85f, cx + s * 0.34f, cy + s * 0.30f,
                    Theme.dp(2f), Theme.dp(2f), fill,
                )
                path.moveTo(cx - s * 0.34f, cy + s * 0.30f)
                path.lineTo(cx + s * 0.34f, cy + s * 0.30f)
                path.lineTo(cx + s * 0.34f, cy + s * 0.62f)
                path.lineTo(cx - s * 0.34f, cy + s * 0.85f)
                path.close()
                canvas.drawPath(path, fill)
                canvas.restore()
            }

            Icon.ERASER -> {
                canvas.save()
                canvas.rotate(-38f, cx, cy)
                canvas.drawRoundRect(
                    cx - s * 0.82f, cy - s * 0.46f, cx + s * 0.82f, cy + s * 0.46f,
                    Theme.dp(3f), Theme.dp(3f), fill,
                )
                val inner = Paint(stroke)
                inner.color = Theme.surface
                inner.strokeWidth = Theme.dp(1.5f)
                canvas.drawLine(cx - s * 0.18f, cy - s * 0.46f, cx - s * 0.18f, cy + s * 0.46f, inner)
                canvas.restore()
            }

            Icon.LASSO -> {
                path.moveTo(cx + s * 0.55f, cy - s * 0.55f)
                path.cubicTo(
                    cx - s * 0.30f, cy - s * 0.95f,
                    cx - s * 0.95f, cy - s * 0.10f,
                    cx - s * 0.40f, cy + s * 0.45f,
                )
                path.cubicTo(
                    cx + s * 0.10f, cy + s * 0.90f,
                    cx + s * 0.95f, cy + s * 0.30f,
                    cx + s * 0.55f, cy - s * 0.20f,
                )
                canvas.drawPath(path, stroke)
                path.reset()
                path.moveTo(cx - s * 0.40f, cy + s * 0.45f)
                path.lineTo(cx - s * 0.60f, cy + s * 0.92f)
                canvas.drawPath(path, stroke)
            }

            Icon.FILL -> {
                canvas.save()
                canvas.rotate(-35f, cx, cy)
                canvas.drawRoundRect(
                    cx - s * 0.55f, cy - s * 0.62f, cx + s * 0.55f, cy + s * 0.62f,
                    Theme.dp(2f), Theme.dp(2f), fill,
                )
                canvas.restore()
                val drop = Path()
                drop.moveTo(cx + s * 0.62f, cy + s * 0.20f)
                drop.quadTo(cx + s * 0.90f, cy + s * 0.62f, cx + s * 0.62f, cy + s * 0.78f)
                drop.quadTo(cx + s * 0.34f, cy + s * 0.62f, cx + s * 0.62f, cy + s * 0.20f)
                drop.close()
                canvas.drawPath(drop, fill)
            }

            Icon.TEXT -> {
                val wide = s * 0.80f
                stroke.strokeWidth = Theme.dp(2.2f)
                canvas.drawLine(cx - wide, cy - s * 0.72f, cx + wide, cy - s * 0.72f, stroke)
                canvas.drawLine(cx, cy - s * 0.72f, cx, cy + s * 0.78f, stroke)
                stroke.strokeWidth = Theme.dp(1.7f)
            }

            Icon.SHAPE -> {
                canvas.drawRoundRect(
                    cx - s * 0.78f, cy - s * 0.78f, cx + s * 0.78f, cy + s * 0.78f,
                    Theme.dp(3f), Theme.dp(3f), stroke,
                )
            }

            Icon.EYEDROPPER -> {
                canvas.save()
                canvas.rotate(-40f, cx, cy)
                canvas.drawRoundRect(
                    cx - s * 0.16f, cy - s * 0.20f, cx + s * 0.16f, cy + s * 0.85f,
                    Theme.dp(2f), Theme.dp(2f), fill,
                )
                canvas.drawRoundRect(
                    cx - s * 0.40f, cy - s * 0.85f, cx + s * 0.40f, cy - s * 0.20f,
                    Theme.dp(4f), Theme.dp(4f), fill,
                )
                canvas.restore()
            }

            Icon.PEN -> {
                canvas.save()
                canvas.rotate(-45f, cx, cy)
                path.moveTo(cx, cy - s * 0.85f)
                path.lineTo(cx - s * 0.30f, cy + s * 0.10f)
                path.lineTo(cx, cy + s * 0.85f)
                path.lineTo(cx + s * 0.30f, cy + s * 0.10f)
                path.close()
                canvas.drawPath(path, stroke)
                canvas.drawCircle(cx, cy + s * 0.10f, s * 0.13f, fill)
                canvas.restore()
            }

            Icon.NODE -> {
                canvas.drawCircle(cx, cy, s * 0.22f, fill)
                val r = s * 0.72f
                canvas.drawLine(cx - r, cy, cx + r, cy, stroke)
                canvas.drawLine(cx, cy - r, cx, cy + r, stroke)
                canvas.drawCircle(cx - r, cy, s * 0.15f, fill)
                canvas.drawCircle(cx + r, cy, s * 0.15f, fill)
                canvas.drawCircle(cx, cy - r, s * 0.15f, fill)
                canvas.drawCircle(cx, cy + r, s * 0.15f, fill)
            }

            Icon.RECT -> {
                canvas.drawRoundRect(
                    cx - s * 0.80f, cy - s * 0.62f, cx + s * 0.80f, cy + s * 0.62f,
                    Theme.dp(2f), Theme.dp(2f), stroke,
                )
                val r = s * 0.14f
                canvas.drawCircle(cx - s * 0.80f, cy - s * 0.62f, r, fill)
                canvas.drawCircle(cx + s * 0.80f, cy - s * 0.62f, r, fill)
                canvas.drawCircle(cx + s * 0.80f, cy + s * 0.62f, r, fill)
                canvas.drawCircle(cx - s * 0.80f, cy + s * 0.62f, r, fill)
            }

            Icon.ELLIPSE -> {
                val oval = RectF(cx - s * 0.82f, cy - s * 0.62f, cx + s * 0.82f, cy + s * 0.62f)
                canvas.drawOval(oval, stroke)
                val r = s * 0.14f
                canvas.drawCircle(oval.right, cy, r, fill)
                canvas.drawCircle(cx, oval.top, r, fill)
                canvas.drawCircle(oval.left, cy, r, fill)
                canvas.drawCircle(cx, oval.bottom, r, fill)
            }

            Icon.LINE -> {
                canvas.drawLine(cx - s * 0.80f, cy + s * 0.55f, cx + s * 0.80f, cy - s * 0.55f, stroke)
                canvas.drawCircle(cx - s * 0.80f, cy + s * 0.55f, s * 0.16f, fill)
                canvas.drawCircle(cx + s * 0.80f, cy - s * 0.55f, s * 0.16f, fill)
            }

            Icon.UNDO, Icon.REDO -> {
                val mirror = if (icon == Icon.REDO) -1f else 1f
                val r = RectF(cx - s * 0.72f, cy - s * 0.60f, cx + s * 0.72f, cy + s * 0.60f)
                canvas.save()
                canvas.scale(mirror, 1f, cx, cy)
                canvas.drawArc(r, 200f, 140f, false, stroke)
                path.moveTo(cx - s * 0.78f, cy - s * 0.06f)
                path.lineTo(cx - s * 0.46f, cy - s * 0.06f)
                path.lineTo(cx - s * 0.62f, cy + s * 0.26f)
                path.close()
                canvas.drawPath(path, fill)
                canvas.restore()
            }

            Icon.FIT -> {
                val l = cx - s * 0.85f
                val t = cy - s * 0.85f
                val r = cx + s * 0.85f
                val b = cy + s * 0.85f
                val arm = s * 0.42f
                path.moveTo(l, t + arm); path.lineTo(l, t); path.lineTo(l + arm, t)
                path.moveTo(r - arm, t); path.lineTo(r, t); path.lineTo(r, t + arm)
                path.moveTo(r, b - arm); path.lineTo(r, b); path.lineTo(r - arm, b)
                path.moveTo(l + arm, b); path.lineTo(l, b); path.lineTo(l, b - arm)
                canvas.drawPath(path, stroke)
            }

            Icon.MORE -> {
                val dot = s * 0.16f
                canvas.drawCircle(cx - s * 0.55f, cy, dot, fill)
                canvas.drawCircle(cx, cy, dot, fill)
                canvas.drawCircle(cx + s * 0.55f, cy, dot, fill)
            }

            Icon.TRASH -> {
                canvas.drawLine(cx - s * 0.75f, cy - s * 0.55f, cx + s * 0.75f, cy - s * 0.55f, stroke)
                canvas.drawLine(cx - s * 0.30f, cy - s * 0.55f, cx - s * 0.30f, cy - s * 0.82f, stroke)
                canvas.drawLine(cx + s * 0.30f, cy - s * 0.55f, cx + s * 0.30f, cy - s * 0.82f, stroke)
                canvas.drawLine(cx - s * 0.30f, cy - s * 0.82f, cx + s * 0.30f, cy - s * 0.82f, stroke)
                path.moveTo(cx - s * 0.58f, cy - s * 0.55f)
                path.lineTo(cx - s * 0.44f, cy + s * 0.82f)
                path.lineTo(cx + s * 0.44f, cy + s * 0.82f)
                path.lineTo(cx + s * 0.58f, cy - s * 0.55f)
                canvas.drawPath(path, stroke)
            }

            Icon.CLOSE, Icon.DESELECT -> {
                val r = s * 0.62f
                canvas.drawLine(cx - r, cy - r, cx + r, cy + r, stroke)
                canvas.drawLine(cx + r, cy - r, cx - r, cy + r, stroke)
            }

            Icon.LAYERS -> {
                val w = s * 0.80f
                val h = s * 0.42f
                canvas.drawRoundRect(cx - w, cy - h * 2.1f, cx + w, cy - h * 1.1f, Theme.dp(2f), Theme.dp(2f), stroke)
                canvas.drawRoundRect(cx - w, cy - h * 0.5f, cx + w, cy + h * 0.5f, Theme.dp(2f), Theme.dp(2f), stroke)
                canvas.drawRoundRect(cx - w, cy + h * 1.1f, cx + w, cy + h * 2.1f, Theme.dp(2f), Theme.dp(2f), stroke)
            }

            Icon.SWATCH -> {
                canvas.drawCircle(cx, cy, s * 0.82f, fill)
            }
        }
    }
}

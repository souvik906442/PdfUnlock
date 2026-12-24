package com.example.pdfunlock

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface

/** Returns [src] itself when nothing was changed. Call off the main thread. */
internal fun renderEdit(src: Bitmap, s: EditState): Bitmap {
    if (s == EditState()) return src
    val w = src.width
    val h = src.height
    val out = src.copy(Bitmap.Config.ARGB_8888, true) ?: error("Not enough memory")

    if (s.changesColor) {
        // in strips, so a large photo does not need a second full-size array
        val strip = 128
        val px = IntArray(w * strip)
        var y = 0
        while (y < h) {
            val rows = minOf(strip, h - y)
            out.getPixels(px, 0, w, 0, y, w, rows)
            adjustPixels(px, w * rows, s)
            out.setPixels(px, 0, w, 0, y, w, rows)
            y += rows
        }
    }

    val canvas = Canvas(out)
    val side = minOf(w, h).toFloat()
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    for (st in s.strokes) {
        if (st.points.size < 2) continue
        line.color = st.color
        line.strokeWidth = st.width * side
        val path = Path()
        path.moveTo(st.points[0] * w, st.points[1] * h)
        // the extra lineTo makes a single tap show as a dot
        path.lineTo(st.points[0] * w + 0.1f, st.points[1] * h)
        var i = 2
        while (i + 1 < st.points.size) {
            path.lineTo(st.points[i] * w, st.points[i + 1] * h)
            i += 2
        }
        canvas.drawPath(path, line)
    }

    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    for (t in s.texts) {
        ink.color = t.color
        ink.textSize = t.size * side
        ink.setShadowLayer(ink.textSize / 12, 0f, 0f, 0x80000000.toInt())
        canvas.drawText(t.text, t.x * w, t.y * h - (ink.ascent() + ink.descent()) / 2, ink)
    }

    if (s.frame == Frame.None) return out
    val (l, t, r, b) = frameInsets(s.frame, w, h)
    val framed = Bitmap.createBitmap(w + l + r, h + t + b, Bitmap.Config.ARGB_8888)
    Canvas(framed).apply {
        drawColor(if (s.frame == Frame.Black) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
        drawBitmap(out, l.toFloat(), t.toFloat(), null)
    }
    return framed
}

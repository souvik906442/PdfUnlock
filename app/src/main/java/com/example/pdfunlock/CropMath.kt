package com.example.pdfunlock

/** Crop box as fractions (0..1) of the picture, so it does not depend on screen size. */
internal data class CropBox(val l: Float = 0f, val t: Float = 0f, val r: Float = 1f, val b: Float = 1f) {

    /**
     * Moves the sides named in [edges] by (dx, dy); with no sides the whole box moves.
     * [minW] and [minH] are the smallest allowed size, also as fractions.
     */
    fun drag(edges: Int, dx: Float, dy: Float, minW: Float, minH: Float): CropBox {
        if (edges == 0) {
            val x = dx.coerceIn(-l, 1f - r)
            val y = dy.coerceIn(-t, 1f - b)
            return CropBox(l + x, t + y, r + x, b + y)
        }
        val mw = minW.coerceAtMost(r - l)
        val mh = minH.coerceAtMost(b - t)
        return CropBox(
            if (edges and LEFT != 0) (l + dx).coerceIn(0f, r - mw) else l,
            if (edges and TOP != 0) (t + dy).coerceIn(0f, b - mh) else t,
            if (edges and RIGHT != 0) (r + dx).coerceIn(l + mw, 1f) else r,
            if (edges and BOTTOM != 0) (b + dy).coerceIn(t + mh, 1f) else b
        )
    }

    /** x, y, width, height in pixels of a [w] x [h] picture, always inside it. */
    fun pixels(w: Int, h: Int): IntArray {
        val x = Math.round(l * w).coerceIn(0, w - 1)
        val y = Math.round(t * h).coerceIn(0, h - 1)
        return intArrayOf(
            x, y,
            (Math.round(r * w) - x).coerceIn(1, w - x),
            (Math.round(b * h) - y).coerceIn(1, h - y)
        )
    }

    companion object {
        const val LEFT = 1
        const val TOP = 2
        const val RIGHT = 4
        const val BOTTOM = 8
    }
}

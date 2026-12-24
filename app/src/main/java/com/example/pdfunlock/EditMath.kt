package com.example.pdfunlock

/** Everything the editor does to a picture. Positions and sizes are fractions, so preview and save match. */
internal data class EditState(
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val vibrance: Float = 0f,
    val saturation: Float = 0f,
    val highlights: Float = 0f,
    val filter: Filter = Filter.None,
    val frame: Frame = Frame.None,
    val strokes: List<Stroke2> = emptyList(),
    val texts: List<TextItem> = emptyList()
) {
    val changesColor: Boolean
        get() = exposure != 0f || contrast != 0f || vibrance != 0f || saturation != 0f ||
            highlights != 0f || filter != Filter.None
}

internal enum class Filter(val label: String) {
    None("Original"), Mono("B&W"), Sepia("Sepia"), Warm("Warm"), Cool("Cool"), Fade("Fade")
}

internal enum class Frame(val label: String) {
    None("None"), White("White"), Black("Black"), Polaroid("Polaroid")
}

/** A drawn line: [points] is x0,y0,x1,y1... as fractions of the picture, [width] of its shorter side. */
internal data class Stroke2(val points: List<Float>, val color: Int, val width: Float)

/** Text centred on (x, y); [size] is a fraction of the shorter side. */
internal data class TextItem(val text: String, val x: Float, val y: Float, val size: Float, val color: Int)

/** Border added around a w x h picture: left, top, right, bottom in pixels. */
internal fun frameInsets(frame: Frame, w: Int, h: Int): IntArray {
    val m = minOf(w, h)
    fun part(f: Float) = Math.round(m * f)
    return when (frame) {
        Frame.None -> intArrayOf(0, 0, 0, 0)
        Frame.White, Frame.Black -> part(0.04f).let { intArrayOf(it, it, it, it) }
        Frame.Polaroid -> part(0.05f).let { intArrayOf(it, it, it, part(0.2f)) }
    }
}

/** Changes the colours of ARGB pixels in place. All sliders run from -1 to 1. */
internal fun adjustPixels(px: IntArray, count: Int, s: EditState) {
    val gain = Math.pow(2.0, s.exposure.toDouble()).toFloat()
    val contrast = 1f + s.contrast * 0.8f
    for (i in 0 until count) {
        val c = px[i]
        var r = ((c shr 16) and 255) * gain
        var g = ((c shr 8) and 255) * gain
        var b = (c and 255) * gain

        if (s.highlights != 0f) {
            // only the bright half is affected
            val weight = (luma(r, g, b) / 127.5f - 1f).coerceIn(0f, 1f)
            val add = s.highlights * weight * 64f
            r += add; g += add; b += add
        }

        r = ((r - 128f) * contrast + 128f).coerceIn(0f, 255f)
        g = ((g - 128f) * contrast + 128f).coerceIn(0f, 255f)
        b = ((b - 128f) * contrast + 128f).coerceIn(0f, 255f)

        if (s.saturation != 0f || s.vibrance != 0f) {
            // vibrance acts more on dull colours than on already vivid ones
            val dull = 1f - (maxOf(r, g, b) - minOf(r, g, b)) / 255f
            val k = (1f + s.saturation) * (1f + s.vibrance * dull)
            val l = luma(r, g, b)
            r = l + (r - l) * k
            g = l + (g - l) * k
            b = l + (b - l) * k
        }

        when (s.filter) {
            Filter.None -> {}
            Filter.Mono -> { val l = luma(r, g, b); r = l; g = l; b = l }
            Filter.Sepia -> { val l = luma(r, g, b); r = l * 1.07f + 16f; g = l * 0.95f + 8f; b = l * 0.76f }
            Filter.Warm -> { r *= 1.10f; g *= 1.02f; b *= 0.86f }
            Filter.Cool -> { r *= 0.88f; g *= 1.01f; b *= 1.12f }
            Filter.Fade -> { r = r * 0.78f + 40f; g = g * 0.78f + 40f; b = b * 0.78f + 40f }
        }
        px[i] = (c and 0xFF000000.toInt()) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
    }
}

private fun luma(r: Float, g: Float, b: Float) = 0.299f * r + 0.587f * g + 0.114f * b
private fun byte(v: Float) = (v + 0.5f).toInt().coerceIn(0, 255)

/** Undo / redo. */
internal data class History<T>(val present: T, val past: List<T> = emptyList(), val future: List<T> = emptyList()) {
    fun push(next: T): History<T> =
        if (next == present) this else History(next, (past + present).takeLast(50))

    fun undo(): History<T> =
        if (past.isEmpty()) this else History(past.last(), past.dropLast(1), listOf(present) + future)

    fun redo(): History<T> =
        if (future.isEmpty()) this else History(future.first(), past + present, future.drop(1))
}

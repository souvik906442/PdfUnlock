package com.example.pdfunlock

/** A box on a page, all sides as fractions (0..1) of the page. */
internal data class TextBox(val l: Float, val t: Float, val r: Float, val b: Float)

/** The text of one page; [boxes] has one entry per character (null for added spaces). [ratio] is height / width. */
internal class PageText(val text: String, val boxes: List<TextBox?>, val ratio: Float)

internal class Match(val page: Int, val boxes: List<TextBox>, val ratio: Float)

/** Every place [query] appears, ignoring case and extra spaces. */
internal fun findInPage(page: Int, content: PageText, query: String): List<Match> {
    val wanted = query.trim().replace(Regex("\\s+"), " ")
    if (wanted.isEmpty()) return emptyList()
    val out = ArrayList<Match>()
    var from = content.text.indexOf(wanted, 0, ignoreCase = true)
    while (from >= 0) {
        val boxes = join((from until from + wanted.length).mapNotNull { content.boxes.getOrNull(it) })
        if (boxes.isNotEmpty()) out.add(Match(page, boxes, content.ratio))
        from = content.text.indexOf(wanted, from + wanted.length, ignoreCase = true)
    }
    return out
}

/** Joins the boxes of neighbouring letters into one box per line. */
private fun join(letters: List<TextBox>): List<TextBox> {
    val out = ArrayList<TextBox>()
    for (b in letters) {
        val last = out.lastOrNull()
        val middle = (b.t + b.b) / 2
        if (last != null && middle > last.t && middle < last.b && b.l >= last.l) {
            out[out.lastIndex] = TextBox(last.l, minOf(last.t, b.t), maxOf(last.r, b.r), maxOf(last.b, b.b))
        } else {
            out.add(b)
        }
    }
    return out
}

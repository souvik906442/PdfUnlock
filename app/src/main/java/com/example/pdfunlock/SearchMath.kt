package com.example.pdfunlock

/** A box on a page, all sides as fractions (0..1) of the page. */
internal data class TextBox(val l: Float, val t: Float, val r: Float, val b: Float)

/** The text of one page; [boxes] has one entry per character (null for added spaces). [ratio] is height / width. */
internal class PageText(val text: String, val boxes: List<TextBox?>, val ratio: Float)

internal class Match(val page: Int, val boxes: List<TextBox>, val ratio: Float)

/** Every place [query] appears, ignoring case and extra spaces. */
internal fun findInPage(page: Int, content: PageText, query: String): List<Match> {
    var wanted = plain(query.trim().replace(Regex("\\s+"), " ")).first
    if (wanted.isEmpty()) return emptyList()
    var (text, from) = plain(content.text)

    if (wanted.any { it in '\u0980'..'\u09FF' }) {
        // Bengali words often come out of a PDF broken apart, so spaces are ignored
        wanted = wanted.replace(" ", "")
        val kept = text.indices.filter { text[it] != ' ' }
        text = String(CharArray(kept.size) { text[kept[it]] })
        from = IntArray(kept.size) { from[kept[it]] }
    }

    // a PDF may hold Bengali vowel signs as typed, or in the order they are drawn
    val starts = sortedMapOf<Int, Int>()
    for (form in setOf(wanted, drawnOrder(wanted))) {
        var at = text.indexOf(form, 0, ignoreCase = true)
        while (at >= 0) {
            starts[at] = form.length
            at = text.indexOf(form, at + form.length, ignoreCase = true)
        }
    }

    return starts.mapNotNull { (start, length) ->
        val boxes = join((start until start + length).mapNotNull { content.boxes.getOrNull(from[it]) })
        if (boxes.isEmpty()) null else Match(page, boxes, content.ratio)
    }
}

/** Writes each Bengali letter one way only. Also returns where every new character came from. */
private fun plain(s: String): Pair<String, IntArray> {
    val out = StringBuilder()
    val from = ArrayList<Int>()
    s.forEachIndexed { i, c ->
        val parts = when (c) {
            '\u09DC' -> "\u09A1\u09BC"
            '\u09DD' -> "\u09A2\u09BC"
            '\u09DF' -> "\u09AF\u09BC"
            '\u09CB' -> "\u09C7\u09BE"
            '\u09CC' -> "\u09C7\u09D7"
            '\u200C', '\u200D' -> ""
            else -> c.toString()
        }
        out.append(parts)
        repeat(parts.length) { from.add(i) }
    }
    return out.toString() to from.toIntArray()
}

// ি ে ৈ are drawn to the left of the whole consonant cluster they follow in typed text
private val LEFT_VOWEL = Regex(
    "((?:[\u0995-\u09B9]\u09BC?\u09CD)*[\u0995-\u09B9]\u09BC?)([\u09BF\u09C7\u09C8])"
)

private fun drawnOrder(s: String): String = LEFT_VOWEL.replace(s) { it.groupValues[2] + it.groupValues[1] }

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

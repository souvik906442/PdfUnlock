package com.example.pdfunlock

/*
 * Word often writes a wrong character table for Bengali fonts into a PDF (থ comes out as র্).
 * The embedded font still knows which letter every glyph is, so the text is read from there.
 */

/** Glyph number -> the letters it stands for, taken from a TrueType font's cmap and GSUB tables. */
internal fun glyphLetters(font: ByteArray): Map<Int, String> {
    fun u16(at: Int) = ((font[at].toInt() and 255) shl 8) or (font[at + 1].toInt() and 255)
    fun s16(at: Int) = u16(at).toShort().toInt()
    fun u32(at: Int) = (u16(at) shl 16) or u16(at + 2)

    val tables = HashMap<String, Int>()
    for (i in 0 until u16(4)) {
        val e = 12 + 16 * i
        tables[String(font, e, 4, Charsets.ISO_8859_1)] = u32(e + 8)
    }
    val out = HashMap<Int, String>()

    val cmap = tables["cmap"] ?: return out
    for (i in 0 until u16(cmap + 2)) {
        val table = cmap + u32(cmap + 4 + 8 * i + 4)
        if (u16(table) != 4) continue
        val segments = u16(table + 6) / 2
        val ends = table + 14
        val starts = ends + 2 * segments + 2
        val deltas = starts + 2 * segments
        val offsets = deltas + 2 * segments
        for (s in 0 until segments) {
            val from = u16(starts + 2 * s)
            val to = u16(ends + 2 * s)
            val offset = u16(offsets + 2 * s)
            for (code in from..minOf(to, 0xFFFE)) {
                var glyph = if (offset == 0) code else u16(offsets + 2 * s + offset + 2 * (code - from))
                if (glyph != 0 || offset == 0) glyph = (glyph + u16(deltas + 2 * s)) and 0xFFFF
                if (glyph != 0) out.getOrPut(glyph) { code.toChar().toString() }
            }
        }
        break
    }

    val gsub = tables["GSUB"] ?: return out
    val lookups = gsub + u16(gsub + 8)

    fun covered(table: Int): List<Int> =
        if (u16(table) == 1) {
            List(u16(table + 2)) { u16(table + 4 + 2 * it) }
        } else {
            (0 until u16(table + 2)).flatMap { (u16(table + 4 + 6 * it)..u16(table + 6 + 6 * it)).toList() }
        }

    // below-base and post-base shapes are typed hasant first (্য, ্র), half letters hasant last
    val features = gsub + u16(gsub + 6)
    val afterBase = HashSet<Int>()
    for (i in 0 until u16(features)) {
        val record = features + 2 + 6 * i
        if (String(font, record, 4, Charsets.ISO_8859_1) !in setOf("blwf", "pstf")) continue
        val feature = features + u16(record + 4)
        for (k in 0 until u16(feature + 2)) afterBase.add(u16(feature + 4 + 2 * k))
    }
    var hasantFirst = false

    fun apply(type: Int, at: Int) {
        when (type) {
            1 -> covered(at + u16(at + 2)).forEachIndexed { n, glyph ->
                val to = if (u16(at) == 1) (glyph + s16(at + 4)) and 0xFFFF else u16(at + 6 + 2 * n)
                out[glyph]?.let { out.getOrPut(to) { it } }
            }
            4 -> covered(at + u16(at + 2)).forEachIndexed { n, first ->
                val set = at + u16(at + 6 + 2 * n)
                for (k in 0 until u16(set)) {
                    val lig = set + u16(set + 2 + 2 * k)
                    val parts = listOf(first) + List(u16(lig + 2) - 1) { u16(lig + 4 + 2 * it) }
                    if (parts.all { it in out }) out.getOrPut(u16(lig)) {
                        var letters = parts.joinToString("") { out.getValue(it) }
                        if (hasantFirst && parts.size == 2 && letters.endsWith("\u09CD")) {
                            letters = "\u09CD" + letters.dropLast(1)
                        }
                        letters
                    }
                }
            }
            7 -> apply(u16(at + 2), at + u32(at + 4))
        }
    }

    // the hasant has no cmap entry in a trimmed font: it is what joins with র to make the reph
    val ra = out.entries.firstOrNull { it.value == "\u09B0" }?.key
    for (i in 0 until u16(lookups)) {
        val lookup = lookups + u16(lookups + 2 + 2 * i)
        if (u16(lookup) != 4) continue
        for (s in 0 until u16(lookup + 4)) {
            val at = lookup + u16(lookup + 6 + 2 * s)
            covered(at + u16(at + 2)).forEachIndexed { n, first ->
                val set = at + u16(at + 6 + 2 * n)
                for (k in 0 until u16(set)) {
                    val lig = set + u16(set + 2 + 2 * k)
                    if (first == ra && u16(lig + 2) == 2 && u16(lig + 4) !in out) out[u16(lig + 4)] = "\u09CD"
                }
            }
        }
    }

    // a ligature may be built from another ligature, so go over the rules until nothing new appears
    var before = -1
    while (out.size != before) {
        before = out.size
        for (i in 0 until u16(lookups)) {
            val lookup = lookups + u16(lookups + 2 + 2 * i)
            hasantFirst = i in afterBase
            for (s in 0 until u16(lookup + 4)) apply(u16(lookup), lookup + u16(lookup + 6 + 2 * s))
        }
    }
    return out
}

/** One drawn glyph: its letters, where it starts, its baseline, width and size (page units, y downwards). */
internal class Glyph(val letters: String, val x: Float, val y: Float, val width: Float, val size: Float)

/** Builds page text from glyphs in the order the file draws them, with Bengali put back in typing order. */
internal fun banglaPage(glyphs: List<Glyph>, width: Float, height: Float): PageText {
    val line = ArrayList<Pair<String, TextBox?>>()
    var last: Glyph? = null
    for (g in glyphs) {
        val prev = last
        if (prev != null && (kotlin.math.abs(g.y - prev.y) > g.size * 0.6f ||
                g.x - (prev.x + prev.width) > g.size * 0.25f || prev.x - g.x > g.size * 2)
        ) line.add(" " to null)
        val box = TextBox(g.x / width, (g.y - g.size * 0.9f) / height, (g.x + g.width) / width, (g.y + g.size * 0.3f) / height)
        line.add(g.letters to box)
        last = g
    }

    val text = StringBuilder()
    val boxes = ArrayList<TextBox?>()
    for ((letters, box) in typingOrder(line)) {
        for (c in letters) {
            text.append(c)
            boxes.add(if (c == ' ') null else box)
        }
    }
    return PageText(text.toString(), boxes, height / width)
}

private fun consonant(c: Char) = c in '\u0995'..'\u09B9' || c in '\u09DC'..'\u09DF' || c == '\u09CE'

/**
 * Drawn order to typed order: ি ে ৈ are drawn before their consonant cluster,
 * and the reph (র্ on top) after it.
 */
internal fun <T> typingOrder(drawn: List<Pair<String, T>>): List<Pair<String, T>> {
    val out = ArrayList<Pair<String, T>>()
    var waiting: Pair<String, T>? = null
    var i = 0
    while (i < drawn.size) {
        val item = drawn[i]
        val s = item.first
        when {
            s == "\u09BF" || s == "\u09C7" || s == "\u09C8" -> {
                waiting?.let { out.add(it) }
                waiting = item
            }
            s == "\u09B0\u09CD" -> {
                // step back over vowel signs to the start of the cluster it sits on
                var at = out.size
                while (at > 0 && out[at - 1].first.isNotEmpty() && !consonant(out[at - 1].first.first()) &&
                    out[at - 1].first.first() in '\u0981'..'\u09D7'
                ) at--
                if (at > 0 && out[at - 1].first.isNotEmpty() && consonant(out[at - 1].first.first())) at--
                while (at > 0 && out[at - 1].first.endsWith("\u09CD")) at--
                out.add(at, item)
            }
            else -> {
                out.add(item)
                val held = waiting
                // the cluster is complete after a consonant that does not end in hasant
                if (held != null && s.isNotEmpty() && !s.endsWith("\u09CD")) {
                    while (i + 1 < drawn.size && drawn[i + 1].first.length > 1 && drawn[i + 1].first.startsWith("\u09CD")) {
                        out.add(drawn[++i])
                    }
                    out.add(held)
                    waiting = null
                }
            }
        }
        i++
    }
    waiting?.let { out.add(it) }
    return out
}

/**
 * Collects glyphs as drawn. PDFs made by Chrome keep the real letters of a Bengali cluster in an
 * "ActualText" note around its glyphs; then that text stands for all of them.
 */
internal class Glyphs {
    val list = ArrayList<Glyph>()
    var hasActualText = false
        private set

    // one entry per open marked section: its text, or null for an ordinary section
    private val open = ArrayList<String?>()
    private val held = ArrayList<Glyph>()

    fun begin(actualText: String?) {
        open.add(actualText)
        if (actualText != null && actualText.any { it in '\u0980'..'\u09FF' }) hasActualText = true
    }

    fun add(glyph: Glyph) {
        if (open.any { it != null }) held.add(glyph) else list.add(glyph)
    }

    fun end() {
        if (open.isEmpty()) return
        val text = open.removeAt(open.lastIndex) ?: return
        if (open.any { it != null } || held.isEmpty()) return
        val left = held.minOf { it.x }
        list.add(Glyph(text, left, held[0].y, held.maxOf { it.x + it.width } - left, held[0].size))
        held.clear()
    }
}

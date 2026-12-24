package com.example.pdfunlock

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

internal class PdfSearchState {
    var open by mutableStateOf(false)
    var query by mutableStateOf("")
    var current by mutableStateOf(0)
    var matches by mutableStateOf<List<Match>>(emptyList())
    var reading by mutableStateOf(false)
    var failed by mutableStateOf(false)
    val pages = mutableStateListOf<PageText>()
    var complete = false

    fun reset() {
        open = false
        query = ""
        current = 0
        matches = emptyList()
        reading = false
        failed = false
        pages.clear()
        complete = false
    }

    fun type(text: String) {
        query = text
        current = 0
        matches = emptyList()
    }

    fun step(by: Int) {
        if (matches.isNotEmpty()) current = (current + by + matches.size) % matches.size
    }
}

private class Collector(private val fonts: HashMap<COSDictionary, Map<Int, String>>) : PDFTextStripper() {
    // every glyph as drawn, used instead of the normal text when the page has Bengali
    val glyphs = ArrayList<Glyph>()
    var bengali = false

    val text = StringBuilder()
    val boxes = ArrayList<TextBox?>()
    var width = 1f
    var height = 1f

    init {
        sortByPosition = true
    }

    /** The glyph's letters according to the embedded font, for Bengali fonts only. */
    private fun fromFont(p: TextPosition): String? = runCatching {
        val font = p.font as? PDType0Font ?: return null
        val letters = fonts.getOrPut(font.cosObject) {
            runCatching {
                val map = glyphLetters(font.fontDescriptor.fontFile2.toByteArray())
                if (map.values.any { it[0] in '\u0980'..'\u09FF' }) map else emptyMap()
            }.getOrDefault(emptyMap())
        }
        letters[font.codeToGID(p.characterCodes[0])]
    }.getOrNull()

    override fun processTextPosition(text: TextPosition) {
        val fixed = fromFont(text)
        if (fixed != null) bengali = true
        val letters = fixed ?: text.unicode
        if (letters != null) {
            glyphs.add(Glyph(letters, text.xDirAdj, text.yDirAdj, text.widthDirAdj, maxOf(text.fontSizeInPt, 3f)))
        }
        super.processTextPosition(text)
    }

    private fun space() {
        if (text.isNotEmpty() && text.last() != ' ') {
            text.append(' ')
            boxes.add(null)
        }
    }

    override fun writeString(string: String, textPositions: MutableList<TextPosition>) {
        for (p in textPositions) {
            val letters = p.unicode ?: continue
            val h = maxOf(p.heightDir, 3f)
            val box = TextBox(
                p.xDirAdj / width, (p.yDirAdj - h * 1.3f) / height,
                (p.xDirAdj + p.widthDirAdj) / width, (p.yDirAdj + h * 0.4f) / height
            )
            for (c in letters) {
                if (c.isWhitespace()) space()
                else {
                    text.append(c)
                    boxes.add(box)
                }
            }
        }
    }

    override fun writeWordSeparator() = space()
    override fun writeLineSeparator() = space()
}

/** Reads the text page by page, so results show up while a long file is still being read. */
private suspend fun readText(file: File, state: PdfSearchState) {
    withContext(Dispatchers.IO) {
        PDDocument.load(file).use { doc ->
            val fonts = HashMap<COSDictionary, Map<Int, String>>()
            for (i in state.pages.size until doc.numberOfPages) {
                coroutineContext.ensureActive()
                val page = doc.getPage(i)
                val turned = page.rotation % 180 != 0
                val strip = Collector(fonts)
                strip.width = if (turned) page.cropBox.height else page.cropBox.width
                strip.height = if (turned) page.cropBox.width else page.cropBox.height
                strip.startPage = i + 1
                strip.endPage = i + 1
                strip.getText(doc)
                val result =
                    if (strip.bengali) banglaPage(strip.glyphs, strip.width, strip.height)
                    else PageText(strip.text.toString(), strip.boxes, strip.height / strip.width)
                withContext(Dispatchers.Main) { state.pages.add(result) }
            }
        }
    }
}

/** Does the reading and matching while the search bar is open. [doc] identifies the open file. */
@Composable
internal fun PdfSearchWork(doc: Any, file: File, state: PdfSearchState) {
    LaunchedEffect(doc, state.open) {
        if (!state.open || state.complete) return@LaunchedEffect
        state.reading = true
        try {
            readText(file, state)
            state.complete = true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            state.failed = true
        }
        state.reading = false
    }
    LaunchedEffect(doc, state.query, state.pages.size) {
        val query = state.query
        val pages = state.pages.toList()
        if (state.reading) delay(100) else delay(200)
        state.matches = withContext(Dispatchers.Default) {
            pages.flatMapIndexed { i, page -> findInPage(i, page, query) }
        }
    }
}

/** Back and the search box at the top; the count and the arrows at the bottom. */
@Composable
internal fun BoxScope.SearchControls(p: Palette, state: PdfSearchState, top: Dp, bottom: Dp) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }

    Row(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = top + 8.dp, start = 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Round("←", p) { state.open = false }
        Row(
            Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(50)).background(p.frost)
                .border(1.dp, p.rim, RoundedCornerShape(50)).padding(start = 20.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = state.query,
                onValueChange = { state.type(it) },
                singleLine = true,
                textStyle = TextStyle(color = p.ink, fontSize = 18.sp),
                cursorBrush = SolidColor(p.ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                modifier = Modifier.weight(1f).focusRequester(focus),
                decorationBox = { field ->
                    if (state.query.isEmpty()) Text("Search in PDF", color = p.inkSoft, fontSize = 18.sp)
                    field()
                }
            )
            if (state.query.isNotEmpty()) {
                Text("✕", color = p.ink, fontSize = 20.sp, modifier = Modifier.clickable { state.type("") }.padding(12.dp))
            }
        }
    }

    val total = state.matches.size
    val line = when {
        state.failed -> "Couldn’t read the text"
        total > 0 -> "${state.current.coerceAtMost(total - 1) + 1} of $total" + if (state.reading) "…" else ""
        state.reading -> "Reading page ${state.pages.size + 1}…"
        state.pages.all { it.text.isBlank() } -> "No searchable text"
        state.query.isBlank() -> "Type to search"
        else -> "Not found"
    }
    // stays above the keyboard
    val above = Modifier.navigationBarsPadding().imePadding()
    Text(
        line, color = p.ink, fontSize = 15.sp,
        modifier = Modifier.align(Alignment.BottomStart).then(above).padding(start = 12.dp, bottom = bottom)
            .clip(RoundedCornerShape(50)).background(p.frost).border(1.dp, p.rim, RoundedCornerShape(50))
            .padding(horizontal = 18.dp, vertical = 15.dp)
    )
    Column(
        Modifier.align(Alignment.BottomEnd).then(above).padding(end = 12.dp, bottom = bottom),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Round("▲", p) { state.step(-1) }
        Round("▼", p) { state.step(1) }
    }
}

@Composable
private fun Round(symbol: String, p: Palette, onClick: () -> Unit) {
    Box(
        Modifier.size(52.dp).clip(CircleShape).background(p.frost).border(1.dp, p.rim, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(symbol, color = p.ink, fontSize = 20.sp)
    }
}

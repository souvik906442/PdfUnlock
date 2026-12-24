package com.example.pdfunlock

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val PREVIEW_SIDE = 1280
private val COLORS = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFFE53935, 0xFFFB8C00, 0xFFFDD835, 0xFF43A047, 0xFF1E88E5, 0xFF8E24AA
).map { it.toInt() }

private enum class Tool(val label: String) {
    Adjust("Adjust"), Filters("Filter"), Frames("Frame"), Draw("Draw"), Write("Text")
}

private class AdjustSlider(val label: String, val get: (EditState) -> Float, val set: (EditState, Float) -> EditState)

private val SLIDES = listOf(
    AdjustSlider("Exposure", { it.exposure }) { s, v -> s.copy(exposure = v) },
    AdjustSlider("Contrast", { it.contrast }) { s, v -> s.copy(contrast = v) },
    AdjustSlider("Vibrance", { it.vibrance }) { s, v -> s.copy(vibrance = v) },
    AdjustSlider("Saturation", { it.saturation }) { s, v -> s.copy(saturation = v) },
    AdjustSlider("Highlights", { it.highlights }) { s, v -> s.copy(highlights = v) }
)

private fun scaledDown(bmp: Bitmap): Bitmap {
    val f = PREVIEW_SIDE.toFloat() / maxOf(bmp.width, bmp.height)
    if (f >= 1f) return bmp
    return Bitmap.createScaledBitmap(
        bmp, (bmp.width * f).roundToInt().coerceAtLeast(1), (bmp.height * f).roundToInt().coerceAtLeast(1), true
    )
}

@Composable
internal fun PhotoEditor(bmp: Bitmap, onDone: (Bitmap) -> Unit, onCancel: () -> Unit) {
    val p = remember { Palette(true) }
    val small = remember(bmp) { scaledDown(bmp) }
    var history by remember(bmp) { mutableStateOf(History(EditState())) }
    // a change still being dragged; it becomes one undo step when the finger lifts
    var draft by remember(bmp) { mutableStateOf<EditState?>(null) }
    var preview by remember(bmp) { mutableStateOf(small) }
    var tool by remember { mutableStateOf(Tool.Adjust) }
    var slide by remember { mutableIntStateOf(0) }
    var color by remember { mutableIntStateOf(COLORS[2]) }
    var brush by remember { mutableFloatStateOf(0.012f) }
    var selected by remember { mutableIntStateOf(-1) }
    var typing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val state = draft ?: history.present
    fun commit(next: EditState) {
        history = history.push(next)
        draft = null
    }
    fun release() {
        draft?.let { commit(it) }
    }

    LaunchedEffect(small) {
        snapshotFlow { draft ?: history.present }.conflate().collect { s ->
            runCatching { withContext(Dispatchers.Default) { renderEdit(small, s) } }
                .onSuccess { preview = it }
        }
    }
    BackHandler { if (!saving) onCancel() }

    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Pill("Cancel", p, enabled = !saving) { onCancel() }
            Pill("Undo", p, enabled = !saving && history.past.isNotEmpty()) { history = history.undo(); selected = -1 }
            Pill("Redo", p, enabled = !saving && history.future.isNotEmpty()) { history = history.redo(); selected = -1 }
            Pill("Done", p, tint = Color(0xFF0A84FF), enabled = !saving) {
                saving = true
                val chosen = state
                scope.launch {
                    val result = runCatching { withContext(Dispatchers.Default) { renderEdit(bmp, chosen) } }
                    saving = false
                    result.onSuccess { onDone(it) }
                        .onFailure { failed = "Couldn’t apply: the picture may be too large" }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            // the line being drawn now
            var live by remember { mutableStateOf<List<Float>>(emptyList()) }
            val image = remember(preview) { preview.asImageBitmap() }

            /** Where the (framed) preview and the picture inside the frame sit on screen. */
            fun rects(area: Size): Pair<Rect, Rect> {
                val frame = (draft ?: history.present).frame
                val (l, t, r, b) = frameInsets(frame, small.width, small.height)
                val fw = small.width + l + r
                val fh = small.height + t + b
                val k = minOf(area.width / fw, area.height / fh)
                val outer = Rect(
                    Offset((area.width - fw * k) / 2, (area.height - fh * k) / 2), Size(fw * k, fh * k)
                )
                val inner = Rect(
                    Offset(outer.left + l * k, outer.top + t * k), Size(small.width * k, small.height * k)
                )
                return outer to inner
            }

            Canvas(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp)
                    .pointerInput(bmp, tool) {
                        if (tool != Tool.Draw && tool != Tool.Write) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val img = rects(Size(size.width.toFloat(), size.height.toFloat())).second
                            fun fx(o: Offset) = ((o.x - img.left) / img.width).coerceIn(0f, 1f)
                            fun fy(o: Offset) = ((o.y - img.top) / img.height).coerceIn(0f, 1f)
                            if (tool == Tool.Draw) {
                                if (!img.contains(down.position)) return@awaitEachGesture
                                live = listOf(fx(down.position), fy(down.position))
                                drag(down.id) {
                                    live = live + fx(it.position) + fy(it.position)
                                    it.consume()
                                }
                                val now = history.present
                                commit(now.copy(strokes = now.strokes + Stroke2(live, color, brush)))
                                live = emptyList()
                            } else {
                                val texts = history.present.texts
                                fun distance(t: TextItem) = hypot(
                                    img.left + t.x * img.width - down.position.x,
                                    img.top + t.y * img.height - down.position.y
                                )
                                val i = texts.indices.minByOrNull { distance(texts[it]) } ?: return@awaitEachGesture
                                if (distance(texts[i]) > 80.dp.toPx()) return@awaitEachGesture
                                selected = i
                                val dx = texts[i].x - fx(down.position)
                                val dy = texts[i].y - fy(down.position)
                                drag(down.id) {
                                    val moved = texts[i].copy(
                                        x = (fx(it.position) + dx).coerceIn(0f, 1f),
                                        y = (fy(it.position) + dy).coerceIn(0f, 1f)
                                    )
                                    draft = history.present.copy(
                                        texts = texts.mapIndexed { n, t -> if (n == i) moved else t }
                                    )
                                    it.consume()
                                }
                                release()
                            }
                        }
                    }
            ) {
                val (outer, inner) = rects(size)
                drawImage(
                    image,
                    dstOffset = IntOffset(outer.left.roundToInt(), outer.top.roundToInt()),
                    dstSize = IntSize(outer.width.roundToInt(), outer.height.roundToInt())
                )
                if (live.size >= 2) {
                    val path = Path()
                    path.moveTo(inner.left + live[0] * inner.width, inner.top + live[1] * inner.height)
                    var i = 0
                    while (i + 1 < live.size) {
                        path.lineTo(inner.left + live[i] * inner.width, inner.top + live[i + 1] * inner.height)
                        i += 2
                    }
                    drawPath(
                        path, Color(color),
                        style = Stroke(
                            brush * minOf(inner.width, inner.height),
                            cap = StrokeCap.Round, join = StrokeJoin.Round
                        )
                    )
                }
            }
            if (saving) CircularProgressIndicator(color = Color.White)
            failed?.let { Text(it, color = Color.White, modifier = Modifier.align(Alignment.BottomCenter)) }
        }

        Column(Modifier.fillMaxWidth().height(150.dp), verticalArrangement = Arrangement.Center) {
            val pad = Modifier.padding(horizontal = 20.dp)
            when (tool) {
                Tool.Adjust -> {
                    val s = SLIDES[slide]
                    Text(
                        "${s.label}  ${(s.get(state) * 100).roundToInt()}",
                        color = Color.White, fontSize = 13.sp, modifier = pad
                    )
                    Slider(
                        value = s.get(state),
                        onValueChange = { draft = s.set(history.present, it) },
                        onValueChangeFinished = { release() },
                        valueRange = -1f..1f,
                        modifier = pad
                    )
                    Choices(SLIDES.map { it.label }, slide, p) { release(); slide = it }
                }
                Tool.Filters -> Choices(Filter.entries.map { it.label }, state.filter.ordinal, p) {
                    commit(history.present.copy(filter = Filter.entries[it]))
                }
                Tool.Frames -> Choices(Frame.entries.map { it.label }, state.frame.ordinal, p) {
                    commit(history.present.copy(frame = Frame.entries[it]))
                }
                Tool.Draw -> {
                    Slider(brush, { brush = it }, valueRange = 0.004f..0.05f, modifier = pad)
                    Swatches(color) { color = it }
                }
                Tool.Write -> {
                    val item = state.texts.getOrNull(selected)
                    fun change(t: TextItem) = history.present.copy(
                        texts = history.present.texts.mapIndexed { n, old -> if (n == selected) t else old }
                    )
                    if (item != null) {
                        Slider(
                            value = item.size,
                            onValueChange = { draft = change(item.copy(size = it)) },
                            onValueChangeFinished = { release() },
                            valueRange = 0.03f..0.3f,
                            modifier = pad
                        )
                    }
                    Swatches(color) {
                        color = it
                        if (item != null) commit(change(item.copy(color = it)))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(pad, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("Add text", p) { typing = true }
                        if (item != null) {
                            Pill("Delete", p) {
                                val now = history.present
                                commit(now.copy(texts = now.texts.filterIndexed { n, _ -> n != selected }))
                                selected = -1
                            }
                        }
                    }
                }
            }
        }

        Box(Modifier.padding(bottom = 10.dp)) {
            Choices(Tool.entries.map { it.label }, tool.ordinal, p) { release(); tool = Tool.entries[it] }
        }
    }

    if (typing) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { typing = false },
            title = { Text("Add text") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    if (text.isNotBlank()) {
                        val now = history.present
                        commit(now.copy(texts = now.texts + TextItem(text.trim(), 0.5f, 0.5f, 0.08f, color)))
                        selected = now.texts.size
                    }
                    typing = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { typing = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun Choices(labels: List<String>, chosen: Int, p: Palette, onPick: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        labels.forEachIndexed { i, label ->
            Pill(label, p, tint = if (i == chosen) Color(0xFF0A84FF) else null) { onPick(i) }
        }
    }
}

@Composable
private fun Swatches(chosen: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        COLORS.forEach { c ->
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color(c))
                    .border(if (c == chosen) 3.dp else 1.dp, if (c == chosen) Color(0xFF0A84FF) else Color.Gray, CircleShape)
                    .clickable { onPick(c) }
            )
        }
    }
}

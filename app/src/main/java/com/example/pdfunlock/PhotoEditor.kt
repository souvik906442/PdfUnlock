package com.example.pdfunlock

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.ui.draw.clipToBounds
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

private const val PREVIEW_SIDE = 2048
private const val MAX_ZOOM = 6f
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
    // two-finger zoom; only changes the view, not the picture
    var zoom by remember(bmp) { mutableFloatStateOf(1f) }
    var pan by remember(bmp) { mutableStateOf(Offset.Zero) }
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
                val z = k * zoom
                val outer = Rect(
                    Offset((area.width - fw * z) / 2, (area.height - fh * z) / 2) + pan, Size(fw * z, fh * z)
                )
                val inner = Rect(
                    Offset(outer.left + l * z, outer.top + t * z), Size(small.width * z, small.height * z)
                )
                return outer to inner
            }

            Canvas(
                Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .padding(horizontal = 24.dp)
                    .pointerInput(bmp, tool) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val area = Size(size.width.toFloat(), size.height.toFloat())
                            val img = rects(area).second
                            fun fx(o: Offset) = ((o.x - img.left) / img.width).coerceIn(0f, 1f)
                            fun fy(o: Offset) = ((o.y - img.top) / img.height).coerceIn(0f, 1f)

                            val drawing = tool == Tool.Draw && img.contains(down.position)
                            if (drawing) live = listOf(fx(down.position), fy(down.position))

                            // in the Text tool, the text under the finger is picked up
                            val texts = history.present.texts
                            var held = -1
                            if (tool == Tool.Write) {
                                fun distance(t: TextItem) = hypot(
                                    img.left + t.x * img.width - down.position.x,
                                    img.top + t.y * img.height - down.position.y
                                )
                                val i = texts.indices.minByOrNull { distance(texts[it]) }
                                if (i != null && distance(texts[i]) <= 80.dp.toPx()) {
                                    held = i
                                    selected = i
                                }
                            }

                            var zooming = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val fingers = event.changes.count { it.pressed }
                                if (fingers == 0) break
                                if (fingers > 1) {
                                    if (!zooming) {
                                        // a second finger means zoom: drop the half-made line or move
                                        zooming = true
                                        live = emptyList()
                                        draft = null
                                    }
                                    val centre = Offset(area.width / 2, area.height / 2)
                                    val at = event.calculateCentroid(useCurrent = false)
                                    if (at != Offset.Unspecified) {
                                        val next = (zoom * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                                        val c = at - centre
                                        val moved = c - (c - pan) * (next / zoom) + event.calculatePan()
                                        zoom = next
                                        val outer = rects(area).first
                                        val mx = maxOf(0f, (outer.width - area.width) / 2)
                                        val my = maxOf(0f, (outer.height - area.height) / 2)
                                        pan = Offset(moved.x.coerceIn(-mx, mx), moved.y.coerceIn(-my, my))
                                    }
                                } else if (!zooming) {
                                    val finger = event.changes.firstOrNull { it.id == down.id && it.pressed }
                                    if (finger != null && drawing) {
                                        live = live + fx(finger.position) + fy(finger.position)
                                    } else if (finger != null && held >= 0 && finger.position != down.position) {
                                        val moved = texts[held].copy(
                                            x = (texts[held].x + (finger.position.x - down.position.x) / img.width).coerceIn(0f, 1f),
                                            y = (texts[held].y + (finger.position.y - down.position.y) / img.height).coerceIn(0f, 1f)
                                        )
                                        draft = history.present.copy(
                                            texts = texts.mapIndexed { n, t -> if (n == held) moved else t }
                                        )
                                    }
                                }
                                event.changes.forEach { it.consume() }
                            }

                            if (!zooming) {
                                if (drawing) {
                                    val now = history.present
                                    // divided by zoom: zoomed in, the pen draws finer lines
                                    commit(now.copy(strokes = now.strokes + Stroke2(live, color, brush / zoom)))
                                } else if (held >= 0) {
                                    release()
                                }
                            }
                            live = emptyList()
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
                            brush / zoom * minOf(inner.width, inner.height),
                            cap = StrokeCap.Round, join = StrokeJoin.Round
                        )
                    )
                }
            }
            if (zoom > 1.01f) {
                Pill("Reset zoom", p, Modifier.align(Alignment.TopEnd).padding(end = 12.dp)) {
                    zoom = 1f
                    pan = Offset.Zero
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

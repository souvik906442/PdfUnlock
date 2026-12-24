package com.example.pdfunlock

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

internal fun crop(bmp: Bitmap, box: CropBox): Bitmap {
    val (x, y, w, h) = box.pixels(bmp.width, bmp.height)
    return Bitmap.createBitmap(bmp, x, y, w, h)
}

/** Where the picture sits when fitted in the middle of [area]. */
private fun fitted(bmp: Bitmap, area: Size): Rect {
    val s = min(area.width / bmp.width, area.height / bmp.height)
    val w = bmp.width * s
    val h = bmp.height * s
    return Rect(Offset((area.width - w) / 2, (area.height - h) / 2), Size(w, h))
}

/** Which sides of the box a finger at [pos] grabs; 0 moves the box. */
private fun grabbed(pos: Offset, img: Rect, box: CropBox, reach: Float): Int {
    val l = img.left + box.l * img.width
    val r = img.left + box.r * img.width
    val t = img.top + box.t * img.height
    val b = img.top + box.b * img.height
    var edges = 0
    if (pos.y in (t - reach)..(b + reach)) {
        val dl = abs(pos.x - l)
        val dr = abs(pos.x - r)
        if (min(dl, dr) <= reach) edges = edges or if (dl <= dr) CropBox.LEFT else CropBox.RIGHT
    }
    if (pos.x in (l - reach)..(r + reach)) {
        val dt = abs(pos.y - t)
        val db = abs(pos.y - b)
        if (min(dt, db) <= reach) edges = edges or if (dt <= db) CropBox.TOP else CropBox.BOTTOM
    }
    return edges
}

@Composable
internal fun CropViewer(
    bmp: Bitmap,
    p: Palette,
    top: Dp,
    bottom: Dp,
    onDone: (CropBox) -> Unit,
    onCancel: () -> Unit
) {
    val image = remember(bmp) { bmp.asImageBitmap() }
    var box by remember(bmp) { mutableStateOf(CropBox()) }
    BackHandler { onCancel() }

    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .fillMaxSize()
                // side padding keeps the handles away from the back gesture
                .padding(start = 28.dp, end = 28.dp, top = top + 12.dp, bottom = bottom + 72.dp)
                .pointerInput(bmp) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val img = fitted(bmp, Size(size.width.toFloat(), size.height.toFloat()))
                        val edges = grabbed(down.position, img, box, 28.dp.toPx())
                        val least = 48.dp.toPx()
                        down.consume()
                        drag(down.id) { change ->
                            val d = change.positionChange()
                            box = box.drag(
                                edges, d.x / img.width, d.y / img.height,
                                least / img.width, least / img.height
                            )
                            change.consume()
                        }
                    }
                }
        ) {
            val img = fitted(bmp, size)
            drawImage(
                image,
                dstOffset = IntOffset(img.left.roundToInt(), img.top.roundToInt()),
                dstSize = IntSize(img.width.roundToInt(), img.height.roundToInt())
            )
            val c = Rect(
                img.left + box.l * img.width, img.top + box.t * img.height,
                img.left + box.r * img.width, img.top + box.b * img.height
            )

            // darken what will be cut away
            val shade = Color(0x99000000)
            drawRect(shade, img.topLeft, Size(img.width, c.top - img.top))
            drawRect(shade, Offset(img.left, c.bottom), Size(img.width, img.bottom - c.bottom))
            drawRect(shade, Offset(img.left, c.top), Size(c.left - img.left, c.height))
            drawRect(shade, Offset(c.right, c.top), Size(img.right - c.right, c.height))

            drawRect(Color.White, c.topLeft, c.size, style = Stroke(1.5.dp.toPx()))
            val thin = Color.White.copy(alpha = 0.4f)
            for (i in 1..2) {
                val x = c.left + c.width * i / 3
                val y = c.top + c.height * i / 3
                drawLine(thin, Offset(x, c.top), Offset(x, c.bottom), 1.dp.toPx())
                drawLine(thin, Offset(c.left, y), Offset(c.right, y), 1.dp.toPx())
            }

            val len = 20.dp.toPx()
            val thick = 4.dp.toPx()
            for ((x, sx) in listOf(c.left to 1f, c.right to -1f)) {
                for ((y, sy) in listOf(c.top to 1f, c.bottom to -1f)) {
                    drawLine(Color.White, Offset(x, y), Offset(x + sx * len, y), thick)
                    drawLine(Color.White, Offset(x, y), Offset(x, y + sy * len), thick)
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = bottom),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Pill("Cancel", p, tint = Color(0xCC1A1B3C)) { onCancel() }
            Pill("Done", p, tint = Color(0xFF0A84FF)) { onDone(box) }
        }
    }
}

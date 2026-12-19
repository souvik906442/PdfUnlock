package com.example.pdfunlock

import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Small thumbnails of the first pages (enough for one sheet) plus the total page count. */
internal class PreviewPages(val thumbs: List<Thumb>, val total: Int) {
    class Thumb(val bmp: Bitmap, val w: Float, val h: Float)
}

private fun loadPreviewPages(file: File): PreviewPages {
    val out = ArrayList<PreviewPages.Thumb>()
    var total = 0
    try {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val r = PdfRenderer(pfd)
        try {
            total = r.pageCount
            for (i in 0 until minOf(total, 9)) {
                r.openPage(i).use { page ->
                    val pw = page.width.toFloat()
                    val ph = page.height.toFloat()
                    val px = 260
                    val py = (px * ph / pw).toInt().coerceIn(1, 1000)
                    val bmp = Bitmap.createBitmap(px, py, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(AColor.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    out.add(PreviewPages.Thumb(bmp, pw, ph))
                }
            }
        } finally {
            r.close()
            pfd.close()
        }
    } catch (_: Exception) {
    }
    return PreviewPages(out, total)
}

/** Live picture of the first printed sheet. It uses the same layout rules as SheetPrintAdapter. */
@Composable
internal fun PrintPreview(
    p: Palette,
    file: File,
    per: Int,
    scale: String,
    border: Boolean,
    vertical: Boolean
) {
    val pages by produceState<PreviewPages?>(null, file) {
        value = withContext(Dispatchers.IO) { loadPreviewPages(file) }
    }
    val data = pages
    val cols: Int
    val rows: Int
    when (per) {
        2 -> { cols = 2; rows = 1 }
        4 -> { cols = 2; rows = 2 }
        6 -> { cols = 3; rows = 2 }
        9 -> { cols = 3; rows = 3 }
        else -> { cols = 1; rows = 1 }
    }
    val land = if (per > 1) cols > rows else (data?.thumbs?.firstOrNull()?.let { it.w > it.h } ?: false)
    val sheetW = if (land) 842f else 595f
    val sheetH = if (land) 595f else 842f
    val multi = per > 1
    val lineColor = Color(0xFF8A8A8A)
    val sheets = if (data == null || data.total == 0) 0 else (data.total + per - 1) / per

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .height(170.dp)
                .aspectRatio(sheetW / sheetH)
                .drawBehind {
                    drawRect(Color.White)
                    drawRect(lineColor, style = Stroke(width = 1f))
                    if (data == null) return@drawBehind
                    val k = size.width / sheetW          // pt -> px
                    val cw = sheetW / cols
                    val ch = sheetH / rows
                    val pad = if (multi) 3f else 0f
                    clipRect(0f, 0f, size.width, size.height) {
                        for (n in 0 until per) {
                            if (n >= data.thumbs.size) break
                            val t = data.thumbs[n]
                            val c = if (vertical) n / rows else n % cols
                            val r = if (vertical) n % rows else n / cols
                            val b = PrintLayout.place(t.w, t.h, cw - 2 * pad, ch - 2 * pad, scale, multi)
                            val left = (c * cw + pad + b.x) * k
                            val top = (r * ch + pad + b.y) * k
                            val dw = (b.w * k).toInt().coerceAtLeast(1)
                            val dh = (b.h * k).toInt().coerceAtLeast(1)
                            drawImage(
                                t.bmp.asImageBitmap(),
                                dstOffset = IntOffset(left.toInt(), top.toInt()),
                                dstSize = IntSize(dw, dh)
                            )
                            if (multi && border) {
                                drawRect(
                                    lineColor,
                                    topLeft = Offset(left, top),
                                    size = Size(dw.toFloat(), dh.toFloat()),
                                    style = Stroke(width = 1f)
                                )
                            }
                        }
                    }
                }
        ) {}
    }
    if (sheets > 0) {
        androidx.compose.foundation.layout.Spacer(Modifier.height(4.dp))
        androidx.compose.material3.Text(
            "Sheet 1 of $sheets · ${data?.total} pages",
            color = p.inkSoft,
            fontSize = androidx.compose.ui.unit.TextUnit(12f, androidx.compose.ui.unit.TextUnitType.Sp),
            modifier = Modifier.fillMaxWidth(),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

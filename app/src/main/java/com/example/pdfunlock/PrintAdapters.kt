package com.example.pdfunlock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.pdf.PrintedPdfDocument
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.min

/** Print options chosen in the app's own dialog (paper size, copies, pages... come from Android's print screen). */
class PrintOpts(
    val cols: Int = 1,
    val rows: Int = 1,
    val scale: String = "fit",     // fit | shrink | actual | p75 | p50 | c1..c100 (custom percent)
    val vertical: Boolean = false, // fill down first
    val border: Boolean = false
) {
    val perSheet get() = cols * rows
    /** 1 page per sheet at "fit": the PDF goes to the printer untouched (sharp vector output). */
    val direct get() = perSheet == 1 && scale == "fit"
}

object PrintLayout {
    class Box(val f: Float, val w: Float, val h: Float, val x: Float, val y: Float)

    /** Same rules as the Windows app: a page (pw x ph pt) put into an area (aw x ah pt). */
    fun place(pw: Float, ph: Float, aw: Float, ah: Float, scale: String, multi: Boolean): Box {
        val fit = min(aw / pw, ah / ph)
        var f = when (scale) {
            "fit" -> fit
            "shrink" -> min(1f, fit)
            "p75" -> 0.75f
            "p50" -> 0.5f
            else -> if (scale.startsWith("c")) (scale.drop(1).toIntOrNull() ?: 100).coerceIn(1, 100) / 100f else 1f
        }
        if (multi) f = min(f, fit)   // with several pages per sheet a page never grows beyond its cell
        val w = pw * f
        val h = ph * f
        return if (scale == "fit" || multi) Box(f, w, h, (aw - w) / 2f, (ah - h) / 2f)
        else Box(f, w, h, 0f, 0f)
    }

    fun firstPageLandscape(file: File): Boolean = try {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val r = PdfRenderer(pfd)
        try {
            r.openPage(0).use { it.width > it.height }
        } finally {
            r.close()
            pfd.close()
        }
    } catch (_: Exception) {
        false
    }
}

/** Straight copy of the unlocked PDF to the print service. */
class FilePrintAdapter(private val file: File, private val name: String) : PrintDocumentAdapter() {
    override fun onLayout(
        old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal?,
        cb: LayoutResultCallback, extras: Bundle?
    ) {
        if (cancel?.isCanceled == true) { cb.onLayoutCancelled(); return }
        cb.onLayoutFinished(
            PrintDocumentInfo.Builder("$name.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                .build(),
            old != new
        )
    }

    override fun onWrite(
        pages: Array<PageRange>, dest: ParcelFileDescriptor, cancel: CancellationSignal?,
        cb: WriteResultCallback
    ) {
        Thread {
            try {
                FileInputStream(file).use { input ->
                    FileOutputStream(dest.fileDescriptor).use { out -> input.copyTo(out) }
                }
                cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                cb.onWriteFailed(e.message)
            }
        }.start()
    }
}

/** Draws several pages on one sheet and/or at a chosen scale. */
class SheetPrintAdapter(
    private val ctx: Context,
    private val file: File,
    private val name: String,
    private val o: PrintOpts
) : PrintDocumentAdapter() {

    private var attrs: PrintAttributes? = null
    private var pageCount = 0

    private fun sheets() = (pageCount + o.perSheet - 1) / o.perSheet

    override fun onLayout(
        old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal?,
        cb: LayoutResultCallback, extras: Bundle?
    ) {
        attrs = new
        try {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val r = PdfRenderer(pfd)
            try {
                pageCount = r.pageCount
            } finally {
                r.close()
                pfd.close()
            }
        } catch (e: Exception) {
            cb.onLayoutFailed(e.message)
            return
        }
        if (cancel?.isCanceled == true) { cb.onLayoutCancelled(); return }
        cb.onLayoutFinished(
            PrintDocumentInfo.Builder("$name.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(sheets())
                .build(),
            true
        )
    }

    override fun onWrite(
        pages: Array<PageRange>, dest: ParcelFileDescriptor, cancel: CancellationSignal?,
        cb: WriteResultCallback
    ) {
        Thread {
            val a = attrs
            if (a == null) { cb.onWriteFailed("not ready"); return@Thread }
            val doc = PrintedPdfDocument(ctx, a)
            var renderer: PdfRenderer? = null
            try {
                renderer = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
                val per = o.perSheet
                val multi = per > 1
                val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                val line = Paint().apply { color = Color.GRAY; style = Paint.Style.STROKE; strokeWidth = 0.5f }
                for (s in 0 until sheets()) {
                    if (cancel?.isCanceled == true) { cb.onWriteCancelled(); return@Thread }
                    val sheet = doc.startPage(s)
                    val area = sheet.info.contentRect
                    val cw = area.width() / o.cols.toFloat()
                    val ch = area.height() / o.rows.toFloat()
                    val pad = if (multi) 3f else 0f
                    for (k in 0 until per) {
                        val idx = s * per + k
                        if (idx >= pageCount) break
                        val c = if (o.vertical) k / o.rows else k % o.cols
                        val r = if (o.vertical) k % o.rows else k / o.cols
                        renderer.openPage(idx).use { page ->
                            val pw = page.width.toFloat()
                            val ph = page.height.toFloat()
                            val b = PrintLayout.place(pw, ph, cw - 2 * pad, ch - 2 * pad, o.scale, multi)
                            // render at about 200 dpi, never more than 3000 px on a side
                            val px = (b.w * 200f / 72f).toInt().coerceIn(1, 3000)
                            val py = (b.h * 200f / 72f).toInt().coerceIn(1, 3000)
                            val bmp = Bitmap.createBitmap(px, py, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            val left = area.left + c * cw + pad + b.x
                            val top = area.top + r * ch + pad + b.y
                            val dst = RectF(left, top, left + b.w, top + b.h)
                            sheet.canvas.drawBitmap(bmp, null, dst, paint)
                            if (multi && o.border) sheet.canvas.drawRect(dst, line)
                            bmp.recycle()
                        }
                    }
                    doc.finishPage(sheet)
                }
                doc.writeTo(FileOutputStream(dest.fileDescriptor))
                cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                cb.onWriteFailed(e.message)
            } finally {
                try { renderer?.close() } catch (_: Exception) {}
                doc.close()
            }
        }.start()
    }
}

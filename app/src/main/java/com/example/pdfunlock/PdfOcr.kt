package com.example.pdfunlock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

private const val OCR_WIDTH = 2000
private val LANGUAGES = listOf("ben", "eng")

/** Tesseract reads its language files from a real folder, so they are copied out of the app once. */
private fun languageFolder(context: Context): String {
    val base = File(context.filesDir, "tesseract")
    val data = File(base, "tessdata").apply { mkdirs() }
    for (lang in LANGUAGES) {
        val name = "$lang.traineddata"
        val target = File(data, name)
        if (target.length() > 0) continue
        val part = File(data, "$name.part")
        context.assets.open("tessdata/$name").use { input -> part.outputStream().use { input.copyTo(it) } }
        check(part.renameTo(target))
    }
    return base.absolutePath
}

/**
 * Reads the pages from their pictures, so it works however the PDF was made, scans included.
 * Slower than reading the text, and it can get a letter wrong.
 */
internal suspend fun readByOcr(context: Context, file: File, state: PdfSearchState) {
    withContext(Dispatchers.IO) {
        val tess = TessBaseAPI()
        try {
            check(tess.init(languageFolder(context), LANGUAGES.joinToString("+")))
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                val renderer = PdfRenderer(fd)
                try {
                    val count = renderer.pageCount
                    withContext(Dispatchers.Main) { state.total = count }
                    for (i in state.pages.size until count) {
                        coroutineContext.ensureActive()
                        val picture = renderer.openPage(i).use { page ->
                            val height = (OCR_WIDTH.toFloat() * page.height / page.width).toInt().coerceIn(1, OCR_WIDTH * 3)
                            Bitmap.createBitmap(OCR_WIDTH, height, Bitmap.Config.ARGB_8888).also {
                                it.eraseColor(Color.WHITE)
                                page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                        }
                        val result = try {
                            readPicture(tess, picture)
                        } finally {
                            tess.clear()
                            picture.recycle()
                        }
                        withContext(Dispatchers.Main) { state.pages.add(result) }
                    }
                } finally {
                    renderer.close()
                }
            }
        } finally {
            tess.recycle()
        }
    }
}

/** Every letter of a word gets the box of the whole word. */
private fun readPicture(tess: TessBaseAPI, picture: Bitmap): PageText {
    val text = StringBuilder()
    val boxes = ArrayList<TextBox?>()
    val width = picture.width.toFloat()
    val height = picture.height.toFloat()
    tess.setImage(picture)
    tess.getUTF8Text() // this does the reading
    val words = tess.resultIterator
    if (words != null) {
        val level = TessBaseAPI.PageIteratorLevel.RIL_WORD
        words.begin()
        do {
            val word = words.getUTF8Text(level) ?: continue
            val rect = words.getBoundingRect(level)
            val box = TextBox(rect.left / width, rect.top / height, rect.right / width, rect.bottom / height)
            for (c in word) {
                text.append(c)
                boxes.add(box)
            }
            text.append(' ')
            boxes.add(null)
        } while (words.next(level))
        words.delete()
    }
    return PageText(text.toString(), boxes, height / width)
}

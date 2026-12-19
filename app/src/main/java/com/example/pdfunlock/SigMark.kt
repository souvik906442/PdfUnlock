package com.example.pdfunlock

import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField

/**
 * The unlocked copy is re-written, so it can never carry a valid digital signature.
 * This removes the signature stamp from that copy: the yellow "?" and the
 * "Digitally signed by ... Date / Reason / Location" text, which belong to the signature field.
 * Everything else on the page (card details, QR, barcode, "Printed On") is untouched.
 * The ORIGINAL file is never changed, and the signature check is done on the original.
 */
object SigMark {

    private val SIG = COSName.getPDFName("Sig")

    private fun isSigWidget(a: PDAnnotation): Boolean {
        if (a !is PDAnnotationWidget) return false
        val d: COSDictionary = a.cosObject
        if (d.getCOSName(COSName.FT) == SIG) return true
        val parent = d.getDictionaryObject(COSName.PARENT) as? COSDictionary
        return parent?.getCOSName(COSName.FT) == SIG
    }

    fun removeStamp(doc: PDDocument) {
        try {
            for (page in doc.pages) {
                val all = page.annotations
                val keep = ArrayList<PDAnnotation>()
                for (a in all) if (!isSigWidget(a)) keep.add(a)
                if (keep.size != all.size) page.annotations = keep
            }
        } catch (_: Throwable) {
            // best effort: never block unlocking
        }
        try {
            val form = doc.documentCatalog.acroForm
            if (form != null) {
                val rest = form.fields.filter { it !is PDSignatureField }
                form.fields = rest
                form.cosObject.removeItem(COSName.getPDFName("SigFlags"))
            }
            doc.documentCatalog.cosObject.removeItem(COSName.getPDFName("Perms"))
        } catch (_: Throwable) {
        }
    }

    /** Where the signature stamps are (page index + box), read BEFORE removeStamp. */
    class Box(val page: Int, val rect: PDRectangle)

    fun findBoxes(doc: PDDocument): List<Box> {
        val out = ArrayList<Box>()
        try {
            doc.pages.forEachIndexed { i, page ->
                for (a in page.annotations) {
                    if (isSigWidget(a)) {
                        val r = a.rectangle
                        if (r != null && r.width > 20f && r.height > 12f) out.add(Box(i, r))
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun ascii(t: String?): String =
        (t ?: "").map { if (it.code in 32..126) it else '?' }.joinToString("").trim()

    /**
     * Draws a clear green tick stamp in the place of the original stamp.
     * Only used when PdfUnlock itself verified the signature (green). The stamp says so,
     * because the saved copy no longer carries the real signature.
     */
    fun drawChecked(doc: PDDocument, boxes: List<Box>, e: SigEntry) {
        val fmt = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss", java.util.Locale.US)
        val lines = ArrayList<String>()
        lines.add("Digitally signed by " + ascii(e.signer))
        if (!e.reason.isNullOrBlank()) lines.add("Reason: " + ascii(e.reason))
        if (!e.location.isNullOrBlank()) lines.add("Location: " + ascii(e.location))
        e.signedAt?.let { lines.add("Date: " + fmt.format(it)) }
        for (b in boxes) {
            try {
                val page = doc.getPage(b.page)
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    val x = b.rect.lowerLeftX
                    val top = b.rect.upperRightY
                    val tx = x + 20f
                    // green tick (left of the text, so it never covers it)
                    cs.setStrokingColor(0.10f, 0.60f, 0.30f)
                    cs.setLineWidth(3f)
                    cs.moveTo(x + 2f, top - 12f)
                    cs.lineTo(x + 8f, top - 18f)
                    cs.lineTo(x + 18f, top - 3f)
                    cs.stroke()
                    cs.setNonStrokingColor(0f, 0f, 0f)
                    // heading, like Acrobat
                    cs.beginText()
                    cs.setFont(PDType1Font.HELVETICA, 10f)
                    cs.newLineAtOffset(tx, top - 10f)
                    cs.showText("Signature valid")
                    cs.endText()
                    var y = top - 20f
                    for (l in lines) {
                        cs.beginText()
                        cs.setFont(PDType1Font.HELVETICA, 7f)
                        cs.newLineAtOffset(tx, y)
                        cs.showText(l)
                        cs.endText()
                        y -= 8.5f
                    }
                    // honest footnote: this copy has no live signature
                    cs.setNonStrokingColor(0.35f, 0.35f, 0.35f)
                    cs.beginText()
                    cs.setFont(PDType1Font.HELVETICA_OBLIQUE, 5.5f)
                    cs.newLineAtOffset(tx, y - 1f)
                    cs.showText("Checked by PdfUnlock on the original file")
                    cs.endText()
                }
            } catch (_: Throwable) {
            }
        }
    }
}

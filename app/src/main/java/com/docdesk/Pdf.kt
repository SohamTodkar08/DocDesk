package com.docdesk

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import java.io.File

data class Mark(val page: Int, val x: Float, val y: Float, val endX: Float, val endY: Float, val note: String? = null)

object Pdf {
    fun count(file: File): Int = renderer(file) { it.pageCount }

    fun render(file: File, page: Int, zoom: Float): Bitmap = renderer(file) { renderer ->
        renderer.openPage(page).use {
            val scale = (1100f * zoom / it.width).coerceAtMost(3300f / maxOf(it.width, it.height))
            Bitmap.createBitmap((it.width * scale).toInt().coerceAtLeast(1),
                (it.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.WHITE)
                it.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
    }

    private fun <T> renderer(file: File, block: (PdfRenderer) -> T): T =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use(block)
        }

    fun save(source: File, marks: List<Mark>, output: File) {
        PDDocument.load(source).use { doc ->
            require(!doc.isEncrypted && doc.signatureDictionaries.isEmpty()) { "Encrypted or signed PDFs need another app for annotation." }
            for (mark in marks) {
                val page = doc.getPage(mark.page)
                val crop = page.cropBox
                fun point(x: Float, y: Float): Pair<Float, Float> {
                    val (u, v) = when (page.rotation) {
                        90 -> y to x
                        180 -> (1 - x) to y
                        270 -> (1 - y) to (1 - x)
                        else -> x to (1 - y)
                    }
                    return crop.lowerLeftX + u * crop.width to crop.lowerLeftY + v * crop.height
                }
                val tl = point(mark.x, mark.y)
                val tr = point(mark.endX, mark.y)
                val bl = point(mark.x, mark.endY)
                val br = point(mark.endX, mark.endY)
                val corners = listOf(tl, tr, bl, br)
                val left = corners.minOf { it.first }
                val bottom = corners.minOf { it.second }
                val rect = PDRectangle(left, bottom,
                    (corners.maxOf { it.first } - left).coerceAtLeast(1f),
                    (corners.maxOf { it.second } - bottom).coerceAtLeast(1f))
                val annotation = if (mark.note == null) {
                    PDAnnotationTextMarkup(PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT).apply {
                        rectangle = rect
                        quadPoints = corners.flatMap { listOf(it.first, it.second) }.toFloatArray()
                        color = PDColor(floatArrayOf(1f, 0.83f, 0.14f), PDDeviceRGB.INSTANCE)
                        constantOpacity = 0.35f
                        constructAppearances()
                    }
                } else {
                    PDAnnotationText().apply {
                        rectangle = PDRectangle(left, bottom, 22f, 22f)
                        contents = mark.note
                        color = PDColor(floatArrayOf(1f, 0.83f, 0.14f), PDDeviceRGB.INSTANCE)
                        constructAppearances()
                    }
                }
                annotation.isPrinted = true
                page.annotations.add(annotation)
            }
            doc.save(output)
        }
        PDDocument.load(output).use { reopened ->
            require(marks.all { it.page in 0 until reopened.numberOfPages })
        }
        count(output)
    }
}

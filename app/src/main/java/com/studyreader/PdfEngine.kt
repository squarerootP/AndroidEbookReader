package com.studyreader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import org.json.JSONObject
import java.io.File

class PdfEngine(context: Context) {
    init { PDFBoxResourceLoader.init(context.applicationContext) }
    fun render(file: File, page: Int, width: Int): Bitmap = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        PdfRenderer(fd).use { pdf -> pdf.openPage(page).use { p ->
            // Cap bitmap memory while allowing zoom for small print.
            val scale = minOf(width.coerceIn(600, 1800).toFloat() / p.width, 2400f / p.height)
            val bitmap = Bitmap.createBitmap((p.width * scale).toInt().coerceAtLeast(1), (p.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            p.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap
        } }
    }
    fun text(file: File, page: Int, cache: File): String {
        if (cache.exists()) return cache.readText()
        val text = PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            require(doc.currentAccessPermission.canExtractContent()) { "This PDF does not permit text extraction." }
            PDFTextStripper().apply { startPage = page + 1; endPage = page + 1; sortByPosition = true }.getText(doc)
        }
        val html = DocumentParser.textHtml(text)
        LibraryStore.atomic(cache, html); return html
    }
    fun layout(file: File, page: Int, cache: File = File(file.parentFile, "${file.nameWithoutExtension}-layout-$page.json")): PdfTextPage {
        if (cache.exists()) runCatching { PdfTextPage.from(JSONObject(cache.readText())) }.getOrNull()?.let { return it }
        val result = PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            require(doc.currentAccessPermission.canExtractContent()) { "This PDF does not permit text selection." }
            val source = doc.getPage(page); val width = source.cropBox.width; val height = source.cropBox.height
            val rotation = ((source.rotation % 360) + 360) % 360
            val displayWidth = if (rotation == 90 || rotation == 270) height else width
            val displayHeight = if (rotation == 90 || rotation == 270) width else height
            fun screen(x: Float, y: Float): Pair<Float, Float> = when (rotation) {
                90 -> y / displayWidth to x / displayHeight
                180 -> (width - x) / displayWidth to y / displayHeight
                270 -> (height - y) / displayWidth to (width - x) / displayHeight
                else -> x / displayWidth to (height - y) / displayHeight
            }
            val content = StringBuilder(); val glyphs = mutableListOf<PdfGlyph>()
            val stripper = object : PDFTextStripper() {
                override fun writeString(value: String, positions: MutableList<TextPosition>) {
                    positions.forEach { p ->
                        val unicode = java.text.Normalizer.normalize(p.unicode.orEmpty(), java.text.Normalizer.Form.NFKC)
                        if (unicode.isEmpty()) return@forEach
                        val start = content.length; content.append(unicode)
                        val matrix = p.textMatrix
                        val norm = kotlin.math.hypot(matrix.shearX, matrix.scaleY).coerceAtLeast(.001f)
                        val upX = matrix.shearX / norm; val upY = matrix.scaleY / norm
                        val cap = p.heightDir.coerceAtLeast(norm * .5f) * 1.15f; val descent = cap * .2f
                        val points = listOf(
                            screen(matrix.translateX - upX * descent, matrix.translateY - upY * descent),
                            screen(matrix.translateX + upX * cap, matrix.translateY + upY * cap),
                            screen(p.endX - upX * descent, p.endY - upY * descent),
                            screen(p.endX + upX * cap, p.endY + upY * cap)
                        )
                        val left = points.minOf { it.first }.coerceIn(0f, 1f); val right = points.maxOf { it.first }.coerceIn(0f, 1f)
                        val top = points.minOf { it.second }.coerceIn(0f, 1f); val bottom = points.maxOf { it.second }.coerceIn(0f, 1f)
                        if (right > left && bottom > top && !unicode.isBlank()) glyphs += PdfGlyph(start, content.length, left, top, right, bottom)
                    }
                }
                override fun writeWordSeparator() { if (content.isNotEmpty() && !content.last().isWhitespace()) content.append(' ') }
                override fun writeLineSeparator() { if (content.isNotEmpty() && content.last() != '\n') content.append('\n') }
                override fun writeParagraphSeparator() { writeLineSeparator() }
            }
            stripper.startPage = page + 1; stripper.endPage = page + 1; stripper.sortByPosition = true
            stripper.getText(doc); PdfTextPage(content.toString(), glyphs)
        }
        LibraryStore.atomic(cache, result.json().toString()); return result
    }
}

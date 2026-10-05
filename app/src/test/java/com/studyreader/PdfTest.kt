package com.studyreader

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PdfTest {
    private fun makePage(name: String, rotation: Int = 0, cropped: Boolean = false): File {
        val file = File(RuntimeEnvironment.getApplication().cacheDir, "$name.pdf")
        PDDocument().use { doc ->
            val page = PDPage(); page.rotation = rotation
            if (cropped) page.cropBox = com.tom_roush.pdfbox.pdmodel.common.PDRectangle(20f, 30f, 400f, 600f)
            doc.addPage(page)
            PDPageContentStream(doc, page).use { stream ->
                stream.beginText(); stream.setFont(PDType1Font.HELVETICA, 18f); stream.newLineAtOffset(60f, 500f)
                stream.showText("Curiosity helps learning."); stream.newLineAtOffset(0f, -30f); stream.showText("A second line."); stream.endText()
            }; doc.save(file)
        }; return file
    }
    @Test fun `PDF text view extracts a page caches it and distinguishes blank pages`() {
        val context = RuntimeEnvironment.getApplication(); val engine = PdfEngine(context)
        val file = File(context.cacheDir, "two-pages.pdf"); val textFile = File(context.cacheDir, "page-0.html"); val blankFile = File(context.cacheDir, "page-1.html")
        PDDocument().use { document ->
            val page = PDPage(); document.addPage(page); document.addPage(PDPage())
            PDPageContentStream(document, page).use { stream ->
                stream.beginText(); stream.setFont(PDType1Font.HELVETICA, 18f); stream.newLineAtOffset(40f, 700f); stream.showText("Curiosity helps learning."); stream.endText()
            }; document.save(file)
        }
        val html = engine.text(file, 0, textFile)
        assertTrue(DocumentParser.rawText(html).contains("Curiosity helps learning.")); assertTrue(textFile.exists())
        assertTrue(DocumentParser.rawText(engine.text(file, 1, blankFile)).isBlank())
        file.delete()
        assertEquals(html, engine.text(file, 0, textFile))
    }
    @Test fun `original PDF retains source while geometry selects words and phrases`() {
        val context = RuntimeEnvironment.getApplication(); val engine = PdfEngine(context); val file = makePage("layout")
        val original = file.readBytes(); val page = engine.layout(file, 0)
        assertTrue(page.text.contains("Curiosity helps learning.")); assertTrue(page.text.contains("A second line."))
        assertTrue(page.glyphs.isNotEmpty()); assertArrayEquals(original, file.readBytes())
        val glyph = page.glyphs.first(); val hit = page.glyphAt((glyph.left + glyph.right) / 2, (glyph.top + glyph.bottom) / 2)
        assertNotNull(hit); assertEquals("Curiosity", page.wordAt(hit!!)!!.text)
        val start = page.text.indexOf("Curiosity"); val end = page.text.indexOf("learning.") + "learning.".length
        assertEquals("Curiosity helps learning.", page.selection(start, end)!!.text)
        assertEquals(page, engine.layout(file, 0)); file.delete(); assertEquals(page, engine.layout(file, 0))
    }
    @Test fun `original PDF selection follows crop boxes and all right angle rotations`() {
        val engine = PdfEngine(RuntimeEnvironment.getApplication())
        for (rotation in listOf(0, 90, 180, 270)) {
            val file = makePage("rotated-$rotation", rotation, true); val page = engine.layout(file, 0)
            assertTrue(page.text.contains("Curiosity")); assertTrue(page.glyphs.all { it.left in 0f..1f && it.top in 0f..1f && it.right > it.left && it.bottom > it.top })
            val first = page.glyphs.first(); val x = (first.left + first.right) / 2; val y = (first.top + first.bottom) / 2
            val expectedX = when (rotation) { 90 -> (500f - 30f) / 600f; 180 -> 1f - (60f - 20f) / 400f; 270 -> 1f - (500f - 30f) / 600f; else -> (60f - 20f) / 400f }
            val expectedY = when (rotation) { 90 -> (60f - 20f) / 400f; 180 -> (500f - 30f) / 600f; 270 -> 1f - (60f - 20f) / 400f; else -> 1f - (500f - 30f) / 600f }
            assertEquals(expectedX, x, .05f); assertEquals(expectedY, y, .05f)
            assertEquals("Curiosity", page.wordAt(page.glyphAt(x, y)!!)!!.text)
        }
    }
    @Test fun `blank original PDF returns no selectable glyphs`() {
        val context = RuntimeEnvironment.getApplication(); val file = File(context.cacheDir, "blank-layout.pdf")
        val engine = PdfEngine(context); PDDocument().use { it.addPage(PDPage()); it.save(file) }
        val page = engine.layout(file, 0); assertTrue(page.glyphs.isEmpty()); assertTrue(page.text.isBlank())
    }
}

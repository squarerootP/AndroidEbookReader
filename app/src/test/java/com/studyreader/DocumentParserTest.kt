package com.studyreader

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentParserTest {
    private fun archive(files: Map<String, String>): File {
        val path = Files.createTempFile("study-reader", ".zip").toFile()
        ZipOutputStream(path.outputStream()).use { zip -> files.forEach { (name, data) -> zip.putNextEntry(ZipEntry(name)); zip.write(data.toByteArray()); zip.closeEntry() } }
        return path
    }
    @Test fun `UTF BOM variants decode correctly`() {
        assertEquals("Café", DocumentParser.decode("\uFEFFCafé".toByteArray()))
        assertEquals("Café", DocumentParser.decode(byteArrayOf(0xff.toByte(), 0xfe.toByte()) + "Café".toByteArray(Charsets.UTF_16LE)))
        assertEquals("Café", DocumentParser.decode(byteArrayOf(0xfe.toByte(), 0xff.toByte()) + "Café".toByteArray(Charsets.UTF_16BE)))
    }
    @Test fun `plain text preserves literal HTML without execution`() {
        val book = DocumentParser.plain("<script>alert('bad')</script>\nNext\n\nParagraph & more", "Text", false)
        val html = book.sections.first().html
        assertFalse(html.contains("<script>")); assertTrue(html.contains("&lt;script&gt;"))
        assertEquals("<script>alert('bad')</script>NextParagraph & more", DocumentParser.rawText(html))
    }
    @Test fun `chunking preserves all input and avoids surrogate splits`() {
        val source = "Learning 🧠 with paragraphs.\n".repeat(2500)
        val chunks = DocumentParser.chunks(source, 800)
        assertEquals(source, chunks.joinToString("")); assertTrue(chunks.all { it.length <= 800 })
        assertTrue(chunks.none { it.last().isHighSurrogate() })
    }
    @Test fun `markdown retains tables headings emphasis code and literal entities`() {
        val markdown = "# Topic\n\nA **strong** claim.\n\n| A | B |\n| --- | --- |\n| 1 | 2 |\n\n```\nx < y\n```"
        val html = DocumentParser.plain(markdown, "Lesson", true).sections.first().html
        assertTrue(html.contains("<h1>Topic</h1>")); assertTrue(html.contains("<strong>strong</strong>")); assertTrue(html.contains("<table>")); assertTrue(html.contains("x &lt; y"))
    }
    @Test fun `unsafe document markup cannot enter trusted reader`() {
        val source = "<script>Native.attack()</script><style>body{display:none}</style><iframe src='https://evil'></iframe><p onclick='attack()' style='color:red'>Safe<a href='javascript:attack()'>link</a><img src='https://evil' onerror='attack()' alt='remote'></p>"
        val html = DocumentParser.clean(source)
        assertFalse(html.contains("script")); assertFalse(html.contains("onclick")); assertFalse(html.contains("onerror")); assertFalse(html.contains("style")); assertFalse(html.contains("href")); assertFalse(html.contains("<img")); assertTrue(html.contains("Safe"))
    }
    @Test fun `DOM offset text includes whitespace and nested inline text exactly`() {
        val html = "<p>Hello <em>curiosity</em> &amp; 🧠.</p>\n<p>Second<br>line.</p>"
        assertEquals("Hello curiosity & 🧠.\nSecondline.", DocumentParser.rawText(html))
    }
    @Test fun `archive references resolve relative to document safely`() {
        assertEquals("OPS/images/cover.png", DocumentParser.resolve("OPS/Text/chapter.xhtml", "../images/cover.png"))
        assertEquals("OPS/Text/chapter.xhtml", DocumentParser.resolve("OPS/Text/chapter.xhtml", "#section"))
        assertNull(DocumentParser.resolve("OPS/chapter.xhtml", "https://evil/cover.png"))
        assertNull(DocumentParser.resolve("OPS/chapter.xhtml", "file:///secret"))
        assertNull(DocumentParser.resolve("OPS/chapter.xhtml", "..\\secret"))
    }
    private fun epub(extra: Map<String, String> = emptyMap()) = archive(mapOf(
        "META-INF/container.xml" to "<container><rootfiles><rootfile full-path='OPS/book.opf'/></rootfiles></container>",
        "OPS/book.opf" to "<package xmlns:dc='http://purl.org/dc/elements/1.1/'><metadata><dc:title>Learning</dc:title><dc:creator>Reader</dc:creator></metadata><manifest><item id='two' href='two.xhtml' media-type='application/xhtml+xml'/><item id='one' href='one.xhtml' media-type='application/xhtml+xml'/><item id='image' href='cover.png' media-type='image/png'/></manifest><spine><itemref idref='one'/><itemref idref='two'/></spine></package>",
        "OPS/one.xhtml" to "<html><body><h1>First</h1><p>Curiosity <em>matters</em>.</p><img src='cover.png'/><a href='two.xhtml#target'>Next</a></body></html>",
        "OPS/two.xhtml" to "<html><body><h1 id='target'>Second</h1><p>Next section.</p></body></html>",
        "OPS/cover.png" to "fixture"
    ) + extra)
    @Test fun `EPUB uses spine order metadata local images and chapter links`() {
        val assets = Files.createTempDirectory("images").toFile(); val input = epub()
        try {
            val book = DocumentParser.epub(input, assets)
            assertEquals("Learning", book.title); assertEquals("Reader", book.author)
            assertEquals(listOf("First", "Second"), book.sections.map { it.title })
            assertTrue(book.sections.first().html.contains("https://reader.local/images/image-0.png"))
            assertTrue(book.sections.first().html.contains("reader://chapter/1#target"))
            assertEquals(1, assets.listFiles()!!.size)
        } finally { input.delete(); assets.deleteRecursively() }
    }
    @Test fun `EPUB allows font obfuscation but rejects encrypted content`() {
        val assets = Files.createTempDirectory("images").toFile()
        val fonts = epub(mapOf("META-INF/encryption.xml" to "<encryption><EncryptionMethod Algorithm='http://www.idpf.org/2008/embedding'/></encryption>"))
        val drm = epub(mapOf("META-INF/encryption.xml" to "<encryption><EncryptionMethod Algorithm='http://example.com/drm'/></encryption>"))
        try {
            assertEquals(2, DocumentParser.epub(fonts, assets).sections.size)
            assertThrows(IllegalArgumentException::class.java) { DocumentParser.epub(drm, assets) }
        } finally { fonts.delete(); drm.delete(); assets.deleteRecursively() }
    }
    @Test fun `archive traversal is rejected before writing assets`() {
        val input = epub(mapOf("../escape" to "bad")); val assets = Files.createTempDirectory("images").toFile()
        try { assertThrows(IllegalArgumentException::class.java) { DocumentParser.epub(input, assets) }; assertEquals(0, assets.listFiles()!!.size) }
        finally { input.delete(); assets.deleteRecursively() }
    }
    @Test fun `DOCX keeps headings emphasis images tables and chapter boundaries`() {
        val input = archive(mapOf(
            "word/document.xml" to "<w:document xmlns:w='w' xmlns:a='a' xmlns:r='r'><w:body><w:p><w:pPr><w:pStyle w:val='Heading1'/></w:pPr><w:r><w:t>First</w:t></w:r></w:p><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Bold text</w:t></w:r><w:r><w:drawing><a:blip r:embed='pic'/></w:drawing></w:r></w:p><w:tbl><w:tr><w:tc><w:p><w:r><w:t>Cell</w:t></w:r></w:p></w:tc></w:tr></w:tbl><w:p><w:pPr><w:pStyle w:val='Heading1'/></w:pPr><w:r><w:t>Second</w:t></w:r></w:p></w:body></w:document>",
            "word/_rels/document.xml.rels" to "<Relationships><Relationship Id='pic' Target='media/pic.png'/></Relationships>",
            "word/media/pic.png" to "fixture"
        ))
        val assets = Files.createTempDirectory("images").toFile()
        try {
            val parsed = DocumentParser.docx(input, assets, "Document")
            assertEquals(2, parsed.sections.size); assertEquals("First", parsed.sections[0].title); assertEquals("Second", parsed.sections[1].title)
            assertTrue(parsed.sections[0].html.contains("<strong>Bold text</strong>")); assertTrue(parsed.sections[0].html.contains("<table>")); assertTrue(parsed.sections[0].html.contains("<img"))
        } finally { input.delete(); assets.deleteRecursively() }
    }
}

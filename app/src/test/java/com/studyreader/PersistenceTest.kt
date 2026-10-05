package com.studyreader

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PersistenceTest {
    @Test fun `book positions modes marks notes and settings survive restart`() {
        val root = Files.createTempDirectory("study-library").toFile()
        try {
            val first = LibraryStore(root)
            val book = Book("test", "Learning", "Author", "epub", listOf(Section("One", "section-0.html")), offset = 44, progress = .6)
            first.dir(book).mkdirs(); first.save(book)
            first.settings.mode = "scroll"; first.settings.background = "#19201d"; first.settings.keepAwake = true; first.saveSettings()
            val mark = Mark(bookId = "test", type = "highlight", section = 0, start = 10, end = 20, quote = "curiosity", note = "Remember this.")
            first.marks += mark; first.saveMarks()
            val second = LibraryStore(root)
            assertEquals(44, second.books().single().offset); assertEquals(.6, second.books().single().progress, .001)
            assertEquals("scroll", second.settings.mode); assertEquals("#19201d", second.settings.background); assertTrue(second.settings.keepAwake)
            assertEquals(mark, second.marks.single())
        } finally { root.deleteRecursively() }
    }
    @Test fun `reading defaults to page mode with bounded appearance values`() {
        assertEquals("pages", ReadingSettings().mode)
        val settings = ReadingSettings.from(org.json.JSONObject("{\"size\":99,\"margin\":-10,\"lineHeight\":9,\"mode\":\"bad\"}"))
        assertEquals(40, settings.size); assertEquals(12, settings.margin); assertEquals(2.2, settings.lineHeight, .001); assertEquals("pages", settings.mode)
    }
    @Test fun `PDF original and reflowed highlights keep separate anchors after restart`() {
        val root = Files.createTempDirectory("pdf-library").toFile()
        try {
            val store = LibraryStore(root)
            val book = Book("pdf", "Study pages", "", "pdf", listOf(Section("Page 1", "page-0.html")), pdfText = true)
            store.dir(book).mkdirs(); store.save(book)
            val original = Mark(bookId = book.id, type = "highlight", section = 0, start = 10, end = 20, quote = "original", pdfText = false)
            val reflowed = original.copy(id = "reflow", quote = "reflowed", pdfText = true)
            store.marks += listOf(original, reflowed); store.saveMarks()
            val restored = LibraryStore(root)
            assertTrue(restored.books().single().pdfText)
            assertEquals(listOf(original, reflowed), restored.marks)
            assertEquals(original, restored.marks.single { !it.pdfText })
            assertEquals(reflowed, restored.marks.single { it.pdfText })
        } finally { root.deleteRecursively() }
    }
    @Test fun `removal removes only this books annotations and private copy`() {
        val root = Files.createTempDirectory("study-library").toFile()
        try {
            val store = LibraryStore(root); val a = Book("a", "A", "", "txt", listOf(Section("A", "a.html"))); val b = a.copy(id = "b")
            store.dir(a).mkdirs(); store.dir(b).mkdirs(); store.save(a); store.save(b)
            store.marks += Mark(bookId = "a", type = "bookmark", section = 0, start = 0, end = 0, quote = "A")
            store.marks += Mark(bookId = "b", type = "bookmark", section = 0, start = 0, end = 0, quote = "B"); store.saveMarks()
            store.remove(a); assertEquals("b", store.books().single().id); assertEquals("b", store.marks.single().bookId)
        } finally { root.deleteRecursively() }
    }
    @Test fun `cached dictionary entries work without a network request`() {
        val root = Files.createTempDirectory("dictionary").toFile()
        try {
            File(root, "learn.json").writeText("[{\"word\":\"learn\",\"phonetic\":\"lɜːn\",\"meanings\":[{\"partOfSpeech\":\"verb\",\"definitions\":[{\"definition\":\"To gain knowledge.\",\"example\":\"We learn by reading.\",\"synonyms\":[\"study\"]}]}]}]")
            val dictionary = Dictionary(root); val entry = dictionary.lookup("Learn,")
            assertTrue(entry.cached); val display = dictionary.display(entry)
            assertTrue(display.contains("To gain knowledge.")); assertTrue(display.contains("We learn by reading.")); assertTrue(display.contains("study"))
        } finally { root.deleteRecursively() }
    }
    @Test fun `dictionary accepts one English word and rejects sentences and paths`() {
        val root = Files.createTempDirectory("dictionary").toFile()
        try {
            val d = Dictionary(root)
            assertEquals("don't", d.normalize("“Don’t”")); assertEquals("self-study", d.normalize("self-study"))
            assertThrows(IllegalArgumentException::class.java) { d.normalize("two words") }
            assertThrows(IllegalArgumentException::class.java) { d.normalize("learn/../../secret") }
        } finally { root.deleteRecursively() }
    }
}

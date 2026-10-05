package com.studyreader

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DictionaryTest {
    private fun data(text: String = "A definition.") = JSONArray("""[{"word":"test","meanings":[{"partOfSpeech":"noun","definitions":[{"definition":"$text","examples":["First example.","Second example."],"synonyms":["trial"]}]}]}]""")
    @Test fun `bundled dictionary wins over cache and never starts an online lookup`() {
        val root = Files.createTempDirectory("offline-first").toFile()
        try {
            File(root, "test.json").writeText(data("Old online definition.").toString())
            val dictionary = Dictionary(root, OfflineLookup { data("Built-in definition.") }, { error("Network must not be used") })
            val result = dictionary.lookup("Test!") { error("Online indicator must not appear") }
            assertTrue(result.bundled); assertFalse(result.cached)
            val display = dictionary.display(result)
            assertTrue(display.contains("Built-in definition.")); assertFalse(display.contains("Old online definition."))
            assertTrue(display.contains("First example.")); assertTrue(display.contains("Second example.")); assertTrue(display.contains("trial"))
            assertTrue(display.contains("built-in offline dictionary")); assertFalse(display.contains("Free Dictionary API"))
        } finally { root.deleteRecursively() }
    }
    @Test fun `missing bundled word uses online once then the offline cache after restart`() {
        val root = Files.createTempDirectory("dictionary-fallback").toFile()
        try {
            var requests = 0; var indicators = 0
            val dictionary = Dictionary(root, OfflineLookup { null }, { word -> assertEquals("test", word); requests++; data() })
            val result = dictionary.lookup("test") { indicators++ }
            assertFalse(result.bundled); assertFalse(result.cached); assertEquals(1, requests); assertEquals(1, indicators)
            val restarted = Dictionary(root, OfflineLookup { null }, { error("Offline cache should avoid network") })
            assertTrue(restarted.lookup("test").cached)
        } finally { root.deleteRecursively() }
    }
    @Test fun `corrupt online cache falls back and invalid online data is not saved`() {
        val root = Files.createTempDirectory("dictionary-invalid").toFile()
        try {
            val cache = File(root, "test.json"); cache.writeText("broken")
            val dictionary = Dictionary(root, OfflineLookup { null }, { data() })
            assertFalse(dictionary.lookup("test").cached); assertTrue(dictionary.lookup("test").cached)
            val invalid = Dictionary(root, OfflineLookup { null }, { JSONArray("[{\"message\":\"unavailable\"}]") })
            assertThrows(IllegalArgumentException::class.java) { invalid.lookup("missing") }
            assertFalse(File(root, "missing.json").exists())
        } finally { root.deleteRecursively() }
    }
    @Test fun `damaged bundled data does not silently trigger the API`() {
        val root = Files.createTempDirectory("dictionary-damaged").toFile()
        try {
            val dictionary = Dictionary(root, OfflineLookup { throw IllegalStateException("storage error") }, { error("Network must not be used") })
            assertThrows(IllegalStateException::class.java) { dictionary.lookup("test") }
        } finally { root.deleteRecursively() }
    }
}

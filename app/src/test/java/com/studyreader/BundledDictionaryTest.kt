package com.studyreader

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BundledDictionaryTest {
    @Test fun `fresh installation defines words offline with real bundled senses synonyms and examples`() {
        val context = RuntimeEnvironment.getApplication()
        val dictionary = Dictionary(File(context.cacheDir, "definitions"), BundledDictionary(context), { error("No online request is permitted") })
        val entry = dictionary.lookup("learn")
        assertTrue(entry.bundled)
        val display = dictionary.display(entry)
        assertTrue(display.contains("VERB")); assertTrue(display.contains("Example:")); assertTrue(display.contains("Synonyms:"))
        assertTrue(display.contains("acquire")); assertTrue(display.contains("WordNet 3.0"))
        assertTrue(dictionary.lookup("curiosity").bundled)
        assertTrue(dictionary.lookup("photosynthesis").bundled)
        assertTrue(dictionary.lookup("education").bundled)
        assertTrue(dictionary.lookup("run").data.objects().sumOf { it.getJSONArray("meanings").objects().sumOf { meaning -> meaning.getJSONArray("definitions").length() } } > 20)
    }
    @Test fun `irregular and regular inflections resolve offline while an unknown word returns a miss`() {
        val context = RuntimeEnvironment.getApplication(); val offline = BundledDictionary(context)
        assertNotNull(offline.find("went")); assertTrue(offline.find("went")!!.objects().any { it.getString("word") == "go" })
        assertTrue(offline.find("children")!!.objects().any { it.getString("word") == "child" })
        assertTrue(offline.find("studied")!!.objects().any { it.getString("word") == "study" })
        assertTrue(offline.find("classrooms")!!.objects().any { it.getString("word") == "classroom" })
        val learning = offline.find("learning")!!.objects()
        assertTrue(learning.any { it.getString("word") == "learning" }); assertTrue(learning.any { it.getString("word") == "learn" })
        assertNull(offline.find("zzqvnotaword"))
    }
    @Test fun `dictionary is reused on restart and a damaged installed database is repaired from the asset`() {
        val context = RuntimeEnvironment.getApplication()
        val first = BundledDictionary(context).find("learn")!!.toString()
        val database = File(context.filesDir, "offline-dictionary/wordnet-3.0-v1.db")
        val before = database.lastModified()
        assertEquals(first, BundledDictionary(context).find("learn")!!.toString()); assertEquals(before, database.lastModified())
        database.writeText("damaged")
        assertEquals(first, BundledDictionary(context).find("learn")!!.toString()); assertTrue(database.length() > 20_000_000)
    }
}

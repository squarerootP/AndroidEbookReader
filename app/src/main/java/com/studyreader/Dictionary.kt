package com.studyreader

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

data class WordEntry(val word: String, val data: JSONArray, val cached: Boolean, val bundled: Boolean = false)

class Dictionary(private val root: File, private val offline: OfflineLookup? = null, private val remote: (String) -> JSONArray = { fetchOnline(it) }) {
    init { root.mkdirs() }
    fun normalize(selection: String): String {
        val word = selection.trim().lowercase(Locale.ROOT).replace('’', '\'').trim { !it.isLetter() }
        require(word.length in 1..64 && Regex("[a-z]+(?:['-][a-z]+)*").matches(word)) { "Select a single English word. You can edit it in Dictionary." }
        return word
    }
    fun lookup(selection: String, onOnlineLookup: () -> Unit = {}): WordEntry {
        val word = normalize(selection)
        offline?.find(word)?.let { data ->
            require(hasDefinitions(data)) { "The bundled dictionary entry is damaged." }
            return WordEntry(word, data, false, true)
        }
        val path = File(root, "$word.json")
        if (path.exists()) runCatching { JSONArray(path.readText()) }.getOrNull()?.takeIf { hasDefinitions(it) }?.let { return WordEntry(word, it, true) }
        onOnlineLookup()
        val data = remote(word)
        require(hasDefinitions(data)) { "No definition was returned." }
        LibraryStore.atomic(path, data.toString())
        return WordEntry(word, data, false)
    }
    fun display(entry: WordEntry): String = buildString {
        entry.data.objects().forEach { word ->
            val headword = word.optString("word")
            if (headword.isNotBlank() && !headword.equals(entry.word, true)) appendLine("Base form: $headword\n")
            val phonetic = word.optString("phonetic"); if (phonetic.isNotBlank()) appendLine(phonetic)
            val origin = word.optString("origin"); if (origin.isNotBlank()) appendLine("Origin: $origin\n")
            word.optJSONArray("meanings")?.objects()?.forEach { meaning ->
                appendLine(meaning.optString("partOfSpeech").uppercase(Locale.ROOT))
                meaning.optJSONArray("definitions")?.objects()?.forEachIndexed { i, definition ->
                    appendLine("${i + 1}. ${definition.optString("definition")}")
                    val examples = mutableListOf<String>()
                    definition.optString("example").takeIf { it.isNotBlank() }?.let { examples += it }
                    definition.optJSONArray("examples")?.let { a -> (0 until a.length()).forEach { examples += a.optString(it) } }
                    examples.filter { it.isNotBlank() }.distinct().forEach { appendLine("   Example: $it") }
                    val synonyms = strings(definition.optJSONArray("synonyms"))
                    if (synonyms.isNotBlank()) appendLine("   Synonyms: $synonyms")
                    val antonyms = strings(definition.optJSONArray("antonyms"))
                    if (antonyms.isNotBlank()) appendLine("   Antonyms: $antonyms")
                    appendLine()
                }
                val synonyms = strings(meaning.optJSONArray("synonyms"))
                if (synonyms.isNotBlank()) appendLine("Related words: $synonyms\n")
                val antonyms = strings(meaning.optJSONArray("antonyms"))
                if (antonyms.isNotBlank()) appendLine("Opposites: $antonyms\n")
            }
            val sources = word.optJSONArray("sourceUrls")
            if (sources != null) appendLine("Sources: ${strings(sources)}")
            word.optJSONObject("license")?.let { appendLine("License: ${it.optString("name")} ${it.optString("url")}") }
            appendLine()
        }
        if (entry.bundled) appendLine("English → English · WordNet 3.0 · built-in offline dictionary")
        else appendLine("English → English · Free Dictionary API" + if (entry.cached) " · saved offline" else " · online fallback")
        append("Examples and synonyms are shown when available. Examples illustrate the shared meaning and may use a synonym of the selected word.")
    }
    private fun strings(a: JSONArray?) = if (a == null) "" else (0 until a.length()).joinToString(", ") { a.optString(it) }
}

private fun hasDefinitions(data: JSONArray): Boolean = (0 until data.length()).any entry@ { index ->
    val meanings = data.optJSONObject(index)?.optJSONArray("meanings") ?: return@entry false
    (0 until meanings.length()).any meaning@ { m ->
        val definitions = meanings.optJSONObject(m)?.optJSONArray("definitions") ?: return@meaning false
        (0 until definitions.length()).any { definitions.optJSONObject(it)?.optString("definition")?.isNotBlank() == true }
    }
}

private fun fetchOnline(word: String): JSONArray {
        val conn = URI("https://api.dictionaryapi.dev/api/v2/entries/en/" + URLEncoder.encode(word, "UTF-8")).toURL().openConnection() as HttpURLConnection
        conn.connectTimeout = 8000; conn.readTimeout = 8000; conn.instanceFollowRedirects = false
        try {
            when (conn.responseCode) {
                404 -> error("No entry for “$word”. Try its base form, such as ‘learn’ instead of ‘learned’.")
                200 -> Unit
                else -> error("Dictionary is temporarily unavailable. Try again later.")
            }
            val payload = conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    require(out.size() + n <= 2 * 1024 * 1024) { "Dictionary response was too large." }; out.write(buf, 0, n)
                }
                out.toString("UTF-8")
            }
            val data = JSONArray(payload)
            require(data.length() > 0) { "No definition was returned." }
            return data
        } catch (e: java.io.IOException) {
            error("“$word” is not in the built-in dictionary, and the online dictionary could not be reached. Built-in and previously downloaded definitions work offline.")
        } finally { conn.disconnect() }
    }

data class VocabularyWord(val word: String, val context: String, val book: String, val created: Long = System.currentTimeMillis()) {
    fun json() = JSONObject().put("word", word).put("context", context).put("book", book).put("created", created)
    companion object { fun from(o: JSONObject) = VocabularyWord(o.getString("word"), o.optString("context"), o.optString("book"), o.optLong("created")) }
}

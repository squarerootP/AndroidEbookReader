package com.studyreader

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

data class WordEntry(val word: String, val data: JSONArray, val cached: Boolean)

class Dictionary(private val root: File) {
    init { root.mkdirs() }
    fun normalize(selection: String): String {
        val word = selection.trim().lowercase(Locale.ROOT).replace('’', '\'').trim { !it.isLetter() }
        require(word.length in 1..64 && Regex("[a-z]+(?:['-][a-z]+)*").matches(word)) { "Select a single English word. You can edit it in Dictionary." }
        return word
    }
    fun lookup(selection: String): WordEntry {
        val word = normalize(selection)
        val path = File(root, "$word.json")
        if (path.exists()) return WordEntry(word, JSONArray(path.readText()), true)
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
            LibraryStore.atomic(path, payload)
            return WordEntry(word, data, false)
        } catch (e: java.io.IOException) {
            error("You’re offline, or the dictionary could not be reached. Previously looked-up words remain available offline.")
        } finally { conn.disconnect() }
    }
    fun display(entry: WordEntry): String = buildString {
        entry.data.objects().forEach { word ->
            appendLine(word.optString("phonetic"))
            val origin = word.optString("origin"); if (origin.isNotBlank()) appendLine("Origin: $origin\n")
            word.optJSONArray("meanings")?.objects()?.forEach { meaning ->
                appendLine(meaning.optString("partOfSpeech").uppercase(Locale.ROOT))
                meaning.optJSONArray("definitions")?.objects()?.forEachIndexed { i, definition ->
                    appendLine("${i + 1}. ${definition.optString("definition")}")
                    val example = definition.optString("example")
                    if (example.isNotBlank()) appendLine("   Example: $example")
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
        appendLine("English → English · Free Dictionary API" + if (entry.cached) " · saved offline" else "")
        append("Examples, usage details, and synonyms are shown when provided by the source. Some entries do not include all of them.")
    }
    private fun strings(a: JSONArray?) = if (a == null) "" else (0 until a.length()).joinToString(", ") { a.optString(it) }
}

data class VocabularyWord(val word: String, val context: String, val book: String, val created: Long = System.currentTimeMillis()) {
    fun json() = JSONObject().put("word", word).put("context", context).put("book", book).put("created", created)
    companion object { fun from(o: JSONObject) = VocabularyWord(o.getString("word"), o.optString("context"), o.optString("book"), o.optLong("created")) }
}

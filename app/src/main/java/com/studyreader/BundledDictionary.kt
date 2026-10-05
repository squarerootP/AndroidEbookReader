package com.studyreader

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

fun interface OfflineLookup { fun find(word: String): JSONArray? }

/** Indexed, read-only WordNet asset. Installation and lookups run on the dictionary worker. */
class BundledDictionary(context: Context) : OfflineLookup {
    private val assets = context.applicationContext.assets
    private val root = File(context.applicationContext.filesDir, "offline-dictionary")
    private val file = File(root, "wordnet-3.0-v1.db")
    private val stamp = File(root, "wordnet-3.0-v1.sha256")
    private val metadata by lazy { JSONObject(assets.open("dictionary/metadata.json").bufferedReader().use { it.readText() }) }
    private val parts = linkedMapOf("n" to "noun", "v" to "verb", "a" to "adjective", "r" to "adverb")
    private val rules = mapOf(
        "n" to listOf("s" to "", "ses" to "s", "xes" to "x", "zes" to "z", "ches" to "ch", "shes" to "sh", "men" to "man", "ies" to "y"),
        "v" to listOf("s" to "", "ies" to "y", "es" to "e", "es" to "", "ed" to "e", "ed" to "", "ing" to "e", "ing" to ""),
        "a" to listOf("er" to "", "est" to "", "er" to "e", "est" to "e")
    )

    private fun install() {
        val hash = metadata.getString("sha256")
        if (file.isFile && file.length() == metadata.getLong("bytes") && stamp.isFile && stamp.readText() == hash) return
        root.mkdirs()
        val temp = File(root, "wordnet-3.0-v1.tmp")
        try {
            val digest = MessageDigest.getInstance("SHA-256"); var size = 0L
            GZIPInputStream(assets.open("dictionary/" + metadata.getString("asset"))).use { input ->
                temp.outputStream().use { output ->
                    val bytes = ByteArray(32768)
                    while (true) {
                        val count = input.read(bytes); if (count < 0) break
                        size += count; require(size <= metadata.getLong("bytes")) { "Bundled dictionary is damaged." }
                        digest.update(bytes, 0, count); output.write(bytes, 0, count)
                    }
                }
            }
            require(size == metadata.getLong("bytes") && digest.digest().joinToString("") { "%02x".format(it) } == hash) { "Bundled dictionary is damaged." }
            SQLiteDatabase.openDatabase(temp.path, null, SQLiteDatabase.OPEN_READONLY).use { require(it.version == 1) }
            if (file.exists()) check(file.delete()) { "Could not replace offline dictionary." }
            check(temp.renameTo(file)) { "Could not install offline dictionary." }
            LibraryStore.atomic(stamp, hash)
        } finally { temp.delete() }
    }

    @Synchronized override fun find(word: String): JSONArray? {
        // Storage or database failure is an error, never a word miss that silently starts a network request.
        repeat(2) { attempt ->
            try {
                install()
                SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db -> return lookup(db, word) }
            } catch (e: SQLiteException) {
                if (attempt == 1) throw IllegalStateException("The offline dictionary could not be opened. Please reopen the app.", e)
                file.delete(); stamp.delete()
            }
        }
        return null
    }

    private fun lookup(db: SQLiteDatabase, word: String): JSONArray? {
        val entries = linkedMapOf<String, MutableMap<String, JSONArray>>()
        fun add(lemma: String, pos: String) {
            db.rawQuery("SELECT s.payload FROM lexemes l JOIN synsets s ON s.pos=l.pos AND s.id=l.synset WHERE l.lemma=? AND l.pos=? ORDER BY l.sense", arrayOf(lemma, pos)).use { rows ->
                if (!rows.moveToFirst()) return
                val meanings = entries.getOrPut(lemma) { linkedMapOf() }
                if (meanings.containsKey(pos)) return
                val definitions = JSONArray()
                do {
                    val sense = JSONObject(rows.getString(0))
                    val synonyms = JSONArray(sense.getJSONArray("words").strings().filter { !it.equals(lemma, true) }.map { it.replace('_', ' ') })
                    definitions.put(JSONObject().put("definition", sense.getString("definition")).put("examples", sense.getJSONArray("examples"))
                        .put("synonyms", synonyms).put("antonyms", sense.getJSONObject("antonyms").optJSONArray(lemma) ?: JSONArray()))
                } while (rows.moveToNext())
                meanings[pos] = definitions
            }
        }
        parts.keys.forEach { pos ->
            add(word, pos)
            // A noun such as "learning" must not hide its inflected verb senses under "learn".
            if (entries[word]?.containsKey(pos) != true) {
                // Irregular forms take precedence over suffix rules; check each candidate in its own part of speech.
                val candidates = linkedSetOf<String>()
                db.rawQuery("SELECT bases FROM exceptions WHERE form=? AND pos=?", arrayOf(word, pos)).use { rows ->
                    if (rows.moveToFirst()) candidates.addAll(JSONArray(rows.getString(0)).strings())
                }
                if (candidates.isEmpty()) rules[pos].orEmpty().forEach { (ending, replacement) ->
                    if (word.endsWith(ending) && word.length > ending.length) candidates += word.dropLast(ending.length) + replacement
                }
                if ('-' in word) candidates += word.replace('-', '_')
                candidates.forEach { add(it, pos) }
            }
        }
        if (entries.isEmpty()) return null
        return JSONArray(entries.map { (lemma, meanings) ->
            JSONObject().put("word", lemma.replace('_', ' ')).put("meanings", JSONArray(meanings.map { (pos, definitions) ->
                JSONObject().put("partOfSpeech", parts.getValue(pos)).put("definitions", definitions)
            })).put("sourceUrls", JSONArray(listOf("https://wordnet.princeton.edu/")))
                .put("license", JSONObject().put("name", "WordNet 3.0 license").put("url", "https://wordnet.princeton.edu/license-and-commercial-use"))
        })
    }
    private fun JSONArray.strings() = (0 until length()).map { getString(it) }
}

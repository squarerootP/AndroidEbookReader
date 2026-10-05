package com.studyreader

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** All callers serialize mutations on the activity thread; import uses separate new folders. */
class LibraryStore(val root: File) {
    val booksDir = File(root, "books").apply { mkdirs() }
    private val annotations = File(root, "marks.json")
    val marks = if (annotations.exists()) JSONArray(annotations.readText()).objects().map { Mark.from(it) }.toMutableList() else mutableListOf()
    var settings = File(root, "settings.json").let { if (it.exists()) ReadingSettings.from(JSONObject(it.readText())) else ReadingSettings() }

    fun books(): List<Book> = booksDir.listFiles().orEmpty().filter { File(it, "book.json").exists() }
        .mapNotNull { runCatching { Book.from(JSONObject(File(it, "book.json").readText())) }.getOrNull() }
        .sortedWith(compareByDescending<Book> { it.lastOpened }.thenBy { it.title.lowercase() })
    fun dir(book: Book) = File(booksDir, book.id)
    fun save(book: Book) = atomic(File(dir(book), "book.json"), book.json().toString())
    fun saveMarks() = atomic(annotations, JSONArray(marks.map { it.json() }).toString())
    fun saveSettings() = atomic(File(root, "settings.json"), settings.json().toString())
    fun marks(book: Book, type: String) = marks.filter { it.bookId == book.id && it.type == type }.sortedWith(compareBy<Mark> { it.section }.thenBy { it.start })
    fun remove(book: Book) {
        require(dir(book).canonicalFile.parentFile == booksDir.canonicalFile)
        dir(book).deleteRecursively()
        marks.removeAll { it.bookId == book.id }; saveMarks()
    }
    companion object {
        fun atomic(file: File, content: String) {
            file.parentFile?.mkdirs()
            val pending = File(file.parentFile, file.name + ".pending")
            pending.writeText(content)
            Files.move(pending.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }
}

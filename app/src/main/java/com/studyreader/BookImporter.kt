package com.studyreader

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.security.MessageDigest

class BookImporter(private val context: Context, private val store: LibraryStore) {
    fun import(uri: Uri): Book {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "Untitled"
        val ext = name.substringAfterLast('.', "").lowercase()
        require(ext in setOf("epub", "txt", "pdf", "md", "markdown", "docx")) { "Choose an EPUB, TXT, PDF, Markdown, or DOCX file." }
        val staging = File(context.cacheDir, "import-${System.nanoTime()}").apply { mkdirs() }
        try {
            val original = File(staging, "original.$ext")
            val digest = MessageDigest.getInstance("SHA-256")
            context.contentResolver.openInputStream(uri)?.use { input ->
                original.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024); var total = 0L
                    while (true) {
                        val n = input.read(buffer); if (n < 0) break
                        total += n; require(total <= 128L * 1024 * 1024) { "File exceeds the 128 MB import limit." }
                        digest.update(buffer, 0, n); out.write(buffer, 0, n)
                    }
                    require(total > 0) { "This file is empty." }
                }
            } ?: error("The file could not be opened. Try copying it to device storage first.")
            val id = digest.digest().joinToString("") { "%02x".format(it) }.take(24)
            val existing = File(store.booksDir, "$id/book.json")
            if (existing.exists()) return Book.from(org.json.JSONObject(existing.readText()))
            val title = name.substringBeforeLast('.').ifBlank { "Untitled" }
            val assets = File(staging, "images")
            val parsed = when (ext) {
                "epub" -> DocumentParser.epub(original, assets)
                "docx" -> DocumentParser.docx(original, assets, title)
                "pdf" -> ParcelFileDescriptor.open(original, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    PdfRenderer(fd).use { pdf -> ParsedBook(title, sections = (0 until pdf.pageCount).map { ParsedSection("Page ${it + 1}", "") }) }
                }
                else -> DocumentParser.plain(DocumentParser.decode(original.readBytes()), title, ext in setOf("md", "markdown"))
            }
            require(parsed.sections.isNotEmpty()) { "This book has no readable sections." }
            val sections = parsed.sections.mapIndexed { i, s ->
                val path = "section-$i.html"
                if (ext != "pdf") File(staging, path).writeText(s.html)
                Section(s.title, path, s.source)
            }
            val book = Book(id, parsed.title, parsed.author, if (ext == "markdown") "md" else ext, sections)
            File(staging, "book.json").writeText(book.json().toString())
            val target = File(store.booksDir, id)
            // Same app filesystem: atomic directory rename exposes only complete imports.
            require(staging.renameTo(target)) { "Unable to save the imported book." }
            return book
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }
}

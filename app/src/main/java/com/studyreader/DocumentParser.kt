package com.studyreader

import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser as HtmlParser
import java.io.File
import java.io.InputStream
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile

data class ParsedBook(val title: String, val author: String = "", val sections: List<ParsedSection>)
data class ParsedSection(val title: String, val html: String, val source: String = "")

/** Normalizes documents into inert HTML. Reading settings and text anchors share this representation. */
object DocumentParser {
    private val allowed = setOf("p", "div", "span", "h1", "h2", "h3", "h4", "h5", "h6", "br", "hr", "em", "i", "strong", "b", "u", "s", "sup", "sub", "blockquote", "ul", "ol", "li", "pre", "code", "table", "thead", "tbody", "tfoot", "tr", "th", "td", "caption", "a", "img", "figure", "figcaption", "dl", "dt", "dd", "section", "article")
    private val discard = "script,style,iframe,object,embed,form,input,button,textarea,select,link,meta,base,svg,math"
    private const val MAX_ENTRY = 16 * 1024 * 1024
    private const val MAX_EXPANDED = 96 * 1024 * 1024

    fun decode(data: ByteArray): String = when {
        data.size >= 2 && data[0] == 0xff.toByte() && data[1] == 0xfe.toByte() -> String(data, 2, data.size - 2, StandardCharsets.UTF_16LE)
        data.size >= 2 && data[0] == 0xfe.toByte() && data[1] == 0xff.toByte() -> String(data, 2, data.size - 2, StandardCharsets.UTF_16BE)
        else -> String(data, StandardCharsets.UTF_8).removePrefix("\uFEFF")
    }
    fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    fun textHtml(text: String): String = text.replace("\r\n", "\n").replace("\r", "\n").split(Regex("\n\\s*\n"))
        .joinToString("") { "<p>" + escape(it).replace("\n", "<br>") + "</p>" }
    fun chunks(text: String, limit: Int = 24000): List<String> {
        if (text.isEmpty()) return listOf("")
        val result = mutableListOf<String>(); var start = 0
        while (start < text.length) {
            var end = (start + limit).coerceAtMost(text.length)
            if (end < text.length) {
                val boundary = text.lastIndexOf('\n', end)
                if (boundary > start + limit / 2) end = boundary + 1
                if (end > start && text[end - 1].isHighSurrogate()) end--
            }
            result += text.substring(start, end); start = end
        }
        return result
    }
    fun plain(text: String, title: String, markdown: Boolean): ParsedBook {
        val parser = Parser.builder().extensions(listOf(TablesExtension.create())).build()
        val renderer = HtmlRenderer.builder().extensions(listOf(TablesExtension.create())).sanitizeUrls(true).build()
        // Markdown stays one section to preserve code blocks and list structure across arbitrary splits.
        val parts = if (markdown) listOf(text) else chunks(text)
        return ParsedBook(title, sections = parts.mapIndexed { i, part ->
            val html = clean(if (markdown) renderer.render(parser.parse(part)) else textHtml(part))
            val heading = Jsoup.parse(html).selectFirst("h1,h2,h3")?.text()
            ParsedSection(heading ?: if (parts.size == 1) title else "Part ${i + 1}", html)
        })
    }

    fun clean(html: String, image: (String) -> String? = { null }, link: (String) -> String? = { if (it.startsWith("#")) it else null }): String {
        val doc = Jsoup.parseBodyFragment(html); doc.outputSettings().prettyPrint(false)
        doc.select(discard).remove()
        doc.body().getAllElements().toList().drop(1).forEach { el ->
            if (el.tagName() !in allowed) { el.unwrap(); return@forEach }
            val id = el.attr("id").take(160)
            val src = if (el.tagName() == "img") image(el.attr("src")) else null
            val href = if (el.tagName() == "a") link(el.attr("href")) else null
            val alt = el.attr("alt"); val cols = el.attr("colspan"); val rows = el.attr("rowspan")
            el.clearAttributes()
            if (id.isNotEmpty()) el.attr("id", id)
            if (el.tagName() == "img") {
                if (src == null) { el.replaceWith(TextNode(if (alt.isNotBlank()) "[Image: $alt]" else "")); return@forEach }
                el.attr("src", src).attr("alt", alt)
            }
            if (href != null) el.attr("href", href)
            if (cols.toIntOrNull() in 1..100) el.attr("colspan", cols)
            if (rows.toIntOrNull() in 1..100) el.attr("rowspan", rows)
        }
        return doc.body().html()
    }
    fun rawText(html: String): String {
        val out = StringBuilder()
        fun visit(n: Node) { if (n is TextNode) out.append(n.wholeText) else n.childNodes().forEach { visit(it) } }
        visit(Jsoup.parseBodyFragment(html).body()); return out.toString()
    }
    fun resolve(base: String, relative: String): String? = runCatching {
        if (relative.contains('\\') || relative.startsWith("/") || relative.contains('\u0000')) return null
        val uri = URI("https://archive.local/" + base).resolve(relative).normalize()
        if (uri.host != "archive.local" || uri.scheme != "https") return null
        uri.path.removePrefix("/").takeIf { !it.startsWith("../") }
    }.getOrNull()
    private fun InputStream.bounded(): ByteArray {
        val output = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
        while (true) {
            val count = read(buffer); if (count < 0) break
            require(output.size() + count <= MAX_ENTRY) { "A document section is too large (limit 16 MB)." }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
    private fun validate(zip: ZipFile) {
        val entries = zip.entries().asSequence().toList()
        require(entries.size <= 10000) { "Too many entries in document." }
        var total = 0L
        entries.forEach {
            require(it.size in 0..MAX_ENTRY.toLong()) { "A document section is too large." }
            total += it.size
            require(total <= MAX_EXPANDED) { "Expanded document exceeds 96 MB." }
            val path = it.name
            require(!path.startsWith("/") && !path.contains('\\') && path.split('/').none { p -> p == ".." }) { "Invalid archive path." }
        }
    }
    fun epub(file: File, assets: File): ParsedBook = ZipFile(file).use { zip ->
        validate(zip); assets.mkdirs()
        fun xml(name: String) = Jsoup.parse(decode(zip.getInputStream(zip.getEntry(name) ?: error("Missing EPUB section: $name")).use { it.bounded() }), "", HtmlParser.xmlParser())
        zip.getEntry("META-INF/encryption.xml")?.let {
            val algorithms = xml("META-INF/encryption.xml").getElementsByTag("EncryptionMethod").map { method -> method.attr("Algorithm") }
            require(algorithms.all { algorithm -> algorithm in setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC") }) { "Encrypted/DRM EPUB files are not supported. Import a DRM-free copy." }
        }
        val opf = xml("META-INF/container.xml").selectFirst("rootfile")?.attr("full-path") ?: error("EPUB container is missing.")
        require(resolve("", opf) == opf) { "Invalid EPUB package path." }
        val packageDoc = xml(opf)
        val items = packageDoc.select("manifest > item").associateBy { it.attr("id") }
        val spine = packageDoc.select("spine > itemref").filter { it.attr("linear") != "no" }.map { ref ->
            val item = items[ref.attr("idref")] ?: error("EPUB reading order is invalid.")
            resolve(opf, item.attr("href")) ?: error("Invalid EPUB section path.")
        }
        require(spine.isNotEmpty()) { "EPUB contains no readable chapters." }
        val raster = mapOf("image/jpeg" to "jpg", "image/png" to "png", "image/gif" to "gif", "image/webp" to "webp", "image/svg+xml" to "svg")
        val imagePaths = mutableMapOf<String, String>()
        items.values.forEach { item ->
            val ext = raster[item.attr("media-type")] ?: return@forEach
            val path = resolve(opf, item.attr("href")) ?: return@forEach
            val entry = zip.getEntry(path) ?: return@forEach
            val name = "image-${imagePaths.size}.$ext"
            File(assets, name).writeBytes(zip.getInputStream(entry).use { it.bounded() }); imagePaths[path] = "https://reader.local/images/$name"
        }
        val sections = spine.mapIndexed { index, path ->
            val doc = xml(path)
            // Fixed layout books frequently embed their illustration inside a simple SVG wrapper.
            doc.select("svg").toList().forEach { svg ->
                val image = svg.selectFirst("image")
                val href = image?.attr("xlink:href")?.ifBlank { image.attr("href") }
                if (!href.isNullOrBlank()) svg.replaceWith(Element("img").attr("src", href))
            }
            val body = doc.selectFirst("body")?.html() ?: doc.html()
            val html = clean(body, { src -> resolve(path, src)?.let { imagePaths[it] } }, { href ->
                val target = resolve(path, href)
                val idx = spine.indexOf(target)
                if (idx < 0) null else "reader://chapter/$idx" + if (href.contains('#')) "#" + href.substringAfter('#') else ""
            })
            val title = doc.selectFirst("h1,h2,h3")?.text()?.takeIf { it.isNotBlank() } ?: "Chapter ${index + 1}"
            ParsedSection(title, html, path)
        }
        val title = packageDoc.getElementsByTag("dc:title").first()?.text()?.ifBlank { null } ?: file.nameWithoutExtension
        val author = packageDoc.getElementsByTag("dc:creator").first()?.text().orEmpty()
        ParsedBook(title, author, sections)
    }

    fun docx(file: File, assets: File, title: String): ParsedBook = ZipFile(file).use { zip ->
        validate(zip); assets.mkdirs()
        fun xml(name: String) = zip.getEntry(name)?.let { entry -> Jsoup.parse(decode(zip.getInputStream(entry).use { it.bounded() }), "", HtmlParser.xmlParser()) }
        val document = xml("word/document.xml") ?: error("This DOCX has no document body.")
        val rels = xml("word/_rels/document.xml.rels")?.getElementsByTag("Relationship")?.associateBy { it.attr("Id") }.orEmpty()
        val images = mutableMapOf<String, String>()
        rels.forEach { (id, rel) ->
            if (rel.attr("TargetMode") == "External") return@forEach
            val path = resolve("word/document.xml", rel.attr("Target")) ?: return@forEach
            val ext = path.substringAfterLast('.').lowercase()
            if (ext !in setOf("png", "jpg", "jpeg", "gif", "webp")) return@forEach
            val entry = zip.getEntry(path) ?: return@forEach
            val name = "image-${images.size}.$ext"
            File(assets, name).writeBytes(zip.getInputStream(entry).use { it.bounded() }); images[id] = "https://reader.local/images/$name"
        }
        fun inline(node: Element): String = buildString {
            node.children().forEach { el ->
                when (el.tagName()) {
                    "w:t" -> append(escape(el.wholeText()))
                    "w:tab" -> append("&emsp;")
                    "w:br", "w:cr" -> append("<br>")
                    "a:blip" -> images[el.attr("r:embed")]?.let { append("<img src=\"$it\" alt=\"Document illustration\">") }
                    "w:rPr", "w:pPr", "w:del" -> Unit
                    "w:r" -> {
                        var text = inline(el)
                        val props = el.getElementsByTag("w:rPr").first()
                        if (props?.getElementsByTag("w:b")?.any { it.attr("w:val") !in setOf("0", "false", "off") } == true) text = "<strong>$text</strong>"
                        if (props?.getElementsByTag("w:i")?.any { it.attr("w:val") !in setOf("0", "false", "off") } == true) text = "<em>$text</em>"
                        append(text)
                    }
                    else -> append(inline(el))
                }
            }
        }
        fun block(el: Element): String = when (el.tagName()) {
            "w:p" -> {
                val style = el.getElementsByTag("w:pStyle").first()?.attr("w:val").orEmpty()
                val level = Regex("(?i)heading([1-6])").find(style)?.groupValues?.get(1)
                val tag = if (level != null) "h$level" else "p"
                "<$tag>${inline(el)}</$tag>"
            }
            "w:tbl" -> "<table>" + el.getElementsByTag("w:tr").joinToString("") { row ->
                "<tr>" + row.children().filter { it.tagName() == "w:tc" }.joinToString("") { cell -> "<td>" + cell.children().joinToString("") { block(it) } + "</td>" } + "</tr>"
            } + "</table>"
            else -> ""
        }
        val body = document.getElementsByTag("w:body").first() ?: error("DOCX body is missing.")
        val sections = mutableListOf<ParsedSection>(); val html = StringBuilder(); var heading = title
        body.children().forEach { el ->
            val b = block(el)
            if (b.startsWith("<h1>") && html.isNotEmpty()) {
                sections += ParsedSection(heading, clean(html.toString(), { it.takeIf { s -> s.startsWith("https://reader.local/images/") } }))
                html.clear(); heading = Jsoup.parse(b).text()
            } else if (b.startsWith("<h1>")) heading = Jsoup.parse(b).text()
            html.append(b)
        }
        sections += ParsedSection(heading, clean(html.toString(), { it.takeIf { s -> s.startsWith("https://reader.local/images/") } }))
        ParsedBook(title, sections = sections)
    }
}

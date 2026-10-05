package com.studyreader

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

/** Text offsets and normalized rectangles over unchanged original PDF pixels. */
data class PdfGlyph(val start: Int, val end: Int, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun json() = JSONArray(listOf(start, end, left, top, right, bottom))
}
data class PdfSelection(val start: Int, val end: Int, val text: String, val context: String)
data class PdfTextPage(val text: String, val glyphs: List<PdfGlyph>) {
    fun json() = JSONObject().put("schema", 1).put("text", text).put("glyphs", JSONArray(glyphs.map { it.json() }))
    fun glyphAt(x: Float, y: Float, toleranceX: Float = .005f, toleranceY: Float = .005f): PdfGlyph? = glyphs
        .filter { x >= it.left - toleranceX && x <= it.right + toleranceX && y >= it.top - toleranceY && y <= it.bottom + toleranceY }
        .minByOrNull { hypot(((it.left + it.right) / 2 - x) / toleranceX.coerceAtLeast(.0001f), ((it.top + it.bottom) / 2 - y) / toleranceY.coerceAtLeast(.0001f)) }
    fun nearestGlyph(x: Float, y: Float): PdfGlyph? = glyphs.minByOrNull {
        val dx = maxOf(it.left - x, 0f, x - it.right); val dy = maxOf(it.top - y, 0f, y - it.bottom); dx * dx + dy * dy
    }
    fun wordAt(glyph: PdfGlyph): PdfSelection? {
        fun wordChar(c: Char) = c.isLetterOrDigit() || c in "'-’_" || Character.getType(c) == Character.NON_SPACING_MARK.toInt()
        val anchor = (glyph.start until glyph.end).firstOrNull { it in text.indices && wordChar(text[it]) } ?: return null
        var start = anchor; var end = anchor + 1
        while (start > 0 && wordChar(text[start - 1])) start--
        while (end < text.length && wordChar(text[end])) end++
        return selection(start, end)
    }
    fun selection(start: Int, end: Int): PdfSelection? {
        if (start < 0 || end > text.length || start >= end) return null
        val quote = text.substring(start, end); if (quote.isBlank()) return null
        return PdfSelection(start, end, quote, text.substring((start - 100).coerceAtLeast(0), (end + 100).coerceAtMost(text.length)))
    }
    fun selectedGlyphs(start: Int, end: Int) = glyphs.filter { it.end > start && it.start < end }
    companion object {
        fun from(o: JSONObject): PdfTextPage {
            require(o.getInt("schema") == 1)
            val list = o.getJSONArray("glyphs")
            return PdfTextPage(o.getString("text"), (0 until list.length()).map {
                val g = list.getJSONArray(it); PdfGlyph(g.getInt(0), g.getInt(1), g.getDouble(2).toFloat(), g.getDouble(3).toFloat(), g.getDouble(4).toFloat(), g.getDouble(5).toFloat())
            })
        }
    }
}

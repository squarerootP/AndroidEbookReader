package com.studyreader

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Section(val title: String, val file: String, val source: String = "") {
    fun json() = JSONObject().put("title", title).put("file", file).put("source", source)
}

data class Book(
    val id: String, val title: String, val author: String, val format: String,
    val sections: List<Section>, var section: Int = 0, var offset: Int = 0,
    var progress: Double = 0.0, var lastOpened: Long = 0, var pdfText: Boolean = false
) {
    fun json() = JSONObject().put("id", id).put("title", title).put("author", author)
        .put("format", format).put("sections", JSONArray(sections.map { it.json() }))
        .put("section", section).put("offset", offset).put("progress", progress)
        .put("lastOpened", lastOpened).put("pdfText", pdfText)
    companion object {
        fun from(o: JSONObject) = Book(o.getString("id"), o.getString("title"), o.optString("author"), o.getString("format"),
            o.getJSONArray("sections").objects().map { Section(it.getString("title"), it.getString("file"), it.optString("source")) },
            o.optInt("section"), o.optInt("offset"), o.optDouble("progress", 0.0), o.optLong("lastOpened"), o.optBoolean("pdfText"))
    }
}

data class Mark(
    val id: String = UUID.randomUUID().toString(), val bookId: String,
    val type: String, val section: Int, val start: Int, val end: Int,
    val quote: String, var note: String = "", val color: String = "#f3d777",
    val created: Long = System.currentTimeMillis(), val pdfText: Boolean = false
) {
    fun json() = JSONObject().put("id", id).put("bookId", bookId).put("type", type)
        .put("section", section).put("start", start).put("end", end).put("quote", quote)
        .put("note", note).put("color", color).put("created", created).put("pdfText", pdfText)
    companion object {
        fun from(o: JSONObject) = Mark(o.getString("id"), o.getString("bookId"), o.getString("type"), o.getInt("section"),
            o.getInt("start"), o.getInt("end"), o.getString("quote"), o.optString("note"), o.optString("color", "#f3d777"),
            o.optLong("created"), o.optBoolean("pdfText"))
    }
}

data class ReadingSettings(
    var font: String = "serif", var size: Int = 20, var lineHeight: Double = 1.65,
    var margin: Int = 24, var background: String = "#f7f5ef", var foreground: String = "#282c27",
    var mode: String = "pages", var keepAwake: Boolean = false
) {
    fun json() = JSONObject().put("font", font).put("size", size).put("lineHeight", lineHeight)
        .put("margin", margin).put("background", background).put("foreground", foreground)
        .put("mode", mode).put("keepAwake", keepAwake)
    companion object {
        fun from(o: JSONObject) = ReadingSettings(o.optString("font", "serif"), o.optInt("size", 20).coerceIn(12, 40),
            o.optDouble("lineHeight", 1.65).coerceIn(1.2, 2.2), o.optInt("margin", 24).coerceIn(12, 56),
            o.optString("background", "#f7f5ef"), o.optString("foreground", "#282c27"),
            if (o.optString("mode") == "scroll") "scroll" else "pages", o.optBoolean("keepAwake"))
    }
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

package com.studyreader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import java.util.concurrent.ExecutorService

/** Lazy original-page PDF scrolling with a 12 MB cache and cancellation on view reuse. */
class PdfPageAdapter(
    private val context: Context, private val file: File, private val count: Int,
    private val engine: PdfEngine, private val executor: ExecutorService,
    private val zoomPage: (Int) -> Unit,
    private val marksForPage: (Int) -> List<Mark> = { emptyList() },
    private val selectionChanged: (Int, PdfSelection?, ZoomImageView) -> Unit = { _, _, _ -> },
    private val annotationTapped: (String) -> Unit = {},
    private val emptyText: () -> Unit = {}
) : BaseAdapter() {
    @Volatile private var active = true
    private class Ticket(val page: Int) { @Volatile var cancelled = false }
    private class Holder(val box: FrameLayout, val image: ZoomImageView, val loading: ProgressBar, val label: TextView, var ticket: Ticket? = null, var failed: Boolean = false)
    private data class Page(val bitmap: Bitmap, val layout: PdfTextPage?)
    private val holders = java.util.WeakHashMap<ZoomImageView, Int>()
    private val cache = object : LruCache<Int, Page>(12 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Page) = value.bitmap.byteCount + (value.layout?.glyphs?.size ?: 0) * 32 + (value.layout?.text?.length ?: 0) * 2
        // Visible views may still own an evicted bitmap; Android will reclaim it when detached.
    }
    private fun dp(n: Int) = (n * context.resources.displayMetrics.density).toInt()
    fun close() { active = false; cache.evictAll() }
    fun refreshMarks() { holders.forEach { (view, page) -> view.highlights = marksForPage(page) } }
    fun clearSelection() { holders.keys.forEach { it.clearTextSelection(false) } }
    override fun getCount() = count
    override fun getItem(position: Int) = position
    override fun getItemId(position: Int) = position.toLong()
    override fun hasStableIds() = true
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val holder = if (convertView?.tag is Holder) convertView.tag as Holder else {
            val box = FrameLayout(context)
            val image = ZoomImageView(context).apply { zoomEnabled = false; navigationEnabled = false }
            box.addView(image, FrameLayout.LayoutParams(-1, -1).apply { topMargin = dp(24); bottomMargin = dp(16) })
            val loading = ProgressBar(context); box.addView(loading, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
            val label = TextView(context).apply { textSize = 11f; gravity = Gravity.CENTER; setTextColor(Color.rgb(112, 122, 113)) }
            box.addView(label, FrameLayout.LayoutParams(-1, dp(24), Gravity.TOP))
            Holder(box, image, loading, label).also { box.tag = it }
        }
        // A toolbar or screen-size change can request the same visible row again.
        // Keep its text layer and selection; only a different page requires rebinding.
        if (holders[holder.image] == position && holder.ticket?.cancelled == false && !holder.failed) {
            holder.image.highlights = marksForPage(position)
            val width = parent.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
            val drawable = holder.image.drawable
            val height = if (drawable != null) width.toFloat() * drawable.intrinsicHeight / drawable.intrinsicWidth.coerceAtLeast(1) else width * 1.4f
            holder.box.layoutParams = android.widget.AbsListView.LayoutParams(-1, height.toInt() + dp(40))
            return holder.box
        }
        holder.ticket?.cancelled = true
        holder.image.setOnClickListener(null)
        if (holder.image.currentSelection() != null) selectionChanged(holders[holder.image] ?: position, null, holder.image)
        val ticket = Ticket(position); holder.ticket = ticket; holder.failed = false
        holders[holder.image] = position
        holder.label.text = "Page ${position + 1}"
        holder.image.contentDescription = "PDF page ${position + 1}. Long-press text to select; tap the center to zoom. Swipe vertically to scroll."
        holder.image.textPage = null; holder.image.highlights = marksForPage(position)
        holder.image.onSelection = { selectionChanged(position, it, holder.image) }
        holder.image.onAnnotation = annotationTapped; holder.image.onEmptyText = emptyText
        holder.image.onCenterTap = { zoomPage(position) }
        holder.image.setImageDrawable(null); holder.loading.visibility = View.VISIBLE
        val width = parent.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
        val existing = cache.get(position)
        fun display(page: Page) {
            holder.image.setImageBitmap(page.bitmap); holder.image.textPage = page.layout; holder.loading.visibility = View.GONE
            val currentWidth = parent.width.takeIf { it > 0 } ?: width
            holder.box.layoutParams = android.widget.AbsListView.LayoutParams(-1, (currentWidth.toFloat() * page.bitmap.height / page.bitmap.width).toInt() + dp(40))
        }
        holder.box.layoutParams = android.widget.AbsListView.LayoutParams(-1, (width * 1.4f).toInt() + dp(40))
        if (existing != null) display(existing) else executor.execute {
            if (!active || ticket.cancelled) return@execute
            val result = runCatching {
                val image = engine.render(file, position, width.coerceAtMost(1200))
                Page(image, runCatching { engine.layout(file, position) }.getOrNull())
            }
            holder.box.post {
                if (!active) { result.getOrNull()?.bitmap?.recycle(); return@post }
                result.getOrNull()?.let { cache.put(position, it) }
                if (ticket.cancelled) return@post
                result.fold({ display(it) }, {
                    holder.failed = true
                    holder.loading.visibility = View.GONE
                    holder.label.text = "Page ${position + 1}: unable to render. Tap to retry."
                    holder.image.setOnClickListener { notifyDataSetChanged() }
                })
            }
        }
        return holder.box
    }
}

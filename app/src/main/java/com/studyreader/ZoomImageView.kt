package com.studyreader

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import android.widget.ImageView

/** Original PDF pixels with a separately positioned selectable text and annotation layer. */
class ZoomImageView(context: Context) : ImageView(context) {
    var zoomEnabled = true
    var navigationEnabled = true
    var onPageTurn: ((Int) -> Unit)? = null
    var onSelection: ((PdfSelection?) -> Unit)? = null
    var onAnnotation: ((String) -> Unit)? = null
    var onEmptyText: (() -> Unit)? = null
    var onCenterTap: (() -> Unit)? = null
    var textPage: PdfTextPage? = null
        set(value) { field = value; clearTextSelection(false); invalidate() }
    var highlights: List<Mark> = emptyList()
        set(value) { field = value; invalidate() }
    private val transform = Matrix()
    private var scale = 1f
    private var lastX = 0f; private var lastY = 0f
    private var downX = 0f; private var downY = 0f
    private var moved = false; private var suppressNavigation = false
    private var dragHandle = -1
    private var selected: PdfSelection? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val zoom = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean { suppressNavigation = true; return zoomEnabled }
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val next = (scale * detector.scaleFactor).coerceIn(1f, 5f)
            transform.postScale(next / scale, next / scale, detector.focusX, detector.focusY)
            scale = next; constrain(); return true
        }
    })
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onLongPress(e: MotionEvent) {
            if (suppressNavigation) return
            val page = textPage
            if (page == null || page.glyphs.isEmpty()) { onEmptyText?.invoke(); return }
            val point = pagePoint(e.x, e.y) ?: return; val bounds = imageBounds()
            val glyph = page.glyphAt(point[0], point[1], 8 * density / bounds.width().coerceAtLeast(1f), 8 * density / bounds.height().coerceAtLeast(1f)) ?: return
            selected = page.wordAt(glyph) ?: return
            suppressNavigation = true; dragHandle = 1
            parent?.requestDisallowInterceptTouchEvent(true); onSelection?.invoke(selected); invalidate()
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (!zoomEnabled || selected != null) return true
            suppressNavigation = true
            if (scale > 1.01f) fit() else { transform.postScale(2f, 2f, e.x, e.y); scale = 2f; constrain() }; return true
        }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (suppressNavigation || moved) return true
            if (selected != null) { clearTextSelection(); return true }
            val point = pagePoint(e.x, e.y); val glyph = point?.let { textPage?.glyphAt(it[0], it[1]) }
            highlights.firstOrNull { glyph != null && glyph.end > it.start && glyph.start < it.end }?.let { onAnnotation?.invoke(it.id); return true }
            if (navigationEnabled && scale <= 1.01f && e.x < width * .24f) onPageTurn?.invoke(-1)
            else if (navigationEnabled && scale <= 1.01f && e.x > width * .76f) onPageTurn?.invoke(1)
            else onCenterTap?.invoke()
            return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (!navigationEnabled || suppressNavigation || selected != null || scale > 1.01f || e1 == null) return false
            val dx = e2.x - e1.x; val dy = e2.y - e1.y
            val delta = if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) dx else dy
            if (kotlin.math.abs(delta) < 48 * density || maxOf(kotlin.math.abs(velocityX), kotlin.math.abs(velocityY)) < 120 * density) return false
            onPageTurn?.invoke(if (delta < 0) 1 else -1); return true
        }
    })
    init { scaleType = ScaleType.MATRIX; contentDescription = "PDF page. Long-press text to select; drag blue handles to extend. Swipe or tap an edge to turn pages; pinch to zoom." }
    override fun setImageDrawable(drawable: Drawable?) { super.setImageDrawable(drawable); post { fit() } }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val anchor = if (oldw > 0 && oldh > 0) pagePoint(oldw / 2f, oldh / 2f) else null; val oldScale = scale
        super.onSizeChanged(w, h, oldw, oldh); fit()
        if (anchor != null && oldScale > 1.01f) {
            val d = drawable ?: return; val center = floatArrayOf(anchor[0] * d.intrinsicWidth, anchor[1] * d.intrinsicHeight)
            transform.postScale(oldScale, oldScale, w / 2f, h / 2f); scale = oldScale; transform.mapPoints(center)
            transform.postTranslate(w / 2f - center[0], h / 2f - center[1]); constrain()
        }
    }
    private fun fit() {
        val d = drawable ?: return
        if (width <= 0 || height <= 0) return
        val base = minOf(width.toFloat() / d.intrinsicWidth, height.toFloat() / d.intrinsicHeight)
        scale = 1f; transform.reset(); transform.postScale(base, base)
        transform.postTranslate((width - d.intrinsicWidth * base) / 2, (height - d.intrinsicHeight * base) / 2); imageMatrix = transform; invalidate()
    }
    private fun constrain() {
        val bounds = imageBounds()
        val dx = if (bounds.width() <= width) (width - bounds.width()) / 2 - bounds.left else if (bounds.left > 0) -bounds.left else if (bounds.right < width) width - bounds.right else 0f
        val dy = if (bounds.height() <= height) (height - bounds.height()) / 2 - bounds.top else if (bounds.top > 0) -bounds.top else if (bounds.bottom < height) height - bounds.bottom else 0f
        transform.postTranslate(dx, dy); imageMatrix = transform; invalidate()
    }
    private fun imageBounds(): RectF {
        val d = drawable ?: return RectF()
        return RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat()).also { imageMatrix.mapRect(it) }
    }
    private fun pagePoint(x: Float, y: Float): FloatArray? {
        val d = drawable ?: return null; val inverse = Matrix()
        if (!imageMatrix.invert(inverse)) return null
        return floatArrayOf(x, y).also { inverse.mapPoints(it); it[0] /= d.intrinsicWidth; it[1] /= d.intrinsicHeight }
    }
    private fun rect(glyph: PdfGlyph): RectF {
        val d = drawable ?: return RectF()
        return RectF(glyph.left * d.intrinsicWidth, glyph.top * d.intrinsicHeight, glyph.right * d.intrinsicWidth, glyph.bottom * d.intrinsicHeight).also { imageMatrix.mapRect(it) }
    }
    private fun handles(): List<Pair<Float, Float>> {
        val s = selected ?: return emptyList(); val glyphs = textPage?.selectedGlyphs(s.start, s.end).orEmpty()
        if (glyphs.isEmpty()) return emptyList()
        val a = rect(glyphs.first()); val b = rect(glyphs.last())
        return listOf(a.left to a.bottom + 7 * density, b.right to b.bottom + 7 * density)
    }
    fun clearTextSelection(notify: Boolean = true) { selected = null; dragHandle = -1; if (notify) onSelection?.invoke(null); invalidate() }
    fun showTextSelection(start: Int, end: Int, notify: Boolean = false) { selected = textPage?.selection(start, end); if (notify) onSelection?.invoke(selected); invalidate() }
    fun currentSelection() = selected
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas); val page = textPage ?: return
        highlights.forEach { mark ->
            paint.color = runCatching { Color.parseColor(mark.color) }.getOrDefault(Color.YELLOW); paint.alpha = 100
            page.selectedGlyphs(mark.start, mark.end).forEach { canvas.drawRect(rect(it), paint) }
        }
        selected?.let { s ->
            paint.color = Color.rgb(73, 137, 194); paint.alpha = 100
            page.selectedGlyphs(s.start, s.end).forEach { canvas.drawRect(rect(it), paint) }
            paint.alpha = 255; handles().forEach { canvas.drawCircle(it.first, it.second, 7 * density, paint) }
        }
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            lastX = event.x; lastY = event.y; downX = event.x; downY = event.y; moved = false; suppressNavigation = false; dragHandle = -1
            handles().forEachIndexed { i, h -> if (kotlin.math.hypot(event.x - h.first, event.y - h.second) <= 25 * density) dragHandle = i }
            if (dragHandle >= 0) { suppressNavigation = true; parent?.requestDisallowInterceptTouchEvent(true) }
        }
        if (event.pointerCount > 1) { suppressNavigation = true; dragHandle = -1; if (zoomEnabled) parent?.requestDisallowInterceptTouchEvent(true) }
        if (zoomEnabled) zoom.onTouchEvent(event)
        if (dragHandle < 0) gestures.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (kotlin.math.hypot(event.x - downX, event.y - downY) > slop) moved = true
                if (dragHandle >= 0 && event.pointerCount == 1) {
                    val page = textPage; val s = selected; val point = pagePoint(event.x, event.y)
                    val glyph = if (point == null) null else page?.nearestGlyph(point[0], point[1])
                    if (page != null && s != null && glyph != null) {
                        selected = if (dragHandle == 0) page.selection(glyph.start.coerceAtMost(s.end - 1), s.end) else page.selection(s.start, glyph.end.coerceAtLeast(s.start + 1))
                        onSelection?.invoke(selected); invalidate()
                    }
                } else if (!zoom.isInProgress && event.pointerCount == 1 && scale > 1.01f) {
                    parent?.requestDisallowInterceptTouchEvent(true); transform.postTranslate(event.x - lastX, event.y - lastY); constrain()
                }
                lastX = event.x; lastY = event.y
            }
            MotionEvent.ACTION_UP -> { dragHandle = -1; parent?.requestDisallowInterceptTouchEvent(false); performClick() }
            MotionEvent.ACTION_CANCEL -> { dragHandle = -1; suppressNavigation = true; parent?.requestDisallowInterceptTouchEvent(false) }
        }; return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}

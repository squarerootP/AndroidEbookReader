package com.studyreader

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.WebView
import kotlin.math.abs

/** Paging gestures are routed before WebView consumes them; scrolling and text handles stay native. */
class ReaderWebView(context: Context) : WebView(context) {
    var pagingEnabled = true
    var selectionActive = false
    var documentSession = ""
    private var touchSession = ""
    var onPageSwipe: ((Int) -> Unit)? = null
    var onEdgeTap: ((Float, Float) -> Unit)? = null
    private var downX = 0f; private var downY = 0f; private var downTime = 0L
    private var interceptSwipe = false; private var multiTouch = false; private var moved = false
    private var touchSelection = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) { touchSession = documentSession; touchSelection = selectionActive; downX = event.x; downY = event.y; downTime = event.eventTime; interceptSwipe = false; multiTouch = false; moved = false }
        if (event.pointerCount > 1 || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) multiTouch = true
        val dx = event.x - downX; val dy = event.y - downY
        if (event.actionMasked == MotionEvent.ACTION_MOVE && (abs(dx) > slop || abs(dy) > slop)) moved = true
        if (event.actionMasked == MotionEvent.ACTION_MOVE && touchSession == documentSession && pagingEnabled && !touchSelection && !selectionActive && !multiTouch && event.eventTime - downTime < ViewConfiguration.getLongPressTimeout() && abs(dx) > maxOf(slop * 2f, 24 * resources.displayMetrics.density) && abs(dx) > abs(dy) * 1.3f) {
            if (!interceptSwipe) {
                interceptSwipe = true
                val cancel = MotionEvent.obtain(event); cancel.action = MotionEvent.ACTION_CANCEL; super.onTouchEvent(cancel); cancel.recycle()
                parent?.requestDisallowInterceptTouchEvent(true)
            }
        }
        if (interceptSwipe) {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                if (touchSession == documentSession && abs(dx) > 48 * resources.displayMetrics.density && !multiTouch && !selectionActive) onPageSwipe?.invoke(if (dx < 0) 1 else -1)
                interceptSwipe = false; parent?.requestDisallowInterceptTouchEvent(false)
            } else if (event.actionMasked == MotionEvent.ACTION_CANCEL) { interceptSwipe = false; parent?.requestDisallowInterceptTouchEvent(false) }
            return true
        }
        if (event.actionMasked == MotionEvent.ACTION_UP && touchSession == documentSession && pagingEnabled && !touchSelection && !selectionActive && !moved && !multiTouch && event.eventTime - downTime < ViewConfiguration.getLongPressTimeout()) onEdgeTap?.invoke(event.x / width.coerceAtLeast(1), event.y / height.coerceAtLeast(1))
        return super.onTouchEvent(event)
    }
}

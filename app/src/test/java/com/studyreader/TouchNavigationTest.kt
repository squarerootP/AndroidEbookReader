package com.studyreader

import android.app.Activity
import android.graphics.Bitmap
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import java.io.File
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class TouchNavigationTest {
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun send(view: View, action: Int, x: Float, y: Float, down: Long) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0); view.onTouchEvent(event); event.recycle()
    }
    private fun tap(view: View, x: Float, y: Float) {
        val down = SystemClock.uptimeMillis(); send(view, MotionEvent.ACTION_DOWN, x, y, down); idle(30); send(view, MotionEvent.ACTION_UP, x, y, down); idle(350)
    }
    private fun swipe(view: View, fromX: Float, toX: Float, y: Float = 300f) {
        val down = SystemClock.uptimeMillis(); send(view, MotionEvent.ACTION_DOWN, fromX, y, down)
        idle(40); send(view, MotionEvent.ACTION_MOVE, (fromX + toX) / 2, y, down)
        idle(40); send(view, MotionEvent.ACTION_MOVE, toX, y, down)
        idle(20); send(view, MotionEvent.ACTION_UP, toX, y, down); idle(350)
    }
    private fun page() = PdfTextPage("Curiosity helps learning.", "Curiosity helps learning.".mapIndexedNotNull { i, c ->
        if (c.isWhitespace()) null else PdfGlyph(i, i + 1, .1f + i * .025f, .2f, .122f + i * .025f, .23f)
    })
    private fun image(activity: Activity) = ZoomImageView(activity).apply {
        setImageBitmap(Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)); layout(0, 0, 400, 600); textPage = page()
        shadowOf(Looper.getMainLooper()).idle()
    }
    @Test fun `PDF edge taps and horizontal swipes turn pages once`() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val view = image(controller.get()); val turns = mutableListOf<Int>(); view.onPageTurn = { turns += it }
            tap(view, 370f, 300f); tap(view, 30f, 300f); swipe(view, 320f, 80f); swipe(view, 80f, 320f)
            assertEquals(listOf(1, -1, 1, -1), turns)
            tap(view, 200f, 400f); assertEquals(4, turns.size)
        } finally { controller.pause().stop().destroy() }
    }
    @Test fun `PDF long press selects a word and drag handle extends the original page passage`() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val view = image(controller.get()); val turns = mutableListOf<Int>(); view.onPageTurn = { turns += it }
            val down = SystemClock.uptimeMillis(); send(view, MotionEvent.ACTION_DOWN, 55f, 128f, down); idle(650)
            assertEquals("Curiosity", view.currentSelection()?.text)
            send(view, MotionEvent.ACTION_UP, 55f, 128f, down); idle(350)
            val handle = SystemClock.uptimeMillis(); send(view, MotionEvent.ACTION_DOWN, 129f, 145f, handle); idle(40)
            send(view, MotionEvent.ACTION_MOVE, 289f, 128f, handle); idle(40); send(view, MotionEvent.ACTION_UP, 289f, 128f, handle)
            assertEquals("Curiosity helps learning.", view.currentSelection()?.text); assertTrue(turns.isEmpty())
        } finally { controller.pause().stop().destroy() }
    }
    @Test fun `zoomed PDF drags pan instead of switching pages`() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val view = image(controller.get()); val turns = mutableListOf<Int>(); view.onPageTurn = { turns += it }
            repeat(2) { val down = SystemClock.uptimeMillis(); send(view, MotionEvent.ACTION_DOWN, 200f, 300f, down); idle(30); send(view, MotionEvent.ACTION_UP, 200f, 300f, down); idle(60) }
            val matrix = FloatArray(9); view.imageMatrix.getValues(matrix); assertTrue(matrix[0] > 1f)
            swipe(view, 320f, 80f); assertTrue(turns.isEmpty())
        } finally { controller.pause().stop().destroy() }
    }
    @Test fun `PDF scroll rows leave navigation to parent and allow long press selection`() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val view = image(controller.get()).apply { zoomEnabled = false; navigationEnabled = false }
            val turns = mutableListOf<Int>(); view.onPageTurn = { turns += it }; swipe(view, 320f, 80f); tap(view, 370f, 300f); assertTrue(turns.isEmpty())
            val down = SystemClock.uptimeMillis(); send(view, MotionEvent.ACTION_DOWN, 55f, 128f, down); idle(650); assertEquals("Curiosity", view.currentSelection()?.text)
        } finally { controller.pause().stop().destroy() }
    }
    @Test fun `native text reader routes swipes and edge taps without stealing active selection`() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val view = ReaderWebView(controller.get())
            // Robolectric's WebView provider proxy does not implement setFrame; supply viewport geometry.
            ReflectionHelpers.setField(view, "mRight", 400); ReflectionHelpers.setField(view, "mBottom", 600)
            val swipes = mutableListOf<Int>(); val taps = mutableListOf<Float>(); view.onPageSwipe = { swipes += it }; view.onEdgeTap = { x, _ -> taps += x }
            swipe(view, 320f, 80f); swipe(view, 80f, 320f); assertEquals(listOf(1, -1), swipes)
            assertEquals(400, view.width)
            tap(view, 370f, 300f); assertEquals(.925f, taps.single(), .001f)
            view.selectionActive = true; swipe(view, 320f, 80f); tap(view, 30f, 300f); assertEquals(2, swipes.size); assertEquals(1, taps.size)
            view.selectionActive = false; view.pagingEnabled = false; swipe(view, 320f, 80f); tap(view, 30f, 300f); assertEquals(2, swipes.size); assertEquals(1, taps.size)
            view.destroy()
        } finally { controller.pause().stop().destroy() }
    }
    @Test fun `PDF scroll selection survives rebinding its visible row but clears on another page`() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val queued = mutableListOf<Runnable>()
        val executor = object : AbstractExecutorService() {
            override fun execute(command: Runnable) { queued += command }
            override fun shutdown() {}
            override fun shutdownNow() = queued
            override fun isShutdown() = false
            override fun isTerminated() = false
            override fun awaitTermination(timeout: Long, unit: TimeUnit) = false
        }
        try {
            val context = controller.get(); val parent = android.widget.ListView(context).apply { layout(0, 0, 400, 600) }
            val cleared = mutableListOf<Int>()
            val adapter = PdfPageAdapter(context, File(context.cacheDir, "not-loaded.pdf"), 2, PdfEngine(context), executor,
                zoomPage = {}, selectionChanged = { page, value, _ -> if (value == null) cleared += page })
            val row = adapter.getView(0, null, parent) as android.widget.FrameLayout
            val view = row.getChildAt(0) as ZoomImageView
            view.setImageBitmap(Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)); view.textPage = page(); view.showTextSelection(0, 9)
            assertEquals("Curiosity", view.currentSelection()?.text)
            assertSame(row, adapter.getView(0, row, parent)); assertEquals("Curiosity", view.currentSelection()?.text)
            assertEquals(1, queued.size); assertTrue(cleared.isEmpty())
            adapter.getView(1, row, parent); assertNull(view.currentSelection()); assertEquals(listOf(0), cleared)
            adapter.close()
        } finally { controller.pause().stop().destroy() }
    }
}

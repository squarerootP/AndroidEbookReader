package com.studyreader

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ActivityTest {
    private fun views(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()
    @Test fun `fresh install shows library and file import without storage permissions`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get(); val ui = views(activity.window.decorView)
            assertTrue(ui.filterIsInstance<TextView>().any { it.text.toString() == "Your library" })
            ui.filterIsInstance<Button>().first { it.text.toString() == "+ Import book" }.performClick()
            val picker = shadowOf(activity).nextStartedActivityForResult
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.intent.action)
            assertTrue(picker.intent.categories.contains(Intent.CATEGORY_OPENABLE))
            assertEquals(100, picker.requestCode)
        } finally { controller.pause().stop().destroy() }
    }
    @Test fun `sample book opens reader with preferences and page navigation`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            views(activity.window.decorView).filterIsInstance<Button>().first { it.text.toString() == "Read the sample guide" }.performClick()
            val ui = views(activity.window.decorView)
            assertTrue(ui.filterIsInstance<TextView>().any { it.text.toString() == "A guide to thoughtful reading" })
            assertTrue(ui.any { it.contentDescription?.toString() == "Reading appearance and mode" })
            assertTrue(ui.any { it.contentDescription?.toString() == "Next page" })
            val library = LibraryStore(activity.filesDir)
            assertEquals("pages", library.settings.mode)
            assertEquals("study-reader-sample-v1", library.books().single().id)
            @Suppress("DEPRECATION")
            activity.onBackPressed()
            assertTrue(views(activity.window.decorView).filterIsInstance<TextView>().any { it.text.toString() == "Your library" })
        } finally { controller.pause().stop().destroy() }
    }
}

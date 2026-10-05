package com.studyreader

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.Executors

/** Small native shell, inert local WebView for reflowable text, PdfRenderer for original pages. */
class MainActivity : Activity() {
    private lateinit var store: LibraryStore
    private lateinit var dictionary: Dictionary
    private lateinit var pdf: PdfEngine
    private lateinit var root: LinearLayout
    private lateinit var body: FrameLayout
    private var web: WebView? = null
    private var book: Book? = null
    private var documentSession = ""
    private var selection: JSONObject? = null
    private var selectionRow: LinearLayout? = null
    private var positionView: TextView? = null
    private var pageView: TextView? = null
    private var pdfImage: ZoomImageView? = null
    private var activePdfSelection: ZoomImageView? = null
    private var pdfZoomDialog: AlertDialog? = null
    private var pdfZoomImage: ZoomImageView? = null
    private var pdfZoomControls: LinearLayout? = null
    private var pdfZoomSection = 0
    private var bitmap: Bitmap? = null
    private var pdfList: ListView? = null
    private var pdfAdapter: PdfPageAdapter? = null
    private var webReady = false
    private var pendingLoad: JSONObject? = null
    private var pendingAnchor: String? = null
    private val worker = Executors.newSingleThreadExecutor()
    private val networkWorker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var saveTask: Runnable? = null
    private val paper = Color.rgb(247, 248, 244)
    private val ink = Color.rgb(37, 47, 40)
    private val green = Color.rgb(66, 103, 83)
    private val secondary = Color.rgb(105, 117, 107)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = LibraryStore(filesDir)
        dictionary = Dictionary(File(filesDir, "dictionary"), BundledDictionary(this)); pdf = PdfEngine(this)
        if (android.os.Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { if (book != null) showLibrary() else finish() }
        showLibrary()
        val restored = savedInstanceState?.getString("bookId")
        if (restored != null) store.books().find { it.id == restored }?.let { openBook(it) }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        book?.let { outState.putString("bookId", it.id) }; super.onSaveInstanceState(outState)
    }
    override fun onPause() { book?.let { store.save(it) }; super.onPause() }
    override fun onDestroy() {
        web?.removeJavascriptInterface("Native"); web?.destroy(); bitmap?.recycle(); pdfAdapter?.close()
        saveTask?.let { handler.removeCallbacks(it) }; worker.shutdownNow(); networkWorker.shutdownNow(); super.onDestroy()
    }
    @Deprecated("Uses platform back behavior for Android 8+")
    override fun onBackPressed() { if (book != null) showLibrary() else super.onBackPressed() }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun text(value: String, size: Float = 16f, color: Int = ink) = TextView(this).apply {
        this.text = value; textSize = size; setTextColor(color); setPadding(0, dp(4), 0, dp(4))
    }
    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 14f; setTextColor(green)
        minWidth = dp(48); minimumWidth = dp(48); minHeight = dp(48)
        backgroundTintList = android.content.res.ColorStateList.valueOf(Color.TRANSPARENT)
        setPadding(dp(10), 0, dp(10), 0); setOnClickListener { action() }
    }
    private fun round(fill: Int, radius: Int = 14) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(radius).toFloat() }
    private fun spacing(parent: LinearLayout, height: Int = 12) = parent.addView(View(this), LinearLayout.LayoutParams(1, dp(height)))
    private fun scroll(content: View) = ScrollView(this).apply { isFillViewport = true; addView(content) }
    private fun frame() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        @Suppress("DEPRECATION")
        window.statusBarColor = paper
        @Suppress("DEPRECATION")
        window.navigationBarColor = paper
        root = column().apply { setBackgroundColor(paper) }
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        setContentView(root); root.requestApplyInsets()
    }
    private fun disposeReader() {
        pdfZoomDialog?.dismiss()
        book?.let { store.save(it) }
        saveTask?.let { handler.removeCallbacks(it) }; saveTask = null
        book = null; documentSession = ""; pendingLoad = null; pendingAnchor = null; selection = null
        web?.removeJavascriptInterface("Native"); web?.destroy(); web = null; webReady = false
        pdfImage = null; activePdfSelection = null; bitmap?.recycle(); bitmap = null; selectionRow = null; positionView = null; pageView = null
        pdfAdapter?.close(); pdfAdapter = null; pdfList = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun showLibrary() {
        disposeReader(); frame()
        val content = column().apply { setPadding(dp(24), dp(18), dp(24), dp(24)) }
        content.addView(text("STUDY READER", 12f, green).apply { letterSpacing = .18f; typeface = Typeface.DEFAULT_BOLD })
        content.addView(text("Your library", 32f).apply { typeface = Typeface.create("serif", Typeface.NORMAL) })
        content.addView(text("A quiet place to read and learn.", 15f, secondary))
        val actions = row()
        actions.addView(button("+ Import book") { chooseFile() }, LinearLayout.LayoutParams(0, dp(52), 1f))
        actions.addView(button("Vocabulary") { showVocabulary() }, LinearLayout.LayoutParams(0, dp(52), 1f))
        content.addView(actions); spacing(content)
        val search = EditText(this).apply { hint = "Search your books"; setSingleLine(); textSize = 16f; setTextColor(ink) }
        content.addView(search)
        content.addView(text("EPUB · TXT · PDF · Markdown · DOCX", 12f, secondary)); spacing(content, 16)
        val list = column(); content.addView(list)
        val books = store.books()
        fun populate(query: String) {
            list.removeAllViews()
            val visible = books.filter { it.title.contains(query, true) || it.author.contains(query, true) }
            if (books.isEmpty()) {
                val empty = column().apply { background = round(Color.WHITE); setPadding(dp(20), dp(22), dp(20), dp(22)) }
                empty.addView(text("Make room for a good book.", 22f).apply { typeface = Typeface.create("serif", Typeface.NORMAL) })
                empty.addView(text("Import a file to get started. Reading and annotations work offline. Long-press a passage to highlight it or look up a word.", 16f, secondary))
                spacing(empty); empty.addView(button("Read the sample guide") { openSample() }); list.addView(empty)
            } else if (visible.isEmpty()) list.addView(text("No books match your search.", 16f, secondary))
            visible.forEach { b ->
                val card = row().apply { background = round(Color.WHITE); setPadding(dp(14), dp(16), dp(16), dp(16)) }
                val cover = text(b.title.take(1).uppercase() + "\n" + b.format.uppercase(), 18f, green).apply {
                    gravity = Gravity.CENTER; background = round(Color.rgb(232, 239, 229), 8); typeface = Typeface.create("serif", Typeface.NORMAL)
                    contentDescription = "${b.format.uppercase()} book"
                }
                card.addView(cover, LinearLayout.LayoutParams(dp(64), dp(90)))
                val info = column().apply { setPadding(dp(16), 0, 0, 0) }
                info.addView(text(b.title, 19f).apply { typeface = Typeface.create("serif", Typeface.NORMAL); maxLines = 2 })
                if (b.author.isNotBlank()) info.addView(text(b.author, 13f, secondary))
                info.addView(text(if (b.lastOpened == 0L) "Ready to read" else "${(b.progress * 100).toInt()}% read · ${b.sections[b.section.coerceIn(b.sections.indices)].title}", 12f, secondary))
                val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progress = (b.progress * 1000).toInt(); progressTintList = android.content.res.ColorStateList.valueOf(green) }
                info.addView(progress, LinearLayout.LayoutParams(-1, dp(4))); card.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                card.setOnClickListener { openBook(b) }
                card.setOnLongClickListener { removeBook(b); true }
                list.addView(card); spacing(list, 10)
            }
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { populate(s.toString()) }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        populate(""); root.addView(scroll(content), LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun chooseFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/epub+zip", "text/plain", "application/pdf", "text/markdown", "text/x-markdown", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/octet-stream"))
        }
        startActivityForResult(intent, 100)
    }
    @Deprecated("Uses a platform file picker without AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == 100) {
            val loading = AlertDialog.Builder(this).setTitle("Importing book").setMessage("Preparing your file for reading…").setCancelable(false).show()
            worker.execute {
                val result = runCatching { BookImporter(this, store).import(uri) }
                runOnUiThread { if (isDestroyed) return@runOnUiThread; loading.dismiss(); result.fold({ openBook(it) }, { error(it.message ?: "Import failed.") }) }
            }
        } else if (requestCode == 120) {
            worker.execute {
                val result = runCatching {
                    val snapshot = File(cacheDir, "pending-export.md").readBytes()
                    contentResolver.openOutputStream(uri, "wt")?.use { it.write(snapshot) } ?: error("Cannot write this file.")
                }
                runOnUiThread { result.fold({ toast("Export saved") }, { error(it.message ?: "Export failed.") }) }
            }
        }
    }
    private fun openSample() {
        val id = "study-reader-sample-v1"
        val dir = File(store.booksDir, id).apply { mkdirs() }
        if (!File(dir, "book.json").exists()) {
            val parsed = DocumentParser.plain(assets.open("sample.md").bufferedReader().use { it.readText() }, "A guide to thoughtful reading", true)
            File(dir, "section-0.html").writeText(parsed.sections.first().html)
            val sample = Book(id, parsed.title, "Study Reader", "md", listOf(Section(parsed.title, "section-0.html")))
            store.save(sample)
        }
        openBook(Book.from(JSONObject(File(dir, "book.json").readText())))
    }
    private fun removeBook(b: Book) {
        AlertDialog.Builder(this).setTitle("Remove “${b.title}”?")
            .setMessage("Removes this app’s copy and its bookmarks and highlights. Your original file stays in device storage.")
            .setNegativeButton("Cancel", null).setPositiveButton("Remove") { _, _ -> store.remove(b); showLibrary() }.show()
    }

    private fun openBook(b: Book) {
        disposeReader(); book = b; b.lastOpened = System.currentTimeMillis(); store.save(b); frame()
        val header = row().apply { setPadding(dp(4), dp(4), dp(4), 0) }
        header.addView(button("‹") { showLibrary() }.apply { contentDescription = "Back to library" }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(text(b.title, 17f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; typeface = Typeface.create("serif", Typeface.NORMAL) }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(button("Aa") { showSettings() }.apply { contentDescription = "Reading appearance and mode" }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(button("⋮") { showReaderMenu() }.apply { contentDescription = "Reader menu" }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(header)
        selectionRow = row().apply { visibility = View.GONE; background = round(Color.rgb(229, 238, 230), 0) }
        selectionRow!!.addView(button("Define") { defineSelected() }, LinearLayout.LayoutParams(0, dp(48), 1f))
        selectionRow!!.addView(button("Highlight") { addHighlight(false) }, LinearLayout.LayoutParams(0, dp(48), 1f))
        selectionRow!!.addView(button("Note") { addHighlight(true) }, LinearLayout.LayoutParams(0, dp(48), 1f))
        selectionRow!!.addView(button("×") { clearSelection() }.apply { contentDescription = "Clear selection" }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(selectionRow)
        body = FrameLayout(this); root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = row().apply { setPadding(dp(6), 0, dp(6), dp(4)) }
        footer.addView(button("‹") { step(-1) }.apply { contentDescription = "Previous page" }, LinearLayout.LayoutParams(dp(48), dp(52)))
        val status = column().apply { gravity = Gravity.CENTER }
        positionView = text("", 12f, secondary).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        pageView = text("", 11f, secondary).apply { gravity = Gravity.CENTER }
        status.addView(positionView); status.addView(pageView); status.setOnClickListener { showContents() }
        footer.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        footer.addView(button("+♧") { addBookmark() }.apply { text = "＋"; contentDescription = "Bookmark current location" }, LinearLayout.LayoutParams(dp(48), dp(52)))
        footer.addView(button("›") { step(1) }.apply { contentDescription = "Next page" }, LinearLayout.LayoutParams(dp(48), dp(52)))
        root.addView(footer)
        applyNativeSettings(); loadSection(b.section, b.offset)
    }
    private fun showReaderMenu() {
        val b = book ?: return
        val items = mutableListOf("Contents / go to section", "Bookmarks", "Highlights & notes", "Find in book", "Dictionary", "Vocabulary notebook", "Export annotations")
        if (b.format == "pdf") items += if (b.pdfText) "Show original PDF pages" else "Read PDF as selectable text"
        items += "About / licenses"
        AlertDialog.Builder(this).setTitle("Reading tools").setItems(items.toTypedArray()) { _, which ->
            if (items[which] == "About / licenses") { showNotices(); return@setItems }
            when (which) {
                0 -> showContents(); 1 -> showMarks("bookmark"); 2 -> showMarks("highlight")
                3 -> showSearch(); 4 -> dictionaryInput(); 5 -> showVocabulary(); 6 -> exportMarks()
                7 -> { b.pdfText = !b.pdfText; b.offset = 0; store.save(b); loadSection(b.section, 0) }
            }
        }.show()
    }

    private fun readerWeb(): WebView {
        web?.let { return it }
        val view = ReaderWebView(this).apply {
            pagingEnabled = store.settings.mode == "pages"
            documentSession = this@MainActivity.documentSession
            onPageSwipe = { if (parent != null) step(it) }
            onEdgeTap = { x, y -> if (parent != null) js("Reader.edgeTap($x,$y)") }
        }
        @Suppress("SetJavaScriptEnabled")
        view.settings.javaScriptEnabled = true
        view.settings.allowFileAccess = false; view.settings.allowContentAccess = false
        view.settings.blockNetworkLoads = true; view.settings.domStorageEnabled = false
        view.settings.setSupportZoom(false); view.settings.defaultTextEncodingName = "UTF-8"
        view.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        view.setBackgroundColor(Color.parseColor(store.settings.background))
        view.addJavascriptInterface(ReaderBridge(), "Native")
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest): WebResourceResponse {
                val uri = request.url
                if (uri.scheme != "https" || uri.host != "reader.local") return denied()
                return runCatching {
                    val path = uri.path.orEmpty()
                    when {
                        path in setOf("/index.html", "/reader.js", "/reader.css") -> {
                            val mime = if (path.endsWith(".html")) "text/html" else if (path.endsWith(".js")) "application/javascript" else "text/css"
                            WebResourceResponse(mime, "UTF-8", assets.open("reader$path"))
                        }
                        path.startsWith("/images/") -> {
                            val active = book ?: return denied()
                            val name = path.removePrefix("/images/")
                            if (!Regex("image-\\d+\\.(png|jpg|jpeg|gif|webp|svg)").matches(name)) return denied()
                            val file = File(store.dir(active), "images/$name")
                            val mime = when (file.extension) { "svg" -> "image/svg+xml"; "jpg", "jpeg" -> "image/jpeg"; else -> "image/${file.extension}" }
                            WebResourceResponse(mime, null, file.inputStream())
                        }
                        else -> denied()
                    }
                }.getOrElse { denied() }
            }
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest) = true
            override fun onPageFinished(view: WebView?, url: String?) {
                if (url == "https://reader.local/index.html" && view === web) { webReady = true; flushLoad() }
            }
        }
        web = view; view.loadUrl("https://reader.local/index.html"); return view
    }
    private fun denied() = WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    private fun js(code: String, result: ((String) -> Unit)? = null) { web?.evaluateJavascript(code) { value -> result?.invoke(value) } }
    private fun flushLoad() {
        if (!webReady) return
        pendingLoad?.let { data ->
            pendingLoad = null
            js("Reader.load($data)") {
                pendingAnchor?.let { id -> js("setTimeout(function(){Reader.anchor(${JSONObject.quote(id)})},80)"); pendingAnchor = null }
            }
        }
    }
    private fun loadSection(section: Int, offset: Int = 0) {
        val b = book ?: return
        if (section !in b.sections.indices) { toast(if (section < 0) "You’re at the beginning" else "You’ve reached the end"); return }
        pdfZoomDialog?.dismiss()
        selection = null; selectionRow?.visibility = View.GONE; pendingLoad = null
        b.section = section; b.offset = offset.coerceAtLeast(0)
        val session = "${b.id}:$section:${System.nanoTime()}"; documentSession = session
        (web as? ReaderWebView)?.apply { documentSession = session; selectionActive = false }
        activePdfSelection = null
        positionView?.text = b.sections[section].title; pageView?.text = "Preparing…"
        body.removeAllViews(); bitmap?.recycle(); bitmap = null; pdfImage = null
        pdfAdapter?.close(); pdfAdapter = null; pdfList = null
        val loading = ProgressBar(this); body.addView(loading, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))
        if (b.format == "pdf" && !b.pdfText) {
            if (store.settings.mode == "scroll") {
                body.removeAllViews()
                val list = ListView(this).apply { divider = null; isVerticalScrollBarEnabled = false; cacheColorHint = Color.TRANSPARENT }
                val adapter = PdfPageAdapter(this, File(store.dir(b), "original.pdf"), b.sections.size, pdf, worker,
                    zoomPage = { page -> zoomPdfPage(b, page) }, marksForPage = { sectionMarks(b, it, false) },
                    selectionChanged = { page, value, view -> if (documentSession == session) pdfSelection(page, value, view) },
                    annotationTapped = { id -> if (documentSession == session) store.marks.find { it.id == id && it.bookId == b.id }?.let { markDetails(it) } },
                    emptyText = { toast("This page has no selectable text, or text extraction is restricted. Scans need OCR.") })
                pdfList = list; pdfAdapter = adapter; list.adapter = adapter
                list.setOnScrollListener(object : AbsListView.OnScrollListener {
                    override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
                    override fun onScroll(view: AbsListView?, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) {
                        if (documentSession != session || visibleItemCount == 0) return
                        b.section = firstVisibleItem; b.offset = 0
                        val first = list.getChildAt(0); val fraction = if (first == null) 0.0 else (-first.top.toDouble() / first.height.coerceAtLeast(1)).coerceIn(0.0, 1.0)
                        b.progress = ((firstVisibleItem + fraction) / totalItemCount.coerceAtLeast(1)).coerceIn(0.0, 1.0)
                        positionView?.text = b.sections[firstVisibleItem].title
                        pageView?.text = "Original PDF · scrolling · ${firstVisibleItem + 1} / $totalItemCount"
                        saveTask?.let { handler.removeCallbacks(it) }; saveTask = Runnable { if (book === b) store.save(b) }.also { handler.postDelayed(it, 700) }
                    }
                })
                body.addView(list, FrameLayout.LayoutParams(-1, -1)); list.setSelection(section); return
            }
            worker.execute {
                val result = runCatching { pdf.render(File(store.dir(b), "original.pdf"), section, resources.displayMetrics.widthPixels * 2) }
                runOnUiThread {
                    if (isDestroyed || documentSession != session) { result.getOrNull()?.recycle(); return@runOnUiThread }
                    body.removeAllViews()
                    result.fold({ image ->
                        bitmap = image; pdfImage = ZoomImageView(this).apply { setImageBitmap(image); setBackgroundColor(Color.parseColor(store.settings.background)) }
                        configurePdfPage(pdfImage!!, b, section, session)
                        body.addView(pdfImage, FrameLayout.LayoutParams(-1, -1))
                        b.progress = if (b.sections.size <= 1) 0.0 else section.toDouble() / (b.sections.size - 1)
                        pageView?.text = "PDF ${section + 1} / ${b.sections.size} · loading text layer…"
                        val view = pdfImage!!
                        worker.execute {
                            val layer = runCatching { pdf.layout(File(store.dir(b), "original.pdf"), section) }
                            runOnUiThread {
                                if (isDestroyed || documentSession != session || pdfImage !== view) return@runOnUiThread
                                view.textPage = layer.getOrNull(); view.highlights = sectionMarks(b, section, false)
                                val target = store.marks.find { it.bookId == b.id && it.section == section && !it.pdfText && it.type == "highlight" && it.start == offset }
                                if (target != null) view.showTextSelection(target.start, target.end)
                                pageView?.text = "PDF ${section + 1} / ${b.sections.size} · " + if (view.textPage?.glyphs?.isNotEmpty() == true) "long-press text" else "no selectable text"
                            }
                        }
                        store.save(b)
                    }, { e -> showSectionError(e.message ?: "This PDF page cannot be displayed.") })
                }
            }
        } else {
            worker.execute {
                val result = runCatching {
                    val file = File(store.dir(b), b.sections[section].file)
                    if (b.format == "pdf") pdf.text(File(store.dir(b), "original.pdf"), section, file) else file.readText()
                }
                runOnUiThread {
                    if (isDestroyed || documentSession != session) return@runOnUiThread
                    body.removeAllViews()
                    result.fold({ html ->
                        if (b.format == "pdf" && DocumentParser.rawText(html).isBlank()) {
                            val empty = column().apply { setPadding(dp(24), dp(32), dp(24), dp(24)) }
                            empty.addView(text("This page is image-based", 22f))
                            empty.addView(text("There’s no selectable text on this page. Font and text color controls are available, but they cannot change the image. OCR can be added in a later version.", 16f, secondary))
                            empty.addView(button("Show original PDF") { b.pdfText = false; loadSection(b.section, 0) }); body.addView(empty)
                            pageView?.text = "Page ${section + 1} / ${b.sections.size}"; return@fold
                        }
                        val view = readerWeb(); (view.parent as? ViewGroup)?.removeView(view); body.addView(view, FrameLayout.LayoutParams(-1, -1))
                        pendingLoad = JSONObject().put("session", session).put("html", html).put("offset", offset)
                            .put("settings", store.settings.json()).put("marks", JSONArray(sectionMarks(b).map { it.json() }))
                        flushLoad()
                    }, { e -> showSectionError(e.message ?: "This section cannot be read.") })
                }
            }
        }
    }
    private fun showSectionError(message: String) {
        val box = column().apply { setPadding(dp(24), dp(28), dp(24), dp(24)) }
        box.addView(text(message, 16f)); box.addView(button("Retry") { book?.let { loadSection(it.section, it.offset) } })
        body.addView(box); pageView?.text = "Unable to load"
    }
    private fun sectionMarks(b: Book, page: Int = b.section, textView: Boolean = b.pdfText) = store.marks.filter { it.bookId == b.id && it.section == page && it.type == "highlight" && (b.format != "pdf" || it.pdfText == textView) }
    private fun refreshMarks() { book?.let { b ->
        if (b.format == "pdf" && !b.pdfText) { pdfImage?.highlights = sectionMarks(b); pdfAdapter?.refreshMarks(); pdfZoomImage?.highlights = sectionMarks(b, pdfZoomSection, false) }
        else js("Reader.refreshMarks(${JSONArray(sectionMarks(b).map { mark -> mark.json() })})")
    } }
    private fun configurePdfPage(view: ZoomImageView, b: Book, page: Int, session: String) {
        view.onPageTurn = { if (documentSession == session) step(it) }
        view.onSelection = { if (documentSession == session) pdfSelection(page, it, view) }
        view.onAnnotation = { id -> if (documentSession == session) store.marks.find { it.id == id && it.bookId == b.id }?.let { markDetails(it) } }
        view.onEmptyText = { toast("This page has no selectable text, or its text layer is still loading. Scans need OCR.") }
        view.highlights = sectionMarks(b, page, false)
    }
    private fun pdfSelection(page: Int, value: PdfSelection?, view: ZoomImageView, showMainToolbar: Boolean = true) {
        if (value == null) {
            if (activePdfSelection === view) { activePdfSelection = null; selection = null; selectionRow?.visibility = View.GONE }
        } else {
            if (activePdfSelection !== view) activePdfSelection?.clearTextSelection(false)
            activePdfSelection = view
            selection = JSONObject().put("session", documentSession).put("section", page).put("pdfText", false)
                .put("start", value.start).put("end", value.end).put("text", value.text).put("context", value.context)
            selectionRow?.visibility = if (showMainToolbar) View.VISIBLE else View.GONE
        }
    }
    private fun step(direction: Int) {
        val b = book ?: return
        pdfList?.let { list -> val target = b.section + direction; if (target in b.sections.indices) list.smoothScrollToPositionFromTop(target, 0) else toast(if (direction < 0) "You’re at the beginning" else "You’ve reached the end"); return }
        if (b.format == "pdf" && !b.pdfText || web == null || web?.parent == null) loadSection(b.section + direction, if (direction < 0) -1 else 0)
        else js("Reader.step($direction)")
    }

    private inner class ReaderBridge {
        @JavascriptInterface fun handlesTouchNavigation() = true
        @JavascriptInterface fun ready() {}
        @JavascriptInterface fun location(json: String) {
            runOnUiThread {
                val b = book ?: return@runOnUiThread
                val o = runCatching { JSONObject(json) }.getOrNull() ?: return@runOnUiThread
                if (o.optString("session") != documentSession) return@runOnUiThread
                b.offset = o.optInt("offset").coerceAtLeast(0)
                b.progress = ((b.section + o.optDouble("progress", 0.0)) / b.sections.size).coerceIn(0.0, 1.0)
                pageView?.text = if (store.settings.mode == "pages") "Page ${o.optInt("page")} / ${o.optInt("pages")} · ${(b.progress * 100).toInt()}% of book" else "Scrolling · ${(b.progress * 100).toInt()}% of book"
                saveTask?.let { handler.removeCallbacks(it) }
                saveTask = Runnable { if (book === b) store.save(b) }.also { handler.postDelayed(it, 700) }
            }
        }
        @JavascriptInterface fun selected(json: String) {
            runOnUiThread {
                if (json.isEmpty()) { if (book?.format == "pdf" && book?.pdfText == false) return@runOnUiThread; selection = null; (web as? ReaderWebView)?.selectionActive = false; selectionRow?.visibility = View.GONE; return@runOnUiThread }
                val o = runCatching { JSONObject(json) }.getOrNull() ?: return@runOnUiThread
                if (o.optString("session") != documentSession) return@runOnUiThread
                selection = o; (web as? ReaderWebView)?.selectionActive = true; selectionRow?.visibility = View.VISIBLE
            }
        }
        @JavascriptInterface fun boundary(session: String, direction: Int) { runOnUiThread { if (session == documentSession && direction in setOf(-1, 1)) book?.let { loadSection(it.section + direction, if (direction < 0) -1 else 0) } } }
        @JavascriptInterface fun annotation(session: String, id: String) { runOnUiThread { if (session == documentSession) store.marks.find { it.id == id && it.bookId == book?.id }?.let { markDetails(it) } } }
        @JavascriptInterface fun link(session: String, url: String) { runOnUiThread {
            if (session != documentSession) return@runOnUiThread
            val uri = Uri.parse(url); val target = uri.pathSegments.lastOrNull()?.toIntOrNull() ?: return@runOnUiThread
            if (target !in (book?.sections?.indices ?: return@runOnUiThread)) return@runOnUiThread
            pendingAnchor = uri.fragment; loadSection(target, 0)
        } }
    }

    private fun clearSelection() {
        selection = null; selectionRow?.visibility = View.GONE; activePdfSelection?.clearTextSelection(false); activePdfSelection = null
        pdfZoomControls?.visibility = View.GONE; pdfZoomImage?.clearTextSelection(false)
        pdfImage?.clearTextSelection(false); pdfAdapter?.clearSelection(); (web as? ReaderWebView)?.selectionActive = false
        if (book?.format != "pdf" || book?.pdfText == true) js("Reader.clearSelection()")
    }
    private fun defineSelected() {
        val s = selection ?: return
        showDefinition(s.optString("text"), s.optString("context"), book?.title.orEmpty())
    }
    private fun addBookmark() {
        val b = book ?: return
        fun save(offset: Int, label: String) {
            if (store.marks(b, "bookmark").any { it.section == b.section && it.start == offset && it.pdfText == b.pdfText }) { toast("This location is already bookmarked"); return }
            store.marks += Mark(bookId = b.id, type = "bookmark", section = b.section, start = offset, end = offset, quote = label.ifBlank { b.sections[b.section].title }, pdfText = b.pdfText)
            store.saveMarks(); toast("Bookmark saved")
        }
        if (b.format == "pdf" && !b.pdfText || web?.parent == null) save(0, b.sections[b.section].title)
        else js("JSON.stringify(Reader.location())") { value ->
            val data = parseJsString(value) ?: return@js
            val o = JSONObject(data); if (o.optString("session") == documentSession) save(o.optInt("offset"), o.optString("label"))
        }
    }
    private fun addHighlight(withNote: Boolean) {
        val b = book ?: return; val s = selection ?: return
        val start = s.optInt("start"); val end = s.optInt("end")
        val page = s.optInt("section", b.section); val textView = s.optBoolean("pdfText", b.pdfText)
        if (end <= start || s.optString("text").isBlank()) return
        if (sectionMarks(b, page, textView).any { start < it.end && end > it.start }) { toast("This passage overlaps an existing highlight. Tap it to edit its note."); return }
        val mark = Mark(bookId = b.id, type = "highlight", section = page, start = start, end = end, quote = s.optString("text"), pdfText = textView)
        fun save() { store.marks += mark; store.saveMarks(); clearSelection(); refreshMarks(); toast("Highlight saved") }
        if (withNote) noteInput("Add a note", "") { note -> mark.note = note; save() } else save()
    }
    private fun showContents() {
        val b = book ?: return
        AlertDialog.Builder(this).setTitle(if (b.format == "pdf") "Go to page" else "Contents")
            .setSingleChoiceItems(b.sections.mapIndexed { i, s -> "${i + 1}. ${s.title}" }.toTypedArray(), b.section) { d, which -> d.dismiss(); loadSection(which, 0) }
            .setNegativeButton("Close", null).show()
    }
    private fun showMarks(type: String) {
        val b = book ?: return; val marks = store.marks(b, type)
        if (marks.isEmpty()) { AlertDialog.Builder(this).setTitle(if (type == "bookmark") "Bookmarks" else "Highlights & notes").setMessage(if (type == "bookmark") "Tap the ＋ button while reading to bookmark a location." else "Long-press a passage, then choose Highlight or Note.").setPositiveButton("Got it", null).show(); return }
        val dialog = AlertDialog.Builder(this).setTitle(if (type == "bookmark") "Bookmarks · ${marks.size}" else "Highlights & notes · ${marks.size}")
            .setItems(marks.map { "${b.sections[it.section].title}\n${it.quote.take(100)}" + if (it.note.isBlank()) "" else "\nNote: ${it.note.take(80)}" }.toTypedArray()) { _, which -> markDetails(marks[which]) }
            .setNegativeButton("Close", null).create()
        dialog.show()
    }
    private fun goTo(mark: Mark) {
        val b = book ?: return
        if (mark.bookId != b.id) return
        if (b.format == "pdf") b.pdfText = mark.pdfText
        loadSection(mark.section, mark.start)
    }
    private fun markDetails(mark: Mark) {
        val b = book ?: return; val all = store.marks(b, mark.type); val idx = all.indexOfFirst { it.id == mark.id }
        val container = column().apply { setPadding(dp(20), dp(8), dp(20), dp(8)) }
        container.addView(text(b.sections[mark.section].title, 12f, secondary))
        container.addView(text(mark.quote, 17f).apply { setTextIsSelectable(true) })
        if (mark.note.isNotBlank()) container.addView(text("Note: ${mark.note}", 15f, secondary))
        val nav = row()
        lateinit var dialog: AlertDialog
        nav.addView(button("‹ Previous") { if (idx > 0) { dialog.dismiss(); markDetails(all[idx - 1]) } }.apply { isEnabled = idx > 0 }, LinearLayout.LayoutParams(0, dp(48), 1f))
        nav.addView(button("Next ›") { if (idx < all.lastIndex) { dialog.dismiss(); markDetails(all[idx + 1]) } }.apply { isEnabled = idx < all.lastIndex }, LinearLayout.LayoutParams(0, dp(48), 1f))
        container.addView(nav)
        container.addView(button("Edit note") { dialog.dismiss(); noteInput("Edit note", mark.note) { mark.note = it; store.saveMarks(); markDetails(mark) } })
        container.addView(button("Delete ${mark.type}") {
            AlertDialog.Builder(this).setTitle("Delete this ${mark.type}?").setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ -> store.marks.removeAll { it.id == mark.id }; store.saveMarks(); dialog.dismiss(); refreshMarks() }.show()
        })
        dialog = AlertDialog.Builder(this).setTitle("${if (mark.type == "bookmark") "Bookmark" else "Highlight"} ${idx + 1} of ${all.size}")
            .setView(scroll(container)).setPositiveButton("Go to passage") { _, _ -> goTo(mark) }.setNegativeButton("Close", null).create()
        dialog.show()
    }
    private fun noteInput(title: String, initial: String, save: (String) -> Unit) {
        val input = EditText(this).apply { setText(initial); hint = "Your thought, question, or explanation"; minLines = 3; maxLines = 8; gravity = Gravity.TOP; setPadding(dp(20), dp(12), dp(20), dp(12)) }
        AlertDialog.Builder(this).setTitle(title).setView(input).setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ -> save(input.text.toString().trim()) }.show()
    }

    private fun showSettings() {
        val s = store.settings; val content = column().apply { setPadding(dp(20), dp(8), dp(20), dp(8)) }
        content.addView(text("Reading mode", 13f, secondary))
        val modes = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val pages = RadioButton(this).apply { text = "Page by page"; id = View.generateViewId() }
        val scrolling = RadioButton(this).apply { text = "Vertical scroll"; id = View.generateViewId() }
        modes.addView(pages); modes.addView(scrolling); modes.check(if (s.mode == "pages") pages.id else scrolling.id)
        modes.setOnCheckedChangeListener { _, id -> s.mode = if (id == pages.id) "pages" else "scroll"; settingsChanged() }; content.addView(modes)
        content.addView(text("Font", 13f, secondary))
        val fonts = Spinner(this); fonts.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf("Serif", "Sans serif", "Monospace"))
        val keys = listOf("serif", "sans", "mono"); fonts.setSelection(keys.indexOf(s.font).coerceAtLeast(0))
        fonts.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { if (s.font != keys[position]) { s.font = keys[position]; settingsChanged() } }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        content.addView(fonts)
        fun slider(label: String, min: Int, max: Int, initial: Int, update: (Int) -> Unit) {
            val value = text("$label · $initial", 13f, secondary); content.addView(value)
            val bar = SeekBar(this).apply { this.max = max - min; progress = initial - min }
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { if (fromUser) { value.text = "$label · ${progress + min}"; update(progress + min); settingsChanged() } }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            }); content.addView(bar)
        }
        slider("Text size", 12, 40, s.size) { s.size = it }
        slider("Line spacing (%)", 120, 220, (s.lineHeight * 100).toInt()) { s.lineHeight = it / 100.0 }
        slider("Margins", 12, 56, s.margin) { s.margin = it }
        content.addView(text("Page theme", 13f, secondary))
        val themes = row()
        listOf(Triple("Paper", "#f7f5ef", "#282c27"), Triple("White", "#ffffff", "#202620"), Triple("Sepia", "#eee0c5", "#433629"), Triple("Night", "#19201d", "#dce3dc")).forEach { (label, bg, fg) ->
            themes.addView(button(label) { s.background = bg; s.foreground = fg; settingsChanged() }, LinearLayout.LayoutParams(0, dp(48), 1f))
        }; content.addView(themes)
        content.addView(button("Custom background / text colors") { colorInput() })
        val awake = CheckBox(this).apply { text = "Keep screen awake while reading"; isChecked = s.keepAwake; setOnCheckedChangeListener { _, checked -> s.keepAwake = checked; settingsChanged() } }
        content.addView(awake)
        content.addView(text("Image-only content keeps its original font and colors. PDF text controls work in selectable text view.", 12f, secondary))
        AlertDialog.Builder(this).setTitle("Reading preferences").setView(scroll(content)).setPositiveButton("Done", null).show()
    }
    private fun colorInput() {
        val box = column().apply { setPadding(dp(20), dp(8), dp(20), dp(8)) }
        box.addView(text("Background color (#RRGGBB)", 13f, secondary))
        val bg = EditText(this).apply { setText(store.settings.background); setSingleLine() }; box.addView(bg)
        box.addView(text("Text color (#RRGGBB)", 13f, secondary))
        val fg = EditText(this).apply { setText(store.settings.foreground); setSingleLine() }; box.addView(fg)
        val dialog = AlertDialog.Builder(this).setTitle("Custom colors").setView(box).setNegativeButton("Cancel", null).setPositiveButton("Apply", null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val b = bg.text.toString().trim(); val f = fg.text.toString().trim()
            if (!Regex("#[0-9a-fA-F]{6}").matches(b) || !Regex("#[0-9a-fA-F]{6}").matches(f)) { bg.error = "Use six hex digits, e.g. #F7F5EF"; fg.error = "Use six hex digits, e.g. #282C27"; return@setOnClickListener }
            store.settings.background = b; store.settings.foreground = f; settingsChanged(); dialog.dismiss()
        } }; dialog.show()
    }
    private fun settingsChanged() {
        store.saveSettings(); applyNativeSettings()
        (web as? ReaderWebView)?.pagingEnabled = store.settings.mode == "pages"
        val b = book
        if (b?.format == "pdf" && !b.pdfText && (store.settings.mode == "scroll") != (pdfList != null)) loadSection(b.section, 0)
        else js("Reader.settings(${store.settings.json()})")
    }
    private fun zoomPdfPage(b: Book, page: Int) {
        clearSelection()
        val session = documentSession
        val loading = AlertDialog.Builder(this).setTitle("Page ${page + 1}").setMessage("Preparing page…").setNegativeButton("Cancel", null).show()
        worker.execute {
            val result = runCatching {
                val source = File(store.dir(b), "original.pdf")
                pdf.render(source, page, resources.displayMetrics.widthPixels * 2) to runCatching { pdf.layout(source, page) }.getOrNull()
            }
            runOnUiThread {
                if (isDestroyed || !loading.isShowing || documentSession != session) { result.getOrNull()?.first?.recycle(); loading.dismiss(); return@runOnUiThread }
                loading.dismiss()
                result.fold({ (image, layer) ->
                    val view = ZoomImageView(this).apply { setImageBitmap(image); textPage = layer; navigationEnabled = false }
                    configurePdfPage(view, b, page, session)
                    val box = column(); val controls = row().apply { visibility = View.GONE }
                    controls.addView(button("Define") { defineSelected() }, LinearLayout.LayoutParams(0, dp(48), 1f))
                    controls.addView(button("Highlight") { addHighlight(false) }, LinearLayout.LayoutParams(0, dp(48), 1f))
                    controls.addView(button("Note") { addHighlight(true) }, LinearLayout.LayoutParams(0, dp(48), 1f))
                    controls.addView(button("×") { clearSelection() }.apply { contentDescription = "Clear selection" }, LinearLayout.LayoutParams(dp(48), dp(48)))
                    box.addView(controls); box.addView(view, LinearLayout.LayoutParams(-1, dp(400)))
                    view.onSelection = { value -> if (documentSession == session) { pdfSelection(page, value, view, false); controls.visibility = if (value == null) View.GONE else View.VISIBLE } }
                    val dialog = AlertDialog.Builder(this).setTitle("Page ${page + 1} · pinch to zoom").setView(box).setPositiveButton("Close", null).create()
                    pdfZoomImage = view; pdfZoomControls = controls; pdfZoomSection = page; pdfZoomDialog = dialog
                    dialog.setOnDismissListener {
                        if (activePdfSelection === view) clearSelection()
                        if (pdfZoomDialog === dialog) { pdfZoomDialog = null; pdfZoomImage = null; pdfZoomControls = null }
                        view.setImageDrawable(null); image.recycle()
                    }; dialog.show()
                }, { error(it.message ?: "Unable to render page.") })
            }
        }
    }
    private fun applyNativeSettings() {
        if (store.settings.keepAwake && book != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (::body.isInitialized) body.setBackgroundColor(Color.parseColor(store.settings.background))
        pdfImage?.setBackgroundColor(Color.parseColor(store.settings.background)); web?.setBackgroundColor(Color.parseColor(store.settings.background))
        if (book != null) {
            val bg = Color.parseColor(store.settings.background)
            val fg = Color.parseColor(store.settings.foreground)
            val dark = Color.luminance(bg) < .4f
            root.setBackgroundColor(bg)
            fun tint(view: View) {
                if (view is TextView) view.setTextColor(if (view is Button) if (dark) Color.rgb(193, 219, 202) else green else fg)
                if (view is ViewGroup && view !is WebView) for (i in 0 until view.childCount) tint(view.getChildAt(i))
            }
            tint(root)
            selectionRow?.background = round(if (dark) Color.rgb(46, 63, 51) else Color.rgb(229, 238, 230), 0)
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            @Suppress("DEPRECATION")
            window.statusBarColor = bg
            @Suppress("DEPRECATION")
            window.navigationBarColor = bg
        }
    }

    private fun showSearch() {
        val b = book ?: return
        val input = EditText(this).apply { hint = "Word or phrase"; setSingleLine(); setPadding(dp(20), dp(8), dp(20), dp(8)) }
        val dialog = AlertDialog.Builder(this).setTitle("Find in book").setView(input).setNegativeButton("Cancel", null).setPositiveButton("Search", null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val query = input.text.toString().trim(); if (query.isBlank()) { input.error = "Enter a word or phrase"; return@setOnClickListener }
            dialog.dismiss(); searchBook(b, query)
        } }; dialog.show()
    }
    private data class SearchHit(val section: Int, val offset: Int, val excerpt: String)
    private fun searchBook(b: Book, query: String) {
        val pdfReflow = b.pdfText
        val loading = AlertDialog.Builder(this).setTitle("Searching").setMessage(if (b.format == "pdf") "Checking PDF text page by page…" else "Finding matching passages…").setNegativeButton("Cancel", null).create()
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false); loading.setOnDismissListener { cancelled.set(true) }; loading.show()
        worker.execute {
            val result = runCatching {
                val hits = mutableListOf<SearchHit>()
                for ((index, section) in b.sections.withIndex()) {
                    if (cancelled.get() || hits.size >= 100) break
                    val file = File(store.dir(b), section.file)
                    val text = if (b.format == "pdf" && !pdfReflow) pdf.layout(File(store.dir(b), "original.pdf"), index).text
                        else DocumentParser.rawText(if (b.format == "pdf") pdf.text(File(store.dir(b), "original.pdf"), index, file) else file.readText())
                    var start = 0
                    while (start < text.length && hits.size < 100) {
                        val found = text.indexOf(query, start, ignoreCase = true); if (found < 0) break
                        hits += SearchHit(index, found, text.substring((found - 45).coerceAtLeast(0), (found + query.length + 80).coerceAtMost(text.length)).replace('\n', ' '))
                        start = found + query.length
                    }
                }; hits
            }
            runOnUiThread {
                if (isDestroyed || cancelled.get() || book?.id != b.id) { loading.dismiss(); return@runOnUiThread }
                loading.dismiss()
                result.fold({ hits ->
                    if (hits.isEmpty()) { toast("No matching text found. Scanned PDF pages need OCR."); return@fold }
                    AlertDialog.Builder(this).setTitle("${hits.size}${if (hits.size == 100) "+" else ""} matches for “$query”")
                        .setItems(hits.map { "${b.sections[it.section].title}\n${it.excerpt}" }.toTypedArray()) { _, which -> val hit = hits[which]; if (b.format == "pdf") b.pdfText = pdfReflow; loadSection(hit.section, hit.offset) }
                        .setNegativeButton("Close", null).show()
                }, { error(it.message ?: "Search failed.") })
            }
        }
    }

    private fun dictionaryInput() {
        val input = EditText(this).apply { hint = "English word"; setSingleLine(); setPadding(dp(20), dp(8), dp(20), dp(8)) }
        AlertDialog.Builder(this).setTitle("English dictionary").setView(input).setNegativeButton("Cancel", null).setPositiveButton("Define") { _, _ -> showDefinition(input.text.toString()) }.show()
    }
    private fun showDefinition(word: String, context: String = "", source: String = "") {
        val normalized = runCatching { dictionary.normalize(word) }.getOrElse { error(it.message ?: "Select one word."); return }
        val loading = AlertDialog.Builder(this).setTitle(normalized).setMessage("Checking the offline dictionary…").setNegativeButton("Cancel", null).create()
        var cancelled = false; loading.setOnDismissListener { cancelled = true }; loading.show()
        networkWorker.execute {
            val result = runCatching { dictionary.lookup(normalized) {
                runOnUiThread { if (!isDestroyed && !cancelled && loading.isShowing) loading.setMessage("Not found offline. Checking the online dictionary…") }
            } }
            runOnUiThread {
                if (isDestroyed || cancelled) { loading.dismiss(); return@runOnUiThread }
                loading.dismiss()
                result.fold({ entry ->
                    val content = column().apply { setPadding(dp(20), dp(6), dp(20), dp(12)) }
                    if (context.isNotBlank()) content.addView(text("YOUR PASSAGE\n$context", 14f, secondary))
                    content.addView(text(dictionary.display(entry), 16f).apply { setTextIsSelectable(true) })
                    AlertDialog.Builder(this).setTitle(entry.word).setView(scroll(content)).setPositiveButton("Close", null)
                        .setNeutralButton("Save word") { _, _ -> saveVocabulary(VocabularyWord(entry.word, context, source)) }
                        .setNegativeButton("Copy") { _, _ -> (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(entry.word, dictionary.display(entry))); toast("Definition copied") }.show()
                }, { error(it.message ?: "Dictionary lookup failed.") })
            }
        }
    }
    private fun vocabulary(): MutableList<VocabularyWord> = File(filesDir, "vocabulary.json").let { file ->
        if (file.exists()) JSONArray(file.readText()).objects().map { VocabularyWord.from(it) }.toMutableList() else mutableListOf()
    }
    private fun saveVocabulary(word: VocabularyWord) {
        val words = vocabulary(); if (words.any { it.word == word.word }) { toast("Word is already in your notebook"); return }
        words.add(0, word); LibraryStore.atomic(File(filesDir, "vocabulary.json"), JSONArray(words.map { it.json() }).toString()); toast("Word saved to vocabulary")
    }
    private fun showVocabulary() {
        val words = vocabulary()
        if (words.isEmpty()) { AlertDialog.Builder(this).setTitle("Vocabulary notebook").setMessage("Look up a word while reading and tap Save word to collect it with its original passage.").setPositiveButton("Got it", null).setNeutralButton("Dictionary") { _, _ -> dictionaryInput() }.show(); return }
        val container = column().apply { setPadding(dp(20), dp(6), dp(20), dp(12)) }
        words.forEach { word ->
            val card = column().apply { setPadding(0, dp(8), 0, dp(8)) }
            card.addView(text(word.word, 20f).apply { typeface = Typeface.create("serif", Typeface.NORMAL) })
            if (word.context.isNotBlank()) card.addView(text(word.context, 13f, secondary))
            if (word.book.isNotBlank()) card.addView(text(word.book, 11f, secondary))
            card.setOnClickListener { showDefinition(word.word, word.context, word.book) }
            card.setOnLongClickListener {
                AlertDialog.Builder(this).setTitle("Remove “${word.word}” from vocabulary?").setNegativeButton("Cancel", null).setPositiveButton("Remove") { _, _ ->
                    val remaining = vocabulary().filter { it.word != word.word }; LibraryStore.atomic(File(filesDir, "vocabulary.json"), JSONArray(remaining.map { it.json() }).toString()); container.removeView(card)
                }.show(); true
            }
            container.addView(card)
        }
        AlertDialog.Builder(this).setTitle("Vocabulary · ${words.size}").setView(scroll(container)).setPositiveButton("Close", null)
            .setNeutralButton("Export") { _, _ ->
                val markdown = buildString { appendLine("# Vocabulary notebook\n"); words.forEach { appendLine("## ${it.word}\n\n${it.context}\n\nSource book: ${it.book}\n") } }
                export(markdown, "vocabulary.md")
            }.show()
    }
    private fun exportMarks() {
        val b = book ?: return
        val marks = store.marks.filter { it.bookId == b.id }.sortedWith(compareBy<Mark> { it.section }.thenBy { it.start })
        if (marks.isEmpty()) { toast("Add bookmarks or highlights before exporting"); return }
        val markdown = buildString {
            appendLine("# ${b.title}\n\nAnnotations from Study Reader\n")
            marks.forEach { m ->
                appendLine("## ${b.sections[m.section].title} — ${m.type}\n")
                appendLine(m.quote.lines().joinToString("\n") { "> $it" }); appendLine()
                if (m.note.isNotBlank()) appendLine("Note: ${m.note}\n")
                appendLine("Location: section ${m.section + 1}, text offset ${m.start}" + if (b.format == "pdf") ", ${if (m.pdfText) "text view" else "original page"}" else "")
                appendLine()
            }
        }
        export(markdown, b.title.replace(Regex("[^A-Za-z0-9 _-]"), "").take(60).ifBlank { "book" } + "-annotations.md")
    }
    private fun export(content: String, filename: String) {
        File(cacheDir, "pending-export.md").writeText(content)
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "text/markdown"; putExtra(Intent.EXTRA_TITLE, filename) }, 120)
    }
    private fun parseJsString(value: String): String? = runCatching { JSONArray("[$value]").getString(0) }.getOrNull()
    private fun showNotices() {
        val notices = assets.open("THIRD_PARTY_LICENSES.txt").bufferedReader().use { it.readText() }
        val content = text("Study Reader 0.3.0\n\n$notices", 13f).apply { setPadding(dp(20), dp(8), dp(20), dp(16)); setTextIsSelectable(true) }
        AlertDialog.Builder(this).setTitle("About / licenses").setView(scroll(content)).setPositiveButton("Close", null).show()
    }
    private fun error(message: String) { if (!isDestroyed) AlertDialog.Builder(this).setTitle("Study Reader").setMessage(message).setPositiveButton("OK", null).show() }
    private fun toast(message: String) { if (!isDestroyed) Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
}

# Study Reader

A minimal Android ebook reader for study and learning. Written in Kotlin, with native Android controls, a local WebView for reflowable text, and Android's PdfRenderer for original PDF pages.

## Version 0.2.0

This update adds selectable embedded text over original PDF pages, PDF highlights without reflowing the document, native touch paging, and left/right edge taps. The original PDF file and its layout are preserved.

- **Page-by-page reading is the default.** Arrow buttons, horizontal swipes, and left/right edge taps turn pages. Vertical scrolling by touch is available in **Aa → Reading mode**.
- Import DRM-free **EPUB, TXT, PDF, Markdown (.md/.markdown), and DOCX** through Android's file picker. Imported books are copied to private app storage and deduplicated by file content.
- Choose serif, sans serif, or monospace; adjust size, margins, line spacing, background color, and text color. Paper, white, sepia, and night presets plus custom hex colors are included.
- Save bookmarks; highlight selected passages; attach and edit notes. Collections are sorted by reading location and have Previous/Next and Go to passage controls.
- Long-press a word and choose **Define**. English-to-English results include every returned sense, part of speech, phonetic spelling, examples, synonyms, antonyms, and source/license details when supplied by the provider.
- Cache dictionary results for offline use. Save vocabulary with its source book and surrounding passage.
- Search the whole book, open the contents, resume reading, keep the screen awake, and export annotations or vocabulary as Markdown.
- Includes a sample reading guide so you can try the reader immediately.

## Install

The delivered `StudyReader-0.2.0-debug.apk` is a signed development build for **Android 8.0 / API 26 or later**. Transfer it to your Android device and open it to install. Android may ask you to allow installation from the app used to open the APK. It uses the same application ID and signing certificate as the delivered 0.1.0 build, so install it over that version to retain your library and annotations.

This is a first version for evaluation. It has not been published to Google Play. A production release needs a privately managed release signing key, device testing, and the appropriate current Play target API policy.

## Read a book

1. Tap **Import book** and choose a supported file, or open the sample guide.
2. Use the arrows, swipe horizontally, or tap the left/right quarter of the page to turn pages. Tap the chapter label below the page for contents. In vertical mode, swipe up/down to scroll.
3. Tap **Aa** for fonts, colors, layout, and reading mode.
4. Long-press text. Use **Define**, **Highlight**, or **Note** in the selection toolbar. On original PDFs, drag the blue handles to extend a selection; selection also works while zoomed.
5. Tap **＋** below the page to bookmark the current position.
6. Open **⋮** for bookmarks, highlights, search, dictionary, vocabulary, and export.

Long-press a book in the library to remove the app's imported copy and annotations. The original file remains untouched. Long-press a saved vocabulary item to remove it.

## Format behavior and current limits

| Format | Reading behavior |
| --- | --- |
| EPUB | Uses spine reading order and metadata. Keeps headings, paragraphs, basic emphasis, tables, supported illustrations, and internal chapter links. Publisher CSS and embedded fonts are intentionally replaced by reader preferences. |
| TXT | Reflows paragraphs. UTF-8 and BOM-marked UTF-16 are supported. Large text is divided into manageable sections. |
| Markdown | CommonMark plus tables; preserves headings, lists, code, and basic inline formatting. Remote images and links are not fetched. |
| DOCX | Converts headings, paragraphs, bold/italic, basic tables, and embedded raster images. It is a reading conversion, not a Word layout engine. Headers, footnotes, tracked changes, advanced numbering, charts, and equations are not fully reproduced. |
| PDF | Starts with original pages. Embedded text can be selected, defined, searched, and highlighted directly over the page while preserving layout. Pinch/double-tap zoom and pan are available. In vertical mode pages load lazily with a bounded cache; tap a page for a zoom view with the same selection tools. **⋮ → Read PDF as selectable text** remains available for font changes and reflow. Text order depends on the PDF; columns and unusual encodings may extract imperfectly. |

Scanned PDFs and image-only EPUB pages keep their original pixels. Appearance controls remain available but cannot change lettering or colors inside an image. Scans without embedded text cannot be selected until OCR is added. PDFs that restrict text extraction also cannot provide a selectable layer. Selection geometry depends on the PDF's embedded fonts and text data; unusual layouts should be checked on a device.

Page-edge taps apply in page mode. Links and existing highlights retain their own tap actions. Long-presses and selection-handle drags do not turn pages. A zoomed PDF drag pans the image; zoom back out before swiping or tapping an edge to change pages.

DRM-encrypted EPUB and password-protected PDFs are not supported. Font-obfuscated EPUB resources are accepted because imported fonts are not used. CBZ/comic archives, MOBI/AZW, RTF, and legacy `.doc` are not included.

Import limits: 128 MB source file, 96 MB expanded archive, 16 MB per archive entry, 10,000 archive entries. Search returns up to 100 matches. Very large or complex books need further memory/performance profiling on physical devices.

## Dictionary and privacy

The first version uses the [Free Dictionary API](https://dictionaryapi.dev/). It requires an internet connection for a word's first lookup; previously fetched definitions are retained locally. No API key is required. Entry coverage varies: some senses have no examples, usage notes, or synonyms. The app shows available source content and does not invent missing examples. A richer learner dictionary or an offline licensed dictionary can replace this provider later.

Books, preferences, reading positions, notes, bookmarks, highlights, and vocabulary stay on the device. The dictionary service receives only the selected word; the source document and surrounding passage are not uploaded. There is no account, advertising, analytics, or cloud synchronization. Android cloud backup is disabled. Uninstalling the app removes its private library; export your annotations first.

The reader's WebView blocks network access and general file/content access. Imported markup is sanitized. Only bundled reader code can execute, and image requests are restricted to private imported image assets.

## Build and checks

Open this directory in Android Studio, or use JDK 17 and Android SDK 35:

```powershell
./gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

The wrapper pins Gradle 8.11.1 and verifies its distribution checksum. Android Gradle Plugin is pinned to 8.9.2, Kotlin to 2.1.20. Compile and target SDK are 35; min SDK is 26.

For a project-local toolchain on Windows, `tools/bootstrap.py` downloads JDK 17, Gradle, and Android command-line tools. It installs SDK/build-tools 35 and asks the SDK manager to accept its licenses. Then:

```powershell
./tools/build.ps1 -Check
```

The local toolchain and caches live under `.tools/` and are excluded from the source package. `local.properties` is machine-specific; use your own SDK path when opening the project elsewhere.

`tools/reader-test.cjs` exercises the actual bundled reading engine in Chromium. Install Playwright for your own environment, or set `PLAYWRIGHT_MODULE` to its existing module path. Set `CHROMIUM_EXECUTABLE` if your browser is not at the default Brave Windows path:

```powershell
node tools/reader-test.cjs
```

JVM tests cover document conversion, archive/path validation, persistent bookmarks/highlights/settings, dictionary cache behavior, native activity flows, PDF selection geometry, and native touch navigation with Robolectric. Browser checks use real touch input to verify paging, edge taps, vertical scrolling, selection protection, links/highlights, and Android gesture ownership, alongside text anchors and phone/tablet layouts. See the delivered `VALIDATION.md` for results from this build.

## Code layout

- `MainActivity.kt`: native library, reader controls, settings, annotations, dictionary/vocabulary UI, import/export, and lifecycle.
- `DocumentParser.kt`: bounded archive reading, EPUB/DOCX conversion, Markdown parsing, inert HTML, and exact DOM text offsets.
- `BookImporter.kt`: file-picker import, file copy, content hash, and atomic publication of completed imports.
- `Models.kt` / `LibraryStore.kt`: local data and atomic JSON persistence.
- `Dictionary.kt`: source lookup, on-device cache, definition presentation, and vocabulary model.
- `PdfEngine.kt` / `PdfTextPage.kt` / `ZoomImageView.kt`: original-page rendering, cached text geometry, selection handles/highlights, and native zoom/pan.
- `ReaderWebView.kt` / `PdfPageAdapter.kt`: native touch paging and lazy vertical PDF scrolling.
- `assets/reader/`: shared page/scroll layout, text selection, highlights, navigation, and anchor restoration.

Text locations use section indices plus UTF-16 offsets in sanitized DOM text. They remain stable across fonts, color changes, and page/scroll layouts. PDF annotations remember whether they belong to original-page view or extracted-text view. Overlapping highlights are rejected with an option to edit the existing annotation.

## Suggested next improvements

1. **OCR for scanned pages**: make image-only educational material selectable and searchable.
2. **Vocabulary review**: flashcards, spaced repetition, and an Anki-friendly export.
3. **A complete offline learner dictionary**: richer usage notes, collocations, audio, and reliable offline coverage.
4. **Read aloud** using Android text-to-speech and installed voices.
5. **Library backup/import** for books and stable annotation anchors across devices.
6. **CBZ support** for illustrated textbooks. HTML/RTF are additional practical formats; proprietary Kindle formats require separate compatibility work and cannot bypass DRM.

## References

- [Android build tool compatibility](https://developer.android.com/build/releases/agp-8-9-0-release-notes)
- [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android)
- [CommonMark Java](https://github.com/commonmark/commonmark-java)
- [jsoup](https://jsoup.org/)
- [Free Dictionary API](https://dictionaryapi.dev/)
- [Robolectric](https://github.com/robolectric/robolectric)

See `THIRD_PARTY_NOTICES.md` for dependency licenses.

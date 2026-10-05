# Validation — Study Reader 0.3.0

Validated on 5 October 2026. This is a signed debug build for evaluation on Android 8.0 and later.

## Automated results

- Android build: **passed** (`assembleDebug`).
- JVM / Robolectric tests: **36 passed, 0 failures**.
- Bundled reader-engine browser checks: **62 passed** at 390 × 680 and 768 × 920 viewports, including touch input dispatched through Chromium.
- Android lint: **0 errors, 33 warnings**.
- APK signature: **verified**, APK Signature Scheme v2, one signer.
- Package metadata: `com.studyreader`, version 0.3.0 (version code 3), minimum SDK 26, target SDK 35. The only manifest permission is `INTERNET`.
- Update compatibility: the APK's signing certificate matches the delivered 0.1.0 APK. Installing this update retains app data.
- Bundled dictionary: **verified** from the actual Android asset using SQLite under Robolectric. WordNet 3.0 includes 82,710 single-word headwords, 147,306 total indexed terms, 117,659 shared senses, and 48,235 example sentences. Every term-to-sense link resolves and every sense has a nonempty definition. The original archive and installed database are checked against SHA-256 hashes; the compressed asset is 8,101,082 bytes and the installed database is 25,141,248 bytes.
- Live online fallback connectivity: **unverified**; provider availability remains external. Deterministic tests verify it is called only after local misses, successful results are cached, invalid responses are rejected, and offline/cache hits never invoke it. The app shows a connectivity message if a missing word's fallback fails.

The JVM tests cover UTF text decoding, inert HTML, Markdown structure, EPUB reading order/metadata/images/internal links, font-obfuscated vs encrypted EPUB handling, archive traversal rejection, DOCX conversion, persistent settings/positions/annotations, dictionary cache and word validation, native library/file-picker/sample startup, and PDF text extraction/cache/blank-page detection. New checks verify original PDF word/phrase selection geometry, crop boxes and all four right-angle rotations, unchanged source bytes, separate original/reflowed annotation anchors, native PDF swipes/edge taps, long-press word selection and passage handle dragging, zoomed panning, scroll-row selection surviving a layout change, and native WebView gesture routing.

Dictionary checks install the real asset on first use, retrieve educational terms with all available senses/examples/synonyms, resolve regular and irregular inflections (including noun/verb ambiguity), reuse the database after restart, and recover a damaged installed copy from the APK. Additional tests prove bundled results take precedence over old online cache, cached fallback results work after restart without network, corrupt cache does not break lookup, malformed online responses are not persisted, and local storage failures do not masquerade as missing words and trigger the API.

Browser checks cover default pagination, next/previous boundaries, page count after font/margin changes, restoring a text anchor, switching reading modes, word selection, highlights spanning inline elements, removing highlights without changing text, night colors, entering the final page, and retaining original image pixels/dimensions when font/text-color controls change. Touch checks verify both swipe directions, both page edges, center taps, selection protection, vertical scrolling, chapter transitions at the bottom, edge links/highlights, and avoiding duplicate paging when Android owns the gesture. The tests wait for the reader's layout report before evaluating initial pagination.

The lint warnings are English UI text awaiting localization, an Android 13 back-navigation attribute ignored on older devices, and trust-manager classes inside PDFBox's Bouncy Castle dependency. The application dictionary connection uses Android's default HTTPS certificate validation and does not instantiate those dependency trust managers.

## Remaining device validation

No physical Android device or emulator was connected. Native PdfRenderer output, touch-selection behavior in Android System WebView, PDF list scrolling/zoom on hardware, and file-picker differences across vendors still need a hands-on acceptance run. Robolectric and desktop Chromium checks do not replace these checks.

1. Install the APK over 0.1.0 or 0.2.0 on a phone; confirm existing books/annotations remain. Open the sample guide. Turn pages with arrows, horizontal swipes, and taps in the left/right quarter of the page. Verify center taps, chapter links, and existing highlights do not turn pages.
2. Switch to vertical scrolling and back. Change font size, spacing, margins, and all themes, including custom colors. Rotate the phone and verify that the passage remains close to the saved position.
3. Add a bookmark. Highlight an inline word and a passage crossing paragraph/emphasis boundaries. Attach a note, navigate Previous/Next, go to the passage, and edit/delete annotations.
4. Force-close/reopen the app. Verify library, preferences, reading position, highlights, bookmarks, and notes.
5. Import representative DRM-free EPUB, UTF-8/UTF-16 TXT, Markdown, DOCX, a selectable PDF, and a scanned PDF. Repeat an import to verify deduplication.
6. For original PDF pages, test paging, edge taps, vertical touch scrolling, pinch zoom, panning, and double-tap reset. Long-press embedded text without switching views; drag both blue handles, define a word, save a highlight/note, and traverse it after restarting. Repeat while zoomed and in the vertical mode's zoom dialog. Test rotated/cropped PDFs. Switch to reflowed text and confirm original/reflowed highlights remain separate. Check a blank or scanned page's fallback.
7. Enable airplane mode before the first Define lookup. Check “learn”, “curiosity”, “photosynthesis”, “studied”, and “children”; definitions should be labeled built-in offline dictionary. Save a word and reopen it from vocabulary after restarting. Reconnect and find a real term missing from WordNet; a successful API fallback should be available offline afterward. A missing uncached word should show an explanatory connectivity message in airplane mode.
8. Search a long book. Export notes and vocabulary through the file picker; check the saved Markdown. Remove a book and verify that its original file remains present.

Current limitations, format conversion details, and suggested next improvements are documented in `README.md`.

# Third-party components

The source project uses these libraries; their licenses apply to their respective code.

| Component | Version | License | Source |
| --- | --- | --- | --- |
| Kotlin standard library | 2.1.20 | Apache 2.0 | https://github.com/JetBrains/kotlin |
| jsoup | 1.19.1 | MIT | https://github.com/jhy/jsoup |
| CommonMark Java and tables extension | 0.24.0 | BSD 2-Clause | https://github.com/commonmark/commonmark-java |
| PdfBox-Android | 2.0.27.0 | Apache 2.0 | https://github.com/TomRoush/PdfBox-Android |
| Apache PDFBox / FontBox code within the Android port | 2.0.27 | Apache 2.0 | https://pdfbox.apache.org/ |
| Bouncy Castle dependencies used by PDFBox | resolved by Gradle | MIT-style Bouncy Castle license | https://www.bouncycastle.org/about/license/ |
| JUnit (tests only) | 4.13.2 | Eclipse Public License 1.0 | https://github.com/junit-team/junit4 |
| Robolectric (tests only) | 4.14.1 | MIT | https://github.com/robolectric/robolectric |

The app bundles WordNet 3.0 dictionary data, copyright 2006 Princeton University, under the [WordNet license](https://wordnet.princeton.edu/license-and-commercial-use). The data is converted into a compressed, indexed SQLite database. The full license appears inside that database, in `app/src/main/assets/dictionary/WORDNET_LICENSE.txt`, and in the in-app license notices. Citation: Christiane Fellbaum (1998, ed.). *WordNet: An Electronic Lexical Database*. MIT Press. The source archive, its checksum, and generation instructions are recorded by `tools/build_dictionary.py` and the bundled `metadata.json`.

Free Dictionary API content is retrieved only when no local dictionary entry or saved online result is available. Source and license metadata are shown with each entry when present. See https://dictionaryapi.dev/ and each returned source for attribution and content licensing.

Android SDK, Gradle, OpenJDK, and test-browser downloads are development tools and are excluded from the source delivery. Their respective upstream licenses remain applicable.

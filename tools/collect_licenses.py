"""Collect versioned upstream license text for the source package and in-app notices."""
from pathlib import Path
import urllib.request, zipfile, subprocess

ROOT = Path(__file__).resolve().parents[1]
sources = [('Kotlin 2.1.20 / PdfBox-Android 2.0.27.0 — Apache 2.0', 'https://www.apache.org/licenses/LICENSE-2.0.txt')]
parts = ['Study Reader — third-party license notices\n\nThese notices apply to their respective bundled libraries.']
cache = ROOT / '.tools/gradle-home/caches/modules-2/files-2.1'
for title, name, entry in [('jsoup 1.19.1 — MIT', 'jsoup-1.19.1.jar', 'META-INF/jsoup/LICENSE'), ('CommonMark Java 0.24.0 — BSD 2-Clause', 'commonmark-0.24.0.jar', 'META-INF/LICENSE.txt')]:
    jar = next(cache.rglob(name))
    with zipfile.ZipFile(jar) as z: content = z.read(entry).decode('utf-8')
    parts.append(title + '\n\n' + content.strip())
java = next((ROOT / '.tools/jdk').glob('*/bin/java.exe'))
bc = next(cache.rglob('bcprov-jdk15to18-1.72.jar'))
license = subprocess.check_output([str(java), '-cp', str(bc), 'org.bouncycastle.LICENSE'], text=True, encoding='utf-8')
parts.append('Bouncy Castle 1.72\n\n' + license.strip())
for title, url in sources:
    print('Retrieving ' + title, flush=True)
    request = urllib.request.Request(url, headers={'User-Agent':'StudyReader-build/1.0'})
    with urllib.request.urlopen(request, timeout=60) as response:
        content = response.read().decode('utf-8')
    if url.endswith('.html'):
        from html.parser import HTMLParser
        from html import unescape
        class Text(HTMLParser):
            def __init__(self): super().__init__(); self.text=[]
            def handle_data(self,data): self.text.append(data)
        parser=Text(); parser.feed(content); content=unescape(''.join(parser.text))
    parts.append(title + '\n' + url + '\n\n' + content.strip())
wordnet_license = ROOT / 'app/src/main/assets/dictionary/WORDNET_LICENSE.txt'
if wordnet_license.exists():
    parts.append('WordNet 3.0 — dictionary data\nhttps://wordnet.princeton.edu/\n\n' + wordnet_license.read_text(encoding='utf-8').strip()
                 + '\n\nCitation: Christiane Fellbaum (1998, ed.). WordNet: An Electronic Lexical Database. MIT Press.')
text = '\n\n' + ('\n\n' + '='*72 + '\n\n').join(parts) + '\n'
(ROOT/'THIRD_PARTY_LICENSES.txt').write_text(text, encoding='utf-8')
(ROOT/'app/src/main/assets/THIRD_PARTY_LICENSES.txt').write_text(text, encoding='utf-8')
print('Collected license texts from the distributed JARs and Apache license source')

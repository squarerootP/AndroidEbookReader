"""Package source and the verified debug APK, without toolchains or build caches."""
from pathlib import Path
import hashlib, re, shutil, zipfile
ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT.parent / 'deliverables'
OUT.mkdir(exist_ok=True)
apk = ROOT / 'app/build/outputs/apk/debug/app-debug.apk'
assert apk.exists(), 'Build the APK first'
version = re.search(r'versionName\s*=\s*"([^"]+)"', (ROOT / 'app/build.gradle.kts').read_text()).group(1)
destination = OUT / f'StudyReader-{version}-debug.apk'
shutil.copy2(apk, destination)
excluded = {'.git', '.tools', '.gradle', '.kotlin', 'build', '.idea', '.test-output', '__pycache__'}
source = OUT / f'StudyReader-{version}-source.zip'
with zipfile.ZipFile(source, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    for file in sorted(ROOT.rglob('*')):
        relative = file.relative_to(ROOT)
        if not file.is_file() or any(p in excluded for p in relative.parts): continue
        if file.name == 'local.properties' or file.suffix == '.log': continue
        z.write(file, 'study-reader/' + relative.as_posix())
for name in ['README.md', 'VALIDATION.md', 'THIRD_PARTY_NOTICES.md', 'THIRD_PARTY_LICENSES.txt']:
    shutil.copy2(ROOT / name, OUT / name)
for width in [390, 768]:
    picture = ROOT / f'.test-output/reader-{width}.png'
    if picture.exists(): shutil.copy2(picture, OUT / picture.name)
lines = []
for file in [destination, source]:
    lines.append(hashlib.sha256(file.read_bytes()).hexdigest() + '  ' + file.name)
(OUT / 'SHA256SUMS.txt').write_text('\n'.join(lines) + '\n')
for file in [destination, source]: print(file.name + ': ' + str(file.stat().st_size) + ' bytes')

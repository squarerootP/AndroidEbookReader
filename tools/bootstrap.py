"""Download a project-local Android build toolchain; never changes system settings."""
from pathlib import Path
import hashlib, json, os, urllib.request, zipfile

ROOT = Path(__file__).resolve().parents[1]
DEST = ROOT / '.tools'
DEST.mkdir(exist_ok=True)

def download(url, name, digest=None):
    target = DEST / name
    if not target.exists():
        print('Downloading ' + name, flush=True)
        request = urllib.request.Request(url, headers={'User-Agent': 'StudyReader-build/1.0'})
        with urllib.request.urlopen(request, timeout=120) as response, target.open('wb') as out:
            while data := response.read(1024 * 1024):
                out.write(data)
    if digest and hashlib.sha256(target.read_bytes()).hexdigest() != digest:
        raise RuntimeError('Checksum mismatch: ' + name)
    return target

def unzip(archive, folder):
    marker = folder / '.extraction-complete'
    if not marker.exists():
        print('Extracting ' + archive.name, flush=True)
        folder.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(archive) as z:
            for item in z.infolist():
                path = (folder / item.filename).resolve()
                if not path.is_relative_to(folder.resolve()):
                    raise RuntimeError('Unsafe ZIP path')
            z.extractall('\\\\?\\' + str(folder.resolve()) if os.name == 'nt' else folder)
        marker.write_text('complete')

if not (DEST / 'jdk').exists():
    request = urllib.request.Request('https://api.github.com/repos/adoptium/temurin17-binaries/releases/latest', headers={'User-Agent': 'StudyReader-build/1.0'})
    with urllib.request.urlopen(request, timeout=60) as r:
        release = json.load(r)
    asset = next(a for a in release['assets'] if a['name'].startswith('OpenJDK17U-jdk_x64_windows_hotspot_') and a['name'].endswith('.zip'))
    checksum_asset = next(a for a in release['assets'] if a['name'] == asset['name'] + '.sha256.txt')
    checksum = download(checksum_asset['browser_download_url'], 'jdk.sha256').read_text().split()[0]
    unzip(download(asset['browser_download_url'], 'jdk.zip', checksum), DEST / 'jdk')
gradle_sha = download('https://services.gradle.org/distributions/gradle-8.11.1-bin.zip.sha256', 'gradle.sha256').read_text().strip()
unzip(download('https://services.gradle.org/distributions/gradle-8.11.1-bin.zip', 'gradle.zip', gradle_sha), DEST / 'gradle')
sdk = DEST / 'android-sdk'
unzip(download('https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip', 'android-tools.zip'), sdk)
jdk = next((DEST / 'jdk').glob('*/bin/java.exe')).parent.parent
env = dict(os.environ, JAVA_HOME=str(jdk), ANDROID_HOME=str(sdk))
env['PATH'] = str(jdk / 'bin') + os.pathsep + env['PATH']
import subprocess
manager = sdk / 'cmdline-tools/bin/sdkmanager.bat'
# SDK tools prompt for Google's SDK license before installation.
subprocess.run([str(manager), '--sdk_root=' + str(sdk), '--licenses'], input='y\n' * 100, text=True, env=env, check=True)
subprocess.run([str(manager), '--sdk_root=' + str(sdk), 'platforms;android-35', 'build-tools;35.0.0', 'platform-tools'], env=env, check=True)
(ROOT / 'local.properties').write_text('sdk.dir=' + str(sdk).replace('\\', '/') + '\n')
print('Toolchain ready: ' + str(jdk), flush=True)

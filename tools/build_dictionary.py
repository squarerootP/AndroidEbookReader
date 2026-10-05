"""Build the bundled, indexed WordNet 3.0 dictionary from a checksum-pinned archive.

Python standard library only. Original source/license: https://wordnet.princeton.edu/
The asset is committed, so normal Android builds do not download dictionary data.
"""
from pathlib import Path
import gzip
import hashlib
import json
import re
import sqlite3
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[1]
ARCHIVE_URL = 'https://raw.githubusercontent.com/nltk/nltk_data/gh-pages/packages/corpora/wordnet.zip'
ARCHIVE_SHA256 = 'cbda5ea6eef7f36a97a43d4a75f85e07fccbb4f23657d27b4ccbc93e2646ab59'
CACHE = ROOT / '.tools/dictionary'
OUT = ROOT / 'app/src/main/assets/dictionary'
PARTS = {'noun': 'n', 'verb': 'v', 'adj': 'a', 'adv': 'r'}


def compact(value):
    return json.dumps(value, ensure_ascii=False, separators=(',', ':'))


def build():
    CACHE.mkdir(parents=True, exist_ok=True)
    OUT.mkdir(parents=True, exist_ok=True)
    archive = CACHE / 'wordnet-3.0.zip'
    if not archive.exists():
        with urllib.request.urlopen(ARCHIVE_URL, timeout=45) as response, archive.open('wb') as target:
            import shutil
            shutil.copyfileobj(response, target)
    assert hashlib.sha256(archive.read_bytes()).hexdigest() == ARCHIVE_SHA256, 'Dictionary archive checksum mismatch'
    database = CACHE / 'wordnet-3.0-v1.db'
    if database.exists():
        database.unlink()
    synsets = {}
    links = []
    exceptions = []
    with zipfile.ZipFile(archive) as source:
        for part, pos in PARTS.items():
            for line in source.read('wordnet/data.' + part).decode('utf-8').splitlines():
                if not line or line.startswith(' '):
                    continue
                header, gloss = line.split('|', 1)
                fields = header.split()
                count = int(fields[3], 16)
                words = [re.sub(r'\((?:a|p|ip)\)$', '', fields[4 + i * 2]) for i in range(count)]
                pointer_start = 5 + count * 2
                pointers = [fields[pointer_start + i * 4:pointer_start + i * 4 + 4] for i in range(int(fields[4 + count * 2]))]
                definition = re.split(r';\s*"', gloss.strip(), maxsplit=1)[0].strip(' ;')
                examples = re.findall(r'(?:^|;\s*)"([^"]*)"', gloss.strip())
                synsets[(pos, int(fields[0]))] = {'words': words, 'definition': definition, 'examples': examples, 'pointers': pointers}
            for line in source.read('wordnet/index.' + part).decode('utf-8').splitlines():
                if not line or line.startswith(' '):
                    continue
                fields = line.split()
                count = int(fields[2])
                offsets = fields[6 + int(fields[3]):]
                assert len(offsets) == count
                links.extend((fields[0], pos, i, int(offset)) for i, offset in enumerate(offsets, 1))
            for line in source.read('wordnet/' + part + '.exc').decode('utf-8').splitlines():
                fields = line.split()
                if fields:
                    exceptions.append((fields[0], pos, compact(fields[1:])))
        license_text = source.read('wordnet/LICENSE')
        (OUT / 'WORDNET_LICENSE.txt').write_bytes(license_text)
        (OUT / 'citation.bib').write_bytes(source.read('wordnet/citation.bib'))
    with sqlite3.connect(database) as db:
        db.executescript('''
            PRAGMA page_size=4096;
            PRAGMA user_version=1;
            CREATE TABLE synsets(pos TEXT NOT NULL, id INTEGER NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(pos,id)) WITHOUT ROWID;
            CREATE TABLE lexemes(lemma TEXT NOT NULL, pos TEXT NOT NULL, sense INTEGER NOT NULL, synset INTEGER NOT NULL, PRIMARY KEY(lemma,pos,sense)) WITHOUT ROWID;
            CREATE TABLE exceptions(form TEXT NOT NULL, pos TEXT NOT NULL, bases TEXT NOT NULL, PRIMARY KEY(form,pos)) WITHOUT ROWID;
            CREATE TABLE metadata(key TEXT PRIMARY KEY, value TEXT NOT NULL) WITHOUT ROWID;
        ''')
        for (pos, offset), item in sorted(synsets.items()):
            antonyms = {}
            for symbol, target_id, target_pos, pair in item.pop('pointers'):
                if symbol != '!':
                    continue
                target = synsets.get(('a' if target_pos == 's' else target_pos, int(target_id)))
                a, b = int(pair[:2], 16), int(pair[2:], 16)
                if target and a and b:
                    antonyms.setdefault(item['words'][a - 1].lower(), []).append(target['words'][b - 1].replace('_', ' '))
            item['antonyms'] = antonyms
            db.execute('INSERT INTO synsets VALUES (?,?,?)', (pos, offset, compact(item)))
        db.executemany('INSERT INTO lexemes VALUES (?,?,?,?)', sorted(links))
        # A few exception forms occur more than once upstream; merge all base forms.
        merged = {}
        for word, pos, bases in exceptions:
            merged.setdefault((word, pos), set()).update(json.loads(bases))
        db.executemany('INSERT INTO exceptions VALUES (?,?,?)', [(word, pos, compact(sorted(bases))) for (word, pos), bases in sorted(merged.items())])
        db.executemany('INSERT INTO metadata VALUES (?,?)', [('source', 'WordNet 3.0'), ('license', license_text.decode()), ('citation', 'Christiane Fellbaum (1998, ed.). WordNet: An Electronic Lexical Database. MIT Press.')])
        db.commit()
        db.execute('VACUUM')
        assert db.execute('PRAGMA integrity_check').fetchone()[0] == 'ok'
        assert db.execute('SELECT COUNT(*) FROM lexemes l LEFT JOIN synsets s ON s.id=l.synset AND s.pos=l.pos WHERE s.id IS NULL').fetchone()[0] == 0
        assert db.execute("SELECT COUNT(*) FROM synsets WHERE json_extract(payload,'$.definition')='' ").fetchone()[0] == 0
        terms = db.execute('SELECT COUNT(DISTINCT lemma) FROM lexemes').fetchone()[0]
        single_words = len({word for word, _, _, _ in links if re.fullmatch(r"[a-z]+(?:['-][a-z]+)*", word)})
        senses = db.execute('SELECT COUNT(*) FROM synsets').fetchone()[0]
    # AGP expands assets named *.gz and removes that suffix; use .bin to preserve our compressed format.
    with database.open('rb') as source, (OUT / 'wordnet-3.0-v1.bin').open('wb') as target:
        with gzip.GzipFile(filename='', fileobj=target, mode='wb', mtime=0, compresslevel=9) as compressed:
            import shutil
            shutil.copyfileobj(source, compressed)
    metadata = {'source': 'WordNet 3.0', 'schema': 1, 'asset': 'wordnet-3.0-v1.bin', 'compression': 'gzip', 'terms': terms, 'singleWords': single_words, 'senses': senses,
                'bytes': database.stat().st_size, 'sha256': hashlib.sha256(database.read_bytes()).hexdigest(),
                'archiveUrl': ARCHIVE_URL, 'archiveSha256': ARCHIVE_SHA256}
    (OUT / 'metadata.json').write_text(json.dumps(metadata, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(metadata, indent=2))
    print('Compressed dictionary:', (OUT / 'wordnet-3.0-v1.bin').stat().st_size, 'bytes')


if __name__ == '__main__':
    build()

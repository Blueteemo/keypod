#!/usr/bin/env python3
"""Host checks; no Android SDK or network needed. Run from the repository root."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET
from collections import Counter

root = Path("app/src/main")
rows = [line.split("\t", 1) for line in (root / "assets/i18n/zh-CN.tsv").read_text().splitlines() if line and not line.startswith("#")]
assert all(len(row) == 2 and row[0] and row[1] for row in rows)
catalog = dict(rows)
assert len(catalog) == len(rows), "duplicate sources"
for src, translated in rows:
    assert sorted(re.findall(r"\{\d+\}", src)) == sorted(re.findall(r"\{\d+\}", translated)), src
    assert sorted(re.findall(r"\{[A-Z_]+\}", src)) == sorted(re.findall(r"\{[A-Z_]+\}", translated)), src

used = []
for path in (root / "java/com/keypod").glob("*.kt"):
    assert not re.search(r"\bui(?:Text|Format)[A-Za-z0-9_]+", path.read_text()), path.name
    for match in re.finditer(r'\bui(?:Text|Format)\("((?:\\.|[^"\\\n])*)"', path.read_text()):
        key = re.sub(r"\\u([0-9A-Fa-f]{4})", lambda m: chr(int(m[1], 16)), match[1])
        assert key in catalog, (path.name, key)
        used.append(key)
for path in (root / "res").rglob("*.xml"):
    ET.parse(path)
manifest = ET.parse(root / "AndroidManifest.xml").getroot().find("application")
assert manifest.attrib["{http://schemas.android.com/apk/res/android}icon"] == "@mipmap/ic_launcher"
assert manifest.attrib["{http://schemas.android.com/apk/res/android}roundIcon"] == "@mipmap/ic_launcher"
for name in ("mipmap-mdpi", "mipmap-hdpi", "mipmap-xhdpi", "mipmap-xxhdpi", "mipmap-xxxhdpi"):
    assert (root / "res" / name / "ic_launcher.png").is_file()

# Local song/artist/album and playlist metadata are not sent through the catalog.
menus = (root / "java/com/keypod/Menus.kt").read_text()
assert "Item(t.title" in menus and "sub = t.artist" in menus
assert "Item(p.name" in menus and 'internal const val OTG = "On-The-Go"' in menus
assert "uiText(t.title)" not in menus and "uiText(p.name)" not in menus
settings = (root / "java/com/keypod/MenusSettings.kt").read_text()
assert "UiLocale.set(a, language)" in settings and "pod.origin = null" in settings
assert re.search(r"pod\.home\(\)\s*pod\.push\(settings\(\)\)\s*pod\.push\(languageMenu\(\)\)", settings)
print(f"PASS: {len(catalog)} catalog entries; {len(used)} explicit calls ({len(set(used))} source strings); placeholders, XML, entrypoint, metadata and navigation checks")

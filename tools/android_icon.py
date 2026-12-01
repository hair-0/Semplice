"""Regenerate the adaptive launcher foreground and UI mark from the approved Aria SVG."""
import sys
from pathlib import Path
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
default = root / "Semplice-Aria-Five-Line-Complete-Icon-Pack/Semplice-Aria-Five-Line/masters/semplice-aria-symbol-black.svg"
svg = ET.parse(Path(sys.argv[1]) if len(sys.argv) > 1 else default).getroot()
paths = svg.findall(".//{http://www.w3.org/2000/svg}path")
size = 1254
out = root / "app/src/main/res/drawable"
out.mkdir(parents=True, exist_ok=True)
for name, dp, scale, ink in (
    ("aria_foreground", 108, 0.57, "#131416"),
    ("aria_foreground_dark", 108, 0.57, "#FAF6EC"),
    ("aria_mark", 108, 1, "#131416"),
):
    vector = ET.Element("vector", {
        "xmlns:android": "http://schemas.android.com/apk/res/android",
        "android:width": f"{dp}dp", "android:height": f"{dp}dp",
        "android:viewportWidth": str(size), "android:viewportHeight": str(size),
    })
    group = ET.SubElement(vector, "group", {
        "android:pivotX": str(size / 2), "android:pivotY": str(size / 2),
        "android:scaleX": str(scale), "android:scaleY": str(scale),
    })
    for p in paths:
        ET.SubElement(group, "path", {
            "android:fillColor": ink,
            "android:pathData": p.attrib["d"],
        })
    ET.indent(vector, space="    ")
    (out / f"{name}.xml").write_bytes(ET.tostring(vector, encoding="utf-8", xml_declaration=True) + b"\n")

"""Regenerate the in-app Aria mark from the 1254-unit path-only master SVG."""
from argparse import ArgumentParser
from pathlib import Path
import xml.etree.ElementTree as ET


def generate(master: Path, output: Path) -> None:
    svg = ET.parse(master).getroot()
    paths = svg.findall(".//{http://www.w3.org/2000/svg}path")
    if not paths or any(not path.get("d") for path in paths):
        raise ValueError("Expected an SVG with non-empty paths")
    vector = ET.Element("vector", {
        "xmlns:android": "http://schemas.android.com/apk/res/android",
        "android:width": "108dp", "android:height": "108dp",
        "android:viewportWidth": "1254", "android:viewportHeight": "1254",
    })
    group = ET.SubElement(vector, "group", {
        "android:pivotX": "627.0", "android:pivotY": "627.0",
        "android:scaleX": "1", "android:scaleY": "1",
    })
    for path in paths:
        ET.SubElement(group, "path", {
            "android:fillColor": "#131416",
            "android:pathData": path.attrib["d"],
        })
    ET.indent(vector, space="    ")
    output.write_bytes(ET.tostring(vector, encoding="utf-8", xml_declaration=True) + b"\n")


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("master", type=Path, help="Location of the original Aria mark SVG")
    generate(parser.parse_args().master, Path(__file__).resolve().parents[1] / "app/src/main/res/drawable/aria_mark.xml")

"""Check the compiled resource table, including optimized release filenames."""
import argparse
from pathlib import Path
import re
import subprocess
from zipfile import ZipFile


def check_launcher(table, files):
    # A resource ID may exist even when every variant needs Android 13.
    # Look up the ID by name and follow its actual path after AAPT2 optimization.
    icon = "mipmap/gram_light"
    layers = ("drawable/gram_light_foreground", "drawable/gram_light_background",
              "drawable/gram_light_monochrome")
    configs = {name: set() for name in (icon, *layers)}
    current = None
    for line in table.splitlines():
        if line.lstrip().startswith("resource "):
            fields = line.split()
            current = fields[2] if len(fields) >= 3 else None
        elif current in configs:
            match = re.match(r"\s*\(([^)]*)\) \(file\) (\S+)", line)
            if match:
                if match[2] not in files:
                    raise ValueError(f"Missing launcher asset {match[2]}")
                configs[current].add(match[1])
    if not configs[icon].intersection({"anydpi", "anydpi-v26", "anydpi-v29"}):
        raise ValueError("Missing Android 10 launcher icon. Clean the app build and rebuild the APK.")
    if "anydpi-v33" not in configs[icon]:
        raise ValueError("Missing Android 13 themed launcher icon")
    for layer in layers:
        if not any(re.fullmatch(r"(?:(?:[lmh]|x{1,3}h|any|no)dpi)?", c) for c in configs[layer]):
            raise ValueError(f"Missing launcher layer {layer}")


def check_apk_resources(aapt2, path):
    table = subprocess.check_output([aapt2, "dump", "resources", path], encoding="utf-8")
    with ZipFile(path) as apk:
        check_launcher(table, set(apk.namelist()))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--aapt2", type=Path, required=True)
    args = parser.parse_args()
    check_apk_resources(args.aapt2, args.apk)
    print(f"Verified launcher resources for Android 10 and 13 in {args.apk.name}")

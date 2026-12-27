"""Check the player APK against the signed SempliceExtension-Public release."""

import argparse
from hashlib import sha256
from pathlib import Path
from zipfile import BadZipFile, ZipFile


PREFIX = "assets/plugins/"
INDEX = PREFIX + "SHA256SUMS"
# Pin the public v1.0.0 release index independently of the APK. CI also verifies
# the four package signatures, so release signing only needs the standard library.
INDEX_SHA256 = "0ac1b972654d45ecfdbde2beabe13fa55d740a83300508233ffde7aa1ec760b0"


def check_bundled_plugins(apk):
    entries = []
    for name in apk.namelist():
        lower = name.lower()
        if lower.startswith(PREFIX):
            entries.append(name)
        elif lower.endswith((".js", ".mjs", ".cjs", ".qbc", ".zip")) or lower == "assets/example-source.json":
            raise ValueError(f"Unexpected plugin or demo in APK: {name}")

    if INDEX not in entries or apk.getinfo(INDEX).file_size > 4096:
        raise ValueError(f"Missing or oversized {INDEX}")
    index = apk.read(INDEX)
    if sha256(index).hexdigest() != INDEX_SHA256:
        raise ValueError(f"Unexpected {INDEX} digest")
    packages = {}
    for line in index.decode("ascii").splitlines():
        digest, name = line.split("  ")
        packages[PREFIX + name] = digest
    # Compare lists to reject duplicate ZIP paths as well as missing or extra files.
    if sorted(entries) != sorted([INDEX, *packages]):
        raise ValueError(f"Unexpected APK plugin files: {entries}")
    for name, digest in packages.items():
        if apk.getinfo(name).file_size > 8 * 1024 * 1024 or sha256(apk.read(name)).hexdigest() != digest:
            raise ValueError(f"Package does not match the public release: {name}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path, nargs="+")
    for path in parser.parse_args().apk:
        try:
            with ZipFile(path) as apk:
                check_bundled_plugins(apk)
            print(f"{path}: bundled plugins verified")
        except (OSError, ValueError, BadZipFile) as error:
            parser.exit(1, f"{path}: {error}\n")

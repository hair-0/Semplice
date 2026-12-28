"""Exercise the APK allowlist using the exact files shipped by the app."""

from hashlib import sha256
from io import BytesIO
from pathlib import Path
import json
import unittest
from zipfile import ZipFile

if __package__:
    from .check_bundled_plugins import INDEX, PREFIX, check_bundled_plugins
else:
    from check_bundled_plugins import INDEX, PREFIX, check_bundled_plugins


ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets/plugins"


class BundledPluginTests(unittest.TestCase):
    def setUp(self):
        self.files = {PREFIX + path.name: path.read_bytes() for path in ASSETS.iterdir()}
        self.plugin = PREFIX + "ai-library-1.0.3.zip"

    def check(self, duplicate=None):
        buf = BytesIO()
        with ZipFile(buf, "w") as apk:
            apk.writestr("classes.dex", b"")
            for name, data in self.files.items():
                apk.writestr(name, data)
            if duplicate:
                with self.assertWarns(UserWarning):
                    apk.writestr(duplicate, self.files[duplicate])
        with ZipFile(buf) as apk:
            check_bundled_plugins(apk)

    def test_sources_match_approved_packages(self):
        sources = Path(__file__).resolve().parents[1] / "plugins/extensions"
        approved = {"ai-library", "ai-statistics", "batch-workspace", "library-health", "listening-statistics"}
        self.assertEqual({p.name for p in sources.iterdir()}, approved)
        names = {"SHA256SUMS"}
        for name in approved:
            root = sources / name
            spec = json.loads((root / "manifest.json").read_text())
            self.assertEqual(name, spec["id"])
            package = f"{name}-{spec['version']}.zip"
            names.add(package)
            with ZipFile(ASSETS / package) as archive:
                source_files = ["manifest.json", spec["entry"], spec["icon"]]
                self.assertEqual(sorted(archive.namelist()), sorted([*source_files, "signature.der"]))
                for file in source_files:
                    self.assertEqual(archive.read(file), (root / file).read_bytes(), name + "/" + file)
        self.assertEqual(names, {p.name for p in ASSETS.iterdir()})

    def test_public_release(self):
        self.check()

    def test_missing_or_duplicate_entries(self):
        for name in (INDEX, self.plugin):
            with self.subTest(duplicate=name), self.assertRaises(ValueError):
                self.check(duplicate=name)
            data = self.files.pop(name)
            with self.subTest(missing=name), self.assertRaises(ValueError):
                self.check()
            self.files[name] = data

    def test_tampered_package_even_with_rewritten_index(self):
        original = self.files[self.plugin]
        self.files[self.plugin] = b"replacement"
        with self.assertRaisesRegex(ValueError, "ai-library"):
            self.check()
        self.files[INDEX] = self.files[INDEX].replace(
            sha256(original).hexdigest().encode(), sha256(self.files[self.plugin]).hexdigest().encode())
        with self.assertRaisesRegex(ValueError, "SHA256SUMS"):
            self.check()

    def test_unapproved_files(self):
        for name in (PREFIX + "extra.zip", PREFIX + "sub/manifest.json", "assets/unlisted.zip",
                     "assets/example-source.json", "assets/x.JS", "another.mjs", "raw/x.qbc"):
            self.files[name] = b""
            with self.subTest(extra=name), self.assertRaises(ValueError):
                self.check()
            del self.files[name]


if __name__ == "__main__":
    unittest.main()

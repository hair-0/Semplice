"""Exercise the APK allowlist using the exact files shipped by the app."""

from hashlib import sha256
from io import BytesIO
from pathlib import Path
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
        self.plugin = PREFIX + "ai-library-1.0.0.zip"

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

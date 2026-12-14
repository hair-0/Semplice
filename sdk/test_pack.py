"""Packaging contract tests. Use temporary keys only."""
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
import zipfile

SDK = Path(__file__).resolve().parent


class PackageTests(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.out = self.folder / "sample.zip"

    def pack(self, *args, success=True):
        run = subprocess.run([sys.executable, SDK / "pack.py", *args], capture_output=True, text=True)
        self.assertEqual(success, run.returncode == 0, run.stderr or run.stdout)

    def test_examples(self):
        for path in sorted((SDK / "examples").glob("*.js")):
            with self.subTest(file=path):
                self.pack(path)
                self.pack(path, "-o", self.out)
                self.pack(self.out)

    def test_guides(self):
        demos = {file.name for file in (SDK / "examples").glob("*.js")}
        self.assertEqual(len(demos), 3)
        for guide in ("README.md", "README.en.md"):
            with self.subTest(guide=guide):
                text = (SDK / guide).read_text(encoding="utf-8")
                self.assertEqual(demos, set(re.findall(r"/sdk/examples/([a-z-]+\.js)\)", text)))
                sample = re.search(r"```js\n(.+?)\n```", text, re.DOTALL)
                self.assertIsNotNone(sample)
                script = self.folder / "hello.js"
                script.write_text(sample.group(1), encoding="utf-8")
                self.pack(script)

    def test_exclude_caches_and_reject_private_material(self):
        project = self.folder / "demo"
        shutil.copytree(SDK / "template", project)
        assets = project / "assets"
        assets.mkdir(exist_ok=True)
        for cache in ("__pycache__", ".pytest_cache", "node_modules"):
            (assets / cache).mkdir()
            (assets / cache / "generated.js").write_text("unused")
        (assets / "public.txt").write_text("public")
        self.pack(project, "-o", self.out)
        with zipfile.ZipFile(self.out) as archive:
            self.assertEqual(["assets/public.txt", "index.js", "manifest.json"], archive.namelist())
        (assets / "renamed.txt").write_text("-----BEGIN EC " + "PRIVATE KEY-----")
        self.pack(project, "-o", self.out, success=False)

    def test_reject_wrong_curve(self):
        key = self.folder / "private.pem"
        pub = self.folder / "public.pem"
        subprocess.run(["openssl", "ecparam", "-name", "secp384r1", "-genkey", "-noout", "-out", key], check=True)
        subprocess.run(["openssl", "pkey", "-in", key, "-pubout", "-out", pub], check=True)
        self.pack(SDK / "template", "-o", self.out, "--key", key, "--public-key", pub, success=False)
        self.assertFalse(self.out.exists())

    def test_template_is_reproducible(self):
        self.pack(SDK / "template", "-o", self.out)
        initial = self.out.read_bytes()
        self.pack(SDK / "template", "-o", self.out)
        self.assertEqual(initial, self.out.read_bytes())
        with zipfile.ZipFile(self.out) as archive:
            self.assertEqual(["index.js", "manifest.json"], archive.namelist())
        self.pack(self.out, "--require-signature", success=False)

    def test_signature_and_tampering(self):
        key = self.folder / "private.pem"
        pub = self.folder / "public.pem"
        subprocess.run(["openssl", "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", key], check=True)
        subprocess.run(["openssl", "pkey", "-in", key, "-pubout", "-out", pub], check=True)
        self.pack(SDK / "template", "-o", self.out, "--key", key, "--public-key", pub)
        self.pack(self.out, "--require-signature", "--public-key", pub)
        self.pack(self.out, success=False)
        with zipfile.ZipFile(self.out, "a") as archive:
            archive.writestr("assets/added.txt", "change")
        self.pack(self.out, "--public-key", pub, success=False)

    def test_invalid_archive_is_rejected(self):
        for path in ("../file.txt", "/absolute.js", "nested\\file.js", "classes.dex",
                     "native.so", "index.JS", "opaque.qbc"):
            with self.subTest(path=path):
                self.pack(SDK / "template", "-o", self.out)
                with zipfile.ZipFile(self.out, "a") as archive:
                    archive.writestr(path, "text")
                self.pack(self.out, success=False)

    def test_bad_input_and_untrusted_code(self):
        source = self.folder / "demo.js"
        header = json.loads((SDK / "template" / "manifest.json").read_text(encoding="utf-8"))
        script = 'definePlugin({home(){return {rows:[]}}});'
        for change in ({"permissions": ["root"]}, {"id": "bilibili"}, {"id": "../bad"},
                       {"apiVersion": "^2.0.0"}, {"version": "v1.0.0"}, {"domains": ["*"]}):
            source.write_text("// @semplice " + json.dumps({**header, **change}) + "\n" + script)
            self.pack(source, success=False)
        source.write_text("// @semplice " + json.dumps(header) + "\ndefinePlugin({")
        self.pack(source, success=False)
        # pack.py must never evaluate user scripts.
        source.write_text("// @semplice " + json.dumps(header) + "\nthrow Error('do not run');\n" + script)
        self.pack(source)


if __name__ == "__main__":
    unittest.main()

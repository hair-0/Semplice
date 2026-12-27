"""Exercise local release archiving without an Android SDK or signing keys."""

from argparse import Namespace
import gzip
from hashlib import sha256
import json
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from zipfile import ZipFile

if __package__:
    from . import sign_release_apks as release
else:
    import sign_release_apks as release


def fake_sign(args, stage, inputs, version, version_code):
    for abi in inputs:
        suffix = "" if abi == "universal" else "-" + abi
        (stage / f"Semplice-{version}{suffix}.apk").write_bytes(abi.encode())
    return args.expected_cert_sha256


class CertificateTests(unittest.TestCase):
    def test_mismatched_key_is_rejected_before_signing(self):
        args = Namespace(build_tools=Path("tools"), keystore="example.p12", alias="test",
                         password_file="password", expected_cert_sha256=release.RELEASE_CERT)
        with patch.object(subprocess, "check_output", return_value=b"wrong certificate"), \
                patch.object(release, "run") as android_tool:
            with self.assertRaisesRegex(ValueError, "certificate"):
                release.sign_apks(args, None, {}, "2.3.4", 45)
            android_tool.assert_not_called()


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        self.destination = root / "releases/v2.3.4"
        inputs = root / "app/build/outputs/apk/release"
        inputs.mkdir(parents=True)
        self.args = Namespace(input=inputs, output=None, build=False, mapping=inputs / "mapping.txt",
                              expected_cert_sha256="1" * 64)
        self.args.mapping.write_bytes(b"example -> a")
        elements = [
            dict(versionName="2.3.4", versionCode=45, outputFile=f"{abi}.apk",
                 filters=[] if abi == "universal" else [dict(filterType="ABI", value=abi)])
            for abi in ("universal", *release.ABIS)
        ]
        (inputs / "output-metadata.json").write_text(json.dumps(
            dict(applicationId=release.APP_ID, variantName="release", elements=elements)))

        def git(*args):
            return subprocess.check_output(["git", "-c", "user.name=Test", "-c", "user.email=test@example.org",
                                            *args], cwd=root).strip()

        git("init", "-q")
        self.git = git
        (root / "README.md").write_text("tagged")
        (root / ".gitignore").write_text("/app/build/\n/releases/\n")
        gradlew = root / "gradlew"
        gradlew.write_text('#!/bin/sh\nprintf "%s\\n" "$@" > app/build/arguments\ntest ! -f app/build/fail\n')
        gradlew.chmod(0o755)
        git("add", "README.md", ".gitignore", "gradlew")
        git("commit", "-q", "--no-gpg-sign", "-m", "Release")
        git("tag", "-a", "--no-sign", "v2.3.4", "-m", "Release")
        self.commit = git("rev-parse", "HEAD")
        overrides = patch.multiple(release, ROOT=root, sign_apks=fake_sign)
        overrides.start()
        self.addCleanup(overrides.stop)

    def test_complete_release(self):
        (release.ROOT / "README.md").write_text("new docs")
        self.git("commit", "-qam", "Update docs", "--no-gpg-sign")
        with patch("builtins.print"):
            release.sign_release(self.args)
        folder = self.destination
        with ZipFile(folder / "Semplice-2.3.4-source.zip") as archive:
            self.assertEqual(archive.comment, self.commit)
            self.assertEqual(archive.read("Semplice-v2.3.4/README.md"), b"tagged")
        self.assertEqual(gzip.decompress((folder / "mapping.txt.gz").read_bytes()), self.args.mapping.read_bytes())
        names = {"Semplice-2.3.4.apk", "Semplice-2.3.4-source.zip", "mapping.txt.gz"}
        names.update(f"Semplice-2.3.4-{abi}.apk" for abi in release.ABIS)
        self.assertEqual({item.name for item in folder.iterdir()}, names | {"SHA256SUMS"})
        expected = [f"{sha256((folder / name).read_bytes()).hexdigest()}  {name}" for name in names]
        self.assertCountEqual((folder / "SHA256SUMS").read_text().splitlines(), expected)

    def test_build_runs_gradle_only_from_a_clean_tree(self):
        self.args.build = True
        args_file = release.ROOT / "app/build/arguments"
        readme = release.ROOT / "README.md"
        readme.write_text("local edits")
        with self.assertRaisesRegex(ValueError, "clean"):
            release.sign_release(self.args)
        self.assertFalse(args_file.exists())
        self.assertFalse(self.destination.exists())
        readme.write_text("tagged")
        fail = release.ROOT / "app/build/fail"
        fail.touch()
        with self.assertRaises(subprocess.CalledProcessError):
            release.sign_release(self.args)
        self.assertFalse(self.destination.exists())
        fail.unlink()
        with patch("builtins.print"):
            release.sign_release(self.args)
        self.assertEqual(args_file.read_text().splitlines(), ["-PsempliceAbiApks=true", ":app:assembleRelease"])
        self.assertTrue((self.destination / "Semplice-2.3.4.apk").is_file())

    def test_existing_release_is_untouched(self):
        self.destination.mkdir(parents=True)
        manifest = self.destination / "SHA256SUMS"
        manifest.write_text("previous")
        with self.assertRaises(FileExistsError):
            release.sign_release(self.args)
        self.assertEqual(list(self.destination.iterdir()), [manifest])
        self.assertEqual(manifest.read_text(), "previous")

    def test_signing_failure_leaves_no_partial_release(self):
        def failed_sign(*args, **kwargs):
            fake_sign(*args, **kwargs)
            raise ValueError("certificate mismatch")

        with patch.object(release, "sign_apks", failed_sign), self.assertRaisesRegex(ValueError, "certificate"):
            release.sign_release(self.args)
        self.assertFalse(self.destination.exists())
        self.assertFalse(list(self.destination.parent.rglob("*.apk")))


if __name__ == "__main__":
    unittest.main()

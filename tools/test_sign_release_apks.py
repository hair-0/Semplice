"""Exercise local release archiving without an Android SDK or signing keys."""

from argparse import Namespace
import gzip
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path
import struct
import subprocess
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from zipfile import ZipFile

if __package__:
    from . import sign_release_apks as release
else:
    import sign_release_apks as release


def fake_sign(args, stage, inputs, version, version_code, tagged_plugins=None, *, commit=None):
    for abi in inputs:
        suffix = "" if abi == "universal" else "-" + abi
        (stage / f"Semplice-{version}{suffix}.apk").write_bytes(abi.encode())
    return args.expected_cert_sha256


def native_fixture(abi, alignment=None):
    """Synthetic ELF header and a single PT_LOAD, with no executable code."""
    kind, machine, page = release.ABI_LAYOUTS[abi]
    header = bytearray(64 if kind == 2 else 52)
    header[:7] = b"\x7fELF" + bytes((kind, 1, 1))
    struct.pack_into("<HH", header, 16, 3, machine)
    if kind == 2:
        segment = struct.pack("<IIQQQQQQ", 1, 4, 0, 0, 0, 120, 120, alignment or page)
        struct.pack_into("<Q", header, 32, len(header))
        struct.pack_into("<HH", header, 54, len(segment), 1)
    else:
        segment = struct.pack("<IIIIIIII", 1, 0, 0, 0, 84, 84, 4, alignment or page)
        struct.pack_into("<I", header, 28, len(header))
        struct.pack_into("<HH", header, 42, len(segment), 1)
    return bytes(header) + segment


class NativeLibraryTests(unittest.TestCase):
    def setUp(self):
        self.libs = {f"lib/{abi}/{name}": native_fixture(abi) for abi in release.ABIS
                     for name in ("libquickjs.so", "libtaglib.so", "libextra.so")}

    def check(self, libraries):
        data = BytesIO()
        with ZipFile(data, "w") as apk:
            for path, content in libraries.items():
                apk.writestr(path, content)
        with ZipFile(data) as apk:
            release.check_native_libraries(apk)

    def test_missing_one_copy_or_missing_engine_on_all_architectures(self):
        self.check(self.libs)
        with self.assertRaisesRegex(ValueError, "x86: libextra.so"):
            self.check({k: v for k, v in self.libs.items() if k != "lib/x86/libextra.so"})
        for name in ("libquickjs.so", "libtaglib.so"):
            with self.assertRaisesRegex(ValueError, name):
                self.check({k: v for k, v in self.libs.items() if not k.endswith(name)})

    def test_mislabeled_misaligned_and_truncated_libraries(self):
        name = "lib/arm64-v8a/libtaglib.so"
        for data, error in [(native_fixture("x86_64"), "arm64-v8a"),
                            (native_fixture("arm64-v8a", 4096), "16384-byte"),
                            (self.libs[name][:-1], "program headers"),
                            (b"", "shared library")]:
            with self.subTest(error=error), self.assertRaisesRegex(ValueError, error):
                self.check({**self.libs, name: data})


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
        for item in elements:
            (inputs / item["outputFile"]).write_bytes(b"fixture")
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
        (root / "app/build.gradle.kts").write_text('val playerVersion = "2.3.4"\nversionCode = 45\n')
        git("add", "README.md", ".gitignore", "gradlew", "app/build.gradle.kts")
        git("commit", "-q", "--no-gpg-sign", "-m", "Release")
        git("tag", "-a", "--no-sign", "v2.3.4", "-m", "Release")
        self.commit = git("rev-parse", "HEAD")
        overrides = patch.multiple(release, ROOT=root, sign_apks=fake_sign)
        overrides.start()
        self.addCleanup(overrides.stop)

    def test_alpha_has_an_independent_tag_checksum_set_and_release_directory(self):
        with patch("builtins.print"):
            release.sign_release(self.args)
        stable = {path.name: path.read_bytes() for path in self.destination.iterdir()}
        version = "2.3.4-alpha"
        tag = "v" + version
        build = release.ROOT / "app/build.gradle.kts"
        build.write_text(f'val playerVersion = "{version}"\nversionCode = 46\n')
        self.git("commit", "-qam", "Alpha", "--no-gpg-sign")
        self.git("tag", "-a", "--no-sign", tag, "-m", "Alpha")
        metadata = self.args.input / "output-metadata.json"
        data = json.loads(metadata.read_text())
        for item in data["elements"]:
            item.update(versionName=version, versionCode=46)
        metadata.write_text(json.dumps(data))
        with patch("builtins.print"):
            release.sign_release(self.args)
        inputs, source, name, mapping = release.release_files(self.destination.parent / tag)
        self.assertEqual(name, version)
        self.assertEqual(release.check_source(source, name)[0], 46)
        self.assertEqual(inputs["arm64-v8a"].name, "Semplice-2.3.4-alpha-arm64-v8a.apk")
        self.assertEqual(inputs["universal"].name, "Semplice-2.3.4-alpha.apk")
        self.assertTrue(mapping.is_file())
        self.assertEqual(stable, {path.name: path.read_bytes() for path in self.destination.iterdir()})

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

    def test_invalid_or_changed_inputs_never_reach_signing(self):
        with patch.object(release, "sign_apks") as sign:
            inputs = self.args.input
            apk = inputs / "universal.apk"
            apk.unlink()
            with self.assertRaisesRegex(ValueError, "regular APK"):
                release.sign_release(self.args)
            apk.symlink_to(inputs / "x86.apk")
            with self.assertRaisesRegex(ValueError, "regular APK"):
                release.sign_release(self.args)
            apk.unlink()
            apk.write_bytes(b"fixture")
            metadata = inputs / "output-metadata.json"
            values = json.loads(metadata.read_text())
            for item in values["elements"]:
                item["versionCode"] += 1
            metadata.write_text(json.dumps(values))
            with self.assertRaisesRegex(ValueError, "version code"):
                release.sign_release(self.args)
            sign.assert_not_called()
        self.assertFalse(self.destination.exists())
        self.assertFalse(any(self.destination.parent.iterdir()))

    def test_changes_during_gradle_stop_the_build_before_signing(self):
        self.args.build = True
        with (release.ROOT / "gradlew").open("a") as gradle:
            gradle.write("echo changed > README.md\n")
        self.git("commit", "-qam", "Test concurrent change", "--no-gpg-sign")
        with patch.object(release, "sign_apks") as sign, self.assertRaisesRegex(ValueError, "clean"):
            release.sign_release(self.args)
        sign.assert_not_called()
        self.assertFalse(self.destination.exists())

    def test_read_only_verification_uses_the_tag_without_keystore(self):
        with patch("builtins.print"), patch.object(release, "verify_signature") as verify, \
                patch.object(release, "check_apks") as check:
            release.sign_release(self.args)
            (release.ROOT / "README.md").write_text("unrelated working copy")
            release.verify_release(self.destination, Path("tools"), release.RELEASE_CERT)
        self.assertEqual(verify.call_count, 5)
        self.assertEqual(check.call_args.args[2:], ("2.3.4", 45, self.args.mapping.read_bytes(), {}))
        self.assertEqual(check.call_args.kwargs["commit"], self.commit.decode())
        with ZipFile(self.destination / "Semplice-2.3.4-source.zip", "a") as z:
            z.writestr("Semplice-v2.3.4/extra", b"unexpected")
        with self.assertRaisesRegex(ValueError, "Source archive"):
            release.check_source(self.destination / "Semplice-2.3.4-source.zip", "2.3.4")

    def test_apk_records_the_tagged_project_even_with_another_nested_repository(self):
        other = 'repositories { system: GIT local_root_path: "$PROJECT_DIR/library" revision: "old" }'
        root = 'repositories { system: GIT local_root_path: "$PROJECT_DIR" revision: "%s" }'
        name = "META-INF/version-control-info.textproto"
        expected = self.commit.decode()
        for info in (other + "\n" + root % expected, None, "generate_error_reason: NO_SUPPORTED_VCS_FOUND\n"):
            with self.subTest(info=info), ZipFile(BytesIO(), "w") as apk:
                if info is not None:
                    apk.writestr(name, info)
                release.check_revision(apk, expected)

    def test_stale_or_ambiguous_revision_cannot_be_signed_as_the_same_version(self):
        inputs, version, code = release.release_inputs(self.args.input)
        expected = self.commit.decode()
        record = 'repositories { system: GIT local_root_path: "$PROJECT_DIR" revision: "%s" }'
        for info in (record % ("0" * 40), (record % expected) * 2, "broken", "x" * 65537):
            with self.subTest(length=len(info)):
                with ZipFile(inputs["universal"], "w") as apk:
                    apk.writestr("META-INF/version-control-info.textproto", info)
                with self.assertRaisesRegex(ValueError, "revision"):
                    release.check_apks(Path("tools"), inputs, version, code, None, {}, commit=expected)

    def test_manifest_must_cover_exactly_the_archived_files(self):
        with patch("builtins.print"):
            release.sign_release(self.args)
        manifest = self.destination / "SHA256SUMS"
        original = manifest.read_text()
        for changed in (original + original, original.split("\n", 1)[1], original.replace("Semplice", "../Semplice")):
            manifest.write_text(changed)
            with self.assertRaisesRegex(ValueError, "SHA256SUMS"):
                release.release_files(self.destination)
        manifest.write_text(original)
        (self.destination / "Semplice-2.3.4-x86.apk").write_bytes(b"unrelated")
        with self.assertRaisesRegex(ValueError, "SHA256SUMS"):
            release.release_files(self.destination)

    def test_same_named_native_library_or_dex_from_another_build_is_rejected(self):
        inputs, version, code = release.release_inputs(self.args.input)
        for mismatch in (None, "lib/x86/native.so", "classes.dex", "assets/title"):
            for abi, target in inputs.items():
                with ZipFile(target, "w") as z:
                    names = ["classes.dex", "assets/title"]
                    archs = release.ABIS if abi == "universal" else (abi,)
                    for arch in archs:
                        for library in ("libquickjs.so", "libtaglib.so"):
                            z.writestr(f"lib/{arch}/{library}", native_fixture(arch))
                        z.writestr(f"lib/{arch}/native.so", "different" if abi == "x86" and mismatch == "lib/x86/native.so"
                                   else native_fixture(arch))
                    for name in names:
                        z.writestr(name, "different" if abi == "x86" and name == mismatch else "original")
            package = "package: name='app.semplice.player' versionCode='45' versionName='2.3.4'"
            with patch.object(release, "run", return_value=package), patch.object(release, "check_apk_resources") as resources:
                if mismatch is None:
                    release.check_apks(Path("tools"), inputs, version, code, None, {})
                    self.assertEqual(resources.call_count, 5)
                    self.assertSetEqual({call.args[1] for call in resources.call_args_list}, set(inputs.values()))
                else:
                    with self.assertRaisesRegex(ValueError, "x86 APK payload"):
                        release.check_apks(Path("tools"), inputs, version, code, None, {})

    def test_worktree_validation_cannot_replace_the_tagged_plugin_index(self):
        inputs, version, code = release.release_inputs(self.args.input)
        with ZipFile(inputs["universal"], "w") as z:
            z.writestr("assets/plugins/SHA256SUMS", "other build")
        with patch.object(release, "check_bundled_plugins") as local_check, self.assertRaisesRegex(
                ValueError, "Bundled packages differ from the tag"):
            release.check_apks(Path("tools"), inputs, version, code, None,
                               {"assets/plugins/SHA256SUMS": "tagged digest"}, check_worktree=True)
        local_check.assert_called_once()

    def test_missing_map_id_is_rejected_before_signing(self):
        with self.assertRaisesRegex(ValueError, "R8 mapping ID"):
            release.check_apks(Path("tools"), {}, "2.3.4", 45, b"unrelated mapping")

    def test_duplicate_output_filename_is_not_a_complete_set(self):
        path = self.args.input / "output-metadata.json"
        outputs = json.loads(path.read_text())
        outputs["elements"][1]["outputFile"] = outputs["elements"][0]["outputFile"]
        path.write_text(json.dumps(outputs))
        with self.assertRaisesRegex(ValueError, "distinct APKs"):
            release.release_inputs(self.args.input)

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

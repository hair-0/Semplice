"""Build and sign the five release APKs, or check an archived release against its Git tag."""

import argparse
import gzip
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
from tempfile import TemporaryDirectory
from zipfile import BadZipFile, ZipFile

if __package__:
    from .check_apk_libraries import ABI_LAYOUTS, check_native_libraries
    from .check_apk_resources import check_apk_resources
    from .check_bundled_plugins import check_bundled_plugins
else:
    from check_apk_libraries import ABI_LAYOUTS, check_native_libraries
    from check_apk_resources import check_apk_resources
    from check_bundled_plugins import check_bundled_plugins


ROOT = Path(__file__).resolve().parents[1]
APP_ID = "app.semplice.player"
VERSION = r"[0-9]+\.[0-9]+\.[0-9]+(?:-(?:alpha|beta|gamma|delta|epsilon|zeta))?"
ABIS = tuple(ABI_LAYOUTS)
# Public signing certificate shared by all five official v1.0.0 APKs.
RELEASE_CERT = "b17603ab05ad28d5c7912af07764b8699747db4f064199bcbca788ece4744d6e"


def run(tool, *args):
    return subprocess.run([tool, *args], check=True, stdout=subprocess.PIPE, text=True).stdout


def release_inputs(directory):
    metadata = json.loads((directory / "output-metadata.json").read_text(encoding="utf-8"))
    if metadata["applicationId"] != APP_ID or metadata["variantName"] != "release":
        raise ValueError("Expected Semplice's release APK output")

    inputs = {}
    versions = set()
    for element in metadata["elements"]:
        filters = element["filters"]
        if len(filters) > 1 or (filters and filters[0]["filterType"] != "ABI"):
            raise ValueError(f"Unexpected APK filter {filters}")
        abi = filters[0]["value"] if filters else "universal"
        filename = element["outputFile"]
        if abi in inputs or Path(filename).name != filename or not filename.endswith(".apk"):
            raise ValueError(f"Unexpected duplicate APK or output filename {filename}")
        inputs[abi] = directory / filename
        versions.add((element["versionName"], element["versionCode"]))

    if set(inputs) != {"universal", *ABIS} or len(versions) != 1:
        raise ValueError("Expected one universal APK and all four ABI APKs of the same version")
    version, version_code = versions.pop()
    if not re.fullmatch(VERSION, version):
        raise ValueError(f"Unexpected release version {version}")
    if type(version_code) is not int or version_code < 1 or len(set(inputs.values())) != len(inputs):
        raise ValueError("Expected a positive version code and five distinct APKs")
    if any(path.is_symlink() or not path.is_file() for path in inputs.values()):
        raise ValueError("Expected five regular APK files in the Gradle output directory")
    return inputs, version, version_code


def apk_name(version, abi):
    suffix = "" if abi == "universal" else "-" + abi
    return f"Semplice-{version}{suffix}.apk"


def apk_contents(apk):
    """Compare the payload, excluding only the per-APK JAR signature files."""
    result = {}
    if len(apk.namelist()) != len(set(apk.namelist())):
        raise ValueError(f"Duplicate APK entry in {apk.filename}")
    for info in apk.infolist():
        if re.fullmatch(r"META-INF/(?:MANIFEST\.MF|[^/]+\.(?:SF|RSA|DSA|EC))", info.filename, re.I):
            continue
        with apk.open(info) as stream:
            result[info.filename] = stream_checksum(stream)
    return result


def check_revision(apk, commit):
    """Catch a stale Gradle output even if its version, mapping and plugins still match."""
    name = "META-INF/version-control-info.textproto"
    if name not in apk.namelist():
        return  # AGP can omit VCS information when building an extracted source archive.
    if apk.getinfo(name).file_size > 65536:
        raise ValueError("Unexpected APK revision metadata size")
    data = apk.read(name)
    if data.strip() == b"generate_error_reason: NO_SUPPORTED_VCS_FOUND":
        return
    roots = [block for block in re.findall(rb"repositories\s*\{([^{}]*)\}", data)
             if re.search(rb'local_root_path:\s*"\$PROJECT_DIR"', block)]
    if (len(roots) != 1 or not re.search(rb"\bsystem:\s*GIT\b", roots[0]) or
            re.findall(rb'\brevision:\s*"([^"]*)"', roots[0]) != [commit.encode("ascii")]):
        raise ValueError("APK revision differs from the Git tag. Rebuild from the tagged commit.")


def check_apks(build_tools, inputs, version, version_code, mapping, tagged_plugins=None, *,
               check_worktree=False, commit=None):
    aapt2 = build_tools / "aapt2"
    package = f"package: name='{APP_ID}' versionCode='{version_code}' versionName='{version}'"
    map_id = re.search(rb"^# pg_map_id: (\S+)", mapping, re.MULTILINE) if mapping is not None else None
    if mapping is not None and not map_id:
        raise ValueError("Missing R8 mapping ID")
    for abi in ("universal", *ABIS):
        source = inputs[abi]
        with ZipFile(source) as apk:
            contents = apk_contents(apk)
            if tagged_plugins is None or check_worktree:
                check_bundled_plugins(apk)
            if tagged_plugins is not None and tagged_plugins != {
                k: v for k, v in contents.items() if k.lower().startswith("assets/plugins/")
            }:
                raise ValueError(f"Bundled packages differ from the tag in {source.name}")
            if map_id and map_id[1] not in apk.read("classes.dex"):
                raise ValueError(f"R8 mapping does not match {source.name}")
            if abi == "universal":
                if commit is not None:
                    check_revision(apk, commit)
                check_native_libraries(apk)
                universal = contents
            elif contents != {name: digest for name, digest in universal.items()
                              if not name.startswith("lib/") or name.startswith(f"lib/{abi}/")}:
                raise ValueError(f"{abi} APK payload differs from the universal APK")
        check_apk_resources(aapt2, source)
        badging = run(aapt2, "dump", "badging", source)
        if not badging.startswith(package) or "\napplication-debuggable" in badging:
            raise ValueError(f"Invalid release manifest in {source.name}")


def verify_signature(build_tools, signed, expected_cert):
    zipalign, apksigner = build_tools / "zipalign", build_tools / "apksigner"
    run(zipalign, "-c", "-P", "16", "4", signed)
    signature = run(apksigner, "verify", "--print-certs", signed)
    certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})$", signature, re.M)
    if certs != [expected_cert]:
        raise ValueError(f"Unexpected signing certificate in {signed.name}")


def sign_apks(args, stage, inputs, version, version_code, tagged_plugins=None, *, commit=None):
    zipalign, apksigner = args.build_tools / "zipalign", args.build_tools / "apksigner"
    # Compare the public certificate before allowing the keystore to sign any APK.
    cert = subprocess.check_output([
        "keytool", "-exportcert", "-keystore", args.keystore, "-storetype", "PKCS12",
        "-storepass:file", args.password_file, "-alias", args.alias,
    ])
    expected_cert = args.expected_cert_sha256
    if hashlib.sha256(cert).hexdigest() != expected_cert:
        raise ValueError("The selected key does not match the expected release certificate")

    with args.mapping.open("rb") as mapping:
        check_apks(args.build_tools, inputs, version, version_code, mapping.read(4096), tagged_plugins,
                   check_worktree=True, commit=commit)

    for abi, source in inputs.items():
        name = apk_name(version, abi)
        aligned, signed = stage.parent / "aligned.apk", stage / name
        run(zipalign, "-f", "-P", "16", "4", source, aligned)
        run(apksigner, "sign", "--ks", args.keystore, "--ks-type", "PKCS12",
            "--ks-pass", f"file:{args.password_file.resolve()}", "--ks-key-alias", args.alias,
            "--v4-signing-enabled", "false", "--out", signed, aligned)
        verify_signature(args.build_tools, signed, expected_cert)
        with ZipFile(signed) as apk:
            check_bundled_plugins(apk)
    return expected_cert


def stream_checksum(stream):
    digest = hashlib.sha256()
    for block in iter(lambda: stream.read(1024 * 1024), b""):
        digest.update(block)
    return digest.hexdigest()


def checksum(path):
    with path.open("rb") as stream:
        return stream_checksum(stream)


def release_files(directory):
    """Read only known filenames. Never interpret a supplied manifest as filesystem paths."""
    files = list(directory.iterdir())
    if directory.is_symlink() or any(f.is_symlink() or not f.is_file() for f in files):
        raise ValueError("Expected regular files in the release directory")
    versions = [m[1] for f in files if (m := re.fullmatch(rf"Semplice-({VERSION})-source\.zip", f.name))]
    if len(versions) != 1:
        raise ValueError("Expected one archived source ZIP")
    version = versions[0]
    inputs = {abi: directory / apk_name(version, abi) for abi in ("universal", *ABIS)}
    source = directory / f"Semplice-{version}-source.zip"
    expected = [*inputs.values(), source]
    mapping = directory / "mapping.txt.gz" if version != "1.0.0" else None
    if mapping:
        expected.append(mapping)
    manifest = directory / "SHA256SUMS"
    if set(files) != {*expected, manifest} or manifest.stat().st_size > 4096:
        raise ValueError("Unexpected or missing release files")
    lines = manifest.read_text(encoding="ascii").splitlines()
    if sorted(lines) != sorted(f"{checksum(f)}  {f.name}" for f in expected):
        raise ValueError("SHA256SUMS does not match the entire release")
    return inputs, source, version, mapping


def check_source(source, version):
    tag = f"v{version}"
    commit = run("git", "-C", ROOT, "rev-parse", "--verify", f"refs/tags/{tag}^{{commit}}").strip()
    prefix = f"Semplice-{tag}/"
    plugins = {}
    # Compression, entry order and timestamps may vary between Git versions.
    with TemporaryDirectory() as tmp, ZipFile(source) as actual:
        reference = Path(tmp) / "source.zip"
        run("git", "-C", ROOT, "archive", "--format=zip", f"--prefix={prefix}", "-o", reference, commit)
        with ZipFile(reference) as tagged:
            if actual.comment != commit.encode("ascii") or sorted(actual.namelist()) != sorted(tagged.namelist()):
                raise ValueError(f"Source archive does not match {tag}")
            for entry in tagged.infolist():
                name = entry.filename
                got = actual.getinfo(name)
                if got.file_size != entry.file_size or got.external_attr != entry.external_attr:
                    raise ValueError(f"Archived file differs from {tag}: {name}")
                with actual.open(name) as a, tagged.open(name) as b:
                    digest = stream_checksum(b)
                    if stream_checksum(a) != digest:
                        raise ValueError(f"Archived file differs from {tag}: {name}")
                if name.startswith(prefix + "app/src/main/assets/plugins/") and not entry.is_dir():
                    plugins[name[len(prefix + "app/src/main/"):]] = digest
            build = tagged.read(prefix + "app/build.gradle.kts").decode("utf-8")
            code = re.search(r"^\s*versionCode\s*=\s*(\d+)\s*$", build, re.M)
            if not code or f'val playerVersion = "{version}"' not in build:
                raise ValueError(f"Unexpected Android version in {tag}")
    return int(code[1]), plugins, commit


def verify_release(directory, build_tools, expected_cert):
    inputs, source, version, mapping = release_files(directory)
    for signed in inputs.values():
        verify_signature(build_tools, signed, expected_cert)
    code, plugins, commit = check_source(source, version)
    header = None
    if mapping:
        with gzip.open(mapping, "rb") as stream:
            header = stream.read(4096)
            # Read to EOF to verify the gzip checksum as well.
            stream_checksum(stream)
    # The first two archives predate builds from a clean tagged checkout.
    check_apks(build_tools, inputs, version, code, header, plugins,
               commit=None if version in ("1.0.0", "1.0.1") else commit)
    print(f"Verified {len(inputs)} APKs and tagged sources for {APP_ID} {version} (versionCode {code})")


def clean_head():
    if run("git", "-C", ROOT, "status", "--porcelain", "--untracked-files=normal"):
        raise ValueError("Build a release from a clean checkout of the version tag")
    return run("git", "-C", ROOT, "rev-parse", "HEAD").strip()


def sign_release(args):
    if args.build:
        start = clean_head()
        subprocess.run([ROOT / "gradlew", "-PsempliceAbiApks=true", ":app:assembleRelease"],
                       cwd=ROOT, check=True)
        if clean_head() != start:
            raise ValueError("The checkout changed during the release build")

    inputs, version, version_code = release_inputs(args.input)
    tag = f"v{version}"
    destination = args.output or ROOT / "releases" / tag
    if destination.is_symlink() or (destination.exists() and any(destination.iterdir())):
        raise FileExistsError(f"Refusing to overwrite {destination}. Use --output for a separate archive.")
    commit = run("git", "-C", ROOT, "rev-parse", "--verify", f"refs/tags/{tag}^{{commit}}").strip()
    if args.build and start != commit:
        raise ValueError(f"Check out {tag} before building the release")
    if args.mapping is None:
        args.mapping = args.input.parent.parent / "mapping" / "release" / "mapping.txt"
    if args.mapping.is_symlink() or not args.mapping.is_file() or not args.mapping.stat().st_size:
        raise ValueError("Expected a nonempty regular R8 mapping file")

    # Only expose the version directory after all APKs and companion files have succeeded.
    destination.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(prefix=".signing-", dir=destination.parent) as tmp:
        stage = Path(tmp) / tag
        stage.mkdir()
        source = stage / f"Semplice-{version}-source.zip"
        run("git", "-C", ROOT, "archive", "--format=zip", f"--prefix=Semplice-{tag}/",
            "-o", source.resolve(), commit)
        tagged_code, tagged_plugins, revision = check_source(source, version)
        if revision != commit:
            raise ValueError(f"Git tag changed during archiving: {tag}")
        if tagged_code != version_code:
            raise ValueError(f"Android version code does not match {tag}")
        cert = sign_apks(args, stage, inputs, version, version_code, tagged_plugins, commit=commit)
        with args.mapping.open("rb") as raw, gzip.GzipFile(stage / "mapping.txt.gz", "wb", mtime=0) as gz:
            shutil.copyfileobj(raw, gz)
        sums = "".join(f"{checksum(path)}  {path.name}\n" for path in sorted(stage.iterdir()))
        (stage / "SHA256SUMS").write_text(sums, encoding="ascii")
        stage.rename(destination)

    print(f"Signed {len(inputs)} APKs for {APP_ID} {version} (versionCode {version_code})")
    print(f"Certificate SHA-256 {cert}")
    print(destination.resolve())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group()
    source.add_argument("--verify", type=Path, metavar="DIRECTORY", help="Check a release without any signing keys")
    source.add_argument("--build", action="store_true", help="Run Gradle first from the clean release tag")
    source.add_argument("--input", type=Path, default=ROOT / "app/build/outputs/apk/release",
                        help="Reuse Gradle output for the tagged version")
    parser.add_argument("--mapping", type=Path, help="R8 mapping.txt for these APKs")
    parser.add_argument("--output", type=Path, help="Empty destination (default: releases/v<version>)")
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--keystore", type=Path, help="Existing PKCS12 release keystore")
    parser.add_argument("--alias")
    parser.add_argument("--password-file", type=Path)
    parser.add_argument("--expected-cert-sha256", type=str.lower, default=RELEASE_CERT,
                        help="Override the official certificate fingerprint for a separate distribution")
    options = parser.parse_args()
    try:
        if options.verify:
            if any([options.keystore, options.password_file, options.alias, options.output, options.mapping]):
                parser.error("--verify only needs the release directory, build tools and optional certificate digest")
            verify_release(options.verify, options.build_tools, options.expected_cert_sha256)
        else:
            if not all([options.keystore, options.password_file, options.alias]):
                parser.error("Signing requires --keystore, --password-file and --alias")
            sign_release(options)
    except (OSError, EOFError, KeyError, ValueError, BadZipFile, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Release check or signing failed: {error}\n")

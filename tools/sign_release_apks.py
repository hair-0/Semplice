"""Build or reuse the five release APKs, sign them and archive the tagged sources."""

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
    from .check_bundled_plugins import check_bundled_plugins
else:
    from check_bundled_plugins import check_bundled_plugins


ROOT = Path(__file__).resolve().parents[1]
APP_ID = "app.semplice.player"
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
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
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:-(?:beta|gamma|delta|epsilon|zeta))?", version):
        raise ValueError(f"Unexpected release version {version}")
    return inputs, version, version_code


def sign_apks(args, stage, inputs, version, version_code):
    aapt2, zipalign, apksigner = (args.build_tools / name for name in ("aapt2", "zipalign", "apksigner"))
    # Compare the public certificate before allowing the keystore to sign any APK.
    cert = subprocess.check_output([
        "keytool", "-exportcert", "-keystore", args.keystore, "-storetype", "PKCS12",
        "-storepass:file", args.password_file, "-alias", args.alias,
    ])
    expected_cert = args.expected_cert_sha256
    if hashlib.sha256(cert).hexdigest() != expected_cert:
        raise ValueError("The selected key does not match the expected release certificate")

    package = f"package: name='{APP_ID}' versionCode='{version_code}' versionName='{version}'"
    with args.mapping.open("rb") as mapping:
        map_id = re.search(rb"^# pg_map_id: (\S+)", mapping.read(4096), re.MULTILINE)
    for abi in ("universal", *ABIS):
        source = inputs[abi]
        with ZipFile(source) as apk:
            check_bundled_plugins(apk)
            if map_id and map_id[1] not in apk.read("classes.dex"):
                raise ValueError(f"R8 mapping does not match {source.name}")
            libraries = {name for name in apk.namelist() if re.fullmatch(r"lib/[^/]+/[^/]+\.so", name)}
        if abi == "universal":
            universal_libraries = libraries
            if {name.split("/")[1] for name in libraries} != set(ABIS):
                raise ValueError("Universal APK does not contain all four native ABIs")
        elif libraries != {name for name in universal_libraries if name.startswith(f"lib/{abi}/")}:
            raise ValueError(f"{abi} APK does not match the corresponding universal native libraries")
        badging = run(aapt2, "dump", "badging", source)
        if not badging.startswith(package) or "\napplication-debuggable" in badging:
            raise ValueError(f"Invalid release manifest in {source.name}")

    for abi, source in inputs.items():
        name = f"Semplice-{version}{'' if abi == 'universal' else '-' + abi}.apk"
        aligned, signed = stage.parent / "aligned.apk", stage / name
        run(zipalign, "-f", "-P", "16", "4", source, aligned)
        run(apksigner, "sign", "--ks", args.keystore, "--ks-type", "PKCS12",
            "--ks-pass", f"file:{args.password_file.resolve()}", "--ks-key-alias", args.alias,
            "--v4-signing-enabled", "false", "--out", signed, aligned)
        run(zipalign, "-c", "-P", "16", "4", signed)
        signature = run(apksigner, "verify", "--print-certs", signed)
        certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})$", signature, re.M)
        if certs != [expected_cert]:
            raise ValueError(f"Unexpected signing certificate in {name}")
        with ZipFile(signed) as apk:
            check_bundled_plugins(apk)
    return expected_cert


def checksum(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def sign_release(args):
    if args.build:
        if run("git", "-C", ROOT, "status", "--porcelain"):
            raise ValueError("Build a release from a clean checkout of the version tag")
        subprocess.run([ROOT / "gradlew", "-PsempliceAbiApks=true", ":app:assembleRelease"],
                       cwd=ROOT, check=True)

    inputs, version, version_code = release_inputs(args.input)
    tag = f"v{version}"
    destination = args.output or ROOT / "releases" / tag
    if destination.is_symlink() or (destination.exists() and any(destination.iterdir())):
        raise FileExistsError(f"Refusing to overwrite {destination}. Use --output for a separate archive.")
    commit = run("git", "-C", ROOT, "rev-parse", "--verify", f"refs/tags/{tag}^{{commit}}").strip()
    if args.build and run("git", "-C", ROOT, "rev-parse", "HEAD").strip() != commit:
        raise ValueError(f"Check out {tag} before building the release")
    if args.mapping is None:
        args.mapping = args.input.parent.parent / "mapping" / "release" / "mapping.txt"
    if not args.mapping.stat().st_size:
        raise ValueError("Empty R8 mapping")

    # Only expose the version directory after all APKs and companion files have succeeded.
    destination.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(prefix=".signing-", dir=destination.parent) as tmp:
        stage = Path(tmp) / tag
        stage.mkdir()
        cert = sign_apks(args, stage, inputs, version, version_code)
        source = stage / f"Semplice-{version}-source.zip"
        run("git", "-C", ROOT, "archive", "--format=zip", f"--prefix=Semplice-{tag}/",
            "-o", source.resolve(), commit)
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
    source.add_argument("--build", action="store_true", help="Run Gradle first from the clean release tag")
    source.add_argument("--input", type=Path, default=ROOT / "app/build/outputs/apk/release",
                        help="Reuse Gradle output for the tagged version")
    parser.add_argument("--mapping", type=Path, help="R8 mapping.txt for these APKs")
    parser.add_argument("--output", type=Path, help="Empty destination (default: releases/v<version>)")
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--keystore", type=Path, required=True, help="Existing PKCS12 release keystore")
    parser.add_argument("--alias", required=True)
    parser.add_argument("--password-file", type=Path, required=True)
    parser.add_argument("--expected-cert-sha256", type=str.lower, default=RELEASE_CERT,
                        help="Override the official certificate fingerprint for a separate distribution")
    options = parser.parse_args()
    try:
        sign_release(options)
    except (OSError, KeyError, ValueError, BadZipFile, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Release signing failed: {error}\n")

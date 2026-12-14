"""Align, sign and verify the five standalone APKs produced by :app:assembleRelease."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile


APP_ID = "app.semplice.player"
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")


def run(tool, *args):
    return subprocess.run([tool, *args], check=True, stdout=subprocess.PIPE, text=True).stdout


def sign_release(args):
    metadata = json.loads((args.input / "output-metadata.json").read_text(encoding="utf-8"))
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
        if abi in inputs or Path(filename).name != filename:
            raise ValueError(f"Unexpected duplicate APK or output filename {filename}")
        inputs[abi] = args.input / filename
        versions.add((element["versionName"], element["versionCode"]))

    if set(inputs) != {"universal", *ABIS} or len(versions) != 1:
        raise ValueError("Expected one universal APK and all four ABI APKs of the same version")
    version, version_code = versions.pop()
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:-(?:beta|gamma|delta|epsilon|zeta))?", version):
        raise ValueError(f"Unexpected release version {version}")

    destination = args.output or Path("build/deliverables") / f"v{version}"
    destination.mkdir(parents=True, exist_ok=True)
    aapt2, zipalign, apksigner = (args.build_tools / name for name in ("aapt2", "zipalign", "apksigner"))
    expected_cert = args.expected_cert_sha256
    universal_libraries = None
    with TemporaryDirectory(prefix=".signing-", dir=destination) as stage:
        stage = Path(stage)
        checksums = {}
        for abi, source in sorted(inputs.items(), key=lambda item: item[0] != "universal"):
            with ZipFile(source) as apk:
                if any(name.lower().endswith((".js", ".mjs", ".qbc")) or
                       name.startswith("assets/plugins/") or name == "assets/example-source.json"
                       for name in apk.namelist()):
                    raise ValueError(f"Player must not bundle plugin payloads or demos: {source.name}")
                libraries = {name for name in apk.namelist() if re.fullmatch(r"lib/[^/]+/[^/]+\.so", name)}
            if abi == "universal":
                universal_libraries = libraries
                if {name.split("/")[1] for name in libraries} != set(ABIS):
                    raise ValueError("Universal APK does not contain all four native ABIs")
            elif libraries != {name for name in universal_libraries if name.startswith(f"lib/{abi}/")}:
                raise ValueError(f"{abi} APK does not match the corresponding universal native libraries")

            name = f"Semplice-v{version}-{abi}.apk" if version.endswith(("-epsilon", "-zeta")) else f"Semplice-{version}{'' if abi == 'universal' else '-' + abi}.apk"
            aligned, signed = stage / "aligned.apk", stage / name
            run(zipalign, "-f", "-P", "16", "4", source, aligned)
            run(apksigner, "sign", "--ks", args.keystore, "--ks-type", "PKCS12",
                "--ks-pass", f"file:{args.password_file.resolve()}", "--ks-key-alias", args.alias,
                "--v4-signing-enabled", "false", "--out", signed, aligned)
            run(zipalign, "-c", "-P", "16", "4", signed)
            badging = run(aapt2, "dump", "badging", signed)
            package = f"package: name='{APP_ID}' versionCode='{version_code}' versionName='{version}'"
            if not badging.startswith(package) or "\napplication-debuggable" in badging:
                raise ValueError(f"Invalid release manifest in {name}")
            signature = run(apksigner, "verify", "--print-certs", signed)
            certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})$", signature, re.M)
            if len(certs) != 1 or (expected_cert and certs[0] != expected_cert):
                raise ValueError(f"Unexpected signing certificate in {name}")
            expected_cert = certs[0]

            digest = hashlib.sha256()
            with signed.open("rb") as stream:
                for block in iter(lambda: stream.read(1024 * 1024), b""):
                    digest.update(block)
            checksums[name] = digest.hexdigest()
        (stage / "SHA256SUMS").write_text(
            "".join(f"{digest}  {name}\n" for name, digest in checksums.items()), encoding="ascii"
        )
        for name in (*checksums, "SHA256SUMS"):
            (stage / name).replace(destination / name)
    print(f"Signed {len(checksums)} APKs for {APP_ID} {version} (versionCode {version_code})")
    print(f"Certificate SHA-256 {expected_cert}")
    print(destination.resolve())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, default=Path("app/build/outputs/apk/release"))
    parser.add_argument("--output", type=Path)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--keystore", type=Path, required=True, help="Existing PKCS12 release keystore")
    parser.add_argument("--alias", required=True)
    parser.add_argument("--password-file", type=Path, required=True)
    parser.add_argument("--expected-cert-sha256", type=str.lower)
    options = parser.parse_args()
    try:
        sign_release(options)
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Release signing failed: {error}\n")

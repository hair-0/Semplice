#!/usr/bin/env python3
"""Check, package and authenticate Semplice JS plugins without executing their code."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import zipfile

OFFICIAL_KEY = Path(__file__).with_name("official-plugin.pem")
OFFICIAL = {"bilibili", "youtube", "online-lyrics", "music-database", "ai-library",
            "batch-workspace", "listening-statistics", "ai-statistics", "library-health"}
GRANTS = {"network", "storage", "player", "library", "lyrics", "downloads", "ai", "statistics", "events"}
SUFFIX = {"js", "json", "jpg", "jpeg", "png", "webp", "md", "txt"}
HEADER = "// @semplice "
PROOF = "signature.der"
MIB = 1024 * 1024
IDENTIFIER = r"[a-z][a-z0-9]*(?:[._-][a-z0-9]+)*"
VERSION = r"(?:0|[1-9][0-9]{0,8})(?:\.(?:0|[1-9][0-9]{0,8})){2}"
HOST = r"(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{1,62}"
PRIVATE_PEM = re.compile(rb"-----BEGIN (?:[A-Z0-9 ]+ )?PRIVATE KEY-----")
DEV_DIRS = {"__pycache__", "node_modules", ".pytest_cache"}


def check(value, message):
    if not value:
        raise ValueError(message)


def unique_pairs(items):
    result = {}
    for key, value in items:
        check(key not in result, f"Duplicate JSON key {key}")
        result[key] = value
    return result


def path_name(path):
    check(isinstance(path, str) and len(path) <= 192 and len(path.split("/")) <= 8 and
          all(re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9._-]{0,95}", part) for part in path.split("/")),
          f"Invalid path {path!r}")
    return path


def size_cap(name):
    check(path_name(name) == PROOF or name.rsplit(".", 1)[-1] in SUFFIX, f"Unsupported file {name}")
    return {PROOF: 128, "manifest.json": 65536}.get(name, 4 * MIB)


def manifest(data):
    check(len(data) <= 65536, "Manifest exceeds 64 KiB")
    m = json.loads(data.decode("utf-8"), object_pairs_hook=unique_pairs)
    required = {"id", "name", "version", "author", "description", "apiVersion", "capabilities", "permissions"}
    optional = {"entry", "icon", "dependencies", "domains", "nameEn", "descriptionEn"}
    check(isinstance(m, dict) and required <= m.keys() <= required | optional, "Check manifest fields against manifest.schema.json")
    for field, maximum in (("name", 120), ("nameEn", 120), ("author", 120), ("description", 1000), ("descriptionEn", 1000)):
        text = m.get(field)
        if field in optional and text is None:
            continue
        check(isinstance(text, str) and text.strip() and len(text.encode("utf-16-le")) // 2 <= maximum
              and not re.search(r"[\x00-\x1f\x7f-\x9f\u202a-\u202e\u2066-\u2069]", text), f"Invalid {field}")
    check(len(m["id"]) <= 96 and re.fullmatch(IDENTIFIER, m["id"]), "Invalid id")
    check(re.fullmatch(VERSION, m["version"]), "Invalid version")
    check(m["apiVersion"] in ("1.0.0", "^1.0.0"), "Incompatible API")
    check(path_name(m.get("entry", "index.js")).endswith(".js"), "Entry must be a .js file")
    if m.get("icon") is not None:
        check(path_name(m["icon"]).endswith((".png", ".webp", ".jpeg", ".jpg")), "Invalid icon")
    for field in ("capabilities", "permissions", "domains"):
        values = m.get(field, [])
        check(isinstance(values, list) and all(isinstance(v, str) for v in values) and
              len(values) == len(set(values)), f"Invalid {field}")
    check(1 <= len(m["capabilities"]) <= 64 and
          all(re.fullmatch(r"[A-Za-z][A-Za-z0-9._-]{0,63}", v) for v in m["capabilities"]), "Invalid capabilities")
    check(set(m["permissions"]) <= GRANTS, "Unknown permission")
    check(len(m.get("domains", [])) <= 128, "Too many domains")
    for pattern in m.get("domains", []):
        host = pattern.removeprefix("*.")
        check(len(host) <= 253 and re.fullmatch(HOST, host) and
              not host.endswith((".internal", ".local", ".localhost")), f"Invalid domain {pattern}")
    dependencies = m.get("dependencies", {})
    check(isinstance(dependencies, dict) and len(dependencies) <= 32, "Invalid dependencies")
    for name, version in dependencies.items():
        check(name != m["id"] and len(name) <= 96 and re.fullmatch(IDENTIFIER, name) and
              re.fullmatch(r"\^?" + VERSION, version), f"Invalid dependency {name}")
    return m


def read_regular(path, limit):
    check(path.is_file() and not path.is_symlink() and path.stat().st_size <= limit, f"Invalid file or size {path}")
    with path.open("rb") as stream:
        data = stream.read(limit + 1)
    check(len(data) <= limit, f"Size limit exceeded for {path}")
    return data


def directory(root, private_key):
    raw = read_regular(root / "manifest.json", 65536)
    m = manifest(raw)
    names = {m.get("entry", "index.js")}
    if m.get("icon"):
        names.add(m["icon"])
    assets = root / "assets"
    check(not assets.is_symlink(), "Symlinked assets directory")
    if assets.is_dir():
        for base, dirs, items in os.walk(assets):
            dirs[:] = [item for item in dirs if item not in DEV_DIRS]
            for item in dirs + items:
                check(not (Path(base) / item).is_symlink(), "Symlinked asset")
            for item in items:
                names.add((Path(base) / item).relative_to(root).as_posix())
                check(len(names) < 128, "Package exceeds limits")
    files = {"manifest.json": raw}
    size = len(raw)
    for name in sorted(names):
        path = root / path_name(name)
        check(path.resolve().is_relative_to(root.resolve()), "File outside plugin directory")
        check(private_key is None or not private_key.samefile(path), "A signing key is inside the package")
        data = read_regular(path, size_cap(name))
        size += len(data)
        check(size <= 16 * MIB and len(files) < 128, "Package exceeds limits")
        files[name] = data
    return files


def load(path, key):
    if path.is_dir():
        return directory(path, key)
    if path.suffix.lower() == ".js":
        data = read_regular(path, 4 * MIB)
        header = data.decode("utf-8-sig").partition("\n")[0].rstrip("\r")
        check(header.startswith(HEADER), f"Expected first line {HEADER}{{...}}")
        raw = header[len(HEADER):].encode()
        m = manifest(raw)
        check(m.get("entry", "index.js") == "index.js" and not m.get("icon"), "Use a ZIP for custom entries and icons")
        return {"manifest.json": raw, "index.js": data}
    check(path.suffix.lower() == ".zip", "Expected a directory, .js or .zip")
    check(key is None, "Sign a directory or .js source, never re-sign an existing ZIP")
    files, seen, size = {}, set(), 0
    with zipfile.ZipFile(io.BytesIO(read_regular(path, 8 * MIB))) as archive:
        check(1 <= len(archive.infolist()) <= 128, "Invalid ZIP entry count")
        for entry in archive.infolist():
            name = path_name(entry.filename.removesuffix("/"))
            check(name.lower() not in seen, "Duplicate ZIP entry")
            seen.add(name.lower())
            if entry.is_dir():
                check(entry.file_size == 0, "Unexpected directory data")
                continue
            size += entry.file_size
            check(not entry.flag_bits & 1 and entry.compress_type in (zipfile.ZIP_DEFLATED, zipfile.ZIP_STORED)
                  and entry.file_size <= size_cap(name) and size <= 16 * MIB, f"Invalid entry {name}")
            files[name] = archive.read(entry)
    return files


def signed_content(files):
    return "".join(f"{hashlib.sha256(data).hexdigest()}  {name}\n"
                   for name, data in sorted(files.items()) if name != PROOF).encode("utf-8")


def verify(files, public_key):
    der = subprocess.run(["openssl", "pkey", "-pubin", "-in", public_key, "-outform", "DER"],
                         check=True, capture_output=True).stdout
    # SubjectPublicKeyInfo for a named prime256v1 curve with an uncompressed point.
    check(len(der) == 91 and der.startswith(bytes.fromhex("3059301306072a8648ce3d020106082a8648ce3d03010703420004")),
          "Expected a P-256 verification key")
    with tempfile.TemporaryDirectory() as workspace:
        proof = Path(workspace) / PROOF
        proof.write_bytes(files[PROOF])
        subprocess.run(["openssl", "dgst", "-sha256", "-verify", public_key, "-signature", proof],
                       check=True, input=signed_content(files), stdout=subprocess.DEVNULL)


def build(args):
    files = load(args.source, args.key)
    check("manifest.json" in files, "Missing manifest.json at archive root")
    spec = manifest(files["manifest.json"])
    entry = spec.get("entry", "index.js")
    check(entry in files and (not spec.get("icon") or spec["icon"] in files), "Missing entry or icon")
    check(len(set(p.lower() for p in files)) == len(files), "Duplicate archive path")
    check(not any(PRIVATE_PEM.search(data) for data in files.values()), "Remove private keys before packaging")
    code = files[entry].decode("utf-8")
    check("\0" not in code and "definePlugin" in code, "Expected definePlugin()")
    subprocess.run(["node", "--check", "--input-type=commonjs"], input=files[entry], check=True)
    if args.key:
        check(args.output is not None, "Specify -o for a signed ZIP")
        files[PROOF] = subprocess.run(["openssl", "dgst", "-sha256", "-sign", args.key],
                                      input=signed_content(files), capture_output=True, check=True).stdout
    official = spec["id"] in OFFICIAL
    if PROOF in files:
        check(len(files[PROOF]) <= 128, "Only ECDSA P-256 signatures are supported")
        verify(files, args.public_key)
    else:
        check(not args.require_signature, "Missing package signature")
        check(not official or (args.source.is_dir() and not args.output), "Reserved ID requires a signed package")
    check(len(files) <= 128 and sum(map(len, files.values())) <= 16 * MIB, "Package exceeds limits")
    if args.output:
        check(args.output.suffix.lower() == ".zip", "Output must be .zip")
        check(args.output.resolve() != args.source.resolve() and
              (args.key is None or args.output.resolve() != args.key.resolve()), "Unsafe destination")
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w") as archive:
            for name, data in sorted(files.items()):
                archive.writestr(zipfile.ZipInfo(name), data, compress_type=zipfile.ZIP_DEFLATED)
        check(buf.tell() <= 8 * MIB, "ZIP exceeds 8 MiB")
        args.output.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile(dir=args.output.parent, delete=False) as out:
            out.write(buf.getvalue())
        try:
            os.replace(out.name, args.output)
        finally:
            Path(out.name).unlink(missing_ok=True)
    status = "signature verified" if PROOF in files else "unsigned source"
    print(f"{spec['id']} {spec['version']} ({status})" + (f" -> {args.output}" if args.output else ""))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path, help="Plugin directory, standalone JS file or ZIP to check")
    parser.add_argument("-o", "--output", type=Path, help="Output ZIP. Omit to validate only")
    parser.add_argument("--key", type=Path, help="Maintainer P-256 PEM signing key")
    parser.add_argument("--public-key", type=Path, default=OFFICIAL_KEY, help="Override the verification key for a local fork")
    parser.add_argument("--require-signature", action="store_true", help="Reject unsigned packages")
    try:
        build(parser.parse_args())
    except subprocess.CalledProcessError as exc:
        print(f"Package check failed in {exc.cmd[0]}. Verify syntax, key and signature.", file=sys.stderr)
        return 1
    except (KeyError, OSError, TypeError, ValueError, RuntimeError, zipfile.BadZipFile) as exc:
        print(f"Package check failed: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

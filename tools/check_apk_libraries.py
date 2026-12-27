"""Check the native libraries of a universal Semplice APK without an NDK."""
import argparse
from pathlib import Path
import struct
from zipfile import ZipFile


# ELF class, machine, minimum PT_LOAD alignment. ZIP entry alignment is checked
# independently by zipalign and cannot detect the wrong binary inside an entry.
ABI_LAYOUTS = {
    "arm64-v8a": (2, 183, 16384),
    "armeabi-v7a": (1, 40, 4096),
    "x86": (1, 3, 4096),
    "x86_64": (2, 62, 16384),
}
REQUIRED = {"libquickjs.so", "libtaglib.so"}


def check_elf(name, abi, data):
    elf_class, machine, page = ABI_LAYOUTS[abi]
    is64 = elf_class == 2
    header_size = 64 if is64 else 52
    if (len(data) < header_size or data[:7] != b"\x7fELF" + bytes((elf_class, 1, 1))
            or struct.unpack_from("<HH", data, 16) != (3, machine)):
        raise ValueError(f"Expected an Android {abi} shared library in {name}")

    offset, = struct.unpack_from("<Q" if is64 else "<I", data, 32 if is64 else 28)
    stride, count = struct.unpack_from("<HH", data, 54 if is64 else 42)
    segment = struct.Struct("<IIQQQQQQ" if is64 else "<IIIIIIII")
    if offset < header_size or stride != segment.size or offset + stride * count > len(data):
        raise ValueError(f"Invalid program headers in {name}")
    loads = 0
    for index in range(count):
        fields = segment.unpack_from(data, offset + index * stride)
        if fields[0] != 1:  # PT_LOAD
            continue
        loads += 1
        start, address = fields[2:4] if is64 else fields[1:3]
        size, memory = fields[5:7] if is64 else fields[4:6]
        align = fields[-1]
        if size > memory or start + size > len(data):
            raise ValueError(f"Truncated load segment in {name}")
        if align < page or align & (align - 1) or (address - start) % align:
            raise ValueError(f"Expected {page}-byte page alignment or greater in {name}")
    if not loads:
        raise ValueError(f"No load segments in {name}")


def check_native_libraries(apk):
    libraries = {abi: set() for abi in ABI_LAYOUTS}
    for item in apk.infolist():
        name = item.filename
        if not name.startswith("lib/") or item.is_dir():
            continue
        parts = name.split("/")
        if len(parts) != 3 or parts[1] not in libraries or not parts[2].endswith(".so"):
            raise ValueError(f"Unexpected native library path {name}")
        _, abi, library = parts
        if library in libraries[abi]:
            raise ValueError(f"Duplicate native library {name}")
        libraries[abi].add(library)
        check_elf(name, abi, apk.read(item))
    expected = REQUIRED.union(*libraries.values())
    for abi, names in libraries.items():
        if missing := expected - names:
            raise ValueError(f"Missing native libraries for {abi}: {', '.join(sorted(missing))}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    args = parser.parse_args()
    with ZipFile(args.apk) as archive:
        check_native_libraries(archive)
    print(f"Verified native libraries across {len(ABI_LAYOUTS)} ABIs in {args.apk.name}")

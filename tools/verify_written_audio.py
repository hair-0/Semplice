"""Independently verify the six synthetic files exported by TagRoundTripDeviceTest."""
import argparse
import base64
import hashlib
from pathlib import Path

from mutagen import File
from mutagen.flac import Picture


def verify(directory: Path, extension: str, expected_cover: bytes) -> None:
    audio = File(directory / f"verified.{extension}")
    if audio is None or audio.info.length <= 0:
        raise ValueError("No readable audio stream")
    tags = audio.tags
    if extension in ("mp3", "wav"):
        fields = [str(tags[key].text[0]) for key in ("TIT2", "TPE1", "TALB")]
        covers = [frame.data for frame in tags.getall("APIC")]
    elif extension == "m4a":
        fields = [str(tags[key][0]) for key in ("©nam", "©ART", "©alb")]
        covers = [bytes(image) for image in tags["covr"]]
    else:
        fields = [str(tags[key][0]) for key in ("title", "artist", "album")]
        if extension == "flac":
            covers = [image.data for image in audio.pictures]
        else:
            covers = [Picture(base64.b64decode(item)).data for item in tags.get("metadata_block_picture", [])]
            covers.extend(base64.b64decode(item) for item in tags.get("coverart", []))
    if fields != [f"测试 {extension.upper()}", "QA", "Lab"]:
        raise ValueError("Title, artist or album did not match the fixture")
    if expected_cover not in covers:
        raise ValueError("The replacement JPEG is missing or differs from the fixture")
    print(f"{extension} OK ({audio.info.length:.3f} s)")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="Directory containing the qaExport=1 outputs")
    directory = parser.parse_args().directory
    cover = (directory / "cover.jpg").read_bytes()
    if not cover.startswith(b"\xff\xd8"):
        parser.error("Invalid JPEG fixture")
    print("Expected JPEG SHA-256", hashlib.sha256(cover).hexdigest())
    failed = False
    for extension in ("mp3", "flac", "m4a", "ogg", "opus", "wav"):
        try:
            verify(directory, extension, cover)
        except Exception as error:
            print(f"{extension} FAILED ({error})")
            failed = True
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())

// Generate a one-segment public SABR protocol fixture using the existing AAC test recording.
import { readFileSync, writeFileSync } from "node:fs";
import { FormatInitializationMetadata, MediaHeader, UMPPartId } from "googlevideo/protos";
import { CompositeBuffer, UmpWriter } from "googlevideo/ump";
const assets = new URL("../../app/src/androidTest/assets/audio/", import.meta.url);
const audio = readFileSync(new URL("qa.m4a", assets));
const videoId = "QaAudio0001";
const formatId = { itag: 140, lastModified: "1", xtags: "" };
const buffer = new CompositeBuffer();
const writer = new UmpWriter(buffer);
writer.write(UMPPartId.FORMAT_INITIALIZATION_METADATA, FormatInitializationMetadata.encode({
    videoId, formatId, mimeType: 'audio/mp4; codecs="mp4a.40.2"',
    endSegmentNum: "1", endTimeTicks: "7000", endTimeTimescale: "1000"
}).finish());
writer.write(UMPPartId.MEDIA_HEADER, MediaHeader.encode({
    videoId, formatId, itag: 140, lmt: "1", headerId: 1, startMs: "0", durationMs: "7000",
    segmentNum: 1, segmentByteRangeStart: "0", segmentLengthBytes: String(audio.length)
}).finish());
writer.write(UMPPartId.MEDIA, Buffer.concat([Buffer.from([1]), audio]));
writer.write(UMPPartId.MEDIA_END, Uint8Array.of(1));
writeFileSync(new URL("qa-audio.ump", assets), Buffer.concat(buffer.chunks));

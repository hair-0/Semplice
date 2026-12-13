// Replay the app's bundled client with the local, generated UMP fixture only.
// Run with Node 22+ from any directory. No live API, CDN or credentials are used.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

const assets = new URL("../../app/src/androidTest/assets/audio/", import.meta.url);
const ump = readFileSync(new URL("qa-audio.ump", assets));
const recording = readFileSync(new URL("qa.m4a", assets));
const config = JSON.stringify({
    videoId: "QaAudio0001",
    serverAbrStreamingUrl: "https://fixture.googlevideo.com/videoplayback",
    videoPlaybackUstreamerConfig: "AA==",
    clientInfo: { clientName: 1, clientVersion: "1.0" },
    itag: 140,
    formats: [{ itag: 140, mimeType: 'audio/mp4; codecs="mp4a.40.2"', bitrate: 128000,
        audioQuality: "AUDIO_QUALITY_MEDIUM", lastModified: "1", audioSampleRate: "44100",
        audioChannels: 2, approxDurationMs: "7000" }]
});

globalThis.window = globalThis;
await import("../../app/src/main/assets/youtube/sabr.js");

for (const chunkSize of [257, 49152]) {
    test(`UMP input split into ${chunkSize} byte blocks reconstructs the exact AAC recording`, async () => {
        const output = [];
        let requests = 0, offset = 0, completed = false, error;
        globalThis.MediaPipe = {
            request(url, payload) {
                assert.equal(new URL(url).hostname, "fixture.googlevideo.com");
                assert.ok(Buffer.from(payload, "base64").length > 0);
                return ++requests === 1 ? 200 : 400;
            },
            readBlock() {
                const block = ump.subarray(offset, offset + chunkSize);
                offset += block.length;
                return block.toString("base64");
            },
            append(chunk) {
                output.push(Buffer.from(chunk, "base64"));
                return true;
            },
            complete() { completed = true; },
            stop(code) { error = code; }
        };
        try {
            await globalThis.downloadAudio(config);
            assert.equal(error, undefined);
            assert.equal(completed, true);
            assert.equal(requests, 1);
            assert.deepEqual(Buffer.concat(output), recording);
        } finally {
            delete globalThis.MediaPipe;
        }
    });
}

import { SabrStream } from "googlevideo/sabr-stream";
import { buildSabrFormat, EnabledTrackTypes } from "googlevideo/utils";

function base64(bytes) {
    let text = "";
    for (let i = 0; i < bytes.length; i += 8192) text += String.fromCharCode(...bytes.subarray(i, i + 8192));
    return btoa(text);
}

async function fetchMedia(url, init) {
    if (init.method !== "POST" || init.signal.aborted) throw Error("Cancelled");
    const status = MediaPipe.request(String(url), base64(new Uint8Array(init.body)));
    if (status < 200 || status >= 300) throw Error("HTTP " + status);
    return new Response(new ReadableStream({
        pull(controller) {
            const chunk = MediaPipe.readBlock();
            if (chunk === "!") { controller.error(Error("Transport interrupted")); return; }
            if (chunk === "") { controller.close(); return; }
            controller.enqueue(Uint8Array.from(atob(chunk), c => c.charCodeAt(0)));
        }
    }), { status, headers: { "Content-Type": "application/vnd.yt-ump" } });
}

function failureCode(error) {
    const message = String(error?.message || error || "");
    if (/protection|attestation|forbidden|restricted/i.test(message)) return "restricted";
    if (/time.?out|stalled|interrupted/i.test(message)) return "stalled";
    if (/format|itag/i.test(message)) return "format";
    if (/sabr error/i.test(message)) return "ump";
    return "protocol";
}

window.downloadAudio = async function (raw) {
    let stream;
    try {
        const config = JSON.parse(raw);
        const formats = config.formats.map(buildSabrFormat);
        stream = new SabrStream({ ...config, formats, fetchFunction: fetchMedia });
        let finished = false;
        stream.on("finish", () => { finished = true; });
        stream.on("error", error => { MediaPipe.stop(failureCode(error)); });
        const result = stream.start({ audioFormat: config.itag, enabledTrackTypes: EnabledTrackTypes.AUDIO_ONLY,
            isPostLiveDvr: false, maxRetries: 1, stallDetectionMs: 20000 });
        const reader = result.audioStream.getReader();
        for (;;) {
            const { value, done } = await reader.read();
            if (done) break;
            for (let i = 0; i < value.length; i += 49152) {
                if (!MediaPipe.append(base64(value.subarray(i, i + 49152)))) throw Error("Write interrupted");
            }
        }
        if (finished) MediaPipe.complete(); else MediaPipe.stop("incomplete");
    } catch (error) { MediaPipe.stop(failureCode(error)); }
    finally { if (stream) await stream.abort(); }
};

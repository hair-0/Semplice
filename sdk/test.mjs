// Run only these checked-in examples. Node's vm is not a security boundary for untrusted plug-ins.
import {readFileSync} from "node:fs";
import {runInNewContext} from "node:vm";
import assert from "node:assert/strict";

let proposed, greeting;
const song = {id:"1", title:"Demo", artist:"Developer", album:"First release", durationMs:245000};
const host = {
  library: {
    list: async ({query}) => !query || song.title.includes(query) ? [song] : [],
    get: async ({id}) => id === song.id ? song : null
  },
  lyrics: {propose: async payload => { proposed = payload; }},
  storage: {get: async () => greeting, set: async ({value}) => { greeting = value; }}
};
async function invoke(file, method, input = {}) {
  let api;
  const src = readFileSync(new URL(file, import.meta.url), "utf8");
  runInNewContext(src, {semplice:host, definePlugin: plugin => {api = plugin;}});
  return api[method]({lang:"en", query:"", selected:[], fields:{}, data:{}, ...input});
}
const hello = "./examples/hello-semplice.js";
const welcome = await invoke(hello, "home");
assert.equal((await invoke(hello, welcome.actions[0].method)).message, "Your plugin is working!");
assert.equal((await invoke(hello, "home", {lang:"zh"})).title, "你好，Semplice");
const library = "./examples/local-music-inspector.js";
const local = await invoke(library, "search", {query:"Demo"});
assert.equal(local.rows[0].title, song.title);
assert.equal((await invoke(library, "details", local.rows[0])).rows[2].subtitle, "4:05");
const lyrics = "./examples/demo-lyrics-provider.js";
const results = await invoke(lyrics, "search", {query:"Sea"});
const preview = await invoke(lyrics, "preview", results.rows[0]);
const choose = await invoke(lyrics, "choose", preview.actions[0]);
assert.equal(proposed, undefined);
await invoke(lyrics, "propose", choose.rows[0]);
assert.equal(proposed.id, song.id);
assert.match(proposed.text, /^\[00:00.00\]/);
await invoke("./template/index.js", "save", {fields:{text:"Hello"}});
assert.equal((await invoke("./template/index.js", "home")).fields[0].value, "Hello");
console.log("All three examples and the ZIP template passed.");

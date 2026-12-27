// SPDX-License-Identifier: GPL-3.0-only
import {test} from "node:test";
import assert from "node:assert/strict";
import {readFileSync,readdirSync} from "node:fs";
import {load,json} from "./load.mjs";

const track={id:"local-1",title:"Waves",artist:"Ada",album:"Dawn",durationMs:45000};
const library={list:async()=>[track],get:async()=>track};
const ai="ai-library",batch="batch-workspace";
const ids=readdirSync(new URL("../extensions/",import.meta.url));
const rows=[{...track,plays:3,durationMs:60000,date:"2026-02-03"}];

test("Each plugin registers independently without the player or network at startup",async()=>{
  assert.deepEqual(ids.slice().sort(),[ai,"ai-statistics",batch,"listening-statistics"]);
  for (const id of ids) {
    const manifest=JSON.parse(readFileSync(new URL("../extensions/"+id+"/manifest.json",import.meta.url)));
    assert.equal(manifest.id,id);
    assert.match(manifest.version,/^\d+\.\d+\.\d+$/);
    assert.equal(manifest.apiVersion,"^1.0.0");
    assert.deepEqual(manifest.dependencies,{});
    for (const lang of ["zh","en"]) {
      const {plugin}=load(id,{library,events:{plugins:async()=>[id]},
        statistics:{listening:async()=>rows,ai:async()=>[]}
      });
      const page=await plugin.home({lang});
      assert.ok(page.title && Array.isArray(page.rows),id);
      for (const row of [...page.rows,...(page.actions||[])]) {
        assert.ok(row.title,id);
        if (row.method) assert.equal(typeof plugin[row.method],"function",id+"."+row.method);
      }
    }
  }
});

const editions=[
  {trackId:44,collectionId:311,country:"GB",trackName:"Waves",artistName:"Ada",collectionName:"Dawn",trackTimeMillis:45000,releaseDate:"2016-06-07",trackNumber:2,artworkUrl100:"https://is1-ssl.mzstatic.com/demo/100x100bb.jpg"},
  {trackId:44,collectionId:322,country:"JP",trackName:"Waves",artistName:"Ada",collectionName:"Dawn",trackTimeMillis:45000,releaseDate:"2026-07-08",trackNumber:5,artworkUrl100:"https://is1-ssl.mzstatic.com/demo/cover.jpg"}
];
const catalogue={request:async r=>r.url.includes("itunes.apple.com")?json({results:editions}):{status:503}};
test("AI selects real catalog editions and cannot invent metadata or artwork",async()=>{
  let response="NONE";
  const {plugin}=load(ai,{library,network:catalogue,ai:{generate:async()=>response}});
  const page=await plugin.catalog({data:{track,task:"metadata"}});
  assert.equal(page.rows.length,2);
  assert.match(page.rows[1].subtitle,/2026/);
  await assert.rejects(plugin.process({task:"metadata",track}),/NO_MATCH/);
  response="C2";
  const result=await plugin.process({task:"metadata",track});
  assert.equal(result.year,2026);
  assert.equal(result.trackNumber,5);
  response="C999";
  await assert.rejects(plugin.process({task:"metadata",track}),/NO_MATCH/);
  response="C1";
  assert.match((await plugin.process({task:"cover",track})).artwork,/600x600bb/);
});
test("Field toggles never overwrite unchecked tags on save",async()=>{
  const edits=[];
  const {plugin}=load(ai,{library:{...library,propose:async x=>edits.push(x)},network:catalogue});
  const options=await plugin.catalog({data:{track,task:"metadata"}});
  const compare=await plugin.compare(options.rows[0]);
  const changed=await plugin.compare(compare.rows.find(row=>row.data.skip.includes("year")));
  assert.equal(edits.length,0);
  await plugin.save(changed.actions[0]);
  assert.equal(edits[0].trackNumber,2);
  assert.equal(edits[0].year,undefined);
});
test("AI translation, formatting and alignment require stable lyric content and monotonic times",async()=>{
  let reply='["一","二"]';
  const {plugin}=load(ai,{library,ai:{generate:async()=>reply,transcribe:async()=>"recording"},lyrics:{get:async()=>"[00:01.00]one\n[00:02.00]two"}});
  const translation=await plugin.process({track,task:"language"});
  assert.match(translation.translation,/\[00:02\.00\]二/);
  await assert.rejects(plugin.process({track,task:"format"}),/WORDS_CHANGED/);
  reply='[1000,2000]';
  assert.match((await plugin.process({track,task:"align"})).text,/\[00:02\.000\]two/);
  reply='[2000,1000]';
  await assert.rejects(plugin.process({track,task:"align"}),/TIMING_MISMATCH/);
});

test("Batch resumes when its provider returns and skips existing covers",async()=>{
  const calls=[],writes=[];
  let providers=[batch,ai];
  const {plugin,values}=load(batch,{library:{...library,get:async()=>({...track,hasCover:true}),propose:async x=>writes.push(x)},
    events:{plugins:async()=>providers,progress:async()=>{},call:async input=>{calls.push(input);return {title:"New"};}}});
  const start=await plugin.start({data:{ids:[track.id],tasks:["cover","metadata"],manual:true}});
  const step=await plugin.run(start.actions[0]);
  assert.equal(calls.length,0);
  providers=[batch];
  const paused=await plugin.run(step.actions[0]);
  assert.match(paused.message,/ai-library/);
  assert.equal(values.get("job").step,1);
  providers.push(ai);
  await plugin.run(step.actions[0]);
  assert.equal(calls[0].input.task,"metadata");
  assert.equal(writes.length,1);
  assert.equal(values.get("job").song,1);
  assert.equal(values.get("job").ok,1);
  assert.equal(values.get("job").skipped,1);
  await assert.rejects(plugin.run(step.actions[0]),/TASK_CHANGED/);
});

test("Calendar statistics preserve silent days and aggregate by stable track ID",async()=>{
  const {context,plugin}=load("listening-statistics",{statistics:{listening:async()=>[...rows,{...rows[0],title:"Renamed"}]}});
  const bars=context.group(rows,"date",7,"plays",new Date(2026,1,5));
  assert.equal(bars.length,7);
  assert.equal(bars[2].plays,3);
  assert.equal(bars[1].plays,0);
  const page=await plugin.home({lang:"en"});
  assert.equal(page.rows.length,1);
  assert.match(page.rows[0].subtitle,/6 plays/);
});
test("AI usage distinguishes unknown cost from zero",async()=>{
  const {plugin}=load("ai-statistics",{statistics:{ai:async()=>[
    {model:"test",task:"cover",calls:1,cost:0,success:true},
    {model:"test",task:"lyrics",calls:1,success:false}]}});
  const page=await plugin.home({lang:"en"});
  assert.match(page.message,/Cost unknown for 1/);
  assert.equal(page.rows[0].bar,1);
  const byTask=await plugin.home({data:{mode:"task"}});
  assert.equal(byTask.rows.length,2);
});
test("Every bridge used by an official script has the corresponding grant and declared endpoint",()=>{
  const domains={
    "ai-library":["musicbrainz.org","itunes.apple.com","lrclib.net","api.deezer.com","cdn-images.dzcdn.net","is1-ssl.mzstatic.com",
      "coverartarchive.org","archive.org","ia800000.us.archive.org"]
  };
  for(const id of ids) {
    const dir=new URL("../extensions/"+id+"/",import.meta.url);
    const spec=JSON.parse(readFileSync(new URL("manifest.json",dir)));
    const source=readFileSync(new URL(spec.entry,dir),"utf8");
    if (id!==ai) assert.deepEqual(spec.domains,[]);
    const allowed=host=>spec.domains.some(rule=>rule.startsWith("*.") ? host.endsWith(rule.slice(1)) : host===rule);
    for(const name of domains[id]||[]) {
      assert.equal(allowed(name),true,id+" missing "+name);
      assert.equal(allowed(name+".invalid"),false);
    }
    for(const m of source.matchAll(/semplice\.(\w+)\.(\w+)\(/g)) {
      const permission=m[1];
      assert.ok(spec.permissions.includes(permission),id+" missing "+permission);
    }
  }
});

test("The assistant resolves only local tracks before proposing a playlist",async()=>{
  const written=[];
  const {plugin}=load(ai,{library:{...library,playlist:async request=>written.push(request)},
    ai:{generate:async()=>JSON.stringify({query:"Waves",playlist:"Study",ids:["untrusted"]})}});
  const page=await plugin.plan({fields:{request:"Study playlist"}});
  assert.equal(written.length,0);
  await plugin.playlist(page.actions[0]);
  assert.equal(written[0].ids.join(","),track.id);
});
test("Batch only advances after a successful review and retries a pending step",async()=>{
  let approved=false;
  const {plugin,values}=load(batch,{library,events:{plugins:async()=>[ai,batch],progress:async()=>{},
    call:async()=>({text:"Approved lyric"})},lyrics:{propose:async()=>{if (!approved) throw Error("Declined");}}});
  const ids=[track.id],tasks=["language"];
  const first=await plugin.start({data:{ids,tasks,manual:true}});
  const retry=await plugin.run(first.actions[0]);
  assert.equal(values.get("job").song,0);
  approved=true;
  await plugin.run(retry.actions[0]);
  assert.equal(values.get("job").ok,1);
});

test("Batch offers the AI steps only when AI library is enabled", async () => {
  const enabled = [batch];
  const {plugin} = load(batch, {library, events: {plugins: async () => enabled}});
  const unavailable = await plugin.home({lang: "zh"});
  assert.match(unavailable.message, /AI 曲库工具/);
  assert.equal(unavailable.actions.length, 0);
  enabled.push(ai);
  const home = await plugin.home({lang: "zh"});
  const editor = await plugin.edit(home.actions.find(a => a.method === "edit"));
  assert.ok(editor.rows.length > 0);
  assert.ok(editor.rows.every(row => row.subtitle === ai));
  assert.ok(editor.rows.some(row => row.data.toggle === "cover"));
});

test("Listening statistics plays a selected track and remembers the cover choice", async () => {
  const played = [];
  const {plugin} = load("listening-statistics", {
    statistics: {listening: async () => rows},
    player: {play: async ({id}) => played.push(id)}
  });
  const page = await plugin.home({lang: "zh"});
  assert.equal(page.rows[0].image, "track:" + track.id);
  await plugin.home(page.actions.find(action => action.data.toggleCovers));
  const updated = await plugin.home({lang: "zh"});
  assert.equal(updated.rows[0].image, undefined);
  await plugin.play(updated.rows[0]);
  assert.deepEqual(played, [track.id]);
});

test("AI statistics validates budget input and requires a separate undo action", async () => {
  const changes = [], undone = [];
  const {plugin} = load("ai-statistics", {statistics: {
    ai: async () => [],
    configure: async request => changes.push(request),
    history: async () => [{id: "edit-1", title: "Waves", detail: "Track title"}],
    undo: async ({id}) => undone.push(id)
  }});
  await assert.rejects(plugin.save({fields: {budget: "-2", prices: "{}"}}), /INVALID/);
  await assert.rejects(plugin.save({fields: {budget: "2", prices: "[]"}}), /INVALID/);
  assert.equal(changes.length, 0);
  await plugin.save({fields: {budget: "2", prices: "{}"}});
  assert.equal(changes[0].budget, 2);
  const history = await plugin.history({lang: "en"});
  const prompt = plugin.confirm(history.rows[0].actions[0]);
  assert.equal(undone.length, 0);
  await plugin.undo(prompt.actions.find(action => action.method === "undo"));
  assert.deepEqual(undone, ["edit-1"]);
});

test("AI starts on the current song and only lists tracks after an explicit choice",async()=>{
  let listed=0;
  const {plugin}=load(ai,{library:{...library,list:async()=>{listed++;return [track];}}});
  const empty=await plugin.home({});
  assert.equal(listed,0);
  assert.equal(empty.rows.length,0);
  assert.equal(empty.actions[0].method,"choose");
  const home=await plugin.home({track});
  assert.equal(home.track.id,track.id);
  assert.equal(home.rows.length,0);
  assert.equal(listed,0);
  assert.equal(home.actions[0].method,"catalog");
  assert.ok(home.toolbar.some(a=>a.method==="prompts"));
  const choices=await plugin.choose(home.track.action);
  assert.equal(listed,1);
  assert.equal(choices.rows[0].title,track.title);
  const modes=await plugin.modes(home.toolbar[0]);
  assert.equal((await plugin.switchMode(modes.rows[1])).track.id,track.id);
});

test("Catalog handles one result, partial or total source failure, no result, and preserves edits",async()=>{
  let response=[],models=0;
  const {plugin}=load(ai,{library,network:{catalog:async({urls})=>{
    assert.ok(urls.length>=1 && urls.length<=3);
    return response;
  }},ai:{generate:async()=>{models++;return "NONE";}}});
  const input={features:{catalog:true},data:{track,task:"metadata"},fields:{title:"Revised",artist:"Editor"}};
  response=[json({results:[editions[0]]}),{error:"address"},{status:429}];
  const single=await plugin.catalog(input);
  assert.ok(single.actions.some(a=>a.method==="save"));
  assert.ok(single.rows.every(r=>!r.image));
  assert.match(single.message,/部分来源/);
  response=[{error:"address"},{error:"dns"},{error:"timeout"}];
  const failure=await plugin.catalog(input);
  assert.match(failure.message,/代理或 DNS/);
  assert.match(failure.message,/超时/);
  assert.equal(failure.fields[0].value,"Revised");
  assert.equal(failure.fields[1].value,"Editor");
  assert.equal(failure.rows.length,0);
  response=[json({results:[]}),{error:"connection"},{status:500}];
  const partial=await plugin.catalog(input);
  assert.match(partial.message,/部分来源/);
  assert.doesNotMatch(partial.message,/未找到匹配/);
  response=[json({results:[]}),json({recordings:[]}),json({data:[]})];
  const none=await plugin.catalog(input);
  assert.match(none.message,/未找到匹配/);
  assert.equal(models,0);
  response=[json({results:[...editions,...editions]}),json({recordings:[]}),json({data:[]})];
  const many=await plugin.catalog(input);
  assert.equal(many.rows.length,2);
  const uncertain=await plugin.recommend(many.actions[0]);
  assert.equal(uncertain.rows,undefined);
  assert.equal(models,1);
});

test("Catalog uses a second title, rejects malformed sources and ranks the studio recording first",async()=>{
  const requests=[];
  const {plugin}=load(ai,{library,network:{catalog:async({urls})=>{
    requests.push(urls);
    return requests.length===1?[json({results:[]}),{status:200,body:"<html>"},json({data:[]})]:
      [json({results:[{...editions[0],trackName:"Waves (Live)",trackId:2},...editions]}),json({data:[]})];
  }}});
  const m=await plugin.catalog({features:{catalog:true,alternateTitle:"Waves"},data:{track:{...track,title:"海浪"},task:"metadata"}});
  assert.equal(requests.length,2);
  assert.match(requests[1][0],/term=Waves/);
  assert.equal(m.rows[0].title,"Waves");
  assert.match(m.message,/返回数据异常/);
});

test("Dashboards expose active filters, trends, shares, calendar, and separate unknown fees",async()=>{
  for (const id of ["listening-statistics","ai-statistics"]) {
    const listening=id==="listening-statistics";
    const item={label:"2026-01-01",id:track.id,durationMs:65000,plays:2,calls:2,failures:1,tokens:43,cost:0,unknown:1};
    const {plugin}=load(id,{statistics:{summary:async q=>{
      assert.equal(q.kind,listening?"listening":"ai");
      return {total:item,tracks:1,rows:[item],shares:[item],other:3,timeline:[item],calendar:[item],more:true};
    }}});
    const features={statsSummary:true};
    const page=await plugin.home({features});
    assert.equal(page.charts.length,3);
    assert.equal(page.charts[1].points.length,2);
    assert.equal(page.charts[2].kind,"calendar");
    assert.equal(page.toolbar.filter(a=>a.selected).length,2);
    assert.ok(page.actions.some(a=>a.data?.offset===50));
    assert.ok(page.charts[1].controls.some(a=>a.group==="dimension" && a.selected));
    if (listening) {
      assert.equal(page.rows[0].method,"play");
      assert.equal(page.metrics[2].value,"1");
    } else {
      assert.match(page.message,/费用未知/);
      assert.equal(page.metrics[1].value,"50.0%");
      const cost=await plugin.home({features,data:{metric:"cost"}});
      assert.equal(cost.charts[0].points[0].unknown,true);
    }
  }
});

test("Track picker keeps the selected workflow through search, pagination and clearing a search",async()=>{
  const seen=[];
  const {plugin}=load(ai,{library:{...library,list:async args=>{
    seen.push(args);
    return Array.from({length:41},(_,n)=>({...track,id:"local-"+(n+args.offset)}));
  }}});
  const page=await plugin.choose({data:{task:"cover"}});
  assert.equal(page.rows.length,40);
  const search=await plugin.search({query:"River",data:page.searchData});
  assert.equal(search.queryValue,"River");
  assert.equal(search.rows[0].data.task,"cover");
  const next=await plugin.choose(search.actions[0]);
  assert.equal(seen.at(-1).offset,40);
  const previous=await plugin.choose(next.actions[0]);
  assert.equal(previous.rows[0].data.task,"cover");
  assert.equal(seen.at(-1).query,"River");
  assert.equal(seen.at(-1).offset,0);
  const cleared=await plugin.search({query:"",data:next.searchData});
  assert.equal(cleared.rows[0].data.task,"cover");
  assert.equal(seen.at(-1).query,"");
});

test("Catalog tolerates pasted line breaks and a split surrogate in a long search term",async()=>{
  const queries=[];
  const {plugin}=load(ai,{library,network:{catalog:async({urls})=>{
    queries.push(...urls);
    return [json({results:[]}),json({recordings:[]}),json({data:[]})];
  }}});
  await plugin.catalog({features:{catalog:true},data:{track,task:"metadata"},
    fields:{title:"a".repeat(319)+"🎵",artist:"b\r\nc"}});
  assert.ok(queries.length>=3);
  assert.ok(queries.every(url=>!/%0[AD]/i.test(url)));
});

test("A malformed release does not hide usable entries from the same source",async()=>{
  const recording="c94f4b6d-a135-4808-b598-e85ae8c3c9c0";
  const {plugin}=load(ai,{library,network:{catalog:async({urls})=>{
    assert.doesNotMatch(urls[0],/unknown/i);
    return [
      json({results:[null,{trackId:33,trackName:"Waves",artistName:"Ada",releaseDate:2014,
        trackNumber:1.5,trackTimeMillis:"Infinity",artworkUrl100:{}},editions[1]]}),
      json({recordings:[null,{id:recording,title:"Waves","artist-credit":[null,{name:"Ada"}],
        releases:[null,{title:"Edition",media:[null,{tracks:[null]}],date:2010}]}]}),
      json({data:[{title:[],id:54},null]})
    ];
  }}});
  const result=await plugin.catalog({features:{catalog:true},data:{task:"metadata",track},
    fields:{artist:"<unknown>",title:"Waves"}});
  assert.equal(result.rows.length,3);
  const invalid=result.rows.find(r=>r.data.item.recording===33).data.item;
  assert.equal(invalid.durationMs,0);
  assert.equal(invalid.trackNumber,undefined);
  assert.equal(invalid.artwork,undefined);
  assert.equal(result.rows.find(r=>r.data.item.recording===recording).data.item.album,"Edition");
});

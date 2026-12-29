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
  assert.deepEqual(ids.slice().sort(),[ai,"ai-statistics",batch,"library-health","listening-statistics"]);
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
  const changed=await plugin.compare(compare.rows.find(row=>row.data.skip.length===1 && row.data.skip.includes("year")));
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

test("The assistant ignores legacy playlist instructions and returns only local tracks",async()=>{
  const written=[];
  const {plugin}=load(ai,{library:{...library,playlist:async request=>written.push(request)},
    ai:{generate:async()=>JSON.stringify({query:"Waves",playlist:"Study",ids:["untrusted"]})}});
  const page=await plugin.plan({fields:{request:"Study playlist"}});
  assert.equal(written.length,0);
  assert.equal(plugin.playlist,undefined);
  assert.equal(page.actions.length,0);
  assert.equal(page.rows[0].data.track.id,track.id);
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
  assert.equal(editor.rows[0].checkState,"all");
  assert.ok(editor.rows.slice(1).every(row => row.subtitle === ai));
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
test("Health checks are read-only and paginate without exposing file paths",async()=>{
  const calls=[];
  const {plugin}=load("library-health",{library:{health:async request=>{
    calls.push(request);
    return {status:"done",total:101,done:101,counts:{same:2,cover:63},
      items:[{...track,available:true,size:1058502,sizeLabel:"1,1 MB",quality:"256 kbps"}],more:true};
  }}});
  const page=await plugin.home({features:{health:true}});
  assert.equal(page.rows.length,2);
  const same=await plugin.show(page.rows.find(r=>r.data.category==="same"));
  assert.equal(same.rows[0].selectable,undefined);
  assert.ok(same.rows[0].subtitle.includes("1,1 MB"));
  const missing=await plugin.show(page.rows.find(r=>r.data.category==="cover"));
  assert.equal(missing.rows[0].selectable,track.id);
  assert.equal(missing.actions.at(-1).data.offset,50);
  assert.equal(calls.length,3);
});
test("Assistant filters before limiting and resumes a host scan past empty pages",async()=>{
  const seen=[];
  const {plugin}=load(ai,{library:{filterMissing:async ({offset,limit})=>{
    seen.push([offset,limit]);return {offset:offset+100,total:200,items:offset?[track]:[]};
  }},ai:{generate:async()=>JSON.stringify({query:"",missing:"lyrics",limit:1})}});
  const result=await plugin.plan({fields:{request:"missing"},features:{filterMissing:true}});
  assert.equal(result.rows[0].title,track.title);
  assert.deepEqual(seen,[[0,1],[100,1]]);
});
test("Uncertain editions keep warnings, start selected and allow one-tap clear or manual choice",async()=>{
  const {plugin}=load(ai,{library});
  const page=await plugin.compare({data:{track,task:"metadata",item:{title:"Waves (Live)",artist:"Different",durationMs:200000}}});
  assert.match(page.message,/艺人不同/);
  assert.match(page.message,/录音版本不同/);
  assert.equal(page.actions.length,2);
  assert.equal(page.rows[0].checkState,"all");
  const empty=await plugin.compare(page.rows[0]);
  assert.equal(empty.actions.length,0);
  assert.equal(empty.rows[0].checkState,"none");
  const checked=await plugin.compare(empty.rows[1]);
  assert.equal(checked.rows[0].checkState,"some");
  assert.equal(checked.actions[0].data.title,"Waves (Live)");
  assert.equal(checked.actions[0].data.artist,undefined);
});
test("Progressive search publishes early results and retries only the failed source",async()=>{
  const pages=[], requests=[];
  const replies=[{index:0,result:json({results:editions})},{index:2,result:{status:429}},
    {index:1,result:json({recordings:[]})},{index:0,result:json({data:[]})}];
  const {plugin}=load(ai,{library,network:{catalogNext:async a=>{if(a.urls)requests.push(a.urls);return replies.shift();},
    preview:async p=>pages.push(p)}});
  const features={progressive:true,catalog:true};
  const page=await plugin.catalog({features,data:{track,task:"metadata"}});
  assert.equal(pages[0].rows.length,2);
  const next=await plugin.catalog({...page.actions.find(a=>a.data.source==="Deezer"),features});
  assert.equal(requests[0].length,3);assert.equal(requests[1].length,1);
  assert.match(requests[1][0],/^https:\/\/api.deezer.com/);
  assert.equal(next.rows.length,2);
  const merge=plugin.merge(next.actions.find(a=>a.method==="merge"));
  assert.equal(merge.actions.length,2);
  const empty=plugin.merge(merge.rows[0]);
  assert.equal(empty.actions.length,0);
  const selected=plugin.merge(empty.rows.find(r=>r.title.includes("年份")));
  assert.equal(selected.actions[0].data.year,2016);
  assert.equal(selected.actions[0].data.artwork,undefined);
});
function batchJournal() {
  const records=new Map(),steps=new Map(),writes=[],calls=[];
  let result={title:"Revised"};
  const task=async({op,job,id,ordinal,state,title})=>{
    if(op==="create") {
      const batch="batch"+records.size;
      records.set(batch,{job:structuredClone(job),state:"waiting",title});
      return batch;
    }
    if(op==="list") return Array.from(records,([id,r])=>({id,state:r.state,title:r.title,
      done:r.job.ok+r.job.skipped,total:r.job.ids.length*r.job.tasks.length,updated:0}));
    const record=records.get(id),key=id+":"+ordinal;
    if(op==="load")return record && {...structuredClone(record.job),batch:id};
    if(op==="save") {record.job=structuredClone(job);record.state=state;return true;}
    if(op==="status") return steps.get(key)||"";
    if(op==="skip" || op==="fail") {
      if (op==="skip" || steps.get(key)!=="partial") steps.set(key,op==="skip"?"skipped":"failed");
      return true;
    }
    if(op==="delete") return records.delete(id);
    if(op==="undo") return {count:1,conflicts:2,missing:3};
    throw Error("Unexpected "+op);
  };
  let previews=0;
  const services={library:{...library,get:async({preview})=>preview?{...track,previewId:"ref"+(++previews)}:track,propose:async input=>{
    writes.push(input);
    steps.set(input.batch+":"+input.ordinal,"done");
  }},lyrics:{propose:async input=>{
    writes.push(input);
    steps.set(input.batch+":"+input.ordinal,input.mirrorCurrent?"done":"partial");
    return input.mirrorCurrent?{location:"app+sidecar"}:{location:"app",sidecarIssue:"ACCESS"};
  }},events:{plugins:async()=>[batch,ai],progress:async()=>{},task,call:async input=>{calls.push(input);return result;}}};
  const {plugin,values}=load(batch,services);
  const call=(method,data)=>plugin[method]({features:{tasks:true},data});
  const start=()=>call("start",{ids:["1","2"],tasks:["metadata"],manual:true});
  return {call,start,values,records,steps,writes,calls,setResult:r=>{result=r;}};
}

test("Batch resume reconciles a committed write without repeating the provider or write",async()=>{
  const {call,start,records,steps,writes,calls}=batchJournal();
  const stale=(await start()).actions[0];
  steps.set("batch0:0","done");
  const next=await call("review");
  assert.equal(next.actions[0].data.id,"2");
  await assert.rejects(call("run",stale.data),/TASK_CHANGED/);
  await call("run",next.actions[0].data);
  assert.equal(calls.length,1);
  assert.equal(writes.length,1);
  assert.equal(writes[0].ordinal,1);
  assert.equal(writes[0].writeBack,false);
  assert.equal(records.get("batch0").state,"done");
  assert.equal(records.get("batch0").job.ok,2);
});

test("Uncertain writes require checking and cannot silently run twice",async()=>{
  const {call,start,steps,calls,records,values}=batchJournal();
  const first=await start();
  steps.set("batch0:0","writing");
  const pending=await call("run",first.actions[0].data);
  assert.match(pending.message,/中断/);
  assert.equal(calls.length,0);
  assert.equal(pending.actions.some(x=>x.method==="run"),false);
  await call("skip",pending.actions[0].data);
  await call("pause",{batch:"batch0"});
  assert.equal(records.get("batch0").state,"paused");
  assert.equal(values.get("job"),null);
  const next=await call("resume",{id:"batch0"});
  assert.equal(next.actions[0].data.id,"2");
  assert.equal(steps.get("batch0:0"),"skipped");
});

test("Batch keeps low confidence matches for explicit review and reports incomplete undo",async()=>{
  const {call,start,records,writes,setResult,calls}=batchJournal();
  const first=await start();
  setResult({error:"version",review:{title:"Other",artist:"Other artist",writeBack:true}});
  const page=await call("run",first.actions[0].data);
  assert.equal(records.get("batch0").state,"failed");
  assert.equal(writes.length,0);
  await call("run",page.actions.find(x=>x.data.candidate).data);
  assert.equal(writes[0].title,"Other");
  assert.equal(writes[0].previewId,"ref1");
  assert.equal(calls[0].input.track.previewId,undefined);
  assert.equal(writes[0].writeBack,false);
  assert.equal(calls.length,1);
  assert.match((await call("undo",{id:"batch0"})).message,/已撤销 1 · 冲突 2 · 无记录 3/);
});
test("Calendar reports keep the selected period, expose drilldown and never share raw tracks",async()=>{
  const args=[];
  const item={label:"2024-02-29",id:"local",plays:3,durationMs:5000,calls:5,tokens:32,cost:1.5,unknown:0,failures:1};
  const report={from:"2024-02-29",to:"2024-02-29",today:"2024-03-01",total:item,tracks:1,hourly:true,activeDays:1,streak:1,
    previous:{total:{...item,plays:1}},yearAgo:{total:{...item,plays:0}},hours:Array(24).fill(0),issues:[{name:"NETWORK",count:1}],
    rows:[item],shares:[item],timeline:[item],calendar:[item],spent:9,budget:10};
  const services={statistics:{summary:async a=>{args.push(a);return report;}}};
  for (const id of ["listening-statistics","ai-statistics"]) {
    const {plugin}=load(id,services);
    const page=await plugin.home({features:{reports:true,statsSummary:true,reportPlaylist:true},
      data:{period:"custom",from:report.from,to:report.to,by:"plays"}});
    assert.equal(args.at(-1).from,report.from);
    assert.equal(page.toolbar.find(x=>x.method==="pickPeriod").selected,true);
    assert.equal(page.toolbar.find(x=>x.group==="metric").data.period,"custom");
    assert.equal(page.charts[0].drill,true);
    assert.ok(page.toolbar.some(x=>x.method==="shareReport" && !x.data));
    if(id==="listening-statistics") {
      assert.equal(page.charts.length,4);
      assert.equal(page.metrics[3].value,"+200.0%");
      assert.equal(page.metrics[4].value,"–");
      assert.equal(page.actions.some(x=>x.method==="playlist"),false);
      assert.equal(plugin.playlist,undefined);
    } else {
      assert.match(page.message,/90%/);
      assert.ok(page.rows.some(x=>x.title.includes("网络")));
    }
  }
});

test("Rate form preserves other models, distinguishes unknown from zero and validates before save",async()=>{
  let saved;
  const prices={"A / old":{input:2},"B / current":{input:3,output:4}};
  const {plugin}=load("ai-statistics",{statistics:{configure:async input=>{
    if ("prices" in input) saved=input;
    return {prices:JSON.stringify(prices),budget:10,models:["B / current"]};
  },ai:async()=>[]}});
  const page=await plugin.settings({});
  assert.equal(page.fields.find(x=>x.key==="input").value,"3");
  const fields={model:"B / current",budget:50,input:"0",output:"",audioMinute:".05"};
  await plugin.save({fields});
  assert.deepEqual(JSON.parse(saved.prices),{"A / old":{input:2},"B / current":{input:0,audioMinute:.05}});
  await assert.rejects(plugin.save({fields:{...fields,input:-1}}),/INVALID/);
  await assert.rejects(plugin.save({fields:{...fields,audioMinute:"NaN"}}),/INVALID/);
  await assert.rejects(plugin.save({fields:{budget:1,prices:'{"me":{"unexpected":0}}'}}),/INVALID/);
});
test("Tied candidates retain source order across slow and fast responses",async()=>{
  const responses=[
    json({results:[{trackId:12,trackName:"Waves",artistName:"Ada",collectionName:"First"}]}),
    json({recordings:[]}),
    json({data:[{id:77,title:"Waves",artist:{name:"Ada"},album:{title:"Second"}}]})
  ];
  for (const order of [[2,0,1],[0,1,2],[1,2,0]]) {
    const {plugin}=load(ai,{library,network:{catalogNext:async()=>{
      const index=order.shift();
      return {index,result:responses[index]};
    },preview:async()=>{}}});
    const page=await plugin.catalog({features:{catalog:true,progressive:true},data:{track,task:"metadata"}});
    assert.deepEqual(Array.from(page.rows,r=>r.data.item.source),["Apple Music","Deezer"]);
  }
});
test("Health interruptions keep a resumable checkpoint and a changed library asks for an incremental scan",async()=>{
  let status="failed";
  const {plugin}=load("library-health",{library:{health:async()=>({status,total:10,done:6,counts:{}})}});
  const ask=()=>plugin.home({features:{health:true}});
  const failure=await ask();
  assert.match(failure.message,/中断/);
  assert.equal(failure.toolbar[0].data.operation,"resume");
  status="access";
  assert.match((await ask()).message,/权限/);
  status="done";
  const added=await ask();
  assert.match(added.message,/增量/);
  assert.equal(added.toolbar[0].data.operation,"start");
});
test("Health shows a distinct count and only opens comparisons for scanned matches",async()=>{
  const sample={status:"idle",total:0,done:0,counts:{},items:[]};
  const {plugin}=load("library-health",{library:{health:async()=>sample}});
  const home=()=>plugin.home({lang:"zh",features:{health:true}});
  assert.equal((await home()).toolbar.length,0);
  sample.total=16;
  const intro=await home();
  assert.equal(intro.rows.length,3);
  assert.equal(intro.metrics.at(-1).value,"—");
  Object.assign(sample,{status:"done",done:16,report:"8905900021208004135",flagged:4,
    counts:{same:3,similar:2,lyrics:3},items:[{...track,available:true}]});
  const results=await home();
  assert.equal(results.metrics.at(-1).value,"4");
  for (const group of results.rows) {
    const item=(await plugin.show(group)).rows[0];
    if (group.data.category==="lyrics") {
      assert.equal(item.method,undefined);
      assert.equal(item.selectable,track.id);
    } else {
      assert.equal(item.method,"compareCopies");
      assert.equal(item.data.report,sample.report);
      assert.equal(item.data.id,track.id);
      assert.equal(item.selectable,undefined);
    }
  }
});
test("A conflicting performer triggers a second query without repeating failed sources",async()=>{
  const calls=[];
  const unrelated={...editions[0],artistName:"Another",trackId:19};
  const {plugin}=load(ai,{library,network:{catalog:async({urls})=>{
    calls.push(urls);
    return calls.length===1?[json({results:[unrelated]}),{status:429},json({data:[]})]:
      [json({results:[editions[0]]}),json({data:[]})];
  }}});
  const page=await plugin.catalog({features:{catalog:true},data:{track,task:"metadata"}});
  assert.equal(calls.length,2);
  assert.equal(calls[1].length,2);
  assert.ok(calls[1].every(url=>!url.includes("musicbrainz.org")&&!calls[0].includes(url)));
  assert.equal(page.rows[0].data.item.artist,"Ada");
  assert.match(page.rows[1].subtitle,/艺人不同/);
  assert.ok(page.actions.some(a=>a.data.source==="MusicBrainz"));
});

test("Chinese variants compare against the original fields, independent of manual search text",async()=>{
  const variants={catalog:true,originalTitle:"音樂",alternateTitle:"音乐",originalArtist:"樂隊",alternateArtist:"乐队"};
  const song={...track,title:"音樂",artist:"樂隊"};
  const entry={...editions[0],trackName:"音乐",artistName:"乐队"};
  let runs=0;
  const {plugin}=load(ai,{library,network:{catalog:async({urls})=>{
    runs++;
    return [json({results:[entry]}),json({recordings:[]}),json({data:[]})];
  }}});
  const page=await plugin.catalog({features:variants,data:{track:song,task:"metadata"}});
  assert.match(page.message,/高度匹配/);
  assert.equal(runs,1);
  const manual=await plugin.catalog({features:variants,data:{track,task:"metadata"},
    fields:{title:"音樂",artist:"樂隊"}});
  assert.match(manual.message,/歌名不同/);
  assert.equal(manual.rows[0].checkState,"all");
});

test("Track numbers and short recordings never make a doubtful result look certain",async()=>{
  const requests=[];
  const {plugin}=load(ai,{library,network:{catalog:async({urls})=>{
    requests.push(...urls);
    return [json({results:[editions[0]]}),json({recordings:[]}),json({data:[]})];
  }}});
  const page=await plugin.catalog({features:{catalog:true},
    data:{task:"metadata",track:{...track,title:"01 - Ada - Waves.flac",artist:"<unknown>"}}});
  assert.match(decodeURIComponent(requests[0]),/term=Ada Waves&/);
  assert.match(page.message,/高度匹配/);
  const mismatch=await plugin.compare({data:{task:"metadata",track:{...track,durationMs:9000},
    item:{title:"Waves",artist:"Ada",album:"Second",durationMs:19000}}});
  assert.match(mismatch.message,/请手动核对/);
  assert.equal(mismatch.rows[0].checkState,"all");
  const weak=await plugin.compare({data:{task:"metadata",track:{id:"a",title:"Waves"},
    item:{title:"Waves",artist:"Other",album:"Second"}}});
  assert.equal(weak.rows[0].checkState,"all");
});

test("Unchanged fallback URLs are not sent again for an empty catalogue",async()=>{
  const all=[];
  const {plugin}=load(ai,{library,network:{catalog:async({urls})=>{
    all.push(...urls);
    return urls.map(url=>json(url.includes("deezer")?{data:[]}:url.includes("musicbrainz")?{recordings:[]}:{results:[]}));
  }}});
  await plugin.catalog({features:{catalog:true},data:{task:"metadata",track:{...track,artist:""}}});
  assert.equal(all.length,4);
  assert.equal(new Set(all).size,all.length);
});
test("A comparison, a merged edition and a lyric preview keep the original host review",async()=>{
  const writes=[];
  const {plugin}=load(ai,{
    library:{...library,get:async({preview})=>({...track,previewId:"opaque-"+preview}),propose:async x=>writes.push(x)},
    lyrics:{propose:async x=>writes.push(x)},ai:{transcribe:async()=>"test line"},network:catalogue
  });
  const prepare=task=>plugin.prepare({data:{task,track}});
  const versions=await plugin.catalog((await prepare("metadata")).actions[0]);
  const compare=await plugin.compare(versions.rows[0]);
  await plugin.save(compare.actions[0]);
  assert.equal(writes[0].previewId,"opaque-artwork");
  const combined=plugin.merge(versions.actions.find(a=>a.method==="merge"));
  assert.equal(combined.rows[0].checkState,"all");
  const cleared=plugin.merge(combined.rows[0]);
  const changed=plugin.merge(cleared.rows.find(r=>r.title.includes("年份")));
  await plugin.save(changed.actions[1]);
  assert.equal(writes[1].previewId,"opaque-artwork");
  assert.equal(writes[1].writeBack,true);
  assert.equal(writes[1].title,undefined);
  const text=await plugin.run((await prepare("transcribe")).actions[0]);
  const done=await plugin.save(text.actions[0]);
  assert.equal(done.saved,true);
  assert.equal(done.actions[0].method,"prepare");
  assert.equal(done.actions[0].data.task,"transcribe");
  assert.equal(done.actions[1].method,"choose");
  assert.equal(done.actions.some(row=>row.method==="save"),false);
  assert.equal(writes[2].mode,undefined);
  assert.equal(writes[2].previewId,"opaque-lyrics");
  assert.equal(writes[2].text,"test line");
});
test("Translating a lyric preview sends only original rows and saves the result against the same review",async()=>{
  const sent=[],saved=[];
  const {plugin}=load(ai,{
    library:{...library,get:async({preview})=>({...track,previewId:"review-"+preview})},
    lyrics:{
      get:async ({format})=>{assert.equal(format,"sourceRows");return ["row A","row B"];},
      propose:async data=>{saved.push(data);return true;}
    },
    ai:{generate:async({prompt})=>{sent.push(prompt);return '["uno","dos"]';}}
  });
  const start=await plugin.prepare({data:{track,task:"language"}});
  const result=await plugin.run({...start.actions[0],features:{lyricRows:true},fields:{target:"es"}});
  assert.match(sent[0],/"lines":\["row A","row B"\]/);
  assert.doesNotMatch(sent[0],/review-lyrics|semplicevocals/);
  assert.equal(result.rows.map(x=>x.title).join("/"),"row A/uno/row B/dos");
  await plugin.save(result.actions[0]);
  assert.equal(saved[0].previewId,"review-lyrics");
  assert.equal(saved[0].translations.join("/"),"uno/dos");
  assert.equal(saved[0].text,undefined);
});
test("Batch translation uses the review from the batch, never an ID returned by its provider",async()=>{
  const writes=[];
  const {plugin}=load(batch,{
    library:{...library,get:async({preview})=>({...track,previewId:preview?"owned":undefined})},
    events:{plugins:async()=>[ai,batch],progress:async()=>{},call:async()=>({translations:["uno"],previewId:"other"})},
    lyrics:{propose:async input=>writes.push(input)}
  });
  const start=await plugin.start({data:{ids:[track.id],tasks:["language"],manual:true}});
  await plugin.run(start.actions[0]);
  assert.equal(writes[0].previewId,"owned");
  assert.equal(writes[0].translations[0],"uno");
  assert.equal(writes[0].text,undefined);
});
test("A failed provider call never copies private exception details into a batch review",async()=>{
  const {plugin}=load(batch,{library,events:{plugins:async()=>[ai,batch],progress:async()=>{},
    call:async()=>{throw Error("content://example.private/secret");}}});
  const start=await plugin.start({data:{ids:[track.id],tasks:["metadata"],manual:true}});
  const page=await plugin.run(start.actions[0]);
  assert.doesNotMatch(page.message,/secret|content:\/\//);
  assert.match(page.message,/重新预览/);
});
test("Library health offers folder management only where the user can act on file access",async()=>{
  let total=0;
  const {plugin}=load("library-health",{library:{health:async({category})=>category?
    {items:[],more:false,report:"41"}:{status:"idle",total,done:0,counts:{}}}});
  const features={health:true};
  assert.equal((await plugin.home({features})).showFolders,true);
  total=1;
  assert.equal((await plugin.home({features})).showFolders,false);
  for(const category of ["access","offline","lost","unreadable","unindexed","similar","same","lyrics"]) {
    const page=await plugin.show({features,data:{category}});
    assert.equal(page.showFolders,!["same","similar","lyrics"].includes(category));
  }
});
test("A remembered lyrics mode keeps the selected song without requesting lyrics before access",async()=>{
  const reads=[];
  const {plugin,values}=load(ai,{library:{get:async params=>{
    reads.push(params);
    return track;
  }}});
  values.set("mode","language");
  const features={editPreviews:true,lyricRows:false};
  const blocked=await plugin.home({track,features});
  assert.equal(blocked.track.id,track.id);
  assert.equal(blocked.lyricAccessTask,"language");
  assert.match(blocked.message,/歌词权限/);
  assert.equal(blocked.actions.length,0);
  assert.equal(reads[0].preview,undefined);
  const other=await plugin.switchMode({features,data:{task:"metadata",track}});
  assert.equal(other.actions[0].method,"catalog");
  assert.equal(reads.at(-1).preview,"artwork");
  const granted=await plugin.prepare({features:{...features,lyricRows:true},data:{task:"language",track}});
  assert.equal(granted.track.id,track.id);
  assert.equal(granted.actions[0].method,"run");
  assert.equal(reads.at(-1).preview,"lyrics");
});

test("Outdated library mode lists remain complete, ordered and selectable",async()=>{
  const {plugin,values}=load(ai);
  const context={data:{task:"metadata",track}};
  const original=await plugin.modes(context);
  for (const order of [{},["language","language","old",null],[]]) {
    values.set("order",order);
    const items=(await plugin.modes(context)).rows.map(r=>r.data.task);
    assert.equal(new Set(items).size,original.rows.length);
    assert.equal(items.length,original.rows.length);
    if(order.length) assert.equal(items[0],"language");
  }
  const dead=load(ai,{library:{get:async()=>{throw Error("private file path");}}});
  const page=await dead.plugin.home({track});
  assert.match(page.message,/暂时无法读取/);
  assert.equal(page.actions[0].method,"choose");
  assert.doesNotMatch(JSON.stringify(page),/private file path/);
});
test("Empty results and corrupt catalog rows produce different guidance without losing a healthy provider",async()=>{
  let response=[json({results:[{trackId:1,trackName:"   "},null]}),json({recordings:[{title:"No ID"}]}),json({error:{code:17},data:[]})];
  const {plugin}=load(ai,{library,network:{catalog:async()=>response}});
  const input={features:{catalog:true},data:{track,task:"metadata"}};
  const failed=await plugin.catalog(input);
  assert.match(failed.message,/未完成检索/);
  assert.match(failed.message,/返回数据异常/);
  assert.doesNotMatch(failed.message,/未找到匹配/);
  assert.deepEqual(Array.from(failed.actions.filter(a=>a.data.source),a=>a.data.source),["Apple Music","MusicBrainz","Deezer"]);
  response[0]={status:200,body:"\uFEFF"+JSON.stringify({results:[null,editions[0]]})};
  const partial=await plugin.catalog(input);
  assert.match(partial.message,/部分来源/);
  assert.ok(partial.actions.some(a=>a.method==="save"));
  assert.equal(partial.actions.filter(a=>a.data.source).length,2);
  assert.ok(partial.actions.every(a=>a.data.source!=="Apple Music"));
});

test("Lyric search ignores instrumental releases and never treats structured or blank values as lyrics",async()=>{
  const row={id:17,trackName:track.title,artistName:track.artist,albumName:track.album};
  let response=[{...row,instrumental:true}];
  let detail;
  const {plugin}=load(ai,{library,network:{catalog:async({urls})=>[json(urls[0].includes("/api/get/")?detail:response)]}});
  const input={features:{catalog:true},data:{track,task:"search"}};
  const empty=await plugin.catalog(input);
  assert.match(empty.message,/未找到匹配/);
  response=[{...row,syncedLyrics:{text:"invalid"},plainLyrics:"  "}];
  assert.match((await plugin.catalog(input)).message,/返回数据异常/);
  response=[{...row,syncedLyrics:[],plainLyrics:"fixture"}];
  detail=response[0];
  const page=await plugin.catalog(input);
  assert.equal(page.actions[0].data.text,"fixture");
  detail={...row,syncedLyrics:{},plainLyrics:17};
  await assert.rejects(plugin.catalog(input),/CHANGED/);
  detail={...row,id:18,plainLyrics:"another fixture"};
  await assert.rejects(plugin.catalog(input),/CHANGED/);
});

test("The save default can be overridden without writing or changing lyric destinations",async()=>{
  let saved;
  const {plugin}=load(ai,{library:{...library,propose:async a=>{saved=a;}}});
  const features={defaultTagWrite:true};
  const item={title:"New",album:"Album",artwork:"https://example.invalid/a"};
  for(const task of ["metadata","cover"]) {
    saved=null;
    const page=await plugin.compare({features,data:{track,task,item}});
    assert.equal(page.actions[0].data.writeBack,true);
    assert.equal(saved,null);
    await plugin.save(page.actions[1]);
    assert.equal(!!saved.writeBack,false);
  }
  const workspace=load(batch,{events:{plugins:async()=>[batch,ai]}}).plugin;
  const input={features:{...features,tasks:true},selected:[track.id],data:{tasks:["metadata","cover","language"]}};
  const review=await workspace.prepare(input);
  assert.equal(review.actions[0].data.writeBack,true);
  assert.equal(review.actions[0].data.sidecar,false);
  const appOnly=await workspace.prepare({...input,data:review.toolbar[0].data});
  assert.equal(appOnly.actions[0].data.writeBack,false);
  const sidecar=await workspace.prepare({...input,data:appOnly.toolbar[3].data});
  assert.equal(sidecar.actions[0].data.writeBack,false);
  assert.equal(sidecar.actions[0].data.sidecar,true);
});
test("Batch defaults to available steps, preserves saved recipes and does not advance rejected writes",async()=>{
  const {plugin,values}=load(batch,{events:{plugins:async()=>[ai],progress:async()=>{},call:async()=>({title:"New"})},
    library:{...library,propose:async()=>false}});
  const home=await plugin.home({});
  const recipe=await plugin.edit(home.actions.find(a=>a.method==="edit"));
  assert.equal(recipe.rows[0].checkState,"all");
  const empty=await plugin.edit(recipe.rows[0]);
  assert.equal(empty.rows[0].checkState,"none");
  const single=await plugin.edit(empty.rows[1]);
  assert.equal(single.rows[0].checkState,"some");
  const customized=await plugin.recipe(single.actions[0]);
  assert.deepEqual([...customized.actions.find(a=>a.method==="edit").data.tasks],["metadata"]);
  const start=await plugin.start({data:{ids:[track.id],tasks:["metadata"],manual:true}});
  await plugin.run(start.actions[0]);
  assert.equal(values.get("job").song,0);
  assert.equal(values.get("job").ok,0);
});

test("Cover lookup keeps the selected album and skips confirmed missing fronts", async () => {
  const id="01234567-89ab-4cde-8123-123456789012";
  const same="https://e-cdns-images.dzcdn.net/images/cover/album/250x250-demo.jpg";
  const network={request:async({url})=>url.includes("deezer.com") ?
    json({data:[{id:41,title:track.title,artist:{name:track.artist},
      album:{id:50,title:"Dawn",cover_big:"https://invalid.example/image",cover_medium:same}}]}) :
    url.includes("musicbrainz.org") ? json({recordings:[{id,title:track.title,
      releases:[{id,title:"Hidden","cover-art-archive":{front:false}}]}]}) : json({results:[]})};
  const {plugin}=load(ai,{library,network});
  const page=await plugin.catalog({data:{track,task:"cover"}});
  assert.deepEqual(Array.from(page.rows,r=>r.image),[same]);
  assert.equal(page.actions[0].data.artwork,same);
});

test("Pending app-only fields remain selectable without adding unselected tags to a file write",async()=>{
  const writes=[];
  const {plugin}=load(ai,{library:{...library,propose:async input=>{
    writes.push(input);return {location:"file",changed:true};
  }}});
  const pending={...track,previewId:"staged",pendingTags:["title","album"]};
  const item={...track,source:"Fixture"};
  const page=await plugin.compare({data:{track:pending,task:"metadata",item}});
  assert.equal(page.rows.length,3);
  assert.equal(page.actions.length,1);
  assert.equal(page.actions[0].data.writeBack,true);
  assert.match(page.rows[1].subtitle,/待写回/);
  const changed=await plugin.compare(page.rows.find(row=>row.data.skip.length===1 && row.data.skip[0]==="album"));
  const result=await plugin.save(changed.actions[0]);
  assert.equal(result.saved,true);
  assert.match(result.title,/已写回/);
  assert.equal(writes[0].title,track.title);
  assert.equal(writes[0].album,undefined);
  assert.equal(writes[0].artist,undefined);
  assert.equal(writes[0].previewId,"staged");
  const merge=plugin.merge({data:{track:pending,items:[{...item,artwork:"https://example.org/cover.png"}]}});
  const file=merge.actions.find(a=>a.data.writeBack).data;
  assert.equal(file.title,track.title);
  assert.equal(file.artist,undefined);
  assert.equal(file.album,track.album);
  assert.equal(file.artwork,"https://example.org/cover.png");
});

test("A failed lyric mirror reports app-only storage instead of a file success",async()=>{
  let request;
  const {plugin}=load(ai,{lyrics:{propose:async input=>{
    request=input;return {location:"app",sidecarIssue:"ACCESS",message:"Check folder access"};
  }}});
  const output=await plugin.save({lang:"en",data:{mode:"format",id:track.id,writeBack:true,text:"[00:01.00]Cue"}});
  assert.equal(request.receipt,true);
  assert.equal(output.saved,false);
  assert.match(output.title,/in app only/);
  assert.equal(output.message,"Check folder access");
});

test("A batch resumes an interrupted sidecar by copying the saved draft, without another provider call",async()=>{
  const {call,records,steps,writes,calls,values,setResult}=batchJournal();
  setResult({text:"[00:01.00]Cue"});
  const first=await call("start",{ids:["1"],tasks:["format"],manual:true,sidecar:true});
  const partial=await call("run",first.actions[0].data);
  assert.equal(records.get("batch0").job.ok,0);
  assert.equal(records.get("batch0").job.song,0);
  assert.equal(writes[0].receipt,true);
  assert.equal(steps.get("batch0:0"),"partial");
  assert.match(partial.message,/LRC/);
  const resumed=await call("review",{});
  assert.equal(resumed.actions[0].data.mirrorCurrent,true);
  await call("run",resumed.actions[0].data);
  assert.equal(values.get("job").batch,"batch0");
  assert.equal(calls.length,1);
  assert.equal(writes.length,2);
  assert.equal(writes[1].mirrorCurrent,true);
  assert.equal(writes[1].text,undefined);
  assert.equal(records.get("batch0").job.ok,1);
  assert.equal(steps.get("batch0:0"),"done");
});

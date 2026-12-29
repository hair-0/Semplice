// SPDX-License-Identifier: GPL-3.0-only
const local=(i,zh,en)=>i.lang==="en"?en:zh;
const action=(title,method,data)=>({title,method,data});
const names={
  metadata:["元数据","Metadata"],cover:["补空缺封面","Fill missing cover"],"online-lyrics":["在线歌词","Online lyrics"],
  search:["模型选词","Model lyric search"],format:["排版","Format"],transcribe:["音频听写","Transcribe"],
  align:["校时","Align"],language:["翻译","Translate"]
};
const title=(i,t)=>names[t][i.lang==="en"?1:0];
const provider=t=>t==="online-lyrics"?"online-lyrics":"ai-library";
const read=key=>semplice.storage.get({key});
const save=(key,value)=>semplice.storage.set({key,value});
const label=(i,tasks)=>tasks.map(t=>title(i,t)).join(" → ");
const supported=plugins=>Object.keys(names).filter(t=>plugins.includes(provider(t)));
const cursor=s=>s.song*s.tasks.length+s.step;
const progress=s=>cursor(s)+" / "+s.ids.length*s.tasks.length;
const taskOp=(op,args={})=>semplice.events.task({op,...args});
const stepArgs=job=>({id:job.batch,ordinal:cursor(job)});
const tab=(text,method,data,selected=false)=>({...action(text,method,data),group:"batch",selected});
const centerTab=(i,active=false)=>tab(local(i,"任务中心","Tasks"),"center",{},active);
const selectTab=i=>tab(local(i,"选择歌曲","Tracks"),"home",{});
const inProgress=job=>job && job.song<job.ids.length;
const stateNames={
  waiting:["待核对","Review"],running:["可继续","Resume"],paused:["已暂停","Paused"],
  done:["已完成","Completed"],failed:["待重试","Retry"],stopped:["已停止","Stopped"],undone:["已撤销","Undone"]
};

async function checkpoint(job,state) {
  if (!job.batch) return save("job",job);
  await taskOp("save",{id:job.batch,state:inProgress(job)?state:"done",job});
}
async function loadJob(i) {
  const ref=await read("job");
  if (!ref?.batch) return ref;
  if (!i.features?.tasks) throw Error("HOST_UPDATE_REQUIRED");
  const job=await taskOp("load",{id:ref.batch});
  if (!job) {await save("job",null);return null;}
  // A crash after the write but before the next checkpoint must never cause a second write.
  while (inProgress(job)) {
    const state=await taskOp("status",stepArgs(job));
    if (!["done","skipped"].includes(state)) break;
    await advance(job,state==="done",true);
  }
  return job;
}

async function home(i) {
  const plugins=await semplice.events.plugins({});
  const tasks=supported(plugins);
  const job=await loadJob(i);
  const rows=[];
  const actions=i.features?.tasks?[centerTab(i)]:[];
  const query=i.data?.query||"",offset=i.data?.offset||0;
  let message="";
  if (job) {
    const ready=job.song>=job.ids.length;
    const text=local(i,"已完成 ","Completed ")+job.ok+local(i," · 跳过 "," · Skipped ")+job.skipped;
    rows.push({...action((ready?local(i,"任务完成","Finished"):local(i,"继续任务","Resume"))+"  "+progress(job),"review",{}),
      subtitle:label(i,job.tasks)+"\n"+text,bar:cursor(job)/(job.tasks.length*job.ids.length)});
    if (!ready && job.batch) actions.push(action(local(i,"暂停并新建","Pause and start another"),"pause"));
    actions.push(action(ready?local(i,"清除记录","Clear task"):local(i,"结束任务","Stop task"),"discard"));
    if (!ready) return {title:local(i,"批量操作台","Batch workspace"),rows,actions};
  }
  if (!tasks.length) message=local(i,"请先启用在线歌词或 AI 曲库工具","Enable Online lyrics or AI library first");
  else {
    const selected=await read("recipe");
    const active=Array.isArray(selected)?[...new Set(selected.filter(t=>tasks.includes(t)))]:[];
    if (!active.length) active.push(...tasks);
    actions.push(tab(local(i,"编辑流程","Edit steps"),"edit",{tasks:active}),
      {...action(local(i,"核对歌曲","Review selection"),"prepare",{tasks:active}),kind:"primary"});
    message=label(i,active);
    const tracks=await semplice.library.list({query,offset,limit:61});
    rows.push(...tracks.slice(0,60).map(t=>({title:t.title,subtitle:[t.artist,t.album].filter(Boolean).join(" · "),selectable:t.id})));
    if (tracks.length>60) actions.push(action(local(i,"更多歌曲","More tracks"),"home",{offset:offset+60,query}));
  }
  return {title:local(i,"批量操作台","Batch workspace"),query:local(i,"搜索歌曲","Search songs"),selectionScope:query,actions,rows,message};
}
async function edit(i) {
  const available=supported(await semplice.events.plugins({}));
  const tasks=[...new Set((i.data.tasks??available).filter(t=>available.includes(t)))];
  if (available.includes(i.data.toggle)) {
    const pos=tasks.indexOf(i.data.toggle);
    if (pos<0) tasks.push(i.data.toggle); else tasks.splice(pos,1);
  }
  if (tasks.includes(i.data.first)) tasks.unshift(tasks.splice(tasks.indexOf(i.data.first),1)[0]);
  const rows=[...new Set([...tasks,...available])].map(task=>{
    const idx=tasks.indexOf(task);
    return {checkState:idx<0?"none":"all",...action(title(i,task),"edit",{tasks,toggle:task}),subtitle:provider(task),
      actions:idx>0?[action(local(i,"置顶","Move first"),"edit",{tasks,first:task})]:[]};
  });
  if (available.length) {
    const all=tasks.length===available.length;
    rows.unshift({...action(local(i,"全选","Select all"),"edit",{tasks:all?[]:[...new Set([...tasks,...available])]}),
      checkState:all?"all":tasks.length?"some":"none",subtitle:tasks.length+" / "+available.length});
  }
  return {title:local(i,"步骤按添加顺序执行","Steps run in selection order"),rows,selectionGroup:"recipe",
    toolbar:i.features?.tasks?[selectTab(i),tab(local(i,"编辑流程","Edit steps"),"edit",{tasks},true),centerTab(i)]:[],
    actions:tasks.length?[action(local(i,"保存流程","Save steps"),"recipe",{tasks})]:[]};
}
async function recipe(i) {
  await save("recipe",i.data.tasks);
  return home({...i,data:{}});
}
async function prepare(i) {
  const ids=[...new Set(i.selected||[])];
  if (!ids.length) return {...await home(i),message:local(i,"请先选择歌曲","Select tracks first")};
  const {tasks}=i.data;
  const audio=tasks.some(t=>["transcribe","align"].includes(t));
  const tags=tasks.some(t=>["metadata","cover"].includes(t));
  const lyrics=tasks.some(t=>!["metadata","cover"].includes(t));
  const writeBack=tags && (i.data.writeBack??i.features?.defaultTagWrite)===true;
  const sidecar=lyrics && i.data.sidecar===true;
  const options={tasks,writeBack,sidecar};
  const actions=[action(local(i,"逐项预览","Preview each"),"start",{ids,...options,manual:true}),
    action(local(i,"连续处理","Continue through queue"),"start",{ids,...options,manual:false})];
  const warning=audio?local(i,"音频和歌词可能发给所选服务。","Audio and lyrics may be sent to your providers. "):"";
  const toolbar=[];
  if (i.features?.tasks && tags) toolbar.push(
    {...tab(local(i,"标签和封面仅应用内","Tags in app"),"prepare",{...options,writeBack:false},!writeBack),group:"target"},
    {...tab(local(i,"写回音频文件","Write audio file"),"prepare",{...options,writeBack:true},writeBack),group:"target"});
  if (i.features?.tasks && lyrics) toolbar.push(
    {...tab(local(i,"歌词仅应用内","Lyrics in app"),"prepare",{...options,sidecar:false},!sidecar),group:"sidecar"},
    {...tab(local(i,"写入旁置歌词","Write sidecar"),"prepare",{...options,sidecar:true},sidecar),group:"sidecar"});
  const subtitle=[
    tags && (writeBack?local(i,"每次写回标签和封面前都会确认。","Confirm each file change."):
      local(i,"标签和封面仅在应用内保存。","Tags and covers stay in the app.")),
    lyrics && (sidecar?local(i,"覆盖已有旁置歌词前需要备份。","Back up existing sidecars before replacing them."):
      local(i,"歌词仅在应用内保存。","Lyrics stay in the app."))
  ].filter(Boolean).join(" ");
  return {title:ids.length+local(i," 首歌曲"," tracks"),message:warning+local(i,"模型调用可能计费。保存前仍须确认。","Model fees may apply. Confirm before saving."),
    rows:[{title:label(i,tasks),subtitle}],actions,toolbar,selectionGroup:"destination"};
}
async function start(i) {
  if (inProgress(await loadJob(i))) return home(i);
  const {ids,tasks,manual,writeBack,sidecar}=i.data;
  if (!ids.length || ids.length>500 || !tasks.length || tasks.some(t=>!Object.hasOwn(names,t))) throw Error("INVALID");
  const job={ids,tasks,manual,writeBack:writeBack===true,sidecar:sidecar===true,song:0,step:0,ok:0,skipped:0};
  if (i.features?.tasks) {
    job.batch=await taskOp("create",{job,title:label(i,tasks)});
    await save("job",{batch:job.batch});
  } else await save("job",job);
  return review(i);
}
async function advance(job,ok,recover=false) {
  if (!ok && job.batch && !recover) await taskOp("skip",stepArgs(job));
  if (ok) job.ok++; else job.skipped++;
  if (++job.step>=job.tasks.length) { job.step=0;job.song++; }
  await checkpoint(job,"waiting");
}
async function review(i) {
  const job=await loadJob(i);
  if (!inProgress(job)) return home({...i,data:{}});
  const task=job.tasks[job.step],id=job.ids[job.song];
  const plugins=await semplice.events.plugins({});
  const ready=plugins.includes(provider(task));
  const state=job.batch && await taskOp("status",stepArgs(job));
  const partial=state==="partial";
  const uncertain=state==="writing" || state==="review";
  let track;
  try {track=await semplice.library.get({id});} catch (_) {}
  const rows=[{title:track?.title||local(i,"歌曲不可用","Track unavailable"),subtitle:track?.artist,bar:cursor(job)/(job.tasks.length*job.ids.length)}];
  const data={id,task,batch:job.batch,ordinal:cursor(job)};
  const actions=[action(local(i,"跳过","Skip"),"skip",data)];
  if (partial && track) actions.unshift(action(local(i,"仅重试写入同名 LRC","Retry LRC only"),"run",{...data,mirrorCurrent:true}));
  else if (ready && track && state!=="writing") actions.unshift(action(
    state==="failed"||uncertain?local(i,"重新预览","Preview again"):local(i,"执行","Run"),"run",data));
  if (job.batch) actions.push(action(local(i,"暂停","Pause"),"pause",{batch:job.batch}));
  const candidate=i.data?.candidate;
  if (candidate && ready && track) {
    rows.push({title:local(i,"待核对 · ","Check match · ")+candidate.title,subtitle:[candidate.artist,candidate.album].filter(Boolean).join(" · ")});
    if (task==="metadata" || task==="cover")
      actions.push(action(local(i,"手动核对此版本","Review this version"),"run",{...data,candidate,previewId:i.data.previewId}));
  }
  const problem=partial?(i.data?.error||local(i,"歌词已保存在应用内，同名 LRC 尚未写入。","Lyrics saved in app. The LRC file was not written.")):
    !ready?local(i,"请启用 ","Enable ")+provider(task):i.data?.error||"";
  return {title:progress(job)+" · "+title(i,task),rows,actions,
    message:(uncertain?local(i,"上次写入中断。请检查已保存内容，避免重复。","Interrupted write. Check saved content before continuing.")+"\n":"")+problem};
}
function current(job,i) {
  if (!job || i.data.id!==job.ids[job.song] || i.data.task!==job.tasks[job.step] ||
      job.batch && (job.batch!==i.data.batch || cursor(job)!==i.data.ordinal)) throw Error("TASK_CHANGED");
}
async function run(i) {
  const job=await loadJob(i);
  current(job,i);
  for (let n=0;inProgress(job) && n<40;n++) {
    const task=job.tasks[job.step],id=job.ids[job.song],plugin=provider(task);
    const mirror=n===0 && i.data.mirrorCurrent===true;
    if (!mirror && !(await semplice.events.plugins({})).includes(plugin)) break;
    if (job.batch) {
      const state=await taskOp("status",stepArgs(job));
      if (state==="writing" || (state==="partial")!==mirror) break;
      await checkpoint(job,"running");
    }
    let candidate,previewId,notice;
    try {
      const preview=task==="metadata"?"tags":task==="cover"?"artwork":"lyrics";
      const {previewId:loadedPreview,...track}=await semplice.library.get({id,preview});
      // A manual match belongs to the song as it was when the source returned it.
      previewId=n===0 && i.data.candidate?i.data.previewId:loadedPreview;
      await semplice.events.progress({message:progress(job)+" · "+track.title+" · "+title(i,task)});
      if (task==="cover" && track.hasCover!==false) await advance(job,false);
      else {
        const chosen=n===0 && i.data.candidate;
        const result=mirror?{}:chosen?manualProposal(task,chosen):
          await semplice.events.call({id:plugin,method:"process",input:{track,lang:i.lang,task}});
        if (result?.error) {
          candidate=result.review;
          if (plugin==="ai-library") notice=String(result.error).slice(0,300);
          throw Error("PROVIDER");
        }
        const writeBack=["metadata","cover"].includes(task)?job.writeBack:(job.sidecar??job.writeBack);
        const target={id,...(previewId?{previewId}:{}),writeBack:writeBack===true,...(job.batch?{batch:job.batch,ordinal:cursor(job)}:{})};
        let saved;
        if (writeBack && !["metadata","cover"].includes(task)) target.receipt=true;
        if (mirror) saved=await semplice.lyrics.propose({...target,mirrorCurrent:true});
        else if (task==="language" && previewId && Array.isArray(result?.translations)) saved=await semplice.lyrics.propose({...target,translations:result.translations});
        else if (result?.text) saved=await semplice.lyrics.propose({...target,text:result.text,translation:result.translation||""});
        else if (result?.artwork || result?.title || result?.artist || result?.album || result?.year || result?.trackNumber)
          saved=await semplice.library.propose({...result,...target});
        else throw Error("NO_MATCH");
        if (target.receipt && saved?.location==="app") {
          notice=saved.message||local(i,"歌词已保存在应用内，同名 LRC 尚未写入。","Lyrics saved in app. The LRC file was not written.");
          throw Error("PARTIAL");
        }
        if (saved===false) throw Error("SAVE_FAILED");
        await advance(job,true);
      }
    } catch (e) {
      const error=notice||(e?.message==="NO_MATCH"?
        local(i,"没有可靠的匹配版本，请重新预览或跳过。","No reliable match. Preview again or skip this step."):
        local(i,"本步未完成，请核对歌曲和插件权限后重新预览。","Step not completed. Check the track and plugin access, then preview again."));
      if (job.batch && inProgress(job)) {
        await taskOp("fail",{...stepArgs(job),problem:candidate?"MATCH":"REVIEW"});
        await checkpoint(job,"failed");
      }
      return review({...i,data:{error,candidate,previewId}});
    }
    if (job.manual || i.data.candidate || i.data.mirrorCurrent) break;
  }
  return review({...i,data:{}});
}
function manualProposal(task,row) {
  if (task==="cover") return {artwork:row.artwork};
  if (task!=="metadata") throw Error("INVALID");
  const {title,artist,album,year,trackNumber}=row;
  return {title,artist,album,year,trackNumber};
}
async function skip(i) {
  const job=await loadJob(i);current(job,i);
  await advance(job,false);return review({...i,data:{}});
}
async function pause(i) {
  const job=await loadJob(i);
  if (!job?.batch || i.data?.batch && i.data.batch!==job.batch) throw Error("TASK_CHANGED");
  await checkpoint(job,"paused");
  await save("job",null);
  return i.data?.batch?center(i):home(i);
}
async function center(i) {
  const offset=i.data?.offset||0;
  const jobs=await taskOp("list",{offset});
  const rows=jobs.slice(0,30).map(job=>{
    const data={id:job.id};
    const actions=[];
    if (!["done","stopped","undone"].includes(job.state))
      actions.push(action(local(i,"继续","Resume"),"resume",data));
    if (job.done && job.state!=="undone") actions.push(action(local(i,"撤销本批","Undo batch"),"undo",data));
    actions.push(action(local(i,"删除记录","Delete record"),"discard",data));
    return {title:job.title,subtitle:local(i,...stateNames[job.state])+" · "+job.done+" / "+job.total+" · "+
      new Date(job.updated).toISOString().slice(0,10),actions,bar:job.done/job.total};
  });
  const actions=[];
  if (offset>0) actions.push(action(local(i,"上一页","Previous"),"center",{offset:offset-30}));
  if (jobs.length>30) actions.push(action(local(i,"下一页","Next"),"center",{offset:offset+30}));
  return {title:local(i,"任务中心","Task center"),toolbar:[selectTab(i),centerTab(i,true)],rows,actions,
    message:rows.length?"":local(i,"还没有批量任务。选择歌曲并核对流程后，可在这里继续。","No tasks yet. Select tracks and review steps to get started.")};
}
async function resume(i) {
  const job=await loadJob(i);
  if (inProgress(job) && job.batch!==i.data.id) {
    if (!job.batch) return home(i);
    await checkpoint(job,"paused");
  }
  const restored=await taskOp("load",{id:i.data.id});
  if (!restored) return center(i);
  await save("job",{batch:i.data.id});
  return review({...i,data:{}});
}
async function undo(i) {
  const info=await taskOp("undo",{id:i.data.id});
  return {...await center(i),message:local(i,"已撤销 ","Undone ")+info.count+
    local(i," · 冲突 "," · Conflicts ")+info.conflicts+local(i," · 无记录 "," · Unavailable ")+info.missing};
}
async function discard(i) {
  const id=i.data?.id,job=await read("job");
  return {title:id?local(i,"删除这批任务的记录？","Delete this task record?"):local(i,"结束当前任务？","Stop this task?"),
    message:local(i,"保留已保存的修改。","Saved changes will be kept."),rows:[],
    actions:[action(local(i,"确认","Confirm"),"clear",{id,job:job?.batch}),action(local(i,"取消","Cancel"),id?"center":"home")]};
}
async function clear(i) {
  const job=await loadJob(i);
  const id=i.data?.id;
  if (id) await taskOp("delete",{id});
  else if (job?.batch) {
    if (job.batch!==i.data.job) throw Error("TASK_CHANGED");
    if (inProgress(job)) await checkpoint(job,"stopped");
  }
  if (!id || job?.batch===id) await save("job",null);
  return id?center(i):home(i);
}
definePlugin({home,edit,recipe,prepare,start,run,skip,review,pause,center,resume,undo,discard,clear,
  search:i=>home({...i,data:{query:i.query}})});

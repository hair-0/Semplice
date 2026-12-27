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
const updated=(s,delta)=>save("job",Object.assign(s,delta));

async function home(i) {
  const plugins=await semplice.events.plugins({});
  const tasks=supported(plugins);
  const job=await read("job");
  const rows=[];
  const actions=[];
  const query=i.data?.query||"",offset=i.data?.offset||0;
  let message="";
  if (job) {
    const ready=job.song>=job.ids.length;
    const text=local(i,"已完成 ","Completed ")+job.ok+local(i," · 跳过 "," · Skipped ")+job.skipped;
    rows.push({...action((ready?local(i,"任务完成","Finished"):local(i,"继续任务","Resume"))+"  "+progress(job),"review",{}),
      subtitle:label(i,job.tasks)+"\n"+text,bar:cursor(job)/(job.tasks.length*job.ids.length)});
    actions.push(action(ready?local(i,"清除记录","Clear task"):local(i,"结束任务","Stop task"),"discard"));
    if (!ready) return {title:local(i,"批量操作台","Batch workspace"),rows,actions};
  }
  if (!tasks.length) message=local(i,"请先启用在线歌词或 AI 曲库工具","Enable Online lyrics or AI library first");
  else {
    const selected=await read("recipe")||[];
    const active=selected.filter(t=>tasks.includes(t));
    if (!active.length) active.push(tasks[0]);
    actions.push(action(local(i,"编辑流程","Edit steps"),"edit",{tasks:active}),
      {...action(local(i,"核对歌曲","Review selection"),"prepare",{tasks:active}),kind:"primary"});
    message=label(i,active);
    const tracks=await semplice.library.list({query,offset,limit:61});
    rows.push(...tracks.slice(0,60).map(t=>({title:t.title,subtitle:[t.artist,t.album].filter(Boolean).join(" · "),selectable:t.id})));
    if (tracks.length>60) actions.push(action(local(i,"更多歌曲","More tracks"),"home",{offset:offset+60,query}));
  }
  return {title:local(i,"批量操作台","Batch workspace"),query:local(i,"搜索歌曲","Search songs"),actions,rows,message};
}
async function edit(i) {
  const available=supported(await semplice.events.plugins({}));
  const tasks=i.data.tasks.filter(t=>available.includes(t));
  if (available.includes(i.data.toggle)) {
    const pos=tasks.indexOf(i.data.toggle);
    if (pos<0) tasks.push(i.data.toggle); else tasks.splice(pos,1);
  }
  if (tasks.includes(i.data.first)) tasks.unshift(tasks.splice(tasks.indexOf(i.data.first),1)[0]);
  const rows=[...new Set([...tasks,...available])].map(task=>{
    const idx=tasks.indexOf(task);
    return {...action((idx<0?"○  ":"✓  ")+title(i,task),"edit",{tasks,toggle:task}),subtitle:provider(task),
      actions:idx>0?[action(local(i,"置顶","Move first"),"edit",{tasks,first:task})]:[]};
  });
  return {title:local(i,"步骤按添加顺序执行","Steps run in selection order"),rows,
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
  const actions=[action(local(i,"逐项预览","Preview each"),"start",{ids,tasks,manual:true}),
    action(local(i,"连续处理","Continue through queue"),"start",{ids,tasks,manual:false})];
  const warning=audio?local(i,"音频和歌词可能发给所选服务。","Audio and lyrics may be sent to your providers."):"";
  return {title:ids.length+local(i," 首歌曲"," tracks"),message:warning+local(i,"模型调用可能计费。保存前仍须确认。","Model fees may apply. Confirm before saving."),
    rows:[{title:label(i,tasks),subtitle:local(i,"更改保存在应用内","Changes stay in the app")}],actions};
}
async function start(i) {
  const existing=await read("job");
  if (existing && existing.song<existing.ids.length) return home(i);
  const {ids,tasks,manual}=i.data;
  if (!ids.length || !tasks.length || tasks.some(t=>!Object.hasOwn(names,t))) throw Error("INVALID");
  await save("job",{ids,tasks,manual,song:0,step:0,ok:0,skipped:0});
  return review(i);
}
async function advance(job,ok) {
  if (ok) job.ok++; else job.skipped++;
  if (++job.step>=job.tasks.length) { job.step=0;job.song++; }
  await updated(job,{});
}
async function review(i) {
  const job=await read("job");
  if (!job || job.song>=job.ids.length) return home({...i,data:{}});
  const task=job.tasks[job.step],id=job.ids[job.song];
  const plugins=await semplice.events.plugins({});
  const ready=plugins.includes(provider(task));
  let track;
  try {track=await semplice.library.get({id});} catch (_) {}
  const rows=[{title:track?.title||local(i,"歌曲不可用","Track unavailable"),subtitle:track?.artist,bar:cursor(job)/(job.tasks.length*job.ids.length)}];
  const actions=[action(local(i,"跳过","Skip"),"skip",{id,task})];
  if (ready && track) actions.unshift(action(local(i,"执行","Run"),"run",{id,task}));
  return {title:progress(job)+" · "+title(i,task),rows,actions,
    message:!ready?local(i,"请启用 ","Enable ")+provider(task):i.data?.error||""};
}
function current(job,i) {
  if (!job || i.data.id!==job.ids[job.song] || i.data.task!==job.tasks[job.step]) throw Error("TASK_CHANGED");
}
async function run(i) {
  const job=await read("job");
  current(job,i);
  while (job.song<job.ids.length) {
    const task=job.tasks[job.step],id=job.ids[job.song],plugin=provider(task);
    if (!(await semplice.events.plugins({})).includes(plugin)) break;
    try {
      const track=await semplice.library.get({id});
      await semplice.events.progress({message:progress(job)+" · "+track.title+" · "+title(i,task)});
      if (task==="cover" && track.hasCover!==false) await advance(job,false);
      else {
        const result=await semplice.events.call({id:plugin,method:"process",input:{track,lang:i.lang,task}});
        if (result?.error) return review({...i,data:{error:result.error}});
        if (result?.text) await semplice.lyrics.propose({id,text:result.text});
        else if (result?.artwork || result?.title || result?.artist || result?.album)
          await semplice.library.propose({...result,id,writeBack:false});
        else throw Error("NO_MATCH");
        await advance(job,true);
      }
    } catch (e) {return review({...i,data:{error:String(e).slice(0,150)}});}
    if (job.manual) break;
  }
  return review(i);
}
async function skip(i) {
  const job=await read("job");current(job,i);
  await advance(job,false);return review(i);
}
definePlugin({home,edit,recipe,prepare,start,run,skip,review,
  search:i=>home({...i,data:{query:i.query}}),
  discard:i=>({title:local(i,"清除当前任务进度？","Discard this queue?"),rows:[],
    actions:[action(local(i,"确认清除","Discard"),"clear"),action(local(i,"取消","Cancel"),"home")]}),
  async clear(i){await save("job",null);return home(i);}
});

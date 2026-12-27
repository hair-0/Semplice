// SPDX-License-Identifier: GPL-3.0-only
const local=(i,zh,en)=>i.lang==="en"?en:zh;
const sum=(rows,key)=>rows.reduce((n,r)=>n+Math.max(0,Number(r[key])||0),0);
function duration(i,ms) {
  const h=Math.floor(ms/3600000),m=Math.floor(ms/60000)%60,s=Math.floor(ms/1000)%60;
  return h>0 ? h+local(i," 小时 ","h ")+m+local(i," 分","m") : m+local(i," 分 ","m ")+s+local(i," 秒","s");
}
const day=d=>[d.getFullYear(),String(d.getMonth()+1).padStart(2,"0"),String(d.getDate()).padStart(2,"0")].join("-");
const formats=i=>({
  date:local(i,"趋势","Timeline"),title:local(i,"曲目","Tracks"),artist:local(i,"艺人","Artists"),album:local(i,"专辑","Albums")
});
function group(data,mode,days,by,now=new Date()) {
  const groups=new Map();
  function add(key,label,r={}) {
    const entry=groups.get(key)||{key,label,durationMs:0,plays:0};
    entry.durationMs+=Math.max(0,Number(r.durationMs)||0);
    entry.plays+=Math.max(0,Number(r.plays)||0);
    if (!entry.track && r.id) entry.track=r;
    groups.set(key,entry);
  }
  if (mode==="date" && days) {
    for(let n=days-1;n>=0;n--) {
      const d=new Date(now); d.setDate(now.getDate()-n);
      const label=day(d);add(label,label);
    }
  }
  for (const r of data) {
    let label=String(r[mode]||"–");
    if (mode==="date") {
      if (days && !groups.has(label)) continue;
      if (!days) label=label.slice(0,7);
    }
    const key=mode==="title" ? r.id||label : label;
    add(key,label,r);
  }
  return Array.from(groups.values()).sort((a,b)=>mode==="date" ? b.key.localeCompare(a.key) : b[by]-a[by]);
}

async function dashboard(i) {
  const {period="rolling",from,to}=i.data||{};
  const range={period,from,to};
  const reports=i.features?.reports===true;
  const {mode="title",days=7,by="durationMs",offset=0}=i.data||{};
  const data=await semplice.statistics.summary({kind:"listening",days,mode,metric:by,offset,...range});
  let covers=true;
  try {
    covers=(await semplice.storage.get({key:"covers"}))!==false;
    if (i.data?.toggleCovers) {
      covers=!covers;
      await semplice.storage.set({key:"covers",value:covers});
    }
  } catch (_) {}
  const action=(title,change,group,selected)=>({title,method:"home",data:{...range,days,mode,by,...change},group,selected});
  const periods=[[1,local(i,"今日","Today")],[7,local(i,"近 7 天","7 days")],[30,local(i,"近 30 天","30 days")],[0,local(i,"全部","All")]];
  const controls=periods.map(([d,label])=>action(label,{days:d,period:"rolling"},"period",period==="rolling" && days===d));
  controls.push(action(local(i,"收听时长","Time"),{by:"durationMs"},"metric",by==="durationMs"),
    action(local(i,"播放次数","Plays"),{by:"plays"},"metric",by==="plays"));
  const params={days,mode,by,...range};
  const report=reports?{from:data.from,to:data.to,today:data.today,params,details:{...params,mode:"title"}}:null;
  if (reports) {
    for (const [name,zh,en] of [["week","本周","Week"],["month","本月","Month"],["year","本年","Year"]])
      controls.push(action(local(i,zh,en),{period:name},"period",period===name));
    controls.push({title:local(i,"自选日期","Dates"),method:"pickPeriod",group:"period",selected:period==="custom"});
    controls.push({title:local(i,"分享报告","Share report"),method:"shareReport"});
  }
  const comparison=[];
  if (reports) {
    for (const [period,label] of [[data.previous,local(i,"较上期","Previous")],[data.yearAgo,local(i,"较去年同期","Year ago")]]) {
      if (!period) continue;
      const value=data.total[by],prior=period.total[by];
      const change=prior>0?(value-prior)*100/prior:null;
      comparison.push({label,value:change==null?"–":(change>0?"+":"")+change.toFixed(1)+"%"});
    }
  }
  const names=formats(i);
  const dimensions=Object.entries(names).map(([k,v])=>action(v,{mode:k},"dimension",mode===k));
  const actions=[];
  if (mode==="title") actions.push(action(covers?local(i,"隐藏封面","Hide covers"):local(i,"显示封面","Show covers"),{toggleCovers:true,offset}));
  if (offset>0) actions.push(action(local(i,"上一页","Previous"),{offset:offset-50}));
  if (data.more) actions.push(action(local(i,"下一页","Next"),{offset:offset+50}));
  const available=data.rows.map(r=>r.id).filter(id=>id && !id.startsWith("plugin:"));
  if (i.features?.reportPlaylist && mode==="title" && available.length)
    actions.push({title:local(i,"本页生成歌单","Save this page as playlist"),method:"playlist",
      data:{ids:available,name:local(i,"收听榜 · ","Top tracks · ")+data.from+" – "+data.to}});
  if (reports) {
    actions.push({title:data.hourly?local(i,"关闭分时统计","Disable hourly totals"):local(i,"开启分时统计","Enable hourly totals"),
      method:"hours",data:{...params,action:data.hourly?"disable":"enable"}});
    if (data.hourly || data.hours?.some(n=>n>0)) actions.push({title:local(i,"清除分时记录","Clear hourly totals"),
      method:"hours",data:{...params,action:"clear"}});
  }
  const count=n=>n+local(i," 次"," plays");
  const format=n=>by==="plays"?count(n):duration(i,n);
  const point=r=>({label:r.label||"–",value:r[by],detail:format(r[by])});
  const shares=data.shares.map(point);
  if (data.other>0) shares.push({label:local(i,"其他","Other"),value:data.other,detail:format(data.other)});
  const rows=data.rows.map(r=>{
    const entry={title:r.label||"–",subtitle:duration(i,r.durationMs)+" · "+count(r.plays)};
    if (reports && mode==="date") {
      entry.method="reportDetails";
      entry.data={label:r.label};
    }
    if (mode==="title" && r.id) {
      entry.method="play";entry.data={id:r.id};
      if (covers) entry.image="track:"+r.id;
    }
    return entry;
  });
  const {durationMs,plays}=data.total;
  const hourChart=reports && (data.hourly || data.hours?.some(n=>n>0))?
    [{kind:"bar",title:local(i,"分时收听 · 仅开启后","By hour · since opt-in"),
      points:data.hours.map((n,h)=>({label:String(h).padStart(2,"0")+":00",value:n,detail:n?duration(i,n):"–"}))}]:[];
  if (reports) comparison.push({label:local(i,"活跃天数","Active days"),value:String(data.activeDays)},
    {label:local(i,"最长连续天数","Best streak"),value:String(data.streak)});

  return {title:local(i,"听歌统计","Listening statistics"),toolbar:controls,actions,rows,replace:!i.data?.drill,report,
    metrics:[{label:local(i,"收听时长","Time"),value:duration(i,durationMs)},
      {label:local(i,"播放次数","Plays"),value:String(plays)},{label:local(i,"曲目数","Tracks"),value:String(data.tracks)},...comparison],
    charts:[
      {kind:"bar",title:local(i,"收听趋势","Listening trend"),points:data.timeline.map(point),drill:reports},
      ...hourChart,
      {kind:"ring",controls:dimensions,title:names[mode==="date"?"artist":mode]+local(i,"占比"," share"),points:shares},
      {kind:"calendar",title:local(i,"收听足迹 · 过去一年","Listening activity · past year"),points:data.calendar.map(point),drill:reports}
    ],message:data.recording===false?local(i,"收听记录已暂停，请检查历史记录设置。","Listening history is paused. Check recording settings."):durationMs||plays?"":local(i,"本时段暂无收听记录。","No listening activity in this period.")};
}

async function home(i) {
  if (i.features?.statsSummary) return dashboard(i);
  const {mode="title",days=7,by="durationMs",offset=0}=i.data||{};
  const data=await semplice.statistics.listening({days});
  const periods=[[1,local(i,"今日","Today")],[7,local(i,"近 7 天","7 days")],[30,local(i,"近 30 天","30 days")],[0,local(i,"全部","All")]];
  const label=(name,selected)=>selected?"✓ "+name:name;
  const button=(title,change)=>({title,method:"home",data:{mode,days,by,...change}});
  const actions=periods.map(([n,v])=>button(label(v,days===n),{days:n}));
  actions.push(...Object.entries(formats(i)).map(([k,v])=>button(label(v,k===mode),{mode:k})));
  const plays=by==="plays";
  actions.push(button(plays?local(i,"按时长","By time"):local(i,"按次数","By plays"),{by:plays?"durationMs":"plays"}));
  const groups=group(data,mode,days,by);
  const max=groups.reduce((n,r)=>Math.max(r[by],n),1);
  const counts=rows=>duration(i,sum(rows,"durationMs"))+" · "+sum(rows,"plays")+local(i," 次"," plays");
  let showCovers=true;
  try {
    showCovers=(await semplice.storage.get({key:"covers"}))!==false;
    if (i.data?.toggleCovers) {
      showCovers=!showCovers;
      await semplice.storage.set({key:"covers",value:showCovers});
    }
    if (mode==="title") actions.push(button(showCovers?local(i,"隐藏封面","Hide covers"):local(i,"显示封面","Show covers"),{toggleCovers:true,offset}));
  } catch (_) {}
  const rows=groups.slice(offset,offset+50).map(r=>{
    const subtitle=[mode==="title" && r.track?.artist,counts([r])].filter(Boolean).join(" · ");
    const entry={title:r.label,subtitle,bar:r[by]/max};
    if (mode==="title" && r.track?.id) {
      entry.method="play";entry.data={id:r.track.id};
      if (showCovers) entry.image="track:"+r.track.id;
    }
    return entry;
  });
  if (offset+50<groups.length) rows.push(button(local(i,"下一页","Next page"),{offset:offset+50}));
  return {title:local(i,"听歌统计","Listening statistics"),actions,rows,
    message:data.length?counts(data):local(i,"启用后播放本地歌曲，收听记录会汇总到这里。","Play local tracks to see listening totals here.")};
}
definePlugin({home,
  async hours(i) {
    await semplice.statistics.hours({action:i.data.action});
    return home(i);
  },
  async playlist(i) {
    await semplice.library.playlist(i.data);
    return {message:local(i,"歌单已创建","Playlist created")};
  },
  async play(i){await semplice.player.play(i.data);return {message:local(i,"开始播放","Playing")};}});

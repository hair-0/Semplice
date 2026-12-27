// SPDX-License-Identifier: GPL-3.0-only
const text=(i,zh,en)=>i.lang==="en"?en:zh;
const groups={
  cover:["缺少封面","Missing artwork"], lyrics:["缺少歌词","Missing lyrics"],
  metadata:["艺人或专辑缺失","Artist or album missing"],year:["缺少年份","Missing year"],number:["缺少曲序","Missing track number"],
  same:["文件完全相同","Identical files"],similar:["疑似重复版本","Possible alternate editions"],
  conflict:["标签与文件不同","Different file tags"],lost:["找不到文件","File missing"],
  offline:["存储设备离线","Storage offline"],access:["需要重新授权","Access required"],
  unreadable:["暂时无法读取","Unreadable files"],unindexed:["待重新扫描","Needs a library rescan"]
};
const action=(title,data,method="home")=>({title,method,data});
async function home(i) {
  const title=text(i,"曲库健康检查","Library health");
  if (!i.features?.health) return {title,rows:[],message:text(i,"请先升级播放器。","Please update the player.")};
  const result=await semplice.library.health({operation:i.data?.operation||"read"});
  const {status,done,total,counts}=result;
  const running=status==="running",paused=["paused","access","failed"].includes(status);
  const summary=[{label:text(i,"本地曲目","Local tracks"),value:String(total)},
    {label:text(i,"已检查","Checked"),value:String(done)},
    {label:text(i,"需核对","To review"),value:done&&Number.isInteger(result.flagged)?String(result.flagged):"—"}];
  const controls=running?[action(text(i,"暂停","Pause"),{operation:"pause"})]:
    [{...action(paused?text(i,"继续检查","Resume"):done?text(i,"增量检查","Check changes"):text(i,"开始检查","Start scan"),
      {operation:paused?"resume":"start"}),kind:"primary"}];
  if (running||paused) controls.push(action(text(i,"取消检查","Cancel scan"),{operation:"cancel"}));
  else if (done) controls.push(action(text(i,"重新完整检查","Full scan"),{operation:"full"}));
  const rows=Object.entries(groups).filter(([k])=>counts[k]>0).map(([k,n])=>({
    ...action(text(i,...n),{category:k},"show"),subtitle:counts[k]+text(i," 首"," tracks"),bar:counts[k]/Math.max(1,total)}));
  if (status==="idle"&&total) rows.push(
    {title:text(i,"封面与标签","Artwork and tags"),
      subtitle:text(i,"找出缺少封面、歌词、艺人、专辑、年份或曲序的歌曲。","Find missing artwork, lyrics, artists, albums, years and track numbers.")},
    {title:text(i,"相同文件与相似版本","Duplicates and editions"),
      subtitle:text(i,"可逐组对照文件夹、大小和音质。只标记，不删除。","Compare folders, sizes and audio quality. Files are only flagged.")},
    {title:text(i,"文件访问","File access"),
      subtitle:text(i,"区分存储离线、权限不足和文件丢失。","Distinguish disconnected storage, missing access and missing files.")});
  const notice=!total?text(i,"请先添加本地音乐文件夹。","Add a music folder to get started."):
    status==="failed"?text(i,"检查中断。请检查本机存储，再从上次进度继续。","The scan stopped. Check device storage and resume from the last checkpoint."):
    status==="access"?text(i,"访问权限已变化。确认权限后可以继续。","Access changed. Review permissions before resuming."):
    status==="done"&&done<total?text(i,"曲库中有新歌曲，请运行增量检查。","New tracks in your library. Check changes to include them."):
    status==="done"&&!rows.length?text(i,"检查完成，没有发现需要处理的曲目。","No issues found."):
    text(i,"仅在本机检查。重复文件只标记，修改前需确认。","Local scan only. Duplicates are flagged. Changes need approval.");
  return {title,metrics:summary,rows,toolbar:total||paused||running?controls:[],message:notice,healthStatus:status,showFolders:(!total&&!running)||status==="failed",replace:true};
}
async function show(i) {
  const {category,offset=0}=i.data;
  if (!Object.hasOwn(groups,category)) throw Error("INVALID");
  const {items,more,report}=await semplice.library.health({category,offset});
  const compare=(category==="same"||category==="similar")&&typeof report==="string";
  const editable=["metadata","year","number","cover","lyrics","conflict"].includes(category);
  const rows=items.map(t=>({title:t.title,subtitle:[t.artist,t.album,t.quality,
    t.size>0?(t.sizeLabel||(t.size/1000000).toFixed(1)+" MB"):"",t.durationMs>0?Math.round(t.durationMs/1000)+" s":""].filter(Boolean).join(" · "),
    ...(editable&&t.available?{selectable:t.id}:{}),
    ...(compare?{method:"compareCopies",data:{category,id:t.id,report}}:{})}));
  const actions=[];
  if (rows.some(r=>r.selectable)) actions.push(action(text(i,"在批量操作台核对","Review in batch workspace"),{},"reviewBatch"));
  if (offset) actions.push(action(text(i,"上一页","Previous"),{category,offset:offset-50},"show"));
  if (more) actions.push(action(text(i,"下一页","Next"),{category,offset:offset+50},"show"));
  const message=category==="same"||category==="similar"?text(i,"点一首歌，对照文件位置、大小和音质。不会删除或合并文件。","Tap a track to compare locations, sizes and quality. Files are never merged or removed."):
    editable?"":text(i,"请在音乐文件夹中检查存储或重新授权，然后重新扫描。","Check the music folder and permissions, then rescan.");
  return {title:text(i,...groups[category]),rows,actions,message,healthCategory:category,healthReport:report,
    showFolders:["lost","offline","access","unreadable","unindexed"].includes(category)};
}
definePlugin({home,show,
  compareCopies:i=>({message:text(i,"更新播放器后可对照文件。","Update the player to compare files.")}),
  reviewBatch:i=>({message:text(i,"请先勾选歌曲。","Select tracks first.")})});

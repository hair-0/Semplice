// SPDX-License-Identifier: GPL-3.0-only
const local=(i,zh,en)=>i.lang==="en"?en:zh;
const action=(title,method,data)=>({title,method,data});
const number=v=>Math.max(0,Number(v)||0);
const money=v=>"$"+Number(v).toFixed(4);
async function dashboard(i) {
  const {period="rolling",from,to}=i.data||{};
  const range={period,from,to};
  const reports=i.features?.reports===true;
  const {days=30,mode="model",metric="calls",offset=0}=i.data||{};
  const data=await semplice.statistics.summary({kind:"ai",days,mode,metric,offset,...range});
  const filter=(title,change,group,selected)=>({...action(title,"home",{...range,days,mode,metric,...change}),group,selected});
  const controls=[[1,local(i,"今日","Today")],[7,local(i,"近 7 天","7 days")],[30,local(i,"近 30 天","30 days")],[0,local(i,"全部","All")]]
    .map(([n,label])=>filter(label,{days:n,period:"rolling"},"period",period==="rolling" && days===n));
  const params={days,mode,metric,...range};
  const report=reports?{from:data.from,to:data.to,today:data.today,params,details:{...params,mode:"model"}}:null;
  if (reports) {
    for (const [name,zh,en] of [["week","本周","Week"],["month","本月","Month"],["year","本年","Year"]])
      controls.push(filter(local(i,zh,en),{period:name},"period",period===name));
    controls.push({title:local(i,"自选日期","Dates"),method:"pickPeriod",group:"period",selected:period==="custom"});
    controls.push({title:local(i,"分享报告","Share report"),method:"shareReport"});
  }
  const comparison=[];
  if (reports) {
    for (const [period,label] of [[data.previous,local(i,"较上期","Previous")],[data.yearAgo,local(i,"较去年同期","Year ago")]]) {
      if (!period) continue;
      const value=data.total[metric],prior=period.total[metric];
      const change=prior>0?(value-prior)*100/prior:null;
      comparison.push({label,value:change==null?"–":(change>0?"+":"")+change.toFixed(1)+"%"});
    }
  }
  const metrics={calls:local(i,"调用次数","Calls"),tokens:"Token",cost:local(i,"已知费用","Known cost")};
  for (const [k,name] of Object.entries(metrics)) controls.push(filter(name,{metric:k},"metric",metric===k));
  const dimensions=[filter(local(i,"按模型","Models"),{mode:"model"},"dimension",mode==="model"),
    filter(local(i,"按功能","Tasks"),{mode:"task"},"dimension",mode==="task")];
  const actions=[action(local(i,"预算与单价","Budget & rates"),"settings"),action(local(i,"修改记录","History"),"history")];
  if (offset>0) actions.push(filter(local(i,"上一页","Previous"),{offset:offset-50}));
  if (data.more) actions.push(filter(local(i,"下一页","Next"),{offset:offset+50}));
  const amount=r=>money(r.cost)+(r.unknown?local(i," + 未知"," + unknown"):"");
  const point=r=>({label:r.label||"–",value:r[metric],
    detail:metric==="cost"?amount(r):metric==="calls"?r.calls+local(i," 次 · 失败 "," calls · Failed ")+r.failures:r.tokens+" tokens",
    failed:metric==="calls"?r.failures:0,unknown:metric==="cost"&&r.unknown>0});
  const shares=data.shares.map(point);
  if (data.other>0) shares.push({label:local(i,"其他","Other"),value:data.other,detail:metric==="cost"?money(data.other):String(data.other)});
  const rows=data.rows.map(r=>({title:r.label||"–",subtitle:[r.calls+local(i," 次"," calls"),r.failures+local(i," 次失败"," failed"),
    r.tokens+" tokens",(r.durationMs/1000).toFixed(1)+"s",amount(r)].join(" · ")}));
  const {calls,failures,cost,unknown,tokens,durationMs}=data.total;
  if (reports) {
    comparison.push({label:local(i,"平均耗时","Avg latency"),value:calls?(durationMs/1000/calls).toFixed(2)+"s":"–"});
    if (data.budget>0) comparison.push({label:local(i,"本月已知费用 / 预算","Monthly known cost / budget"),value:money(data.spent)+" / "+money(data.budget)});
    const names={NETWORK:["网络","Network"],RATE_LIMIT:["限流","Rate limit"],CONFIGURATION:["配置","Configuration"],
      CANCELLED:["取消","Cancelled"],PROTOCOL:["响应格式","Response"],AUTH:["认证","Access"]};
    for (const issue of data.issues||[]) rows.push({title:local(i,"失败原因 · ","Failure · ")+
      (Object.hasOwn(names,issue.name)?local(i,...names[issue.name]):issue.name),subtitle:String(issue.count),bar:issue.count/Math.max(1,failures)});
  }
  const budgetNotice=data.budget>0 && data.spent>=.8*data.budget ?
    local(i,"本月已知费用已达预算的 ","Known costs have reached ")+Math.floor(data.spent*100/data.budget)+local(i,"% 。","% of the monthly budget. "):"";
  return {title:local(i,"AI 统计","AI statistics"),toolbar:controls,actions,rows,replace:!i.data?.drill,report,
    message:budgetNotice+(!calls?local(i,"本时段暂无调用记录。","No calls in this period."):
      unknown?local(i,"有 ","Cost unknown for ")+unknown+local(i," 次调用费用未知，未计入费用图。"," calls. Excluded from cost charts."):""),
    metrics:[{label:metrics.calls,value:String(calls)},{label:local(i,"成功率","Success"),value:calls?((calls-failures)*100/calls).toFixed(1)+"%":"–"},
      {label:"Token",value:String(tokens)},{label:local(i,"耗时","Latency"),value:(durationMs/1000).toFixed(1)+"s"},
      {label:metrics.cost,value:money(cost)},{label:local(i,"失败次数","Failed"),value:String(failures)},...comparison],
    charts:[
      {kind:"line",title:metrics[metric]+local(i,"趋势"," trend"),points:data.timeline.map(point),drill:reports},
      {kind:"ring",controls:dimensions,title:mode==="model"?local(i,"模型占比","Model share"):local(i,"功能占比","Task share"),points:shares},
      {kind:"calendar",title:local(i,"AI 使用足迹 · 过去一年","AI activity · past year"),points:data.calendar.map(point),drill:reports}
    ]};
}
async function home(i) {
  if (i.features?.statsSummary) return dashboard(i);
  const {days=30,mode="model"}=i.data||{};
  const data=await semplice.statistics.ai({days});
  const totals=new Map();
  let spent=0,unknown=0,calls=0,failures=0;
  for (const r of data) {
    const name=r[mode]||"–",n=number(r.calls)||1;
    const bucket=totals.get(name)||{name,n:0,tokens:0,ms:0,cost:0,unknown:0,failed:0};
    bucket.n+=n;calls+=n;
    bucket.tokens+=number(r.tokens);
    bucket.ms+=number(r.durationMs);
    const bad=r.success===false?n:number(r.failures);
    bucket.failed+=bad;failures+=bad;
    if (r.cost==null || Number(r.cost)<0) {unknown+=n;bucket.unknown+=n;}
    else {spent+=number(r.cost);bucket.cost+=number(r.cost);}
    totals.set(name,bucket);
  }
  const rows=[...totals.values()].sort((a,b)=>b.n-a.n).map(t=>({
    title:t.name,bar:t.n/Math.max(calls,1),
    subtitle:[t.n+local(i," 次"," calls"),t.failed+local(i," 次失败"," failed"),t.tokens+" tokens",
      (t.ms/1000).toFixed(1)+"s",money(t.cost)+(t.unknown?" + ?":"")].join(" · ")
  }));
  const periods=[[7,local(i,"近 7 天","7 days")],[30,local(i,"近 30 天","30 days")],[0,local(i,"全部","All")]];
  const actions=periods.map(([d,name])=>action((days===d?"✓ ":"")+name,"home",{days:d,mode}));
  actions.push(action(mode==="model"?local(i,"按功能","Group by task"):local(i,"按模型","Group by model"),"home",{days,mode:mode==="model"?"task":"model"}),
    action(local(i,"预算与单价","Budget & rates"),"settings"),action(local(i,"修改记录","History"),"history"));
  let message=calls+local(i," 次调用 · 失败 "," calls · Failed ")+failures+local(i," · 已知费用估算 "," · Estimated known cost ")+money(spent);
  if (unknown) message+=local(i," · 费用未知 "," · Cost unknown for ")+unknown;
  return {title:local(i,"AI 统计","AI statistics"),rows,actions,message};
}
async function settings(i) {
  const prefs=await semplice.statistics.configure({});
  const prices=JSON.parse(prefs.prices||"{}");
  const keys=[...new Set([...(prefs.models||[]),...Object.keys(prices)])];
  const key=i.data?.key??keys[0]??"";
  const price=Object.hasOwn(prices,key)?prices[key]:{};
  const advanced=i.data?.advanced===true;
  const rate=(key,label)=>({key,label,value:price[key]==null?"":String(price[key])});
  const fields=[{key:"budget",label:local(i,"每月预算 USD · 0 关闭","Monthly budget USD · 0 disables"),value:String(prefs.budget||0)}];
  if (advanced) fields.push({key:"prices",label:local(i,"全部单价 JSON","All prices · JSON"),value:prefs.prices||"{}"});
  else fields.push({key:"model",label:local(i,"服务商 / 模型","Provider / model"),value:key},
    rate("input",local(i,"输入 · USD / 百万 Token","Input · USD per million tokens")),
    rate("output",local(i,"输出 · USD / 百万 Token","Output · USD per million tokens")),
    rate("audioMinute",local(i,"音频 · USD / 分钟","Audio · USD per minute")));
  const toggle=(title,value)=>({...action(title,"settings",{key,advanced:value}),group:"rate",selected:advanced===value});
  return {title:local(i,"预算与单价","Budget & rates"),fields,
    toolbar:[toggle(local(i,"单个模型","Model"),false),toggle(local(i,"高级 JSON","Advanced JSON"),true)],
    hint:local(i,"按实际调用名称计价，空白表示未知。仅影响之后的调用。","Match the exact provider / model. Leave unknown rates empty. Applies to future calls."),
    actions:[action(local(i,"保存","Save"),"save",{advanced})],
    rows:advanced?[]:keys.map(model=>({...action(model,"settings",{key:model}),
      subtitle:Object.hasOwn(prices,model)?local(i,"已设置","Configured"):local(i,"待设置","No rates")}))};
}
function validRates(list) {
  return list && typeof list==="object" && !Array.isArray(list) && Object.keys(list).length<=500 &&
    Object.entries(list).every(([k,v])=>k.length>0 && k.length<=300 && v && typeof v==="object" && !Array.isArray(v) &&
      Object.entries(v).every(([field,price])=>["input","output","audioMinute"].includes(field) &&
        (price===null || Number.isFinite(price) && price>=0 && price<=1e9)));
}
async function save(i) {
  const fields=i.fields||{};
  const budget=Number(fields.budget);
  let list;
  if (i.data?.advanced || Object.hasOwn(fields,"prices")) {
    try {list=JSON.parse(fields.prices||"{}");} catch (_) {throw Error("INVALID");}
  } else {
    const prefs=await semplice.statistics.configure({});
    list=Object.assign(Object.create(null),JSON.parse(prefs.prices||"{}"));
    const key=(fields.model||"").trim();
    const record={};
    for (const field of ["input","output","audioMinute"]) {
      const raw=String(fields[field]??"").trim();
      if (raw) record[field]=Number(raw);
    }
    if (Object.keys(record).length) list[key]=record;
    else if (key) delete list[key];
  }
  if (!Number.isFinite(budget) || budget<0 || budget>1e9 || !validRates(list)) throw Error("INVALID");
  await semplice.statistics.configure({budget,prices:JSON.stringify(list)});
  return home({...i,data:{}});
}
async function history(i) {
  const entries=await semplice.statistics.history({});
  const rows=entries.map(r=>({title:r.title,subtitle:[r.detail,r.localTime||(r.time?new Date(r.time).toISOString().slice(0,16).replace("T"," "):"")].filter(Boolean).join(" · "),
    actions:[action(local(i,"查看与撤销","Review & undo"),"confirm",r)]}));
  return {title:local(i,"修改记录","History"),rows};
}
function confirm(i) {
  return {title:local(i,"撤销这次修改？","Undo this change?"),rows:[{title:i.data.title,subtitle:i.data.detail}],
    actions:[action(local(i,"撤销","Undo"),"undo",{id:i.data.id}),action(local(i,"取消","Cancel"),"history")]};
}
definePlugin({home,settings,save,history,confirm,async undo(i){await semplice.statistics.undo({id:i.data.id});return history(i);}});

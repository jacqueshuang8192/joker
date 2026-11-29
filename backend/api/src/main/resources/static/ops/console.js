'use strict';
const el=id=>document.getElementById(id);
const fields=form=>Object.fromEntries(new FormData(form));
async function api(path,body){
  const options={credentials:'same-origin',cache:'no-store',headers:{'X-Joker-Ops':'1'}};
  if(body!==undefined){options.method='POST';options.headers['Content-Type']='application/json';options.body=JSON.stringify(body);}
  const r=await fetch(path,options);
  if(!r.ok){if(r.status===401) show(null);throw new Error(({401:'请核对账号密码或重新登录',403:'当前岗位没有此权限',429:'尝试过于频繁，请稍后再试'})[r.status]||'操作失败，请检查输入或服务日志');}
  return r.headers.get('content-type')?.includes('json')?r.json():null;
}
function show(role){
  el("editor").hidden=true;el("editFields").replaceChildren();
  el('workspace').hidden=!role;el('login').hidden=!!role;el('logout').hidden=!role;
  document.querySelectorAll('[data-role]').forEach(n=>n.hidden=!role||(role!=='admin'&&role!==n.dataset.role));
  document.querySelectorAll('article').forEach(n=>n.replaceChildren());
}
function run(action){return async event=>{event?.preventDefault();el('message').textContent='';try{await action(event);}catch(e){el('message').textContent=e.message;}};}
function renderChannels(values){
  const panel=el('channels');panel.replaceChildren();
  for(const [key,title] of Object.entries({wechatLogin:'微信登录',recharge:'充值'})){
    const btn=document.createElement('button');btn.textContent=title+(values[key]?' · 已开启，点击关闭':' · 已关闭，点击开启');
    btn.onclick=run(async()=>{btn.disabled=true;try{renderChannels(await api('channels/'+key,{enabled:!values[key]}));}finally{btn.disabled=false;}});
    panel.append(btn);
  }
}
function rows(container,list){
  if(!list.length){const p=document.createElement('p');p.textContent='没有匹配的记录';container.append(p);return;}
  const table=document.createElement('table'),header=table.createTHead().insertRow(),keys=Object.keys(list[0]);
  for(const key of keys){const cell=document.createElement('th');cell.textContent=key;header.append(cell);}
  const body=table.createTBody();
  for(const item of list){const row=body.insertRow();for(const key of keys) row.insertCell().textContent=item[key]??'';}
  container.append(table);
}
async function enter(role){show(role);if(role==='admin')renderChannels(await api('../public/channels'));}
el('credentials').onsubmit=run(async e=>{const form=e.target;const result=await api('login',fields(form));form.reset();await enter(result.role);});
el('logout').onclick=run(async()=>{await api('logout',{});show(null);});
el('state').onsubmit=run(async e=>{const form=e.target, data=fields(form);if(!confirm('确认变更玩家 '+data.uid+' 的账号状态？'))return;await api('players/'+encodeURIComponent(data.uid)+'/state',{banned:data.banned==='true',reason:data.reason});form.reset();el('message').textContent='账号状态已更新';});
for(const form of document.querySelectorAll('[data-query]')) form.onsubmit=run(async()=>{
  const data=await api(form.dataset.query+'?'+new URLSearchParams(fields(form)));
  const dest=form.parentElement.querySelector('article');dest.replaceChildren();
  if(Array.isArray(data))rows(dest,data);else for(const list of Object.values(data))rows(dest,list);
});
api('session').then(s=>enter(s.role)).catch(()=>show(null));

const columns={
  news:{name:'标题',type:'公告类型',content:'正文',start_date:'开始时间',end_date:'结束时间',status:'发布状态（2 发布）'},
  versions:{type:'大厅类型（2）',version:'版本号',change_content:'更新说明',update_url:'下载地址',mani_url:'清单地址',is_manual:'手动更新（0 或 1）',status:'发布状态（2 发布）'},
  products:{goodsname:'商品名',cardnum:'每份数量',goodsprice:'价格（元）',category_type:'分类',goodsstatus:'上架（1 上架）',photo:'图片地址'},
  exchanges:{name:'商品名',price:'兑换积分',category_type:'兑换类别（1）',status:'上架（1 上架）'},
  tasks:{task_id:'任务编号',parent_id:'父任务编号',squence:'阶段',task_name:'任务名',task_describe:'任务说明',task_term:'达成条件',gift:'奖励配置',status:'启用（1 启用）'},
  pools:{game_id:'游戏编号',title:'活动名',starts_at:'报名开始',ends_at:'报名截止',enabled:'启用（1 启用）'}
};
let editId=null;
function edit(row={}){
  const kind=el('catalog').value, dest=el('editFields');
  dest.replaceChildren();editId=row.record_id??null;el('editing').textContent=editId===null?'新建记录':'编辑记录 '+editId;
  for(const [key,caption] of Object.entries(columns[kind])){
    const label=document.createElement('label'), input=document.createElement('input');
    label.textContent=caption;input.name=key;input.value=typeof row[key]==='boolean'?Number(row[key]):row[key]??'';
    if(['starts_at','ends_at','start_date','end_date'].includes(key)) {input.type='datetime-local';input.value=input.value.replace(' ','T').slice(0,19);input.step=1;}
    if(editId===null && kind==='versions' && key==='type')input.value='2';
    if(editId===null && kind==='exchanges' && key==='category_type')input.value='1';
    label.append(input);dest.append(label);
  }
  el('editor').hidden=false;
}
async function browse(){
  const kind=el('catalog').value;
  const items=await api('content/'+kind+'?before='+encodeURIComponent(el('before').value||'0'));
  const dest=el('catalogResults');dest.replaceChildren();
  rows(dest,items.map(item=>Object.fromEntries([['编号',item.record_id],...Object.entries(columns[kind]).map(([key,label])=>[label,item[key]])])));
  const table=dest.querySelector('tbody');
  if(table) [...table.rows].forEach((row,i)=>{const button=document.createElement('button');button.textContent='编辑';button.onclick=()=>edit(items[i]);row.insertCell().append(button);});
}
el('browse').onsubmit=run(browse);
el('catalog').onchange=()=>{el('editor').hidden=true;el('catalogResults').replaceChildren();el('before').value='';};
el('create').onclick=()=>edit();
el('editor').onsubmit=run(async e=>{await api('content/'+el('catalog').value,{id:editId,values:fields(e.target)});el('editor').hidden=true;await browse();el('message').textContent='已保存';});
el('ticket').onsubmit=run(async e=>{const v=fields(e.target);await api('cases',{...v,uid:Number(v.uid),room:v.room?Number(v.room):null});e.target.reset();el('message').textContent='已登记工单';});
el('resolve').onsubmit=run(async e=>{const v=fields(e.target);await api('cases/'+encodeURIComponent(v.id)+'/resolve',{resolution:v.resolution});e.target.reset();el('message').textContent='已结单';});

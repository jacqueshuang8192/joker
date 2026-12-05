import React, { useState } from "react";
import { Action, Load, Pager, Panel, Table, useLoad } from "./ui";
import { allowed, Dialog, Form, Tabs } from "./controls";
import { request, query } from "./api";
import { Tickets } from "./ServiceDesk";
import { channels, outcomes } from "./Finance";

const base = "workbench/duty/";
const queues = {
  cases: ["客服工单", "tickets", "tickets", "工单类别"],
  unassigned: ["收款待归属", "ledger", "financeWrite", "商户单号"],
  recon: ["对账差异", "ledger", "financeWrite", "商户单号"],
  redemptions: ["待核销兑换", "content", "fulfill", "兑换商品"],
};
const scopes = {all:"全部待办",mine:"我认领的",unclaimed:"待认领",stale:"24 小时未跟进"};
const labels = { reference:"来源记录", owner:"经办人", duration:"积压时长", handoff:"最近处理记录", lastOperator:"说明人",updated_at:"最近跟进时间",
  result:"差异原因",amount:"原单金额（元）", billAmount:"渠道金额（元）", localAmount:"本地金额（元）",businessDay:"营业日", channel:"对账渠道" };
const columns = {
  cases:["uid"],unassigned:["uid","amount"],recon:["businessDay","channel","result","billAmount","localAmount"],redemptions:["uid"]
};
const actions = { claim:"我来认领", release:"交回待办", note:"写交接", unassigned:"登记收款渠道", recon:"登记核查结论", redemptions:"确认核销" };
const note = (label,maxLength) => ({name:"note",label,type:"textarea",maxLength});
const forms = {
  claim:[], release:[note("交回说明",500)], note:[note("交接说明",500)],
  unassigned:[{name:"channel",label:"核实的渠道",options:{"":"请选择渠道",...channels}},{name:"evidence",label:"凭证编号或核查依据",type:"textarea",maxLength:180}],
  recon:[note("核查结论",300)], redemptions:[]
};

function DutyQueue({ identity, kind }) {
  const [scope,setScope] = useState("all"), [pages,setPages] = useState([null]), [action,setAction] = useState(null);
  const resource = useLoad(query(base+kind,{scope,before:pages.at(-1)}));
  const writer=allowed(identity,queues[kind][2]);
  const close=()=>{ setAction(null); resource.reload(); };
  function open(mode,row) { setAction({mode,row}); }
  function save(data) {
    const {mode,row}=action;
    if(mode==="unassigned") return request("workbench/finance/unassigned/"+row.id+"/attribute",data);
    if(mode==="recon") return request("workbench/finance/items/"+row.id+"/resolve",data);
    if(mode==="redemptions") return request("workbench/redemptions/fulfill",{id:row.id});
    return request(base+kind+"/"+row.id+"/handoff",{action:mode,revision:row.revision,note:data.note});
  }
  function details(row) {
    return <div className="op-inline"><Action onClick={()=>open("source",row)}>{kind==="cases"?"处理工单":"查看原记录"}</Action>
      {writer && kind!=="cases" && <>
        {!row.owner && <Action onClick={()=>open("claim",row)}>认领</Action>}
        {row.owner===identity.username && <Action onClick={()=>open("release",row)}>交回</Action>}
        <Action onClick={()=>open("note",row)}>写交接</Action>
      </>}</div>;
  }
  const original=action?.row;
  return <>
    <div className="op-subbar">
      <Tabs label="值班范围" items={scopes} value={scope} onChange={s=>{setScope(s);setPages([null]);}}/>
      <Action onClick={()=>resource.reload()}>刷新待办</Action>
    </div>
    <Load state={resource}>{rows=>{
      const visible=rows.slice(0,25).map(row=>({...row,updated_at:row.lastActivity,duration:row.pendingHours==null||row.pendingHours<0?"时间未知":row.pendingHours+" 小时"}));
      return <><Table title={queues[kind][0]} rows={visible} columns={["id","reference","owner","duration","handoff","lastOperator","updated_at"]}
        labels={{...labels,reference:queues[kind][3]}} empty="当前范围内没有待办。" action={details}/>
        <Pager page={pages.length-1} more={rows.length>25} change={p=>setPages(p<pages.length-1?pages.slice(0,-1):[...pages,visible.at(-1).id])}/></>;
    }}</Load>
    {action?.mode==="source" && <Dialog size={kind==="cases"?"xl":"lg"} wide={kind!=="cases"} title={queues[kind][0]+" · #"+original.id} onClose={close}>
      {kind==="cases" ? <Tickets identity={identity} initialId={original.id}/> : <>
        <Table title="原业务记录" rows={[{...original,result:outcomes[original.result]||original.result,channel:channels[original.channel]||original.channel}]}
          columns={["id","reference",...columns[kind],"owner","handoff","lastOperator","updated_at"]} labels={{...labels, reference:queues[kind][3]}}/>
        {writer && <Action onClick={()=>open(kind,original)}>{actions[kind]}</Action>}
      </>}
    </Dialog>}
    {action && action.mode!=="source" && <Dialog title={actions[action.mode]+" · "+original.id}
      note={queues[kind][0]+" · "+(original.reference||"无来源编号")+(original.uid?" · 玩家 "+original.uid:"")} onClose={close}>
      <Form fields={forms[action.mode]} onSave={save} onDone={close} close={close} submit={actions[action.mode]}
        confirmText={action.mode==="redemptions"?"确认物品已经交付给该玩家并核销这条兑换记录？":null}/>
    </Dialog>}
  </>;
}

export function DutyDesk({ identity }) {
  const options=Object.fromEntries(Object.entries(queues).filter(([, [,read,write]])=>allowed(identity,read)||allowed(identity,write)).map(([k,[title]])=>[k,title]));
  const [selected,setSelected]=useState(null);
  const kind=selected??Object.keys(options)[0];
  if(!kind) return null;
  return <Panel title="值班待办与交接" hint="按业务查找尚未处理的记录。完成原业务后，待办自动移出。">
    <Tabs label="待办来源" items={options} value={kind} onChange={setSelected}/>
    <DutyQueue key={kind} identity={identity} kind={kind}/>
  </Panel>;
}

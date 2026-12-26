import React, { useState } from "react";
import { Action, Badge, Button, Load, Message, Pager, Panel, Table, useLoad, useTask } from "./ui";
import { allowed, Dialog, Form, Tabs } from "./controls";
import { request, query } from "./api";
import { notify } from "./feedback";
import { ClubOverview, RoomLookup, Tickets } from "./ServiceDesk";
import { PlayerProfile } from "./PlayerProfile";
import { channels, outcomes } from "./Finance";
import SlaMetrics from "./SlaMetrics";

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

function DutyQueue({ identity, kind, onCountsChanged, navigate }) {
  const [scope,setScope] = useState("all"),
    [pages,setPages] = useState([null]),
    [action,setAction] = useState(null),
    [profileUid,setProfileUid] = useState(null),
    [draftQ,setDraftQ] = useState(""),
    [keyword,setKeyword] = useState("");
  const convertTask = useTask();
  const claimTask = useTask();
  const resource = useLoad(query(base+kind,{scope,before:pages.at(-1),q:keyword||undefined}));
  const writer=allowed(identity,queues[kind][2]);
  const canViewPlayers = allowed(identity, "players");
  const roomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;
  const canCreateOrderCase =
    allowed(identity, "tickets") &&
    allowed(identity, "players") &&
    allowed(identity, "orders");
  const broadcastAlerts = () =>
    window.dispatchEvent(new Event("joker:support-updated"));
  // 取消弹窗仅关闭视图，不再无谓触发 3 路刷新；真正写操作成功后才调用 onMutated
  const dismiss = () => setAction(null);
  const onMutated = () => { setAction(null); resource.reload(); onCountsChanged?.(); broadcastAlerts(); };
  function open(mode,row) { setAction({mode,row}); }
  function save(data) {
    const {mode,row}=action;
    if(mode==="unassigned") return request("workbench/finance/unassigned/"+row.id+"/attribute",data);
    if(mode==="recon") return request("workbench/finance/items/"+row.id+"/resolve",data);
    if(mode==="redemptions") return request("workbench/redemptions/fulfill",{id:row.id});
    return request(base+kind+"/"+row.id+"/handoff",{action:mode,revision:row.revision,note:data.note});
  }
  async function quickClaim(row) {
    await claimTask.run(async () => {
      await request(base + kind + "/" + row.id + "/handoff", {
        action: "claim",
        revision: row.revision,
        note: "",
      });
      notify(`已认领 ${queues[kind][0]} #${row.id}。`);
      resource.reload();
      onCountsChanged?.();
      broadcastAlerts();
    });
  }
  async function convertOrderToCase(row) {
    if (!row.uid) return;
    await convertTask.run(async () => {
      const created = await request(`workbench/players/${row.uid}/orders/${row.id}/case`, {});
      notify(`已关联订单核查工单 #${created.id}。`);
      onCountsChanged?.();
      broadcastAlerts();
      if (navigate) navigate("tickets", { tab: "cases", caseId: created.id });
    });
  }
  function details(row) {
    return <div className="op-inline"><Action onClick={()=>open("source",row)}>{kind==="cases"?"处理工单":"查看原记录"}</Action>
      {kind==="unassigned" && canCreateOrderCase && row.uid && (
        <Action disabled={convertTask.busy} onClick={()=>convertOrderToCase(row)}>转核查工单</Action>
      )}
      {writer && kind!=="cases" && <>
        {!row.owner && <Action disabled={claimTask.busy} onClick={()=>quickClaim(row)}>快捷认领</Action>}
        {row.owner===identity.username && <Action onClick={()=>open("release",row)}>交回</Action>}
        <Action onClick={()=>open("note",row)}>写交接</Action>
      </>}</div>;
  }
  const original=action?.row;
  const tableColumns = kind === "recon"
    ? ["id","reference","owner","duration","handoff","lastOperator","updated_at"]
    : ["id","uid","reference","owner","duration","handoff","lastOperator","updated_at"];
  return <>
    <div className="op-subbar">
      <Tabs label="值班范围" items={scopes} value={scope} onChange={s=>{setScope(s);setPages([null]);}}/>
      <div className="op-inline">
        <form
          className="op-inline"
          onSubmit={(e) => {
            e.preventDefault();
            const next = draftQ.trim();
            const unchanged = next === keyword && pages.length === 1 && pages[0] === null;
            setKeyword(next);
            setPages([null]);
            if (unchanged) resource.reload();
          }}
        >
          <div className="filter-input">
            <input
              type="search"
              value={draftQ}
              onChange={(e) => {
                const v = e.target.value;
                setDraftQ(v);
                if (!v && keyword) {
                  setKeyword("");
                  setPages([null]);
                }
              }}
              maxLength={64}
              placeholder="搜单号 / UID / 经办人"
              aria-label="搜索值班待办"
            />
          </div>
          <Button htmlType="submit">筛选</Button>
          {(keyword || draftQ) && <Action onClick={()=>{setDraftQ("");setKeyword("");setPages([null]);}}>清除</Action>}
        </form>
        <a
          className="op-link"
          href={query(base+kind+".csv",{scope,q:keyword||undefined})}
          download
        >
          导出交接单（CSV）
        </a>
        <Action onClick={()=>{resource.reload();onCountsChanged?.();}}>刷新待办</Action>
      </div>
    </div>
    <Message value={convertTask.message || claimTask.message} onClose={()=>{convertTask.clearMessage();claimTask.clearMessage();}} />
    <Load state={resource}>{rows=>{
      const visible=rows.slice(0,25).map(row=>{
        const hrs = row.pendingHours ?? row.pending_hours;
        const unread = Number(row.staffUnread ?? row.staff_unread) || 0;
        return {
          ...row,
          businessDay: row.businessDay ?? row.business_day,
          billAmount: row.billAmount ?? row.bill_amount,
          localAmount: row.localAmount ?? row.local_amount,
          lastOperator: row.lastOperator ?? row.last_operator,
          updated_at: row.lastActivity ?? row.last_activity,
          duration: hrs==null||hrs<0?"时间未知":hrs+" 小时",
          referenceDisplay: kind === "cases" ? (
            <span>
              <strong>{row.reference}</strong>
              {row.title ? " · " + row.title : ""}
              {unread > 0 && <> <Badge tone="bad">新回复 {unread}</Badge></>}
            </span>
          ) : row.reference,
        };
      });
      return <><Table title={queues[kind][0]} rows={visible}
        columns={tableColumns}
        renderers={{
          uid: (v) =>
            v && canViewPlayers ? (
              <Action onClick={() => setProfileUid(String(v))}>{v}</Action>
            ) : (
              v
            ),
          reference: (_, r) => r.referenceDisplay,
        }}
        labels={{...labels,reference:queues[kind][3]}} empty="当前范围内没有待办。" action={details}/>
        <Pager page={pages.length-1} more={rows.length>25} count={visible.length} change={p=>setPages(p<pages.length-1?pages.slice(0,-1):[...pages,visible.at(-1).id])}/></>;
    }}</Load>
    {action?.mode==="source" && <Dialog size={kind==="cases"?"xl":"lg"} wide={kind!=="cases"} title={queues[kind][0]+" · #"+original.id} onClose={kind==="cases"?onMutated:dismiss}>
      {kind==="cases" ? <Tickets identity={identity} initialId={original.id} navigate={navigate}/> : <>
        <Table title="原业务记录" rows={[{...original,result:outcomes[original.result]||original.result,channel:channels[original.channel]||original.channel}]}
          columns={["id","reference",...columns[kind],"owner","handoff","lastOperator","updated_at"]} labels={{...labels, reference:queues[kind][3]}}/>
        {writer && <Action onClick={()=>open(kind,original)}>{actions[kind]}</Action>}
      </>}
    </Dialog>}
    {action && action.mode!=="source" && <Dialog title={actions[action.mode]+" · "+original.id}
      note={queues[kind][0]+" · "+(original.reference||"无来源编号")+(original.uid?" · 玩家 "+original.uid:"")} onClose={dismiss}>
      <Form fields={forms[action.mode]} onSave={save} onDone={onMutated} close={dismiss} submit={actions[action.mode]}
        confirmText={action.mode==="redemptions"?"确认物品已经交付给该玩家并核销这条兑换记录？":null}/>
    </Dialog>}
    {profileUid && canViewPlayers && (
      <Dialog
        wide
        title={"玩家服务档案 · UID " + profileUid}
        onClose={() => setProfileUid(null)}
      >
        <PlayerProfile
          uid={profileUid}
          identity={identity}
          RoomLookup={roomLookup}
          Tickets={Tickets}
          ClubOverview={ClubOverview}
          navigate={navigate}
        />
      </Dialog>
    )}
  </>;
}

export function DutyDesk({ identity, navigate }) {
  const queueOptions=Object.fromEntries(Object.entries(queues).filter(([, [,read,write]])=>allowed(identity,read)||allowed(identity,write)).map(([k,[title]])=>[k,title]));
  const [selected,setSelected]=useState(null);
  const firstQueue = Object.keys(queueOptions)[0];
  const options = firstQueue ? { ...queueOptions, sla: "SLA 效能" } : {};
  const kind = selected ?? firstQueue;
  const counts = useLoad(firstQueue ? "workbench/duty/counts" : null);
  if(!firstQueue) return null;
  return <Panel title="值班待办与交接" hint="按业务查找尚未处理的记录。完成原业务后，待办自动移出。">
    <Tabs label="待办来源" items={options} badges={counts.data || {}} value={kind} onChange={(next) => { setSelected(next); if (next !== "sla") counts.reload(); }}/>
    {kind === "sla" ? (
      <SlaMetrics focus="duty" navigate={navigate} />
    ) : (
      <DutyQueue key={kind} identity={identity} kind={kind} onCountsChanged={counts.reload} navigate={navigate}/>
    )}
  </Panel>;
}

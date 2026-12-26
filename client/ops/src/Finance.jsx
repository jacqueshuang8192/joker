import { SelectControl } from "./SelectControl";
import React, { useRef, useState } from "react";
import { Action, Button, Field, Load, Message, Pager, Panel, SummaryStrip, Table, useLoad, useTask } from "./ui";
import { Dialog, Form, Report, SelectView, Tabs, noteField, uuidV4 } from "./controls";
import { query, request } from "./api";
import { confirmAction, notify } from "./feedback";
import TrendCharts, { hasTrendPermission } from "./TrendCharts";
import AgentTree from "./AgentTree";

const base = "workbench/finance/";
export const channels = { qilin:"麒麟", "980":"980", biqi:"比奇", rongzhou:"融州", mazhifu:"码支付", junfutong:"骏付通", shanyun:"闪云" };
export const outcomes = {
  matched:"一致", missing_order:"本地无订单", missing_receipt:"渠道账单缺单", unpaid:"本地未到账",
  amount:"金额不同", channel:"渠道不符或未记录", date:"到账日不同或未知", ambiguous:"本地商户单号重复",
};
const labels = {
  shortBatch:"批次编号", channel:"支付渠道", business_day:"营业日", bill_count:"渠道收款笔数", issue_count:"差异笔数",
  created_by:"导入人", order_no:"商户单号", bill_amount:"渠道金额（元）", local_id:"本地订单 ID",
  local_amount:"本地金额（元）", local_channel:"本地渠道", local_paid_at:"本地到账时间（北京时间）", result:"核查结果",
  resolution:"处理结论", resolved_by:"经办人", resolved_at:"处理时间", agent_id:"代理编号",
  payer_count:"直属付款人数", order_count:"直属订单数", paid_amount:"直属实收（元）",
  commission_cents:"本人三级返佣合计（分）", commission_yuan:"本人三级返佣合计（元）", player_id:"玩家 UID", source_kind:"凭据类型",
  source_id:"凭据编号", direct_orders:"直属订单数",
};
const yesterday = () => new Intl.DateTimeFormat("sv-SE",{timeZone:"Asia/Shanghai"}).format(Date.now()-86400000);
const beijing = new Intl.DateTimeFormat("zh-CN", {timeZone:"Asia/Shanghai",dateStyle:"short",timeStyle:"medium"});

function PageRows({ rows, page, setPage, columns, labels: tableLabels = labels, action, empty, title }) {
  const visible = rows.slice(0,50);
  return <>
    <Table title={title} rows={visible} columns={columns} labels={tableLabels} action={action} empty={empty}/>
    <Pager page={page} count={visible.length} more={rows.length>50} change={setPage}/>
  </>;
}

function BatchDetails({ batch, writable, close, open }) {
  const [filter,setFilter]=useState("open"), [orderNo,setOrderNo]=useState(""), [page,setPage]=useState(0);
  const [resolve,setResolve]=useState(null);
  const refresh=useTask(), pending=useRef(null);
  const stamp = batch.created_at ? String(batch.created_at).replace("T"," ") : "";
  const reference = "批次 "+batch.id.slice(0,12)+" · "+stamp;
  const resource=useLoad(query(base+"batches/"+batch.id,{page,filter,orderNo}));
  return <Panel
    title={batch.business_day+" · "+(channels[batch.channel]||batch.channel)+" 对账明细"}
    hint={reference}
    action={<div className="op-inline">
      <a className="op-link" href={query(base+"batches/"+batch.id+"/export.csv",{filter,orderNo:orderNo||undefined})} download>导出明细（CSV）</a>
      {writable && <Button theme="solid" disabled={refresh.busy} onClick={async()=>{
        const ok = await confirmAction({
          title: "按当前订单重新核对",
          message: reference + "。将使用同一份渠道账单重新核对当前订单并生成新批次，原批次核查记录保留不变。",
          confirmLabel: "开始重新核对",
        });
        if (!ok) return;
        refresh.run(async()=>{
          pending.current ??= uuidV4();
          const created=await request(base+"batches/"+batch.id+"/recheck",{requestId:pending.current});
          pending.current=null;
          notify("已生成新的对账批次。");
          open(created);
        });
      }}>按当前订单重新核对</Button>}
      <Action onClick={close}>返回账单批次</Action>
    </div>}
  >
    <Message value={refresh.message}/>
    <Form inline fields={[
      {name:"filter",label:"核查状态",options:{open:"待处理",resolved:"已处理",issues:"全部差异",all:"全部记录"}},
      {name:"orderNo",label:"商户单号",optional:true,maxLength:255},
    ]} submit="查询" onSave={data=>{
      const nextOrderNo = data.orderNo.trim();
      if (data.filter === filter && nextOrderNo === orderNo && page === 0) {
        resource.reload();
      } else {
        setFilter(data.filter);setOrderNo(nextOrderNo);setPage(0);
      }
    }}/>
    <Load state={resource}>{rows=>{
      const formatted = rows.map(row=>({...row,
        resultCode:row.result,result:outcomes[row.result]||row.result,
        local_channel:row.local_channel ? (channels[row.local_channel]||row.local_channel) : null,
        local_paid_at:row.local_paid_at ? beijing.format(row.local_paid_at*1000) : null,
      }));
      const hasAction = writable && formatted.slice(0,50).some(row=>row.resultCode!=="matched" && !row.resolution);
      return <PageRows title="对账明细" rows={formatted} page={page} setPage={setPage} columns={["order_no","result","bill_amount","local_amount","local_id","local_channel","local_paid_at","resolution","resolved_by","resolved_at"]}
        action={hasAction ? row=>row.resultCode!=="matched" && !row.resolution && <Action onClick={()=>setResolve(row)}>登记处理结果</Action> : undefined}
        empty="当前筛选下没有账单明细。"/>;
    }}</Load>
    {resolve && <Dialog title="登记差异处理结果" note={reference+" · 商户单号 "+(resolve.order_no||"未记录")+"。此操作只记录核查结论。"} onClose={()=>setResolve(null)}>
      <Form fields={[{name:"note",label:"核查结论",type:"textarea",maxLength:300}]} submit="确认登记"
        onSave={data=>request(base+"items/"+resolve.id+"/resolve",data)} onDone={()=>{setResolve(null);resource.reload();}}/>
    </Dialog>}
  </Panel>;
}

function UnassignedOrders({ writable }) {
  const [page,setPage]=useState(0), [criteria,setCriteria]=useState({}), [selected,setSelected]=useState(null);
  const resource=useLoad(query(base+"unassigned",{...criteria,page}));
  return <Panel
    title="已付款待归属订单"
    hint="此处列出渠道为空的已付订单，包括未记录到账时间的旧单。请凭渠道账单或交易凭据核实。"
    action={<a className="op-link" href={query(base+"unassigned.csv",{orderNo:criteria.orderNo||undefined,day:criteria.day||undefined})} download>导出待归属订单（CSV）</a>}
  >
    <Form inline fields={[
      {name:"orderNo",label:"商户单号",maxLength:255,optional:true},
      {name:"day",label:"到账营业日",type:"date",optional:true},
    ]} submit="查询待归属订单" onSave={data=>{
      const next = {orderNo:data.orderNo.trim()||null,day:data.day||null};
      if (next.orderNo === (criteria.orderNo || null) && next.day === (criteria.day || null) && page === 0) {
        resource.reload();
      } else {
        setCriteria(next);setPage(0);
      }
    }}/>
    <Load state={resource}>{data=><>
      <p className="op-summary">符合条件的待归属订单 <strong>{data.total}</strong> 笔</p>
      <PageRows rows={data.rows.map(order=>({...order,local_id:order.orderid,local_amount:order.price,
        local_paid_at:order.callback_time ? beijing.format(order.callback_time*1000):null}))}
        columns={["local_id","order_no","player_id","local_amount","local_paid_at"]} title="历史待归属订单" page={page} setPage={setPage}
        action={writable ? row=><Action onClick={()=>setSelected(row)}>登记渠道</Action>:undefined} empty="当前范围内没有待归属订单。"/>
    </>}</Load>
    {selected && <Dialog title="登记已核实的付款渠道"
      note={"订单 "+(selected.order_no||"未记录")+" · 本地 ID "+selected.local_id+" · 原始金额 "+selected.local_amount+" 元。"} onClose={()=>setSelected(null)}>
      <Form fields={[
        {name:"channel",label:"核实的渠道",options:{"":"请选择渠道",...channels}},
        {name:"evidence",label:"凭证编号或核查依据",type:"textarea",maxLength:180},
      ]} initial={{channel:""}} submit="登记归属" onSave={data=>request(base+"unassigned/"+selected.local_id+"/attribute",data)}
        onDone={()=>{setSelected(null);setPage(0);resource.reload();}}/>
    </Dialog>}
  </Panel>;
}

export function Reconciliation({ writable }) {
  const [page,setPage]=useState(0), [day,setDay]=useState(""), [batch,setBatch]=useState(null), [upload,setUpload]=useState(false);
  const listing=useLoad(query(base+"batches",{page,day:day||null}));
  if(batch) return <BatchDetails key={batch.id} batch={batch} writable={writable} open={setBatch} close={()=>{setBatch(null);listing.reload();}}/>;
  return <><Panel title="渠道账单对账" action={writable && <Button theme="solid" onClick={()=>setUpload(true)}>导入渠道账单</Button>}>
    <Form inline fields={[{name:"day",label:"营业日",type:"date",optional:true}]} initial={{day}} submit="查询"
      onSave={data=>{
        if (data.day === day && page === 0) listing.reload();
        else { setDay(data.day);setPage(0); }
      }}/>
    <Load state={listing}>{rows=><PageRows rows={rows.map(row=>({...row,shortBatch:row.id.slice(0,12),channel_name:channels[row.channel]||row.channel}))} title="账单批次" page={page} setPage={setPage}
      columns={["shortBatch","business_day","channel_name","bill_count","issue_count","created_by","created_at"]}
      labels={{...labels,channel_name:"支付渠道"}}
      action={row=><Action onClick={()=>setBatch(row)}>核查明细</Action>}/>}</Load>
    {upload && <Dialog title="导入渠道收款账单" onClose={()=>setUpload(false)}
      note="使用北京时间完整营业日的 UTF-8 CSV，表头为 order_no,amount，金额单位为元。零收款日可上传仅含表头的文件。">
      <Form fields={[
        {name:"day",label:"营业日",type:"date",max:yesterday()},
        {name:"channel",label:"支付渠道",options:channels},
      ]} initial={{day:day||yesterday()}} submit="导入并核对"
        onSave={async(data,form)=>{
          const file=form.elements.namedItem("bill").files[0];
          if(!file || file.size>4000000) throw new Error("请选择 4 MB 以内的 CSV 文件。");
          const result=await request(base+"batches",{day:data.day,channel:data.channel,csv:await file.text()});
          return result;
        }}
        onDone={saved=>{setUpload(false);setBatch(saved);listing.reload();}}>
        <Field label="渠道账单"><input name="bill" type="file" accept=".csv,text/csv" required/></Field>
      </Form>
    </Dialog>}
  </Panel><UnassignedOrders writable={writable}/></>;
}

function Daily({ writable }) {
  const [day,setDay]=useState(yesterday), [agent,setAgent]=useState(""), [page,setPage]=useState(0);
  const [selected,setSelected]=useState(null), [detailPage,setDetailPage]=useState(0);
  const task=useTask();
  const report=useLoad(query(base+"agent-days",{day,agent:agent||null,page}));
  const detail=useLoad(selected ? query(base+"agent-details",{day,agent:selected,page:detailPage}) : null);
  if(selected) return <Panel title={day+" · 代理 "+selected+" 的入账明细"}>
    <Action onClick={()=>setSelected(null)}>返回第 {page+1} 页日报</Action>
    <Load state={detail}>{rows=><PageRows title="日报凭据" rows={rows.map(row=>({...row,
      source_kind:row.source_kind==="order"?"充值订单":"历史返佣流水",
      commission_yuan:((Number(row.commission_cents)||0)/100).toFixed(2),
    }))} page={detailPage} setPage={setDetailPage} columns={["source_kind","source_id","order_no","player_id","direct_orders","paid_amount","commission_yuan","commission_cents"]}/>}</Load>
  </Panel>;
  return <Panel
    title="代理经营日报"
    hint="营业日按北京时间计算。直属实收按订单登记的直属代理统计，返佣按分销流水中的实际受益人统计。"
    action={<div className="op-inline">
      <a className="op-link" href={query(base+"agent-days.csv",{day,agent:agent||undefined})} download>导出日报（CSV）</a>
      {writable && <Button theme="outline" disabled={task.busy} onClick={async()=>{
        const ok = await confirmAction({
          title: "补算代理经营日报",
          message: `确认按支付及返佣凭据重新补算 ${day} 的全量代理经营日报？原有日报汇总将被最新凭据覆盖。`,
          confirmLabel: "确认补算",
        });
        if (!ok) return;
        task.run(async()=>{
          await request(base+"agent-days",{day});report.reload();return "已重新生成 "+day+" 的日报。";
        });
      }}>补算 {day}</Button>}
    </div>}
  >
    <Form inline fields={[{name:"day",label:"营业日",type:"date",max:yesterday()},{name:"agent",label:"代理编号",optional:true,pattern:"[1-9][0-9]{0,17}"}]}
      initial={{day,agent}} submit="查看日报" onSave={data=>{
        if (data.day === day && data.agent === agent && page === 0) report.reload();
        else { setDay(data.day);setAgent(data.agent);setPage(0); }
      }}/>
    <Message value={task.message}/>
    <Load state={report}>{data=><>
      {data.runs.length>0 && <p className="op-summary">生成时间 <strong>{data.runs[0].generated_at}</strong> · 经办 {data.runs[0].generated_by}</p>}
      <PageRows title="代理日报" rows={data.rows.map(row=>({...row,commission_yuan:((Number(row.commission_cents)||0)/100).toFixed(2)}))} page={page} setPage={setPage}
        columns={["agent_id","payer_count","order_count","paid_amount","commission_yuan","commission_cents"]}
        empty={data.runs.length?"当前范围内没有入账记录。":"该营业日尚未生成日报。"}
        action={row=><Action onClick={()=>{setSelected(row.agent_id);setDetailPage(0);}}>查看凭据</Action>}/>
    </>}</Load>
  </Panel>;
}

export function DailyReports({ writable }) {
  return <SelectView items={{daily:"按日汇总",legacy:"历史日报"}}>{kind=>
    kind==="daily" ? <Daily writable={writable}/> :
      <Report kind="agentReports" title="历史日报" placeholder="输入代理编号查询"/>
  }</SelectView>;
}

const categoryLabels = { "0":"房卡套餐", "1":"金币（原钻石）", "3":"代理礼包", unknown:"未标记类别" };
const beijingOffsetDay = (daysAgo) => new Intl.DateTimeFormat("sv-SE",{timeZone:"Asia/Shanghai"}).format(Date.now()-daysAgo*86400000);
const todayBeijing = () => beijingOffsetDay(0);
const sevenDaysAgo = () => beijingOffsetDay(6);

/** 财务原始实收与渠道/商品结构汇总（不受展示改价与隐藏订单影响）。 */
export function RevenueSummary({ identity, navigate } = {}) {
  const [range,setRange]=useState(()=>({from:sevenDaysAgo(),to:todayBeijing()}));
  const summary=useLoad(query(base+"summary",range));
  function applyPreset(from, to) {
    if (range.from === from && range.to === to) summary.reload();
    else setRange({ from, to });
  }
  return <div className="op-stack"><Panel
    title="营收与支付渠道汇总"
    hint="严格按原始已到账订单（ims_tporders）统计北京时间区间内的真实入账结构。"
    action={<div className="op-inline">
      <Action onClick={()=>applyPreset(todayBeijing(), todayBeijing())}>今日</Action>
      <Action onClick={()=>applyPreset(beijingOffsetDay(1), beijingOffsetDay(1))}>昨日</Action>
      <Action onClick={()=>applyPreset(beijingOffsetDay(6), todayBeijing())}>近 7 日</Action>
      <Action onClick={()=>applyPreset(beijingOffsetDay(29), todayBeijing())}>近 30 日</Action>
    </div>}
  >
    <Form key={`${range.from}:${range.to}`} inline fields={[
      {name:"from",label:"起始日期",type:"date",max:todayBeijing()},
      {name:"to",label:"截止日期",type:"date",max:todayBeijing()},
    ]} initial={range} submit="汇总查询" onSave={d=>{
      if (d.from && d.to && d.from > d.to) throw new Error("起始日期不能晚于截止日期。");
      applyPreset(d.from, d.to);
    }}/>
    <Load state={summary}>{data=><div className="op-stack">
      <SummaryStrip label="财务区间核心指标" items={[
        {key:"amount",label:"区间实收总额",value:"¥ "+Number(data.totalAmount||0).toLocaleString("zh-CN",{minimumFractionDigits:2,maximumFractionDigits:2}),tone:"good"},
        {key:"orders",label:"已付订单笔数",value:Number(data.totalOrders)||0,tone:"info"},
        {key:"payers",label:"去重付费人数",value:Number(data.uniquePayers)||0,tone:"info"},
        {key:"settlements",label:"待审批代理结算",value:Number(data.pendingSettlements)||0,tone:Number(data.pendingSettlements)>0?"warn":"muted"},
      ]}/>
      <Table title="按支付渠道汇总" rows={(data.byChannel||[]).map(r=>({
        ...r,
        channel_label:r.channel==="unassigned"?"未归属渠道":(channels[r.channel]||r.channel),
      }))} columns={["channel_label","orderCount","amount"]}
        labels={{channel_label:"支付渠道",orderCount:"到账笔数",amount:"实收金额（元）"}}
        empty="该日期区间内暂无已付款订单。"/>
      <Table title="按商品类别汇总" rows={(data.byCategory||[]).map(r=>({
        ...r,
        category_label:categoryLabels[String(r.category)]||String(r.category),
      }))} columns={["category_label","orderCount","amount"]}
        labels={{category_label:"商品类别",orderCount:"到账笔数",amount:"实收金额（元）"}}
        empty="该日期区间内暂无已付款商品统计。"/>
    </div>}</Load>
  </Panel>
  {identity && hasTrendPermission(identity) && (
    <TrendCharts identity={identity} navigate={navigate} focus="revenue" />
  )}
  </div>;
}

const settlementStateLabels = { pending:"待审批", approved:"已通过", rejected:"已驳回" };
const settlementKindLabels = { withdraw:"分佣提现", stock_exchange:"兑换房卡库存" };

/** 财务工作台：代理分佣提现与兑换房卡库存审批队列。 */
export function AgentSettlements({ writable }) {
  const [filter,setFilter]=useState({state:"pending",agentId:""});
  const [page,setPage]=useState(0);
  const [reviewing,setReviewing]=useState(null);
  const list=useLoad(query(base+"agent-settlements",{
    state:filter.state,
    agentId:filter.agentId||undefined,
    page,
  }));
  const overview=useLoad(query(base+"summary",{from:todayBeijing(),to:todayBeijing()}));
  return <Panel
    title="代理分佣结算审批"
    hint="审批通过「兑换房卡库存」将自动向代理库存入账对应房卡；驳回将立即释放冻结分佣余额。"
    action={<a className="op-link" href={query(base+"agent-settlements.csv",{state:filter.state,agentId:filter.agentId||undefined})} download>导出结算单（CSV）</a>}
  >
    {overview.data && <SummaryStrip label="代理分佣待审概览" items={[
      {key:"pendingCnt",label:"全站待审批单据",value:Number(overview.data.pendingSettlements)||0,tone:Number(overview.data.pendingSettlements)>0?"warn":"good"},
      {key:"pendingYuan",label:"待审批冻结总额",value:"¥ "+Number(overview.data.pendingSettlementYuan||0).toLocaleString("zh-CN",{minimumFractionDigits:2,maximumFractionDigits:2}),tone:Number(overview.data.pendingSettlements)>0?"warn":"muted"},
    ]}/>}
    <Form inline fields={[
      {name:"state",label:"审批状态",options:{pending:"待审批",approved:"已通过",rejected:"已驳回",all:"全部单据"}},
      {name:"agentId",label:"代理编号",optional:true,inputMode:"numeric",pattern:"[1-9][0-9]{0,17}"},
    ]} initial={filter} submit="筛选" onSave={d=>{
      const next = {state:d.state,agentId:(d.agentId||"").trim()};
      if (next.state === filter.state && next.agentId === filter.agentId && page === 0) {
        list.reload();
        overview.reload();
      } else {
        setFilter(next);setPage(0);
      }
    }}/>
    <Load state={list}>{rows=>{
      const visible = rows.slice(0,50).map(r=>({
        ...r,
        agent_display:r.agent_username ? `${r.agent_id}（${r.agent_username}）` : r.agent_id,
        kind_label:settlementKindLabels[r.settle_kind]||r.settle_kind,
        amount_yuan:((Number(r.amount_cents)||0)/100).toFixed(2),
        state_label:settlementStateLabels[r.state]||r.state,
      }));
      const hasPendingAction = writable && visible.some(r=>r.state==="pending");
      return <>
        <Table title="代理结算申请" rows={visible} columns={["id","agent_display","kind_label","amount_yuan","cards_granted","payee_info","state_label","reviewer_name","review_note","created_at","reviewed_at"]}
          labels={{
            id:"结算单号",agent_display:"代理账号",kind_label:"结算方式",amount_yuan:"结算金额（元）",
            cards_granted:"兑换房卡",payee_info:"收款账户 / 套餐明细",state_label:"状态",
            reviewer_name:"审批人",review_note:"审批说明",created_at:"申请时间",reviewed_at:"审批时间",
          }}
          empty="当前筛选下暂无代理分佣结算单据。"
          action={hasPendingAction ? r=>r.state==="pending" && <Action onClick={()=>setReviewing(r)}>财务审批</Action> : undefined}/>
        <Pager page={page} count={visible.length} more={rows.length>50} change={setPage}/>
      </>;
    }}</Load>
    {reviewing && <Dialog title={"审批代理分佣结算 · #"+reviewing.id}
      note={`代理 #${reviewing.agent_id}（${reviewing.agent_username||""}） · ${settlementKindLabels[reviewing.settle_kind]||reviewing.settle_kind} · ¥${((Number(reviewing.amount_cents)||0)/100).toFixed(2)}`}
      onClose={()=>setReviewing(null)}>
      <Form fields={[
        {name:"approve",label:"审批决定",options:{"":"请选择审批决定",true:"通过（提现已打款 / 自动发放房卡库存）",false:"驳回（退回代理可结算分佣余额）"}},
        noteField("note","财务核查与打款说明"),
      ]} initial={{approve:""}} close={()=>setReviewing(null)} submit="确认提交审批"
        onSave={d=>{
          if(d.approve!=="true" && d.approve!=="false") throw new Error("请先明确选择「通过」或「驳回」。");
          return request(base+"agent-settlements/"+reviewing.id+"/decision",{approve:d.approve==="true",note:d.note});
        }}
        onDone={()=>{
          setReviewing(null);
          list.reload();
          overview.reload();
          window.dispatchEvent(new Event("joker:support-updated"));
          notify("代理分佣结算审批已保存。");
        }}/>
    </Dialog>}
  </Panel>;
}

const LEADERBOARD_DAYS = { "7": "近 7 日", "30": "近 30 日" };
const LEADERBOARD_SORTS = {
  gmv: "按区间 GMV",
  orders: "按订单数",
  payers: "按付费人数",
  repeat: "按复购率",
  conversion: "按新绑转化率",
  commission: "按区间分佣",
  newBound: "按新增绑定",
};

export function AgentLeaderboard() {
  const [days, setDays] = useState("7");
  const [sort, setSort] = useState("gmv");
  const [parentId, setParentId] = useState(null);
  const [treeAgentId, setTreeAgentId] = useState(null);
  const [draftKey, setDraftKey] = useState("");
  const [key, setKey] = useState("");
  const board = useLoad(
    query(base + "agent-leaderboard", {
      days,
      sort,
      parentId: parentId || undefined,
      key: key || undefined,
      limit: 100,
    }),
  );

  return (
    <Panel
      title={parentId ? `代理排行与转化漏斗 · 下钻上级代理 #${parentId}` : "代理排行与转化漏斗"}
      hint="按北京时间近 7/30 日聚合直属付费 GMV、活跃付费人数、复购率（≥2单）、新绑转化率与实时可结算分佣。"
      action={
        <div className="op-inline">
          {parentId && <Action onClick={() => setParentId(null)}>返回全站排行</Action>}
          <a
            className="op-link"
            href={query(base + "agent-leaderboard.csv", {
              days,
              sort,
              parentId: parentId || undefined,
              key: key || undefined,
            })}
            download
          >
            导出排行榜（CSV）
          </a>
          <Action onClick={board.reload}>刷新</Action>
        </div>
      }
    >
      <div className="op-subbar">
        <Tabs label="统计窗口" items={LEADERBOARD_DAYS} value={days} onChange={setDays} />
        <div className="op-inline">
          <SelectControl aria-label="排序方式" value={sort} onChange={(e) => setSort(e.target.value)}>
            {Object.entries(LEADERBOARD_SORTS).map(([k, v]) => (
              <option key={k} value={k}>
                {v}
              </option>
            ))}
          </SelectControl>
          <form
            className="op-inline"
            onSubmit={(e) => {
              e.preventDefault();
              const next = draftKey.trim();
              if (next === key) {
                board.reload();
              } else {
                setKey(next);
              }
            }}
          >
            <div className="filter-input">
              <input
                type="search"
                value={draftKey}
                onChange={(e) => {
                  const v = e.target.value;
                  setDraftKey(v);
                  if (!v && key) setKey("");
                }}
                maxLength={64}
                placeholder="搜代理账号 / 代理ID / UID"
                aria-label="筛选代理"
              />
            </div>
            <Action htmlType="submit">筛选</Action>
            {(key || draftKey) && (
              <Action
                onClick={() => {
                  setDraftKey("");
                  setKey("");
                }}
              >
                清除
              </Action>
            )}
          </form>
        </div>
      </div>
      <Load state={board}>
        {(data) => {
          const f = data.funnel || {};
          const rows = (data.rows || []).map((r) => ({
            ...r,
            agent_label: `${r.agentId}（${r.username || "—"}）`,
            status_label: Number(r.status) === 1 ? "启用" : "停用",
            paidGmvText: "¥ " + Number(r.paidGmv || 0).toFixed(2),
            repeatText: `${r.repeatPayers || 0}（${Number(r.repeatRatePct || 0).toFixed(1)}%）`,
            cohortText: `${r.newBoundPayers || 0}/${r.newBoundPlayers || 0}（${Number(r.cohortConversionRatePct || 0).toFixed(1)}%）`,
            winCommText: "¥ " + ((Number(r.windowCommissionCents) || 0) / 100).toFixed(2),
            settleText: `已结 ¥${((Number(r.settledCommissionCents) || 0) / 100).toFixed(2)} / 待结 ¥${((Number(r.unsettledCommissionCents) || 0) / 100).toFixed(2)}`,
          }));
          return (
            <div className="op-stack">
              <SummaryStrip
                label="转化漏斗汇总"
                items={[
                  {
                    key: "gmv",
                    label: `${LEADERBOARD_DAYS[days]}直属 GMV`,
                    value: "¥ " + Number(f.paidGmv || 0).toLocaleString("zh-CN", { minimumFractionDigits: 2, maximumFractionDigits: 2 }),
                    hint: `${Number(f.orderCount || 0)} 笔订单 · ${Number(data.totalAgents || 0)} 位代理`,
                    tone: "good",
                  },
                  {
                    key: "bound",
                    label: "新增绑定 → 区间付费",
                    value: `${Number(f.newBoundPlayers || 0)} → ${Number(f.uniquePayers || 0)}`,
                    hint: `新绑首期转化 ${Number(f.cohortConversionRatePct || 0).toFixed(1)}% · 累计绑定 ${Number(f.totalBoundPlayers || 0)} 人`,
                    tone: "info",
                  },
                  {
                    key: "repeat",
                    label: "复购人数（≥2单）",
                    value: `${Number(f.repeatPayers || 0)} 人`,
                    hint: `复购率 ${Number(f.repeatRatePct || 0).toFixed(1)}%`,
                    tone: Number(f.repeatRatePct) >= 30 ? "good" : "warn",
                  },
                  {
                    key: "comm",
                    label: `${LEADERBOARD_DAYS[days]}分佣 / 待结余额`,
                    value: "¥ " + ((Number(f.windowCommissionCents) || 0) / 100).toFixed(2),
                    hint: `累计待结 ¥${((Number(f.unsettledCommissionCents) || 0) / 100).toFixed(2)}（冻结 ¥${((Number(f.pendingSettlementCents) || 0) / 100).toFixed(2)}）`,
                    tone: "info",
                  },
                ]}
              />
              <Table
                title="代理业绩排行榜"
                rows={rows}
                columns={[
                  "rank",
                  "agent_label",
                  "uid",
                  "paidGmvText",
                  "orderCount",
                  "uniquePayers",
                  "repeatText",
                  "cohortText",
                  "totalBoundPlayers",
                  "winCommText",
                  "settleText",
                  "status_label",
                ]}
                labels={{
                  rank: "排名",
                  agent_label: "代理",
                  uid: "玩家 UID",
                  paidGmvText: "区间 GMV",
                  orderCount: "订单数",
                  uniquePayers: "付费人数",
                  repeatText: "复购人数（复购率）",
                  cohortText: "新绑付费/新绑（转化率）",
                  totalBoundPlayers: "累计绑定",
                  winCommText: "区间分佣",
                  settleText: "分佣结算状态",
                  status_label: "状态",
                }}
                action={(r) => (
                  <div className="op-inline">
                    <Action onClick={() => setParentId(r.agentId)}>查直属下级</Action>
                    <Action onClick={() => setTreeAgentId(r.agentId)}>团队树</Action>
                  </div>
                )}
                empty="当前统计窗口内暂无代理业绩记录。"
              />
            </div>
          );
        }}
      </Load>
      {treeAgentId && (
        <Dialog
          wide
          title={`代理伞下三级拓扑 · 代理 #${treeAgentId}`}
          onClose={() => setTreeAgentId(null)}
        >
          <AgentTree
            mode="ops"
            agentId={treeAgentId}
            onSelectAgent={setTreeAgentId}
          />
        </Dialog>
      )}
    </Panel>
  );
}

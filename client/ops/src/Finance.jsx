import React, { useRef, useState } from "react";
import { Action, Button, Field, Load, Message, Pager, Panel, Table, useLoad, useTask } from "./ui";
import { Dialog, Form, Report, SelectView } from "./controls";
import { query, request } from "./api";
import { confirmAction, notify } from "./feedback";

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
  commission_cents:"本人三级返佣合计（分）", player_id:"玩家 UID", source_kind:"凭据类型",
  source_id:"凭据编号", direct_orders:"直属订单数",
};
const yesterday = () => new Intl.DateTimeFormat("sv-SE",{timeZone:"Asia/Shanghai"}).format(Date.now()-86400000);
const beijing = new Intl.DateTimeFormat("zh-CN", {timeZone:"Asia/Shanghai",dateStyle:"short",timeStyle:"medium"});

function PageRows({ rows, page, setPage, columns, action, empty, title }) {
  return <>
    <Table title={title} rows={rows.slice(0,50)} columns={columns} labels={labels} action={action} empty={empty}/>
    <Pager page={page} more={rows.length>50} change={setPage}/>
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
      {writable && <Button theme="solid" disabled={refresh.busy} onClick={async()=>{
        const ok = await confirmAction({
          title: "按当前订单重新核对",
          message: reference + "。将使用同一份渠道账单重新核对当前订单并生成新批次，原批次核查记录保留不变。",
          confirmLabel: "开始重新核对",
        });
        if (!ok) return;
        refresh.run(async()=>{
          pending.current ??= crypto.randomUUID();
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
    ]} submit="查询" onSave={data=>{setFilter(data.filter);setOrderNo(data.orderNo.trim() ? data.orderNo : "");setPage(0);}}/>
    <Load state={resource}>{rows=><PageRows title="对账明细" rows={rows.map(row=>({...row,
      resultCode:row.result,result:outcomes[row.result]||row.result,
      local_paid_at:row.local_paid_at ? beijing.format(row.local_paid_at*1000) : null,
    }))} page={page} setPage={setPage} columns={["order_no","result","bill_amount","local_amount","local_id","local_channel","local_paid_at","resolution","resolved_by","resolved_at"]}
      action={writable ? row=>row.resultCode!=="matched" && !row.resolution && <Action onClick={()=>setResolve(row)}>登记处理结果</Action> : undefined}
      empty="当前筛选下没有账单明细。"/>}</Load>
    {resolve && <Dialog title="登记差异处理结果" note={reference+" · 商户单号 "+(resolve.order_no||"未记录")+"。此操作只记录核查结论。"} onClose={()=>setResolve(null)}>
      <Form fields={[{name:"note",label:"核查结论",type:"textarea",maxLength:300}]} submit="确认登记"
        onSave={data=>request(base+"items/"+resolve.id+"/resolve",data)} onDone={()=>{setResolve(null);resource.reload();}}/>
    </Dialog>}
  </Panel>;
}

function UnassignedOrders({ writable }) {
  const [page,setPage]=useState(0), [criteria,setCriteria]=useState({}), [selected,setSelected]=useState(null);
  const resource=useLoad(query(base+"unassigned",{...criteria,page}));
  return <Panel title="已付款待归属订单" hint="此处列出渠道为空的已付订单，包括未记录到账时间的旧单。请凭渠道账单或交易凭据核实。">
    <Form inline fields={[
      {name:"orderNo",label:"商户单号",maxLength:255,optional:true},
      {name:"day",label:"到账营业日",type:"date",optional:true},
    ]} submit="查询待归属订单" onSave={data=>{
      setCriteria({orderNo:data.orderNo.trim()?data.orderNo:null,day:data.day||null});setPage(0);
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
      onSave={data=>{setDay(data.day);setPage(0);}}/>
    <Load state={listing}>{rows=><PageRows rows={rows.map(row=>({...row,shortBatch:row.id.slice(0,12)}))} title="账单批次" page={page} setPage={setPage}
      columns={["shortBatch","business_day","channel","bill_count","issue_count","created_by","created_at"]}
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
    }))} page={detailPage} setPage={setDetailPage} columns={["source_kind","source_id","order_no","player_id","direct_orders","paid_amount","commission_cents"]}/>}</Load>
  </Panel>;
  return <Panel
    title="代理经营日报"
    hint="营业日按北京时间计算。直属实收按订单登记的直属代理统计，返佣按分销流水中的实际受益人统计。"
    action={writable && <Button theme="outline" disabled={task.busy} onClick={()=>task.run(async()=>{
      await request(base+"agent-days",{day});report.reload();return "已重新生成 "+day+" 的日报。";
    })}>补算 {day}</Button>}
  >
    <Form inline fields={[{name:"day",label:"营业日",type:"date",max:yesterday()},{name:"agent",label:"代理编号",optional:true,pattern:"[1-9][0-9]{0,17}"}]}
      initial={{day,agent}} submit="查看日报" onSave={data=>{setDay(data.day);setAgent(data.agent);setPage(0);}}/>
    <Message value={task.message}/>
    <Load state={report}>{data=><>
      {data.runs.length>0 && <p className="op-summary">生成时间 <strong>{data.runs[0].generated_at}</strong> · 经办 {data.runs[0].generated_by}</p>}
      <PageRows title="代理日报" rows={data.rows} page={page} setPage={setPage}
        columns={["agent_id","payer_count","order_count","paid_amount","commission_cents"]}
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

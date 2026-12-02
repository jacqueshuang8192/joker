import React, { useState } from "react";
import { Action, Load, Table, useLoad } from "./ui";
import { allowed, Dialog, Form, Tabs } from "./controls";
import { request } from "./api";
import { phases } from "./FriendRoomReview";

const sections = {
  orders: ["充值订单", ["orderid", "order_no", "price", "display_price", "ordersstatus", "card_receipt", "create_at"]],
  issued: ["房卡派发", ["request_id", "cards", "balance_after", "reason", "operator_name", "created_at"]],
  gifts: ["房卡互赠", ["id", "user_id", "to_user_id", "roomcard_num", "create_time"]],
  tickets: ["客服工单", ["id", "category", "state", "assignee", "created_at"]],
  clubs: ["俱乐部", ["group_id", "show_group_id", "group_name", "player_type", "create_time"]],
  rooms: ["近期好友桌", ["code", "level", "phase", "lastActivityUtc"]],
};
const labels = { assignee: "经办人", card_receipt: "房卡到账凭据", display_price:"展示金额", to_user_id:"收卡玩家", lastActivityUtc:"最近活动时间" };

export function PlayerProfile({ uid, identity, RoomLookup, Tickets }) {
  const base = "workbench/players/" + uid;
  const state = useLoad(base + "/profile");
  const [selected, setSelected] = useState(null), [dialog, setDialog] = useState(null);
  function close() { setDialog(null); state.reload(); }
  return <><Load state={state}>{data => {
    const tabs = Object.fromEntries(Object.entries(sections).filter(([key]) => key in data).map(([k, [title]]) => [k, title]));
    const tab = selected ?? Object.keys(tabs)[0];
    function actions(row) {
      if (tab === "tickets") return <Action onClick={() => setDialog({ticket:row.id})}>查看工单</Action>;
      if (tab === "orders" && allowed(identity,"tickets")) return <Action onClick={() => setDialog({order:row})}>登记 / 查看核查工单</Action>;
      if (tab === "rooms") return <Action onClick={() => setDialog({room:row.code})}>复核牌桌</Action>;
      return null;
    }
    const records = (data[tab] || []).map(row => {
      if (tab === "tickets") return {...row, state: {open:"待处理",resolved:"已结单"}[row.state] ?? row.state};
      if (tab === "rooms") return {...row, phase: phases[row.phase] ?? row.phase, lastActivityUtc: new Date(row.lastActivityUtc).toLocaleString("zh-CN")};
      return row;
    });
    return <>
      <Table title="玩家账号" rows={[{...data.player, state: {"0":"已封禁","1":"正常"}[data.player.state] ?? data.player.state}]} columns={["userid","username","nick_name","state","create_date","last_login"]} />
      {tab && <>
        <Tabs label="玩家服务记录" items={tabs} value={tab} onChange={setSelected}/>
        <p className="op-note">{tab === "rooms" ? "最近 30 天内活动的好友桌，最多 20 桌。" : "显示最近 20 条记录。"}
          {tab === "orders" && " 以与原订单关联的流水核实房卡到账。"}
        </p>
        <Table title={tabs[tab]} rows={records} columns={sections[tab][1]} labels={{...labels,...(tab==="tickets"?{state:"工单状态"}:{}),...(tab==="gifts"?{user_id:"赠卡玩家"}:{})}}
          action={(tab==="rooms"||tab==="tickets"||(tab==="orders"&&allowed(identity,"tickets")))?actions:undefined}/>
      </>}
    </>;
  }}</Load>
    {dialog?.order && <Dialog title={"登记 / 查看核查工单 · "+dialog.order.orderid} note={"商户单号 "+(dialog.order.order_no||"未记录")} onClose={close}>
      <Form submit="登记 / 查看工单" close={close}
        onSave={() => request(base+"/orders/"+dialog.order.orderid+"/case",{})}
        onDone={r => setDialog({ticket:r.id})}/>
    </Dialog>}
    {dialog?.ticket && <Dialog title={"工单 "+dialog.ticket} onClose={close}><Tickets identity={identity} initialId={dialog.ticket}/></Dialog>}
    {dialog?.room && <Dialog title={"好友桌 "+dialog.room} onClose={close}><RoomLookup initial={{kind:"friend",code:String(dialog.room)}}/></Dialog>}
  </>;
}

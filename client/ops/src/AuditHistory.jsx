import React, { useState } from "react";
import { Action, Field, Load, Pager, Panel, Primary, Table, useLoad } from "./ui";
import { Dialog } from "./controls";
import { query } from "./api";
import { cardRow, reviewLabels } from "./CardReviews";

const filters = [
  ["start", "开始日期", "date"],
  ["end", "结束日期", "date"],
  ["operator", "经办账号", "text", 64, "输入经办人账号"],
  ["action", "操作动作", "search", 40, "如：派发房卡、封禁"],
  ["reference", "业务编号或详情关键词", "search", 120, "UID、订单号或关键词"],
];

function Receipt({ requestId, close }) {
  const receipt = useLoad(query("audit/card-receipt", { requestId }));
  return (
    <Dialog wide title="房卡派发原单" onClose={close}>
      <Load state={receipt}>{row =>
        <Table rows={[cardRow(row)]} title="派发原单"
          columns={["request_id", "kind", "uid", ...(row.kind === "agent" ? ["agent_id"] : []), "cards", "balance_after", "operator_name", "reason", "created_at"]}
          labels={{ ...reviewLabels, uid: row.kind === "stock" ? "接收代理编号" : "接收玩家 UID",
            agent_id: "库存来源代理", balance_after: "到账后余额", reason: "派发原因" }} />
      }</Load>
    </Dialog>
  );
}

export default function AuditHistory({ identity }) {
  const [draft, setDraft] = useState({});
  const [active, setActive] = useState({});
  const [cursors, setCursors] = useState([null]);
  const [receipt, setReceipt] = useState(null);
  const history = useLoad(query("audit/search", { ...active, before: cursors.at(-1) }));
  function apply(next) {
    const clean = Object.fromEntries(Object.entries(next).filter(([, value]) => value.trim()));
    setActive(clean);
    setCursors([null]);
    history.reload();
  }
  return (
    <Panel title="查询操作记录" hint="日期按北京时间计算。可按玩家 UID、订单号、房卡派发请求号或操作说明检索。">
      <form className="op-filter" role="search" onSubmit={e => { e.preventDefault(); apply(draft); }}>
        {filters.map(([key, label, type, maxLength, placeholder]) => (
          <Field key={key} label={label}>
            <input name={key} type={type} maxLength={maxLength} value={draft[key] ?? ""}
              placeholder={placeholder}
              min={key === "end" ? draft.start : undefined}
              max={key === "start" ? draft.end : undefined}
              onChange={e => setDraft({ ...draft, [key]: e.target.value })} />
          </Field>
        ))}
        <div className="op-actions">
          <Primary>查询</Primary>
          <Action onClick={() => { setDraft({}); apply({}); }}>清除筛选</Action>
        </div>
      </form>
      <Load state={history}>{({ rows, nextBefore }) => (
        <>
          <Table rows={rows}
            title="操作记录" columns={["created_at", "operator_name", "action", "subject", "detail"]}
            labels={{ created_at: "操作时间", subject: "业务对象", detail: "操作详情" }}
            empty="没有符合条件的操作记录。"
            action={identity.permissions.includes("issue") && rows.some(row => row.card_request_id)
              ? row => row.card_request_id && <Action onClick={() => setReceipt(row.card_request_id)}>查看派发原单</Action>
              : undefined} />
          <Pager page={cursors.length - 1} count={rows.length} more={!!nextBefore}
            change={page => setCursors(page < cursors.length - 1 ? cursors.slice(0, -1) : [...cursors, nextBefore])} />
        </>
      )}</Load>
      {receipt && <Receipt requestId={receipt} close={() => setReceipt(null)} />}
    </Panel>
  );
}

import React, { useMemo, useState } from "react";
import { Action, Button, Load, Message, Pager, Panel, Table, useLoad, useTask } from "./ui";
import { allowed, Dialog, Form, Tabs, uidField } from "./controls";
import { ContentList } from "./Content";
import { query, request } from "./api";
import { confirmAction, notify } from "./feedback";

const states = { all: "全部状态", pending: "待发放", delivered: "已发放或已确认", unknown: "待核实" };
const statusText = { 0: "待发放", 1: "已发放", 2: "已确认" };
const lookupFields = [
  { name: "state", label: "履约状态", options: states },
  { ...uidField, optional: true },
  { name: "code", label: "兑换码", maxLength: 255, optional: true },
];

export function Fulfillment({ identity, hideTabs = false }) {
  const [tab, setTab] = useState("fulfill");
  const [filter, setFilter] = useState({ state: "pending" });
  const [cursors, setCursors] = useState([null]);
  const body = useMemo(() => ({ ...filter, before: cursors.at(-1) }), [filter, cursors]);
  const result = useLoad(tab === "fulfill" || hideTabs ? "workbench/redemptions/search" : null, body);
  const task = useTask();
  const [scan, setScan] = useState(false);
  const [notice, setNotice] = useState("");
  const canFulfill = allowed(identity, "fulfill");
  const canManageGoods = allowed(identity, "content");

  function confirmation(row) {
    return confirmAction({
      title: "确认交付并核销",
      message: `确认已将「${row.goods || "积分商品"}」交付给玩家 ${row.uid}？核销后将同步更新玩家端兑换状态。`,
      confirmLabel: "确认发放",
    });
  }
  function received(receipt) {
    setCursors([null]);
    result.reload();
    notify(`兑换记录 ${receipt.id} · ${statusText[receipt.status]}，经办人：${receipt.operator || "历史记录"}`);
  }
  async function fulfillCode({ code }) {
    const page = await request("workbench/redemptions/search", { code: code.trim(), state: "all" });
    if (!page.records.length) throw new Error("未找到此兑换码。");
    if (page.records.length !== 1) throw new Error("此历史兑换码重复，请用列表核对玩家后按记录发放。");
    const row = page.records[0];
    if (row.status !== 0 && row.status !== 1 && row.status !== 2)
      throw new Error("该记录历史发放状态不明，请先核实。");
    if (row.status === 0 && !(await confirmation(row))) return null;
    return request("workbench/redemptions/fulfill", { code: code.trim() });
  }

  async function fulfill(row) {
    if (!(await confirmation(row))) return;
    setNotice("");
    task.run(async () => {
      const receipt = await request("workbench/redemptions/fulfill", { id: row.id });
      received(receipt);
    });
  }

  const fulfillPanel = <Panel
    title="积分兑换履约"
    hint="玩家在客户端「积分商城」兑换商品后将生成唯一兑换码，可在此凭码核销或按记录确认交付。"
    action={canFulfill && <Button theme="solid" onClick={() => { setNotice(""); setScan(true); }}>凭兑换码核销</Button>}
  >
    {scan && <Dialog title="凭兑换码核销" onClose={() => setScan(false)}>
      <Form fields={[{ name: "code", label: "玩家兑换码", maxLength: 255 }]} submit="核对兑换码"
        close={() => setScan(false)} onSave={fulfillCode} onDone={(receipt) => {
          if (receipt) { setScan(false); received(receipt); }
        }} />
    </Dialog>}
    <Form inline fields={lookupFields} initial={{ state: "pending" }} submit="查询兑换记录"
      onSave={({ state, uid, code }) => {
        setCursors([null]);
        setFilter({ state, uid: uid || null, code: code?.trim() || null });
      }} />
    <Load state={result}>{({ records, more }) => <>
      <Table title="兑换记录" labels={{ goods: "兑换商品", code: "兑换码", exchangedAt: "兑换时间",
        delivery: "履约状态", operator: "经办人", fulfilledAt: "发放时间" }}
        columns={["id","uid","goods","code","exchangedAt","delivery","operator","fulfilledAt"]}
        rows={records.map((row) => ({ ...row, delivery: statusText[row.status] || "待核实" }))}
        action={canFulfill ? (row) => row.status === 0 &&
          <Action disabled={task.busy} onClick={() => fulfill(row)}>确认发放</Action> : undefined} />
      <Pager page={cursors.length - 1} more={more} change={(page) =>
        setCursors(page < cursors.length - 1 ? cursors.slice(0, -1) : [...cursors, records.at(-1).id])} />
    </>}</Load>
    <Message value={notice ? { text: notice } : task.message} />
  </Panel>;

  if (hideTabs) return fulfillPanel;
  return <div className="op-stack">
    <Tabs label="积分商城与履约" items={{ fulfill: "兑换履约核销", goods: "积分商品管理" }} value={tab} onChange={setTab} />
    {tab === "fulfill" ? fulfillPanel : <ContentList kind="exchanges" readOnly={!canManageGoods} />}
  </div>;
}

export function Roster({ pool, onBack }) {
  const [uid, setUid] = useState(null);
  const [cursors, setCursors] = useState([null]);
  const path = "workbench/pools/" + pool.record_id + "/entries";
  const result = useLoad(query(path, { uid, after: cursors.at(-1) }));
  return <Panel title={pool.title + " · 报名名单"} action={<Action onClick={onBack}>返回活动列表</Action>}>
    <Form inline fields={[{ ...uidField, optional: true }]} submit="查询报名"
      onSave={({ uid: value }) => { setUid(value || null); setCursors([null]); result.reload(); }} />
    <Load state={result}>{({ total, records, more }) => <>
      <div className="split-line">
        <h3 className="op-subhead">活动报名总人数 {total}</h3>
        <a className="op-link" href={query(path + ".csv", { uid })} download>
          {uid ? "导出查询结果" : "导出报名名单"}（CSV）
        </a>
      </div>
      <Table title="活动报名名单" rows={records} columns={["uid","appliedAt"]}
        labels={{ appliedAt: "报名时间" }} empty="没有匹配的报名记录。" />
      <Pager page={cursors.length - 1} more={more} change={(page) => setCursors(
        page < cursors.length - 1 ? cursors.slice(0, -1) : [...cursors, records.at(-1).uid])} />
    </>}</Load>
  </Panel>;
}

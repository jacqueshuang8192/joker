import React, { useEffect, useRef, useState } from "react";
import {
  Action,
  Brand,
  Field,
  Load,
  Message,
  Pager,
  Panel,
  PasswordInput,
  Primary,
  Table,
  useLoad,
  useTask,
  values,
} from "./ui";
import { cardRow, receiptText, reviewLabels } from "./CardReviews";
import { Tabs, checkedRequest } from "./controls";
import { request } from "./api";
import { confirmAction, notify } from "./feedback";

const views = {
  members: "我的会员",
  agents: "我的代理",
  rebates: "我的返利",
  cards: "派发房卡",
  issued: "派发记录",
  recharge: "在线充值",
};
const recordHeaders = {
  members: ["userid", "nick_name", "create_date", "last_login"],
  agents: ["id", "username", "userid", "status", "addtime"],
  rebates: ["id", "create_time", "income"],
  issued: ["request_id", "uid", "cards", "reason", "review_state", "review_reason", "created_at"],
};
function Records({ kind, refresh }) {
  const [page, setPage] = useState(0);
  const records = useLoad("agency/lists/" + kind + "?page=" + page);
  const initialRefresh = useRef(refresh);
  useEffect(() => {
    if (initialRefresh.current !== refresh) {
      initialRefresh.current = refresh;
      records.reload();
    }
  }, [refresh]);
  return (
    <Load state={records}>
      {(rows) => (
        <>
          <Table
            rows={kind === "issued" ? rows.slice(0, 50).map(cardRow) : rows.slice(0, 50)}
            columns={recordHeaders[kind]}
            title={views[kind]}
            labels={{ ...reviewLabels, income: "本人返利（分）" }}
          />
          <Pager page={page} change={setPage} more={rows.length > 50} />
        </>
      )}
    </Load>
  );
}
function Recharge({ uid }) {
  const channels = useLoad("../public/channels");
  const products = useLoad(
    channels.data?.recharge ? "agency/lists/products" : null,
  );
  return (
    <Load state={channels}>
      {(flags) =>
        flags.recharge ? (
          <Load state={products}>
            {(rows) =>
              rows.length ? (
                <form
                  className="op-form"
                  method="post"
                  action="../sfPay/rongZhouPayOrder"
                >
                  <input type="hidden" name="userId" value={uid} />
                  <Field label="房卡商品">
                    <select name="goodsId">
                      {rows.map((item) => (
                        <option key={item.goodsid} value={item.goodsid}>
                          {item.goodsname} · {item.goodsprice} 元
                        </option>
                      ))}
                    </select>
                  </Field>
                  <Field label="份数">
                    <input
                      name="amount"
                      type="number"
                      min="1"
                      max="1000"
                      defaultValue="1"
                      required
                    />
                  </Field>
                  <input type="hidden" name="payType" value="W" />
                  <Primary>前往收银台</Primary>
                </form>
              ) : (
                <p>暂无在售房卡商品。</p>
              )
            }
          </Load>
        ) : (
          <p>当前充值渠道已关闭。</p>
        )
      }
    </Load>
  );
}
export default function Agency({ identity, logout }) {
  const [view, setView] = useState("members"),
    [refresh, setRefresh] = useState(0);
  const profile = useLoad("agency/session");
  const initialRefresh = useRef(refresh);
  useEffect(() => {
    if (initialRefresh.current !== refresh) {
      initialRefresh.current = refresh;
      profile.reload();
    }
  }, [refresh]);
  return (
    <main className="agency-shell">
      <header className="agency-header">
        <Brand />
        <Action onClick={logout}>退出登录</Action>
      </header>
      <div className="work-content">
        <div className="page-heading">
          <h1>代理工作台</h1>
          <p>
            {identity.username} · 代理编号 {identity.id} · 房卡库存{" "}
            {profile.data?.cards ?? identity.cards}
          </p>
        </div>
        <Tabs items={views} value={view} onChange={setView} />
        <Panel key={view} title={views[view]}>
          {view === "recharge" ? (
            <Recharge uid={identity.uid} />
          ) : view === "cards" ? (
            <CardForm agentId={identity.id} updated={() => setRefresh((i) => i + 1)} />
          ) : (
            <Records kind={view} refresh={refresh} />
          )}
        </Panel>
        {view === "agents" && (
          <Panel title="登记下级代理" hint="会员须已购买代理礼包并完成支付。">
            <Enroll updated={() => setRefresh((i) => i + 1)} />
          </Panel>
        )}
      </div>
    </main>
  );
}
function CardForm({ agentId, updated }) {
  const task = useTask();
  return (
    <form
      className="op-form"
      onSubmit={async (e) => {
        e.preventDefault();
        const form = e.currentTarget,
          v = values(form);
        const ok = await confirmAction({
          title: "确认派发房卡",
          message: "确认向会员 " + v.uid + " 派发 " + v.cards + " 张房卡？",
          confirmLabel: "确认派发",
        });
        if (!ok) return;
        task.run(async () => {
          const receipt = await checkedRequest("代理#" + agentId, "agency/cards", {
            uid: v.uid,
            cards: Number(v.cards),
            reason: v.reason,
          });
          form.reset();
          updated();
          const msg = receiptText(receipt);
          notify(msg);
          return msg;
        });
      }}
    >
      <Field label="直属会员 UID">
        <input name="uid" type="number" min="1" required />
      </Field>
      <Field label="房卡数量">
        <input name="cards" type="number" min="1" max="2147483647" required />
      </Field>
      <Field label="派发原因">
        <input name="reason" maxLength="200" required />
      </Field>
      <Primary disabled={task.busy}>确认派发</Primary>
      <Message value={task.message} />
    </form>
  );
}
function Enroll({ updated }) {
  const task = useTask();
  return (
    <form
      className="op-form"
      onSubmit={(e) => {
        e.preventDefault();
        const form = e.currentTarget,
          v = values(form);
        task.run(async () => {
          await request("agency/agents", { ...v, uid: Number(v.uid) });
          form.reset();
          updated();
          return "已登记下级代理。";
        });
      }}
    >
      <Field label="会员 UID">
        <input type="number" min="1" name="uid" required />
      </Field>
      <Field label="代理账号">
        <input name="login" pattern="[A-Za-z0-9_]{3,32}" required />
      </Field>
      <Field label="初始密码">
        <PasswordInput
          name="password"
          minLength="6"
          maxLength="64"
          autoComplete="new-password"
          required
        />
      </Field>
      <Field label="手机号码">
        <input name="phone" type="tel" pattern="1[0-9]{10}" required />
      </Field>
      <Primary disabled={task.busy}>登记代理</Primary>
      <Message value={task.message} />
    </form>
  );
}

import {
  AgentLeaderboard,
  AgentSettlements,
  DailyReports,
  Reconciliation,
  RevenueSummary,
} from "./Finance";
import VipChurnRadar from "./VipChurnRadar";
import AgentTree from "./AgentTree";
import PaymentFunnel from "./PaymentFunnel";
import EconomyBalance from "./EconomyBalance";
import CohortMatrix from "./CohortMatrix";
import GameRiskCenter from "./GameRiskCenter";
import PromotionFunnel from "./PromotionFunnel";
import ReconSettlementSla from "./ReconSettlementSla";
import RoomOwnerRebateCenter from "./RoomOwnerRebateCenter";
import AgentNetworkHealth from "./AgentNetworkHealth";
import FirstPayLifecycle from "./FirstPayLifecycle";
import AgentMemberCardBurn from "./AgentMemberCardBurn";
import React, { useEffect, useState, useSyncExternalStore } from "react";
import {
  Action,
  Button,
  CopyButton,
  Field,
  Glyph,
  Load,
  Message,
  Panel,
  SummaryStrip,
  Table,
  labels as columnNames,
  recordValue,
  useLoad,
  useTask,
} from "./ui";
import { query, request } from "./api";
import { confirmAction, notify } from "./feedback";
import {
  allowed,
  checkedRequest,
  Dialog,
  FixedQuery,
  Form,
  noteField,
  numberField,
  Report,
  SelectView,
  Tabs,
  uidField,
} from "./controls";
import { CardReviews, receiptText } from "./CardReviews";
import { PlayerProfile } from "./PlayerProfile";
import { ClubOverview, RoomLookup, Tickets } from "./ServiceDesk";
import { ContentEditor } from "./Content";
import ArticleChannels, { articleUrl } from "./ArticleChannels";

const priceField = {
  name: "price",
  label: "更正后金额（元）",
  type: "number",
  min: 0,
  step: 0.0001,
};
const compactOrderQuery = "(max-width: 767px)";
function subscribeOrderWidth(listener) {
  const media = window.matchMedia(compactOrderQuery);
  media.addEventListener("change", listener);
  return () => media.removeEventListener("change", listener);
}
function isCompactOrderWidth() {
  return window.matchMedia(compactOrderQuery).matches;
}

function OrderRecords(props) {
  const compact = useSyncExternalStore(
    subscribeOrderWidth,
    isCompactOrderWidth,
    () => false,
  );
  const { rows, columns, labels, title, empty, action } = props;
  if (!compact) return <Table {...props} />;
  if (!rows.length) return <Table rows={rows} title={title} empty={empty} />;
  return (
    <ul className="order-summaries" aria-label={title}>
      {rows.map((row) => {
        const amount = row.display_price != null ? "display_price" : "price";
        const otherFields = columns.filter(
          (key) => !["order_no", "ordersstatus", amount].includes(key),
        );
        return (
          <li key={row.orderid}>
            <details>
              <summary>
                <span className="order-summary-main">
                  <span className="order-summary-number">
                    {recordValue("order_no", row.order_no)}
                  </span>
                  {recordValue("ordersstatus", row.ordersstatus)}
                </span>
                <span className="order-summary-main">
                  <span className="order-summary-amount">
                    <span>
                      {amount === "display_price" ? "更正金额" : "原始金额"}
                    </span>
                    <strong>
                      {row[amount] != null && "¥ "}
                      {recordValue(amount, row[amount])}
                    </strong>
                  </span>
                  <span className="order-disclosure">
                    详情 <Glyph name="chevron" />
                  </span>
                </span>
              </summary>
              <div className="order-summary-body">
                <dl>
                  {otherFields.map((key) => (
                    <React.Fragment key={key}>
                      <dt>{labels?.[key] ?? columnNames[key] ?? key}</dt>
                      <dd>
                        {props.renderers?.[key]
                          ? props.renderers[key](row[key], row)
                          : recordValue(key, row[key])}
                      </dd>
                    </React.Fragment>
                  ))}
                </dl>
                {action && (
                  <div className="order-summary-actions">{action(row)}</div>
                )}
              </div>
            </details>
          </li>
        );
      })}
    </ul>
  );
}

const beijingOffsetDay = (daysAgo = 0) =>
  new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(
    Date.now() - daysAgo * 86400000,
  );
const beijingToday = () => beijingOffsetDay(0);

function OrderSummaryBar({ currentKey, status, day, refresh }) {
  const path = React.useMemo(
    () =>
      query("workbench/orders/summary", {
        key: currentKey || undefined,
        status,
        day: day || undefined,
      }),
    [currentKey, status, day],
  );
  const state = useLoad(path);
  useEffect(() => {
    if (refresh > 0) state.reload();
  }, [refresh]);
  const d = state.data;
  if (!d) return null;
  const fmt = (val) =>
    "¥ " +
    Number(val || 0).toLocaleString("zh-CN", {
      minimumFractionDigits: 2,
      maximumFractionDigits: 2,
    });
  return (
    <SummaryStrip
      label="当前筛选订单实时汇总"
      items={[
        {
          key: "total",
          label: "匹配订单数",
          value: Number(d.totalCount) || 0,
          tone: "info",
        },
        {
          key: "paid",
          label: "已付款笔数",
          value: Number(d.paidCount) || 0,
          tone: "good",
        },
        {
          key: "orig",
          label: "已付原始总额",
          value: fmt(d.paidOriginalAmount),
          tone: "good",
        },
        {
          key: "disp",
          label: "已付展示总额",
          value: fmt(d.paidDisplayAmount),
          tone:
            d.paidDisplayAmount !== d.paidOriginalAmount ? "warn" : "muted",
        },
        {
          key: "pending",
          label: "待付款笔数",
          value: Number(d.pendingCount) || 0,
          tone: Number(d.pendingCount) > 0 ? "warn" : "muted",
        },
      ]}
    />
  );
}

export function Orders({ identity, navigate, initialFilter }) {
  const canFirstPay = allowed(identity, "orders") || allowed(identity, "ledger");
  const [orderTab, setOrderTab] = useState(() =>
    canFirstPay && initialFilter?.tab === "firstPay" ? "firstPay" : "orders",
  );
  const [edit, setEdit] = useState(null),
    [inspectUid, setInspectUid] = useState(null),
    [refresh, setRefresh] = useState(0),
    [orderStatus, setOrderStatus] = useState(() => initialFilter?.status || "all"),
    [orderDay, setOrderDay] = useState(() =>
      initialFilter?.day || (initialFilter?.today ? beijingToday() : ""),
    );
  const prevInitialRef = React.useRef(initialFilter);
  useEffect(() => {
    if (prevInitialRef.current === initialFilter) return;
    prevInitialRef.current = initialFilter;
    if (canFirstPay && initialFilter?.tab === "firstPay") {
      setOrderTab("firstPay");
    } else if (initialFilter?.tab === "orders" || initialFilter?.status || initialFilter?.day || initialFilter?.today || initialFilter?.key) {
      setOrderTab("orders");
    }
    setOrderStatus(initialFilter?.status || "all");
    setOrderDay(
      initialFilter?.day || (initialFilter?.today ? beijingToday() : ""),
    );
  }, [initialFilter, canFirstPay]);
  const canWrite = allowed(identity, "orderWrite");
  const canViewPlayers = allowed(identity, "players");
  const roomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;
  const productsState = useLoad(
    edit?.action === "create" && canWrite ? "workbench/orders/products" : null,
  );
  const activeProductOptions = React.useMemo(() => {
    if (!Array.isArray(productsState.data) || !productsState.data.length)
      return null;
    return Object.fromEntries(
      productsState.data.map((p) => {
        const id = p.goodsid ?? p.record_id;
        return [
          String(id),
          `${p.goodsname} · ¥${p.goodsprice}（数量 ${p.cardnum}，#${id}）`,
        ];
      }),
    );
  }, [productsState.data]);
  function finish() {
    setEdit(null);
    setRefresh((v) => v + 1);
    notify("订单操作已登记。");
  }
  return (
    <div className="op-stack">
      {canFirstPay && (
        <Tabs
          label="订单与首充分析视图"
          items={{ orders: "充值订单台账", firstPay: "首充与复购阶梯" }}
          value={orderTab}
          onChange={setOrderTab}
        />
      )}
      {orderTab === "firstPay" && canFirstPay ? (
        <FirstPayLifecycle
          identity={identity}
          navigate={navigate}
          RoomLookup={roomLookup}
          Tickets={Tickets}
          ClubOverview={ClubOverview}
        />
      ) : (
        <>
          <Report
        List={OrderRecords}
        title="充值订单列表"
        labels={{
          count: "购买份数",
          price: "原始金额（元）",
          display_price: "更正金额（元）",
        }}
        kind="orders"
        placeholder="订单号、订单编号或玩家 UID"
        initialKey={initialFilter?.key || ""}
        navSeq={initialFilter?._navSeq}
        refresh={refresh}
        params={{
          status: orderStatus,
          day: orderDay || undefined,
        }}
        summary={(currentKey) => (
          <OrderSummaryBar
            currentKey={currentKey}
            status={orderStatus}
            day={orderDay}
            refresh={refresh}
          />
        )}
        filters={
          <>
            <Field label="支付状态">
              <select
                value={orderStatus}
                onChange={(e) => setOrderStatus(e.target.value)}
              >
                <option value="all">全部状态</option>
                <option value="paid">已付款</option>
                <option value="pending">待付款</option>
              </select>
            </Field>
            <Field label="营业日期">
              <input
                type="date"
                value={orderDay}
                max={beijingToday()}
                onChange={(e) => setOrderDay(e.target.value)}
              />
            </Field>
            <div className="op-inline">
              <Action onClick={() => setOrderDay(beijingToday())}>今日</Action>
              <Action onClick={() => setOrderDay(beijingOffsetDay(1))}>昨日</Action>
              {orderDay && <Action onClick={() => setOrderDay("")}>全部日期</Action>}
            </div>
            {(orderStatus !== "all" || orderDay) && (
              <Action
                onClick={() => {
                  setOrderStatus("all");
                  setOrderDay("");
                }}
              >
                清除条件
              </Action>
            )}
          </>
        }
        renderers={{
          order_no: (val) => (
            <span className="op-inline">
              <span className="record-value">{val || "—"}</span>
              {val && <CopyButton text={String(val)} compact label="复制订单号" />}
            </span>
          ),
          player_id: (val) =>
            canViewPlayers && val ? (
              <Action onClick={() => setInspectUid(val)} title="打开玩家服务档案">
                {val}
              </Action>
            ) : (
              <span className="record-value">{val ?? "—"}</span>
            ),
        }}
        columns={[
          "order_no",
          "ordersstatus",
          "price",
          "player_id",
          "display_price",
          "goodsid",
          "count",
          "create_at",
          "note",
          "orderid",
        ]}
        extra={(currentKey) => (
          <div className="op-inline">
            <a
              className="op-link"
              href={query("workbench/orders.csv", {
                key: currentKey || undefined,
                status: orderStatus !== "all" ? orderStatus : undefined,
                day: orderDay || undefined,
              })}
              download
            >
              导出订单（CSV）
            </a>
            {canWrite && (
              <Button
                theme="solid"
                onClick={() => setEdit({ action: "create" })}
              >
                添加订单
              </Button>
            )}
          </div>
        )}
        action={
          canWrite
            ? (r) => (
                <div className="op-inline">
                  <Action onClick={() => setEdit({ action: "edit", row: r })}>
                    更正
                  </Action>
                  <Action
                    danger
                    onClick={() => setEdit({ action: "delete", row: r })}
                  >
                    删除
                  </Action>
                </div>
              )
            : undefined
        }
      />
      {inspectUid && canViewPlayers && (
        <Dialog
          wide
          title={"玩家服务档案 · UID " + inspectUid}
          onClose={() => setInspectUid(null)}
        >
          <PlayerProfile
            uid={inspectUid}
            identity={identity}
            RoomLookup={roomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
            navigate={navigate}
          />
        </Dialog>
      )}
      {edit && (
        <Dialog
          title={
            {
              create: "添加待付订单",
              edit: "更正订单金额",
              delete: "删除订单记录",
            }[edit.action]
          }
          note={
            edit.row
              ? "订单 " +
                edit.row.order_no +
                "。变更会留痕，已到账房卡与佣金保留原账。"
              : "按当前在售商品价格创建待付订单。"
          }
          onClose={() => setEdit(null)}
        >
          <Form
            close={() => setEdit(null)}
            fields={
              edit.action === "create"
                ? [
                    uidField,
                    activeProductOptions
                      ? {
                          name: "goodsId",
                          label: "选择在售商品",
                          options: activeProductOptions,
                        }
                      : numberField("goodsId", "在售商品编号"),
                    numberField("quantity", "购买数量", 1, 1000),
                    noteField("note"),
                  ]
                : edit.action === "edit"
                  ? [priceField, noteField("note")]
                  : [noteField("note", "删除原因")]
            }
            initial={{
              quantity: 1,
              price: edit.row?.display_price ?? edit.row?.price,
            }}
            submit={
              edit.action === "delete"
                ? "确认删除"
                : edit.action === "create"
                  ? "创建待付订单"
                  : "保存更正"
            }
            danger={edit.action === "delete"}
            confirmDanger={edit.action === "delete"}
            confirmTitle={edit.action === "delete" ? "隐藏订单展示记录" : undefined}
            confirmText={
              edit.action === "delete"
                ? "确认从订单展示列表隐藏单号 " + (edit.row?.order_no || edit.row?.orderid) + "？财务原始账本与返佣不受影响。"
                : undefined
            }
            onSave={(d) =>
              edit.action === "create"
                ? checkedRequest(
                    identity.username,
                    "workbench/orders/create",
                    {
                      ...d,
                      uid: Number(d.uid),
                      goodsId: Number(d.goodsId),
                      quantity: Number(d.quantity),
                    },
                  )
                : request("workbench/orders/" + edit.action, {
                    id: edit.row.orderid,
                    ...d,
                  })
            }
            onDone={finish}
          />
        </Dialog>
      )}
        </>
      )}
    </div>
  );
}

const issueKinds = {
  direct: "直接派给玩家",
  agent: "从代理库存派给玩家",
  stock: "充值代理库存",
};
function IssueForm({ kind, identity, onDone }) {
  const fields = [
    {
      ...uidField,
      label: kind === "stock" ? "接收库存的代理编号" : "接收玩家 UID",
    },
    ...(kind === "agent"
      ? [{ ...uidField, name: "agentId", label: "扣减库存的代理编号" }]
      : []),
    numberField("cards", "房卡数量"),
    noteField(),
  ];
  return (
    <Form
      fields={fields}
      submit={kind === "stock" ? "确认库存充值" : "确认派发"}
      confirmText={(d) =>
        "向" +
        (kind === "stock" ? "代理 " : "玩家 ") +
        d.uid +
        " 发放 " +
        d.cards +
        " 张房卡？"
      }
      onSave={async (d, form) => {
        const receipt = await checkedRequest(
          identity.operatorKey ?? identity.username,
          "workbench/cards",
          { ...d, kind, agentId: d.agentId || 0 },
          identity.username,
        );
        onDone();
        window.dispatchEvent(new Event("joker:support-updated"));
        form.reset();
        return receiptText(receipt);
      }}
    />
  );
}
export function Issue({ identity }) {
  const [kind, setKind] = useState("direct"),
    [tick, setTick] = useState(0);
  return (
    <div className="op-stack">
      <Panel title="房卡操作">
        <Tabs items={issueKinds} value={kind} onChange={setKind} />
        <IssueForm
          key={kind}
          kind={kind}
          identity={identity}
          onDone={() => setTick((v) => v + 1)}
        />
      </Panel>
      <CardReviews mine refresh={tick} />
      <Report
        kind="issued"
        title="派发记录"
        placeholder="UID、代理编号或请求编号"
        refresh={tick}
      />
    </div>
  );
}
const agentStatusLabels = {
  "0": "待审核",
  "1": "正常",
  "-1": "已停用",
};

export function Agents({ identity, navigate, initialTab, initialKey = "", navSeq }) {
  const [tab, setTab] = useState(() =>
    initialTab && ["agents", "applications", "health", "memberBurn", "rates"].includes(initialTab)
      ? initialTab
      : "agents",
  ),
    [agentStatus, setAgentStatus] = useState("all"),
    [edit, setEdit] = useState(null),
    [treeAgentId, setTreeAgentId] = useState(null),
    [tick, setTick] = useState(0);
  useEffect(() => {
    if (initialTab && ["agents", "applications", "health", "memberBurn", "rates"].includes(initialTab)) {
      setTab(initialTab);
    }
  }, [initialTab, navSeq]);
  const rates = useLoad(tab === "rates" ? "workbench/commissions" : null),
    sync = useTask();
  function finish(message) {
    setEdit(null);
    notify(message);
    setTick((n) => n + 1);
  }
  return (
    <>
      <Tabs
        items={{
          agents: "代理列表",
          applications: "待审申请",
          health: "留存衰减与分佣效率",
          memberBurn: "会员耗卡与派卡动销",
          rates: "三级分佣",
        }}
        value={tab}
        onChange={setTab}
      />
      {tab === "health" ? (
        <AgentNetworkHealth
          mode="ops"
          identity={identity}
          navigate={navigate}
          onOpenTree={(id) => setTreeAgentId(Number(id))}
        />
      ) : tab === "memberBurn" ? (
        <AgentMemberCardBurn
          mode="ops"
          identity={identity}
          navigate={navigate}
          RoomLookup={RoomLookup}
          Tickets={Tickets}
          ClubOverview={ClubOverview}
        />
      ) : tab === "rates" ? (
        <Panel
          title="房卡分佣比例"
          hint="按房卡订单金额计算。三级比例之和最高为 100%。"
        >
          <Load state={rates}>
            {(v) => (
              <Form
                key={JSON.stringify(v)}
                fields={[
                  numberField("first", "直属代理（%）", 0, 100),
                  numberField("second", "二级代理（%）", 0, 100),
                  numberField("third", "三级代理（%）", 0, 100),
                ]}
                initial={v}
                onSave={async (d) => {
                  if (+d.first + +d.second + +d.third > 100)
                    throw Error("三级比例之和不能超过 100%。");
                  await request("workbench/commissions", d);
                  rates.reload();
                  notify("三级分佣已保存。");
                }}
              />
            )}
          </Load>
        </Panel>
      ) : (
        <Report
          kind={tab}
          key={tab}
          initialKey={tab === "agents" ? initialKey : ""}
          navSeq={navSeq}
          title={tab === "agents" ? "代理列表" : "待审代理申请"}
          refresh={tick}
          params={
            tab === "agents" && agentStatus !== "all"
              ? { status: agentStatus }
              : undefined
          }
          filters={
            tab === "agents" ? (
              <>
                <Field label="代理状态">
                  <select
                    value={agentStatus}
                    onChange={(e) => setAgentStatus(e.target.value)}
                  >
                    <option value="all">全部状态</option>
                    <option value="active">正常</option>
                    <option value="pending">待审核</option>
                    <option value="disabled">已停用</option>
                  </select>
                </Field>
                {agentStatus !== "all" && (
                  <Action onClick={() => setAgentStatus("all")}>
                    清除状态
                  </Action>
                )}
              </>
            ) : undefined
          }
          columns={
            tab === "agents"
              ? [
                  "id",
                  "username",
                  "userid",
                  "parentid",
                  "status_label",
                  "cardcount",
                  "discount_label",
                  "available_commission_yuan",
                  "total_commission_yuan",
                  "settled_commission_yuan",
                  "addtime",
                ]
              : ["id", "username", "userid", "status_label", "parentid", "addtime"]
          }
          labels={{
            status_label: "代理状态",
            discount_label: "购卡折扣",
            available_commission_yuan: "可结算分佣（元）",
            total_commission_yuan: "累计总分佣（元）",
            settled_commission_yuan: "已结算/冻结（元）",
          }}
          format={(r) => {
            const fallbackCents =
              (Number(r.commission_cardA) || 0) +
              (Number(r.commission_cardB) || 0) +
              (Number(r.commission_cardC) || 0);
            const totalCents =
              r.total_commission_cents != null
                ? Number(r.total_commission_cents) || 0
                : fallbackCents;
            const settledCents = Number(r.settled_commission_cents) || 0;
            const availableCents =
              r.available_commission_cents != null
                ? Number(r.available_commission_cents) || 0
                : Math.max(0, totalCents - settledCents);
            const disc = Number(r.discount) || 100;
            return {
              ...r,
              status_label: agentStatusLabels[String(r.status)] ?? String(r.status ?? ""),
              discount_label: disc > 0 && disc < 100 ? `${disc}%` : "标准价",
              available_commission_yuan: (availableCents / 100).toFixed(2),
              total_commission_yuan: (totalCents / 100).toFixed(2),
              settled_commission_yuan: (settledCents / 100).toFixed(2),
            };
          }}
          placeholder={
            tab === "agents"
              ? "代理编号、账号、上级编号或玩家 UID"
              : "代理编号或玩家 UID"
          }
          extra={
            tab === "agents" &&
            ((currentKey) => (
              <div className="op-inline">
                <a
                  className="op-link"
                  href={query("workbench/agents.csv", {
                    key: currentKey || undefined,
                    status: agentStatus !== "all" ? agentStatus : undefined,
                  })}
                  download
                >
                  导出代理（CSV）
                </a>
                <Action
                  disabled={sync.busy}
                  onClick={async () => {
                    const ok = await confirmAction({
                      title: "同步玩家与代理关联",
                      message: "确认同步尚未绑定且归属明确的玩家与代理账号？",
                      confirmLabel: "开始同步",
                    });
                    if (!ok) return;
                    sync.run(async () => {
                      const v = await request("workbench/agents/sync", {});
                      setTick((n) => n + 1);
                      notify("已关联 " + v.count + " 个账号。");
                    });
                  }}
                >
                  同步玩家关联
                </Action>
                <Button
                  theme="solid"
                  onClick={() => setEdit({ mode: "newAgent" })}
                >
                  登记代理
                </Button>
              </div>
            ))
          }
          action={
            tab === "applications"
              ? (r) => (
                  <Action onClick={() => setEdit({ mode: "review", row: r })}>
                    审核
                  </Action>
                )
              : (r) =>
                  Number(r.id) > 1 && (
                    <div className="op-inline">
                      {Number(r.status) === 0 ? (
                        <Action onClick={() => setEdit({ mode: "review", row: r })}>
                          审核
                        </Action>
                      ) : (
                        <Action
                          danger={Number(r.status) === 1}
                          onClick={() => setEdit({ mode: "state", row: r })}
                        >
                          {Number(r.status) === 1 ? "停用" : "启用"}
                        </Action>
                      )}
                      <Action onClick={() => setEdit({ mode: "resetPwd", row: r })}>
                        重置密码
                      </Action>
                      <Action onClick={() => setTreeAgentId(Number(r.id))}>
                        团队架构
                      </Action>
                    </div>
                  )
          }
        />
      )}
      <Message value={sync.message} />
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
      {edit && (
        <Dialog
          title={
            edit.mode === "newAgent"
              ? "登记代理"
              : edit.mode === "state"
                ? (Number(edit.row.status) === 1 ? "停用代理账号 · " : "启用代理账号 · ") +
                  edit.row.username
                : edit.mode === "resetPwd"
                  ? "重置代理登录密码 · " + edit.row.username
                  : "审核代理 " + edit.row.username
          }
          onClose={() => setEdit(null)}
        >
          {edit.mode === "newAgent" ? (
            <Form
              fields={[
                uidField,
                {
                  name: "login",
                  label: "代理登录名",
                  pattern: "[a-zA-Z0-9_]{3,32}",
                },
                {
                  name: "password",
                  label: "代理密码（8 至 64 位）",
                  type: "password",
                  autocomplete: "new-password",
                  minLength: 8,
                  maxLength: 64,
                },
                {
                  name: "phone",
                  label: "绑定手机号",
                  type: "tel",
                  pattern: "1[0-9]{10}",
                },
              ]}
              close={() => setEdit(null)}
              submit="登记代理"
              onSave={(v) => request("workbench/agents/add", v)}
              onDone={() => finish("代理登记已完成。")}
            />
          ) : edit.mode === "state" ? (
            <Form
              fields={[noteField("reason", "操作原因")]}
              close={() => setEdit(null)}
              danger={Number(edit.row.status) === 1}
              submit={Number(edit.row.status) === 1 ? "确认停用" : "确认启用"}
              onSave={(d) =>
                request("workbench/agents/" + edit.row.id + "/state", {
                  enabled: Number(edit.row.status) !== 1,
                  reason: d.reason,
                })
              }
              onDone={() =>
                finish(
                  Number(edit.row.status) === 1
                    ? "代理账号已停用并撤销在线会话。"
                    : "代理账号已恢复启用。",
                )
              }
            />
          ) : edit.mode === "resetPwd" ? (
            <Form
              fields={[
                {
                  name: "password",
                  label: "新登录密码（8 至 64 位）",
                  type: "password",
                  autocomplete: "new-password",
                  minLength: 8,
                  maxLength: 64,
                },
                noteField("reason", "重置原因"),
              ]}
              close={() => setEdit(null)}
              submit="确认重置密码"
              onSave={(d) =>
                request("workbench/agents/" + edit.row.id + "/reset-password", {
                  password: d.password,
                  reason: d.reason,
                })
              }
              onDone={() => finish("代理登录密码已重置，旧会话已自动下线。")}
            />
          ) : (
            <Form
              fields={[
                {
                  name: "approve",
                  label: "审核决定",
                  options: { true: "通过申请", false: "驳回申请" },
                },
                noteField("reason", "审核理由"),
              ]}
              close={() => setEdit(null)}
              submit="确认审核"
              onSave={(d) =>
                request("workbench/agents/review", {
                  id: edit.row.id,
                  approve: d.approve === "true",
                  reason: d.reason,
                })
              }
              onDone={() => {
                window.dispatchEvent(new Event("joker:support-updated"));
                finish("审核决定已保存。");
              }}
            />
          )}
        </Dialog>
      )}
    </>
  );
}
function PromotionArticles({ canEdit }) {
  const [channels, setChannels] = useState(null);
  const [edit, setEdit] = useState(null);
  const [created, setCreated] = useState(0);
  const [revision, setRevision] = useState(0);
  const [notice, setNotice] = useState("");
  function saved() {
    // 新文章回到首页展示；编辑原记录时保留当前页和查询条件。
    if (edit.record_id) setRevision((value) => value + 1);
    else setCreated((value) => value + 1);
    setEdit(null);
    notify("推广文章已保存。");
  }
  return (
    <>
      <Report
        key={created}
        refresh={revision}
        kind={canEdit ? "articles" : "publishedArticles"}
        title={canEdit ? "推广文章" : "已发布文章"}
        placeholder="文章编号或完整标题"
        columns={canEdit
          ? ["id", "title", "publication", "updated_at"]
          : ["id", "title", "updated_at"]
        }
        labels={{ publication: "发布状态" }}
        format={canEdit ? (row) => ({
          ...row,
          publication: Number(row.published) === 1 ? "已发布" : "草稿",
        }) : undefined}
        extra={canEdit && (
          <Button theme="solid" onClick={() => setEdit({})}>
            新建推广文章
          </Button>
        )}
        action={(row) => (
          <div className="op-inline">
            {canEdit && (
              <Action onClick={() => setEdit({ ...row, record_id: row.id })}>
                编辑
              </Action>
            )}
            <Action onClick={() => setChannels(row)}>渠道效果</Action>
            {(!canEdit || Number(row.published) === 1) && (
              <a className="op-link" target="_blank" rel="noreferrer" href={articleUrl(row.id)}>
                打开分享页
              </a>
            )}
          </div>
        )}
      />
      <Message value={notice && { text: notice }} />
      {channels && <ArticleChannels article={channels} published={!canEdit || Number(channels.published) === 1} onClose={() => setChannels(null)} />}
      {canEdit && edit && (
        <ContentEditor
          kind="articles"
          title="推广文章"
          row={edit}
          onClose={() => setEdit(null)}
          onSaved={saved}
        />
      )}
    </>
  );
}

export function Promotion({
  identity,
  navigate,
  initialTab,
  navSeq,
  RoomLookup,
  Tickets,
  ClubOverview,
}) {
  return (
    <SelectView
      initialView={initialTab}
      navSeq={navSeq}
      items={{
        funnel: "增长归因与漏斗",
        promoters: "推广绑定明细",
        articles: "推广文章",
      }}
    >
      {(kind) =>
        kind === "funnel" ? (
          <PromotionFunnel
            identity={identity}
            navigate={navigate}
            RoomLookup={RoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
          />
        ) : kind === "promoters" ? (
          <Report kind="promoters" title="推广员与会员" placeholder="玩家或推广员 UID" />
        ) : (
          <PromotionArticles canEdit={allowed(identity, "content")} />
        )
      }
    </SelectView>
  );
}
export function Ledger({ identity, initialTab, navSeq, navigate }) {
  const writable = identity?.permissions?.includes("financeWrite");
  return (
    <SelectView
      initialView={initialTab}
      navSeq={navSeq}
      items={{
        summary: "营收汇总",
        economy: "虚拟经济产消",
        gameRisk: "牌局盈亏与洗分",
        funnel: "支付转化与掉单",
        firstPay: "首充与复购阶梯",
        cohorts: "留存与 LTV 队列",
        leaderboard: "代理排行与漏斗",
        agentHealth: "代理留存与分佣",
        agentCardBurn: "会员耗卡与派卡动销",
        vipChurn: "VIP 流失预警",
        ledger: "按单查询",
        settlements: "分佣结算审批",
        rebates: "房卡返利",
        agentReports: "代理经营日报",
        recon: "渠道对账",
        reconSla: "对账与库存周转",
        rebateYield: "房主返利与筹码",
      }}
    >
      {(kind) =>
        kind === "summary" ? (
          <RevenueSummary identity={identity} navigate={navigate} />
        ) : kind === "reconSla" ? (
          <ReconSettlementSla identity={identity} navigate={navigate} />
        ) : kind === "rebateYield" ? (
          <RoomOwnerRebateCenter
            identity={identity}
            navigate={navigate}
            RoomLookup={RoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
          />
        ) : kind === "economy" ? (
          <EconomyBalance
            identity={identity}
            navigate={navigate}
            RoomLookup={RoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
          />
        ) : kind === "gameRisk" ? (
          <GameRiskCenter
            identity={identity}
            navigate={navigate}
            RoomLookup={RoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
          />
        ) : kind === "cohorts" ? (
          <CohortMatrix identity={identity} />
        ) : kind === "funnel" ? (
          <PaymentFunnel
            identity={identity}
            navigate={navigate}
            RoomLookup={RoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
          />
        ) : kind === "firstPay" ? (
          <FirstPayLifecycle
            identity={identity}
            navigate={navigate}
            RoomLookup={RoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
          />
        ) : kind === "leaderboard" ? (
          <AgentLeaderboard />
        ) : kind === "agentHealth" ? (
          <AgentNetworkHealth mode="ops" identity={identity} navigate={navigate} />
        ) : kind === "agentCardBurn" ? (
          <AgentMemberCardBurn
            mode="ops"
            identity={identity}
            navigate={navigate}
            RoomLookup={RoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
          />
        ) : kind === "vipChurn" ? (
          <VipChurnRadar
            identity={identity}
            navigate={navigate}
            RoomLookup={RoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
          />
        ) : kind === "settlements" ? (
          <AgentSettlements writable={writable} />
        ) : kind === "ledger" ? (
          <FixedQuery
            title="查询账务流水"
            path="ledger"
            exportPath="ledger.csv"
            format={(row) => {
              const out = { ...row };
              if ("roomcard_num" in row && "to_user_id" in row) {
                out.type = Number(row.type) === 1 ? "金币(钻石)" : "房卡";
              }
              if ("exchange_code" in row && "status" in row) {
                out.status =
                  { 0: "待发放", 1: "已发放", 2: "已确认" }[
                    Number(row.status)
                  ] ?? "待核实";
              }
              if ("wanted" in row && "accepted" in row) {
                out.accepted =
                  row.accepted === true || Number(row.accepted) === 1
                    ? "已到账"
                    : "未执行";
              }
              return out;
            }}
            fields={[
              {
                name: "kind",
                label: "账务类型",
                options: {
                  payments: "充值订单",
                  chips: "筹码购买",
                  chipRedemptions: "筹码兑回金币",
                  vault: "保险柜存取与收益提取",
                  roomOwnerRebates: "房主返利",
                  gifts: "资产互赠（房卡/金币）",
                  redemptions: "积分商城兑换",
                  hundredOrders: "百人场下注流水",
                  douniuSettlements: "牛牛单局资金回执",
                  club: "俱乐部收费",
                },
              },
              {
                name: "key",
                label: "订单号、请求号、局号、兑换码、UID 或俱乐部编号",
                maxLength: 100,
              },
            ]}
          />
        ) : kind === "agentReports" ? (
          <DailyReports writable={writable} />
        ) : kind === "recon" ? (
          <Reconciliation writable={writable} />
        ) : (
          <Report
            kind={kind}
            title="房卡分销返利"
            placeholder="输入代理编号查询"
          />
        )
      }
    </SelectView>
  );
}

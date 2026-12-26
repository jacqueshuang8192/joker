import { SelectControl } from "./SelectControl";
import React, { useEffect, useRef, useState } from "react";
import {
  Action,
  Badge,
  Brand,
  Button,
  CopyButton,
  Field,
  Glyph,
  Load,
  Message,
  Pager,
  Panel,
  PasswordInput,
  Primary,
  SummaryStrip,
  Table,
  useLoad,
  useTask,
  values,
} from "./ui";
import { cardRow, receiptText, reviewLabels } from "./CardReviews";
import { Dialog, Form, Tabs, checkedRequest, uidField, uuidV4 } from "./controls";
import { query, request } from "./api";
import { confirmAction, notify } from "./feedback";
import AgentTree from "./AgentTree";
import AgentNetworkHealth from "./AgentNetworkHealth";
import AgentMemberCardBurn from "./AgentMemberCardBurn";

const views = {
  members: "我的会员",
  memberBurn: "补卡商机与动销",
  recall: "沉睡会员召回",
  agents: "我的代理",
  teamTree: "伞下团队树",
  teamHealth: "下级健康与分佣结构",
  leaderboard: "下级排行与漏斗",
  dailyReports: "每日业绩",
  statement: "分佣对账单",
  rebates: "我的返利",
  settlements: "分佣结算",
  cards: "派发房卡",
  issued: "派发记录",
  recharge: "在线充值",
};
const recordHeaders = {
  members: ["userid", "nick_name", "create_date", "last_login"],
  agents: ["id", "username", "userid", "cardcount", "discount_label", "status_label", "addtime"],
  dailyReports: ["business_day", "payer_count", "order_count", "paid_amount", "commission_yuan"],
  rebates: ["id", "userid", "order_yuan", "tier_label", "income_yuan", "create_time"],
  issued: ["request_id", "uid", "cards", "balance_after", "reason", "review_state", "review_reason", "created_at"],
};
const exportableKinds = new Set(["members", "agents", "dailyReports", "rebates", "issued", "settlements"]);
const dateFilterableKinds = new Set(["dailyReports", "rebates", "issued"]);
const subAgentStatus = { "0": "待审核", "1": "正常", "-1": "已停用" };
const searchPlaceholders = {
  members: "会员 UID 或昵称",
  agents: "下级代理编号、UID 或登录账号",
  dailyReports: "营业日（如 2026-12-24）",
  rebates: "充值会员 UID 或返利单号",
  issued: "接收会员 UID 或请求编号",
};
const emptyHints = {
  members: "暂无已绑定的直属会员，可复制顶部代理绑定码或推广链接邀请玩家。",
  agents: "暂无下级代理记录，可在下方登记已购买代理礼包的会员。",
  dailyReports: "当前时间范围内暂无会员付费与每日业绩记录。",
  rebates: "当前筛选范围内暂无三级房卡分佣返利明细。",
  issued: "当前筛选范围内暂无向会员派发房卡的流水记录。",
};
const agencyBeijingDay = (daysAgo = 0) =>
  new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(
    Date.now() - daysAgo * 86400000,
  );

const AGENCY_LB_DAYS = { "7": "近 7 日", "30": "近 30 日" };
const AGENCY_LB_SORTS = {
  gmv: "按区间 GMV",
  orders: "按订单数",
  payers: "按付费人数",
  repeat: "按复购率",
  conversion: "按新绑转化率",
  commission: "按区间分佣",
  newBound: "按新增绑定",
};

function AgencyLeaderboard() {
  const [days, setDays] = useState("7");
  const [sort, setSort] = useState("gmv");
  const board = useLoad(query("agency/leaderboard", { days, sort }));
  return (
    <div className="op-stack">
      <div className="op-subbar">
        <Tabs label="统计窗口" items={AGENCY_LB_DAYS} value={days} onChange={setDays} />
        <div className="op-inline">
          <SelectControl aria-label="下级排序方式" value={sort} onChange={(e) => setSort(e.target.value)}>
            {Object.entries(AGENCY_LB_SORTS).map(([k, v]) => (
              <option key={k} value={k}>
                {v}
              </option>
            ))}
          </SelectControl>
          <a className="op-link" href={query("agency/leaderboard.csv", { days, sort })} download>
            导出下级排行（CSV）
          </a>
          <Action onClick={board.reload}>刷新</Action>
        </div>
      </div>
      <Load state={board}>
        {(data) => {
          const selfF = data.selfFunnel || {};
          const downF = data.downlineFunnel || {};
          const rows = (data.subAgents || []).map((r) => ({
            ...r,
            agent_label: `${r.agentId}（${r.username || "—"}）`,
            status_label: Number(r.status) === 1 ? "正常" : "停用",
            paidGmvText: "¥ " + Number(r.paidGmv || 0).toFixed(2),
            repeatText: `${r.repeatPayers || 0}（${Number(r.repeatRatePct || 0).toFixed(1)}%）`,
            cohortText: `${r.newBoundPayers || 0}/${r.newBoundPlayers || 0}（${Number(r.cohortConversionRatePct || 0).toFixed(1)}%）`,
            winCommText: "¥ " + ((Number(r.windowCommissionCents) || 0) / 100).toFixed(2),
            settleText: `已结 ¥${((Number(r.settledCommissionCents) || 0) / 100).toFixed(2)} / 待结 ¥${((Number(r.unsettledCommissionCents) || 0) / 100).toFixed(2)}`,
          }));
          return (
            <div className="op-stack">
              <SummaryStrip
                label="本人与团队转化漏斗"
                items={[
                  {
                    key: "selfGmv",
                    label: `本人${AGENCY_LB_DAYS[days]}直属 GMV`,
                    value: "¥ " + Number(selfF.paidGmv || 0).toFixed(2),
                    hint: `${Number(selfF.orderCount || 0)} 笔 · 付费 ${Number(selfF.uniquePayers || 0)} 人 · 复购率 ${Number(selfF.repeatRatePct || 0).toFixed(1)}%`,
                    tone: "good",
                  },
                  {
                    key: "selfConv",
                    label: "本人新绑 → 首期付费",
                    value: `${Number(selfF.newBoundPlayers || 0)} → ${Number(selfF.newBoundPayers || 0)}`,
                    hint: `新绑转化 ${Number(selfF.cohortConversionRatePct || 0).toFixed(1)}% · 累计绑定 ${Number(selfF.totalBoundPlayers || 0)} 人`,
                    tone: "info",
                  },
                  {
                    key: "downGmv",
                    label: `直属下级团队 GMV（${Number(data.totalSubAgents || 0)} 人）`,
                    value: "¥ " + Number(downF.paidGmv || 0).toFixed(2),
                    hint: `${Number(downF.orderCount || 0)} 笔 · 付费 ${Number(downF.uniquePayers || 0)} 人 · 复购 ${Number(downF.repeatPayers || 0)} 人`,
                    tone: "info",
                  },
                  {
                    key: "downConv",
                    label: "下级团队新绑转化 / 复购",
                    value: `${Number(downF.cohortConversionRatePct || 0).toFixed(1)}% / ${Number(downF.repeatRatePct || 0).toFixed(1)}%`,
                    hint: `下级新增绑定 ${Number(downF.newBoundPlayers || 0)} 人 · 区间分佣 ¥${((Number(downF.windowCommissionCents) || 0) / 100).toFixed(2)}`,
                    tone: "warn",
                  },
                ]}
              />
              <Table
                title="直属下级代理业绩排行榜"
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
                  agent_label: "下级代理",
                  uid: "玩家 UID",
                  paidGmvText: "区间 GMV",
                  orderCount: "订单数",
                  uniquePayers: "付费人数",
                  repeatText: "复购（复购率）",
                  cohortText: "新绑付费/新绑（转化率）",
                  totalBoundPlayers: "累计绑定",
                  winCommText: "区间分佣",
                  settleText: "分佣结算",
                  status_label: "状态",
                }}
                empty="名下暂无直属下级代理业绩记录。"
              />
            </div>
          );
        }}
      </Load>
    </div>
  );
}
function AgencyDailyDetailsModal({ day, onClose }) {
  const [page, setPage] = useState(0);
  const state = useLoad(query("agency/daily-details", { day, page }));
  return (
    <Dialog
      wide
      title={"营业日逐笔归因明细 · " + day}
      note="仅展示归属本人名下的直属订单与分润明细。"
      onClose={onClose}
    >
      <Load state={state}>
        {(data) => {
          const rows = (data.rows || []).map((r) => ({
            ...r,
            paid_yuan: "¥ " + Number(r.paid_amount || 0).toFixed(2),
            comm_yuan: "¥ " + Number(r.commission_yuan || 0).toFixed(2),
          }));
          return (
            <div className="op-stack">
              <Table
                title={"营业日 " + day}
                rows={rows}
                columns={[
                  "source_label",
                  "source_id",
                  "order_no",
                  "player_id",
                  "nick_name",
                  "direct_orders",
                  "paid_yuan",
                  "comm_yuan",
                ]}
                labels={{
                  source_label: "来源类型",
                  source_id: "流水号",
                  order_no: "商户单号",
                  player_id: "玩家 UID",
                  nick_name: "玩家昵称",
                  direct_orders: "直属笔数",
                  paid_yuan: "充值金额",
                  comm_yuan: "应计分佣",
                }}
                empty="当日暂无逐笔明细记录。"
              />
              <Pager page={page} count={rows.length} more={Boolean(data.hasMore)} change={setPage} />
            </div>
          );
        }}
      </Load>
    </Dialog>
  );
}

const STATEMENT_TIERS = {
  all: "全部分润层级",
  L1: "仅直属一级 (L1)",
  L2: "仅二级分润 (L2)",
  L3: "仅三级分润 (L3)",
};

function AgencyStatement({ refresh }) {
  const [draftStart, setDraftStart] = useState(() => agencyBeijingDay(29));
  const [draftEnd, setDraftEnd] = useState(() => agencyBeijingDay(0));
  const [activeStart, setActiveStart] = useState(() => agencyBeijingDay(29));
  const [activeEnd, setActiveEnd] = useState(() => agencyBeijingDay(0));
  const [tier, setTier] = useState("all");
  const [draftKey, setDraftKey] = useState("");
  const [activeKey, setActiveKey] = useState("");
  const [dateError, setDateError] = useState("");
  const [page, setPage] = useState(0);

  const state = useLoad(
    query("agency/statement", {
      start: activeStart || undefined,
      end: activeEnd || undefined,
      tier,
      key: activeKey || undefined,
      page,
    }),
  );

  const initialRefresh = useRef(refresh);
  useEffect(() => {
    if (initialRefresh.current !== refresh) {
      initialRefresh.current = refresh;
      state.reload();
    }
  }, [refresh]);

  function applyQuery(next = {}) {
    const ns = next.start ?? draftStart;
    const ne = next.end ?? draftEnd;
    if (ns && ne && ns > ne) {
      setDateError("开始日期不能晚于结束日期，请重新选择。");
      return;
    }
    setDateError("");
    const nk = (next.key ?? draftKey).trim();
    const unchanged = ns === activeStart && ne === activeEnd && nk === activeKey && page === 0;
    setActiveStart(ns);
    setActiveEnd(ne);
    setActiveKey(nk);
    setPage(0);
    if (unchanged) state.reload();
  }

  return (
    <div className="op-stack">
      <div className="split-line">
        <form
          role="search"
          className="report-filter"
          onSubmit={(e) => {
            e.preventDefault();
            applyQuery();
          }}
        >
          <Field label="分润层级">
            <select
              value={tier}
              onChange={(e) => {
                setTier(e.target.value);
                setPage(0);
              }}
            >
              {Object.entries(STATEMENT_TIERS).map(([k, v]) => (
                <option key={k} value={k}>
                  {v}
                </option>
              ))}
            </select>
          </Field>
          <Field label="开始日期">
            <input
              type="date"
              value={draftStart}
              max={draftEnd || agencyBeijingDay(0)}
              onChange={(e) => setDraftStart(e.target.value)}
            />
          </Field>
          <Field label="结束日期">
            <input
              type="date"
              value={draftEnd}
              min={draftStart || undefined}
              max={agencyBeijingDay(0)}
              onChange={(e) => setDraftEnd(e.target.value)}
            />
          </Field>
          <Field label="单号 / UID">
            <input
              type="search"
              maxLength={64}
              value={draftKey}
              placeholder="玩家 UID、返利单号或商户单号"
              onChange={(e) => {
                const v = e.target.value;
                setDraftKey(v);
                if (!v && activeKey) {
                  setActiveKey("");
                  setPage(0);
                }
              }}
            />
          </Field>
          <div className="op-actions">
            <Primary htmlType="submit">对账查询</Primary>
            <Action onClick={() => state.reload()}>刷新</Action>
          </div>
        </form>
        <a
          className="op-link"
          href={query("agency/statement.csv", {
            start: activeStart || undefined,
            end: activeEnd || undefined,
            tier,
            key: activeKey || undefined,
          })}
          download
        >
          导出对账单（CSV）
        </a>
      </div>
      <Message value={dateError ? { tone: "error", text: dateError } : null} onClose={() => setDateError("")} />

      <Load state={state}>
        {(data) => {
          const wf = data.waterfall || {};
          const ws = data.windowSummary || {};
          const rows = data.rows || [];
          const fmtYuan = (c) => "¥ " + ((Number(c) || 0) / 100).toFixed(2);
          return (
            <div className="op-stack">
              <SummaryStrip
                label="历史累计分佣与余额瀑布核对"
                items={[
                  {
                    key: "effective",
                    label: "历史有效总分佣",
                    value: fmtYuan(wf.effectiveTotalCents),
                    hint: `一级 ${fmtYuan(wf.ledgerL1Cents)} · 二级 ${fmtYuan(wf.ledgerL2Cents)} · 三级 ${fmtYuan(wf.ledgerL3Cents)}`,
                    tone: "info",
                  },
                  {
                    key: "approved",
                    label: "已审批结算总额",
                    value: fmtYuan(
                      (Number(wf.approvedWithdrawCents) || 0) +
                        (Number(wf.approvedExchangeCents) || 0),
                    ),
                    hint: `已提现 ${fmtYuan(wf.approvedWithdrawCents)} · 已兑卡 ${fmtYuan(wf.approvedExchangeCents)}（${Number(wf.approvedExchangeCards || 0)}张）`,
                    tone: "muted",
                  },
                  {
                    key: "frozen",
                    label: "审批中冻结",
                    value: fmtYuan(wf.pendingFrozenCents),
                    hint: `已驳回自动退回 ${Number(wf.rejectedCount || 0)} 笔（${fmtYuan(wf.rejectedCents)}）`,
                    tone: Number(wf.pendingFrozenCents) > 0 ? "warn" : "muted",
                  },
                  {
                    key: "avail",
                    label: "当前可结算余额",
                    value: fmtYuan(wf.availableCommissionCents),
                    hint: `所选区间 ${ws.txCount || 0} 笔 · 合计 ${fmtYuan(ws.totalCents)}`,
                    tone: Number(wf.availableCommissionCents) > 0 ? "good" : "muted",
                  },
                ]}
              />
              <Table
                title={`分佣逐笔订单归因明细（${data.start} 至 ${data.end}）`}
                rows={rows}
                columns={[
                  "id",
                  "create_time",
                  "tier_label",
                  "userid",
                  "nick_name",
                  "order_no",
                  "goods_name",
                  "order_yuan",
                  "income_yuan",
                ]}
                labels={{
                  id: "返利单号",
                  create_time: "结算时间",
                  tier_label: "分润层级",
                  userid: "玩家 UID",
                  nick_name: "玩家昵称",
                  order_no: "关联商户单号",
                  goods_name: "购买商品",
                  order_yuan: "订单金额(元)",
                  income_yuan: "本人分佣(元)",
                }}
                renderers={{
                  tier_label: (v, r) => (
                    <Badge tone={r.tier_code === "L1" ? "good" : r.tier_code === "L2" ? "info" : "muted"}>
                      {v}
                    </Badge>
                  ),
                  order_no: (v) => v || <span className="record-null">历史无关联单号</span>,
                  goods_name: (v) => v || <span className="record-null">—</span>,
                  income_yuan: (v) => <strong>¥ {v}</strong>,
                }}
                empty="所选区间内暂无分佣对账明细。"
              />
              <Pager
                page={page}
                count={rows.length}
                more={Boolean(data.hasMore)}
                change={setPage}
              />
            </div>
          );
        }}
      </Load>
    </div>
  );
}

const RECALL_INACTIVE = { "7": "沉默 ≥ 7 天", "14": "沉默 ≥ 14 天", "30": "沉默 ≥ 30 天" };
const RECALL_MIN_PAID = {
  "1000": "累计 ≥ ¥10",
  "5000": "累计 ≥ ¥50",
  "10000": "累计 ≥ ¥100",
  "50000": "累计 ≥ ¥500",
};
const RECALL_LOOKBACK = { "90": "近 90 天付费", "180": "近 180 天付费", "365": "近 365 天付费" };

function AgencyMemberRecall({ onDispatchCard }) {
  const [inactiveDays, setInactiveDays] = useState("7");
  const [minPaidCents, setMinPaidCents] = useState("5000");
  const [lookbackDays, setLookbackDays] = useState("180");

  const state = useLoad(
    query("agency/member-recall", { inactiveDays, minPaidCents, lookbackDays, limit: 100 }),
  );

  return (
    <div className="op-stack">
      <div className="split-line">
        <div className="op-inline">
          <Field label="沉默时长">
            <select value={inactiveDays} onChange={(e) => setInactiveDays(e.target.value)}>
              {Object.entries(RECALL_INACTIVE).map(([k, v]) => (
                <option key={k} value={k}>
                  {v}
                </option>
              ))}
            </select>
          </Field>
          <Field label="充值门槛">
            <select value={minPaidCents} onChange={(e) => setMinPaidCents(e.target.value)}>
              {Object.entries(RECALL_MIN_PAID).map(([k, v]) => (
                <option key={k} value={k}>
                  {v}
                </option>
              ))}
            </select>
          </Field>
          <Field label="回溯周期">
            <select value={lookbackDays} onChange={(e) => setLookbackDays(e.target.value)}>
              {Object.entries(RECALL_LOOKBACK).map(([k, v]) => (
                <option key={k} value={k}>
                  {v}
                </option>
              ))}
            </select>
          </Field>
          <Action onClick={() => state.reload()}>刷新名单</Action>
        </div>
        <a
          className="op-link"
          href={query("agency/member-recall.csv", { inactiveDays, minPaidCents, lookbackDays })}
          download
        >
          导出召回名单（CSV）
        </a>
      </div>

      <Load state={state}>
        {(data) => {
          const sum = data.summary || {};
          const rows = data.rows || [];
          return (
            <div className="op-stack">
              <SummaryStrip
                label="本人直属沉睡高价值会员概况"
                items={[
                  {
                    key: "total",
                    label: "待召回直属会员",
                    value: Number(sum.totalAtRisk || 0),
                    tone: Number(sum.totalAtRisk || 0) > 0 ? "warn" : "good",
                  },
                  {
                    key: "high",
                    label: "高危流失会员",
                    value: Number(sum.highRiskCount || 0),
                    tone: Number(sum.highRiskCount || 0) > 0 ? "bad" : "muted",
                  },
                  {
                    key: "lowCards",
                    label: "房卡紧缺（≤5 张）",
                    value: Number(sum.lowCardCount || 0),
                    hint: "建议优先派发关怀房卡促活",
                    tone: Number(sum.lowCardCount || 0) > 0 ? "info" : "muted",
                  },
                  {
                    key: "paid",
                    label: "涉及历史充值总额",
                    value: "¥ " + Number(sum.totalPaidAtRiskYuan || 0).toFixed(2),
                    tone: "info",
                  },
                ]}
              />
              <Table
                title="名下沉睡高价值会员清单（已剔除封禁号与机器人）"
                rows={rows}
                columns={[
                  "risk_level",
                  "uid",
                  "nick_name",
                  "card_count",
                  "lifetime_paid_yuan",
                  "order_count",
                  "inactive_days",
                  "last_active_at",
                  "last_paid_at",
                ]}
                labels={{
                  risk_level: "流失风险",
                  uid: "玩家 UID",
                  nick_name: "昵称",
                  card_count: "剩余房卡",
                  lifetime_paid_yuan: "历史累计充值",
                  order_count: "订单笔数",
                  inactive_days: "沉默天数",
                  last_active_at: "最近活跃",
                  last_paid_at: "最近充值",
                }}
                renderers={{
                  risk_level: (v) =>
                    v === "high" ? (
                      <Badge tone="bad">高危流失</Badge>
                    ) : v === "warn" ? (
                      <Badge tone="warn">中度预警</Badge>
                    ) : (
                      <Badge tone="muted">轻度关注</Badge>
                    ),
                  card_count: (v, r) =>
                    r.low_cards ? <Badge tone="bad">{v} 张 · 紧缺</Badge> : `${v} 张`,
                  lifetime_paid_yuan: (v) => <strong>¥ {v}</strong>,
                  inactive_days: (v) => `${v} 天`,
                }}
                action={(r) => (
                  <Action onClick={() => onDispatchCard(r.uid)}>去派卡召回</Action>
                )}
                empty="当前门槛下暂无沉睡直属高价值会员，运营留存表现良好。"
              />
            </div>
          );
        }}
      </Load>
    </div>
  );
}

function Records({ kind, refresh }) {
  const [page, setPage] = useState(0);
  const [draftKey, setDraftKey] = useState("");
  const [activeKey, setActiveKey] = useState("");
  const [draftStart, setDraftStart] = useState("");
  const [draftEnd, setDraftEnd] = useState("");
  const [activeStart, setActiveStart] = useState("");
  const [activeEnd, setActiveEnd] = useState("");
  const [dateError, setDateError] = useState("");
  const [detailDay, setDetailDay] = useState(null);
  const searchable = Boolean(searchPlaceholders[kind]);
  const hasDateRange = dateFilterableKinds.has(kind);
  const hasActiveFilter = Boolean(activeKey || activeStart || activeEnd);
  const records = useLoad(
    query("agency/lists/" + kind, {
      page,
      key: activeKey || undefined,
      start: activeStart || undefined,
      end: activeEnd || undefined,
    }),
  );
  const initialRefresh = useRef(refresh);
  useEffect(() => {
    if (initialRefresh.current !== refresh) {
      initialRefresh.current = refresh;
      records.reload();
    }
  }, [refresh]);
  function formatRows(raw) {
    const sliced = raw.slice(0, 50);
    if (kind === "issued") return sliced.map(cardRow);
    if (kind === "agents") {
      return sliced.map((r) => {
        const disc = Number(r.discount) || 100;
        return {
          ...r,
          discount_label: disc > 0 && disc < 100 ? `${disc}%` : "标准价",
          status_label: subAgentStatus[String(r.status)] ?? String(r.status ?? ""),
        };
      });
    }
    if (kind === "rebates") {
      return sliced.map((r) => ({
        ...r,
        order_yuan: "¥ " + ((Number(r.money) || 0) / 100).toFixed(2),
        tier_label: r.tier_label || "推广分佣",
        income_yuan: "¥ " + ((Number(r.income) || 0) / 100).toFixed(2),
      }));
    }
    if (kind === "dailyReports") {
      return sliced.map((r) => ({
        ...r,
        commission_yuan: ((Number(r.commission_cents) || 0) / 100).toFixed(2),
      }));
    }
    return sliced;
  }
  return (
    <div className="op-stack">
      <div className="split-line">
        {searchable || hasDateRange ? (
          <form
            role="search"
            className="report-filter"
            onSubmit={(e) => {
              e.preventDefault();
              if (hasDateRange && draftStart && draftEnd && draftStart > draftEnd) {
                setDateError("开始日期不能晚于结束日期，请重新选择。");
                return;
              }
              setDateError("");
              const nextKey = draftKey.trim();
              if (
                nextKey === activeKey &&
                draftStart === activeStart &&
                draftEnd === activeEnd &&
                page === 0
              ) {
                records.reload();
                return;
              }
              setActiveKey(nextKey);
              setActiveStart(draftStart);
              setActiveEnd(draftEnd);
              setPage(0);
            }}
          >
            {searchable && (
              <Field label="检索条件">
                <input
                  type="search"
                  maxLength={64}
                  value={draftKey}
                  onChange={(e) => {
                    const v = e.target.value;
                    setDraftKey(v);
                    if (!v && activeKey) {
                      setActiveKey("");
                      setPage(0);
                    }
                  }}
                  placeholder={searchPlaceholders[kind]}
                />
              </Field>
            )}
            {hasDateRange && (
              <>
                <Field label="开始日期">
                  <input
                    type="date"
                    value={draftStart}
                    max={draftEnd || agencyBeijingDay(0)}
                    onChange={(e) => setDraftStart(e.target.value)}
                  />
                </Field>
                <Field label="结束日期">
                  <input
                    type="date"
                    value={draftEnd}
                    min={draftStart || undefined}
                    max={agencyBeijingDay(0)}
                    onChange={(e) => setDraftEnd(e.target.value)}
                  />
                </Field>
                <div className="op-inline">
                  <Action
                    onClick={() => {
                      const d = agencyBeijingDay(0);
                      setDateError("");
                      setDraftStart(d);
                      setDraftEnd(d);
                      setActiveStart(d);
                      setActiveEnd(d);
                      setActiveKey(draftKey.trim());
                      setPage(0);
                    }}
                  >
                    今日
                  </Action>
                  <Action
                    onClick={() => {
                      const d = agencyBeijingDay(1);
                      setDateError("");
                      setDraftStart(d);
                      setDraftEnd(d);
                      setActiveStart(d);
                      setActiveEnd(d);
                      setActiveKey(draftKey.trim());
                      setPage(0);
                    }}
                  >
                    昨日
                  </Action>
                  <Action
                    onClick={() => {
                      const s = agencyBeijingDay(6);
                      const e = agencyBeijingDay(0);
                      setDateError("");
                      setDraftStart(s);
                      setDraftEnd(e);
                      setActiveStart(s);
                      setActiveEnd(e);
                      setActiveKey(draftKey.trim());
                      setPage(0);
                    }}
                  >
                    近 7 日
                  </Action>
                </div>
              </>
            )}
            <div className="op-actions">
              <Primary htmlType="submit">查询</Primary>
              <Action onClick={() => records.reload()} title="刷新当前列表">
                刷新
              </Action>
              {hasActiveFilter && (
                <Action
                  onClick={() => {
                    setDateError("");
                    setDraftKey("");
                    setActiveKey("");
                    setDraftStart("");
                    setDraftEnd("");
                    setActiveStart("");
                    setActiveEnd("");
                    setPage(0);
                  }}
                >
                  清除
                </Action>
              )}
            </div>
          </form>
        ) : (
          <span />
        )}
        {exportableKinds.has(kind) && (
          <a
            className="op-link"
            href={query("agency/export/" + kind + ".csv", {
              key: activeKey || undefined,
              start: activeStart || undefined,
              end: activeEnd || undefined,
            })}
            download
          >
            导出 CSV
          </a>
        )}
      </div>
      <Message value={dateError ? { tone: "error", text: dateError } : null} onClose={() => setDateError("")} />
      <Load state={records}>
        {(rows) => {
          const visible = formatRows(rows);
          return (
            <>
              <Table
                rows={visible}
                columns={recordHeaders[kind]}
                title={views[kind]}
                empty={
                  hasActiveFilter
                    ? "当前筛选条件下没有匹配记录。"
                    : emptyHints[kind] || "暂无记录。"
                }
                labels={{
                  ...reviewLabels,
                  discount_label: "购卡折扣",
                  status_label: "账号状态",
                  order_yuan: "消费金额（元）",
                  tier_label: "分佣层级",
                  income_yuan: "本人返利（元）",
                  income: "本人返利（分）",
                  balance_after: "派发后库存",
                  commission_yuan: "应计分佣（元）",
                }}
                action={
                  kind === "dailyReports"
                    ? (r) =>
                        r.business_day ? (
                          <Action onClick={() => setDetailDay(String(r.business_day))}>
                            查看明细
                          </Action>
                        ) : null
                    : undefined
                }
              />
              <Pager
                page={page}
                count={visible.length}
                change={setPage}
                more={rows.length > 50}
              />
              {detailDay && (
                <AgencyDailyDetailsModal
                  day={detailDay}
                  onClose={() => setDetailDay(null)}
                />
              )}
            </>
          );
        }}
      </Load>
    </div>
  );
}

const settleStateLabels = { pending: "待财务审批", approved: "已通过", rejected: "已驳回" };
const settleKindLabels = { withdraw: "分佣提现", stock_exchange: "兑换房卡库存" };

function AgencySettlements({ availableCents = 0, updated }) {
  const [state, setState] = useState("all");
  const [page, setPage] = useState(0);
  const [applyMode, setApplyMode] = useState(null);
  const [withdrawAmount, setWithdrawAmount] = useState("");
  const [withdrawPayee, setWithdrawPayee] = useState("");
  const tokenMapRef = useRef(new Map());
  const withdrawTask = useTask();
  const list = useLoad(query("agency/settlements", { state, page }));
  const products = useLoad(applyMode === "stock_exchange" ? "agency/lists/products" : null);
  const maxWithdrawYuan = Math.min(1000000, Math.floor(Math.max(0, availableCents)) / 100);
  const canWithdraw = availableCents >= 100;

  function requestIdForPayload(payload) {
    const sig = JSON.stringify(payload);
    if (!tokenMapRef.current.has(sig)) {
      tokenMapRef.current.set(sig, "settle-" + uuidV4());
    }
    return tokenMapRef.current.get(sig);
  }

  function openApply(mode) {
    tokenMapRef.current = new Map();
    setWithdrawAmount("");
    setWithdrawPayee("");
    withdrawTask.clearMessage();
    setApplyMode(mode);
  }

  const productOptions = React.useMemo(() => {
    if (!Array.isArray(products.data) || !products.data.length) return null;
    return Object.fromEntries(
      products.data.map((p) => [
        String(p.goodsid),
        `${p.goodsname} · ¥${p.goodsprice}（兑 ${p.cardnum} 张房卡）`,
      ]),
    );
  }, [products.data]);

  return (
    <div className="op-stack">
      <div className="split-line">
        <div className="op-inline">
          <Field label="单据状态">
            <select
              value={state}
              onChange={(e) => {
                setState(e.target.value);
                setPage(0);
              }}
            >
              <option value="all">全部单据</option>
              <option value="pending">待财务审批</option>
              <option value="approved">已通过</option>
              <option value="rejected">已驳回</option>
            </select>
          </Field>
        </div>
        <div className="op-inline">
          <a
            className="op-link"
            href={query("agency/export/settlements.csv", {
              state: state !== "all" ? state : undefined,
            })}
            download
          >
            导出结算记录（CSV）
          </a>
          <Action onClick={() => openApply("stock_exchange")}>分佣兑换房卡</Action>
          <Button
            theme="solid"
            disabled={!canWithdraw}
            title={canWithdraw ? undefined : "可结算余额满 ¥1.00 后可申请提现"}
            onClick={() => openApply("withdraw")}
          >
            申请分佣提现
          </Button>
        </div>
      </div>

      <Load state={list}>
        {(rows) => (
          <>
            <Table
              title="分佣结算记录"
              rows={rows.slice(0, 50).map((r) => ({
                ...r,
                kind_label: settleKindLabels[r.settle_kind] || r.settle_kind,
                amount_yuan: "¥ " + ((Number(r.amount_cents) || 0) / 100).toFixed(2),
                state_label: settleStateLabels[r.state] || r.state,
              }))}
              columns={[
                "id",
                "kind_label",
                "amount_yuan",
                "cards_granted",
                "payee_info",
                "state_label",
                "review_note",
                "created_at",
                "reviewed_at",
              ]}
              labels={{
                id: "单号",
                kind_label: "类型",
                amount_yuan: "金额",
                cards_granted: "兑换房卡",
                payee_info: "收款账户 / 套餐说明",
                state_label: "状态",
                review_note: "财务备注",
                created_at: "申请时间",
                reviewed_at: "审批时间",
              }}
              empty="暂无分佣提现或兑换房卡申请记录。"
            />
            <Pager
              page={page}
              count={Math.min(rows.length, 50)}
              change={setPage}
              more={rows.length > 50}
            />
          </>
        )}
      </Load>

      {applyMode && (
        <Dialog
          title={applyMode === "withdraw" ? "申请分佣提现" : "使用可结算分佣兑换房卡库存"}
          note={`当前可结算分佣余额：¥ ${(availableCents / 100).toFixed(2)}。提交后相应额度冻结，财务驳回将自动退回可用余额。`}
          onClose={() => setApplyMode(null)}
        >
          {applyMode === "withdraw" ? (
            <form
              className="op-form"
              onSubmit={(e) => {
                e.preventDefault();
                withdrawTask.run(async () => {
                  const amountYuan = Number(withdrawAmount);
                  const payeeInfo = withdrawPayee.trim();
                  if (!Number.isFinite(amountYuan) || amountYuan < 1 || amountYuan > Math.max(1, maxWithdrawYuan)) {
                    throw new Error(`提现金额须在 1.00 ～ ${maxWithdrawYuan.toFixed(2)} 元之间。`);
                  }
                  if (payeeInfo.length < 2 || payeeInfo.length > 200) {
                    throw new Error("请填写 2 至 200 字的收款方式与账号信息。");
                  }
                  const payload = { settleKind: "withdraw", amountYuan, payeeInfo };
                  await request("agency/settlements", {
                    ...payload,
                    requestId: requestIdForPayload(payload),
                  });
                  setApplyMode(null);
                  list.reload();
                  updated();
                  notify("分佣提现申请已提交，请等待财务审核打款。");
                });
              }}
            >
              <fieldset disabled={withdrawTask.busy} className="op-fieldset">
                {canWithdraw && (
                  <div className="op-inline">
                    <Action onClick={() => setWithdrawAmount(maxWithdrawYuan.toFixed(2))}>
                      填入最大可提现 ¥{maxWithdrawYuan.toFixed(2)}
                    </Action>
                  </div>
                )}
                <Field label={`提现金额（元，1.00 ～ ${maxWithdrawYuan.toFixed(2)} 元）`}>
                  <input
                    name="amountYuan"
                    type="number"
                    min="1"
                    max={Math.max(1, maxWithdrawYuan)}
                    step="0.01"
                    value={withdrawAmount}
                    onChange={(e) => setWithdrawAmount(e.target.value)}
                    required
                  />
                </Field>
                <Field label="收款方式与账号（如支付宝/银行卡/姓名）">
                  <textarea
                    name="payeeInfo"
                    rows={3}
                    minLength={2}
                    maxLength={200}
                    value={withdrawPayee}
                    onChange={(e) => setWithdrawPayee(e.target.value)}
                    required
                  />
                </Field>
                <div className="op-actions">
                  <Primary htmlType="submit" disabled={withdrawTask.busy}>
                    {withdrawTask.busy ? "提交中…" : "提交提现申请"}
                  </Primary>
                  <Action disabled={withdrawTask.busy} onClick={() => setApplyMode(null)}>
                    取消
                  </Action>
                </div>
              </fieldset>
              <Message value={withdrawTask.message} onClose={withdrawTask.clearMessage} />
            </form>
          ) : (
            <Load state={products}>
              {() =>
                productOptions ? (
                  <Form
                    fields={[
                      {
                        name: "goodsId",
                        label: "选择代理房卡套餐",
                        options: productOptions,
                      },
                      {
                        name: "quantity",
                        label: "兑换份数",
                        type: "number",
                        min: 1,
                        max: 100,
                        defaultValue: 1,
                      },
                    ]}
                    close={() => setApplyMode(null)}
                    submit="提交兑卡申请"
                    onSave={(d) => {
                      const payload = {
                        settleKind: "stock_exchange",
                        goodsId: Number(d.goodsId),
                        quantity: Number(d.quantity),
                      };
                      return request("agency/settlements", {
                        ...payload,
                        requestId: requestIdForPayload(payload),
                      });
                    }}
                    onDone={() => {
                      setApplyMode(null);
                      list.reload();
                      updated();
                      notify("分佣兑卡申请已提交，财务审批通过后房卡将自动入账库存。");
                    }}
                  />
                ) : (
                  <p>当前暂无在售代理房卡套餐可供兑换。</p>
                )
              }
            </Load>
          )}
        </Dialog>
      )}
    </div>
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
            {(rows) => {
              const visibleProducts = rows.slice(0, 50);
              return visibleProducts.length ? (
                <form
                  className="op-form"
                  method="post"
                  action="../sfPay/rongZhouPayOrder"
                  target="_blank"
                  rel="noreferrer"
                >
                  <input type="hidden" name="userId" value={uid} />
                  <Field label="房卡商品">
                    <select name="goodsId">
                      {visibleProducts.map((item) => (
                        <option key={item.goodsid} value={item.goodsid}>
                          {item.goodsname} · {item.goodsprice} 元（{item.cardnum} 张房卡）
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
                  <Field label="支付方式">
                    <select name="payType" defaultValue="W">
                      <option value="W">微信支付</option>
                      <option value="Z">支付宝</option>
                    </select>
                  </Field>
                  <Primary>前往收银台</Primary>
                </form>
              ) : (
                <p>暂无在售房卡商品。</p>
              );
            }}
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
    [refresh, setRefresh] = useState(0),
    [changingPwd, setChangingPwd] = useState(false),
    [cardPrefill, setCardPrefill] = useState(null),
    [treeKeyword, setTreeKeyword] = useState("");
  const profile = useLoad("agency/session");
  const overview = useLoad("agency/overview");
  const initialRefresh = useRef(refresh);
  useEffect(() => {
    if (initialRefresh.current !== refresh) {
      initialRefresh.current = refresh;
      profile.reload();
      overview.reload();
    }
  }, [refresh]);
  const ov = overview.data;
  const ovLoading = overview.loading && !ov;
  const ovError = overview.error || profile.error;
  const availableCents = Number(ov?.availableCommissionCents) || 0;
  const totalCents = Number(ov?.totalCommissionCents) || 0;
  const pendingCents = Number(ov?.pendingSettlementCents) || 0;
  const discountVal = Number(ov?.discount) || 100;
  const agentBindCode = String(ov?.agentBindCode ?? identity.id);
  const promoterCode = String(ov?.promoterCode ?? identity.uid);
  const hallShareUrl = ov?.hallShareUrl ? String(ov.hallShareUrl) : "";
  function switchView(nextView) {
    if (nextView !== "cards") setCardPrefill(null);
    if (nextView !== "teamTree") setTreeKeyword("");
    setView(nextView);
  }
  return (
    <main className="agency-shell">
      <header className="agency-header">
        <Brand />
        <div className="op-inline">
          <CopyButton
            text={agentBindCode}
            label={"复制代理码 #" + agentBindCode}
          />
          <CopyButton
            text={promoterCode}
            label={"复制推广 UID " + promoterCode}
          />
          {hallShareUrl && (
            <CopyButton text={hallShareUrl} label="复制推广链接" />
          )}
          <Action onClick={() => setChangingPwd(true)}>修改密码</Action>
          <Action onClick={logout}>退出登录</Action>
        </div>
      </header>
      <div className="work-content">
        <div className="page-heading">
          <h1>代理工作台</h1>
          <p>
            {identity.username} · 代理绑定码 #{agentBindCode} · 推广员 UID{" "}
            {promoterCode} · 购卡折扣{" "}
            {ovLoading
              ? "加载中…"
              : discountVal > 0 && discountVal < 100
                ? `${discountVal}%`
                : "100%（标准价）"}
          </p>
        </div>
        {ovError && (
          <div className="load-error" role="alert">
            <span>代理概览数据加载失败：{ovError}</span>
            <Action
              onClick={() => {
                profile.reload();
                overview.reload();
              }}
            >
              重试
            </Action>
          </div>
        )}
        <SummaryStrip
          label="代理资产与推广概览"
          items={[
            {
              key: "cards",
              label: "房卡库存",
              value:
                profile.loading && !profile.data && ovLoading
                  ? "加载中…"
                  : Number(profile.data?.cards ?? ov?.cards ?? identity.cards).toLocaleString("zh-CN"),
              tone: "info",
              onClick: () => switchView("cards"),
            },
            {
              key: "available",
              label: "可结算分佣",
              value: ovLoading ? "加载中…" : "¥ " + (availableCents / 100).toFixed(2),
              tone: availableCents > 0 ? "good" : "muted",
              onClick: () => switchView("settlements"),
            },
            {
              key: "total",
              label: "累计总分佣",
              value: ovLoading ? "加载中…" : "¥ " + (totalCents / 100).toFixed(2),
              tone: "info",
              onClick: () => switchView("statement"),
            },
            {
              key: "pending",
              label: "审批冻结中",
              value: ovLoading ? "加载中…" : "¥ " + (pendingCents / 100).toFixed(2),
              tone: pendingCents > 0 ? "warn" : "muted",
              onClick: () => switchView("settlements"),
            },
            {
              key: "members",
              label: "直属会员 / 下级代理",
              value: ovLoading
                ? "加载中…"
                : `${Number(ov?.directMembers ?? 0)} / ${Number(ov?.subAgents ?? 0)}`,
              hint: `推广绑定 ${Number(ov?.invitedPlayers ?? ov?.promotedPlayers ?? 0)} 人`,
              tone: "muted",
              onClick: () => switchView("members"),
            },
          ]}
        />
        <Tabs
          items={views}
          value={view}
          onChange={switchView}
        />
        <Panel key={view} title={views[view]}>
          {view === "recharge" ? (
            <Recharge uid={identity.uid} />
          ) : view === "statement" ? (
            <AgencyStatement refresh={refresh} />
          ) : view === "memberBurn" ? (
            <AgentMemberCardBurn
              mode="agency"
              onQuickDispatch={(uid, cards, reason) => {
                setCardPrefill({
                  uid: String(uid),
                  cards: cards ? String(cards) : "",
                  reason: reason || "活跃低卡会员及时补卡",
                  seq: Date.now(),
                });
                setView("cards");
              }}
            />
          ) : view === "recall" ? (
            <AgencyMemberRecall
              onDispatchCard={(uid) => {
                setCardPrefill({
                  uid: String(uid),
                  reason: "老会员回流房卡关怀",
                  seq: Date.now(),
                });
                setView("cards");
              }}
            />
          ) : view === "teamTree" ? (
            <AgentTree mode="agency" initialKeyword={treeKeyword} />
          ) : view === "teamHealth" ? (
            <AgentNetworkHealth
              mode="agency"
              onOpenTree={(id) => {
                setTreeKeyword(id ? String(id) : "");
                setView("teamTree");
              }}
            />
          ) : view === "leaderboard" ? (
            <AgencyLeaderboard />
          ) : view === "cards" ? (
            <CardForm
              agentId={identity.id}
              prefill={cardPrefill}
              onClearPrefill={() => setCardPrefill(null)}
              updated={() => setRefresh((i) => i + 1)}
            />
          ) : view === "settlements" ? (
            <AgencySettlements
              availableCents={availableCents}
              updated={() => setRefresh((i) => i + 1)}
            />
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
      {changingPwd && (
        <Dialog
          title="修改代理登录密码"
          note="修改成功后当前窗口保持在线，其他终端的旧登录会话将自动失效。"
          onClose={() => setChangingPwd(false)}
        >
          <Form
            fields={[
              {
                name: "oldPassword",
                label: "当前密码",
                type: "password",
                autocomplete: "current-password",
                maxLength: 128,
              },
              {
                name: "newPassword",
                label: "新密码（8 至 64 位）",
                type: "password",
                autocomplete: "new-password",
                minLength: 8,
                maxLength: 64,
              },
              {
                name: "confirmPassword",
                label: "确认新密码",
                type: "password",
                autocomplete: "new-password",
                minLength: 8,
                maxLength: 64,
              },
            ]}
            close={() => setChangingPwd(false)}
            submit="保存新密码"
            onSave={(d) => {
              if (d.newPassword !== d.confirmPassword) {
                throw new Error("两次输入的新密码不一致。");
              }
              return request("agency/password", {
                oldPassword: d.oldPassword,
                newPassword: d.newPassword,
              });
            }}
            onDone={() => {
              setChangingPwd(false);
              notify("代理登录密码已更新。");
            }}
          />
        </Dialog>
      )}
    </main>
  );
}
function CardForm({ agentId, prefill = null, onClearPrefill, updated }) {
  const task = useTask();
  return (
    <form
      key={prefill ? prefill.seq : "default"}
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
          if (onClearPrefill) onClearPrefill();
          updated();
          const msg = receiptText(receipt);
          notify(msg);
          return msg;
        });
      }}
    >
      <fieldset disabled={task.busy} className="op-fieldset">
        <Field label="直属会员 UID">
          <input
            name="uid"
            type="text"
            inputMode="numeric"
            pattern={uidField.pattern}
            maxLength={18}
            defaultValue={prefill?.uid || ""}
            required
          />
        </Field>
        <Field label="房卡数量">
          <input
            name="cards"
            type="number"
            min="1"
            max="2147483647"
            defaultValue={prefill?.cards || ""}
            required
          />
        </Field>
        <Field label="派发原因">
          <input
            name="reason"
            maxLength="200"
            defaultValue={prefill?.reason || ""}
            required
          />
        </Field>
        <Primary disabled={task.busy}>确认派发</Primary>
      </fieldset>
      <Message value={task.message} onClose={task.clearMessage} />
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
          notify("已登记下级代理 " + v.login + "。");
          return "已登记下级代理。";
        });
      }}
    >
      <fieldset disabled={task.busy} className="op-fieldset">
        <Field label="会员 UID">
          <input
            name="uid"
            type="text"
            inputMode="numeric"
            pattern={uidField.pattern}
            maxLength={18}
            required
          />
        </Field>
        <Field label="代理账号">
          <input name="login" pattern="[A-Za-z0-9_]{3,32}" maxLength={32} required />
        </Field>
        <Field label="初始密码（8 至 64 位）">
          <PasswordInput
            name="password"
            minLength="8"
            maxLength="64"
            autoComplete="new-password"
            required
          />
        </Field>
        <Field label="手机号码">
          <input name="phone" type="tel" pattern="1[0-9]{10}" maxLength={11} required />
        </Field>
        <Primary disabled={task.busy}>登记代理</Primary>
      </fieldset>
      <Message value={task.message} onClose={task.clearMessage} />
    </form>
  );
}

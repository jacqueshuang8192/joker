import React, { useEffect, useState } from "react";
import { Action, Badge, Field, Load, Pager, Panel, Primary, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { query } from "./api";
import { notify } from "./feedback";
import { cardRow, reviewLabels } from "./CardReviews";
import GovernancePosture from "./GovernancePosture";

/** 与后端 AuditHistory.ACTION_CATEGORIES 对齐的运营审计分类（含跨领域高危预设）。 */
export const AUDIT_CATEGORIES = {
  "": "全部业务分类",
  high_risk: "全部高危操作",
  money_assets: "资金与派卡变更",
  order_tamper: "订单改价与删单",
  account_security: "封禁与账号权限安全",
  db_danger: "数据库备份与还原",
  data_exports: "批量数据导出",
  auth_access: "账号与权限安全",
  players: "玩家资料与管控",
  cards: "房卡派发与复核",
  orders_finance: "订单与财务对账",
  tickets_chat: "客服与工单处理",
  agents: "代理与分佣结算",
  clubs_rooms: "俱乐部与牌桌治理",
  content_settings: "公告商城与运营设置",
  system: "数据库与系统维护",
};

const SENSITIVE_PRESETS = [
  ["high_risk", "全部高危操作", "bad"],
  ["money_assets", "资金与派卡", "warn"],
  ["order_tamper", "订单改价/删单", "warn"],
  ["account_security", "封禁与权限安全", "bad"],
  ["db_danger", "数据库维护", "warn"],
  ["data_exports", "批量数据导出", "info"],
];

const HIGH_RISK_SET = new Set([
  "保存运营账号", "保存岗位", "删除岗位", "删除账号", "撤销运营会话",
  "封禁", "解封", "重置密码与恢复码", "解绑玩家微信", "强制玩家下线",
  "房卡direct", "房卡stock", "房卡agent", "房卡直接派发", "代理库存充值", "从代理库存派发",
  "申请大额派卡", "批准大额派卡", "修改派卡复核门槛",
  "更正订单", "删除订单", "审批代理分佣提现", "审批代理分佣兑卡", "驳回代理分佣结算",
  "编辑三级分佣", "重置代理密码", "停用代理账号",
  "渠道设置", "微信登录配置", "注册初始资产", "设置房主返利",
  "登记数据库还原", "删除数据库备份",
]);

const FILTER_KEYS = ["category", "start", "end", "operator", "action", "reference"];

function pickAuditFilter(raw) {
  if (!raw || typeof raw !== "object") return {};
  const out = {};
  for (const k of FILTER_KEYS) {
    if (raw[k] != null && String(raw[k]).trim() !== "") {
      out[k] = String(raw[k]).trim();
    }
  }
  return out;
}

/** 仅当审计动作的 subject 明确为玩家 UID 时才开放快捷档案穿透（白名单防误跳他类主键）。 */
const PLAYER_UID_AUDIT_ACTIONS = new Set([
  "封禁",
  "解封",
  "初始化用户名",
  "重置密码与恢复码",
  "解绑玩家微信",
  "强制玩家下线",
  "房卡直接派发",
  "从代理库存派发",
  "房卡direct",
  "房卡agent",
  "登记下级代理",
  "登记工单",
  "客服在线回复",
  "导出玩家关联图谱",
]);

function extractAuditedPlayerUid(row) {
  if (!row) return null;
  const act = String(row.action || "").trim();
  const subj = String(row.subject || "").trim();
  const prefixed = /^(?:UID|玩家)\s*[:#]?\s*([1-9]\d{0,17})$/i.exec(subj);
  if (prefixed) return prefixed[1];
  if (!PLAYER_UID_AUDIT_ACTIONS.has(act)) return null;
  return /^[1-9]\d{0,17}$/.test(subj) ? subj : null;
}

const filters = [
  ["start", "开始日期", "date"],
  ["end", "结束日期", "date"],
  ["operator", "经办账号", "search", 64, "输入经办人账号"],
  ["action", "操作动作", "search", 40, "如：派发房卡、封禁"],
  ["reference", "业务编号或详情关键词", "search", 120, "UID、订单号或关键词"],
];

function shanghaiDay(offsetDays = 0) {
  const target = new Date(Date.now() + offsetDays * 86400000);
  return new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(
    target,
  );
}

function Receipt({ requestId, close }) {
  const receipt = useLoad(query("audit/card-receipt", { requestId }));
  return (
    <Dialog wide title="房卡派发原单" onClose={close}>
      <Load state={receipt}>{row => {
        const hasReview = Boolean(
          row.reviewer_name ||
            (row.review_state && row.review_state !== "issued"),
        );
        return (
          <Table
            rows={[cardRow(row)]}
            title="派发原单"
            columns={[
              "request_id",
              "kind",
              "uid",
              ...(row.kind === "agent" ? ["agent_id"] : []),
              "cards",
              "balance_after",
              "operator_name",
              "reason",
              "created_at",
              ...(hasReview
                ? [
                    "threshold_cards",
                    "review_state",
                    "reviewer_name",
                    "review_reason",
                    "reviewed_at",
                  ]
                : []),
            ]}
            labels={{
              ...reviewLabels,
              uid: row.kind === "stock" ? "接收代理编号" : "接收玩家 UID",
              agent_id: "库存来源代理",
              balance_after: "到账后余额",
              reason: "派发原因",
            }}
          />
        );
      }}</Load>
    </Dialog>
  );
}

export default function AuditHistory({
  identity,
  initialFilter = null,
  PlayerProfile = null,
  RoomLookup = null,
  Tickets = null,
  ClubOverview = null,
  navigate = null,
}) {
  const [viewTab, setViewTab] = useState(() =>
    initialFilter?.tab === "governance" ? "governance" : "logs",
  );
  const [draft, setDraft] = useState(() => pickAuditFilter(initialFilter));
  const [active, setActive] = useState(() => pickAuditFilter(initialFilter));
  const [cursors, setCursors] = useState([null]);
  const [receipt, setReceipt] = useState(null);
  const [profileUid, setProfileUid] = useState(null);
  const prevInitialKeyRef = React.useRef(
    JSON.stringify({
      t: initialFilter?.tab || "logs",
      f: pickAuditFilter(initialFilter),
      s: initialFilter?._navSeq ?? 0,
    }),
  );
  useEffect(() => {
    const seeded = pickAuditFilter(initialFilter);
    const nextTab = initialFilter?.tab === "governance" ? "governance" : "logs";
    const nextKey = JSON.stringify({ t: nextTab, f: seeded, s: initialFilter?._navSeq ?? 0 });
    if (nextKey !== prevInitialKeyRef.current) {
      prevInitialKeyRef.current = nextKey;
      setViewTab(nextTab);
      setDraft(seeded);
      setActive(seeded);
      setCursors([null]);
      setProfileUid(null);
      setReceipt(null);
    }
  }, [initialFilter]);
  const history = useLoad(
    viewTab === "logs" ? query("audit/search", { ...active, before: cursors.at(-1) }) : null,
  );
  const canIssue =
    allowed(identity, "issue") || allowed(identity, "issueReview");
  const canViewPlayers = allowed(identity, "players") && Boolean(PlayerProfile);
  function apply(next) {
    const clean = Object.fromEntries(Object.entries(next).filter(([, value]) => value && String(value).trim()));
    if (clean.start && clean.end && String(clean.start) > String(clean.end)) {
      notify("开始日期不能晚于结束日期，请调整后重试。", { tone: "warn" });
      return;
    }
    setActive(clean);
    setCursors([null]);
    history.reload();
  }
  function applyPreset(patch) {
    const next = { ...draft, ...patch };
    setDraft(next);
    apply(next);
  }
  return (
    <div className="op-stack">
      <Tabs
        label="审计与治理视图"
        items={{
          logs: "操作审计日志",
          governance: "安全与治理态势",
        }}
        value={viewTab}
        onChange={setViewTab}
      />
      {viewTab === "governance" ? (
        <GovernancePosture identity={identity} navigate={navigate} />
      ) : (
      <Panel
      title="查询操作记录"
      hint="日期按北京时间计算。可按玩家 UID、订单号、房卡派发请求号或操作说明检索。"
      action={
        <div className="op-inline">
          <Action
            size="small"
            onClick={() => {
              const today = shanghaiDay(0);
              applyPreset({ start: today, end: today });
            }}
          >
            今日记录
          </Action>
          <Action
            size="small"
            onClick={() =>
              applyPreset({ start: shanghaiDay(-6), end: shanghaiDay(0) })
            }
          >
            近 7 日
          </Action>
          {identity?.username && (
            <Action
              size="small"
              onClick={() => applyPreset({ operator: identity.username })}
            >
              仅看本人
            </Action>
          )}
          <a className="op-link" href={query("audit/export.csv", active)} download>
            导出审计记录（CSV）
          </a>
        </div>
      }
    >
      <div className="sla-risk-strip" role="group" aria-label="高危操作快捷预设">
        <span className="sla-risk-title">高危快捷预设</span>
        <div className="sla-risk-pills">
          {SENSITIVE_PRESETS.map(([code, label, tone]) => {
            const pressed = (active.category || "") === code;
            return (
              <button
                key={code}
                type="button"
                className={`sla-risk-pill is-${tone}${pressed ? " is-active" : ""}`}
                aria-pressed={pressed}
                onClick={() => {
                  const next = { ...draft, category: pressed ? "" : code, action: "" };
                  setDraft(next);
                  apply(next);
                }}
              >
                {label}
              </button>
            );
          })}
        </div>
      </div>
      <form className="op-filter" role="search" onSubmit={e => { e.preventDefault(); apply(draft); }}>
        <Field label="业务分类">
          <select
            name="category"
            value={draft.category ?? ""}
            onChange={(e) => {
              const next = { ...draft, category: e.target.value };
              setDraft(next);
              apply(next);
            }}
          >
            {Object.entries(AUDIT_CATEGORIES).map(([k, v]) => (
              <option key={k} value={k}>
                {v}
              </option>
            ))}
          </select>
        </Field>
        {filters.map(([key, label, type, maxLength, placeholder]) => {
          const todayStr = shanghaiDay(0);
          return (
            <Field key={key} label={label}>
              <input
                name={key}
                type={type}
                maxLength={maxLength}
                value={draft[key] ?? ""}
                placeholder={placeholder}
                min={key === "end" ? draft.start : undefined}
                max={
                  key === "start"
                    ? draft.end && draft.end < todayStr
                      ? draft.end
                      : todayStr
                    : key === "end"
                      ? todayStr
                      : undefined
                }
                onChange={(e) => {
                  const val = e.target.value;
                  const next = { ...draft, [key]: val };
                  setDraft(next);
                  if (type === "search" && val === "" && active[key]) {
                    apply(next);
                  }
                }}
              />
            </Field>
          );
        })}
        <div className="op-actions">
          <Primary>查询</Primary>
          <Action onClick={() => { setDraft({}); apply({}); }}>清除筛选</Action>
        </div>
      </form>
      <Load state={history}>{({ rows, nextBefore }) => {
        const anyAction = rows.some(
          (row) =>
            (canIssue && row.card_request_id) ||
            (canViewPlayers && extractAuditedPlayerUid(row)),
        );
        return (
          <>
            <Table
              rows={rows}
              title="操作记录"
              columns={["created_at", "operator_name", "action", "subject", "detail"]}
              labels={{ created_at: "操作时间", subject: "业务对象", detail: "操作详情" }}
              renderers={{
                action: (v) =>
                  HIGH_RISK_SET.has(v) ? (
                    <span>
                      <Badge tone="bad">高危</Badge> {v}
                    </span>
                  ) : (
                    v
                  ),
              }}
              empty="没有符合条件的操作记录。"
              action={
                anyAction
                  ? (row) => {
                      const uid = canViewPlayers ? extractAuditedPlayerUid(row) : null;
                      if (!uid && !(canIssue && row.card_request_id)) return null;
                      return (
                        <div className="op-inline">
                          {canIssue && row.card_request_id && (
                            <Action onClick={() => setReceipt(row.card_request_id)}>
                              查看派发原单
                            </Action>
                          )}
                          {uid && (
                            <Action onClick={() => setProfileUid(uid)}>
                              玩家档案
                            </Action>
                          )}
                        </div>
                      );
                    }
                  : undefined
              }
            />
            <Pager
              page={cursors.length - 1}
              count={rows.length}
              more={!!nextBefore}
              change={(page) =>
                setCursors(
                  page < cursors.length - 1
                    ? cursors.slice(0, -1)
                    : [...cursors, nextBefore],
                )
              }
            />
          </>
        );
      }}</Load>
      {receipt && <Receipt requestId={receipt} close={() => setReceipt(null)} />}
      {profileUid && canViewPlayers && (
        <Dialog
          wide
          title={"玩家服务档案 · UID " + profileUid}
          onClose={() => setProfileUid(null)}
        >
          <PlayerProfile
            uid={profileUid}
            identity={identity}
            RoomLookup={RoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
            navigate={navigate}
          />
        </Dialog>
      )}
      </Panel>
      )}
    </div>
  );
}

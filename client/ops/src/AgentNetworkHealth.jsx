import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Field, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Tabs } from "./controls";

const WINDOWS = { "14": "近 14 天", "30": "近 30 天" };
const LIFECYCLES = {
  all: "全部态势",
  churned: "已断档流失",
  declining: "明显衰减(≤-40%)",
  never_activated: "冷启动未激活",
  rising: "增长拉升(≥+20%)",
  steady: "平稳运行",
};

function fmtNum(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return Number(v).toLocaleString("zh-CN");
}

function fmtPct(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return `${Number(v).toFixed(1)}%`;
}

/**
 * 代理网络留存衰减、冷启动漏斗与三级分佣结构效率中心。
 * 支持双模式：
 * - mode="ops": 运营后台（agents/ledger 权限），包含全局三级分佣渗透与平台净留存率；
 * - mode="agency": 代理自助门户（限定直属下级 parentid=self），严禁展示平台净留存 surplus。
 */
export default function AgentNetworkHealth({
  mode = "ops",
  identity = null,
  navigate = null,
  onOpenTree = null,
}) {
  const isOps = mode === "ops";
  const [days, setDays] = useState("14");
  const [lifecycle, setLifecycle] = useState("all");
  const [parentDraft, setParentDraft] = useState("");
  const [parentId, setParentId] = useState("");
  const [section, setSection] = useState("lifecycle");

  const basePath = isOps ? "workbench/finance/agent-health" : "agency/team-health";
  const params = {
    days,
    lifecycle,
    ...(isOps && parentId ? { parentId } : {}),
  };
  const state = useLoad(query(basePath, params));

  const subTabs = {
    lifecycle: isOps ? "代理双期留存衰减" : "下级代理活跃态势",
    onboarding: "90天新代理冷启动",
    commissionMix: isOps ? "三级分佣与平台留存" : "个人三级收益构成",
    reinvest: "提现 vs 兑卡复投",
  };

  function forceRefresh() {
    state.reload(false, query(basePath, { ...params, ...(isOps ? { refresh: "true" } : {}) }));
  }

  function applyParent(e) {
    e.preventDefault();
    const cleaned = parentDraft.trim();
    if (!cleaned) {
      if (parentId === "") state.reload();
      setParentId("");
      return;
    }
    if (/^[1-9][0-9]{0,11}$/.test(cleaned)) {
      if (cleaned === parentId) state.reload();
      setParentId(cleaned);
    }
  }

  const canAgents = isOps && allowed(identity, "agents") && Boolean(navigate);

  return (
    <div className="op-stack">
      <Panel
        title={isOps ? "代理留存衰减、冷启动与三级分佣效率" : "直属下级代理健康与个人分佣结构"}
        hint={
          isOps
            ? "对比本期与上期等长窗口直属业绩及发卡动销，及时识别断档/衰减代理、90天新入驻冷启动停滞，并监控三级分佣实际渗透与现金提现/兑卡复投比。"
            : "追踪您名下直属下级代理的业绩环比变化与冷启动进度，并透视您的直属一级与二三级团队分佣收益构成。"
        }
        action={
          <div className="op-inline" style={{ flexWrap: "wrap" }}>
            <Tabs label="对比周期" items={WINDOWS} value={days} onChange={setDays} />
            <a className="op-link" href={query(`${basePath}.csv`, { ...params, section })} download>
              导出当前分区（CSV）
            </a>
            <Action onClick={forceRefresh}>刷新数据</Action>
          </div>
        }
      >
        {(section === "lifecycle" || isOps) && (
          <form className="op-filter" onSubmit={applyParent} style={{ marginBottom: 12 }}>
            {section === "lifecycle" && (
              <Field label="生命周期态势">
                <select value={lifecycle} onChange={(e) => setLifecycle(e.target.value)}>
                  {Object.entries(LIFECYCLES).map(([k, v]) => (
                    <option key={k} value={k}>
                      {v}
                    </option>
                  ))}
                </select>
              </Field>
            )}
            {isOps && (
              <>
                <Field label="按上级代理 ID 筛选">
                  <input
                    type="search"
                    inputMode="numeric"
                    maxLength={12}
                    value={parentDraft}
                    placeholder="留空看全服"
                    onChange={(e) => {
                      const v = e.target.value.replace(/[^\d]/g, "");
                      setParentDraft(v);
                      if (!v && parentId) setParentId("");
                    }}
                  />
                </Field>
                <Action onClick={applyParent}>筛选团队</Action>
                {parentId && (
                  <Action
                    onClick={() => {
                      setParentDraft("");
                      setParentId("");
                    }}
                  >
                    重置全服
                  </Action>
                )}
              </>
            )}
          </form>
        )}

        <Load state={state}>
          {(data) => {
            const sum = data.summary || {};
            const cm = data.commissionMix || {};
            const lifecycleRows = data.lifecycle || [];
            const onboardingRows = data.onboarding || [];
            const reinvestRows = data.reinvest || [];

            const lifecycleHasAction = Boolean(onOpenTree) || canAgents;
            const commissionRows = isOps
              ? [
                  {
                    tier: `一级直属分佣（配置 ${cm.configuredL1Rate ?? 0}%）`,
                    amountYuan: cm.l1Yuan || "0.00",
                    sharePct: cm.l1SharePct ?? 0,
                    note: "直接归属代理业绩分佣",
                  },
                  {
                    tier: `二级团队分佣（配置 ${cm.configuredL2Rate ?? 0}%）`,
                    amountYuan: cm.l2Yuan || "0.00",
                    sharePct: cm.l2SharePct ?? 0,
                    note: "上级代理团队奖励",
                  },
                  {
                    tier: `三级团队分佣（配置 ${cm.configuredL3Rate ?? 0}%）`,
                    amountYuan: cm.l3Yuan || "0.00",
                    sharePct: cm.l3SharePct ?? 0,
                    note: "上上级代理团队奖励",
                  },
                  {
                    tier: "平台净留存 (Surplus)",
                    amountYuan: cm.platformSurplusYuan || "0.00",
                    sharePct: cm.platformRetentionPct ?? 0,
                    note: `窗口分佣基数 ¥${cm.grossYuan || "0.00"}（${fmtNum(cm.receiptCount)} 笔）`,
                  },
                ]
              : [
                  {
                    tier: "直属一级分佣",
                    amountYuan: cm.l1Yuan || "0.00",
                    sharePct: cm.l1SharePct ?? 0,
                    note: "本人直属玩家充值产生",
                  },
                  {
                    tier: "二级团队分成",
                    amountYuan: cm.l2Yuan || "0.00",
                    sharePct: cm.l2SharePct ?? 0,
                    note: "直属下级代理业绩产生",
                  },
                  {
                    tier: "三级团队分成",
                    amountYuan: cm.l3Yuan || "0.00",
                    sharePct: cm.l3SharePct ?? 0,
                    note: "二级下级代理业绩产生",
                  },
                ];

            return (
              <div className="op-stack">
                <SummaryStrip
                  label="代理网络健康核心指标"
                  items={[
                    {
                      key: "decay",
                      label: "流失断档 / 明显衰减",
                      value: `${fmtNum(sum.churnedCount)} / ${fmtNum(sum.decliningCount)}`,
                      hint: `在业 ${fmtNum(sum.activeAgents)} · 增长 ${fmtNum(sum.risingCount)} · 未激活 ${fmtNum(sum.neverActivatedCount)}`,
                      tone: Number(sum.churnedCount) + Number(sum.decliningCount) > 0 ? "bad" : "good",
                      active: section === "lifecycle",
                      onClick: () => setSection("lifecycle"),
                    },
                    {
                      key: "mom",
                      label: `${WINDOWS[days]}流水环比`,
                      value: `¥${sum.curPaidYuan || "0.00"} (${Number(sum.overallMomPct) >= 0 ? "+" : ""}${fmtPct(sum.overallMomPct)})`,
                      hint: `上期等长窗口 ¥${sum.prevPaidYuan || "0.00"}`,
                      tone: Number(sum.overallMomPct) < -15 ? "warn" : "good",
                      onClick: () => setSection("lifecycle"),
                    },
                    {
                      key: "onboard",
                      label: "90天新代理首单激活率",
                      value: fmtPct(sum.onboardActivatedPct),
                      hint: `新入驻 ${fmtNum(sum.onboarded90d)} · 绑玩家 ${fmtPct(sum.onboardBoundPlayerPct)} · 有库存未动销 ${fmtNum(sum.onboardIdleStockCount)}`,
                      tone: Number(sum.onboardIdleStockCount) > 0 ? "warn" : "info",
                      active: section === "onboarding",
                      onClick: () => setSection("onboarding"),
                    },
                    isOps
                      ? {
                          key: "margin",
                          label: "平台净留存率 / 复投比",
                          value: `${fmtPct(cm.platformRetentionPct)} / ${fmtPct(sum.reinvestRatioPct)}`,
                          hint: `实际三级支出 ${fmtPct(cm.effectivePayoutPct)} · 复投获卡 ${fmtNum(sum.reinvestCards)} 张`,
                          tone: "info",
                          active: section === "commissionMix",
                          onClick: () => setSection("commissionMix"),
                        }
                      : {
                          key: "income",
                          label: `${WINDOWS[days]}个人分佣 / 下级复投比`,
                          value: `¥${cm.totalIncomeYuan || "0.00"} / ${fmtPct(sum.reinvestRatioPct)}`,
                          hint: `直属 ${fmtPct(cm.l1SharePct)} · 二级 ${fmtPct(cm.l2SharePct)} · 三级 ${fmtPct(cm.l3SharePct)}`,
                          tone: "good",
                          active: section === "commissionMix",
                          onClick: () => setSection("commissionMix"),
                        },
                  ]}
                />

                <Tabs
                  label="代理健康视图"
                  items={subTabs}
                  badges={{
                    lifecycle: Number(sum.churnedCount || 0) + Number(sum.decliningCount || 0),
                    onboarding: Number(sum.onboardIdleStockCount || 0),
                  }}
                  badgeTones={{
                    lifecycle: Number(sum.churnedCount || 0) > 0 ? "danger" : "warn",
                    onboarding: Number(sum.onboardIdleStockCount || 0) > 0 ? "warn" : "muted",
                  }}
                  value={section}
                  onChange={setSection}
                />

                {section === "lifecycle" && (
                  <Table
                    title={`${isOps ? "在业代理" : "直属下级代理"}双期留存衰减明细（${sum.fromDay || ""} ~ ${sum.untilDay || ""}）`}
                    rows={lifecycleRows}
                    columns={[
                      "agentId",
                      "username",
                      "cardStock",
                      "totalPlayers",
                      "curNewPlayers",
                      "curOrders",
                      "curPaidYuan",
                      "prevPaidYuan",
                      "momChangePct",
                      "curDispatched",
                      "curCommissionYuan",
                      "lifecycleLabel",
                    ]}
                    labels={{
                      agentId: "代理ID",
                      username: "代理账号",
                      cardStock: "当前库存",
                      totalPlayers: "总绑玩家",
                      curNewPlayers: "本期新绑",
                      curOrders: "本期单数",
                      curPaidYuan: "本期流水(元)",
                      prevPaidYuan: "上期流水(元)",
                      momChangePct: "环比变化",
                      curDispatched: "本期出库",
                      curCommissionYuan: "本期分佣(元)",
                      lifecycleLabel: "生命周期",
                    }}
                    renderers={{
                      momChangePct: (v) =>
                        v == null ? "—" : `${Number(v) >= 0 ? "+" : ""}${fmtPct(v)}`,
                      lifecycleLabel: (v, r) => (
                        <Badge
                          tone={
                            r.lifecycle === "rising"
                              ? "good"
                              : r.lifecycle === "steady"
                                ? "info"
                                : r.lifecycle === "declining"
                                  ? "warn"
                                  : "bad"
                          }
                        >
                          {v}
                        </Badge>
                      ),
                    }}
                    action={
                      lifecycleHasAction
                        ? (r) => (
                            <div className="op-inline">
                              {onOpenTree && (
                                <Action onClick={() => onOpenTree(r.agentId)}>团队树</Action>
                              )}
                              {canAgents && (
                                <Action onClick={() => navigate("agents", { tab: "agents", key: String(r.agentId) })}>
                                  查代理
                                </Action>
                              )}
                            </div>
                          )
                        : undefined
                    }
                    empty="当前筛选条件下暂无在业代理记录。"
                  />
                )}

                {section === "onboarding" && (
                  <Table
                    title="近 90 天新入驻代理冷启动转化追踪"
                    rows={onboardingRows}
                    columns={[
                      "agentId",
                      "username",
                      "registeredAt",
                      "tenureDays",
                      "totalPlayers",
                      "ordersTotal",
                      "cardStock",
                      "stageLabel",
                    ]}
                    labels={{
                      agentId: "代理ID",
                      username: "代理账号",
                      registeredAt: "入驻时间",
                      tenureDays: "入驻天数",
                      totalPlayers: "绑定玩家",
                      ordersTotal: "累计单数",
                      cardStock: "当前库存",
                      stageLabel: "冷启动阶段",
                    }}
                    renderers={{
                      stageLabel: (v, r) => (
                        <Badge
                          tone={
                            r.stage === "activated"
                              ? "good"
                              : r.stage === "bound_only"
                                ? "info"
                                : "warn"
                          }
                        >
                          {v}
                        </Badge>
                      ),
                    }}
                    empty="近 90 天暂无新入驻在业代理。"
                  />
                )}

                {section === "commissionMix" && (
                  <Table
                    title={isOps ? "窗口三级分佣实际支出与平台净留存拆解" : "窗口个人三级分佣收益构成"}
                    rows={commissionRows}
                    columns={["tier", "amountYuan", "sharePct", "note"]}
                    labels={{
                      tier: "层级维度",
                      amountYuan: "金额(元)",
                      sharePct: "占比",
                      note: "口径说明",
                    }}
                    renderers={{
                      sharePct: (v) => fmtPct(v),
                    }}
                  />
                )}

                {section === "reinvest" && (
                  <Table
                    title={`代理分佣结算：现金提现（¥${sum.withdrawYuan || "0.00"}）vs 兑卡复投（¥${sum.reinvestYuan || "0.00"}）`}
                    rows={reinvestRows}
                    columns={[
                      "agentId",
                      "username",
                      "withdrawYuan",
                      "reinvestYuan",
                      "reinvestCards",
                      "reinvestRatioPct",
                      "approvedCount",
                    ]}
                    labels={{
                      agentId: "代理ID",
                      username: "代理账号",
                      withdrawYuan: "现金提现(元)",
                      reinvestYuan: "兑卡复投(元)",
                      reinvestCards: "复投获卡(张)",
                      reinvestRatioPct: "复投占比",
                      approvedCount: "已审笔数",
                    }}
                    renderers={{
                      reinvestRatioPct: (v) => (
                        <Badge tone={Number(v) >= 50 ? "good" : "info"}>{fmtPct(v)}</Badge>
                      ),
                    }}
                    empty="窗口内暂无已批准的代理分佣提现或兑卡复投记录。"
                  />
                )}
              </div>
            );
          }}
        </Load>
      </Panel>
    </div>
  );
}

import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Field, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Tabs } from "./controls";
import { channels as CHANNEL_LABELS } from "./Finance";

const WINDOWS = { "7": "近 7 天", "14": "近 14 天", "30": "近 30 天" };
const CHANNEL_OPTIONS = {
  "": "全部渠道",
  ...CHANNEL_LABELS,
  unassigned: "未归属渠道",
};
function channelName(code) {
  if (!code || code === "unassigned") return "未归属渠道";
  return CHANNEL_LABELS[code] || code;
}
const SUB_TABS = {
  coverage: "对账覆盖率矩阵",
  discrepancies: "未闭环差异 SLA",
  settlements: "待审结算积压",
  stockRunway: "代理房卡库存周转",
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
 * 渠道对账覆盖率、差异核查 SLA、代理分佣结算积压与房卡库存周转天监控中心。
 * 严格挂载在 ledger 财务工作台内，不向 support 角色暴露任何财务字段。
 */
export default function ReconSettlementSla({ identity, navigate }) {
  const [days, setDays] = useState("14");
  const [channel, setChannel] = useState("");
  const [section, setSection] = useState("coverage");
  const [onlyRisk, setOnlyRisk] = useState(false);

  const params = { days, ...(channel.trim() ? { channel: channel.trim() } : {}) };
  const state = useLoad(query("workbench/finance/recon-sla", params));

  function switchSection(next, nextRisk = false) {
    setSection(next);
    setOnlyRisk(nextRisk);
  }

  function forceRefresh() {
    state.reload(false, query("workbench/finance/recon-sla", { ...params, refresh: "true" }));
  }

  const canAgents = allowed(identity, "agents") && Boolean(navigate);
  const canIssueReview = allowed(identity, "issueReview") && Boolean(navigate);

  return (
    <div className="op-stack">
      <Panel
        title="对账覆盖率、结算 SLA 与代理库存周转"
        hint="自动比对已结束营业日的渠道收款与对账批次覆盖情况，追踪未闭环差异、待审结算及大额派卡复核超期积压，并按实际日均消耗估算在业代理房卡可支撑天数。"
        action={
          <div className="op-inline" style={{ flexWrap: "wrap" }}>
            <Tabs label="统计窗口" items={WINDOWS} value={days} onChange={setDays} />
            <a
              className="op-link"
              href={query("workbench/finance/recon-sla.csv", { ...params, section })}
              download
            >
              导出当前分区（CSV）
            </a>
            <Action onClick={forceRefresh}>刷新数据</Action>
          </div>
        }
      >
        <div className="op-filter" style={{ marginBottom: 12 }}>
          <Field label="支付渠道筛选">
            <select value={channel} onChange={(e) => setChannel(e.target.value)}>
              {Object.entries(CHANNEL_OPTIONS).map(([k, v]) => (
                <option key={k} value={k}>
                  {v}
                </option>
              ))}
            </select>
          </Field>
          {channel && <Action onClick={() => setChannel("")}>查看全部渠道</Action>}
        </div>
        <Load state={state}>
          {(data) => {
            const sum = data.summary || {};
            const coverageRows = (data.coverage || []).filter(
              (r) => !onlyRisk || r.status !== "clean",
            );
            const openDiffs = (data.openDiscrepancies || []).filter(
              (r) => !onlyRisk || Boolean(r.slaBreached),
            );
            const pendingSettles = (data.pendingSettlements || []).filter(
              (r) => !onlyRisk || Boolean(r.slaBreached),
            );
            const runwayRows = (data.stockRunway || []).filter(
              (r) => !onlyRisk || r.risk !== "healthy",
            );

            return (
              <div className="op-stack">
                <SummaryStrip
                  label="财务对账与周转 SLA 核心指标"
                  items={[
                    {
                      key: "coverage",
                      label: "营业日对账覆盖率",
                      value: fmtPct(sum.reconCoveragePct),
                      hint: `已导入 ${fmtNum(sum.reconciledDayChannels)} / ${fmtNum(sum.expectedDayChannels)} 日渠道 · 漏导 ${fmtNum(sum.missingBatchCount)} · 未归属 ${fmtNum(sum.unattributedDayChannels)}`,
                      tone: Number(sum.missingBatchCount) > 0 || Number(sum.unattributedDayChannels) > 0 ? "warn" : "good",
                      active: section === "coverage",
                      onClick: () => switchSection("coverage"),
                    },
                    {
                      key: "diffs",
                      label: "未闭环差异 / 超24h",
                      value: `${fmtNum(sum.openReconIssues)} / ${fmtNum(sum.openDiscrepanciesOver24h)}`,
                      hint: `平均核查耗时 ${sum.avgReconResolveHours == null ? "—" : `${sum.avgReconResolveHours}h`} · 超72h ${fmtNum(sum.openDiscrepanciesOver72h)}`,
                      tone: Number(sum.openDiscrepanciesOver24h) > 0 ? "bad" : Number(sum.openReconIssues) > 0 ? "warn" : "good",
                      active: section === "discrepancies",
                      onClick: () => switchSection("discrepancies"),
                    },
                    {
                      key: "settle",
                      label: "待审代理结算 / 超24h",
                      value: `${fmtNum(sum.pendingSettlementCount)} 笔 / ¥${sum.pendingSettlementYuan || "0.00"}`,
                      hint: `超24h ${fmtNum(sum.pendingSettlementOver24h)} · 24h内审结率 ${sum.settlementWithin24hPct == null ? "—" : fmtPct(sum.settlementWithin24hPct)} · 大额派卡待审 ${fmtNum(sum.pendingCardReviewCount)}`,
                      tone: Number(sum.pendingSettlementOver24h) > 0 || Number(sum.pendingCardReviewOver24h) > 0 ? "bad" : Number(sum.pendingSettlementCount) > 0 ? "warn" : "good",
                      active: section === "settlements",
                      onClick: () => switchSection("settlements"),
                    },
                    {
                      key: "runway",
                      label: "断货(<3d) / 低库存(<7d)代理",
                      value: `${fmtNum(sum.criticalStockAgents)} / ${fmtNum(sum.lowStockAgents)}`,
                      hint: `在业代理 ${fmtNum(sum.activeAgentCount)} · 总库存 ${fmtNum(sum.totalActiveStockCards)} 张 · 高库存沉睡 ${fmtNum(sum.dormantStockAgents)}`,
                      tone: Number(sum.criticalStockAgents) > 0 ? "bad" : Number(sum.lowStockAgents) > 0 ? "warn" : "good",
                      active: section === "stockRunway",
                      onClick: () => switchSection("stockRunway"),
                    },
                  ]}
                />

                <div className="split-line">
                  <Tabs
                    label="监控视图"
                    items={SUB_TABS}
                    badges={{
                      coverage: Number(sum.missingBatchCount || 0) + Number(sum.unattributedDayChannels || 0),
                      discrepancies: Number(sum.openReconIssues || 0),
                      settlements: Number(sum.pendingSettlementCount || 0),
                      stockRunway: Number(sum.criticalStockAgents || 0) + Number(sum.lowStockAgents || 0),
                    }}
                    badgeTones={{
                      coverage: Number(sum.missingBatchCount || 0) > 0 ? "warn" : "muted",
                      discrepancies: Number(sum.openDiscrepanciesOver24h || 0) > 0 ? "danger" : "warn",
                      settlements: Number(sum.pendingSettlementOver24h || 0) > 0 ? "danger" : "warn",
                      stockRunway: Number(sum.criticalStockAgents || 0) > 0 ? "danger" : "warn",
                    }}
                    value={section}
                    onChange={(v) => switchSection(v, false)}
                  />
                  <div className="op-inline">
                    <Action onClick={() => setOnlyRisk((v) => !v)}>
                      {onlyRisk ? "显示全部" : "仅看告警/超期项"}
                    </Action>
                    {navigate && (section === "coverage" || section === "discrepancies") && (
                      <Action onClick={() => navigate("ledger", { tab: "recon" })}>前往渠道对账</Action>
                    )}
                    {navigate && section === "settlements" && (
                      <Action onClick={() => navigate("ledger", { tab: "settlements" })}>前往结算审批</Action>
                    )}
                    {canIssueReview && Number(sum.pendingCardReviewCount) > 0 && (
                      <Action onClick={() => navigate("issueReview")}>大额派卡复核 ({sum.pendingCardReviewCount})</Action>
                    )}
                  </div>
                </div>

                {section === "coverage" && (
                  <Table
                    title={`已结束营业日对账覆盖矩阵（${sum.fromDay || ""} ~ ${sum.untilDay || ""}，金额覆盖 ${fmtPct(sum.amountCoveragePct)}）`}
                    rows={coverageRows}
                    columns={[
                      "businessDay",
                      "channel",
                      "paidOrders",
                      "paidAmount",
                      "imported",
                      "billCount",
                      "openIssues",
                      "resolvedIssues",
                      "avgResolveHours",
                      "statusLabel",
                      "createdBy",
                    ]}
                    labels={{
                      businessDay: "营业日",
                      channel: "支付渠道",
                      paidOrders: "系统已付单数",
                      paidAmount: "系统已付金额(元)",
                      imported: "已导账单",
                      billCount: "账单笔数",
                      openIssues: "未闭环差异",
                      resolvedIssues: "已核查差异",
                      avgResolveHours: "平均核查耗时(h)",
                      statusLabel: "覆盖状态",
                      createdBy: "导入经办人",
                    }}
                    renderers={{
                      channel: (v) => channelName(v),
                      statusLabel: (v, r) => (
                        <Badge
                          tone={
                            r.status === "clean"
                              ? "good"
                              : r.status === "missing_batch" || r.status === "unassigned"
                                ? "bad"
                                : "warn"
                          }
                        >
                          {v}
                        </Badge>
                      ),
                      avgResolveHours: (v) => (v == null ? "—" : `${v}h`),
                    }}
                    empty={onlyRisk ? "所有已结束营业日与渠道均已导入账单并对清。" : "统计窗口内暂无渠道已付订单或对账批次。"}
                  />
                )}

                {section === "discrepancies" && (
                  <Table
                    title="未闭环渠道对账差异 SLA 追踪"
                    rows={openDiffs}
                    columns={[
                      "businessDay",
                      "channel",
                      "orderNo",
                      "resultLabel",
                      "billAmount",
                      "localOrderId",
                      "localAmount",
                      "ageHours",
                      "slaBreached",
                    ]}
                    labels={{
                      businessDay: "营业日",
                      channel: "渠道",
                      orderNo: "商户单号",
                      resultLabel: "差异类型",
                      billAmount: "账单金额(元)",
                      localOrderId: "系统订单ID",
                      localAmount: "系统金额(元)",
                      ageHours: "滞留时长(h)",
                      slaBreached: "SLA 状态",
                    }}
                    renderers={{
                      channel: (v) => channelName(v),
                      resultLabel: (v) => <Badge tone="warn">{v}</Badge>,
                      slaBreached: (v, r) => (
                        <Badge tone={v ? "bad" : "info"}>
                          {v ? `超 24h (${r.ageHours}h)` : "24h 内"}
                        </Badge>
                      ),
                    }}
                    empty={onlyRisk ? "无超过 24 小时的未闭环对账差异。" : "当前窗口内暂无未处理的对账差异。"}
                  />
                )}

                {section === "settlements" && (
                  <Table
                    title="待审核代理分佣结算积压清单"
                    rows={pendingSettles}
                    columns={[
                      "id",
                      "agentId",
                      "agentUsername",
                      "settleKindLabel",
                      "amountYuan",
                      "cardsGranted",
                      "payeeInfo",
                      "createdAt",
                      "waitHours",
                      "slaBreached",
                    ]}
                    labels={{
                      id: "结算ID",
                      agentId: "代理ID",
                      agentUsername: "代理账号",
                      settleKindLabel: "结算方式",
                      amountYuan: "申请金额(元)",
                      cardsGranted: "兑卡张数",
                      payeeInfo: "收款信息",
                      createdAt: "提交时间",
                      waitHours: "等待(h)",
                      slaBreached: "SLA 判定",
                    }}
                    renderers={{
                      settleKindLabel: (v, r) => (
                        <Badge tone={r.settleKind === "stock_exchange" ? "info" : "warn"}>{v}</Badge>
                      ),
                      slaBreached: (v, r) => (
                        <Badge tone={v ? "bad" : "good"}>
                          {v ? `超 24h (${r.waitHours}h)` : "正常"}
                        </Badge>
                      ),
                    }}
                    empty={onlyRisk ? "无超过 24 小时未审的代理结算申请。" : "当前无待审批的代理结算申请。"}
                  />
                )}

                {section === "stockRunway" && (
                  <Table
                    title="在业代理房卡库存与周转天数预警"
                    rows={runwayRows}
                    columns={[
                      "agentId",
                      "username",
                      "uid",
                      "cardStock",
                      "windowIssuedFromStock",
                      "windowRestocked",
                      "dailyBurnCards",
                      "runwayDays",
                      "windowPaidYuan",
                      "windowCommissionYuan",
                      "riskLabel",
                    ]}
                    labels={{
                      agentId: "代理ID",
                      username: "代理账号",
                      uid: "绑定UID",
                      cardStock: "当前库存(张)",
                      windowIssuedFromStock: "窗口出库(张)",
                      windowRestocked: "窗口补库(张)",
                      dailyBurnCards: "日均消耗",
                      runwayDays: "预计支撑(天)",
                      windowPaidYuan: "窗口流水(元)",
                      windowCommissionYuan: "窗口分佣(元)",
                      riskLabel: "库存态势",
                    }}
                    renderers={{
                      runwayDays: (v) => (v == null ? "无消耗" : `${v} 天`),
                      riskLabel: (v, r) => (
                        <Badge
                          tone={
                            r.risk === "critical"
                              ? "bad"
                              : r.risk === "low"
                                ? "warn"
                                : r.risk === "dormant_heavy"
                                  ? "info"
                                  : "good"
                          }
                        >
                          {v}
                        </Badge>
                      ),
                    }}
                    action={
                      canAgents
                        ? (r) => (
                            <Action onClick={() => navigate("agents", { tab: "agents", key: String(r.agentId) })}>
                              查看代理
                            </Action>
                          )
                        : undefined
                    }
                    empty={onlyRisk ? "所有在业代理当前库存周转健康。" : "暂无在业代理库存记录。"}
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

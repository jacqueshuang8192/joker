import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Tabs } from "./controls";

const WINDOWS = { "7": "近 7 天", "30": "近 30 天", "90": "近 90 天" };
const SUB_TABS = {
  matrix: "角色权限矩阵 & SoD",
  accounts: "账号卫生巡检",
  cardSla: "大额派卡复核 SLA",
  operators: "高危与凌晨操作态势",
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
 * 运营安全治理、职责分离（SoD）矩阵、休眠账号卫生与大额派卡复核 SLA 态势中心。
 */
export default function GovernancePosture({ identity, navigate }) {
  const [days, setDays] = useState("30");
  const [section, setSection] = useState("matrix");
  const state = useLoad(query("access/governance", { days }));
  const canAudit = allowed(identity, "audit") && Boolean(navigate);
  const canIssueReview = allowed(identity, "issueReview") && Boolean(navigate);

  return (
    <div className="op-stack">
      <Panel
        title="权限治理、SoD 冲突与派卡复核 SLA 态势"
        hint="集中盘点自定义岗位 × 18 项权限矩阵与职责分离冲突、休眠/缺失 Key 账号、北京时间凌晨高危操作及大额派卡双人复核 SLA。"
        action={
          <div className="op-inline" style={{ flexWrap: "wrap" }}>
            <Tabs label="态势窗口" items={WINDOWS} value={days} onChange={setDays} />
            <a
              className="op-link"
              href={query("access/governance.csv", { days, section })}
              download
            >
              导出当前分区（CSV）
            </a>
            <Action onClick={() => state.reload()}>刷新态势</Action>
          </div>
        }
      >
        <Load state={state}>
          {(data) => {
            const sum = data.summary || {};
            const modules = data.modules || [];
            const roleMatrix = data.roleMatrix || [];
            const sodConflicts = data.sodConflicts || [];
            const accounts = data.accounts || [];
            const operators = data.operatorPosture || [];
            const cardSla = data.cardSla || {};
            const approvalPairs = data.approvalPairs || [];

            return (
              <div className="op-stack">
                <SummaryStrip
                  label="安全治理核心指标"
                  items={[
                    {
                      key: "score",
                      label: "安全治理健康分",
                      value: `${sum.postureScore ?? 100} / 100`,
                      hint: sum.postureLevel === "healthy" ? "整体受控" : sum.postureLevel === "warn" ? "存在待整改项" : "高风险待处置",
                      tone: sum.postureLevel === "healthy" ? "good" : sum.postureLevel === "warn" ? "warn" : "bad",
                    },
                    {
                      key: "sod",
                      label: "职责分离 (SoD) 冲突",
                      value: fmtNum(sum.sodConflictCount),
                      hint: `涉及 ${fmtNum(sum.rolesWithSodConflicts)} / ${fmtNum(sum.roleCount)} 个岗位`,
                      tone: Number(sum.sodConflictCount) > 0 ? "bad" : "good",
                      active: section === "matrix",
                      onClick: () => setSection("matrix"),
                    },
                    {
                      key: "hygiene",
                      label: "休眠≥30d / 从未活跃",
                      value: `${fmtNum(sum.dormant30d)} / ${fmtNum(sum.neverActive)}`,
                      hint: `启用账号 ${fmtNum(sum.enabledAccounts)} · 缺Key ${fmtNum(sum.missingOperatorKey)}`,
                      tone: Number(sum.dormant30d) + Number(sum.neverActive) + Number(sum.missingOperatorKey) > 0 ? "warn" : "good",
                      active: section === "accounts",
                      onClick: () => setSection("accounts"),
                    },
                    {
                      key: "cardSla",
                      label: "大额派卡待审 / 橡皮图章",
                      value: `${fmtNum(cardSla.pendingCount)} 待审 / ${fmtNum(cardSla.rubberStampAlerts)} 预警`,
                      hint: cardSla.dualReviewEnabled
                        ? `门槛 ${fmtNum(cardSla.thresholdCards)} 张 · P95 ${cardSla.p95ReviewMinutes ?? 0} 分钟`
                        : "警告：双人复核门槛为 0（未开启）",
                      tone: !cardSla.dualReviewEnabled || Number(cardSla.pendingOver24h) > 0 || Number(cardSla.rubberStampAlerts) > 0 ? "bad" : "good",
                      active: section === "cardSla",
                      onClick: () => setSection("cardSla"),
                    },
                    {
                      key: "offHours",
                      label: `${WINDOWS[days]}凌晨高危操作`,
                      value: fmtNum(sum.offHoursHighRiskActions),
                      hint: `总高危 ${fmtNum(sum.totalHighRiskActions)} · 数据导出 ${fmtNum(sum.totalExportActions)}`,
                      tone: Number(sum.offHoursHighRiskActions) > 0 ? "warn" : "info",
                      active: section === "operators",
                      onClick: () => setSection("operators"),
                    },
                  ]}
                />

                <Tabs
                  label="治理态势分区"
                  items={SUB_TABS}
                  badges={{
                    matrix: sodConflicts.length,
                    accounts: Number(sum.dormant30d || 0) + Number(sum.neverActive || 0),
                    cardSla:
                      Number(cardSla.pendingOver24h || 0) +
                      Number(cardSla.rubberStampAlerts || 0) +
                      (cardSla.dualReviewEnabled === false ? 1 : 0),
                    operators: Number(sum.offHoursHighRiskActions || 0),
                  }}
                  badgeTones={{
                    matrix: sodConflicts.length > 0 ? "danger" : "muted",
                    accounts: Number(sum.dormant30d || 0) > 0 ? "warn" : "muted",
                    cardSla:
                      !cardSla.dualReviewEnabled || Number(cardSla.rubberStampAlerts || 0) > 0
                        ? "danger"
                        : "warn",
                    operators: Number(sum.offHoursHighRiskActions || 0) > 0 ? "warn" : "muted",
                  }}
                  value={section}
                  onChange={setSection}
                />

                {section === "matrix" && (
                  <div className="op-stack">
                    {sodConflicts.length > 0 && (
                      <Table
                        title="高危职责分离 (SoD) 冲突清单"
                        rows={sodConflicts}
                        columns={["roleTitle", "enabledAccounts", "title", "pair", "severity", "reason"]}
                        labels={{
                          roleTitle: "岗位名称",
                          enabledAccounts: "影响启用账号",
                          title: "冲突类型",
                          pair: "冲突权限对",
                          severity: "风险级别",
                          reason: "治理建议",
                        }}
                        renderers={{
                          severity: (v) => (
                            <Badge tone={v === "high" ? "bad" : "warn"}>
                              {v === "high" ? "高危" : "中危"}
                            </Badge>
                          ),
                        }}
                      />
                    )}
                    <div
                      className="table-scroll"
                      role="region"
                      aria-label="自定义岗位权限矩阵"
                      tabIndex={0}
                      style={{ border: "1px solid var(--line)", borderRadius: 10 }}
                    >
                      <table style={{ width: "100%", borderCollapse: "separate", borderSpacing: 0, fontSize: 12 }}>
                        <thead>
                          <tr>
                            <th style={{ position: "sticky", left: 0, background: "var(--surface)", zIndex: 2, textAlign: "left", padding: "8px 10px", whiteSpace: "nowrap", borderRight: "1px solid var(--line)" }}>岗位（启用/总数）</th>
                            <th style={{ textAlign: "center", padding: "8px 6px", whiteSpace: "nowrap" }}>SoD</th>
                            {modules.map((m) => (
                              <th key={m.key} title={`${m.group} · ${m.key}`} style={{ padding: "8px 6px", whiteSpace: "nowrap" }}>
                                {m.label}
                              </th>
                            ))}
                          </tr>
                        </thead>
                        <tbody>
                          {roleMatrix.length === 0 ? (
                            <tr>
                              <td colSpan={modules.length + 2} style={{ padding: 14, textAlign: "center" }}>
                                暂无自定义运营岗位。
                              </td>
                            </tr>
                          ) : (
                            roleMatrix.map((r) => {
                              const set = new Set(r.permissions || []);
                              return (
                                <tr key={r.roleId}>
                                  <td style={{ position: "sticky", left: 0, background: "var(--surface)", zIndex: 2, padding: "7px 10px", whiteSpace: "nowrap", fontWeight: 600, borderRight: "1px solid var(--line)" }}>
                                    {r.title}（{r.enabledAccounts}/{r.totalAccounts}）
                                  </td>
                                  <td style={{ textAlign: "center", padding: "7px 6px" }}>
                                    {r.sodConflictCount > 0 ? (
                                      <Badge tone="bad">{r.sodConflictCount}</Badge>
                                    ) : (
                                      <Badge tone="good">OK</Badge>
                                    )}
                                  </td>
                                  {modules.map((m) => (
                                    <td key={m.key} style={{ textAlign: "center", padding: "7px 6px" }}>
                                      {set.has(m.key) ? "●" : "·"}
                                    </td>
                                  ))}
                                </tr>
                              );
                            })
                          )}
                        </tbody>
                      </table>
                    </div>
                  </div>
                )}

                {section === "accounts" && (
                  <Table
                    title="自定义运营账号卫生与休眠巡检"
                    rows={accounts.map((a) => ({
                      ...a,
                      flags_text: (a.flags || []).join("；") || "—",
                      inactive_text: Number(a.inactiveDays) < 0 ? "无记录" : `${a.inactiveDays} 天`,
                    }))}
                    columns={[
                      "login",
                      "roleTitle",
                      "hygieneState",
                      "lastActionAt",
                      "lastAction",
                      "inactive_text",
                      "revision",
                      "flags_text",
                    ]}
                    labels={{
                      login: "账号登录名",
                      roleTitle: "岗位",
                      hygieneState: "卫生状态",
                      lastActionAt: "最近审计时间",
                      lastAction: "最近动作",
                      inactive_text: "静默时长",
                      revision: "会话版本",
                      flags_text: "风险标记",
                    }}
                    renderers={{
                      hygieneState: (v) => (
                        <Badge
                          tone={
                            v === "healthy"
                              ? "good"
                              : v === "disabled"
                                ? "muted"
                                : v === "dormant_14d"
                                  ? "warn"
                                  : "bad"
                          }
                        >
                          {v === "healthy"
                            ? "活跃正常"
                            : v === "disabled"
                              ? "已停用"
                              : v === "never_active"
                                ? "从未活跃"
                                : v === "dormant_30d"
                                  ? "休眠≥30天"
                                  : "休眠≥14天"}
                        </Badge>
                      ),
                    }}
                    action={
                      canAudit
                        ? (a) => (
                            <Action onClick={() => navigate("audit", { operator: a.login })}>
                              查审计日志
                            </Action>
                          )
                        : undefined
                    }
                    empty="暂无自定义运营账号。"
                  />
                )}

                {section === "cardSla" && (
                  <div className="op-stack">
                    {!cardSla.dualReviewEnabled && (
                      <p className="op-note" role="alert">
                        <strong>高危配置提醒：</strong>当前大额派卡复核门槛为 <code>0</code>，意味着双人复核已关闭。建议立即前往大额派卡复核页设置合理阈值。
                      </p>
                    )}
                    <div className="split-line">
                      <span className="op-note">
                        窗口已审：同意 {fmtNum(cardSla.windowApproved)} 笔（{fmtNum(cardSla.windowApprovedCards)} 张，通过率 {fmtPct(cardSla.approvalRatePct)}） · 退回 {fmtNum(cardSla.windowRejected)} 笔 · 平均耗时 {cardSla.avgReviewMinutes ?? 0} 分钟 · P95 {cardSla.p95ReviewMinutes ?? 0} 分钟
                        {cardSla.oldestPendingAt ? ` · 最早待审 ${cardSla.oldestPendingAt}` : ""}
                      </span>
                      {canIssueReview && (
                        <Action onClick={() => navigate("issueReview")}>前往大额派卡复核队列</Action>
                      )}
                    </div>
                    <Table
                      title="申请人 × 复核人审批集中度与橡皮图章检测"
                      rows={approvalPairs.map((p) => ({
                        ...p,
                        conc_text: `${fmtNum(p.approvals)} / ${fmtNum(p.applicantTotalReviewed)} (${fmtPct(p.concentrationPct)})`,
                      }))}
                      columns={[
                        "applicant",
                        "reviewer",
                        "conc_text",
                        "approvedCards",
                        "medianLatencySec",
                        "rubberStampAlert",
                      ]}
                      labels={{
                        applicant: "派卡申请人",
                        reviewer: "复核审批人",
                        conc_text: "同审占比",
                        approvedCards: "同意总房卡",
                        medianLatencySec: "中位审批秒数",
                        rubberStampAlert: "合规判定",
                      }}
                      renderers={{
                        medianLatencySec: (v) => (v == null ? "—" : `${v} 秒`),
                        rubberStampAlert: (v) =>
                          v ? <Badge tone="bad">高集中秒批预警</Badge> : <Badge tone="good">正常</Badge>,
                      }}
                      empty="窗口内暂无已审批的大额派卡配对记录。"
                    />
                  </div>
                )}

                {section === "operators" && (
                  <Table
                    title={`按操作人安全行为态势（${data.from} ~ ${data.to}，凌晨口径：北京时间 00:00-05:59）`}
                    rows={operators}
                    columns={[
                      "operatorName",
                      "totalActions",
                      "loginCount",
                      "highRiskCount",
                      "exportCount",
                      "offHoursHighRisk",
                      "lastActionAt",
                      "riskFlag",
                    ]}
                    labels={{
                      operatorName: "操作人账号",
                      totalActions: "窗口审计总数",
                      loginCount: "登录次数",
                      highRiskCount: "高危动作数",
                      exportCount: "数据导出数",
                      offHoursHighRisk: "凌晨高危数",
                      lastActionAt: "最近操作时间",
                      riskFlag: "异常标记",
                    }}
                    renderers={{
                      riskFlag: (v) => (v ? <Badge tone="warn">{v}</Badge> : "—"),
                    }}
                    action={
                      canAudit
                        ? (o) => (
                            <Action onClick={() => navigate("audit", { operator: o.operatorName })}>
                              穿透审计记录
                            </Action>
                          )
                        : undefined
                    }
                    empty="窗口内暂无运营审计记录。"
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

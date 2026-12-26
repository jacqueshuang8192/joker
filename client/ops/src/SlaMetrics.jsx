import React, { useState } from "react";
import { Action, Badge, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { Tabs } from "./controls";
import { query } from "./api";

const DAYS = { "7": "近 7 日", "30": "近 30 日" };
const SUB_VIEWS = {
  operators: "经办人效能与工作量",
  categories: "分类与来源拆解",
  aging: "积压账龄与超时工单",
  hourly: "24h 进线波峰",
};
const SOURCE_LABELS = {
  player: "玩家自助工单",
  chat_msg: "在线客服转工单",
  chat: "在线客服转工单",
  complaints: "历史投诉转工单",
  feedback: "玩家反馈转工单",
  order: "订单核查转工单",
  game_message: "异常日志转工单",
  manual: "运营手工建单",
};

function fmtMin(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  const n = Number(v);
  if (n >= 60) return `${(n / 60).toFixed(1)} 小时`;
  return `${n.toFixed(1)} 分钟`;
}

export default function SlaMetrics({ focus = "duty", navigate = null }) {
  const [days, setDays] = useState("7");
  const [subView, setSubView] = useState("operators");
  const state = useLoad(query("workbench/duty/sla", { days }));

  const csvSection =
    subView === "categories"
      ? "categories"
      : subView === "aging"
        ? "aging"
        : subView === "hourly"
          ? "hourly"
          : "operators";
  const csvLabel =
    csvSection === "categories"
      ? "导出分类 SLA（CSV）"
      : csvSection === "aging"
        ? "导出滞留工单（CSV）"
        : csvSection === "hourly"
          ? "导出 24h 波峰（CSV）"
          : "导出经办人 SLA（CSV）";

  return (
    <div className="op-stack">
      <div className="op-subbar">
        <Tabs label="SLA 统计窗口" items={DAYS} value={days} onChange={setDays} />
        <div className="op-inline">
          {state.data?.caseSla && (
            <a
              className="op-link"
              href={query("workbench/duty/sla.csv", { days, section: csvSection })}
              download
            >
              {csvLabel}
            </a>
          )}
          <Action onClick={state.reload}>刷新 SLA 指标</Action>
        </div>
      </div>
      <Load state={state}>
        {(data) => {
          const cs = data.caseSla;
          const ch = data.chatSla;
          const queues = data.dutyBacklog || [];
          const ops = data.byOperator || [];
          const byCat = data.caseByCategory || [];
          const bySrc = data.caseBySource || [];
          const caseAging = data.caseAging || [];
          const chatAging = data.chatAging || [];
          const urgent = data.urgentOpenCases || [];
          const hourly = data.hourlyArrivals || [];

          const summaryItems = [];
          if (cs) {
            summaryItems.push(
              {
                key: "casesTotal",
                label: `${DAYS[days]}工单总量`,
                value: Number(cs.totalCases) || 0,
                hint: `已结 ${Number(cs.resolvedCases) || 0} / 待办 ${Number(cs.openCases) || 0}`,
                tone: "info",
              },
              {
                key: "caseRate",
                label: "工单结单率 / 24h达标",
                value: `${Number(cs.resolutionRatePct || 0).toFixed(1)}%`,
                hint:
                  cs.within24hResolvePct != null
                    ? `24h 内结单达标 ${Number(cs.within24hResolvePct).toFixed(1)}%`
                    : "暂无结单样本",
                tone: Number(cs.resolutionRatePct) >= 80 ? "good" : "warn",
              },
              {
                key: "caseOverdue",
                label: "24h 超时工单",
                value: Number(cs.overdueCases) || 0,
                hint: "点击查看积压账龄",
                tone: Number(cs.overdueCases) > 0 ? "bad" : "good",
                onClick: () => setSubView("aging"),
              },
              {
                key: "caseResp",
                label: "工单平均首响 / 2h达标",
                value: fmtMin(cs.avgFirstResponseMin),
                hint: `${cs.within2hFirstRespPct != null ? `2h首响 ${Number(cs.within2hFirstRespPct).toFixed(1)}% · ` : ""}平均结单 ${fmtMin(cs.avgCloseMin)}`,
                tone: "info",
              },
            );
          }
          if (ch) {
            summaryItems.push(
              {
                key: "chatResp",
                label: "在线客服平均首响",
                value: fmtMin(ch.avgFirstResponseMin),
                hint: `窗口活跃 ${Number(ch.activeWindowSessions) || 0} 会话`,
                tone: "info",
              },
              {
                key: "chatOverdue",
                label: "当前待回复会话（>30m）",
                value: `${Number(ch.waitingPlayer) || 0}（${Number(ch.overdue30m) || 0} 超时）`,
                tone: Number(ch.overdue30m) > 0 ? "bad" : Number(ch.waitingPlayer) > 0 ? "warn" : "good",
              },
            );
          }
          if (!summaryItems.length && queues.length) {
            const totalOpen = queues.reduce((acc, q) => acc + (Number(q.openCount) || 0), 0);
            const totalStale = queues.reduce((acc, q) => acc + (Number(q.stale24h) || 0), 0);
            const totalDone = queues.reduce((acc, q) => acc + (Number(q.completedWindow) || 0), 0);
            summaryItems.push(
              { key: "qOpen", label: "当前值班总积压", value: totalOpen, tone: totalOpen > 0 ? "warn" : "good" },
              { key: "qStale", label: "24h 未跟进积压", value: totalStale, tone: totalStale > 0 ? "bad" : "good" },
              { key: "qDone", label: `${DAYS[days]}累计完成`, value: totalDone, tone: "info" },
            );
          }

          const maxHrLoad = Math.max(
            1,
            ...hourly.map((h) => (Number(h.cases) || 0) + (Number(h.chatMessages) || 0)),
          );

          return (
            <>
              <SummaryStrip label="客服与值班 SLA 核心指标" items={summaryItems} />
              {focus === "duty" && queues.length > 0 && (
                <Panel title="值班队列积压与处理吞吐">
                  <Table
                    title="值班队列 SLA"
                    rows={queues}
                    columns={["label", "openCount", "unclaimedCount", "stale24h", "completedWindow"]}
                    labels={{
                      label: "值班队列",
                      openCount: "当前积压",
                      unclaimedCount: "待认领",
                      stale24h: "超 24h 未跟进",
                      completedWindow: `${DAYS[days]}已完成`,
                    }}
                    renderers={{
                      stale24h: (v) =>
                        Number(v) > 0 ? <Badge tone="bad">{v}</Badge> : <Badge tone="good">0</Badge>,
                    }}
                    empty="暂无可见值班队列。"
                  />
                </Panel>
              )}

              {cs && (
                <Panel title="客服工单与在线接待深度效能分析">
                  <Tabs label="效能视角" items={SUB_VIEWS} value={subView} onChange={setSubView} />

                  {subView === "operators" && (
                    <Table
                      title="客服人员 SLA 与真实工作量排名"
                      rows={ops.map((r) => ({
                        ...r,
                        resolutionRateText: `${Number(r.resolutionRatePct || 0).toFixed(1)}%`,
                        caseFirstText: fmtMin(r.caseAvgFirstRespMin),
                        caseCloseText: fmtMin(r.caseAvgCloseMin),
                        chatFirstText: fmtMin(r.chatAvgFirstRespMin),
                        workText: `${Number(r.caseReplies || 0)}回 / ${Number(r.caseInternalNotes || 0)}跟`,
                        chatMsgText: `${Number(r.chatStaffMessages || 0)}条 (${Number(r.chatTouchedSessions || 0)}会话)`,
                      }))}
                      columns={[
                        "operator",
                        "totalCases",
                        "resolvedCases",
                        "resolutionRateText",
                        "overdueCases",
                        "caseFirstText",
                        "caseCloseText",
                        "workText",
                        "chatSessions",
                        "chatFirstText",
                        "chatMsgText",
                      ]}
                      labels={{
                        operator: "经办人",
                        totalCases: "工单量",
                        resolvedCases: "已结单",
                        resolutionRateText: "结单率",
                        overdueCases: "24h超时",
                        caseFirstText: "工单首响",
                        caseCloseText: "平均结单",
                        workText: "工单回复/跟进",
                        chatSessions: "负责会话",
                        chatFirstText: "会话首响",
                        chatMsgText: "在线消息触达",
                      }}
                      renderers={{
                        overdueCases: (v) => (Number(v) > 0 ? <Badge tone="bad">{v}</Badge> : 0),
                      }}
                      empty="当前统计窗口内暂无客服处理记录。"
                    />
                  )}

                  {subView === "categories" && (
                    <div className="op-stack">
                      <Table
                        title="按工单分类拆解"
                        rows={byCat.map((r) => ({
                          ...r,
                          rateText: `${Number(r.resolutionRatePct || 0).toFixed(1)}%`,
                          sla24Text: r.within24hRatePct != null ? `${Number(r.within24hRatePct).toFixed(1)}%` : "—",
                          firstText: fmtMin(r.avgFirstRespMin),
                          closeText: fmtMin(r.avgCloseMin),
                        }))}
                        columns={["category", "totalCases", "resolvedCases", "openCases", "overdueCases", "rateText", "sla24Text", "firstText", "closeText"]}
                        labels={{
                          category: "工单分类",
                          totalCases: "总量",
                          resolvedCases: "已结",
                          openCases: "未结",
                          overdueCases: "超24h",
                          rateText: "结单率",
                          sla24Text: "24h达标率",
                          firstText: "平均首响",
                          closeText: "平均结单",
                        }}
                        renderers={{
                          overdueCases: (v) => (Number(v) > 0 ? <Badge tone="bad">{v}</Badge> : 0),
                        }}
                        empty="当前窗口内暂无分类工单数据。"
                      />
                      <Table
                        title="按工单入口来源拆解"
                        rows={bySrc.map((r) => ({
                          ...r,
                          sourceLabel: SOURCE_LABELS[r.sourceKind] || r.sourceKind,
                          rateText: `${Number(r.resolutionRatePct || 0).toFixed(1)}%`,
                          firstText: fmtMin(r.avgFirstRespMin),
                          closeText: fmtMin(r.avgCloseMin),
                        }))}
                        columns={["sourceLabel", "totalCases", "resolvedCases", "openCases", "rateText", "firstText", "closeText"]}
                        labels={{
                          sourceLabel: "来源渠道",
                          totalCases: "总量",
                          resolvedCases: "已结",
                          openCases: "未结",
                          rateText: "结单率",
                          firstText: "平均首响",
                          closeText: "平均结单",
                        }}
                        empty="当前窗口内暂无来源拆解数据。"
                      />
                    </div>
                  )}

                  {subView === "aging" && (
                    <div className="op-stack">
                      <div className="sla-aging-grid">
                        <Table
                          title="未结工单账龄分布"
                          rows={caseAging}
                          columns={["label", "count", "unclaimed", "unread"]}
                          labels={{ label: "账龄区间", count: "工单数", unclaimed: "待认领", unread: "未读新回复" }}
                          renderers={{
                            label: (v, r) => (
                              <Badge tone={r.bucket === "gt_72h" ? "bad" : r.bucket === "24h_72h" ? "warn" : "info"}>
                                {v}
                              </Badge>
                            ),
                          }}
                          empty="当前无未结工单积压。"
                        />
                        <Table
                          title="待回复在线会话账龄分布"
                          rows={chatAging}
                          columns={["label", "count", "unclaimed"]}
                          labels={{ label: "等待时长", count: "会话数", unclaimed: "待认领" }}
                          renderers={{
                            label: (v, r) => (
                              <Badge tone={r.bucket === "gt_24h" ? "bad" : r.bucket === "2h_24h" || r.bucket === "30m_2h" ? "warn" : "info"}>
                                {v}
                              </Badge>
                            ),
                          }}
                          empty="当前无待回复在线会话。"
                        />
                      </div>

                      <Table
                        title="滞留最久的未结工单（Top 15）"
                        rows={urgent}
                        columns={["id", "uid", "category", "title", "assignee", "staffUnread", "ageHours", "createdAt"]}
                        labels={{
                          id: "工单号",
                          uid: "玩家 UID",
                          category: "分类",
                          title: "标题",
                          assignee: "当前经办人",
                          staffUnread: "未读",
                          ageHours: "滞留时长",
                          createdAt: "创建时间",
                        }}
                        renderers={{
                          assignee: (v) => v || <Badge tone="warn">待认领</Badge>,
                          ageHours: (v) => (
                            <Badge tone={Number(v) >= 72 ? "bad" : Number(v) >= 24 ? "warn" : "info"}>
                              {Number(v || 0)} 小时
                            </Badge>
                          ),
                        }}
                        action={
                          navigate
                            ? (r) => (
                                <Action onClick={() => navigate("tickets", { tab: "cases", caseId: r.id })}>
                                  立即处理
                                </Action>
                              )
                            : undefined
                        }
                        empty="当前无滞留未结工单。"
                      />
                    </div>
                  )}

                  {subView === "hourly" && (
                    <div className="trend-chart-stage">
                      <div className="trend-readout">
                        <strong>{DAYS[days]} 24 小时客服进线波峰（北京时间）</strong>
                        <small>深蓝=玩家在线消息数 · 琥珀=新建工单数（辅助排班）</small>
                      </div>
                      <svg className="trend-svg" viewBox="0 0 760 175" role="img" aria-label="24小时客服进线波峰">
                        {hourly.map((h, i) => {
                          const padL = 24;
                          const step = (760 - 48) / 24;
                          const barW = Math.max(8, step * 0.62);
                          const x = padL + i * step + (step - barW) / 2;
                          const plotH = 122;
                          const msgs = Number(h.chatMessages || 0);
                          const cases = Number(h.cases || 0);
                          const msgH = msgs > 0 ? Math.max(3, (msgs / maxHrLoad) * plotH) : 0;
                          const caseH = cases > 0 ? Math.max(3, (cases / maxHrLoad) * plotH) : 0;
                          const baseY = 14 + plotH;
                          return (
                            <g key={h.hour}>
                              <title>{`${h.label}：玩家消息 ${msgs} 条 · 新建工单 ${cases} 笔`}</title>
                              {msgH > 0 && <rect x={x} y={baseY - msgH} width={barW} height={msgH} rx="2" fill="#2b6cb0" />}
                              {caseH > 0 && <rect x={x} y={baseY - msgH - caseH} width={barW} height={caseH} rx="2" fill="#d69e2e" />}
                              {msgH === 0 && caseH === 0 && <rect x={x} y={baseY - 2} width={barW} height={2} fill="var(--line)" />}
                              {i % 3 === 0 && (
                                <text x={x + barW / 2} y={156} textAnchor="middle" className="trend-axis-label">
                                  {String(h.hour).padStart(2, "0")}
                                </text>
                              )}
                            </g>
                          );
                        })}
                      </svg>
                    </div>
                  )}
                </Panel>
              )}
            </>
          );
        }}
      </Load>
    </div>
  );
}

import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { Tabs } from "./controls";

const WINDOWS = { "7": "近 7 天", "14": "近 14 天", "30": "近 30 天" };
const CATEGORIES = {
  all: "全部玩法",
  friend: "好友房",
  douniu: "斗牛 302",
  hundred: "百人场",
};

function fmtNum(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return Number(v).toLocaleString("zh-CN");
}

function fmtDelta(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  const n = Number(v);
  const cls = n > 0 ? "op-num-good" : n < 0 ? "op-num-bad" : "";
  return <span className={cls}>{`${n > 0 ? "+" : ""}${n.toFixed(1)}%`}</span>;
}

function fmtRate(v, warnAt = null, badAt = null) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  const n = Number(v);
  if (badAt != null && n >= badAt) return <Badge tone="bad">{n.toFixed(1)}%</Badge>;
  if (warnAt != null && n >= warnAt) return <Badge tone="warn">{n.toFixed(1)}%</Badge>;
  return `${n.toFixed(1)}%`;
}

function fmtCompact(v) {
  const n = Number(v || 0);
  if (n >= 10000) return `${(n / 10000).toFixed(1)}w`;
  if (n >= 1000) return `${(n / 1000).toFixed(1)}k`;
  return String(n);
}

export default function PlaystyleDiagnostics({ onOpenDaily, onOpenLive }) {
  const [days, setDays] = useState("7");
  const [category, setCategory] = useState("all");
  const [section, setSection] = useState("playstyles");

  const state = useLoad(
    query("workbench/rooms/diagnostics", {
      days,
      category,
    }),
  );

  function forceRefresh() {
    state.reload(
      false,
      query("workbench/rooms/diagnostics", { days, category, refresh: "true" }),
    );
  }

  return (
    <div className="op-stack">
      <Panel
        title="玩法场次热度、局均耗卡与异常解散诊断"
        hint="多周期环比追踪好友房、斗牛 302 与百人场开桌与完局趋势，自动诊断高解散率、零局空房、流局重发与百人空转问题，并绘制 24 小时北京高峰时段分布。"
        action={
          <div className="op-inline">
            <Tabs label="诊断周期" items={WINDOWS} value={days} onChange={setDays} />
            <a
              className="op-link"
              href={query("workbench/rooms/diagnostics.csv", { days, category, section })}
              download
            >
              导出当前分区（CSV）
            </a>
            <Action onClick={forceRefresh}>刷新诊断</Action>
          </div>
        }
      >
        <div className="op-stack">
          <Tabs label="玩法分类" items={CATEGORIES} value={category} onChange={setCategory} />

          <Load state={state}>
            {(data) => {
              const sum = data.summary || {};
              const playstyles = data.playstyles || [];
              const hourly = data.hourly || [];
              const anomalies = data.anomalies || [];
              const maxHourly = Math.max(1, ...hourly.map((h) => Number(h.totalActivity || 0)));

              return (
                <div className="op-stack">
                  {sum.hundredTruncated && (
                    <div className="feedback is-warn" role="status">
                      <span>窗口内百人封盘局数较多，已保护性截断最近 20,000 局用于空转率估算。</span>
                    </div>
                  )}

                  {anomalies.length > 0 && (
                    <div className="op-stack" role="alert">
                      {anomalies.map((al, i) => (
                        <div
                          key={i}
                          className={"feedback " + (al.severity === "high" ? "is-error" : "is-warn")}
                        >
                          <span>
                            <strong>
                              [{al.name} #{al.level}] {al.title}：
                            </strong>
                            {al.detail}
                          </span>
                        </div>
                      ))}
                    </div>
                  )}

                  <SummaryStrip
                    label="玩法热度与健康总览"
                    items={[
                      {
                        key: "opens",
                        label: `${WINDOWS[days]}好友+斗牛开桌`,
                        value: fmtNum(sum.totalOpenedRooms),
                        hint: `较上周期 ${Number(sum.openedDeltaPct || 0) >= 0 ? "+" : ""}${Number(sum.openedDeltaPct || 0).toFixed(1)}% · 解散 ${fmtNum(sum.totalDissolvedRooms)} 桌`,
                        tone: Number(sum.openedDeltaPct || 0) >= 0 ? "good" : "warn",
                      },
                      {
                        key: "rounds",
                        label: `${WINDOWS[days]}有效完局总量`,
                        value: fmtNum(sum.totalSettledRounds),
                        hint: `较上周期 ${Number(sum.roundsDeltaPct || 0) >= 0 ? "+" : ""}${Number(sum.roundsDeltaPct || 0).toFixed(1)}%`,
                        tone: "info",
                      },
                      {
                        key: "cards",
                        label: "斗牛耗卡 / 百人空转率",
                        value: `${fmtNum(sum.douniuBurnedCards)} 卡`,
                        hint: `百人空转 ${Number(sum.hundredIdleRatioPct || 0).toFixed(1)}%（真人局 ${fmtNum(sum.hundredHumanRounds)}/${fmtNum(sum.hundredClosedRounds)}）`,
                        tone: Number(sum.hundredIdleRatioPct || 0) >= 80 ? "warn" : "info",
                      },
                      {
                        key: "peak",
                        label: "北京活跃高峰时段",
                        value: sum.peakHourLabel || "—",
                        hint: `峰值活跃 ${fmtNum(sum.peakHourActivity)} · 诊断告警 ${Number(sum.anomalyCount || 0)} 项`,
                        tone: Number(sum.anomalyCount || 0) > 0 ? "bad" : "good",
                      },
                    ]}
                  />

                  <Tabs
                    label="诊断视图"
                    items={{
                      playstyles: `玩法健康诊断 (${playstyles.length})`,
                      hourly: "24 小时高峰分布",
                      anomalies: `异常告警清单 (${anomalies.length})`,
                    }}
                    value={section}
                    onChange={setSection}
                  />

                  {section === "playstyles" && (
                    <Table
                      title={`全玩法热度、耗卡与解散诊断（${data.fromDay} 至 ${data.toDay}）`}
                      rows={playstyles}
                      columns={[
                        "name",
                        "categoryLabel",
                        "openedRooms",
                        "openedDeltaPct",
                        "settledRounds",
                        "roundsDeltaPct",
                        "completionRatePct",
                        "dissolveRatePct",
                        "zeroRoundRatePct",
                        "redealRatePct",
                        "burnedCards",
                        "idleRatioPct",
                        "healthStatus",
                      ]}
                      labels={{
                        name: "玩法名称",
                        categoryLabel: "分类",
                        openedRooms: "开桌/封盘",
                        openedDeltaPct: "开桌环比",
                        settledRounds: "有效完局",
                        roundsDeltaPct: "完局环比",
                        completionRatePct: "完赛/有效率",
                        dissolveRatePct: "解散率",
                        zeroRoundRatePct: "零局空房率",
                        redealRatePct: "重发流局率",
                        burnedCards: "斗牛耗卡(桌均)",
                        idleRatioPct: "百人空转率",
                        healthStatus: "健康状态",
                      }}
                      renderers={{
                        name: (v, r) => (
                          <span>
                            <strong>{v}</strong>{" "}
                            <small className="op-note">#{r.level}</small>
                          </span>
                        ),
                        categoryLabel: (v, r) => (
                          <Badge tone={r.category === "hundred" ? "warn" : r.category === "douniu" ? "info" : "muted"}>
                            {v}
                          </Badge>
                        ),
                        openedRooms: (v) => fmtNum(v),
                        openedDeltaPct: (v) => fmtDelta(v),
                        settledRounds: (v) => <strong>{fmtNum(v)}</strong>,
                        roundsDeltaPct: (v) => fmtDelta(v),
                        completionRatePct: (v) => fmtRate(v),
                        dissolveRatePct: (v) => fmtRate(v, 30, 50),
                        zeroRoundRatePct: (v) => fmtRate(v, 40, 65),
                        redealRatePct: (v) => fmtRate(v, 25, 45),
                        burnedCards: (v, r) =>
                          v == null ? "—" : `${fmtNum(v)}（${r.cardsPerRoom ?? 0}/桌）`,
                        idleRatioPct: (v) => fmtRate(v, 80, 95),
                        healthStatus: (v, r) =>
                          v === "healthy" ? (
                            <Badge tone="good">健康</Badge>
                          ) : (
                            <Badge tone="bad">{r.anomalySummary || "需关注"}</Badge>
                          ),
                      }}
                      action={
                        onOpenLive || onOpenDaily
                          ? (r) => (
                              <div className="op-inline">
                                {onOpenLive && (
                                  <Action onClick={() => onOpenLive(r.level)}>实时监控</Action>
                                )}
                                {onOpenDaily && (
                                  <Action onClick={() => onOpenDaily(r.level)}>经营日报</Action>
                                )}
                              </div>
                            )
                          : undefined
                      }
                      empty="当前窗口内暂无玩法诊断数据。"
                    />
                  )}

                  {section === "hourly" && (
                    <div className="op-stack">
                      <div className="peak-bars" aria-label="24小时北京时段活跃分布">
                        {hourly.map((h) => {
                          const total = Number(h.totalActivity || 0);
                          const pct = total > 0 ? Math.max(8, Math.round((total / maxHourly) * 100)) : 3;
                          return (
                            <div
                              key={h.hour}
                              className="peak-bar-col"
                              title={`${h.label}：好友 ${h.friendOpens} · 斗牛 ${h.douniuOpens} · 百人真人局 ${h.hundredHumanRounds}`}
                            >
                              <span className="peak-bar-val">{total > 0 ? fmtCompact(total) : ""}</span>
                              <span className="peak-bar-track">
                                <span
                                  className={"peak-bar-fill" + (total > 0 ? " is-active" : "")}
                                  style={{ height: pct + "%" }}
                                />
                              </span>
                              <small className="peak-bar-hour">{String(h.hour).padStart(2, "0")}</small>
                            </div>
                          );
                        })}
                      </div>
                      <Table
                        title="24 小时北京时段活跃明细"
                        rows={hourly}
                        columns={["label", "friendOpens", "douniuOpens", "hundredHumanRounds", "totalActivity"]}
                        labels={{
                          label: "北京时段",
                          friendOpens: "好友房开桌",
                          douniuOpens: "斗牛 302 开桌",
                          hundredHumanRounds: "百人真人局",
                          totalActivity: "合计活跃",
                        }}
                      />
                    </div>
                  )}

                  {section === "anomalies" && (
                    <Table
                      title="自动诊断异常告警清单"
                      rows={anomalies}
                      columns={["severity", "name", "level", "title", "detail"]}
                      labels={{
                        severity: "级别",
                        name: "玩法",
                        level: "场次号",
                        title: "异常类型",
                        detail: "诊断建议",
                      }}
                      renderers={{
                        severity: (v) =>
                          v === "high" ? <Badge tone="bad">高危</Badge> : <Badge tone="warn">预警</Badge>,
                      }}
                      empty="当前周期内各玩法运行健康，未触发异常解散或空转告警。"
                    />
                  )}
                </div>
              );
            }}
          </Load>
        </div>
      </Panel>
    </div>
  );
}

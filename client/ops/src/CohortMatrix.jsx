import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Field, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Tabs } from "./controls";

const COHORT_DAYS = { "7": "近 7 天队列", "14": "近 14 天队列", "30": "近 30 天队列" };
const CHANNEL_OPTIONS = {
  all: "全部注册渠道",
  agent: "仅代理引流",
  organic: "仅自然注册",
};

function heatStyle(pct) {
  if (pct == null) return { color: "var(--muted)" };
  const v = Math.max(0, Math.min(100, Number(pct)));
  const alpha = Math.min(0.42, 0.06 + (v / 100) * 0.36);
  return {
    background: `rgba(34, 139, 94, ${alpha.toFixed(2)})`,
    borderRadius: 6,
    padding: "2px 7px",
    display: "inline-block",
    fontVariantNumeric: "tabular-nums",
    fontWeight: v >= 35 ? 600 : 500,
  };
}

function fmtPct(v) {
  if (v == null) return <span style={{ color: "var(--muted)" }}>未满周期</span>;
  return <span style={heatStyle(v)}>{Number(v).toFixed(1)}%</span>;
}

function fmtYuan(v) {
  if (v == null) return <span style={{ color: "var(--muted)" }}>未满周期</span>;
  return `¥${Number(v).toFixed(2)}`;
}

export default function CohortMatrix({ identity }) {
  const canFilterAgent = allowed(identity, "agents") || allowed(identity, "ledger");
  const canRevenue = allowed(identity, "orders") || allowed(identity, "ledger");
  const [days, setDays] = useState("14");
  const [channel, setChannel] = useState("all");
  const [agentDraft, setAgentDraft] = useState("");
  const [agentId, setAgentId] = useState("");

  const state = useLoad(
    query("workbench/cohorts", {
      days,
      channel,
      agentId: canFilterAgent && agentId ? agentId : undefined,
    }),
  );

  function applyAgentDraft() {
    const cleaned = agentDraft.trim().replace(/^0+/, "");
    setAgentDraft(cleaned);
    setAgentId(cleaned);
  }

  return (
    <Panel
      title={canRevenue ? "玩家注册队列留存、付费转化与 LTV 矩阵" : "玩家注册队列与活跃留存矩阵"}
      hint={
        canRevenue
          ? "按每日注册队列追踪滚存活跃留存率（≥D+N 仍有登录活跃）；同步展示首日/7日付费转化率、累计 LTV 与代理引流对比。"
          : "按每日注册队列追踪滚存活跃留存率（≥D+N 仍有登录活跃）与获客渠道留存表现。"
      }
      action={
        <div className="op-inline">
          <Tabs label="队列窗口" items={COHORT_DAYS} value={days} onChange={setDays} />
          <a
            className="op-link"
            href={query("workbench/cohorts.csv", {
              days,
              channel,
              agentId: canFilterAgent && agentId ? agentId : undefined,
            })}
            download
          >
            导出队列矩阵（CSV）
          </a>
          <Action onClick={state.reload}>刷新</Action>
        </div>
      }
    >
      <div className="op-filter">
        <Field label="获客渠道">
          <select value={channel} onChange={(e) => setChannel(e.target.value)}>
            {Object.entries(CHANNEL_OPTIONS).map(([k, v]) => (
              <option key={k} value={k}>
                {v}
              </option>
            ))}
          </select>
        </Field>
        {canFilterAgent && (
          <Field label="指定代理 ID（可选）">
            <input
              type="search"
              inputMode="numeric"
              maxLength={12}
              value={agentDraft}
              onChange={(e) => {
                const next = e.target.value.replace(/[^\d]/g, "");
                setAgentDraft(next);
                if (!next) setAgentId("");
              }}
              onKeyDown={(e) => {
                if (e.key === "Enter") applyAgentDraft();
              }}
              placeholder="输入正整数代理编号筛选"
            />
          </Field>
        )}
        <div className="op-actions">
          {canFilterAgent && <Action onClick={applyAgentDraft}>应用筛选</Action>}
          {(channel !== "all" || (canFilterAgent && (agentId || agentDraft))) && (
            <Action
              onClick={() => {
                setChannel("all");
                setAgentDraft("");
                setAgentId("");
              }}
            >
              重置
            </Action>
          )}
        </div>
      </div>

      <div className="op-stack">

        <Load state={state}>
          {(data) => {
            const sum = data.summary || {};
            const canRev = Boolean(data.canViewRevenue);
            const chRows = data.channelComparison || [];
            const rows = data.rows || [];

            const kpis = [
              {
                key: "newUsers",
                label: "窗口新增真实玩家",
                value: Number(sum.newUsers || 0).toLocaleString("zh-CN"),
                hint: `代理引流 ${Number(sum.agentUsers || 0)} · 自然 ${Number(sum.organicUsers || 0)}`,
                tone: "info",
              },
              {
                key: "r1",
                label: "满周期平均 R1 留存",
                value: sum.avgR1Pct == null ? "—" : `${Number(sum.avgR1Pct).toFixed(1)}%`,
                hint: "≥D+1 仍有登录活跃",
                tone: Number(sum.avgR1Pct || 0) >= 35 ? "good" : "warn",
              },
              {
                key: "r7",
                label: "满周期平均 R7 留存",
                value: sum.avgR7Pct == null ? "—" : `${Number(sum.avgR7Pct).toFixed(1)}%`,
                hint: "≥D+7 仍有登录活跃",
                tone: Number(sum.avgR7Pct || 0) >= 15 ? "good" : "muted",
              },
            ];
            if (canRev) {
              kpis.push(
                {
                  key: "d7Pay",
                  label: "7 日付费转化 / 复购",
                  value: sum.d7PayRatePct == null ? "—" : `${Number(sum.d7PayRatePct).toFixed(1)}%`,
                  hint: `累计付费 ${Number(sum.totalPayers || 0)} 人 · 复购率 ${Number(sum.repeatPayRatePct || 0).toFixed(1)}%`,
                  tone: "good",
                },
                {
                  key: "d7Ltv",
                  label: "7 日累计 LTV / ARPPU",
                  value: sum.d7Ltv == null ? "—" : `¥${Number(sum.d7Ltv).toFixed(2)}`,
                  hint: `窗口实收 ¥${Number(sum.totalPaid || 0).toFixed(2)} · ARPPU ¥${Number(sum.arppu || 0).toFixed(2)}`,
                  tone: "info",
                },
              );
            }

            const columns = canRev
              ? [
                  "cohortDay",
                  "newUsers",
                  "r1Pct",
                  "r3Pct",
                  "r7Pct",
                  "r14Pct",
                  "r30Pct",
                  "payers",
                  "d0PayRatePct",
                  "d7PayRatePct",
                  "d0Ltv",
                  "d7Ltv",
                  "totalPaid",
                  "arppu",
                ]
              : ["cohortDay", "newUsers", "agentUsers", "organicUsers", "r1Pct", "r3Pct", "r7Pct", "r14Pct", "r30Pct"];

            return (
              <div className="op-stack">
                <SummaryStrip label="注册队列核心留存与转化汇总" items={kpis} />

                <Table
                  title="全窗口获客渠道基准对比（代理引流 vs 自然注册 · 满周期分母口径）"
                  rows={chRows}
                  columns={
                    canRev
                      ? ["label", "newUsers", "r1Pct", "r7Pct", "totalPayers", "d7PayRatePct", "d7Ltv", "totalPaid"]
                      : ["label", "newUsers", "r1Pct", "r7Pct"]
                  }
                  labels={{
                    label: "获客渠道",
                    newUsers: "新增人数",
                    r1Pct: "R1 留存",
                    r7Pct: "R7 留存",
                    totalPayers: "付费人数",
                    d7PayRatePct: "7日付费率",
                    d7Ltv: "7日LTV(元)",
                    totalPaid: "累计实收(元)",
                  }}
                  renderers={{
                    label: (v, r) => <Badge tone={r.channel === "agent" ? "info" : "muted"}>{v}</Badge>,
                    r1Pct: (v) => fmtPct(v),
                    r7Pct: (v) => fmtPct(v),
                    d7PayRatePct: (v) => (v == null ? "—" : `${Number(v).toFixed(1)}%`),
                    d7Ltv: (v) => fmtYuan(v),
                    totalPaid: (v) => fmtYuan(v),
                  }}
                  empty="当前窗口内无新注册用户。"
                />

                <Table
                  title={`按注册日队列热力矩阵（${data.fromDay} 至 ${data.toDay} · ${data.retentionDefinition || ""}）`}
                  rows={rows}
                  columns={columns}
                  labels={{
                    cohortDay: "注册日",
                    newUsers: "新增人数",
                    agentUsers: "代理引流",
                    organicUsers: "自然注册",
                    r1Pct: "R1",
                    r3Pct: "R3",
                    r7Pct: "R7",
                    r14Pct: "R14",
                    r30Pct: "R30",
                    payers: "付费人",
                    d0PayRatePct: "D0付费%",
                    d7PayRatePct: "D7付费%",
                    d0Ltv: "D0 LTV",
                    d7Ltv: "D7 LTV",
                    totalPaid: "窗口实收",
                    arppu: "ARPPU",
                  }}
                  renderers={{
                    r1Pct: (v) => fmtPct(v),
                    r3Pct: (v) => fmtPct(v),
                    r7Pct: (v) => fmtPct(v),
                    r14Pct: (v) => fmtPct(v),
                    r30Pct: (v) => fmtPct(v),
                    d0PayRatePct: (v) => (v == null ? "—" : `${Number(v).toFixed(1)}%`),
                    d7PayRatePct: (v) =>
                      v == null ? (
                        <span style={{ color: "var(--muted)" }}>未满周期</span>
                      ) : (
                        `${Number(v).toFixed(1)}%`
                      ),
                    d0Ltv: (v) => fmtYuan(v),
                    d7Ltv: (v) => fmtYuan(v),
                    totalPaid: (v) => fmtYuan(v),
                    arppu: (v) => fmtYuan(v),
                  }}
                  empty="当前筛选条件下无注册队列记录。"
                />
              </div>
            );
          }}
        </Load>
      </div>
    </Panel>
  );
}

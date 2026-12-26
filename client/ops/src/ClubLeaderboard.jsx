import React, { useEffect, useState } from "react";
import { Action, Badge, Field, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { Tabs } from "./controls";
import { query } from "./api";

const DAY_TABS = { "7": "近 7 日", "30": "近 30 日" };
const HEALTH_META = {
  active: { label: "活跃", tone: "good" },
  low: { label: "低活跃", tone: "muted" },
  anomaly: { label: "异常预警", tone: "bad" },
};

export default function ClubLeaderboard({ onOpenOverview, onOpenReport, onOpenOwner }) {
  const [days, setDays] = useState("7");
  const [sort, setSort] = useState("revenue");
  const [health, setHealth] = useState("all");
  const [keyDraft, setKeyDraft] = useState("");
  const [keyFilter, setKeyFilter] = useState("");

  useEffect(() => {
    const trimmed = keyDraft.trim();
    if (!trimmed) {
      setKeyFilter("");
      return;
    }
    const timer = window.setTimeout(() => setKeyFilter(trimmed), 350);
    return () => window.clearTimeout(timer);
  }, [keyDraft]);

  const data = useLoad(
    query("workbench/clubs/leaderboard", {
      days,
      sort,
      health,
      key: keyFilter || undefined,
      limit: 100,
    }),
  );

  const summary = data.data?.summary || {};
  const rows = data.data?.rows || [];

  return (
    <Panel
      title="俱乐部活跃度与营收健康榜"
      hint={`汇总俱乐部近 ${days} 日完局数、活跃桌数、扣费营收、成员规模与异常健康诊断。`}
      action={
        <div className="op-inline">
          <Tabs label="统计周期" items={DAY_TABS} value={days} onChange={setDays} />
          <a
            className="op-link"
            href={query("workbench/clubs/leaderboard.csv", {
              days,
              sort,
              health,
              key: keyFilter || undefined,
            })}
            download
          >
            导出 CSV
          </a>
          <Action onClick={data.reload}>刷新</Action>
        </div>
      }
    >
      <div className="op-filter">
        <Field label="排序维度">
          <select value={sort} onChange={(e) => setSort(e.target.value)}>
            <option value="revenue">按扣费营收</option>
            <option value="rounds">按完局数</option>
            <option value="members">按成员规模</option>
            <option value="tables">按活跃桌数</option>
          </select>
        </Field>
        <Field label="健康状态">
          <select value={health} onChange={(e) => setHealth(e.target.value)}>
            <option value="all">全部状态</option>
            <option value="anomaly">仅异常预警</option>
            <option value="active">仅活跃</option>
            <option value="low">仅低活跃/沉睡</option>
          </select>
        </Field>
        <Field label="检索俱乐部">
          <input
            type="search"
            maxLength={64}
            value={keyDraft}
            onChange={(e) => setKeyDraft(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter") setKeyFilter(keyDraft.trim());
            }}
            placeholder="名称、内部ID、展示编号或会长UID"
          />
        </Field>
        {(health !== "all" || keyDraft || keyFilter) && (
          <Action
            onClick={() => {
              setHealth("all");
              setKeyDraft("");
              setKeyFilter("");
            }}
          >
            清除筛选
          </Action>
        )}
      </div>

      <Load state={data}>
        {() => (
          <div className="op-stack">
            <SummaryStrip
              label="俱乐部健康概览"
              items={[
                {
                  key: "monitored",
                  label: "监测俱乐部",
                  value: summary.monitoredCount ?? 0,
                  tone: "info",
                  active: health === "all",
                  onClick: () => setHealth("all"),
                },
                {
                  key: "active",
                  label: "活跃健康",
                  value: summary.activeCount ?? 0,
                  tone: "good",
                  active: health === "active",
                  onClick: () => setHealth("active"),
                },
                {
                  key: "low",
                  label: "低活跃/沉睡",
                  value: summary.lowCount ?? 0,
                  tone: "muted",
                  active: health === "low",
                  onClick: () => setHealth("low"),
                },
                {
                  key: "anomaly",
                  label: "异常预警",
                  value: summary.anomalyCount ?? 0,
                  tone: Number(summary.anomalyCount || 0) > 0 ? "bad" : "good",
                  active: health === "anomaly",
                  onClick: () => setHealth("anomaly"),
                },
                {
                  key: "rounds",
                  label: `近 ${days} 日完局`,
                  value: summary.totalRounds ?? 0,
                  tone: "info",
                },
                {
                  key: "revenue",
                  label: `近 ${days} 日扣费营收`,
                  value: summary.totalFeeRevenue ?? 0,
                  tone: "good",
                },
              ]}
            />
            <Table
              title="俱乐部健康度排行"
              rows={rows}
              empty="当前筛选条件下暂无俱乐部记录。"
              columns={[
                "health_status",
                "group_id",
                "group_name",
                "ower_id",
                "member_count",
                "completed_rounds",
                "active_tables",
                "live_tables",
                "fee_revenue",
                "vault_cleared",
                "health_reason",
                "last_round_at",
              ]}
              labels={{
                health_status: "健康状态",
                group_id: "俱乐部 ID",
                group_name: "俱乐部名称",
                ower_id: "会长",
                member_count: "成员（新增/合伙人）",
                completed_rounds: "窗口完局",
                active_tables: "窗口开桌",
                live_tables: "当前在线桌",
                fee_revenue: "扣费营收",
                vault_cleared: "保险箱清分",
                health_reason: "诊断说明",
                last_round_at: "最近完局",
              }}
              renderers={{
                health_status: (v) => {
                  const meta = HEALTH_META[v] || HEALTH_META.low;
                  return <Badge tone={meta.tone}>{meta.label}</Badge>;
                },
                group_id: (v, r) => (
                  <span>
                    #{v}
                    {r.show_group_id ? ` (${r.show_group_id})` : ""}
                  </span>
                ),
                ower_id: (v, r) =>
                  v && onOpenOwner ? (
                    <span className="op-inline">
                      <Action onClick={() => onOpenOwner(v)}>
                        {r.owner_nick ? `${r.owner_nick} (${v})` : v}
                      </Action>
                      {r.owner_banned && <Badge tone="bad">已封禁</Badge>}
                    </span>
                  ) : (
                    <span>
                      {r.owner_nick ? `${r.owner_nick} (${v})` : v || "—"}
                      {r.owner_banned ? " [已封禁]" : ""}
                    </span>
                  ),
                member_count: (v, r) =>
                  `${v ?? 0}（+${r.new_members ?? 0} / 合伙人 ${r.partner_count ?? 0}）`,
              }}
              action={(row) => (
                <div className="op-inline">
                  {onOpenOverview && (
                    <Action onClick={() => onOpenOverview(row.group_id)}>治理详情</Action>
                  )}
                  {onOpenReport && (
                    <Action onClick={() => onOpenReport(row.group_id)}>经营日报</Action>
                  )}
                </div>
              )}
            />
          </div>
        )}
      </Load>
    </Panel>
  );
}

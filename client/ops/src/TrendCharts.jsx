import React, { useMemo, useState } from "react";
import { Action, Load, Panel, SummaryStrip, useLoad } from "./ui";
import { Tabs } from "./controls";
import { query } from "./api";

const DAYS_OPTIONS = { "7": "近 7 日", "14": "近 14 日", "30": "近 30 日" };
const CHART_MODES = { bar: "柱状图", line: "折线图" };

const METRIC_META = {
  paid_amount_yuan: {
    label: "实收金额",
    unit: "元",
    prefix: "¥",
    decimal: true,
    color: "#1f5f46",
    fill: "rgba(31, 95, 70, 0.14)",
    nav: (pt, perms, nav) => {
      if (perms.includes("orders")) nav("orders", { status: "paid", day: pt.day });
      else if (perms.includes("ledger")) nav("ledger", { tab: "summary" });
    },
  },
  paid_orders: {
    label: "已付订单",
    unit: "笔",
    prefix: "",
    decimal: false,
    color: "#2b6cb0",
    fill: "rgba(43, 108, 176, 0.14)",
    nav: (pt, perms, nav) => {
      if (perms.includes("orders")) nav("orders", { status: "paid", day: pt.day });
      else if (perms.includes("ledger")) nav("ledger", { tab: "summary" });
    },
  },
  unique_payers: {
    label: "付费人数",
    unit: "人",
    prefix: "",
    decimal: false,
    color: "#6b46c1",
    fill: "rgba(107, 70, 193, 0.14)",
    nav: (pt, perms, nav) => {
      if (perms.includes("orders")) nav("orders", { status: "paid", day: pt.day });
      else if (perms.includes("ledger")) nav("ledger", { tab: "summary" });
    },
  },
  new_users: {
    label: "新增注册",
    unit: "人",
    prefix: "",
    decimal: false,
    color: "#0e7490",
    fill: "rgba(14, 116, 144, 0.14)",
    nav: (_pt, perms, nav) => {
      if (perms.includes("players")) nav("players");
    },
  },
  douniu_rounds: {
    label: "牛牛完局",
    unit: "局",
    prefix: "",
    decimal: false,
    color: "#b7791f",
    fill: "rgba(183, 121, 31, 0.14)",
    nav: (_pt, perms, nav) => {
      if (perms.includes("rooms")) nav("rooms", { tab: "daily" });
      else if (perms.includes("clubs")) nav("clubs", { tab: "leaderboard" });
    },
  },
  hundred_rounds: {
    label: "百人完局",
    unit: "局",
    prefix: "",
    decimal: false,
    color: "#c05621",
    fill: "rgba(192, 86, 33, 0.14)",
    nav: (_pt, perms, nav) => {
      if (perms.includes("rooms")) nav("rooms", { tab: "daily" });
      else if (perms.includes("clubs")) nav("clubs", { tab: "leaderboard" });
    },
  },
  new_cases: {
    label: "新增工单",
    unit: "笔",
    prefix: "",
    decimal: false,
    color: "#c53030",
    fill: "rgba(197, 48, 48, 0.14)",
    nav: (_pt, perms, nav) => {
      if (perms.includes("tickets")) nav("tickets", { tab: "cases" });
    },
  },
  resolved_cases: {
    label: "办结工单",
    unit: "笔",
    prefix: "",
    decimal: false,
    color: "#2f855a",
    fill: "rgba(47, 133, 90, 0.14)",
    nav: (_pt, perms, nav) => {
      if (perms.includes("tickets")) nav("tickets", { tab: "cases" });
    },
  },
};

const REVENUE_KEYS = new Set(["paid_amount_yuan", "paid_orders", "unique_payers"]);

export function hasTrendPermission(identity) {
  const perms = identity?.permissions;
  if (!Array.isArray(perms)) return false;
  return (
    perms.includes("orders") ||
    perms.includes("ledger") ||
    perms.includes("players") ||
    perms.includes("rooms") ||
    perms.includes("clubs") ||
    perms.includes("tickets")
  );
}

function fmtMetric(val, meta, compact = false) {
  const num = Number(val) || 0;
  if (compact && Math.abs(num) >= 10000) {
    return `${meta.prefix}${(num / 10000).toFixed(1)}万`;
  }
  if (meta.decimal) {
    return `${meta.prefix}${num.toLocaleString("zh-CN", {
      minimumFractionDigits: 2,
      maximumFractionDigits: 2,
    })}`;
  }
  return `${meta.prefix}${num.toLocaleString("zh-CN")}`;
}

/** 零依赖轻量 SVG 多日运营趋势图（支持 7/14/30 日、柱状/折线切换、指标切换、下钻跳转与 CSV 导出）。 */
export default function TrendCharts({
  identity,
  navigate,
  focus = "all",
  defaultDays = "7",
}) {
  const [days, setDays] = useState(defaultDays);
  const [metric, setMetric] = useState(null);
  const [chartMode, setChartMode] = useState("bar");
  const [hoverIndex, setHoverIndex] = useState(null);

  const permitted = hasTrendPermission(identity);
  const resource = useLoad(
    permitted ? query("workbench/trends", { days }) : null,
  );
  const perms = identity?.permissions || [];

  const availableMetrics = useMemo(() => {
    const enabled = Array.isArray(resource.data?.enabledMetrics)
      ? resource.data.enabledMetrics
      : [];
    const filtered =
      focus === "revenue" ? enabled.filter((k) => REVENUE_KEYS.has(k)) : enabled;
    return filtered.filter((k) => k in METRIC_META);
  }, [resource.data, focus]);

  if (!permitted) return null;

  const activeMetric =
    metric && availableMetrics.includes(metric)
      ? metric
      : availableMetrics[0] || null;
  const meta = activeMetric ? METRIC_META[activeMetric] : null;

  return (
    <Panel
      title={focus === "revenue" ? "多日实收与付费趋势（北京时间）" : "多日经营趋势洞察（北京时间）"}
      hint="按北京时间自然日零填充统计，支持 7/14/30 日窗口、柱状/折线切换及点击柱点下钻明细。"
      action={
        <div className="op-inline">
          <a
            className="op-link"
            href={query("workbench/trends.csv", { days })}
            download
          >
            导出趋势（CSV）
          </a>
          <Action onClick={resource.reload}>刷新</Action>
        </div>
      }
    >
      <div className="op-subbar trend-toolbar">
        <Tabs
          label="统计周期"
          items={DAYS_OPTIONS}
          value={days}
          onChange={(v) => {
            setDays(v);
            setHoverIndex(null);
          }}
        />
        <Tabs
          label="图表形态"
          items={CHART_MODES}
          value={chartMode}
          onChange={setChartMode}
        />
      </div>

      <Load state={resource}>
        {(data) => {
          const series = Array.isArray(data.series) ? data.series : [];
          if (!activeMetric || !meta || series.length === 0) {
            return <p className="record-empty">当前账号无可见趋势指标数据。</p>;
          }

          const stat = data.summary?.[activeMetric] || {};
          const values = series.map((pt) => Number(pt[activeMetric]) || 0);
          const maxVal = Math.max(1, ...values);
          const activeIdx =
            hoverIndex != null && hoverIndex >= 0 && hoverIndex < series.length
              ? hoverIndex
              : series.length - 1;
          const activePt = series[activeIdx];
          const activeVal = values[activeIdx] ?? 0;

          const width = 760;
          const height = 220;
          const padL = 62;
          const padR = 18;
          const padT = 18;
          const padB = 34;
          const plotW = width - padL - padR;
          const plotH = height - padT - padB;
          const n = series.length;
          const step = plotW / Math.max(1, n);
          const barW = Math.max(6, Math.min(34, step * 0.62));
          const labelEvery = n <= 7 ? 1 : n <= 14 ? 2 : 5;

          const coords = values.map((v, i) => ({
            x: padL + step * i + step / 2,
            y: padT + plotH - (v / maxVal) * plotH,
            v,
          }));
          const linePath = coords
            .map((c, i) => `${i === 0 ? "M" : "L"}${c.x.toFixed(1)},${c.y.toFixed(1)}`)
            .join(" ");
          const areaPath =
            coords.length > 0
              ? `${linePath} L${coords[coords.length - 1].x.toFixed(1)},${(padT + plotH).toFixed(1)} L${coords[0].x.toFixed(1)},${(padT + plotH).toFixed(1)} Z`
              : "";

          const delta = stat.deltaPct;
          const deltaText =
            delta == null
              ? "昨日为 0（无环比）"
              : `${delta >= 0 ? "+" : ""}${Number(delta).toFixed(1)}%`;
          const deltaTone =
            delta == null ? "muted" : delta > 0 ? "good" : delta < 0 ? "warn" : "muted";

          const kpiItems = [
            {
              key: "total",
              label: `${DAYS_OPTIONS[days]}${meta.label}合计`,
              value: fmtMetric(stat.total, meta),
              hint:
                activeMetric === "unique_payers" && stat.periodUnique != null
                  ? `全周期去重付费 ${Number(stat.periodUnique).toLocaleString("zh-CN")} 人`
                  : `${data.from} 至 ${data.to}`,
              tone: "info",
            },
            {
              key: "avg",
              label: `日均${meta.label}`,
              value: fmtMetric(stat.avg, meta),
              hint: `统计 ${n} 个营业日`,
              tone: "muted",
            },
            {
              key: "peak",
              label: "单日峰值",
              value: fmtMetric(stat.peakValue, meta),
              hint: stat.peakDay ? `峰值日 ${stat.peakDay}` : "—",
              tone: Number(stat.peakValue) > 0 ? "good" : "muted",
            },
            {
              key: "delta",
              label: "今日 vs 昨日",
              value: fmtMetric(stat.todayValue, meta),
              hint: `昨日 ${fmtMetric(stat.yesterdayValue, meta)} · 环比 ${deltaText}`,
              tone: deltaTone,
            },
          ];

          return (
            <div className="op-stack trend-card-body">
              <div className="trend-metric-pills" role="tablist" aria-label="趋势指标选择">
                {availableMetrics.map((key) => {
                  const m = METRIC_META[key];
                  const selected = key === activeMetric;
                  return (
                    <button
                      key={key}
                      type="button"
                      role="tab"
                      aria-selected={selected}
                      className={"trend-pill" + (selected ? " is-active" : "")}
                      style={selected ? { borderColor: m.color, color: m.color } : undefined}
                      onClick={() => {
                        setMetric(key);
                        setHoverIndex(null);
                      }}
                    >
                      <span className="trend-pill-dot" style={{ background: m.color }} />
                      {m.label}
                    </button>
                  );
                })}
              </div>

              <SummaryStrip label="趋势周期核心汇总" items={kpiItems} />

              <div className="trend-chart-stage">
                <div className="trend-readout" aria-live="polite">
                  <strong>{activePt.day}</strong>
                  <span>
                    {meta.label}：<b>{fmtMetric(activeVal, meta)}</b> {meta.unit}
                  </span>
                  {activeMetric === "paid_amount_yuan" && "paid_orders" in activePt && (
                    <small>
                      {Number(activePt.paid_orders || 0)} 笔订单 ·{" "}
                      {Number(activePt.unique_payers || 0)} 人付费
                    </small>
                  )}
                  {navigate && (
                    <small className="trend-readout-tip">点击数据柱/点可下钻</small>
                  )}
                </div>

                <svg
                  className="trend-svg"
                  viewBox={`0 0 ${width} ${height}`}
                  role="img"
                  aria-label={`${DAYS_OPTIONS[days]}${meta.label}趋势图`}
                >
                  {[0, 0.25, 0.5, 0.75, 1].map((ratio) => {
                    const y = padT + plotH * (1 - ratio);
                    const tickVal = maxVal * ratio;
                    return (
                      <g key={ratio}>
                        <line
                          x1={padL}
                          x2={width - padR}
                          y1={y}
                          y2={y}
                          className="trend-grid-line"
                        />
                        <text
                          x={padL - 8}
                          y={y + 4}
                          textAnchor="end"
                          className="trend-axis-label"
                        >
                          {fmtMetric(
                            meta.decimal ? tickVal : Math.round(tickVal),
                            meta,
                            true,
                          )}
                        </text>
                      </g>
                    );
                  })}

                  {chartMode === "line" && areaPath && (
                    <>
                      <path d={areaPath} fill={meta.fill} />
                      <path
                        d={linePath}
                        fill="none"
                        stroke={meta.color}
                        strokeWidth="2.5"
                        strokeLinejoin="round"
                        strokeLinecap="round"
                      />
                    </>
                  )}

                  {coords.map((c, idx) => {
                    const pt = series[idx];
                    const isActive = idx === activeIdx;
                    const barHeight = Math.max(c.v > 0 ? 4 : 2, padT + plotH - c.y);
                    const barY = padT + plotH - barHeight;
                    const showLabel =
                      idx === series.length - 1 ||
                      (idx % labelEvery === 0 &&
                        series.length - 1 - idx >= Math.ceil(labelEvery / 2));
                    return (
                      <g
                        key={pt.day}
                        className={"trend-point" + (isActive ? " is-active" : "")}
                        tabIndex={0}
                        role="button"
                        aria-label={`${pt.day} ${meta.label} ${fmtMetric(c.v, meta)}`}
                        onMouseEnter={() => setHoverIndex(idx)}
                        onFocus={() => setHoverIndex(idx)}
                        onClick={() => navigate && meta.nav?.(pt, perms, navigate)}
                        onKeyDown={(e) => {
                          if ((e.key === "Enter" || e.key === " ") && navigate) {
                            e.preventDefault();
                            meta.nav?.(pt, perms, navigate);
                          }
                        }}
                      >
                        <rect
                          x={padL + step * idx}
                          y={padT}
                          width={step}
                          height={plotH}
                          fill="transparent"
                        />
                        {chartMode === "bar" ? (
                          <rect
                            x={c.x - barW / 2}
                            y={barY}
                            width={barW}
                            height={barHeight}
                            rx="3"
                            fill={c.v > 0 ? meta.color : "var(--line)"}
                            opacity={isActive ? 1 : 0.78}
                          />
                        ) : (
                          <circle
                            cx={c.x}
                            cy={c.y}
                            r={isActive ? 5.5 : 3.5}
                            fill={isActive ? "#fff" : meta.color}
                            stroke={meta.color}
                            strokeWidth={isActive ? 2.5 : 1.5}
                          />
                        )}
                        {showLabel && (
                          <text
                            x={c.x}
                            y={height - 10}
                            textAnchor="middle"
                            className="trend-axis-label"
                          >
                            {pt.day.slice(5)}
                          </text>
                        )}
                      </g>
                    );
                  })}
                </svg>
              </div>
            </div>
          );
        }}
      </Load>
    </Panel>
  );
}

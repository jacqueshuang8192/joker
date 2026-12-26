import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Tabs } from "./controls";

const WINDOWS = { "7": "近 7 天", "14": "近 14 天", "30": "近 30 天", "90": "近 90 天" };
const CATEGORIES = { all: "全部分类", card: "房卡类", gold: "金币类", other: "其他/周边" };

function fmtNum(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return Number(v).toLocaleString("zh-CN");
}

function fmtPct(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return `${Number(v).toFixed(1)}%`;
}

/** 奖池每日报名速度轻量柱状趋势条（纯 SVG，无外部图表依赖）。 */
function PoolVelocityBar({ rows = [] }) {
  if (!rows.length) return null;
  const maxVal = Math.max(1, ...rows.map((r) => Number(r.signups) || 0));
  const shown = rows.slice(-30);
  const barW = Math.max(10, Math.floor(620 / Math.max(1, shown.length)) - 3);
  const svgW = Math.max(320, shown.length * (barW + 3) + 16);
  const svgH = 96;
  return (
    <div style={{ border: "1px solid var(--line)", borderRadius: 10, padding: 12, background: "var(--surface)", overflowX: "auto" }}>
      <div className="split-line" style={{ marginBottom: 6 }}>
        <strong style={{ fontSize: 13 }}>奖池每日报名节奏（近 {shown.length} 日，北京时间）</strong>
        <span className="op-note">峰值 {fmtNum(maxVal)} 人次/日</span>
      </div>
      <svg viewBox={`0 0 ${svgW} ${svgH}`} style={{ width: "100%", maxWidth: svgW, height: svgH, display: "block" }} role="img" aria-label="奖池每日报名趋势">
        {shown.map((r, i) => {
          const val = Number(r.signups) || 0;
          const h = Math.max(val > 0 ? 4 : 1, Math.round((val / maxVal) * 70));
          const x = 8 + i * (barW + 3);
          const y = 78 - h;
          return (
            <g key={r.day}>
              <title>{`${r.day}：报名 ${val} 人次（独立玩家 ${r.uniqueUids || 0} 人）`}</title>
              <rect x={x} y={y} width={barW} height={h} rx={2} fill={val > 0 ? "#2563eb" : "#cbd5e1"} />
              {(i === 0 || i === shown.length - 1 || i === Math.floor(shown.length / 2)) && (
                <text x={x + barW / 2} y={92} textAnchor="middle" fontSize="9.5" fill="currentColor">
                  {String(r.day).slice(5)}
                </text>
              )}
            </g>
          );
        })}
      </svg>
    </div>
  );
}

/**
 * 商城 SKU 转化、积分商城利用率与奖池活动参与洞察中心。
 * 严格按岗位权限裁剪：无 orders/ledger 权限时绝不展示充值 GMV、客单价或复购营收板块。
 */
export default function MallIntelligence({ identity }) {
  const canRevenuePerm = allowed(identity, "orders") || allowed(identity, "ledger");
  const [days, setDays] = useState("30");
  const [category, setCategory] = useState("all");
  const [section, setSection] = useState(() => (canRevenuePerm ? "recharge" : "points"));
  const [onlyZeroAlert, setOnlyZeroAlert] = useState(false);

  const effectiveSection = !canRevenuePerm && section === "recharge" ? "points" : section;
  const params = { days, category };
  const state = useLoad(query("workbench/mall/intelligence", params));

  function switchSection(next, nextZero = false) {
    setSection(next);
    setOnlyZeroAlert(nextZero);
  }

  function forceRefresh() {
    state.reload(false, query("workbench/mall/intelligence", { ...params, refresh: "true" }));
  }

  const sectionTabs = {
    ...(canRevenuePerm ? { recharge: "充值商城 SKU 转化" } : {}),
    points: "积分商城利用率",
    pools: "奖池活动参与",
  };

  return (
    <div className="op-stack">
      <Panel
        title="商城 SKU 转化与奖池活动洞察"
        hint="分析在售商品复购率、客单价、零销量/零兑换死货预警，以及奖池生命周期与跨奖池复参表现。"
        action={
          <div className="op-inline" style={{ flexWrap: "wrap" }}>
            <Tabs label="统计窗口" items={WINDOWS} value={days} onChange={setDays} />
            {canRevenuePerm && effectiveSection === "recharge" && (
              <Tabs label="商品分类" items={CATEGORIES} value={category} onChange={setCategory} />
            )}
            <a
              className="op-link"
              href={query("workbench/mall/intelligence.csv", { days, category, section: effectiveSection })}
              download
            >
              导出当前分区（CSV）
            </a>
            <Action onClick={forceRefresh}>刷新数据</Action>
          </div>
        }
      >
        <Load state={state}>
          {(data) => {
            const sum = data.summary || {};
            const rev = data.revenueSummary || null;
            const showRev = Boolean(data.canViewRevenue) && Boolean(rev);
            const rechargeRows = (data.rechargeSkus || []).filter((r) => !onlyZeroAlert || r.zeroSaleAlert);
            const pointsRows = (data.pointsSkus || []).filter((r) => !onlyZeroAlert || r.zeroRedemptionAlert);
            const poolRows = (data.awardPools || []).filter((r) => !onlyZeroAlert || r.zeroSignupAlert);

            const kpiItems = [
              ...(showRev
                ? [
                    {
                      key: "gmv",
                      label: `${WINDOWS[days]}商城 GMV`,
                      value: `¥${rev.totalGmv}`,
                      hint: `已付 ${fmtNum(rev.totalPaidOrders)} 笔 · 客单价 ¥${rev.overallAov}`,
                      tone: "good",
                      active: effectiveSection === "recharge",
                      onClick: () => switchSection("recharge", false),
                    },
                    {
                      key: "zeroSale",
                      label: "在售零销量充值 SKU",
                      value: `${fmtNum(rev.zeroSaleActiveSkus)} / ${fmtNum(rev.activeSkus)}`,
                      hint: `货架动销率 ${fmtPct(rev.skuUtilizationPct)}`,
                      tone: Number(rev.zeroSaleActiveSkus) > 0 ? "warn" : "good",
                      active: effectiveSection === "recharge" && onlyZeroAlert,
                      onClick: () => switchSection("recharge", !(effectiveSection === "recharge" && onlyZeroAlert)),
                    },
                  ]
                : []),
              {
                key: "pointsUtil",
                label: "积分商城动销率",
                value: fmtPct(sum.pointsCatalogUtilizationPct),
                hint: `兑换 ${fmtNum(sum.totalRedemptions)} 次 · 消耗 ${fmtNum(sum.totalPointsSpent)} 积分 · 待核销 ${fmtNum(sum.pendingExchanges)}`,
                tone: Number(sum.pointsZeroRedemptionSkus) > 0 ? "warn" : "info",
                active: effectiveSection === "points",
                onClick: () => switchSection("points", false),
              },
              {
                key: "pools",
                label: "进行中奖池 / 窗口报名",
                value: `${fmtNum(sum.livePools)} 场 / ${fmtNum(sum.windowPoolSignups)} 人次`,
                hint: `跨池复参率 ${fmtPct(sum.crossPoolRepeatPct)} · 零报名预警 ${fmtNum(sum.zeroSignupLivePools)}`,
                tone: Number(sum.zeroSignupLivePools) > 0 ? "warn" : "info",
                active: effectiveSection === "pools",
                onClick: () => switchSection("pools", false),
              },
            ];

            return (
              <div className="op-stack">
                <SummaryStrip label="商城与活动核心指标" items={kpiItems} />
                {sum.exchangeTruncated && (
                  <p className="op-note">
                    提示：积分兑换明细已达近 20,000 条主键尾窗上限，超长周期统计以最近 2 万笔兑换为口径。
                  </p>
                )}

                <div className="split-line">
                  <Tabs
                    label="洞察分区"
                    items={sectionTabs}
                    value={effectiveSection}
                    onChange={(v) => switchSection(v, false)}
                  />
                  <Action onClick={() => setOnlyZeroAlert((v) => !v)}>
                    {onlyZeroAlert ? "显示全部条目" : "仅看零转化/零报名预警"}
                  </Action>
                </div>

                {effectiveSection === "recharge" && showRev && (
                  <Table
                    title="充值商城 SKU 转化与复购矩阵"
                    rows={rechargeRows.map((r) => ({
                      ...r,
                      shelf_status: r.onShelf ? (r.zeroSaleAlert ? "在售·零销量" : "在售") : "已下架",
                      repeat_display: `${fmtNum(r.repeatBuyers)} / ${fmtNum(r.uniqueBuyers)} (${fmtPct(r.repeatRatePct)})`,
                      share_display: fmtPct(r.revenueSharePct),
                    }))}
                    columns={[
                      "goodsId",
                      "goodsName",
                      "categoryLabel",
                      "shelf_status",
                      "listPrice",
                      "paidOrders",
                      "paidGmv",
                      "share_display",
                      "aov",
                      "repeat_display",
                      "unitsSold",
                      "unitsPerYuan",
                    ]}
                    labels={{
                      goodsId: "商品ID",
                      goodsName: "商品名称",
                      categoryLabel: "分类",
                      shelf_status: "货架状态",
                      listPrice: "标价(元)",
                      paidOrders: "已付笔数",
                      paidGmv: "窗口GMV(元)",
                      share_display: "营收占比",
                      aov: "客单价(元)",
                      repeat_display: "复购/独立买家",
                      unitsSold: "发放单位",
                      unitsPerYuan: "元均单位",
                    }}
                    renderers={{
                      shelf_status: (v, r) =>
                        r.onShelf ? (
                          <Badge tone={r.zeroSaleAlert ? "warn" : "good"}>{v}</Badge>
                        ) : (
                          <Badge tone="muted">{v}</Badge>
                        ),
                    }}
                    empty={onlyZeroAlert ? "所有在售充值 SKU 在窗口内均有成交。" : "窗口内暂无充值商品记录。"}
                  />
                )}

                {effectiveSection === "points" && (
                  <Table
                    title="积分商城 SKU 利用率与复兑表现"
                    rows={pointsRows.map((r) => ({
                      ...r,
                      shelf_status: r.onShelf ? (r.zeroRedemptionAlert ? "在售·零兑换" : "在售") : "已下架",
                      repeat_display: `${fmtNum(r.repeatRedeemers)} / ${fmtNum(r.uniqueRedeemers)} (${fmtPct(r.repeatRatePct)})`,
                    }))}
                    columns={[
                      "goodsId",
                      "name",
                      "categoryLabel",
                      "shelf_status",
                      "pointPrice",
                      "redemptions",
                      "repeat_display",
                      "pointsSpent",
                      "pendingCount",
                    ]}
                    labels={{
                      goodsId: "商品ID",
                      name: "商品名称",
                      categoryLabel: "分类",
                      shelf_status: "上架状态",
                      pointPrice: "所需积分",
                      redemptions: "窗口兑换次数",
                      repeat_display: "复兑/独立人数",
                      pointsSpent: "消耗总积分",
                      pendingCount: "待核销积压",
                    }}
                    renderers={{
                      shelf_status: (v, r) =>
                        r.onShelf ? (
                          <Badge tone={r.zeroRedemptionAlert ? "warn" : "good"}>{v}</Badge>
                        ) : (
                          <Badge tone="muted">{v}</Badge>
                        ),
                    }}
                    empty={onlyZeroAlert ? "所有在售积分商品均有兑换记录。" : "暂无积分商城商品数据。"}
                  />
                )}

                {effectiveSection === "pools" && (
                  <div className="op-stack">
                    <PoolVelocityBar rows={data.dailyPoolVelocity || []} />
                    <Table
                      title="奖池生命周期与报名明细"
                      rows={poolRows.map((r) => ({
                        ...r,
                        lifecycle_display: r.zeroSignupAlert ? "进行中·零报名" : r.lifecycleLabel,
                      }))}
                      columns={[
                        "poolId",
                        "title",
                        "gameName",
                        "lifecycle_display",
                        "startsAt",
                        "endsAt",
                        "totalEntrants",
                        "windowEntrants",
                        "lastAppliedAt",
                      ]}
                      labels={{
                        poolId: "奖池ID",
                        title: "活动标题",
                        gameName: "关联游戏",
                        lifecycle_display: "生命周期",
                        startsAt: "开始时间",
                        endsAt: "结束时间",
                        totalEntrants: "累计报名",
                        windowEntrants: "窗口新增",
                        lastAppliedAt: "最近报名时间",
                      }}
                      renderers={{
                        lifecycle_display: (v, r) => (
                          <Badge
                            tone={
                              r.zeroSignupAlert
                                ? "warn"
                                : r.lifecycle === "live"
                                  ? "good"
                                  : r.lifecycle === "upcoming"
                                    ? "info"
                                    : "muted"
                            }
                          >
                            {v}
                          </Badge>
                        ),
                      }}
                      empty={onlyZeroAlert ? "所有进行中的奖池均有玩家报名。" : "暂无奖池活动记录。"}
                    />
                  </div>
                )}
              </div>
            );
          }}
        </Load>
      </Panel>
    </div>
  );
}

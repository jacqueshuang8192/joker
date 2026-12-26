import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { PlayerProfile } from "./PlayerProfile";

const WINDOWS = { "7": "近 7 天", "14": "近 14 天", "30": "近 30 天", "90": "近 90 天" };
const SUB_TABS = {
  daily: "每日筹码留存与返利走势",
  owners: "房主返利贡献 ROI 榜",
  unclaimed: "未领收益负债监控",
};

function fmtNum(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return Number(v).toLocaleString("zh-CN");
}

function fmtPct(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return `${Number(v).toFixed(1)}%`;
}

/** 轻量每日筹码买入 vs 兑回对比柱状图（纯 SVG）。 */
function ChipFlowChart({ rows = [] }) {
  if (!rows.length) return null;
  const shown = rows.slice(-30);
  const maxVal = Math.max(
    1,
    ...shown.map((r) => Math.max(Number(r.chipsBought) || 0, Number(r.chipsRedeemed) || 0)),
  );
  const groupW = Math.max(14, Math.floor(640 / Math.max(1, shown.length)));
  const barW = Math.max(4, Math.floor((groupW - 4) / 2));
  const svgW = Math.max(320, shown.length * groupW + 16);
  const svgH = 100;

  return (
    <div style={{ border: "1px solid var(--line)", borderRadius: 10, padding: 12, background: "var(--surface)", overflowX: "auto" }}>
      <div className="split-line" style={{ marginBottom: 6 }}>
        <strong style={{ fontSize: 13 }}>每日筹码买入（蓝）vs 兑回（橙）（近 {shown.length} 日，北京时间）</strong>
        <span className="op-note">单日峰值 {fmtNum(maxVal)} 筹码</span>
      </div>
      <svg viewBox={`0 0 ${svgW} ${svgH}`} style={{ width: "100%", maxWidth: svgW, height: svgH, display: "block" }} role="img" aria-label="每日筹码买入与兑回对比图">
        {shown.map((r, i) => {
          const buy = Number(r.chipsBought) || 0;
          const red = Number(r.chipsRedeemed) || 0;
          const hBuy = Math.max(buy > 0 ? 3 : 1, Math.round((buy / maxVal) * 72));
          const hRed = Math.max(red > 0 ? 3 : 1, Math.round((red / maxVal) * 72));
          const x = 8 + i * groupW;
          return (
            <g key={r.day}>
              <title>{`${r.day}：买入 ${fmtNum(buy)} · 兑回 ${fmtNum(red)} · 净留存 ${fmtNum(r.netRetainedChips)} · 返利 ${fmtNum(r.rebateGold)}`}</title>
              <rect x={x} y={80 - hBuy} width={barW} height={hBuy} rx={1.5} fill="#2563eb" />
              <rect x={x + barW + 1} y={80 - hRed} width={barW} height={hRed} rx={1.5} fill="#f59e0b" />
              {(i === 0 || i === shown.length - 1 || i === Math.floor(shown.length / 2)) && (
                <text x={x + barW} y={95} textAnchor="middle" fontSize="9.5" fill="currentColor">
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
 * 房主返利 ROI、筹码买入兑回留存与未领收益负债中心。
 * 严格限定 ledger 权限，绝不向 support 角色暴露任何返利或筹码数据。
 */
export default function RoomOwnerRebateCenter({
  identity,
  navigate,
  RoomLookup = null,
  Tickets = null,
  ClubOverview = null,
}) {
  const [days, setDays] = useState("30");
  const [section, setSection] = useState("daily");
  const [onlyAlert, setOnlyAlert] = useState(false);
  const [profileUid, setProfileUid] = useState(null);

  const state = useLoad(query("workbench/finance/rebate-yield", { days }));
  const canPlayers = allowed(identity, "players");
  const stableRoomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;

  function switchSection(next) {
    setSection(next);
    setOnlyAlert(false);
  }

  function forceRefresh() {
    state.reload(false, query("workbench/finance/rebate-yield", { days, refresh: "true" }));
  }

  return (
    <div className="op-stack">
      <Panel
        title="房主返利 ROI、筹码留存与未领收益负债"
        hint="追踪全局房主返利比例的实际生效成本、服务费净留存、每日筹码买入与兑回留存率，并持续监控全服未领取的房主返利负债与沉睡高额待领账号。"
        action={
          <div className="op-inline" style={{ flexWrap: "wrap" }}>
            <Tabs label="统计窗口" items={WINDOWS} value={days} onChange={setDays} />
            <a
              className="op-link"
              href={query("workbench/finance/rebate-yield.csv", { days, section })}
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
            const dailyRows = [...(data.daily || [])].reverse();
            const ownerRows = (data.owners || []).filter(
              (r) => !onlyAlert || Number(r.rebateVariance) !== 0 || Boolean(r.banned),
            );
            const unclaimedRows = (data.unclaimed || []).filter(
              (r) => !onlyAlert || Boolean(r.dormant) || Boolean(r.banned),
            );

            return (
              <div className="op-stack">
                <SummaryStrip
                  label="房主返利与筹码留存核心指标"
                  items={[
                    {
                      key: "policy",
                      label: "当前策略 / 实际返利比",
                      value: `${sum.policyRatePercent ?? 0}% / ${fmtPct(sum.effectiveRebateRatePct)}`,
                      hint: `返利撬动倍数 ${sum.rebateChipRoiMultiple ?? 0}x · 返利单占比 ${fmtPct(sum.rebateCoveragePct)}`,
                      tone: "info",
                      active: section === "owners",
                      onClick: () => switchSection("owners"),
                    },
                    {
                      key: "netFee",
                      label: `${WINDOWS[days]}平台净服务费`,
                      value: fmtNum(sum.platformNetFeeGold),
                      hint: `总服务费 ${fmtNum(sum.totalFeeGold)} − 房主返利 ${fmtNum(sum.totalRebateGold)}`,
                      tone: Number(sum.rebateVarianceGold) !== 0 ? "warn" : "good",
                      active: section === "daily",
                      onClick: () => switchSection("daily"),
                    },
                    {
                      key: "retention",
                      label: "筹码净留存率",
                      value: fmtPct(sum.chipRetentionPct),
                      hint: `买入 ${fmtNum(sum.totalChipsBought)} · 兑回 ${fmtNum(sum.totalChipsRedeemed)} · 净留存 ${fmtNum(sum.netRetainedChips)}`,
                      tone: Number(sum.chipRetentionPct) < 0 ? "warn" : "good",
                      active: section === "daily",
                      onClick: () => switchSection("daily"),
                    },
                    {
                      key: "liability",
                      label: "全服未领返利负债(金币)",
                      value: fmtNum(sum.totalUnclaimedGold),
                      hint: `${fmtNum(sum.unclaimedOwnerCount)} 位房主待领 · 沉睡(≥30d) ${fmtNum(sum.dormantLiabilityOwners)} · 窗口已提 ${fmtNum(sum.windowClaimedGold)}`,
                      tone: Number(sum.highLiabilityOwners) > 0 || Number(sum.dormantLiabilityOwners) > 0 ? "warn" : "info",
                      active: section === "unclaimed",
                      onClick: () => switchSection("unclaimed"),
                    },
                  ]}
                />

                <div className="split-line">
                  <Tabs
                    label="分析维度"
                    items={SUB_TABS}
                    badges={{
                      owners: Number(sum.rebateVarianceOwners || 0),
                      unclaimed: Number(sum.dormantLiabilityOwners || 0),
                    }}
                    badgeTones={{
                      owners: Number(sum.rebateVarianceOwners || 0) > 0 ? "warn" : "muted",
                      unclaimed: Number(sum.dormantLiabilityOwners || 0) > 0 ? "warn" : "muted",
                    }}
                    value={section}
                    onChange={switchSection}
                  />
                  {section !== "daily" && (
                    <Action onClick={() => setOnlyAlert((v) => !v)}>
                      {onlyAlert ? "显示全部" : section === "owners" ? "仅看差额/封禁房主" : "仅看沉睡/封禁负债"}
                    </Action>
                  )}
                </div>

                {section === "daily" && (
                  <div className="op-stack">
                    <ChipFlowChart rows={data.daily || []} />
                    <Table
                      title={`每日筹码买兑与返利明细（${sum.fromDay || ""} ~ ${sum.untilDay || ""}）`}
                      rows={dailyRows}
                      columns={[
                        "day",
                        "purchaseCount",
                        "uniqueBuyers",
                        "chipsBought",
                        "chipsRedeemed",
                        "netRetainedChips",
                        "chipRetentionPct",
                        "feeGold",
                        "rebateGold",
                        "platformNetFeeGold",
                        "claimedGold",
                      ]}
                      labels={{
                        day: "营业日",
                        purchaseCount: "买码笔数",
                        uniqueBuyers: "买码人数",
                        chipsBought: "买入筹码",
                        chipsRedeemed: "兑回筹码",
                        netRetainedChips: "净留存筹码",
                        chipRetentionPct: "留存率",
                        feeGold: "服务费",
                        rebateGold: "房主返利",
                        platformNetFeeGold: "平台净费",
                        claimedGold: "房主提取",
                      }}
                      renderers={{
                        chipRetentionPct: (v) => (
                          <Badge tone={Number(v) < 0 ? "warn" : "good"}>{fmtPct(v)}</Badge>
                        ),
                      }}
                      empty="窗口内暂无筹码买兑或返利记录。"
                    />
                  </div>
                )}

                {section === "owners" && (
                  <Table
                    title="窗口内返利贡献 Top 房主（含预期偏差与提取比对）"
                    rows={ownerRows}
                    columns={[
                      "ownerUid",
                      "nickName",
                      "banned",
                      "roomCount",
                      "uniqueBuyers",
                      "chipsBought",
                      "feeGold",
                      "rebateGold",
                      "rebateVariance",
                      "effectiveRatePct",
                      "claimedInWindow",
                      "unclaimedBalance",
                      "lastRebateAt",
                    ]}
                    labels={{
                      ownerUid: "房主UID",
                      nickName: "昵称",
                      banned: "状态",
                      roomCount: "活跃房数",
                      uniqueBuyers: "消费人数",
                      chipsBought: "带动买码",
                      feeGold: "服务费",
                      rebateGold: "实发返利",
                      rebateVariance: "实发-预期",
                      effectiveRatePct: "实发返利比",
                      claimedInWindow: "窗口已提",
                      unclaimedBalance: "当前待领",
                      lastRebateAt: "最近返利时间",
                    }}
                    renderers={{
                      banned: (v) => (
                        <Badge tone={v ? "bad" : "good"}>{v ? "已封禁" : "正常"}</Badge>
                      ),
                      rebateVariance: (v) =>
                        Number(v) === 0 ? (
                          "0"
                        ) : (
                          <Badge tone="warn">{Number(v) > 0 ? `+${fmtNum(v)}` : fmtNum(v)}</Badge>
                        ),
                      effectiveRatePct: (v) => fmtPct(v),
                    }}
                    action={
                      canPlayers
                        ? (r) => (
                            <Action onClick={() => setProfileUid(String(r.ownerUid))}>玩家档案</Action>
                          )
                        : undefined
                    }
                    empty={onlyAlert ? "未发现存在返利差额或已封禁的活跃房主。" : "窗口内暂无房主返利产生。"}
                  />
                )}

                {section === "unclaimed" && (
                  <Table
                    title="全服未领取返利负债 Top 房主监控"
                    rows={unclaimedRows}
                    columns={[
                      "uid",
                      "nickName",
                      "banned",
                      "unclaimedGold",
                      "lifetimeRebateGold",
                      "claimRatePct",
                      "lastLogin",
                      "inactiveDays",
                      "dormant",
                    ]}
                    labels={{
                      uid: "房主UID",
                      nickName: "昵称",
                      banned: "账号状态",
                      unclaimedGold: "待领余额(金币)",
                      lifetimeRebateGold: "历史累计返利",
                      claimRatePct: "历史领取率",
                      lastLogin: "最近登录",
                      inactiveDays: "未登录天数",
                      dormant: "沉睡判定",
                    }}
                    renderers={{
                      banned: (v) => (
                        <Badge tone={v ? "bad" : "good"}>{v ? "已封禁" : "正常"}</Badge>
                      ),
                      claimRatePct: (v) => fmtPct(v),
                      dormant: (v) => (
                        <Badge tone={v ? "warn" : "good"}>{v ? "沉睡(≥30d)" : "活跃"}</Badge>
                      ),
                    }}
                    action={
                      canPlayers
                        ? (r) => (
                            <Action onClick={() => setProfileUid(String(r.uid))}>玩家档案</Action>
                          )
                        : undefined
                    }
                    empty={onlyAlert ? "暂无沉睡或已封禁的高额待领负债账号。" : "当前全服无未领取房主返利余额。"}
                  />
                )}
              </div>
            );
          }}
        </Load>
      </Panel>

      {profileUid && canPlayers && (
        <Dialog wide title={"玩家服务档案 · UID " + profileUid} onClose={() => setProfileUid(null)}>
          <PlayerProfile
            uid={profileUid}
            identity={identity}
            RoomLookup={stableRoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
            navigate={navigate}
          />
        </Dialog>
      )}
    </div>
  );
}

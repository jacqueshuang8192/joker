import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { PlayerProfile } from "./PlayerProfile";

const WINDOWS = { "14": "近 14 天", "30": "近 30 天", "60": "近 60 天", "90": "近 90 天" };
const ORIGINS = { all: "全部来源", agent: "代理渠道", invite: "裂变邀请", organic: "自然流量" };
const SUB_TABS = {
  icebreakerSkus: "首充破冰 SKU 效能",
  upgradeMatrix: "价位阶梯跃迁矩阵",
  latencyBuckets: "注册至首充周期",
  repurchaseBuckets: "首二单复购间隔",
  topUpgraders: "高潜阶梯升级玩家",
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
 * 玩家首充破冰转化路径、复购周期与商品阶梯升级洞察。
 * 严格限定 orders/ledger 权限，support 严禁触碰。
 */
export default function FirstPayLifecycle({
  identity,
  navigate = null,
  RoomLookup = null,
  Tickets = null,
  ClubOverview = null,
}) {
  const [days, setDays] = useState("30");
  const [origin, setOrigin] = useState("all");
  const [section, setSection] = useState("icebreakerSkus");
  const [profileUid, setProfileUid] = useState(null);

  const params = { days, origin };
  const state = useLoad(query("workbench/finance/first-pay-lifecycle", params));
  const canPlayers = allowed(identity, "players");
  const stableRoomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;

  function forceRefresh() {
    state.reload(false, query("workbench/finance/first-pay-lifecycle", { ...params, refresh: "true" }));
  }

  return (
    <div className="op-stack">
      <Panel
        title="玩家首充破冰转化路径、复购周期与商品阶梯升级"
        hint="基于窗口付费玩家全生命周期历史已付订单精准还原真实终身首单，透视各档破冰商品的复购率、LTV 放大倍数与从低档向高档价位的阶梯跃迁。"
        action={
          <div className="op-inline" style={{ flexWrap: "wrap" }}>
            <Tabs label="统计窗口" items={WINDOWS} value={days} onChange={setDays} />
            <Tabs label="获客来源" items={ORIGINS} value={origin} onChange={setOrigin} />
            <a
              className="op-link"
              href={query("workbench/finance/first-pay-lifecycle.csv", { ...params, section })}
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
            const skuRows = data.icebreakerSkus || [];
            const matrixRows = data.upgradeMatrix || [];
            const latencyRows = data.latencyBuckets || [];
            const repurchaseRows = data.repurchaseBuckets || [];
            const upgraderRows = data.topUpgraders || [];

            return (
              <div className="op-stack">
                <SummaryStrip
                  label="首充破冰与阶梯升级核心指标"
                  items={[
                    {
                      key: "firstPayers",
                      label: "窗口新破冰首充人数",
                      value: `${fmtNum(sum.newFirstPayers)} 人`,
                      hint: `同窗老客复购 ${fmtNum(sum.returningPayersInWindow)} 人 · 均首单 ¥${sum.avgFirstYuan || "0.00"}`,
                      tone: "info",
                      active: section === "icebreakerSkus",
                      onClick: () => setSection("icebreakerSkus"),
                    },
                    {
                      key: "sameDay",
                      label: "注册24h内破冰率 / 中位耗时",
                      value: `${fmtPct(sum.sameDayFirstPayPct)} / ${sum.medianLatencyHours == null ? "—" : `${sum.medianLatencyHours}h`}`,
                      hint: `覆盖窗口 ${sum.fromDay || ""} ~ ${sum.untilDay || ""}${sum.buyerSampleTruncated ? "（3千买家前沿）" : ""}`,
                      tone: "good",
                      active: section === "latencyBuckets",
                      onClick: () => setSection("latencyBuckets"),
                    },
                    {
                      key: "repurchase",
                      label: "首充后复购率 / 中位间隔",
                      value: `${fmtPct(sum.repurchaseRatePct)} / ${sum.medianRepurchaseDays == null ? "—" : `${sum.medianRepurchaseDays}天`}`,
                      hint: `已产生二单 ${fmtNum(sum.repeatAfterFirst)} 人 · 人均累计 LTV ¥${sum.avgLifetimeYuan || "0.00"}`,
                      tone: Number(sum.repurchaseRatePct) >= 35 ? "good" : "warn",
                      active: section === "repurchaseBuckets",
                      onClick: () => setSection("repurchaseBuckets"),
                    },
                    {
                      key: "stepUp",
                      label: "价位阶梯向上升级率",
                      value: fmtPct(sum.stepUpRatePct),
                      hint: `向上升级 ${fmtNum(sum.stepUpPayers)} 人（占复购人数）`,
                      tone: Number(sum.stepUpRatePct) >= 25 ? "good" : "info",
                      active: section === "upgradeMatrix",
                      onClick: () => setSection("upgradeMatrix"),
                    },
                  ]}
                />

                <Tabs
                  label="首充分析维度"
                  items={SUB_TABS}
                  badges={{
                    icebreakerSkus: skuRows.length,
                    topUpgraders: upgraderRows.length,
                  }}
                  badgeTones={{ icebreakerSkus: "muted", topUpgraders: "muted" }}
                  value={section}
                  onChange={setSection}
                />

                {section === "icebreakerSkus" && (
                  <Table
                    title="破冰首单商品（SKU）转化质量与 LTV 放大倍数"
                    rows={skuRows}
                    columns={[
                      "goodsId",
                      "goodsName",
                      "categoryLabel",
                      "firstBuyers",
                      "firstBuyerSharePct",
                      "repeatBuyers",
                      "repurchaseRatePct",
                      "upgradedBuyers",
                      "upgradeRatePct",
                      "avgFirstYuan",
                      "avgLtvYuan",
                      "ltvMultiple",
                    ]}
                    labels={{
                      goodsId: "商品ID",
                      goodsName: "破冰商品",
                      categoryLabel: "分类",
                      firstBuyers: "首充人数",
                      firstBuyerSharePct: "首充占比",
                      repeatBuyers: "复购人数",
                      repurchaseRatePct: "复购率",
                      upgradedBuyers: "升档人数",
                      upgradeRatePct: "升档率",
                      avgFirstYuan: "首单均价(元)",
                      avgLtvYuan: "人均LTV(元)",
                      ltvMultiple: "LTV倍数",
                    }}
                    renderers={{
                      firstBuyerSharePct: (v) => fmtPct(v),
                      repurchaseRatePct: (v) => fmtPct(v),
                      upgradeRatePct: (v) => fmtPct(v),
                      ltvMultiple: (v) => (
                        <Badge tone={Number(v) >= 2.5 ? "good" : Number(v) >= 1.5 ? "info" : "muted"}>
                          {Number(v || 0).toFixed(2)}x
                        </Badge>
                      ),
                    }}
                    empty="当前筛选窗口内暂无新首充破冰订单。"
                  />
                )}

                {section === "upgradeMatrix" && (
                  <Table
                    title="5 档首单价位 → 后续最高单笔价位跃迁矩阵"
                    rows={matrixRows}
                    columns={[
                      "firstTier",
                      "firstBuyers",
                      "repeatBuyers",
                      "toT1",
                      "toT2",
                      "toT3",
                      "toT4",
                      "toT5",
                      "stepUpCount",
                      "stepUpRatePct",
                      "stepDownCount",
                    ]}
                    labels={{
                      firstTier: "首单价位档",
                      firstBuyers: "首充人数",
                      repeatBuyers: "复购人数",
                      toT1: "最高T1",
                      toT2: "最高T2",
                      toT3: "最高T3",
                      toT4: "最高T4",
                      toT5: "最高T5",
                      stepUpCount: "向上升级",
                      stepUpRatePct: "升级率",
                      stepDownCount: "降档人数",
                    }}
                    renderers={{
                      stepUpRatePct: (v) => fmtPct(v),
                    }}
                  />
                )}

                {section === "latencyBuckets" && (
                  <Table
                    title="注册至首次付费（破冰延迟）分布与后续复购率"
                    rows={latencyRows}
                    columns={["label", "buyers", "sharePct", "avgFirstYuan", "repeatBuyers", "repurchaseRatePct"]}
                    labels={{
                      label: "破冰延迟区间",
                      buyers: "首充人数",
                      sharePct: "占比",
                      avgFirstYuan: "首单均价(元)",
                      repeatBuyers: "后续复购人数",
                      repurchaseRatePct: "复购率",
                    }}
                    renderers={{
                      sharePct: (v) => fmtPct(v),
                      repurchaseRatePct: (v) => fmtPct(v),
                    }}
                  />
                )}

                {section === "repurchaseBuckets" && (
                  <Table
                    title="首单至二单复购间隔分布与客单跃迁"
                    rows={repurchaseRows}
                    columns={[
                      "label",
                      "buyers",
                      "sharePct",
                      "avgFirstYuan",
                      "avgSecondYuan",
                      "upgradedBuyers",
                      "upgradeRatePct",
                    ]}
                    labels={{
                      label: "首二单复购间隔",
                      buyers: "复购人数",
                      sharePct: "占比",
                      avgFirstYuan: "首单均价(元)",
                      avgSecondYuan: "二单均价(元)",
                      upgradedBuyers: "升档人数",
                      upgradeRatePct: "升档率",
                    }}
                    renderers={{
                      sharePct: (v) => fmtPct(v),
                      upgradeRatePct: (v) => fmtPct(v),
                    }}
                  />
                )}

                {section === "topUpgraders" && (
                  <Table
                    title="小单破冰后显著阶梯升级的高潜玩家（Top 100）"
                    rows={upgraderRows}
                    columns={[
                      "uid",
                      "nickName",
                      "originLabel",
                      "firstSkuName",
                      "firstYuan",
                      "maxSubsequentYuan",
                      "orderCount",
                      "lifetimeYuan",
                      "stepMultiple",
                      "firstPayAt",
                      "secondPayDays",
                    ]}
                    labels={{
                      uid: "玩家UID",
                      nickName: "昵称",
                      originLabel: "获客来源",
                      firstSkuName: "破冰商品",
                      firstYuan: "首单(元)",
                      maxSubsequentYuan: "后续最高单(元)",
                      orderCount: "累计单数",
                      lifetimeYuan: "累计LTV(元)",
                      stepMultiple: "跃迁倍数",
                      firstPayAt: "首充时间",
                      secondPayDays: "二单间隔(天)",
                    }}
                    renderers={{
                      stepMultiple: (v) => <Badge tone="good">{Number(v || 0).toFixed(2)}x</Badge>,
                      secondPayDays: (v) => (v == null ? "—" : `${v}天`),
                    }}
                    action={
                      canPlayers
                        ? (r) => (
                            <Action onClick={() => setProfileUid(String(r.uid))}>玩家档案</Action>
                          )
                        : undefined
                    }
                    empty="窗口内暂无发生客单金额跃迁的复购玩家。"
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

import React, { useState } from "react";
import { Action, Badge, CopyButton, Field, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { PlayerProfile } from "./PlayerProfile";
import { channels } from "./Finance";
import { query } from "./api";

const DAYS_OPTIONS = { "1": "今日 24h", "7": "近 7 日", "14": "近 14 日", "30": "近 30 日" };
const SECTION_TABS = {
  channels: "渠道成功率与24h时段",
  products: "商品转化漏斗",
  stale: "疑似掉单诊断",
  payers: "重复未付玩家",
};
const CATEGORY_LABELS = { "0": "房卡套餐", "1": "金币（原钻石）", "3": "代理礼包", unknown: "未标记类别" };
const HEALTH_META = {
  healthy: { label: "健康", tone: "good" },
  degraded: { label: "转化偏低", tone: "warn" },
  critical: { label: "全零到账告警", tone: "bad" },
};

/** 支付转化漏斗、渠道成功率与疑似掉单诊断看板（严格限定 orders/ledger 权限，support 不可访问）。 */
export default function PaymentFunnel({
  identity,
  navigate,
  RoomLookup,
  Tickets,
  ClubOverview,
}) {
  const [days, setDays] = useState("7");
  const [channel, setChannel] = useState("");
  const [staleMinutes, setStaleMinutes] = useState("15");
  const [excludeManual, setExcludeManual] = useState(true);
  const [section, setSection] = useState("channels");
  const [profileUid, setProfileUid] = useState(null);

  const resource = useLoad(
    query("workbench/finance/payment-funnel", {
      days,
      channel: channel || undefined,
      excludeManual,
      staleMinutes,
    }),
  );

  const canViewPlayers = allowed(identity, "players");
  const canOrders = allowed(identity, "orders");
  const canTickets = allowed(identity, "tickets");
  const roomLookup = RoomLookup && allowed(identity, "rooms") ? RoomLookup : undefined;

  return (
    <Panel
      title="支付转化漏斗、渠道成功率与掉单诊断"
      hint="按北京时间窗口统计下单到支付到账的真实转化漏斗、渠道平均回调耗时、疑似超时掉单与重复未付玩家，支持快速定位异常支付通道。"
      action={
        <div className="op-inline">
          <a
            className="op-link"
            href={query("workbench/finance/payment-funnel.csv", {
              days,
              channel: channel || undefined,
              excludeManual,
              staleMinutes,
              section,
            })}
            download
          >
            导出当前诊断（CSV）
          </a>
          <Action onClick={resource.reload}>刷新</Action>
        </div>
      }
    >
      <div className="op-subbar">
        <Tabs label="统计周期" items={DAYS_OPTIONS} value={days} onChange={setDays} />
        <div className="op-filter">
          <Field label="支付渠道">
            <select value={channel} onChange={(e) => setChannel(e.target.value)}>
              <option value="">全部渠道</option>
              {Object.entries(channels).map(([k, v]) => (
                <option key={k} value={k}>
                  {v}
                </option>
              ))}
              <option value="unassigned">未归属渠道</option>
            </select>
          </Field>
          <Field label="掉单阈值">
            <select value={staleMinutes} onChange={(e) => setStaleMinutes(e.target.value)}>
              <option value="15">超过 15 分钟</option>
              <option value="30">超过 30 分钟</option>
              <option value="60">超过 60 分钟</option>
            </select>
          </Field>
          <label className="op-inline" style={{ fontSize: 13, cursor: "pointer", alignSelf: "flex-end", paddingBottom: 6 }}>
            <input
              type="checkbox"
              checked={excludeManual}
              onChange={(e) => setExcludeManual(e.target.checked)}
            />
            排除后台手工单
          </label>
        </div>
      </div>

      <Load state={resource}>
        {(data) => {
          const sum = data.summary || {};
          const byChannel = data.byChannel || [];
          const byProduct = data.byProduct || [];
          const byHour = data.byHour || [];
          const stalePending = data.stalePending || [];
          const repeatFailed = data.repeatFailedPayers || [];
          const maxHrTotal = Math.max(1, ...byHour.map((h) => Number(h.totalOrders) || 0));

          return (
            <div className="op-stack">
              <SummaryStrip
                label="支付漏斗核心指标"
                items={[
                  {
                    key: "conv",
                    label: "订单支付转化率",
                    value: `${Number(sum.conversionRatePct || 0).toFixed(1)}%`,
                    hint: `已付 ${Number(sum.paidOrders || 0)} / 总下单 ${Number(sum.totalOrders || 0)} 笔`,
                    tone: Number(sum.conversionRatePct || 0) >= 60 ? "good" : Number(sum.totalOrders || 0) > 0 ? "warn" : "muted",
                  },
                  {
                    key: "payerConv",
                    label: "付费人转化率",
                    value: `${Number(sum.payerConversionRatePct || 0).toFixed(1)}%`,
                    hint: `成功 ${Number(sum.paidPayers || 0)} / 尝试 ${Number(sum.attemptPayers || 0)} 人`,
                    tone: "info",
                  },
                  {
                    key: "amount",
                    label: "已付实收 / 未付流失",
                    value: `¥ ${Number(sum.paidAmount || 0).toLocaleString("zh-CN", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`,
                    hint: `未付 ¥${Number(sum.unpaidAmount || 0).toLocaleString("zh-CN", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`,
                    tone: "good",
                  },
                  {
                    key: "cb",
                    label: "平均回调耗时",
                    value: sum.avgCallbackSec != null ? `${Number(sum.avgCallbackSec).toFixed(1)} 秒` : "—",
                    hint: `${data.from} 至 ${data.to}`,
                    tone: "muted",
                  },
                  {
                    key: "stale",
                    label: `超 ${staleMinutes} 分钟未付疑似掉单`,
                    value: Number(sum.stalePendingOrders || 0),
                    hint: "点击查看疑似掉单列表",
                    tone: Number(sum.stalePendingOrders || 0) > 0 ? "bad" : "good",
                    active: section === "stale",
                    onClick: () => setSection("stale"),
                  },
                ]}
              />

              <Tabs label="诊断视角" items={SECTION_TABS} value={section} onChange={setSection} />

              {section === "channels" && (
                <div className="op-stack">
                  <Table
                    title="支付渠道成功率与回调耗时"
                    rows={byChannel.map((r) => ({
                      ...r,
                      channelLabel: r.channel === "unassigned" ? "未归属渠道" : (channels[r.channel] || r.channel),
                      rateText: `${Number(r.conversionRatePct || 0).toFixed(1)}%`,
                      cbText: r.avgCallbackSec != null ? `${Number(r.avgCallbackSec).toFixed(1)}s` : "—",
                    }))}
                    columns={[
                      "channelLabel",
                      "health",
                      "totalOrders",
                      "paidOrders",
                      "unpaidOrders",
                      "rateText",
                      "paidAmount",
                      "unpaidAmount",
                      "cbText",
                    ]}
                    labels={{
                      channelLabel: "支付渠道",
                      health: "通道健康",
                      totalOrders: "总下单",
                      paidOrders: "已付",
                      unpaidOrders: "未付",
                      rateText: "成功率",
                      paidAmount: "实收（元）",
                      unpaidAmount: "未付（元）",
                      cbText: "平均回调",
                    }}
                    renderers={{
                      health: (v) => {
                        const meta = HEALTH_META[v] || HEALTH_META.healthy;
                        return <Badge tone={meta.tone}>{meta.label}</Badge>;
                      },
                    }}
                    empty="统计窗口内暂无渠道下单数据。"
                  />

                  <div className="trend-chart-stage">
                    <div className="trend-readout">
                      <strong>24 小时下单与支付分布（北京时间）</strong>
                      <small>深绿=已付订单 · 浅灰=未付订单</small>
                    </div>
                    <svg className="trend-svg" viewBox="0 0 760 170" role="img" aria-label="24小时支付转化分布">
                      {byHour.map((h, i) => {
                        const padL = 24;
                        const step = (760 - 48) / 24;
                        const barW = Math.max(8, step * 0.62);
                        const x = padL + i * step + (step - barW) / 2;
                        const plotH = 120;
                        const totH = Math.max(h.totalOrders > 0 ? 4 : 1, (Number(h.totalOrders || 0) / maxHrTotal) * plotH);
                        const paidH = h.totalOrders > 0 ? (Number(h.paidOrders || 0) / maxHrTotal) * plotH : 0;
                        return (
                          <g key={h.hour}>
                            <title>{`${h.label}：总下单 ${h.totalOrders} 笔，已付 ${h.paidOrders} 笔（${h.conversionRatePct}%），实收 ¥${h.paidAmount}`}</title>
                            <rect x={x} y={14 + plotH - totH} width={barW} height={totH} rx="2" fill="var(--line)" />
                            {paidH > 0 && (
                              <rect x={x} y={14 + plotH - paidH} width={barW} height={Math.max(3, paidH)} rx="2" fill="#1f5f46" />
                            )}
                            {i % 3 === 0 && (
                              <text x={x + barW / 2} y={154} textAnchor="middle" className="trend-axis-label">
                                {String(h.hour).padStart(2, "0")}
                              </text>
                            )}
                          </g>
                        );
                      })}
                    </svg>
                  </div>
                </div>
              )}

              {section === "products" && (
                <Table
                  title="商品 SKU 支付转化漏斗"
                  rows={byProduct.map((r) => ({
                    ...r,
                    categoryLabel: CATEGORY_LABELS[String(r.categoryType)] || String(r.categoryType),
                    rateText: `${Number(r.conversionRatePct || 0).toFixed(1)}%`,
                  }))}
                  columns={[
                    "goodsId",
                    "goodsName",
                    "categoryLabel",
                    "unitPrice",
                    "totalOrders",
                    "paidOrders",
                    "unpaidOrders",
                    "rateText",
                    "paidAmount",
                    "unpaidAmount",
                  ]}
                  labels={{
                    goodsId: "商品 ID",
                    goodsName: "商品名称",
                    categoryLabel: "类别",
                    unitPrice: "单价（元）",
                    totalOrders: "总下单",
                    paidOrders: "已付",
                    unpaidOrders: "未付",
                    rateText: "转化率",
                    paidAmount: "实收（元）",
                    unpaidAmount: "未付（元）",
                  }}
                  empty="统计窗口内暂无商品下单数据。"
                />
              )}

              {section === "stale" && (
                <Table
                  title={`疑似超时掉单列表（已超过 ${staleMinutes} 分钟未到账，最新 50 笔）`}
                  rows={stalePending.map((r) => ({
                    ...r,
                    channelLabel: r.channel === "unassigned" ? "未归属渠道" : (channels[r.channel] || r.channel),
                  }))}
                  columns={[
                    "orderId",
                    "orderNo",
                    "uid",
                    "goodsName",
                    "price",
                    "channelLabel",
                    "createdAt",
                    "pendingMinutes",
                  ]}
                  labels={{
                    orderId: "订单 ID",
                    orderNo: "商户单号",
                    uid: "玩家",
                    goodsName: "商品",
                    price: "金额（元）",
                    channelLabel: "渠道",
                    createdAt: "下单时间",
                    pendingMinutes: "已等待",
                  }}
                  renderers={{
                    orderNo: (val) =>
                      val ? (
                        <span className="op-inline">
                          <code className="fulfill-code">{val}</code>
                          <CopyButton compact text={String(val)} label="复制单号" />
                        </span>
                      ) : (
                        <span className="record-null">—</span>
                      ),
                    uid: (v, r) =>
                      v && canViewPlayers ? (
                        <Action onClick={() => setProfileUid(String(v))}>
                          {r.nickName ? `${r.nickName}(${v})` : v}
                        </Action>
                      ) : (
                        r.nickName || v || "—"
                      ),
                    pendingMinutes: (v) => (
                      <Badge tone={Number(v) >= 60 ? "bad" : "warn"}>{Number(v || 0)} 分钟</Badge>
                    ),
                  }}
                  action={
                    navigate &&
                    (canOrders ||
                      (canTickets && stalePending.some((r) => Boolean(r.openCaseId))))
                      ? (r) =>
                          canOrders || (canTickets && r.openCaseId) ? (
                            <div className="op-inline">
                              {canOrders && (
                                <Action
                                  onClick={() =>
                                    navigate("orders", {
                                      status: "pending",
                                      key: r.orderNo || String(r.orderId),
                                    })
                                  }
                                >
                                  核查订单
                                </Action>
                              )}
                              {canTickets && r.openCaseId && (
                                <Action
                                  onClick={() =>
                                    navigate("tickets", {
                                      tab: "cases",
                                      caseId: r.openCaseId,
                                    })
                                  }
                                >
                                  关联工单 #{r.openCaseId}
                                </Action>
                              )}
                            </div>
                          ) : null
                      : undefined
                  }
                  empty="当前窗口内无超时未付疑似掉单。"
                />
              )}

              {section === "payers" && (
                <Table
                  title="重复未付玩家（区间未付 ≥ 2 笔，优先排查支付受阻高意向玩家）"
                  rows={repeatFailed}
                  columns={[
                    "uid",
                    "zeroPaid",
                    "totalOrders",
                    "unpaidOrders",
                    "paidOrders",
                    "unpaidAmount",
                    "paidAmount",
                    "channelsTried",
                    "lastAttemptAt",
                  ]}
                  labels={{
                    uid: "玩家",
                    zeroPaid: "受阻特征",
                    totalOrders: "总下单",
                    unpaidOrders: "未付笔数",
                    paidOrders: "已付笔数",
                    unpaidAmount: "未付金额（元）",
                    paidAmount: "已付金额（元）",
                    channelsTried: "尝试渠道",
                    lastAttemptAt: "最近下单",
                  }}
                  renderers={{
                    uid: (v, r) =>
                      v && canViewPlayers ? (
                        <Action onClick={() => setProfileUid(String(v))}>
                          {r.nickName ? `${r.nickName}(${v})` : v}
                        </Action>
                      ) : (
                        r.nickName || v || "—"
                      ),
                    zeroPaid: (v) => (
                      <Badge tone={v ? "bad" : "warn"}>{v ? "全程未付" : "部分成功"}</Badge>
                    ),
                  }}
                  action={
                    canOrders && navigate
                      ? (r) => (
                          <Action
                            onClick={() =>
                              navigate("orders", { status: "pending", key: String(r.uid) })
                            }
                          >
                            查其未付单
                          </Action>
                        )
                      : undefined
                  }
                  empty="当前窗口内无重复未付玩家。"
                />
              )}
            </div>
          );
        }}
      </Load>

      {profileUid && canViewPlayers && (
        <Dialog wide title={"玩家服务档案 · UID " + profileUid} onClose={() => setProfileUid(null)}>
          <PlayerProfile
            uid={profileUid}
            identity={identity}
            RoomLookup={roomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
            navigate={navigate}
          />
        </Dialog>
      )}
    </Panel>
  );
}

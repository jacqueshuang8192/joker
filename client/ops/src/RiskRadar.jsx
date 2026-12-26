import React, { useEffect, useMemo, useRef, useState } from "react";
import { Action, Badge, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { query } from "./api";
import { ClubOverview, RoomLookup, Tickets } from "./ServiceDesk";
import { PlayerProfile } from "./PlayerProfile";

const WINDOWS = { "24": "近 24 小时", "72": "近 72 小时", "168": "近 7 天" };

const SECTION_META = {
  chipArbitrage: {
    label: "筹码高频兑回",
    empty: "当前窗口内未发现异常筹码高频或大额兑回行为。",
    columns: [
      "severity",
      "uid",
      "nick_name",
      "redeem_count",
      "total_redeemed_chips",
      "total_gold_credited",
      "total_bought_chips",
      "window_rebate_gold",
      "last_redeem_at",
    ],
    labels: {
      severity: "风险级别",
      uid: "玩家 UID",
      nick_name: "昵称",
      redeem_count: "兑回次数",
      total_redeemed_chips: "累计兑回筹码",
      total_gold_credited: "入账金币",
      total_bought_chips: "历史购码总量",
      window_rebate_gold: "窗口触发返利",
      last_redeem_at: "最近兑回时间",
    },
  },
  rebatePairs: {
    label: "房主返利对倒",
    empty: "当前窗口内未发现异常集中的房主返利对倒组合。",
    columns: [
      "severity",
      "owner_uid",
      "owner_nick",
      "buyer_uid",
      "buyer_nick",
      "rebate_orders",
      "total_chips",
      "total_rebate_gold",
      "last_rebate_at",
    ],
    labels: {
      severity: "风险级别",
      owner_uid: "获利房主 UID",
      owner_nick: "房主昵称",
      buyer_uid: "买码玩家 UID",
      buyer_nick: "买码昵称",
      rebate_orders: "返利笔数",
      total_chips: "买码总额",
      total_rebate_gold: "累计返利金币",
      last_rebate_at: "最近返利时间",
    },
  },
  sharedIpClusters: {
    label: "同 IP 多号聚集",
    empty: "当前窗口内未发现同 IP 多账号聚集登录或注册。",
    columns: ["severity", "ip_addr", "account_count", "banned_count", "sample_uids", "latest_active_at"],
    labels: {
      severity: "风险级别",
      ip_addr: "客户端 IP",
      account_count: "关联账号数",
      banned_count: "其中已封禁",
      sample_uids: "关联玩家 UID（最多 10 个）",
      latest_active_at: "最近活跃时间",
    },
  },
  unpaidOrderFloods: {
    label: "未付订单刷单",
    empty: "当前窗口内未发现高频未支付建单洪峰。",
    columns: ["severity", "uid", "nick_name", "unpaid_count", "unpaid_amount", "paid_count", "last_order_at"],
    labels: {
      severity: "风险级别",
      uid: "玩家 UID",
      nick_name: "昵称",
      unpaid_count: "未付单数",
      unpaid_amount: "未付总额（元）",
      paid_count: "同窗口已付单数",
      last_order_at: "最近建单时间",
    },
  },
  cardOperatorBursts: {
    label: "人工派卡异常",
    empty: "当前窗口内未发现异常人工派卡脉冲或疑似拆单规避复核行为。",
    columns: [
      "severity",
      "operator_name",
      "dispatch_count",
      "total_cards",
      "max_single_cards",
      "distinct_players",
      "split_flag",
      "last_issue_at",
    ],
    labels: {
      severity: "风险级别",
      operator_name: "经办运营",
      dispatch_count: "派发次数",
      total_cards: "派发总房卡",
      max_single_cards: "单笔最大",
      distinct_players: "涉及玩家数",
      split_flag: "拆单复核研判",
      last_issue_at: "最近派发时间",
    },
  },
  cardRecipientBursts: {
    label: "获卡集中账号",
    empty: "当前窗口内未发现单账号高频或大额集中获发房卡。",
    columns: ["severity", "uid", "nick_name", "dispatch_count", "total_cards", "operator_count", "last_issue_at"],
    labels: {
      severity: "风险级别",
      uid: "接收玩家 UID",
      nick_name: "昵称",
      dispatch_count: "获发次数",
      total_cards: "获发总房卡",
      operator_count: "经办人数",
      last_issue_at: "最近获发时间",
    },
  },
  sensitiveAuditBursts: {
    label: "高危操作突发",
    empty: "当前窗口内未发现后台账号短期高频高危操作脉冲。",
    columns: ["severity", "operator_name", "action_count", "distinct_actions", "sample_actions", "last_action_at"],
    labels: {
      severity: "风险级别",
      operator_name: "经办账号",
      action_count: "高危操作次数",
      distinct_actions: "动作种类",
      sample_actions: "主要高危动作",
      last_action_at: "最近操作时间",
    },
  },
};

export function hasRiskRadarPermission(identity) {
  return ["players", "orders", "ledger", "issue", "issueReview", "audit", "system"].some((p) =>
    allowed(identity, p),
  );
}

export default function RiskRadar({ identity, navigate, collapsible = false }) {
  const [windowHours, setWindowHours] = useState("24");
  const [expanded, setExpanded] = useState(!collapsible);
  const autoExpandedRef = useRef(false);
  const [tab, setTab] = useState(null);
  const [profileUid, setProfileUid] = useState(null);
  const [inspectIp, setInspectIp] = useState(null);
  const radar = useLoad(query("workbench/risk-radar", { windowHours }));
  const ipDetail = useLoad(
    inspectIp ? query("workbench/risk-radar/ip-players", { ip: inspectIp, windowHours }) : null,
  );

  const canViewPlayers = allowed(identity, "players");
  const canAudit = allowed(identity, "audit");
  const roomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;

  const sections = radar.data?.sections || {};
  const availableKeys = useMemo(() => Object.keys(sections).filter((k) => SECTION_META[k]), [sections]);
  const activeKey = tab && availableKeys.includes(tab)
    ? tab
    : availableKeys.find((k) => (sections[k] || []).length > 0) || availableKeys[0] || null;

  const totalAlerts = Number(radar.data?.totalAlerts || 0);
  const highAlerts = Number(radar.data?.highAlerts || 0);

  useEffect(() => {
    if (collapsible && !autoExpandedRef.current && highAlerts > 0) {
      autoExpandedRef.current = true;
      setExpanded(true);
    }
  }, [collapsible, highAlerts]);

  const renderUid = (v) =>
    v && canViewPlayers ? <Action onClick={() => setProfileUid(String(v))}>{v}</Action> : v || "—";

  const renderSampleUids = (v) => {
    const ids = String(v || "")
      .split(",")
      .map((s) => s.trim())
      .filter(Boolean);
    if (!ids.length) return "—";
    return (
      <div className="op-inline">
        {ids.map((uid) =>
          canViewPlayers ? (
            <Action key={uid} size="small" onClick={() => setProfileUid(uid)}>
              {uid}
            </Action>
          ) : (
            <span key={uid}>{uid}</span>
          ),
        )}
      </div>
    );
  };

  const tabItems = Object.fromEntries(availableKeys.map((k) => [k, SECTION_META[k].label]));
  const tabBadges = Object.fromEntries(availableKeys.map((k) => [k, (sections[k] || []).length]));
  const tabTones = Object.fromEntries(
    availableKeys.map((k) => [
      k,
      (sections[k] || []).some((r) => r.severity === "high")
        ? "danger"
        : (sections[k] || []).length > 0
          ? "warn"
          : "muted",
    ]),
  );

  const activeMeta = activeKey ? SECTION_META[activeKey] : null;
  const activeRows = activeKey
    ? (sections[activeKey] || []).map((r) => ({
        ...r,
        split_flag: r.split_suspected
          ? `疑似拆单（门槛内 ${r.below_threshold_count} 笔共 ${r.below_threshold_cards} 张 > 门槛 ${r.policy_threshold}）`
          : "常规超阈",
        last_order_at:
          typeof r.last_order_at === "number" && r.last_order_at > 1e9
            ? new Date(r.last_order_at * 1000).toLocaleString("zh-CN", { timeZone: "Asia/Shanghai", hour12: false })
            : r.last_order_at,
      }))
    : [];

  return (
    <Panel
      title="运营风控异常雷达"
      hint={
        radar.data
          ? `统计区间 ${radar.data.since} 至 ${radar.data.until}（北京时间），按当前岗位权限展示风控维度。`
          : "实时监测筹码套利、房主返利对倒、同 IP 聚集、未付刷单与人工派卡异常。"
      }
      action={
        <div className="op-inline">
          <Tabs label="风控窗口" items={WINDOWS} value={windowHours} onChange={setWindowHours} />
          <Action onClick={radar.reload}>刷新雷达</Action>
          {collapsible && (
            <Action onClick={() => setExpanded((e) => !e)}>
              {expanded ? "收起明细" : `展开明细（${totalAlerts}）`}
            </Action>
          )}
        </div>
      }
    >
      <Load state={radar}>
        {() => (
          <div className="op-stack">
            <SummaryStrip
              label="风控雷达概览"
              items={[
                {
                  key: "high",
                  label: "高危预警",
                  value: highAlerts,
                  tone: highAlerts > 0 ? "bad" : "good",
                  onClick: collapsible ? () => setExpanded(true) : undefined,
                },
                {
                  key: "total",
                  label: "窗口内总告警",
                  value: totalAlerts,
                  tone: totalAlerts > 0 ? "warn" : "good",
                  onClick: collapsible ? () => setExpanded(true) : undefined,
                },
                {
                  key: "dims",
                  label: "监测维度",
                  value: availableKeys.length + " 项",
                  tone: "info",
                },
                {
                  key: "win",
                  label: "统计窗口",
                  value: WINDOWS[windowHours],
                  tone: "muted",
                },
              ]}
            />
            {expanded && activeMeta && (
              <>
                <Tabs
                  label="风控异常维度"
                  items={tabItems}
                  badges={tabBadges}
                  badgeTones={tabTones}
                  value={activeKey}
                  onChange={setTab}
                />
                <Table
                  title={activeMeta.label}
                  rows={activeRows}
                  columns={activeMeta.columns}
                  labels={activeMeta.labels}
                  empty={activeMeta.empty}
                  renderers={{
                    severity: (v) => (
                      <Badge tone={v === "high" ? "bad" : "warn"}>{v === "high" ? "高危" : "预警"}</Badge>
                    ),
                    uid: renderUid,
                    owner_uid: renderUid,
                    buyer_uid: renderUid,
                    ip_addr: (v) =>
                      v && canViewPlayers ? (
                        <Action onClick={() => setInspectIp(String(v))}>{v}</Action>
                      ) : (
                        v || "—"
                      ),
                    sample_uids: renderSampleUids,
                    operator_name: (v) =>
                      v && canAudit && navigate ? (
                        <Action
                          onClick={() =>
                            navigate("audit", {
                              operator: v,
                              category: activeKey === "cardOperatorBursts" ? "cards" : "high_risk",
                            })
                          }
                        >
                          {v}
                        </Action>
                      ) : (
                        v
                      ),
                  }}
                  action={
                    activeKey === "sharedIpClusters" && canViewPlayers
                      ? (r) => (
                          <div className="op-inline">
                            <Action onClick={() => setInspectIp(String(r.ip_addr))}>
                              查看全部账号
                            </Action>
                            {navigate && (
                              <Action
                                onClick={() =>
                                  navigate("players", { ip: String(r.ip_addr), status: "all" })
                                }
                              >
                                前往玩家中心
                              </Action>
                            )}
                          </div>
                        )
                      : undefined
                  }
                />
              </>
            )}
          </div>
        )}
      </Load>
      {inspectIp && canViewPlayers && (
        <Dialog
          wide
          title={`同 IP 关联账号 · ${inspectIp}（${WINDOWS[windowHours]}）`}
          onClose={() => setInspectIp(null)}
        >
          <div className="op-stack">
            {navigate && (
              <div className="op-inline">
                <Action
                  onClick={() => {
                    const targetIp = inspectIp;
                    setInspectIp(null);
                    navigate("players", { ip: targetIp, status: "all" });
                  }}
                >
                  在玩家中心按此 IP 筛选并处置
                </Action>
              </div>
            )}
            <Load state={ipDetail}>
              {() => (
                <Table
                  title={`命中账号（${ipDetail.data?.count ?? 0} 个）`}
                  rows={ipDetail.data?.rows || []}
                  empty="当前时间窗口内未匹配到关联账号。"
                  columns={[
                    "uid",
                    "nick_name",
                    "username",
                    "state",
                    "agent_id",
                    "phone_bound",
                    "wechat_bound",
                    "last_logon_ip",
                    "register_ip",
                    "active_at",
                  ]}
                  renderers={{
                    uid: renderUid,
                    state: (v) => (
                      <Badge tone={String(v) === "0" ? "bad" : "good"}>
                        {String(v) === "0" ? "已封禁" : "正常"}
                      </Badge>
                    ),
                  }}
                  action={(r) => (
                    <Action onClick={() => setProfileUid(String(r.uid))}>服务档案</Action>
                  )}
                />
              )}
            </Load>
          </div>
        </Dialog>
      )}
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

import React, { useEffect, useMemo, useState } from "react";
import { query } from "./api";
import { Action, Badge, Button, Field, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";

const LAYER_COLORS = {
  ip: "#dc2626",
  ledger: "#d97706",
  room: "#2563eb",
  club: "#7c3aed",
  invite: "#059669",
};

const LAYER_LABELS = {
  all: "全部关联层",
  ip: "同 IP 小号",
  room: "牌局同桌",
  club: "俱乐部上下级",
  invite: "邀请血缘",
  ledger: "资金互赠 / 返利",
};

function fmtNum(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return Number(v).toLocaleString("zh-CN");
}

function RadialGraph({ nodes, edges, allowedLayers = null, onPivot }) {
  const anchor = nodes.find((n) => n.isAnchor);
  const peers = nodes.filter((n) => !n.isAnchor);
  if (!anchor) return null;

  const visibleLegend = Object.entries(LAYER_COLORS).filter(
    ([k]) => !allowedLayers || allowedLayers.includes(k),
  );
  const width = 680;
  const height = 380;
  const cx = width / 2;
  const cy = height / 2;
  const radius = Math.min(cx, cy) - 56;

  const posByUid = new Map();
  posByUid.set(anchor.uid, { x: cx, y: cy });
  peers.forEach((p, idx) => {
    const angle = (2 * Math.PI * idx) / Math.max(1, peers.length) - Math.PI / 2;
    const r = p.risk === "high" ? radius * 0.72 : radius;
    posByUid.set(p.uid, {
      x: cx + r * Math.cos(angle),
      y: cy + r * Math.sin(angle),
    });
  });

  return (
    <div style={{ border: "1px solid var(--line)", borderRadius: 10, background: "var(--surface)", padding: 12, overflowX: "auto" }}>
      <div className="op-inline" style={{ marginBottom: 8, flexWrap: "wrap", fontSize: 12 }}>
        <strong>图例：</strong>
        {visibleLegend.map(([k, color]) => (
          <span key={k} className="op-inline" style={{ gap: 4 }}>
            <span style={{ display: "inline-block", width: 10, height: 10, borderRadius: "50%", background: color }} />
            <span>{LAYER_LABELS[k]}</span>
          </span>
        ))}
        <span className="op-note">（点击或按回车选中任意外圈节点可以该账号为中心继续穿透排查）</span>
      </div>
      <svg
        viewBox={`0 0 ${width} ${height}`}
        style={{ width: "100%", maxWidth: width, height: "auto", display: "block", margin: "0 auto" }}
        role="img"
        aria-label={`玩家 ${anchor.uid} 关联星型图谱`}
      >
        {edges.map((e) => {
          const from = posByUid.get(e.source);
          const to = posByUid.get(e.target);
          if (!from || !to) return null;
          const stroke = LAYER_COLORS[e.primaryLayer] || "#64748b";
          const sw = e.risk === "high" ? 2.6 : e.risk === "medium" ? 1.8 : 1.2;
          return (
            <line
              key={`${e.source}-${e.target}`}
              x1={from.x}
              y1={from.y}
              x2={to.x}
              y2={to.y}
              stroke={stroke}
              strokeWidth={sw}
              strokeOpacity={e.risk === "high" ? 0.88 : 0.55}
            />
          );
        })}

        {peers.map((p) => {
          const pos = posByUid.get(p.uid);
          if (!pos) return null;
          const color = LAYER_COLORS[p.primaryLayer] || "#475569";
          const banned = String(p.state) === "0";
          const r = p.risk === "high" ? 17 : 14;
          return (
            <g
              key={p.uid}
              transform={`translate(${pos.x},${pos.y})`}
              style={{ cursor: "pointer" }}
              role="button"
              tabIndex={0}
              aria-label={`以玩家 UID ${p.uid}${p.nickName ? " " + p.nickName : ""} 为中心继续穿透`}
              onClick={() => onPivot(p.uid)}
              onKeyDown={(e) => {
                if (e.key === "Enter" || e.key === " ") {
                  e.preventDefault();
                  onPivot(p.uid);
                }
              }}
            >
              <title>
                {`UID ${p.uid} ${p.nickName || ""} · 关联分 ${p.score} · ${(p.tags || []).join(" / ")}`}
              </title>
              <circle
                r={r}
                fill={banned ? "#fee2e2" : "#ffffff"}
                stroke={color}
                strokeWidth={p.risk === "high" ? 3 : 2}
              />
              <text textAnchor="middle" dy="4" fontSize="10" fontWeight="700" fill={color}>
                {p.score}
              </text>
              <text textAnchor="middle" y={r + 13} fontSize="10.5" fill="currentColor">
                {p.uid}
              </text>
            </g>
          );
        })}

        <g transform={`translate(${cx},${cy})`}>
          <circle r={24} fill="#1d4ed8" stroke="#93c5fd" strokeWidth="4" />
          <text textAnchor="middle" dy="-2" fontSize="10" fontWeight="700" fill="#ffffff">
            中心
          </text>
          <text textAnchor="middle" dy="11" fontSize="10" fill="#dbeafe">
            {anchor.uid}
          </text>
        </g>
      </svg>
    </div>
  );
}

/**
 * 玩家单点跨账号关联图谱与同伙穿透分析组件（可嵌入 PlayerProfile 或作为独立排查找入口）。
 * 严格遵循后端五层权限裁剪，support 岗位不展示任何 P2P 转赠或返利财务列。
 */
export default function PlayerRelationGraph({
  initialUid = "",
  embedded = false,
  identity,
  navigate,
  PlayerProfileComponent = null,
  RoomLookup,
  Tickets,
  ClubOverview,
}) {
  const [uidDraft, setUidDraft] = useState(initialUid ? String(initialUid) : "");
  const [activeUid, setActiveUid] = useState(initialUid ? String(initialUid) : "");
  const [trail, setTrail] = useState(() => (initialUid ? [String(initialUid)] : []));
  const [layerFilter, setLayerFilter] = useState("all");
  const [profileUid, setProfileUid] = useState(null);

  useEffect(() => {
    const next = initialUid ? String(initialUid).trim() : "";
    if (next && next !== activeUid) {
      setUidDraft(next);
      setActiveUid(next);
      setTrail([next]);
      setLayerFilter("all");
    }
  }, [initialUid]);

  const canPlayers = allowed(identity, "players");
  const stableRoomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;
  const state = useLoad(activeUid ? `workbench/players/${activeUid}/relations` : null);

  function pivotTo(nextUid) {
    const s = String(nextUid || "").trim();
    if (!/^[1-9][0-9]{0,17}$/.test(s)) return;
    setUidDraft(s);
    setActiveUid(s);
    setLayerFilter("all");
    setTrail((prev) => {
      const idx = prev.indexOf(s);
      if (idx >= 0) return prev.slice(0, idx + 1);
      return [...prev.slice(-5), s];
    });
  }

  const content = (
    <div className="op-stack">
      {!embedded && (
        <form
          className="op-inline"
          onSubmit={(e) => {
            e.preventDefault();
            pivotTo(uidDraft);
          }}
        >
          <Field label="排查目标玩家 UID">
            <input
              type="search"
              inputMode="numeric"
              maxLength={18}
              value={uidDraft}
              placeholder="输入玩家 UID 开始穿透关联"
              onChange={(e) => setUidDraft(e.target.value.replace(/[^\d]/g, ""))}
            />
          </Field>
          <Button htmlType="submit" theme="solid">
            开始穿透
          </Button>
          {activeUid && (
            <a
              className="op-link"
              href={query(`workbench/players/${activeUid}/relations.csv`, {})}
              download
            >
              导出图谱证据（CSV）
            </a>
          )}
        </form>
      )}

      {trail.length > 1 && (
        <div className="op-inline" style={{ flexWrap: "wrap" }}>
          <span className="op-note">穿透轨迹：</span>
          {trail.map((u, idx) => (
            <React.Fragment key={u}>
              {idx > 0 && <span className="op-note">→</span>}
              {u === activeUid ? (
                <Badge tone="info">UID {u}</Badge>
              ) : (
                <Action onClick={() => pivotTo(u)}>UID {u}</Action>
              )}
            </React.Fragment>
          ))}
        </div>
      )}

      {!activeUid ? (
        <p className="op-note">
          输入任意玩家 UID 后，系统将基于当前账号权限自动关联同 IP 小号、好友/斗牛/百人高频同桌、俱乐部上下级与邀请血缘（财务权限另含资金互赠与返利边）。
        </p>
      ) : (
        <Load state={state}>
          {(data) => {
            const caps = data.capabilities || {};
            const sum = data.summary || {};
            const anchor = data.anchor || {};
            const allPeers = data.peers || [];
            const filteredPeers =
              layerFilter === "all"
                ? allPeers
                : allPeers.filter((p) => (p.layers || []).includes(layerFilter));
            const nodes = data.nodes || [];
            const edges = data.edges || [];
            const allowedPeerUids = new Set(filteredPeers.map((p) => p.uid));
            const filteredNodes =
              layerFilter === "all"
                ? nodes
                : nodes.filter((n) => n.isAnchor || allowedPeerUids.has(n.uid));
            const filteredEdges =
              layerFilter === "all"
                ? edges
                : edges.filter((e) => allowedPeerUids.has(e.target));

            const availableLayerKeys = [
              "all",
              ...(caps.canIpAlts ? ["ip"] : []),
              ...(caps.canRooms ? ["room"] : []),
              ...(caps.canClubs ? ["club"] : []),
              ...(caps.canInvites ? ["invite"] : []),
              ...(caps.canLedger ? ["ledger"] : []),
            ];
            const layerTabItems = Object.fromEntries(
              availableLayerKeys.map((k) => [k, LAYER_LABELS[k]]),
            );

            return (
              <div className="op-stack">
                <div className="split-line">
                  <div className="op-inline" style={{ flexWrap: "wrap" }}>
                    <strong>
                      中心账号：UID {anchor.uid}
                      {anchor.nickName ? `（${anchor.nickName}）` : ""}
                    </strong>
                    <Badge tone={String(anchor.state) === "0" ? "bad" : "good"}>
                      {String(anchor.state) === "0" ? "已封禁" : "正常"}
                    </Badge>
                    {caps.canIpAlts && anchor.lastIp && (
                      <span className="op-note">最近 IP：{anchor.lastIp}</span>
                    )}
                  </div>
                  {embedded && (
                    <a
                      className="op-link"
                      href={query(`workbench/players/${activeUid}/relations.csv`, {})}
                      download
                    >
                      导出图谱证据（CSV）
                    </a>
                  )}
                </div>

                <SummaryStrip
                  label="关联账号统计"
                  items={[
                    {
                      key: "total",
                      label: "发现关联账号",
                      value: fmtNum(sum.totalPeers),
                      hint: `高危关联 ${fmtNum(sum.highRiskPeers)} 个`,
                      tone: Number(sum.highRiskPeers) > 0 ? "bad" : "info",
                    },
                    {
                      key: "ip",
                      label: "同 IP 关联小号",
                      value: caps.canIpAlts ? fmtNum(sum.sameIpAlts) : "无权限",
                      tone: Number(sum.sameIpAlts) > 0 ? "bad" : "muted",
                    },
                    {
                      key: "room",
                      label: "高频同桌对手",
                      value: caps.canRooms ? fmtNum(sum.coTablePeers) : "无权限",
                      hint: caps.canClubs ? `俱乐部关联 ${fmtNum(sum.clubPeers)}` : "",
                      tone: "info",
                    },
                    caps.canLedger
                      ? {
                          key: "ledger",
                          label: "资金互赠 / 返利边",
                          value: `${fmtNum(sum.giftPeers)} / ${fmtNum(sum.rebatePeers)}`,
                          hint: "含 P2P 转赠与房主买码返利",
                          tone: Number(sum.giftPeers) > 0 ? "warn" : "muted",
                        }
                      : {
                          key: "invite",
                          label: "邀请血缘关系",
                          value: caps.canInvites ? fmtNum(sum.invitePeers) : "无权限",
                          hint: "仅展示当前岗位已授权维度",
                          tone: "muted",
                        },
                  ]}
                />

                {filteredNodes.length > 1 && (
                  <RadialGraph
                    nodes={filteredNodes}
                    edges={filteredEdges}
                    allowedLayers={availableLayerKeys}
                    onPivot={pivotTo}
                  />
                )}

                <Tabs
                  label="关联维度筛选"
                  items={layerTabItems}
                  value={layerFilter}
                  onChange={setLayerFilter}
                />

                <Table
                  title={`关联账号证据清单（共 ${filteredPeers.length} 个）`}
                  rows={filteredPeers}
                  rowKey="uid"
                  columns={[
                    "uid",
                    "nickName",
                    "state",
                    "score",
                    "risk",
                    "tags",
                    ...(caps.canRooms ? ["coTableSummary"] : []),
                    ...(caps.canLedger ? ["ledgerSummary"] : []),
                  ]}
                  labels={{
                    uid: "关联 UID",
                    nickName: "昵称",
                    state: "状态",
                    score: "关联分",
                    risk: "风险",
                    tags: "命中证据维度",
                    coTableSummary: "同桌频次",
                    ledgerSummary: "资金往来",
                  }}
                  renderers={{
                    uid: (v) => (
                      <Action onClick={() => pivotTo(v)} title="以此账号为中心穿透">
                        {v}
                      </Action>
                    ),
                    state: (v) =>
                      String(v) === "0" ? <Badge tone="bad">已封禁</Badge> : <Badge tone="good">正常</Badge>,
                    score: (v) => <strong>{v}</strong>,
                    risk: (v) => (
                      <Badge tone={v === "high" ? "bad" : v === "medium" ? "warn" : "muted"}>
                        {v === "high" ? "高危" : v === "medium" ? "关注" : "一般"}
                      </Badge>
                    ),
                    tags: (v) => (
                      <div className="op-inline" style={{ flexWrap: "wrap", gap: 4 }}>
                        {(v || []).map((t, i) => (
                          <Badge key={i} tone="muted">
                            {t}
                          </Badge>
                        ))}
                      </div>
                    ),
                    coTableSummary: (_, r) => {
                      const parts = [];
                      if (r.friendTables > 0) parts.push(`好友 ${r.friendTables}`);
                      if (r.douniuTables > 0) parts.push(`牛牛 ${r.douniuTables}`);
                      if (r.hundredRounds > 0) parts.push(`百人 ${r.hundredRounds}`);
                      return parts.length ? parts.join(" · ") : "—";
                    },
                    ledgerSummary: (_, r) => {
                      const parts = [];
                      if (r.giftOutCount > 0) {
                        const outDetails = [];
                        if (Number(r.giftOutGold) > 0) outDetails.push(`${fmtNum(r.giftOutGold)}金`);
                        if (Number(r.giftOutCards) > 0) outDetails.push(`${fmtNum(r.giftOutCards)}卡`);
                        const detailText = outDetails.length ? outDetails.join("+") : fmtNum(r.giftOutAmount);
                        parts.push(`转出 ${r.giftOutCount}笔(${detailText})`);
                      }
                      if (r.giftInCount > 0) {
                        const inDetails = [];
                        if (Number(r.giftInGold) > 0) inDetails.push(`${fmtNum(r.giftInGold)}金`);
                        if (Number(r.giftInCards) > 0) inDetails.push(`${fmtNum(r.giftInCards)}卡`);
                        const detailText = inDetails.length ? inDetails.join("+") : fmtNum(r.giftInAmount);
                        parts.push(`转入 ${r.giftInCount}笔(${detailText})`);
                      }
                      if (r.rebateOrders > 0) parts.push(`返利 ${r.rebateOrders}单(${fmtNum(r.rebateGold)})`);
                      return parts.length ? parts.join(" · ") : "—";
                    },
                  }}
                  action={(r) => (
                    <div className="op-inline">
                      <Action onClick={() => pivotTo(r.uid)}>穿透中心</Action>
                      {canPlayers && PlayerProfileComponent && (
                        <Action onClick={() => setProfileUid(String(r.uid))}>档案</Action>
                      )}
                    </div>
                  )}
                  empty="当前维度下未发现强关联账号。"
                />
              </div>
            );
          }}
        </Load>
      )}

      {profileUid && canPlayers && PlayerProfileComponent && (
        <Dialog wide title={"玩家服务档案 · UID " + profileUid} onClose={() => setProfileUid(null)}>
          <PlayerProfileComponent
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

  if (embedded) return content;
  return (
    <Panel
      title="玩家跨账号关联图谱与同伙穿透排查"
      hint="输入任意怀疑账号 UID，一键汇总同 IP 小号、好友/斗牛/百人同桌对手、俱乐部上下级、邀请血缘与（财务权限）资金往来边，支持点击任意节点继续穿透。"
    >
      {content}
    </Panel>
  );
}

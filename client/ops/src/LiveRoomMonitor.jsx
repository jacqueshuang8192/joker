import React, { useEffect, useState } from "react";
import { Action, Badge, Field, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { PlayerProfile } from "./PlayerProfile";
import { query } from "./api";

const SECTIONS = {
  hundred: "百人场实时局况",
  friend: "活跃好友桌",
  douniu: "活跃牛牛房",
};

const FRIEND_PHASES = {
  all: "全部活跃阶段",
  WAITING: "等待入座 (WAITING)",
  ACTIVE: "对局中 (ACTIVE)",
  INTERMISSION: "局间准备 (INTERMISSION)",
};

const PHASE_BADGE = {
  OPEN: { label: "下注中", tone: "good" },
  STUCK: { label: "卡局预警", tone: "bad" },
  IDLE: { label: "空闲待开", tone: "muted" },
  CLOSED: { label: "已封盘", tone: "info" },
  WAITING: { label: "等待入座", tone: "info" },
  ACTIVE: { label: "对局中", tone: "good" },
  INTERMISSION: { label: "局间准备", tone: "warn" },
};

/** 实时牌桌与百人场运行态势监控台（仅依赖 rooms 权限，零财务字段，严禁展示未开奖牌面）。 */
export default function LiveRoomMonitor({
  identity,
  navigate,
  initialLevel = null,
  navSeq,
  RoomLookup,
  Tickets,
  ClubOverview,
}) {
  const resolveSectionForLevel = (lvl) => {
    const n = Number(lvl);
    if (!n) return "hundred";
    if (n === 101 || n === 102 || n === 9103) return "hundred";
    if (n === 302) return "douniu";
    return "friend";
  };
  const initialSec = resolveSectionForLevel(initialLevel);
  const initialFriendLvl = initialSec === "friend" && initialLevel ? String(initialLevel).trim() : "";
  const [section, setSection] = useState(() => initialSec);
  const [phase, setPhase] = useState("all");
  const [levelDraft, setLevelDraft] = useState(() => initialFriendLvl);
  const [levelFilter, setLevelFilter] = useState(() => initialFriendLvl);
  useEffect(() => {
    if (initialLevel != null && String(initialLevel).trim() !== "") {
      const s = String(initialLevel).trim();
      const targetSec = resolveSectionForLevel(s);
      setSection(targetSec);
      const friendLvl = targetSec === "friend" ? s : "";
      setLevelDraft(friendLvl);
      setLevelFilter(friendLvl);
    }
  }, [initialLevel, navSeq]);
  const [autoRefresh, setAutoRefresh] = useState(false);
  const [profileUid, setProfileUid] = useState(null);
  const [inspectRoom, setInspectRoom] = useState(null);
  const [inspectClub, setInspectClub] = useState(null);
  const [queueRoom, setQueueRoom] = useState(null);

  const resource = useLoad(
    query("rooms/live-monitor", {
      phase,
      level: levelFilter || undefined,
      limit: 100,
    }),
  );

  useEffect(() => {
    if (!autoRefresh) return;
    let timer = null;
    const tick = () => {
      if (!document.hidden) resource.reload(true);
    };
    const onVis = () => {
      if (!document.hidden) resource.reload(true);
    };
    timer = window.setInterval(tick, 15000);
    document.addEventListener("visibilitychange", onVis);
    return () => {
      if (timer) window.clearInterval(timer);
      document.removeEventListener("visibilitychange", onVis);
    };
  }, [autoRefresh, phase, levelFilter]);

  const canViewPlayers = allowed(identity, "players");
  const canViewClubs = allowed(identity, "clubs");
  const canViewRooms = allowed(identity, "rooms");
  const stableRoomLookup = RoomLookup && canViewRooms ? RoomLookup : undefined;

  return (
    <Panel
      title="实时牌桌与百人场运行态势监控"
      hint="实时汇总百人场各桌当期下注暴露、排队上庄与卡局预警，以及当前活跃好友桌与房卡牛牛房。为保证公平性，系统严格屏蔽未开奖百人局底牌。"
      action={
        <div className="op-inline">
          <label className="op-inline" style={{ fontSize: 13, cursor: "pointer" }}>
            <input
              type="checkbox"
              checked={autoRefresh}
              onChange={(e) => setAutoRefresh(e.target.checked)}
            />
            15 秒自动刷新
          </label>
          <a
            className="op-link"
            href={query("rooms/live-monitor.csv", {
              section,
              phase,
              level: levelFilter || undefined,
            })}
            download
          >
            导出当前视图（CSV）
          </a>
          <Action onClick={resource.reload}>立即刷新</Action>
        </div>
      }
    >
      <Load state={resource}>
        {(data) => {
          const sum = data.summary || {};
          const hundredRooms = data.hundredRooms || [];
          const friendTables = data.friendTables || [];
          const douniuTables = data.douniuTables || [];

          return (
            <div className="op-stack">
              <SummaryStrip
                label="实时牌桌全局态势"
                items={[
                  {
                    key: "hundred",
                    label: "百人活跃桌 / 总桌数",
                    value: `${Number(sum.hundredActiveRooms || 0)} / ${Number(sum.hundredTotalRooms || 0)}`,
                    hint:
                      Number(sum.hundredStuckRooms || 0) > 0
                        ? `卡局预警 ${sum.hundredStuckRooms} 桌`
                        : "运行正常",
                    tone: Number(sum.hundredStuckRooms || 0) > 0 ? "bad" : "good",
                    active: section === "hundred",
                    onClick: () => setSection("hundred"),
                  },
                  {
                    key: "bet",
                    label: "百人当期下注筹码",
                    value: Number(sum.hundredLiveBetChips || 0),
                    hint: `当前 ${Number(sum.hundredLiveBettors || 0)} 位真实玩家下注`,
                    tone: "info",
                    onClick: () => setSection("hundred"),
                  },
                  {
                    key: "friend",
                    label: "活跃好友桌（24h）",
                    value: Number(sum.friendActiveTables || 0),
                    hint:
                      Number(sum.friendVotingTables || 0) > 0
                        ? `其中 ${sum.friendVotingTables} 桌解散投票中`
                        : "无解散投票中牌桌",
                    tone: Number(sum.friendVotingTables || 0) > 0 ? "warn" : "info",
                    active: section === "friend",
                    onClick: () => setSection("friend"),
                  },
                  {
                    key: "douniu",
                    label: "活跃房卡牛牛（48h）",
                    value: Number(sum.douniuActiveTables || 0),
                    hint: `对局中 ${Number(sum.douniuPlayingTables || 0)} 桌 · 采集 ${data.generatedAt || "—"}`,
                    tone: "info",
                    active: section === "douniu",
                    onClick: () => setSection("douniu"),
                  },
                ]}
              />

              <Tabs
                label="实时牌桌分区"
                items={SECTIONS}
                value={section}
                onChange={setSection}
              />

              {section === "hundred" && (
                <Table
                  title="百人场实时运行态"
                  rows={hundredRooms}
                  columns={[
                    "tid",
                    "gameName",
                    "phase",
                    "bankerDisplay",
                    "liveSummary",
                    "areaSummary",
                    "queueSize",
                    "rounds24h",
                    "betChips24h",
                    "lastClosedAt",
                  ]}
                  labels={{
                    tid: "桌号 TID",
                    gameName: "玩法",
                    phase: "状态",
                    bankerDisplay: "当前庄家",
                    liveSummary: "当期下注 / 剩余",
                    areaSummary: "门区实时暴露",
                    queueSize: "上庄队列",
                    rounds24h: "24h 真实局 / 总局",
                    betChips24h: "24h 下注筹码",
                    lastClosedAt: "最近封盘时间",
                  }}
                  renderers={{
                    phase: (v) => {
                      const meta = PHASE_BADGE[v] || { label: v || "—", tone: "muted" };
                      return <Badge tone={meta.tone}>{meta.label}</Badge>;
                    },
                    bankerDisplay: (_v, r) => {
                      const bs = r.bankers || [];
                      if (!bs.length) return <span className="record-null">空闲</span>;
                      return (
                        <div className="op-inline" style={{ flexWrap: "wrap" }}>
                          {bs.map((b, idx) =>
                            b.isSystem ? (
                              <Badge key={idx} tone="muted">系统庄家</Badge>
                            ) : canViewPlayers ? (
                              <Action key={idx} onClick={() => setProfileUid(String(b.uid))}>
                                {b.nickName ? `${b.nickName}(${b.uid})` : b.uid}
                              </Action>
                            ) : (
                              <span key={idx}>{b.nickName || b.uid}</span>
                            ),
                          )}
                        </div>
                      );
                    },
                    liveSummary: (_v, r) => (
                      <span>
                        <strong>{Number(r.liveBetChips || 0).toLocaleString("zh-CN")}</strong>
                        {" · "}
                        {Number(r.liveBettors || 0)}人
                        {r.phase === "OPEN" ? ` · 剩 ${r.remainSec}s` : ""}
                      </span>
                    ),
                    areaSummary: (_v, r) => {
                      const areas = r.areas || [];
                      if (!areas.length) return <span className="record-null">当期无下注</span>;
                      return (
                        <div className="op-inline" style={{ flexWrap: "wrap", gap: 4 }}>
                          {areas.map((a) => (
                            <Badge key={a.area} tone="info">
                              {a.label}: {Number(a.chips || 0).toLocaleString("zh-CN")}
                            </Badge>
                          ))}
                        </div>
                      );
                    },
                    queueSize: (_v, r) => {
                      const q = r.bankerQueue || [];
                      return q.length > 0 ? (
                        <Action onClick={() => setQueueRoom(r)}>{q.length} 人排队</Action>
                      ) : (
                        <span className="record-null">0</span>
                      );
                    },
                    rounds24h: (_v, r) =>
                      `${Number(r.realRounds24h || 0)} / ${Number(r.totalClosed24h || 0)}`,
                  }}
                  action={(r) => (
                    <div className="op-inline">
                      {stableRoomLookup && (
                        <Action
                          onClick={() =>
                            setInspectRoom({
                              kind: "hundred",
                              code: String(r.tid),
                              title: `${r.gameName} · TID ${r.tid}`,
                            })
                          }
                        >
                          历史牌谱
                        </Action>
                      )}
                      {canViewRooms && navigate && (
                        <Action onClick={() => navigate("rooms", { tab: "games" })}>
                          {allowed(identity, "settings") ? "调参" : "查看参数"}
                        </Action>
                      )}
                    </div>
                  )}
                  empty="当前无百人场配置记录。"
                />
              )}

              {section === "friend" && (
                <div className="op-stack">
                  <div className="op-filter">
                    <Field label="牌桌阶段">
                      <select value={phase} onChange={(e) => setPhase(e.target.value)}>
                        {Object.entries(FRIEND_PHASES).map(([k, v]) => (
                          <option key={k} value={k}>
                            {v}
                          </option>
                        ))}
                      </select>
                    </Field>
                    <Field label="场次 Level">
                      <input
                        type="search"
                        inputMode="numeric"
                        maxLength={8}
                        value={levelDraft}
                        onChange={(e) => {
                          const v = e.target.value.replace(/[^\d]/g, "");
                          setLevelDraft(v);
                          if (!v) setLevelFilter("");
                        }}
                        onKeyDown={(e) => {
                          if (e.key === "Enter") setLevelFilter(levelDraft.trim());
                        }}
                        placeholder="如 324 斗地主 / 341 跑得快"
                      />
                    </Field>
                    <Action onClick={() => setLevelFilter(levelDraft.trim())}>应用筛选</Action>
                    {(phase !== "all" || levelFilter || levelDraft) && (
                      <Action
                        onClick={() => {
                          setPhase("all");
                          setLevelDraft("");
                          setLevelFilter("");
                        }}
                      >
                        重置
                      </Action>
                    )}
                  </div>
                  <Table
                    title="活跃好友桌列表"
                    rows={friendTables}
                    columns={[
                      "code",
                      "gameName",
                      "phase",
                      "ownerUid",
                      "roundProgress",
                      "seatProgress",
                      "voting",
                      "changedAt",
                    ]}
                    labels={{
                      code: "房号",
                      gameName: "玩法",
                      phase: "阶段",
                      ownerUid: "房主",
                      roundProgress: "局数进度",
                      seatProgress: "入座 / 在线",
                      voting: "解散投票",
                      changedAt: "最近变更（北京）",
                    }}
                    renderers={{
                      phase: (v) => {
                        const meta = PHASE_BADGE[v] || { label: v || "—", tone: "muted" };
                        return <Badge tone={meta.tone}>{meta.label}</Badge>;
                      },
                      ownerUid: (v, r) =>
                        v && canViewPlayers ? (
                          <Action onClick={() => setProfileUid(String(v))}>
                            {r.ownerNick ? `${r.ownerNick}(${v})` : v}
                          </Action>
                        ) : (
                          r.ownerNick || v || "—"
                        ),
                      roundProgress: (_v, r) => `${Number(r.roundNo || 0)} / ${Number(r.roundLimit || 0)}`,
                      seatProgress: (_v, r) => `${Number(r.seatCount || 0)} / ${Number(r.activeSeats || 0)}`,
                      voting: (v, r) =>
                        v ? (
                          <Badge tone="warn">投票中（同意 {r.dissolveYes}）</Badge>
                        ) : (
                          <span className="record-null">否</span>
                        ),
                    }}
                    action={
                      stableRoomLookup
                        ? (r) => (
                            <Action
                              onClick={() =>
                                setInspectRoom({
                                  kind: "friend",
                                  code: String(r.code),
                                  title: `${r.gameName} · 房号 ${r.code}`,
                                })
                              }
                            >
                              复核牌桌
                            </Action>
                          )
                        : undefined
                    }
                    empty="当前条件下暂无活跃好友桌。"
                  />
                </div>
              )}

              {section === "douniu" && (
                <Table
                  title="活跃房卡牛牛房（近 48 小时未结束）"
                  rows={douniuTables}
                  columns={[
                    "activityId",
                    "inviteCode",
                    "statusLabel",
                    "ownerUid",
                    "groupId",
                    "settledRounds",
                    "createdAt",
                    "lastRoundAt",
                  ]}
                  labels={{
                    activityId: "活动号",
                    inviteCode: "邀请码",
                    statusLabel: "状态",
                    ownerUid: "房主",
                    groupId: "归属俱乐部",
                    settledRounds: "已完局数",
                    createdAt: "创建时间",
                    lastRoundAt: "最近结算",
                  }}
                  renderers={{
                    ownerUid: (v, r) =>
                      v && canViewPlayers ? (
                        <Action onClick={() => setProfileUid(String(v))}>
                          {r.ownerNick ? `${r.ownerNick}(${v})` : v}
                        </Action>
                      ) : (
                        r.ownerNick || v || "—"
                      ),
                    groupId: (v) =>
                      Number(v) > 0 && canViewClubs && ClubOverview ? (
                        <Action onClick={() => setInspectClub(String(v))}>俱乐部 #{v}</Action>
                      ) : Number(v) > 0 ? (
                        `#${v}`
                      ) : (
                        <span className="record-null">大厅私房</span>
                      ),
                  }}
                  action={
                    stableRoomLookup
                      ? (r) => (
                          <Action
                            onClick={() =>
                              setInspectRoom({
                                kind: "activity",
                                code: String(r.activityId),
                                title: `房卡牛牛 · 活动 ${r.activityId}`,
                              })
                            }
                          >
                            查局单
                          </Action>
                        )
                      : undefined
                  }
                  empty="近 48 小时内暂无进行中或等待中的牛牛房间。"
                />
              )}
            </div>
          );
        }}
      </Load>

      {queueRoom && (
        <Dialog
          title={`${queueRoom.gameName}（TID ${queueRoom.tid}）上庄排队队列`}
          onClose={() => setQueueRoom(null)}
        >
          <Table
            title="排队上庄列表"
            rows={queueRoom.bankerQueue || []}
            columns={["uid", "nickName", "served", "retiring"]}
            labels={{ uid: "玩家 UID", nickName: "昵称", served: "已坐庄局数", retiring: "待下庄" }}
            renderers={{
              uid: (v) =>
                v && canViewPlayers ? (
                  <Action onClick={() => { setQueueRoom(null); setProfileUid(String(v)); }}>{v}</Action>
                ) : (
                  v
                ),
              retiring: (v) => (v ? <Badge tone="warn">待下庄</Badge> : <Badge tone="good">在列</Badge>),
            }}
            empty="当前无人排队上庄。"
          />
        </Dialog>
      )}

      {inspectRoom && stableRoomLookup && (
        <Dialog wide title={inspectRoom.title} onClose={() => setInspectRoom(null)}>
          <RoomLookup
            initial={{ kind: inspectRoom.kind, code: inspectRoom.code }}
            identity={identity}
          />
        </Dialog>
      )}

      {inspectClub && ClubOverview && (
        <Dialog wide title={"俱乐部详情 · #" + inspectClub} onClose={() => setInspectClub(null)}>
          <ClubOverview
            groupId={inspectClub}
            identity={identity}
            navigate={navigate}
            RoomLookup={stableRoomLookup}
            Tickets={Tickets}
          />
        </Dialog>
      )}

      {profileUid && canViewPlayers && (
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
    </Panel>
  );
}

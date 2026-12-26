import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Field, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { PlayerProfile } from "./PlayerProfile";

const WINDOWS = { "7": "近 7 天", "14": "近 14 天", "30": "近 30 天" };
const SUB_TABS = {
  tables: "百人桌生态与限红",
  areas: "门区筹码与顶限监控",
  bankers: "真人庄家胜率榜",
  queue: "实时排庄队列",
};

function fmtNum(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return Number(v).toLocaleString("zh-CN");
}

function fmtSigned(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  const n = Number(v);
  return `${n > 0 ? "+" : ""}${n.toLocaleString("zh-CN")}`;
}

function fmtPct(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return `${Number(v).toFixed(1)}%`;
}

/**
 * 百人场庄家生态、门区下注结构与限红利用率监控中心。
 * 严格限定 rooms/ledger 权限，严禁接触底牌 cards 或财务订单，100% support 安全。
 */
export default function HundredEcologyCenter({
  identity,
  navigate = null,
  RoomLookup = null,
  Tickets = null,
  ClubOverview = null,
}) {
  const [days, setDays] = useState("14");
  const [tidDraft, setTidDraft] = useState("");
  const [tid, setTid] = useState("");
  const [section, setSection] = useState("tables");
  const [onlyAlert, setOnlyAlert] = useState(false);
  const [profileUid, setProfileUid] = useState(null);
  const [inspectRoom, setInspectRoom] = useState(null);

  const params = { days, ...(tid ? { tid } : {}) };
  const state = useLoad(query("rooms/hundred-ecology", params));
  const canPlayers = allowed(identity, "players");
  const canRooms = allowed(identity, "rooms");
  const canSettings = allowed(identity, "settings");
  const RoomLookupComp = canRooms ? RoomLookup : null;

  function forceRefresh() {
    state.reload(false, query("rooms/hundred-ecology", { ...params, refresh: "true" }));
  }

  function applyTid(e) {
    e.preventDefault();
    const cleaned = tidDraft.trim();
    if (!cleaned) {
      if (tid === "") state.reload();
      setTid("");
      return;
    }
    if (/^[1-9][0-9]{0,9}$/.test(cleaned)) {
      if (cleaned === tid) state.reload();
      setTid(cleaned);
    }
  }

  return (
    <div className="op-stack">
      <Panel
        title="百人场庄家生态、门区结构与限红利用率"
        hint="追踪龙虎/神兽/百家乐各桌真人坐庄占比、系统庄与真人庄净损益、单门筹码偏斜及限红≥80%触顶频次，辅助调优上庄门槛与单门限红。"
        action={
          <div className="op-inline" style={{ flexWrap: "wrap" }}>
            <Tabs label="统计窗口" items={WINDOWS} value={days} onChange={setDays} />
            <a
              className="op-link"
              href={query("rooms/hundred-ecology.csv", { ...params, section })}
              download
            >
              导出当前分区（CSV）
            </a>
            <Action onClick={forceRefresh}>刷新数据</Action>
          </div>
        }
      >
        <form className="op-filter" onSubmit={applyTid} style={{ marginBottom: 12 }}>
          <Field label="按百人桌号 TID 筛选">
            <input
              type="search"
              inputMode="numeric"
              maxLength={10}
              value={tidDraft}
              placeholder="留空看全部百人桌"
              onChange={(e) => {
                const v = e.target.value.replace(/[^\d]/g, "");
                setTidDraft(v);
                if (!v && tid) setTid("");
              }}
            />
          </Field>
          <Action onClick={applyTid}>筛选桌号</Action>
          {tid && (
            <Action
              onClick={() => {
                setTidDraft("");
                setTid("");
              }}
            >
              查看全桌
            </Action>
          )}
        </form>

        <Load state={state}>
          {(data) => {
            const sum = data.summary || {};
            const tableRows = (data.tables || []).filter(
              (r) => !onlyAlert || r.health === "cap_tight" || r.health === "system_heavy",
            );
            const areaRows = (data.areas || []).filter((r) => !onlyAlert || Boolean(r.skewAlert));
            const bankerRows = data.bankers || [];
            const queueRows = data.queue || [];

            return (
              <div className="op-stack">
                <SummaryStrip
                  label="百人场庄家与限红核心指标"
                  items={[
                    {
                      key: "human",
                      label: "真人坐庄占比",
                      value: fmtPct(sum.humanBankerPct),
                      hint: `真人坐庄 ${fmtNum(sum.humanBankerRounds)} / 封盘 ${fmtNum(sum.closedRounds)} 局${sum.roundsTruncated ? "（近万局样本）" : ""}`,
                      tone: Number(sum.humanBankerPct) < 20 && Number(sum.closedRounds) > 0 ? "warn" : "good",
                      active: section === "tables",
                      onClick: () => setSection("tables"),
                    },
                    {
                      key: "cap",
                      label: "触限红≥80%局数 / 占比",
                      value: `${fmtNum(sum.capHitRounds)} 局 (${fmtPct(sum.capHitPct)})`,
                      hint: `累计下注 ${fmtNum(sum.totalBetChips)} 筹码 · ${fmtNum(sum.totalBetOrders)} 笔`,
                      tone: Number(sum.capHitRounds) > 0 ? "warn" : "good",
                      active: section === "areas",
                      onClick: () => setSection("areas"),
                    },
                    {
                      key: "pnl",
                      label: "系统庄 / 真人庄净损益",
                      value: `${fmtSigned(sum.systemBankerNet)} / ${fmtSigned(sum.humanBankerNet)}`,
                      hint: `窗口活跃真人庄家 ${fmtNum(sum.distinctHumanBankers)} 人`,
                      tone: Number(sum.systemBankerNet) < 0 ? "warn" : "info",
                      active: section === "bankers",
                      onClick: () => setSection("bankers"),
                    },
                    {
                      key: "queue",
                      label: "当前在座/排庄队列",
                      value: `${fmtNum(sum.liveQueueCount)} 人`,
                      hint: `覆盖 ${fmtNum(sum.roomCount)} 张百人常设桌`,
                      tone: "info",
                      active: section === "queue",
                      onClick: () => setSection("queue"),
                    },
                  ]}
                />

                <div className="split-line">
                  <Tabs
                    label="生态分析分区"
                    items={SUB_TABS}
                    badges={{
                      tables: (data.tables || []).filter((r) => r.health === "cap_tight").length,
                      areas: (data.areas || []).filter((r) => r.skewAlert).length,
                      queue: queueRows.length,
                    }}
                    badgeTones={{
                      tables: "warn",
                      areas: "danger",
                      queue: "muted",
                    }}
                    value={section}
                    onChange={(v) => {
                      setSection(v);
                      setOnlyAlert(false);
                    }}
                  />
                  {(section === "tables" || section === "areas") && (
                    <Action onClick={() => setOnlyAlert((v) => !v)}>
                      {onlyAlert ? "显示全部" : "仅看告警项"}
                    </Action>
                  )}
                </div>

                {section === "tables" && (
                  <Table
                    title={`百人场各桌庄家生态与限红压力（${sum.fromDay || ""} ~ ${sum.untilDay || ""}）`}
                    rows={tableRows}
                    columns={[
                      "tid",
                      "gameName",
                      "bankerSeats",
                      "minCapital",
                      "areaLimit",
                      "totalRounds",
                      "humanBankerPct",
                      "totalBetChips",
                      "capHitRounds",
                      "peakAreaUtilPct",
                      "systemBankerNet",
                      "liveQueueDepth",
                      "healthLabel",
                    ]}
                    labels={{
                      tid: "桌号TID",
                      gameName: "玩法",
                      bankerSeats: "庄位",
                      minCapital: "坐庄门槛",
                      areaLimit: "单门限红",
                      totalRounds: "封盘局数",
                      humanBankerPct: "真人坐庄%",
                      totalBetChips: "下注筹码",
                      capHitRounds: "触限红局",
                      peakAreaUtilPct: "峰值利用率",
                      systemBankerNet: "系统庄净损益",
                      liveQueueDepth: "排庄队列",
                      healthLabel: "生态诊断",
                    }}
                    renderers={{
                      humanBankerPct: (v) => fmtPct(v),
                      peakAreaUtilPct: (v) => fmtPct(v),
                      systemBankerNet: (v) => fmtSigned(v),
                      healthLabel: (v, r) => (
                        <Badge
                          tone={
                            r.health === "healthy"
                              ? "good"
                              : r.health === "cap_tight"
                                ? "bad"
                                : r.health === "system_heavy"
                                  ? "warn"
                                  : "muted"
                          }
                        >
                          {v}
                        </Badge>
                      ),
                    }}
                    action={
                      RoomLookupComp || (canRooms && navigate)
                        ? (r) => (
                            <div className="op-inline">
                              {RoomLookupComp && (
                                <Action
                                  onClick={() =>
                                    setInspectRoom({
                                      kind: "hundred",
                                      code: String(r.tid),
                                      title: `${r.gameName} · TID ${r.tid}`,
                                    })
                                  }
                                >
                                  历史局单
                                </Action>
                              )}
                              {canRooms && navigate && (
                                <Action onClick={() => navigate("rooms", { tab: "games" })}>
                                  {canSettings ? "调参" : "查看参数"}
                                </Action>
                              )}
                            </div>
                          )
                        : undefined
                    }
                    empty="统计窗口内暂无百人常设桌数据。"
                  />
                )}

                {section === "areas" && (
                  <Table
                    title="各门区筹码集中度与限红触顶分析"
                    rows={areaRows}
                    columns={[
                      "tid",
                      "gameName",
                      "areaLabel",
                      "betRounds",
                      "betOrders",
                      "totalChips",
                      "chipSharePct",
                      "avgChipsPerRound",
                      "maxRoundChips",
                      "areaLimit",
                      "peakUtilPct",
                      "capHit80Count",
                      "capHit95Count",
                      "skewAlert",
                    ]}
                    labels={{
                      tid: "桌号TID",
                      gameName: "玩法",
                      areaLabel: "门区",
                      betRounds: "下注局数",
                      betOrders: "下注笔数",
                      totalChips: "累计筹码",
                      chipSharePct: "占该桌筹码%",
                      avgChipsPerRound: "局均筹码",
                      maxRoundChips: "单局峰值",
                      areaLimit: "单门限红",
                      peakUtilPct: "峰值利用率",
                      capHit80Count: "≥80%次数",
                      capHit95Count: "≥95%次数",
                      skewAlert: "偏斜/顶限",
                    }}
                    renderers={{
                      chipSharePct: (v) => fmtPct(v),
                      peakUtilPct: (v) => fmtPct(v),
                      skewAlert: (v) => (
                        <Badge tone={v ? "bad" : "good"}>{v ? "需关注" : "正常"}</Badge>
                      ),
                    }}
                    empty="窗口内暂无百人门区下注记录。"
                  />
                )}

                {section === "bankers" && (
                  <Table
                    title="窗口内活跃真人庄家表现与胜率榜"
                    rows={bankerRows}
                    columns={[
                      "uid",
                      "nickName",
                      "banned",
                      "bankerRounds",
                      "tablesServed",
                      "totalNetChips",
                      "winRounds",
                      "winRatePct",
                      "avgNetPerRound",
                      "maxSingleWin",
                      "worstSingleLoss",
                    ]}
                    labels={{
                      uid: "庄家UID",
                      nickName: "昵称",
                      banned: "状态",
                      bankerRounds: "坐庄局数",
                      tablesServed: "桌数",
                      totalNetChips: "净盈亏筹码",
                      winRounds: "胜局",
                      winRatePct: "胜率",
                      avgNetPerRound: "局均盈亏",
                      maxSingleWin: "最大单局赢",
                      worstSingleLoss: "最大单局输",
                    }}
                    renderers={{
                      banned: (v) => <Badge tone={v ? "bad" : "good"}>{v ? "封禁" : "正常"}</Badge>,
                      totalNetChips: (v) => fmtSigned(v),
                      avgNetPerRound: (v) => fmtSigned(v),
                      winRatePct: (v) => fmtPct(v),
                    }}
                    action={
                      canPlayers
                        ? (r) => (
                            <div className="op-inline">
                              <Action onClick={() => setProfileUid(String(r.uid))}>玩家档案</Action>
                              {navigate && (
                                <Action onClick={() => navigate("players", { tab: "relations", uid: String(r.uid) })}>
                                  关联图谱
                                </Action>
                              )}
                            </div>
                          )
                        : undefined
                    }
                    empty="窗口内暂无真人坐庄记录。"
                  />
                )}

                {section === "queue" && (
                  <Table
                    title="当前实时在座与排队上庄队列"
                    rows={queueRows}
                    columns={[
                      "seq",
                      "tid",
                      "gameName",
                      "uid",
                      "nickName",
                      "banned",
                      "served",
                      "maxRounds",
                      "remainingRounds",
                      "statusLabel",
                    ]}
                    labels={{
                      seq: "队序",
                      tid: "桌号TID",
                      gameName: "玩法",
                      uid: "玩家UID",
                      nickName: "昵称",
                      banned: "状态",
                      served: "已坐庄",
                      maxRounds: "连庄上限",
                      remainingRounds: "剩余局",
                      statusLabel: "排庄状态",
                    }}
                    renderers={{
                      banned: (v) => <Badge tone={v ? "bad" : "good"}>{v ? "封禁" : "正常"}</Badge>,
                      statusLabel: (v, r) => (
                        <Badge tone={r.retiring ? "warn" : r.served > 0 ? "good" : "info"}>{v}</Badge>
                      ),
                    }}
                    action={
                      canPlayers
                        ? (r) => <Action onClick={() => setProfileUid(String(r.uid))}>玩家档案</Action>
                        : undefined
                    }
                    empty="当前无真人玩家在座或排队申请上庄。"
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
            RoomLookup={RoomLookupComp || undefined}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
            navigate={navigate}
          />
        </Dialog>
      )}

      {inspectRoom && RoomLookupComp && (
        <Dialog wide title={inspectRoom.title} onClose={() => setInspectRoom(null)}>
          <RoomLookupComp
            identity={identity}
            initial={{ kind: inspectRoom.kind, code: inspectRoom.code }}
          />
        </Dialog>
      )}
    </div>
  );
}

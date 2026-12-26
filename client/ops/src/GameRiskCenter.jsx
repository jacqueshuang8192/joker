import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { PlayerProfile } from "./PlayerProfile";

const WINDOWS = { "24": "近 24 小时", "72": "近 3 天", "168": "近 7 天" };
const SECTIONS = {
  hundredPnl: "百人异常盈亏榜",
  collusionPairs: "庄闲定向输血/伙牌",
  giftPairs: "P2P 金币高频/互刷",
  giftHubs: "星型归集/出分中枢",
  clubVault: "俱乐部保险箱大额清分",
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

export default function GameRiskCenter({ identity, navigate, RoomLookup, Tickets, ClubOverview }) {
  const [windowHours, setWindowHours] = useState("24");
  const [section, setSection] = useState("collusionPairs");
  const [pnlSide, setPnlSide] = useState("winners");
  const [profileUid, setProfileUid] = useState(null);
  const [inspectClub, setInspectClub] = useState(null);

  const state = useLoad(query("workbench/game-risk", { windowHours }));
  const canPlayers = allowed(identity, "players");
  const canClubs = allowed(identity, "clubs");
  const stableRoomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;

  const renderUid = (v, nick) => {
    if (!v) return "—";
    const label = nick ? `${v} (${nick})` : String(v);
    return canPlayers ? (
      <Action onClick={() => setProfileUid(String(v))}>{label}</Action>
    ) : (
      label
    );
  };

  const renderSev = (v) =>
    v === "high" ? (
      <Badge tone="bad">高危</Badge>
    ) : v === "medium" ? (
      <Badge tone="warn">预警</Badge>
    ) : (
      <Badge tone="muted">关注</Badge>
    );

  return (
    <div className="op-stack">
      <Panel
        title="牌局异常盈亏与金币洗分风控中心"
        hint="自动监测百人场超高胜率/极值盈亏账号、真人庄家向闲家定向输血对倒、P2P 金币双向互刷与星型归集中枢（自动交叉核验同 IP 实锤），以及俱乐部保险箱大额清分。"
        action={
          <div className="op-inline">
            <Tabs label="排查窗口" items={WINDOWS} value={windowHours} onChange={setWindowHours} />
            <a
              className="op-link"
              href={query("workbench/game-risk.csv", { windowHours, section })}
              download
            >
              导出当前分区（CSV）
            </a>
            <Action onClick={state.reload}>重新扫描</Action>
          </div>
        }
      >
        <Load state={state}>
          {(data) => {
            const sum = data.summary || {};
            const side = data.douniuSide || {};
            const collusion = data.collusionPairs || [];
            const giftPairs = data.giftPairs || [];
            const giftHubs = data.giftHubs || [];
            const vaultRows = data.clubVaultClearings || [];
            const winners = data.topWinners || [];
            const losers = data.topLosers || [];

            return (
              <div className="op-stack">
                {(sum.hundredTruncated || sum.giftTruncated) && (
                  <div className="feedback is-warn" role="status">
                    <span>
                      窗口内流水量较大，已自动保护性截断样本（百人局上限 10,000 局、互赠记录上限 20,000 笔），优先覆盖最近时段。
                    </span>
                  </div>
                )}

                <SummaryStrip
                  label="牌局与资金流风控概览"
                  items={[
                    {
                      key: "high",
                      label: "高危风险命中",
                      value: Number(sum.highAlerts || 0),
                      hint: `起始 ${data.since || ""}`,
                      tone: Number(sum.highAlerts || 0) > 0 ? "bad" : "good",
                    },
                    {
                      key: "collusion",
                      label: "疑似庄闲输血对",
                      value: collusion.length,
                      hint: `已析百人局 ${fmtNum(sum.analyzedHundredRounds)} 局`,
                      tone: collusion.length > 0 ? "warn" : "good",
                      active: section === "collusionPairs",
                      onClick: () => setSection("collusionPairs"),
                    },
                    {
                      key: "gift",
                      label: "可疑互赠 / 星型中枢",
                      value: `${giftPairs.length} 对 / ${giftHubs.length} 号`,
                      hint: "支持同 IP 与双向互刷识别",
                      tone: giftPairs.length + giftHubs.length > 0 ? "warn" : "good",
                      active: section === "giftPairs",
                      onClick: () => setSection("giftPairs"),
                    },
                    {
                      key: "sysSide",
                      label: "百人系统庄 / 牛牛外围",
                      value: fmtSigned(sum.hundredSystemNet),
                      hint: `外围 ${fmtSigned(side.netDelta)}（最差单局 ${fmtSigned(side.worstSingleLoss)}）`,
                      tone: Number(sum.hundredSystemNet || 0) < 0 || Number(side.netDelta || 0) < 0 ? "bad" : "good",
                    },
                  ]}
                />

                <Tabs
                  label="牌局与洗分风控分区"
                  items={SECTIONS}
                  badges={{
                    collusionPairs: collusion.length,
                    giftPairs: giftPairs.length,
                    giftHubs: giftHubs.length,
                    clubVault: vaultRows.length,
                  }}
                  badgeTones={{
                    collusionPairs: collusion.length > 0 ? "danger" : "muted",
                    giftPairs: giftPairs.length > 0 ? "warn" : "muted",
                    giftHubs: giftHubs.length > 0 ? "danger" : "muted",
                    clubVault: "muted",
                  }}
                  value={section}
                  onChange={setSection}
                />

                {section === "hundredPnl" && (
                  <div className="op-stack">
                    <Tabs
                      label="盈亏榜单方向"
                      items={{ winners: `百人大额赢家 Top ${winners.length}`, losers: `百人大额输家 Top ${losers.length}` }}
                      value={pnlSide}
                      onChange={setPnlSide}
                    />
                    <Table
                      title={pnlSide === "winners" ? "百人场大额赢家与高胜率预警" : "百人场大额输家"}
                      rows={pnlSide === "winners" ? winners : losers}
                      columns={[
                        "severity",
                        "uid",
                        "rounds",
                        "wins",
                        "winRatePct",
                        "netChips",
                        pnlSide === "winners" ? "maxSingleWin" : "worstSingleLoss",
                        "bankerRounds",
                        "lastIp",
                      ]}
                      labels={{
                        severity: "等级",
                        uid: "玩家",
                        rounds: "参与局数",
                        wins: "胜局",
                        winRatePct: "胜率",
                        netChips: "净盈亏筹码",
                        maxSingleWin: "最大单局赢",
                        worstSingleLoss: "最大单局亏",
                        bankerRounds: "上庄局",
                        lastIp: "最近登录 IP",
                      }}
                      renderers={{
                        severity: renderSev,
                        uid: (v, r) => renderUid(v, r.nickName),
                        winRatePct: (v) => `${Number(v || 0).toFixed(1)}%`,
                        netChips: (v) => <strong>{fmtSigned(v)}</strong>,
                        maxSingleWin: (v) => fmtNum(v),
                        worstSingleLoss: (v) => fmtSigned(v),
                      }}
                      empty="统计窗口内无百人场盈亏异常记录。"
                    />
                  </div>
                )}

                {section === "collusionPairs" && (
                  <Table
                    title="百人场真人庄家 → 受益闲家定向输血对倒嫌疑"
                    rows={collusion}
                    columns={["severity", "bankerUid", "bettorUid", "sharedRounds", "transferredChips", "bankerTotalLoss", "sameIp"]}
                    labels={{
                      severity: "风险",
                      bankerUid: "真人庄家",
                      bettorUid: "受益闲家",
                      sharedRounds: "同局定向次数",
                      transferredChips: "估算流入筹码",
                      bankerTotalLoss: "庄家同局总亏",
                      sameIp: "同 IP 核验",
                    }}
                    renderers={{
                      severity: renderSev,
                      bankerUid: (v, r) => renderUid(v, r.bankerNick),
                      bettorUid: (v, r) => renderUid(v, r.bettorNick),
                      transferredChips: (v) => <strong>{fmtNum(v)}</strong>,
                      bankerTotalLoss: (v) => fmtNum(v),
                      sameIp: (v, r) =>
                        v ? <Badge tone="bad">同 IP ({r.sharedIp})</Badge> : <Badge tone="muted">不同 IP</Badge>,
                    }}
                    empty="窗口内未发现百人场真人庄闲定向输血异常。"
                  />
                )}

                {section === "giftPairs" && (
                  <Table
                    title="P2P 金币高频互赠与双向互刷对"
                    rows={giftPairs}
                    columns={["severity", "senderUid", "receiverUid", "txCount", "totalGold", "reverseGold", "sameIp", "lastAt"]}
                    labels={{
                      severity: "风险",
                      senderUid: "转出玩家",
                      receiverUid: "接收玩家",
                      txCount: "转出笔数",
                      totalGold: "累计转出金币",
                      reverseGold: "反向回流",
                      sameIp: "同 IP 核验",
                      lastAt: "最近时间",
                    }}
                    renderers={{
                      severity: renderSev,
                      senderUid: (v, r) => renderUid(v, r.senderNick),
                      receiverUid: (v, r) => renderUid(v, r.receiverNick),
                      totalGold: (v) => <strong>{fmtNum(v)}</strong>,
                      reverseGold: (v, r) =>
                        r.bidirectional ? (
                          <Badge tone="warn">回流 {fmtNum(v)} ({r.reverseCount}笔)</Badge>
                        ) : (
                          "—"
                        ),
                      sameIp: (v, r) =>
                        v ? <Badge tone="bad">同 IP ({r.sharedIp})</Badge> : <Badge tone="muted">不同 IP</Badge>,
                    }}
                    empty="窗口内未发现可疑 P2P 金币互赠对。"
                  />
                )}

                {section === "giftHubs" && (
                  <Table
                    title="P2P 星型归集（多对一）与集中分发（一对多）中枢"
                    rows={giftHubs}
                    columns={["severity", "label", "uid", "peerCount", "txCount", "totalGold", "state", "lastIp"]}
                    labels={{
                      severity: "风险",
                      label: "形态特征",
                      uid: "核心账号",
                      peerCount: "对手人数",
                      txCount: "总笔数",
                      totalGold: "累计金币",
                      state: "状态",
                      lastIp: "最近 IP",
                    }}
                    renderers={{
                      severity: renderSev,
                      uid: (v, r) => renderUid(v, r.nickName),
                      totalGold: (v) => <strong>{fmtNum(v)}</strong>,
                      state: (v) =>
                        String(v) === "0" ? <Badge tone="bad">已封禁</Badge> : <Badge tone="good">正常</Badge>,
                    }}
                    empty="窗口内未发现 >=3 名对手的星型资金中枢。"
                  />
                )}

                {section === "clubVault" && (
                  <Table
                    title="俱乐部保险箱高频 / 大额清分记录 Top 20"
                    rows={vaultRows}
                    columns={["clubId", "operatorUid", "targetUid", "clearCount", "totalAmount", "lastAt"]}
                    labels={{
                      clubId: "俱乐部",
                      operatorUid: "清分操作人",
                      targetUid: "目标成员",
                      clearCount: "清分次数",
                      totalAmount: "累计清分额",
                      lastAt: "最近时间",
                    }}
                    renderers={{
                      clubId: (v, r) =>
                        v && canClubs && ClubOverview ? (
                          <Action onClick={() => setInspectClub(v)}>
                            #{v} {r.clubName || ""}
                          </Action>
                        ) : (
                          `#${v} ${r.clubName || ""}`
                        ),
                      operatorUid: (v, r) => renderUid(v, r.operatorNick),
                      targetUid: (v, r) => renderUid(v, r.targetNick),
                      totalAmount: (v) => <strong>{fmtNum(v)}</strong>,
                    }}
                    empty="窗口内无俱乐部保险箱清分记录。"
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

      {inspectClub && canClubs && ClubOverview && (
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
    </div>
  );
}

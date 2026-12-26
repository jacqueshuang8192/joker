import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Field, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";

const WINDOWS = { "7": "近 7 天", "14": "近 14 天", "30": "近 30 天" };
const SUB_TABS = {
  unions: "联盟生态总览",
  overlap: "跨俱乐部玩家重合",
  ghosts: "僵尸与高机器人俱乐部",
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
 * 联盟生态汇总、跨俱乐部玩家重叠与僵尸俱乐部治理中心。
 * 严格限定 clubs 模块，零财务订单/代理字段，可安全向 support 开放。
 */
export default function UnionGovernance({
  identity,
  onOpenOverview = null,
  onOpenPartnerAudit = null,
  PlayerProfile = null,
  RoomLookup = null,
  Tickets = null,
  ClubOverview = null,
  navigate = null,
}) {
  const [days, setDays] = useState("30");
  const [minShared, setMinShared] = useState("2");
  const [section, setSection] = useState("unions");
  const [onlyHighRisk, setOnlyHighRisk] = useState(false);
  const [profileUid, setProfileUid] = useState(null);

  const params = { days, minShared };
  const state = useLoad(query("workbench/clubs/union-governance", params));
  const canPlayers = allowed(identity, "players") && Boolean(PlayerProfile);
  const stableRoomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;

  function switchSection(next) {
    setSection(next);
    setOnlyHighRisk(false);
  }

  function forceRefresh() {
    state.reload(false, query("workbench/clubs/union-governance", { ...params, refresh: "true" }));
  }

  return (
    <div className="op-stack">
      <Panel
        title="联盟生态、跨俱乐部重合与僵尸群治理"
        hint="从联盟视角汇总成员俱乐部活跃度与抽水，识别跨俱乐部真人高度重合（疑似换皮/同伙引流）及窗口零开局、高机器人占比、沉睡积分池的异常俱乐部。"
        action={
          <div className="op-inline" style={{ flexWrap: "wrap" }}>
            <Tabs label="统计窗口" items={WINDOWS} value={days} onChange={setDays} />
            <a
              className="op-link"
              href={query("workbench/clubs/union-governance.csv", { ...params, section })}
              download
            >
              导出当前分区（CSV）
            </a>
            <Action onClick={forceRefresh}>刷新数据</Action>
          </div>
        }
      >
        <div className="op-filter" style={{ marginBottom: 12 }}>
          <Field label="跨群重合阈值（≥真人）">
            <select value={minShared} onChange={(e) => setMinShared(e.target.value)}>
              <option value="2">≥ 2 人</option>
              <option value="3">≥ 3 人</option>
              <option value="5">≥ 5 人</option>
              <option value="10">≥ 10 人</option>
            </select>
          </Field>
        </div>
        <Load state={state}>
          {(data) => {
            const sum = data.summary || {};
            const unionRows = (data.unions || []).filter(
              (r) => !onlyHighRisk || r.health !== "active",
            );
            const overlapRows = (data.overlapPairs || []).filter(
              (r) => !onlyHighRisk || r.severity === "high" || Boolean(r.sameOwner),
            );
            const multiPlayers = data.multiClubPlayers || [];
            const ghostRows = (data.ghostClubs || []).filter(
              (r) => !onlyHighRisk || r.risk === "high",
            );

            return (
              <div className="op-stack">
                <SummaryStrip
                  label="联盟生态与跨群治理核心指标"
                  items={[
                    {
                      key: "unions",
                      label: "活跃联盟 / 总联盟",
                      value: `${fmtNum(sum.activeUnions)} / ${fmtNum(sum.totalUnions)}`,
                      hint: `已入盟俱乐部 ${fmtNum(sum.clubsInUnionCount)} / ${fmtNum(sum.totalClubs)} · 空联盟 ${fmtNum(sum.emptyUnions)}`,
                      tone: Number(sum.emptyUnions) > 0 ? "warn" : "info",
                      active: section === "unions",
                      onClick: () => switchSection("unions"),
                    },
                    {
                      key: "overlap",
                      label: "跨群重合俱乐部对 / 多群玩家",
                      value: `${fmtNum(sum.overlapPairCount)} 对 / ${fmtNum(sum.multiClubPlayerCount)} 人`,
                      hint: `样本真人关系 ${fmtNum(sum.membershipSampleSize)} 条${sum.membershipSampleTruncated ? "（近2万尾窗）" : ""}`,
                      tone: Number(sum.overlapPairCount) > 0 ? "warn" : "good",
                      active: section === "overlap",
                      onClick: () => switchSection("overlap"),
                    },
                    {
                      key: "ghosts",
                      label: "窗口零开局 / 高机器人群",
                      value: `${fmtNum(sum.zeroActivityClubs)} / ${fmtNum(sum.highRobotClubs)}`,
                      hint: `沉睡积分池俱乐部 ${fmtNum(sum.dormantPoolClubs)} 个`,
                      tone: Number(sum.highRobotClubs) > 0 || Number(sum.dormantPoolClubs) > 0 ? "bad" : "info",
                      active: section === "ghosts",
                      onClick: () => switchSection("ghosts"),
                    },
                    {
                      key: "dormantPool",
                      label: "沉睡俱乐部锁仓积分",
                      value: fmtNum(sum.totalDormantPoolPoints),
                      hint: `统计周期 ${sum.fromDay || ""} ~ ${sum.untilDay || ""}`,
                      tone: Number(sum.totalDormantPoolPoints) > 0 ? "warn" : "good",
                      active: section === "ghosts",
                      onClick: () => switchSection("ghosts"),
                    },
                  ]}
                />

                <div className="split-line">
                  <Tabs
                    label="治理维度"
                    items={SUB_TABS}
                    badges={{
                      unions: Number(sum.emptyUnions || 0),
                      overlap: Number(sum.overlapPairCount || 0),
                      ghosts: (data.ghostClubs || []).length,
                    }}
                    badgeTones={{
                      unions: Number(sum.emptyUnions || 0) > 0 ? "warn" : "muted",
                      overlap: Number(sum.overlapPairCount || 0) > 0 ? "warn" : "muted",
                      ghosts: Number(sum.dormantPoolClubs || 0) + Number(sum.highRobotClubs || 0) > 0 ? "danger" : "warn",
                    }}
                    value={section}
                    onChange={switchSection}
                  />
                  <Action onClick={() => setOnlyHighRisk((v) => !v)}>
                    {onlyHighRisk ? "显示全部条目" : "仅看重点风险项"}
                  </Action>
                </div>

                {section === "unions" && (
                  <Table
                    title="联盟生态活跃与成员俱乐部汇总"
                    rows={unionRows}
                    columns={[
                      "unionId",
                      "unionName",
                      "clubCount",
                      "activeClubCount",
                      "unionMembers",
                      "unionPartners",
                      "windowRounds",
                      "windowRooms",
                      "windowFeeTotal",
                      "totalPointPool",
                      "healthLabel",
                      "createdAt",
                    ]}
                    labels={{
                      unionId: "联盟ID",
                      unionName: "联盟名称",
                      clubCount: "成员群数",
                      activeClubCount: "活跃群数",
                      unionMembers: "联盟成员",
                      unionPartners: "合伙人数",
                      windowRounds: "窗口完局",
                      windowRooms: "窗口开桌",
                      windowFeeTotal: "窗口抽水",
                      totalPointPool: "下属积分池",
                      healthLabel: "运行态势",
                      createdAt: "创建时间",
                    }}
                    renderers={{
                      healthLabel: (v, r) => (
                        <Badge
                          tone={
                            r.health === "active"
                              ? "good"
                              : r.health === "dormant"
                                ? "warn"
                                : "muted"
                          }
                        >
                          {v}
                        </Badge>
                      ),
                    }}
                    empty={onlyHighRisk ? "所有联盟当前均处于活跃运行状态。" : "当前暂无联盟配置记录。"}
                  />
                )}

                {section === "overlap" && (
                  <div className="op-stack">
                    <Table
                      title="跨俱乐部真人玩家重合对（按重合人数降序）"
                      rows={overlapRows}
                      columns={[
                        "clubAName",
                        "clubAMembers",
                        "clubBName",
                        "clubBMembers",
                        "sharedPlayers",
                        "jaccardPct",
                        "sameOwner",
                        "severityLabel",
                      ]}
                      labels={{
                        clubAName: "俱乐部 A",
                        clubAMembers: "A 真人样本",
                        clubBName: "俱乐部 B",
                        clubBMembers: "B 真人样本",
                        sharedPlayers: "重合真人数",
                        jaccardPct: "Jaccard 重合率",
                        sameOwner: "同盟主",
                        severityLabel: "重合级别",
                      }}
                      renderers={{
                        jaccardPct: (v) => fmtPct(v),
                        sameOwner: (v) => (v ? <Badge tone="warn">同盟主</Badge> : "否"),
                        severityLabel: (v, r) => (
                          <Badge
                            tone={
                              r.severity === "high"
                                ? "bad"
                                : r.severity === "medium"
                                  ? "warn"
                                  : "info"
                            }
                          >
                            {v}
                          </Badge>
                        ),
                      }}
                      action={
                        onOpenOverview
                          ? (r) => (
                              <div className="op-inline">
                                <Action onClick={() => onOpenOverview(r.clubAId)}>查 A 群</Action>
                                <Action onClick={() => onOpenOverview(r.clubBId)}>查 B 群</Action>
                              </div>
                            )
                          : undefined
                      }
                      empty={`未检测到重合真人数 ≥ ${minShared} 人的俱乐部对。`}
                    />

                    <Table
                      title="高频跨群真人玩家（加入 ≥ 2 个俱乐部）"
                      rows={multiPlayers}
                      columns={["uid", "nickName", "banned", "clubCount", "clubsSummary"]}
                      labels={{
                        uid: "玩家UID",
                        nickName: "昵称",
                        banned: "状态",
                        clubCount: "加入俱乐部数",
                        clubsSummary: "所在俱乐部摘要",
                      }}
                      renderers={{
                        banned: (v) => (
                          <Badge tone={v ? "bad" : "good"}>{v ? "已封禁" : "正常"}</Badge>
                        ),
                      }}
                      action={
                        canPlayers
                          ? (r) => (
                              <Action onClick={() => setProfileUid(String(r.uid))}>玩家档案</Action>
                            )
                          : undefined
                      }
                      empty="当前样本内暂无跨多个俱乐部的真人玩家。"
                    />
                  </div>
                )}

                {section === "ghosts" && (
                  <Table
                    title="僵尸、高机器人占比与沉睡积分池俱乐部治理清单"
                    rows={ghostRows}
                    columns={[
                      "groupId",
                      "groupName",
                      "ownerUid",
                      "ownerNick",
                      "inUnion",
                      "realMembers",
                      "robotMembers",
                      "robotRatioPct",
                      "windowRounds",
                      "totalPointsLocked",
                      "flags",
                      "riskLabel",
                    ]}
                    labels={{
                      groupId: "俱乐部ID",
                      groupName: "名称",
                      ownerUid: "盟主UID",
                      ownerNick: "盟主昵称",
                      inUnion: "入盟",
                      realMembers: "真人",
                      robotMembers: "机器人",
                      robotRatioPct: "机器人占比",
                      windowRounds: "窗口完局",
                      totalPointsLocked: "锁仓总积分",
                      flags: "诊断标签",
                      riskLabel: "治理级别",
                    }}
                    renderers={{
                      robotRatioPct: (v) => fmtPct(v),
                      riskLabel: (v, r) => (
                        <Badge
                          tone={
                            r.risk === "high"
                              ? "bad"
                              : r.risk === "medium"
                                ? "warn"
                                : "info"
                          }
                        >
                          {v}
                        </Badge>
                      ),
                    }}
                    action={
                      onOpenOverview || onOpenPartnerAudit
                        ? (r) => (
                            <div className="op-inline">
                              {onOpenOverview && (
                                <Action onClick={() => onOpenOverview(r.groupId)}>概览</Action>
                              )}
                              {onOpenPartnerAudit && (
                                <Action onClick={() => onOpenPartnerAudit(r.groupId)}>合伙人树</Action>
                              )}
                            </div>
                          )
                        : undefined
                    }
                    empty={onlyHighRisk ? "未发现重点高风险僵尸或高机器人俱乐部。" : "当前所有俱乐部活跃度与机器人比例正常。"}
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

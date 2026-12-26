import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Field, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { PlayerProfile } from "./PlayerProfile";

const WINDOWS = { "7": "近 7 天", "14": "近 14 天", "30": "近 30 天" };

function fmtNum(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return Number(v).toLocaleString("zh-CN");
}

function fmtPct(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return `${Number(v).toFixed(1)}%`;
}

/**
 * 双门户：代理直属会员房卡耗损、活跃补卡商机与派卡动销诊断中心。
 * - mode="ops"（agents/ledger 权限）：支持全服/指定代理检索，含 topAgents 动销效率榜；
 * - mode="agency"（代理自助门户）：严格锁定本人直属会员，支持一键带参跳转“派发房卡”补卡，严禁展示他人或全局数据。
 */
export default function AgentMemberCardBurn({
  mode = "ops",
  identity = null,
  navigate = null,
  onQuickDispatch = null,
  RoomLookup = null,
  Tickets = null,
  ClubOverview = null,
}) {
  const isOps = mode === "ops";
  const [days, setDays] = useState("14");
  const [agentDraft, setAgentDraft] = useState("");
  const [agentId, setAgentId] = useState("");
  const [section, setSection] = useState(isOps ? "topAgents" : "replenishLeads");
  const [onlyRisk, setOnlyRisk] = useState(false);
  const [profileUid, setProfileUid] = useState(null);

  const basePath = isOps ? "workbench/finance/agent-member-burn" : "agency/member-card-burn";
  const params = { days, ...(isOps && agentId ? { agentId } : {}) };
  const state = useLoad(query(basePath, params));

  const canPlayers = isOps && allowed(identity, "players");
  const stableRoomLookup = isOps && allowed(identity, "rooms") ? RoomLookup : undefined;

  const subTabs = isOps
    ? {
        topAgents: "代理派卡动销榜",
        replenishLeads: "高优先补卡商机",
        dispatchAudit: "派卡动销与囤卡预警",
        heavyBurners: "高频开房主力会员",
      }
    : {
        replenishLeads: "活跃低卡补卡商机",
        dispatchAudit: "派卡动销与未耗核验",
        heavyBurners: "高频开房主力房主",
      };

  function forceRefresh() {
    state.reload(false, query(basePath, { ...params, ...(isOps ? { refresh: "true" } : {}) }));
  }

  function applyAgent(e) {
    e.preventDefault();
    const cleaned = agentDraft.trim();
    if (!cleaned) {
      if (agentId === "") state.reload();
      setAgentId("");
      return;
    }
    if (/^[1-9][0-9]{0,11}$/.test(cleaned)) {
      if (cleaned === agentId) state.reload();
      setAgentId(cleaned);
    }
  }

  return (
    <div className="op-stack">
      <Panel
        title={isOps ? "代理会员房卡耗损、补卡商机与派卡动销诊断" : "直属会员活跃补卡商机与派卡动销诊断"}
        hint={
          isOps
            ? "联动好友桌与斗牛 302 建房耗卡、玩家实时房卡余额及代理手工派卡记录，识别断卡活跃玩家商机与大额派卡零消耗囤卡风险。"
            : "实时识别您名下正在活跃约局但房卡告急的直属会员（支持一键预填补卡），并跟踪已派发房卡的实际动销率与高频开房大户。"
        }
        action={
          <div className="op-inline" style={{ flexWrap: "wrap" }}>
            <Tabs label="统计窗口" items={WINDOWS} value={days} onChange={setDays} />
            <a className="op-link" href={query(`${basePath}.csv`, { ...params, section })} download>
              导出当前分区（CSV）
            </a>
            <Action onClick={forceRefresh}>刷新数据</Action>
          </div>
        }
      >
        {isOps && (
          <form className="op-filter" onSubmit={applyAgent} style={{ marginBottom: 12 }}>
            <Field label="按代理 ID 筛选">
              <input
                type="search"
                inputMode="numeric"
                maxLength={12}
                value={agentDraft}
                placeholder="留空看全服在业代理"
                onChange={(e) => {
                  const v = e.target.value.replace(/[^\d]/g, "");
                  setAgentDraft(v);
                  if (!v && agentId) setAgentId("");
                }}
              />
            </Field>
            <Action onClick={applyAgent}>筛选代理</Action>
            {agentId && (
              <Action
                onClick={() => {
                  setAgentDraft("");
                  setAgentId("");
                }}
              >
                重置全服
              </Action>
            )}
          </form>
        )}

        <Load state={state}>
          {(data) => {
            const sum = data.summary || {};
            const topAgents = (data.topAgents || []).filter(
              (r) => !onlyRisk || Number(r.hoardingCount) > 0 || Number(r.lowCardLeads) >= 3,
            );
            const leads = (data.replenishLeads || []).filter(
              (r) => !onlyRisk || r.urgency === "urgent",
            );
            const audits = (data.dispatchAudit || []).filter(
              (r) => !onlyRisk || r.status === "hoarding_risk",
            );
            const burners = data.heavyBurners || [];

            return (
              <div className="op-stack">
                <SummaryStrip
                  label="会员房卡耗损与派卡动销核心指标"
                  items={[
                    {
                      key: "leads",
                      label: "活跃低卡补卡商机",
                      value: `${fmtNum(sum.replenishLeadCount)} 人（急补 ${fmtNum(sum.urgentLeadCount)}）`,
                      hint: `活跃直属会员 ${fmtNum(sum.activeMembers)} / 抽样 ${fmtNum(sum.sampledMembers)} 人`,
                      tone: Number(sum.urgentLeadCount) > 0 ? "warn" : "good",
                      active: section === "replenishLeads",
                      onClick: () => setSection("replenishLeads"),
                    },
                    {
                      key: "activation",
                      label: "派卡有效动销率",
                      value: fmtPct(sum.dispatchActivationPct),
                      hint: `窗口共派 ${fmtNum(sum.windowDispatchedCards)} 张 → ${fmtNum(sum.dispatchedMembers)} 人`,
                      tone: Number(sum.dispatchActivationPct) >= 60 ? "good" : "warn",
                      active: section === "dispatchAudit",
                      onClick: () => setSection("dispatchAudit"),
                    },
                    {
                      key: "hoarding",
                      label: "疑似囤卡/未耗预警",
                      value: `${fmtNum(sum.hoardingRiskCount)} 人`,
                      hint: "单窗获派 ≥20 张且零牌局活动、余卡未消耗",
                      tone: Number(sum.hoardingRiskCount) > 0 ? "bad" : "good",
                      active: section === "dispatchAudit" && onlyRisk,
                      onClick: () => {
                        setSection("dispatchAudit");
                        setOnlyRisk(Number(sum.hoardingRiskCount) > 0);
                      },
                    },
                    {
                      key: "rooms",
                      label: isOps ? "窗口建房总数 / 会员自充" : "窗口建房 / 本人当前库存",
                      value: isOps
                        ? `${fmtNum(sum.totalHostedRooms)} 房 / ¥${sum.memberPaidYuan || "0.00"}`
                        : `${fmtNum(sum.totalHostedRooms)} 房 / ${fmtNum(sum.selfCardStock)} 张`,
                      hint: `${sum.fromDay || ""} ~ ${sum.untilDay || ""}`,
                      tone: "info",
                      active: section === "heavyBurners",
                      onClick: () => setSection("heavyBurners"),
                    },
                  ]}
                />

                <div className="split-line">
                  <Tabs
                    label="动销分析分区"
                    items={subTabs}
                    badges={{
                      replenishLeads: Number(sum.urgentLeadCount || 0),
                      dispatchAudit: Number(sum.hoardingRiskCount || 0),
                      heavyBurners: burners.length,
                    }}
                    badgeTones={{
                      replenishLeads: Number(sum.urgentLeadCount || 0) > 0 ? "warn" : "muted",
                      dispatchAudit: Number(sum.hoardingRiskCount || 0) > 0 ? "danger" : "muted",
                      heavyBurners: "muted",
                    }}
                    value={section}
                    onChange={(v) => {
                      setSection(v);
                      setOnlyRisk(false);
                    }}
                  />
                  {section !== "heavyBurners" && (
                    <Action onClick={() => setOnlyRisk((v) => !v)}>
                      {onlyRisk
                        ? "显示全部"
                        : section === "replenishLeads"
                          ? "仅看断卡急补"
                          : section === "dispatchAudit"
                            ? "仅看疑似囤卡"
                            : "仅看风险/高商机代理"}
                    </Action>
                  )}
                </div>

                {isOps && section === "topAgents" && (
                  <Table
                    title="在业代理会员耗卡商机与派卡动销效率榜"
                    rows={topAgents}
                    columns={[
                      "agentId",
                      "username",
                      "cardStock",
                      "boundMembers",
                      "activeMembers",
                      "lowCardLeads",
                      "windowDispatched",
                      "activatedDispatchPct",
                      "hoardingCount",
                      "memberPaidYuan",
                      "efficiencyLabel",
                    ]}
                    labels={{
                      agentId: "代理ID",
                      username: "代理账号",
                      cardStock: "当前库存",
                      boundMembers: "直属会员",
                      activeMembers: "活跃会员",
                      lowCardLeads: "补卡商机",
                      windowDispatched: "窗口派卡",
                      activatedDispatchPct: "动销率",
                      hoardingCount: "囤卡预警",
                      memberPaidYuan: "会员自充(元)",
                      efficiencyLabel: "动销诊断",
                    }}
                    renderers={{
                      activatedDispatchPct: (v) => fmtPct(v),
                      efficiencyLabel: (v, r) => (
                        <Badge
                          tone={
                            Number(r.hoardingCount) > 0
                              ? "bad"
                              : Number(r.lowCardLeads) >= 3
                                ? "warn"
                                : "good"
                          }
                        >
                          {v}
                        </Badge>
                      ),
                    }}
                    action={(r) => (
                      <Action
                        onClick={() => {
                          setAgentDraft(String(r.agentId));
                          setAgentId(String(r.agentId));
                          setSection("replenishLeads");
                        }}
                      >
                        下钻会员
                      </Action>
                    )}
                    empty="统计窗口内暂无活跃代理会员耗卡数据。"
                  />
                )}

                {section === "replenishLeads" && (
                  <Table
                    title="活跃低余卡直属会员补卡商机（仅展示正常在用账号）"
                    rows={leads}
                    columns={[
                      ...(isOps ? ["agentId", "agentUsername"] : []),
                      "uid",
                      "nickName",
                      "cardBalance",
                      "friendTables",
                      "hostedRooms",
                      "estCardBurn",
                      "dispatchedCards",
                      "paidYuan",
                      "suggestedCards",
                      "urgencyLabel",
                      "lastLoginAt",
                    ]}
                    labels={{
                      agentId: "代理ID",
                      agentUsername: "所属代理",
                      uid: "玩家UID",
                      nickName: "昵称",
                      cardBalance: "当前余卡",
                      friendTables: "好友桌",
                      hostedRooms: "建房数",
                      estCardBurn: "估算耗卡",
                      dispatchedCards: "窗口获派",
                      paidYuan: "自充(元)",
                      suggestedCards: "建议补卡",
                      urgencyLabel: "紧迫度",
                      lastLoginAt: "最近登录",
                    }}
                    renderers={{
                      urgencyLabel: (v, r) => (
                        <Badge
                          tone={
                            r.urgency === "urgent" ? "bad" : r.urgency === "soon" ? "warn" : "info"
                          }
                        >
                          {v}
                        </Badge>
                      ),
                    }}
                    action={
                      !isOps && onQuickDispatch
                        ? (r) => (
                            <Action
                              onClick={() =>
                                onQuickDispatch(
                                  r.uid,
                                  r.suggestedCards,
                                  `活跃低卡及时补卡（当前余卡 ${r.cardBalance} 张）`,
                                )
                              }
                            >
                              一键补卡
                            </Action>
                          )
                        : canPlayers
                          ? (r) => <Action onClick={() => setProfileUid(String(r.uid))}>玩家档案</Action>
                          : undefined
                    }
                    empty="窗口内暂无处于低余卡状态的活跃直属会员。"
                  />
                )}

                {section === "dispatchAudit" && (
                  <Table
                    title="窗口内代理派卡动销核验与疑似囤卡预警"
                    rows={audits}
                    columns={[
                      ...(isOps ? ["agentId", "agentUsername"] : []),
                      "uid",
                      "nickName",
                      "banned",
                      "dispatchCount",
                      "dispatchedCards",
                      "cardBalance",
                      "activityCount",
                      "hostedRooms",
                      "paidYuan",
                      "statusLabel",
                      "lastDispatchAt",
                    ]}
                    labels={{
                      agentId: "代理ID",
                      agentUsername: "所属代理",
                      uid: "玩家UID",
                      nickName: "昵称",
                      banned: "状态",
                      dispatchCount: "派卡次数",
                      dispatchedCards: "窗口获派",
                      cardBalance: "当前余卡",
                      activityCount: "活跃局数",
                      hostedRooms: "建房数",
                      paidYuan: "自充(元)",
                      statusLabel: "动销结论",
                      lastDispatchAt: "最近派卡",
                    }}
                    renderers={{
                      banned: (v) => <Badge tone={v ? "bad" : "good"}>{v ? "封禁" : "正常"}</Badge>,
                      statusLabel: (v, r) => (
                        <Badge
                          tone={
                            r.status === "hoarding_risk"
                              ? "bad"
                              : r.status === "active_burn"
                                ? "good"
                                : "warn"
                          }
                        >
                          {v}
                        </Badge>
                      ),
                    }}
                    action={
                      canPlayers
                        ? (r) => <Action onClick={() => setProfileUid(String(r.uid))}>玩家档案</Action>
                        : undefined
                    }
                    empty="窗口内暂无代理库存派发房卡记录。"
                  />
                )}

                {section === "heavyBurners" && (
                  <Table
                    title="窗口内高频开房主力房主与房卡消耗排行"
                    rows={burners}
                    columns={[
                      ...(isOps ? ["agentId", "agentUsername"] : []),
                      "uid",
                      "nickName",
                      "friendTables",
                      "friendHosted",
                      "douniuHosted",
                      "hostedRooms",
                      "estCardBurn",
                      "cardBalance",
                      "dispatchedCards",
                      "paidOrders",
                      "paidYuan",
                      "lastLoginAt",
                    ]}
                    labels={{
                      agentId: "代理ID",
                      agentUsername: "所属代理",
                      uid: "玩家UID",
                      nickName: "昵称",
                      friendTables: "好友桌",
                      friendHosted: "好友建房",
                      douniuHosted: "牛牛建房",
                      hostedRooms: "总建房",
                      estCardBurn: "估算耗卡",
                      cardBalance: "当前余卡",
                      dispatchedCards: "窗口获派",
                      paidOrders: "自充单",
                      paidYuan: "自充(元)",
                      lastLoginAt: "最近登录",
                    }}
                    action={
                      !isOps && onQuickDispatch
                        ? (r) => (
                            <Action
                              onClick={() =>
                                onQuickDispatch(
                                  r.uid,
                                  Math.max(20, Number(r.estCardBurn) || 20),
                                  "高频开房主力房主关怀补卡",
                                )
                              }
                            >
                              派卡维护
                            </Action>
                          )
                        : canPlayers
                          ? (r) => <Action onClick={() => setProfileUid(String(r.uid))}>玩家档案</Action>
                          : undefined
                    }
                    empty="窗口内暂无高频开房主力会员记录。"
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

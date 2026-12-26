import React, { useState } from "react";
import { query, request } from "./api";
import { Action, Badge, Load, Message, Panel, SummaryStrip, Table, useLoad, useTask } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { notify } from "./feedback";
import { broadcastSupportChange } from "./supportConstants";
import { PlayerProfile } from "./PlayerProfile";

const WINDOWS = { "7": "近 7 天", "14": "近 14 天", "30": "近 30 天" };
const SUB_TABS = {
  rework: "重开与乒乓转派",
  repeatPlayers: "重复进线玩家",
  intake: "反馈与投诉转单漏斗",
  quickReplies: "话术库采纳率",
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
 * 客服服务质量、重开/乒乓转派、重复进线高摩擦玩家、反馈/投诉转单漏斗与快捷话术采纳中心。
 * 严格限定 tickets 权限，零财务表，100% support 安全。
 */
export default function SupportQualityCenter({
  identity,
  onOpenCase = null,
  RoomLookup = null,
  Tickets = null,
  ClubOverview = null,
  navigate = null,
}) {
  const [days, setDays] = useState("14");
  const [section, setSection] = useState("rework");
  const [onlyRisk, setOnlyRisk] = useState(false);
  const [profileUid, setProfileUid] = useState(null);
  const convertTask = useTask();

  const state = useLoad(query("workbench/cases/quality", { days }));
  const canPlayers = allowed(identity, "players");
  const stableRoomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;

  function switchSection(next, nextRisk = false) {
    setSection(next);
    setOnlyRisk(nextRisk);
  }

  function forceRefresh() {
    state.reload(false, query("workbench/cases/quality", { days, refresh: "true" }));
  }

  async function convertSourceToCase(row) {
    await convertTask.run(async () => {
      const res = await request("workbench/cases/from-source", {
        kind: row.sourceKind,
        id: Number(row.sourceId),
      });
      const cid = res?.id || res?.caseId;
      notify(cid ? `已转为工单 #${cid}。` : "已成功转为跟进工单。");
      broadcastSupportChange();
      forceRefresh();
      if (cid && onOpenCase) onOpenCase(cid);
    });
  }

  return (
    <div className="op-stack">
      <Panel
        title="客服服务质量、返工诊断与反馈转化中心"
        hint="追踪一次性解决率（FCR）、工单重开与多手乒乓转派、高摩擦重复进线玩家、玩家反馈/投诉漏转工单，以及快捷回复话术模板采纳率。"
        action={
          <div className="op-inline" style={{ flexWrap: "wrap" }}>
            <Tabs label="统计窗口" items={WINDOWS} value={days} onChange={setDays} />
            <a
              className="op-link"
              href={query("workbench/cases/quality.csv", { days, section })}
              download
            >
              导出当前分区（CSV）
            </a>
            <Action onClick={forceRefresh}>刷新数据</Action>
          </div>
        }
      >
        <Message value={convertTask.message} onClose={convertTask.clearMessage} />
        <Load state={state}>
          {(data) => {
            const sum = data.summary || {};
            const reworkRows = (data.reworkCases || []).filter(
              (r) => !onlyRisk || r.severity === "high",
            );
            const repeatRows = (data.repeatPlayers || []).filter(
              (r) => !onlyRisk || r.severity === "high",
            );
            const intakeRows = (data.intakeItems || []).filter(
              (r) => !onlyRisk || !r.converted,
            );
            const quickRows = (data.quickReplies || []).filter(
              (r) => !onlyRisk || Boolean(r.zeroUseAlert),
            );

            const reworkHasAction = reworkRows.some(
              (r) => Boolean(onOpenCase) || (canPlayers && Boolean(r.uid)),
            );
            const repeatHasAction = repeatRows.some(
              (r) => (Boolean(onOpenCase) && Boolean(r.latestCaseId)) || canPlayers,
            );
            const intakeHasAction = intakeRows.some(
              (r) => (!r.converted) || (r.converted && Boolean(onOpenCase)),
            );

            return (
              <div className="op-stack">
                <SummaryStrip
                  label="客服质量核心指标"
                  items={[
                    {
                      key: "fcr",
                      label: "一次性解决率 (FCR)",
                      value: fmtPct(sum.fcrRatePct),
                      hint: `已结单 ${fmtNum(sum.resolvedCases)} · 重开 ${fmtNum(sum.reopenedCases)} (${fmtPct(sum.reopenRatePct)}) · 乒乓 ${fmtNum(sum.pingPongCases)}`,
                      tone: Number(sum.reopenedCases) > 0 || Number(sum.pingPongCases) > 0 ? "warn" : "good",
                      active: section === "rework",
                      onClick: () => switchSection("rework"),
                    },
                    {
                      key: "repeat",
                      label: "重复进线高摩擦玩家",
                      value: fmtNum(sum.repeatPlayerCount),
                      hint: `窗口工单总量 ${fmtNum(sum.windowCases)} 笔`,
                      tone: Number(sum.repeatPlayerCount) > 0 ? "warn" : "good",
                      active: section === "repeatPlayers",
                      onClick: () => switchSection("repeatPlayers"),
                    },
                    {
                      key: "intake",
                      label: "反馈/投诉转单率",
                      value: fmtPct(sum.intakeConversionPct),
                      hint: `未转单积压 ${fmtNum(sum.intakeUnconverted)}（反馈 ${fmtNum(sum.feedbackTotal)} / 投诉 ${fmtNum(sum.complaintTotal)}）`,
                      tone: Number(sum.intakeUnconverted) > 0 ? "bad" : "good",
                      active: section === "intake",
                      onClick: () => switchSection("intake", Number(sum.intakeUnconverted) > 0),
                    },
                    {
                      key: "macros",
                      label: "话术库采纳率 / 零使用模板",
                      value: `${fmtPct(sum.macroAdoptionPct)} / ${fmtNum(sum.zeroUseQuickReplies)}`,
                      hint: `共 ${fmtNum(sum.quickReplyCount)} 条话术 · 窗口客服回复 ${fmtNum(sum.totalStaffReplies)} 条`,
                      tone: Number(sum.zeroUseQuickReplies) > 0 ? "info" : "good",
                      active: section === "quickReplies",
                      onClick: () => switchSection("quickReplies"),
                    },
                  ]}
                />

                <div className="split-line">
                  <Tabs
                    label="质量诊断视图"
                    items={SUB_TABS}
                    badges={{
                      rework: (data.reworkCases || []).length,
                      repeatPlayers: (data.repeatPlayers || []).length,
                      intake: Number(sum.intakeUnconverted || 0),
                      quickReplies: Number(sum.zeroUseQuickReplies || 0),
                    }}
                    badgeTones={{
                      rework: (data.reworkCases || []).length > 0 ? "warn" : "muted",
                      repeatPlayers: (data.repeatPlayers || []).length > 0 ? "warn" : "muted",
                      intake: Number(sum.intakeUnconverted || 0) > 0 ? "danger" : "muted",
                      quickReplies: "muted",
                    }}
                    value={section}
                    onChange={(v) => switchSection(v, false)}
                  />
                  <Action onClick={() => setOnlyRisk((v) => !v)}>
                    {onlyRisk
                      ? "显示全部"
                      : section === "intake"
                        ? "仅看未转工单"
                        : section === "quickReplies"
                          ? "仅看零使用话术"
                          : "仅看高危项"}
                  </Action>
                </div>

                {section === "rework" && (
                  <Table
                    title="重开工单与乒乓转派返工清单"
                    rows={reworkRows}
                    columns={[
                      "caseId",
                      "uid",
                      "nickName",
                      "category",
                      "title",
                      "stateLabel",
                      "assignee",
                      "reopenCount",
                      "bounceCount",
                      "operatorTouchCount",
                      "flags",
                      "lastActivityAt",
                    ]}
                    labels={{
                      caseId: "工单ID",
                      uid: "玩家UID",
                      nickName: "昵称",
                      category: "分类",
                      title: "标题",
                      stateLabel: "状态",
                      assignee: "当前负责人",
                      reopenCount: "重开次数",
                      bounceCount: "转派/释放",
                      operatorTouchCount: "经手人数",
                      flags: "返工标记",
                      lastActivityAt: "最近动态",
                    }}
                    renderers={{
                      stateLabel: (v, r) => (
                        <Badge tone={r.state === "resolved" ? "good" : "warn"}>{v}</Badge>
                      ),
                      flags: (v, r) => (
                        <Badge tone={r.severity === "high" ? "bad" : "warn"}>{v}</Badge>
                      ),
                    }}
                    action={
                      reworkHasAction
                        ? (r) => (
                            <div className="op-inline">
                              {onOpenCase && (
                                <Action onClick={() => onOpenCase(r.caseId)}>处理工单</Action>
                              )}
                              {canPlayers && r.uid && (
                                <Action onClick={() => setProfileUid(String(r.uid))}>玩家档案</Action>
                              )}
                            </div>
                          )
                        : undefined
                    }
                    empty="统计窗口内未发现重开或乒乓转派返工工单。"
                  />
                )}

                {section === "repeatPlayers" && (
                  <Table
                    title="窗口内重复进线与升级高摩擦玩家"
                    rows={repeatRows}
                    columns={[
                      "uid",
                      "nickName",
                      "caseCount",
                      "openCaseCount",
                      "reopenedCaseCount",
                      "hasChatSession",
                      "categories",
                      "pattern",
                    ]}
                    labels={{
                      uid: "玩家UID",
                      nickName: "昵称",
                      caseCount: "工单总数",
                      openCaseCount: "待处理",
                      reopenedCaseCount: "重开数",
                      hasChatSession: "在线会话",
                      categories: "涉及分类",
                      pattern: "接触模式",
                    }}
                    renderers={{
                      pattern: (v, r) => (
                        <Badge tone={r.severity === "high" ? "bad" : "warn"}>{v}</Badge>
                      ),
                    }}
                    action={
                      repeatHasAction
                        ? (r) => (
                            <div className="op-inline">
                              {onOpenCase && r.latestCaseId && (
                                <Action onClick={() => onOpenCase(r.latestCaseId)}>最新工单</Action>
                              )}
                              {canPlayers && (
                                <Action onClick={() => setProfileUid(String(r.uid))}>玩家档案</Action>
                              )}
                            </div>
                          )
                        : undefined
                    }
                    empty="统计窗口内暂无重复进线高摩擦玩家。"
                  />
                )}

                {section === "intake" && (
                  <Table
                    title="玩家反馈与历史投诉转单漏斗（未转单优先置顶）"
                    rows={intakeRows}
                    columns={[
                      "sourceLabel",
                      "sourceId",
                      "uid",
                      "nickName",
                      "subType",
                      "snippet",
                      "createdAt",
                      "caseStateLabel",
                    ]}
                    labels={{
                      sourceLabel: "来源",
                      sourceId: "源ID",
                      uid: "玩家UID",
                      nickName: "昵称",
                      subType: "类型",
                      snippet: "内容摘要",
                      createdAt: "提交时间",
                      caseStateLabel: "转单状态",
                    }}
                    renderers={{
                      caseStateLabel: (v, r) => (
                        <Badge tone={r.converted ? "good" : "bad"}>{v}</Badge>
                      ),
                    }}
                    action={
                      intakeHasAction
                        ? (r) => (
                            <div className="op-inline">
                              {!r.converted && (
                                <Action disabled={convertTask.busy} onClick={() => convertSourceToCase(r)}>
                                  转为工单
                                </Action>
                              )}
                              {r.converted && r.caseId && onOpenCase && (
                                <Action onClick={() => onOpenCase(r.caseId)}>查看工单 #{r.caseId}</Action>
                              )}
                            </div>
                          )
                        : undefined
                    }
                    empty={onlyRisk ? "窗口内所有反馈与投诉均已转为工单跟进。" : "窗口内暂无玩家反馈或投诉记录。"}
                  />
                )}

                {section === "quickReplies" && (
                  <Table
                    title="客服快捷回复话术模板采纳与沉睡审计"
                    rows={quickRows}
                    columns={[
                      "templateId",
                      "scopeLabel",
                      "category",
                      "title",
                      "usageCount",
                      "staffUsers",
                      "adoptionSharePct",
                      "zeroUseAlert",
                      "updatedBy",
                    ]}
                    labels={{
                      templateId: "模板ID",
                      scopeLabel: "适用范围",
                      category: "分类",
                      title: "话术标题",
                      usageCount: "窗口命中数",
                      staffUsers: "使用客服数",
                      adoptionSharePct: "占回复比",
                      zeroUseAlert: "采纳状态",
                      updatedBy: "维护人",
                    }}
                    renderers={{
                      adoptionSharePct: (v) => fmtPct(v),
                      zeroUseAlert: (v) => (
                        <Badge tone={v ? "warn" : "good"}>{v ? "窗口零使用" : "有效采纳"}</Badge>
                      ),
                    }}
                    empty="当前尚未配置客服快捷回复话术模板。"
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

import React, { useEffect, useState } from "react";
import { query } from "./api";
import { Action, Badge, Button, Field, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { notify } from "./feedback";

const WINDOWS = { "7": "近 7 天", "14": "近 14 天", "30": "近 30 天" };
const SUB_TABS = {
  tree: "合伙人拓扑树",
  violations: "分成越界稽核",
  reconciliation: "四方清分对账",
};

function fmtNum(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return Number(v).toLocaleString("zh-CN");
}

/**
 * 俱乐部合伙人层级拓扑树、固定分成越界稽核与四方清分对账工作台。
 * 严格限定在 clubs 权限范围内，零 RMB/订单财务字段，可安全向 support 开放。
 */
export default function ClubPartnerAudit({
  initialClubId = "",
  embedded = false,
  identity,
  PlayerProfile = null,
  RoomLookup = null,
  Tickets = null,
  ClubOverview = null,
  navigate = null,
}) {
  const [clubDraft, setClubDraft] = useState(initialClubId ? String(initialClubId) : "");
  const [clubId, setClubId] = useState(initialClubId ? String(initialClubId) : "");
  const [days, setDays] = useState("30");
  const [tab, setTab] = useState("tree");
  const [partnersOnly, setPartnersOnly] = useState(false);
  const [profileUid, setProfileUid] = useState(null);

  useEffect(() => {
    const next = initialClubId ? String(initialClubId).trim() : "";
    if (next && next !== clubId) {
      setClubDraft(next);
      setClubId(next);
      setProfileUid(null);
      setPartnersOnly(false);
    }
  }, [initialClubId]);

  const canPlayers = allowed(identity, "players") && Boolean(PlayerProfile);
  const stableRoomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;
  const state = useLoad(clubId ? query(`workbench/clubs/${clubId}/partner-audit`, { days }) : null);

  function submitClub(e) {
    e.preventDefault();
    const cleaned = clubDraft.trim();
    if (!/^[1-9][0-9]{0,9}$/.test(cleaned)) {
      notify("请输入 1~10 位正整数的俱乐部内部 ID 或展示编号。", { tone: "warn" });
      return;
    }
    if (cleaned === clubId) {
      state.reload();
    } else {
      setProfileUid(null);
      setPartnersOnly(false);
      setClubId(cleaned);
    }
  }

  return (
    <div className="op-stack">
      <Panel
        title={embedded ? "合伙人拓扑与四方清分对账" : "俱乐部合伙人树与清分对账"}
        hint="透视盟主 → 合伙人 → 下级成员的层级归属与子树业绩汇总，自动稽核固定分成越界配置，并四方核对扣费账单、扣费明细、分成入账与保险箱清分。"
        action={
          <div className="op-inline" style={{ flexWrap: "wrap" }}>
            <Tabs label="对账窗口" items={WINDOWS} value={days} onChange={setDays} />
            {clubId && (
              <>
                <a
                  className="op-link"
                  href={query(`workbench/clubs/${clubId}/partner-audit.csv`, {
                    days,
                    section: tab === "reconciliation" ? "reconciliation" : tab === "violations" ? "violations" : "tree",
                  })}
                  download
                >
                  {tab === "reconciliation"
                    ? "导出清分对账（CSV）"
                    : tab === "violations"
                      ? "导出越界稽核（CSV）"
                      : "导出拓扑树（CSV）"}
                </a>
                <Action onClick={() => state.reload()}>刷新</Action>
              </>
            )}
          </div>
        }
      >
        {!embedded && (
          <form className="op-inline" onSubmit={submitClub} style={{ marginBottom: 12 }}>
            <Field label="俱乐部内部编号或展示编号">
              <input
                type="search"
                inputMode="numeric"
                maxLength={10}
                value={clubDraft}
                placeholder="输入俱乐部 ID / 展示 ID"
                onChange={(e) => setClubDraft(e.target.value.replace(/[^\d]/g, ""))}
              />
            </Field>
            <Button htmlType="submit" theme="solid">
              加载拓扑与对账
            </Button>
          </form>
        )}

        {!clubId ? (
          <p className="op-note">
            请输入任意俱乐部内部编号或展示编号，即可加载该俱乐部合伙人层级树、分成越界稽核与四方清分对账报告。
          </p>
        ) : (
          <Load state={state}>
            {(data) => {
              const club = data.club || {};
              const sum = data.summary || {};
              const treeRows = (data.treeRows || []).filter(
                (r) => !partnersOnly || Number(r.playerType) === 0 || Number(r.playerType) === 1 || Number(r.playerType) === 2,
              );
              const violations = data.capViolations || [];
              const recon = data.reconciliation || [];
              const vaultBreakdown = data.vaultBreakdown || [];

              return (
                <div className="op-stack">
                  <div className="split-line">
                    <div className="op-inline" style={{ flexWrap: "wrap" }}>
                      <strong>
                        {club.groupName || `俱乐部 #${club.groupId}`}
                        {club.showGroupId ? `（展示号 ${club.showGroupId} / 内部 #${club.groupId}）` : `（#${club.groupId}）`}
                      </strong>
                      <span className="op-note">
                        盟主 UID {club.ownerUid}
                        {club.ownerName ? `（${club.ownerName}）` : ""}
                      </span>
                    </div>
                    <span className="op-note">
                      统计周期：{data.from} ~ {data.to}
                    </span>
                  </div>

                  <SummaryStrip
                    label="合伙人拓扑与清分核心指标"
                    items={[
                      {
                        key: "members",
                        label: "成员 / 合伙人 / 最大深度",
                        value: `${fmtNum(sum.memberCount)} / ${fmtNum(sum.partnerCount)} / ${sum.maxDepth ?? 0}层`,
                        hint: `孤儿 ${fmtNum(sum.orphanCount)} · 环路 ${fmtNum(sum.cycleCount)}`,
                        tone: Number(sum.orphanCount) + Number(sum.cycleCount) > 0 ? "warn" : "info",
                        active: tab === "tree",
                        onClick: () => setTab("tree"),
                      },
                      {
                        key: "cap",
                        label: "分成上限越界项",
                        value: fmtNum(sum.capViolationCount),
                        hint: Number(sum.capViolationCount) > 0 ? "存在下级固定分成超过上级上限" : "全部符合上级与模板上限",
                        tone: Number(sum.capViolationCount) > 0 ? "bad" : "good",
                        active: tab === "violations",
                        onClick: () => setTab("violations"),
                      },
                      {
                        key: "bills",
                        label: `${WINDOWS[days]}账单 / 未投影卡单`,
                        value: `${fmtNum(sum.billFeeTotal)} / ${fmtNum(sum.unprojectedCount)} 笔`,
                        hint: `账单 ${fmtNum(sum.billCount)} 笔 · 合伙人入账 ${fmtNum(sum.partnerProfitTotal)}`,
                        tone: Number(sum.unprojectedCount) > 0 ? "warn" : "good",
                        active: tab === "reconciliation",
                        onClick: () => setTab("reconciliation"),
                      },
                      {
                        key: "vault",
                        label: "保险箱存量 / 窗口清分",
                        value: `${fmtNum(sum.totalVaultPoints)} / ${fmtNum(sum.receiptTotal)}`,
                        hint: `清分回执 ${fmtNum(sum.receiptCount)} 笔`,
                        tone: "info",
                        active: tab === "reconciliation",
                        onClick: () => setTab("reconciliation"),
                      },
                    ]}
                  />

                  {(sum.rosterTruncated || sum.vaultHistoryTruncated) && (
                    <p className="op-note">
                      提示：
                      {sum.rosterTruncated ? "成员名册达单次 5,000 人展示上限；" : ""}
                      {sum.vaultHistoryTruncated ? "成员保险箱存取历史已达 20,000 条主键尾窗上限。" : ""}
                    </p>
                  )}

                  <div className="split-line">
                    <Tabs
                      label="俱乐部治理视图"
                      items={SUB_TABS}
                      badges={{
                        violations: violations.length,
                      }}
                      badgeTones={{
                        violations: violations.length > 0 ? "danger" : "muted",
                      }}
                      value={tab}
                      onChange={setTab}
                    />
                    {tab === "tree" && (
                      <Action onClick={() => setPartnersOnly((v) => !v)}>
                        {partnersOnly ? "展示全部成员" : "仅看盟主 / 管理 / 合伙人"}
                      </Action>
                    )}
                  </div>

                  {tab === "tree" && (
                    <Table
                      title="合伙人层级拓扑与子树汇总"
                      rows={treeRows.map((r) => {
                        const indent = "\u00A0\u00A0".repeat(Math.min(6, Number(r.depth) || 0));
                        const prefix = Number(r.depth) > 0 ? "└ " : "";
                        return {
                          ...r,
                          tree_label: `${indent}${prefix}UID ${r.uid}${r.nickName ? `（${r.nickName}）` : ""}`,
                          anomaly_text: r.anomaly || (r.banned ? "账号已封禁" : ""),
                        };
                      })}
                      columns={[
                        "tree_label",
                        "roleLabel",
                        "parentUid",
                        "bonusPct",
                        "directChildren",
                        "subtreeMembers",
                        "subtreePartners",
                        "vaultPoint",
                        "subtreeVaultPoints",
                        "directProfit",
                        "subtreeProfit",
                        "anomaly_text",
                      ]}
                      labels={{
                        tree_label: "成员节点（按层级缩进）",
                        roleLabel: "职务",
                        parentUid: "上级UID",
                        bonusPct: "比例%",
                        directChildren: "直属数",
                        subtreeMembers: "子树人数",
                        subtreePartners: "子树合伙人",
                        vaultPoint: "个人保险箱",
                        subtreeVaultPoints: "子树保险箱",
                        directProfit: "窗口直属分成",
                        subtreeProfit: "窗口子树分成",
                        anomaly_text: "异常标记",
                      }}
                      renderers={{
                        roleLabel: (v, r) => (
                          <Badge
                            tone={
                              Number(r.playerType) === 0
                                ? "good"
                                : Number(r.playerType) === 2
                                  ? "info"
                                  : "muted"
                            }
                          >
                            {v}
                          </Badge>
                        ),
                        anomaly_text: (v, r) =>
                          r.anomaly ? (
                            <Badge tone="bad">{r.anomaly}</Badge>
                          ) : r.banned ? (
                            <Badge tone="warn">账号已封禁</Badge>
                          ) : (
                            "—"
                          ),
                      }}
                      action={
                        canPlayers
                          ? (r) => (
                              <Action onClick={() => setProfileUid(String(r.uid))}>
                                玩家档案
                              </Action>
                            )
                          : undefined
                      }
                      empty="当前俱乐部暂无成员记录。"
                    />
                  )}

                  {tab === "violations" && (
                    <Table
                      title="固定分成越界稽核结果"
                      rows={violations.map((v) => ({
                        ...v,
                        base_cmp: `${v.fixedShare} / 上限 ${v.allowedBase < 0 ? "不限" : v.allowedBase}`,
                        extra_cmp: `${v.extraShare} / 上限 ${v.allowedExtra < 0 ? "不限" : v.allowedExtra}`,
                      }))}
                      columns={[
                        "configId",
                        "configName",
                        "uid",
                        "nickName",
                        "parentUid",
                        "base_cmp",
                        "extra_cmp",
                        "reason",
                      ]}
                      labels={{
                        configId: "模板ID",
                        configName: "玩法模板",
                        uid: "成员UID",
                        nickName: "昵称",
                        parentUid: "上级UID",
                        base_cmp: "基础分成 / 允许上限",
                        extra_cmp: "附加分成 / 允许上限",
                        reason: "越界原因",
                      }}
                      action={
                        canPlayers
                          ? (v) => (
                              <Action onClick={() => setProfileUid(String(v.uid))}>
                                玩家档案
                              </Action>
                            )
                          : undefined
                      }
                      empty="未检测到任何固定分成越界配置。"
                    />
                  )}

                  {tab === "reconciliation" && (
                    <div className="op-stack">
                      <Table
                        title="四方清分对账核验"
                        rows={recon}
                        columns={["label", "leftValue", "rightValue", "diff", "status", "note"]}
                        labels={{
                          label: "核对维度",
                          leftValue: "左口径数值",
                          rightValue: "右口径数值",
                          diff: "差额",
                          status: "对账结论",
                          note: "说明",
                        }}
                        renderers={{
                          status: (v) => (
                            <Badge
                              tone={
                                v === "ok"
                                  ? "good"
                                  : v === "mismatch"
                                    ? "bad"
                                    : v === "warn"
                                      ? "warn"
                                      : "info"
                              }
                            >
                              {v === "ok"
                                ? "一致"
                                : v === "mismatch"
                                  ? "差额异常"
                                  : v === "warn"
                                    ? "需核查"
                                    : "提示"}
                            </Badge>
                          ),
                        }}
                      />
                      <Table
                        title="窗口保险箱存取流水按操作类型分解（4 类标准口径）"
                        rows={vaultBreakdown}
                        columns={["type", "label", "count", "points"]}
                        labels={{
                          type: "类型码",
                          label: "操作类型",
                          count: "笔数",
                          points: "积分合计",
                        }}
                        empty="窗口内暂无成员保险箱存取流水。"
                      />
                    </div>
                  )}
                </div>
              );
            }}
          </Load>
        )}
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

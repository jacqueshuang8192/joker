import GameActivity from "./GameActivity";
import ClubLeaderboard from "./ClubLeaderboard";
import VipChurnRadar from "./VipChurnRadar";
import CohortMatrix from "./CohortMatrix";
import PlayerRelationGraph from "./PlayerRelationGraph";
import PlayerSecurityRadar from "./PlayerSecurityRadar";
import ClubPartnerAudit from "./ClubPartnerAudit";
import UnionGovernance from "./UnionGovernance";
import { FriendRoomSearch, FriendReplays, phases } from "./FriendRoomReview";
import { PlayerProfile } from "./PlayerProfile";
import { CaseQueue } from "./CaseQueue";
import React, { useEffect, useRef, useState } from "react";
import {
  Action,
  Badge,
  CopyButton,
  Field,
  Load,
  Pager,
  Panel,
  Primary,
  SummaryStrip,
  Table,
  useLoad,
} from "./ui";
import { query, request } from "./api";
import { notify } from "./feedback";
import {
  allowed,
  Dialog,
  FixedQuery,
  Form,
  noteField,
  Report,
  SelectView,
  Tabs,
} from "./controls";

export const roomKinds = {
  friend: "好友桌房号",
  douniu: "牛牛邀请码",
  activity: "牛牛活动号",
  hundred: "百人场桌号",
};
const roomSections = {
  rooms: "牌桌信息",
  activities: "牛牛活动",
  scores: "好友桌逐局积分",
  rounds: "已结算局",
  seats: "玩家与下注",
  sideDealer: "外围庄家",
  sideOrders: "外围下注",
  balances: "结算前后余额",
  deal: "本局牌面",
  bankers: "庄家",
  receipts: "逐人结算",
  orders: "本局下注",
};
const douniuStatusLabels = {
  0: "等待入座",
  1: "对局中",
  2: "已结束",
};

function formatRoomSectionRow(sectionKey, kind, row) {
  if (!row || typeof row !== "object") return row;
  const out = { ...row };
  if (sectionKey === "rooms" && out.phase) {
    out.phase = phases[out.phase] ?? out.phase;
  }
  if (
    (sectionKey === "rooms" || sectionKey === "activities") &&
    out.status != null &&
    (kind === "douniu" || kind === "activity")
  ) {
    out.status = douniuStatusLabels[Number(out.status)] ?? out.status;
  }
  return out;
}

function roomRows(value) {
  if (Array.isArray(value))
    return value.map((item) =>
      item !== null && typeof item === "object" && !Array.isArray(item)
        ? item
        : { value: item },
    );
  if (value && typeof value === "object") return [value];
  return [];
}
export function RoomLookup({ initial = null, uid = null, identity = null }) {
  const [ref, setRef] = useState(initial),
    [listPage, setListPage] = useState(0),
    [round, setRound] = useState(null),
    [roundPage, setRoundPage] = useState(0),
    [activeOnly, setActiveOnly] = useState(true),
    [history, setHistory] = useState([]),
    [disputeDraft, setDisputeDraft] = useState(null);
  const canOpenTicket = allowed(identity, "tickets");
  const summary = useLoad(
    ref
      ? query("rooms", {
          ...ref,
          offset: listPage * 50,
          ...(ref.kind === "hundred" ? { activeOnly } : {}),
        })
      : null,
  );
  const detail = useLoad(
    round && ref
      ? query("rooms/round", { ...ref, id: round, offset: roundPage * 50 })
      : null,
  );
  function go(target) {
    setRef(target);
    setListPage(0);
    setRound(null);
    setRoundPage(0);
  }
  function showActivity(id) {
    setHistory([...history, { ref, page: listPage }]);
    go({ kind: "activity", code: String(id) });
  }
  function back() {
    const prev = history.at(-1);
    go(prev.ref);
    setListPage(prev.page);
    setHistory(history.slice(0, -1));
  }
  function results(data, drill) {
    return Object.entries(roomSections)
      .filter(([key]) => Object.hasOwn(data, key))
      .map(([key, title]) => {
        const allRecords = roomRows(data[key]);
        const paged = drill
          ? key === "orders"
          : key === "activities" || key === "rounds";
        const visibleRecords = (paged ? allRecords.slice(0, 50) : allRecords).map(
          (item) => formatRoomSectionRow(key, ref?.kind, item),
        );
        const action =
          key === "activities"
            ? (r) => (
                <Action onClick={() => showActivity(r.activity_id)}>
                  查看局单
                </Action>
              )
            : key === "rounds"
              ? (r) => (
                  <Action
                    onClick={() => {
                      setRound(r.round_id);
                      setRoundPage(0);
                    }}
                  >
                    查看结算
                  </Action>
                )
              : undefined;
        return (
          <div key={key}>
            <h3 className="op-subhead">{title}</h3>
            <Table
              rows={visibleRecords}
              action={action}
              labels={{
                cards: "原始牌码",
                card_labels: "牌面花色",
                card_type_label: "牛牛牌型",
                area_label: "下注门区",
                summary: "发牌对阵",
                verdict: "胜负结果",
                value: title,
              }}
            />
            {paged && (
              <Pager
                page={drill ? roundPage : listPage}
                count={visibleRecords.length}
                more={allRecords.length > 50}
                change={drill ? setRoundPage : setListPage}
              />
            )}
          </div>
        );
      });
  }
  return (
    <div className="op-stack">
      {!initial && (
        <Panel title="查找牌桌">
          <Form
            inline
            fields={[
              { name: "kind", label: "查询类型", options: roomKinds },
              {
                name: "code",
                label: "编号",
                inputMode: "numeric",
                pattern: "[0-9]{1,18}",
              },
            ]}
            submit="查询牌桌"
            onSave={(data) => {
              const unchanged =
                ref &&
                ref.kind === data.kind &&
                String(ref.code) === String(data.code) &&
                listPage === 0;
              setHistory([]);
              go(data);
              if (unchanged) summary.reload();
            }}
          />
        </Panel>
      )}
      {!initial && <FriendRoomSearch uid={uid} open={go} />}
      {ref &&
        (round ? (
          <Panel title="结算详情">
            <Action onClick={() => setRound(null)}>
              返回第 {listPage + 1} 页局单
            </Action>
            <p className="op-code">结算局号 {round}</p>
            <Load state={detail}>{(data) => results(data, true)}</Load>
          </Panel>
        ) : (
          <Panel
            title={roomKinds[ref.kind] + " · " + ref.code}
            action={
              <div className="op-inline">
                <CopyButton text={String(ref.code)} label="复制编号" compact />
                {canOpenTicket && (
                  <Action
                    onClick={() =>
                      setDisputeDraft({
                        uid: uid || "",
                        title: `${roomKinds[ref.kind]} ${ref.code} 结算核查`,
                        description: `关联${roomKinds[ref.kind]}：${ref.code}，请核实结算与流水。`,
                      })
                    }
                  >
                    登记结算争议工单
                  </Action>
                )}
                {ref.kind === "hundred" && (
                  <Action
                    onClick={() => {
                      setActiveOnly((v) => !v);
                      setListPage(0);
                    }}
                  >
                    {activeOnly
                      ? "当前：仅看有玩家参与局（点击显示全部）"
                      : "当前：包含系统空跑局（点击仅看玩家参与局）"}
                  </Action>
                )}
              </div>
            }
          >
            {history.length > 0 && <Action onClick={back}>返回活动列表</Action>}
            <Load state={summary}>
              {(data) => (
                <>
                  {results(data, false)}
                  {ref.kind === "friend" && data.rooms?.length > 0 && (
                    <FriendReplays
                      key={ref.code}
                      code={ref.code}
                      level={data.rooms[0].level}
                      onOpenDispute={
                        canOpenTicket
                          ? (ctx) =>
                              setDisputeDraft({
                                uid: uid || ctx.players?.[0] || "",
                                title: `好友桌 ${ref.code} 第${ctx.roundNo}局牌谱争议`,
                                description: `好友桌房号 ${ref.code}，第 ${ctx.roundNo} 局第 ${ctx.dealNo} 次发牌（步数 #${ctx.step}）结算复核。`,
                              })
                          : null
                      }
                    />
                  )}
                </>
              )}
            </Load>
          </Panel>
        ))}
      {disputeDraft && ref && (
        <Dialog
          title={"登记结算争议工单 · " + roomKinds[ref.kind] + " " + ref.code}
          onClose={() => setDisputeDraft(null)}
        >
          <Form
            initial={disputeDraft}
            fields={[
              {
                name: "uid",
                label: "申诉玩家 UID",
                inputMode: "numeric",
                pattern: "[1-9][0-9]{0,17}",
              },
              { name: "title", label: "工单标题", maxLength: 100 },
              {
                name: "contact",
                label: "联系方式（选填）",
                optional: true,
                maxLength: 64,
              },
              {
                name: "description",
                label: "争议说明",
                type: "textarea",
                maxLength: 1000,
              },
            ]}
            submit="提交争议工单"
            close={() => setDisputeDraft(null)}
            onSave={(d) =>
              request("cases", {
                uid: Number(d.uid),
                room: String(ref.code),
                roomKind: ref.kind,
                category: "结算争议",
                title: d.title,
                contact: d.contact || "",
                description: d.description,
              })
            }
            onDone={() => {
              setDisputeDraft(null);
              window.dispatchEvent(new Event("joker:support-updated"));
              notify("已登记关联牌桌的结算争议工单。");
            }}
          />
        </Dialog>
      )}
    </div>
  );
}

/** 玩家凭据一次性回执弹窗（供初始化用户名与重置密码/恢复码共用）。 */
export function CredentialReceiptDialog({ receipt, titlePrefix = "凭据操作结果", onClose }) {
  if (!receipt) return null;
  return (
    <Dialog
      title={titlePrefix + " · 玩家 " + receipt.uid}
      note="初始/临时密码与一次性恢复码仅展示一次，请立即复制并安全转交玩家。"
      onClose={onClose}
    >
      <div className="op-stack">
        <p className="cw-meta-inline">
          <strong>用户名：</strong>
          <code>{receipt.username}</code>
          <CopyButton text={receipt.username} compact label="复制用户名" />
        </p>
        {receipt.initialPassword && (
          <p className="cw-meta-inline">
            <strong>临时密码：</strong>
            <code>{receipt.initialPassword}</code>
            <CopyButton text={receipt.initialPassword} compact label="复制密码" />
          </p>
        )}
        <p className="cw-meta-inline">
          <strong>一次性恢复码：</strong>
          <code>{receipt.recoveryCode}</code>
          <CopyButton text={receipt.recoveryCode} compact label="复制恢复码" />
        </p>
        <div className="op-actions">
          <Primary onClick={onClose}>我已保存</Primary>
        </div>
      </div>
    </Dialog>
  );
}

export function Players({ identity, navigate, initialFilter }) {
  const [player, setPlayer] = useState(null),
    [initTarget, setInitTarget] = useState(null),
    [resetTarget, setResetTarget] = useState(null),
    [unbindTarget, setUnbindTarget] = useState(null),
    [kickTarget, setKickTarget] = useState(null),
    [initReceipt, setInitReceipt] = useState(null),
    [memberStatus, setMemberStatus] = useState(initialFilter?.status || "all"),
    [agentDraft, setAgentDraft] = useState(initialFilter?.agentId ? String(initialFilter.agentId) : ""),
    [agentFilter, setAgentFilter] = useState(initialFilter?.agentId ? String(initialFilter.agentId) : ""),
    [ipDraft, setIpDraft] = useState(initialFilter?.ip ? String(initialFilter.ip) : ""),
    [ipFilter, setIpFilter] = useState(initialFilter?.ip ? String(initialFilter.ip) : ""),
    [refresh, setRefresh] = useState(0);
  const prevInitialRef = useRef(initialFilter);
  useEffect(() => {
    if (initialFilter !== prevInitialRef.current) {
      prevInitialRef.current = initialFilter;
      setMemberStatus(initialFilter?.status ? String(initialFilter.status) : "all");
      const a = initialFilter?.agentId != null ? String(initialFilter.agentId) : "";
      setAgentDraft(a);
      setAgentFilter(a);
      const ipVal = initialFilter?.ip ? String(initialFilter.ip).trim() : "";
      setIpDraft(ipVal);
      setIpFilter(ipVal);
    }
  }, [initialFilter]);
  useEffect(() => {
    const trimmed = agentDraft.trim();
    if (!trimmed) {
      setAgentFilter("");
      return;
    }
    const timer = window.setTimeout(() => setAgentFilter(trimmed), 350);
    return () => window.clearTimeout(timer);
  }, [agentDraft]);
  useEffect(() => {
    const trimmed = ipDraft.trim();
    if (!trimmed) {
      setIpFilter("");
      return;
    }
    const timer = window.setTimeout(() => setIpFilter(trimmed), 350);
    return () => window.clearTimeout(timer);
  }, [ipDraft]);
  const canManage = allowed(identity, "players") || allowed(identity, "settings");
  const canVipChurn = allowed(identity, "orders") || allowed(identity, "ledger");
  const [profile, setProfile] = useState(() =>
    initialFilter?.profileUid ? String(initialFilter.profileUid) : null,
  );
  useEffect(() => {
    if (initialFilter?.profileUid) {
      setProfile(String(initialFilter.profileUid));
    } else if (initialFilter?._navSeq) {
      setProfile(null);
    }
  }, [initialFilter?.profileUid, initialFilter?._navSeq]);
  const action = (r) => (
    <div className="op-inline">
      <Action onClick={() => setProfile(r.userid)}>服务档案</Action>
      {canManage && !r.username && (
        <Action onClick={() => setInitTarget(r)}>初始化用户名</Action>
      )}
      {canManage && r.username && (
        <Action onClick={() => setResetTarget(r)}>重置密码/恢复码</Action>
      )}
      {canManage && r.wechat_bound === "已绑定" && (
        <Action onClick={() => setUnbindTarget(r)}>解绑微信</Action>
      )}
      {canManage && (
        <Action onClick={() => setKickTarget(r)}>强制下线</Action>
      )}
      {canManage && <Action onClick={() => setPlayer(r)}>变更状态</Action>}
    </div>
  );
  const fields = [
    {
      name: "banned",
      label: "账号状态",
      options: { true: "封禁", false: "解封" },
    },
    noteField(),
  ];
  const playerTabs = {
    members: "会员列表",
    lookup: "账号查询",
    relations: "关联图谱排查",
    security: "账号安全与登录态",
    cohorts: "留存与转化队列",
    ...(canVipChurn ? { vipChurn: "VIP 流失预警" } : {}),
  };
  return (
    <>
      <SelectView
        initialView={initialFilter?.tab}
        navSeq={initialFilter?._navSeq}
        items={playerTabs}
      >
        {(tab) =>
          tab === "relations" ? (
            <PlayerRelationGraph
              initialUid={initialFilter?.uid || ""}
              identity={identity}
              navigate={navigate}
              PlayerProfileComponent={PlayerProfile}
              RoomLookup={RoomLookup}
              Tickets={Tickets}
              ClubOverview={ClubOverview}
            />
          ) : tab === "security" ? (
            <PlayerSecurityRadar
              identity={identity}
              RoomLookup={RoomLookup}
              Tickets={Tickets}
              ClubOverview={ClubOverview}
              navigate={navigate}
            />
          ) : tab === "cohorts" ? (
            <CohortMatrix identity={identity} />
          ) : tab === "vipChurn" && canVipChurn ? (
            <VipChurnRadar
              identity={identity}
              navigate={navigate}
              RoomLookup={RoomLookup}
              Tickets={Tickets}
              ClubOverview={ClubOverview}
            />
          ) : tab === "members" ? (
            <div className="op-stack">
              {ipFilter && (
                <div className="op-inline" style={{ padding: "8px 12px", background: "var(--surface-alt, #f6f7f9)", borderRadius: 8 }}>
                  <Badge tone="info">IP 精准关联</Badge>
                  <span>
                    正在按客户端 IP <code>{ipFilter}</code> 检索最近 20,000 活跃/注册样本（覆盖风控雷达全部命中账号）
                  </span>
                  <Action
                    onClick={() => {
                      setIpDraft("");
                      setIpFilter("");
                    }}
                  >
                    清除 IP 筛选
                  </Action>
                </div>
              )}
              <Report
                kind="members"
                title="会员列表"
                placeholder="UID、用户名、代理编号或昵称模糊搜索"
                refresh={refresh}
                params={{
                  status: memberStatus !== "all" ? memberStatus : undefined,
                  agentId: agentFilter.trim() || undefined,
                  ip: ipFilter.trim() || undefined,
                }}
                filters={
                  <>
                    <Field label="账号状态">
                      <select
                        value={memberStatus}
                        onChange={(e) => setMemberStatus(e.target.value)}
                      >
                        <option value="all">全部状态</option>
                        <option value="normal">正常</option>
                        <option value="banned">已封禁</option>
                        <option value="agent">仅代理账号</option>
                      </select>
                    </Field>
                    <Field label="归属代理 ID">
                      <input
                        type="search"
                        inputMode="numeric"
                        maxLength={12}
                        value={agentDraft}
                        onChange={(e) =>
                          setAgentDraft(e.target.value.replace(/[^\d]/g, ""))
                        }
                        onKeyDown={(e) => {
                          if (e.key === "Enter") {
                            e.preventDefault();
                            setAgentFilter(agentDraft.trim());
                          }
                        }}
                        placeholder="按代理编号筛选"
                      />
                    </Field>
                    <Field label="客户端 IP">
                      <input
                        type="search"
                        maxLength={45}
                        value={ipDraft}
                        onChange={(e) => setIpDraft(e.target.value.replace(/[^0-9a-fA-F:.]/g, ""))}
                        onKeyDown={(e) => {
                          if (e.key === "Enter") {
                            e.preventDefault();
                            setIpFilter(ipDraft.trim());
                          }
                        }}
                        placeholder="精准匹配登录/注册 IP"
                      />
                    </Field>
                    {(memberStatus !== "all" || agentDraft || agentFilter || ipDraft || ipFilter) && (
                      <Action
                        onClick={() => {
                          setMemberStatus("all");
                          setAgentDraft("");
                          setAgentFilter("");
                          setIpDraft("");
                          setIpFilter("");
                        }}
                      >
                        清除条件
                      </Action>
                    )}
                  </>
                }
                extra={(currentKey) => (
                  <a
                    className="op-link"
                    href={query("workbench/members.csv", {
                      key: currentKey || undefined,
                      status: memberStatus !== "all" ? memberStatus : undefined,
                      agentId: agentFilter.trim() || undefined,
                      ip: ipFilter.trim() || undefined,
                    })}
                    download
                  >
                    导出会员（CSV）
                  </a>
                )}
                format={(r) => ({
                  ...r,
                  state: { 0: "已封禁", 1: "正常" }[String(r.state)] ?? r.state,
                })}
                action={action}
              />
            </div>
          ) : (
            <FixedQuery
              refresh={refresh}
              title="查询账号"
              path="players"
              format={(r) => ({
                ...r,
                state: { 0: "已封禁", 1: "正常" }[String(r.state)] ?? r.state,
              })}
              fields={[
                {
                  name: "key",
                  label: "玩家 UID、用户名、手机号或昵称",
                  maxLength: 64,
                },
              ]}
              action={action}
            />
          )
        }
      </SelectView>
      {profile && (
        <Dialog
          wide
          title={"玩家服务档案 · " + profile}
          onClose={() => {
            setProfile(null);
            setRefresh((v) => v + 1);
          }}
        >
          <PlayerProfile
            uid={profile}
            identity={identity}
            RoomLookup={allowed(identity, "rooms") ? RoomLookup : undefined}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
            navigate={navigate}
          />
        </Dialog>
      )}
      {player && (
        <Dialog
          title={"变更玩家状态 · " + player.userid}
          onClose={() => setPlayer(null)}
        >
          <Form
            fields={fields}
            initial={{
              banned:
                String(player.state) === "1" || player.state === "正常"
                  ? "true"
                  : "false",
            }}
            close={() => setPlayer(null)}
            submit="确认变更"
            confirmTitle="变更玩家账号状态"
            confirmDanger
            confirmText={(d) =>
              (d.banned === "true" ? "封禁" : "解封") +
              "玩家 " +
              player.userid +
              "？"
            }
            onSave={(d) =>
              request("players/" + player.userid + "/state", {
                banned: d.banned === "true",
                reason: d.reason,
              })
            }
            onDone={() => {
              setPlayer(null);
              setRefresh((v) => v + 1);
              notify("玩家账号状态已更新。");
            }}
          />
        </Dialog>
      )}
      {initTarget && (
        <Dialog
          title={"初始化玩家用户名 · " + initTarget.userid}
          note="适用于尚未配置用户名的微信或旧账号玩家。留空用户名或密码时由系统自动生成。"
          onClose={() => setInitTarget(null)}
        >
          <Form
            fields={[
              {
                name: "username",
                label: "指定用户名（留空自动生成）",
                optional: true,
                pattern: "[A-Za-z][A-Za-z0-9_]{2,19}",
                maxLength: 20,
                placeholder: "如 qy" + initTarget.userid,
              },
              {
                name: "password",
                label: "初始密码（留空自动生成 10 位密码）",
                type: "password",
                optional: true,
                pattern: ".{8,64}",
                maxLength: 64,
                placeholder: "8 至 64 位，留空自动生成",
              },
              noteField("reason", "初始化原因"),
            ]}
            close={() => setInitTarget(null)}
            submit="确认初始化"
            onSave={(d) =>
              request("players/" + initTarget.userid + "/init-username", {
                username: d.username || "",
                password: d.password || "",
                reason: d.reason,
              })
            }
            onDone={(receipt) => {
              setInitTarget(null);
              setInitReceipt(receipt);
              setRefresh((v) => v + 1);
              notify(
                "已为玩家 " +
                  receipt.uid +
                  " 初始化用户名 " +
                  receipt.username +
                  "。",
              );
            }}
          />
        </Dialog>
      )}
      {resetTarget && (
        <Dialog
          title={"重置密码与恢复码 · " + resetTarget.userid}
          note={"当前用户名：" + (resetTarget.username || "未设置") + "。重置后旧大厅会话立即失效，并签发新的一次性恢复码。"}
          onClose={() => setResetTarget(null)}
        >
          <Form
            fields={[
              {
                name: "password",
                label: "新密码（留空自动生成 10 位临时密码）",
                type: "password",
                optional: true,
                pattern: ".{8,64}",
                maxLength: 64,
                placeholder: "8 至 64 位，留空自动生成",
              },
              noteField("reason", "申诉重置原因"),
            ]}
            close={() => setResetTarget(null)}
            submit="确认重置凭据"
            confirmTitle="重置玩家登录凭据"
            confirmDanger
            confirmText={"确认重置玩家 " + resetTarget.userid + " 的登录密码并轮换一次性恢复码？"}
            onSave={(d) =>
              request("players/" + resetTarget.userid + "/reset-credentials", {
                password: d.password || "",
                reason: d.reason,
              })
            }
            onDone={(receipt) => {
              setResetTarget(null);
              setInitReceipt(receipt);
              setRefresh((v) => v + 1);
              notify("已重置玩家 " + receipt.uid + " 的登录密码与恢复码。");
            }}
          />
        </Dialog>
      )}
      {unbindTarget && (
        <Dialog
          title={"解绑微信 · 玩家 " + unbindTarget.userid}
          note="解绑后该微信号将与当前 UID 解除关联，玩家旧登录令牌同时失效。"
          onClose={() => setUnbindTarget(null)}
        >
          <Form
            fields={[noteField("reason", "解绑原因（如申诉换绑微信）")]}
            close={() => setUnbindTarget(null)}
            submit="确认解绑微信"
            danger
            confirmTitle="确认解绑玩家微信"
            confirmDanger
            confirmText={"确认解除玩家 " + unbindTarget.userid + " 的微信绑定？"}
            onSave={(d) =>
              request("players/" + unbindTarget.userid + "/unbind-wechat", {
                reason: d.reason,
              })
            }
            onDone={(res) => {
              setUnbindTarget(null);
              setRefresh((v) => v + 1);
              notify(
                res?.warning
                  ? "已解绑微信。" + res.warning
                  : "已解除玩家 " + unbindTarget.userid + " 的微信绑定。",
              );
            }}
          />
        </Dialog>
      )}
      {kickTarget && (
        <Dialog
          title={"强制下线与清理残留路由 · 玩家 " + kickTarget.userid}
          note="立即注销玩家当前大厅登录令牌；若存在已关闭房间的残留路由将自动清除，进行中的活跃牌局重连路由不受影响。"
          onClose={() => setKickTarget(null)}
        >
          <Form
            fields={[noteField("reason", "下线处理原因（如卡房申诉、异常登录）")]}
            close={() => setKickTarget(null)}
            submit="确认强制下线"
            confirmTitle="强制玩家下线"
            confirmText={"确认踢出玩家 " + kickTarget.userid + " 的当前在线会话？"}
            onSave={(d) =>
              request("players/" + kickTarget.userid + "/kick", {
                reason: d.reason,
              })
            }
            onDone={(res) => {
              setKickTarget(null);
              setRefresh((v) => v + 1);
              const parts = ["已注销登录会话"];
              if (res?.staleRouteCleared) parts.push("并清除已关闭房间残留路由");
              if (res?.activeRoomRoute) parts.push("（玩家仍在活跃房间 " + res.activeRoomRoute + " 中）");
              notify(parts.join(""));
            }}
          />
        </Dialog>
      )}
      <CredentialReceiptDialog
        receipt={initReceipt}
        onClose={() => setInitReceipt(null)}
      />
    </>
  );
}

export const clubRoleLabels = {
  0: "会长",
  1: "管理员",
  2: "合伙人",
  3: "普通成员",
  4: "原会长",
  5: "原管理员",
};

export function ClubOverview({
  groupId,
  identity = null,
  RoomLookup: RoomLookupComp = RoomLookup,
  PlayerProfile: ProfileComp = PlayerProfile,
  Tickets: TicketsComp = Tickets,
  navigate = null,
}) {
  const state = useLoad("workbench/clubs/" + groupId + "/overview");
  const [tab, setTab] = useState("coreMembers");
  const [inspectActivity, setInspectActivity] = useState(null);
  const [inspectUid, setInspectUid] = useState(null);
  const [clearingNotice, setClearingNotice] = useState(false);
  useEffect(() => {
    setTab("coreMembers");
    setInspectActivity(null);
    setInspectUid(null);
    setClearingNotice(false);
  }, [groupId]);
  const canViewPlayers =
    Boolean(identity) && allowed(identity, "players") && Boolean(ProfileComp);
  const canViewRooms =
    Boolean(identity) && allowed(identity, "rooms") && Boolean(RoomLookupComp);
  return (
    <Load state={state}>
      {(data) => {
        const club = data.club || {};
        const stats = data.stats || {};
        return (
          <div className="op-stack">
            <SummaryStrip
              label="俱乐部核心指标"
              items={[
                { key: "members", label: "总成员数", value: Number(stats.totalMembers) || 0, tone: "info" },
                { key: "partners", label: "合伙人", value: Number(stats.partners) || 0, tone: "good" },
                { key: "managers", label: "管理员", value: Number(stats.managers) || 0, tone: "info" },
                { key: "vault", label: "会长未领分成", value: Number(club.profit_club_count) || 0, tone: "warn" },
                { key: "totalProfit", label: "累计总分成", value: Number(club.profit_count) || 0, tone: "muted" },
              ]}
            />
            <Table
              title="俱乐部配置概览"
              rows={[
                {
                  ...club,
                  owner_display: club.owner_name
                    ? `${club.ower_id}（${club.owner_name}）`
                    : club.ower_id,
                },
              ]}
              columns={[
                "group_id",
                "show_group_id",
                "group_name",
                "owner_display",
                "cost_pattern",
                "commission",
                "cost_limit",
                "strength_limit",
                "create_time",
              ]}
              labels={{
                owner_display: "会长 UID",
                cost_limit: "抽水起征线",
                strength_limit: "实力分门槛",
              }}
              action={
                canViewPlayers && club.ower_id
                  ? () => (
                      <Action onClick={() => setInspectUid(club.ower_id)}>
                        会长档案
                      </Action>
                    )
                  : undefined
              }
            />
            {club.notice && (
              <div className="split-line">
                <p className="op-note">
                  <strong>联盟公告：</strong>
                  {club.notice}
                </p>
                {allowed(identity, "clubs") && (
                  <Action danger onClick={() => setClearingNotice(true)}>
                    清理违规公告
                  </Action>
                )}
              </div>
            )}
            <div className="split-line">
              <Tabs
                label="俱乐部治理明细"
                items={{
                  coreMembers: "核心成员与合伙人",
                  partnerAudit: "合伙人树与对账",
                  templates: "玩法房间模板",
                  distributions: "玩法分成规则",
                  vaultReceipts: "保险箱与存取流水",
                  bills: "近期牛牛扣费账单",
                }}
                value={tab}
                onChange={setTab}
              />
              <div className="op-inline">
                {tab === "coreMembers" && (
                  <a
                    className="op-link"
                    href={"workbench/clubs/" + groupId + "/members.csv"}
                    download
                  >
                    导出成员名册（CSV）
                  </a>
                )}
                {tab === "vaultReceipts" && (
                  <a
                    className="op-link"
                    href={"workbench/clubs/" + groupId + "/ledger.csv?kind=vault"}
                    download
                  >
                    导出保险箱流水（CSV）
                  </a>
                )}
                {tab === "bills" && (
                  <a
                    className="op-link"
                    href={"workbench/clubs/" + groupId + "/ledger.csv?kind=bills"}
                    download
                  >
                    导出扣费账单（CSV）
                  </a>
                )}
              </div>
            </div>
            {tab === "coreMembers" ? (
              <Table
                title="核心成员与合伙人（前 30 名）"
                rows={(data.coreMembers || []).map((m) => {
                  const roleCode = m.player_type == null ? 3 : Number(m.player_type);
                  return {
                    ...m,
                    role_text: clubRoleLabels[roleCode] || String(m.player_type ?? "普通成员"),
                  };
                })}
                columns={[
                  "player_id",
                  "nick_name",
                  "role_text",
                  "up_player_id",
                  "point_count",
                  "repository_point",
                  "bonus",
                  "create_time",
                ]}
                labels={{ role_text: "俱乐部职务" }}
                action={
                  canViewPlayers
                    ? (m) =>
                        m.player_id && (
                          <Action onClick={() => setInspectUid(m.player_id)}>
                            玩家档案
                          </Action>
                        )
                    : undefined
                }
              />
            ) : tab === "partnerAudit" ? (
              <ClubPartnerAudit
                initialClubId={String(groupId)}
                embedded
                identity={identity}
                PlayerProfile={ProfileComp}
                RoomLookup={canViewRooms ? RoomLookupComp : undefined}
                Tickets={TicketsComp}
                ClubOverview={ClubOverview}
                navigate={navigate}
              />
            ) : tab === "templates" ? (
              <Table
                title="俱乐部玩法房间模板"
                rows={(data.templates || []).map((t) => ({
                  ...t,
                  status_text: Number(t.status) === 1 ? "启用中" : "已停用",
                }))}
                columns={["id", "name", "level", "game_type", "status_text", "crate_time"]}
                labels={{
                  id: "模板编号",
                  name: "玩法名称",
                  level: "游戏 Level",
                  game_type: "子玩法标记",
                  status_text: "状态",
                  crate_time: "创建时间",
                }}
                empty="该俱乐部尚未创建玩法房间模板。"
              />
            ) : tab === "distributions" ? (
              <Table
                title="玩法分成配置"
                rows={data.distributions || []}
                columns={["config_id", "uid", "nick_name", "fixed_share", "extra_share"]}
                empty="该俱乐部尚未配置自定义合伙人玩法分成。"
              />
            ) : tab === "vaultReceipts" ? (
              <div className="op-stack">
                <Table
                  title="会长保险箱清分回执"
                  rows={data.vaultReceipts || []}
                  columns={["created_at", "operator_uid", "target_uid", "amount", "request_id"]}
                  labels={{ amount: "清分数量" }}
                  empty="近期暂无保险箱清分回执。"
                />
                <Table
                  title="成员保险箱存取与提现流水"
                  rows={(data.vaultHistory || []).map((h) => ({
                    ...h,
                    action_text:
                      {
                        0: "取出 / 提取收益",
                        1: "存入保险箱",
                        2: "提取百人奖池",
                        3: "会长清分",
                      }[Number(h.type)] ?? `类型 ${h.type}`,
                  }))}
                  columns={["id", "player_id", "action_text", "point", "create_time"]}
                  labels={{
                    id: "流水号",
                    player_id: "成员 UID",
                    action_text: "操作类型",
                    point: "积分数量",
                  }}
                  empty="近期暂无成员保险箱存取记录。"
                />
              </div>
            ) : (
              <Table
                title="近期牛牛俱乐部扣费账单"
                rows={data.bills || []}
                columns={["activity_id", "round_index", "fee_total", "created_at"]}
                empty="近期暂无俱乐部牛牛扣费记录。"
                action={
                  canViewRooms
                    ? (row) => (
                        <Action onClick={() => setInspectActivity(row.activity_id)}>
                          查看活动局单
                        </Action>
                      )
                    : undefined
                }
              />
            )}
            {clearingNotice && (
              <Dialog
                title={"清理俱乐部 " + groupId + " 违规公告"}
                note="清理后该俱乐部客户端公告栏将立即置空，原公告摘要与操作原因将永久留存审计日志。"
                onClose={() => setClearingNotice(false)}
              >
                <Form
                  danger
                  fields={[
                    {
                      name: "reason",
                      label: "清理原因（必填）",
                      type: "textarea",
                      maxLength: 200,
                      placeholder: "请说明违规内容或客服工单依据…",
                    },
                  ]}
                  submit="确认清理公告"
                  close={() => setClearingNotice(false)}
                  onSave={(d) =>
                    request("workbench/clubs/" + groupId + "/clear-notice", {
                      reason: d.reason,
                    })
                  }
                  onDone={() => {
                    setClearingNotice(false);
                    state.reload();
                    notify("已清理俱乐部违规公告并写入操作审计。");
                  }}
                />
              </Dialog>
            )}
            {inspectActivity && canViewRooms && (
              <Dialog
                wide
                title={"牛牛活动 " + inspectActivity + " · 局单复核"}
                onClose={() => setInspectActivity(null)}
              >
                <RoomLookupComp
                  initial={{ kind: "activity", code: String(inspectActivity) }}
                  identity={identity}
                />
              </Dialog>
            )}
            {inspectUid && canViewPlayers && (
              <Dialog
                wide
                title={"玩家服务档案 · UID " + inspectUid}
                onClose={() => setInspectUid(null)}
              >
                <ProfileComp
                  uid={inspectUid}
                  identity={identity}
                  RoomLookup={RoomLookupComp}
                  Tickets={TicketsComp}
                  ClubOverview={ClubOverview}
                  navigate={navigate}
                />
              </Dialog>
            )}
          </div>
        );
      }}
    </Load>
  );
}

export function Clubs({ identity, navigate, initialTab, initialClubId, navSeq }) {
  const [clubReport, setClubReport] = useState(null);
  const [clubOverview, setClubOverview] = useState(() =>
    initialClubId && initialTab !== "partnerAudit" ? initialClubId : null,
  );
  const [profileUid, setProfileUid] = useState(null);
  const [roleFilter, setRoleFilter] = useState("all");
  useEffect(() => {
    if (initialClubId && initialTab !== "partnerAudit") {
      setClubOverview(initialClubId);
    } else if (initialTab === "partnerAudit" || navSeq) {
      setClubOverview(null);
    }
  }, [initialClubId, initialTab, navSeq]);
  const canViewPlayers = allowed(identity, "players");
  const roomLookup = identity?.permissions?.includes("rooms") ? RoomLookup : undefined;
  return (
    <>
      <SelectView
        initialView={initialTab}
        navSeq={navSeq}
        items={{
          clubs: "俱乐部",
          leaderboard: "健康活跃榜",
          partnerAudit: "合伙人树与对账",
          unionGovernance: "联盟与跨群治理",
          unions: "联盟",
          clubMembers: "成员归属",
          daily: "经营日报",
        }}
      >
        {(kind) =>
          kind === "leaderboard" ? (
            <ClubLeaderboard
              onOpenOverview={setClubOverview}
              onOpenReport={setClubReport}
              onOpenOwner={canViewPlayers ? setProfileUid : null}
            />
          ) : kind === "partnerAudit" ? (
            <ClubPartnerAudit
              initialClubId={initialClubId ? String(initialClubId) : ""}
              identity={identity}
              PlayerProfile={PlayerProfile}
              RoomLookup={roomLookup}
              Tickets={Tickets}
              ClubOverview={ClubOverview}
              navigate={navigate}
            />
          ) : kind === "unionGovernance" ? (
            <UnionGovernance
              identity={identity}
              onOpenOverview={setClubOverview}
              onOpenPartnerAudit={
                navigate
                  ? (cid) => navigate("clubs", { tab: "partnerAudit", clubId: cid })
                  : null
              }
              PlayerProfile={PlayerProfile}
              RoomLookup={roomLookup}
              Tickets={Tickets}
              ClubOverview={ClubOverview}
              navigate={navigate}
            />
          ) : kind === "daily" ? (
            <GameActivity clubs identity={identity} RoomLookup={roomLookup} />
          ) : (
            <Report
              kind={kind}
              params={
                kind === "clubMembers" && roleFilter !== "all"
                  ? { role: roleFilter }
                  : undefined
              }
              filters={
                kind === "clubMembers" ? (
                  <>
                    <Field label="成员职务">
                      <select
                        value={roleFilter}
                        onChange={(e) => setRoleFilter(e.target.value)}
                      >
                        <option value="all">全部职务</option>
                        <option value="0">会长</option>
                        <option value="1">管理员</option>
                        <option value="2">合伙人</option>
                        <option value="3">普通成员</option>
                      </select>
                    </Field>
                    {roleFilter !== "all" && (
                      <Action onClick={() => setRoleFilter("all")}>
                        清除职务筛选
                      </Action>
                    )}
                  </>
                ) : undefined
              }
              format={
                kind === "clubMembers"
                  ? (r) => {
                      const roleCode = r.player_type == null ? 3 : Number(r.player_type);
                      return {
                        ...r,
                        player_type:
                          clubRoleLabels[roleCode] ?? r.player_type ?? "普通成员",
                      };
                    }
                  : undefined
              }
              action={
                kind === "clubs"
                  ? (row) => (
                      <div className="op-inline">
                        <Action onClick={() => setClubOverview(row.group_id)}>
                          俱乐部详情
                        </Action>
                        <Action onClick={() => setClubReport(row.group_id)}>
                          查看日报
                        </Action>
                        {canViewPlayers && row.ower_id && (
                          <Action onClick={() => setProfileUid(row.ower_id)}>
                            会长档案
                          </Action>
                        )}
                      </div>
                    )
                  : kind === "clubMembers"
                    ? (row) => (
                        <div className="op-inline">
                          {row.group_id && (
                            <Action onClick={() => setClubOverview(row.group_id)}>
                              俱乐部详情
                            </Action>
                          )}
                          {canViewPlayers && row.player_id && (
                            <Action onClick={() => setProfileUid(row.player_id)}>
                              玩家档案
                            </Action>
                          )}
                        </div>
                      )
                    : undefined
              }
              title={
                {
                  clubs: "俱乐部列表",
                  unions: "联盟列表",
                  clubMembers: "俱乐部成员",
                }[kind]
              }
              placeholder={
                {
                  clubs: "名称、内部编号、展示编号或会长 UID",
                  unions: "联盟编号或名称",
                  clubMembers: "俱乐部编号、展示编号、玩家昵称/UID 或上级 UID",
                }[kind]
              }
            />
          )
        }
      </SelectView>
      {clubOverview && (
        <Dialog
          wide
          title={"俱乐部 #" + clubOverview + " · 治理与账务详情"}
          onClose={() => setClubOverview(null)}
        >
          <ClubOverview
            groupId={clubOverview}
            identity={identity}
            RoomLookup={roomLookup}
            PlayerProfile={PlayerProfile}
            Tickets={Tickets}
            navigate={navigate}
          />
        </Dialog>
      )}
      {clubReport && (
        <Dialog
          wide
          title={"俱乐部 " + clubReport + " · 经营日报"}
          onClose={() => setClubReport(null)}
        >
          <GameActivity clubs initialClub={String(clubReport)} identity={identity} RoomLookup={roomLookup} />
        </Dialog>
      )}
      {profileUid && canViewPlayers && (
        <Dialog
          wide
          title={"玩家服务档案 · UID " + profileUid}
          onClose={() => setProfileUid(null)}
        >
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
    </>
  );
}

export function Tickets({
  identity,
  initialId,
  initialTab,
  initialCaseId,
  navSeq,
  navigate,
}) {
  return (
    <CaseQueue
      identity={identity}
      RoomLookup={RoomLookup}
      roomKinds={roomKinds}
      initialId={initialId}
      initialTab={initialTab}
      initialCaseId={initialCaseId}
      navSeq={navSeq}
      PlayerProfile={PlayerProfile}
      Tickets={Tickets}
      ClubOverview={ClubOverview}
      navigate={navigate}
    />
  );
}

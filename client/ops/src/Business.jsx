import React, { useEffect, useState } from "react";
import { Players, Clubs, ClubOverview, Tickets, RoomLookup } from "./ServiceDesk";
import { PlayerProfile } from "./PlayerProfile";
import { Orders, Issue, Agents, Promotion, Ledger } from "./Commerce";
import { Access, Settings } from "./Administration";
import Content from "./Content";
import { Fulfillment } from "./RewardOperations";
import AuditHistory from "./AuditHistory";
import { CardReviews } from "./CardReviews";
import GameCatalog from "./GameCatalog";
import GameActivity from "./GameActivity";
import LiveRoomMonitor from "./LiveRoomMonitor";
import PlaystyleDiagnostics from "./PlaystyleDiagnostics";
import HundredEcologyCenter from "./HundredEcologyCenter";
import CrashDiagnostics from "./CrashDiagnostics";
import Maintenance from "./Maintenance";
import RiskRadar from "./RiskRadar";
import GameRiskCenter from "./GameRiskCenter";
import { Action, Button, CopyButton, Field, Message, useTask } from "./ui";
import { allowed, Dialog, Form, SelectView, Report, numberField, uidField } from "./controls";
import { query, request } from "./api";
import { confirmAction, notify } from "./feedback";
import { CASE_PATH, broadcastSupportChange } from "./supportConstants";
import "./business.css";

export { PublicArticle } from "./Content";

function TestWhitelistManager({ identity, navigate }) {
  const [tick, setTick] = useState(0);
  const [editing, setEditing] = useState(null);
  const [profileUid, setProfileUid] = useState(null);
  const task = useTask();
  const canViewPlayers = allowed(identity, "players");
  const roomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;
  return (
    <div className="op-stack">
      <Message value={task.message} onClose={task.clearMessage} />
      <Report
        kind="tests"
        title="测试白名单管理"
        placeholder="玩家 UID 或游戏 Level"
        refresh={tick}
        format={(r) => ({
          ...r,
          isTest_label: Number(r.isTest) === 1 ? "测试白名单" : "普通",
          status_label: Number(r.status) === 1 ? "启用" : "停用",
        })}
        columns={["userid", "level", "isTest_label", "status_label", "create_time"]}
        renderers={{
          userid: (v) =>
            v && canViewPlayers ? (
              <Action onClick={() => setProfileUid(String(v))}>{v}</Action>
            ) : (
              v
            ),
        }}
        labels={{
          isTest_label: "白名单标记",
          status_label: "状态",
        }}
        extra={
          <Button theme="solid" onClick={() => setEditing({})}>
            新增测试名单
          </Button>
        }
        action={(r) => (
          <div className="op-inline">
            <Action
              disabled={task.busy}
              onClick={() =>
                task.run(async () => {
                  await request("workbench/test-configs/save", {
                    uid: Number(r.userid),
                    level: Number(r.level),
                    isTest: Number(r.isTest ?? 1),
                    status: Number(r.status) === 1 ? 0 : 1,
                  });
                  setTick((n) => n + 1);
                  notify(
                    Number(r.status) === 1
                      ? "已停用该测试名单配置。"
                      : "已启用该测试名单配置。",
                  );
                })
              }
            >
              {Number(r.status) === 1 ? "停用" : "启用"}
            </Action>
            <Action
              danger
              disabled={task.busy}
              onClick={async () => {
                const ok = await confirmAction({
                  title: "移除测试白名单",
                  message: `确认移除玩家 ${r.userid} 在场次 Level ${r.level} 的测试名单配置？`,
                  confirmLabel: "确认移除",
                  danger: true,
                });
                if (!ok) return;
                task.run(async () => {
                  await request("workbench/test-configs/delete", {
                    uid: Number(r.userid),
                    level: Number(r.level),
                  });
                  setTick((n) => n + 1);
                  notify("已移除测试名单配置。");
                });
              }}
            >
              移除
            </Action>
          </div>
        )}
      />
      {editing && (
        <Dialog title="新增或更新测试白名单" onClose={() => setEditing(null)}>
          <Form
            fields={[
              uidField,
              numberField("level", "游戏 Level（如 302 牛牛、324 斗地主、101 百人龙虎）", 1, 999999),
              {
                name: "isTest",
                label: "测试白名单标记",
                options: { 1: "启用测试资格（1）", 0: "关闭（0）" },
              },
              {
                name: "status",
                label: "生效状态",
                options: { 1: "启用（1）", 0: "停用（0）" },
              },
            ]}
            close={() => setEditing(null)}
            submit="保存配置"
            onSave={(d) =>
              request("workbench/test-configs/save", {
                uid: Number(d.uid),
                level: Number(d.level),
                isTest: Number(d.isTest),
                status: Number(d.status),
              })
            }
            onDone={() => {
              setEditing(null);
              setTick((n) => n + 1);
              notify("测试白名单配置已保存。");
            }}
          />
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
    </div>
  );
}

const gameMsgTypes = {
  1: "协议 / 业务异常",
  2: "Lua 脚本崩溃",
};

function ClientTelemetryManager({ identity, navigate, initialFilter = null }) {
  const [inspecting, setInspecting] = useState(null);
  const [profileUid, setProfileUid] = useState(null);
  const [msgType, setMsgType] = useState(() => initialFilter?.msgType ?? "");
  const [levelDraft, setLevelDraft] = useState(() => initialFilter?.level ?? "");
  const [levelFilter, setLevelFilter] = useState(() => initialFilter?.level ?? "");
  useEffect(() => {
    if (!initialFilter) return;
    setMsgType(initialFilter.msgType ?? "");
    const lvl = initialFilter.level ?? "";
    setLevelDraft(lvl);
    setLevelFilter(lvl);
  }, [initialFilter]);
  const canTickets = allowed(identity, "tickets");
  const canViewPlayers = allowed(identity, "players");
  const roomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;
  const convertTask = useTask();

  async function convertToCase(row) {
    let ok = false;
    await convertTask.run(async () => {
      const res = await request(CASE_PATH + "/from-source", {
        kind: "game_message",
        id: Number(row.id),
      });
      ok = true;
      broadcastSupportChange();
      notify("已定位客户端异常关联工单 #" + res.id + "。");
      if (navigate && canTickets) {
        navigate("tickets", { tab: "cases", caseId: res.id });
      }
    });
    return ok;
  }

  const telemetryParams = {
    msgType: msgType || undefined,
    level: levelFilter || undefined,
  };

  return (
    <div className="op-stack">
      <Message value={convertTask.message} onClose={convertTask.clearMessage} />
      <Report
        kind="gameMessages"
        title="客户端异常与错误上报"
        placeholder="玩家 UID、记录编号或堆栈关键词"
        initialKey={initialFilter?.key || ""}
        navSeq={initialFilter?._seq}
        params={telemetryParams}
        filters={
          <>
            <Field label="异常分类">
              <select value={msgType} onChange={(e) => setMsgType(e.target.value)}>
                <option value="">全部分类</option>
                <option value="1">协议 / 业务异常 (1)</option>
                <option value="2">Lua 脚本崩溃 (2)</option>
              </select>
            </Field>
            <Field label="游戏 Level">
              <input
                type="search"
                inputMode="numeric"
                maxLength={6}
                value={levelDraft}
                placeholder="如 302"
                onChange={(e) => {
                  const v = e.target.value.replace(/[^\d]/g, "");
                  setLevelDraft(v);
                  if (!v) setLevelFilter("");
                }}
                onKeyDown={(e) => {
                  if (e.key === "Enter") {
                    e.preventDefault();
                    setLevelFilter(levelDraft.trim());
                  }
                }}
                onBlur={() => setLevelFilter(levelDraft.trim())}
              />
            </Field>
            {(msgType || levelFilter || levelDraft) && (
              <Action
                onClick={() => {
                  setMsgType("");
                  setLevelDraft("");
                  setLevelFilter("");
                }}
              >
                清除分类/Level
              </Action>
            )}
          </>
        }
        format={(r) => {
          const text = String(r.msg ?? "");
          return {
            ...r,
            type_label: gameMsgTypes[Number(r.type)] || `类型 ${r.type ?? 0}`,
            msg_snippet: text.length > 96 ? text.slice(0, 96) + "…" : text,
          };
        }}
        columns={["id", "uid", "level", "type_label", "msg_snippet", "date"]}
        labels={{
          id: "上报编号",
          uid: "玩家 UID",
          level: "游戏 Level",
          type_label: "异常分类",
          msg_snippet: "异常摘要",
          date: "上报时间",
        }}
        renderers={{
          uid: (val) =>
            canViewPlayers && Number(val) > 0 ? (
              <Action onClick={() => setProfileUid(val)} title="打开玩家服务档案">
                {val}
              </Action>
            ) : (
              <span className="record-value">{val ?? "—"}</span>
            ),
        }}
        extra={(currentKey) => (
          <a
            className="op-link"
            href={query("workbench/game-messages.csv", {
              key: currentKey || undefined,
              msgType: msgType || undefined,
              level: levelFilter || undefined,
            })}
            download
          >
            导出异常日志（CSV）
          </a>
        )}
        action={(r) => (
          <div className="op-inline">
            <Action onClick={() => setInspecting(r)}>查看堆栈</Action>
            {canTickets && Number(r.uid) > 0 && (
              <Action
                disabled={convertTask.busy}
                onClick={() => convertToCase(r)}
              >
                转为工单
              </Action>
            )}
          </div>
        )}
        empty="当前暂无客户端异常上报记录。"
      />
      {inspecting && (
        <Dialog
          wide
          title={`客户端异常详情 · #${inspecting.id}（UID ${inspecting.uid ?? "未知"} / Level ${inspecting.level ?? 0}）`}
          note={`上报时间：${inspecting.date || "未记录"} · 分类：${gameMsgTypes[Number(inspecting.type)] || inspecting.type}`}
          onClose={() => setInspecting(null)}
        >
          <div className="op-stack">
            <div className="op-code-block">
              <pre>{String(inspecting.msg ?? "")}</pre>
              <CopyButton
                text={String(inspecting.msg ?? "")}
                label="复制完整堆栈"
              />
            </div>
            <Message value={convertTask.message} onClose={convertTask.clearMessage} />
            <div className="op-actions">
              {canTickets && Number(inspecting.uid) > 0 && (
                <Button
                  theme="solid"
                  disabled={convertTask.busy}
                  onClick={async () => {
                    const ok = await convertToCase(inspecting);
                    if (ok) setInspecting(null);
                  }}
                >
                  转为客服工单跟进
                </Button>
              )}
              <Action onClick={() => setInspecting(null)}>关闭</Action>
            </div>
          </div>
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
    </div>
  );
}

function TelemetryWorkspace({ identity, navigate, initialTab, navSeq }) {
  const [rawFilter, setRawFilter] = useState(null);
  const [subTabOverride, setSubTabOverride] = useState(null);
  const effectiveTab = subTabOverride?.tab || initialTab;
  const effectiveSeq = (navSeq || 0) * 1000 + (subTabOverride?.seq || 0);
  useEffect(() => {
    setSubTabOverride(null);
  }, [initialTab, navSeq]);
  return (
    <SelectView
      label="异常诊断视角"
      initialView={effectiveTab}
      navSeq={effectiveSeq}
      items={{ clusters: "异常签名聚类", raw: "原始异常日志" }}
    >
      {(tk) =>
        tk === "clusters" ? (
          <CrashDiagnostics
            identity={identity}
            navigate={navigate}
            RoomLookup={RoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
            onOpenRaw={(flt) => {
              const seq = Date.now();
              setRawFilter({ ...flt, _seq: seq });
              setSubTabOverride({ tab: "raw", seq });
            }}
          />
        ) : (
          <ClientTelemetryManager
            identity={identity}
            navigate={navigate}
            initialFilter={rawFilter}
          />
        )
      }
    </SelectView>
  );
}

export default function Business({ page, identity, navigate, routeState }) {
  const props = { identity, navigate };
  switch (page) {
    case "players":
      return <Players {...props} initialFilter={routeState} />;
    case "rooms":
      return (
        <SelectView
          initialView={routeState?.tab}
          navSeq={routeState?._navSeq}
          items={{
            live: "实时监控",
            hundredEcology: "百人庄家与限红",
            search: "牌桌查询",
            diagnostics: "热度与解散诊断",
            games: "游戏目录",
            daily: "经营日报",
          }}
        >
          {(kind) =>
            kind === "live" ? (
              <LiveRoomMonitor
                identity={identity}
                navigate={navigate}
                initialLevel={routeState?.level}
                navSeq={routeState?._navSeq}
                RoomLookup={RoomLookup}
                Tickets={Tickets}
                ClubOverview={ClubOverview}
              />
            ) : kind === "hundredEcology" ? (
              <HundredEcologyCenter
                identity={identity}
                navigate={navigate}
                RoomLookup={RoomLookup}
                Tickets={Tickets}
                ClubOverview={ClubOverview}
              />
            ) : kind === "search" ? (
              <RoomLookup
                key={routeState?.room ? `${routeState.room.kind}:${routeState.room.code}:${routeState._navSeq || 0}` : "default"}
                identity={identity}
                initial={routeState?.room}
              />
            ) : kind === "diagnostics" ? (
              <PlaystyleDiagnostics
                onOpenLive={(level) => navigate("rooms", { tab: "live", level })}
                onOpenDaily={(level) => navigate("rooms", { tab: "daily", level })}
              />
            ) : kind === "daily" ? (
              <GameActivity
                identity={identity}
                initialLevel={routeState?.level}
                navSeq={routeState?._navSeq}
                RoomLookup={RoomLookup}
              />
            ) : (
              <GameCatalog
                identity={identity}
                RoomLookup={RoomLookup}
              />
            )
          }
        </SelectView>
      );
    case "clubs":
      return (
        <Clubs
          {...props}
          initialTab={routeState?.tab}
          initialClubId={routeState?.clubId}
          navSeq={routeState?._navSeq}
        />
      );
    case "tickets":
      return (
        <Tickets
          {...props}
          initialTab={routeState?.tab}
          initialCaseId={routeState?.caseId}
          navSeq={routeState?._navSeq}
        />
      );
    case "agents":
      return (
        <Agents
          {...props}
          initialTab={routeState?.tab}
          initialKey={routeState?.key}
          navSeq={routeState?._navSeq}
        />
      );
    case "promotion":
      return (
        <Promotion
          {...props}
          initialTab={routeState?.tab}
          navSeq={routeState?._navSeq}
          RoomLookup={RoomLookup}
          Tickets={Tickets}
          ClubOverview={ClubOverview}
        />
      );
    case "orders":
      return <Orders {...props} initialFilter={routeState} />;
    case "ledger":
      return (
        <Ledger
          {...props}
          initialTab={routeState?.tab}
          navSeq={routeState?._navSeq}
        />
      );
    case "issueReview":
      return <CardReviews />;
    case "issue":
      return <Issue {...props} />;
    case "content":
      return (
        <Content
          {...props}
          initialTab={routeState?.tab}
          initialCode={routeState?.code}
          navSeq={routeState?._navSeq}
          RoomLookup={RoomLookup}
          Tickets={Tickets}
          ClubOverview={ClubOverview}
        />
      );
    case "fulfill":
      return (
        <Fulfillment
          {...props}
          initialCode={routeState?.code}
          navSeq={routeState?._navSeq}
          RoomLookup={RoomLookup}
          Tickets={Tickets}
          ClubOverview={ClubOverview}
        />
      );
    case "settings":
      return <Settings />;
    case "access":
      return (
        <Access
          {...props}
          initialTab={routeState?.tab}
          navSeq={routeState?._navSeq}
        />
      );
    case "audit":
      return (
        <AuditHistory
          {...props}
          initialFilter={routeState}
          PlayerProfile={PlayerProfile}
          RoomLookup={allowed(identity, "rooms") ? RoomLookup : undefined}
          Tickets={Tickets}
          ClubOverview={ClubOverview}
        />
      );
    case "system":
      return (
        <SelectView
          initialView={routeState?.tab}
          navSeq={routeState?._navSeq}
          items={{
            maintenance: "数据库维护",
            risk: "风控异常雷达",
            tests: "测试名单",
            telemetry: "客户端异常日志",
          }}
        >
          {(kind) =>
            kind === "maintenance" ? (
              <Maintenance {...props} />
            ) : kind === "risk" ? (
              allowed(identity, "ledger") || allowed(identity, "system") ? (
                <SelectView
                  label="风控视角切换"
                  initialView={routeState?.riskTab}
                  navSeq={routeState?._navSeq}
                  items={{ ops: "运营行为风控", game: "牌局盈亏与洗分" }}
                >
                  {(rk) =>
                    rk === "game" ? (
                      <GameRiskCenter
                        identity={identity}
                        navigate={navigate}
                        RoomLookup={RoomLookup}
                        Tickets={Tickets}
                        ClubOverview={ClubOverview}
                      />
                    ) : (
                      <RiskRadar identity={identity} navigate={navigate} />
                    )
                  }
                </SelectView>
              ) : (
                <RiskRadar identity={identity} navigate={navigate} />
              )
            ) : kind === "telemetry" ? (
              <TelemetryWorkspace
                identity={identity}
                navigate={navigate}
                initialTab={routeState?.telemetryTab}
                navSeq={routeState?._navSeq}
              />
            ) : (
              <TestWhitelistManager identity={identity} navigate={navigate} />
            )
          }
        </SelectView>
      );
    default:
      return null;
  }
}

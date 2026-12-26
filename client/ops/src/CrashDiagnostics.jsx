import React, { useState } from "react";
import { query, request } from "./api";
import { Action, Badge, Button, CopyButton, Field, Load, Message, Panel, SummaryStrip, Table, useLoad, useTask } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { notify } from "./feedback";
import { PlayerProfile } from "./PlayerProfile";
import { CASE_PATH, broadcastSupportChange } from "./supportConstants";

const WINDOWS = { "24": "近 24 小时", "72": "近 72 小时", "168": "近 7 天" };
const SPIKE_META = {
  NEW: { label: "新增首发", tone: "bad" },
  SPIKE: { label: "激增告警", tone: "bad" },
  RISING: { label: "明显上升", tone: "warn" },
  STABLE: { label: "平稳", tone: "muted" },
};

function fmtNum(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return Number(v).toLocaleString("zh-CN");
}

function fmtCompact(v) {
  const n = Number(v || 0);
  if (n >= 10000) return `${(n / 10000).toFixed(1)}w`;
  if (n >= 1000) return `${(n / 1000).toFixed(1)}k`;
  return String(n);
}

/** 客户端崩溃与异常签名聚类诊断台（严格依赖 system 权限；批量转工单需同时具备 tickets 权限）。 */
export default function CrashDiagnostics({
  identity,
  navigate,
  onOpenRaw,
  RoomLookup,
  Tickets,
  ClubOverview,
}) {
  const [windowHours, setWindowHours] = useState("24");
  const [msgType, setMsgType] = useState("");
  const [levelDraft, setLevelDraft] = useState("");
  const [levelFilter, setLevelFilter] = useState("");
  const [selectedIds, setSelectedIds] = useState([]);
  const [inspecting, setInspecting] = useState(null);
  const [profileUid, setProfileUid] = useState(null);
  const task = useTask();

  const canTickets = allowed(identity, "tickets");
  const canPlayers = allowed(identity, "players");
  const stableRoomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;

  const params = {
    windowHours,
    msgType: msgType || undefined,
    level: levelFilter || undefined,
  };
  const state = useLoad(query("workbench/telemetry/diagnostics", params));

  React.useEffect(() => {
    setSelectedIds([]);
  }, [windowHours, msgType, levelFilter]);

  function forceRefresh() {
    state.reload(false, query("workbench/telemetry/diagnostics", { ...params, refresh: "true" }));
  }

  async function convertSingle(logId) {
    if (!logId) return false;
    let ok = false;
    await task.run(async () => {
      const res = await request(CASE_PATH + "/from-source", {
        kind: "game_message",
        id: Number(logId),
      });
      ok = true;
      broadcastSupportChange();
      notify("已定位或创建关联工单 #" + res.id + "。");
      state.reload(false, query("workbench/telemetry/diagnostics", { ...params, refresh: "true" }));
      if (navigate && canTickets) {
        navigate("tickets", { tab: "cases", caseId: res.id });
      }
    });
    return ok;
  }

  async function batchConvert(ids) {
    if (!ids.length) return;
    await task.run(async () => {
      const res = await request(CASE_PATH + "/from-game-messages", { ids: ids.slice(0, 20) });
      const created = (res?.createdIds || []).length;
      const existed = (res?.existingIds || []).length;
      const skipped = Number(res?.skippedInvalidUid) || 0;
      setSelectedIds([]);
      broadcastSupportChange();
      notify(
        `批量转单完成：新建 ${created} 单`
          + (existed > 0 ? `，复用已有 ${existed} 单` : "")
          + (skipped > 0 ? `，跳过无 UID 日志 ${skipped} 条` : "")
          + "。",
      );
      forceRefresh();
    });
  }

  return (
    <div className="op-stack">
      <Panel
        title="客户端异常与 Lua 崩溃签名聚类诊断"
        hint="自动归并动态 UID、房号、内存地址与时间戳，按影响玩家数与环比涨幅排序聚类，快速定位版本回归与崩溃风暴。"
        action={
          <div className="op-inline">
            <Tabs label="聚类窗口" items={WINDOWS} value={windowHours} onChange={setWindowHours} />
            <a
              className="op-link"
              href={query("workbench/telemetry/diagnostics.csv", params)}
              download
            >
              导出聚类报表（CSV）
            </a>
            <Action onClick={forceRefresh}>强制刷新</Action>
          </div>
        }
      >
        <div className="op-stack">
          <div className="op-subbar">
            <div className="op-inline">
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
                  清除筛选
                </Action>
              )}
            </div>
          </div>

          <Message value={task.message} onClose={task.clearMessage} />

          <Load state={state}>
            {(data) => {
              const sum = data.summary || {};
              const clusters = data.clusters || [];
              const byLevel = data.byLevel || [];
              const hourly = data.hourly24 || [];
              const maxHourly = Math.max(1, ...hourly.map((h) => Number(h.events || 0)));

              const convertibleIds = clusters
                .filter((c) => c.latestValidUidId && !c.linkedCaseId)
                .map((c) => c.latestValidUidId);
              const selectedSet = new Set(selectedIds);
              const validSelected = convertibleIds.filter((id) => selectedSet.has(id));

              return (
                <div className="op-stack">
                  {sum.truncated && (
                    <div className="feedback is-warn" role="status">
                      <span>
                        近期上报量较大，已按主键倒序保护性截断最近 10,000 条日志（覆盖至{" "}
                        {sum.coverageSince || "未知"}），上期环比仅供参考。
                      </span>
                    </div>
                  )}

                  <SummaryStrip
                    label="异常聚类概览"
                    items={[
                      {
                        key: "events",
                        label: `${WINDOWS[windowHours]}异常总次数`,
                        value: fmtNum(sum.totalEvents),
                        hint: `独立签名 ${fmtNum(sum.signatureCount)} 类`,
                        tone: Number(sum.totalEvents) > 0 ? "info" : "muted",
                      },
                      {
                        key: "uids",
                        label: "波及独立玩家数",
                        value: fmtNum(sum.uniqueAffectedUids),
                        hint: "按有效玩家 UID 去重",
                        tone: Number(sum.uniqueAffectedUids) >= 20 ? "warn" : "info",
                      },
                      {
                        key: "lua",
                        label: "Lua 脚本崩溃次数",
                        value: fmtNum(sum.luaCrashCount),
                        hint: "异常类型 type = 2",
                        tone: Number(sum.luaCrashCount) > 0 ? "bad" : "good",
                      },
                      {
                        key: "spiking",
                        label: "首发 / 激增签名",
                        value: fmtNum(sum.spikingClusters),
                        hint: "相对上一等长窗口激增或新出现",
                        tone: Number(sum.spikingClusters) > 0 ? "bad" : "good",
                      },
                    ]}
                  />

                  {canTickets && convertibleIds.length > 0 && (
                    <div className="split-line">
                      <div className="op-inline">
                        <Action
                          size="small"
                          disabled={task.busy}
                          onClick={() =>
                            setSelectedIds(
                              validSelected.length === convertibleIds.length ? [] : convertibleIds,
                            )
                          }
                        >
                          {validSelected.length === convertibleIds.length
                            ? "取消全选未转单签名"
                            : `全选可转单签名 (${convertibleIds.length})`}
                        </Action>
                        {validSelected.length > 0 && (
                          <Button
                            size="small"
                            theme="solid"
                            disabled={task.busy}
                            onClick={() => batchConvert(validSelected)}
                          >
                            {task.busy ? "处理中…" : `一键批量转工单 (${validSelected.length})`}
                          </Button>
                        )}
                      </div>
                      {validSelected.length > 0 && (
                        <span className="op-note">已选 {validSelected.length} 个异常聚类（单次上限 20）</span>
                      )}
                    </div>
                  )}

                  <Table
                    title="Top 20 异常签名聚类（按影响玩家数与频次排序）"
                    rows={clusters}
                    rowKey="signatureHash"
                    columns={[
                      "signatureText",
                      "typeLabel",
                      "gameName",
                      "uniqueUids",
                      "occurrences",
                      "spikeBadge",
                      "latestAt",
                      ...(canTickets ? ["linkedCaseId"] : []),
                    ]}
                    labels={{
                      signatureText: "归一化异常签名",
                      typeLabel: "分类",
                      gameName: "场次 / 玩法",
                      uniqueUids: "波及玩家",
                      occurrences: "当前 / 上期",
                      spikeBadge: "环比趋势",
                      latestAt: "最近上报",
                      linkedCaseId: "关联工单",
                    }}
                    renderers={{
                      signatureText: (v, r) => {
                        const targetLogId = r.latestValidUidId;
                        const canCheck = canTickets && Boolean(targetLogId) && !r.linkedCaseId;
                        return (
                          <div className="op-inline" style={{ alignItems: "flex-start" }}>
                            {canCheck && (
                              <input
                                type="checkbox"
                                aria-label={"勾选签名 " + r.signatureHash}
                                checked={selectedSet.has(targetLogId)}
                                onChange={(e) => {
                                  const on = e.target.checked;
                                  setSelectedIds((prev) =>
                                    on
                                      ? [...new Set([...prev, targetLogId])]
                                      : prev.filter((x) => x !== targetLogId),
                                  );
                                }}
                              />
                            )}
                            <div>
                              <code style={{ fontSize: 12, wordBreak: "break-all" }}>{v}</code>
                              <div className="op-note">
                                #{r.signatureHash} · 首次 {r.firstSeenAt || "—"}
                              </div>
                            </div>
                          </div>
                        );
                      },
                      typeLabel: (v, r) => (
                        <Badge tone={Number(r.type) === 2 ? "bad" : "warn"}>{v}</Badge>
                      ),
                      gameName: (v, r) => (
                        <span>
                          {v} <small className="op-note">#{r.level}</small>
                        </span>
                      ),
                      uniqueUids: (v) => <strong>{fmtNum(v)}</strong>,
                      occurrences: (v, r) => (
                        <span style={{ fontVariantNumeric: "tabular-nums" }}>
                          <strong>{fmtNum(v)}</strong> / {fmtNum(r.prevOccurrences)}
                        </span>
                      ),
                      spikeBadge: (v, r) => {
                        const meta = SPIKE_META[v] || SPIKE_META.STABLE;
                        const pctText =
                          r.spikePct != null
                            ? ` (${Number(r.spikePct) > 0 ? "+" : ""}${r.spikePct}%)`
                            : "";
                        return (
                          <Badge tone={meta.tone}>
                            {meta.label}
                            {pctText}
                          </Badge>
                        );
                      },
                      linkedCaseId: (v, r) =>
                        v ? (
                          <Action
                            onClick={() => navigate && navigate("tickets", { tab: "cases", caseId: v })}
                          >
                            #{v} ({r.linkedCaseState === "resolved" ? "已结单" : "处理中"})
                          </Action>
                        ) : (
                          <span className="record-null">未转单</span>
                        ),
                    }}
                    action={(r) => (
                      <div className="op-inline">
                        <Action onClick={() => setInspecting(r)}>示例堆栈</Action>
                        {onOpenRaw && (
                          <Action
                            onClick={() =>
                              onOpenRaw({
                                msgType: String(r.type ?? ""),
                                level: String(r.level ?? ""),
                                key: String(r.latestId || ""),
                              })
                            }
                          >
                            原始日志
                          </Action>
                        )}
                        {canTickets && r.latestValidUidId && !r.linkedCaseId && (
                          <Action
                            disabled={task.busy}
                            onClick={() => convertSingle(r.latestValidUidId)}
                          >
                            转工单
                          </Action>
                        )}
                      </div>
                    )}
                    empty="当前窗口内暂无客户端异常或脚本崩溃聚类。"
                  />

                  <div className="sla-aging-grid">
                    <div className="op-stack">
                      <h3 className="op-subhead">近 24 小时异常上报波峰（北京时间）</h3>
                      <div className="peak-bars" aria-label="近24小时异常上报分布">
                        {hourly.map((h) => {
                          const total = Number(h.events || 0);
                          const pct = total > 0 ? Math.max(8, Math.round((total / maxHourly) * 100)) : 3;
                          return (
                            <div key={h.hour} className="peak-bar-col" title={`${h.label}：${total} 次上报`}>
                              <span className="peak-bar-val">{total > 0 ? fmtCompact(total) : ""}</span>
                              <span className="peak-bar-track">
                                <span
                                  className={"peak-bar-fill" + (total > 0 ? " is-active" : "")}
                                  style={{ height: pct + "%" }}
                                />
                              </span>
                              <small className="peak-bar-hour">{String(h.hour).padStart(2, "0")}</small>
                            </div>
                          );
                        })}
                      </div>
                    </div>
                    <Table
                      title="场次 / 玩法异常分布 Top 15"
                      rows={byLevel}
                      columns={["level", "gameName", "events", "luaCrashes"]}
                      labels={{
                        level: "Level",
                        gameName: "玩法",
                        events: "异常总数",
                        luaCrashes: "Lua 崩溃",
                      }}
                      empty="暂无场次分布数据。"
                    />
                  </div>
                </div>
              );
            }}
          </Load>
        </div>
      </Panel>

      {inspecting && (
        <Dialog
          wide
          title={`异常聚类详情 · #${inspecting.signatureHash}（${inspecting.gameName} #${inspecting.level}）`}
          note={`当前 ${inspecting.occurrences} 次 / 上期 ${inspecting.prevOccurrences} 次 · 波及 ${inspecting.uniqueUids} 名玩家 · 最近 ${inspecting.latestAt}`}
          onClose={() => setInspecting(null)}
        >
          <div className="op-stack">
            <p className="op-note">
              <strong>归一化签名：</strong>
              <code>{inspecting.signatureText}</code>
            </p>
            <div className="op-code-block">
              <pre>{String(inspecting.sampleMsg || "")}</pre>
              <CopyButton text={String(inspecting.sampleMsg || "")} label="复制示例堆栈" />
            </div>
            {canPlayers && (inspecting.samplePlayers || []).length > 0 && (
              <div className="op-inline" style={{ flexWrap: "wrap" }}>
                <strong>受影响样本玩家：</strong>
                {inspecting.samplePlayers.map((p) => (
                  <Action key={p.uid} onClick={() => setProfileUid(String(p.uid))}>
                    UID {p.uid}
                    {p.nickName ? ` (${p.nickName})` : ""}
                  </Action>
                ))}
              </div>
            )}
            <Message value={task.message} onClose={task.clearMessage} />
            <div className="op-actions">
              {canTickets && inspecting.latestValidUidId && (
                <Button
                  theme="solid"
                  disabled={task.busy}
                  onClick={async () => {
                    if (inspecting.linkedCaseId) {
                      const targetId = inspecting.linkedCaseId;
                      setInspecting(null);
                      if (navigate) navigate("tickets", { tab: "cases", caseId: targetId });
                      return;
                    }
                    const ok = await convertSingle(inspecting.latestValidUidId);
                    if (ok) setInspecting(null);
                  }}
                >
                  {inspecting.linkedCaseId ? `查看关联工单 #${inspecting.linkedCaseId}` : "转为客服工单"}
                </Button>
              )}
              <Action onClick={() => setInspecting(null)}>关闭</Action>
            </div>
          </div>
        </Dialog>
      )}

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

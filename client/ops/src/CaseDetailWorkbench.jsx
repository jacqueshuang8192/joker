import React, { useEffect, useState } from "react";
import {
  Action,
  Badge,
  Button,
  CopyButton,
  Field,
  Load,
  Message,
  Pager,
  Primary,
  useLoad,
  useTask,
} from "./ui";
import { allowed, Dialog, Form, noteField } from "./controls";
import { query, request } from "./api";
import { confirmAction, notify } from "./feedback";
import {
  broadcastSupportChange,
  CASE_PAGE_SIZE,
  CASE_PATH,
  CASE_QUICK_REPLIES,
  CASE_SOURCE_NAMES,
  CASE_STATUS_NAMES,
  caseEventKind,
  caseSourceTone,
} from "./supportConstants";
import { QuickReplyManagerModal } from "./SupportSettingsPanel";

const COMPOSER_MODES = {
  reply: {
    label: "回复玩家",
    badge: "玩家可见",
    hint: "回复将同步显示在玩家客户端「我的工单」内，并推送未读红点提醒。",
    placeholder: "输入给玩家的公开回复内容（1 至 500 字）…",
    submit: "发送公开回复",
    tone: "info",
  },
  note: {
    label: "内部跟进",
    badge: "仅后台可见",
    hint: "内部备注仅运营与客服可见，玩家端不会展示此记录。",
    placeholder: "记录排查过程、核对结果或跨岗位交接信息（1 至 500 字）…",
    submit: "保存内部记录",
    tone: "muted",
  },
  resolve: {
    label: "结单",
    badge: "公开结论并关单",
    hint: "填写最终处理结论后将关闭该工单，处理结论会同步展示给玩家。",
    placeholder: "填写明确的处理结论（1 至 500 字）…",
    submit: "确认结单",
    tone: "good",
  },
};

/**
 * 工单一体化处理工作台：
 * 左侧整合工单概要、原始问题描述、结单结论、可视化流转时间线与内联「回复玩家 / 内部跟进 / 结单」操作区；
 * 右侧整合负责人认领与转派、玩家服务档案直达、关联牌桌复核与来源溯源信息。
 * 既可在工单队列宽弹窗中打开，也可由值班待办与玩家服务档案以聚焦模式直接嵌入。
 */
export function CaseDetailWorkbench({
  caseId,
  initialTicket = null,
  identity,
  roomKinds,
  RoomLookup,
  PlayerProfile,
  Tickets,
  ClubOverview = null,
  navigate = null,
  onMutated,
}) {
  const composerId = React.useId();
  const [pages, setPages] = useState([0]);
  const [mode, setMode] = useState("reply");
  const [drafts, setDrafts] = useState({ reply: "", note: "", resolve: "" });
  const [targetStaff, setTargetStaff] = useState("");
  const [subDialog, setSubDialog] = useState(null);
  const draft = drafts[mode] || "";
  function setDraft(updater) {
    setDrafts((prev) => ({
      ...prev,
      [mode]: typeof updater === "function" ? updater(prev[mode] || "") : updater,
    }));
  }

  const detailState = useLoad(caseId ? CASE_PATH + "/" + caseId : null);
  const historyState = useLoad(
    caseId
      ? query(CASE_PATH + "/" + caseId + "/history", { before: pages.at(-1) })
      : null,
  );
  const staffState = useLoad(CASE_PATH + "/operators");
  const quickState = useLoad(query("support-quick-replies", { scope: "case" }));

  const actionTask = useTask();
  const assignTask = useTask();

  const ticket = detailState.data || initialTicket;

  // caseId 切换时重置局部状态，避免残留上一张工单的草稿与分页（各模式草稿相互隔离，防止内部备注误发玩家）
  useEffect(() => {
    setPages([0]);
    setMode("reply");
    setDrafts({ reply: "", note: "", resolve: "" });
    setSubDialog(null);
  }, [caseId]);

  // 工单负责人加载或变化时，同步转派下拉框默认值（支持释放回待认领池及兼容已停用原负责人）
  useEffect(() => {
    if (!ticket) return;
    if (ticket.assignee) {
      setTargetStaff(ticket.assignee);
    } else if (staffState.data?.length) {
      setTargetStaff((prev) => prev || identity?.username || staffState.data[0]);
    }
  }, [ticket?.assignee, staffState.data, identity?.username]);

  function refreshAll() {
    detailState.reload();
    historyState.reload();
    broadcastSupportChange();
    onMutated?.();
  }

  async function claimSelf() {
    if (!ticket || ticket.state !== "open") return;
    await assignTask.run(async () => {
      await request(CASE_PATH + "/" + ticket.id + "/assignment", {
        previous: ticket.assignee ?? null,
        next: identity.username,
      });
      notify("已认领工单 #" + ticket.id + "。");
      refreshAll();
    });
  }

  async function submitReassign(e) {
    e.preventDefault();
    if (!ticket) return;
    const nextAssignee = targetStaff === "__unassign__" ? null : targetStaff || null;
    if (nextAssignee === (ticket.assignee ?? null)) return;
    await assignTask.run(async () => {
      await request(CASE_PATH + "/" + ticket.id + "/assignment", {
        previous: ticket.assignee ?? null,
        next: nextAssignee,
      });
      notify(
        nextAssignee
          ? "已将工单 #" + ticket.id + " 指派给 " + nextAssignee + "。"
          : "已将工单 #" + ticket.id + " 释放回待认领池。",
      );
      refreshAll();
    });
  }

  async function submitComposer(e) {
    e?.preventDefault();
    if (!ticket || ticket.state !== "open") return;
    const text = draft.trim();
    if (!text) return;
    if (mode === "resolve") {
      const ok = await confirmAction({
        title: "确认结单 · #" + ticket.id,
        message: "结单后该工单将转为「已结单」，处理结论将同步推送至玩家客户端。是否确认？",
        confirmLabel: "确认结单",
      });
      if (!ok) return;
    }
    await actionTask.run(async () => {
      if (mode === "reply") {
        await request(CASE_PATH + "/" + ticket.id + "/reply", { text });
        notify("已向玩家发送工单公开回复。");
      } else if (mode === "note") {
        await request(CASE_PATH + "/" + ticket.id + "/notes", { text });
        notify("已保存内部跟进记录。");
      } else {
        await request("cases/" + ticket.id + "/resolve", { resolution: text });
        notify("工单 #" + ticket.id + " 已结单并通知玩家。");
      }
      setDraft("");
      setPages([0]);
      refreshAll();
    });
  }

  if (!ticket) {
    return <Load state={detailState}>{() => null}</Load>;
  }

  const isOpen = ticket.state === "open";
  const sourceLabel = CASE_SOURCE_NAMES[ticket.source_kind] || "后台登记";
  const modeMeta = COMPOSER_MODES[mode];
  const dynamicQuick = (() => {
    const fallbackList = (CASE_QUICK_REPLIES[mode] || []).map((tpl) => ({
      label: tpl.slice(0, 18) + "…",
      text: tpl,
      tooltip: tpl,
    }));
    if (mode === "note" || !Array.isArray(quickState.data) || quickState.data.length === 0) {
      return fallbackList;
    }
    const dbTemplates = quickState.data.map((item) => {
      const cat = item.category && item.category !== "通用" ? item.category : "";
      const baseLabel = item.title || String(item.content || "").slice(0, 18);
      return {
        category: cat,
        label: cat ? `${cat} · ${baseLabel}` : baseLabel,
        text: String(item.content || ""),
        tooltip: (cat ? `【${cat}】` : "") + String(item.content || ""),
      };
    });
    if (mode === "resolve") {
      // 结单模式下将“结单”分组置顶，并追加内置标准结单结论模板，避免通用回复话术遮蔽结单结论
      const resolveFirst = [
        ...dbTemplates.filter((item) => item.category.includes("结单")),
        ...fallbackList,
        ...dbTemplates.filter((item) => !item.category.includes("结单")),
      ];
      const seenTexts = new Set();
      return resolveFirst.filter((item) => {
        if (!item.text || seenTexts.has(item.text)) return false;
        seenTexts.add(item.text);
        return true;
      });
    }
    return dbTemplates;
  })();
  const canViewRooms = allowed(identity, "rooms") && Boolean(RoomLookup);
  const canViewPlayer =
    allowed(identity, "players") && Boolean(PlayerProfile) && Boolean(ticket.uid);
  const canViewClub =
    allowed(identity, "clubs") &&
    Boolean(ClubOverview) &&
    Number(ticket.linked_club_id) > 0;
  const canJumpOrder =
    allowed(identity, "orders") &&
    Boolean(navigate) &&
    ticket.source_kind === "order" &&
    Boolean(ticket.source_id);
  const hasCrashStack = Boolean(ticket.source_crash_msg);

  return (
    <div className="cw-layout">
      {/* 左侧主栏：工单概要、问题描述、流转时间线与内联回复/跟进/结单区 */}
      <div className="cw-main">
        {detailState.error && (
          <div className="load-error" role="alert">
            <span>最新工单详情拉取失败：{detailState.error}（当前仅展示列表缓存摘要）</span>
            <Action onClick={() => detailState.reload()}>重试加载</Action>
          </div>
        )}
        <section className="cw-card cw-problem-card">
          <div className="cw-badges">
            <Badge tone={isOpen ? "warn" : "good"}>
              {CASE_STATUS_NAMES[ticket.state] || ticket.state}
            </Badge>
            <Badge tone="info">{ticket.category || "未分类"}</Badge>
            <Badge tone={caseSourceTone(ticket.source_kind)}>
              {sourceLabel}
              {ticket.source_id ? " #" + ticket.source_id : ""}
            </Badge>
            {Number(ticket.staff_unread) > 0 && (
              <Badge tone="bad">玩家新回复 {ticket.staff_unread}</Badge>
            )}
            {Number(ticket.player_unread) > 0 && (
              <Badge tone="muted">待玩家查看 {ticket.player_unread}</Badge>
            )}
          </div>

          <h3 className="cw-title">
            {ticket.title || ticket.category || "工单 #" + ticket.id}
          </h3>
          <div className="cw-desc">{ticket.description || "（无情况说明）"}</div>

          {!isOpen && ticket.resolution && (
            <div className="cw-resolution-box">
              <div className="cw-resolution-head">
                <strong>处理结论</strong>
                <span>
                  {ticket.resolved_by || "系统"} · {ticket.resolved_at || ""}
                </span>
              </div>
              <p>{ticket.resolution}</p>
            </div>
          )}
        </section>

        {/* 流转与沟通时间线 */}
        <section className="cw-card">
          <header className="cw-section-head">
            <h3>处理记录与沟通时间线</h3>
            <Action size="small" onClick={() => historyState.reload()}>
              刷新记录
            </Action>
          </header>

          <Load state={historyState}>
            {(rows) => {
              const visibleRows = rows.slice(0, CASE_PAGE_SIZE);
              return (
                <>
                  {visibleRows.length === 0 ? (
                    <div className="cs-empty">暂无处理流转记录。</div>
                  ) : (
                    <ol className="cw-timeline">
                      {visibleRows.map((item) => {
                        const meta = caseEventKind(item);
                        return (
                          <li
                            key={item.id}
                            className={"cw-event is-" + meta.kind}
                          >
                            <div className="cw-event-top">
                              <div className="cw-event-actor">
                                <Badge tone={meta.tone}>{item.action}</Badge>
                                <strong>{item.operator_name || "系统"}</strong>
                                <span
                                  className={
                                    "cw-vis-tag " +
                                    (meta.visible ? "is-public" : "is-internal")
                                  }
                                >
                                  {meta.visible ? "玩家可见" : "内部记录"}
                                </span>
                              </div>
                              <time className="cw-event-time">
                                {item.created_at}
                              </time>
                            </div>
                            {item.detail && (
                              <div className="cw-event-body">{item.detail}</div>
                            )}
                          </li>
                        );
                      })}
                    </ol>
                  )}
                  {(pages.length > 1 || rows.length > CASE_PAGE_SIZE) && (
                    <Pager
                      page={pages.length - 1}
                      count={visibleRows.length}
                      more={rows.length > CASE_PAGE_SIZE}
                      change={(p) =>
                        setPages(
                          p < pages.length - 1
                            ? pages.slice(0, -1)
                            : [...pages, visibleRows.at(-1).id],
                        )
                      }
                    />
                  )}
                </>
              );
            }}
          </Load>
        </section>

        {/* 待处理工单内联回复 / 跟进 / 结单工作区 */}
        {!isOpen && (
          <section className="cw-card">
            <div className="split-line">
              <div>
                <h4 className="cw-side-title">该工单已结单</h4>
                <p className="op-note">如玩家提出二次申诉或需补充核查，可重新开启工单并同步通知玩家。</p>
              </div>
              <Button theme="outline" onClick={() => setSubDialog("reopen")}>
                重新开启工单
              </Button>
            </div>
          </section>
        )}
        {isOpen && (
          <section className={"cw-card cw-composer-card is-" + mode}>
            <div
              className="cw-mode-tabs"
              role="tablist"
              aria-label="工单处理方式"
              onKeyDown={(e) => {
                const keys = Object.keys(COMPOSER_MODES);
                const idx = keys.indexOf(mode);
                if (e.key === "ArrowRight") {
                  e.preventDefault();
                  const nextKey = keys[(idx + 1) % keys.length];
                  setMode(nextKey);
                  actionTask.clearMessage();
                  document.getElementById(`${composerId}-tab-${nextKey}`)?.focus();
                } else if (e.key === "ArrowLeft") {
                  e.preventDefault();
                  const nextKey = keys[(idx - 1 + keys.length) % keys.length];
                  setMode(nextKey);
                  actionTask.clearMessage();
                  document.getElementById(`${composerId}-tab-${nextKey}`)?.focus();
                }
              }}
            >
              {Object.entries(COMPOSER_MODES).map(([key, cfg]) => (
                <button
                  key={key}
                  id={`${composerId}-tab-${key}`}
                  type="button"
                  role="tab"
                  aria-selected={mode === key}
                  aria-controls={`${composerId}-panel-${key}`}
                  tabIndex={mode === key ? 0 : -1}
                  className={"cw-mode-tab is-" + key}
                  onClick={() => {
                    setMode(key);
                    actionTask.clearMessage();
                  }}
                >
                  <span>{cfg.label}</span>
                  <small>{cfg.badge}</small>
                </button>
              ))}
            </div>

            <div
              id={`${composerId}-panel-${mode}`}
              role="tabpanel"
              aria-labelledby={`${composerId}-tab-${mode}`}
            >
            <p className="cw-mode-hint">{modeMeta.hint}</p>

            {(dynamicQuick.length > 0 || mode !== "note") && (
              <div className="cs-quickbar cw-quickbar" aria-label="常用模板">
                {dynamicQuick.map((item, idx) => (
                  <button
                    key={idx}
                    type="button"
                    title={item.tooltip || item.text}
                    onClick={() =>
                      setDraft((prev) =>
                        prev.trim() ? prev + "\n" + item.text : item.text,
                      )
                    }
                  >
                    {item.label}
                  </button>
                ))}
                {mode !== "note" && (
                  <button
                    type="button"
                    title="新增、编辑或排序工单常用回复话术"
                    onClick={() => setSubDialog("quickReplies")}
                  >
                    ⚙ 管理话术
                  </button>
                )}
              </div>
            )}

            <form className="cw-composer-form" onSubmit={submitComposer}>
              <textarea
                value={draft}
                onChange={(e) => setDraft(e.target.value)}
                maxLength={500}
                rows={4}
                placeholder={modeMeta.placeholder}
                onKeyDown={(e) => {
                  if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
                    submitComposer(e);
                  }
                }}
              />
              <div className="cs-composer-bar">
                <span className="cs-composer-hint">
                  按 Ctrl/⌘ + Enter 提交 ·{" "}
                  <strong className={draft.length > 460 ? "cw-count-warn" : ""}>
                    {draft.length} / 500
                  </strong>
                </span>
                <div className="op-inline">
                  {draft && (
                    <Action
                      size="small"
                      disabled={actionTask.busy}
                      onClick={() => setDraft("")}
                    >
                      清空
                    </Action>
                  )}
                  <Primary
                    htmlType="submit"
                    disabled={actionTask.busy || !draft.trim() || draft.length > 500}
                  >
                    {actionTask.busy ? "提交中…" : modeMeta.submit}
                  </Primary>
                </div>
              </div>
              <Message
                value={actionTask.message}
                onClose={actionTask.clearMessage}
              />
            </form>
            </div>
          </section>
        )}
      </div>

      {/* 右侧上下文信息栏：负责人流转、玩家档案入口、关联牌桌复核与单据元数据 */}
      <aside className="cw-side" aria-label="工单详情与快捷操作">
        <section className="cw-card cw-side-card">
          <h4 className="cw-side-title">负责人与流转</h4>
          <div className="cw-assignee-row">
            <span className="cw-assignee-name">
              {ticket.assignee ? (
                <Badge tone="info">{ticket.assignee}</Badge>
              ) : (
                <Badge tone="warn">待认领</Badge>
              )}
            </span>
            {isOpen && ticket.assignee !== identity?.username && (
              <Button
                size="small"
                theme="solid"
                disabled={assignTask.busy}
                onClick={claimSelf}
              >
                我来认领
              </Button>
            )}
          </div>

          {isOpen && staffState.data?.length > 0 && (
            <form className="cw-assign-form" onSubmit={submitReassign}>
              <Field label="指派 / 转派客服">
                <select
                  value={targetStaff}
                  onChange={(e) => setTargetStaff(e.target.value)}
                >
                  {ticket.assignee && !staffState.data.includes(ticket.assignee) && (
                    <option value={ticket.assignee}>
                      {ticket.assignee}（原负责人·已停用）
                    </option>
                  )}
                  {staffState.data.map((name) => (
                    <option key={name} value={name}>
                      {name}
                      {name === identity?.username ? "（我）" : ""}
                    </option>
                  ))}
                  {ticket.assignee && (
                    <option value="__unassign__">— 释放回待认领池 —</option>
                  )}
                </select>
              </Field>
              <Button
                htmlType="submit"
                theme="outline"
                disabled={
                  assignTask.busy ||
                  !targetStaff ||
                  (targetStaff === "__unassign__"
                    ? !ticket.assignee
                    : targetStaff === ticket.assignee)
                }
              >
                {assignTask.busy ? "保存中…" : "保存指派"}
              </Button>
            </form>
          )}
          <Message
            value={assignTask.message}
            onClose={assignTask.clearMessage}
          />
        </section>

        <section className="cw-card cw-side-card">
          <h4 className="cw-side-title">玩家与关联牌桌</h4>
          <dl className="cw-meta-list">
            <dt>玩家 UID</dt>
            <dd className="cw-meta-inline">
              {ticket.uid ? (
                <>
                  <code>{ticket.uid}</code>
                  <CopyButton text={ticket.uid} compact label="复制 UID" />
                </>
              ) : (
                <span className="record-null">匿名</span>
              )}
            </dd>

            <dt>联系方式</dt>
            <dd className="cw-meta-inline">
              {ticket.contact ? (
                <>
                  <span>{ticket.contact}</span>
                  <CopyButton
                    text={ticket.contact}
                    compact
                    label="复制联系方式"
                  />
                </>
              ) : (
                <span className="record-null">未填写</span>
              )}
            </dd>

            <dt>关联牌桌</dt>
            <dd className="cw-meta-inline">
              {ticket.room_code ? (
                <>
                  <span>
                    {(roomKinds?.[ticket.room_kind] || ticket.room_kind || "好友桌") +
                      " · " +
                      ticket.room_code}
                  </span>
                  <CopyButton
                    text={ticket.room_code}
                    compact
                    label="复制房号"
                  />
                </>
              ) : (
                <span className="record-null">未关联</span>
              )}
            </dd>
            {Number(ticket.linked_club_id) > 0 && (
              <>
                <dt>关联俱乐部</dt>
                <dd className="cw-meta-inline">
                  <code>#{ticket.linked_club_id}</code>
                  <CopyButton
                    text={String(ticket.linked_club_id)}
                    compact
                    label="复制俱乐部编号"
                  />
                </dd>
              </>
            )}
          </dl>

          <div className="cw-side-actions">
            {canViewPlayer && (
              <Button
                block
                theme="outline"
                onClick={() => setSubDialog("profile")}
              >
                打开玩家服务档案
              </Button>
            )}
            {canViewRooms && (ticket.room_code || ticket.uid) && (
              <Button
                block
                theme="outline"
                onClick={() => setSubDialog("room")}
              >
                {ticket.room_code ? "复核关联牌桌与牌谱" : "按玩家查好友桌"}
              </Button>
            )}
            {canViewClub && (
              <Button
                block
                theme="outline"
                onClick={() => setSubDialog("club")}
              >
                查看关联俱乐部 #{ticket.linked_club_id}
              </Button>
            )}
            {canJumpOrder && (
              <Button
                block
                theme="outline"
                onClick={() =>
                  navigate("orders", { key: String(ticket.source_id) })
                }
              >
                前往充值订单核查 #{ticket.source_id}
              </Button>
            )}
            {hasCrashStack && (
              <Button
                block
                theme="outline"
                onClick={() => setSubDialog("crash")}
              >
                查看关联异常堆栈
              </Button>
            )}
          </div>
        </section>

        <section className="cw-card cw-side-card">
          <h4 className="cw-side-title">单据追踪信息</h4>
          <dl className="cw-meta-list">
            <dt>工单编号</dt>
            <dd className="cw-meta-inline">
              <code>#{ticket.id}</code>
              <CopyButton text={String(ticket.id)} compact label="复制工单号" />
            </dd>
            <dt>登记人</dt>
            <dd>{ticket.opened_by || "—"}</dd>
            <dt>创建时间</dt>
            <dd>{ticket.created_at || "—"}</dd>
            {ticket.resolved_by && (
              <>
                <dt>结单人</dt>
                <dd>{ticket.resolved_by}</dd>
                <dt>结单时间</dt>
                <dd>{ticket.resolved_at || "—"}</dd>
              </>
            )}
          </dl>
        </section>
      </aside>

      {subDialog === "profile" && canViewPlayer && (
        <Dialog
          wide
          title={"玩家服务档案 · UID " + ticket.uid}
          onClose={() => setSubDialog(null)}
        >
          <PlayerProfile
            uid={ticket.uid}
            identity={identity}
            RoomLookup={RoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
            navigate={navigate}
          />
        </Dialog>
      )}

      {subDialog === "club" && canViewClub && (
        <Dialog
          wide
          title={"俱乐部 #" + ticket.linked_club_id + " · 治理与账务详情"}
          onClose={() => setSubDialog(null)}
        >
          <ClubOverview
            groupId={ticket.linked_club_id}
            identity={identity}
            RoomLookup={RoomLookup}
            PlayerProfile={PlayerProfile}
            Tickets={Tickets}
            navigate={navigate}
          />
        </Dialog>
      )}

      {subDialog === "crash" && hasCrashStack && (
        <Dialog
          wide
          title={"关联客户端异常堆栈 · #" + (ticket.source_id || "")}
          note={
            "上报时间：" +
            (ticket.source_crash_date || "未知") +
            " · 游戏 Level " +
            (ticket.source_crash_level ?? 0)
          }
          onClose={() => setSubDialog(null)}
        >
          <div className="op-stack">
            <div className="op-code-block">
              <pre>{String(ticket.source_crash_msg)}</pre>
              <CopyButton
                text={String(ticket.source_crash_msg)}
                label="复制完整堆栈"
              />
            </div>
            <div className="op-actions">
              <Action onClick={() => setSubDialog(null)}>关闭</Action>
            </div>
          </div>
        </Dialog>
      )}

      {subDialog === "room" && canViewRooms && (
        <Dialog
          wide
          title={"工单 #" + ticket.id + " · 牌桌复核"}
          onClose={() => setSubDialog(null)}
        >
          <RoomLookup
            identity={identity}
            initial={
              ticket.room_code
                ? { code: String(ticket.room_code), kind: ticket.room_kind }
                : null
            }
            uid={ticket.uid}
          />
        </Dialog>
      )}
      {subDialog === "reopen" && !isOpen && (
        <Dialog
          title={"重新开启工单 · #" + ticket.id}
          note="重开后工单回到待处理队列，重开说明将同步显示在玩家客户端。"
          onClose={() => setSubDialog(null)}
        >
          <Form
            fields={[
              {
                ...noteField("text", "重开说明（1 至 500 字）"),
                maxLength: 500,
              },
            ]}
            close={() => setSubDialog(null)}
            submit="确认重新开启"
            onSave={(d) =>
              request(CASE_PATH + "/" + ticket.id + "/reopen", { text: d.text })
            }
            onDone={() => {
              setSubDialog(null);
              notify("工单 #" + ticket.id + " 已重新开启。");
              refreshAll();
            }}
          />
        </Dialog>
      )}
      {subDialog === "quickReplies" && (
        <QuickReplyManagerModal
          initialScope="case"
          onClose={() => setSubDialog(null)}
          onChanged={() => quickState.reload()}
        />
      )}
    </div>
  );
}

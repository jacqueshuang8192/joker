import React, { useEffect, useRef, useState } from "react";
import { Load, useLoad, useTask } from "./ui";
import { Dialog, Form, noteField } from "./controls";
import { query, request } from "./api";
import { confirmAction, notify } from "./feedback";
import { ChatSessionSidebar } from "./ChatSessionSidebar";
import { ChatThreadView } from "./ChatThreadView";
import {
  broadcastSupportChange,
  CASE_PATH,
  CHAT_PATH,
  CHAT_SCOPE_FILTERS,
} from "./supportConstants";
import "./support.css";

/**
 * 运营后台「在线客服」主工作台：
 * - 修复轮询闭包旧 selectedId 导致每 4 秒强制跳回首条会话的缺陷；
 * - 按会话 ID 隔离未发送草稿，避免切换玩家时误发错人；
 * - 仅在聊天消息容器内部智能粘底滚动，向上翻阅历史时不强行打断并提供“有新消息”快捷回底按钮。
 */
export function OnlineChatDesk({
  identity,
  roomKinds,
  caseCategories,
  PlayerProfile,
  RoomLookup,
  Tickets,
  onOpenCase,
  onStatsChange,
}) {
  const [filterId, setFilterId] = useState("open");
  const [searchDraft, setSearchDraft] = useState("");
  const [searchKey, setSearchKey] = useState("");
  const [sessions, setSessions] = useState([]);
  const [stats, setStats] = useState({ open: 0, unread: 0, unclaimed: 0 });
  const [loadingList, setLoadingList] = useState(true);
  const [listError, setListError] = useState("");

  const [selectedId, setSelectedId] = useState(null);
  const [thread, setThread] = useState(null);
  const [messages, setMessages] = useState([]);
  const [lastMsgId, setLastMsgId] = useState(0);
  const [loadingThread, setLoadingThread] = useState(false);
  const [unreadBelow, setUnreadBelow] = useState(0);

  // 按 sessionId 分别保存输入草稿，防止切换玩家会话时草稿串位
  const [drafts, setDrafts] = useState({});
  const [dialog, setDialog] = useState(null);
  const sendTask = useTask();

  const messagesBoxRef = useRef(null);
  const lastMsgIdRef = useRef(0);
  const selectedIdRef = useRef(null);
  const onStatsChangeRef = useRef(onStatsChange);
  const forceScrollRef = useRef(false);

  lastMsgIdRef.current = lastMsgId;
  selectedIdRef.current = selectedId;
  onStatsChangeRef.current = onStatsChange;

  const currentFilter =
    CHAT_SCOPE_FILTERS.find((f) => f.id === filterId) || CHAT_SCOPE_FILTERS[1];

  const draft = selectedId ? drafts[selectedId] || "" : "";
  function updateDraft(updater) {
    if (!selectedId) return;
    setDrafts((prev) => {
      const current = prev[selectedId] || "";
      const next = typeof updater === "function" ? updater(current) : updater;
      return { ...prev, [selectedId]: next };
    });
  }

  function isNearBottom() {
    const box = messagesBoxRef.current;
    if (!box) return true;
    return box.scrollHeight - box.scrollTop - box.clientHeight <= 96;
  }

  function scrollToBottom(behavior = "auto") {
    const box = messagesBoxRef.current;
    if (!box) return;
    box.scrollTo({ top: box.scrollHeight, behavior });
    setUnreadBelow(0);
  }

  /** 拉取客服会话列表与未读统计（silent=true 时后台静默轮询，不闪烁 loading）。 */
  async function loadSessions(silent = false, signal) {
    if (!silent) setLoadingList(true);
    try {
      const data = await request(
        query(CHAT_PATH + "/sessions", {
          status: currentFilter.status,
          scope: currentFilter.scope,
          key: searchKey,
          limit: 60,
        }),
        undefined,
        signal,
      );
      if (signal?.aborted) return;
      const list = data.sessions || [];
      const nextStats = data.stats || { open: 0, unread: 0, unclaimed: 0 };
      setSessions(list);
      setStats(nextStats);
      onStatsChangeRef.current?.(nextStats);
      setListError("");
      // 仅当尚未选中任何会话时自动选中第一条，绝不打断客服当前正在接待的会话
      if (selectedIdRef.current == null && list.length > 0) {
        setSelectedId((prev) => prev ?? list[0].id);
      }
    } catch (e) {
      if (e.name !== "AbortError") setListError(e.message);
    } finally {
      if (!silent && !signal?.aborted) setLoadingList(false);
    }
  }

  // 会话队列每 4 秒后台轮询，切后台标签页自动暂停以节省带宽
  useEffect(() => {
    const c = new AbortController();
    loadSessions(false, c.signal);
    const timer = window.setInterval(() => {
      if (!document.hidden) loadSessions(true, c.signal);
    }, 4000);
    return () => {
      c.abort();
      window.clearInterval(timer);
    };
  }, [filterId, searchKey]);

  /** 拉取选中会话的全量或增量消息，并同步清零左侧对应会话的未读角标。 */
  async function loadThread(sessionId, incremental = false, signal) {
    if (!sessionId) return;
    if (!incremental) setLoadingThread(true);
    try {
      const data = await request(
        query(CHAT_PATH + "/sessions/" + sessionId + "/messages", {
          afterId: incremental ? lastMsgIdRef.current : 0,
          markRead: true,
        }),
        undefined,
        signal,
      );
      if (signal?.aborted) return;
      setThread(data.session);
      const hadUnreadBefore = sessions.some(
        (s) => s.id === sessionId && Number(s.unread_for_staff) > 0,
      );
      if (incremental) {
        if (data.messages?.length) {
          const atBottom = isNearBottom();
          let addedCount = 0;
          setMessages((prev) => {
            const seen = new Set(prev.map((m) => m.id));
            const appended = data.messages.filter((m) => !seen.has(m.id));
            addedCount = appended.length;
            return appended.length ? [...prev, ...appended] : prev;
          });
          setLastMsgId(data.lastId || lastMsgIdRef.current);
          if (addedCount > 0) {
            if (atBottom) {
              forceScrollRef.current = true;
            } else {
              setUnreadBelow((n) => n + addedCount);
            }
          }
        }
      } else {
        forceScrollRef.current = true;
        setUnreadBelow(0);
        setMessages(data.messages || []);
        setLastMsgId(data.lastId || 0);
      }
      setSessions((prev) =>
        prev.map((s) =>
          s.id === sessionId
            ? {
                ...s,
                unread_for_staff: 0,
                status: data.session.status,
                assignee: data.session.assignee,
              }
            : s,
        ),
      );
      if (hadUnreadBefore) broadcastSupportChange();
    } catch (e) {
      if (e.name !== "AbortError") notify(e.message, { tone: "bad" });
    } finally {
      if (!incremental && !signal?.aborted) setLoadingThread(false);
    }
  }

  // 当前选中会话每 3 秒按 afterId 增量拉取新消息
  useEffect(() => {
    sendTask.clearMessage();
    if (!selectedId) {
      setThread(null);
      setMessages([]);
      setLastMsgId(0);
      setUnreadBelow(0);
      return;
    }
    const c = new AbortController();
    loadThread(selectedId, false, c.signal);
    const timer = window.setInterval(() => {
      if (!document.hidden) loadThread(selectedId, true, c.signal);
    }, 3000);
    return () => {
      c.abort();
      window.clearInterval(timer);
    };
  }, [selectedId]);

  // 仅在切换会话、本人发送回复或位于底部时滚动聊天容器，避免干扰翻阅历史消息
  useEffect(() => {
    if (!forceScrollRef.current) return;
    forceScrollRef.current = false;
    window.requestAnimationFrame(() => scrollToBottom("auto"));
  }, [messages.length, selectedId]);

  const staff = useLoad(dialog === "assign" ? CASE_PATH + "/operators" : null);

  /** 发送客服回复，并立即回填至消息列表与会话预览。 */
  function submitReply(e) {
    e?.preventDefault();
    if (!selectedId || !draft.trim()) return;
    const text = draft.trim();
    const targetSessionId = selectedId;
    sendTask.run(async () => {
      const sent = await request(CHAT_PATH + "/sessions/" + targetSessionId + "/reply", {
        content: text,
      });
      setDrafts((prev) => ({ ...prev, [targetSessionId]: "" }));
      forceScrollRef.current = true;
      setMessages((prev) => (prev.some((m) => m.id === sent.id) ? prev : [...prev, sent]));
      setLastMsgId((prev) => Math.max(prev, sent.id || 0));
      setThread((prev) =>
        prev ? { ...prev, status: "open", assignee: sent.assignee || prev.assignee } : prev,
      );
      setSessions((prev) =>
        prev.map((s) =>
          s.id === targetSessionId
            ? {
                ...s,
                status: "open",
                assignee: sent.assignee || s.assignee,
                last_message: text.slice(0, 200),
                last_sender: "staff",
                last_message_at: sent.created_at || s.last_message_at,
                unread_for_staff: 0,
              }
            : s,
        ),
      );
      loadSessions(true);
      broadcastSupportChange();
    });
  }

  /** 结束或重新开启当前客服会话。 */
  async function toggleStatus() {
    if (!thread) return;
    const next = thread.status === "closed" ? "open" : "closed";
    if (next === "closed") {
      const ok = await confirmAction({
        title: "结束本次客服接待",
        message: "结束后系统将在对话中提示玩家；若玩家后续再次发送消息，会话会自动重新开启。",
        confirmLabel: "确认结束",
      });
      if (!ok) return;
    }
    await sendTask.run(async () => {
      await request(CHAT_PATH + "/sessions/" + thread.id + "/status", { status: next });
      await loadThread(thread.id, false);
      await loadSessions(true);
      broadcastSupportChange();
      notify(next === "closed" ? "已结束本次客服接待。" : "已重新开启会话。");
    });
  }

  /** 认领当前未分配的客服会话。 */
  async function claimSelf() {
    if (!thread) return;
    await sendTask.run(async () => {
      await request(CHAT_PATH + "/sessions/" + thread.id + "/assignment", {
        previous: thread.assignee ?? null,
        next: identity.username,
      });
      await loadThread(thread.id, false);
      await loadSessions(true);
      broadcastSupportChange();
      notify("已认领玩家 " + thread.uid + " 的客服会话。");
    });
  }

  // 截取玩家最近 4 条发言，作为“一键转工单”时的默认问题描述
  const recentSnippet = messages
    .filter((m) => m.sender_type === "player")
    .slice(-4)
    .map((m) => m.content)
    .join("\n")
    .slice(0, 800);

  return (
    <div className="op-stack">
      <div className="cs-workbench">
        <ChatSessionSidebar
          stats={stats}
          filterId={filterId}
          onFilterChange={setFilterId}
          searchDraft={searchDraft}
          searchActive={Boolean(searchKey)}
          onSearchDraftChange={setSearchDraft}
          onSearchSubmit={() => setSearchKey(searchDraft.trim())}
          onClearSearch={() => {
            setSearchDraft("");
            setSearchKey("");
          }}
          onResetAndRefresh={() => loadSessions(false)}
          sessions={sessions}
          loadingList={loadingList}
          listError={listError}
          selectedId={selectedId}
          onSelect={setSelectedId}
        />

        <ChatThreadView
          identity={identity}
          thread={thread}
          loadingThread={loadingThread}
          messages={messages}
          messagesBoxRef={messagesBoxRef}
          unreadBelow={unreadBelow}
          onMessagesScroll={() => {
            if (isNearBottom() && unreadBelow > 0) setUnreadBelow(0);
          }}
          onJumpBottom={() => scrollToBottom("smooth")}
          draft={draft}
          onDraftChange={updateDraft}
          onSubmitReply={submitReply}
          onClaimSelf={claimSelf}
          onToggleStatus={toggleStatus}
          onOpenDialog={setDialog}
          hasPlayerProfile={Boolean(PlayerProfile)}
          sendTask={sendTask}
        />
      </div>

      {/* 转派客服会话弹窗 */}
      {dialog === "assign" && thread && (
        <Dialog title={"转派客服会话 · 玩家 " + thread.uid} onClose={() => setDialog(null)}>
          <Load state={staff}>
            {(names) => (
              <Form
                fields={[
                  {
                    name: "next",
                    label: "接待客服",
                    options: Object.fromEntries(names.map((n) => [n, n])),
                  },
                ]}
                initial={{ next: thread.assignee || identity.username }}
                submit="确认转派"
                close={() => setDialog(null)}
                onSave={(d) =>
                  request(CHAT_PATH + "/sessions/" + thread.id + "/assignment", {
                    previous: thread.assignee ?? null,
                    next: d.next,
                  })
                }
                onDone={() => {
                  setDialog(null);
                  loadThread(thread.id, false);
                  loadSessions(true);
                  broadcastSupportChange();
                  notify("客服会话负责人已更新。");
                }}
              />
            )}
          </Load>
        </Dialog>
      )}

      {/* 会话一键转正式工单弹窗 */}
      {dialog === "toCase" && thread && (
        <Dialog
          title={"在线会话转为工单 · 玩家 " + thread.uid}
          note="转单后将自动生成正式工单，并在当前对话中通知玩家工单号。"
          onClose={() => setDialog(null)}
        >
          <Form
            initial={{
              category: "账号申诉",
              title: "在线客服转单 · 玩家 " + thread.uid,
              description: recentSnippet || thread.last_message || "",
              roomKind: "friend",
            }}
            fields={[
              { name: "category", label: "工单类别", options: caseCategories },
              { name: "title", label: "工单标题", maxLength: 100 },
              { name: "roomKind", label: "关联牌桌类型", options: roomKinds },
              {
                name: "roomCode",
                label: "牌桌编号",
                optional: true,
                inputMode: "numeric",
                pattern: "[0-9]{1,18}",
              },
              { ...noteField("description", "问题描述"), maxLength: 1000 },
            ]}
            submit="创建工单"
            close={() => setDialog(null)}
            onSave={(d) =>
              request(CHAT_PATH + "/sessions/" + thread.id + "/to-case", {
                category: d.category,
                title: d.title,
                description: d.description,
                roomKind: d.roomKind,
                roomCode: d.roomCode || null,
              })
            }
            onDone={(res) => {
              setDialog(null);
              loadThread(thread.id, false);
              loadSessions(true);
              broadcastSupportChange();
              notify("已创建工单 #" + res.id + " 并通知玩家。");
              if (onOpenCase) onOpenCase(res.id);
            }}
          />
        </Dialog>
      )}

      {/* 玩家服务档案宽弹窗 */}
      {dialog === "profile" && thread && PlayerProfile && (
        <Dialog wide title={"玩家服务档案 · UID " + thread.uid} onClose={() => setDialog(null)}>
          <PlayerProfile
            uid={thread.uid}
            identity={identity}
            RoomLookup={RoomLookup}
            Tickets={Tickets}
          />
        </Dialog>
      )}
    </div>
  );
}

import React, { useEffect, useRef, useState } from "react";
import { Action, Badge, Button, Load, useLoad, useTask } from "./ui";
import { allowed, Dialog, Form, noteField, uuidV4 } from "./controls";
import { query, request } from "./api";
import { confirmAction, notify } from "./feedback";
import { ChatSessionSidebar } from "./ChatSessionSidebar";
import { ChatThreadView } from "./ChatThreadView";
import { QuickReplyManagerModal } from "./SupportSettingsPanel";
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
/** 轻量 WebAudio 提示音（遵循系统减弱动态偏好，仅在用户开启声音时触发）。 */
function playChatChime() {
  try {
    if (window.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches) return;
    const Ctx = window.AudioContext || window.webkitAudioContext;
    if (!Ctx) return;
    const ctx = new Ctx();
    const now = ctx.currentTime;
    [660, 880].forEach((freq, idx) => {
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.type = "sine";
      osc.frequency.setValueAtTime(freq, now + idx * 0.11);
      gain.gain.setValueAtTime(0.04, now + idx * 0.11);
      gain.gain.exponentialRampToValueAtTime(0.0001, now + idx * 0.11 + 0.14);
      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start(now + idx * 0.11);
      osc.stop(now + idx * 0.11 + 0.15);
    });
    window.setTimeout(() => ctx.close().catch(() => {}), 500);
  } catch {
    // 浏览器未授权自动播放时静默降级
  }
}

export function OnlineChatDesk({
  identity,
  roomKinds,
  caseCategories,
  PlayerProfile,
  RoomLookup,
  Tickets,
  ClubOverview,
  navigate,
  onOpenCase,
  onStatsChange,
}) {
  const [filterId, setFilterId] = useState("open");
  const [searchDraft, setSearchDraft] = useState("");
  const [searchKey, setSearchKey] = useState("");
  const [sessions, setSessions] = useState([]);
  const [stats, setStats] = useState({ open: 0, unread: 0, unclaimed: 0, awaiting: 0 });
  const [loadingList, setLoadingList] = useState(true);
  const [listError, setListError] = useState("");

  const [selectedId, setSelectedId] = useState(null);
  const [thread, setThread] = useState(null);
  const [messages, setMessages] = useState([]);
  const [lastMsgId, setLastMsgId] = useState(0);
  const [hasMoreHistory, setHasMoreHistory] = useState(false);
  const [loadingEarlier, setLoadingEarlier] = useState(false);
  const [loadingThread, setLoadingThread] = useState(false);
  const [threadError, setThreadError] = useState("");
  const [unreadBelow, setUnreadBelow] = useState(0);

  // 按 sessionId 分别保存输入草稿，防止切换玩家会话时草稿串位
  const [drafts, setDrafts] = useState({});
  const [dialog, setDialog] = useState(null);
  const [toCaseReqId, setToCaseReqId] = useState("");
  const [showContext, setShowContext] = useState(true);
  const [narrowViewport, setNarrowViewport] = useState(() =>
    typeof window !== "undefined" && window.matchMedia
      ? window.matchMedia("(max-width: 1280px)").matches
      : false,
  );
  const [soundEnabled, setSoundEnabled] = useState(() => {
    try {
      return window.localStorage.getItem("joker_ops_chat_sound") === "1";
    } catch {
      return false;
    }
  });
  useEffect(() => {
    if (!window.matchMedia) return undefined;
    const mq = window.matchMedia("(max-width: 1280px)");
    const onChange = (e) => setNarrowViewport(e.matches);
    setNarrowViewport(mq.matches);
    mq.addEventListener("change", onChange);
    return () => mq.removeEventListener("change", onChange);
  }, []);
  function toggleSound() {
    setSoundEnabled((prev) => {
      const next = !prev;
      try {
        window.localStorage.setItem("joker_ops_chat_sound", next ? "1" : "0");
      } catch {
        // 忽略无痕模式存储限制
      }
      if (next) playChatChime();
      notify(next ? "已开启新咨询提示音。" : "已静音新咨询提示音。");
      return next;
    });
  }
  const sendTask = useTask();
  const canInspectPlayer = allowed(identity, "players");
  const contextVisible = canInspectPlayer && showContext && !narrowViewport;
  const quickRepliesState = useLoad(query("support-quick-replies", { scope: "chat" }));
  const playerContext = useLoad(
    contextVisible && thread?.uid
      ? "workbench/players/" + thread.uid + "/profile"
      : null,
  );

  function openDeskDialog(kind) {
    if (kind === "toCase") {
      setToCaseReqId("chat2case-" + uuidV4());
    }
    setDialog(kind);
  }

  const messagesBoxRef = useRef(null);
  const searchInputRef = useRef(null);
  const lastMsgIdRef = useRef(0);
  const selectedIdRef = useRef(null);
  const sessionsRef = useRef(sessions);
  const messagesRef = useRef(messages);
  const onStatsChangeRef = useRef(onStatsChange);
  const forceScrollRef = useRef(false);
  const sessionsAbortRef = useRef(null);
  const manualThreadAbortRef = useRef(null);
  const sessionsInFlightRef = useRef(false);
  const threadInFlightRef = useRef(false);
  const prevUnreadRef = useRef(null);
  const soundEnabledRef = useRef(soundEnabled);

  lastMsgIdRef.current = lastMsgId;
  selectedIdRef.current = selectedId;
  sessionsRef.current = sessions;
  messagesRef.current = messages;
  onStatsChangeRef.current = onStatsChange;
  soundEnabledRef.current = soundEnabled;

  const currentFilter =
    CHAT_SCOPE_FILTERS.find((f) => f.id === filterId) || CHAT_SCOPE_FILTERS[1];

  const draft = selectedId ? drafts[selectedId] || "" : "";
  function updateDraft(updater) {
    if (!selectedId) return;
    setDrafts((prev) => {
      const current = prev[selectedId] || "";
      const next = typeof updater === "function" ? updater(current) : updater;
      if (!next) {
        if (!(selectedId in prev)) return prev;
        const copy = { ...prev };
        delete copy[selectedId];
        return copy;
      }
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

  /** 拉取客服会话列表与未读统计（silent=true 时后台静默轮询，force=true 强制覆盖正在进行的静默轮询）。 */
  async function loadSessions(silent = false, lifecycleSignal, force = false) {
    if (silent && !force && sessionsInFlightRef.current) return;
    // 每次请求使用独立 AbortController，绝不中止外层轮询生命周期控制器，避免回复/认领后后台 4 秒轮询永久中断
    sessionsAbortRef.current?.abort();
    const reqCtrl = new AbortController();
    sessionsAbortRef.current = reqCtrl;
    const onLifecycleAbort = () => reqCtrl.abort();
    if (lifecycleSignal) {
      if (lifecycleSignal.aborted) {
        reqCtrl.abort();
        return;
      }
      lifecycleSignal.addEventListener("abort", onLifecycleAbort, { once: true });
    }
    sessionsInFlightRef.current = true;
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
        reqCtrl.signal,
      );
      if (reqCtrl.signal.aborted || lifecycleSignal?.aborted) return;
      const list = data.sessions || [];
      const nextStats = data.stats || { open: 0, unread: 0, unclaimed: 0, awaiting: 0 };
      const nextUnread = Number(nextStats.unread) || 0;
      if (prevUnreadRef.current !== null && nextUnread > prevUnreadRef.current) {
        const diff = nextUnread - prevUnreadRef.current;
        notify(`收到 ${diff} 条新的玩家在线咨询消息。`);
        if (soundEnabledRef.current) playChatChime();
      }
      prevUnreadRef.current = nextUnread;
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
      if (lifecycleSignal) {
        lifecycleSignal.removeEventListener("abort", onLifecycleAbort);
      }
      sessionsInFlightRef.current = false;
      if (sessionsAbortRef.current === reqCtrl) {
        sessionsAbortRef.current = null;
      }
      if (!silent && !reqCtrl.signal.aborted && !lifecycleSignal?.aborted) {
        setLoadingList(false);
      }
    }
  }

  // 会话队列串行自调度每 4 秒后台轮询，切后台标签页真正暂停，回前台立即恢复拉取
  useEffect(() => {
    const effectCtrl = new AbortController();
    let timer = null;
    let disposed = false;

    function scheduleNext() {
      if (disposed || effectCtrl.signal.aborted || document.hidden) return;
      if (timer) window.clearTimeout(timer);
      timer = window.setTimeout(() => {
        timer = null;
        if (disposed || effectCtrl.signal.aborted || document.hidden) return;
        cycle(true);
      }, 4000);
    }

    async function cycle(silent) {
      await loadSessions(silent, effectCtrl.signal);
      scheduleNext();
    }

    function onVisibilityChange() {
      if (disposed || effectCtrl.signal.aborted) return;
      if (document.hidden) {
        if (timer) {
          window.clearTimeout(timer);
          timer = null;
        }
      } else {
        cycle(true);
      }
    }

    document.addEventListener("visibilitychange", onVisibilityChange);
    cycle(false);
    return () => {
      disposed = true;
      document.removeEventListener("visibilitychange", onVisibilityChange);
      effectCtrl.abort();
      sessionsAbortRef.current?.abort();
      if (timer) window.clearTimeout(timer);
    };
  }, [filterId, searchKey]);

  /** 拉取选中会话的全量或增量消息，并同步清零左侧对应会话的未读角标。 */
  const threadSeqRef = useRef(0);
  async function loadThread(sessionId, incremental = false, signal) {
    if (!sessionId) return;
    if (incremental && threadInFlightRef.current) return;
    const seq = ++threadSeqRef.current;
    threadInFlightRef.current = true;
    if (!incremental) {
      setLoadingThread(true);
      setThreadError("");
    }
    try {
      const data = await request(
        query(CHAT_PATH + "/sessions/" + sessionId + "/messages", {
          afterId: incremental ? lastMsgIdRef.current : 0,
          markRead: true,
        }),
        undefined,
        signal,
      );
      if (signal?.aborted || selectedIdRef.current !== sessionId) return;
      setThreadError("");
      setThread(data.session);
      const hadUnreadBefore = sessionsRef.current.some(
        (s) => s.id === sessionId && Number(s.unread_for_staff) > 0,
      );
      const serverUnread = Number(data.session?.unread_for_staff) || 0;
      if (incremental) {
        if (data.messages?.length) {
          const atBottom = isNearBottom();
          // React 19 会延迟执行函数式 setState，必须用 messagesRef 同步计算新增条数，才能可靠触发自动粘底滚动或未读气泡计数
          const seenNow = new Set(messagesRef.current.map((m) => m.id));
          const appendedNow = data.messages.filter((m) => !seenNow.has(m.id));
          if (appendedNow.length > 0) {
            setMessages((prev) => {
              const seen = new Set(prev.map((m) => m.id));
              const fresh = data.messages.filter((m) => !seen.has(m.id));
              return fresh.length ? [...prev, ...fresh] : prev;
            });
            if (atBottom) {
              forceScrollRef.current = true;
            } else {
              setUnreadBelow((n) => n + appendedNow.length);
            }
          }
          setLastMsgId(data.lastId || lastMsgIdRef.current);
        }
      } else {
        forceScrollRef.current = true;
        setUnreadBelow(0);
        setMessages(data.messages || []);
        setLastMsgId(data.lastId || 0);
        setHasMoreHistory(Boolean(data.hasMore));
      }
      setSessions((prev) =>
        prev.map((s) =>
          s.id === sessionId
            ? {
                ...s,
                unread_for_staff: serverUnread,
                status: data.session.status,
                assignee: data.session.assignee,
              }
            : s,
        ),
      );
      if (hadUnreadBefore && serverUnread === 0) {
        setStats((prev) => {
          const next = {
            ...prev,
            unread: Math.max(0, (Number(prev.unread) || 0) - 1),
          };
          onStatsChangeRef.current?.(next);
          return next;
        });
        broadcastSupportChange();
      }
    } catch (e) {
      if (e.name !== "AbortError" && selectedIdRef.current === sessionId) {
        if (!incremental) setThreadError(e.message || "加载会话失败，请重试。");
        notify(e.message, { tone: "bad" });
      }
    } finally {
      if (threadSeqRef.current === seq) {
        threadInFlightRef.current = false;
      }
      if (!incremental && !signal?.aborted && selectedIdRef.current === sessionId) {
        setLoadingThread(false);
      }
    }
  }

  const earlierAbortRef = useRef(null);
  async function loadEarlierMessages() {
    if (!selectedId || loadingEarlier || !messagesRef.current.length) return;
    const oldestId = messagesRef.current[0]?.id;
    if (!oldestId) return;
    const targetSessionId = selectedId;
    const box = messagesBoxRef.current;
    const prevScrollHeight = box ? box.scrollHeight : 0;
    const prevScrollTop = box ? box.scrollTop : 0;
    earlierAbortRef.current?.abort();
    const ctrl = new AbortController();
    earlierAbortRef.current = ctrl;
    setLoadingEarlier(true);
    try {
      const data = await request(
        query(CHAT_PATH + "/sessions/" + targetSessionId + "/messages", {
          beforeId: oldestId,
          markRead: false,
        }),
        undefined,
        ctrl.signal,
      );
      if (ctrl.signal.aborted || selectedIdRef.current !== targetSessionId) return;
      const older = Array.isArray(data.messages) ? data.messages : [];
      if (older.length > 0) {
        setMessages((prev) => {
          const seen = new Set(prev.map((m) => m.id));
          const prepended = older.filter((m) => !seen.has(m.id));
          return prepended.length ? [...prepended, ...prev] : prev;
        });
        window.requestAnimationFrame(() => {
          const curBox = messagesBoxRef.current;
          if (curBox) {
            curBox.scrollTop = Math.max(0, curBox.scrollHeight - prevScrollHeight + prevScrollTop);
          }
        });
      }
      setHasMoreHistory(Boolean(data.hasMore));
    } catch (e) {
      if (e.name !== "AbortError" && selectedIdRef.current === targetSessionId) {
        notify(e.message, { tone: "bad" });
      }
    } finally {
      if (earlierAbortRef.current === ctrl) {
        earlierAbortRef.current = null;
        if (selectedIdRef.current === targetSessionId) setLoadingEarlier(false);
      }
    }
  }

  // 切换选中会话时立即重置旧会话状态，防止加载期间误操作旧会话，随后每 3 秒串行增量轮询
  useEffect(() => {
    earlierAbortRef.current?.abort();
    earlierAbortRef.current = null;
    setLoadingEarlier(false);
    sendTask.clearMessage();
    setThread(null);
    setMessages([]);
    setLastMsgId(0);
    lastMsgIdRef.current = 0;
    setHasMoreHistory(false);
    setUnreadBelow(0);
    setThreadError("");
    if (!selectedId) {
      setLoadingThread(false);
      return;
    }
    const c = new AbortController();
    let timer = null;
    let inCycle = false;
    let disposed = false;

    async function cycle(incremental) {
      if (disposed || c.signal.aborted || inCycle) return;
      if (incremental && document.hidden) return;
      inCycle = true;
      try {
        await loadThread(selectedId, incremental, c.signal);
      } finally {
        inCycle = false;
      }
      if (disposed || c.signal.aborted || document.hidden) return;
      timer = window.setTimeout(() => {
        timer = null;
        cycle(true);
      }, 3000);
    }
    function onVisibilityChange() {
      if (disposed || c.signal.aborted) return;
      if (document.hidden) {
        if (timer) {
          window.clearTimeout(timer);
          timer = null;
        }
      } else if (!timer && !inCycle) {
        cycle(true);
      }
    }
    document.addEventListener("visibilitychange", onVisibilityChange);
    cycle(false);
    return () => {
      disposed = true;
      c.abort();
      earlierAbortRef.current?.abort();
      manualThreadAbortRef.current?.abort();
      document.removeEventListener("visibilitychange", onVisibilityChange);
      if (timer) window.clearTimeout(timer);
    };
  }, [selectedId]);

  // 键盘快捷操作：Alt+↑/↓ 切换会话，非输入状态下按 / 快速聚焦搜索框
  useEffect(() => {
    function onKeyDown(e) {
      if (dialog) return;
      if (e.altKey && (e.key === "ArrowUp" || e.key === "ArrowDown")) {
        const list = sessionsRef.current;
        if (!list.length) return;
        e.preventDefault();
        const curIdx = list.findIndex((s) => s.id === selectedIdRef.current);
        const step = e.key === "ArrowDown" ? 1 : -1;
        const nextIdx =
          curIdx < 0
            ? step > 0
              ? 0
              : list.length - 1
            : (curIdx + step + list.length) % list.length;
        setSelectedId(list[nextIdx].id);
        return;
      }
      if (e.key === "/" && !e.ctrlKey && !e.metaKey && !e.altKey) {
        const tag = String(e.target?.tagName || "").toLowerCase();
        if (tag === "input" || tag === "textarea" || e.target?.isContentEditable) return;
        e.preventDefault();
        searchInputRef.current?.focus();
      }
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [dialog]);

  // 仅在切换会话、本人发送回复或位于底部时滚动聊天容器，避免干扰翻阅历史消息
  useEffect(() => {
    if (!forceScrollRef.current) return;
    forceScrollRef.current = false;
    window.requestAnimationFrame(() => scrollToBottom("auto"));
  }, [messages, selectedId]);

  const staff = useLoad(dialog === "assign" ? CASE_PATH + "/operators" : null);

  /** 发送客服回复，并立即回填至对应会话列表与当前消息流（校验未切换会话以防串流）。 */
  function submitReply(e) {
    e?.preventDefault();
    const text = draft.trim();
    if (!selectedId || !text || text.length > 1000) return;
    const targetSessionId = selectedId;
    sendTask.run(async () => {
      const sent = await request(CHAT_PATH + "/sessions/" + targetSessionId + "/reply", {
        content: text,
      });
      setDrafts((prev) => {
        if (!(targetSessionId in prev)) return prev;
        const copy = { ...prev };
        delete copy[targetSessionId];
        return copy;
      });
      if (selectedIdRef.current === targetSessionId) {
        forceScrollRef.current = true;
        setMessages((prev) => (prev.some((m) => m.id === sent.id) ? prev : [...prev, sent]));
        setLastMsgId((prev) => Math.max(prev, sent.id || 0));
        setThread((prev) =>
          prev && prev.id === targetSessionId
            ? { ...prev, status: "open", assignee: sent.assignee || prev.assignee }
            : prev,
        );
      }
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
      loadSessions(true, undefined, true);
      broadcastSupportChange();
    });
  }

  async function reloadThreadManaged(sessionId) {
    manualThreadAbortRef.current?.abort();
    const ctrl = new AbortController();
    manualThreadAbortRef.current = ctrl;
    await loadThread(sessionId, false, ctrl.signal);
  }

  /** 结束或重新开启当前客服会话。 */
  async function toggleStatus() {
    if (!thread || thread.id !== selectedId) return;
    const targetSessionId = thread.id;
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
      await request(CHAT_PATH + "/sessions/" + targetSessionId + "/status", { status: next });
      if (selectedIdRef.current === targetSessionId) {
        await reloadThreadManaged(targetSessionId);
      }
      await loadSessions(true, undefined, true);
      broadcastSupportChange();
      notify(next === "closed" ? "已结束本次客服接待。" : "已重新开启会话。");
    });
  }

  /** 认领当前未分配的客服会话。 */
  async function claimSelf() {
    if (!thread || thread.id !== selectedId) return;
    const targetSessionId = thread.id;
    const targetUid = thread.uid;
    const previousAssignee = thread.assignee ?? null;
    await sendTask.run(async () => {
      await request(CHAT_PATH + "/sessions/" + targetSessionId + "/assignment", {
        previous: previousAssignee,
        next: identity.username,
      });
      if (selectedIdRef.current === targetSessionId) {
        await reloadThreadManaged(targetSessionId);
      }
      await loadSessions(true, undefined, true);
      broadcastSupportChange();
      notify("已认领玩家 " + targetUid + " 的客服会话。");
    });
  }

  // 截取玩家最近 4 条发言，作为“一键转工单”时的默认问题描述
  const recentSnippet = messages
    .filter((m) => m.sender_type === "player")
    .slice(-4)
    .map((m) => m.content)
    .join("\n")
    .slice(0, 800);

  function appendDraftTemplate(snippet) {
    if (!snippet) return;
    updateDraft((prev) => (prev.trim() ? prev.trimEnd() + "\n" + snippet : snippet));
    notify("已填入回复草稿，请核对后发送。");
  }

  return (
    <div className="op-stack">
      <div
        className={
          "cs-workbench" +
          (contextVisible && thread ? " has-context" : "")
        }
      >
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
          soundEnabled={soundEnabled}
          onToggleSound={toggleSound}
          sessions={sessions}
          loadingList={loadingList}
          listError={listError}
          selectedId={selectedId}
          onSelect={setSelectedId}
          searchInputRef={searchInputRef}
        />

        <ChatThreadView
          identity={identity}
          thread={thread}
          loadingThread={loadingThread}
          threadError={threadError}
          onRetryThread={() => selectedId && reloadThreadManaged(selectedId)}
          messages={messages}
          hasMoreHistory={hasMoreHistory}
          loadingEarlier={loadingEarlier}
          onLoadEarlier={loadEarlierMessages}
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
          onOpenDialog={openDeskDialog}
          hasPlayerProfile={Boolean(PlayerProfile)}
          showContext={showContext}
          onToggleContext={
            canInspectPlayer && !narrowViewport
              ? () => setShowContext((v) => !v)
              : null
          }
          quickReplies={quickRepliesState.data}
          onManageQuickReplies={() => openDeskDialog("quickReplies")}
          sendTask={sendTask}
        />

        {contextVisible && thread && (
          <aside className="cs-context" aria-label="当前接待玩家摘要">
            <header className="cs-context-head">
              <strong>玩家实时摘要</strong>
              <Action size="small" onClick={() => playerContext.reload()}>
                刷新
              </Action>
            </header>
            <div className="cs-context-body">
              <Load state={playerContext}>
                {(ctx) => {
                  const p = ctx.player || {};
                  const a = ctx.assets || {};
                  const hold = ctx.chipHold || {};
                  const tickets = (ctx.tickets || []).slice(0, 4);
                  const orders = (ctx.orders || []).slice(0, 4);
                  return (
                    <div className="cs-context-stack">
                      <div className="cs-context-card">
                        <div className="cs-context-badges">
                          <Badge
                            tone={String(p.state) === "0" ? "bad" : "good"}
                          >
                            {String(p.state) === "0" ? "已封禁" : "状态正常"}
                          </Badge>
                          <Badge
                            tone={p.wechat_bound === "已绑定" ? "info" : "muted"}
                          >
                            微信{p.wechat_bound || "未绑定"}
                          </Badge>
                          {hold.held && <Badge tone="warn">筹码占用中</Badge>}
                        </div>
                        <dl className="cs-context-kv">
                          <dt>登录账号</dt>
                          <dd>{p.username || "未设置用户名"}</dd>
                          <dt>绑定手机</dt>
                          <dd>{p.phone_bound || "未绑定"}</dd>
                          <dt>最近登录</dt>
                          <dd>{p.last_login || "—"}</dd>
                        </dl>
                      </div>

                      {ctx.assets && (
                      <div className="cs-context-card">
                        <div className="cs-context-head-row">
                          <h4>实时资产</h4>
                          <button
                            type="button"
                            className="cs-insert-btn"
                            onClick={() =>
                              appendDraftTemplate(
                                `您好，已为您核实当前账户实时资产（UID ${thread.uid}）：房卡 ${Number(a.card_count ?? 0)} 张、金币 ${Number(a.gold ?? 0)}、保险柜 ${Number(a.vault_gold ?? 0)}、筹码 ${Number(a.chips ?? 0)}、商城积分 ${Number(a.points ?? 0)}${hold.held ? "（当前有牌局/百人场筹码占用，结算完成后即可兑回）" : ""}。`,
                              )
                            }
                          >
                            插入核对草稿
                          </button>
                        </div>
                        <div className="cs-context-assets">
                          <div>
                            <span>房卡</span>
                            <strong>{Number(a.card_count ?? 0).toLocaleString("zh-CN")}</strong>
                          </div>
                          <div>
                            <span>金币</span>
                            <strong>{Number(a.gold ?? 0).toLocaleString("zh-CN")}</strong>
                          </div>
                          <div>
                            <span>保险柜</span>
                            <strong>{Number(a.vault_gold ?? 0).toLocaleString("zh-CN")}</strong>
                          </div>
                          <div>
                            <span>筹码</span>
                            <strong>{Number(a.chips ?? 0).toLocaleString("zh-CN")}</strong>
                          </div>
                          <div>
                            <span>商城积分</span>
                            <strong>{Number(a.points ?? 0).toLocaleString("zh-CN")}</strong>
                          </div>
                          <div>
                            <span>可领收益</span>
                            <strong>{Number(a.claimable_income ?? 0).toLocaleString("zh-CN")}</strong>
                          </div>
                        </div>
                        {hold.held && (
                          <p className="cs-context-warn">{hold.summary}</p>
                        )}
                      </div>
                      )}

                      {tickets.length > 0 && (
                        <div className="cs-context-card">
                          <h4>近期工单</h4>
                          <ul className="cs-context-list">
                            {tickets.map((t) => (
                              <li key={t.id}>
                                <button
                                  type="button"
                                  onClick={() => onOpenCase && onOpenCase(t.id)}
                                >
                                  <span>
                                    #{t.id} · {t.category}
                                  </span>
                                  <Badge
                                    tone={t.state === "open" ? "warn" : "good"}
                                  >
                                    {t.state === "open" ? "待处理" : "已结单"}
                                  </Badge>
                                </button>
                              </li>
                            ))}
                          </ul>
                        </div>
                      )}

                      {orders.length > 0 && (
                        <div className="cs-context-card">
                          <h4>近期充值</h4>
                          <ul className="cs-context-list is-static">
                            {orders.map((o) => {
                              const paid = Number(o.ordersstatus) === 1;
                              const amt = o.display_price ?? o.price;
                              return (
                                <li key={o.orderid}>
                                  <span>¥{amt}</span>
                                  <span className="cs-order-right">
                                    <Badge tone={paid ? "good" : "muted"}>
                                      {paid ? "已付" : "待付"}
                                    </Badge>
                                    <button
                                      type="button"
                                      className="cs-insert-btn"
                                      title="插入此订单核查回复到草稿"
                                      onClick={() =>
                                        appendDraftTemplate(
                                          `您好，已核查您近期 ¥${amt} 订单（单号 ${o.order_no || o.orderid}），当前系统状态为「${paid ? "已支付到账" : "待支付"}」。如有疑问请提供付款凭证，我们将为您进一步跟进。`,
                                        )
                                      }
                                    >
                                      插入核查
                                    </button>
                                  </span>
                                </li>
                              );
                            })}
                          </ul>
                        </div>
                      )}

                      {PlayerProfile && (
                        <Button
                          block
                          theme="outline"
                          size="small"
                          onClick={() => openDeskDialog("profile")}
                        >
                          打开完整档案与账号申诉处置
                        </Button>
                      )}
                    </div>
                  );
                }}
              </Load>
            </div>
          </aside>
        )}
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
                onSave={(d) => {
                  const targetSessionId = thread.id;
                  return request(CHAT_PATH + "/sessions/" + targetSessionId + "/assignment", {
                    previous: thread.assignee ?? null,
                    next: d.next,
                  }).then(() => targetSessionId);
                }}
                onDone={(targetSessionId) => {
                  setDialog(null);
                  if (selectedIdRef.current === targetSessionId) {
                    reloadThreadManaged(targetSessionId);
                  }
                  loadSessions(true, undefined, true);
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
            onSave={(d) => {
              const targetSessionId = thread.id;
              return request(CHAT_PATH + "/sessions/" + targetSessionId + "/to-case", {
                category: d.category,
                title: d.title,
                description: d.description,
                roomKind: d.roomKind,
                roomCode: d.roomCode || null,
                requestId: toCaseReqId || undefined,
              }).then((res) => ({ ...res, targetSessionId }));
            }}
            onDone={(res) => {
              setDialog(null);
              broadcastSupportChange();
              notify("已创建工单 #" + res.id + " 并通知玩家。");
              if (onOpenCase) {
                onOpenCase(res.id);
              } else {
                if (selectedIdRef.current === res.targetSessionId) {
                  reloadThreadManaged(res.targetSessionId);
                }
                loadSessions(true, undefined, true);
              }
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
            ClubOverview={ClubOverview}
            navigate={navigate}
          />
        </Dialog>
      )}

      {/* 客服快捷回复话术库管理弹窗（tickets 岗位可直接增删改） */}
      {dialog === "quickReplies" && (
        <QuickReplyManagerModal
          initialScope="chat"
          onClose={() => setDialog(null)}
          onChanged={() => quickRepliesState.reload()}
        />
      )}
    </div>
  );
}

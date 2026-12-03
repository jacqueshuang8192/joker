import React, { useEffect, useRef, useState } from "react";
import { Action, Button, Load, Message, useLoad, useTask } from "./ui";
import { allowed, Dialog, Form, noteField } from "./controls";
import { query, request } from "./api";
import "./support.css";

const chatPath = "workbench/chat";
const casePath = "workbench/cases";
const quickReplies = [
  "您好，请问有什么可以帮您？",
  "收到，正在为您核查相关记录，请稍候片刻。",
  "麻烦提供下具体房号、充值单号或兑换码，方便快速核实。",
  "您反馈的问题已处理完成，请重新刷新客户端确认。",
];
const scopeFilters = [
  { id: "unread", status: "open", scope: "unread", label: "待回复" },
  { id: "open", status: "open", scope: "all", label: "接待中" },
  { id: "mine", status: "open", scope: "mine", label: "我认领的" },
  { id: "unclaimed", status: "open", scope: "unclaimed", label: "待认领" },
  { id: "closed", status: "closed", scope: "all", label: "已结束" },
  { id: "all", status: "all", scope: "all", label: "全部" },
];

export function OnlineChatDesk({
  identity,
  roomKinds,
  caseCategories,
  PlayerProfile,
  RoomLookup,
  Tickets,
  onOpenCase,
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

  const [draft, setDraft] = useState("");
  const [dialog, setDialog] = useState(null);
  const [notice, setNotice] = useState("");
  const sendTask = useTask();
  const listEndRef = useRef(null);
  const lastMsgIdRef = useRef(0);
  lastMsgIdRef.current = lastMsgId;

  const currentFilter = scopeFilters.find((f) => f.id === filterId) || scopeFilters[1];

  async function loadSessions(silent = false, signal) {
    if (!silent) setLoadingList(true);
    try {
      const data = await request(
        query(chatPath + "/sessions", {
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
      setSessions(list);
      setStats(data.stats || { open: 0, unread: 0, unclaimed: 0 });
      setListError("");
      if (!selectedId && list.length > 0) {
        setSelectedId(list[0].id);
      }
    } catch (e) {
      if (e.name !== "AbortError") setListError(e.message);
    } finally {
      if (!silent && !signal?.aborted) setLoadingList(false);
    }
  }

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

  async function loadThread(sessionId, incremental = false, signal) {
    if (!sessionId) return;
    if (!incremental) setLoadingThread(true);
    try {
      const data = await request(
        query(chatPath + "/sessions/" + sessionId + "/messages", {
          afterId: incremental ? lastMsgIdRef.current : 0,
          markRead: true,
        }),
        undefined,
        signal,
      );
      if (signal?.aborted) return;
      setThread(data.session);
      if (incremental) {
        if (data.messages?.length) {
          setMessages((prev) => {
            const seen = new Set(prev.map((m) => m.id));
            const appended = data.messages.filter((m) => !seen.has(m.id));
            return appended.length ? [...prev, ...appended] : prev;
          });
          setLastMsgId(data.lastId || lastMsgIdRef.current);
        }
      } else {
        setMessages(data.messages || []);
        setLastMsgId(data.lastId || 0);
      }
      setSessions((prev) =>
        prev.map((s) =>
          s.id === sessionId ? { ...s, unread_for_staff: 0, status: data.session.status, assignee: data.session.assignee } : s,
        ),
      );
    } catch (e) {
      if (e.name !== "AbortError") setNotice(e.message);
    } finally {
      if (!incremental && !signal?.aborted) setLoadingThread(false);
    }
  }

  useEffect(() => {
    if (!selectedId) {
      setThread(null);
      setMessages([]);
      setLastMsgId(0);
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

  useEffect(() => {
    listEndRef.current?.scrollIntoView({ behavior: "smooth", block: "end" });
  }, [messages.length, selectedId]);

  const staff = useLoad(dialog === "assign" ? casePath + "/operators" : null);

  function submitReply(e) {
    e?.preventDefault();
    if (!selectedId || !draft.trim()) return;
    const text = draft.trim();
    sendTask.run(async () => {
      const sent = await request(chatPath + "/sessions/" + selectedId + "/reply", { content: text });
      setDraft("");
      setMessages((prev) => (prev.some((m) => m.id === sent.id) ? prev : [...prev, sent]));
      setLastMsgId((prev) => Math.max(prev, sent.id || 0));
      setThread((prev) => (prev ? { ...prev, status: "open", assignee: sent.assignee || prev.assignee } : prev));
      loadSessions(true);
    });
  }

  async function toggleStatus() {
    if (!thread) return;
    const next = thread.status === "closed" ? "open" : "closed";
    if (next === "closed" && !window.confirm("确认结束本次客服接待？（玩家再次发送消息时会自动重开）")) return;
    await sendTask.run(async () => {
      await request(chatPath + "/sessions/" + thread.id + "/status", { status: next });
      await loadThread(thread.id, false);
      await loadSessions(true);
      return next === "closed" ? "已结束本次接待。" : "已重新开启会话。";
    });
  }

  async function claimSelf() {
    if (!thread) return;
    await sendTask.run(async () => {
      await request(chatPath + "/sessions/" + thread.id + "/assignment", {
        previous: thread.assignee ?? null,
        next: identity.username,
      });
      await loadThread(thread.id, false);
      await loadSessions(true);
      return "已认领该客服会话。";
    });
  }

  const recentSnippet = messages
    .filter((m) => m.sender_type === "player")
    .slice(-4)
    .map((m) => m.content)
    .join("\n")
    .slice(0, 800);

  return (
    <div className="op-stack">
      <div className="cs-workbench">
        <aside className="cs-sidebar" aria-label="在线客服会话列表">
          <div className="cs-side-head">
            <div className="cs-stats">
              <span className={"cs-stat-pill" + (stats.unread > 0 ? " is-alert" : "")}>
                待回复 {stats.unread}
              </span>
              <span className="cs-stat-pill">接待中 {stats.open}</span>
              <span className="cs-stat-pill">待认领 {stats.unclaimed}</span>
            </div>
            <div className="cs-side-filters">
              {scopeFilters.map((f) => (
                <button
                  key={f.id}
                  type="button"
                  aria-pressed={filterId === f.id}
                  onClick={() => setFilterId(f.id)}
                >
                  {f.label}
                </button>
              ))}
            </div>
            <form
              className="cs-search-row"
              onSubmit={(e) => {
                e.preventDefault();
                setSearchKey(searchDraft.trim());
              }}
            >
              <input
                value={searchDraft}
                onChange={(e) => setSearchDraft(e.target.value)}
                placeholder="玩家 UID 或昵称"
                maxLength={64}
              />
              <Button htmlType="submit" size="small">
                搜
              </Button>
              <Button
                htmlType="button"
                size="small"
                theme="borderless"
                onClick={() => {
                  setSearchDraft("");
                  setSearchKey("");
                  loadSessions(false);
                }}
              >
                刷新
              </Button>
            </form>
          </div>
          <div className="cs-session-list">
            {listError && <p className="cs-empty" role="alert">{listError}</p>}
            {loadingList && sessions.length === 0 ? (
              <div className="cs-empty">正在加载客服会话…</div>
            ) : sessions.length === 0 ? (
              <div className="cs-empty">当前筛选下暂无玩家咨询。</div>
            ) : (
              sessions.map((s) => (
                <button
                  key={s.id}
                  type="button"
                  className={"cs-session-item" + (selectedId === s.id ? " is-active" : "")}
                  onClick={() => setSelectedId(s.id)}
                >
                  <div className="cs-session-top">
                    <span className="cs-session-name">
                      {s.nick_name || "玩家" + s.uid} · #{s.uid}
                    </span>
                    {Number(s.unread_for_staff) > 0 && (
                      <span className="cs-unread-badge">{s.unread_for_staff}</span>
                    )}
                  </div>
                  <div className="cs-session-preview">{s.last_message || "（暂无消息）"}</div>
                  <div className="cs-session-meta">
                    <span>
                      {s.status === "closed" ? "已结束" : s.assignee ? "接待：" + s.assignee : "待认领"}
                    </span>
                    <span>{s.last_message_at || ""}</span>
                  </div>
                </button>
              ))
            )}
          </div>
        </aside>

        <section className="cs-thread" aria-label="实时对话窗">
          {!thread ? (
            <div className="cs-empty" style={{ margin: "auto" }}>
              {loadingThread ? "正在打开会话…" : "请在左侧选择一个玩家会话开始接待。"}
            </div>
          ) : (
            <>
              <header className="cs-thread-head">
                <div className="cs-thread-title">
                  <strong>{thread.nick_name || "玩家" + thread.uid}</strong>
                  <code>UID {thread.uid}</code>
                  <span className={"record-state " + (thread.status === "closed" ? "is-muted" : "is-warn")}>
                    {thread.status === "closed" ? "已结束" : "接待中"}
                  </span>
                  <span className="cs-stat-pill">
                    {thread.assignee ? "负责人：" + thread.assignee : "未分配负责人"}
                  </span>
                </div>
                <div className="op-inline">
                  {!thread.assignee && (
                    <Action onClick={claimSelf} disabled={sendTask.busy}>
                      我来接待
                    </Action>
                  )}
                  <Action onClick={() => setDialog("assign")}>转派</Action>
                  {allowed(identity, "players") && PlayerProfile && (
                    <Action onClick={() => setDialog("profile")}>玩家档案</Action>
                  )}
                  <Action onClick={() => setDialog("toCase")}>转为工单</Action>
                  <Action onClick={toggleStatus} disabled={sendTask.busy}>
                    {thread.status === "closed" ? "重开会话" : "结束接待"}
                  </Action>
                </div>
              </header>

              <div className="cs-messages">
                {messages.length === 0 ? (
                  <div className="cs-empty">暂无对话记录。</div>
                ) : (
                  messages.map((m) => (
                    <div
                      key={m.id}
                      className={"cs-msg-row is-" + (m.sender_type || "system")}
                    >
                      {m.sender_type !== "system" && (
                        <span className="cs-msg-meta">
                          {m.sender_type === "staff" ? "客服 " + m.sender_name : m.sender_name} · {m.created_at}
                        </span>
                      )}
                      <div className="cs-msg-bubble">{m.content}</div>
                    </div>
                  ))
                )}
                <div ref={listEndRef} />
              </div>

              <div className="cs-quickbar" aria-label="快捷回复">
                {quickReplies.map((text, idx) => (
                  <button
                    key={idx}
                    type="button"
                    onClick={() => setDraft((prev) => (prev ? prev + "\n" + text : text))}
                  >
                    {text.slice(0, 16)}…
                  </button>
                ))}
              </div>

              <form className="cs-composer" onSubmit={submitReply}>
                <textarea
                  value={draft}
                  onChange={(e) => setDraft(e.target.value)}
                  maxLength={1000}
                  placeholder="输入客服回复内容，玩家客户端将实时收到并弹出红点提醒…"
                  onKeyDown={(e) => {
                    if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
                      submitReply(e);
                    }
                  }}
                />
                <div className="cs-composer-bar">
                  <span className="cs-composer-hint">
                    按 Ctrl/⌘ + Enter 快速发送 · 回复未分配会话将自动认领
                  </span>
                  <Button
                    theme="solid"
                    htmlType="submit"
                    disabled={sendTask.busy || !draft.trim()}
                  >
                    {sendTask.busy ? "发送中…" : "发送回复"}
                  </Button>
                </div>
                <Message value={sendTask.message || (notice && { text: notice })} />
              </form>
            </>
          )}
        </section>
      </div>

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
                  request(chatPath + "/sessions/" + thread.id + "/assignment", {
                    previous: thread.assignee ?? null,
                    next: d.next,
                  })
                }
                onDone={() => {
                  setDialog(null);
                  loadThread(thread.id, false);
                  loadSessions(true);
                  setNotice("客服会话负责人已更新。");
                }}
              />
            )}
          </Load>
        </Dialog>
      )}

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
              request(chatPath + "/sessions/" + thread.id + "/to-case", {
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
              setNotice("已创建工单 #" + res.id + " 并通知玩家。");
              if (onOpenCase) onOpenCase(res.id);
            }}
          />
        </Dialog>
      )}

      {dialog === "profile" && thread && PlayerProfile && (
        <Dialog wide title={"玩家服务档案 · " + thread.uid} onClose={() => setDialog(null)}>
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

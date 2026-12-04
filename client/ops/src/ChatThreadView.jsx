import React from "react";
import { Action, Button, Message } from "./ui";
import { allowed } from "./controls";
import { CHAT_QUICK_REPLIES } from "./supportConstants";

/**
 * 在线客服接待台右侧实时对话窗：
 * 展示玩家资料头栏、认领/转派/玩家档案/转工单/结束会话操作、消息气泡流与底部回复输入区。
 */
export function ChatThreadView({
  identity,
  thread,
  loadingThread,
  messages,
  listEndRef,
  draft,
  onDraftChange,
  onSubmitReply,
  onClaimSelf,
  onToggleStatus,
  onOpenDialog,
  hasPlayerProfile,
  sendTask,
  notice,
}) {
  return (
    <section className="cs-thread" aria-label="实时对话窗">
      {!thread ? (
        <div className="cs-empty" style={{ margin: "auto" }}>
          {loadingThread ? "正在打开会话…" : "请在左侧选择一个玩家会话开始接待。"}
        </div>
      ) : (
        <>
          {/* 会话顶部玩家标识与运营快捷操作 */}
          <header className="cs-thread-head">
            <div className="cs-thread-title">
              <strong>{thread.nick_name || "玩家" + thread.uid}</strong>
              <code>UID {thread.uid}</code>
              <span
                className={
                  "record-state " + (thread.status === "closed" ? "is-muted" : "is-warn")
                }
              >
                {thread.status === "closed" ? "已结束" : "接待中"}
              </span>
              <span className="cs-stat-pill">
                {thread.assignee ? "负责人：" + thread.assignee : "未分配负责人"}
              </span>
            </div>
            <div className="op-inline">
              {!thread.assignee && (
                <Action onClick={onClaimSelf} disabled={sendTask.busy}>
                  我来接待
                </Action>
              )}
              <Action onClick={() => onOpenDialog("assign")}>转派</Action>
              {allowed(identity, "players") && hasPlayerProfile && (
                <Action onClick={() => onOpenDialog("profile")}>玩家档案</Action>
              )}
              <Action onClick={() => onOpenDialog("toCase")}>转为工单</Action>
              <Action onClick={onToggleStatus} disabled={sendTask.busy}>
                {thread.status === "closed" ? "重开会话" : "结束接待"}
              </Action>
            </div>
          </header>

          {/* 实时消息气泡区：按时间先后自上而下展示并自动滚动至底部 */}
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
                      {m.sender_type === "staff"
                        ? "客服 " + m.sender_name
                        : m.sender_name}{" "}
                      · {m.created_at}
                    </span>
                  )}
                  <div className="cs-msg-bubble">{m.content}</div>
                </div>
              ))
            )}
            <div ref={listEndRef} />
          </div>

          {/* 客服常用快捷回复话术条 */}
          <div className="cs-quickbar" aria-label="快捷回复">
            {CHAT_QUICK_REPLIES.map((text, idx) => (
              <button
                key={idx}
                type="button"
                onClick={() =>
                  onDraftChange((prev) => (prev ? prev + "\n" + text : text))
                }
              >
                {text.slice(0, 16)}…
              </button>
            ))}
          </div>

          {/* 回复输入框（支持 Ctrl/⌘ + Enter 快捷发送） */}
          <form className="cs-composer" onSubmit={onSubmitReply}>
            <textarea
              value={draft}
              onChange={(e) => onDraftChange(e.target.value)}
              maxLength={1000}
              placeholder="输入客服回复内容，玩家客户端将实时收到并弹出红点提醒…"
              onKeyDown={(e) => {
                if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
                  onSubmitReply(e);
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
  );
}

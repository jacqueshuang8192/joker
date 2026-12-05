import React from "react";
import { Action, Badge, Button, CopyButton, Message } from "./ui";
import { allowed } from "./controls";
import {
  CHAT_QUICK_REPLIES,
  extractDateKey,
  formatDayLabel,
} from "./supportConstants";

/**
 * 在线客服接待台右侧实时对话窗：
 * 展示玩家资料头栏（支持复制 UID）、已结束会话提示条、带日期分隔线的消息气泡流、
 * 上翻历史时的新消息回底胶囊，以及带字符统计与悬浮完整话术提示的底部回复区。
 */
export function ChatThreadView({
  identity,
  thread,
  loadingThread,
  messages,
  messagesBoxRef,
  unreadBelow,
  onMessagesScroll,
  onJumpBottom,
  draft,
  onDraftChange,
  onSubmitReply,
  onClaimSelf,
  onToggleStatus,
  onOpenDialog,
  hasPlayerProfile,
  sendTask,
}) {
  const displayName = thread ? thread.nick_name || "玩家" + thread.uid : "";
  const avatarChar = displayName ? Array.from(displayName)[0] : "玩";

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
              <span className="cs-avatar is-lg" aria-hidden="true">
                {avatarChar}
              </span>
              <div className="cs-thread-ident">
                <div className="cs-thread-name-row">
                  <strong>{displayName}</strong>
                  <span className="cs-uid-chip">
                    <code>UID {thread.uid}</code>
                    <CopyButton text={String(thread.uid)} compact label="复制 UID" />
                  </span>
                </div>
                <div className="cs-thread-sub-row">
                  <Badge tone={thread.status === "closed" ? "muted" : "warn"}>
                    {thread.status === "closed" ? "已结束" : "接待中"}
                  </Badge>
                  <Badge tone={thread.assignee ? "info" : "warn"}>
                    {thread.assignee ? "负责人：" + thread.assignee : "待认领"}
                  </Badge>
                </div>
              </div>
            </div>

            <div className="cs-thread-actions">
              {!thread.assignee && (
                <Button
                  size="small"
                  theme="solid"
                  onClick={onClaimSelf}
                  disabled={sendTask.busy}
                >
                  我来接待
                </Button>
              )}
              {allowed(identity, "players") && hasPlayerProfile && (
                <Action size="small" onClick={() => onOpenDialog("profile")}>
                  玩家档案
                </Action>
              )}
              <Action size="small" onClick={() => onOpenDialog("toCase")}>
                转为工单
              </Action>
              <Action size="small" onClick={() => onOpenDialog("assign")}>
                转派
              </Action>
              <Action
                size="small"
                danger={thread.status !== "closed"}
                onClick={onToggleStatus}
                disabled={sendTask.busy}
              >
                {thread.status === "closed" ? "重开会话" : "结束接待"}
              </Action>
            </div>
          </header>

          {thread.status === "closed" && (
            <div className="cs-closed-banner" role="status">
              该会话已结束，直接发送回复或点击「重开会话」将恢复接待状态。
            </div>
          )}

          {/* 实时消息气泡区：按日历日插入日期分隔线，内部独立滚动 */}
          <div className="cs-messages-wrap">
            <div
              className="cs-messages"
              ref={messagesBoxRef}
              onScroll={onMessagesScroll}
            >
              {messages.length === 0 ? (
                <div className="cs-empty">暂无对话记录。</div>
              ) : (
                messages.map((m, index) => {
                  const dayKey = extractDateKey(m.created_at);
                  const prevDayKey =
                    index > 0 ? extractDateKey(messages[index - 1].created_at) : "";
                  const showDayDivider = dayKey && dayKey !== prevDayKey;
                  const timeShort =
                    dayKey && String(m.created_at).length >= 16
                      ? String(m.created_at).slice(11, 19)
                      : m.created_at;
                  return (
                    <React.Fragment key={m.id}>
                      {showDayDivider && (
                        <div className="cs-day-divider">
                          <span>{formatDayLabel(dayKey)}</span>
                        </div>
                      )}
                      <div
                        className={
                          "cs-msg-row is-" + (m.sender_type || "system")
                        }
                      >
                        {m.sender_type !== "system" && (
                          <span className="cs-msg-meta">
                            {m.sender_type === "staff"
                              ? "客服 " + m.sender_name
                              : m.sender_name}{" "}
                            · <time title={m.created_at}>{timeShort}</time>
                          </span>
                        )}
                        <div className="cs-msg-bubble">{m.content}</div>
                      </div>
                    </React.Fragment>
                  );
                })
              )}
            </div>

            {unreadBelow > 0 && (
              <button
                type="button"
                className="cs-jump-bottom"
                onClick={onJumpBottom}
              >
                ↓ 有 {unreadBelow} 条新消息
              </button>
            )}
          </div>

          {/* 客服常用快捷回复话术条（悬停展示完整文本） */}
          <div className="cs-quickbar" aria-label="快捷回复">
            {CHAT_QUICK_REPLIES.map((text, idx) => (
              <button
                key={idx}
                type="button"
                title={text}
                onClick={() =>
                  onDraftChange((prev) => (prev.trim() ? prev + "\n" + text : text))
                }
              >
                {text.length > 18 ? text.slice(0, 18) + "…" : text}
              </button>
            ))}
          </div>

          {/* 回复输入框（支持 Ctrl/⌘ + Enter 快捷发送与实时字数统计） */}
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
                Ctrl/⌘ + Enter 发送 · 回复未分配会话自动认领 ·{" "}
                <strong className={draft.length > 900 ? "cw-count-warn" : ""}>
                  {draft.length} / 1000
                </strong>
              </span>
              <div className="op-inline">
                {draft && (
                  <Action
                    size="small"
                    disabled={sendTask.busy}
                    onClick={() => onDraftChange("")}
                  >
                    清空
                  </Action>
                )}
                <Button
                  theme="solid"
                  htmlType="submit"
                  disabled={sendTask.busy || !draft.trim()}
                >
                  {sendTask.busy ? "发送中…" : "发送回复"}
                </Button>
              </div>
            </div>
            <Message
              value={sendTask.message}
              onClose={sendTask.clearMessage}
            />
          </form>
        </>
      )}
    </section>
  );
}

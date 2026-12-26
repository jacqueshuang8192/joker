import React from "react";
import { Button, Glyph } from "./ui";
import { CHAT_SCOPE_FILTERS, formatCompactTime } from "./supportConstants";

function senderPrefix(sender) {
  if (sender === "staff") return "客服：";
  if (sender === "system") return "[系统] ";
  return "";
}

/** 计算玩家最后发言距今的等待分钟数（用于客服 SLA 优先级提示）。 */
function waitingMinutes(isoOrSqlTime) {
  if (!isoOrSqlTime) return 0;
  const raw = String(isoOrSqlTime).trim();
  // 后端时间多为北京时间 "YYYY-MM-DD HH:mm:ss"，显式补 +08:00 防止跨时区偏差
  const normalized = /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/.test(raw)
    ? raw.replace(" ", "T") + "+08:00"
    : raw;
  const ts = Date.parse(normalized);
  if (!Number.isFinite(ts)) return 0;
  return Math.max(0, Math.floor((Date.now() - ts) / 60000));
}

/**
 * 在线客服接待台左侧会话队列栏：
 * 展示可点击的待回复/接待中/待认领统计胶囊、状态范围筛选、带一键清空的检索框及会话预览卡片。
 */
export function ChatSessionSidebar({
  stats,
  filterId,
  onFilterChange,
  searchDraft,
  searchActive,
  onSearchDraftChange,
  onSearchSubmit,
  onClearSearch,
  onResetAndRefresh,
  soundEnabled = false,
  onToggleSound = null,
  sessions,
  loadingList,
  listError,
  selectedId,
  onSelect,
  searchInputRef,
}) {
  return (
    <aside className="cs-sidebar" aria-label="在线客服会话列表">
      <div className="cs-side-head">
        {/* 顶部关键接待指标胶囊（点击一键跳转对应筛选队列，严格区分新消息未读与待客服回复） */}
        <div className="cs-stats">
          <button
            type="button"
            className={
              "cs-stat-pill is-btn" +
              ((stats.unread ?? 0) > 0 ? " is-alert" : "") +
              (filterId === "unread" ? " is-selected" : "")
            }
            onClick={() => onFilterChange("unread")}
          >
            新消息 <strong>{stats.unread ?? 0}</strong>
          </button>
          <button
            type="button"
            className={
              "cs-stat-pill is-btn" +
              ((stats.awaiting ?? 0) > 0 ? " is-warn" : "") +
              (filterId === "awaiting" ? " is-selected" : "")
            }
            onClick={() => onFilterChange("awaiting")}
          >
            待回复 <strong>{stats.awaiting ?? 0}</strong>
          </button>
          <button
            type="button"
            className={
              "cs-stat-pill is-btn" + (filterId === "open" ? " is-selected" : "")
            }
            onClick={() => onFilterChange("open")}
          >
            接待中 <strong>{stats.open ?? 0}</strong>
          </button>
          <button
            type="button"
            className={
              "cs-stat-pill is-btn" +
              ((stats.unclaimed ?? 0) > 0 ? " is-warn" : "") +
              (filterId === "unclaimed" ? " is-selected" : "")
            }
            onClick={() => onFilterChange("unclaimed")}
          >
            待认领 <strong>{stats.unclaimed ?? 0}</strong>
          </button>
        </div>

        {/* 会话队列筛选维度 */}
        <div className="cs-side-filters">
          {CHAT_SCOPE_FILTERS.map((f) => (
            <button
              key={f.id}
              type="button"
              aria-pressed={filterId === f.id}
              onClick={() => onFilterChange(f.id)}
            >
              {f.label}
            </button>
          ))}
        </div>

        {/* 玩家 UID / 昵称快速检索与手动刷新 */}
        <form
          className="cs-search-row"
          onSubmit={(e) => {
            e.preventDefault();
            onSearchSubmit();
          }}
        >
          <div className="cs-search-box">
            <Glyph name="search" />
            <input
              ref={searchInputRef}
              value={searchDraft}
              onChange={(e) => onSearchDraftChange(e.target.value)}
              placeholder="搜 UID / 账号 / 昵称 / 聊天内容（按 / 聚焦）"
              title="快捷键：按 / 聚焦检索，Alt+↑/↓ 切换会话"
              maxLength={64}
            />
            {(searchDraft || searchActive) && (
              <button
                type="button"
                className="cs-search-clear"
                aria-label="清除搜索"
                onClick={onClearSearch}
              >
                <Glyph name="close" />
              </button>
            )}
          </div>
          <Button htmlType="submit" size="small">
            搜
          </Button>
          <Button
            htmlType="button"
            size="small"
            theme="borderless"
            title="立即刷新队列"
            onClick={onResetAndRefresh}
          >
            <Glyph name="refresh" />
          </Button>
          {onToggleSound && (
            <button
              type="button"
              className={"cs-sound-btn" + (soundEnabled ? " is-on" : "")}
              title={soundEnabled ? "新消息提示音已开启（点击静音）" : "新消息提示音已静音（点击开启）"}
              aria-pressed={soundEnabled}
              onClick={onToggleSound}
            >
              {soundEnabled ? "音开" : "静音"}
            </button>
          )}
        </form>
      </div>

      {/* 会话预览卡片滚动列表 */}
      <div className="cs-session-list">
        {listError && (
          <p className="cs-empty" role="alert">
            {listError}
          </p>
        )}
        {loadingList && sessions.length === 0 ? (
          <div className="cs-empty">正在加载客服会话…</div>
        ) : sessions.length === 0 ? (
          <div className="cs-empty">
            {searchActive ? "没有匹配的玩家咨询。" : "当前筛选下暂无玩家咨询。"}
          </div>
        ) : (
          sessions.map((s) => {
            const displayName = s.nick_name || "玩家" + s.uid;
            const avatarChar = Array.from(displayName)[0] || "玩";
            const unread = Number(s.unread_for_staff) || 0;
            return (
              <button
                key={s.id}
                type="button"
                className={
                  "cs-session-item" +
                  (selectedId === s.id ? " is-active" : "") +
                  (unread > 0 ? " has-unread" : "")
                }
                onClick={() => onSelect(s.id)}
              >
                <span className="cs-avatar" aria-hidden="true">
                  {avatarChar}
                </span>
                <div className="cs-session-body">
                  <div className="cs-session-top">
                    <span
                      className="cs-session-name"
                      title={
                        displayName +
                        (s.username ? " (@" + s.username + ")" : "") +
                        " · #" +
                        s.uid
                      }
                    >
                      {displayName}
                      <small>#{s.uid}</small>
                    </span>
                    {unread > 0 && (
                      <span className="cs-unread-badge">
                        {unread > 99 ? "99+" : unread}
                      </span>
                    )}
                  </div>
                  <div className="cs-session-preview">
                    {senderPrefix(s.last_sender)}
                    {s.last_message || "（暂无消息）"}
                  </div>
                  <div className="cs-session-meta">
                    <span
                      className={
                        s.status === "closed"
                          ? "is-closed"
                          : !s.assignee
                            ? "is-unclaimed"
                            : ""
                      }
                    >
                      {s.status === "closed"
                        ? "已结束"
                        : s.assignee
                          ? "接待：" + s.assignee
                          : "待认领"}
                    </span>
                    <span className="cs-meta-right">
                      {s.status !== "closed" && s.last_sender === "player" && (() => {
                        const mins = waitingMinutes(s.last_message_at);
                        if (mins < 5) return null;
                        return (
                          <span
                            className={"cs-sla-badge" + (mins >= 15 ? " is-bad" : " is-warn")}
                            title={`玩家已等待回复约 ${mins} 分钟`}
                          >
                            等 {mins >= 60 ? `${Math.floor(mins / 60)}时` : `${mins}分`}
                          </span>
                        );
                      })()}
                      <time title={s.last_message_at || ""}>
                        {formatCompactTime(s.last_message_at)}
                      </time>
                    </span>
                  </div>
                </div>
              </button>
            );
          })
        )}
      </div>
    </aside>
  );
}

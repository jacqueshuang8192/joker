import React from "react";
import { Button, Glyph } from "./ui";
import { CHAT_SCOPE_FILTERS, formatCompactTime } from "./supportConstants";

function senderPrefix(sender) {
  if (sender === "staff") return "客服：";
  if (sender === "system") return "[系统] ";
  return "";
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
  sessions,
  loadingList,
  listError,
  selectedId,
  onSelect,
}) {
  return (
    <aside className="cs-sidebar" aria-label="在线客服会话列表">
      <div className="cs-side-head">
        {/* 顶部关键接待指标胶囊（点击一键跳转对应筛选队列） */}
        <div className="cs-stats">
          <button
            type="button"
            className={
              "cs-stat-pill is-btn" +
              (stats.unread > 0 ? " is-alert" : "") +
              (filterId === "unread" ? " is-selected" : "")
            }
            onClick={() => onFilterChange("unread")}
          >
            待回复 <strong>{stats.unread}</strong>
          </button>
          <button
            type="button"
            className={
              "cs-stat-pill is-btn" + (filterId === "open" ? " is-selected" : "")
            }
            onClick={() => onFilterChange("open")}
          >
            接待中 <strong>{stats.open}</strong>
          </button>
          <button
            type="button"
            className={
              "cs-stat-pill is-btn" +
              (stats.unclaimed > 0 ? " is-warn" : "") +
              (filterId === "unclaimed" ? " is-selected" : "")
            }
            onClick={() => onFilterChange("unclaimed")}
          >
            待认领 <strong>{stats.unclaimed}</strong>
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
              value={searchDraft}
              onChange={(e) => onSearchDraftChange(e.target.value)}
              placeholder="玩家 UID 或昵称"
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
                    <span className="cs-session-name" title={displayName + " · #" + s.uid}>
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
                    <time title={s.last_message_at || ""}>
                      {formatCompactTime(s.last_message_at)}
                    </time>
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

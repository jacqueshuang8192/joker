import React from "react";
import { Button } from "./ui";
import { CHAT_SCOPE_FILTERS } from "./supportConstants";

/**
 * 在线客服接待台左侧会话队列栏：
 * 展示待回复/接待中/待认领实时统计、状态范围筛选、玩家 UID/昵称检索及会话卡片列表。
 */
export function ChatSessionSidebar({
  stats,
  filterId,
  onFilterChange,
  searchDraft,
  onSearchDraftChange,
  onSearchSubmit,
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
        {/* 顶部关键接待指标胶囊 */}
        <div className="cs-stats">
          <span className={"cs-stat-pill" + (stats.unread > 0 ? " is-alert" : "")}>
            待回复 {stats.unread}
          </span>
          <span className="cs-stat-pill">接待中 {stats.open}</span>
          <span className="cs-stat-pill">待认领 {stats.unclaimed}</span>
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
          <input
            value={searchDraft}
            onChange={(e) => onSearchDraftChange(e.target.value)}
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
            onClick={onResetAndRefresh}
          >
            刷新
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
          <div className="cs-empty">当前筛选下暂无玩家咨询。</div>
        ) : (
          sessions.map((s) => (
            <button
              key={s.id}
              type="button"
              className={"cs-session-item" + (selectedId === s.id ? " is-active" : "")}
              onClick={() => onSelect(s.id)}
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
                  {s.status === "closed"
                    ? "已结束"
                    : s.assignee
                      ? "接待：" + s.assignee
                      : "待认领"}
                </span>
                <span>{s.last_message_at || ""}</span>
              </div>
            </button>
          ))
        )}
      </div>
    </aside>
  );
}

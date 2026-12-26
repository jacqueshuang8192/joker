import React, { useEffect, useState } from "react";
import {
  Action,
  Badge,
  Button,
  Field,
  Glyph,
  Load,
  Message,
  Pager,
  Panel,
  SelectControl,
  SummaryStrip,
  Table,
  useLoad,
  useTask,
} from "./ui";
import { allowed, Dialog, Report, Tabs } from "./controls";
import { query, request } from "./api";
import { notify } from "./feedback";
import { OnlineChatDesk } from "./OnlineChatDesk";
import SlaMetrics from "./SlaMetrics";
import SupportQualityCenter from "./SupportQualityCenter";
import { CaseDialogs } from "./CaseDialogs";
import { CaseDetailWorkbench } from "./CaseDetailWorkbench";
import {
  broadcastSupportChange,
  CASE_CATEGORIES,
  CASE_FILTER_CATEGORIES,
  CASE_PAGE_SIZE,
  CASE_PATH,
  CASE_SCOPE_FILTERS,
  CASE_SOURCE_NAMES,
  CASE_SOURCE_OPTIONS,
  CASE_STATUS_NAMES,
  caseSourceTone,
} from "./supportConstants";

/**
 * 运营后台「客服与工单」总入口：
 * - 当携带 initialId（从值班待办或玩家档案跳转）时，直接呈现聚焦式一体化「工单处理台」，避免弹窗嵌套四页签。
 * - 常规入口集成「在线客服」「申诉与争议工单」「历史投诉」「历史反馈」，顶部展示实时待回复/待处理角标。
 */
export function CaseQueue(props) {
  // 外部传入单个工单号（如值班待办、玩家档案跳转）时，直接呈现聚焦式一体化处理台
  if (props.initialId) {
    return (
      <CaseDetailWorkbench
        key={props.initialId}
        caseId={props.initialId}
        identity={props.identity}
        roomKinds={props.roomKinds}
        RoomLookup={props.RoomLookup}
        PlayerProfile={props.PlayerProfile}
        Tickets={props.Tickets}
        ClubOverview={props.ClubOverview}
        navigate={props.navigate}
      />
    );
  }
  return <CaseQueueWorkspace {...props} />;
}

function CaseQueueWorkspace({
  identity,
  RoomLookup,
  roomKinds,
  initialTab,
  initialCaseId,
  navSeq,
  PlayerProfile,
  Tickets,
  ClubOverview,
  navigate,
}) {

  const [tab, setTab] = useState(initialTab || "chat");
  const [status, setStatus] = useState("open");
  const [scope, setScope] = useState("all");
  const [category, setCategory] = useState("");
  const [source, setSource] = useState("");
  const [assignee, setAssignee] = useState("");
  const [sort, setSort] = useState("activity");
  const [keyword, setKeyword] = useState("");
  const [draftKey, setDraftKey] = useState("");
  const [pages, setPages] = useState([0]);
  const [selectedIds, setSelectedIds] = useState([]);
  const [batchAssignee, setBatchAssignee] = useState("");
  const [activeTicket, setActiveTicket] = useState(null);
  const [dialog, setDialog] = useState(null);
  const [chatUnread, setChatUnread] = useState(0);

  const claimTask = useTask();

  // 同步外部导航参数（含 navSeq 保证同页重复跳转生效，无指定工单时关闭旧弹窗避免遮挡新视图）
  useEffect(() => {
    if (initialTab) setTab(initialTab);
    if (navSeq && !initialCaseId) {
      setActiveTicket(null);
      setDialog(null);
    }
  }, [initialTab, initialCaseId, navSeq]);

  // 顶部统计（工单计数 + 轻量在线待回复未读 + 可选经办客服名单）
  const caseStats = useLoad(CASE_PATH + "/stats");
  const alertsUnread = useLoad("workbench/alerts");
  const staffState = useLoad(tab === "cases" ? CASE_PATH + "/operators" : null);

  useEffect(() => {
    if (alertsUnread.data?.unreadChats != null) {
      setChatUnread(Number(alertsUnread.data.unreadChats) || 0);
    }
  }, [alertsUnread.data?.unreadChats]);

  const casesQuery =
    tab === "cases"
      ? query("cases", {
          state: status,
          scope,
          category: category || undefined,
          source: source || undefined,
          assignee: assignee || undefined,
          key: keyword || undefined,
          sort,
          before: sort === "activity" ? 0 : pages.at(-1),
          page: sort === "activity" ? pages.length - 1 : 0,
          offset:
            sort === "activity"
              ? (pages.length - 1) * CASE_PAGE_SIZE
              : undefined,
          limit: CASE_PAGE_SIZE + 1,
        })
      : null;
  const state = useLoad(casesQuery);

  function reloadQueue() {
    setSelectedIds([]);
    state.reload();
    caseStats.reload();
    alertsUnread.reload();
    broadcastSupportChange();
  }

  function applyQuickPreset(preset) {
    setStatus(preset.state ?? "open");
    setScope(preset.scope ?? "all");
    setSource(preset.source ?? "");
    setCategory(preset.category ?? "");
    setAssignee(preset.assignee ?? "");
    setKeyword("");
    setDraftKey("");
    setPages([0]);
    setSelectedIds([]);
  }

  function resetFilters() {
    setStatus("open");
    setScope("all");
    setCategory("");
    setSource("");
    setAssignee("");
    setKeyword("");
    setDraftKey("");
    setPages([0]);
    setSelectedIds([]);
  }

  /** 从在线客服转单、异常日志转单或值班台跳转后，直接切到工单队列并弹出一体化处理台。 */
  function openCaseById(id) {
    if (!id) return;
    setDialog(null);
    setTab("cases");
    setStatus("all");
    setScope("all");
    setCategory("");
    setSource("");
    setAssignee("");
    setDraftKey(String(id));
    setKeyword(String(id));
    setPages([0]);
    setSelectedIds([]);
    setActiveTicket({ id });
    caseStats.reload();
    broadcastSupportChange();
  }

  useEffect(() => {
    if (initialCaseId) {
      openCaseById(initialCaseId);
    }
  }, [initialCaseId, navSeq]);

  async function quickClaim(row) {
    await claimTask.run(async () => {
      await request(CASE_PATH + "/" + row.id + "/assignment", {
        previous: null,
        next: identity.username,
      });
      notify("已认领工单 #" + row.id + "。");
      reloadQueue();
    });
  }

  async function batchClaim(ids) {
    if (!ids.length) return;
    await claimTask.run(async () => {
      const res = await request(CASE_PATH + "/batch-claim", { ids });
      const claimed = Number(res?.claimed) || 0;
      const skipped = Number(res?.skipped) || 0;
      notify(
        skipped > 0
          ? `已批量认领 ${claimed} 张工单（${skipped} 张已被认领或结单）。`
          : `已批量认领 ${claimed} 张工单。`,
      );
      reloadQueue();
    });
  }

  async function batchAssign(ids, next) {
    if (!ids.length) return;
    await claimTask.run(async () => {
      const target = next && next !== "__unassign__" ? next : null;
      const res = await request(CASE_PATH + "/batch-assign", { ids, next: target });
      const updated = Number(res?.updated) || 0;
      const skipped = Number(res?.skipped) || 0;
      const label = target ? `指派给 ${target}` : "释放回待认领池";
      notify(
        skipped > 0
          ? `已批量${label} ${updated} 张工单（${skipped} 张无需变更或已结单）。`
          : `已批量${label} ${updated} 张工单。`,
      );
      reloadQueue();
    });
  }

  const stats = caseStats.data || {
    open: 0,
    unclaimed: 0,
    mine: 0,
    playerOpen: 0,
    staffUnread: 0,
    resolved: 0,
  };
  const hasFilter =
    status !== "open" ||
    scope !== "all" ||
    Boolean(category) ||
    Boolean(source) ||
    Boolean(assignee) ||
    Boolean(keyword);

  const canViewPlayers = allowed(identity, "players") && Boolean(PlayerProfile);
  const canViewRooms = allowed(identity, "rooms") && Boolean(RoomLookup);

  return (
    <div className="op-stack">
      <Tabs
        label="客服与工单视图"
        items={{
          chat: "在线客服",
          cases: "申诉与争议工单",
          sla: "SLA 效能",
          quality: "服务质量与转化",
          complaints: "历史投诉",
          feedback: "历史反馈",
        }}
        badges={{
          chat: chatUnread,
          cases:
            Number(stats.staffUnread) > 0
              ? Number(stats.staffUnread)
              : Number(stats.open) || 0,
        }}
        badgeTones={{
          chat: chatUnread > 0 ? "danger" : "muted",
          cases:
            Number(stats.staffUnread) > 0
              ? "danger"
              : Number(stats.unclaimed) > 0
                ? "warn"
                : "muted",
        }}
        value={tab}
        onChange={(next) => {
          setTab(next);
          if (next === "cases") caseStats.reload();
        }}
      />

      {tab === "chat" ? (
        <OnlineChatDesk
          identity={identity}
          roomKinds={roomKinds}
          caseCategories={CASE_CATEGORIES}
          PlayerProfile={PlayerProfile}
          RoomLookup={RoomLookup}
          Tickets={Tickets}
          ClubOverview={ClubOverview}
          navigate={navigate}
          onOpenCase={openCaseById}
          onStatsChange={(s) => {
            if (s && s.unread != null) setChatUnread(Number(s.unread) || 0);
          }}
        />
      ) : tab === "sla" ? (
        <SlaMetrics focus="support" navigate={navigate} />
      ) : tab === "quality" ? (
        <SupportQualityCenter
          identity={identity}
          onOpenCase={openCaseById}
          RoomLookup={RoomLookup}
          Tickets={Tickets}
          ClubOverview={ClubOverview}
          navigate={navigate}
        />
      ) : tab === "cases" ? (
        <div className="op-stack">
          {/* 工单队列实时统计条：点击任一卡片一键切换对应待办视图 */}
          <SummaryStrip
            label="工单处理概况"
            items={[
              {
                key: "open",
                label: "待处理工单",
                value: Number(stats.open) || 0,
                tone: Number(stats.open) > 0 ? "info" : "muted",
                active: status === "open" && scope === "all" && !source,
                onClick: () => applyQuickPreset({ state: "open", scope: "all" }),
              },
              {
                key: "unclaimed",
                label: "待认领",
                value: Number(stats.unclaimed) || 0,
                tone: Number(stats.unclaimed) > 0 ? "warn" : "muted",
                active: status === "open" && scope === "unclaimed",
                onClick: () =>
                  applyQuickPreset({ state: "open", scope: "unclaimed" }),
              },
              {
                key: "mine",
                label: "我负责的",
                value: Number(stats.mine) || 0,
                tone: "info",
                active: status === "open" && scope === "mine",
                onClick: () => applyQuickPreset({ state: "open", scope: "mine" }),
              },
              {
                key: "staffUnread",
                label: "玩家新回复",
                value: Number(stats.staffUnread) || 0,
                tone: Number(stats.staffUnread) > 0 ? "bad" : "muted",
                active: status === "open" && scope === "unread",
                onClick: () =>
                  applyQuickPreset({ state: "open", scope: "unread" }),
              },
              {
                key: "playerOpen",
                label: "玩家自助 / 转单",
                value: Number(stats.playerOpen) || 0,
                tone: Number(stats.playerOpen) > 0 ? "warn" : "muted",
                active: status === "open" && source === "player_all",
                onClick: () =>
                  applyQuickPreset({
                    state: "open",
                    scope: "all",
                    source: "player_all",
                  }),
              },
              {
                key: "resolved",
                label: "累计已结单",
                value: Number(stats.resolved) || 0,
                tone: "good",
                active: status === "resolved",
                onClick: () => applyQuickPreset({ state: "resolved", scope: "all" }),
              },
            ]}
          />

          <Panel
            title="申诉与争议工单"
            hint="点击任意工单进入一体化处理台，可直接核查档案与牌谱、回复玩家（同步推送客户端红点）、记录内部跟进并结单。"
            action={
              <div className="op-inline">
                <a
                  className="op-link"
                  href={query("cases.csv", {
                    state: status,
                    scope,
                    category: category || undefined,
                    source: source || undefined,
                    assignee: assignee || undefined,
                    key: keyword || undefined,
                  })}
                  download
                >
                  导出工单（CSV）
                </a>
                <Action onClick={reloadQueue} title="刷新工单队列与统计">
                  刷新
                </Action>
                <Button theme="solid" onClick={() => setDialog({ mode: "new" })}>
                  登记工单
                </Button>
              </div>
            }
          >
            {/* 多维筛选条：归属快选 + 状态/类别/来源 + 智能关键词检索 */}
            <div className="case-toolbar">
              <div className="case-scope-pills" role="group" aria-label="工单归属范围">
                {CASE_SCOPE_FILTERS.map((item) => (
                  <button
                    key={item.id}
                    type="button"
                    aria-pressed={scope === item.id}
                    onClick={() => {
                      setScope(item.id);
                      setPages([0]);
                      setSelectedIds([]);
                    }}
                  >
                    {item.label}
                  </button>
                ))}
              </div>

              <form
                role="search"
                aria-label="筛选工单"
                className="case-filter"
                onSubmit={(e) => {
                  e.preventDefault();
                  const nextKey = draftKey.trim();
                  const unchanged = nextKey === keyword && pages.length === 1 && pages[0] === 0;
                  setKeyword(nextKey);
                  setPages([0]);
                  setSelectedIds([]);
                  if (unchanged) state.reload();
                }}
              >
                <Field label="状态">
                  <select
                    value={status}
                    onChange={(e) => {
                      setStatus(e.target.value);
                      setPages([0]);
                      setSelectedIds([]);
                    }}
                  >
                    {Object.entries(CASE_STATUS_NAMES).map(([k, v]) => (
                      <option key={k} value={k}>
                        {v}
                      </option>
                    ))}
                  </select>
                </Field>

                <Field label="类别">
                  <select
                    value={category}
                    onChange={(e) => {
                      setCategory(e.target.value);
                      setPages([0]);
                      setSelectedIds([]);
                    }}
                  >
                    {Object.entries(CASE_FILTER_CATEGORIES).map(([k, v]) => (
                      <option key={k} value={k}>
                        {v}
                      </option>
                    ))}
                  </select>
                </Field>

                <Field label="来源">
                  <select
                    value={source}
                    onChange={(e) => {
                      setSource(e.target.value);
                      setPages([0]);
                      setSelectedIds([]);
                    }}
                  >
                    {Object.entries(CASE_SOURCE_OPTIONS).map(([k, v]) => (
                      <option key={k} value={k}>
                        {v}
                      </option>
                    ))}
                  </select>
                </Field>

                <Field label="负责人">
                  <select
                    value={assignee}
                    onChange={(e) => {
                      setAssignee(e.target.value);
                      setPages([0]);
                      setSelectedIds([]);
                    }}
                  >
                    <option value="">全部负责人</option>
                    {(staffState.data || []).map((op) => (
                      <option key={op} value={op}>
                        {op}
                        {op === identity?.username ? "（我）" : ""}
                      </option>
                    ))}
                  </select>
                </Field>

                <Field label="排序">
                  <select
                    value={sort}
                    onChange={(e) => {
                      setSort(e.target.value);
                      setPages([0]);
                      setSelectedIds([]);
                    }}
                  >
                    <option value="activity">新回复与最近活跃优先</option>
                    <option value="id">最新工单号优先</option>
                  </select>
                </Field>

                <Field label="检索关键词">
                  <input
                    type="search"
                    value={draftKey}
                    onChange={(e) => {
                      const v = e.target.value;
                      setDraftKey(v);
                      if (!v && keyword) {
                        setKeyword("");
                        setPages([0]);
                        setSelectedIds([]);
                      }
                    }}
                    maxLength={100}
                    placeholder="工单号、玩家 UID、标题或房号"
                  />
                </Field>

                <div className="op-actions">
                  <Button htmlType="submit" theme="solid">
                    查询
                  </Button>
                  {hasFilter && <Action onClick={resetFilters}>重置</Action>}
                </div>
              </form>
            </div>

            {/* 精简高信息密度工单表 + 批量认领与批量转派工具栏 */}
            <Message value={claimTask.message} onClose={claimTask.clearMessage} />
            <Load state={state}>
              {(rows) => {
                const visible = rows.slice(0, CASE_PAGE_SIZE);
                const openIds = visible
                  .filter((r) => r.state === "open")
                  .map((r) => r.id);
                const claimableIds = visible
                  .filter((r) => r.state === "open" && !r.assignee)
                  .map((r) => r.id);
                const selectedSet = new Set(selectedIds);
                const validSelectedOpen = openIds.filter((id) => selectedSet.has(id));
                const validSelectedClaimable = claimableIds.filter((id) => selectedSet.has(id));
                const allPageOpenSelected =
                  openIds.length > 0 && validSelectedOpen.length === openIds.length;
                const staffOptions = staffState.data || [];
                const validBatchChoice =
                  batchAssignee === "__unassign__" || staffOptions.includes(batchAssignee)
                    ? batchAssignee
                    : "";
                const defaultStaff = staffOptions.includes(identity?.username)
                  ? identity.username
                  : staffOptions[0] || "__unassign__";
                const effectiveBatchTarget = validBatchChoice || defaultStaff;
                return (
                  <>
                    {openIds.length > 0 && (
                      <div className="split-line">
                        <div className="op-inline">
                          <Action
                            size="small"
                            disabled={claimTask.busy}
                            onClick={() =>
                              setSelectedIds(allPageOpenSelected ? [] : openIds)
                            }
                          >
                            {allPageOpenSelected
                              ? "取消全选本页待处理"
                              : `全选本页待处理 (${openIds.length})`}
                          </Action>
                          {claimableIds.length > 0 && (
                            <Action
                              size="small"
                              disabled={claimTask.busy}
                              onClick={() => setSelectedIds(claimableIds)}
                            >
                              仅选待认领 ({claimableIds.length})
                            </Action>
                          )}
                          {validSelectedClaimable.length > 0 && (
                            <Button
                              size="small"
                              theme="solid"
                              disabled={claimTask.busy}
                              onClick={() => batchClaim(validSelectedClaimable)}
                            >
                              {claimTask.busy
                                ? "处理中…"
                                : `批量认领 (${validSelectedClaimable.length})`}
                            </Button>
                          )}
                          {validSelectedOpen.length > 0 && (
                            <div className="op-inline">
                              <SelectControl
                                aria-label="批量指派目标客服"
                                disabled={Boolean(staffState.loading) || claimTask.busy}
                                value={effectiveBatchTarget}
                                onChange={(e) => setBatchAssignee(e.target.value)}
                              >
                                {staffOptions.map((op) => (
                                  <option key={op} value={op}>
                                    指派给：{op}
                                    {op === identity?.username ? "（我）" : ""}
                                  </option>
                                ))}
                                <option value="__unassign__">释放回待认领池</option>
                              </SelectControl>
                              <Action
                                size="small"
                                disabled={Boolean(staffState.loading) || claimTask.busy || !effectiveBatchTarget}
                                onClick={() =>
                                  batchAssign(validSelectedOpen, effectiveBatchTarget)
                                }
                              >
                                批量指派 ({validSelectedOpen.length})
                              </Action>
                            </div>
                          )}
                        </div>
                        {validSelectedOpen.length > 0 && (
                          <span className="op-note">
                            已勾选 {validSelectedOpen.length} 张待处理工单
                          </span>
                        )}
                      </div>
                    )}
                    <Table
                      title="申诉与争议工单"
                      rows={visible}
                      rowKey="id"
                      selectedKey={activeTicket?.id}
                      onRowClick={(row) => setActiveTicket(row)}
                      columns={[
                        "id",
                        "uid",
                        "topic",
                        "statusCell",
                        "room_code",
                        "created_at",
                      ]}
                      labels={{
                        id: "工单号",
                        uid: "玩家",
                        topic: "工单主题与摘要",
                        statusCell: "状态 / 负责人",
                        room_code: "关联牌桌",
                        created_at: "创建时间",
                      }}
                      empty={
                        hasFilter
                          ? "当前筛选条件下没有匹配的工单。"
                          : "当前暂无待处理工单。"
                      }
                      renderers={{
                        id: (_, row) => {
                          const canCheck = row.state === "open";
                          const checked = canCheck && selectedSet.has(row.id);
                          return (
                            <div className="case-id-cell">
                              <div className="op-inline">
                                {canCheck && (
                                  <input
                                    type="checkbox"
                                    aria-label={"勾选待处理工单 #" + row.id}
                                    checked={checked}
                                    onChange={(e) => {
                                      const on = e.target.checked;
                                      setSelectedIds((prev) =>
                                        on
                                          ? [...new Set([...prev, row.id])]
                                          : prev.filter((x) => x !== row.id),
                                      );
                                    }}
                                  />
                                )}
                                <span className="case-id-num">#{row.id}</span>
                              </div>
                              <Badge tone={caseSourceTone(row.source_kind)}>
                                {CASE_SOURCE_NAMES[row.source_kind] || "后台登记"}
                              </Badge>
                            </div>
                          );
                        },
                        uid: (val) =>
                          val ? (
                            canViewPlayers ? (
                              <button
                                type="button"
                                className="case-uid-link"
                                title="点击打开玩家服务档案"
                                onClick={() =>
                                  setDialog({ mode: "profile", uid: val })
                                }
                              >
                                {val}
                              </button>
                            ) : (
                              <span className="op-code">{val}</span>
                            )
                          ) : (
                            <span className="record-null">匿名</span>
                          ),
                        topic: (_, row) => (
                          <div className="case-topic-cell">
                            <div className="case-topic-head">
                              <Badge tone="info">
                                {row.category || "未分类"}
                              </Badge>
                              <strong className="case-topic-title">
                                {row.title || row.description?.slice(0, 28) || "未命名工单"}
                              </strong>
                              {Number(row.staff_unread) > 0 && (
                                <Badge tone="bad">
                                  玩家新回复 {row.staff_unread}
                                </Badge>
                              )}
                              {Number(row.player_unread) > 0 && (
                                <Badge tone="muted">
                                  待玩家查看 {row.player_unread}
                                </Badge>
                              )}
                            </div>
                            {row.description && (
                              <p className="case-topic-snippet">
                                {row.description}
                              </p>
                            )}
                          </div>
                        ),
                        statusCell: (_, row) => (
                          <div className="case-status-cell">
                            <span
                              className={
                                "record-state " +
                                (row.state === "resolved" ? "is-good" : "is-warn")
                              }
                            >
                              {CASE_STATUS_NAMES[row.state] || row.state}
                            </span>
                            <span className="case-assignee-pill">
                              {row.assignee ? row.assignee : "待认领"}
                            </span>
                          </div>
                        ),
                        room_code: (val, row) =>
                          val ? (
                            canViewRooms ? (
                              <button
                                type="button"
                                className="case-room-chip"
                                title="点击复核牌桌与牌谱"
                                onClick={() => setDialog({ mode: "room", row })}
                              >
                                {val}
                              </button>
                            ) : (
                              <span className="op-code">{val}</span>
                            )
                          ) : (
                            <span className="record-null">—</span>
                          ),
                      }}
                      action={(row) => (
                        <div className="op-inline">
                          <Action onClick={() => setActiveTicket(row)}>
                            {row.state === "open" ? "处理" : "详情"}
                          </Action>
                          {row.state === "open" && !row.assignee && (
                            <Action
                              disabled={claimTask.busy}
                              onClick={() => quickClaim(row)}
                            >
                              认领
                            </Action>
                          )}
                        </div>
                      )}
                    />
                    <Pager
                      page={pages.length - 1}
                      count={visible.length}
                      more={rows.length > CASE_PAGE_SIZE}
                      change={(p) => {
                        setSelectedIds([]);
                        setPages(
                          p < pages.length - 1
                            ? pages.slice(0, -1)
                            : [...pages, visible.at(-1).id],
                        );
                      }}
                    />
                  </>
                );
              }}
            </Load>
          </Panel>
        </div>
      ) : (
        <Report
          key={tab}
          kind={tab}
          title={tab === "complaints" ? "历史投诉" : "历史反馈"}
          placeholder="玩家 UID、记录编号或内容关键词"
          action={(row) => (
            <Action onClick={() => setDialog({ mode: "convert", row })}>
              转为或查看工单
            </Action>
          )}
        />
      )}

      {/* 一体化工单详情与处理宽弹窗 */}
      {activeTicket && (
        <Dialog
          size="xl"
          title={
            "工单 #" +
            activeTicket.id +
            (activeTicket.title ? " · " + activeTicket.title : " · 处理台")
          }
          onClose={() => {
            const hadUnread = Number(activeTicket?.staff_unread) > 0;
            setActiveTicket(null);
            if (hadUnread) {
              reloadQueue();
            }
          }}
        >
          <CaseDetailWorkbench
            key={activeTicket.id}
            caseId={activeTicket.id}
            initialTicket={activeTicket.description ? activeTicket : null}
            identity={identity}
            roomKinds={roomKinds}
            RoomLookup={RoomLookup}
            PlayerProfile={PlayerProfile}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
            navigate={navigate}
            onMutated={reloadQueue}
          />
        </Dialog>
      )}

      {/* 登记新工单 / 反馈转单 / 快捷档案与牌桌弹窗 */}
      <CaseDialogs
        dialog={dialog}
        tab={tab}
        identity={identity}
        roomKinds={roomKinds}
        RoomLookup={RoomLookup}
        PlayerProfile={PlayerProfile}
        Tickets={Tickets}
        ClubOverview={ClubOverview}
        navigate={navigate}
        onClose={() => setDialog(null)}
        onCreated={() => {
          setDialog(null);
          resetFilters();
          reloadQueue();
          notify("已登记新工单。");
        }}
        onConverted={(r) => {
          notify("已定位工单 #" + r.id + "。");
          openCaseById(r.id);
        }}
      />
    </div>
  );
}

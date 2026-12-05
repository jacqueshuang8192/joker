import React, { useEffect, useState } from "react";
import {
  Action,
  Badge,
  Button,
  Field,
  Glyph,
  Load,
  Pager,
  Panel,
  SummaryStrip,
  Table,
  useLoad,
  useTask,
} from "./ui";
import { allowed, Dialog, Report, Tabs } from "./controls";
import { query, request } from "./api";
import { notify } from "./feedback";
import { OnlineChatDesk } from "./OnlineChatDesk";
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
        caseId={props.initialId}
        identity={props.identity}
        roomKinds={props.roomKinds}
        RoomLookup={props.RoomLookup}
        PlayerProfile={props.PlayerProfile}
        Tickets={props.Tickets}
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
  PlayerProfile,
  Tickets,
}) {

  const [tab, setTab] = useState(initialTab || "chat");
  const [status, setStatus] = useState("open");
  const [scope, setScope] = useState("all");
  const [category, setCategory] = useState("");
  const [source, setSource] = useState("");
  const [keyword, setKeyword] = useState("");
  const [draftKey, setDraftKey] = useState("");
  const [pages, setPages] = useState([0]);
  const [activeTicket, setActiveTicket] = useState(null);
  const [dialog, setDialog] = useState(null);
  const [chatUnread, setChatUnread] = useState(0);

  const claimTask = useTask();

  // 同步外部导航参数（如从总览点击“待处理工单”直接落到工单队列页签）
  useEffect(() => {
    if (initialTab) setTab(initialTab);
  }, [initialTab]);

  // 顶部统计（工单计数 + 在线待回复未读）
  const caseStats = useLoad(CASE_PATH + "/stats");
  const overviewUnread = useLoad("workbench/overview");

  useEffect(() => {
    if (overviewUnread.data?.unreadChats != null) {
      setChatUnread(Number(overviewUnread.data.unreadChats) || 0);
    }
  }, [overviewUnread.data?.unreadChats]);

  const casesQuery =
    tab === "cases"
      ? query("cases", {
          state: status,
          scope,
          category: category || undefined,
          source: source || undefined,
          key: keyword || undefined,
          before: pages.at(-1),
          limit: CASE_PAGE_SIZE + 1,
        })
      : null;
  const state = useLoad(casesQuery);

  function reloadQueue() {
    state.reload();
    caseStats.reload();
    overviewUnread.reload();
    broadcastSupportChange();
  }

  function applyQuickPreset(preset) {
    setStatus(preset.state ?? "open");
    setScope(preset.scope ?? "all");
    setSource(preset.source ?? "");
    setCategory(preset.category ?? "");
    setKeyword("");
    setDraftKey("");
    setPages([0]);
  }

  function resetFilters() {
    setStatus("open");
    setScope("all");
    setCategory("");
    setSource("");
    setKeyword("");
    setDraftKey("");
    setPages([0]);
  }

  /** 从在线客服转单或历史投诉/反馈转单后，直接切到工单队列并弹出一体化处理台。 */
  function openCaseById(id) {
    setDialog(null);
    setTab("cases");
    setStatus("all");
    setScope("all");
    setCategory("");
    setSource("");
    setDraftKey(String(id));
    setKeyword(String(id));
    setPages([0]);
    setActiveTicket({ id });
    caseStats.reload();
    broadcastSupportChange();
  }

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

  const stats = caseStats.data || {
    open: 0,
    unclaimed: 0,
    mine: 0,
    playerOpen: 0,
    resolved: 0,
  };
  const hasFilter =
    status !== "open" ||
    scope !== "all" ||
    Boolean(category) ||
    Boolean(source) ||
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
          complaints: "历史投诉",
          feedback: "历史反馈",
        }}
        badges={{
          chat: chatUnread,
          cases: Number(stats.open) || 0,
        }}
        badgeTones={{
          chat: chatUnread > 0 ? "danger" : "muted",
          cases: Number(stats.unclaimed) > 0 ? "warn" : "muted",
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
          onOpenCase={openCaseById}
          onStatsChange={(s) => {
            if (s && s.unread != null) setChatUnread(Number(s.unread) || 0);
          }}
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
                key: "playerOpen",
                label: "玩家自助 / 转单",
                value: Number(stats.playerOpen) || 0,
                tone: Number(stats.playerOpen) > 0 ? "bad" : "muted",
                active: status === "open" && source === "player",
                onClick: () =>
                  applyQuickPreset({ state: "open", scope: "all", source: "player" }),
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
                  setKeyword(draftKey.trim());
                  setPages([0]);
                  state.reload();
                }}
              >
                <Field label="状态">
                  <select
                    value={status}
                    onChange={(e) => {
                      setStatus(e.target.value);
                      setPages([0]);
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
                    }}
                  >
                    {Object.entries(CASE_SOURCE_OPTIONS).map(([k, v]) => (
                      <option key={k} value={k}>
                        {v}
                      </option>
                    ))}
                  </select>
                </Field>

                <Field label="检索关键词">
                  <input
                    type="search"
                    value={draftKey}
                    onChange={(e) => setDraftKey(e.target.value)}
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

            {/* 精简高信息密度工单表 */}
            <Load state={state}>
              {(rows) => {
                const visible = rows.slice(0, CASE_PAGE_SIZE);
                return (
                  <>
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
                        id: (_, row) => (
                          <div className="case-id-cell">
                            <span className="case-id-num">#{row.id}</span>
                            <Badge tone={caseSourceTone(row.source_kind)}>
                              {CASE_SOURCE_NAMES[row.source_kind] || "后台登记"}
                            </Badge>
                          </div>
                        ),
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
                              {Number(row.player_unread) > 0 && (
                                <Badge tone="bad">
                                  未读 {row.player_unread}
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
                      change={(p) =>
                        setPages(
                          p < pages.length - 1
                            ? pages.slice(0, -1)
                            : [...pages, visible.at(-1).id],
                        )
                      }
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
          placeholder="玩家 UID 或记录编号"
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
          onClose={() => setActiveTicket(null)}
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

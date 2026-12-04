import React, { useState } from "react";
import { Action, Button, Field, Load, Message, Pager, Panel, Table, useLoad } from "./ui";
import { allowed, Report, Tabs } from "./controls";
import { query } from "./api";
import { OnlineChatDesk } from "./OnlineChatDesk";
import { CaseDialogs } from "./CaseDialogs";
import {
  CASE_CATEGORIES,
  CASE_PAGE_SIZE,
  CASE_PATH,
  CASE_SOURCE_NAMES,
  CASE_STATUS_NAMES,
} from "./supportConstants";

/**
 * 运营后台「客服与工单」总入口：
 * 集成四个业务页签（在线客服接待台 / 申诉与争议工单队列 / 历史投诉 / 历史反馈），
 * 具体弹窗交互已拆分至 CaseDialogs.jsx。
 */
export function CaseQueue({
  identity,
  RoomLookup,
  roomKinds,
  initialId,
  PlayerProfile,
  Tickets,
}) {
  // 若外部带入工单号 initialId（如从玩家档案跳转），直接定位到对应工单详情列表
  const [tab, setTab] = useState(initialId ? "cases" : "chat");
  const [status, setStatus] = useState(initialId ? "all" : "open");
  const [filter, setFilter] = useState(initialId ? { id: initialId } : {});
  const [draft, setDraft] = useState(initialId ? String(initialId) : "");
  const [by, setBy] = useState(initialId ? "id" : "uid");
  const [pages, setPages] = useState([0]);
  const [dialog, setDialog] = useState(null);
  const [notice, setNotice] = useState("");

  const state = useLoad(
    tab === "cases"
      ? query("cases", {
          state: status,
          ...filter,
          before: pages.at(-1),
          limit: CASE_PAGE_SIZE + 1,
        })
      : null,
  );
  const staff = useLoad(dialog?.mode === "assign" ? CASE_PATH + "/operators" : null);

  function open(mode, row) {
    setDialog({ mode, row });
  }
  function close() {
    setDialog(null);
  }
  function done(message) {
    close();
    setNotice(message);
    state.reload();
  }

  /** 从在线客服转单或历史投诉转单后，直接切换至工单队列并精确定位该工单号。 */
  function findCase(id) {
    close();
    setBy("id");
    setDraft(String(id));
    setStatus("all");
    setFilter({ id });
    setPages([0]);
    setTab("cases");
  }

  return (
    <>
      <Tabs
        items={{
          chat: "在线客服",
          cases: "申诉与争议工单",
          complaints: "历史投诉",
          feedback: "历史反馈",
        }}
        value={tab}
        onChange={setTab}
      />

      {tab === "chat" ? (
        <OnlineChatDesk
          identity={identity}
          roomKinds={roomKinds}
          caseCategories={CASE_CATEGORIES}
          PlayerProfile={PlayerProfile}
          RoomLookup={RoomLookup}
          Tickets={Tickets}
          onOpenCase={findCase}
        />
      ) : tab === "cases" ? (
        <Panel
          title="申诉与争议工单"
          hint="玩家在客户端自助提交的工单、在线客服转单和后台登记工单统一在此队列流转。「回复玩家」与「结单」将同步显示在玩家客户端。"
          action={
            <Button theme="solid" onClick={() => open("new")}>
              登记工单
            </Button>
          }
        >
          {/* 工单状态与玩家 UID / 工单号筛选条 */}
          <form
            role="search"
            aria-label="筛选工单"
            className="case-filter"
            onSubmit={(e) => {
              e.preventDefault();
              setFilter(draft ? { [by]: draft } : {});
              setPages([0]);
              state.reload();
            }}
          >
            <Field label="工单状态">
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
            <Field label="检索类型">
              <select value={by} onChange={(e) => setBy(e.target.value)}>
                <option value="uid">玩家 UID</option>
                <option value="id">工单号</option>
              </select>
            </Field>
            <Field label={by === "id" ? "工单号" : "玩家 UID"}>
              <input
                value={draft}
                onChange={(e) => setDraft(e.target.value)}
                inputMode="numeric"
                pattern="[1-9][0-9]{0,17}"
                maxLength="18"
                placeholder="输入编号"
              />
            </Field>
            <div className="op-actions">
              <Button htmlType="submit">查询</Button>
              <Action
                onClick={() => {
                  setDraft("");
                  setFilter({});
                  setPages([0]);
                  state.reload();
                }}
              >
                清除筛选
              </Action>
            </div>
          </form>

          {/* 工单数据表与游标分页 */}
          <Load state={state}>
            {(rows) => (
              <>
                <Table
                  rows={rows.slice(0, CASE_PAGE_SIZE).map((r) => ({
                    ...r,
                    statusLabel: CASE_STATUS_NAMES[r.state],
                    sourceLabel: CASE_SOURCE_NAMES[r.source_kind] || "后台登记",
                  }))}
                  columns={[
                    "id",
                    "uid",
                    "sourceLabel",
                    "category",
                    "statusLabel",
                    "title",
                    "description",
                    "assignee",
                    "room_code",
                    "created_at",
                  ]}
                  labels={{
                    id: "工单号",
                    sourceLabel: "来源",
                    title: "标题",
                    assignee: "负责人",
                    statusLabel: "状态",
                  }}
                  action={(r) => (
                    <div className="op-inline">
                      <Action onClick={() => open("history", r)}>处理记录</Action>
                      {allowed(identity, "rooms") && (r.room_code || r.uid) && (
                        <Action onClick={() => open("room", r)}>
                          {r.room_code ? "查看牌桌" : "按玩家查房"}
                        </Action>
                      )}
                      {r.state === "open" && (
                        <>
                          <Action onClick={() => open(r.assignee ? "assign" : "claim", r)}>
                            {r.assignee ? "转派" : "认领 / 指派"}
                          </Action>
                          <Action onClick={() => open("reply", r)}>回复玩家</Action>
                          <Action onClick={() => open("note", r)}>内部跟进</Action>
                          <Action onClick={() => open("resolve", r)}>结单</Action>
                        </>
                      )}
                    </div>
                  )}
                />
                <Pager
                  page={pages.length - 1}
                  more={rows.length > CASE_PAGE_SIZE}
                  change={(p) =>
                    setPages(
                      p < pages.length - 1
                        ? pages.slice(0, -1)
                        : [...pages, rows[CASE_PAGE_SIZE - 1].id],
                    )
                  }
                />
              </>
            )}
          </Load>
        </Panel>
      ) : (
        <Report
          key={tab}
          kind={tab}
          title={tab === "complaints" ? "历史投诉" : "历史反馈"}
          placeholder="玩家 UID 或记录编号"
          action={(row) => (
            <Action onClick={() => open("convert", row)}>转为或查看工单</Action>
          )}
        />
      )}

      <Message value={notice && { text: notice }} />

      <CaseDialogs
        dialog={dialog}
        tab={tab}
        identity={identity}
        roomKinds={roomKinds}
        RoomLookup={RoomLookup}
        staff={staff}
        onClose={close}
        onOpen={open}
        onDone={done}
        onCreated={() => {
          setFilter({});
          setDraft("");
          setStatus("open");
          setPages([0]);
          done("已登记工单。");
        }}
        onConverted={(r) => {
          setNotice("已定位工单 " + r.id + "。");
          findCase(r.id);
        }}
      />
    </>
  );
}

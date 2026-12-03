import React, { useState } from "react";
import {
  Action,
  Button,
  Field,
  Load,
  Message,
  Pager,
  Panel,
  Table,
  useLoad,
} from "./ui";
import {
  allowed,
  Dialog,
  Form,
  noteField,
  Report,
  Tabs,
  uidField,
} from "./controls";
import { query, request } from "./api";

const followPath = "workbench/cases";
const pageSize = 50;
const statusNames = { open: "待处理", resolved: "已结单", all: "全部状态" };

function TicketHistory({ ticket }) {
  const [pages, setPages] = useState([0]);
  const state = useLoad(
    query(followPath + "/" + ticket.id + "/history", { before: pages.at(-1) }),
  );
  return (
    <Load state={state}>
      {(rows) => (
        <>
          <p>
            {statusNames[ticket.state]} · {ticket.assignee || "未分配负责人"}
          </p>
          {ticket.source_id && (
            <p>
              {({ complaints: "历史投诉", feedback: "历史反馈", order: "充值订单" })[ticket.source_kind] || "原记录"} #
              {ticket.source_id}
            </p>
          )}
          <p>{ticket.description}</p>
          <Table
            rows={rows.slice(0, pageSize)}
            columns={["action", "operator_name", "detail", "created_at"]}
            labels={{ action: "处理动作", detail: "记录" }}
          />
          <Pager
            page={pages.length - 1}
            more={rows.length > pageSize}
            change={(p) =>
              setPages(
                p < pages.length - 1
                  ? pages.slice(0, -1)
                  : [...pages, rows[pageSize - 1].id],
              )
            }
          />
        </>
      )}
    </Load>
  );
}

export function CaseQueue({ identity, RoomLookup, roomKinds, initialId }) {
  const [tab, setTab] = useState("cases"),
    [status, setStatus] = useState(initialId ? "all" : "open");
  const [filter, setFilter] = useState(initialId ? { id: initialId } : {}),
    [draft, setDraft] = useState(initialId ? String(initialId) : ""),
    [by, setBy] = useState(initialId ? "id" : "uid");
  const [pages, setPages] = useState([0]),
    [dialog, setDialog] = useState(null),
    [notice, setNotice] = useState("");
  const state = useLoad(
    tab === "cases"
      ? query("cases", {
          state: status,
          ...filter,
          before: pages.at(-1),
          limit: pageSize + 1,
        })
      : null,
  );
  const staff = useLoad(
    dialog?.mode === "assign" ? followPath + "/operators" : null,
  );
  const selected = dialog?.row;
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
  function findCase(id) {
    close();
    setBy("id");
    setDraft(String(id));
    setStatus("all");
    setFilter({ id });
    setPages([0]);
    setTab("cases");
  }
  const ticketFields = [
    uidField,
    { name: "roomKind", label: "关联牌桌类型", options: roomKinds },
    {
      name: "room",
      label: "牌桌编号",
      optional: true,
      inputMode: "numeric",
      pattern: "[0-9]{1,18}",
    },
    {
      name: "category",
      label: "工单类别",
      options: {
        账号申诉: "账号申诉",
        结算争议: "结算争议",
        充值问题: "充值问题",
      },
    },
    { ...noteField("description", "情况说明"), maxLength: 500 },
  ];
  return (
    <>
      <Tabs
        items={{ cases: "工单", complaints: "历史投诉", feedback: "历史反馈" }}
        value={tab}
        onChange={setTab}
      />
      {tab === "cases" ? (
        <Panel
          title="申诉与争议工单"
          action={
            <Button theme="solid" onClick={() => open("new")}>
              登记工单
            </Button>
          }
        >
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
                {Object.entries(statusNames).map(([k, v]) => (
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
          <Load state={state}>
            {(rows) => (
              <>
                <Table
                  rows={rows
                    .slice(0, pageSize)
                    .map((r) => ({ ...r, statusLabel: statusNames[r.state] }))}
                  columns={[
                    "id",
                    "uid",
                    "category",
                    "statusLabel",
                    "description",
                    "assignee",
                    "room_code",
                    "created_at",
                  ]}
                  labels={{
                    id: "工单号",
                    assignee: "负责人",
                    statusLabel: "状态",
                  }}
                  action={(r) => (
                    <div className="op-inline">
                      <Action onClick={() => open("history", r)}>
                        处理记录
                      </Action>
                      {allowed(identity, "rooms") && (r.room_code || r.uid) && (
                        <Action onClick={() => open("room", r)}>
                          {r.room_code ? "查看牌桌" : "按玩家查房"}
                        </Action>
                      )}
                      {r.state === "open" && (
                        <>
                          <Action
                            onClick={() =>
                              open(r.assignee ? "assign" : "claim", r)
                            }
                          >
                            {r.assignee ? "转派" : "认领 / 指派"}
                          </Action>
                          <Action onClick={() => open("note", r)}>跟进</Action>
                          <Action onClick={() => open("resolve", r)}>
                            结单
                          </Action>
                        </>
                      )}
                    </div>
                  )}
                />
                <Pager
                  page={pages.length - 1}
                  more={rows.length > pageSize}
                  change={(p) =>
                    setPages(
                      p < pages.length - 1
                        ? pages.slice(0, -1)
                        : [...pages, rows[pageSize - 1].id],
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
      {dialog?.mode === "new" && (
        <Dialog title="登记新工单" onClose={close}>
          <Form
            fields={ticketFields}
            submit="登记"
            close={close}
            onSave={(d) => request("cases", { ...d, room: d.room || null })}
            onDone={() => {
              setFilter({});
              setDraft("");
              setStatus("open");
              setPages([0]);
              done("已登记工单。");
            }}
          />
        </Dialog>
      )}
      {dialog?.mode === "convert" && (
        <Dialog title={"转为工单 · 原记录 " + selected.id} onClose={close}>
          <p>{selected.advice || selected.content || "原记录没有正文。"}</p>
          <Form
            fields={[]}
            submit="转为或查看工单"
            close={close}
            onSave={() =>
              request(followPath + "/from-source", {
                kind: tab,
                id: selected.id,
              })
            }
            onDone={(r) => {
              setNotice("已定位工单 " + r.id + "。");
              findCase(r.id);
            }}
          />
        </Dialog>
      )}
      {dialog?.mode === "history" && (
        <Dialog wide title={"工单 " + selected.id + " · 处理记录"} onClose={close}>
          <TicketHistory ticket={selected} />
        </Dialog>
      )}
      {dialog?.mode === "claim" && (
        <Dialog title={"认领工单 " + selected.id} onClose={close}>
          <Form
            fields={[]}
            submit="我来处理"
            close={close}
            onSave={() =>
              request(followPath + "/" + selected.id + "/assignment", {
                previous: null,
                next: identity.username,
              })
            }
            onDone={() => done("已认领工单。")}
          >
            <Action onClick={() => open("assign", selected)}>
              指派其他客服
            </Action>
          </Form>
        </Dialog>
      )}
      {dialog?.mode === "assign" && (
        <Dialog title={"指派工单 " + selected.id} onClose={close}>
          <Load state={staff}>
            {(names) => (
              <Form
                fields={[
                  {
                    name: "next",
                    label: "新负责人",
                    options: Object.fromEntries(names.map((n) => [n, n])),
                  },
                ]}
                initial={{ next: selected.assignee }}
                submit="确认指派"
                close={close}
                onSave={(d) =>
                  request(followPath + "/" + selected.id + "/assignment", {
                    previous: selected.assignee ?? null,
                    next: d.next,
                  })
                }
                onDone={() => done("工单负责人已保存。")}
              />
            )}
          </Load>
        </Dialog>
      )}
      {(dialog?.mode === "note" || dialog?.mode === "resolve") && (
        <Dialog
          title={
            "工单 " +
            selected.id +
            (dialog.mode === "note" ? " · 添加跟进" : " · 结单")
          }
          onClose={close}
        >
          <Form
            fields={[
              {
                ...noteField(
                  "text",
                  dialog.mode === "note" ? "跟进说明" : "处理结论",
                ),
                maxLength: 500,
              },
            ]}
            close={close}
            submit={dialog.mode === "note" ? "保存记录" : "确认结单"}
            onSave={(d) =>
              dialog.mode === "note"
                ? request(followPath + "/" + selected.id + "/notes", d)
                : request("cases/" + selected.id + "/resolve", {
                    resolution: d.text,
                  })
            }
            onDone={() => done("处理记录已保存。")}
          />
        </Dialog>
      )}
      {dialog?.mode === "room" && (
        <Dialog wide title={"工单 " + selected.id + " · 牌桌复核"} onClose={close}>
          <RoomLookup
            initial={
              selected.room_code
                ? { code: String(selected.room_code), kind: selected.room_kind }
                : null
            }
            uid={selected.uid}
          />
        </Dialog>
      )}
    </>
  );
}

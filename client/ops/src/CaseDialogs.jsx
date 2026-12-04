import React, { useState } from "react";
import { Action, Load, Pager, Table, useLoad } from "./ui";
import { Dialog, Form, noteField, uidField } from "./controls";
import { query, request } from "./api";
import {
  CASE_CATEGORIES,
  CASE_PAGE_SIZE,
  CASE_PATH,
  CASE_SOURCE_NAMES,
  CASE_STATUS_NAMES,
} from "./supportConstants";

/**
 * 工单详情与流转记录视图：
 * 展示状态、负责人、来源、联系方式、原始问题描述，以及分页的处理动作时间线（区分玩家可见与内部记录）。
 */
export function TicketHistory({ ticket }) {
  const [pages, setPages] = useState([0]);
  const state = useLoad(
    query(CASE_PATH + "/" + ticket.id + "/history", { before: pages.at(-1) }),
  );
  return (
    <Load state={state}>
      {(rows) => (
        <>
          <div className="cs-case-meta">
            <span>
              <strong>状态：</strong>
              {CASE_STATUS_NAMES[ticket.state] || ticket.state}
            </span>
            <span>
              <strong>负责人：</strong>
              {ticket.assignee || "未分配"}
            </span>
            <span>
              <strong>来源：</strong>
              {CASE_SOURCE_NAMES[ticket.source_kind] || "后台登记"}
              {ticket.source_id ? " #" + ticket.source_id : ""}
            </span>
            {ticket.contact && (
              <span>
                <strong>联系方式：</strong>
                {ticket.contact}
              </span>
            )}
          </div>
          {ticket.title && (
            <p className="op-subhead" style={{ marginTop: 0 }}>
              {ticket.title}
            </p>
          )}
          <div className="cs-case-desc">{ticket.description}</div>
          <Table
            rows={rows.slice(0, CASE_PAGE_SIZE).map((r) => ({
              ...r,
              visibilityLabel:
                r.visible_to_player === true || Number(r.visible_to_player) === 1
                  ? "玩家可见"
                  : "内部记录",
            }))}
            columns={["action", "operator_name", "visibilityLabel", "detail", "created_at"]}
            labels={{ action: "处理动作", detail: "记录", visibilityLabel: "可见范围" }}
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
  );
}

/** 回复玩家 / 内部跟进 / 结单三种单文本弹窗的配置表。 */
const TEXT_DIALOG_META = {
  reply: {
    titleSuffix: " · 回复玩家",
    note: "此回复将直接显示在玩家客户端「我的工单」内，并推送未读红点提醒。",
    fieldLabel: "回复内容（玩家可见）",
    submit: "发送回复",
    doneMessage: "已向玩家发送工单回复。",
  },
  note: {
    titleSuffix: " · 内部跟进",
    note: "内部跟进仅对后台运营与客服可见，不会展示给玩家。",
    fieldLabel: "内部跟进说明",
    submit: "保存记录",
    doneMessage: "处理记录已保存。",
  },
  resolve: {
    titleSuffix: " · 结单",
    note: "处理结论将同步展示给玩家并关闭该工单。",
    fieldLabel: "处理结论（玩家可见）",
    submit: "确认结单",
    doneMessage: "处理记录已保存。",
  },
};

/**
 * 工单队列弹窗集合：
 * 集中承载登记新工单、历史投诉/反馈转单、处理记录、认领/指派、回复玩家/内部跟进/结单以及牌桌复核弹窗。
 */
export function CaseDialogs({
  dialog,
  tab,
  identity,
  roomKinds,
  RoomLookup,
  staff,
  onClose,
  onOpen,
  onDone,
  onCreated,
  onConverted,
}) {
  if (!dialog) return null;
  const selected = dialog.row;

  const ticketFields = [
    uidField,
    { name: "category", label: "工单类别", options: CASE_CATEGORIES },
    {
      name: "title",
      label: "工单标题",
      optional: true,
      maxLength: 100,
      placeholder: "简述问题（选填）",
    },
    {
      name: "contact",
      label: "玩家联系方式",
      optional: true,
      maxLength: 64,
      placeholder: "微信或手机号（选填）",
    },
    { name: "roomKind", label: "关联牌桌类型", options: roomKinds },
    {
      name: "room",
      label: "牌桌编号",
      optional: true,
      inputMode: "numeric",
      pattern: "[0-9]{1,18}",
    },
    { ...noteField("description", "情况说明"), maxLength: 1000 },
  ];

  if (dialog.mode === "new") {
    return (
      <Dialog title="登记新工单" onClose={onClose}>
        <Form
          fields={ticketFields}
          submit="登记"
          close={onClose}
          onSave={(d) => request("cases", { ...d, room: d.room || null })}
          onDone={onCreated}
        />
      </Dialog>
    );
  }

  if (dialog.mode === "convert") {
    return (
      <Dialog title={"转为工单 · 原记录 " + selected.id} onClose={onClose}>
        <p>{selected.advice || selected.content || "原记录没有正文。"}</p>
        <Form
          fields={[]}
          submit="转为或查看工单"
          close={onClose}
          onSave={() =>
            request(CASE_PATH + "/from-source", {
              kind: tab,
              id: selected.id,
            })
          }
          onDone={onConverted}
        />
      </Dialog>
    );
  }

  if (dialog.mode === "history") {
    return (
      <Dialog wide title={"工单 " + selected.id + " · 处理记录"} onClose={onClose}>
        <TicketHistory ticket={selected} />
      </Dialog>
    );
  }

  if (dialog.mode === "claim") {
    return (
      <Dialog title={"认领工单 " + selected.id} onClose={onClose}>
        <Form
          fields={[]}
          submit="我来处理"
          close={onClose}
          onSave={() =>
            request(CASE_PATH + "/" + selected.id + "/assignment", {
              previous: null,
              next: identity.username,
            })
          }
          onDone={() => onDone("已认领工单。")}
        >
          <Action onClick={() => onOpen("assign", selected)}>指派其他客服</Action>
        </Form>
      </Dialog>
    );
  }

  if (dialog.mode === "assign") {
    return (
      <Dialog title={"指派工单 " + selected.id} onClose={onClose}>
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
              close={onClose}
              onSave={(d) =>
                request(CASE_PATH + "/" + selected.id + "/assignment", {
                  previous: selected.assignee ?? null,
                  next: d.next,
                })
              }
              onDone={() => onDone("工单负责人已保存。")}
            />
          )}
        </Load>
      </Dialog>
    );
  }

  const textMeta = TEXT_DIALOG_META[dialog.mode];
  if (textMeta) {
    return (
      <Dialog
        title={"工单 " + selected.id + textMeta.titleSuffix}
        note={textMeta.note}
        onClose={onClose}
      >
        <Form
          fields={[{ ...noteField("text", textMeta.fieldLabel), maxLength: 500 }]}
          close={onClose}
          submit={textMeta.submit}
          onSave={(d) =>
            dialog.mode === "reply"
              ? request(CASE_PATH + "/" + selected.id + "/reply", d)
              : dialog.mode === "note"
                ? request(CASE_PATH + "/" + selected.id + "/notes", d)
                : request("cases/" + selected.id + "/resolve", {
                    resolution: d.text,
                  })
          }
          onDone={() => onDone(textMeta.doneMessage)}
        />
      </Dialog>
    );
  }

  if (dialog.mode === "room") {
    return (
      <Dialog wide title={"工单 " + selected.id + " · 牌桌复核"} onClose={onClose}>
        <RoomLookup
          initial={
            selected.room_code
              ? { code: String(selected.room_code), kind: selected.room_kind }
              : null
          }
          uid={selected.uid}
        />
      </Dialog>
    );
  }

  return null;
}

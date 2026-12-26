import React from "react";
import { Dialog, Form, noteField, uidField } from "./controls";
import { request } from "./api";
import { CASE_CATEGORIES, CASE_PATH } from "./supportConstants";

/**
 * 工单队列辅助弹窗集合：
 * 承载「登记新工单」「历史投诉/反馈一键转工单」「玩家服务档案」及「牌桌复核」弹窗；
 * 单条工单的详查、回复、跟进、指派与结单已整合进 CaseDetailWorkbench.jsx。
 */
export function CaseDialogs({
  dialog,
  tab,
  identity,
  roomKinds,
  RoomLookup,
  PlayerProfile,
  Tickets,
  ClubOverview,
  navigate,
  onClose,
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
      placeholder: "简述核心问题（选填）",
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
      placeholder: "8 位房号或牛牛邀请码",
    },
    { ...noteField("description", "情况说明"), maxLength: 1000 },
  ];

  if (dialog.mode === "new") {
    return (
      <Dialog
        title="登记新工单"
        note="后台登记工单后可随时在详情台回复玩家（推送客户端红点）或记录内部跟进。"
        onClose={onClose}
      >
        <Form
          fields={ticketFields}
          submit="确认登记"
          close={onClose}
          onSave={(d) => request("cases", { ...d, room: d.room || null })}
          onDone={onCreated}
        />
      </Dialog>
    );
  }

  if (dialog.mode === "convert") {
    return (
      <Dialog
        title={"转为工单 · 原记录 #" + selected.id}
        note="同一条投诉或反馈只会生成一张工单，重复点击将直接定位既有工单。"
        onClose={onClose}
      >
        <div className="cs-case-desc">
          {selected.advice || selected.content || "原记录没有正文。"}
        </div>
        <Form
          fields={[]}
          submit="转为或打开工单"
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

  if (dialog.mode === "profile" && PlayerProfile && dialog.uid) {
    return (
      <Dialog
        wide
        title={"玩家服务档案 · UID " + dialog.uid}
        onClose={onClose}
      >
        <PlayerProfile
          uid={dialog.uid}
          identity={identity}
          RoomLookup={RoomLookup}
          Tickets={Tickets}
          ClubOverview={ClubOverview}
          navigate={navigate}
        />
      </Dialog>
    );
  }

  if (dialog.mode === "room" && RoomLookup && selected) {
    return (
      <Dialog
        wide
        title={"工单 #" + selected.id + " · 牌桌复核"}
        onClose={onClose}
      >
        <RoomLookup
          identity={identity}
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

import React, { useEffect, useState } from "react";
import { Action, Badge, CopyButton, Load, Primary, Table, useLoad } from "./ui";
import { allowed, Dialog, Form, noteField, Tabs } from "./controls";
import { request } from "./api";
import { notify } from "./feedback";
import { phases } from "./FriendRoomReview";
import { broadcastSupportChange, CASE_CATEGORIES } from "./supportConstants";
import PlayerRelationGraph from "./PlayerRelationGraph";

const profileClubRoles = {
  0: "会长",
  1: "管理员",
  2: "合伙人",
  3: "普通成员",
  4: "原会长",
  5: "原管理员",
};

const sections = {
  orders: ["充值订单", ["orderid", "order_no", "price", "display_price", "ordersstatus", "card_receipt", "create_at"]],
  issued: ["房卡派发", ["request_id", "cards", "balance_after", "reason", "operator_name", "created_at"]],
  gifts: ["资产互赠", ["id", "gift_kind", "user_id", "to_user_id", "roomcard_num", "remark", "create_time"]],
  chips: ["筹码购买", ["request_id", "wanted", "accepted_text", "money_after", "chips_after", "rebate_owner", "rebate_gold"]],
  chipRedemptions: ["筹码兑回", ["request_id", "wanted", "redeemed_chips", "gold_credited", "accepted_text", "chips_after", "money_after", "created_at"]],
  vaultRecords: ["保险柜流水", ["id", "type_label", "gold_count", "create_time"]],
  welfareRecords: ["任务与福利", ["id", "welfare_kind", "card_cound", "gold_count_display", "create_time"]],
  redemptions: ["积分兑换", ["id", "goods_name", "exchange_code", "delivery_state", "fulfilled_by", "time", "fulfilled_at"]],
  tickets: ["客服工单", ["id", "category", "title", "state", "assignee", "staff_unread", "created_at"]],
  clubs: ["俱乐部", ["group_id", "show_group_id", "group_name", "player_type", "create_time"]],
  rooms: ["近期好友桌", ["code", "level", "phase", "lastActivityUtc"]],
  douniuRounds: ["近期牛牛对局", ["activity_id", "invite_code", "group_id", "round_index", "player_score", "status", "played_at"]],
  douniuSideBets: ["牛牛外围坐庄", ["activity_id", "round_id", "dealer_delta", "created_at"]],
  hundredRecords: ["近期百人场", ["tid", "level", "area_label", "chips", "round_id", "settled_at"]],
};
const assetColumns = [
  "card_count",
  "gold",
  "vault_gold",
  "chips",
  "points",
  "claimable_income",
  "total_income",
  "yaoqing_roomcards",
];
const assetLabels = {
  card_count: "房卡余额",
  gold: "金币余额（原钻石）",
  vault_gold: "保险柜存款",
  chips: "游戏筹码",
  points: "商城积分",
  claimable_income: "可领收益",
  total_income: "累计收益",
  yaoqing_roomcards: "推荐房卡",
};
const redemptionStatus = { 0: "待发放", 1: "已发放", 2: "已确认" };
const labels = {
  assignee: "经办人",
  card_receipt: "房卡到账凭据",
  display_price: "展示金额",
  to_user_id: "接收方 UID",
  lastActivityUtc: "最近活动时间",
  gift_kind: "资产类型",
  remark: "备注",
  accepted_text: "执行结果",
  goods_name: "兑换商品",
  exchange_code: "兑换码",
  delivery_state: "履约状态",
  fulfilled_by: "核销经办人",
  fulfilled_at: "发放时间",
  welfare_kind: "福利来源",
  card_cound: "获赠房卡",
  gold_count_display: "获赠金币",
  dealer_delta: "外围庄家净盈亏",
};

export function PlayerProfile({
  uid,
  identity,
  RoomLookup,
  Tickets,
  ClubOverview = null,
  navigate = null,
}) {
  const base = "workbench/players/" + uid;
  const state = useLoad(base + "/profile");
  const [selected, setSelected] = useState(null),
    [dialog, setDialog] = useState(null),
    [credReceipt, setCredReceipt] = useState(null);
  useEffect(() => {
    setSelected(null);
    setDialog(null);
    setCredReceipt(null);
  }, [uid]);
  const canManageAccount =
    allowed(identity, "players") || allowed(identity, "settings");
  function close() {
    setDialog(null);
    state.reload();
  }
  return (
    <>
      <Load state={state}>
        {(data) => {
          const canRelations = allowed(identity, "players") || allowed(identity, "ledger");
          const canViewRooms = allowed(identity, "rooms") && Boolean(RoomLookup);
          const tabs = {
            ...Object.fromEntries(
              Object.entries(sections)
                .filter(([key]) => key in data)
                .map(([k, [title]]) => [k, title]),
            ),
            ...(canRelations ? { relations: "关联图谱" } : {}),
          };
          const tab = selected && selected in tabs ? selected : Object.keys(tabs)[0];
          const player = data.player || {};
          const hold = data.chipHold || { held: false, summary: "" };
          function actions(row) {
            if (tab === "tickets" && Tickets)
              return (
                <Action onClick={() => setDialog({ ticket: row.id })}>
                  查看工单
                </Action>
              );
            if (tab === "orders" && allowed(identity, "tickets"))
              return (
                <Action onClick={() => setDialog({ order: row })}>
                  登记 / 查看核查工单
                </Action>
              );
            if (tab === "rooms" && canViewRooms)
              return (
                <Action
                  onClick={() =>
                    setDialog({ room: { kind: "friend", code: String(row.code), label: "好友桌 " + row.code } })
                  }
                >
                  复核牌桌
                </Action>
              );
            if ((tab === "douniuRounds" || tab === "douniuSideBets") && canViewRooms)
              return (
                <Action
                  onClick={() =>
                    setDialog({
                      room: {
                        kind: "activity",
                        code: String(row.activity_id),
                        label: "牛牛活动 " + row.activity_id,
                      },
                    })
                  }
                >
                  复核局单
                </Action>
              );
            if (tab === "hundredRecords" && canViewRooms)
              return (
                <Action
                  onClick={() =>
                    setDialog({
                      room: {
                        kind: "hundred",
                        code: String(row.tid),
                        label: "百人场桌 " + row.tid,
                      },
                    })
                  }
                >
                  复核牌桌
                </Action>
              );
            if (tab === "clubs" && ClubOverview && allowed(identity, "clubs"))
              return (
                <Action onClick={() => setDialog({ club: row.group_id })}>
                  俱乐部详情
                </Action>
              );
            return null;
          }
          const records = (data[tab] || []).map((row) => {
            if (tab === "tickets")
              return {
                ...row,
                state: { open: "待处理", resolved: "已结单" }[row.state] ?? row.state,
              };
            if (tab === "rooms") {
              const dt = new Date(row.lastActivityUtc);
              return {
                ...row,
                phase: phases[row.phase] ?? row.phase,
                lastActivityUtc: Number.isFinite(dt.getTime())
                  ? dt.toLocaleString("zh-CN", { timeZone: "Asia/Shanghai", hour12: false })
                  : row.lastActivityUtc || "—",
              };
            }
            if (tab === "gifts")
              return {
                ...row,
                gift_kind: Number(row.type) === 1 ? "金币(钻石)" : "房卡",
              };
            if (tab === "chips" || tab === "chipRedemptions")
              return {
                ...row,
                accepted_text:
                  row.accepted === true || Number(row.accepted) === 1
                    ? "已到账"
                    : "未执行",
              };
            if (tab === "redemptions")
              return {
                ...row,
                delivery_state: redemptionStatus[row.status] ?? "待核实",
              };
            if (tab === "welfareRecords")
              return {
                ...row,
                gold_count_display: row.gold_cound ?? 0,
              };
            if (tab === "clubs") {
              const roleCode =
                row.player_type == null ? 3 : Number(row.player_type);
              return {
                ...row,
                player_type:
                  profileClubRoles[roleCode] ?? row.player_type ?? "普通成员",
              };
            }
            return row;
          });
          const canViewTickets = allowed(identity, "tickets") && Boolean(Tickets);
          const hasAction =
            (tab === "rooms" && canViewRooms) ||
            ((tab === "douniuRounds" || tab === "douniuSideBets") && canViewRooms) ||
            (tab === "hundredRecords" && canViewRooms) ||
            (tab === "clubs" && ClubOverview && allowed(identity, "clubs")) ||
            (tab === "tickets" && canViewTickets) ||
            (tab === "orders" && allowed(identity, "tickets"));
          function exportProfileSnapshot() {
            const blob = new Blob([JSON.stringify(data, null, 2)], {
              type: "application/json;charset=utf-8",
            });
            const url = URL.createObjectURL(blob);
            const link = document.createElement("a");
            link.href = url;
            link.download = `player-profile-${uid}.json`;
            document.body.appendChild(link);
            link.click();
            link.remove();
            setTimeout(() => URL.revokeObjectURL(url), 1000);
            notify("已导出玩家 " + uid + " 的当前岗位档案快照。");
          }
          return (
            <div className="op-stack">
              <Table
                title="玩家账号"
                rows={[
                  {
                    ...player,
                    state:
                      { 0: "已封禁", 1: "正常" }[String(player.state)] ??
                      player.state,
                  },
                ]}
                columns={[
                  "userid",
                  "username",
                  "phone_bound",
                  "wechat_bound",
                  "nick_name",
                  "agent_id",
                  "state",
                  "create_date",
                  "last_login",
                ]}
                renderers={{
                  userid: (val) => (
                    <span className="op-inline">
                      <span className="record-value">{val ?? "—"}</span>
                      {val != null && (
                        <CopyButton text={String(val)} compact label="复制玩家 UID" />
                      )}
                    </span>
                  ),
                }}
              />
              <div className="op-inline">
                {canManageAccount && (
                  <>
                    {!player.username ? (
                      <Action onClick={() => setDialog({ mode: "initUsername", player })}>
                        初始化用户名
                      </Action>
                    ) : (
                      <Action onClick={() => setDialog({ mode: "resetCred", player })}>
                        重置密码/恢复码
                      </Action>
                    )}
                    {player.wechat_bound === "已绑定" && (
                      <Action onClick={() => setDialog({ mode: "unbindWechat", player })}>
                        解绑微信
                      </Action>
                    )}
                    <Action onClick={() => setDialog({ mode: "kick", player })}>
                      强制下线
                    </Action>
                    <Action onClick={() => setDialog({ mode: "banState", player })}>
                      {String(player.state) === "0" ? "解除封禁" : "封禁账号"}
                    </Action>
                  </>
                )}
                {allowed(identity, "tickets") && (
                  <Action onClick={() => setDialog({ mode: "openCase", player })}>
                    登记客服工单
                  </Action>
                )}
                {allowed(identity, "audit") && navigate && (
                  <Action
                    onClick={() =>
                      navigate("audit", { reference: String(uid) })
                    }
                  >
                    操作审计
                  </Action>
                )}
                <Action onClick={exportProfileSnapshot}>
                  导出档案快照 (JSON)
                </Action>
              </div>
              {data.assets && (
                <>
                  <div className="split-line">
                    <h3 className="op-subhead">玩家资产余额</h3>
                    <Badge tone={hold.held ? "warn" : "good"}>
                      筹码状态：{hold.summary || "正常"}
                    </Badge>
                  </div>
                  <div className="asset-grid" aria-label="玩家资产余额">
                    {assetColumns.map((key) => (
                      <div className="asset-card" key={key}>
                        <span>{assetLabels[key]}</span>
                        <strong>
                          {Number(data.assets[key] ?? 0).toLocaleString("zh-CN")}
                        </strong>
                      </div>
                    ))}
                  </div>
                </>
              )}
              {tab && (
                <>
                  <Tabs
                    label="玩家服务记录"
                    items={tabs}
                    value={tab}
                    onChange={setSelected}
                  />
                  {tab === "relations" ? (
                    <PlayerRelationGraph
                      initialUid={uid}
                      embedded
                      identity={identity}
                      navigate={navigate}
                      PlayerProfileComponent={PlayerProfile}
                      RoomLookup={RoomLookup}
                      Tickets={Tickets}
                      ClubOverview={ClubOverview}
                    />
                  ) : (
                    <>
                      <p className="op-note">
                        {tab === "rooms"
                          ? "最近 30 天内活动的好友桌，最多 20 桌。"
                          : "显示最近 20 条记录。"}
                        {tab === "orders" && " 以与原订单关联的流水核实房卡到账。"}
                        {tab === "gifts" && " 包含玩家间房卡转赠与金币（原钻石）转赠记录。"}
                        {tab === "chipRedemptions" && " 玩家在大厅或筹码窗口将筹码 1:1 兑回金币的幂等流水。"}
                      </p>
                      <Table
                        title={tabs[tab]}
                        rows={records}
                        columns={sections[tab][1]}
                        labels={{
                          ...labels,
                          ...(tab === "tickets" ? { state: "工单状态", title: "工单标题" } : {}),
                          ...(tab === "gifts"
                            ? { user_id: "赠送方 UID", roomcard_num: "赠送数量" }
                            : {}),
                        }}
                        action={hasAction ? actions : undefined}
                      />
                    </>
                  )}
                </>
              )}
            </div>
          );
        }}
      </Load>
      {dialog?.order && (
        <Dialog
          title={"登记 / 查看核查工单 · " + dialog.order.orderid}
          note={"商户单号 " + (dialog.order.order_no || "未记录")}
          onClose={close}
        >
          <Form
            submit="登记 / 查看工单"
            close={close}
            onSave={() =>
              request(base + "/orders/" + dialog.order.orderid + "/case", {})
            }
            onDone={(r) => {
              broadcastSupportChange();
              setDialog({ ticket: r.id });
            }}
          />
        </Dialog>
      )}
      {dialog?.ticket && Tickets && (
        <Dialog
          size="xl"
          title={"工单 #" + dialog.ticket + " · 处理台"}
          onClose={close}
        >
          <Tickets
            identity={identity}
            initialId={dialog.ticket}
            navigate={navigate}
          />
        </Dialog>
      )}
      {dialog?.club && ClubOverview && (
        <Dialog
          wide
          title={"俱乐部 #" + dialog.club + " · 治理与账务详情"}
          onClose={close}
        >
          <ClubOverview
            groupId={dialog.club}
            identity={identity}
            RoomLookup={RoomLookup}
            PlayerProfile={PlayerProfile}
            Tickets={Tickets}
            navigate={navigate}
          />
        </Dialog>
      )}
      {dialog?.room && RoomLookup && (
        <Dialog wide title={dialog.room.label} onClose={close}>
          <RoomLookup
            identity={identity}
            initial={{ kind: dialog.room.kind, code: dialog.room.code }}
          />
        </Dialog>
      )}
      {dialog?.mode === "openCase" && (
        <Dialog
          title={"登记玩家工单 · UID " + uid}
          note="提交后可在「客服工单」页签或工单中心继续跟进并推送客户端回复。"
          onClose={() => setDialog(null)}
        >
          <Form
            fields={[
              { name: "category", label: "工单类别", options: CASE_CATEGORIES },
              { name: "title", label: "工单标题", maxLength: 100 },
              {
                name: "contact",
                label: "玩家联系方式（选填）",
                optional: true,
                maxLength: 64,
              },
              {
                ...noteField("description", "情况说明"),
                maxLength: 1000,
              },
            ]}
            close={() => setDialog(null)}
            submit="提交工单"
            onSave={(d) =>
              request("cases", {
                uid: Number(uid),
                category: d.category,
                title: d.title,
                contact: d.contact || "",
                description: d.description,
              })
            }
            onDone={() => {
              setDialog(null);
              setSelected("tickets");
              state.reload();
              window.dispatchEvent(new Event("joker:support-updated"));
              notify("已为玩家 " + uid + " 登记新工单。");
            }}
          />
        </Dialog>
      )}
      {dialog?.mode === "initUsername" && (
        <Dialog
          title={"初始化玩家用户名 · " + uid}
          note="留空用户名或密码时由系统自动生成。"
          onClose={() => setDialog(null)}
        >
          <Form
            fields={[
              {
                name: "username",
                label: "指定用户名（留空自动生成）",
                optional: true,
                pattern: "[A-Za-z][A-Za-z0-9_]{2,19}",
                maxLength: 20,
                placeholder: "如 qy" + uid,
              },
              {
                name: "password",
                label: "初始密码（留空自动生成 10 位密码）",
                type: "password",
                optional: true,
                pattern: ".{8,64}",
                maxLength: 64,
              },
              noteField("reason", "初始化原因"),
            ]}
            close={() => setDialog(null)}
            submit="确认初始化"
            onSave={(d) =>
              request("players/" + uid + "/init-username", {
                username: d.username || "",
                password: d.password || "",
                reason: d.reason,
              })
            }
            onDone={(receipt) => {
              setDialog(null);
              setCredReceipt(receipt);
              state.reload();
              notify("已为玩家 " + uid + " 初始化用户名 " + receipt.username + "。");
            }}
          />
        </Dialog>
      )}
      {dialog?.mode === "resetCred" && (
        <Dialog
          title={"重置密码与恢复码 · " + uid}
          note={"用户名：" + (dialog.player?.username || "") + "。重置后旧登录态失效，并换发新恢复码。"}
          onClose={() => setDialog(null)}
        >
          <Form
            fields={[
              {
                name: "password",
                label: "新密码（留空自动生成 10 位临时密码）",
                type: "password",
                optional: true,
                pattern: ".{8,64}",
                maxLength: 64,
              },
              noteField("reason", "申诉重置原因"),
            ]}
            close={() => setDialog(null)}
            submit="确认重置"
            confirmTitle="重置玩家登录凭据"
            confirmDanger
            confirmText={"确认重置玩家 " + uid + " 的登录密码并轮换一次性恢复码？"}
            onSave={(d) =>
              request("players/" + uid + "/reset-credentials", {
                password: d.password || "",
                reason: d.reason,
              })
            }
            onDone={(receipt) => {
              setDialog(null);
              setCredReceipt(receipt);
              state.reload();
              notify("已重置玩家 " + uid + " 的登录凭据。");
            }}
          />
        </Dialog>
      )}
      {dialog?.mode === "unbindWechat" && (
        <Dialog
          title={"解绑微信 · 玩家 " + uid}
          note="解除该 UID 与微信的绑定并使旧登录态失效。"
          onClose={() => setDialog(null)}
        >
          <Form
            fields={[noteField("reason", "解绑原因")]}
            close={() => setDialog(null)}
            submit="确认解绑微信"
            danger
            confirmTitle="解绑玩家微信"
            confirmDanger
            confirmText={"确认解除玩家 " + uid + " 的微信绑定？"}
            onSave={(d) =>
              request("players/" + uid + "/unbind-wechat", { reason: d.reason })
            }
            onDone={(res) => {
              setDialog(null);
              state.reload();
              notify(res?.warning ? "已解绑微信。" + res.warning : "已解除玩家微信绑定。");
            }}
          />
        </Dialog>
      )}
      {dialog?.mode === "kick" && (
        <Dialog
          title={"强制下线 · 玩家 " + uid}
          note="立即注销大厅会话令牌并清理已结束房间的残留路由。"
          onClose={() => setDialog(null)}
        >
          <Form
            fields={[noteField("reason", "下线处理原因")]}
            close={() => setDialog(null)}
            submit="确认强制下线"
            onSave={(d) =>
              request("players/" + uid + "/kick", { reason: d.reason })
            }
            onDone={(res) => {
              setDialog(null);
              state.reload();
              notify(
                res?.staleRouteCleared
                  ? "已强制下线并清除残留房间路由。"
                  : "已强制玩家下线。",
              );
            }}
          />
        </Dialog>
      )}
      {dialog?.mode === "banState" && (
        <Dialog
          title={"变更账号状态 · 玩家 " + uid}
          onClose={() => setDialog(null)}
        >
          <Form
            fields={[
              {
                name: "banned",
                label: "账号状态",
                options: { true: "封禁", false: "解封" },
              },
              noteField(),
            ]}
            initial={{
              banned: String(dialog.player?.state) === "0" ? "false" : "true",
            }}
            close={() => setDialog(null)}
            submit="确认变更"
            confirmTitle="变更玩家状态"
            confirmDanger
            confirmText={(d) =>
              (d.banned === "true" ? "封禁" : "解封") + "玩家 " + uid + "？"
            }
            onSave={(d) =>
              request("players/" + uid + "/state", {
                banned: d.banned === "true",
                reason: d.reason,
              })
            }
            onDone={() => {
              setDialog(null);
              state.reload();
              notify("玩家账号状态已更新。");
            }}
          />
        </Dialog>
      )}
      {credReceipt && (
        <Dialog
          title={"凭据结果 · 玩家 " + credReceipt.uid}
          note="临时密码与一次性恢复码仅展示一次，请立即复制并安全转交玩家。"
          onClose={() => setCredReceipt(null)}
        >
          <div className="op-stack">
            <p className="cw-meta-inline">
              <strong>用户名：</strong>
              <code>{credReceipt.username}</code>
              <CopyButton text={credReceipt.username} compact label="复制用户名" />
            </p>
            {credReceipt.initialPassword && (
              <p className="cw-meta-inline">
                <strong>临时密码：</strong>
                <code>{credReceipt.initialPassword}</code>
                <CopyButton text={credReceipt.initialPassword} compact label="复制密码" />
              </p>
            )}
            <p className="cw-meta-inline">
              <strong>一次性恢复码：</strong>
              <code>{credReceipt.recoveryCode}</code>
              <CopyButton text={credReceipt.recoveryCode} compact label="复制恢复码" />
            </p>
            <div className="op-actions">
              <Primary onClick={() => setCredReceipt(null)}>我已保存</Primary>
            </div>
          </div>
        </Dialog>
      )}
    </>
  );
}

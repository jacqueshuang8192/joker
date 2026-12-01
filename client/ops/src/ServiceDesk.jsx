import React, { useState } from "react";
import {
  Action,
  Button,
  Field,
  Load,
  Message,
  Pager,
  Panel,
  Primary,
  Table,
  useLoad,
  useTask,
} from "./ui";
import { query, request } from "./api";
import {
  allowed,
  Dialog,
  FixedQuery,
  Form,
  noteField,
  Report,
  SelectView,
  Tabs,
  uidField,
} from "./controls";

export const roomKinds = {
  friend: "好友桌房号",
  douniu: "牛牛邀请码",
  activity: "牛牛活动号",
  hundred: "百人场桌号",
};
const roomSections = {
  rooms: "牌桌信息",
  activities: "牛牛活动",
  scores: "好友桌逐局积分",
  rounds: "已结算局",
  seats: "玩家与下注",
  sideDealer: "外围庄家",
  sideOrders: "外围下注",
  balances: "结算前后余额",
  deal: "本局牌面",
  bankers: "庄家",
  receipts: "逐人结算",
  orders: "本局下注",
};
function roomRows(value) {
  if (Array.isArray(value))
    return value.map((item) =>
      item !== null && typeof item === "object" && !Array.isArray(item)
        ? item
        : { value: item },
    );
  if (value && typeof value === "object") return [value];
  return [];
}
export function RoomLookup({ initial = null }) {
  const [ref, setRef] = useState(initial),
    [listPage, setListPage] = useState(0),
    [round, setRound] = useState(null),
    [roundPage, setRoundPage] = useState(0),
    [history, setHistory] = useState([]);
  const summary = useLoad(
    ref ? query("rooms", { ...ref, offset: listPage * 50 }) : null,
  );
  const detail = useLoad(
    round && ref
      ? query("rooms/round", { ...ref, id: round, offset: roundPage * 50 })
      : null,
  );
  function go(target) {
    setRef(target);
    setListPage(0);
    setRound(null);
    setRoundPage(0);
  }
  function showActivity(id) {
    setHistory([...history, { ref, page: listPage }]);
    go({ kind: "activity", code: String(id) });
  }
  function back() {
    const prev = history.at(-1);
    go(prev.ref);
    setListPage(prev.page);
    setHistory(history.slice(0, -1));
  }
  function results(data, drill) {
    return Object.entries(roomSections)
      .filter(([key]) => Object.hasOwn(data, key))
      .map(([key, title]) => {
        const records = roomRows(data[key]);
        const action =
          key === "activities"
            ? (r) => (
                <Action onClick={() => showActivity(r.activity_id)}>
                  查看局单
                </Action>
              )
            : key === "rounds"
              ? (r) => (
                  <Action
                    onClick={() => {
                      setRound(r.round_id);
                      setRoundPage(0);
                    }}
                  >
                    查看结算
                  </Action>
                )
              : undefined;
        const paged = drill
          ? key === "orders"
          : key === "activities" || key === "rounds";
        return (
          <div key={key}>
            <h3 className="op-subhead">{title}</h3>
            <Table
              rows={records}
              action={action}
              labels={{ cards: "牌面", value: title }}
            />
            {paged && (
              <Pager
                page={drill ? roundPage : listPage}
                more={records.length === 50}
                change={drill ? setRoundPage : setListPage}
              />
            )}
          </div>
        );
      });
  }
  return (
    <div className="op-stack">
      {!initial && (
        <Panel title="查找牌桌">
          <Form
            fields={[
              { name: "kind", label: "查询类型", options: roomKinds },
              {
                name: "code",
                label: "编号",
                inputMode: "numeric",
                pattern: "[0-9]{1,18}",
              },
            ]}
            submit="查询牌桌"
            onSave={(data) => {
              setHistory([]);
              go(data);
              summary.reload();
            }}
          />
        </Panel>
      )}
      {ref &&
        (round ? (
          <Panel title="结算详情">
            <Action onClick={() => setRound(null)}>
              返回第 {listPage + 1} 页局单
            </Action>
            <p className="op-code">结算局号 {round}</p>
            <Load state={detail}>{(data) => results(data, true)}</Load>
          </Panel>
        ) : (
          <Panel title={roomKinds[ref.kind] + " · " + ref.code}>
            {history.length > 0 && <Action onClick={back}>返回活动列表</Action>}
            <Load state={summary}>{(data) => results(data, false)}</Load>
          </Panel>
        ))}
    </div>
  );
}

export function Players({ identity }) {
  const [player, setPlayer] = useState(null),
    [initTarget, setInitTarget] = useState(null),
    [initReceipt, setInitReceipt] = useState(null),
    [refresh, setRefresh] = useState(0),
    [notice, setNotice] = useState("");
  const canBan = allowed(identity, "settings");
  const action = canBan
    ? (r) => (
        <div className="op-inline">
          <Action onClick={() => setPlayer(r)}>变更状态</Action>
          {!r.username && (
            <Action onClick={() => setInitTarget(r)}>初始化用户名</Action>
          )}
        </div>
      )
    : undefined;
  const fields = [
    {
      name: "banned",
      label: "账号状态",
      options: { true: "封禁", false: "解封" },
    },
    noteField(),
  ];
  return (
    <>
      <SelectView items={{ members: "会员列表", lookup: "账号查询" }}>
        {(tab) =>
          tab === "members" ? (
            <Report
              kind="members"
              title="会员列表"
              placeholder="UID、代理编号或昵称"
              refresh={refresh}
              action={action}
            />
          ) : (
            <FixedQuery
              key={refresh}
              title="查询账号"
              path="players"
              fields={[
                {
                  name: "key",
                  label: "玩家 UID、用户名或手机号",
                  maxLength: 64,
                },
              ]}
              action={action}
            />
          )
        }
      </SelectView>
      <Message value={notice && { text: notice }} />
      {player && (
        <Dialog
          title={"变更玩家状态 · " + player.userid}
          onClose={() => setPlayer(null)}
        >
          <Form
            fields={fields}
            initial={{
              banned: String(player.state) === "1" ? "true" : "false",
            }}
            close={() => setPlayer(null)}
            submit="确认变更"
            confirmText={(d) =>
              (d.banned === "true" ? "封禁" : "解封") +
              "玩家 " +
              player.userid +
              "？"
            }
            onSave={(d) =>
              request("players/" + player.userid + "/state", {
                banned: d.banned === "true",
                reason: d.reason,
              })
            }
            onDone={() => {
              setPlayer(null);
              setRefresh((v) => v + 1);
              setNotice("玩家账号状态已更新。");
            }}
          />
        </Dialog>
      )}
      {initTarget && (
        <Dialog
          title={"初始化玩家用户名 · " + initTarget.userid}
          note="适用于尚未配置用户名的微信或旧账号玩家。留空用户名或密码时由系统自动生成。"
          onClose={() => setInitTarget(null)}
        >
          <Form
            fields={[
              {
                name: "username",
                label: "指定用户名（留空自动生成）",
                optional: true,
                pattern: "[A-Za-z][A-Za-z0-9_]{2,19}",
                maxLength: 20,
                placeholder: "如 qy" + initTarget.userid,
              },
              {
                name: "password",
                label: "初始密码（留空自动生成 10 位密码）",
                type: "password",
                optional: true,
                pattern: ".{8,64}",
                maxLength: 64,
                placeholder: "8 至 64 位，留空自动生成",
              },
              noteField("reason", "初始化原因"),
            ]}
            close={() => setInitTarget(null)}
            submit="确认初始化"
            onSave={(d) =>
              request("players/" + initTarget.userid + "/init-username", {
                username: d.username || "",
                password: d.password || "",
                reason: d.reason,
              })
            }
            onDone={(receipt) => {
              setInitTarget(null);
              setInitReceipt(receipt);
              setRefresh((v) => v + 1);
              setNotice("已为玩家 " + receipt.uid + " 初始化用户名 " + receipt.username + "。");
            }}
          />
        </Dialog>
      )}
      {initReceipt && (
        <Dialog
          title={"初始化结果 · 玩家 " + initReceipt.uid}
          note="初始密码与一次性恢复码仅展示一次，请立即记录并安全转交玩家。"
          onClose={() => setInitReceipt(null)}
        >
          <div className="op-stack">
            <p>
              <strong>用户名：</strong>
              <code>{initReceipt.username}</code>
            </p>
            {initReceipt.initialPassword && (
              <p>
                <strong>初始密码：</strong>
                <code>{initReceipt.initialPassword}</code>
              </p>
            )}
            <p>
              <strong>一次性恢复码：</strong>
              <code>{initReceipt.recoveryCode}</code>
            </p>
            <div className="op-actions">
              <Primary onClick={() => setInitReceipt(null)}>我已保存</Primary>
            </div>
          </div>
        </Dialog>
      )}
    </>
  );
}

export function Clubs() {
  return (
    <SelectView
      items={{ clubs: "俱乐部", unions: "联盟", clubMembers: "成员归属" }}
    >
      {(kind) => (
        <Report
          kind={kind}
          title={
            {
              clubs: "俱乐部列表",
              unions: "联盟列表",
              clubMembers: "俱乐部成员",
            }[kind]
          }
          placeholder={
            {
              clubs: "名称、俱乐部编号或房主 UID",
              unions: "联盟编号或名称",
              clubMembers: "俱乐部编号、玩家或上级 UID",
            }[kind]
          }
        />
      )}
    </SelectView>
  );
}

export function Tickets({ identity }) {
  const [tab, setTab] = useState("cases"),
    [status, setStatus] = useState("open"),
    [ticket, setTicket] = useState(null),
    [room, setRoom] = useState(null),
    [notice, setNotice] = useState("");
  const state = useLoad(
    tab === "cases" ? query("cases", { state: status }) : null,
  );
  const ticketFields = [
    uidField,
    { name: "roomKind", label: "关联牌桌类型", options: roomKinds },
    {
      name: "room",
      label: "牌桌编号（选填）",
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
        <Panel title="申诉与争议工单">
          <div className="op-tools">
            <Field label="工单状态">
              <select
                value={status}
                onChange={(e) => setStatus(e.target.value)}
              >
                <option value="open">待处理</option>
                <option value="resolved">已处理</option>
              </select>
            </Field>
            <Button theme="solid" onClick={() => setTicket({})}>
              登记工单
            </Button>
          </div>
          <Load state={state}>
            {(rows) => (
              <Table
                rows={rows}
                columns={[
                  "id",
                  "uid",
                  "category",
                  "description",
                  "room_code",
                  ...(status === "resolved"
                    ? ["resolution", "resolved_by"]
                    : ["opened_by"]),
                ]}
                action={(r) => (
                  <div className="op-inline">
                    {r.room_code && allowed(identity, "rooms") && (
                      <Action
                        onClick={() =>
                          setRoom({
                            code: String(r.room_code),
                            kind: r.room_kind,
                          })
                        }
                      >
                        查看牌桌
                      </Action>
                    )}
                    {status === "open" && (
                      <Action onClick={() => setTicket(r)}>结单</Action>
                    )}
                  </div>
                )}
              />
            )}
          </Load>
        </Panel>
      ) : (
        <Report
          key={tab}
          kind={tab}
          title={tab === "complaints" ? "历史投诉" : "历史反馈"}
          placeholder="玩家 UID 或记录编号"
        />
      )}
      <Message value={notice && { text: notice }} />
      {ticket && (
        <Dialog
          title={ticket.id ? "处理工单 " + ticket.id : "登记新工单"}
          onClose={() => setTicket(null)}
        >
          <Form
            fields={
              ticket.id
                ? [{ ...noteField("resolution", "处理结论"), maxLength: 500 }]
                : ticketFields
            }
            close={() => setTicket(null)}
            submit={ticket.id ? "确认结单" : "登记工单"}
            onSave={(d) =>
              ticket.id
                ? request("cases/" + ticket.id + "/resolve", d)
                : request("cases", { ...d, room: d.room || null })
            }
            onDone={() => {
              setNotice(ticket.id ? "工单已结单。" : "已登记工单。");
              setTicket(null);
              state.reload();
            }}
          />
        </Dialog>
      )}
      {room && (
        <Dialog title="工单关联牌桌" onClose={() => setRoom(null)}>
          <RoomLookup initial={room} />
        </Dialog>
      )}
    </>
  );
}

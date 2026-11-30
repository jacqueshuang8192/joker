import React, { useState } from "react";
import {
  Action,
  Button,
  Field,
  Load,
  Message,
  names,
  Panel,
  Table,
  useLoad,
  useTask,
} from "./ui";
import { request } from "./api";
import { Dialog, Form, numberField, Tabs } from "./controls";

const assetNames = {
  roomCards: "初始房卡",
  coins: "初始金币",
  accountPoints: "初始积分",
  claimableIncome: "可领取收益",
  totalIncome: "累计收益",
  referralCards: "累计推荐房卡",
};
const channels = {
  wechatLogin: ["微信登录", "控制玩家是否可使用微信授权登录。"],
  recharge: ["充值", "关闭后，已下单的支付仍可接收渠道通知。"],
};
function ChannelSettings() {
  const state = useLoad("../public/channels"),
    task = useTask();
  return (
    <Panel title="渠道开关">
      <Load state={state}>
        {(data) =>
          Object.entries(channels).map(([id, [title, hint]]) => (
            <div key={id} className="op-row">
              <div>
                <strong>{title}</strong>
                <small>{hint}</small>
              </div>
              <Button
                aria-label={
                  title + (data[id] ? "已开启，点击关闭" : "已关闭，点击开启")
                }
                theme={data[id] ? "solid" : "outline"}
                disabled={task.busy}
                onClick={() => {
                  if (
                    !window.confirm(
                      "确认" + (data[id] ? "关闭" : "开启") + title + "？",
                    )
                  )
                    return;
                  task.run(async () => {
                    await request("channels/" + id, { enabled: !data[id] });
                    state.reload();
                    return title + "已" + (data[id] ? "关闭。" : "开启。");
                  });
                }}
              >
                {data[id] ? "已开启" : "已关闭"}
              </Button>
            </div>
          ))
        }
      </Load>
      <Message value={task.message} />
    </Panel>
  );
}
function HallShareSettings() {
  const state = useLoad("../public/hall-share");
  return (
    <Panel title="大厅分享" hint="玩家下次打开分享窗口时，会看到这里保存的内容。">
      <Load state={state}>
        {(data) => (
          <Form
            initial={data}
            fields={[
              { name: "title", label: "分享标题", maxLength: 64 },
              { name: "description", label: "分享正文", type: "textarea", maxLength: 256 },
              { name: "url", label: "邀请链接", type: "url", pattern: "https://.+", maxLength: 1024 },
            ]}
            onSave={async (content) => {
              await request("hall-share", content);
              return "大厅分享已保存。";
            }}
          />
        )}
      </Load>
    </Panel>
  );
}

export function Settings() {
  const [tab, setTab] = useState("channels");
  const configPath =
    tab === "assets" ? "registration-assets" : "room-owner-rebate";
  const state = useLoad(tab === "channels" || tab === "share" ? null : configPath);
  return (
    <>
      <Tabs
        items={{
          channels: "渠道开关",
          share: "大厅分享",
          assets: "注册初始资产",
          rebate: "房主收益",
        }}
        value={tab}
        onChange={setTab}
      />
      {tab === "channels" ? (
        <ChannelSettings />
      ) : tab === "share" ? (
        <HallShareSettings />
      ) : (
        <Panel
          title={tab === "assets" ? "新账号初始资产" : "房主返利费率"}
          hint={
            tab === "assets"
              ? "保存后仅对新注册账号生效。"
              : "房主返利来自本笔筹码兑换的手续费。费率为 0 时关闭。"
          }
        >
          <Load state={state}>
            {(data) => (
              <Form
                key={tab}
                initial={data}
                fields={
                  tab === "assets"
                    ? Object.entries(assetNames).map(([name, text]) =>
                        numberField(name, text, 0),
                      )
                    : [
                        numberField(
                          "ratePercent",
                          "手续费返利比例（%）",
                          0,
                          100,
                        ),
                      ]
                }
                onSave={async (d) => {
                  await request(
                    configPath,
                    Object.fromEntries(
                      Object.entries(d).map(([k, v]) => [k, Number(v)]),
                    ),
                  );
                  return "配置已保存。";
                }}
              />
            )}
          </Load>
        </Panel>
      )}
    </>
  );
}

const grantNames = Object.fromEntries(
  Object.entries({ ...names, orderWrite: "添加及更正订单" }).filter(
    ([k]) => k !== "overview",
  ),
);
function RoleForm({ record, onClose, onDone }) {
  const [perms, setPerms] = useState(
    () =>
      new Set(
        String(record.permissions || "")
          .split(",")
          .filter(Boolean),
      ),
  );
  return (
    <Form
      fields={[{ name: "title", label: "岗位名称", maxLength: 64 }]}
      initial={record}
      close={onClose}
      onSave={(d) => {
        if (!perms.size) throw Error("请至少选择一项权限。");
        return request("access/roles", {
          id: record.id ?? null,
          title: d.title,
          permissions: [...perms],
        });
      }}
      onDone={onDone}
    >
      <div>
        <h3 className="op-subhead">允许访问的功能</h3>
        <div className="op-checks">
          {Object.entries(grantNames).map(([id, title]) => (
            <label key={id}>
              <input
                type="checkbox"
                checked={perms.has(id)}
                onChange={(e) => {
                  const next = new Set(perms);
                  if (e.target.checked) {
                    next.add(id);
                    if (id === "orderWrite") next.add("orders");
                  } else {
                    next.delete(id);
                    if (id === "orders") next.delete("orderWrite");
                  }
                  setPerms(next);
                }}
              />
              {title}
            </label>
          ))}
        </div>
      </div>
    </Form>
  );
}
export function Access() {
  const [tab, setTab] = useState("accounts"),
    [record, setRecord] = useState(null),
    [notice, setNotice] = useState("");
  const state = useLoad("access"),
    task = useTask(),
    roles = state.data?.roles ?? [];
  function finish(message) {
    setRecord(null);
    state.reload();
    setNotice(message);
  }
  function remove(row) {
    if (window.confirm("删除" + (row.login || row.title) + "？"))
      task.run(async () => {
        await request("access/" + tab + "/delete", { id: row.id });
        state.reload();
        return "已删除。";
      });
  }
  const roleOptions = Object.fromEntries(roles.map((r) => [r.id, r.title]));
  return (
    <>
      <Tabs
        items={{ accounts: "运营账号", roles: "岗位与权限" }}
        value={tab}
        onChange={(t) => {
          setTab(t);
          setRecord(null);
          setNotice("");
        }}
      />
      <Panel
        title={tab === "roles" ? "自定义岗位" : "自定义运营账号"}
        hint={
          tab === "accounts"
            ? "内置管理员、客服和财务凭据由部署环境管理。"
            : "为岗位勾选业务权限。更改后会影响该岗位的全部账号。"
        }
      >
        <Load state={state}>
          {(data) => (
            <>
              <Button
                theme="solid"
                disabled={tab === "accounts" && !roles.length}
                onClick={() => setRecord({})}
              >
                添加{tab === "roles" ? "岗位" : "账号"}
              </Button>
              {!roles.length && tab === "accounts" && (
                <p className="op-note">
                  请先在“岗位与权限”中创建岗位，再添加账号。
                </p>
              )}
              <Table
                rows={data[tab].map((row) =>
                  tab === "roles"
                    ? {
                        ...row,
                        permissionTitles: String(row.permissions || "")
                          .split(",")
                          .map((k) => grantNames[k] || k)
                          .join("、"),
                      }
                    : row,
                )}
                columns={
                  tab === "roles"
                    ? ["id", "title", "permissionTitles"]
                    : ["id", "login", "title", "enabled"]
                }
                labels={{ permissionTitles: "功能权限", title: "岗位" }}
                action={(r) => (
                  <div className="op-inline">
                    <Action onClick={() => setRecord(r)}>编辑</Action>
                    <Action disabled={task.busy} onClick={() => remove(r)}>
                      删除
                    </Action>
                  </div>
                )}
              />
            </>
          )}
        </Load>
        <Message value={task.message || (notice && { text: notice })} />
      </Panel>
      {record && (
        <Dialog
          title={
            (record.id ? "编辑" : "添加") + (tab === "roles" ? "岗位" : "账号")
          }
          onClose={() => setRecord(null)}
        >
          {tab === "roles" ? (
            <RoleForm
              record={record}
              onClose={() => setRecord(null)}
              onDone={() => finish("岗位权限已保存。")}
            />
          ) : (
            <Form
              initial={{
                ...record,
                roleId: record.role_id,
                enabled: record.id ? String(!!Number(record.enabled)) : "true",
              }}
              fields={[
                {
                  name: "login",
                  label: "登录名",
                  pattern: "[a-z][a-z0-9_]{2,31}",
                  placeholder: "小写字母开头，3 至 32 位",
                },
                {
                  name: "password",
                  label: record.id
                    ? "新密码（留空保留原密码）"
                    : "密码（12 至 128 位）",
                  type: "password",
                  pattern: ".{12,128}",
                  optional: !!record.id,
                  autocomplete: "new-password",
                },
                { name: "roleId", label: "岗位", options: roleOptions },
                {
                  name: "enabled",
                  label: "账号状态",
                  options: { true: "启用", false: "停用" },
                },
              ]}
              close={() => setRecord(null)}
              onSave={(d) =>
                request("access/accounts", {
                  ...d,
                  id: record.id ?? null,
                  enabled: d.enabled === "true",
                })
              }
              onDone={() => finish("运营账号已保存。")}
            />
          )}
        </Dialog>
      )}
    </>
  );
}
export function Audit() {
  const state = useLoad("audit");
  return (
    <Panel title="最近操作" hint="按时间倒序显示最近 100 条操作。">
      <Action onClick={state.reload}>刷新记录</Action>
      <Load state={state}>
        {(rows) => (
          <Table
            rows={rows}
            columns={[
              "created_at",
              "operator_name",
              "action",
              "subject",
              "detail",
            ]}
          />
        )}
      </Load>
    </Panel>
  );
}

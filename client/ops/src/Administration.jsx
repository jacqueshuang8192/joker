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
  wechatLogin: ["微信登录", "控制玩家是否可使用微信授权登录或绑定微信（支持官方 SDK 与第三方无限回调 API）。"],
  recharge: ["充值", "关闭后，已下单的支付仍可接收渠道通知。"],
};
const wechatModes = {
  official: "仅官方微信登录（移动应用 SDK）",
  relay: "仅第三方微信登录 API（无限回调系统）",
  both: "同时启用官方与第三方微信登录（玩家可选）",
};
const wechatScopes = {
  profile: "profile（获取昵称与头像，未开通时自动降级 login）",
  login: "login（静默授权，仅获取应用内稳定标识）",
};
function WechatConfigPanel({ onUpdated }) {
  const state = useLoad("wechat-config");
  const [copied, setCopied] = useState("");
  const callbackOrigin =
    typeof window !== "undefined" && window.location?.origin
      ? window.location.origin
      : "";
  return (
    <Panel
      title="微信登录方式与接口配置"
      hint="开启上方「微信登录」开关后生效。接入第三方微信公众号无限回调系统时，请将下方回调地址填写到回调系统的「登录应用」中。"
    >
      <Load state={state}>
        {(data) => {
          const fullCallback = callbackOrigin + (data.callbackPath || "/hbiInterface/playerUser/wechat/relay/callback");
          return (
            <>
              <div className="op-row">
                <div>
                  <strong>第三方微信业务回调地址（redirect_uri）</strong>
                  <small>
                    <code>{fullCallback}</code>
                  </small>
                </div>
                <Button
                  theme="outline"
                  onClick={async () => {
                    try {
                      await navigator.clipboard.writeText(fullCallback);
                      setCopied("回调地址已复制，请粘贴至无限回调系统的 redirect_uri。");
                    } catch {
                      setCopied("请手动选中上方回调地址进行复制。");
                    }
                  }}
                >
                  复制回调地址
                </Button>
              </div>
              <p className="op-note">
                当前就绪状态：官方微信 {data.officialReady ? "已就绪" : "未配置"}
                {data.envOfficialConfigured && !data.officialAppId ? "（沿用部署环境变量）" : ""}
                {" · "}
                第三方无限回调 API {data.relayReady ? "已就绪" : "未配置"}
              </p>
              <Message value={copied && { text: copied }} />
              <Form
                key={JSON.stringify([data.mode, data.officialAppId, data.relayApiBase, data.relayClientId, data.relayScope, data.officialSecretConfigured, data.relaySecretConfigured])}
                initial={{
                  mode: data.mode || "official",
                  officialAppId: data.officialAppId || "",
                  officialAppSecret: "",
                  relayApiBase: data.relayApiBase || "",
                  relayClientId: data.relayClientId || "",
                  relayClientSecret: "",
                  relayScope: data.relayScope || "profile",
                }}
                fields={[
                  { name: "mode", label: "微信登录方式", options: wechatModes },
                  {
                    name: "officialAppId",
                    label: "官方微信 AppID（留空则沿用环境变量）",
                    optional: true,
                    maxLength: 64,
                    placeholder: "wx 开头移动应用 AppID",
                  },
                  {
                    name: "officialAppSecret",
                    label: data.officialSecretConfigured
                      ? "官方微信 AppSecret（已保存，留空不修改）"
                      : "官方微信 AppSecret（留空则沿用环境变量）",
                    type: "password",
                    optional: true,
                    maxLength: 128,
                    placeholder: data.officialSecretConfigured ? "已配置，输入新值可覆盖" : "移动应用 AppSecret",
                  },
                  {
                    name: "relayApiBase",
                    label: "第三方无限回调系统根地址",
                    optional: true,
                    type: "url",
                    maxLength: 256,
                    placeholder: "例如 https://callback.example.com（无需带 /api）",
                  },
                  {
                    name: "relayClientId",
                    label: "第三方 Client ID",
                    optional: true,
                    maxLength: 128,
                    placeholder: "在无限回调系统「登录应用」签发的 Client ID",
                  },
                  {
                    name: "relayClientSecret",
                    label: data.relaySecretConfigured
                      ? "第三方 Client Secret（已保存，留空不修改）"
                      : "第三方 Client Secret",
                    type: "password",
                    optional: true,
                    maxLength: 256,
                    placeholder: data.relaySecretConfigured ? "已配置，输入新值可覆盖" : "无限回调系统签发的 Client Secret",
                  },
                  {
                    name: "relayScope",
                    label: "第三方授权范围",
                    options: wechatScopes,
                  },
                ]}
                submit="保存微信配置"
                onSave={async (form) => {
                  await request("wechat-config", form);
                  state.reload();
                  if (onUpdated) onUpdated();
                  return "微信登录配置已保存。";
                }}
              />
            </>
          );
        }}
      </Load>
    </Panel>
  );
}
function ChannelSettings() {
  const state = useLoad("../public/channels"),
    task = useTask();
  return (
    <div className="op-stack">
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
      <WechatConfigPanel onUpdated={state.reload} />
    </div>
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
  Object.entries({ ...names, orderWrite: "添加及更正订单", financeWrite: "导入对账、处理差异与补算日报" }).filter(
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
                    if (id === "financeWrite") next.add("ledger");
                  } else {
                    next.delete(id);
                    if (id === "orders") next.delete("orderWrite");
                    if (id === "ledger") next.delete("financeWrite");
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

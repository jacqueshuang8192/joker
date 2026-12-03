import { CardPolicy } from "./CardReviews";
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
import { Dialog, Form, FormFields, numberField, Tabs } from "./controls";
import "./settings.css";

const assetNames = {
  roomCards: "初始房卡（用于创建牌桌、转赠好友）",
  coins: "初始金币（原钻石，用于兑百人筹码、存保险柜、转赠）",
  accountPoints: "初始商城积分（用于积分商城兑换礼品）",
  claimableIncome: "初始可领取收益（提取后转入钱包金币）",
  totalIncome: "初始累计收益统计",
  referralCards: "初始累计推荐房卡统计",
};
const channels = {
  wechatLogin: ["微信登录", "控制玩家是否可使用微信授权登录或绑定微信（支持官方 SDK 与第三方无限回调 API）。"],
  recharge: ["充值", "关闭后，已下单的支付仍可接收渠道通知。"],
};
const wechatModes = {
  official: "仅官方微信 SDK",
  relay: "仅第三方回调 API",
  both: "官方及第三方（玩家可选）",
};
const wechatScopes = {
  profile: "昵称与头像（profile）",
  login: "仅获取应用内标识（login）",
};
function WechatConfigPanel({ onUpdated }) {
  const state = useLoad("wechat-config");
  const [copied, setCopied] = useState("");
  const [saved, setSaved] = useState("");
  return (
    <Panel
      title="微信登录方式与接口配置"
      hint="开启上方的微信登录开关后，玩家即可使用所选方式。"
    >
      <Load state={state}>
        {(data) => {
          const fullCallback = window.location.origin +
            (data.callbackPath || "/hbiInterface/playerUser/wechat/relay/callback");
          const initial = {
            ...data,
            mode: data.mode || "official",
            relayScope: data.relayScope || "profile",
            officialAppSecret: "",
            relayClientSecret: "",
          };
          return (
            <Form
              initial={initial}
              fields={[{ name: "mode", label: "微信登录方式", options: wechatModes }]}
              submit="保存微信配置"
              onSave={async (form) => {
                setSaved("");
                await request("wechat-config", form);
                setSaved("微信登录配置已保存。");
                state.reload();
                onUpdated();
              }}
            >
              <fieldset className="settings-group">
                <legend>官方移动应用 SDK</legend>
                <p className="settings-hint">
                  {data.officialReady ? "已就绪。" : "尚未配置。"}
                  {data.envOfficialConfigured && !data.officialAppId ? "当前使用部署环境变量。" : "AppID 留空时沿用部署环境变量。"}
                  {data.officialSecretConfigured ? "已保存密钥，留空可保留原值。" : "AppSecret 留空时沿用部署环境变量。"}
                </p>
                <FormFields
                  initial={initial}
                  fields={[
                    {
                      name: "officialAppId", label: "AppID", optional: true,
                      maxLength: 64, placeholder: "wx 开头的移动应用 AppID",
                    },
                    {
                      name: "officialAppSecret", label: "AppSecret", type: "password",
                      optional: true, maxLength: 128,
                      placeholder: data.officialSecretConfigured ? "已配置，输入新值可覆盖" : "移动应用 AppSecret",
                    },
                  ]}
                />
              </fieldset>
              <fieldset className="settings-group">
                <legend>第三方无限回调系统</legend>
                <p className="settings-hint">
                  {data.relayReady ? "已就绪。" : "尚未配置。"}
                  {data.relaySecretConfigured && "已保存密钥，留空可保留原值。"}
                  未开通昵称与头像权限时，系统会自动切换至 login。
                </p>
                <FormFields
                  initial={initial}
                  fields={[
                    {
                      name: "relayApiBase", label: "系统根地址", optional: true,
                      type: "url", maxLength: 256, placeholder: "https://callback.example.com（不含 /api）",
                    },
                    { name: "relayScope", label: "授权范围", options: wechatScopes },
                    {
                      name: "relayClientId", label: "Client ID", optional: true,
                      maxLength: 128, placeholder: "登录应用签发的 Client ID",
                    },
                    {
                      name: "relayClientSecret", label: "Client Secret", type: "password",
                      optional: true, maxLength: 256,
                      placeholder: data.relaySecretConfigured ? "已配置，输入新值可覆盖" : "登录应用签发的 Client Secret",
                    },
                  ]}
                />
                <div className="settings-callback">
                  <div>
                    <strong>业务回调地址（redirect_uri）</strong>
                    <code>{fullCallback}</code>
                    <small>请填写到第三方回调系统的「登录应用」中。</small>
                  </div>
                  <Button
                    theme="outline" htmlType="button"
                    onClick={async () => {
                      try {
                        await navigator.clipboard.writeText(fullCallback);
                        setCopied("回调地址已复制。");
                      } catch {
                        setCopied("请选择上方的完整回调地址并手动复制。");
                      }
                    }}
                  >
                    复制回调地址
                  </Button>
                </div>
                <Message value={copied && { text: copied }} />
              </fieldset>
            </Form>
          );
        }}
      </Load>
      <Message value={saved && { text: saved }} />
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
              <div key={id} className="settings-channel">
                <div>
                  <strong>{title}</strong>
                  <small>{hint}</small>
                </div>
                <Button
                  aria-label={
                    title + (data[id] ? "已开启，点击关闭" : "已关闭，点击开启")
                  }
                  aria-pressed={data[id]}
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

function SupportConfigSettings() {
  const state = useLoad("support-config");
  return (
    <Panel
      title="在线客服与工单配置"
      hint="配置客户端客服中心开关、人工服务时间、欢迎语、外部客服链接与常见问题快捷回复。保存后立即对客户端生效。"
    >
      <Load state={state}>
        {(data) => (
          <Form
            initial={{
              ...data,
              enabled: String(Boolean(data.enabled)),
              onlineChatEnabled: String(Boolean(data.onlineChatEnabled)),
              ticketEnabled: String(Boolean(data.ticketEnabled)),
            }}
            fields={[
              { name: "enabled", label: "客服中心总开关", options: { true: "开启", false: "关闭" } },
              { name: "onlineChatEnabled", label: "在线客服实时对话", options: { true: "开启", false: "关闭" } },
              { name: "ticketEnabled", label: "玩家自助提交工单", options: { true: "开启", false: "关闭" } },
              { name: "serviceTitle", label: "客服中心标题", maxLength: 64 },
              { name: "serviceHours", label: "人工服务时间", maxLength: 120, placeholder: "如：每日 09:00 - 24:00" },
              {
                name: "externalUrl",
                label: "外部客服链接（HTTPS）",
                type: "url",
                optional: true,
                pattern: "https://.+",
                maxLength: 512,
                placeholder: "选填，如第三方客服网页或企业微信客服链接",
              },
              {
                name: "contactHint",
                label: "备用联系方式提示",
                optional: true,
                maxLength: 255,
                placeholder: "选填，如：官方客服微信 qy_kefu01",
              },
              { name: "welcomeMessage", label: "自动欢迎语", type: "textarea", maxLength: 500 },
              { name: "offlineMessage", label: "客服关闭 / 暂忙提示语", type: "textarea", maxLength: 500 },
              {
                name: "quickQuestionsRaw",
                label: "常见问题快捷回复（每行一条，格式：问题|回答，最多 12 条）",
                type: "textarea",
                optional: true,
                maxLength: 4000,
                placeholder: "兑换码怎么领奖？|请在积分商城复制兑换码并联系客服核销。",
              },
            ]}
            submit="保存客服配置"
            onSave={async (form) => {
              await request("support-config", {
                ...form,
                enabled: form.enabled === "true",
                onlineChatEnabled: form.onlineChatEnabled === "true",
                ticketEnabled: form.ticketEnabled === "true",
              });
              state.reload();
              return "客服配置已保存。";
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
  const state = useLoad(["assets", "rebate"].includes(tab) ? configPath : null);
  return (
    <div className={"settings-page settings-" + tab}>
      <Tabs
        items={{
          channels: "渠道开关",
          support: "在线客服",
          share: "大厅分享",
          assets: "注册初始资产",
          rebate: "房主收益",
          cardPolicy: "房卡复核",
        }}
        value={tab}
        onChange={setTab}
      />
      {tab === "channels" ? (
        <ChannelSettings />
      ) : tab === "support" ? (
        <SupportConfigSettings />
      ) : tab === "share" ? (
        <HallShareSettings />
      ) : tab === "cardPolicy" ? (
        <CardPolicy />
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
    </div>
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
        action={
          <Button
            theme="solid"
            disabled={tab === "accounts" && !roles.length}
            onClick={() => setRecord({})}
          >
            添加{tab === "roles" ? "岗位" : "账号"}
          </Button>
        }
      >
        <Load state={state}>
          {(data) => (
            <>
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

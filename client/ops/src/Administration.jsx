import { CardPolicy } from "./CardReviews";
import React, { useState } from "react";
import {
  Action,
  Button,
  Load,
  Message,
  names,
  Panel,
  Table,
  useLoad,
  useTask,
} from "./ui";
import { request } from "./api";
import { confirmAction, notify } from "./feedback";
import { Dialog, Form, numberField, Tabs } from "./controls";
import { WechatSettingsPanel } from "./WechatSettingsPanel";
import { SupportSettingsPanel } from "./SupportSettingsPanel";
import "./settings.css";

/** 新注册玩家初始资产字段标签（仅对后续新注册账号生效）。 */
const assetNames = {
  roomCards: "初始房卡（用于创建牌桌、转赠好友）",
  coins: "初始金币（原钻石，用于兑百人筹码、存保险柜、转赠）",
  accountPoints: "初始商城积分（用于积分商城兑换礼品）",
  claimableIncome: "初始可领取收益（提取后转入钱包金币）",
  totalIncome: "初始累计收益统计",
  referralCards: "初始累计推荐房卡统计",
};

/** 平台核心业务渠道开关说明。 */
const channels = {
  wechatLogin: [
    "微信登录",
    "控制玩家是否可使用微信授权登录或绑定微信（支持官方 SDK 与第三方无限回调 API）。",
  ],
  recharge: ["充值", "关闭后，已下单的支付仍可接收渠道通知。"],
};

/** 渠道开关与微信登录接口组合设置视图。 */
function ChannelSettings() {
  const state = useLoad("../public/channels");
  const task = useTask();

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
                  aria-label={title + (data[id] ? "已开启，点击关闭" : "已关闭，点击开启")}
                  aria-pressed={data[id]}
                  theme={data[id] ? "solid" : "outline"}
                  disabled={task.busy}
                  onClick={async () => {
                    const willClose = Boolean(data[id]);
                    const ok = await confirmAction({
                      title: (willClose ? "关闭" : "开启") + title,
                      message:
                        "确认" + (willClose ? "关闭" : "开启") + title + "？变更后立即对客户端生效。",
                      confirmLabel: willClose ? "确认关闭" : "确认开启",
                      danger: willClose,
                    });
                    if (!ok) return;
                    task.run(async () => {
                      await request("channels/" + id, { enabled: !willClose });
                      state.reload();
                      notify(title + "已" + (willClose ? "关闭。" : "开启。"));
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
      <WechatSettingsPanel onUpdated={state.reload} />
    </div>
  );
}

/** 大厅分享标题、正文与邀请链接设置面板。 */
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
              {
                name: "url",
                label: "邀请链接",
                type: "url",
                pattern: "https://.+",
                maxLength: 1024,
              },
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

/**
 * 运营设置总入口：
 * 按页签组织渠道开关、在线客服配置、大厅分享、注册初始资产、房主收益与房卡复核策略。
 */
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
        <SupportSettingsPanel />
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
                    : [numberField("ratePercent", "手续费返利比例（%）", 0, 100)]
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

/** 岗位权限项映射（自动排除不可撤销的概览首页，并包含订单写/财务写细粒度权限）。 */
const grantNames = Object.fromEntries(
  Object.entries({
    ...names,
    orderWrite: "添加及更正订单",
    financeWrite: "导入对账、处理差异与补算日报",
  }).filter(([k]) => k !== "overview"),
);

/** 自定义岗位编辑表单：处理读写权限联动勾选（勾选写权限自动携带对应查看权限）。 */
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

/**
 * 运营权限管理总入口：
 * 管理自定义运营账号（登录名、密码、绑定岗位、启停状态）及自定义岗位权限集。
 */
export function Access() {
  const [tab, setTab] = useState("accounts");
  const [record, setRecord] = useState(null);
  const [notice, setNotice] = useState("");
  const state = useLoad("access");
  const task = useTask();
  const roles = state.data?.roles ?? [];

  function finish(message) {
    setRecord(null);
    state.reload();
    notify(message);
  }

  async function remove(row) {
    const label = row.login || row.title;
    const ok = await confirmAction({
      title: "删除" + (tab === "roles" ? "岗位" : "账号"),
      message: "确认删除「" + label + "」？删除后无法恢复。",
      confirmLabel: "确认删除",
      danger: true,
    });
    if (!ok) return;
    task.run(async () => {
      await request("access/" + tab + "/delete", { id: row.id });
      state.reload();
      notify("已删除「" + label + "」。");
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

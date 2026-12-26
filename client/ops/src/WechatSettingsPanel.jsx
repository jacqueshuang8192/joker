import React from "react";
import { CopyButton, Load, Panel, useLoad } from "./ui";
import { Form, FormFields } from "./controls";
import { request } from "./api";
import { notify } from "./feedback";

/** 微信登录模式选项：官方 SDK / 第三方回调 / 双模式并存。 */
const WECHAT_MODES = {
  official: "仅官方微信 SDK",
  relay: "仅第三方回调 API",
  both: "官方及第三方（玩家可选）",
};

/** 第三方回调授权作用域选项。 */
const WECHAT_SCOPES = {
  profile: "昵称与头像（profile）",
  login: "仅获取应用内标识（login）",
};

/**
 * 运营设置 → 微信登录方式与接口配置面板：
 * 同时管理官方移动应用 SDK 凭据与第三方无限回调 API 配置，并提供回调地址一键复制。
 */
export function WechatSettingsPanel({ onUpdated }) {
  const state = useLoad("wechat-config");

  return (
    <Panel
      title="微信登录方式与接口配置"
      hint="开启上方的微信登录开关后，玩家即可使用所选方式。"
    >
      <Load state={state}>
        {(data) => {
          const fullCallback =
            window.location.origin +
            (data.callbackPath || "/hbiInterface/playerUser/wechat/relay/callback");
          const initial = {
            ...data,
            mode: data.mode || "official",
            relayScope: data.relayScope || "profile",
            officialAppSecret: "",
            relayClientSecret: "",
            clearOfficialSecret: false,
            clearRelaySecret: false,
          };
          const syncKey = JSON.stringify([
            data.mode,
            data.officialAppId,
            data.officialSecretConfigured,
            data.relayApiBase,
            data.relayClientId,
            data.relaySecretConfigured,
            data.relayScope,
          ]);
          return (
            <Form
              key={syncKey}
              initial={initial}
              fields={[{ name: "mode", label: "微信登录方式", options: WECHAT_MODES }]}
              submit="保存微信配置"
              onSave={async (form, el) => {
                const fd = el ? new FormData(el) : null;
                const clearOfficialSecret = fd ? fd.get("clearOfficialSecret") === "on" : false;
                const clearRelaySecret = fd ? fd.get("clearRelaySecret") === "on" : false;
                if (clearOfficialSecret && String(form.officialAppSecret || "").trim()) {
                  throw new Error("不能同时填写新的官方 AppSecret 并勾选清空密钥。");
                }
                if (clearRelaySecret && String(form.relayClientSecret || "").trim()) {
                  throw new Error("不能同时填写新的第三方 Client Secret 并勾选清空密钥。");
                }
                await request("wechat-config", {
                  ...form,
                  clearOfficialSecret,
                  clearRelaySecret,
                });
                el?.reset();
                notify("微信登录配置已保存。");
                state.reload();
                onUpdated?.();
                return "微信登录配置已保存。";
              }}
            >
              {/* 官方移动应用微信开放平台配置组 */}
              <fieldset className="settings-group">
                <legend>官方移动应用 SDK</legend>
                <p className="settings-hint">
                  {data.officialReady ? "已就绪。" : "尚未配置。"}
                  {data.envOfficialConfigured && !data.officialAppId
                    ? "当前使用部署环境变量。"
                    : "AppID 留空时沿用部署环境变量。"}
                  {data.officialSecretConfigured
                    ? "已保存密钥，留空可保留原值。"
                    : "AppSecret 留空时沿用部署环境变量。"}
                </p>
                <FormFields
                  initial={initial}
                  fields={[
                    {
                      name: "officialAppId",
                      label: "AppID",
                      optional: true,
                      maxLength: 64,
                      placeholder: "wx 开头的移动应用 AppID",
                    },
                    {
                      name: "officialAppSecret",
                      label: "AppSecret",
                      type: "password",
                      optional: true,
                      maxLength: 128,
                      placeholder: data.officialSecretConfigured
                        ? "已配置，输入新值可覆盖"
                        : "移动应用 AppSecret",
                    },
                  ]}
                />
                {data.officialSecretConfigured && (
                  <label className="op-inline">
                    <input type="checkbox" name="clearOfficialSecret" />
                    清空数据库已保存的官方 AppSecret（回退使用部署环境变量）
                  </label>
                )}
              </fieldset>

              {/* 第三方无限回调登录系统配置组 */}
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
                      name: "relayApiBase",
                      label: "系统根地址",
                      optional: true,
                      type: "url",
                      maxLength: 256,
                      placeholder: "https://callback.example.com（不含 /api）",
                    },
                    { name: "relayScope", label: "授权范围", options: WECHAT_SCOPES },
                    {
                      name: "relayClientId",
                      label: "Client ID",
                      optional: true,
                      maxLength: 128,
                      placeholder: "登录应用签发的 Client ID",
                    },
                    {
                      name: "relayClientSecret",
                      label: "Client Secret",
                      type: "password",
                      optional: true,
                      maxLength: 256,
                      placeholder: data.relaySecretConfigured
                        ? "已配置，输入新值可覆盖"
                        : "登录应用签发的 Client Secret",
                    },
                  ]}
                />
                {data.relaySecretConfigured && (
                  <label className="op-inline">
                    <input type="checkbox" name="clearRelaySecret" />
                    清空已保存的第三方 Client Secret
                  </label>
                )}
                <div className="settings-callback">
                  <div>
                    <strong>业务回调地址（redirect_uri）</strong>
                    <code>{fullCallback}</code>
                    <small>请填写到第三方回调系统的「登录应用」中。</small>
                  </div>
                  <CopyButton text={fullCallback} label="复制回调地址" />
                </div>
              </fieldset>
            </Form>
          );
        }}
      </Load>
    </Panel>
  );
}

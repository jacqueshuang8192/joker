import React from "react";
import { Load, Panel, useLoad } from "./ui";
import { Form } from "./controls";
import { request } from "./api";

/**
 * 运营设置 → 在线客服与工单全局配置面板：
 * 控制客户端客服中心总开关、在线聊天与自助提单开关、欢迎语、服务时间、外链及常见问题快捷问答。
 */
export function SupportSettingsPanel() {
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
              {
                name: "enabled",
                label: "客服中心总开关",
                options: { true: "开启", false: "关闭" },
              },
              {
                name: "onlineChatEnabled",
                label: "在线客服实时对话",
                options: { true: "开启", false: "关闭" },
              },
              {
                name: "ticketEnabled",
                label: "玩家自助提交工单",
                options: { true: "开启", false: "关闭" },
              },
              { name: "serviceTitle", label: "客服中心标题", maxLength: 64 },
              {
                name: "serviceHours",
                label: "人工服务时间",
                maxLength: 120,
                placeholder: "如：每日 09:00 - 24:00",
              },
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
              {
                name: "offlineMessage",
                label: "客服关闭 / 暂忙提示语",
                type: "textarea",
                maxLength: 500,
              },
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

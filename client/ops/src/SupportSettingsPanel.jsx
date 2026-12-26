import React, { useState } from "react";
import { Action, Button, Load, Message, Panel, Table, useLoad, useTask } from "./ui";
import { Dialog, Form, Tabs, numberField } from "./controls";
import { request } from "./api";
import { confirmAction, notify } from "./feedback";

const SCOPE_LABELS = {
  both: "在线客服 + 工单共用",
  chat: "仅在线客服接待台",
  case: "仅工单处理台",
};

/**
 * 独立的快捷回复话术库管理区块：
 * 仅调用 support-quick-replies 接口（后端同时向 tickets 与 settings 岗位授权），
 * 因此既可嵌入「运营设置」，也可在「在线客服接待台」与「工单处理台」弹窗中由一线客服直接维护。
 */
export function QuickReplyManager({ initialScope = "both", onChanged }) {
  const quickState = useLoad("support-quick-replies");
  const [editingReply, setEditingReply] = useState(null);
  const [scopeFilter, setScopeFilter] = useState("all");
  const [keyword, setKeyword] = useState("");
  const deleteTask = useTask();

  async function removeReply(row) {
    const ok = await confirmAction({
      title: "删除快捷回复",
      message: `确认删除快捷回复「${row.title}」？`,
      confirmLabel: "确认删除",
      danger: true,
    });
    if (!ok) return;
    await deleteTask.run(async () => {
      await request("support-quick-replies/" + row.id + "/delete", {});
      quickState.reload();
      onChanged?.();
      notify("已删除快捷回复。");
    });
  }

  return (
    <div className="op-stack">
      <div className="split-line">
        <p className="op-note">
          支持按「在线客服 / 工单处理 / 共用」配置标准话术与分组，保存后立即同步到接待台底部快捷胶囊。
        </p>
        <Button
          theme="solid"
          onClick={() =>
            setEditingReply({
              scope: initialScope || "both",
              category: initialScope === "case" ? "工单回复" : "通用",
              sort_order: 10,
            })
          }
        >
          新增快捷话术
        </Button>
      </div>

      <div className="op-subbar">
        <Tabs
          label="场景筛选"
          items={{
            all: "全部场景",
            both: "共用",
            chat: "仅在线客服",
            case: "仅工单",
          }}
          value={scopeFilter}
          onChange={setScopeFilter}
        />
        <div className="filter-input">
          <input
            type="search"
            value={keyword}
            onChange={(e) => setKeyword(e.target.value)}
            maxLength={64}
            placeholder="筛选分组、短标题或正文…"
            aria-label="筛选快捷话术"
          />
          {keyword && (
            <Action size="small" onClick={() => setKeyword("")}>
              清除
            </Action>
          )}
        </div>
      </div>

      <Message value={deleteTask.message} onClose={deleteTask.clearMessage} />

      <Load state={quickState}>
        {(rows) => {
          const kw = keyword.trim().toLowerCase();
          const filtered = rows.filter((r) => {
            if (scopeFilter !== "all" && r.scope !== scopeFilter) return false;
            if (!kw) return true;
            return (
              String(r.category || "").toLowerCase().includes(kw) ||
              String(r.title || "").toLowerCase().includes(kw) ||
              String(r.content || "").toLowerCase().includes(kw)
            );
          });
          return (
          <Table
            title="快捷回复模板"
            rows={filtered.map((r) => ({
              ...r,
              scope_label: SCOPE_LABELS[r.scope] || r.scope,
            }))}
            columns={["sort_order", "scope_label", "category", "title", "content", "updated_by"]}
            labels={{
              sort_order: "排序",
              scope_label: "适用场景",
              category: "话术分组",
              title: "按钮短标题",
              content: "回复正文",
              updated_by: "最后修改",
            }}
            empty="尚未配置快捷回复模板。"
            action={(row) => (
              <div className="op-inline">
                <Action onClick={() => setEditingReply(row)}>编辑</Action>
                <Action
                  danger
                  disabled={deleteTask.busy}
                  onClick={() => removeReply(row)}
                >
                  删除
                </Action>
              </div>
            )}
          />
          );
        }}
      </Load>

      {editingReply && (
        <Dialog
          title={editingReply.id ? "编辑快捷话术" : "新增快捷话术"}
          note="注：适用于工单或共用的话术正文上限 500 字；仅在线客服接待台专属话术上限 1000 字。"
          onClose={() => setEditingReply(null)}
        >
          <Form
            initial={{
              scope: editingReply.scope || initialScope || "both",
              category: editingReply.category || "通用",
              title: editingReply.title || "",
              content: editingReply.content || "",
              sortOrder: editingReply.sort_order ?? 10,
            }}
            fields={[
              {
                name: "scope",
                label: "适用场景",
                options: SCOPE_LABELS,
              },
              {
                name: "category",
                label: "话术分组",
                maxLength: 32,
                placeholder: "如：充值对账、账号申诉、结单结论",
              },
              {
                name: "title",
                label: "按钮短标题",
                maxLength: 64,
                placeholder: "显示在快捷栏胶囊上的简短标题",
              },
              {
                name: "content",
                label: "回复正文",
                type: "textarea",
                maxLength: 1000,
              },
              numberField("sortOrder", "显示排序（越小越靠前）", -9999, 99999),
            ]}
            submit="保存话术"
            close={() => setEditingReply(null)}
            onSave={(d) => {
              const maxLen = d.scope === "chat" ? 1000 : 500;
              if (String(d.content || "").trim().length > maxLen) {
                throw new Error(
                  "适用工单的快捷话术正文不能超过 500 字（仅在线客服专属话术支持 1000 字）。",
                );
              }
              return request("support-quick-replies", {
                id: editingReply.id ?? null,
                scope: d.scope,
                category: d.category,
                title: d.title,
                content: d.content,
                sortOrder: Number(d.sortOrder || 0),
              });
            }}
            onDone={() => {
              setEditingReply(null);
              quickState.reload();
              onChanged?.();
              notify("快捷回复话术已保存。");
            }}
          />
        </Dialog>
      )}
    </div>
  );
}

/** 供在线客服接待台与工单处理台直接呼出的快捷话术管理宽弹窗。 */
export function QuickReplyManagerModal({ initialScope = "both", onClose, onChanged }) {
  return (
    <Dialog
      wide
      title="管理客服快捷回复话术"
      note="新增或修改的话术将实时应用到在线客服接待台与工单处理台。"
      onClose={onClose}
    >
      <QuickReplyManager initialScope={initialScope} onChanged={onChanged} />
    </Dialog>
  );
}

/**
 * 运营设置 → 在线客服与工单全局配置面板：
 * 1) 控制客户端客服中心总开关、在线聊天与自助提单开关、欢迎语、服务时间、外链及常见问题快捷问答；
 * 2) 管理客服人员在「在线客服接待台」与「工单处理台」使用的一键快捷回复话术库。
 */
export function SupportSettingsPanel() {
  const state = useLoad("support-config");

  return (
    <div className="op-stack">
      <Panel
        title="在线客服与工单配置"
        hint="配置客户端客服中心开关、人工服务时间、欢迎语、外部客服链接与常见问题快捷回复。保存后立即对客户端生效。"
      >
        <Load state={state}>
          {(data) => (
            <Form
              key={JSON.stringify(data)}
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
                notify("客服配置已保存。");
                return "客服配置已保存。";
              }}
            />
          )}
        </Load>
      </Panel>

      <Panel
        title="客服快捷回复话术库"
        hint="配置供客服人员在「在线客服接待台」与「工单处理台」底部一键填充的标准回复模板。"
      >
        <QuickReplyManager initialScope="both" />
      </Panel>
    </div>
  );
}

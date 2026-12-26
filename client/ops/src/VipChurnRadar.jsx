import React, { useState } from "react";
import { Action, Badge, Field, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Form, Tabs } from "./controls";
import { query, request } from "./api";
import { notify } from "./feedback";
import { broadcastSupportChange } from "./supportConstants";
import { PlayerProfile } from "./PlayerProfile";

const INACTIVE_TABS = { "7": "沉默 ≥ 7 天", "14": "沉默 ≥ 14 天", "30": "沉默 ≥ 30 天" };
const RISK_META = {
  high: { label: "高危流失", tone: "bad" },
  warn: { label: "中度预警", tone: "warn" },
  watch: { label: "轻度关注", tone: "info" },
};

export default function VipChurnRadar({ identity, navigate, RoomLookup, Tickets, ClubOverview }) {
  const [inactiveDays, setInactiveDays] = useState("14");
  const [minPaidCents, setMinPaidCents] = useState("10000");
  const [lookbackDays, setLookbackDays] = useState("365");
  const [accountState, setAccountState] = useState("normal");
  const [profileUid, setProfileUid] = useState(null);
  const [ticketTarget, setTicketTarget] = useState(null);

  const canViewPlayers = allowed(identity, "players");
  const canTickets = allowed(identity, "tickets");
  const roomLookup = RoomLookup && allowed(identity, "rooms") ? RoomLookup : undefined;

  const data = useLoad(
    query("workbench/finance/vip-churn", {
      inactiveDays,
      minPaidCents,
      lookbackDays,
      accountState,
      limit: 100,
    }),
  );

  const summary = data.data?.summary || {};
  const rows = data.data?.rows || [];
  const showTickets = Boolean(data.data?.canViewTickets);

  const columns = [
    "risk_level",
    "uid",
    "nick_name",
    "lifetime_paid_yuan",
    "order_count",
    "inactive_days",
    "last_active_at",
    "last_paid_at",
    "last_login_at",
    "last_play_at",
    "banned",
    ...(showTickets ? ["open_case_count"] : []),
  ];

  return (
    <Panel
      title="VIP 高价值玩家留存与流失预警雷达"
      hint={`筛选近 ${lookbackDays} 天累计付费达标但已连续沉默 ≥ ${inactiveDays} 天的高价值玩家，支持一键查阅档案与发起回访工单。`}
      action={
        <div className="op-inline">
          <Tabs label="沉默天数" items={INACTIVE_TABS} value={inactiveDays} onChange={setInactiveDays} />
          <a
            className="op-link"
            href={query("workbench/finance/vip-churn.csv", {
              inactiveDays,
              minPaidCents,
              lookbackDays,
              accountState,
            })}
            download
          >
            导出 CSV
          </a>
          <Action onClick={data.reload}>刷新</Action>
        </div>
      }
    >
      <div className="op-filter">
        <Field label="历史付费门槛">
          <select value={minPaidCents} onChange={(e) => setMinPaidCents(e.target.value)}>
            <option value="10000">≥ ¥100</option>
            <option value="50000">≥ ¥500</option>
            <option value="100000">≥ ¥1,000</option>
            <option value="500000">≥ ¥5,000</option>
          </select>
        </Field>
        <Field label="订单回溯窗口">
          <select value={lookbackDays} onChange={(e) => setLookbackDays(e.target.value)}>
            <option value="90">近 90 天</option>
            <option value="180">近 180 天</option>
            <option value="365">近 365 天</option>
          </select>
        </Field>
        <Field label="账号状态">
          <select value={accountState} onChange={(e) => setAccountState(e.target.value)}>
            <option value="normal">仅正常账号（可挽回）</option>
            <option value="all">全部账号</option>
            <option value="banned">仅已封禁</option>
          </select>
        </Field>
      </div>

      <Load state={data}>
        {() => (
          <div className="op-stack">
            <SummaryStrip
              label="VIP 流失预警概览"
              items={[
                {
                  key: "total",
                  label: "预警 VIP 人数",
                  value: summary.totalAtRisk ?? 0,
                  tone: Number(summary.totalAtRisk || 0) > 0 ? "warn" : "good",
                },
                {
                  key: "high",
                  label: "高危流失",
                  value: summary.highRiskCount ?? 0,
                  tone: Number(summary.highRiskCount || 0) > 0 ? "bad" : "good",
                },
                {
                  key: "paid",
                  label: "涉及历史付费总额",
                  value: `¥${summary.totalPaidAtRiskYuan ?? "0.00"}`,
                  tone: "info",
                },
                ...(showTickets
                  ? [
                      {
                        key: "cases",
                        label: "进行中回访/工单",
                        value: summary.openCaseTotal ?? 0,
                        tone: "muted",
                      },
                    ]
                  : []),
              ]}
            />
            <Table
              title="沉默高付费 VIP 名单"
              rows={rows}
              columns={columns}
              empty="当前阈值下未发现沉默流失 VIP 玩家。"
              labels={{
                risk_level: "风险等级",
                uid: "玩家 UID",
                nick_name: "昵称",
                lifetime_paid_yuan: "累计付费（元）",
                order_count: "付费笔数",
                inactive_days: "沉默天数",
                last_active_at: "最近活跃时间",
                last_paid_at: "最近付费时间",
                last_login_at: "最近登录时间",
                last_play_at: "最近对局时间",
                banned: "账号状态",
                open_case_count: "进行中工单",
              }}
              renderers={{
                risk_level: (v) => {
                  const meta = RISK_META[v] || RISK_META.watch;
                  return <Badge tone={meta.tone}>{meta.label}</Badge>;
                },
                uid: (v) =>
                  v && canViewPlayers ? (
                    <Action onClick={() => setProfileUid(String(v))}>{v}</Action>
                  ) : (
                    v || "—"
                  ),
                lifetime_paid_yuan: (v) => `¥${v ?? "0.00"}`,
                inactive_days: (v) => `${v ?? 0} 天`,
                banned: (v) => (
                  <Badge tone={v ? "bad" : "good"}>{v ? "已封禁" : "正常"}</Badge>
                ),
                open_case_count: (v, r) =>
                  Number(v || 0) > 0 && r.latest_case_id && navigate ? (
                    <Action
                      onClick={() =>
                        navigate("tickets", { tab: "cases", caseId: r.latest_case_id })
                      }
                    >
                      {v} 条（查看）
                    </Action>
                  ) : (
                    v ?? 0
                  ),
              }}
              action={
                canViewPlayers || canTickets || (showTickets && Boolean(navigate))
                  ? (row) => (
                      <div className="op-inline">
                        {canViewPlayers && (
                          <Action onClick={() => setProfileUid(String(row.uid))}>玩家档案</Action>
                        )}
                        {canTickets && (
                          <Action onClick={() => setTicketTarget(row)}>创建回访工单</Action>
                        )}
                        {showTickets && row.latest_case_id && navigate && (
                          <Action
                            onClick={() =>
                              navigate("tickets", { tab: "cases", caseId: row.latest_case_id })
                            }
                          >
                            查看工单
                          </Action>
                        )}
                      </div>
                    )
                  : undefined
              }
            />
          </div>
        )}
      </Load>

      {profileUid && canViewPlayers && (
        <Dialog wide title={"玩家服务档案 · UID " + profileUid} onClose={() => setProfileUid(null)}>
          <PlayerProfile
            uid={profileUid}
            identity={identity}
            RoomLookup={roomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
            navigate={navigate}
          />
        </Dialog>
      )}

      {ticketTarget && canTickets && (
        <Dialog
          title={`创建 VIP 回访工单 · UID ${ticketTarget.uid}`}
          onClose={() => setTicketTarget(null)}
        >
          <Form
            submit="创建回访工单"
            close={() => setTicketTarget(null)}
            initial={{
              title: `VIP 流失回访 · UID ${ticketTarget.uid}`,
              contact: "",
              description: `历史付费 ¥${ticketTarget.lifetime_paid_yuan}（共 ${ticketTarget.order_count} 笔），已连续沉默 ${ticketTarget.inactive_days} 天（最近活跃 ${ticketTarget.last_active_at || "未知"}），请客服联系回访关怀并记录反馈。`,
            }}
            fields={[
              { name: "title", label: "工单标题", maxLength: 100 },
              { name: "contact", label: "联系方式/备注（可选）", maxLength: 64, optional: true },
              {
                name: "description",
                label: "回访工单内容",
                type: "textarea",
                maxLength: 1000,
              },
            ]}
            onSave={async (v) => {
              await request("cases", {
                uid: Number(ticketTarget.uid),
                category: "VIP回访",
                title: v.title,
                contact: v.contact,
                description: v.description,
              });
              broadcastSupportChange();
              notify("已创建 VIP 回访工单");
              setTicketTarget(null);
              data.reload();
            }}
          />
        </Dialog>
      )}
    </Panel>
  );
}

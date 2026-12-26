import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { PlayerProfile } from "./PlayerProfile";

const WINDOWS = { "7": "近 7 天", "14": "近 14 天", "30": "近 30 天" };
const SUB_TABS = {
  loginAnomalies: "多端与高频登录异常",
  authFailures: "短信锁定与微信中转故障",
  hygiene: "认证因子与恢复码卫生",
  interventions: "账号安全处置复盘",
};

function fmtNum(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return Number(v).toLocaleString("zh-CN");
}

function fmtPct(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return `${Number(v).toFixed(1)}%`;
}

/**
 * 玩家账号安全卫生、认证通道故障（短信防爆破锁定 / 微信中转报错聚类）与多端登录异常雷达。
 * 严禁返回或展示密码哈希、恢复码哈希或明文手机号，零财务字段，100% support 安全。
 */
export default function PlayerSecurityRadar({
  identity,
  RoomLookup = null,
  Tickets = null,
  ClubOverview = null,
  navigate = null,
}) {
  const [days, setDays] = useState("14");
  const [section, setSection] = useState("loginAnomalies");
  const [onlyRisk, setOnlyRisk] = useState(false);
  const [profileUid, setProfileUid] = useState(null);

  const state = useLoad(query("workbench/players/security-radar", { days }));
  const canPlayers = allowed(identity, "players");
  const stableRoomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;

  function switchSection(next, nextRisk = false) {
    setSection(next);
    setOnlyRisk(nextRisk);
  }

  function forceRefresh() {
    state.reload(false, query("workbench/players/security-radar", { days, refresh: "true" }));
  }

  return (
    <div className="op-stack">
      <Panel
        title="玩家账号安全卫生、认证故障与登录异常雷达"
        hint="从凭据恢复保护覆盖率、短信验证码锁定与微信中转错误聚类、多端高频登录脉冲及高危安全处置频次四个维度排查账号安全风险（全程脱敏，不含任何凭据原文）。"
        action={
          <div className="op-inline" style={{ flexWrap: "wrap" }}>
            <Tabs label="统计窗口" items={WINDOWS} value={days} onChange={setDays} />
            <a
              className="op-link"
              href={query("workbench/players/security-radar.csv", { days, section })}
              download
            >
              导出当前分区（CSV）
            </a>
            <Action onClick={forceRefresh}>刷新态势</Action>
          </div>
        }
      >
        <Load state={state}>
          {(data) => {
            const sum = data.summary || {};
            const anomalyRows = (data.loginAnomalies || []).filter(
              (r) => !onlyRisk || r.risk === "high",
            );
            const authFailRows = (data.authFailures || []).filter(
              (r) => !onlyRisk || r.status === "locked",
            );
            const hygieneRows = data.hygiene || [];
            const interventionRows = (data.interventions || []).filter(
              (r) => !onlyRisk || Boolean(r.repeatAlert),
            );

            const authFailHasAction = canPlayers && authFailRows.some((r) => Boolean(r.uid));

            return (
              <div className="op-stack">
                <SummaryStrip
                  label="玩家账号安全核心指标"
                  items={[
                    {
                      key: "anomalies",
                      label: "多端/高频登录异常",
                      value: `${fmtNum(sum.loginAnomalyCount)} 人（高危 ${fmtNum(sum.highRiskLoginAnomalies)}）`,
                      hint: `登录样本 ${fmtNum(sum.loginSampleSize)} 条${sum.loginSampleTruncated ? "（近2万尾窗）" : ""}`,
                      tone: Number(sum.highRiskLoginAnomalies) > 0 ? "bad" : Number(sum.loginAnomalyCount) > 0 ? "warn" : "good",
                      active: section === "loginAnomalies",
                      onClick: () => switchSection("loginAnomalies"),
                    },
                    {
                      key: "auth",
                      label: "短信锁定 / 微信中转失败",
                      value: `${fmtNum(sum.phoneLockedCount)} 锁 / ${fmtNum(sum.relayFailed)} 错`,
                      hint: `高失败短信 ${fmtNum(sum.phoneHighFailCount)} · 微信中转失败率 ${fmtPct(sum.relayFailRatePct)}（总 ${fmtNum(sum.relayTotal)}） · 孤立占位 ${fmtNum(sum.wechatOrphanReservations)}`,
                      tone:
                        Number(sum.phoneLockedCount) > 0 || Number(sum.relayFailed) > 0
                          ? "bad"
                          : Number(sum.phoneHighFailCount) > 0
                            ? "warn"
                            : "good",
                      active: section === "authFailures",
                      onClick: () => switchSection("authFailures"),
                    },
                    {
                      key: "hygiene",
                      label: "多因子保护率 / 无保护单因子",
                      value: `${fmtPct(sum.multiFactorPct)} / ${fmtNum(sum.unprotectedSingleFactor)} 人`,
                      hint: `抽样真人 ${fmtNum(sum.sampledRealPlayers)} · 恢复码 ${fmtPct(sum.recoveryCodePct)} · 手机 ${fmtPct(sum.phoneBoundPct)} · 微信 ${fmtPct(sum.wechatBoundPct)}`,
                      tone: Number(sum.unprotectedSingleFactor) > 0 ? "warn" : "good",
                      active: section === "hygiene",
                      onClick: () => switchSection("hygiene"),
                    },
                    {
                      key: "interventions",
                      label: "安全处置事件 / 重复处置账号",
                      value: `${fmtNum(sum.interventionEvents)} 次 / ${fmtNum(sum.repeatInterventionPlayers)} 人`,
                      hint: "涵盖重置密码恢复码、解绑微信、强踢下线与封禁解封",
                      tone: Number(sum.repeatInterventionPlayers) > 0 ? "warn" : "info",
                      active: section === "interventions",
                      onClick: () => switchSection("interventions"),
                    },
                  ]}
                />

                <div className="split-line">
                  <Tabs
                    label="安全雷达分区"
                    items={SUB_TABS}
                    badges={{
                      loginAnomalies: Number(sum.highRiskLoginAnomalies || 0),
                      authFailures:
                        Number(sum.phoneLockedCount || 0) +
                        Number(sum.phoneHighFailCount || 0) +
                        Number(sum.relayFailed || 0),
                      interventions: Number(sum.repeatInterventionPlayers || 0),
                    }}
                    badgeTones={{
                      loginAnomalies: Number(sum.highRiskLoginAnomalies || 0) > 0 ? "danger" : "muted",
                      authFailures:
                        Number(sum.phoneLockedCount || 0) + Number(sum.relayFailed || 0) > 0
                          ? "danger"
                          : Number(sum.phoneHighFailCount || 0) > 0
                            ? "warn"
                            : "muted",
                      interventions: Number(sum.repeatInterventionPlayers || 0) > 0 ? "warn" : "muted",
                    }}
                    value={section}
                    onChange={(v) => switchSection(v, false)}
                  />
                  {section !== "hygiene" && (
                    <Action onClick={() => setOnlyRisk((v) => !v)}>
                      {onlyRisk ? "显示全部" : "仅看高危/锁定项"}
                    </Action>
                  )}
                </div>

                {section === "loginAnomalies" && (
                  <Table
                    title="多端设备跳变、24h 登录脉冲与 IP 漂移监控"
                    rows={anomalyRows}
                    columns={[
                      "uid",
                      "nickName",
                      "banned",
                      "windowLogins",
                      "logins24h",
                      "distinctDevices",
                      "registerIp",
                      "lastLogonIp",
                      "interventionCount",
                      "flags",
                      "riskLabel",
                      "lastLoginAt",
                    ]}
                    labels={{
                      uid: "玩家UID",
                      nickName: "昵称",
                      banned: "状态",
                      windowLogins: "窗口登录",
                      logins24h: "24h登录",
                      distinctDevices: "设备类数",
                      registerIp: "注册IP",
                      lastLogonIp: "最近登录IP",
                      interventionCount: "安全处置",
                      flags: "异常特征",
                      riskLabel: "风险级别",
                      lastLoginAt: "最近登录",
                    }}
                    renderers={{
                      banned: (v) => <Badge tone={v ? "bad" : "good"}>{v ? "封禁" : "正常"}</Badge>,
                      riskLabel: (v, r) => <Badge tone={r.risk === "high" ? "bad" : "warn"}>{v}</Badge>,
                    }}
                    action={
                      canPlayers
                        ? (r) => (
                            <div className="op-inline">
                              <Action onClick={() => setProfileUid(String(r.uid))}>玩家档案</Action>
                              {navigate && (
                                <Action onClick={() => navigate("players", { tab: "relations", uid: String(r.uid) })}>
                                  关联图谱
                                </Action>
                              )}
                            </div>
                          )
                        : undefined
                    }
                    empty="窗口内未检测到多端异常或高频登录脉冲账号。"
                  />
                )}

                {section === "authFailures" && (
                  <Table
                    title="短信防爆破锁定与微信中转错误聚类"
                    rows={authFailRows}
                    columns={["channel", "uid", "failures", "statusLabel", "detail", "occurredAt"]}
                    labels={{
                      channel: "认证通道",
                      uid: "玩家UID",
                      failures: "失败/触发次数",
                      statusLabel: "告警状态",
                      detail: "错误详情",
                      occurredAt: "发生时间",
                    }}
                    renderers={{
                      statusLabel: (v, r) => (
                        <Badge tone={r.status === "locked" ? "bad" : "warn"}>{v}</Badge>
                      ),
                    }}
                    action={
                      authFailHasAction
                        ? (r) =>
                            r.uid ? (
                              <Action onClick={() => setProfileUid(String(r.uid))}>玩家档案</Action>
                            ) : null
                        : undefined
                    }
                    empty="当前无活跃短信锁定或微信中转报错聚类。"
                  />
                )}

                {section === "hygiene" && (
                  <Table
                    title={`抽样活跃真人账号认证因子分布（共 ${fmtNum(sum.sampledRealPlayers)} 人）`}
                    rows={hygieneRows}
                    columns={["label", "playerCount", "sharePct", "statusLabel"]}
                    labels={{
                      label: "认证保护层级",
                      playerCount: "玩家数",
                      sharePct: "占比",
                      statusLabel: "评估结论",
                    }}
                    renderers={{
                      sharePct: (v) => fmtPct(v),
                      statusLabel: (v, r) => (
                        <Badge tone={r.status === "healthy" ? "good" : r.status === "warn" ? "warn" : "info"}>
                          {v}
                        </Badge>
                      ),
                    }}
                  />
                )}

                {section === "interventions" && (
                  <Table
                    title="玩家账号高危安全处置复盘（重置密码/解绑微信/强踢/封禁）"
                    rows={interventionRows}
                    columns={[
                      "uid",
                      "nickName",
                      "banned",
                      "interventionCount",
                      "actions",
                      "lastOperator",
                      "lastActionAt",
                      "repeatAlert",
                    ]}
                    labels={{
                      uid: "玩家UID",
                      nickName: "昵称",
                      banned: "状态",
                      interventionCount: "处置次数",
                      actions: "涉及动作",
                      lastOperator: "最近经办",
                      lastActionAt: "最近处置时间",
                      repeatAlert: "重复处置",
                    }}
                    renderers={{
                      banned: (v) => <Badge tone={v ? "bad" : "good"}>{v ? "封禁" : "正常"}</Badge>,
                      repeatAlert: (v) => (
                        <Badge tone={v ? "warn" : "muted"}>{v ? "重复处置预警" : "单次"}</Badge>
                      ),
                    }}
                    action={
                      canPlayers
                        ? (r) => (
                            <div className="op-inline">
                              <Action onClick={() => setProfileUid(String(r.uid))}>玩家档案</Action>
                              {navigate && (
                                <Action onClick={() => navigate("players", { tab: "relations", uid: String(r.uid) })}>
                                  关联图谱
                                </Action>
                              )}
                            </div>
                          )
                        : undefined
                    }
                    empty="窗口内暂无针对玩家账号的安全处置审计记录。"
                  />
                )}
              </div>
            );
          }}
        </Load>
      </Panel>

      {profileUid && canPlayers && (
        <Dialog wide title={"玩家服务档案 · UID " + profileUid} onClose={() => setProfileUid(null)}>
          <PlayerProfile
            uid={profileUid}
            identity={identity}
            RoomLookup={stableRoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
            navigate={navigate}
          />
        </Dialog>
      )}
    </div>
  );
}

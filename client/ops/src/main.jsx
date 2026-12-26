import "@douyinfe/semi-ui/react19-adapter";
import React, { useEffect, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import Input from "@douyinfe/semi-ui/lib/es/input/index.js";
import {
  Action,
  Brand,
  Button,
  Field,
  Glyph,
  Load,
  Loading,
  Message,
  PasswordInput,
  Table,
  descriptions,
  names,
  nav,
  useLoad,
  useTask,
} from "./ui";
import { request, resetRequests, setExpiryHandler } from "./api";
import { Dialog, Form } from "./controls";
import { notify } from "./feedback";
import Business, { PublicArticle } from "./Business";
import Agency from "./Agency";
import { DutyDesk } from "./DutyDesk";
import RiskRadar, { hasRiskRadarPermission } from "./RiskRadar";
import TrendCharts, { hasTrendPermission } from "./TrendCharts";
import { CommandPalette, clearCommandHistory } from "./CommandPalette";
import { ConfirmHost, ToastHost } from "./feedback";
import artwork from "../art/table.webp";
import "./style.css";
import "./forms.css";
import "./tables.css";

/** 运营后台与代理工作台共用的登录页面（支持双向切换登录入口）。 */
function Login({ enter, agent, onMode }) {
  const [name, setName] = useState(""),
    [password, setPassword] = useState("");
  const task = useTask();
  function submit(e) {
    e.preventDefault();
    task.run(async () => {
      if (!name.trim() || !password) throw new Error("请输入账号和密码。");
      const result = await request(agent ? "agency/login" : "login", {
        username: name.trim(),
        password,
      });
      setPassword("");
      enter(result);
    });
  }
  return (
    <main className="login-shell">
      <div className="login-art">
        <Brand />
        <div className="photo-wrap">
          <img src={artwork} alt="黑桃纸牌与牌桌筹码" fetchPriority="high" />
        </div>
        <div className="art-heading">
          <h1>游戏运营中心</h1>
        </div>
      </div>
      <section className="login-side">
        <div className="login-form">
          <h2>{agent ? "代理登录" : "登录工作台"}</h2>
          <p className="login-lead">
            {agent
              ? "使用已启用的代理账号查看下级和收入。"
              : "使用运营账号进入千玺游戏工作台。"}
          </p>
          <form onSubmit={submit}>
            <Field label={agent ? "代理账号" : "运营账号"}>
              <Input
                autoComplete="username"
                name="username"
                placeholder={agent ? "请输入代理账号" : "请输入运营账号"}
                value={name}
                onChange={setName}
                required
                prefix={<Glyph name="players" />}
              />
            </Field>
            <Field label="密码">
              <PasswordInput
                name="password"
                autoComplete="current-password"
                placeholder="请输入密码"
                value={password}
                onChange={setPassword}
                required
                prefix={<Glyph name="lock" />}
              />
            </Field>
            <Message value={task.message} />
            <Button
              block
              theme="solid"
              htmlType="submit"
              disabled={task.busy}
              icon={<Glyph name="arrow" />}
              iconPosition="right"
            >
              {task.busy ? "正在登录" : "登录"}
            </Button>
          </form>
          <div className="login-switch">
            <Action onClick={onMode}>
              {agent ? "切换至运营登录" : "代理登录入口"}{" "}
              <Glyph name="chevron" />
            </Action>
          </div>
          <div className="session-note">
            <Glyph name="lock" /> 闲置 30 分钟后自动退出
          </div>
        </div>
      </section>
    </main>
  );
}
/** 运营总览顶部关键指标卡定义：[中文标题, 点击跳转目标页签, 附加子页签参数, 图标名, 格式化方式]。 */
const metrics = {
  todayPaidAmount: ["今日实收（元）", "orders", { status: "paid", today: true }, "ledger", "money"],
  todayPaidOrders: ["今日已付笔数", "orders", { status: "paid", today: true }, "orders", "int"],
  todayNewUsers: ["今日新增玩家", "players", null, "players", "int"],
  members: ["累计注册玩家", "players", null, "players", "int"],
  unreadChats: ["待回复客服", "tickets", { tab: "chat" }, "tickets", "int"],
  cases: ["待处理工单", "tickets", { tab: "cases" }, "tickets", "int"],
  pendingCardReviews: ["待复核派卡", "issueReview", null, "issueReview", "int"],
  pendingRedemptions: ["待发放兑换", "fulfill", null, "fulfill", "int"],
  pendingAgents: ["待审代理", "agents", { tab: "applications" }, "agents", "int"],
  pendingAgentSettlements: ["待批分佣结算", "ledger", { tab: "settlements" }, "ledger", "int"],
  orders: ["待支付订单", "orders", { status: "pending" }, "orders", "int"],
  clubs: ["俱乐部", "clubs", null, "clubs", "int"],
};

/** 运营工作台总览首页：展示核心业务指标卡、近 7 日充值趋势、值班待办、近期审计操作与高频快捷入口。 */
function Overview({ identity, navigate }) {
  const stats = useLoad("workbench/overview");
  const hasAudit = identity.permissions.includes("audit");
  const audit = useLoad(hasAudit ? "audit?limit=5" : null);
  const quickLinks = [
    "rooms",
    "players",
    "orders",
    "tickets",
    ...Object.keys(names),
  ];
  const links = [...new Set(quickLinks)]
    .filter((key) => key !== "overview" && identity.permissions.includes(key))
    .slice(0, 4);
  return (
    <>
      <Load state={stats}>
        {(data) => {
          const trend = Array.isArray(data.last7Days) ? data.last7Days : [];
          const maxAmount = Math.max(
            1,
            ...trend.map((d) => Number(d.paidAmount) || 0),
          );
          const urgentItems = [
            identity.permissions.includes("tickets") && Number(data.unreadChats) > 0 && {
              key: "unreadChats",
              tone: "bad",
              label: `待回复客服 ${data.unreadChats} 条`,
              onClick: () => navigate("tickets", { tab: "chat" }),
            },
            identity.permissions.includes("tickets") && Number(data.cases) > 0 && {
              key: "cases",
              tone: "warn",
              label: `待处理工单 ${data.cases} 笔`,
              onClick: () => navigate("tickets", { tab: "cases" }),
            },
            identity.permissions.includes("issueReview") && Number(data.pendingCardReviews) > 0 && {
              key: "reviews",
              tone: "warn",
              label: `待复核大额派卡 ${data.pendingCardReviews} 笔`,
              onClick: () => navigate("issueReview"),
            },
            identity.permissions.includes("ledger") && Number(data.pendingAgentSettlements) > 0 && {
              key: "settlements",
              tone: "warn",
              label: `待批分佣结算 ${data.pendingAgentSettlements} 笔`,
              onClick: () => navigate("ledger", { tab: "settlements" }),
            },
            (identity.permissions.includes("fulfill") || identity.permissions.includes("content")) &&
              Number(data.pendingRedemptions) > 0 && {
                key: "redemptions",
                tone: "info",
                label: `待发放积分兑换 ${data.pendingRedemptions} 笔`,
                onClick: () =>
                  navigate(
                    identity.permissions.includes("fulfill") ? "fulfill" : "content",
                    identity.permissions.includes("fulfill") ? null : { tab: "fulfillment" },
                  ),
              },
            identity.permissions.includes("agents") && Number(data.pendingAgents) > 0 && {
              key: "agents",
              tone: "info",
              label: `待审核代理 ${data.pendingAgents} 人`,
              onClick: () => navigate("agents", { tab: "applications" }),
            },
          ].filter(Boolean);
          return (
            <>
              {urgentItems.length > 0 && (
                <section className="sla-risk-strip" aria-label="即时待办提醒">
                  <span className="sla-risk-title">即时待办</span>
                  <div className="sla-risk-pills">
                    {urgentItems.map((item) => (
                      <button
                        key={item.key}
                        type="button"
                        className={"sla-risk-pill is-" + item.tone}
                        onClick={item.onClick}
                      >
                        {item.label}
                      </button>
                    ))}
                  </div>
                </section>
              )}
              <section className="stat-strip" aria-label="运营概况">
                {Object.entries(metrics)
                  .filter(([key]) => key in data)
                  .map(([key, [label, target, navOptions, iconName, fmt]]) => {
                    let actualTarget = target;
                    let actualOptions = navOptions;
                    if (!identity.permissions.includes(target)) {
                      if (target === "orders" && identity.permissions.includes("ledger")) {
                        actualTarget = "ledger";
                        actualOptions = { tab: "summary" };
                      } else if (target === "fulfill" && identity.permissions.includes("content")) {
                        actualTarget = "content";
                        actualOptions = { tab: "fulfillment" };
                      }
                    }
                    const canOpenTarget = identity.permissions.includes(actualTarget);
                    const content = (
                      <>
                        <span className="stat-label">
                          <Glyph name={iconName || target} />
                          {label}
                        </span>
                        <strong>
                          {fmt === "money"
                            ? "¥ " +
                              Number(data[key] || 0).toLocaleString("zh-CN", {
                                minimumFractionDigits: 2,
                                maximumFractionDigits: 2,
                              })
                            : Number(data[key] || 0).toLocaleString("zh-CN")}
                        </strong>
                      </>
                    );
                    return canOpenTarget ? (
                      <button
                        key={key}
                        className="stat"
                        onClick={() => navigate(actualTarget, actualOptions)}
                      >
                        {content}
                      </button>
                    ) : (
                      <div key={key} className="stat is-static">
                        {content}
                      </div>
                    );
                  })}
              </section>
              {hasTrendPermission(identity) ? (
                <TrendCharts identity={identity} navigate={navigate} />
              ) : trend.length > 0 ? (
                <section className="panel trend-panel" aria-label="近 7 日充值趋势">
                  <header className="split-line">
                    <div>
                      <h2>近 7 日实收趋势（北京时间）</h2>
                      <p>
                        今日付费人数{" "}
                        <strong>{Number(data.todayPayers || 0)}</strong> 人 ·
                        点击柱状条可前往订单中心核查明细
                      </p>
                    </div>
                    {identity.permissions.includes("ledger") && (
                      <Action onClick={() => navigate("ledger")}>
                        查看账务流水 <Glyph name="chevron" />
                      </Action>
                    )}
                  </header>
                  <div className="trend-bars">
                    {trend.map((pt) => {
                      const amt = Number(pt.paidAmount) || 0;
                      const pct = amt > 0 ? Math.max(8, Math.round((amt / maxAmount) * 100)) : 3;
                      return (
                        <button
                          type="button"
                          key={pt.day}
                          className="trend-bar-col"
                          onClick={() =>
                            identity.permissions.includes("orders")
                              ? navigate("orders", { status: "paid", day: pt.day })
                              : navigate("ledger", { tab: "summary" })
                          }
                          title={`${pt.day}：实收 ¥${amt.toFixed(2)}，${pt.orderCount} 笔，${pt.payerCount} 人付费`}
                        >
                          <span className="trend-bar-val">
                            ¥{amt.toLocaleString("zh-CN", { maximumFractionDigits: 0 })}
                          </span>
                          <span className="trend-bar-track">
                            <span
                              className={"trend-bar-fill" + (amt > 0 ? " is-active" : "")}
                              style={{ height: pct + "%" }}
                            />
                          </span>
                          <strong className="trend-bar-day">{pt.day.slice(5)}</strong>
                          <small className="trend-bar-sub">
                            {pt.orderCount}笔 / {pt.payerCount}人
                          </small>
                        </button>
                      );
                    })}
                  </div>
                </section>
              ) : null}
            </>
          );
        }}
      </Load>
      <DutyDesk identity={identity} navigate={navigate} />
      {hasRiskRadarPermission(identity) && (
        <RiskRadar identity={identity} navigate={navigate} collapsible />
      )}
      <div
        className={
          "overview-grid" + (hasAudit && links.length ? " has-audit" : "")
        }
      >
        {hasAudit && (
          <section className="panel activity">
            <header className="split-line">
              <h2>近期操作</h2>
              <Action onClick={() => navigate("audit")}>
                查看全部 <Glyph name="chevron" />
              </Action>
            </header>
            <Load state={audit}>
              {(rows) => (
                <Table
                  title="近期操作"
                  rows={rows.slice(0, 5)}
                  columns={["action", "operator_name", "subject", "created_at"]}
                  empty="暂无运营操作记录。"
                />
              )}
            </Load>
          </section>
        )}
        {links.length > 0 && (
          <section className="panel shortcuts">
            <header>
              <h2>常用操作</h2>
            </header>
            <div className="shortcut-list">
              {links.map((key) => (
                <button key={key} onClick={() => navigate(key)}>
                  <span className="shortcut-icon">
                    <Glyph name={key} />
                  </span>
                  <span className="shortcut-copy">
                    <strong>{names[key]}</strong>
                    <small>{descriptions[key]}</small>
                  </span>
                  <Glyph name="chevron" />
                </button>
              ))}
            </div>
          </section>
        )}
      </div>
    </>
  );
}

// 相同的权限菜单在桌面侧栏和手机抽屉中复用，避免两套导航出现差异。
function Navigation({ allowed, page, navigate, logout, close, badges = {} }) {
  return (
    <>
      <div className="rail-head">
        <Brand />
        {close && (
          <button className="close-menu" aria-label="收起菜单" onClick={close}>
            收起
          </button>
        )}
      </div>
      <nav aria-label="运营导航">
        {nav.map(([heading, items]) => {
          const links = items.filter(([key]) => allowed.has(key));
          if (!links.length) return null;
          return (
            <div className="nav-group" key={heading}>
              <h2>{heading}</h2>
              {links.map(([key, title]) => {
                const badge = badges[key];
                return (
                  <button
                    key={key}
                    aria-current={page === key ? "page" : undefined}
                    onClick={() => navigate(key)}
                  >
                    <Glyph name={key} />
                    <span className="nav-label">{title}</span>
                    {badge && badge.count > 0 && (
                      <span
                        className={"nav-badge is-" + (badge.tone || "warn")}
                        title={badge.title}
                      >
                        {badge.count > 99 ? "99+" : badge.count}
                      </span>
                    )}
                  </button>
                );
              })}
            </div>
          );
        })}
      </nav>
      <button className="logout" onClick={logout}>
        <Glyph name="exit" />
        退出登录
      </button>
    </>
  );
}

const compactMenu = "(max-width: 1000px)";
const DEFAULT_DOC_TITLE = document.title || "千玺游戏运营中心";
function Shell({ identity, logout }) {
  const allowed = new Set(["overview", ...identity.permissions]);
  const pollAlertsEnabled =
    allowed.has("tickets") ||
    allowed.has("issueReview") ||
    allowed.has("fulfill") ||
    allowed.has("content") ||
    allowed.has("agents") ||
    allowed.has("ledger");
  const current = () => {
    const key = window.location.hash.slice(1);
    return allowed.has(key) && names[key] ? key : "overview";
  };
  const [page, setPage] = useState(current);
  const [routeState, setRouteState] = useState(null);
  const navigatingRef = useRef(false);
  const [compact, setCompact] = useState(
    () => window.matchMedia(compactMenu).matches,
  );
  const [menu, setMenu] = useState(false);
  const [alerts, setAlerts] = useState({});
  const [pwdOpen, setPwdOpen] = useState(false);
  const [cmdOpen, setCmdOpen] = useState(false);
  const drawer = useRef(null);
  useEffect(() => {
    const query = window.matchMedia(compactMenu);
    const sync = () => {
      drawer.current?.close();
      setMenu(false);
      setCompact(query.matches);
    };
    sync();
    query.addEventListener("change", sync);
    return () => query.removeEventListener("change", sync);
  }, []);
  useEffect(() => {
    const sync = () => {
      if (!navigatingRef.current) {
        setRouteState(null);
      }
      navigatingRef.current = false;
      setPage(current());
      drawer.current?.close();
    };
    sync();
    window.addEventListener("hashchange", sync);
    // 身份或授权变更会重新挂载工作区。本次挂载期间，允许访问的路由固定。
    return () => window.removeEventListener("hashchange", sync);
  }, []);
  // 按当前岗位权限轮询轻量告警计数接口（workbench/alerts），同步侧栏多模块角标与浏览器标题提醒
  useEffect(() => {
    if (!pollAlertsEnabled) return;
    let active = true;
    const c = new AbortController();
    async function pollAlerts() {
      if (document.hidden || c.signal.aborted) return;
      try {
        const data = await request("workbench/alerts", undefined, c.signal);
        if (active && data) {
          setAlerts(data);
        }
      } catch {
        // 静默跳过偶发网络波动，避免干扰当前页面操作
      }
    }
    const onVisibility = () => {
      if (!document.hidden) pollAlerts();
    };
    pollAlerts();
    const timer = window.setInterval(pollAlerts, 25000);
    window.addEventListener("joker:support-updated", pollAlerts);
    document.addEventListener("visibilitychange", onVisibility);
    return () => {
      active = false;
      c.abort();
      window.clearInterval(timer);
      window.removeEventListener("joker:support-updated", pollAlerts);
      document.removeEventListener("visibilitychange", onVisibility);
      document.title = DEFAULT_DOC_TITLE;
    };
  }, [pollAlertsEnabled]);

  const unreadChats = Number(alerts.unreadChats) || 0;
  const staffUnreadCases = Number(alerts.staffUnreadCases) || 0;
  const openCases = Number(alerts.openCases) || 0;
  const pendingCardReviews = Number(alerts.pendingCardReviews) || 0;
  const pendingRedemptions = Number(alerts.pendingRedemptions) || 0;
  const pendingAgents = Number(alerts.pendingAgents) || 0;
  const pendingAgentSettlements = Number(alerts.pendingAgentSettlements) || 0;
  const urgentSupportTotal = unreadChats + staffUnreadCases;

  useEffect(() => {
    document.title =
      urgentSupportTotal > 0
        ? `【${urgentSupportTotal}条新消息】${DEFAULT_DOC_TITLE}`
        : DEFAULT_DOC_TITLE;
  }, [urgentSupportTotal]);

  const navSeqRef = useRef(0);
  function navigate(key, state = null) {
    if (!allowed.has(key)) return;
    drawer.current?.close();
    navigatingRef.current = true;
    const seq = ++navSeqRef.current;
    setRouteState(state ? { ...state, _navSeq: seq } : { _navSeq: seq });
    if (location.hash.slice(1) === key) {
      navigatingRef.current = false;
    } else {
      location.hash = key;
    }
    setPage(key);
    window.scrollTo(0, 0);
  }
  function openMenu() {
    if (drawer.current && !drawer.current.open) {
      drawer.current.showModal();
    }
    setMenu(true);
    drawer.current?.querySelector('[aria-current="page"]')?.focus();
  }
  const navBadges = {
    tickets:
      urgentSupportTotal > 0
        ? {
            count: urgentSupportTotal,
            tone: "danger",
            title: `待回复在线客服 ${unreadChats}，玩家新回复工单 ${staffUnreadCases}，待处理工单 ${openCases}`,
          }
        : openCases > 0
          ? {
              count: openCases,
              tone: "warn",
              title: `待处理工单 ${openCases}`,
            }
          : null,
    issueReview:
      pendingCardReviews > 0
        ? {
            count: pendingCardReviews,
            tone: "warn",
            title: `待复核大额房卡申请 ${pendingCardReviews}`,
          }
        : null,
    fulfill:
      pendingRedemptions > 0
        ? {
            count: pendingRedemptions,
            tone: "warn",
            title: `待发放积分兑换 ${pendingRedemptions}`,
          }
        : null,
    agents:
      pendingAgents > 0
        ? {
            count: pendingAgents,
            tone: "warn",
            title: `待审核代理申请 ${pendingAgents}`,
          }
        : null,
    ledger:
      pendingAgentSettlements > 0
        ? {
            count: pendingAgentSettlements,
            tone: "warn",
            title: `待审批代理分佣结算 ${pendingAgentSettlements}`,
          }
        : null,
  };
  const navProps = { allowed, page, navigate, logout, badges: navBadges };
  const group = nav.find(([, items]) => items.some(([k]) => k === page))?.[0];
  return (
    <div className="shell">
      {compact ? (
        <dialog
          ref={drawer}
          id="operator-navigation"
          className="nav-drawer"
          aria-label="运营菜单"
          onClose={() => setMenu(false)}
          onClick={(event) => {
            if (event.target === event.currentTarget) drawer.current.close();
          }}
        >
          <div className="rail">
            <Navigation {...navProps} close={() => drawer.current.close()} />
          </div>
        </dialog>
      ) : (
        <aside className="rail" id="operator-navigation">
          <Navigation {...navProps} />
        </aside>
      )}
      <main className="work">
        <header className="topbar">
          <div className="topbar-inner">
            {compact && (
              <button
                className="menu-button"
                aria-label="展开菜单"
                aria-haspopup="dialog"
                aria-controls="operator-navigation"
                aria-expanded={menu}
                onClick={openMenu}
              >
                <Glyph name="menu" />
              </button>
            )}
            <div className="crumb">
              {group}
              <Glyph name="chevron" />
              <strong>{names[page]}</strong>
            </div>
            <button
              type="button"
              className="cmd-trigger"
              onClick={() => setCmdOpen(true)}
              aria-label="打开全局快速跳转与跨实体搜索"
            >
              <span className="cmd-trigger-text">快速跳转 / 搜索 UID·单号·房号…</span>
              <kbd className="cmd-kbd">⌘K</kbd>
            </button>
            <div className="identity">
              {identity.role === "custom" && (
                <Action onClick={() => setPwdOpen(true)}>修改密码</Action>
              )}
              <span className="avatar" aria-hidden="true">
                <Glyph name="players" />
              </span>
              <div>
                <strong>{identity.username}</strong>
                <small>{identity.title}</small>
              </div>
            </div>
          </div>
        </header>
        <CommandPalette
          identity={identity}
          navigate={navigate}
          open={cmdOpen}
          setOpen={setCmdOpen}
        />
        {pwdOpen && (
          <Dialog
            title={"修改本人登录密码 · " + identity.username}
            note="密码长度须为 12 至 128 位。修改后当前会话保持有效，其他终端上的旧登录会话将立即失效。"
            onClose={() => setPwdOpen(false)}
          >
            <Form
              fields={[
                {
                  name: "oldPassword",
                  label: "原密码",
                  type: "password",
                  maxLength: 128,
                  autocomplete: "current-password",
                },
                {
                  name: "newPassword",
                  label: "新密码（12 至 128 位）",
                  type: "password",
                  pattern: ".{12,128}",
                  maxLength: 128,
                  autocomplete: "new-password",
                },
                {
                  name: "confirmPassword",
                  label: "确认新密码",
                  type: "password",
                  pattern: ".{12,128}",
                  maxLength: 128,
                  autocomplete: "new-password",
                },
              ]}
              submit="确认修改密码"
              close={() => setPwdOpen(false)}
              onSave={async (d) => {
                if (d.newPassword !== d.confirmPassword) {
                  throw new Error("两次输入的新密码不一致。");
                }
                if (d.oldPassword === d.newPassword) {
                  throw new Error("新密码不能与原密码相同。");
                }
                await request("password", {
                  oldPassword: d.oldPassword,
                  newPassword: d.newPassword,
                });
              }}
              onDone={() => {
                setPwdOpen(false);
                notify("登录密码已更新，其他终端旧会话已撤销。");
              }}
            />
          </Dialog>
        )}
        <div className="work-content" key={page}>
          <header
            className={
              "page-heading" + (page === "overview" ? " overview-heading" : "")
            }
          >
            <div>
              <h1>{names[page]}</h1>
              <p>{descriptions[page]}</p>
            </div>
            {page === "overview" && <img src={artwork} alt="" />}
          </header>
          {page === "overview" ? (
            <Overview identity={identity} navigate={navigate} />
          ) : (
            <Business
              page={page}
              identity={identity}
              navigate={navigate}
              routeState={routeState}
            />
          )}
        </div>
      </main>
    </div>
  );
}
function App() {
  const [checking, setChecking] = useState(true),
    [identity, setIdentity] = useState(null),
    [error, setError] = useState("");
  const [agent, setAgent] = useState(
    new URLSearchParams(location.search).get("portal") === "agent",
  );
  const article = new URLSearchParams(location.search).get("article");
  function clear() {
    clearCommandHistory();
    resetRequests();
    setIdentity(null);
  }
  useEffect(() => {
    if (article !== null) return;
    setExpiryHandler(clear);
    const controller = new AbortController();
    let active = true;
    request(agent ? "agency/session" : "session", undefined, controller.signal)
      .then((value) => {
        if (active) setIdentity(value);
      })
      .catch((e) => {
        if (active && e.name !== "AbortError" && e.status !== 401)
          setError(e.message);
      })
      .finally(() => {
        if (active) setChecking(false);
      });
    return () => {
      active = false;
      controller.abort();
    };
  }, [agent, article]);
  const operatorKey = !agent && identity ? identity.operatorKey ?? identity.username : null;
  const shellKey = operatorKey && JSON.stringify([operatorKey, [...identity.permissions].sort()]);
  useEffect(() => {
    if (!operatorKey || article !== null) return;
    const controller = new AbortController();
    let pending = false;
    async function refreshAccess() {
      if (pending || controller.signal.aborted || document.hidden) return;
      pending = true;
      try {
        const next = await request("session", undefined, controller.signal);
        if (!controller.signal.aborted) setIdentity(next);
      } catch (err) {
        if (!controller.signal.aborted && err.status === 401) clear();
      } finally {
        pending = false;
      }
    }
    // 切回后台或操作被拒时，重新取得岗位授权，同时撤下失去权限的页面。
    window.addEventListener("focus", refreshAccess);
    window.addEventListener("joker:access-denied", refreshAccess);
    return () => {
      controller.abort();
      window.removeEventListener("focus", refreshAccess);
      window.removeEventListener("joker:access-denied", refreshAccess);
    };
  }, [operatorKey, article]);
  if (article !== null) return <PublicArticle id={article} />;
  function mode() {
    clear();
    setError("");
    setChecking(true);
    const target = !agent;
    setAgent(target);
    const url = new URL(location.href);
    url.hash = "";
    if (target) url.searchParams.set("portal", "agent");
    else url.searchParams.delete("portal");
    history.replaceState(null, "", url);
  }
  async function logout() {
    try {
      await request(agent ? "agency/logout" : "logout", {});
      clear();
      location.hash = "";
    } catch (e) {
      setError(e.message);
    }
  }
  if (checking)
    return (
      <main className="boot">
        <Brand />
        <Loading />
      </main>
    );
  return (
    <>
      {error && (
        <div className="global-msg" role="alert">
          {error} <Action onClick={() => setError("")}>关闭</Action>
        </div>
      )}
      {identity ? (
        agent ? (
          <Agency identity={identity} logout={logout} />
        ) : (
          <Shell key={shellKey} identity={identity} logout={logout} />
        )
      ) : (
        <Login
          key={String(agent)}
          agent={agent}
          onMode={mode}
          enter={(v) => {
            resetRequests();
            setError("");
            setIdentity(v);
          }}
        />
      )}
      <ToastHost />
      <ConfirmHost />
    </>
  );
}
createRoot(document.getElementById("root")).render(<App />);

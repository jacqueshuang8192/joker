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
import Business, { PublicArticle } from "./Business";
import Agency from "./Agency";
import { DutyDesk } from "./DutyDesk";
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
/** 运营总览顶部关键指标卡定义：[中文标题, 点击跳转目标页签, 附加子页签参数]。 */
const metrics = {
  members: ["注册玩家", "players"],
  unreadChats: ["待回复客服", "tickets", { tab: "chat" }],
  cases: ["待处理工单", "tickets", { tab: "cases" }],
  orders: ["待支付订单", "orders"],
  clubs: ["俱乐部", "clubs"],
};

/** 运营工作台总览首页：展示核心业务指标卡、值班待办、近期审计操作与高频快捷入口。 */
function Overview({ identity, navigate }) {
  const stats = useLoad("workbench/overview");
  const audit = useLoad(
    identity.permissions.includes("audit") ? "audit" : null,
  );
  const hasAudit = identity.permissions.includes("audit");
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
      <section className="stat-strip" aria-label="运营概况">
        <Load state={stats}>
          {(data) =>
            Object.entries(metrics)
              .filter(([key]) => key in data)
              .map(([key, [label, target, navOptions]]) => (
                <button
                  key={key}
                  className="stat"
                  onClick={() => navigate(target, navOptions)}
                >
                  <span className="stat-label">
                    <Glyph name={target} />
                    {label}
                  </span>
                  <strong>{Number(data[key]).toLocaleString("zh-CN")}</strong>
                </button>
              ))
          }
        </Load>
      </section>
      <DutyDesk identity={identity} />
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
function Shell({ identity, logout }) {
  const allowed = new Set(["overview", ...identity.permissions]);
  const hasTickets = allowed.has("tickets");
  const current = () => {
    const key = window.location.hash.slice(1);
    return allowed.has(key) && names[key] ? key : "overview";
  };
  const [page, setPage] = useState(current);
  const [routeState, setRouteState] = useState(null);
  const [compact, setCompact] = useState(
    () => window.matchMedia(compactMenu).matches,
  );
  const [menu, setMenu] = useState(false);
  const [supportBadge, setSupportBadge] = useState({ unread: 0, cases: 0 });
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
      setPage(current());
      drawer.current?.close();
    };
    sync();
    window.addEventListener("hashchange", sync);
    // 身份或授权变更会重新挂载工作区。本次挂载期间，允许访问的路由固定。
    return () => window.removeEventListener("hashchange", sync);
  }, []);
  // 对具备客服权限的岗位轻量轮询待回复会话与待处理工单数，在左侧导航实时显示角标提醒
  useEffect(() => {
    if (!hasTickets) return;
    let active = true;
    const c = new AbortController();
    async function pollSupport() {
      if (document.hidden || c.signal.aborted) return;
      try {
        const data = await request("workbench/overview", undefined, c.signal);
        if (active && data) {
          setSupportBadge({
            unread: Number(data.unreadChats) || 0,
            cases: Number(data.cases) || 0,
          });
        }
      } catch {
        // 静默跳过偶发网络波动，避免干扰当前页面操作
      }
    }
    pollSupport();
    const timer = window.setInterval(pollSupport, 25000);
    window.addEventListener("joker:support-updated", pollSupport);
    return () => {
      active = false;
      c.abort();
      window.clearInterval(timer);
      window.removeEventListener("joker:support-updated", pollSupport);
    };
  }, [hasTickets]);
  function navigate(key, state = null) {
    if (!allowed.has(key)) return;
    drawer.current?.close();
    setRouteState(state);
    location.hash = key;
    setPage(key);
    window.scrollTo(0, 0);
  }
  function openMenu() {
    drawer.current.showModal();
    setMenu(true);
    drawer.current.querySelector('[aria-current="page"]')?.focus();
  }
  const navBadges = hasTickets
    ? {
        tickets:
          supportBadge.unread > 0
            ? {
                count: supportBadge.unread,
                tone: "danger",
                title: `待回复客服 ${supportBadge.unread}，待处理工单 ${supportBadge.cases}`,
              }
            : supportBadge.cases > 0
              ? {
                  count: supportBadge.cases,
                  tone: "warn",
                  title: `待处理工单 ${supportBadge.cases}`,
                }
              : null,
      }
    : {};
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
            <div className="identity">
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
    resetRequests();
    setIdentity(null);
  }
  useEffect(() => {
    if (article !== null) return;
    setExpiryHandler(clear);
    let active = true;
    request(agent ? "agency/session" : "session")
      .then((value) => {
        if (active) setIdentity(value);
      })
      .catch((e) => {
        if (
          active &&
          e.name !== "AbortError" &&
          !e.message.includes("登录信息无效")
        )
          setError(e.message);
      })
      .finally(() => {
        if (active) setChecking(false);
      });
    return () => {
      active = false;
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

import "@douyinfe/semi-ui/react19-adapter";
import React, { useEffect, useState } from "react";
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
import artwork from "../art/table.webp";
import "./style.css";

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
        <div className="art-heading">
          <span className="eyebrow">JOKER OPERATIONS</span>
          <h1>
            游戏运营中心<span className="headline-dot">.</span>
          </h1>
        </div>
        <div className="photo-wrap">
          <img
            src={artwork}
            alt="墨绿色牌桌上的黑桃纸牌与筹码"
            fetchPriority="high"
          />
        </div>
      </div>
      <section className="login-side">
        <div className="login-form">
          <div className="login-symbol">
            <Glyph name={agent ? "agents" : "lock"} />
          </div>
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
              <Input
                mode="password"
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
const metrics = {
  members: ["注册玩家", "players"],
  cases: ["待处理工单", "tickets"],
  orders: ["待支付订单", "orders"],
  clubs: ["俱乐部", "clubs"],
};
function Overview({ identity, navigate }) {
  const stats = useLoad("workbench/overview");
  const audit = useLoad(
    identity.permissions.includes("audit") ? "audit" : null,
  );
  const links = [
    "rooms",
    "players",
    "orders",
    "tickets",
    "agents",
    "content",
    "settings",
    "ledger",
    "access",
    "system",
  ]
    .filter((x) => identity.permissions.includes(x))
    .slice(0, 4);
  return (
    <>
      <section className="stat-strip" aria-label="运营概况">
        <Load state={stats}>
          {(data) =>
            Object.entries(data).map(([k, v]) => (
              <button
                key={k}
                className="stat"
                onClick={() => navigate(metrics[k][1])}
              >
                <span>{metrics[k][0]}</span>
                <strong>{Number(v).toLocaleString("zh-CN")}</strong>
                <Glyph name={metrics[k][1]} />
              </button>
            ))
          }
        </Load>
      </section>
      <div className="overview-grid">
        <section className="panel shortcuts">
          <header>
            <h2>常用操作</h2>
          </header>
          {links.map((k) => (
            <button key={k} onClick={() => navigate(k)}>
              <span className="shortcut-icon">
                <Glyph name={k} />
              </span>
              <span>
                <strong>{names[k]}</strong>
                <small>{descriptions[k]}</small>
              </span>
              <Glyph name="chevron" />
            </button>
          ))}
        </section>
        <aside className="overview-aside">
          <img src={artwork} alt="" />
          <div>
            <Glyph name="access" />
            <span>当前岗位</span>
            <strong>{identity.title}</strong>
          </div>
        </aside>
      </div>
      {identity.permissions.includes("audit") && (
        <section className="panel">
          <header className="split-line">
            <h2>近期操作</h2>
            <Action onClick={() => navigate("audit")}>
              查看全部 <Glyph name="chevron" />
            </Action>
          </header>
          <Load state={audit}>
            {(rows) => (
              <Table
                rows={rows.slice(0, 5)}
                columns={["action", "operator_name", "subject", "created_at"]}
                empty="暂无运营操作记录。"
              />
            )}
          </Load>
        </section>
      )}
    </>
  );
}
function Shell({ identity, logout }) {
  const allowed = new Set(["overview", ...identity.permissions]);
  const current = () => {
    const key = window.location.hash.slice(1);
    return allowed.has(key) && names[key] ? key : "overview";
  };
  const [page, setPage] = useState(current),
    [menu, setMenu] = useState(false);
  useEffect(() => {
    const sync = () => {
      setPage(current());
      setMenu(false);
    };
    window.addEventListener("hashchange", sync);
    return () => window.removeEventListener("hashchange", sync);
  }, [identity]);
  function navigate(key) {
    if (!allowed.has(key)) return;
    location.hash = key;
    setPage(key);
    setMenu(false);
    window.scrollTo(0, 0);
  }
  const group = nav.find(([, items]) => items.some(([k]) => k === page))?.[0];
  return (
    <div className="shell">
      <aside
        className={"rail" + (menu ? " open" : "")}
        id="operator-navigation"
      >
        <div className="rail-head">
          <Brand />
          <button
            className="close-menu"
            aria-label="收起菜单"
            onClick={() => setMenu(false)}
          >
            收起
          </button>
        </div>
        <nav>
          {nav.map(([heading, items]) => {
            const links = items.filter(([key]) => allowed.has(key));
            return (
              links.length > 0 && (
                <div className="nav-group" key={heading}>
                  <h2>{heading}</h2>
                  {links.map(([key, title]) => (
                    <button
                      key={key}
                      aria-current={page === key ? "page" : undefined}
                      onClick={() => navigate(key)}
                    >
                      <Glyph name={key} />
                      {title}
                    </button>
                  ))}
                </div>
              )
            );
          })}
        </nav>
        <button className="logout" onClick={logout}>
          <Glyph name="exit" />
          退出登录
        </button>
      </aside>
      <main className="work">
        <header className="topbar">
          <button
            className="menu-button"
            aria-label={menu ? "收起菜单" : "展开菜单"}
            aria-controls="operator-navigation"
            aria-expanded={menu}
            onClick={() => setMenu(!menu)}
          >
            <Glyph name="menu" />
          </button>
          <div className="crumb">
            {group}
            <Glyph name="chevron" />
            <strong>{names[page]}</strong>
          </div>
          <div className="identity">
            <i>{identity.title.slice(0, 1)}</i>
            <span>{identity.username}</span>
          </div>
        </header>
        <div className="work-content" key={page}>
          <div className="page-heading">
            <span className="eyebrow">
              {page === "overview" ? "OPERATIONS OVERVIEW" : page.toUpperCase()}
            </span>
            <h1>{names[page]}</h1>
            <p>{descriptions[page]}</p>
          </div>
          {page === "overview" ? (
            <Overview identity={identity} navigate={navigate} />
          ) : (
            <Business page={page} identity={identity} navigate={navigate} />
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
          <Shell identity={identity} logout={logout} />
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
    </>
  );
}
createRoot(document.getElementById("root")).render(<App />);

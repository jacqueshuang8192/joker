import React, { useEffect, useMemo, useRef, useState } from "react";
import { Glyph } from "./ui";
import { query, request } from "./api";

const RECENT_KEY_PREFIX = "joker.cmd.recent:";

/** 全站模块与高频子视图目录（严格按当前岗位 permissions 过滤，绝不展示越权入口）。 */
const ROUTE_CATALOG = [
  { id: "overview", title: "运营总览", group: "导航", page: "overview", perm: null, keywords: "首页 概览 看板 指标 趋势 值班" },
  { id: "players", title: "玩家管理 · 会员名册", group: "玩家与牌局", page: "players", perm: "players", keywords: "玩家 会员 uid 封禁 档案" },
  { id: "players-relations", title: "玩家关联图谱与同伙穿透", group: "玩家与牌局", page: "players", state: { tab: "relations" }, perm: "players", keywords: "关联 图谱 同伙 伙牌 小号 ip 穿透" },
  { id: "players-security", title: "玩家账号安全态势与登录异常雷达", group: "玩家与牌局", page: "players", state: { tab: "security" }, perm: "players", keywords: "安全 密码 恢复码 短信 锁定 微信 多端 登录 异常" },
  { id: "players-cohorts", title: "玩家留存与 LTV 队列", group: "玩家与牌局", page: "players", state: { tab: "cohorts" }, perm: "players", keywords: "留存 队列 ltv 复购 转化" },
  { id: "players-churn", title: "VIP 流失预警雷达", group: "玩家与牌局", page: "players", state: { tab: "vipChurn" }, perm: ["players", "orders|ledger"], keywords: "vip 流失 沉睡 召回 预警" },
  { id: "rooms-live", title: "牌桌监控 · 实时态势", group: "玩家与牌局", page: "rooms", state: { tab: "live" }, perm: "rooms", keywords: "牌桌 实时 监控 在线 百人 好友" },
  { id: "rooms-hundred-ecology", title: "百人场庄家生态与门区限红利用率", group: "玩家与牌局", page: "rooms", state: { tab: "hundredEcology" }, perm: "rooms", keywords: "百人 庄家 生态 门区 限红 利用率 排庄 龙虎 神兽 百家乐" },
  { id: "rooms-search", title: "牌桌与局单核查", group: "玩家与牌局", page: "rooms", state: { tab: "search" }, perm: "rooms", keywords: "房号 邀请码 局单 牌谱 复核" },
  { id: "rooms-diag", title: "玩法热度与解散诊断", group: "玩家与牌局", page: "rooms", state: { tab: "diagnostics" }, perm: "rooms", keywords: "玩法 热度 解散 空房 耗卡 诊断 高峰" },
  { id: "rooms-daily", title: "游戏经营日报", group: "玩家与牌局", page: "rooms", state: { tab: "daily" }, perm: "rooms", keywords: "经营 日报 活跃 完局" },
  { id: "rooms-games", title: "游戏目录与百人桌参数", group: "玩家与牌局", page: "rooms", state: { tab: "games" }, perm: "rooms", keywords: "目录 参数 限红 上庄" },
  { id: "clubs", title: "俱乐部与联盟治理", group: "玩家与牌局", page: "clubs", state: { tab: "clubs" }, perm: "clubs", keywords: "俱乐部 联盟 会长 成员 保险箱" },
  { id: "clubs-lb", title: "俱乐部健康活跃榜", group: "玩家与牌局", page: "clubs", state: { tab: "leaderboard" }, perm: "clubs", keywords: "俱乐部 排行 健康 活跃" },
  { id: "clubs-partner-audit", title: "俱乐部合伙人树与清分对账", group: "玩家与牌局", page: "clubs", state: { tab: "partnerAudit" }, perm: "clubs", keywords: "俱乐部 合伙人 树 拓扑 分成 抽水 保险箱 对账" },
  { id: "clubs-union-governance", title: "联盟生态、跨群重合与僵尸群治理", group: "玩家与牌局", page: "clubs", state: { tab: "unionGovernance" }, perm: "clubs", keywords: "联盟 生态 跨群 重合 僵尸 机器人 沉睡 俱乐部" },
  { id: "tickets-chat", title: "在线客服工作台", group: "客服与支持", page: "tickets", state: { tab: "chat" }, perm: "tickets", keywords: "客服 在线 对话 聊天 回复" },
  { id: "tickets-cases", title: "申诉与争议工单队列", group: "客服与支持", page: "tickets", state: { tab: "cases" }, perm: "tickets", keywords: "工单 申诉 投诉 认领 指派" },
  { id: "tickets-sla", title: "客服 SLA 响应效能", group: "客服与支持", page: "tickets", state: { tab: "sla" }, perm: "tickets", keywords: "sla 效能 响应 时长" },
  { id: "tickets-quality", title: "客服质量、重开率与反馈转单漏斗", group: "客服与支持", page: "tickets", state: { tab: "quality" }, perm: "tickets", keywords: "客服 质量 重开 乒乓 转派 话术 反馈 投诉 漏斗" },
  { id: "orders", title: "充值订单中心", group: "商业与账务", page: "orders", perm: "orders", keywords: "订单 充值 支付 补单 改价" },
  { id: "orders-first-pay", title: "首充破冰转化与商品阶梯升级（订单）", group: "商业与账务", page: "orders", state: { tab: "firstPay" }, perm: "orders", keywords: "首充 破冰 转化 复购 阶梯 升级 sku" },
  { id: "ledger-summary", title: "账务 · 营收汇总", group: "商业与账务", page: "ledger", state: { tab: "summary" }, perm: "ledger", keywords: "营收 汇总 财务 收入" },
  { id: "ledger-economy", title: "虚拟经济产消平衡", group: "商业与账务", page: "ledger", state: { tab: "economy" }, perm: "ledger", keywords: "经济 产消 存量 房卡 金币 筹码 大户" },
  { id: "ledger-funnel", title: "支付转化与掉单诊断", group: "商业与账务", page: "ledger", state: { tab: "funnel" }, perm: "ledger", keywords: "支付 转化 漏斗 掉单 超时" },
  { id: "ledger-first-pay", title: "账务 · 玩家首充破冰与商品阶梯升级", group: "商业与账务", page: "ledger", state: { tab: "firstPay" }, perm: "ledger", keywords: "首充 破冰 复购 周期 商品 阶梯 升级 ltv" },
  { id: "ledger-risk", title: "牌局盈亏与洗分风控", group: "商业与账务", page: "ledger", state: { tab: "gameRisk" }, perm: "ledger", keywords: "洗分 伙牌 输血 盈亏 风控 互赠" },
  { id: "ledger-recon", title: "支付渠道对账", group: "商业与账务", page: "ledger", state: { tab: "recon" }, perm: "ledger", keywords: "对账 差异 渠道 账单" },
  { id: "ledger-recon-sla", title: "对账覆盖率、结算 SLA 与代理库存周转", group: "商业与账务", page: "ledger", state: { tab: "reconSla" }, perm: "ledger", keywords: "对账 覆盖率 差异 sla 结算 积压 代理 房卡 库存 周转" },
  { id: "ledger-rebate-yield", title: "房主返利 ROI、筹码留存与未领收益负债", group: "商业与账务", page: "ledger", state: { tab: "rebateYield" }, perm: "ledger", keywords: "房主 返利 roi 筹码 兑回 留存 未领 负债" },
  { id: "ledger-settlements", title: "代理分佣结算审批", group: "商业与账务", page: "ledger", state: { tab: "settlements" }, perm: "ledger", keywords: "分佣 提现 兑卡 结算 审批" },
  { id: "ledger-agent-health", title: "账务 · 代理留存衰减与三级分佣结构", group: "商业与账务", page: "ledger", state: { tab: "agentHealth" }, perm: "ledger", keywords: "代理 留存 衰减 三级 分佣 净留存 复投" },
  { id: "ledger-agent-card-burn", title: "账务 · 代理会员房卡耗损与派卡动销", group: "商业与账务", page: "ledger", state: { tab: "agentCardBurn" }, perm: "ledger", keywords: "代理 会员 房卡 耗损 补卡 商机 派卡 动销 囤卡" },
  { id: "agents", title: "代理管理与团队架构", group: "商业与账务", page: "agents", state: { tab: "agents" }, perm: "agents", keywords: "代理 团队 架构 拓扑 分佣" },
  { id: "agents-health", title: "代理留存衰减、冷启动与分佣效率", group: "商业与账务", page: "agents", state: { tab: "health" }, perm: "agents", keywords: "代理 留存 衰减 冷启动 分佣 复投 效率" },
  { id: "agents-member-burn", title: "代理会员补卡商机与派卡动销诊断", group: "商业与账务", page: "agents", state: { tab: "memberBurn" }, perm: "agents", keywords: "代理 会员 补卡 商机 房卡 耗损 派卡 动销 囤卡" },
  { id: "agents-apps", title: "待审代理申请", group: "商业与账务", page: "agents", state: { tab: "applications" }, perm: "agents", keywords: "待审 代理 申请 审批" },
  { id: "issue", title: "手工派发房卡", group: "商业与账务", page: "issue", perm: "issue", keywords: "派卡 房卡 充值 库存" },
  { id: "issueReview", title: "大额派卡双人复核", group: "商业与账务", page: "issueReview", perm: "issueReview", keywords: "复核 大额 派卡 审核" },
  { id: "fulfill", title: "积分兑换履约核销", group: "内容与履约", page: "fulfill", perm: "fulfill", keywords: "兑换 核销 履约 积分 发货" },
  { id: "content", title: "公告、文章与商城配置", group: "内容与履约", page: "content", state: { tab: "news" }, perm: "content", keywords: "公告 文章 商城 商品 活动 奖池" },
  { id: "content-mall-intel", title: "商城 SKU 转化与奖池活动洞察", group: "内容与履约", page: "content", state: { tab: "intelligence" }, perm: "content", keywords: "商城 sku 复购 客单价 积分 奖池 报名 转化" },
  { id: "promotion-funnel", title: "推广裂变与渠道归因漏斗", group: "内容与履约", page: "promotion", state: { tab: "funnel" }, perm: "promotion", keywords: "推广 裂变 漏斗 归因 渠道 转化 防刷" },
  { id: "promotion", title: "推广绑定与推广文章", group: "内容与履约", page: "promotion", state: { tab: "promoters" }, perm: "promotion", keywords: "推广 绑定 邀请 分享" },
  { id: "audit", title: "操作审计与高危追溯", group: "安全与系统", page: "audit", perm: "audit", keywords: "审计 日志 高危 操作 记录" },
  { id: "audit-governance", title: "安全治理与职责分离 (SoD) 态势（审计视角）", group: "安全与系统", page: "audit", state: { tab: "governance" }, perm: "audit", keywords: "审计 治理 权限 矩阵 sod 休眠 复核 sla 安全" },
  { id: "system-risk", title: "风控异常雷达", group: "安全与系统", page: "system", state: { tab: "risk" }, perm: "system", keywords: "风控 雷达 异常 刷卡 洗分" },
  { id: "system-crash-clusters", title: "客户端崩溃签名聚类诊断", group: "安全与系统", page: "system", state: { tab: "telemetry", telemetryTab: "clusters" }, perm: "system", keywords: "崩溃 签名 聚类 异常 堆栈 诊断 lua" },
  { id: "system-telemetry", title: "客户端异常与崩溃日志", group: "安全与系统", page: "system", state: { tab: "telemetry", telemetryTab: "raw" }, perm: "system", keywords: "异常 崩溃 报错 堆栈 lua 日志" },
  { id: "system-maint", title: "数据库备份与维护", group: "安全与系统", page: "system", state: { tab: "maintenance" }, perm: "system", keywords: "备份 数据库 还原 维护" },
  { id: "settings", title: "渠道与运营参数设置", group: "安全与系统", page: "settings", perm: "settings", keywords: "设置 渠道 微信 分享 初始资产" },
  { id: "access", title: "运营账号与岗位权限", group: "安全与系统", page: "access", perm: "access", keywords: "权限 账号 岗位 角色 会话" },
  { id: "access-governance", title: "权限矩阵、SoD 与派卡复核 SLA 态势", group: "安全与系统", page: "access", state: { tab: "governance" }, perm: "access", keywords: "权限 矩阵 职责分离 sod 休眠 账号 复核 sla 治理 安全" },
];

function hasRulePerm(perms, rule) {
  if (!rule) return true;
  if (Array.isArray(rule)) {
    return rule.every((part) =>
      part.includes("|") ? part.split("|").some((p) => perms.has(p)) : perms.has(part),
    );
  }
  return perms.has(rule);
}

export function clearCommandHistory(operatorKey) {
  try {
    if (operatorKey) {
      sessionStorage.removeItem(RECENT_KEY_PREFIX + operatorKey);
    } else {
      for (let i = sessionStorage.length - 1; i >= 0; i--) {
        const k = sessionStorage.key(i);
        if (k && k.startsWith(RECENT_KEY_PREFIX)) sessionStorage.removeItem(k);
      }
    }
  } catch {
    // 忽略隐私模式 storage 异常
  }
}

function loadRecent(operatorKey) {
  if (!operatorKey) return [];
  try {
    const raw = sessionStorage.getItem(RECENT_KEY_PREFIX + operatorKey);
    const parsed = raw ? JSON.parse(raw) : [];
    return Array.isArray(parsed) ? parsed.slice(0, 6) : [];
  } catch {
    return [];
  }
}

function saveRecent(operatorKey, item) {
  if (!operatorKey || !item) return;
  try {
    const next = [item, ...loadRecent(operatorKey).filter((x) => x.id !== item.id)].slice(0, 6);
    sessionStorage.setItem(RECENT_KEY_PREFIX + operatorKey, JSON.stringify(next));
  } catch {
    // 忽略 storage 配额异常
  }
}

function isEditableTarget(target) {
  if (!target || !(target instanceof Element)) return false;
  const tag = target.tagName;
  if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") return true;
  if (target.isContentEditable) return true;
  return Boolean(target.closest("[contenteditable='true']"));
}

export function CommandPalette({ identity, navigate, open, setOpen }) {
  const operatorKey = identity?.operatorKey || identity?.username || "";
  const perms = useMemo(() => new Set(identity?.permissions || []), [identity]);
  const [text, setText] = useState("");
  const [remote, setRemote] = useState(null);
  const [loading, setLoading] = useState(false);
  const [err, setErr] = useState("");
  const [activeIdx, setActiveIdx] = useState(0);
  const [recent, setRecent] = useState(() => loadRecent(operatorKey));
  const dialogRef = useRef(null);
  const inputRef = useRef(null);
  const itemRefs = useRef([]);

  // 全局快捷键：⌘K / Ctrl+K 或非编辑态 /（在在线客服工作台活跃时让位于客服搜索框 / 快捷键）
  useEffect(() => {
    function onKeyDown(e) {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        setOpen((v) => !v);
        return;
      }
      if (e.key === "/" && !e.metaKey && !e.ctrlKey && !e.altKey) {
        if (e.defaultPrevented || isEditableTarget(e.target)) return;
        if (document.querySelector(".cs-workbench")) return;
        if (document.querySelector("dialog[open]:not(.cmd-palette-dialog)")) return;
        e.preventDefault();
        setOpen(true);
      }
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [setOpen]);

  useEffect(() => {
    const el = dialogRef.current;
    if (!el) return;
    if (open) {
      setRecent(loadRecent(operatorKey));
      setActiveIdx(0);
      if (!el.open) el.showModal();
      window.setTimeout(() => inputRef.current?.focus(), 0);
    } else if (el.open) {
      el.close();
      setText("");
      setRemote(null);
      setErr("");
    }
  }, [open, operatorKey]);

  // 220ms 防抖跨实体索引检索（AbortController 取消旧请求）
  useEffect(() => {
    const q = text.trim();
    if (!open || !q) {
      setRemote(null);
      setLoading(false);
      setErr("");
      return;
    }
    const ctrl = new AbortController();
    setLoading(true);
    setErr("");
    const timer = window.setTimeout(async () => {
      try {
        const res = await request(query("workbench/quick-search", { q }), undefined, ctrl.signal);
        if (!ctrl.signal.aborted) {
          setRemote(res || null);
          setLoading(false);
        }
      } catch (e) {
        if (!ctrl.signal.aborted && e.name !== "AbortError") {
          setErr(e.message || "检索失败");
          setLoading(false);
        }
      }
    }, 220);
    return () => {
      window.clearTimeout(timer);
      ctrl.abort();
    };
  }, [text, open]);

  const canRevenue = perms.has("orders") || perms.has("ledger");
  const permittedRoutes = useMemo(
    () =>
      ROUTE_CATALOG.filter((item) => hasRulePerm(perms, item.perm)).map((item) =>
        item.id === "players-cohorts" && !canRevenue
          ? {
              ...item,
              title: "玩家注册队列与活跃留存",
              keywords: "留存 队列 活跃 注册 滚存",
            }
          : item,
      ),
    [perms, canRevenue],
  );

  const routeById = useMemo(
    () => new Map(ROUTE_CATALOG.map((r) => [`route:${r.id}`, r])),
    [],
  );

  const items = useMemo(() => {
    const q = text.trim().toLowerCase();
    const out = [];
    const seenRecentIds = new Set();

    if (!q && recent.length > 0) {
      for (const r of recent) {
        const catalogEntry = routeById.get(r.id);
        const permitted = catalogEntry
          ? hasRulePerm(perms, catalogEntry.perm)
          : r.page === "overview" || perms.has(r.page);
        if (permitted) {
          seenRecentIds.add(r.id);
          out.push({ ...r, renderKey: `recent:${r.id}`, section: "最近访问" });
        }
      }
    }

    // 远程跨实体检索命中项置顶
    if (q && remote) {
      for (const p of remote.players || []) {
        out.push({
          id: `entity:player:${p.uid}`,
          section: "玩家账号",
          title: `UID ${p.uid}${p.nickName ? " · " + p.nickName : ""}`,
          subtitle: `${p.username ? "@" + p.username + " · " : ""}${String(p.state) === "0" ? "已封禁" : "正常"}${p.phoneMasked ? " · " + p.phoneMasked : ""}`,
          page: "players",
          state: { tab: "members", profileUid: String(p.uid) },
        });
      }
      for (const r of remote.rooms || []) {
        out.push({
          id: `entity:room:${r.kind}:${r.code}`,
          section: "牌桌与局单",
          title: `${r.kind === "friend" ? "好友桌" : r.kind === "hundred" ? "百人桌" : "斗牛"} #${r.code}`,
          subtitle: r.subtitle || `场次 Level ${r.level || ""}`,
          page: "rooms",
          state: { tab: "search", room: { kind: r.kind, code: String(r.code) } },
        });
      }
      for (const t of remote.tickets || []) {
        out.push({
          id: `entity:ticket:${t.id}`,
          section: "客服工单",
          title: `工单 #${t.id} · ${t.title || t.category || "未命名"}`,
          subtitle: `UID ${t.uid} · ${t.state === "resolved" ? "已结单" : "待处理"}${t.assignee ? " · " + t.assignee : " · 待认领"}`,
          page: "tickets",
          state: { tab: "cases", caseId: t.id },
        });
      }
      for (const c of remote.clubs || []) {
        out.push({
          id: `entity:club:${c.groupId}`,
          section: "俱乐部",
          title: `俱乐部 #${c.groupId}${c.groupName ? " · " + c.groupName : ""}`,
          subtitle: `展示号 ${c.showGroupId || "—"} · 会长 UID ${c.ownerId || "—"}`,
          page: "clubs",
          state: { tab: "clubs", clubId: c.groupId },
        });
      }
      for (const o of remote.orders || []) {
        out.push({
          id: `entity:order:${o.orderId}`,
          section: "充值订单",
          title: `订单 #${o.orderId}${o.orderNo ? " · " + o.orderNo : ""}`,
          subtitle: `UID ${o.playerId} · ¥${o.price ?? 0} · ${Number(o.status) === 1 ? "已支付" : "待支付"}`,
          page: "orders",
          state: { key: o.orderNo || String(o.orderId) },
        });
      }
      for (const a of remote.agents || []) {
        out.push({
          id: `entity:agent:${a.id}`,
          section: "代理账号",
          title: `代理 #${a.id} · ${a.username || "—"}`,
          subtitle: `UID ${a.uid} · 房卡 ${a.cardCount ?? 0} · ${Number(a.status) === 1 ? "正常" : Number(a.status) === 0 ? "待审核" : "已停用"}`,
          page: "agents",
          state: { tab: "agents", key: String(a.id) },
        });
      }
      for (const x of remote.redemptions || []) {
        const targetPage = perms.has("fulfill") ? "fulfill" : "content";
        out.push({
          id: `entity:redeem:${x.id}`,
          section: "积分兑换",
          title: `兑换 #${x.id} · ${x.goodsName || "商品"}`,
          subtitle: `UID ${x.userId} · 兑换码 ${x.exchangeCode || "—"} · ${Number(x.status) === 0 ? "待发放" : "已核销"}`,
          page: targetPage,
          state: targetPage === "fulfill"
            ? { code: x.exchangeCode || "" }
            : { tab: "fulfillment", code: x.exchangeCode || "" },
        });
      }
    }

    // 零延迟模糊匹配功能页面与子视图（避免与「最近访问」产生重复项与重复 React key）
    const matchedRoutes = q
      ? permittedRoutes.filter((r) =>
          (r.title + " " + r.group + " " + r.keywords + " " + r.page).toLowerCase().includes(q),
        )
      : permittedRoutes.filter((r) => !seenRecentIds.has(`route:${r.id}`)).slice(0, 10);
    for (const r of matchedRoutes) {
      out.push({
        id: `route:${r.id}`,
        renderKey: `route:${r.id}`,
        section: q ? "功能模块" : "快捷导航",
        title: r.title,
        subtitle: r.group,
        page: r.page,
        state: r.state || null,
      });
    }
    return out;
  }, [text, remote, permittedRoutes, recent, perms, routeById]);

  useEffect(() => {
    setActiveIdx(0);
  }, [text, remote]);

  useEffect(() => {
    if (!open) return;
    const node = itemRefs.current[activeIdx];
    if (node && typeof node.scrollIntoView === "function") {
      node.scrollIntoView({ block: "nearest" });
    }
  }, [activeIdx, open]);

  function pick(item) {
    if (!item) return;
    saveRecent(operatorKey, {
      id: item.id,
      title: item.title,
      subtitle: item.subtitle,
      page: item.page,
      state: item.state || null,
    });
    setOpen(false);
    navigate(item.page, item.state || null);
  }

  function handleKeyDown(e) {
    if (e.key === "ArrowDown") {
      e.preventDefault();
      if (items.length) setActiveIdx((i) => (i + 1) % items.length);
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      if (items.length) setActiveIdx((i) => (i - 1 + items.length) % items.length);
    } else if (e.key === "Enter" && items[activeIdx]) {
      e.preventDefault();
      pick(items[activeIdx]);
    } else if (e.key === "Escape") {
      e.preventDefault();
      setOpen(false);
    }
  }

  let lastSection = "";

  return (
    <dialog
      ref={dialogRef}
      className="cmd-palette-dialog"
      aria-label="全局快速跳转与跨实体检索"
      onClose={() => setOpen(false)}
      onClick={(e) => {
        if (e.target === dialogRef.current) setOpen(false);
      }}
    >
      <div className="cmd-palette-box" onKeyDown={handleKeyDown}>
        <div className="cmd-palette-head">
          <Glyph name="rooms" />
          <input
            ref={inputRef}
            className="cmd-input"
            type="search"
            role="combobox"
            aria-expanded="true"
            aria-autocomplete="list"
            aria-controls="cmd-palette-listbox"
            aria-activedescendant={items[activeIdx] ? `cmd-opt-${activeIdx}` : undefined}
            maxLength={64}
            value={text}
            onChange={(e) => setText(e.target.value)}
            placeholder="输入 UID、房号、工单号、订单号、俱乐部ID、代理名或功能名…"
            aria-label="搜索实体或功能模块"
          />
          <kbd className="cmd-kbd">ESC</kbd>
        </div>
        <div id="cmd-palette-listbox" className="cmd-palette-body" role="listbox" aria-label="检索结果">
          {loading && <div className="cmd-status">正在跨实体检索…</div>}
          {err && <div className="cmd-status is-err">{err}</div>}
          {!loading && items.length === 0 && (
            <div className="cmd-status">未匹配到有权限访问的功能模块或数据记录。</div>
          )}
          {items.map((item, idx) => {
            const showGroup = item.section !== lastSection;
            lastSection = item.section;
            return (
              <React.Fragment key={item.renderKey || item.id}>
                {showGroup && <div className="cmd-group-title">{item.section}</div>}
                <button
                  ref={(el) => {
                    itemRefs.current[idx] = el;
                  }}
                  id={`cmd-opt-${idx}`}
                  type="button"
                  role="option"
                  aria-selected={idx === activeIdx}
                  className={"cmd-item" + (idx === activeIdx ? " is-active" : "")}
                  onMouseEnter={() => setActiveIdx(idx)}
                  onClick={() => pick(item)}
                >
                  <span className="cmd-item-main">
                    <strong>{item.title}</strong>
                    {item.subtitle && <small>{item.subtitle}</small>}
                  </span>
                  <Glyph name="chevron" />
                </button>
              </React.Fragment>
            );
          })}
        </div>
        <div className="cmd-palette-foot">
          <span>↑↓ 选择</span>
          <span>Enter 跳转</span>
          <span>仅展示当前岗位已授权实体</span>
        </div>
      </div>
    </dialog>
  );
}

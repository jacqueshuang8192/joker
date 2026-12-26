import React, { useEffect, useId, useRef, useState } from "react";
import Button from "@douyinfe/semi-ui/lib/es/button/index.js";
import Input from "@douyinfe/semi-ui/lib/es/input/index.js";
import {
  IconArrowRight,
  IconSearch,
  IconEyeClosedSolid,
  IconEyeOpened,
  IconMenu,
  IconChevronRight,
  IconGridStroked,
  IconUserStroked,
  IconUserGroup,
  IconLayers,
  IconTicketCodeStroked,
  IconCreditCardStroked,
  IconFile,
  IconSettingStroked,
  IconHistory,
  IconShieldStroked,
  IconServerStroked,
  IconFlagStroked,
  IconExit,
  IconRefresh,
  IconLockStroked,
  IconIdCardStroked,
  IconPlus,
  IconCopy,
  IconTick,
  IconClose,
} from "@douyinfe/semi-icons";
import { request } from "./api";
import { copyText, notify } from "./feedback";
import { SelectControl } from "./SelectControl";
export { Button, SelectControl };
export const icons = {
  overview: IconGridStroked,
  players: IconUserStroked,
  rooms: IconLayers,
  tickets: IconTicketCodeStroked,
  clubs: IconUserGroup,
  agents: IconIdCardStroked,
  promotion: IconFlagStroked,
  ledger: IconCreditCardStroked,
  orders: IconFile,
  issue: IconCreditCardStroked,
  issueReview: IconShieldStroked,
  fulfill: IconTicketCodeStroked,
  content: IconFile,
  settings: IconSettingStroked,
  audit: IconHistory,
  access: IconShieldStroked,
  system: IconServerStroked,
  menu: IconMenu,
  arrow: IconArrowRight,
  chevron: IconChevronRight,
  exit: IconExit,
  refresh: IconRefresh,
  lock: IconLockStroked,
  search: IconSearch,
  plus: IconPlus,
  copy: IconCopy,
  tick: IconTick,
  close: IconClose,
};
export function Glyph({ name, ...props }) {
  const I = icons[name];
  return I ? <I aria-hidden="true" {...props} /> : null;
}
export const nav = [
  ["工作台", [["overview", "运营总览"]]],
  [
    "游戏运营",
    [
      ["players", "玩家中心"],
      ["rooms", "牌桌与结算"],
      ["clubs", "俱乐部与联盟"],
      ["tickets", "客服工单"],
    ],
  ],
  [
    "代理与账务",
    [
      ["agents", "代理管理"],
      ["promotion", "推广中心"],
      ["orders", "充值订单"],
      ["ledger", "账务流水"],
      ["issue", "房卡派发"],
      ["issueReview", "房卡复核"],
    ],
  ],
  [
    "运营管理",
    [
      ["content", "内容与商城"],
      ["fulfill", "兑换履约"],
      ["settings", "运营设置"],
      ["access", "账号与权限"],
      ["audit", "操作记录"],
      ["system", "系统维护"],
    ],
  ],
];
export const names = Object.fromEntries(nav.flatMap(([, items]) => items));
export const descriptions = {
  overview: "当前岗位的业务概况与常用操作。",
  players: "查询玩家资料、会员归属与账号状态。",
  rooms: "查看游戏目录，按玩家或房号查桌，复核牌谱与结算。",
  tickets: "在线接待玩家咨询，处理自助工单、账号申诉与结算争议。",
  clubs: "核对俱乐部、联盟和成员归属。",
  agents: "管理代理登记、审核和房卡分佣。",
  promotion: "查询推广关系，分享已发布的运营文章。",
  orders: "查阅充值单并管理运营更正记录。",
  ledger: "核对渠道收款与业务流水，查看代理日报和明细。",
  issue: "管理房卡充值、派发与库存记录。",
  issueReview: "复核大额房卡申请，核对派发结果。",
  fulfill: "管理积分商城商品，查询兑换单并凭兑换码核销交付。",
  content: "维护玩家可见的公告、充值与积分商品、文章与活动。",
  settings: "管理登录渠道、新账号初值和房主收益。",
  access: "管理运营账号、岗位与功能授权。",
  audit: "追溯运营变更的操作人、对象和时间。",
  system: "查看测试名单，管理业务数据库备份。",
};
export const labels = {
  id: "编号",
  uid: "玩家 UID",
  userid: "玩家 UID",
  user_id: "玩家 UID",
  player_id: "玩家 UID",
  nick_name: "昵称",
  username: "账号",
  phone_bound: "手机绑定",
  wechat_bound: "微信绑定",
  last_logon_ip: "最近登录 IP",
  register_ip: "注册 IP",
  ip_addr: "客户端 IP",
  active_at: "最近活跃",
  staff_unread: "玩家新回复",
  last_activity_at: "最近活跃",
  redeemed_chips: "兑回筹码",
  gold_credited: "到账金币",
  type_label: "操作类型",
  gold_count: "金币数量",
  area_label: "下注门区",
  card_labels: "牌面花色",
  card_type_label: "牛牛牌型",
  verdict: "胜负结果",
  summary: "牌局摘要",
  banker_cards: "庄家手牌",
  player_cards: "闲家手牌",
  owner_name: "房主昵称",
  player_score: "累计积分",
  played_at: "参玩时间",
  settled_at: "结算时间",
  business_day: "营业日",
  payer_count: "付费人数",
  paid_amount: "实收金额（元）",
  commission_cents: "分佣（分）",
  commission_yuan: "分佣（元）",
  fixed_share: "保底分成",
  extra_share: "额外分成",
  config_id: "配置编号",
  operator_uid: "操作人 UID",
  target_uid: "目标成员 UID",
  point_count: "俱乐部积分",
  repository_point: "保险箱积分",
  bonus: "分成比例(%)",
  min_capital: "上庄门槛",
  max_rounds: "连庄上限",
  area_limit: "单门限红",
  bet_seconds: "下注秒数",
  capital: "坐庄本金",
  game_id: "游戏编号",
  game_name: "玩法名称",
  mode_label: "牌桌模式",
  balances: "原始结算串",
  balances_summary: "结算前后筹码明细",
  login: "运营账号",
  state: "账号状态",
  last_login: "最近登录",
  title: "名称",
  permissions: "权限",
  role_id: "岗位编号",
  enabled: "启用",
  created_at: "创建时间",
  create_at: "下单时间",
  create_date: "注册时间",
  create_time: "创建时间",
  updated_at: "更新时间",
  record_id: "编号",
  operator_name: "操作人",
  action: "操作",
  subject: "对象",
  detail: "详情",
  description: "情况说明",
  category: "类别",
  room_code: "牌桌编号",
  room_kind: "牌桌类型",
  opened_by: "登记人",
  resolved_by: "结单人",
  resolved_at: "结单时间",
  resolution: "处理结论",
  status: "状态",
  group_id: "俱乐部编号",
  group_name: "俱乐部",
  union_name: "联盟",
  owner_id: "房主 UID",
  ower_id: "创建者 UID",
  show_group_id: "展示编号",
  player_type: "成员类型",
  up_player_id: "上级 UID",
  cost_pattern: "收费模式",
  commission: "佣金",
  orderid: "订单编号",
  order_no: "订单号",
  ordersstatus: "支付状态",
  goodsid: "商品编号",
  count: "数量",
  price: "原始金额",
  display_price: "更正金额",
  note: "备注",
  agent_id: "代理编号",
  parentid: "上级代理",
  parentincome: "二级分成（分）",
  agentid: "直属代理",
  agentincome: "一级分成（分）",
  grandparentid: "三级代理",
  grandparentincome: "三级分成（分）",
  surplus: "平台留存（分）",
  discount: "折扣",
  cardcount: "房卡库存",
  date: "日期",
  player_count: "玩家数",
  play_count: "对局数",
  order_count: "订单数",
  use_money: "消费",
  money: "金额（分）",
  addtime: "登记时间",
  advice: "反馈内容",
  type: "类型",
  content: "内容",
  published: "发布状态",
  promoter_id: "推广员 UID",
  promoter_name: "推广员",
  yaoqing_roomcards: "推荐房卡",
  request_id: "请求编号",
  agentId: "代理编号",
  cards: "房卡数量",
  balance_after: "操作后余额",
  threshold_cards: "复核阈值",
  review_state: "复核状态",
  reviewer_name: "复核人",
  review_reason: "复核意见",
  reviewed_at: "复核时间",
  reason: "原因",
  operator: "操作人",
  isTest: "测试标记",
  level: "场次",
  game_Id: "游戏编号",
  name: "名称",
  is_show: "展示状态",
  to_user_id: "接收方 UID",
  roomcard_num: "房卡",
  club_id: "俱乐部",
  round_index: "局次",
  fee_total: "收费合计",
  activity_id: "活动号",
  wanted: "申请数量",
  accepted: "已受理",
  money_after: "金币余额",
  chips_after: "筹码余额",
  rebate_activity: "返利活动号",
  rebate_owner: "房主 UID",
  fee_gold: "手续费",
  rebate_rate: "返利比例",
  rebate_gold: "返利金币",
  rebate_time: "返利时间",
  code: "房号",
  owner_uid: "房主 UID",
  phase: "阶段",
  round_no: "局数",
  changed_at: "更新时间",
  points: "积分",
  invite_code: "邀请码",
  round_id: "结算局号",
  level_id: "场次",
  end_time: "结束时间",
  tid: "桌号",
  banker_seats: "庄家席数",
  dealer_uid: "庄家 UID",
  dealer_delta: "庄家盈亏",
  seat: "座位",
  amount: "下注额",
  delta: "盈亏",
  chips: "筹码",
  turnBlc: "盈亏",
  before_chips: "期初筹码",
  after_chips: "期末筹码",
  nickName: "昵称",
  isZhuang: "坐庄",
  cardType: "牌型",
  grab: "抢庄倍数",
  xiazhu: "下注倍数",
  score: "积分",
  area: "下注区",
  kind: "类型",
  size: "文件字节",
  time: "时间",
  card_count: "房卡余额",
  gold: "金币余额",
  vault_gold: "保险柜存款",
  claimable_income: "可领收益",
  total_income: "累计收益",
  remark: "备注说明",
  goods_id: "商品编号",
  goods_name: "商品名称",
  exchange_code: "兑换码",
  fulfilled_by: "核销人",
  fulfilled_at: "发放时间",
  contact: "联系方式",
  sourceLabel: "来源",
  visibilityLabel: "可见范围",
};
export function Mark() {
  return (
    <span className="mark" aria-hidden="true">
      <i />
      <i />
      <i />
    </span>
  );
}
export function Brand() {
  return (
    <div className="brand">
      <Mark />
      <strong>千玺游戏</strong>
    </div>
  );
}
export function Field({ label, children, optional = false }) {
  const generatedId = useId();
  const id = children.props.id ?? generatedId;
  const isSelect = children.type === "select";
  const isSearchInput =
    children.type === "input" && children.props.type === "search";
  const control = isSelect ? (
    <SelectControl id={id} {...children.props} />
  ) : isSearchInput ? (
    <div className="filter-input">
      <Glyph name="search" />
      {React.cloneElement(children, { id })}
      {Boolean(children.props.value) &&
        typeof children.props.onChange === "function" && (
          <button
            className="filter-clear"
            type="button"
            aria-label="清除输入"
            title="清除输入"
            onClick={() => {
              const target = { value: "", name: children.props.name || "" };
              children.props.onChange({ target, currentTarget: target });
            }}
          >
            <IconClose aria-hidden="true" />
          </button>
        )}
    </div>
  ) : (
    React.cloneElement(children, { id })
  );
  return (
    <div className="field">
      <label htmlFor={id}>
        {label}
        {optional && <span className="field-optional">选填</span>}
      </label>
      {control}
    </div>
  );
}
export function PasswordInput(props) {
  const [visible, setVisible] = useState(false);
  const [resetTick, setResetTick] = useState(0);
  const wrapRef = useRef(null);
  useEffect(() => {
    const form = wrapRef.current?.closest?.("form");
    if (!form) return;
    const onReset = () => {
      setVisible(false);
      setResetTick((t) => t + 1);
    };
    form.addEventListener("reset", onReset);
    return () => form.removeEventListener("reset", onReset);
  }, []);
  const Eye = visible ? IconEyeOpened : IconEyeClosedSolid;
  const action = visible ? "隐藏密码" : "显示密码";
  return (
    <span ref={wrapRef} style={{ display: "contents" }}>
      <Input
        key={resetTick}
        {...props}
        type={visible ? "text" : "password"}
        suffix={
          <button
            className="field-toggle"
            type="button"
            aria-label={action}
            title={action}
            disabled={props.disabled}
            onClick={() => setVisible((current) => !current)}
          >
            <Eye aria-hidden="true" />
          </button>
        }
      />
    </span>
  );
}
export function Panel({ title, children, hint, action }) {
  return (
    <section className="panel">
      <header className="panel-heading">
        <div>
          <h2>{title}</h2>
          {hint && <p>{hint}</p>}
        </div>
        {action}
      </header>
      {children}
    </section>
  );
}
export function Primary({
  children,
  disabled = false,
  onClick,
  htmlType,
  danger = false,
  size,
  icon,
}) {
  return (
    <Button
      htmlType={htmlType ?? (onClick ? "button" : "submit")}
      theme="solid"
      type={danger ? "danger" : "primary"}
      className={danger ? "op-btn-danger" : undefined}
      disabled={disabled}
      onClick={onClick}
      size={size}
      icon={icon}
    >
      {children}
    </Button>
  );
}
export function Action({
  children,
  onClick,
  disabled = false,
  danger = false,
  size,
  title,
  htmlType,
}) {
  return (
    <Button
      theme="borderless"
      type={danger ? "danger" : "primary"}
      className={danger ? "op-action-danger" : undefined}
      onClick={onClick}
      disabled={disabled}
      size={size}
      title={title}
      htmlType={htmlType}
    >
      {children}
    </Button>
  );
}
export function Badge({ tone = "muted", children, className = "" }) {
  return (
    <span className={"op-badge is-" + tone + (className ? " " + className : "")}>
      {children}
    </span>
  );
}
export function CopyButton({ text, label = "复制", compact = false, silent = false }) {
  const [done, setDone] = useState(false);
  const timerRef = useRef(null);
  useEffect(
    () => () => {
      if (timerRef.current) window.clearTimeout(timerRef.current);
    },
    [],
  );
  async function handleCopy(e) {
    e.stopPropagation();
    const ok = await copyText(text);
    if (ok) {
      setDone(true);
      if (!silent) notify("已复制到剪贴板。", { tone: "good", duration: 1800 });
      if (timerRef.current) window.clearTimeout(timerRef.current);
      timerRef.current = window.setTimeout(() => {
        timerRef.current = null;
        setDone(false);
      }, 1500);
    } else if (!silent) {
      notify("复制失败，请手动选中复制。", { tone: "warn" });
    }
  }
  return (
    <button
      type="button"
      className={"op-copy-btn" + (compact ? " is-compact" : "") + (done ? " is-done" : "")}
      title={done ? "已复制" : label}
      aria-label={done ? "已复制" : label}
      onClick={handleCopy}
    >
      <Glyph name={done ? "tick" : "copy"} />
      {!compact && <span>{done ? "已复制" : label}</span>}
    </button>
  );
}
export function SummaryStrip({ items = [], label = "统计指标" }) {
  if (!items.length) return null;
  return (
    <div className="op-summary-strip" role="group" aria-label={label}>
      {items.map((item) => {
        const clickable = typeof item.onClick === "function";
        const cls =
          "op-kpi-card" +
          (item.tone ? " is-" + item.tone : "") +
          (item.active ? " is-active" : "") +
          (clickable ? " is-clickable" : "");
        const content = (
          <>
            <span className="op-kpi-label">{item.label}</span>
            <strong className="op-kpi-value">
              {typeof item.value === "number"
                ? item.value.toLocaleString("zh-CN")
                : item.value}
            </strong>
            {item.hint && <small className="op-kpi-hint">{item.hint}</small>}
          </>
        );
        return clickable ? (
          <button
            key={item.key || item.label}
            type="button"
            className={cls}
            aria-pressed={Boolean(item.active)}
            onClick={item.onClick}
          >
            {content}
          </button>
        ) : (
          <div key={item.key || item.label} className={cls}>
            {content}
          </div>
        );
      })}
    </div>
  );
}
export function Message({ value, onClose }) {
  if (!value || typeof value.text !== "string" || !value.text) return null;
  const isError = Boolean(value.error || value.tone === "bad");
  const isWarn = !isError && value.tone === "warn";
  return (
    <div
      className={
        "feedback" + (isError ? " is-error" : isWarn ? " is-warn" : "")
      }
      role={isError ? "alert" : "status"}
    >
      <span>{value.text}</span>
      {onClose && (
        <button
          type="button"
          className="feedback-close"
          aria-label="关闭提示"
          onClick={onClose}
        >
          <IconClose aria-hidden="true" />
        </button>
      )}
    </div>
  );
}
export function useTask() {
  const [busy, setBusy] = useState(false),
    [message, setMessage] = useState(null),
    lock = useRef(false),
    live = useRef(true);
  useEffect(() => {
    live.current = true;
    return () => {
      live.current = false;
    };
  }, []);
  async function run(fn) {
    if (lock.current) return;
    lock.current = true;
    setBusy(true);
    setMessage(null);
    try {
      const text = await fn();
      if (typeof text === "string" && text.trim() && live.current)
        setMessage({ text });
    } catch (e) {
      if (e.name !== "AbortError" && live.current)
        setMessage({ error: true, text: e.message });
    } finally {
      lock.current = false;
      if (live.current) setBusy(false);
    }
  }
  return { busy, message, clearMessage: () => setMessage(null), run };
}
export function useLoad(path, body) {
  const [state, setState] = useState({ loading: Boolean(path) }),
    [tick, setTick] = useState(0);
  const bodyKey = body === undefined ? "" : JSON.stringify(body);
  const basePath = path ? String(path).split("?")[0] : "";
  const prevBaseRef = useRef(basePath);
  const silentRef = useRef(false);
  const overridePathRef = useRef(null);
  useEffect(() => {
    const c = new AbortController();
    const isSilent = silentRef.current;
    silentRef.current = false;
    const reqPath = overridePathRef.current || path;
    overridePathRef.current = null;
    if (!reqPath) {
      prevBaseRef.current = "";
      setState({});
      return;
    }
    const reqBase = String(reqPath).split("?")[0];
    const sameEndpoint = prevBaseRef.current === reqBase;
    prevBaseRef.current = reqBase;
    // 仅在同一接口路径刷新/翻页/筛选时保留上一帧数据；静默轮询不闪烁透明度和阻断点击
    if (!isSilent) {
      setState((prev) =>
        sameEndpoint && prev.data !== undefined
          ? { data: prev.data, refreshing: true }
          : { loading: true },
      );
    }
    request(reqPath, bodyKey ? JSON.parse(bodyKey) : undefined, c.signal)
      .then((data) => {
        if (!c.signal.aborted) setState({ data });
      })
      .catch((e) => {
        if (!c.signal.aborted && e.name !== "AbortError")
          setState((prev) => (isSilent && prev.data !== undefined ? prev : { error: e.message }));
      });
    return () => c.abort();
  }, [path, basePath, bodyKey, tick]);
  return {
    ...state,
    reload: (silent = false, overridePath = null) => {
      silentRef.current = silent === true;
      overridePathRef.current = overridePath || null;
      setTick((v) => v + 1);
    },
  };
}
export function Loading() {
  return (
    <div className="skeleton" role="status" aria-label="加载中">
      <i />
      <i />
      <i />
    </div>
  );
}
export function Load({ state, children }) {
  if (state.loading && state.data === undefined) return <Loading />;
  if (state.error)
    return (
      <div className="load-error" role="alert">
        <span>{state.error}</span>
        <Action onClick={state.reload}>重试</Action>
      </div>
    );
  if (state.data == null) return null;
  return (
    <div className={state.refreshing ? "load-body is-refreshing" : "load-body"}>
      {children(state.data)}
    </div>
  );
}
const quantityFields = new Set([
  "price",
  "display_price",
  "goodsprice",
  "amount",
  "money",
  "money_after",
  "chips",
  "chips_after",
  "redeemed_chips",
  "gold_credited",
  "gold_count",
  "gold_count_display",
  "card_cound",
  "before_chips",
  "after_chips",
  "min_capital",
  "area_limit",
  "capital",
  "player_score",
  "paid_amount",
  "commission_cents",
  "point_count",
  "repository_point",
  "fixed_share",
  "extra_share",
  "cards",
  "card_count",
  "gold",
  "vault_gold",
  "claimable_income",
  "total_income",
  "cardnum",
  "cardcount",
  "roomcard_num",
  "yaoqing_roomcards",
  "balance_after",
  "agentincome",
  "parentincome",
  "grandparentincome",
  "surplus",
  "income",
  "use_money",
  "count",
  "player_count",
  "seats",
  "tableCount",
  "play_count",
  "order_count",
  "points",
  "score",
  "delta",
  "turnBlc",
  "dealer_delta",
  "fee_gold",
  "rebate_gold",
  "fee_total",
  "commission",
  "discount",
  "size",
  "billAmount",
  "localAmount",
  "bill_amount",
  "local_amount",
  "threshold_cards",
  "visits",
]);
const narrativeFields = new Set([
  "advice",
  "note",
  "remark",
  "description",
  "detail",
  "content",
  "reason",
  "change_content",
  "resolution",
  "permissionTitles",
  "permissions",
]);
function columnType(key) {
  if (quantityFields.has(key)) return "quantity";
  if (narrativeFields.has(key)) return "narrative";
  if (
    /(?:_at|_date|_time|_login)$/.test(key) ||
    /(?:At|Date|Time|Login)$/.test(key) ||
    ["date", "addtime", "created", "time"].includes(key)
  )
    return "date";
  if (/(?:id|_no|code)$/i.test(key)) return "identity";
  if (
    /(?:Count|Amount|Yuan|Gmv|Gold|Chips|Points|Point|Pool|Cards|Orders|Rounds|Rooms|Hours|Minutes|Sec|Days|Stock|Profit|Total|Price|Aov|Burn|Spent|Entrants|Balance|Actions|Bought|Redeemed|Dispatched|Restocked|Members|Partners|Players|Buyers|Owners|Users|Logins|Devices|Failures|Granted|Locked|Variance|Children|Num)$/.test(
      key,
    ) ||
    key === "logins24h"
  )
    return "quantity";
  return "text";
}

const localDate = new Intl.DateTimeFormat("zh-CN", {
  timeZone: "Asia/Shanghai",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
});
function timeValue(value) {
  const raw = String(value);
  // 仅转换明确带时区的时间或 Unix 时间戳。数据库本地时间按原字符展示。
  const unix = /^(?:[1-9]\d{9}|[1-9]\d{12})$/.test(raw);
  const zoned = /^\d{4}-\d{2}-\d{2}T.+(?:Z|[+-]\d{2}:?\d{2})$/i.test(raw);
  const date =
    unix || zoned
      ? new Date(unix ? Number(raw) * (raw.length === 10 ? 1000 : 1) : raw)
      : null;
  if (date && Number.isFinite(date.getTime())) {
    const [day, time] = localDate.format(date).split(" ");
    return (
      <time className="record-time" dateTime={date.toISOString()} title={raw}>
        {day}
        <span>{time}</span>
      </time>
    );
  }
  const local = /^(\d{4}-\d{2}-\d{2})[ T](\d{2}:\d{2}:\d{2}(?:\.\d+)?)$/.exec(
    raw,
  );
  return local ? (
    <time className="record-time" dateTime={raw.replace(" ", "T")}>
      {local[1]}
      <span>{local[2]}</span>
    </time>
  ) : (
    raw
  );
}

const statusFields = new Set([
  "display_status",
  "display_phase",
  "state",
  "status",
  "statusLabel",
  "delivery",
  "delivery_state",
  "review_state",
  "wechat_bound",
  "accepted",
  "accepted_text",
  "card_receipt",
  "publication",
  "visibilityLabel",
]);
const goodStates = new Set([
  "上架",
  "已发布",
  "展示中",
  "开启",
  "正常",
  "已绑定",
  "已支付",
  "已发放",
  "已确认",
  "已批准并到账",
  "已到账",
  "已结单",
  "一致",
  "已关联发卡流水",
  "2 · 发布",
  "玩家可见",
]);
const warnStates = new Set([
  "待发放",
  "待复核",
  "待处理",
  "待生效",
  "待支付",
  "待核实",
  "对局中",
  "等待入座",
]);
const badStates = new Set([
  "已封禁",
  "已退回",
  "排期缺失",
  "未执行",
  "无关联发卡流水",
]);

export function recordValue(key, value, type = columnType(key)) {
  if (value == null || value === "")
    return <span className="record-null">—</span>;
  if (
    key === "ordersstatus" &&
    (String(value) === "0" || String(value) === "1")
  ) {
    const paid = String(value) === "1";
    return (
      <span className={paid ? "record-state is-paid" : "record-state is-warn"}>
        {paid ? "已支付" : "待支付"}
      </span>
    );
  }
  if (statusFields.has(key) && typeof value === "string") {
    const tone = goodStates.has(value)
      ? "is-good"
      : warnStates.has(value)
        ? "is-warn"
        : badStates.has(value)
          ? "is-bad"
          : "is-muted";
    return <span className={"record-state " + tone}>{value}</span>;
  }
  if (typeof value === "boolean") return value ? "是" : "否";
  if (React.isValidElement(value)) return value;
  if (typeof value === "object") return JSON.stringify(value);
  if (type === "date") return timeValue(value);
  if (type === "quantity") {
    // 直接对十进制字符串分组，保留账务原始小数位和精度。
    const parts = /^(-?)(\d+)(\.\d+)?$/.exec(String(value));
    if (parts)
      return (
        parts[1] +
        parts[2].replace(/\B(?=(\d{3})+(?!\d))/g, ",") +
        (parts[3] || "")
      );
  }
  return String(value);
}

export function Table({
  rows = [],
  columns,
  emptyColumns,
  title = "记录列表",
  action,
  renderers = {},
  rowKey,
  onRowClick,
  selectedKey,
  empty = "暂无记录。",
  labels: extra = {},
}) {
  const region = useRef(null);
  const regionId = React.useId();
  const [edges, setEdges] = useState({
    left: false,
    right: false,
    vertical: false,
  });
  const keys =
    columns ??
    (rows?.length
      ? [...new Set(rows.flatMap(Object.keys))]
      : (emptyColumns ?? []));
  const headers = keys.map((key) => ({
    key,
    label: extra[key] ?? labels[key] ?? key,
    type: columnType(key),
  }));
  const hasRows = Boolean(rows?.length);
  const hasTable = headers.length > 0 || hasRows;
  useEffect(() => {
    const scroller = region.current;
    if (!scroller) return;
    function measure() {
      const left = scroller.scrollLeft > 1;
      const right =
        scroller.scrollWidth - scroller.clientWidth - scroller.scrollLeft > 1;
      const vertical = scroller.scrollHeight - scroller.clientHeight > 1;
      setEdges((prev) =>
        prev.left === left && prev.right === right && prev.vertical === vertical
          ? prev
          : { left, right, vertical },
      );
    }
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(scroller);
    if (scroller.firstElementChild)
      observer.observe(scroller.firstElementChild);
    scroller.addEventListener("scroll", measure, { passive: true });
    return () => {
      observer.disconnect();
      scroller.removeEventListener("scroll", measure);
    };
  }, [hasTable, keys.length, rows.length]);
  function shift(direction) {
    const scroller = region.current;
    scroller.scrollBy({ left: direction * scroller.clientWidth * 0.75 });
  }
  function resolveKey(row, index) {
    if (typeof rowKey === "function") return rowKey(row, index);
    if (typeof rowKey === "string" && row?.[rowKey] != null) return row[rowKey];
    const auto =
      row?.id ??
      row?.record_id ??
      row?.orderid ??
      row?.request_id ??
      row?.userid ??
      row?.group_id;
    return auto != null ? String(auto) + "-" + index : index;
  }
  return (
    <div className="record-list">
      {(edges.left || edges.right) && (
        <div className="record-tools">
          <span>横向查看更多列</span>
          <div className="record-nudges">
            <button
              type="button"
              aria-label="向左查看列"
              aria-controls={regionId}
              disabled={!edges.left}
              onClick={() => shift(-1)}
            >
              <Glyph name="chevron" />
            </button>
            <button
              type="button"
              aria-label="向右查看列"
              aria-controls={regionId}
              disabled={!edges.right}
              onClick={() => shift(1)}
            >
              <Glyph name="chevron" />
            </button>
          </div>
        </div>
      )}
      <div
        className={
          "table-scroll" +
          (edges.left ? " has-left" : "") +
          (edges.right ? " has-right" : "")
        }
        id={regionId}
        ref={region}
        role="region"
        aria-label={title}
        tabIndex={edges.left || edges.right || edges.vertical ? 0 : undefined}
      >
        {hasTable && (
          <table aria-label={title}>
            <thead>
              <tr>
                {headers.map(({ key, label, type }) => (
                  <th scope="col" key={key} data-type={type}>
                    {label}
                  </th>
                ))}
                {action && (
                  <th className="record-actions" scope="col">
                    操作
                  </th>
                )}
              </tr>
            </thead>
            <tbody>
              {rows?.map((row, i) => {
                const k = resolveKey(row, i);
                const selected =
                  selectedKey != null &&
                  (String(row?.id ?? row?.record_id ?? k) === String(selectedKey));
                return (
                  <tr
                    key={k}
                    className={
                      (onRowClick ? "is-clickable" : "") +
                      (selected ? " is-selected" : "")
                    }
                    tabIndex={onRowClick ? 0 : undefined}
                    onClick={
                      onRowClick
                        ? (e) => {
                            if (e.target.closest("button, a, input, select, textarea"))
                              return;
                            onRowClick(row);
                          }
                        : undefined
                    }
                    onKeyDown={
                      onRowClick
                        ? (e) => {
                            if (
                              (e.key !== "Enter" && e.key !== " ") ||
                              e.target.closest("button, a, input, select, textarea")
                            )
                              return;
                            e.preventDefault();
                            onRowClick(row);
                          }
                        : undefined
                    }
                  >
                    {headers.map(({ key, type }) => (
                      <td key={key} data-type={type} data-field={key}>
                        {renderers[key] ? (
                          renderers[key](row[key], row)
                        ) : (
                          <span className="record-value">
                            {recordValue(key, row[key], type)}
                          </span>
                        )}
                      </td>
                    ))}
                    {action && <td className="record-actions">{action(row)}</td>}
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
        {!hasRows && (
          <div className="record-empty" role="status">
            <Glyph name="orders" />
            <span>{empty}</span>
          </div>
        )}
      </div>
    </div>
  );
}
export function Pager({ page, more, change, count }) {
  return (
    <nav className="pager" aria-label="分页">
      <span className="pager-index" aria-current="page">
        第 <strong>{page + 1}</strong> 页
        {count != null && <span className="pager-count">本页 {count} 条</span>}
      </span>
      <div className="pager-controls">
        <button
          type="button"
          disabled={page === 0}
          onClick={() => change(page - 1)}
        >
          <Glyph name="chevron" /> 上一页
        </button>
        <button type="button" disabled={!more} onClick={() => change(page + 1)}>
          下一页 <Glyph name="chevron" />
        </button>
      </div>
    </nav>
  );
}
export const values = (form) => Object.fromEntries(new FormData(form));

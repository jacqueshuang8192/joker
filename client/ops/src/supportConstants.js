/**
 * 运营后台客服接待台与工单队列共用的常量定义与时间辅助函数：
 * 包含接口路径、工单状态/来源/分类/归属筛选映射、客服会话筛选维度与快捷回复模板。
 */

export const CHAT_PATH = "workbench/chat";
export const CASE_PATH = "workbench/cases";
export const CASE_PAGE_SIZE = 50;

/** 通知全局（如侧栏未读角标）刷新客服/工单待办数。 */
export function broadcastSupportChange() {
  window.dispatchEvent(new Event("joker:support-updated"));
}

/** 工单状态中文展示名。 */
export const CASE_STATUS_NAMES = {
  open: "待处理",
  resolved: "已结单",
  all: "全部状态",
};

/** 工单归属筛选维度。 */
export const CASE_SCOPE_FILTERS = [
  { id: "all", label: "全部工单" },
  { id: "unread", label: "玩家新回复" },
  { id: "unclaimed", label: "待认领" },
  { id: "mine", label: "我负责的" },
];

/** 工单来源中文展示名（区分玩家自助提交、客服转单、后台登记、订单核查与历史投诉反馈）。 */
export const CASE_SOURCE_NAMES = {
  player: "玩家提交",
  chat_msg: "客服转单",
  complaints: "历史投诉",
  feedback: "历史反馈",
  game_message: "客户端异常",
  order: "充值订单",
  manual: "后台登记",
};

/** 工单来源筛选下拉选项。 */
export const CASE_SOURCE_OPTIONS = {
  "": "全部来源",
  player_all: "玩家提交 + 客服转单",
  player: "仅玩家自助提交",
  chat_msg: "仅在线客服转单",
  has_room: "关联牌桌争议（含房号）",
  manual: "后台登记",
  order: "充值订单",
  complaints: "历史投诉",
  feedback: "历史反馈",
  game_message: "客户端异常日志",
};

/** 申诉与争议工单标准分类选项（新建工单用）。 */
export const CASE_CATEGORIES = {
  账号申诉: "账号申诉",
  结算争议: "结算争议",
  充值问题: "充值问题",
  兑换核销: "兑换核销",
  玩法建议: "玩法建议",
  VIP回访: "VIP回访",
  其他问题: "其他问题",
};

/** 工单筛选可选的全量分类（包含历史转单与订单核查类别）。 */
export const CASE_FILTER_CATEGORIES = {
  "": "全部类别",
  ...CASE_CATEGORIES,
  充值核查: "充值核查",
  玩家投诉: "玩家投诉",
  玩家反馈: "玩家反馈",
};

/** 工单来源对应的徽章色调。 */
export function caseSourceTone(sourceKind) {
  switch (sourceKind) {
    case "player":
      return "info";
    case "chat_msg":
      return "warn";
    case "order":
      return "good";
    default:
      return "muted";
  }
}

/** 工单流转事件动作的语义样式分类（用于时间线视觉区分）。 */
export function caseEventKind(row) {
  const action = String(row.action || "");
  const visible =
    row.visible_to_player === true || Number(row.visible_to_player) === 1;
  if (action === "结单") return { kind: "resolve", tone: "good", visible: true };
  if (action === "重开工单") return { kind: "staff", tone: "warn", visible: true };
  if (action === "客服回复" || action === "客服转工单")
    return { kind: "staff", tone: "info", visible: true };
  if (action === "玩家提交" || action === "玩家补充")
    return { kind: "player", tone: "warn", visible: true };
  if (action === "跟进") return { kind: "internal", tone: "muted", visible: false };
  return { kind: "system", tone: "muted", visible };
}

/** 在线客服会话列表的筛选维度（组合服务端 status 与 scope 参数）。 */
export const CHAT_SCOPE_FILTERS = [
  { id: "unread", status: "open", scope: "unread", label: "新消息未读" },
  { id: "awaiting", status: "open", scope: "awaiting", label: "待回复" },
  { id: "open", status: "open", scope: "all", label: "接待中" },
  { id: "mine", status: "open", scope: "mine", label: "我认领的" },
  { id: "unclaimed", status: "open", scope: "unclaimed", label: "待认领" },
  { id: "closed", status: "closed", scope: "all", label: "已结束" },
  { id: "all", status: "all", scope: "all", label: "全部" },
];

/** 客服接待台一键填充的常用快捷回复话术。 */
export const CHAT_QUICK_REPLIES = [
  "您好，请问有什么可以帮您？",
  "收到，正在为您核查相关记录，请稍候片刻。",
  "麻烦提供下具体房号、充值单号或兑换码，方便快速核实。",
  "您反馈的问题已处理完成，请重新刷新客户端确认。",
];

/** 工单处理台常用回复与结单话术模板。 */
export const CASE_QUICK_REPLIES = {
  reply: [
    "您好，已收到您的工单，我们正在核查相关记录，有进展会第一时间同步您。",
    "麻烦补充具体的 8 位房号、充值商户单号或发生时间，方便更快定位核实。",
    "已为您完成核查与处理，请重新登录或刷新客户端确认，如有其他疑问可继续补充。",
  ],
  note: [
    "已调阅玩家服务档案与近期牌桌记录，待进一步核对结算明细。",
    "已同步财务/技术同学复核，等待确认结果后统一回复玩家。",
  ],
  resolve: [
    "已核对牌谱与结算明细，本局计分与余额变动准确无误，感谢您的反馈。",
    "相关问题已处理完成并生效，请重新刷新客户端确认，祝您游戏愉快。",
    "已核销对应积分兑换记录并完成发放，如有疑问请随时联系在线客服。",
  ],
};

/** 从 YYYY-MM-DD HH:mm:ss 或 ISO 字符串中提取日历日期部分。 */
export function extractDateKey(raw) {
  if (!raw) return "";
  const match = /^(\d{4}-\d{2}-\d{2})/.exec(String(raw));
  return match ? match[1] : "";
}

function beijingDayStr(offsetDays = 0) {
  const ts = Date.now() - offsetDays * 86400000;
  return new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(new Date(ts));
}

/** 将会话时间格式化为更易扫读的简洁形式（今天 14:20 / 昨天 23:10 / 12-03 18:05），统一按北京时间校准。 */
export function formatCompactTime(raw) {
  if (!raw) return "";
  const str = String(raw);
  const match = /^(\d{4}-\d{2}-\d{2})[ T](\d{2}:\d{2})/.exec(str);
  if (!match) return str;
  const [, dayStr, hm] = match;
  const today = beijingDayStr(0);
  const yesterday = beijingDayStr(1);
  if (dayStr === today) return "今天 " + hm;
  if (dayStr === yesterday) return "昨天 " + hm;
  return dayStr.slice(5) + " " + hm;
}

/** 聊天消息日期分隔标签（今天 / 昨天 / YYYY-MM-DD），统一按北京时间校准。 */
export function formatDayLabel(dayKey) {
  if (!dayKey) return "";
  const today = beijingDayStr(0);
  const yesterday = beijingDayStr(1);
  if (dayKey === today) return "今天";
  if (dayKey === yesterday) return "昨天";
  return dayKey;
}

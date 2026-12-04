/**
 * 运营后台客服接待台与工单队列共用的常量定义：
 * 包含接口路径、工单状态/来源/分类中文映射、客服会话筛选维度与常用快捷回复模板。
 */

export const CHAT_PATH = "workbench/chat";
export const CASE_PATH = "workbench/cases";
export const CASE_PAGE_SIZE = 50;

/** 工单状态中文展示名。 */
export const CASE_STATUS_NAMES = {
  open: "待处理",
  resolved: "已结单",
  all: "全部状态",
};

/** 工单来源中文展示名（区分玩家自助提交、客服转单与历史投诉反馈）。 */
export const CASE_SOURCE_NAMES = {
  player: "玩家提交",
  chat_msg: "客服转单",
  complaints: "历史投诉",
  feedback: "历史反馈",
  order: "充值订单",
};

/** 申诉与争议工单标准分类选项。 */
export const CASE_CATEGORIES = {
  账号申诉: "账号申诉",
  结算争议: "结算争议",
  充值问题: "充值问题",
  兑换核销: "兑换核销",
  玩法建议: "玩法建议",
  其他问题: "其他问题",
};

/** 在线客服会话列表的筛选维度（组合服务端 status 与 scope 参数）。 */
export const CHAT_SCOPE_FILTERS = [
  { id: "unread", status: "open", scope: "unread", label: "待回复" },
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

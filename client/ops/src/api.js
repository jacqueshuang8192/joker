/**
 * 运营后台统一请求客户端：
 * 所有请求均附带同源 Cookie、禁缓存标记与 X-Joker-Ops 防 CSRF 请求头，
 * 并通过 generation 代次隔离登录/登出切换时的在途请求，防止旧会话 401 误踢新会话。
 */
let generation = 0;
let expire = () => {};

/** 注册会话失效（401）全局回调。 */
export function setExpiryHandler(fn) {
  expire = fn;
}

/** 登录切换或退出时推进请求代次，丢弃尚未返回的旧会话请求。 */
export function resetRequests() {
  generation++;
}

/** 发送运营接口请求：body 为 undefined 时走 GET，传入对象时自动以 JSON POST 提交。 */
export async function request(path, body, signal) {
  const started = generation;
  const options = {
    credentials: "same-origin",
    cache: "no-store",
    signal,
    headers: { "X-Joker-Ops": "1" },
  };
  if (body !== undefined) {
    options.method = "POST";
    if (path === "workbench/cards" || path === "agency/cards")
      options.headers["X-Joker-Card-Receipt"] = "review-v1";
    options.headers["Content-Type"] = "application/json";
    options.body = JSON.stringify(body);
  }
  const response = await fetch(path, options);
  if (started !== generation)
    throw new DOMException("会话已切换", "AbortError");
  if (!response.ok) {
    if (
      response.status === 401 &&
      !["login", "session", "agency/login", "agency/session"].includes(path)
    )
      expire();
    if (response.status === 403) window.dispatchEvent(new Event("joker:access-denied"));
    const defaults = {
      400: "请核对填写的字段。",
      401: "登录信息无效，请重新登录。",
      403: "当前账号无权执行此操作。",
      404: "未找到记录。",
      409: "记录与当前状态冲突，请刷新后重试。",
      429: "操作频繁，请稍后重试。",
    };
    let detail;
    try {
      const err = await response.json();
      detail = err.detail || err.message;
    } catch {}
    const error = new Error(
      (typeof detail === "string" &&
      /[\u3400-\u9fff]/.test(detail) &&
      detail.length < 160
        ? detail
        : defaults[response.status]) || "请求失败，请稍后重试。",
    );
    error.status = response.status;
    throw error;
  }
  if (!response.headers.get("content-type")?.includes("json")) {
    return null;
  }
  const payload = await response.json();
  // 防御历史玩家接口拦截器偶发返回的 HTTP 200 + {returnCode != "0"} 信封，避免前端误判为正常业务数据
  if (
    payload &&
    typeof payload === "object" &&
    !Array.isArray(payload) &&
    "returnCode" in payload &&
    String(payload.returnCode) !== "0"
  ) {
    const err = new Error(payload.error || "接口返回状态异常，请刷新后重试。");
    err.status = 401;
    throw err;
  }
  return payload;
}
/** 拼接 URL 查询参数，自动过滤值为 undefined / null 的字段。 */
export function query(path, values) {
  return (
    path +
    "?" +
    new URLSearchParams(
      Object.entries(values).filter(([, v]) => v !== undefined && v !== null),
    )
  );
}

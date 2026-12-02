// 所有运营请求走同源会话。账号过期只由当前会话的请求触发退出。
let generation = 0;
let expire = () => {};
export function setExpiryHandler(fn) {
  expire = fn;
}
export function resetRequests() {
  generation++;
}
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
  return response.headers.get("content-type")?.includes("json")
    ? response.json()
    : null;
}
export function query(path, values) {
  return (
    path +
    "?" +
    new URLSearchParams(
      Object.entries(values).filter(([, v]) => v !== undefined && v !== null),
    )
  );
}

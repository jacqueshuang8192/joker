import { readCardReceipt } from "./cardReceipt";
import React, { useEffect, useId, useRef, useState } from "react";
import { IconClose } from "@douyinfe/semi-icons";
import {
  Action,
  Button,
  Field,
  Glyph,
  Load,
  Message,
  Pager,
  Panel,
  PasswordInput,
  Primary,
  Table,
  useLoad,
  useTask,
  values,
} from "./ui";
import { query, request } from "./api";
import { confirmAction } from "./feedback";

export function Tabs({
  items,
  value,
  onChange,
  label = "视图",
  badges = {},
  badgeTones = {},
}) {
  return (
    <nav aria-label={label} className="op-tabs">
      {Object.entries(items).map(([id, title]) => {
        const count = badges[id];
        const showBadge = typeof count === "number" && count > 0;
        const tone = badgeTones[id] || "muted";
        return (
          <button
            key={id}
            type="button"
            aria-current={value === id ? "page" : undefined}
            onClick={() => onChange(id)}
          >
            <span>{title}</span>
            {showBadge && (
              <span className={"op-tab-badge is-" + tone}>
                {count > 99 ? "99+" : count}
              </span>
            )}
          </button>
        );
      })}
    </nav>
  );
}
export const allowed = (identity, permission) =>
  identity?.permissions?.includes(permission);
export const numberField = (name, label, min = 1, max = 2147483647) => ({
  name,
  label,
  type: "number",
  min,
  max,
  step: 1,
});
export const uidField = {
  name: "uid",
  label: "玩家 UID",
  inputMode: "numeric",
  pattern: "[1-9][0-9]{0,17}",
};
export const noteField = (name = "reason", label = "操作原因") => ({
  name,
  label,
  type: "textarea",
  maxLength: 200,
});
export function FormFields({ fields, initial = {} }) {
  return (
    <div className="op-fields">
      {fields.map((f) => f.render ? (
        <React.Fragment key={f.name}>{f.render(initial)}</React.Fragment>
      ) : (
        <Field key={f.name} label={f.label} optional={f.optional}>
          {f.options ? (
            <select
              name={f.name}
              required={!f.optional}
              defaultValue={
                initial[f.name] ??
                f.defaultValue ??
                Object.keys(f.options)[0]
              }
            >
              {Object.entries(f.options).map(([k, v]) => (
                <option key={k} value={k}>
                  {v}
                </option>
              ))}
            </select>
          ) : f.type === "textarea" ? (
            <textarea
              name={f.name}
              defaultValue={initial[f.name] ?? ""}
              maxLength={f.maxLength ?? 2000}
              placeholder={f.placeholder}
              required={!f.optional}
              rows="3"
            />
          ) : f.type === "password" ? (
            <PasswordInput
              name={f.name}
              defaultValue={initial[f.name] ?? f.defaultValue ?? ""}
              autoComplete={f.autocomplete ?? "new-password"}
              readOnly={f.readOnly}
              minLength={f.minLength}
              maxLength={f.maxLength}
              pattern={f.pattern}
              required={!f.optional}
              placeholder={f.placeholder}
            />
          ) : (
            <input
              name={f.name}
              type={f.type ?? "text"}
              defaultValue={initial[f.name] ?? f.defaultValue ?? ""}
              autoComplete={f.autocomplete}
              readOnly={f.readOnly}
              minLength={f.minLength}
              maxLength={f.maxLength}
              min={f.min}
              max={f.max}
              step={f.step}
              pattern={f.pattern}
              inputMode={f.inputMode}
              placeholder={f.placeholder}
              required={!f.optional}
            />
          )}
        </Field>
      ))}
    </div>
  );
}

export function Form({
  fields = [],
  initial = {},
  onSave,
  submit = "保存",
  inline = false,
  children,
  close,
  confirmText,
  confirmTitle = "确认提交",
  confirmDanger = false,
  danger = false,
  onDone,
}) {
  const task = useTask();
  async function send(e) {
    e.preventDefault();
    const form = e.currentTarget;
    const data = values(form);
    if (confirmText) {
      const text =
        typeof confirmText === "function" ? confirmText(data) : confirmText;
      if (text) {
        const ok = await confirmAction({
          title: confirmTitle,
          message: text,
          confirmLabel: submit,
          danger: confirmDanger || danger,
        });
        if (!ok) return;
      }
    }
    task.run(async () => {
      const result = await onSave(data, form);
      if (onDone) onDone(result);
      return typeof result === "string" ? result : undefined;
    });
  }
  return (
    <form
      className={inline ? "op-edit op-query" : "op-edit"}
      onSubmit={send}
    >
      <fieldset disabled={task.busy}>
        {fields.length > 0 && <FormFields fields={fields} initial={initial} />}
        {children}
        <div className="op-actions">
          <Primary disabled={task.busy} danger={danger}>
            {task.busy ? "正在提交…" : submit}
          </Primary>
          {close && (
            <Action onClick={close} disabled={task.busy}>
              取消
            </Action>
          )}
        </div>
      </fieldset>
      <Message value={task.message} onClose={task.clearMessage} />
    </form>
  );
}
export function Dialog({
  title,
  onClose,
  children,
  note,
  wide = false,
  size,
  closeOnBackdrop = true,
}) {
  const ref = useRef(null),
    heading = useId(),
    trigger = useRef(document.activeElement);
  useEffect(() => {
    const dialog = ref.current;
    if (dialog && !dialog.open) dialog.showModal();
    return () => {
      if (dialog?.open) dialog.close();
      if (trigger.current?.isConnected) trigger.current.focus?.();
    };
  }, []);
  function cancel(e) {
    if (ref.current?.querySelector("fieldset:disabled")) {
      e?.preventDefault();
      return;
    }
    onClose();
  }
  const resolvedSize = size || (wide ? "lg" : "md");
  return (
    <dialog
      className={"op-dialog is-" + resolvedSize + (wide ? " is-wide" : "")}
      ref={ref}
      onCancel={(e) => {
        e.preventDefault();
        cancel(e);
      }}
      onClick={(e) => {
        if (closeOnBackdrop && e.target === ref.current) cancel(e);
      }}
      aria-labelledby={heading}
    >
      <header className="op-dialog-head">
        <div className="op-dialog-heading">
          <h2 id={heading}>{title}</h2>
          {note && <p className="op-note">{note}</p>}
        </div>
        <button
          type="button"
          className="op-close"
          onClick={cancel}
          aria-label="关闭对话框"
        >
          <IconClose aria-hidden="true" />
        </button>
      </header>
      <div className="op-dialog-body">{children}</div>
    </dialog>
  );
}

// 空结果只有 []。预留该报表的列标题；有记录时使用接口实际返回的字段。
const reportHeaders = {
  members: "userid nick_name username state agent_id create_date last_login",
  agents: "id username userid parentid status cardcount discount addtime",
  applications: "id username userid status parentid addtime",
  rebates:
    "id userid money agentid agentincome parentid parentincome grandparentid grandparentincome surplus create_time",
  agentReports:
    "id agent_id date player_count play_count order_count use_money surplus",
  clubs: "group_id show_group_id group_name ower_id owner_name create_time",
  unions: "id union_name cost_pattern commission create_time",
  clubMembers: "id group_id show_group_id group_name player_id nick_name up_player_id player_type create_time",
  promoters: "id user_id promoter_id promoter_name date yaoqing_roomcards",
  issued:
    "request_id uid agent_id cards balance_after reason operator_name created_at",
  complaints: "id user_id type advice addtime",
  feedback: "id user_id content date",
  publishedArticles: "id title updated_at",
  articles: "id title content published updated_at",
  tests: "userid level isTest status create_time",
  gameMessages: "id uid level type msg date",
  games: "game_Id name level type is_show status",
};

export function Report({
  List = Table,
  kind,
  title,
  placeholder,
  action,
  columns,
  labels,
  extra,
  summary,
  filters,
  params,
  renderers,
  initialKey = "",
  navSeq,
  refresh = 0,
  format,
  empty,
}) {
  const normalizedInitialKey =
    initialKey !== undefined && initialKey !== null
      ? String(initialKey).trim()
      : "";
  const [page, setPage] = useState(0),
    [key, setKey] = useState(normalizedInitialKey),
    [entry, setEntry] = useState(normalizedInitialKey);
  const paramsKey = params ? JSON.stringify(params) : "";
  const prevParamsKeyRef = useRef(paramsKey);
  const effectivePage = prevParamsKeyRef.current === paramsKey ? page : 0;
  useEffect(() => {
    if (prevParamsKeyRef.current !== paramsKey) {
      prevParamsKeyRef.current = paramsKey;
      setPage(0);
    }
  }, [paramsKey]);
  const initialSig = `${normalizedInitialKey}::${navSeq ?? ""}`;
  const prevInitialSigRef = useRef(initialSig);
  useEffect(() => {
    if (prevInitialSigRef.current !== initialSig) {
      prevInitialSigRef.current = initialSig;
      setEntry(normalizedInitialKey);
      setKey(normalizedInitialKey);
      setPage(0);
    }
  }, [initialSig, normalizedInitialKey]);
  const resource = useLoad(
    query("workbench/reports/" + kind, {
      ...(params || {}),
      key,
      page: effectivePage,
    }),
  );
  const searchInput = useRef(null);
  const inputId = useId();
  const initialRefresh = useRef(refresh);
  useEffect(() => {
    if (initialRefresh.current !== refresh) {
      initialRefresh.current = refresh;
      resource.reload();
    }
  }, [refresh]);
  function search(e) {
    e.preventDefault();
    if (key === entry.trim() && page === 0) resource.reload();
    setKey(entry.trim());
    setPage(0);
  }
  function resetSearch() {
    setEntry("");
    setKey("");
    setPage(0);
    searchInput.current?.focus();
  }
  return (
    <Panel title={title} action={typeof extra === "function" ? extra(key) : extra}>
      {typeof summary === "function" ? summary(key) : summary}
      <form
        role="search"
        aria-label={title}
        onSubmit={search}
        className="report-filter"
      >
        <div className="field">
          <label htmlFor={inputId}>查询条件</label>
          <div className="filter-input">
            <Glyph name="search" />
            <input
              id={inputId}
              ref={searchInput}
              type="search"
              enterKeyHint="search"
              maxLength="100"
              value={entry}
              onChange={(e) => setEntry(e.target.value)}
              placeholder={placeholder || "输入编号或名称"}
            />
            {(entry || key) && (
              <button
                className="filter-clear"
                type="button"
                aria-label="清除筛选"
                title="清除筛选"
                onClick={resetSearch}
              >
                <IconClose aria-hidden="true" />
              </button>
            )}
          </div>
        </div>
        {filters}
        <div className="op-actions">
          <Primary htmlType="submit">查询</Primary>
          <Action onClick={() => resource.reload()} title="刷新当前列表">
            刷新
          </Action>
        </div>
      </form>
      <Load state={resource}>
        {(rows) => (
          <>
            <List
              rows={format ? rows.slice(0, 50).map(format) : rows.slice(0, 50)}
              columns={columns}
              labels={labels}
              renderers={renderers}
              action={action}
              title={title}
              emptyColumns={reportHeaders[kind]?.split(" ")}
              empty={empty ?? (key ? "没有符合筛选条件的记录。" : "暂无记录。")}
            />
            <Pager
              page={effectivePage}
              more={rows.length > 50}
              change={setPage}
              count={Math.min(rows.length, 50)}
            />
          </>
        )}
      </Load>
    </Panel>
  );
}

/** 兼容 HTTP 局域网与非安全上下文的标准 UUID v4 生成器（基于 crypto.getRandomValues）。 */
export function uuidV4() {
  if (typeof crypto !== "undefined" && typeof crypto.getRandomValues === "function") {
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    bytes[6] = (bytes[6] & 15) | 64;
    bytes[8] = (bytes[8] & 63) | 128;
    const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
    return [
      hex.slice(0, 8),
      hex.slice(8, 12),
      hex.slice(12, 16),
      hex.slice(16, 20),
      hex.slice(20),
    ].join("-");
  }
  return (
    Date.now().toString(16).padStart(12, "0").slice(-12) +
    "-4000-8000-" +
    Math.random().toString(16).slice(2, 14).padEnd(12, "0")
  );
}

// 服务器可能已经提交但客户端尚未收到响应。相同操作重试时复用编号，收到成功回执后才删除。
export async function checkedRequest(operator, path, payload, previousOperator = operator) {
  const serialized = JSON.stringify(payload);
  // HTTP 局域网没有 SubtleCrypto。完整参数编码也能精确区分同一标签页里的请求。
  const hash = crypto.subtle
    ? Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(serialized))),
        (b) => b.toString(16).padStart(2, "0")).join("")
    : encodeURIComponent(serialized);
  const keyFor = (owner) => ["joker-ops", owner, path, hash].join("/");
  const key = keyFor(operator);
  const oldKey = keyFor(previousOperator);
  let requestId = sessionStorage.getItem(key) ?? sessionStorage.getItem(oldKey);
  if (!requestId) {
    requestId = uuidV4();
  }
  sessionStorage.setItem(key, requestId);
  if (oldKey !== key && sessionStorage.getItem(oldKey) === requestId) sessionStorage.removeItem(oldKey);
  const isCardDispatch = path === "workbench/cards" || path === "agency/cards";
  let result;
  try {
    result = await request(path, { ...payload, requestId });
  } catch (err) {
    if (isCardDispatch && err.name !== "AbortError") {
      const explanation = err.status ? err.message : "派卡回执未确认，请使用相同参数重试。";
      throw new Error(explanation + " 原请求号 " + requestId, { cause: err });
    }
    throw err;
  }
  if (isCardDispatch) result = readCardReceipt(result, requestId, true);
  // 已离开页面的旧请求可能迟到，只清除它自己的回执号。
  if (sessionStorage.getItem(key) === requestId) sessionStorage.removeItem(key);
  return result;
}

export function FixedQuery({
  path,
  exportPath,
  title,
  fields,
  extra,
  action,
  columns,
  labels,
  format,
  refresh = 0,
}) {
  const [address, setAddress] = useState(null);
  const [exportHref, setExportHref] = useState(null);
  const result = useLoad(address);
  const prevRefresh = useRef(refresh);
  useEffect(() => {
    if (prevRefresh.current !== refresh) {
      prevRefresh.current = refresh;
      if (address) result.reload();
    }
  }, [refresh, address]);
  return (
    <Panel title={title}>
      <div className="split-line">
        <Form
          fields={fields}
          inline
          submit="查询"
          onSave={(data) => {
            const next = query(path, data);
            if (exportPath) setExportHref(query(exportPath, data));
            if (next === address) result.reload();
            else setAddress(next);
          }}
        />
        {exportPath && exportHref && (
          <a className="op-link" href={exportHref} download>
            导出当前流水（CSV）
          </a>
        )}
      </div>
      {extra}
      {address && (
        <Load state={result}>
          {(rows) => (
            <Table
              rows={format ? rows.map(format) : rows}
              title={title}
              action={action}
              labels={labels}
              columns={columns}
            />
          )}
        </Load>
      )}
    </Panel>
  );
}

export function SelectView({ items, children, label, initialView, navSeq }) {
  const [tab, setTab] = useState(() =>
    initialView && initialView in items ? initialView : Object.keys(items)[0],
  );
  useEffect(() => {
    if (initialView && initialView in items) setTab(initialView);
  }, [initialView, navSeq]);
  return (
    <>
      <Tabs items={items} value={tab} onChange={setTab} label={label} />
      <div key={tab} className="op-view">
        {children(tab)}
      </div>
    </>
  );
}

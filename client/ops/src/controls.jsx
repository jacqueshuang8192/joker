import React, { useEffect, useId, useRef, useState } from "react";
import {
  Action,
  Button,
  Field,
  Glyph,
  Load,
  Message,
  Pager,
  Panel,
  Primary,
  Table,
  useLoad,
  useTask,
  values,
} from "./ui";
import { query, request } from "./api";

export function Tabs({ items, value, onChange, label = "视图" }) {
  return (
    <nav aria-label={label} className="op-tabs">
      {Object.entries(items).map(([id, title]) => (
        <button
          key={id}
          type="button"
          aria-current={value === id ? "page" : undefined}
          onClick={() => onChange(id)}
        >
          {title}
        </button>
      ))}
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
export function Form({
  fields,
  initial = {},
  onSave,
  submit = "保存",
  children,
  close,
  confirmText,
  onDone,
}) {
  const task = useTask();
  function send(e) {
    e.preventDefault();
    const form = e.currentTarget;
    const data = values(form);
    if (
      confirmText &&
      !window.confirm(
        typeof confirmText === "function" ? confirmText(data) : confirmText,
      )
    )
      return;
    task.run(async () => {
      const result = await onSave(data, form);
      if (onDone) onDone(result);
      return result;
    });
  }
  return (
    <form className="op-edit" onSubmit={send}>
      <fieldset disabled={task.busy}>
        <div className="op-fields">
          {fields.map((f) => (
            <Field key={f.name} label={f.label}>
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
              ) : (
                <input
                  name={f.name}
                  type={f.type ?? "text"}
                  defaultValue={initial[f.name] ?? f.defaultValue ?? ""}
                  autoComplete={f.autocomplete}
                  readOnly={f.readOnly}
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
        {children}
        <div className="op-actions">
          <Primary disabled={task.busy}>
            {task.busy ? "正在提交…" : submit}
          </Primary>
          {close && (
            <Action onClick={close} disabled={task.busy}>
              取消
            </Action>
          )}
        </div>
      </fieldset>
      <Message value={task.message} />
    </form>
  );
}
export function Dialog({ title, onClose, children, note }) {
  const ref = useRef(null),
    heading = useId(),
    trigger = useRef(document.activeElement);
  useEffect(() => {
    const dialog = ref.current;
    dialog.showModal();
    return () => {
      dialog.close();
      trigger.current?.focus();
    };
  }, []);
  function cancel(e) {
    if (ref.current.querySelector("fieldset:disabled")) {
      e?.preventDefault();
      return;
    }
    onClose();
  }
  return (
    <dialog
      className="op-dialog"
      ref={ref}
      onCancel={cancel}
      aria-labelledby={heading}
    >
      <header>
        <h2 id={heading}>{title}</h2>
        <button
          type="button"
          className="op-close"
          onClick={cancel}
          aria-label="关闭对话框"
        >
          ×
        </button>
      </header>
      {note && <p className="op-note">{note}</p>}
      {children}
    </dialog>
  );
}

export function Report({
  kind,
  title,
  placeholder,
  action,
  columns,
  labels,
  extra,
  refresh = 0,
  format,
  empty,
}) {
  const [page, setPage] = useState(0),
    [key, setKey] = useState(""),
    [entry, setEntry] = useState("");
  const resource = useLoad(query("workbench/reports/" + kind, { key, page }));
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
  return (
    <Panel title={title}>
      <div className="op-tools">
        <form onSubmit={search} className="op-filter">
          <Field label="筛选条件">
            <input
              type="search"
              maxLength="100"
              value={entry}
              onChange={(e) => setEntry(e.target.value)}
              placeholder={placeholder || "输入编号或名称"}
            />
          </Field>
          <Primary>查询</Primary>
          {(entry || key) && (
            <Action
              onClick={() => {
                setEntry("");
                setKey("");
                setPage(0);
              }}
            >
              重置
            </Action>
          )}
        </form>
        {extra}
      </div>
      <Load state={resource}>
        {(rows) => (
          <>
            <Table
              rows={format ? rows.slice(0, 50).map(format) : rows.slice(0, 50)}
              columns={columns}
              labels={labels}
              action={action}
              empty={empty}
            />
            <Pager page={page} more={rows.length > 50} change={setPage} />
          </>
        )}
      </Load>
    </Panel>
  );
}

// 服务器可能已经提交但客户端尚未收到响应。相同操作重试时复用编号，收到成功回执后才删除。
export async function checkedRequest(operator, path, payload) {
  const bytes = new TextEncoder().encode(JSON.stringify(payload));
  const hash = Array.from(
    new Uint8Array(await crypto.subtle.digest("SHA-256", bytes)),
    (b) => b.toString(16).padStart(2, "0"),
  ).join("");
  const key = ["joker-ops", operator, path, hash].join("/");
  let requestId = sessionStorage.getItem(key);
  if (!requestId) {
    requestId = crypto.randomUUID();
    sessionStorage.setItem(key, requestId);
  }
  const result = await request(path, { ...payload, requestId });
  sessionStorage.removeItem(key);
  return result;
}

export function FixedQuery({
  path,
  title,
  fields,
  extra,
  action,
  columns,
  labels,
}) {
  const [address, setAddress] = useState(null);
  const result = useLoad(address);
  return (
    <Panel title={title}>
      <Form
        fields={fields}
        submit="查询"
        onSave={(data) => {
          const next = query(path, data);
          if (next === address) result.reload();
          else setAddress(next);
        }}
      />
      {extra}
      {address && (
        <Load state={result}>
          {(rows) => (
            <Table
              rows={rows}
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

export function SelectView({ items, children, label }) {
  const [tab, setTab] = useState(Object.keys(items)[0]);
  return (
    <>
      <Tabs items={items} value={tab} onChange={setTab} label={label} />
      <div key={tab} className="op-view">
        {children(tab)}
      </div>
    </>
  );
}

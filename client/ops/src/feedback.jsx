import React, { useEffect, useId, useRef, useState } from "react";
import Button from "@douyinfe/semi-ui/lib/es/button/index.js";
import { IconClose } from "@douyinfe/semi-icons";

/**
 * 运营后台全局轻提示（Toast）、统一确认弹窗（ConfirmDialog）与安全剪贴板工具。
 * 替代原生 window.confirm 与沉底易被忽略的局部提示条，确保高频运营操作反馈清晰、可取消、无阻塞。
 */

let toastSeq = 0;
const toastListeners = new Set();
let toastItems = [];
const toastTimers = new Map();

function emitToasts() {
  for (const fn of toastListeners) fn(toastItems);
}

/** 触发右上角自动消失提示；tone 支持 info / good / warn / bad。 */
export function notify(text, options = {}) {
  if (typeof text !== "string" || !text.trim()) return;
  const { tone = "good", duration = 3600 } = options;
  const id = ++toastSeq;
  if (toastItems.length >= 4) {
    for (const evicted of toastItems.slice(0, toastItems.length - 3)) {
      const timer = toastTimers.get(evicted.id);
      if (timer) {
        window.clearTimeout(timer);
        toastTimers.delete(evicted.id);
      }
    }
  }
  toastItems = [...toastItems.slice(-3), { id, text: text.trim(), tone }];
  emitToasts();
  if (duration > 0) {
    const timer = window.setTimeout(() => dismissToast(id), duration);
    toastTimers.set(id, timer);
  }
}

export function dismissToast(id) {
  const timer = toastTimers.get(id);
  if (timer) {
    window.clearTimeout(timer);
    toastTimers.delete(id);
  }
  const next = toastItems.filter((item) => item.id !== id);
  if (next.length !== toastItems.length) {
    toastItems = next;
    emitToasts();
  }
}

/** 挂载于应用根部的全局 Toast 容器（优先使用 Popover top-layer，保证在模态弹窗之上可见）。 */
export function ToastHost() {
  const [items, setItems] = useState(toastItems);
  const hostRef = useRef(null);
  useEffect(() => {
    toastListeners.add(setItems);
    return () => toastListeners.delete(setItems);
  }, []);
  useEffect(() => {
    const el = hostRef.current;
    if (!el || typeof el.showPopover !== "function") return;
    try {
      if (items.length > 0) {
        // 先关闭再打开，将 Toast 提升到最新打开的 <dialog> 之上
        if (el.matches(":popover-open")) el.hidePopover();
        el.showPopover();
      } else if (el.matches(":popover-open")) {
        el.hidePopover();
      }
    } catch {
      // 忽略不支持或卸载瞬间的 Popover 状态错误
    }
  }, [items]);
  if (!items.length) return null;
  return (
    <div
      ref={hostRef}
      popover="manual"
      className="op-toast-stack"
      aria-live="polite"
      aria-atomic="false"
    >
      {items.map((item) => (
        <div
          key={item.id}
          className={"op-toast is-" + item.tone}
          role={item.tone === "bad" ? "alert" : "status"}
        >
          <span>{item.text}</span>
          <button
            type="button"
            className="op-toast-close"
            aria-label="关闭提示"
            onClick={() => dismissToast(item.id)}
          >
            <IconClose aria-hidden="true" />
          </button>
        </div>
      ))}
    </div>
  );
}

let confirmListener = null;

/**
 * 打开非阻塞式确认对话框，返回 Promise<boolean>。
 * 支持传入字符串简写或完整配置 { title, message, confirmLabel, cancelLabel, danger }。
 */
export function confirmAction(config) {
  const opts =
    typeof config === "string"
      ? { title: "确认操作", message: config }
      : { title: "确认操作", ...config };
  if (!confirmListener) {
    return Promise.resolve(window.confirm(opts.message || opts.title));
  }
  return new Promise((resolve) => {
    confirmListener({ ...opts, resolve });
  });
}

/** 挂载于应用根部的全局确认对话框宿主。 */
export function ConfirmHost() {
  const [pending, setPending] = useState(null);
  const pendingRef = useRef(null);
  const dialogRef = useRef(null);
  const headingId = useId();
  const triggerRef = useRef(null);

  useEffect(() => {
    confirmListener = (request) => {
      triggerRef.current = document.activeElement;
      // 若连续触发两次确认框，先在 updater 外部将前一个未决 Promise 置为取消，避免副作用与悬挂泄漏
      const previous = pendingRef.current;
      pendingRef.current = request;
      previous?.resolve(false);
      setPending(request);
    };
    return () => {
      confirmListener = null;
      const dangling = pendingRef.current;
      pendingRef.current = null;
      dangling?.resolve(false);
    };
  }, []);

  useEffect(() => {
    const el = dialogRef.current;
    if (!pending || !el) return;
    if (!el.open) el.showModal();
    return () => {
      if (el.open) el.close();
      triggerRef.current?.focus?.();
    };
  }, [pending]);

  function finish(accepted) {
    const current = pendingRef.current;
    pendingRef.current = null;
    setPending(null);
    current?.resolve(accepted);
  }

  if (!pending) return null;
  return (
    <dialog
      ref={dialogRef}
      className="op-dialog op-confirm-dialog"
      aria-labelledby={headingId}
      onCancel={(e) => {
        e.preventDefault();
        finish(false);
      }}
      onClick={(e) => {
        if (e.target === dialogRef.current) finish(false);
      }}
    >
      <header className="op-dialog-head">
        <h2 id={headingId}>{pending.title || "确认操作"}</h2>
        <button
          type="button"
          className="op-close"
          aria-label="取消并关闭"
          onClick={() => finish(false)}
        >
          <IconClose aria-hidden="true" />
        </button>
      </header>
      <div className="op-dialog-body">
        {pending.message && <p className="op-confirm-message">{pending.message}</p>}
        <div className="op-actions op-confirm-actions">
          <Button theme="borderless" onClick={() => finish(false)}>
            {pending.cancelLabel || "取消"}
          </Button>
          <Button
            theme="solid"
            type={pending.danger ? "danger" : "primary"}
            className={pending.danger ? "op-btn-danger" : undefined}
            autoFocus
            onClick={() => finish(true)}
          >
            {pending.confirmLabel || "确认"}
          </Button>
        </div>
      </div>
    </dialog>
  );
}

/** 兼容 HTTPS 与局域网 HTTP 环境（含模态 <dialog> 顶层焦点隔离场景）的统一复制工具。 */
export async function copyText(text) {
  const value = String(text ?? "");
  if (!value) return false;
  if (navigator.clipboard?.writeText) {
    try {
      await navigator.clipboard.writeText(value);
      return true;
    } catch {
      // 局域网非安全上下文降级走 textarea 复制
    }
  }
  const prevFocus = document.activeElement;
  const openDialogs = document.querySelectorAll("dialog[open]");
  // showModal() 顶层弹窗会使 body 下普通节点进入 inert 态，须挂载到当前最顶层 dialog 内部才能选中复制
  const host = openDialogs.length
    ? openDialogs[openDialogs.length - 1]
    : document.body;
  const area = document.createElement("textarea");
  area.value = value;
  area.setAttribute("readonly", "");
  area.style.position = "fixed";
  area.style.top = "0";
  area.style.left = "0";
  area.style.opacity = "0";
  area.style.pointerEvents = "none";
  host.appendChild(area);
  area.focus();
  area.select();
  area.setSelectionRange(0, value.length);
  let ok = false;
  try {
    ok = document.execCommand("copy");
  } catch {
    ok = false;
  }
  host.removeChild(area);
  prevFocus?.focus?.();
  return ok;
}

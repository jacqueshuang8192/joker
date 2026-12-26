import React, { useEffect, useId, useLayoutEffect, useMemo, useRef, useState } from "react";
import { IconChevronDown, IconClose, IconSearch, IconTick } from "@douyinfe/semi-icons";

/** 将 React 节点数组稳定转为纯文本，兼容 <option>{name} · {level}</option> 写法。 */
function flattenText(node) {
  if (node == null || typeof node === "boolean") return "";
  if (typeof node === "string" || typeof node === "number") return String(node);
  if (Array.isArray(node)) return node.map(flattenText).join("");
  if (React.isValidElement(node)) return flattenText(node.props?.children);
  return "";
}

/** 从 options 属性或标准 <option>/<optgroup> 子节点中提取统一选项数组。 */
function collectOptions(children, optionsProp) {
  if (Array.isArray(optionsProp)) {
    return optionsProp.map((item) =>
      typeof item === "object" && item !== null
        ? {
            value: String(item.value ?? ""),
            label: String(item.label ?? item.value ?? ""),
            disabled: Boolean(item.disabled),
            group: item.group || null,
          }
        : { value: String(item), label: String(item), disabled: false, group: null },
    );
  }
  if (optionsProp && typeof optionsProp === "object") {
    return Object.entries(optionsProp).map(([k, v]) => ({
      value: String(k),
      label: String(v),
      disabled: false,
      group: null,
    }));
  }
  const list = [];
  function walk(nodes, group) {
    React.Children.forEach(nodes, (child) => {
      if (!React.isValidElement(child)) return;
      if (child.type === React.Fragment) {
        walk(child.props.children, group);
        return;
      }
      if (child.type === "optgroup") {
        walk(child.props.children, child.props.label || null);
        return;
      }
      if (child.type === "option") {
        const label = flattenText(child.props.children).trim();
        const rawValue =
          child.props.value !== undefined ? String(child.props.value) : label;
        list.push({
          value: rawValue,
          label: label || rawValue,
          disabled: Boolean(child.props.disabled),
          group,
        });
      }
    });
  }
  walk(children, null);
  return list;
}

/**
 * 运营后台统一自定义下拉框：
 * - 使用原生 HTML Popover API（popover="manual"）在浏览器 Top Layer 渲染浮层，
 *   确保在 <dialog>.showModal() 弹窗内和滚动容器中永远不被裁剪或遮挡；
 * - 完整兼容受控（value/onChange）与非受控表单（name/defaultValue/required/form.reset）；
 * - 选项数 >= 8 时自动展示内置关键词检索框，支持键盘上下选择、回车确认与 ESC 关闭。
 */
export function SelectControl({
  id,
  name,
  value,
  defaultValue,
  onChange,
  disabled = false,
  required = false,
  placeholder = "请选择",
  searchable,
  options: optionsProp,
  children,
  className = "",
  "aria-label": ariaLabel,
}) {
  const autoId = useId();
  const triggerId = id || autoId;
  const listboxId = triggerId + "-listbox";

  const items = useMemo(
    () => collectOptions(children, optionsProp),
    [children, optionsProp],
  );

  const isControlled = value !== undefined;
  const initialFallback =
    defaultValue !== undefined
      ? String(defaultValue)
      : (items[0]?.value ?? "");
  const [innerValue, setInnerValue] = useState(initialFallback);
  const dirtyRef = useRef(false);

  useEffect(() => {
    dirtyRef.current = false;
  }, [defaultValue]);

  // 当异步选项（例如游戏列表或商品列表）加载完成后，保留未手动修改前的 defaultValue 初始项
  useEffect(() => {
    if (isControlled || items.length === 0) return;
    setInnerValue((prev) => {
      if (
        !dirtyRef.current &&
        defaultValue !== undefined &&
        items.some((it) => it.value === String(defaultValue))
      ) {
        return String(defaultValue);
      }
      if (items.some((it) => it.value === prev)) return prev;
      if (defaultValue !== undefined && items.some((it) => it.value === String(defaultValue))) {
        return String(defaultValue);
      }
      return items[0].value;
    });
  }, [isControlled, items, defaultValue]);

  const currentValue = isControlled
    ? value == null
      ? ""
      : String(value)
    : innerValue;

  const selectedOption = useMemo(
    () => items.find((it) => it.value === currentValue) || null,
    [items, currentValue],
  );

  const [open, setOpen] = useState(false);
  const [queryText, setQueryText] = useState("");
  const [activeIndex, setActiveIndex] = useState(-1);
  const [invalid, setInvalid] = useState(false);
  const [menuStyle, setMenuStyle] = useState(null);
  const [placement, setPlacement] = useState("bottom");

  const rootRef = useRef(null);
  const triggerRef = useRef(null);
  const menuRef = useRef(null);
  const searchRef = useRef(null);
  const optionRefs = useRef([]);

  const showSearch = searchable ?? items.length >= 8;

  const visibleItems = useMemo(() => {
    const q = queryText.trim().toLowerCase();
    if (!q) return items;
    return items.filter(
      (it) =>
        it.label.toLowerCase().includes(q) ||
        it.value.toLowerCase().includes(q),
    );
  }, [items, queryText]);

  // 监听所属 <form> 的 reset 事件，恢复默认选项
  useEffect(() => {
    const form = rootRef.current?.closest("form");
    if (!form || isControlled) return;
    function onReset() {
      setInnerValue(
        defaultValue !== undefined
          ? String(defaultValue)
          : (items[0]?.value ?? ""),
      );
      dirtyRef.current = false;
      setInvalid(false);
    }
    form.addEventListener("reset", onReset);
    return () => form.removeEventListener("reset", onReset);
  }, [isControlled, defaultValue, items]);

  function computePosition() {
    const trigger = triggerRef.current;
    if (!trigger) return;
    if (disabled || trigger.matches(":disabled")) {
      setOpen(false);
      return;
    }
    const rect = trigger.getBoundingClientRect();
    if (rect.bottom < 0 || rect.top > window.innerHeight) {
      setOpen(false);
      return;
    }
    const margin = 10;
    const gap = 6;
    const spaceBelow = window.innerHeight - rect.bottom - margin - gap;
    const spaceAbove = rect.top - margin - gap;
    const openUp = spaceBelow < 210 && spaceAbove > spaceBelow;
    const width = Math.max(rect.width, 152);
    const maxWidth = Math.min(window.innerWidth - margin * 2, Math.max(rect.width, 340));
    const renderedWidth = Math.min(maxWidth, Math.max(width, menuRef.current?.offsetWidth || maxWidth));
    const clampedLeft = Math.max(
      margin,
      Math.min(rect.left, window.innerWidth - renderedWidth - margin),
    );
    const maxHeight = Math.max(120, Math.min(312, (openUp ? spaceAbove : spaceBelow)));
    setPlacement(openUp ? "top" : "bottom");
    setMenuStyle({
      left: `${Math.round(clampedLeft)}px`,
      ...(openUp
        ? { bottom: `${Math.round(window.innerHeight - rect.top + gap)}px`, top: "auto" }
        : { top: `${Math.round(rect.bottom + gap)}px`, bottom: "auto" }),
      minWidth: `${Math.round(width)}px`,
      maxWidth: `${Math.round(maxWidth)}px`,
      "--op-select-max-h": `${Math.round(maxHeight)}px`,
    });
  }

  function closeMenu(returnFocus = false) {
    setOpen(false);
    setQueryText("");
    if (returnFocus) {
      requestAnimationFrame(() => triggerRef.current?.focus());
    }
  }

  function openMenu() {
    if (disabled || triggerRef.current?.disabled || triggerRef.current?.matches(":disabled")) return;
    computePosition();
    const selIdx = items.findIndex((it) => it.value === currentValue && !it.disabled);
    const firstEnabled = items.findIndex((it) => !it.disabled);
    setActiveIndex(selIdx >= 0 ? selIdx : firstEnabled);
    setOpen(true);
  }

  // 组件或外层 <fieldset disabled> 变为禁用态时立即收起已展开的浮层
  useEffect(() => {
    if (open && (disabled || triggerRef.current?.matches(":disabled"))) {
      closeMenu(false);
    }
  }, [disabled, open]);

  // 裁剪旧选项 DOM 引用，避免筛选缩小时残留已卸载节点引用
  optionRefs.current.length = visibleItems.length;

  function commitValue(opt) {
    if (!opt || opt.disabled) return;
    dirtyRef.current = true;
    if (!isControlled) setInnerValue(opt.value);
    setInvalid(false);
    if (onChange) {
      const target = { value: opt.value, name: name || "" };
      onChange({ target, currentTarget: target });
    }
    closeMenu(true);
  }

  // 打开/关闭原生 Popover Top Layer，并同步焦点与定位
  useLayoutEffect(() => {
    const menu = menuRef.current;
    if (!menu) return;
    if (open) {
      computePosition();
      try {
        if (typeof menu.showPopover === "function" && !menu.matches(":popover-open")) {
          menu.showPopover();
        }
      } catch {
        // 旧版浏览器降级为 fixed 定位
      }
      // Top Layer 展示后按真实渲染宽度二次校准右边界，避免贴右窄下拉被视口裁切
      requestAnimationFrame(() => computePosition());
      if (showSearch) {
        requestAnimationFrame(() => searchRef.current?.focus());
      } else {
        requestAnimationFrame(() => {
          const el = optionRefs.current[activeIndex];
          el?.scrollIntoView?.({ block: "nearest" });
        });
      }
    } else {
      try {
        if (typeof menu.hidePopover === "function" && menu.matches(":popover-open")) {
          menu.hidePopover();
        }
      } catch {
        // ignore
      }
    }
  }, [open]);

  // 打开期间监听外部点击、窗口缩放/滚动与 ESC（拦截事件防止关闭外层 <dialog>）
  useEffect(() => {
    if (!open) return;
    function onPointerDown(e) {
      if (
        rootRef.current?.contains(e.target) ||
        menuRef.current?.contains(e.target)
      ) {
        return;
      }
      closeMenu(false);
    }
    function onViewportChange(e) {
      if (e.type === "scroll" && menuRef.current?.contains(e.target)) return;
      computePosition();
    }
    function onGlobalKeyDown(e) {
      if (e.key === "Escape") {
        e.preventDefault();
        e.stopPropagation();
        closeMenu(true);
      } else if (e.key === "Tab") {
        closeMenu(false);
      }
    }
    document.addEventListener("pointerdown", onPointerDown, true);
    window.addEventListener("resize", onViewportChange);
    window.addEventListener("scroll", onViewportChange, true);
    window.addEventListener("keydown", onGlobalKeyDown, true);
    return () => {
      document.removeEventListener("pointerdown", onPointerDown, true);
      window.removeEventListener("resize", onViewportChange);
      window.removeEventListener("scroll", onViewportChange, true);
      window.removeEventListener("keydown", onGlobalKeyDown, true);
    };
  }, [open]);

  // 检索过滤变化时重置高亮项到首个可用项
  useEffect(() => {
    if (!open) return;
    const selIdx = visibleItems.findIndex(
      (it) => it.value === currentValue && !it.disabled,
    );
    const firstEnabled = visibleItems.findIndex((it) => !it.disabled);
    setActiveIndex(selIdx >= 0 ? selIdx : firstEnabled);
  }, [queryText, visibleItems.length]);

  function moveActive(delta) {
    if (!visibleItems.length) return;
    let next = activeIndex < 0 ? (delta > 0 ? -1 : 0) : activeIndex;
    for (let step = 0; step < visibleItems.length; step++) {
      next = (next + delta + visibleItems.length) % visibleItems.length;
      if (!visibleItems[next].disabled) {
        setActiveIndex(next);
        optionRefs.current[next]?.scrollIntoView?.({ block: "nearest" });
        return;
      }
    }
  }

  function handleKeyNav(e) {
    if (!open) {
      if (["ArrowDown", "ArrowUp", "Enter", " "].includes(e.key)) {
        e.preventDefault();
        openMenu();
      }
      return;
    }
    const inSearch = e.target === searchRef.current;
    if (e.key === "ArrowDown") {
      e.preventDefault();
      moveActive(1);
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      moveActive(-1);
    } else if (e.key === "Home" && !inSearch) {
      e.preventDefault();
      const first = visibleItems.findIndex((it) => !it.disabled);
      if (first >= 0) {
        setActiveIndex(first);
        optionRefs.current[first]?.scrollIntoView?.({ block: "nearest" });
      }
    } else if (e.key === "End" && !inSearch) {
      e.preventDefault();
      for (let i = visibleItems.length - 1; i >= 0; i--) {
        if (!visibleItems[i].disabled) {
          setActiveIndex(i);
          optionRefs.current[i]?.scrollIntoView?.({ block: "nearest" });
          break;
        }
      }
    } else if (e.key === "Enter" || (e.key === " " && !showSearch && !inSearch)) {
      e.preventDefault();
      const target = visibleItems[activeIndex];
      if (target && !target.disabled) commitValue(target);
    }
  }

  const displayLabel = selectedOption ? selectedOption.label : placeholder;
  const isPlaceholder =
    !selectedOption ||
    (currentValue === "" && /^请选择/.test(displayLabel));

  return (
    <div
      ref={rootRef}
      className={
        "field-select op-select" +
        (open ? " is-open" : "") +
        (invalid ? " is-invalid" : "") +
        (className ? " " + className : "")
      }
    >
      {/* 隐藏原生表单代理输入框：确保 FormData(form) 与 required 校验完全无缝生效 */}
      {(name || required) && (
        <input
          className="op-select-proxy"
          type="text"
          tabIndex={-1}
          aria-hidden="true"
          name={name}
          value={currentValue}
          required={required}
          disabled={disabled}
          onChange={() => {}}
          onInvalid={() => {
            setInvalid(true);
            triggerRef.current?.focus();
          }}
        />
      )}

      <button
        ref={triggerRef}
        id={triggerId}
        type="button"
        role={open && showSearch ? undefined : "combobox"}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={open ? listboxId : undefined}
        aria-activedescendant={open && !showSearch && activeIndex >= 0 ? `${listboxId}-opt-${activeIndex}` : undefined}
        aria-label={ariaLabel}
        disabled={disabled}
        className={"op-select-trigger" + (isPlaceholder ? " is-placeholder" : "")}
        onClick={() => (open ? closeMenu(false) : openMenu())}
        onKeyDown={handleKeyNav}
      >
        <span className="op-select-label">{displayLabel}</span>
        <span className="op-select-arrow" aria-hidden="true">
          <IconChevronDown />
        </span>
      </button>

      <div
        ref={menuRef}
        popover="manual"
        className={
          "op-select-popover" +
          (open ? " is-open" : "") +
          (placement === "top" ? " is-top" : "")
        }
        style={menuStyle || undefined}
      >
        {open && (
          <>
            {showSearch && (
              <div className="op-select-search">
                <IconSearch aria-hidden="true" />
                <input
                  ref={searchRef}
                  type="text"
                  role="combobox"
                  aria-expanded={open}
                  aria-controls={listboxId}
                  aria-autocomplete="list"
                  value={queryText}
                  onChange={(e) => setQueryText(e.target.value)}
                  onKeyDown={handleKeyNav}
                  placeholder="搜索选项…"
                  aria-label="筛选下拉选项"
                  aria-activedescendant={activeIndex >= 0 ? `${listboxId}-opt-${activeIndex}` : undefined}
                />
                {queryText && (
                  <button
                    type="button"
                    className="op-select-search-clear"
                    aria-label="清除搜索"
                    onClick={() => {
                      setQueryText("");
                      searchRef.current?.focus();
                    }}
                  >
                    <IconClose aria-hidden="true" />
                  </button>
                )}
              </div>
            )}
            <div
              id={listboxId}
              role="listbox"
              className="op-select-list"
            >
              {visibleItems.length > 0 ? (
                visibleItems.map((opt, idx) => {
                  const isSelected = opt.value === currentValue;
                  const isActive = idx === activeIndex;
                  const prevGroup = idx > 0 ? visibleItems[idx - 1].group : null;
                  const showGroup = opt.group && opt.group !== prevGroup;
                  return (
                    <React.Fragment key={opt.value + "__" + idx}>
                      {showGroup && (
                        <div className="op-select-group">{opt.group}</div>
                      )}
                      <button
                        ref={(el) => {
                          optionRefs.current[idx] = el;
                        }}
                        id={`${listboxId}-opt-${idx}`}
                        type="button"
                        role="option"
                        aria-selected={isSelected}
                        disabled={opt.disabled}
                        className={
                          "op-select-option" +
                          (isSelected ? " is-selected" : "") +
                          (isActive ? " is-active" : "")
                        }
                        onMouseEnter={() => !opt.disabled && setActiveIndex(idx)}
                        onMouseDown={(e) => e.preventDefault()}
                        onClick={() => commitValue(opt)}
                      >
                        <span className="op-select-option-text">{opt.label}</span>
                        {isSelected && (
                          <span className="op-select-check" aria-hidden="true">
                            <IconTick />
                          </span>
                        )}
                      </button>
                    </React.Fragment>
                  );
                })
              ) : (
                <div className="op-select-empty">没有匹配的选项</div>
              )}
            </div>
          </>
        )}
      </div>
    </div>
  );
}

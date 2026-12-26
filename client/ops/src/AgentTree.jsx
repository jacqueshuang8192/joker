import React, { useEffect, useMemo, useState } from "react";
import { Action, Badge, Load, SummaryStrip, useLoad } from "./ui";
import { Tabs } from "./controls";
import { query } from "./api";

const TREE_DAYS = { "7": "近 7 日", "30": "近 30 日" };
const DEPTH_LABELS = { 0: "当前根节点", 1: "一级下级", 2: "二级下级" };
const STATUS_META = {
  "1": { label: "正常", tone: "good" },
  "0": { label: "待审核", tone: "warn" },
  "-1": { label: "已停用", tone: "bad" },
};

function yuanFromCents(cents) {
  return "¥ " + ((Number(cents) || 0) / 100).toLocaleString("zh-CN", {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  });
}

function yuanText(val) {
  return "¥ " + (Number(val) || 0).toLocaleString("zh-CN", {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  });
}

function nodeMatches(node, keyword) {
  if (!keyword) return true;
  const kw = keyword.toLowerCase();
  if (
    String(node.id || "").includes(kw) ||
    String(node.uid || "").includes(kw) ||
    String(node.username || "").toLowerCase().includes(kw)
  ) {
    return true;
  }
  return (node.children || []).some((child) => nodeMatches(child, kw));
}

function collectExpandableIds(node, out = []) {
  if (!node) return out;
  if (Array.isArray(node.children) && node.children.length > 0) {
    out.push(node.id);
    for (const c of node.children) collectExpandableIds(c, out);
  }
  return out;
}

function TreeNode({
  node,
  keyword,
  collapsedIds,
  toggleCollapse,
  mode,
  onSelectAgent,
}) {
  if (!nodeMatches(node, keyword)) return null;
  const children = (node.children || []).filter((c) => nodeMatches(c, keyword));
  const hasChildren = (node.children || []).length > 0;
  const isCollapsed = collapsedIds.has(node.id) && !keyword;
  const st = STATUS_META[String(node.status)] || { label: String(node.status ?? "未知"), tone: "muted" };
  const selfM = node.self || {};
  const subM = node.subtree || {};
  const discount = Number(node.discount) || 100;

  return (
    <div className={"agent-tree-branch is-depth-" + node.depth}>
      <div className={"agent-tree-node is-depth-" + node.depth}>
        <div className="agent-tree-head">
          <div className="agent-tree-title">
            {hasChildren ? (
              <button
                type="button"
                className="agent-tree-toggle"
                aria-expanded={!isCollapsed}
                onClick={() => toggleCollapse(node.id)}
                title={isCollapsed ? "展开下级" : "收起下级"}
              >
                {isCollapsed ? "▸" : "▾"}
              </button>
            ) : (
              <span className="agent-tree-leaf-dot" aria-hidden="true">•</span>
            )}
            <Badge tone={node.depth === 0 ? "info" : "muted"}>
              {DEPTH_LABELS[node.depth] || `L${node.depth}`}
            </Badge>
            <strong>
              {node.username || "未命名"} <span>#{node.id}</span>
            </strong>
            <small>UID {node.uid || "—"}</small>
            <Badge tone={st.tone}>{st.label}</Badge>
            {discount > 0 && discount < 100 && (
              <Badge tone="info">{discount}% 折扣</Badge>
            )}
          </div>
          <div className="op-inline">
            {mode === "ops" && node.depth > 0 && onSelectAgent && (
              <Action onClick={() => onSelectAgent(node.id)}>
                {Number(node.directSubAgents) > 0
                  ? `以此下钻（${node.directSubAgents}直属）`
                  : "以此为根查看"}
              </Action>
            )}
          </div>
        </div>

        <div className="agent-tree-metrics">
          <div>
            <span>本人直属 GMV</span>
            <strong>{yuanText(selfM.paidGmv)}</strong>
            <small>
              {Number(selfM.paidOrders || 0)} 单 · {Number(selfM.boundPlayers || 0)} 会员
            </small>
          </div>
          <div>
            <span>伞下汇总 GMV</span>
            <strong>{yuanText(subM.paidGmv)}</strong>
            <small>
              {Number(subM.descendantAgents || 0)} 位下级 · {Number(subM.boundPlayers || 0)} 会员
            </small>
          </div>
          <div>
            <span>窗口分佣 / 可结余额</span>
            <strong>{yuanFromCents(selfM.windowCommissionCents)}</strong>
            <small>
              可结 {yuanFromCents(selfM.availableCommissionCents)}
              {Number(selfM.pendingSettlementCents) > 0
                ? ` · 冻结 ${yuanFromCents(selfM.pendingSettlementCents)}`
                : ""}
            </small>
          </div>
          <div>
            <span>房卡库存（本人 / 伞下）</span>
            <strong>{Number(node.cardCount || 0).toLocaleString("zh-CN")}</strong>
            <small>
              伞下合计 {Number(subM.cardCount || 0).toLocaleString("zh-CN")} 张
              {node.addtime ? ` · 加入 ${String(node.addtime).slice(0, 10)}` : ""}
            </small>
          </div>
        </div>
      </div>

      {hasChildren && !isCollapsed && children.length > 0 && (
        <div className="agent-tree-children">
          {children.map((child) => (
            <TreeNode
              key={child.id}
              node={child}
              keyword={keyword}
              collapsedIds={collapsedIds}
              toggleCollapse={toggleCollapse}
              mode={mode}
              onSelectAgent={onSelectAgent}
            />
          ))}
        </div>
      )}
    </div>
  );
}

/** 代理三级伞下拓扑树（支持运营后台任一代理下钻与代理自助端本人伞下查看）。 */
export default function AgentTree({ mode = "ops", agentId, initialKeyword = "", onSelectAgent }) {
  const [days, setDays] = useState("7");
  const [keyword, setKeyword] = useState(initialKeyword || "");
  const [collapsedIds, setCollapsedIds] = useState(() => new Set());

  useEffect(() => {
    setKeyword(initialKeyword || "");
    setCollapsedIds(new Set());
  }, [agentId, initialKeyword]);

  const apiPath =
    mode === "agency"
      ? query("agency/team-tree", { days })
      : agentId
        ? query(`workbench/agents/${agentId}/tree`, { days })
        : null;
  const csvPath =
    mode === "agency"
      ? query("agency/team-tree.csv", { days })
      : agentId
        ? query(`workbench/agents/${agentId}/tree.csv`, { days })
        : null;

  const resource = useLoad(apiPath);

  const expandableIds = useMemo(
    () => collectExpandableIds(resource.data?.root),
    [resource.data],
  );

  function toggleCollapse(id) {
    setCollapsedIds((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  }

  return (
    <div className="op-stack agent-tree-wrap">
      <div className="op-subbar">
        <Tabs label="统计窗口" items={TREE_DAYS} value={days} onChange={setDays} />
        <div className="op-inline">
          <div className="filter-input">
            <input
              type="search"
              value={keyword}
              onChange={(e) => setKeyword(e.target.value)}
              maxLength={40}
              placeholder="筛选账号 / 代理ID / UID"
              aria-label="筛选团队成员"
            />
          </div>
          {expandableIds.length > 1 && (
            <>
              <Action onClick={() => setCollapsedIds(new Set())}>全部展开</Action>
              <Action
                onClick={() =>
                  setCollapsedIds(new Set(expandableIds.filter((id) => id !== resource.data?.root?.id)))
                }
              >
                折叠二级
              </Action>
            </>
          )}
          {csvPath && (
            <a className="op-link" href={csvPath} download>
              导出架构（CSV）
            </a>
          )}
          <Action onClick={resource.reload}>刷新</Action>
        </div>
      </div>

      <Load state={resource}>
        {(data) => {
          const root = data.root;
          if (!root) return <p className="record-empty">未查询到代理拓扑数据。</p>;
          const sub = root.subtree || {};
          const selfM = root.self || {};
          return (
            <div className="op-stack">
              {mode === "ops" && data.parent && onSelectAgent && (
                <div className="agent-tree-breadcrumb">
                  <span>上级代理：</span>
                  <Action onClick={() => onSelectAgent(data.parent.id)}>
                    返回 #{data.parent.id}（{data.parent.username || "上级"}）
                  </Action>
                </div>
              )}

              {(data.level1Truncated || data.level2Truncated) && (
                <div className="feedback" role="status">
                  当前伞下团队人数较多，视图最多展示 100 位一级代理与 200 位二级代理；可点击具体一级代理节点进一步下钻查看。
                </div>
              )}

              <SummaryStrip
                label="伞下团队汇总"
                items={[
                  {
                    key: "agents",
                    label: "伞下代理人数",
                    value: `${Number(data.level1Count || 0)} 一级 / ${Number(data.level2Count || 0)} 二级`,
                    hint: `直属总数 ${Number(data.level1Total || 0)} 位`,
                    tone: "info",
                  },
                  {
                    key: "bound",
                    label: "伞下绑定会员",
                    value: Number(sub.boundPlayers || 0),
                    hint: `本人直属 ${Number(selfM.boundPlayers || 0)} 人`,
                    tone: "info",
                  },
                  {
                    key: "gmv",
                    label: `${TREE_DAYS[days]}伞下 GMV`,
                    value: yuanText(sub.paidGmv),
                    hint: `${Number(sub.paidOrders || 0)} 笔已付订单`,
                    tone: "good",
                  },
                  {
                    key: "comm",
                    label: `${TREE_DAYS[days]}伞下分佣`,
                    value: yuanFromCents(sub.windowCommissionCents),
                    hint: `本人可结 ${yuanFromCents(selfM.availableCommissionCents)}`,
                    tone: "info",
                  },
                  {
                    key: "cards",
                    label: "伞下房卡库存",
                    value: Number(sub.cardCount || 0),
                    hint: `本人库存 ${Number(root.cardCount || 0).toLocaleString("zh-CN")} 张`,
                    tone: "muted",
                  },
                ]}
              />

              <div className="agent-tree-canvas">
                {nodeMatches(root, keyword.trim()) ? (
                  <TreeNode
                    node={root}
                    keyword={keyword.trim()}
                    collapsedIds={collapsedIds}
                    toggleCollapse={toggleCollapse}
                    mode={mode}
                    onSelectAgent={onSelectAgent}
                  />
                ) : (
                  <p className="record-empty">
                    未在当前伞下团队中找到匹配“{keyword.trim()}”的代理节点。
                  </p>
                )}
              </div>
            </div>
          );
        }}
      </Load>
    </div>
  );
}

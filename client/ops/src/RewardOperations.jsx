import React, { useEffect, useMemo, useState } from "react";
import {
  Action,
  Badge,
  Button,
  CopyButton,
  Load,
  Message,
  Pager,
  Panel,
  SummaryStrip,
  Table,
  useLoad,
  useTask,
} from "./ui";
import { allowed, Dialog, Form, Tabs, uidField } from "./controls";
import { ContentList } from "./Content";
import { PlayerProfile } from "./PlayerProfile";
import { query, request } from "./api";
import { confirmAction, notify } from "./feedback";

const states = { all: "全部状态", pending: "待发放", delivered: "已发放或已确认", unknown: "待核实" };
const statusText = { 0: "待发放", 1: "已发放", 2: "已确认" };
const ANALYTICS_DAYS = { "7": "近 7 日", "30": "近 30 日" };
const lookupFields = [
  { name: "state", label: "履约状态", options: states },
  { ...uidField, optional: true },
  { name: "code", label: "兑换码", maxLength: 255, optional: true },
];

function renderSlaBadge(row) {
  if (row.status === 0) {
    const hours = Number(row.pendingHours ?? 0);
    if (hours >= 72) return <Badge tone="bad">超 72h · {hours}h</Badge>;
    if (row.overdue24h || hours >= 24) return <Badge tone="warn">超 24h · {hours}h</Badge>;
    return <Badge tone="info">等待 {hours}h</Badge>;
  }
  if (row.status === 1 || row.status === 2) {
    return <Badge tone="good">已核销</Badge>;
  }
  return <Badge tone="muted">待核实</Badge>;
}

export function Fulfillment({
  identity,
  hideTabs = false,
  initialCode = "",
  navSeq,
  navigate,
  RoomLookup,
  Tickets,
  ClubOverview,
}) {
  const [tab, setTab] = useState("fulfill");
  const [filter, setFilter] = useState(() =>
    initialCode
      ? { state: "all", code: initialCode, overdueOnly: false, goodsId: null, goodsName: "" }
      : { state: "pending", overdueOnly: false, goodsId: null, goodsName: "" },
  );
  const [cursors, setCursors] = useState([null]);
  useEffect(() => {
    if (initialCode) {
      setTab("fulfill");
      setFilter({ state: "all", code: initialCode, overdueOnly: false, goodsId: null, goodsName: "" });
      setCursors([null]);
    }
  }, [initialCode, navSeq]);
  const [analyticsDays, setAnalyticsDays] = useState("7");
  const [showAnalytics, setShowAnalytics] = useState(false);
  const [profileUid, setProfileUid] = useState(null);

  const body = useMemo(
    () => ({
      state: filter.overdueOnly ? "pending" : filter.state,
      uid: filter.uid || null,
      code: filter.code || null,
      overdueOnly: filter.overdueOnly || undefined,
      goodsId: filter.goodsId || undefined,
      before: cursors.at(-1),
    }),
    [filter, cursors],
  );
  const isFulfillView = tab === "fulfill" || hideTabs;
  const result = useLoad(isFulfillView ? "workbench/redemptions/search" : null, body);
  const analytics = useLoad(
    isFulfillView ? query("workbench/redemptions/analytics", { days: analyticsDays }) : null,
  );
  const task = useTask();
  const [scan, setScan] = useState(false);
  const [notice, setNotice] = useState("");
  const canFulfill = allowed(identity, "fulfill");
  const canManageGoods = allowed(identity, "content");
  const canViewPlayers = allowed(identity, "players");

  function confirmation(row) {
    return confirmAction({
      title: "确认交付并核销",
      message: `确认已将「${row.goods || "积分商品"}」交付给玩家 ${row.uid}？核销后将同步更新玩家端兑换状态。`,
      confirmLabel: "确认发放",
    });
  }
  function received(receipt) {
    if (cursors.length === 1 && cursors[0] === null) {
      result.reload();
    } else {
      setCursors([null]);
    }
    analytics.reload();
    window.dispatchEvent(new Event("joker:support-updated"));
    notify(`兑换记录 ${receipt.id} · ${statusText[receipt.status]}，经办人：${receipt.operator || "历史记录"}`);
  }
  async function fulfillCode({ code }) {
    const page = await request("workbench/redemptions/search", { code: code.trim(), state: "all" });
    if (!page.records.length) throw new Error("未找到此兑换码。");
    if (page.records.length !== 1) throw new Error("此历史兑换码重复，请用列表核对玩家后按记录发放。");
    const row = page.records[0];
    if (row.status !== 0 && row.status !== 1 && row.status !== 2)
      throw new Error("该记录历史发放状态不明，请先核实。");
    if (row.status === 0 && !(await confirmation(row))) return null;
    return request("workbench/redemptions/fulfill", { code: code.trim() });
  }

  async function fulfill(row) {
    if (!(await confirmation(row))) return;
    setNotice("");
    task.run(async () => {
      const receipt = await request("workbench/redemptions/fulfill", { id: row.id });
      received(receipt);
    });
  }

  function toggleOverdue(nextVal) {
    setCursors([null]);
    setFilter((prev) => ({
      ...prev,
      state: nextVal ? "pending" : prev.state,
      overdueOnly: nextVal,
    }));
  }

  function filterByGoods(goodsId, goodsName) {
    setCursors([null]);
    setFilter((prev) => ({
      ...prev,
      state: "pending",
      overdueOnly: false,
      goodsId,
      goodsName: goodsName || "",
    }));
  }

  const sla = analytics.data?.summary || null;

  const fulfillPanel = (
    <div className="op-stack">
      <Panel
        title="积分兑换履约与 SLA 监控"
        hint="玩家在客户端「积分商城」兑换商品后生成唯一兑换码，可在此凭码核销、定位超 24h 积压或查看热门商品兑换分析。"
        action={
          <div className="op-inline">
            <a
              className="op-link"
              href={query("workbench/redemptions.csv", {
                state: filter.overdueOnly ? "pending" : filter.state,
                uid: filter.uid || undefined,
                overdueOnly: filter.overdueOnly ? true : undefined,
                goodsId: filter.goodsId || undefined,
              })}
              title={
                filter.code
                  ? "按当前状态/UID/商品导出台账（为避免兑换码写入访问日志，导出链接不包含兑换码筛选）"
                  : "导出当前筛选台账（CSV）"
              }
              download
            >
              {filter.code ? "导出台账（不含兑换码筛选）" : "导出台账（CSV）"}
            </a>
            <Action onClick={() => setShowAnalytics((v) => !v)}>
              {showAnalytics ? "收起商品与经办人分析" : "展开商品与经办人分析"}
            </Action>
            {canFulfill && (
              <Button theme="solid" onClick={() => { setNotice(""); setScan(true); }}>
                凭兑换码核销
              </Button>
            )}
          </div>
        }
      >
        {sla && (
          <SummaryStrip
            label="积分兑换履约 SLA 概览"
            items={[
              {
                key: "pendingTotal",
                label: "当前待发放",
                value: Number(sla.pendingTotal || 0),
                hint: sla.oldestPendingHours != null ? `最长等待 ${sla.oldestPendingHours}h` : "无积压",
                tone: Number(sla.pendingTotal) > 0 ? "info" : "good",
                active: filter.state === "pending" && !filter.overdueOnly,
                onClick: () => {
                  setCursors([null]);
                  setFilter((prev) => ({ ...prev, state: "pending", overdueOnly: false }));
                },
              },
              {
                key: "over24h",
                label: "超 24h 积压",
                value: Number(sla.pendingOver24h || 0),
                hint: `其中超 72h：${Number(sla.pendingOver72h || 0)} 笔`,
                tone: Number(sla.pendingOver24h) > 0 ? "bad" : "good",
                active: Boolean(filter.overdueOnly),
                onClick: () => toggleOverdue(!filter.overdueOnly),
              },
              {
                key: "todayFulfilled",
                label: "今日已核销",
                value: Number(sla.todayFulfilled || 0),
                hint: `${ANALYTICS_DAYS[analyticsDays]}累计核销 ${Number(sla.windowFulfilled || 0)} 笔`,
                tone: "good",
              },
              {
                key: "slaRate",
                label: `${ANALYTICS_DAYS[analyticsDays]} 24h 达标率`,
                value: sla.within24hRate != null ? `${Number(sla.within24hRate).toFixed(1)}%` : "—",
                hint:
                  sla.avgFulfillHours != null
                    ? `平均耗时 ${Number(sla.avgFulfillHours).toFixed(1)} 小时`
                    : "暂无已核销耗时样本",
                tone:
                  sla.within24hRate == null
                    ? "muted"
                    : Number(sla.within24hRate) >= 90
                      ? "good"
                      : "warn",
              },
              {
                key: "pointsSpent",
                label: `${ANALYTICS_DAYS[analyticsDays]}消耗总积分`,
                value: Number(sla.windowPointsSpent || 0),
                hint: `${Number(sla.windowTotal || 0)} 笔 · ${Number(sla.windowUniqueUsers || 0)} 位玩家`,
                tone: "muted",
              },
            ]}
          />
        )}

        <div className="op-subbar fulfill-quickbar">
          <div className="op-inline">
            <button
              type="button"
              className={"sla-risk-pill" + (filter.overdueOnly ? " is-bad" : " is-info")}
              onClick={() => toggleOverdue(!filter.overdueOnly)}
            >
              {filter.overdueOnly ? "✓ 仅看超 24h 待发（点击取消）" : "仅看超 24h 待发"}
            </button>
            {filter.goodsId && (
              <button
                type="button"
                className="sla-risk-pill is-warn"
                onClick={() => {
                  setCursors([null]);
                  setFilter((prev) => ({ ...prev, goodsId: null, goodsName: "" }));
                }}
              >
                商品 #{filter.goodsId}
                {filter.goodsName ? `（${filter.goodsName}）` : ""} ×
              </button>
            )}
          </div>
          <Action
            onClick={() => {
              result.reload();
              analytics.reload();
            }}
          >
            刷新
          </Action>
        </div>

        {scan && (
          <Dialog title="凭兑换码核销" onClose={() => setScan(false)}>
            <Form
              fields={[{ name: "code", label: "玩家兑换码", maxLength: 255 }]}
              submit="核对兑换码"
              close={() => setScan(false)}
              onSave={fulfillCode}
              onDone={(receipt) => {
                if (receipt) {
                  setScan(false);
                  received(receipt);
                }
              }}
            />
          </Dialog>
        )}

        <Form
          key={`${filter.state}:${filter.uid || ""}:${filter.code || ""}:${navSeq || 0}`}
          inline
          fields={lookupFields}
          initial={{ state: filter.state, uid: filter.uid || "", code: filter.code || "" }}
          submit="查询兑换记录"
          onSave={({ state, uid, code }) => {
            const next = {
              state,
              uid: uid || null,
              code: code?.trim() || null,
              overdueOnly: state === "pending" ? filter.overdueOnly : false,
              goodsId: filter.goodsId,
              goodsName: filter.goodsName,
            };
            if (
              next.state === filter.state &&
              next.uid === filter.uid &&
              next.code === filter.code &&
              next.overdueOnly === filter.overdueOnly &&
              cursors.length === 1 &&
              cursors[0] === null
            ) {
              result.reload();
            } else {
              setCursors([null]);
              setFilter(next);
            }
          }}
        />

        <Load state={result}>
          {({ records, more }) => (
            <>
              <Table
                title="兑换记录"
                labels={{
                  goods: "兑换商品",
                  code: "兑换码",
                  exchangedAt: "兑换时间",
                  delivery: "履约状态",
                  slaStatus: "时效标记",
                  operator: "经办人",
                  fulfilledAt: "发放时间",
                }}
                columns={[
                  "id",
                  "uid",
                  "goods",
                  "code",
                  "exchangedAt",
                  "delivery",
                  "slaStatus",
                  "operator",
                  "fulfilledAt",
                ]}
                rows={records.map((row) => ({
                  ...row,
                  delivery: statusText[row.status] || "待核实",
                  slaStatus: row.pendingHours ?? "",
                }))}
                renderers={{
                  uid: (val) =>
                    canViewPlayers && Number(val) > 0 ? (
                      <Action onClick={() => setProfileUid(String(val))} title="查看玩家档案">
                        {val}
                      </Action>
                    ) : (
                      <span className="record-value">{val ?? "—"}</span>
                    ),
                  code: (val) =>
                    val ? (
                      <span className="op-inline">
                        <code className="fulfill-code">{val}</code>
                        <CopyButton compact text={String(val)} label="复制兑换码" />
                      </span>
                    ) : (
                      <span className="record-null">—</span>
                    ),
                  slaStatus: (_val, row) => renderSlaBadge(row),
                }}
                action={
                  canFulfill && records.some((row) => row.status === 0)
                    ? (row) =>
                        row.status === 0 && (
                          <Action disabled={task.busy} onClick={() => fulfill(row)}>
                            确认发放
                          </Action>
                        )
                    : undefined
                }
              />
              <Pager
                page={cursors.length - 1}
                count={records.length}
                more={more}
                change={(page) =>
                  setCursors(
                    page < cursors.length - 1
                      ? cursors.slice(0, -1)
                      : [...cursors, records.at(-1).id],
                  )
                }
              />
            </>
          )}
        </Load>
        <Message value={notice ? { text: notice } : task.message} />
      </Panel>

      {showAnalytics && (
        <Panel
          title="热门兑换商品与经办人核销吞吐分析"
          hint="优先排序存在超 24h 待发积压的商品；点击「筛选待发」可一键回到上方履约列表集中核销。"
          action={
            <div className="op-inline">
              <Tabs
                label="分析周期"
                items={ANALYTICS_DAYS}
                value={analyticsDays}
                onChange={setAnalyticsDays}
              />
              <a
                className="op-link"
                href={query("workbench/redemptions/analytics.csv", { days: analyticsDays })}
                download
              >
                导出商品分析（CSV）
              </a>
            </div>
          }
        >
          <Load state={analytics}>
            {(data) => (
              <div className="op-stack">
                <Table
                  title="商品兑换与待发积压"
                  rows={(data.byGoods || []).map((g) => ({
                    ...g,
                    statusLabel: String(g.goodsStatus) === "1" ? "上架" : "下架/历史",
                    avgHoursText:
                      g.avgFulfillHours != null ? `${Number(g.avgFulfillHours).toFixed(1)}h` : "—",
                  }))}
                  columns={[
                    "goodsId",
                    "goodsName",
                    "statusLabel",
                    "unitPrice",
                    "windowCount",
                    "windowPointsSpent",
                    "fulfilledCount",
                    "pendingCount",
                    "pendingOver24h",
                    "avgHoursText",
                  ]}
                  labels={{
                    goodsId: "商品 ID",
                    goodsName: "商品名称",
                    statusLabel: "上架状态",
                    unitPrice: "单价积分",
                    windowCount: `${ANALYTICS_DAYS[analyticsDays]}兑换笔数`,
                    windowPointsSpent: "消耗积分",
                    fulfilledCount: "区间已核销",
                    pendingCount: "当前待发",
                    pendingOver24h: "超 24h 积压",
                    avgHoursText: "平均耗时",
                  }}
                  renderers={{
                    pendingOver24h: (val) =>
                      Number(val) > 0 ? (
                        <Badge tone="bad">{val} 笔</Badge>
                      ) : (
                        <span className="record-value">0</span>
                      ),
                  }}
                  action={
                    (data.byGoods || []).some((g) => Number(g.goodsId) > 0)
                      ? (g) =>
                          Number(g.goodsId) > 0 && (
                            <Action onClick={() => filterByGoods(Number(g.goodsId), g.goodsName)}>
                              筛选此商品待发
                            </Action>
                          )
                      : undefined
                  }
                  empty="该周期内暂无积分商品兑换数据。"
                />

                <Table
                  title="经办人核销吞吐与时效"
                  rows={(data.byOperator || []).map((op) => ({
                    ...op,
                    withinRate:
                      Number(op.fulfilledCount) > 0
                        ? `${((Number(op.within24hCount || 0) * 100) / Number(op.fulfilledCount)).toFixed(1)}%`
                        : "—",
                    avgHoursText:
                      op.avgFulfillHours != null ? `${Number(op.avgFulfillHours).toFixed(1)}h` : "—",
                  }))}
                  columns={["operatorName", "fulfilledCount", "within24hCount", "withinRate", "avgHoursText"]}
                  labels={{
                    operatorName: "经办人",
                    fulfilledCount: `${ANALYTICS_DAYS[analyticsDays]}核销笔数`,
                    within24hCount: "24h 内达标数",
                    withinRate: "24h 达标率",
                    avgHoursText: "平均核销耗时",
                  }}
                  empty="该周期内暂无经办人核销记录。"
                />
              </div>
            )}
          </Load>
        </Panel>
      )}

      {profileUid && canViewPlayers && (
        <Dialog
          wide
          title={"玩家服务档案 · UID " + profileUid}
          onClose={() => setProfileUid(null)}
        >
          <PlayerProfile
            uid={profileUid}
            identity={identity}
            RoomLookup={
              RoomLookup && allowed(identity, "rooms") ? RoomLookup : undefined
            }
            Tickets={Tickets}
            ClubOverview={ClubOverview}
            navigate={navigate}
          />
        </Dialog>
      )}
    </div>
  );

  if (hideTabs) return fulfillPanel;
  return (
    <div className="op-stack">
      <Tabs
        label="积分商城与履约"
        items={{ fulfill: "兑换履约核销", goods: "积分商品管理" }}
        value={tab}
        onChange={setTab}
      />
      {tab === "fulfill" ? fulfillPanel : <ContentList kind="exchanges" readOnly={!canManageGoods} />}
    </div>
  );
}

export function Roster({ pool, onBack }) {
  const [uid, setUid] = useState(null);
  const [cursors, setCursors] = useState([null]);
  const path = "workbench/pools/" + pool.record_id + "/entries";
  const result = useLoad(query(path, { uid, after: cursors.at(-1) }));
  return (
    <Panel title={pool.title + " · 报名名单"} action={<Action onClick={onBack}>返回活动列表</Action>}>
      <Form
        inline
        fields={[{ ...uidField, optional: true }]}
        submit="查询报名"
        onSave={({ uid: value }) => {
          const nextUid = value || null;
          if (nextUid === uid && cursors.length === 1 && cursors[0] === null) {
            result.reload();
          } else {
            setUid(nextUid);
            setCursors([null]);
          }
        }}
      />
      <Load state={result}>
        {({ total, records, more }) => (
          <>
            <div className="split-line">
              <h3 className="op-subhead">活动报名总人数 {total}</h3>
              <a className="op-link" href={query(path + ".csv", { uid })} download>
                {uid ? "导出查询结果" : "导出报名名单"}（CSV）
              </a>
            </div>
            <Table
              title="活动报名名单"
              rows={records}
              columns={["uid", "appliedAt"]}
              labels={{ appliedAt: "报名时间" }}
              empty="没有匹配的报名记录。"
            />
            <Pager
              page={cursors.length - 1}
              count={records.length}
              more={more}
              change={(page) =>
                setCursors(
                  page < cursors.length - 1 ? cursors.slice(0, -1) : [...cursors, records.at(-1).uid],
                )
              }
            />
          </>
        )}
      </Load>
    </Panel>
  );
}

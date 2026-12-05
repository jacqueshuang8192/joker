import { Reconciliation, DailyReports } from "./Finance";
import React, { useState, useSyncExternalStore } from "react";
import {
  Action,
  Button,
  Glyph,
  Load,
  Message,
  Panel,
  Table,
  labels as columnNames,
  recordValue,
  useLoad,
  useTask,
} from "./ui";
import { request } from "./api";
import { confirmAction, notify } from "./feedback";
import {
  allowed,
  checkedRequest,
  Dialog,
  FixedQuery,
  Form,
  noteField,
  numberField,
  Report,
  SelectView,
  Tabs,
  uidField,
} from "./controls";
import { CardReviews, receiptText } from "./CardReviews";
import { ContentEditor } from "./Content";
import ArticleChannels, { articleUrl } from "./ArticleChannels";

const priceField = {
  name: "price",
  label: "更正后金额（元）",
  type: "number",
  min: 0,
  step: 0.0001,
};
const compactOrderQuery = "(max-width: 767px)";
function subscribeOrderWidth(listener) {
  const media = window.matchMedia(compactOrderQuery);
  media.addEventListener("change", listener);
  return () => media.removeEventListener("change", listener);
}
function isCompactOrderWidth() {
  return window.matchMedia(compactOrderQuery).matches;
}

function OrderRecords(props) {
  const compact = useSyncExternalStore(
    subscribeOrderWidth,
    isCompactOrderWidth,
    () => false,
  );
  const { rows, columns, labels, title, empty, action } = props;
  if (!compact) return <Table {...props} />;
  if (!rows.length) return <Table rows={rows} title={title} empty={empty} />;
  return (
    <ul className="order-summaries" aria-label={title}>
      {rows.map((row) => {
        const amount = row.display_price != null ? "display_price" : "price";
        const otherFields = columns.filter(
          (key) => !["order_no", "ordersstatus", amount].includes(key),
        );
        return (
          <li key={row.orderid}>
            <details>
              <summary>
                <span className="order-summary-main">
                  <span className="order-summary-number">
                    {recordValue("order_no", row.order_no)}
                  </span>
                  {recordValue("ordersstatus", row.ordersstatus)}
                </span>
                <span className="order-summary-main">
                  <span className="order-summary-amount">
                    <span>
                      {amount === "display_price" ? "更正金额" : "原始金额"}
                    </span>
                    <strong>
                      {row[amount] != null && "¥ "}
                      {recordValue(amount, row[amount])}
                    </strong>
                  </span>
                  <span className="order-disclosure">
                    详情 <Glyph name="chevron" />
                  </span>
                </span>
              </summary>
              <div className="order-summary-body">
                <dl>
                  {otherFields.map((key) => (
                    <React.Fragment key={key}>
                      <dt>{labels?.[key] ?? columnNames[key] ?? key}</dt>
                      <dd>{recordValue(key, row[key])}</dd>
                    </React.Fragment>
                  ))}
                </dl>
                {action && (
                  <div className="order-summary-actions">{action(row)}</div>
                )}
              </div>
            </details>
          </li>
        );
      })}
    </ul>
  );
}

export function Orders({ identity }) {
  const [edit, setEdit] = useState(null),
    [refresh, setRefresh] = useState(0),
    [notice, setNotice] = useState("");
  const canWrite = allowed(identity, "orderWrite");
  function finish() {
    setEdit(null);
    setRefresh((v) => v + 1);
    notify("订单操作已登记。");
  }
  return (
    <>
      <Report
        List={OrderRecords}
        title="充值订单列表"
        labels={{
          count: "购买份数",
          price: "原始金额（元）",
          display_price: "更正金额（元）",
        }}
        kind="orders"
        placeholder="订单号、订单编号或玩家 UID"
        refresh={refresh}
        columns={[
          "order_no",
          "ordersstatus",
          "price",
          "player_id",
          "display_price",
          "goodsid",
          "count",
          "create_at",
          "note",
          "orderid",
        ]}
        extra={
          canWrite && (
            <Button theme="solid" onClick={() => setEdit({ action: "create" })}>
              添加订单
            </Button>
          )
        }
        action={
          canWrite
            ? (r) => (
                <div className="op-inline">
                  <Action onClick={() => setEdit({ action: "edit", row: r })}>
                    更正
                  </Action>
                  <Action onClick={() => setEdit({ action: "delete", row: r })}>
                    删除
                  </Action>
                </div>
              )
            : undefined
        }
      />
      <Message value={notice && { text: notice }} />
      {edit && (
        <Dialog
          title={
            {
              create: "添加待付订单",
              edit: "更正订单金额",
              delete: "删除订单记录",
            }[edit.action]
          }
          note={
            edit.row
              ? "订单 " +
                edit.row.order_no +
                "。变更会留痕，已到账房卡与佣金保留原账。"
              : "按当前在售商品价格创建待付订单。"
          }
          onClose={() => setEdit(null)}
        >
          <Form
            close={() => setEdit(null)}
            fields={
              edit.action === "create"
                ? [
                    uidField,
                    numberField("goodsId", "在售商品编号"),
                    numberField("quantity", "购买数量", 1, 1000),
                    noteField("note"),
                  ]
                : edit.action === "edit"
                  ? [priceField, noteField("note")]
                  : [noteField("note", "删除原因")]
            }
            initial={{
              quantity: 1,
              price: edit.row?.display_price ?? edit.row?.price,
            }}
            submit={
              edit.action === "delete"
                ? "确认删除"
                : edit.action === "create"
                  ? "创建待付订单"
                  : "保存更正"
            }
            onSave={(d) =>
              edit.action === "create"
                ? checkedRequest(
                    identity.username,
                    "workbench/orders/create",
                    d,
                  )
                : request("workbench/orders/" + edit.action, {
                    id: edit.row.orderid,
                    ...d,
                  })
            }
            onDone={finish}
          />
        </Dialog>
      )}
    </>
  );
}

const issueKinds = {
  direct: "直接派给玩家",
  agent: "从代理库存派给玩家",
  stock: "充值代理库存",
};
function IssueForm({ kind, identity, onDone }) {
  const fields = [
    {
      ...uidField,
      label: kind === "stock" ? "接收库存的代理编号" : "接收玩家 UID",
    },
    ...(kind === "agent"
      ? [{ ...uidField, name: "agentId", label: "扣减库存的代理编号" }]
      : []),
    numberField("cards", "房卡数量"),
    noteField(),
  ];
  return (
    <Form
      fields={fields}
      submit={kind === "stock" ? "确认库存充值" : "确认派发"}
      confirmText={(d) =>
        "向" +
        (kind === "stock" ? "代理 " : "玩家 ") +
        d.uid +
        " 发放 " +
        d.cards +
        " 张房卡？"
      }
      onSave={async (d, form) => {
        const receipt = await checkedRequest(
          identity.operatorKey ?? identity.username,
          "workbench/cards",
          { ...d, kind, agentId: d.agentId || 0 },
          identity.username,
        );
        onDone();
        form.reset();
        return receiptText(receipt);
      }}
    />
  );
}
export function Issue({ identity }) {
  const [kind, setKind] = useState("direct"),
    [tick, setTick] = useState(0);
  return (
    <div className="op-stack">
      <Panel title="房卡操作">
        <Tabs items={issueKinds} value={kind} onChange={setKind} />
        <IssueForm
          key={kind}
          kind={kind}
          identity={identity}
          onDone={() => setTick((v) => v + 1)}
        />
      </Panel>
      <CardReviews mine refresh={tick} />
      <Report
        kind="issued"
        title="派发记录"
        placeholder="UID、代理编号或请求编号"
        refresh={tick}
      />
    </div>
  );
}
export function Agents() {
  const [tab, setTab] = useState("agents"),
    [edit, setEdit] = useState(null),
    [tick, setTick] = useState(0),
    [notice, setNotice] = useState("");
  const rates = useLoad(tab === "rates" ? "workbench/commissions" : null),
    sync = useTask();
  function finish(message) {
    setEdit(null);
    notify(message);
    setTick((n) => n + 1);
  }
  return (
    <>
      <Tabs
        items={{
          agents: "代理列表",
          applications: "待审申请",
          rates: "三级分佣",
        }}
        value={tab}
        onChange={setTab}
      />
      {tab === "rates" ? (
        <Panel
          title="房卡分佣比例"
          hint="按房卡订单金额计算。三级比例之和最高为 100%。"
        >
          <Load state={rates}>
            {(v) => (
              <Form
                fields={[
                  numberField("first", "直属代理（%）", 0, 100),
                  numberField("second", "二级代理（%）", 0, 100),
                  numberField("third", "三级代理（%）", 0, 100),
                ]}
                initial={v}
                onSave={async (d) => {
                  if (+d.first + +d.second + +d.third > 100)
                    throw Error("三级比例之和不能超过 100%。");
                  await request("workbench/commissions", d);
                  return "三级分佣已保存。";
                }}
              />
            )}
          </Load>
        </Panel>
      ) : (
        <Report
          kind={tab}
          key={tab}
          title={tab === "agents" ? "代理列表" : "待审代理申请"}
          refresh={tick}
          placeholder={
            tab === "agents"
              ? "代理编号、账号、上级编号或玩家 UID"
              : "代理编号或玩家 UID"
          }
          extra={
            tab === "agents" && (
              <div className="op-inline">
                <Action
                  disabled={sync.busy}
                  onClick={async () => {
                    const ok = await confirmAction({
                      title: "同步玩家与代理关联",
                      message: "确认同步尚未绑定且归属明确的玩家与代理账号？",
                      confirmLabel: "开始同步",
                    });
                    if (!ok) return;
                    sync.run(async () => {
                      const v = await request("workbench/agents/sync", {});
                      setTick((n) => n + 1);
                      notify("已关联 " + v.count + " 个账号。");
                    });
                  }}
                >
                  同步玩家关联
                </Action>
                <Button
                  theme="solid"
                  onClick={() => setEdit({ newAgent: true })}
                >
                  登记代理
                </Button>
              </div>
            )
          }
          action={
            tab === "applications"
              ? (r) => <Action onClick={() => setEdit({ row: r })}>审核</Action>
              : undefined
          }
        />
      )}
      <Message value={sync.message || (notice && { text: notice })} />
      {edit && (
        <Dialog
          title={edit.newAgent ? "登记代理" : "审核代理 " + edit.row.username}
          onClose={() => setEdit(null)}
        >
          {edit.newAgent ? (
            <Form
              fields={[
                uidField,
                {
                  name: "login",
                  label: "代理登录名",
                  pattern: "[a-zA-Z0-9_]{3,32}",
                },
                {
                  name: "password",
                  label: "代理密码（6 至 64 位）",
                  type: "password",
                  autocomplete: "new-password",
                  pattern: ".{6,64}",
                },
                {
                  name: "phone",
                  label: "绑定手机号",
                  type: "tel",
                  pattern: "1[0-9]{10}",
                },
              ]}
              close={() => setEdit(null)}
              submit="登记代理"
              onSave={(v) => request("workbench/agents/add", v)}
              onDone={() => finish("代理登记已完成。")}
            />
          ) : (
            <Form
              fields={[
                {
                  name: "approve",
                  label: "审核决定",
                  options: { true: "通过申请", false: "驳回申请" },
                },
                noteField("reason", "审核理由"),
              ]}
              close={() => setEdit(null)}
              submit="确认审核"
              onSave={(d) =>
                request("workbench/agents/review", {
                  id: edit.row.id,
                  approve: d.approve === "true",
                  reason: d.reason,
                })
              }
              onDone={() => finish("审核决定已保存。")}
            />
          )}
        </Dialog>
      )}
    </>
  );
}
function PromotionArticles({ canEdit }) {
  const [channels, setChannels] = useState(null);
  const [edit, setEdit] = useState(null);
  const [created, setCreated] = useState(0);
  const [revision, setRevision] = useState(0);
  const [notice, setNotice] = useState("");
  function saved() {
    // 新文章回到首页展示；编辑原记录时保留当前页和查询条件。
    if (edit.record_id) setRevision((value) => value + 1);
    else setCreated((value) => value + 1);
    setEdit(null);
    notify("推广文章已保存。");
  }
  return (
    <>
      <Report
        key={created}
        refresh={revision}
        kind={canEdit ? "articles" : "publishedArticles"}
        title={canEdit ? "推广文章" : "已发布文章"}
        placeholder="文章编号或完整标题"
        columns={canEdit
          ? ["id", "title", "publication", "updated_at"]
          : ["id", "title", "updated_at"]
        }
        labels={{ publication: "发布状态" }}
        format={canEdit ? (row) => ({
          ...row,
          publication: Number(row.published) === 1 ? "已发布" : "草稿",
        }) : undefined}
        extra={canEdit && (
          <Button theme="solid" onClick={() => setEdit({})}>
            新建推广文章
          </Button>
        )}
        action={(row) => (
          <div className="op-inline">
            {canEdit && (
              <Action onClick={() => setEdit({ ...row, record_id: row.id })}>
                编辑
              </Action>
            )}
            <Action onClick={() => setChannels(row)}>渠道效果</Action>
            {(!canEdit || Number(row.published) === 1) && (
              <a className="op-link" target="_blank" rel="noreferrer" href={articleUrl(row.id)}>
                打开分享页
              </a>
            )}
          </div>
        )}
      />
      <Message value={notice && { text: notice }} />
      {channels && <ArticleChannels article={channels} published={!canEdit || Number(channels.published) === 1} onClose={() => setChannels(null)} />}
      {canEdit && edit && (
        <ContentEditor
          kind="articles"
          title="推广文章"
          row={edit}
          onClose={() => setEdit(null)}
          onSaved={saved}
        />
      )}
    </>
  );
}

export function Promotion({ identity }) {
  return (
    <SelectView items={{ promoters: "推广绑定", articles: "推广文章" }}>
      {(kind) => kind === "promoters" ? (
        <Report kind="promoters" title="推广员与会员" placeholder="玩家或推广员 UID" />
      ) : (
        <PromotionArticles canEdit={allowed(identity, "content")} />
      )}
    </SelectView>
  );
}
export function Ledger({ identity }) {
  const writable = identity?.permissions?.includes("financeWrite");
  return (
    <SelectView
      items={{
        ledger: "按单查询",
        rebates: "房卡返利",
        agentReports: "代理经营日报",
        recon: "渠道对账",
      }}
    >
      {(kind) =>
        kind === "ledger" ? (
          <FixedQuery
            title="查询账务流水"
            path="ledger"
            format={(row) => {
              const out = { ...row };
              if ("roomcard_num" in row && "to_user_id" in row) {
                out.type = Number(row.type) === 1 ? "金币(钻石)" : "房卡";
              }
              if ("exchange_code" in row && "status" in row) {
                out.status =
                  { 0: "待发放", 1: "已发放", 2: "已确认" }[
                    Number(row.status)
                  ] ?? "待核实";
              }
              if ("wanted" in row && "accepted" in row) {
                out.accepted = Number(row.accepted) === 1 ? "已到账" : "未执行";
              }
              return out;
            }}
            fields={[
              {
                name: "kind",
                label: "账务类型",
                options: {
                  payments: "充值订单",
                  chips: "筹码兑换",
                  roomOwnerRebates: "房主返利",
                  gifts: "资产互赠（房卡/金币）",
                  redemptions: "积分商城兑换",
                  club: "俱乐部收费",
                },
              },
              {
                name: "key",
                label: "订单号、兑换码、UID、俱乐部或活动编号",
                maxLength: 100,
              },
            ]}
          />
        ) : kind === "agentReports" ? (
          <DailyReports writable={writable} />
        ) : kind === "recon" ? (
          <Reconciliation writable={writable} />
        ) : (
          <Report
            kind={kind}
            title="房卡分销返利"
            placeholder="输入代理编号查询"
          />
        )
      }
    </SelectView>
  );
}

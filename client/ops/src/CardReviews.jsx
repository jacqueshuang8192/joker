import { readCardReceipt } from "./cardReceipt";
import React, { useEffect, useRef, useState } from "react";
import { Action, Load, Message, Pager, Panel, Table, useLoad } from "./ui";
import { Dialog, Form, Tabs, noteField, numberField } from "./controls";
import { query, request } from "./api";
import { notify } from "./feedback";

const states = {
  pending: "待复核",
  approved: "已批准并到账",
  rejected: "已退回",
  issued: "已到账",
};
const kinds = {
  direct: "直接派给玩家",
  agent: "代理库存派发",
  stock: "充值代理库存",
};

export const reviewLabels = {
  review_state: "派发状态",
  review_reason: "复核意见",
  reviewer_name: "复核人",
  reviewed_at: "复核时间",
  threshold_cards: "申请时门槛",
  uid: "接收方编号",
  kind: "派发类型",
};
export function cardRow(row) {
  return {
    ...row,
    review_state: states[row.review_state] ?? row.review_state,
    kind: kinds[row.kind] ?? row.kind,
  };
}
export function receiptText(receipt) {
  const result = states[receipt.status] ?? "派发状态待确认";
  return (
    result +
    (receipt.balance == null ? "" : "，操作后余额 " + receipt.balance + " 张") +
    "。请求号 " +
    receipt.requestId
  );
}

export function CardPolicy() {
  const config = useLoad("workbench/card-policy");
  return (
    <Panel
      title="大额房卡派发复核"
      hint="单笔手工派卡超过门槛时，需要另一名拥有房卡复核权限的运营人员批准。填 0 关闭复核，已经提交的申请继续按原门槛处理。"
    >
      <Load state={config}>
        {(data) => (
          <Form
            initial={data}
            fields={[numberField("threshold", "单笔复核门槛（张）", 0)]}
            onSave={async (values) => {
              await request("workbench/card-policy", {
                threshold: Number(values.threshold),
              });
              return "房卡复核门槛已保存。";
            }}
          />
        )}
      </Load>
    </Panel>
  );
}

export function CardReviews({ mine = false, refresh = 0 }) {
  const [state, setState] = useState(mine ? "all" : "pending");
  const [key, setKey] = useState("");
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState(null);
  const [notice, setNotice] = useState("");
  const result = useLoad(
    query("workbench/card-reviews", { mine, state, key, page }),
  );
  const initialRefresh = useRef(refresh);
  useEffect(() => {
    if (initialRefresh.current !== refresh) {
      initialRefresh.current = refresh;
      result.reload();
    }
  }, [refresh]);
  async function decide(data) {
    const requestId = selected.request_id;
    try {
      const response = await request(
        "workbench/card-reviews/" + encodeURIComponent(requestId) + "/decision",
        data,
      );
      const receipt = readCardReceipt(response, requestId);
      const expected = data.decision === "approve" ? "approved" : "rejected";
      if (receipt.status !== expected)
        throw Error("复核结果尚未确认，请按原请求号查询：" + requestId);
      return receipt;
    } catch (err) {
      if (err.status === 409) {
        const rows = await request(
          query("workbench/card-reviews", { key: requestId, state: "all" }),
        );
        if (rows.length && rows[0].review_state !== "pending") {
          setSelected(null);
          result.reload();
          setNotice(
            "该申请已由 " +
              rows[0].reviewer_name +
              " 处理，" +
              states[rows[0].review_state] +
              "。请求号 " +
              requestId,
          );
        }
      }
      throw err;
    }
  }
  return (
    <Panel title={mine ? "我的复核申请" : "大额派卡复核"}>
      <Tabs
        items={{
          pending: "待复核",
          approved: "已批准",
          rejected: "已退回",
          all: "全部申请",
        }}
        value={state}
        onChange={(value) => {
          setState(value);
          setPage(0);
        }}
      />
      <Form
        inline
        submit="查询"
        fields={[
          {
            name: "key",
            label: "请求号或接收方编号",
            optional: true,
            maxLength: 64,
          },
        ]}
        onSave={(values) => {
          setKey(values.key.trim());
          setPage(0);
          result.reload();
        }}
      />
      <Load state={result}>
        {(rows) => (
          <>
            <Table
              title="房卡复核申请"
              columns={[
                "request_id",
                "kind",
                "uid",
                "agent_id",
                "cards",
                "threshold_cards",
                "operator_name",
                "reason",
                "review_state",
                "reviewer_name",
                "review_reason",
                "balance_after",
                "created_at",
                "reviewed_at",
              ]}
              rows={rows.slice(0, 50).map(cardRow)}
              labels={reviewLabels}
              action={
                mine
                  ? undefined
                  : (row) =>
                      row.canReview ? (
                        <Action onClick={() => setSelected(row)}>复核</Action>
                      ) : null
              }
            />
            <Pager page={page} change={setPage} more={rows.length > 50} />
          </>
        )}
      </Load>
      <Message value={notice && { text: notice }} />
      {selected && (
        <Dialog
          title="复核房卡派发申请"
          note={
            selected.kind +
            " · 接收方 " +
            selected.uid +
            " · " +
            selected.cards +
            " 张 · 请求号 " +
            selected.request_id
          }
          onClose={() => setSelected(null)}
        >
          <p>
            申请人 {selected.operator_name} · {selected.reason}
          </p>
          <Form
            fields={[
              {
                name: "decision",
                label: "复核决定",
                options: {
                  "": "请选择",
                  approve: "批准并派发",
                  reject: "退回申请",
                },
              },
              noteField("reason", "复核意见"),
            ]}
            submit="提交复核决定"
            close={() => setSelected(null)}
            onSave={decide}
            onDone={(receipt) => {
              setSelected(null);
              notify(receiptText(receipt));
              result.reload();
            }}
          />
        </Dialog>
      )}
    </Panel>
  );
}

import React, { useState } from "react";
import {
  Action,
  Brand,
  Button,
  Field,
  Load,
  Message,
  Pager,
  Panel,
  Table,
  useLoad,
  useTask,
} from "./ui";
import { Fulfillment, Roster } from "./RewardOperations";
import { query, request } from "./api";
import { confirmAction, notify } from "./feedback";
import { Dialog, Form, Tabs } from "./controls";

import { articleUrl } from "./ArticleChannels";
import AnnouncementEditor, { AnnouncementPreview } from "./AnnouncementEditor";

const kinds = {
  news: "大厅公告",
  articles: "运营文章",
  products: "充值商品",
  exchanges: "积分商城商品",
  versions: "大厅版本",
  tasks: "玩家任务",
  pools: "奖池活动",
};
const schema = {
  news: {
    name: "标题",
    type: "公告类型",
    content: "正文",
    start_date: "开始时间",
    end_date: "结束时间",
    status: "发布状态",
  },
  articles: { title: "文章标题", content: "正文", published: "发布状态" },
  versions: {
    type: "版本类型",
    version: "版本号",
    change_content: "更新说明",
    update_url: "下载地址",
    mani_url: "清单地址",
    is_manual: "更新方式",
    status: "发布状态",
  },
  products: {
    goodsname: "商品名称",
    cardnum: "每份数量",
    goodsprice: "价格（元）",
    category_type: "商品类别",
    goodsstatus: "销售状态",
    photo: "图片地址",
  },
  exchanges: {
    name: "商品名称",
    price: "兑换积分",
    remark: "商品说明",
    photo: "图片地址",
    category_type: "商品类别",
    status: "上架状态",
  },
  tasks: {
    task_id: "任务编号",
    parent_id: "父任务编号",
    squence: "阶段",
    task_name: "名称",
    task_describe: "任务说明",
    task_term: "达成条件",
    gift: "奖励配置",
    status: "启用状态",
  },
  pools: {
    game_id: "游戏编号",
    title: "活动名称",
    starts_at: "报名开始",
    ends_at: "报名截止",
    enabled: "启用状态",
  },
};
const enabled = { 0: "关闭", 1: "开启" },
  onSale = { 0: "下架", 1: "上架" },
  publish = { 0: "0 · 未发布", 1: "1 · 未发布", 2: "2 · 发布" },
  productTypes = { 0: "房卡", 1: "金币（原钻石）", 3: "代理礼包" },
  newsTypes = { 1: "购买房卡说明", 2: "走马灯", 3: "系统公告", 4: "服务与积分说明" };
const fieldOptions = {
  published: { 0: "草稿", 1: "已发布" },
  enabled,
  goodsstatus: onSale,
  is_manual: { 0: "自动", 1: "手动" },
};
function fieldsFor(kind) {
  return Object.entries(schema[kind]).map(([name, label]) => {
    const field = {
      name,
      label,
      maxLength:
        name === "content"
          ? 2000
          : name === "title" && kind === "articles"
            ? 160
            : 255,
    };
    if (kind === "news" && name === "content")
      field.render = (initial) => <AnnouncementEditor initial={initial} />;
    if (kind === "news" && name === "type") {
      field.options = newsTypes;
      field.defaultValue = "3";
    }
    if (name in fieldOptions) field.options = fieldOptions[name];
    if (name === "goodsstatus") field.defaultValue = "1";
    if (name === "status") {
      field.options =
        kind === "versions" || kind === "news"
          ? publish
          : kind === "exchanges"
            ? onSale
            : enabled;
      if (kind === "exchanges") field.defaultValue = "1";
    }
    if (kind === "versions" && name === "type")
      field.options = { 2: "大厅（2）" };
    if (name === "category_type")
      field.options =
        kind === "products"
          ? productTypes
          : { 1: "积分商品" };
    if (name === "remark") {
      field.optional = true;
      field.placeholder = "选填，如实物寄送或联系客服核销说明";
    }
    if (["starts_at", "ends_at", "start_date", "end_date"].includes(name))
      Object.assign(field, { type: "datetime-local", step: 1 });
    if (["photo", "update_url", "mani_url"].includes(name))
      Object.assign(field, {
        type: "url",
        optional: true,
        pattern: "https:.*",
        placeholder: "https://",
      });
    if (
      [
        "cardnum",
        "price",
        "game_id",
        "task_id",
        "parent_id",
        "squence",
        "task_term",
        "goodsprice",
      ].includes(name)
    ) {
      field.type = "number";
      field.min = ["parent_id", "squence", "task_term"].includes(name)
        ? 0
        : name === "goodsprice"
          ? 0.01
          : 1;
      field.step = name === "goodsprice" ? 0.01 : 1;
    }
    if (["content", "task_describe", "change_content", "gift"].includes(name))
      field.type = "textarea";
    if (["task_describe", "change_content", "gift"].includes(name))
      field.optional = true;
    return field;
  });
}
function defaults(row, fields) {
  const initial = {};
  for (const f of fields) {
    let v = row?.[f.name];
    if (v === null || v === undefined) continue;
    if (typeof v === "boolean") v = Number(v);
    if (f.type === "datetime-local")
      v = String(v).replace(" ", "T").slice(0, 19);
    initial[f.name] = v;
  }
  if (row?.rich_content) initial.rich_content = row.rich_content;
  return initial;
}
export function ContentEditor({ kind, row, title = kinds[kind], onClose, onSaved }) {
  const fields = fieldsFor(kind);
  if (kind === "news" && row.type) {
    const field = fields.find((item) => item.name === "type");
    if (!(row.type in field.options)) field.options[row.type] = String(row.type);
  }
  return (
    <Dialog title={(row.record_id ? "编辑" : "新建") + title} onClose={onClose}>
      <Form
        fields={fields}
        initial={defaults(row, fields)}
        close={onClose}
        onSave={(values) => request("content/" + kind, { id: row.record_id ?? null, values })}
        onDone={onSaved}
      />
    </Dialog>
  );
}
const phases = { all: "全部排期", draft: "草稿", upcoming: "待生效", live: "展示中", ended: "已结束", invalid: "排期缺失" };
export function PublicArticle({ id }) {
  const valid = /^[1-9]\d{0,17}$/.test(String(id));
  const channel = new URLSearchParams(window.location.search).get("channel");
  const state = useLoad(valid ? query("article/" + id, { channel }) : null);
  return (
    <main className="op-public">
      <Brand />
      {valid ? (
        <Load state={state}>
          {(post) => (
            <article>
              <h1>{post.title}</h1>
              <time>{post.updated_at}</time>
              <p className="op-article">{post.content}</p>
            </article>
          )}
        </Load>
      ) : (
        <p role="alert">文章编号无效。</p>
      )}
    </main>
  );
}
function presentRow(kind, r) {
  const out = { ...r };
  if (kind === "news") {
    out.display_phase = phases[r.phase];
    out.display_type = newsTypes[r.type] ?? r.type;
  } else if (kind === "articles") {
    out.display_status = Number(r.published) === 1 ? "已发布" : "草稿";
  } else if (kind === "products") {
    out.display_category = productTypes[r.category_type] ?? r.category_type;
    out.display_status = String(r.goodsstatus) === "1" ? "上架" : "下架";
  } else if (kind === "exchanges") {
    out.display_status = String(r.status) === "1" ? "上架" : "下架";
  } else if (kind === "versions") {
    out.display_status = publish[r.status] ?? r.status;
  } else if (kind === "tasks") {
    out.display_status = enabled[r.status] ?? r.status;
  } else if (kind === "pools") {
    out.display_status = Number(r.enabled) === 1 ? "开启" : "关闭";
  }
  return out;
}
export function ContentList({ kind, readOnly = false }) {
  const [cursors, setCursors] = useState([0]),
    [edit, setEdit] = useState(null),
    [preview, setPreview] = useState(null),
    [notice, setNotice] = useState("");
  const [roster, setRoster] = useState(null);
  const [phase, setPhase] = useState("all");
  const task = useTask(),
    resource = useLoad(query("content/" + kind, { before: cursors.at(-1), phase: kind === "news" ? phase : null }));
  const captions = {
    ...schema[kind],
    record_id: "编号",
    display_phase: "排期状态",
    display_type: "公告类型",
    display_category: "商品类别",
    display_status:
      kind === "products"
        ? "销售状态"
        : kind === "exchanges"
          ? "上架状态"
          : kind === "articles" || kind === "versions"
            ? "发布状态"
            : "启用状态",
  };
  const summary = {
    news: ["name", "display_type", "start_date", "end_date", "display_phase"],
    articles: ["title", "display_status"],
    products: ["goodsname", "display_category", "cardnum", "goodsprice", "display_status"],
    versions: ["version", "change_content", "display_status"],
    exchanges: ["name", "price", "remark", "photo", "display_status"],
    tasks: ["task_id", "task_name", "task_term", "display_status"],
    pools: ["title", "game_id", "starts_at", "ends_at", "display_status"],
  };
  async function remove(row) {
    const ok = await confirmAction({
      title: "删除" + kinds[kind],
      message: "确认删除" + kinds[kind] + "记录 #" + row.record_id + "？删除后不可恢复。",
      confirmLabel: "确认删除",
      danger: true,
    });
    if (!ok) return;
    setNotice("");
    task.run(async () => {
      await request("content/" + kind + "/delete", { id: row.record_id });
      resource.reload();
      notify("记录 #" + row.record_id + " 已删除。");
    });
  }
  async function toggleShelf(row) {
    const isUp = String(row.status) === "1";
    const next = isUp ? "0" : "1";
    const actionLabel = isUp ? "下架" : "上架";
    const ok = await confirmAction({
      title: actionLabel + "积分商品",
      message: `确认${actionLabel}积分商品「${row.name}」？`,
      confirmLabel: "确认" + actionLabel,
      danger: isUp,
    });
    if (!ok) return;
    setNotice("");
    task.run(async () => {
      await request("content/exchanges", {
        id: row.record_id,
        values: {
          name: String(row.name ?? ""),
          price: String(row.price ?? ""),
          photo: String(row.photo ?? ""),
          remark: String(row.remark ?? ""),
          category_type: String(row.category_type ?? "1"),
          status: next,
        },
      });
      resource.reload();
      notify(`已${actionLabel}「${row.name}」。`);
    });
  }
  if (roster) return <Roster pool={roster} onBack={() => setRoster(null)} />;
  const hint =
    kind === "exchanges"
      ? readOnly
        ? "当前账号仅具履约核销权限，可查阅商品与所需积分；如需新增或改价，请联系具备「内容与商城」权限的管理员。"
        : "上架状态的商品将实时展示在玩家端「积分商城」中；已有兑换记录的商品建议改为下架以保留核销关联。"
      : kind === "products"
        ? "管理玩家端充值商城商品（房卡、金币、代理礼包），上架后在开启充值渠道时展示。"
        : undefined;
  return (
    <Panel
      title={kinds[kind]}
      hint={hint}
      action={
        !readOnly && (
          <Button theme="solid" onClick={() => setEdit({})}>
            新建{kinds[kind]}
          </Button>
        )
      }
    >
      {kind === "news" && (
        <div className="op-toolbar">
          <Field label="排期状态">
            <select value={phase} onChange={e => {setPhase(e.target.value); setCursors([0]);}}>
              {Object.entries(phases).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
            </select>
          </Field>
        </div>
      )}
      <Load state={resource}>
        {(rows) => (
          <>
            <Table
              rows={rows.map((r) => presentRow(kind, r))}
              labels={captions}
              columns={["record_id", ...summary[kind]]}
              action={!readOnly ? (row) => (
                <div className="op-inline">
                  {kind === "pools" && <Action onClick={() => setRoster(row)}>报名名单</Action>}
                  {["articles", "news"].includes(kind) && (
                    <Action onClick={() => setPreview(row)}>预览</Action>
                  )}
                  {kind === "exchanges" && (
                    <Action disabled={task.busy} onClick={() => toggleShelf(row)}>
                      {String(row.status) === "1" ? "下架" : "上架"}
                    </Action>
                  )}
                  <Action onClick={() => setEdit(row)}>编辑</Action>
                  {["news", "articles", "products", "exchanges"].includes(kind) && (
                    <Action disabled={task.busy} onClick={() => remove(row)}>
                      删除
                    </Action>
                  )}
                </div>
              ) : undefined}
            />
            <Pager
              page={cursors.length - 1}
              more={rows.length === 100}
              change={(p) =>
                setCursors(
                  p < cursors.length - 1
                    ? cursors.slice(0, -1)
                    : [...cursors, rows.at(-1).record_id],
                )
              }
            />
          </>
        )}
      </Load>
      <Message value={task.message || (notice && { text: notice })} />
      {!readOnly && edit && (
        <ContentEditor
          kind={kind}
          row={edit}
          onClose={() => setEdit(null)}
          onSaved={() => {
            setEdit(null);
            resource.reload();
            notify("内容已保存。");
          }}
        />
      )}
      {preview && (
        <Dialog title={preview.title || preview.name} onClose={() => setPreview(null)}>
          {kind === "news" ? <AnnouncementPreview row={preview} /> : <p className="op-article">{preview.content}</p>}
          {Number(preview.published) === 1 && (
            <a
              className="op-link"
              href={articleUrl(preview.record_id)}
              target="_blank"
              rel="noreferrer"
            >
              打开公开文章
            </a>
          )}
        </Dialog>
      )}
    </Panel>
  );
}
export default function Content({ identity }) {
  const [kind, setKind] = useState("news");
  return (
    <div className="op-stack">
      <Tabs
        label="内容类型"
        items={{ ...kinds, fulfillment: "积分兑换履约" }}
        value={kind}
        onChange={setKind}
      />
      {kind === "fulfillment" ? <Fulfillment identity={identity} hideTabs /> : <ContentList key={kind} kind={kind} />}
    </div>
  );
}

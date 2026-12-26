import React, { useEffect, useState } from "react";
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
import AnnouncementEditor, { AnnouncementPreview, hasAnnouncementText } from "./AnnouncementEditor";
import MallIntelligence from "./MallIntelligence";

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
      field.options = { ...newsTypes };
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
    if (["update_url", "mani_url"].includes(name))
      Object.assign(field, {
        type: "url",
        optional: true,
        pattern: "https:.*",
        placeholder: "https://",
      });
    if (name === "photo")
      Object.assign(field, {
        type: "text",
        optional: true,
        pattern: "(https://.+|/[^/].*)",
        placeholder: "https:// 或 /uploads/...",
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
        onSave={(values) => {
          if (kind === "news") {
            const text = String(values.content || "").trim();
            if (!text || !hasAnnouncementText(values.rich_content, text)) {
              throw new Error("请填写非空的公告正文内容（不能仅包含空项目符号）。");
            }
            if (String(values.content || "").length > 2000) {
              throw new Error("公告正文不能超过 2000 字。");
            }
          }
          return request("content/" + kind, { id: row.record_id ?? null, values });
        }}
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
    [preview, setPreview] = useState(null);
  const [roster, setRoster] = useState(null);
  const [phase, setPhase] = useState("all");
  const [searchDraft, setSearchDraft] = useState("");
  const [searchKey, setSearchKey] = useState("");
  const [statusFilter, setStatusFilter] = useState("all");
  const [categoryFilter, setCategoryFilter] = useState("all");
  const task = useTask(),
    resource = useLoad(
      query("content/" + kind, {
        before: cursors.at(-1),
        phase: kind === "news" ? phase : null,
        key: searchKey || null,
        status: kind !== "news" && statusFilter !== "all" ? statusFilter : null,
        category:
          (kind === "products" || kind === "news") && categoryFilter !== "all"
            ? categoryFilter
            : null,
      }),
    );
  const statusFilterOptions =
    kind === "articles"
      ? { all: "全部状态", 1: "已发布", 0: "草稿" }
      : kind === "products" || kind === "exchanges"
        ? { all: "全部状态", 1: "上架", 0: "下架" }
        : kind === "versions"
          ? { all: "全部状态", 2: "2 · 发布", 1: "1 · 未发布", 0: "0 · 未发布" }
          : kind === "tasks" || kind === "pools"
            ? { all: "全部状态", 1: "开启", 0: "关闭" }
            : null;
  const categoryFilterOptions =
    kind === "products"
      ? { all: "全部类别", ...productTypes }
      : kind === "news"
        ? { all: "全部类型", ...newsTypes }
        : null;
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
    tasks: ["task_id", "parent_id", "squence", "task_name", "task_term", "gift", "display_status"],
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
    task.run(async () => {
      await request("content/" + kind + "/delete", { id: row.record_id });
      resource.reload();
      notify("记录 #" + row.record_id + " 已删除。");
    });
  }
  async function toggleStatusOnly(row, next, titlePrefix, subjectName, actionLabel, danger) {
    const ok = await confirmAction({
      title: actionLabel + titlePrefix,
      message: `确认${actionLabel}${titlePrefix}「${subjectName}」？`,
      confirmLabel: "确认" + actionLabel,
      danger,
    });
    if (!ok) return;
    task.run(async () => {
      await request("content/" + kind + "/toggle", { id: row.record_id, value: next });
      resource.reload();
      notify(`已${actionLabel}「${subjectName}」。`);
    });
  }
  async function toggleShelf(row) {
    const isUp = String(row.status) === "1";
    await toggleStatusOnly(row, isUp ? "0" : "1", "积分商品", row.name || ("#" + row.record_id), isUp ? "下架" : "上架", isUp);
  }
  async function toggleProductSale(row) {
    const isUp = String(row.goodsstatus) === "1";
    await toggleStatusOnly(row, isUp ? "0" : "1", "充值商品", row.goodsname || ("#" + row.record_id), isUp ? "下架" : "上架", isUp);
  }
  async function toggleArticlePublish(row) {
    const isPub = Number(row.published) === 1;
    await toggleStatusOnly(row, isPub ? "0" : "1", "运营文章", row.title || ("#" + row.record_id), isPub ? "撤为草稿" : "发布", isPub);
  }
  async function toggleTaskEnabled(row) {
    const isOn = String(row.status) === "1";
    await toggleStatusOnly(
      row,
      isOn ? "0" : "1",
      "玩家任务",
      `${row.task_name || ("#" + row.record_id)}（编号 ${row.task_id}，阶段 ${row.squence ?? 0}）`,
      isOn ? "关闭" : "开启",
      isOn,
    );
  }
  async function togglePoolEnabled(row) {
    const isOn = Number(row.enabled) === 1;
    await toggleStatusOnly(row, isOn ? "0" : "1", "奖池活动", row.title || ("#" + row.record_id), isOn ? "关闭" : "开启", isOn);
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
      <form
        className="op-toolbar"
        onSubmit={(e) => {
          e.preventDefault();
          const nextKey = searchDraft.trim();
          if (nextKey === searchKey && cursors.length === 1) {
            resource.reload();
          } else {
            setSearchKey(nextKey);
            setCursors([0]);
          }
        }}
      >
        <Field label="关键词检索">
          <input
            type="search"
            value={searchDraft}
            onChange={(e) => {
              const v = e.target.value;
              setSearchDraft(v);
              if (!v && searchKey) {
                setSearchKey("");
                setCursors([0]);
              }
            }}
            maxLength={64}
            placeholder="名称、标题、版本号或编号"
          />
        </Field>
        {kind === "news" && (
          <Field label="排期状态">
            <select
              value={phase}
              onChange={(e) => {
                setPhase(e.target.value);
                setCursors([0]);
              }}
            >
              {Object.entries(phases).map(([k, label]) => (
                <option key={k} value={k}>
                  {label}
                </option>
              ))}
            </select>
          </Field>
        )}
        {statusFilterOptions && (
          <Field label="当前状态">
            <select
              value={statusFilter}
              onChange={(e) => {
                setStatusFilter(e.target.value);
                setCursors([0]);
              }}
            >
              {Object.entries(statusFilterOptions).map(([k, label]) => (
                <option key={k} value={k}>
                  {label}
                </option>
              ))}
            </select>
          </Field>
        )}
        {categoryFilterOptions && (
          <Field label={kind === "products" ? "商品类别" : "公告类型"}>
            <select
              value={categoryFilter}
              onChange={(e) => {
                setCategoryFilter(e.target.value);
                setCursors([0]);
              }}
            >
              {Object.entries(categoryFilterOptions).map(([k, label]) => (
                <option key={k} value={k}>
                  {label}
                </option>
              ))}
            </select>
          </Field>
        )}
        <div className="op-inline" style={{ alignSelf: "flex-end" }}>
          <Button htmlType="submit" size="small">
            筛选
          </Button>
          {(searchKey || phase !== "all" || statusFilter !== "all" || categoryFilter !== "all") && (
            <Action
              size="small"
              onClick={() => {
                setSearchDraft("");
                setSearchKey("");
                setPhase("all");
                setStatusFilter("all");
                setCategoryFilter("all");
                setCursors([0]);
              }}
            >
              重置
            </Action>
          )}
        </div>
      </form>
      <Load state={resource}>
        {(rows) => {
          const visibleRows = rows.slice(0, 100);
          return (
            <>
              <Table
                rows={visibleRows.map((r) => presentRow(kind, r))}
                labels={captions}
                columns={["record_id", ...summary[kind]]}
                action={!readOnly ? (row) => (
                  <div className="op-inline">
                    {kind === "pools" && <Action onClick={() => setRoster(row)}>报名名单</Action>}
                    {["articles", "news"].includes(kind) && (
                      <Action onClick={() => setPreview(row)}>预览</Action>
                    )}
                    {kind === "articles" && (
                      <Action disabled={task.busy} onClick={() => toggleArticlePublish(row)}>
                        {Number(row.published) === 1 ? "撤为草稿" : "发布"}
                      </Action>
                    )}
                    {kind === "products" && (
                      <Action disabled={task.busy} onClick={() => toggleProductSale(row)}>
                        {String(row.goodsstatus) === "1" ? "下架" : "上架"}
                      </Action>
                    )}
                    {kind === "exchanges" && (
                      <Action disabled={task.busy} onClick={() => toggleShelf(row)}>
                        {String(row.status) === "1" ? "下架" : "上架"}
                      </Action>
                    )}
                    {kind === "tasks" && (
                      <Action disabled={task.busy} onClick={() => toggleTaskEnabled(row)}>
                        {String(row.status) === "1" ? "关闭" : "开启"}
                      </Action>
                    )}
                    {kind === "pools" && (
                      <Action disabled={task.busy} onClick={() => togglePoolEnabled(row)}>
                        {Number(row.enabled) === 1 ? "关闭" : "开启"}
                      </Action>
                    )}
                    <Action onClick={() => setEdit(row)}>编辑</Action>
                    {["news", "articles", "products", "exchanges", "pools"].includes(kind) && (
                      <Action danger disabled={task.busy} onClick={() => remove(row)}>
                        删除
                      </Action>
                    )}
                  </div>
                ) : undefined}
              />
              <Pager
                page={cursors.length - 1}
                count={visibleRows.length}
                more={rows.length > 100}
                change={(p) =>
                  setCursors(
                    p < cursors.length - 1
                      ? cursors.slice(0, -1)
                      : [...cursors, visibleRows.at(-1).record_id],
                  )
                }
              />
            </>
          );
        }}
      </Load>
      <Message value={task.message} onClose={task.clearMessage} />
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
const validContentTabs = new Set([...Object.keys(kinds), "fulfillment", "intelligence"]);

export default function Content({
  identity,
  initialTab,
  initialCode = "",
  navSeq,
  navigate,
  RoomLookup,
  Tickets,
  ClubOverview,
}) {
  const [kind, setKind] = useState(() =>
    initialTab && validContentTabs.has(initialTab) ? initialTab : "news",
  );
  useEffect(() => {
    if (initialTab && validContentTabs.has(initialTab)) {
      setKind(initialTab);
    }
  }, [initialTab, navSeq]);
  return (
    <div className="op-stack">
      <Tabs
        label="内容类型"
        items={{ ...kinds, fulfillment: "积分兑换履约", intelligence: "商城与活动洞察" }}
        value={kind}
        onChange={setKind}
      />
      {kind === "intelligence" ? (
        <MallIntelligence identity={identity} />
      ) : kind === "fulfillment" ? (
        <Fulfillment
          identity={identity}
          hideTabs
          initialCode={initialCode}
          navSeq={navSeq}
          navigate={navigate}
          RoomLookup={RoomLookup}
          Tickets={Tickets}
          ClubOverview={ClubOverview}
        />
      ) : (
        <ContentList key={kind} kind={kind} />
      )}
    </div>
  );
}

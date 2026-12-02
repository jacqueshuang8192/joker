import React, { useState } from "react";
import { Action, Field, Load, Message, Table, useLoad, useTask } from "./ui";
import { Dialog, Form } from "./controls";
import { request } from "./api";

export function articleUrl(id, channel) {
  const url = new URL(window.location.href);
  url.search = new URLSearchParams({ article: id, ...(channel ? { channel } : {}) }).toString();
  url.hash = "";
  return url.href;
}

export default function ArticleChannels({ article, published, onClose }) {
  const path = "promotion/articles/" + article.id + "/channels";
  const links = useLoad(path);
  const [selected, setSelected] = useState("");
  const copy = useTask();
  return (
    <Dialog title={article.title + " · 渠道效果"} onClose={onClose}
      note="访问次数按渠道分享页成功取回文章的次数累计，重复打开会重复计数。">
      {published && <Form inline fields={[{ name: "name", label: "渠道名称", maxLength: 64, placeholder: "例如：俱乐部会员群" }]}
        submit="生成渠道链接" onSave={async (values, form) => {
          const item = await request(path, values);
          setSelected(articleUrl(article.id, item.token));
          links.reload();
          form.reset();
        }} />}
      <Load state={links}>{rows => (
        <Table rows={rows} title="文章渠道统计" columns={["channel","visits","last_visited_at"]}
          labels={{channel:"渠道", visits:"累计访问", last_visited_at:"最近访问"}}
          empty="尚未生成渠道链接。"
          action={published ? row => <Action onClick={() => setSelected(articleUrl(article.id,row.token))}>查看链接</Action> : undefined} />
      )}</Load>
      {selected && <div className="op-stack">
        <Field label="渠道分享地址"><input readOnly value={selected} onFocus={e => e.target.select()} /></Field>
        <Action onClick={() => copy.run(async () => {
          if (!navigator.clipboard) throw Error("请选择上方地址并手动复制。");
          await navigator.clipboard.writeText(selected);
          return "渠道链接已复制。";
        })}>复制地址</Action>
        <Message value={copy.message} />
      </div>}
    </Dialog>
  );
}

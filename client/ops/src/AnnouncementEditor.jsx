import React, { useEffect, useId, useRef, useState } from "react";
import { Editor, Mark, Node } from "@tiptap/core";
import { UndoRedo } from "@tiptap/extensions/undo-redo";
import "./announcement.css";

const formats = { paragraph: "正文", heading: "小标题", bullet: "项目符号" };
const blocks = Object.keys(formats).map((name) => {
  const tag = name === "heading" ? "h3" : "p";
  return Node.create({
    name, group: "block", content: "text*",
    parseHTML: () => name === "bullet"
      ? [{ tag: 'p[data-bullet]', priority: 60 }, { tag: "li" }]
      : name === "heading" ? [{ tag: "h2" }, { tag: "h3" }] : [{ tag: "p" }],
    renderHTML: () => [tag, name === "bullet" ? { "data-bullet": "" } : {}, 0],
  });
});
const extensions = [
  Node.create({ name: "doc", topNode: true, content: "block+" }),
  ...blocks,
  Node.create({ name: "text", group: "inline", inline: true }),
  Mark.create({
    name: "bold",
    parseHTML: () => [{ tag: "strong" }, { tag: "b" }],
    renderHTML: () => ["strong", 0],
    addKeyboardShortcuts() {
      return { "Mod-b": () => this.editor.commands.toggleMark("bold") };
    },
  }),
  UndoRedo,
];

function initialDoc(rich, plain) {
  if (rich) {
    try {
      const doc = JSON.parse(rich);
      if (doc.type === "doc" && Array.isArray(doc.content) && doc.content.length) return doc;
    } catch { /* 历史纯文本公告使用原正文。 */ }
  }
  return {
    type: "doc",
    content: (plain || "").split(/\r\n|\r|\n/).map((text) =>
      text ? {type: "paragraph", content: [{type: "text", text}]} : {type: "paragraph"}),
  };
}

const CONTROL_CHARS = /[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]/g;

function sanitizeDoc(doc) {
  if (!doc || !Array.isArray(doc.content)) return doc;
  return {
    ...doc,
    content: doc.content.map((block) => ({
      ...block,
      ...(Array.isArray(block.content)
        ? {
            content: block.content.map((run) =>
              typeof run.text === "string"
                ? { ...run, text: run.text.replace(CONTROL_CHARS, "") }
                : run,
            ),
          }
        : {}),
    })),
  };
}

function plainText(doc) {
  return doc.content
    .map(
      (block) =>
        (block.type === "bullet" ? "• " : "") +
        (block.content || []).map((run) => String(run.text || "").replace(CONTROL_CHARS, "")).join(""),
    )
    .join("\n");
}

/** 校验公告富文本/纯文本是否包含至少一段非空白正文，防止提交仅有空项目符号 "• " 的无效公告。 */
export function hasAnnouncementText(rich, plain) {
  if (rich) {
    try {
      const parsed = typeof rich === "string" ? JSON.parse(rich) : rich;
      if (parsed && Array.isArray(parsed.content)) {
        return parsed.content.some((block) =>
          (block.content || []).some(
            (run) => String(run.text || "").replace(CONTROL_CHARS, "").trim().length > 0,
          ),
        );
      }
    } catch {
      // 回退至纯文本校验
    }
  }
  return String(plain || "")
    .replace(CONTROL_CHARS, "")
    .split(/\r\n|\r|\n/)
    .some((line) => line.replace(/^•\s*/, "").trim().length > 0);
}

function Preview({ doc }) {
  return <div className="announcement-preview">{doc.content.map((block, i) => {
    const Tag = block.type === "heading" ? "h3" : "p";
    return <Tag key={i} data-bullet={block.type === "bullet" ? "" : undefined}>
      {(block.content || []).map((run, j) =>
        run.marks?.some((m) => m.type === "bold")
          ? <strong key={j}>{run.text}</strong> : run.text)}
    </Tag>;
  })}</div>;
}

export function AnnouncementPreview({ row }) {
  return <Preview doc={initialDoc(row.rich_content, row.content)} />;
}

export default function AnnouncementEditor({ initial }) {
  const [doc, setDoc] = useState(() => initialDoc(initial.rich_content, initial.content));
  const original = useRef(doc);
  const element = useRef(null), editor = useRef(null);
  const [active, setActive] = useState({});
  const [preview, setPreview] = useState(false);
  const id = useId();
  const cleanDoc = sanitizeDoc(doc);
  const plain = plainText(cleanDoc);
  useEffect(() => {
    function updateToolbar({editor: view}) {
      setActive({ block: view.state.selection.$from.parent.type.name, bold: view.isActive("bold") });
    }
    const view = new Editor({
      element: element.current, extensions, content: original.current, injectCSS: false,
      editorProps: {
        attributes: {role: "textbox", "aria-multiline": "true", "aria-labelledby": id},
        transformPastedText: (text) => text.replace(CONTROL_CHARS, ""),
        transformPastedHTML: (html) => html.replace(CONTROL_CHARS, ""),
      },
      onTransaction: updateToolbar,
      onUpdate: ({editor: view}) => setDoc(sanitizeDoc(view.getJSON())),
    });
    editor.current = view;
    updateToolbar({editor: view});
    return () => { view.destroy(); editor.current = null; };
  }, [id]);

  return <div className="field announcement-field">
    <div className="announcement-label">
      <span id={id}>公告正文</span>
      <button type="button" onClick={() => setPreview(!preview)}>{preview ? "返回编辑" : "预览正文"}</button>
    </div>
    <div hidden={preview} className="announcement-box">
      <div role="group" aria-label="正文格式" className="announcement-toolbar">
        {Object.entries(formats).map(([type, label]) => <button key={type} type="button"
          aria-pressed={active.block === type} onMouseDown={(e) => e.preventDefault()}
          onClick={() => editor.current?.chain().focus().setNode(type).run()}>{label}</button>)}
        <button type="button" aria-pressed={!!active.bold} onMouseDown={(e) => e.preventDefault()}
          onClick={() => editor.current?.chain().focus().toggleMark("bold").run()}>加粗</button>
      </div>
      <div ref={element} className="announcement-input" />
    </div>
    {preview && <Preview doc={cleanDoc} />}
    <span className="announcement-count" data-over={plain.length > 2000}>{plain.length} / 2000</span>
    <input type="hidden" name="content" value={plain} />
    <input type="hidden" name="rich_content" value={JSON.stringify(cleanDoc)} />
  </div>;
}

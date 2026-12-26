import React, { useEffect, useRef, useState } from "react";
import { Action, Badge, Load, Pager, Panel, Table, useLoad } from "./ui";
import { Form, uidField } from "./controls";
import { query } from "./api";

// 与大厅牌谱采用同一套牌码，复核界面显示该玩法实际使用的牌张。
const words = new Set([342, 345, 501, 353, 359, 374, 375, 379, 392, 9342]);
const mahjong = new Set([308, 329, 320, 371, 358, 366, 389, 391]);
const small = Array.from("一二三四五六七八九十");
const large = Array.from("壹贰叁肆伍陆柒捌玖拾");
const moves = {
  normal: "普通",
  double: "暗加倍",
  openDouble: "明牌四倍",
  float0: "不飘",
  float1: "飘一分",
  float2: "飘两分",
  split: "配门",
  continuePot: "留庄",
  refill: "续锅",
  cut: "切锅",
  sitOut: "旁观",
  chi: "吃牌",
  look: "看牌",
  fold: "弃牌",
  call: "跟注",
  raise: "加注",
  allIn: "火拼",
  matchAll: "跟火拼",
  compare1: "比一座",
  compare2: "比二座",
  compare3: "比三座",
  grab0: "不抢",
  grab1: "抢一倍",
  grab2: "抢两倍",
  grab3: "抢三倍",
  stake1: "押一分",
  stake2: "押两分",
  reveal: "亮牌",
  front: "头道",
  middle: "中道",
  call1: "叫一倍",
  call3: "叫三倍",
  rob: "抢地主",
  decline: "不叫 / 不抢",
  play: "出牌",
  pass: "过牌",
  auto: "代出",
  discard: "打出",
  win: "胡牌",
  pong: "碰",
  kong: "开杠",
  exposedKong: "明杠",
  skip: "过",
};
function face(code, level) {
  const rank = code % 16,
    suit = Math.floor(code / 16),
    pip = { 1: "A", 11: "J", 12: "Q", 13: "K" }[rank] ?? rank;
  if (!code) return "暗";
  if (level === 315 || level === 318)
    return (
      "天 地 人 鹅 梅 长三 板凳 斧头 红头 高脚 零霖 杂九 杂八 杂七 杂五 丁三 猴六".split(
        " ",
      )[code - 1] ?? "牌#" + code
    );
  if (words.has(level))
    return code === 42
      ? "鬼"
      : ((code > 16 ? large : small)[rank - 1] ?? "牌#" + code);
  if (level === 388) {
    if (code === 45) return "别杠";
    if (code > 32)
      return Array.from("孔己化千土子上大人可知礼")[code - 33] ?? "牌#" + code;
    const ch = rank === 1 ? "乙" : small[rank - 1];
    return ch ? (code > 16 ? "花" : "") + ch : "牌#" + code;
  }
  if (level === 384) return (code > 16 ? "红" : "黑") + pip;
  if (mahjong.has(level)) {
    if (code === 65) return "红中";
    if (code >= 49 && code <= 55) return "东南西北中发白"[code - 49];
    const suitName = "万条筒"[suit];
    return suitName && rank >= 1 && rank <= 9 ? rank + suitName : "牌#" + code;
  }
  if (code === 78 || code === 79) return code === 78 ? "小王" : "大王";
  const suitSym = "♦♣♥♠"[suit];
  return suitSym && rank >= 1 && rank <= 13 ? suitSym + pip : "牌#" + code;
}
const faces = (cards, level) =>
  (cards ?? []).map((c) => face(c, Number(level))).join(" ");
const outcomes = { SETTLED: "已结算", DISSOLVED: "解散", REDEAL: "重新发牌" };
export const phases = {
  WAITING: "等待入座",
  ACTIVE: "对局中",
  INTERMISSION: "局间",
  FINISHED: "已结算",
  CLOSED: "已解散",
};

function localDateTimeInput(offsetMs = 0) {
  const d = new Date(Date.now() + offsetMs);
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function FriendRoomSearch({ uid, open }) {
  const [filter, setFilter] = useState(null),
    [page, setPage] = useState(0),
    [defaultRange] = useState(() => ({
      since: localDateTimeInput(-7 * 86400000),
      until: localDateTimeInput(3600000),
    }));
  const data = useLoad(
    filter
      ? query("workbench/friend-rooms", { ...filter, offset: page * 50 })
      : null,
  );
  function search(d) {
    const since = new Date(d.since),
      until = new Date(d.until);
    if (!(since < until) || until - since > 31 * 86400000)
      throw new Error("请选择 31 天以内的时间范围。");
    const next = {
      uid: d.uid,
      since: since.toISOString(),
      until: until.toISOString(),
    };
    setPage(0);
    setFilter(next);
    data.reload();
  }
  return (
    <Panel title="按玩家和时间查好友桌">
      <Form
        inline
        initial={{ uid, ...defaultRange }}
        fields={[
          uidField,
          { name: "since", label: "从（本地时间）", type: "datetime-local" },
          { name: "until", label: "至（不含）", type: "datetime-local" },
        ]}
        submit="查找牌桌"
        onSave={search}
      />
      {filter && (
        <Load state={data}>
          {(rows) => (
            <>
              <Table
                columns={["code", "level", "phase", "lastActivity"]}
                labels={{ code: "好友桌房号", lastActivity: "最后活动时间" }}
                rows={rows
                  .slice(0, 50)
                  .map((r) => {
                    const dt = new Date(r.lastActivityUtc);
                    return {
                      ...r,
                      phase: phases[r.phase] ?? r.phase,
                      lastActivity: Number.isFinite(dt.getTime())
                        ? dt.toLocaleString("zh-CN", { timeZone: "Asia/Shanghai", hour12: false })
                        : r.lastActivityUtc || "—",
                    };
                  })}
                action={(r) => (
                  <Action
                    onClick={() =>
                      open({ kind: "friend", code: String(r.code) })
                    }
                  >
                    查看牌桌
                  </Action>
                )}
              />
              <Pager page={page} more={rows.length > 50} count={Math.min(rows.length, 50)} change={setPage} />
            </>
          )}
        </Load>
      )}
    </Panel>
  );
}

function formatBoardSummary(board, level) {
  if (!board || typeof board !== "object") return null;
  const entries = [];
  if (board.landlord != null && Number(board.landlord) >= 0)
    entries.push(`地主：${Number(board.landlord) + 1} 座`);
  if (board.multiplier != null) entries.push(`倍数：${board.multiplier}x`);
  if (Array.isArray(board.bottom) && board.bottom.length)
    entries.push(`底牌：${faces(board.bottom, level)}`);
  if (board.wall != null) entries.push(`牌墙余牌：${board.wall}`);
  if (Array.isArray(board.birds) && board.birds.length)
    entries.push(`抓鸟：${faces(board.birds, level)}`);
  if (board.pot != null) entries.push(`底池：${board.pot}`);
  if (Array.isArray(board.last) && board.last.length)
    entries.push(`桌面上一手：${faces(board.last, level)}`);
  return entries.length ? entries.join(" · ") : null;
}

export function FriendReplays({ code, level, onOpenDispute }) {
  const [page, setPage] = useState(0),
    [deal, setDeal] = useState(null),
    [step, setStep] = useState(0);
  const replayRef = useRef(null);
  const path = "workbench/friend-rooms/" + code;
  const deals = useLoad(query(path + "/deals", { offset: page * 50 }));
  const fullReplay = useLoad(
    deal
      ? query(path + "/replay/full", {
          round: deal.roundNo,
          deal: deal.dealNo,
        })
      : null,
  );

  const maxFrameStep = Array.isArray(fullReplay.data?.frames)
    ? Math.max(0, fullReplay.data.frames.length - 1)
    : fullReplay.data?.steps ?? 0;
  useEffect(() => {
    if (!deal || !fullReplay.data) return;
    function onKey(e) {
      if (
        e.target &&
        ["INPUT", "TEXTAREA", "SELECT"].includes(e.target.tagName)
      )
        return;
      // 若当前有更高层的模态弹窗（如登记争议工单或二次确认框）打开且不包含当前牌谱容器，则忽略方向键
      const openDialogs = document.querySelectorAll("dialog[open]");
      if (
        openDialogs.length &&
        replayRef.current &&
        !openDialogs[openDialogs.length - 1].contains(replayRef.current)
      ) {
        return;
      }
      if (e.key === "ArrowLeft") {
        e.preventDefault();
        setStep((s) => Math.max(0, s - 1));
      } else if (e.key === "ArrowRight") {
        e.preventDefault();
        setStep((s) => Math.min(maxFrameStep, s + 1));
      }
    }
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [deal, fullReplay.data, maxFrameStep]);

  if (!deal)
    return (
      <section>
        <h3 className="op-subhead">已封存牌谱</h3>
        <Load state={deals}>
          {(rows) => (
            <>
              <Table
                rows={rows
                  .slice(0, 50)
                  .map((r) => ({
                    ...r,
                    outcome: outcomes[r.outcome] ?? r.outcome,
                  }))}
                columns={["roundNo", "dealNo", "outcome"]}
                labels={{
                  roundNo: "局数",
                  dealNo: "第几次发牌",
                  outcome: "本次结果",
                }}
                empty="暂无已封存牌谱。"
                action={(r) => (
                  <Action
                    onClick={() => {
                      setDeal(r);
                      setStep(0);
                    }}
                  >
                    查看牌谱
                  </Action>
                )}
              />
              <Pager page={page} more={rows.length > 50} count={Math.min(rows.length, 50)} change={setPage} />
            </>
          )}
        </Load>
      </section>
    );
  return (
    <section className="op-stack" ref={replayRef}>
      <div className="split-line">
        <h3 className="op-subhead">
          第 {deal.roundNo} 局 · 第 {deal.dealNo} 次发牌（支持键盘 ← / → 单步复盘）
        </h3>
        <div className="op-inline">
          {onOpenDispute && (
            <Action
              onClick={() =>
                onOpenDispute({
                  roundNo: deal.roundNo,
                  dealNo: deal.dealNo,
                  step,
                  players: fullReplay.data?.players,
                })
              }
            >
              登记此局争议工单
            </Action>
          )}
          <Action onClick={() => setDeal(null)}>返回牌谱列表</Action>
        </div>
      </div>
      <Load state={fullReplay}>
        {(full) => {
          const frames = Array.isArray(full.frames) ? full.frames : [];
          const maxStep = Math.max(0, frames.length - 1);
          const clampedStep = Math.min(Math.max(0, step), maxStep);
          const f = frames[clampedStep] || {
            step: 0,
            hands: [],
            board: null,
          };
          const effLevel = full.level ?? level;
          const boardSummary = formatBoardSummary(f.board, effLevel);
          return (
            <div className="op-stack">
              <div className="replay-scrubber">
                <div className="split-line">
                  <strong>
                    {f.move
                      ? `${f.move.seat + 1} 座（${full.playerNames?.[f.move.seat] || full.players?.[f.move.seat] || ""}）· ${
                          moves[f.move.action] ?? f.move.action
                        } ${faces(f.move.cards, effLevel)}`
                      : "初始发牌局面"}
                  </strong>
                  <Badge tone="info">
                    第 {f.step} / {full.steps} 步 · {outcomes[full.outcome] ?? full.outcome}
                  </Badge>
                </div>
                {maxStep > 0 && (
                  <input
                    type="range"
                    aria-label="牌谱步数进度条"
                    min={0}
                    max={maxStep}
                    value={clampedStep}
                    onChange={(e) => setStep(Number(e.target.value))}
                  />
                )}
                {boardSummary && <p className="op-note">{boardSummary}</p>}
              </div>

              <Table
                rows={(f.hands || []).map((hand, i) => ({
                  seat: i + 1 + " 座",
                  uid: full.players?.[i],
                  nickName: full.playerNames?.[i] || "—",
                  handCount: Array.isArray(hand) ? hand.length : 0,
                  hand: faces(hand, effLevel) || "（已出完）",
                  points: f.points?.[i] != null ? f.points[i] : "—",
                }))}
                columns={["seat", "uid", "nickName", "handCount", "hand", "points"]}
                labels={{
                  seat: "座位",
                  nickName: "玩家昵称",
                  handCount: "余牌数",
                  hand: "当前手牌",
                  points: "结算积分",
                }}
              />

              <div className="op-actions">
                <Action disabled={clampedStep === 0} onClick={() => setStep(0)}>
                  初始发牌
                </Action>
                <Action
                  disabled={clampedStep === 0}
                  onClick={() => setStep(clampedStep - 1)}
                >
                  上一步 (←)
                </Action>
                <Action
                  disabled={clampedStep >= maxStep}
                  onClick={() => setStep(clampedStep + 1)}
                >
                  下一步 (→)
                </Action>
                <Action
                  disabled={clampedStep >= maxStep}
                  onClick={() => setStep(maxStep)}
                >
                  终局结算
                </Action>
              </div>

              {frames.length > 1 && (
                <div className="replay-timeline" aria-label="出牌动作时间轴">
                  {frames.map((item) => {
                    const label = item.move
                      ? `#${item.step} ${item.move.seat + 1}座 ${
                          moves[item.move.action] ?? item.move.action
                        }${
                          item.move.cards?.length
                            ? " " + faces(item.move.cards, effLevel)
                            : ""
                        }`
                      : "#0 发牌";
                    return (
                      <button
                        key={item.step}
                        type="button"
                        className={
                          "replay-step-chip" +
                          (item.step === clampedStep ? " is-current" : "")
                        }
                        onClick={() => setStep(item.step)}
                      >
                        {label}
                      </button>
                    );
                  })}
                </div>
              )}
            </div>
          );
        }}
      </Load>
    </section>
  );
}

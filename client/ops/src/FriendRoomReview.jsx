import React, { useState } from "react";
import { Action, Load, Pager, Panel, Table, useLoad } from "./ui";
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
      )[code - 1] ?? code
    );
  if (words.has(level))
    return code === 42 ? "鬼" : (code > 16 ? large : small)[rank - 1];
  if (level === 388) {
    if (code === 45) return "别杠";
    if (code > 32) return Array.from("孔己化千土子上大人可知礼")[code - 33];
    return (code > 16 ? "花" : "") + (rank === 1 ? "乙" : small[rank - 1]);
  }
  if (level === 384) return (code > 16 ? "红" : "黑") + pip;
  if (mahjong.has(level)) {
    if (code === 65) return "红中";
    if (code >= 49 && code <= 55) return "东南西北中发白"[code - 49];
    return rank + "万条筒"[suit];
  }
  if (code === 78 || code === 79) return code === 78 ? "小王" : "大王";
  return "♦♣♥♠"[suit] + pip;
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

export function FriendRoomSearch({ uid, open }) {
  const [filter, setFilter] = useState(null),
    [page, setPage] = useState(0);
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
        initial={{ uid }}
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
                  .map((r) => ({
                    ...r,
                    phase: phases[r.phase] ?? r.phase,
                    lastActivity: new Date(r.lastActivityUtc).toLocaleString(),
                  }))}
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
              <Pager page={page} more={rows.length > 50} change={setPage} />
            </>
          )}
        </Load>
      )}
    </Panel>
  );
}

export function FriendReplays({ code, level }) {
  const [page, setPage] = useState(0),
    [deal, setDeal] = useState(null),
    [step, setStep] = useState(0);
  const path = "workbench/friend-rooms/" + code;
  const deals = useLoad(query(path + "/deals", { offset: page * 50 }));
  const frame = useLoad(
    deal
      ? query(path + "/replay", {
          round: deal.roundNo,
          deal: deal.dealNo,
          step,
        })
      : null,
  );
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
              <Pager page={page} more={rows.length > 50} change={setPage} />
            </>
          )}
        </Load>
      </section>
    );
  return (
    <section>
      <h3 className="op-subhead">
        第 {deal.roundNo} 局 · 第 {deal.dealNo} 次发牌
      </h3>
      <Action onClick={() => setDeal(null)}>返回牌谱列表</Action>
      <Load state={frame}>
        {(f) => (
          <>
            <p>
              {f.move
                ? f.move.seat +
                  1 +
                  " 座 · " +
                  (moves[f.move.action] ?? f.move.action) +
                  " " +
                  faces(f.move.cards, level)
                : "发牌"}
              　·　第 {f.step} / {f.steps} 步
            </p>
            <Table
              rows={f.hands.map((hand, i) => ({
                seat: i + 1,
                uid: f.players[i],
                hand: faces(hand, level),
                points: f.points?.[i],
              }))}
              columns={["seat", "uid", "hand", "points"]}
              labels={{ seat: "座位", hand: "手牌", points: "结算积分" }}
            />
            <div className="op-actions">
              <Action disabled={f.step === 0} onClick={() => setStep(0)}>
                发牌
              </Action>
              <Action
                disabled={f.step === 0}
                onClick={() => setStep(f.step - 1)}
              >
                上一步
              </Action>
              <Action
                disabled={f.step >= f.steps}
                onClick={() => setStep(f.step + 1)}
              >
                下一步
              </Action>
              <Action
                disabled={f.step >= f.steps}
                onClick={() => setStep(f.steps)}
              >
                最后一步
              </Action>
            </div>
          </>
        )}
      </Load>
    </section>
  );
}

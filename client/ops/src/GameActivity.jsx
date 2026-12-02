import React, { useState } from "react";
import { query } from "./api";
import { Action, Field, Load, Pager, Panel, Table, useLoad } from "./ui";
import { Form } from "./controls";

const metrics = ["opened", "rounds", "players", "dissolved"];
const labels = { level:"场次",name:"玩法",opened:"开房数",rounds:"结算局数",players:"参玩人数",dissolved:"投票解散房数",code:"房号 / 活动号" };
function metricsFor(row) {
  const result = {...row};
  for (const key of metrics) {
    const value = row.counts[key];
    result[key] = value == null ? "未采集" : (row.counts.partial.includes(key) ? "≥ " + value : value);
  }
  return result;
}
function businessDay() {
  return new Intl.DateTimeFormat("en-CA",{timeZone:"Asia/Shanghai",year:"numeric",month:"2-digit",day:"2-digit"}).format(new Date());
}

export default function GameActivity({ clubs = false, initialClub = "", RoomLookup }) {
  const [filters, setFilters] = useState(() => ({day: businessDay(),club:initialClub,level:""}));
  const [game, setGame] = useState(null);
  const [page, setPage] = useState(0);
  const [room, setRoom] = useState(null);
  const catalog = useLoad(clubs ? null : "workbench/game-catalog");
  const report = useLoad(!clubs || filters.club ? query("activity-days", {
    day:filters.day,club:clubs ? filters.club : null,level:game?.level || filters.level || null,page,summaryOnly:!game,
  }) : null);
  if (room) return <Panel title={"房号 / 活动号 " + room.code}>
    <Action onClick={() => setRoom(null)}>返回第 {page+1} 页房号明细</Action>
    <RoomLookup initial={{kind:room.kind,code:String(room.code)}} />
  </Panel>;
  const fields = [{name:"day",label:"营业日（北京时间）",type:"date",max:businessDay()}];
  if (!clubs) fields.push({name:"level", render:initial =>
    <Field label="玩法 / 场次"><select name="level" defaultValue={initial.level ?? ""}>
      <option value="">全部玩法</option>
      {(catalog.data?.games ?? []).map(g => <option key={g.level} value={g.level}>{g.name} · {g.level}</option>)}
    </select></Field>,
  });
  if (clubs) fields.push({name:"club",label:"俱乐部编号",pattern:"[1-9][0-9]{0,9}",inputMode:"numeric"});
  return <Panel title={clubs ? "俱乐部经营日报" : "玩法经营日报"}
    hint={clubs ? "按开房与结算记录当时保存的俱乐部编号归集，目前可查牛牛。" :
      "按北京时间分别统计当天开房、结算和投票解散的记录，参玩人数在同一玩法内按结算玩家 UID 去重。"}>
    {!clubs && catalog.error && <p role="alert">{catalog.error} <Action onClick={catalog.reload}>重试加载场次</Action></p>}
    {!game && <Form inline fields={fields} initial={filters} submit="查看日报" onSave={data => {
      setFilters(data); setPage(0);
    }} />}
    {game && <Action onClick={() => {setGame(null); setPage(0);}}>返回玩法汇总</Action>}
    {clubs && !filters.club ? <p>输入俱乐部编号，或从俱乐部列表打开日报。</p> :
      <Load state={report}>{data => <>
        <p className="op-note">常设百人桌没有每日开房或投票解散记录。≥ 表示历史只覆盖部分时段或部分玩家；「未采集」表示缺少可核对的记录。</p>
        {!game ? <Table title="玩法经营汇总" rows={data.games.map(metricsFor)}
          labels={labels} columns={["level","name",...metrics]}
          action={r => <Action onClick={() => {setGame(r);setPage(0);}}>查看房号</Action>} /> : <>
          <h3>{filters.day} · {game.name} · 房号明细</h3>
          <Table title="已归档的房号明细" rows={data.rooms.map(metricsFor)} labels={labels}
            columns={["code",...metrics]} empty="当日没有匹配的房号记录。"
            action={RoomLookup ? row => <Action onClick={() => setRoom(row)}>查看牌桌</Action> : undefined} />
          <Pager page={page} more={data.more} change={setPage} />
        </>}
      </>}</Load>}
  </Panel>;
}

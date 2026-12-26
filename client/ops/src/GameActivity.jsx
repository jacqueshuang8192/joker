import React, { useEffect, useState } from "react";
import { query } from "./api";
import { Action, Field, Load, Pager, Panel, SummaryStrip, Table, useLoad } from "./ui";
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

export default function GameActivity({ clubs = false, initialClub = "", initialLevel = null, navSeq, RoomLookup, identity }) {
  const [filters, setFilters] = useState(() => ({
    day: businessDay(),
    club: initialClub,
    level: initialLevel ? String(initialLevel) : "",
  }));
  const [game, setGame] = useState(null);
  const [page, setPage] = useState(0);
  const [room, setRoom] = useState(null);
  const [activeOnly, setActiveOnly] = useState(false);
  useEffect(() => {
    if (!clubs && initialLevel != null && String(initialLevel).trim() !== "") {
      const lvl = String(initialLevel).trim();
      setFilters((prev) => ({ ...prev, level: lvl }));
      setGame(null);
      setPage(0);
      setRoom(null);
    }
  }, [clubs, initialLevel, navSeq]);
  const catalog = useLoad(clubs ? null : "workbench/game-catalog");
  const report = useLoad(!clubs || filters.club ? query("activity-days", {
    day:filters.day,club:clubs ? filters.club : null,level:game?.level || filters.level || null,page,summaryOnly:!game,
  }) : null);
  if (room) return <Panel title={"房号 / 活动号 " + room.code}>
    <Action onClick={() => setRoom(null)}>返回第 {page+1} 页房号明细</Action>
    <RoomLookup identity={identity} initial={{kind:room.kind,code:String(room.code)}} />
  </Panel>;
  const fields = [{name:"day",label:"营业日（北京时间）",type:"date",max:businessDay()}];
  if (!clubs) fields.push({name:"level", render:initial =>
    <Field label="玩法 / 场次"><select name="level" defaultValue={initial.level ?? ""}>
      <option value="">全部玩法</option>
      {(catalog.data?.games ?? []).map(g => <option key={g.level} value={g.level}>{g.name} · {g.level}</option>)}
    </select></Field>,
  });
  if (clubs) fields.push({name:"club",label:"俱乐部编号或展示编号",pattern:"[1-9][0-9]{0,9}",inputMode:"numeric"});
  return <Panel title={clubs ? "俱乐部经营日报" : "玩法经营日报"}
    action={(!clubs || filters.club) && (
      <div className="op-inline">
        {!game && (
          <Action onClick={() => setActiveOnly((v) => !v)}>
            {activeOnly ? "显示全部玩法" : "仅显示今日活跃玩法"}
          </Action>
        )}
        <a
          className="op-link"
          href={query("activity-days/export.csv", {
            day: filters.day,
            club: clubs ? filters.club : undefined,
            level: game?.level || filters.level || undefined,
          })}
          download
        >
          导出日报（CSV）
        </a>
      </div>
    )}
    hint={clubs ? "按开房与结算记录当时保存的俱乐部编号归集，目前可查牛牛。" :
      "按北京时间分别统计当天开房、结算和投票解散的记录，参玩人数在同一玩法内及跨玩法总计均按结算玩家 UID 去重。"}>
    {!clubs && catalog.error && <p role="alert">{catalog.error} <Action onClick={catalog.reload}>重试加载场次</Action></p>}
    {!game && <Form key={`${filters.day}:${filters.club || ""}:${filters.level || ""}:${catalog.data ? 1 : 0}`} inline fields={fields} initial={filters} submit="查看日报" onSave={data => {
      if (
        data.day === filters.day &&
        (data.club || "") === (filters.club || "") &&
        (data.level || "") === (filters.level || "") &&
        page === 0
      ) {
        report.reload();
      } else {
        setFilters(data); setPage(0);
      }
    }} />}
    {game && <Action onClick={() => {setGame(null); setPage(0);}}>返回玩法汇总</Action>}
    {clubs && !filters.club ? <p>输入俱乐部编号，或从俱乐部列表打开日报。</p> :
      <Load state={report}>{data => {
        const totals = data.totals ? metricsFor({ counts: data.totals }) : null;
        const shownGames = activeOnly
          ? data.games.filter(g => (g.counts.opened || 0) > 0 || (g.counts.rounds || 0) > 0 || (g.counts.players || 0) > 0)
          : data.games;
        return <>
          {totals && !game && (
            <SummaryStrip
              label="当日跨玩法去重汇总"
              items={[
                { key: "opened", label: "当日新开房数", value: totals.opened, tone: "info" },
                { key: "rounds", label: "当日结算总局数", value: totals.rounds, tone: "good" },
                { key: "players", label: "跨玩法去重参玩人数", value: totals.players, tone: "info" },
                { key: "dissolved", label: "投票解散房数", value: totals.dissolved, tone: "muted" },
              ]}
            />
          )}
          <p className="op-note">常设百人桌没有每日开房或投票解散记录。≥ 表示历史只覆盖部分时段或部分玩家；「未采集」表示缺少可核对的记录。</p>
          {!game ? <Table title="玩法经营汇总" rows={shownGames.map(metricsFor)}
            labels={labels} columns={["level","name",...metrics]}
            empty={activeOnly ? "当日暂无活跃开房或完局玩法，可点击右上角切换显示全部玩法。" : "暂无统计数据。"}
            action={r => <Action onClick={() => {setGame(r);setPage(0);}}>查看房号</Action>} /> : <>
            <h3>{filters.day} · {game.name} · 房号明细</h3>
            <Table title="已归档的房号明细" rows={data.rooms.map(metricsFor)} labels={labels}
              columns={["code",...metrics]} empty="当日没有匹配的房号记录。"
              action={RoomLookup ? row => <Action onClick={() => setRoom(row)}>查看牌桌</Action> : undefined} />
            <Pager page={page} more={data.more} count={data.rooms.length} change={setPage} />
          </>}
        </>;
      }}</Load>}
  </Panel>;
}

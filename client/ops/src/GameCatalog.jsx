import React, { useState } from "react";
import { Action, Field, Load, Panel, Table, useLoad } from "./ui";
import { allowed, Dialog, Form, numberField, Report } from "./controls";
import { request } from "./api";
import { notify } from "./feedback";

const categories = {
  friend: "好友桌",
  hundred: "百人场",
  douniu: "牛牛",
};

export default function GameCatalog({ identity, RoomLookup }) {
  const catalog = useLoad("workbench/game-catalog");
  const [legacy, setLegacy] = useState(false);
  const [category, setCategory] = useState("");
  const [search, setSearch] = useState("");
  const [editingRoom, setEditingRoom] = useState(null);
  const [inspectingRoom, setInspectingRoom] = useState(null);
  const canEditSettings = allowed(identity, "settings");

  return (
    <Load state={catalog}>
      {({ pureJava, games, hundredTables = [] }) => {
        if (!pureJava || legacy) {
          return (
            <Report
              kind="games"
              title={pureJava ? "旧大厅配置" : "游戏目录"}
              placeholder="游戏编号、场次或完整名称"
              format={(r) => ({
                ...r,
                ...(r.is_show !== undefined
                  ? { is_show: Number(r.is_show) === 1 ? "展示中" : "已隐藏" }
                  : {}),
                ...(r.status !== undefined
                  ? {
                      status:
                        String(r.status) === "1"
                          ? "开启"
                          : String(r.status) === "0"
                            ? "已停用"
                            : r.status,
                    }
                  : {}),
              })}
              extra={
                pureJava && (
                  <Action onClick={() => setLegacy(false)}>返回玩法目录</Action>
                )
              }
            />
          );
        }

        const keyword = search.trim().toLowerCase();
        const counts = { "": games.length };
        for (const game of games) {
          counts[game.category] = (counts[game.category] ?? 0) + 1;
        }
        // 按整份运行时清单筛选，支持按名称或部分场次编号快速匹配。
        const filtered = games.filter(
          (game) =>
            (!category || game.category === category) &&
            (!keyword ||
              game.name.toLowerCase().includes(keyword) ||
              String(game.level).includes(keyword)),
        );
        const filteredHundred = hundredTables.filter(
          (t) =>
            !keyword ||
            String(t.game_name || "").toLowerCase().includes(keyword) ||
            String(t.level_id ?? "").includes(keyword) ||
            String(t.tid ?? "").includes(keyword) ||
            String(t.mode_label || "").toLowerCase().includes(keyword),
        );
        return (
          <div className="op-stack">
            <Panel
              title="游戏目录"
              action={
                <Action onClick={() => setLegacy(true)}>查看旧大厅配置</Action>
              }
            >
              <div className="catalog-tools">
                <fieldset className="catalog-types">
                  <legend>玩法类别</legend>
                  <div className="catalog-options">
                    {Object.entries({ "": "全部", ...categories }).map(
                      ([key, name]) => (
                        <button
                          type="button"
                          key={key}
                          aria-pressed={category === key}
                          onClick={() => setCategory(key)}
                        >
                          {name}
                          <span>{counts[key] ?? 0}</span>
                        </button>
                      ),
                    )}
                  </div>
                </fieldset>
                <Field label="搜索玩法">
                  <input
                    type="search"
                    placeholder="玩法名称或场次号"
                    value={search}
                    onChange={(e) => setSearch(e.target.value)}
                  />
                </Field>
              </div>
              <p className="op-summary" role="status">
                共 <strong>{filtered.length}</strong> 个场次
                {(!category || category === "hundred") && hundredTables.length > 0 && (
                  <>
                    {" "}· 匹配 <strong>{filteredHundred.length}</strong> 张百人常设桌
                  </>
                )}
              </p>
              {!(category === "hundred" && keyword && filtered.length === 0 && filteredHundred.length > 0) && (
                <Table
                  title="玩法清单"
                  columns={["name", "level", "category", "seats", "tableCount"]}
                  labels={{
                    name: "玩法名称",
                    level: "场次号",
                    category: "玩法类别",
                    seats: "每桌人数",
                    tableCount: "配置桌数",
                  }}
                  rows={filtered.map((game) => ({
                    ...game,
                    category: categories[game.category] ?? game.category,
                  }))}
                  empty={games.length ? "没有符合筛选条件的玩法。" : "暂无玩法。"}
                />
              )}
            </Panel>
            {(!category || category === "hundred") &&
              hundredTables.length > 0 && (
                <Panel
                  title="百人场常设桌运行参数"
                  hint="上庄门槛与单门限红均以钱包筹码最小单位计（100 筹码 = 1.00 牌桌分）。修改参数后在下一局开盘时生效。"
                >
                  <Table
                    title="百人场常设桌清单"
                    rows={filteredHundred}
                    empty="没有符合搜索条件的百人常设桌。"
                    columns={[
                      "tid",
                      "game_name",
                      "level_id",
                      "mode_label",
                      "banker_seats",
                      "min_capital",
                      "max_rounds",
                      "area_limit",
                      "bet_seconds",
                    ]}
                    action={
                      RoomLookup || canEditSettings
                        ? (row) => (
                            <div className="op-inline">
                              {RoomLookup && (
                                <Action onClick={() => setInspectingRoom(row)}>
                                  查看流水
                                </Action>
                              )}
                              {canEditSettings && (
                                <Action onClick={() => setEditingRoom(row)}>
                                  参数配置
                                </Action>
                              )}
                            </div>
                          )
                        : undefined
                    }
                  />
                </Panel>
              )}

            {inspectingRoom && RoomLookup && (
              <Dialog
                wide
                title={`百人桌实时状态与历史结算 · ${inspectingRoom.game_name} #${inspectingRoom.tid}`}
                onClose={() => setInspectingRoom(null)}
              >
                <RoomLookup
                  initial={{
                    kind: "hundred",
                    code: String(inspectingRoom.tid),
                  }}
                  identity={identity}
                />
              </Dialog>
            )}

            {editingRoom && canEditSettings && (
              <Dialog
                title={`调整百人场桌台参数 · ${editingRoom.game_name} #${editingRoom.tid}`}
                note="单位说明：100 筹码 = 1.00 牌桌展示分。保存后当前对局不受影响，下一局开盘起自动按新参数执行。"
                onClose={() => setEditingRoom(null)}
              >
                <Form
                  initial={{
                    bankerSeats: String(editingRoom.banker_seats ?? 1),
                    minCapital: editingRoom.min_capital ?? 10000,
                    maxRounds: editingRoom.max_rounds ?? 5,
                    areaLimit: editingRoom.area_limit ?? 1000000,
                    betSeconds: editingRoom.bet_seconds ?? 30,
                  }}
                  fields={[
                    {
                      name: "bankerSeats",
                      label: "庄家席位数",
                      options:
                        (Number(editingRoom.tid) & 65535) === 1
                          ? { 1: "1 席（经典单庄桌固定）" }
                          : (Number(editingRoom.tid) & 65535) === 2
                            ? {
                                ...(Number(editingRoom.banker_seats) === 1
                                  ? { 1: "1 席（旧配置，建议改为 2~6 席）" }
                                  : {}),
                                2: "2 席（拼庄）",
                                3: "3 席（拼庄）",
                                4: "4 席（拼庄）",
                                5: "5 席（拼庄）",
                                6: "6 席（拼庄）",
                              }
                            : {
                                1: "1 席",
                                2: "2 席",
                                3: "3 席",
                                4: "4 席",
                                5: "5 席",
                                6: "6 席",
                              },
                    },
                    {
                      ...numberField(
                        "minCapital",
                        "上庄门槛（筹码，100 的整数倍）",
                        100,
                        500000000,
                      ),
                      step: 100,
                    },
                    numberField("maxRounds", "最大连庄局数（1 ~ 1000）", 1, 1000),
                    {
                      ...numberField(
                        "areaLimit",
                        "单门下注限红（筹码，100 的整数倍）",
                        100,
                        500000000,
                      ),
                      step: 100,
                    },
                    numberField("betSeconds", "每局下注秒数（5 ~ 3600）", 5, 3600),
                  ]}
                  submit="保存桌台参数"
                  close={() => setEditingRoom(null)}
                  onSave={(d) => {
                    const minCapital = Number(d.minCapital);
                    const areaLimit = Number(d.areaLimit);
                    if (minCapital % 100 !== 0 || areaLimit % 100 !== 0) {
                      throw new Error("上庄门槛与单门限红必须为 100 的整数倍。");
                    }
                    return request(
                      "workbench/hundred-rooms/" + editingRoom.tid,
                      {
                        bankerSeats: Number(d.bankerSeats),
                        minCapital,
                        maxRounds: Number(d.maxRounds),
                        areaLimit,
                        betSeconds: Number(d.betSeconds),
                      },
                    );
                  }}
                  onDone={() => {
                    setEditingRoom(null);
                    catalog.reload();
                    notify("百人场桌台参数已更新，下一局开盘生效。");
                  }}
                />
              </Dialog>
            )}
          </div>
        );
      }}
    </Load>
  );
}

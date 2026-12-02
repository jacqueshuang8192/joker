import React, { useState } from "react";
import { Action, Field, Load, Panel, Table, useLoad } from "./ui";
import { Report } from "./controls";

const categories = {
  friend: "好友桌",
  hundred: "百人场",
  douniu: "牛牛",
};

export default function GameCatalog() {
  const catalog = useLoad("workbench/game-catalog");
  const [legacy, setLegacy] = useState(false);
  const [category, setCategory] = useState("");
  const [search, setSearch] = useState("");

  return (
    <Load state={catalog}>
      {({ pureJava, games }) => {
        if (!pureJava || legacy) {
          return (
            <Report
              kind="games"
              title={pureJava ? "旧大厅配置" : "游戏目录"}
              placeholder="游戏编号、场次或完整名称"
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
        // 按整份运行时清单筛选，名称与场次不依赖旧大厅游戏表的主键。
        const filtered = games.filter(
          (game) =>
            (!category || game.category === category) &&
            (game.name.toLowerCase().includes(keyword) ||
              String(game.level) === keyword),
        );
        return (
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
                  {Object.entries({ "": "全部", ...categories }).map(([key, name]) => (
                    <button
                      type="button"
                      key={key}
                      aria-pressed={category === key}
                      onClick={() => setCategory(key)}
                    >
                      {name}
                      <span>{counts[key] ?? 0}</span>
                    </button>
                  ))}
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
            </p>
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
          </Panel>
        );
      }}
    </Load>
  );
}

import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, Load, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { PlayerProfile } from "./PlayerProfile";

const WINDOWS = { "1": "今日", "7": "近 7 天", "30": "近 30 天" };
const WHALE_KINDS = {
  gold: "钱包金币 Top 20",
  vault: "保险箱金币 Top 20",
  chips: "筹码 Top 20",
  cards: "房卡 Top 20",
};
const DIRECTION_META = {
  mint: { label: "增发/注入", tone: "info" },
  sink: { label: "回收/消耗", tone: "good" },
  house: { label: "系统庄损益", tone: "warn" },
  transfer: { label: "内部流通", tone: "muted" },
};

function fmtNum(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return Number(v).toLocaleString("zh-CN");
}

function fmtSigned(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  const n = Number(v);
  return `${n > 0 ? "+" : ""}${n.toLocaleString("zh-CN")}`;
}

export default function EconomyBalance({ identity, navigate, RoomLookup, Tickets, ClubOverview }) {
  const [days, setDays] = useState("7");
  const [whaleKind, setWhaleKind] = useState("gold");
  const [section, setSection] = useState("flows");
  const [profileUid, setProfileUid] = useState(null);

  const state = useLoad(
    query("workbench/finance/economy", {
      days,
      whaleKind,
    }),
  );

  // 通过单次覆盖路径直发 refresh=true，既能击穿 60 秒服务端缓存又不触发二次重复请求或误中止
  function handleForceRefresh() {
    state.reload(
      false,
      query("workbench/finance/economy", { days, whaleKind, refresh: "true" }),
    );
  }

  const canPlayers = allowed(identity, "players");
  const canRisk = allowed(identity, "ledger") || allowed(identity, "system");
  const stableRoomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;

  function openGameRisk() {
    if (!navigate) return;
    if (allowed(identity, "system")) {
      navigate("system", { tab: "risk", riskTab: "game" });
    } else if (allowed(identity, "ledger")) {
      navigate("ledger", { tab: "gameRisk" });
    }
  }

  return (
    <div className="op-stack">
      <Panel
        title="全服虚拟经济资产负债与产消监控"
        hint="汇总全服房卡、钱包/保险箱金币、筹码与商城积分存量（60 秒缓存），以及窗口内铸币增发、开桌消耗、抽水沉淀、系统庄损益与大户集中度。"
        action={
          <div className="op-inline">
            <Tabs label="产消窗口" items={WINDOWS} value={days} onChange={setDays} />
            {canRisk && navigate && (
              <Action onClick={openGameRisk}>
                牌局盈亏与洗分风控
              </Action>
            )}
            <a
              className="op-link"
              href={query("workbench/finance/economy.csv", { days, whaleKind, section })}
              download
            >
              导出当前视图（CSV）
            </a>
            <Action onClick={handleForceRefresh}>强制刷新存量</Action>
          </div>
        }
      >
        <Load state={state}>
          {(data) => {
            const stock = data.stock || {};
            const flows = data.flows || {};
            const alerts = data.alerts || [];
            const ledger = data.flowLedger || [];
            const whales = data.whales || [];
            const netPnl = Number(flows.netSystemHousePnl || 0);
            const netCard = Number(flows.netCardDelta || 0);

            return (
              <div className="op-stack">
                {alerts.length > 0 && (
                  <div className="op-stack" role="alert">
                    {alerts.map((al, i) => (
                      <div
                        key={i}
                        className={"feedback " + (al.severity === "high" ? "is-error" : "is-warn")}
                      >
                        <span>
                          <strong>{al.title}：</strong>
                          {al.detail}
                        </span>
                      </div>
                    ))}
                  </div>
                )}

                <SummaryStrip
                  label="全服虚拟货币存量"
                  items={[
                    {
                      key: "totalCards",
                      label: "全服流通房卡",
                      value: fmtNum(stock.totalCards),
                      hint: `玩家 ${fmtNum(stock.playerCards)} · 代理库存 ${fmtNum(stock.agentCards)}`,
                      tone: "info",
                    },
                    {
                      key: "totalGold",
                      label: "全服流通金币",
                      value: fmtNum(stock.totalGold),
                      hint: `钱包 ${fmtNum(stock.walletGold)} · 保险箱 ${fmtNum(stock.vaultGold)}`,
                      tone: "info",
                    },
                    {
                      key: "chips",
                      label: "全服筹码余额",
                      value: fmtNum(stock.tableChips),
                      hint: `分片活跃账户 ${fmtNum(stock.shardAccounts)} 个`,
                      tone: "muted",
                    },
                    {
                      key: "points",
                      label: "商城积分存量",
                      value: fmtNum(stock.mallPoints),
                      hint: `存量快照 ${data.stockCapturedAt || ""}`,
                      tone: "muted",
                    },
                  ]}
                />

                <SummaryStrip
                  label="窗口产消与系统损益"
                  items={[
                    {
                      key: "netCard",
                      label: `${WINDOWS[days]}房卡净变化`,
                      value: fmtSigned(netCard),
                      hint: `增发 ${fmtNum(flows.totalCardMinted)} · 开桌消耗 ${fmtNum(flows.roomCardBurned)}`,
                      tone: netCard > 0 ? "warn" : "good",
                    },
                    {
                      key: "housePnl",
                      label: `${WINDOWS[days]}系统庄净盈亏`,
                      value: fmtSigned(netPnl),
                      hint: `百人庄 ${fmtSigned(flows.hundredSystemPnl)} · 牛牛外围 ${fmtSigned(flows.douniuSideSystemPnl)}`,
                      tone: netPnl < 0 ? "bad" : "good",
                    },
                    {
                      key: "clubSink",
                      label: `${WINDOWS[days]}俱乐部抽水回收`,
                      value: fmtNum(flows.clubFeeSink),
                      hint: `金币增发 ${fmtNum(flows.totalGoldMinted)} · 买筹码费 ${fmtNum(Number(flows.totalGoldSunk || 0) - Number(flows.clubFeeSink || 0))}`,
                      tone: "good",
                    },
                    {
                      key: "concentration",
                      label: "Top 20 持仓集中度",
                      value: `${Number(data.top20ConcentrationPct || 0).toFixed(2)}%`,
                      hint: `${WHALE_KINDS[whaleKind]} · P2P 互转 ${fmtNum(flows.p2pTransferCount)} 笔`,
                      tone: Number(data.top20ConcentrationPct || 0) >= 50 ? "bad" : "info",
                    },
                  ]}
                />

                <Tabs
                  label="虚拟经济分析分区"
                  items={{ flows: "产消流水对照表", whales: "全服大户持仓 Top 20" }}
                  value={section}
                  onChange={setSection}
                />

                {section === "flows" ? (
                  <Table
                    title={`${WINDOWS[days]}虚拟经济产消平衡表（${data.fromDay} 至 ${data.toDay}）`}
                    rows={ledger}
                    columns={["category", "item", "direction", "currency", "amount", "note"]}
                    labels={{
                      category: "大类",
                      item: "科目",
                      direction: "方向",
                      currency: "币种",
                      amount: "窗口数额",
                      note: "明细说明",
                    }}
                    renderers={{
                      direction: (v) => {
                        const meta = DIRECTION_META[v] || DIRECTION_META.transfer;
                        return <Badge tone={meta.tone}>{meta.label}</Badge>;
                      },
                      amount: (v, r) => {
                        const n = Number(v || 0);
                        const cls =
                          r.direction === "house"
                            ? n < 0
                              ? "op-num-bad"
                              : "op-num-good"
                            : "";
                        return (
                          <strong className={cls} style={{ fontVariantNumeric: "tabular-nums" }}>
                            {r.direction === "house" ? fmtSigned(n) : fmtNum(n)}
                          </strong>
                        );
                      },
                    }}
                    empty="统计窗口内无虚拟经济产消记录。"
                  />
                ) : (
                  <div className="op-stack">
                    <Tabs
                      label="大户资产口径"
                      items={WHALE_KINDS}
                      value={whaleKind}
                      onChange={setWhaleKind}
                    />
                    <Table
                      title={`${WHALE_KINDS[whaleKind]}（已自动剔除机器人账号）`}
                      rows={whales.map((w, idx) => ({ rank: idx + 1, ...w }))}
                      columns={[
                        "rank",
                        "uid",
                        "nickName",
                        "state",
                        "agentId",
                        "amount",
                        "sharePct",
                        "walletGold",
                        "vaultGold",
                        "tableChips",
                        "cardCount",
                      ]}
                      labels={{
                        rank: "排名",
                        uid: "玩家 UID",
                        nickName: "昵称",
                        state: "状态",
                        agentId: "代理 ID",
                        amount: "当前口径余额",
                        sharePct: "占全服(%)",
                        walletGold: "钱包金币",
                        vaultGold: "保险箱",
                        tableChips: "筹码",
                        cardCount: "房卡",
                      }}
                      renderers={{
                        uid: (v) =>
                          v && canPlayers ? (
                            <Action onClick={() => setProfileUid(String(v))}>{v}</Action>
                          ) : (
                            v
                          ),
                        state: (v) =>
                          String(v) === "0" ? (
                            <Badge tone="bad">已封禁</Badge>
                          ) : (
                            <Badge tone="good">正常</Badge>
                          ),
                        agentId: (v) => (Number(v) > 0 ? `#${v}` : "自然注册"),
                        amount: (v) => <strong>{fmtNum(v)}</strong>,
                        sharePct: (v) => (
                          <Badge tone={Number(v) >= 15 ? "bad" : Number(v) >= 5 ? "warn" : "info"}>
                            {Number(v || 0).toFixed(2)}%
                          </Badge>
                        ),
                        walletGold: (v) => fmtNum(v),
                        vaultGold: (v) => fmtNum(v),
                        tableChips: (v) => fmtNum(v),
                        cardCount: (v) => fmtNum(v),
                      }}
                      empty="当前口径无大户持仓数据。"
                    />
                  </div>
                )}
              </div>
            );
          }}
        </Load>
      </Panel>

      {profileUid && canPlayers && (
        <Dialog wide title={"玩家服务档案 · UID " + profileUid} onClose={() => setProfileUid(null)}>
          <PlayerProfile
            uid={profileUid}
            identity={identity}
            RoomLookup={stableRoomLookup}
            Tickets={Tickets}
            ClubOverview={ClubOverview}
            navigate={navigate}
          />
        </Dialog>
      )}
    </div>
  );
}

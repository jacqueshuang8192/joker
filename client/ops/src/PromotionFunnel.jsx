import React, { useState } from "react";
import { query } from "./api";
import { Action, Badge, CopyButton, Field, Load, Pager, Panel, SummaryStrip, Table, useLoad } from "./ui";
import { allowed, Dialog, Tabs } from "./controls";
import { articleUrl } from "./ArticleChannels";
import { PlayerProfile } from "./PlayerProfile";

const WINDOWS = { "7": "近 7 天", "14": "近 14 天", "30": "近 30 天", "90": "近 90 天" };
const SUB_TABS = {
  promoters: "推广员裂变排行",
  channels: "文章渠道流量总览",
};

function fmtNum(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return Number(v).toLocaleString("zh-CN");
}

function fmtPct(v) {
  if (v == null || Number.isNaN(Number(v))) return "—";
  return `${Number(v).toFixed(1)}%`;
}

/** 推广裂变与文章渠道归因漏斗（support 仅展示激活/参玩/防刷与渠道流量，绝不展示付费与 GMV）。 */
export default function PromotionFunnel({
  identity,
  navigate,
  RoomLookup,
  Tickets,
  ClubOverview,
}) {
  const canRevenue = allowed(identity, "orders") || allowed(identity, "ledger");
  const canPlayers = allowed(identity, "players");
  const stableRoomLookup = allowed(identity, "rooms") ? RoomLookup : undefined;

  const [days, setDays] = useState("30");
  const [section, setSection] = useState("promoters");
  const [sort, setSort] = useState("invites");
  const [draftKey, setDraftKey] = useState("");
  const [keyFilter, setKeyFilter] = useState("");
  const [drillPromoter, setDrillPromoter] = useState(null);
  const [drillPage, setDrillPage] = useState(0);
  const [profileUid, setProfileUid] = useState(null);

  const effectiveSort = !canRevenue && sort === "paidGmv" ? "invites" : sort;
  const params = {
    days,
    sort: effectiveSort,
    key: keyFilter || undefined,
  };
  const state = useLoad(query("workbench/promotion/funnel", params));
  const inviteeState = useLoad(
    drillPromoter
      ? query(`workbench/promotion/promoters/${drillPromoter.promoterId}/invitees`, { page: drillPage })
      : null,
  );

  function forceRefresh() {
    state.reload(false, query("workbench/promotion/funnel", { ...params, refresh: "true" }));
  }

  return (
    <div className="op-stack">
      <Panel
        title="推广裂变转化漏斗与文章渠道归因"
        hint="追踪受邀绑定 → 有效激活 → 进桌参玩转化链路，自动标注低参玩/高封禁/同IP 异常刷量推广员，并汇总全站推广文章外链访问表现。"
        action={
          <div className="op-inline">
            <Tabs label="归因窗口" items={WINDOWS} value={days} onChange={setDays} />
            <a
              className="op-link"
              href={query("workbench/promotion/funnel.csv", {
                days,
                section,
                sort: effectiveSort,
                key: keyFilter || undefined,
              })}
              download
            >
              导出当前分区（CSV）
            </a>
            <Action onClick={forceRefresh}>刷新数据</Action>
          </div>
        }
      >
        <Load state={state}>
          {(data) => {
            const sum = data.summary || {};
            const promoters = data.promoters || [];
            const chSum = data.channelSummary || {};
            const articleChannels = data.articleChannels || [];
            const showRev = Boolean(data.canViewRevenue);

            const kpiItems = [
              {
                key: "bindings",
                label: `${WINDOWS[days]}新增绑定`,
                value: fmtNum(sum.totalBindings),
                hint: `活跃推广员 ${fmtNum(sum.activePromoters)} 人 · 奖卡 ${fmtNum(sum.rewardCardsIssued)} 张`,
                tone: "info",
              },
              {
                key: "activated",
                label: "绑定后有效激活",
                value: fmtNum(sum.activatedInvitees),
                hint: `激活率 ${fmtPct(sum.activationRatePct)}`,
                tone: Number(sum.activationRatePct) >= 40 ? "good" : "warn",
              },
              {
                key: "played",
                label: "开局参玩转化",
                value: fmtNum(sum.playedInvitees),
                hint: `参玩率 ${fmtPct(sum.playRatePct)} · 入俱乐部 ${fmtNum(sum.clubJoinedInvitees)} 人`,
                tone: Number(sum.playRatePct) >= 25 ? "good" : "warn",
              },
              showRev
                ? {
                    key: "paid",
                    label: "付费归因 GMV",
                    value: `¥${sum.paidGmvYuan || "0.00"}`,
                    hint: `付费 ${fmtNum(sum.paidInvitees)} 人 (${fmtPct(sum.payConversionPct)}) · ARPU ¥${sum.arpuYuan || "0.00"}`,
                    tone: "good",
                  }
                : {
                    key: "farming",
                    label: "防刷风控与文章曝光",
                    value: `${fmtNum(sum.farmingSuspects)} 疑似异常`,
                    hint: `文章渠道总访问 ${fmtNum(sum.totalChannelVisits)} 次`,
                    tone: Number(sum.farmingSuspects) > 0 ? "bad" : "good",
                  },
            ];

            return (
              <div className="op-stack">
                {sum.truncated && (
                  <div className="feedback is-warn" role="status">
                    <span>窗口内绑定记录较多，已按主键倒序保护性统计最近 20,000 条绑定记录。</span>
                  </div>
                )}

                <SummaryStrip label="推广转化漏斗" items={kpiItems} />

                <div className="op-subbar">
                  <Tabs label="推广分析视图" items={SUB_TABS} value={section} onChange={setSection} />
                  {section === "promoters" && (
                    <div className="op-inline">
                      <Field label="排行排序">
                        <select value={effectiveSort} onChange={(e) => setSort(e.target.value)}>
                          <option value="invites">按新增邀请人数</option>
                          <option value="activated">按有效激活人数</option>
                          <option value="played">按参玩转化人数</option>
                          {showRev && <option value="paidGmv">按归因 GMV</option>}
                        </select>
                      </Field>
                      <Field label="筛选推广员">
                        <input
                          type="search"
                          maxLength={64}
                          value={draftKey}
                          placeholder="推广员 UID 或昵称"
                          onChange={(e) => {
                            const v = e.target.value;
                            setDraftKey(v);
                            if (!v) setKeyFilter("");
                          }}
                          onKeyDown={(e) => {
                            if (e.key === "Enter") {
                              e.preventDefault();
                              setKeyFilter(draftKey.trim());
                            }
                          }}
                          onBlur={() => setKeyFilter(draftKey.trim())}
                        />
                      </Field>
                    </div>
                  )}
                </div>

                {section === "promoters" ? (
                  <Table
                    title={`推广员裂变效果榜 Top 50（${data.fromDay} 至 ${data.toDay}）`}
                    rows={promoters}
                    rowKey="promoterId"
                    columns={[
                      "promoterId",
                      "promoterName",
                      "invitees",
                      "activatedCount",
                      "playedCount",
                      "rewardCards",
                      ...(showRev ? ["paidInvitees", "paidGmvYuan"] : []),
                      "riskReason",
                    ]}
                    labels={{
                      promoterId: "推广员 UID",
                      promoterName: "昵称",
                      invitees: "新增邀请",
                      activatedCount: "有效激活",
                      playedCount: "开局参玩",
                      rewardCards: "奖励房卡",
                      paidInvitees: "付费转化",
                      paidGmvYuan: "归因 GMV",
                      riskReason: "防刷评估",
                    }}
                    renderers={{
                      promoterId: (v) =>
                        canPlayers && Number(v) > 0 ? (
                          <Action onClick={() => setProfileUid(String(v))}>{v}</Action>
                        ) : (
                          <strong>{v}</strong>
                        ),
                      invitees: (v) => <strong>{fmtNum(v)}</strong>,
                      activatedCount: (v, r) => `${fmtNum(v)} (${fmtPct(r.activationRatePct)})`,
                      playedCount: (v, r) => `${fmtNum(v)} (${fmtPct(r.playRatePct)})`,
                      rewardCards: (v) => fmtNum(v),
                      paidInvitees: (v, r) => `${fmtNum(v)} (${fmtPct(r.payConversionPct)})`,
                      paidGmvYuan: (v, r) => (
                        <span>
                          <strong>¥{v || "0.00"}</strong>{" "}
                          <small className="op-note">ARPU ¥{r.arpuYuan || "0.00"}</small>
                        </span>
                      ),
                      riskReason: (v, r) =>
                        r.suspectedFarming ? (
                          <Badge tone="bad">{v}</Badge>
                        ) : (
                          <Badge tone="good">正常</Badge>
                        ),
                    }}
                    action={(r) => (
                      <Action
                        onClick={() => {
                          setDrillPromoter(r);
                          setDrillPage(0);
                        }}
                      >
                        受邀明细
                      </Action>
                    )}
                    empty="当前窗口内暂无推广裂变绑定记录。"
                  />
                ) : (
                  <div className="op-stack">
                    <SummaryStrip
                      label="文章分享渠道流量汇总"
                      items={[
                        { key: "links", label: "推广外链总数", value: fmtNum(chSum.totalLinks), tone: "info" },
                        { key: "visits", label: "累计访问总量", value: fmtNum(chSum.totalVisits), tone: "good" },
                        { key: "active7d", label: "近 7 日活跃外链", value: fmtNum(chSum.active7dLinks), tone: "info" },
                        { key: "zero", label: "零访问沉睡链接", value: fmtNum(chSum.zeroVisitLinks), tone: "muted" },
                      ]}
                    />

                    {(chSum.rollup || []).length > 0 && (
                      <Table
                        title="跨文章渠道聚合排行"
                        rows={chSum.rollup}
                        rowKey="channel"
                        columns={["channel", "linkCount", "totalVisits"]}
                        labels={{ channel: "渠道标识", linkCount: "关联链接数", totalVisits: "总访问量" }}
                      />
                    )}

                    <Table
                      title="推广文章外链访问明细"
                      rows={articleChannels}
                      rowKey="token"
                      columns={["articleId", "articleTitle", "published", "channel", "visits", "lastVisitedAt"]}
                      labels={{
                        articleId: "文章ID",
                        articleTitle: "文章标题",
                        published: "状态",
                        channel: "渠道标识",
                        visits: "累计访问",
                        lastVisitedAt: "最近访问",
                      }}
                      renderers={{
                        published: (v) =>
                          v ? <Badge tone="good">已发布</Badge> : <Badge tone="muted">草稿</Badge>,
                        visits: (v) => <strong>{fmtNum(v)}</strong>,
                      }}
                      action={(r) => (
                        <CopyButton
                          compact
                          text={articleUrl(r.articleId, r.token)}
                          label="复制渠道链接"
                        />
                      )}
                      empty="暂未配置推广文章分享渠道。"
                    />
                  </div>
                )}
              </div>
            );
          }}
        </Load>
      </Panel>

      {drillPromoter && (
        <Dialog
          wide
          title={`推广员名下受邀玩家 · UID ${drillPromoter.promoterId} ${drillPromoter.promoterName || ""}`}
          note="按推广绑定主键倒序分页展示（命中 idx_yaoqing_promoter）。"
          onClose={() => setDrillPromoter(null)}
        >
          <Load state={inviteeState}>
            {(d) => {
              const rows = d.rows || [];
              const showRev = Boolean(d.canViewRevenue);
              return (
                <div className="op-stack">
                  <Table
                    title="受邀玩家明细"
                    rows={rows}
                    rowKey="id"
                    columns={[
                      "uid",
                      "nickName",
                      "state",
                      "boundAt",
                      "activated",
                      "played",
                      "rewardCards",
                      ...(showRev ? ["paid90dYuan"] : []),
                    ]}
                    labels={{
                      uid: "受邀 UID",
                      nickName: "昵称",
                      state: "账号状态",
                      boundAt: "绑定时间",
                      activated: "已激活",
                      played: "已参玩",
                      rewardCards: "奖励房卡",
                      paid90dYuan: "近90日实付",
                    }}
                    renderers={{
                      uid: (v) =>
                        canPlayers ? (
                          <Action onClick={() => setProfileUid(String(v))}>{v}</Action>
                        ) : (
                          v
                        ),
                      state: (v) =>
                        String(v) === "0" ? <Badge tone="bad">已封禁</Badge> : <Badge tone="good">正常</Badge>,
                      activated: (v) => (v ? <Badge tone="good">是</Badge> : <Badge tone="muted">否</Badge>),
                      played: (v) => (v ? <Badge tone="good">已参玩</Badge> : <Badge tone="muted">未开局</Badge>),
                      paid90dYuan: (v) => `¥${v || "0.00"}`,
                    }}
                    empty="该推广员暂无受邀绑定明细。"
                  />
                  <Pager page={drillPage} count={rows.length} more={Boolean(d.hasMore)} change={setDrillPage} />
                </div>
              );
            }}
          </Load>
        </Dialog>
      )}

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

import React from "react";
import { Players, Clubs, Tickets, RoomLookup } from "./ServiceDesk";
import { Orders, Issue, Agents, Promotion, Ledger } from "./Commerce";
import { Access, Settings } from "./Administration";
import Content from "./Content";
import { Fulfillment } from "./RewardOperations";
import AuditHistory from "./AuditHistory";
import { CardReviews } from "./CardReviews";
import GameCatalog from "./GameCatalog";
import GameActivity from "./GameActivity";
import Maintenance from "./Maintenance";
import { SelectView, Report } from "./controls";
import "./business.css";

export { PublicArticle } from "./Content";

export default function Business({ page, identity, navigate, routeState }) {
  const props = { identity, navigate };
  switch (page) {
    case "players":
      return <Players {...props} />;
    case "rooms":
      return (
        <SelectView items={{ search: "牌桌查询", games: "游戏目录", daily: "经营日报" }}>
          {(kind) =>
            kind === "search" ? (
              <RoomLookup />
            ) : kind === "daily" ? (
              <GameActivity RoomLookup={RoomLookup} />
            ) : (
              <GameCatalog />
            )
          }
        </SelectView>
      );
    case "clubs":
      return <Clubs identity={identity} />;
    case "tickets":
      return <Tickets {...props} initialTab={routeState?.tab} />;
    case "agents":
      return <Agents />;
    case "promotion":
      return <Promotion {...props} />;
    case "orders":
      return <Orders {...props} />;
    case "ledger":
      return <Ledger {...props} />;
    case "issueReview":
      return <CardReviews />;
    case "issue":
      return <Issue {...props} />;
    case "content":
      return <Content {...props} />;
    case "fulfill":
      return <Fulfillment {...props} />;
    case "settings":
      return <Settings />;
    case "access":
      return <Access />;
    case "audit":
      return <AuditHistory identity={identity} />;
    case "system":
      return (
        <SelectView items={{ maintenance: "数据库维护", tests: "测试名单" }}>
          {(kind) =>
            kind === "maintenance" ? (
              <Maintenance {...props} />
            ) : (
              <Report
                kind="tests"
                title="测试名单"
                placeholder="玩家 UID 或场次"
              />
            )
          }
        </SelectView>
      );
    default:
      return null;
  }
}

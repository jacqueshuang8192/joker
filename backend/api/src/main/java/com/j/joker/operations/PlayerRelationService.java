package com.j.joker.operations;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.mapper.PlayerRelationMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 玩家单点跨账号关联图谱与同伙穿透分析服务（纯零新表）。
 * 严格按岗位权限分五层裁剪（IP小号 / 牌局同桌 / 俱乐部层级 / 邀请血缘 / ledger 专属资金往来），
 * support 岗位绝对不查询 t_gift_room_card / joker_chip_purchase，亦不返回任何资金字段。
 */
@Component
class PlayerRelationService {
    static final long SYSTEM_BANKER_UID = 999_999_999L;

    private final PlayerRelationMapper mapper;
    private final ObjectMapper json;

    PlayerRelationService(PlayerRelationMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    private static final class PeerAcc {
        final long uid;
        boolean sameIp;
        String sharedIp = "";
        int friendTables;
        int hundredRounds;
        int sameAreaOrders;
        int oppAreaOrders;
        int douniuTables;
        final LinkedHashSet<String> clubRelations = new LinkedHashSet<>();
        String inviteRelation = ""; // upline / downline / both
        // 仅 canLedger=true 时填充（区分 type=1 金币 与 type=0 房卡，避免不同资产混加）
        int giftOutCount;
        long giftOutGold;
        long giftOutCards;
        int giftInCount;
        long giftInGold;
        long giftInCards;
        int rebateOrders;
        long rebateGold;

        PeerAcc(long uid) {
            this.uid = uid;
        }
    }

    /** 透明可解释的综合关联风险分（0–100），供人工复核与图谱排序。 */
    static int computeRelationScore(boolean sameIp, int friendTables, int hundredRounds, int douniuTables,
                                    boolean sharedClub, boolean inviteLink,
                                    int giftTxCount, boolean bidirectionalGift, int rebateOrders) {
        int score = 0;
        if (sameIp) score += 38;
        int coTables = friendTables + douniuTables;
        if (coTables >= 1) score += Math.min(24, 6 + coTables * 3);
        if (hundredRounds >= 2) score += Math.min(20, 4 + hundredRounds * 2);
        if (sharedClub) score += 14;
        if (inviteLink) score += 16;
        if (giftTxCount >= 1) score += Math.min(28, 8 + giftTxCount * 4);
        if (bidirectionalGift) score += 16;
        if (rebateOrders >= 1) score += Math.min(18, 6 + rebateOrders * 3);
        return Math.min(100, score);
    }

    static String riskLevel(int score, boolean sameIp, boolean bidirectionalGift) {
        if (score >= 60 || (sameIp && bidirectionalGift)) return "high";
        if (score >= 30) return "medium";
        return "low";
    }

    Map<String, Object> explore(long uid, Set<String> perms) {
        if (uid <= 0L) {
            throw new ResponseStatusException(BAD_REQUEST, "玩家 UID 必须为正整数");
        }
        Map<String, Object> anchorRow = mapper.findAnchor(uid);
        if (anchorRow == null || anchorRow.isEmpty()) {
            throw new ResponseStatusException(NOT_FOUND, "找不到玩家 UID " + uid);
        }

        boolean canIpAlts = perms.contains("players") || perms.contains("system");
        boolean canRooms = perms.contains("rooms");
        boolean canClubs = perms.contains("clubs");
        boolean canInvites = perms.contains("players") || perms.contains("promotion");
        boolean canLedger = perms.contains("ledger");

        Map<Long, PeerAcc> peersByUid = new LinkedHashMap<>();
        String anchorLastIp = Objects.toString(anchorRow.get("last_ip"), "").strip();
        String anchorRegIp = Objects.toString(anchorRow.get("register_ip"), "").strip();

        // Layer 1: 同 IP 小号
        if (canIpAlts) {
            LinkedHashSet<String> targetIps = new LinkedHashSet<>();
            if (isValidClusterIp(anchorLastIp)) targetIps.add(anchorLastIp);
            if (isValidClusterIp(anchorRegIp)) targetIps.add(anchorRegIp);
            if (!targetIps.isEmpty()) {
                for (var r : safeList(mapper.findSameIpAlts(uid, new ArrayList<>(targetIps)))) {
                    long puid = asLong(r.get("uid"));
                    if (!validPeer(puid, uid)) continue;
                    PeerAcc acc = peersByUid.computeIfAbsent(puid, PeerAcc::new);
                    acc.sameIp = true;
                    String pLast = Objects.toString(r.get("last_ip"), "").strip();
                    String pReg = Objects.toString(r.get("register_ip"), "").strip();
                    if (targetIps.contains(pLast)) acc.sharedIp = pLast;
                    else if (targetIps.contains(pReg)) acc.sharedIp = pReg;
                    else acc.sharedIp = targetIps.iterator().next();
                }
            }
        }

        // Layer 2: 牌局同桌（好友房 + 百人行为共现 + 斗牛 302）
        if (canRooms) {
            List<Long> codes = safeList(mapper.listRecentFriendCodes(uid));
            if (!codes.isEmpty()) {
                for (var r : safeList(mapper.findFriendCoPeers(uid, codes))) {
                    long puid = asLong(r.get("peer_uid"));
                    if (!validPeer(puid, uid)) continue;
                    peersByUid.computeIfAbsent(puid, PeerAcc::new).friendTables += (int) asLong(r.get("shared_tables"));
                }
            }
            List<String> roundIds = safeList(mapper.listRecentHundredRoundIds(uid));
            if (!roundIds.isEmpty()) {
                for (var r : safeList(mapper.findHundredCoPeers(uid, roundIds))) {
                    long puid = asLong(r.get("peer_uid"));
                    if (!validPeer(puid, uid)) continue;
                    PeerAcc acc = peersByUid.computeIfAbsent(puid, PeerAcc::new);
                    acc.hundredRounds += (int) asLong(r.get("shared_rounds"));
                    acc.sameAreaOrders += (int) asLong(r.get("same_area_orders"));
                    acc.oppAreaOrders += (int) asLong(r.get("opp_area_orders"));
                }
            }
            if (uid <= Integer.MAX_VALUE) {
                int shard = Math.floorMod(uid, 10);
                List<Long> actIds = safeList(mapper.listRecentDouniuActivityIds(shard, uid));
                if (!actIds.isEmpty()) {
                    for (var r : safeList(mapper.listFreeGameResults(actIds))) {
                        String content = Objects.toString(r.get("content"), "");
                        if (content.isBlank()) continue;
                        Set<Long> roundPeers = extractResultUids(content);
                        for (long puid : roundPeers) {
                            if (!validPeer(puid, uid)) continue;
                            peersByUid.computeIfAbsent(puid, PeerAcc::new).douniuTables++;
                        }
                    }
                }
            }
        }

        // Layer 3: 俱乐部上下级/会长关系
        if (canClubs) {
            List<Map<String, Object>> clubs = safeList(mapper.listPlayerClubs(uid));
            List<Integer> groupIds = new ArrayList<>();
            Map<Integer, String> clubNameById = new HashMap<>();
            for (var c : clubs) {
                int gid = (int) asLong(c.get("group_id"));
                if (gid <= 0) continue;
                groupIds.add(gid);
                String gname = Objects.toString(c.get("group_name"), "");
                clubNameById.put(gid, gname.isEmpty() ? ("俱乐部#" + gid) : gname);
                long up = asLong(c.get("up_player_id"));
                long owner = asLong(c.get("owner_uid"));
                if (validPeer(up, uid)) {
                    peersByUid.computeIfAbsent(up, PeerAcc::new).clubRelations.add(clubNameById.get(gid) + "·上级");
                }
                if (validPeer(owner, uid)) {
                    peersByUid.computeIfAbsent(owner, PeerAcc::new).clubRelations.add(clubNameById.get(gid) + "·会长");
                }
            }
            if (!groupIds.isEmpty()) {
                for (var d : safeList(mapper.listClubDownlines(uid, groupIds))) {
                    long puid = asLong(d.get("peer_uid"));
                    int gid = (int) asLong(d.get("group_id"));
                    if (!validPeer(puid, uid)) continue;
                    peersByUid.computeIfAbsent(puid, PeerAcc::new)
                            .clubRelations.add(clubNameById.getOrDefault(gid, "俱乐部#" + gid) + "·直属下级");
                }
            }
        }

        // Layer 4: 推广邀请血缘
        if (canInvites) {
            for (var r : safeList(mapper.listInviteUpline(uid))) {
                long puid = asLong(r.get("peer_uid"));
                if (!validPeer(puid, uid)) continue;
                peersByUid.computeIfAbsent(puid, PeerAcc::new).inviteRelation = "upline";
            }
            for (var r : safeList(mapper.listInviteDownlines(uid))) {
                long puid = asLong(r.get("peer_uid"));
                if (!validPeer(puid, uid)) continue;
                PeerAcc acc = peersByUid.computeIfAbsent(puid, PeerAcc::new);
                acc.inviteRelation = "upline".equals(acc.inviteRelation) ? "both" : "downline";
            }
        }

        // Layer 5: 资金互赠与房主返利边（严格仅 ledger 权限执行，support 永不触碰）
        if (canLedger) {
            for (var r : safeList(mapper.listGiftOut(uid))) {
                long puid = asLong(r.get("peer_uid"));
                if (!validPeer(puid, uid)) continue;
                PeerAcc acc = peersByUid.computeIfAbsent(puid, PeerAcc::new);
                acc.giftOutCount++;
                long qty = asLong(r.get("roomcard_num"));
                if (asLong(r.get("type")) == 1L) acc.giftOutGold += qty;
                else acc.giftOutCards += qty;
            }
            for (var r : safeList(mapper.listGiftIn(uid))) {
                long puid = asLong(r.get("peer_uid"));
                if (!validPeer(puid, uid)) continue;
                PeerAcc acc = peersByUid.computeIfAbsent(puid, PeerAcc::new);
                acc.giftInCount++;
                long qty = asLong(r.get("roomcard_num"));
                if (asLong(r.get("type")) == 1L) acc.giftInGold += qty;
                else acc.giftInCards += qty;
            }
            for (var r : safeList(mapper.listRebatePaidByBuyer(uid))) {
                long puid = asLong(r.get("peer_uid"));
                if (!validPeer(puid, uid)) continue;
                PeerAcc acc = peersByUid.computeIfAbsent(puid, PeerAcc::new);
                acc.rebateOrders += (int) asLong(r.get("rebate_orders"));
                acc.rebateGold += asLong(r.get("rebate_gold"));
            }
            for (var r : safeList(mapper.listRebateReceivedByOwner(uid))) {
                long puid = asLong(r.get("peer_uid"));
                if (!validPeer(puid, uid)) continue;
                PeerAcc acc = peersByUid.computeIfAbsent(puid, PeerAcc::new);
                acc.rebateOrders += (int) asLong(r.get("rebate_orders"));
                acc.rebateGold += asLong(r.get("rebate_gold"));
            }
        }

        // 评分排序，保留 Top 100 关联账号后再做 PK 档案补全
        record ScoredPeer(PeerAcc acc, int score, String risk, boolean bidirectionalGift) {}
        List<ScoredPeer> scored = new ArrayList<>(peersByUid.size());
        for (var acc : peersByUid.values()) {
            boolean bidir = canLedger && acc.giftOutCount > 0 && acc.giftInCount > 0;
            int giftCnt = canLedger ? (acc.giftOutCount + acc.giftInCount) : 0;
            int rebCnt = canLedger ? acc.rebateOrders : 0;
            int sc = computeRelationScore(
                    acc.sameIp, acc.friendTables, acc.hundredRounds, acc.douniuTables,
                    !acc.clubRelations.isEmpty(), !acc.inviteRelation.isEmpty(),
                    giftCnt, bidir, rebCnt);
            scored.add(new ScoredPeer(acc, sc, riskLevel(sc, acc.sameIp, bidir), bidir));
        }
        scored.sort(Comparator.comparingInt(ScoredPeer::score).reversed()
                .thenComparingLong(sp -> sp.acc().uid));
        if (scored.size() > 100) scored = scored.subList(0, 100);

        Map<Long, Map<String, Object>> profileByUid = new HashMap<>();
        if (!scored.isEmpty()) {
            List<Long> peerIds = scored.stream().map(sp -> sp.acc().uid).toList();
            for (var p : safeList(mapper.lookupPeerProfiles(peerIds))) {
                profileByUid.put(asLong(p.get("uid")), p);
            }
        }

        int highRiskCount = 0, sameIpCount = 0, coTableCount = 0, clubCount = 0, inviteCount = 0;
        int giftPeerCount = 0, rebatePeerCount = 0;

        List<Map<String, Object>> peerRows = new ArrayList<>(scored.size());
        List<Map<String, Object>> graphNodes = new ArrayList<>();
        List<Map<String, Object>> graphEdges = new ArrayList<>();

        Map<String, Object> anchorOut = new LinkedHashMap<>();
        anchorOut.put("uid", uid);
        anchorOut.put("nickName", Objects.toString(anchorRow.get("nick_name"), ""));
        anchorOut.put("state", Objects.toString(anchorRow.get("state"), "1"));
        anchorOut.put("agentId", asLong(anchorRow.get("agent_id")));
        anchorOut.put("lastLogin", Objects.toString(anchorRow.get("last_login"), "").replace('T', ' '));
        if (canIpAlts) {
            anchorOut.put("lastIp", anchorLastIp);
            anchorOut.put("registerIp", anchorRegIp);
        }

        Map<String, Object> anchorNode = new LinkedHashMap<>();
        anchorNode.put("uid", uid);
        anchorNode.put("nickName", anchorOut.get("nickName"));
        anchorNode.put("state", anchorOut.get("state"));
        anchorNode.put("isAnchor", true);
        anchorNode.put("score", 100);
        anchorNode.put("risk", "anchor");
        graphNodes.add(anchorNode);

        for (int idx = 0; idx < scored.size(); idx++) {
            var sp = scored.get(idx);
            var acc = sp.acc();
            var prof = profileByUid.get(acc.uid);

            if ("high".equals(sp.risk())) highRiskCount++;
            if (acc.sameIp) sameIpCount++;
            if (acc.friendTables > 0 || acc.hundredRounds > 0 || acc.douniuTables > 0) coTableCount++;
            if (!acc.clubRelations.isEmpty()) clubCount++;
            if (!acc.inviteRelation.isEmpty()) inviteCount++;
            if (canLedger && (acc.giftOutCount > 0 || acc.giftInCount > 0)) giftPeerCount++;
            if (canLedger && acc.rebateOrders > 0) rebatePeerCount++;

            List<String> tags = new ArrayList<>();
            List<String> layers = new ArrayList<>();
            if (acc.sameIp) { tags.add("同IP(" + acc.sharedIp + ")"); layers.add("ip"); }
            if (acc.friendTables > 0) { tags.add("好友同桌 " + acc.friendTables + "次"); layers.add("room"); }
            if (acc.douniuTables > 0) { tags.add("斗牛同桌 " + acc.douniuTables + "次"); layers.add("room"); }
            if (acc.hundredRounds > 0) {
                tags.add("百人同局 " + acc.hundredRounds + "局"
                        + (acc.oppAreaOrders > 0 ? "(对押" + acc.oppAreaOrders + ")" : ""));
                layers.add("room");
            }
            if (!acc.clubRelations.isEmpty()) {
                tags.add(String.join(" / ", acc.clubRelations));
                layers.add("club");
            }
            if (!acc.inviteRelation.isEmpty()) {
                tags.add("upline".equals(acc.inviteRelation) ? "邀请上级"
                        : ("downline".equals(acc.inviteRelation) ? "受邀下级" : "双向邀请"));
                layers.add("invite");
            }
            if (canLedger) {
                if (acc.giftOutCount > 0 || acc.giftInCount > 0) {
                    tags.add((sp.bidirectionalGift() ? "双向互赠 " : "转赠 ")
                            + (acc.giftOutCount + acc.giftInCount) + "笔");
                    layers.add("ledger");
                }
                if (acc.rebateOrders > 0) {
                    tags.add("买码返利 " + acc.rebateOrders + "单");
                    layers.add("ledger");
                }
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("uid", acc.uid);
            row.put("nickName", prof == null ? "" : Objects.toString(prof.get("nick_name"), ""));
            row.put("state", prof == null ? "1" : Objects.toString(prof.get("state"), "1"));
            row.put("agentId", prof == null ? 0L : asLong(prof.get("agent_id")));
            row.put("score", sp.score());
            row.put("risk", sp.risk());
            row.put("tags", tags);
            row.put("layers", new ArrayList<>(new LinkedHashSet<>(layers)));
            row.put("sameIp", acc.sameIp);
            if (canIpAlts) {
                row.put("sharedIp", acc.sharedIp);
                row.put("lastIp", prof == null ? "" : Objects.toString(prof.get("last_ip"), ""));
            }
            if (canRooms) {
                row.put("friendTables", acc.friendTables);
                row.put("douniuTables", acc.douniuTables);
                row.put("hundredRounds", acc.hundredRounds);
                row.put("sameAreaOrders", acc.sameAreaOrders);
                row.put("oppAreaOrders", acc.oppAreaOrders);
            }
            if (canClubs) {
                row.put("clubRelations", new ArrayList<>(acc.clubRelations));
            }
            if (canInvites) {
                row.put("inviteRelation", acc.inviteRelation);
            }
            if (canLedger) {
                row.put("giftOutCount", acc.giftOutCount);
                row.put("giftOutGold", acc.giftOutGold);
                row.put("giftOutCards", acc.giftOutCards);
                row.put("giftOutAmount", acc.giftOutGold);
                row.put("giftInCount", acc.giftInCount);
                row.put("giftInGold", acc.giftInGold);
                row.put("giftInCards", acc.giftInCards);
                row.put("giftInAmount", acc.giftInGold);
                row.put("bidirectionalGift", sp.bidirectionalGift());
                row.put("rebateOrders", acc.rebateOrders);
                row.put("rebateGold", acc.rebateGold);
            }
            peerRows.add(row);

            if (idx < 24) {
                Map<String, Object> node = new LinkedHashMap<>();
                node.put("uid", acc.uid);
                node.put("nickName", row.get("nickName"));
                node.put("state", row.get("state"));
                node.put("isAnchor", false);
                node.put("score", sp.score());
                node.put("risk", sp.risk());
                node.put("primaryLayer", layers.isEmpty() ? "room" : layers.getFirst());
                node.put("tags", tags);
                graphNodes.add(node);

                Map<String, Object> edge = new LinkedHashMap<>();
                edge.put("source", uid);
                edge.put("target", acc.uid);
                edge.put("score", sp.score());
                edge.put("risk", sp.risk());
                edge.put("primaryLayer", layers.isEmpty() ? "room" : layers.getFirst());
                edge.put("label", tags.isEmpty() ? "" : tags.getFirst());
                graphEdges.add(edge);
            }
        }

        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("canIpAlts", canIpAlts);
        capabilities.put("canRooms", canRooms);
        capabilities.put("canClubs", canClubs);
        capabilities.put("canInvites", canInvites);
        capabilities.put("canLedger", canLedger);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalPeers", peerRows.size());
        summary.put("highRiskPeers", highRiskCount);
        summary.put("sameIpAlts", sameIpCount);
        summary.put("coTablePeers", coTableCount);
        summary.put("clubPeers", clubCount);
        summary.put("invitePeers", inviteCount);
        if (canLedger) {
            summary.put("giftPeers", giftPeerCount);
            summary.put("rebatePeers", rebatePeerCount);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("anchor", anchorOut);
        out.put("capabilities", capabilities);
        out.put("summary", summary);
        out.put("nodes", graphNodes);
        out.put("edges", graphEdges);
        out.put("peers", peerRows);
        return out;
    }

    @SuppressWarnings("unchecked")
    void writeCsv(OutputStream out, Map<String, Object> data, boolean canLedger) throws IOException {
        Map<String, Object> anchor = (Map<String, Object>) data.getOrDefault("anchor", Map.of());
        long anchorUid = asLong(anchor.get("uid"));
        List<Map<String, Object>> peers = (List<Map<String, Object>>) data.getOrDefault("peers", List.of());
        if (canLedger) {
            CsvExport.writeRow(out, "锚点UID", "关联UID", "关联昵称", "账号状态", "关联风险分", "风险等级",
                    "证据标签", "好友同桌", "斗牛同桌", "百人同局", "转出笔数", "转出金币", "转出房卡", "转入笔数", "转入金币", "转入房卡", "双向互赠", "返利单数", "返利金币");
            for (var p : peers) {
                CsvExport.writeRow(out,
                        anchorUid, p.get("uid"), p.get("nickName"),
                        "0".equals(Objects.toString(p.get("state"), "1")) ? "已封禁" : "正常",
                        p.get("score"), p.get("risk"),
                        String.join("；", (List<String>) p.getOrDefault("tags", List.of())),
                        p.get("friendTables"), p.get("douniuTables"), p.get("hundredRounds"),
                        p.get("giftOutCount"), p.get("giftOutGold"), p.get("giftOutCards"),
                        p.get("giftInCount"), p.get("giftInGold"), p.get("giftInCards"),
                        Boolean.TRUE.equals(p.get("bidirectionalGift")) ? "是" : "否",
                        p.get("rebateOrders"), p.get("rebateGold"));
            }
        } else {
            CsvExport.writeRow(out, "锚点UID", "关联UID", "关联昵称", "账号状态", "关联风险分", "风险等级",
                    "证据标签", "好友同桌", "斗牛同桌", "百人同局");
            for (var p : peers) {
                CsvExport.writeRow(out,
                        anchorUid, p.get("uid"), p.get("nickName"),
                        "0".equals(Objects.toString(p.get("state"), "1")) ? "已封禁" : "正常",
                        p.get("score"), p.get("risk"),
                        String.join("；", (List<String>) p.getOrDefault("tags", List.of())),
                        p.get("friendTables"), p.get("douniuTables"), p.get("hundredRounds"));
            }
        }
    }

    private Set<Long> extractResultUids(String rawJson) {
        Set<Long> out = new HashSet<>();
        try {
            JsonNode root = json.readTree(rawJson);
            JsonNode list = root.isArray() ? root : root.path("userinfos");
            if (list.isArray()) {
                for (JsonNode item : list) {
                    long u = item.path("uid").asLong(item.path("userId").asLong(0L));
                    if (u > 0L) out.add(u);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static boolean validPeer(long peerUid, long anchorUid) {
        return peerUid > 0L && peerUid != anchorUid && peerUid != SYSTEM_BANKER_UID;
    }

    private static boolean isValidClusterIp(String ip) {
        if (ip == null || ip.isBlank()) return false;
        return !ip.equals("127.0.0.1") && !ip.equals("::1") && !ip.equals("0:0:0:0:0:0:0:1") && !ip.equalsIgnoreCase("localhost");
    }

    private static long asLong(Object v) { return v instanceof Number n ? n.longValue() : 0L; }
    private static <T> List<T> safeList(List<T> l) { return l == null ? List.of() : l; }
}

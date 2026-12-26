package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.j.joker.datasource.FlexStore;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 运营控制台全局命令面板（⌘K / Ctrl+K）跨实体秒查服务：
 * 严格按当前运营账号岗位权限独立分桶隔离，全量查询均走主键或已建索引前缀（每桶 LIMIT <= 5，绝不扫全表）。
 */
@Component
class QuickSearchService {
    private static final int MAX_QUERY_LEN = 64;

    private final FlexStore db;

    QuickSearchService(FlexStore db) {
        this.db = db;
    }

    static String validateQuery(String raw) {
        String q = raw == null ? "" : raw.strip();
        if (q.length() > MAX_QUERY_LEN) {
            throw new ResponseStatusException(BAD_REQUEST, "检索关键词长度不能超过 64 字");
        }
        return q;
    }

    /** 按权限严格计算当前会话允许查询的实体分桶（support 永不含 orders/agents）。 */
    static Set<String> allowedBuckets(Set<String> perms) {
        if (perms == null || perms.isEmpty()) return Set.of();
        Set<String> out = new LinkedHashSet<>();
        if (perms.contains("players")) out.add("players");
        if (perms.contains("rooms")) out.add("rooms");
        if (perms.contains("tickets")) out.add("tickets");
        if (perms.contains("clubs")) out.add("clubs");
        if (perms.contains("orders")) out.add("orders");
        if (perms.contains("agents")) out.add("agents");
        if (perms.contains("fulfill") || perms.contains("content")) out.add("redemptions");
        return out;
    }

    Map<String, Object> search(String rawQuery, Set<String> perms) {
        String q = validateQuery(rawQuery);
        Set<String> buckets = allowedBuckets(perms);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query", q);
        out.put("buckets", List.copyOf(buckets));

        if (q.isEmpty() || buckets.isEmpty()) {
            out.put("total", 0);
            for (String b : buckets) out.put(b, List.of());
            return out;
        }

        boolean numeric = q.matches("[0-9]{1,18}");
        Long num = numeric ? Long.valueOf(q) : null;
        if (num != null && num <= 0L) num = null;
        String escapedPrefix = SupportText.escapeLike(q) + "%";
        int total = 0;

        if (buckets.contains("players")) {
            List<Map<String, Object>> list = searchPlayers(q, num, escapedPrefix);
            out.put("players", list);
            total += list.size();
        }
        if (buckets.contains("rooms")) {
            List<Map<String, Object>> list = searchRooms(q, num);
            out.put("rooms", list);
            total += list.size();
        }
        if (buckets.contains("tickets")) {
            List<Map<String, Object>> list = searchTickets(num);
            out.put("tickets", list);
            total += list.size();
        }
        if (buckets.contains("clubs")) {
            List<Map<String, Object>> list = searchClubs(num);
            out.put("clubs", list);
            total += list.size();
        }
        if (buckets.contains("orders")) {
            List<Map<String, Object>> list = searchOrders(q, num);
            out.put("orders", list);
            total += list.size();
        }
        if (buckets.contains("agents")) {
            List<Map<String, Object>> list = searchAgents(q, num, escapedPrefix);
            out.put("agents", list);
            total += list.size();
        }
        if (buckets.contains("redemptions")) {
            List<Map<String, Object>> list = searchRedemptions(q, num);
            out.put("redemptions", list);
            total += list.size();
        }
        out.put("total", total);
        return out;
    }

    private List<Map<String, Object>> searchPlayers(String q, Long num, String escapedPrefix) {
        Map<Long, Map<String, Object>> byUid = new LinkedHashMap<>();
        if (num != null) {
            for (var r : db.list(select("t_user", "userid", "nick_name", "state", "agent_id", "phone")
                    .where(field("userid").eq(num)).limit(1))) {
                addPlayerRow(byUid, r, "");
            }
        }
        if (q.length() >= 2 && byUid.size() < 5) {
            // 命中 t_username_credential 主键前缀范围扫描
            var creds = db.list(select("t_username_credential", "username", "user_id")
                    .where(field("username").likeRaw(escapedPrefix))
                    .orderBy(field("username").asc()).limit(5));
            if (!creds.isEmpty()) {
                Map<Long, String> unameByUid = new LinkedHashMap<>();
                for (var c : creds) {
                    long uid = asLong(c.get("user_id"));
                    if (uid > 0L) unameByUid.putIfAbsent(uid, Objects.toString(c.get("username"), ""));
                }
                if (!unameByUid.isEmpty()) {
                    for (var u : db.list(select("t_user", "userid", "nick_name", "state", "agent_id", "phone")
                            .where(field("userid").in(unameByUid.keySet())))) {
                        long uid = asLong(u.get("userid"));
                        addPlayerRow(byUid, u, unameByUid.getOrDefault(uid, ""));
                    }
                }
            }
            // 命中 idx_t_user_account_phone 前导列精确匹配
            if (byUid.size() < 5) {
                for (var u : db.list(select("t_user", "userid", "nick_name", "state", "agent_id", "phone")
                        .where(field("account").eq(q)).limit(3))) {
                    addPlayerRow(byUid, u, "");
                }
            }
        }
        // 补齐已命中的用户名
        List<Long> needUsernames = new ArrayList<>();
        for (var e : byUid.entrySet()) {
            if (Objects.toString(e.getValue().get("username"), "").isEmpty()) needUsernames.add(e.getKey());
        }
        if (!needUsernames.isEmpty()) {
            for (var c : db.rows(select("t_username_credential", "user_id", "username")
                    .where(field("user_id").in(needUsernames)))) {
                Long uid = c.getLong("user_id");
                if (uid != null && byUid.containsKey(uid)) {
                    byUid.get(uid).put("username", Objects.toString(c.getString("username"), ""));
                }
            }
        }
        List<Map<String, Object>> out = new ArrayList<>(byUid.values());
        return out.size() > 5 ? out.subList(0, 5) : out;
    }

    private static void addPlayerRow(Map<Long, Map<String, Object>> byUid, Map<String, Object> r, String username) {
        long uid = asLong(r.get("userid"));
        if (uid <= 0L || byUid.containsKey(uid)) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("uid", uid);
        m.put("nickName", Objects.toString(r.get("nick_name"), ""));
        m.put("username", username);
        m.put("state", Objects.toString(r.get("state"), "1"));
        m.put("agentId", asLong(r.get("agent_id")));
        Object rawPhone = r.get("phone");
        m.put("phoneMasked", PlayerServiceProfile.maskPhone(rawPhone == null ? null : rawPhone.toString()));
        byUid.put(uid, m);
    }

    private List<Map<String, Object>> searchRooms(String q, Long num) {
        if (num == null) return List.of();
        List<Map<String, Object>> out = new ArrayList<>(5);
        for (var r : db.list(select("joker_friend_table", "code", "level", "phase", "round_no")
                .where(field("code").eq(num)).limit(1))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", "friend");
            m.put("code", String.valueOf(r.get("code")));
            m.put("level", asLong(r.get("level")));
            m.put("subtitle", "好友房 · " + Objects.toString(r.get("phase"), "") + " · 第 " + asLong(r.get("round_no")) + " 局");
            out.add(m);
        }
        for (var r : db.list(select("joker_hundred_room", "tid", "level_id", "banker_seats", "bet_seconds")
                .where(field("tid").eq(num)).limit(1))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", "hundred");
            m.put("code", String.valueOf(r.get("tid")));
            m.put("level", asLong(r.get("level_id")));
            m.put("subtitle", "百人桌 · 场次 " + asLong(r.get("level_id")) + " · " + asLong(r.get("bet_seconds")) + "s");
            out.add(m);
        }
        for (var r : db.list(select("t_activity", "activity_id", "invite_code", "level", "status", "group_id")
                .where(field("activity_id").eq(num)).and(field("level").eq(302)).limit(1))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", "activity");
            m.put("code", String.valueOf(r.get("activity_id")));
            m.put("level", 302L);
            String inv = Objects.toString(r.get("invite_code"), "");
            m.put("subtitle", "斗牛活动 #" + r.get("activity_id") + (inv.isEmpty() ? "" : (" · 邀请码 " + inv)));
            out.add(m);
        }
        // 命中 idx_t_free_game_activity_invite 精确匹配斗牛邀请码
        var inviteHits = db.list(select("t_free_game_activity", "activity_id", "invite_code")
                .where(field("invite_code").eq(q)).orderBy(field("activity_id").desc()).limit(2));
        if (!inviteHits.isEmpty() && out.size() < 5) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", "douniu");
            m.put("code", q);
            m.put("level", 302L);
            m.put("subtitle", "斗牛邀请码 · 关联活动 #" + inviteHits.getFirst().get("activity_id"));
            out.add(m);
        }
        return out.size() > 5 ? out.subList(0, 5) : out;
    }

    private List<Map<String, Object>> searchTickets(Long num) {
        if (num == null) return List.of();
        Map<Long, Map<String, Object>> byId = new LinkedHashMap<>();
        for (var r : db.list(select("joker_ops_case", "id", "uid", "category", "title", "state", "assignee")
                .where(field("id").eq(num)).limit(1))) {
            addTicketRow(byId, r);
        }
        for (var r : db.list(select("joker_ops_case", "id", "uid", "category", "title", "state", "assignee")
                .where(field("uid").eq(num)).orderBy(field("id").desc()).limit(4))) {
            addTicketRow(byId, r);
        }
        List<Map<String, Object>> out = new ArrayList<>(byId.values());
        return out.size() > 5 ? out.subList(0, 5) : out;
    }

    private static void addTicketRow(Map<Long, Map<String, Object>> byId, Map<String, Object> r) {
        long id = asLong(r.get("id"));
        if (id <= 0L || byId.containsKey(id)) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("uid", asLong(r.get("uid")));
        m.put("category", Objects.toString(r.get("category"), ""));
        m.put("title", Objects.toString(r.get("title"), ""));
        m.put("state", Objects.toString(r.get("state"), "open"));
        m.put("assignee", r.get("assignee"));
        byId.put(id, m);
    }

    private List<Map<String, Object>> searchClubs(Long num) {
        if (num == null) return List.of();
        Map<Long, Map<String, Object>> byId = new LinkedHashMap<>();
        for (var r : db.list(select("t_group_player", "group_id", "show_group_id", "group_name", "ower_id")
                .where(field("group_id").eq(num)).limit(1))) {
            addClubRow(byId, r);
        }
        // 命中 idx_t_group_player_ower_id
        for (var r : db.list(select("t_group_player", "group_id", "show_group_id", "group_name", "ower_id")
                .where(field("ower_id").eq(num)).orderBy(field("group_id").desc()).limit(4))) {
            addClubRow(byId, r);
        }
        List<Map<String, Object>> out = new ArrayList<>(byId.values());
        return out.size() > 5 ? out.subList(0, 5) : out;
    }

    private static void addClubRow(Map<Long, Map<String, Object>> byId, Map<String, Object> r) {
        long gid = asLong(r.get("group_id"));
        if (gid <= 0L || byId.containsKey(gid)) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("groupId", gid);
        m.put("showGroupId", asLong(r.get("show_group_id")));
        m.put("groupName", Objects.toString(r.get("group_name"), ""));
        m.put("ownerId", asLong(r.get("ower_id")));
        byId.put(gid, m);
    }

    private List<Map<String, Object>> searchOrders(String q, Long num) {
        Map<Long, Map<String, Object>> byId = new LinkedHashMap<>();
        if (num != null) {
            var q1 = WorkbenchReports.joinVisibleOrders(select("ims_tporders",
                    "ims_tporders.orderid", "ims_tporders.order_no", "ims_tporders.player_id",
                    "ims_tporders.price", "joker_ops_order_edit.display_price", "ims_tporders.ordersstatus"))
                    .and(field("ims_tporders.orderid").eq(num)).limit(1);
            for (var r : db.list(q1)) addOrderRow(byId, r);
        }
        if (q.length() >= 3) {
            var q2 = WorkbenchReports.joinVisibleOrders(select("ims_tporders",
                    "ims_tporders.orderid", "ims_tporders.order_no", "ims_tporders.player_id",
                    "ims_tporders.price", "joker_ops_order_edit.display_price", "ims_tporders.ordersstatus"))
                    .and(field("ims_tporders.order_no").eq(q)).limit(3);
            for (var r : db.list(q2)) addOrderRow(byId, r);
        }
        List<Map<String, Object>> out = new ArrayList<>(byId.values());
        return out.size() > 5 ? out.subList(0, 5) : out;
    }

    private static void addOrderRow(Map<Long, Map<String, Object>> byId, Map<String, Object> r) {
        long oid = asLong(r.get("orderid"));
        if (oid <= 0L || byId.containsKey(oid)) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orderId", oid);
        m.put("orderNo", Objects.toString(r.get("order_no"), ""));
        m.put("playerId", asLong(r.get("player_id")));
        m.put("price", r.get("display_price") != null ? r.get("display_price") : r.get("price"));
        m.put("status", asLong(r.get("ordersstatus")));
        byId.put(oid, m);
    }

    private List<Map<String, Object>> searchAgents(String q, Long num, String escapedPrefix) {
        Map<Long, Map<String, Object>> byId = new LinkedHashMap<>();
        if (num != null) {
            for (var r : db.list(select("ims_tpuser", "id", "userid", "username", "status", "cardcount")
                    .where(field("id").eq(num)).and(field("typeid").eq(0)).and(field("id").gt(1)).limit(1))) {
                addAgentRow(byId, r);
            }
            for (var r : db.list(select("ims_tpuser", "id", "userid", "username", "status", "cardcount")
                    .where(field("userid").eq(num)).and(field("typeid").eq(0)).and(field("id").gt(1)).limit(2))) {
                addAgentRow(byId, r);
            }
        }
        if (q.length() >= 2 && byId.size() < 5) {
            // 命中 idx_tpuser_username 前缀索引
            for (var r : db.list(select("ims_tpuser", "id", "userid", "username", "status", "cardcount")
                    .where(field("username").likeRaw(escapedPrefix))
                    .and(field("typeid").eq(0)).and(field("id").gt(1))
                    .orderBy(field("id").desc()).limit(5))) {
                addAgentRow(byId, r);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>(byId.values());
        return out.size() > 5 ? out.subList(0, 5) : out;
    }

    private static void addAgentRow(Map<Long, Map<String, Object>> byId, Map<String, Object> r) {
        long id = asLong(r.get("id"));
        if (id <= 0L || byId.containsKey(id)) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("uid", asLong(r.get("userid")));
        m.put("username", Objects.toString(r.get("username"), ""));
        m.put("status", asLong(r.get("status")));
        m.put("cardCount", asLong(r.get("cardcount")));
        byId.put(id, m);
    }

    private List<Map<String, Object>> searchRedemptions(String q, Long num) {
        Map<Long, Map<String, Object>> byId = new LinkedHashMap<>();
        if (num != null) {
            for (var r : db.list(select("t_exchange_history", "id", "user_id", "goods_name", "exchange_code", "status")
                    .where(field("id").eq(num)).limit(1))) {
                addRedemptionRow(byId, r);
            }
        }
        if (q.length() >= 3) {
            // 命中 idx_exchange_code
            for (var r : db.list(select("t_exchange_history", "id", "user_id", "goods_name", "exchange_code", "status")
                    .where(field("exchange_code").eq(q)).limit(3))) {
                addRedemptionRow(byId, r);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>(byId.values());
        return out.size() > 5 ? out.subList(0, 5) : out;
    }

    private static void addRedemptionRow(Map<Long, Map<String, Object>> byId, Map<String, Object> r) {
        long id = asLong(r.get("id"));
        if (id <= 0L || byId.containsKey(id)) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("userId", asLong(r.get("user_id")));
        m.put("goodsName", Objects.toString(r.get("goods_name"), ""));
        m.put("exchangeCode", Objects.toString(r.get("exchange_code"), ""));
        m.put("status", asLong(r.get("status")));
        byId.put(id, m);
    }

    private static long asLong(Object v) { return v instanceof Number n ? n.longValue() : 0L; }
}

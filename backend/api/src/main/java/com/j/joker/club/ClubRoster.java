package com.j.joker.club;

import com.j.joker.mapper.ClubManagementMapper;
import com.j.joker.utils.InfServerException;
import java.util.*;

/** 在同一数据库快照内限定可操作的联盟及下级。变更和游戏服结算先锁同一盟主记录。 */
record ClubRoster(int club, int owner, int actor, Map<Integer, Member> members, boolean manager) {
    record Member(int uid, int parent, int role, String nick, String photo, int percent) {}

    static ClubRoster load(ClubManagementMapper queries, int club, int actor, boolean writing) {
        var owners = queries.owners(club, writing);
        require(owners.size() == 1 && owners.getFirst() != null, "联盟不存在");
        int owner = owners.getFirst();
        var members = new LinkedHashMap<Integer, Member>();
        for (var row : queries.members(club)) {
            int uid = row.uid();
            int role = uid == owner ? 0 : Objects.requireNonNullElse(row.role(), 3);
            int parent = row.parent();
            var member = new Member(uid, uid != owner && parent <= 0 ? owner : parent,
                    role, row.nick(), row.photo(), Math.clamp(row.percent(), 0, 100));
            require(members.put(uid, member) == null, "联盟成员记录重复");
        }
        require(members.containsKey(actor), "当前账号不在该联盟");
        boolean manager = members.get(actor).role() == 1;
        if (actor != owner && !manager) {
            var cache = com.j.joker.cache.CacheManager.getCache();
            try {
                manager =
                        Boolean.TRUE.equals(
                                cache.sismember(
                                        com.j.joker.constants.ClubConstants.Club2UserIsManagerSet
                                                + club,
                                        Integer.toString(actor)));
            } finally {
                com.j.joker.cache.CacheManager.releaseCache(cache);
            }
        }
        return new ClubRoster(club, owner, actor, members, manager);
    }

    static void require(boolean allowed, String message) {
        if (!allowed) throw new InfServerException("1", message);
    }

    Member member(int uid) {
        var m = members.get(uid);
        require(m != null, "联盟成员不存在");
        return m;
    }

    boolean inBranch(int top, int uid) {
        var visited = new HashSet<Integer>();
        while (visited.add(uid) && members.containsKey(uid)) {
            if (uid == top) return true;
            if (uid == owner) break;
            uid = member(uid).parent();
        }
        return false;
    }

    boolean canRead(int uid) {
        return actor == owner
                || manager
                || uid == actor
                || (member(actor).role() == 2 && inBranch(actor, uid));
    }

    void partner(int target) {
        Member m = member(target);
        require(
                m.role() == 2
                        && (actor == owner || (member(actor).role() == 2 && m.parent() == actor)),
                "仅可管理本级下属合伙人");
    }
}

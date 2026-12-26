package com.j.joker.operations;

import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.j.joker.mapper.PromotionFunnelMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 推广裂变与文章渠道归因漏斗分析服务（纯零新表）。
 * 严格遵循财务隔离：当 canRevenue == false（如 support 岗位）时，绝不查询 ims_tporders，
 * 且 JSON 与 CSV 响应完全不包含任何付费人数、转化率、GMV 或 ARPU 字段。
 */
@Component
class PromotionFunnelService {
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 14, 30, 90);
    private static final Set<String> ALLOWED_SORTS = Set.of("invites", "activated", "played", "paidGmv");
    private static final Set<String> ALLOWED_SECTIONS = Set.of("promoters", "channels");
    private static final int BINDING_SCAN_CAP = 20_000;
    private static final int CHANNEL_CAP = 500;
    private static final long CACHE_TTL_MS = 60_000L;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private record CacheEntry(long expiresAtMs, Map<String, Object> baseData) {}

    private static final class PromoterAcc {
        final long promoterId;
        String promoterName = "";
        final Set<Long> inviteeUids = new LinkedHashSet<>();
        long activatedCount;
        long playedCount;
        long clubJoinedCount;
        long bannedCount;
        long rewardCards;
        final Map<String, Integer> ipFreq = new HashMap<>();
        long paidInvitees;
        BigDecimal paidGmv = BigDecimal.ZERO;
        LocalDateTime latestBindAt;

        PromoterAcc(long promoterId) {
            this.promoterId = promoterId;
        }
    }

    private final PromotionFunnelMapper mapper;
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    PromotionFunnelService(PromotionFunnelMapper mapper) {
        this.mapper = mapper;
    }

    static String validateParams(int days, String sort, boolean canRevenue) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "推广漏斗统计窗口仅支持 7、14、30 或 90 天");
        }
        String safeSort = (sort == null || sort.isBlank()) ? "invites" : sort.strip();
        if (!ALLOWED_SORTS.contains(safeSort)) {
            throw new ResponseStatusException(BAD_REQUEST, "排序口径仅支持 invites/activated/played/paidGmv");
        }
        if (!canRevenue && "paidGmv".equals(safeSort)) {
            throw new ResponseStatusException(BAD_REQUEST, "当前岗位无付费归因排序权限");
        }
        return safeSort;
    }

    static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section)) {
            throw new ResponseStatusException(BAD_REQUEST, "导出分区仅支持 promoters 或 channels");
        }
    }

    static double pct(long num, long den) {
        if (den <= 0L || num <= 0L) return 0.0;
        return BigDecimal.valueOf(num * 100.0 / den).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    /** 异常刷量/羊毛党识别规则：高邀请量且极低参玩率、高封禁率或高度同 IP 聚类。 */
    static String detectFarmingRisk(int invitees, double playRatePct, double bannedRatePct, double topIpSharePct) {
        if (invitees < 5) return "";
        List<String> reasons = new ArrayList<>();
        if (playRatePct < 15.0) reasons.add("参玩率极低(" + playRatePct + "%)");
        if (bannedRatePct >= 30.0) reasons.add("封禁占比高(" + bannedRatePct + "%)");
        if (topIpSharePct >= 50.0) reasons.add("同IP集中(" + topIpSharePct + "%)");
        return String.join(" · ", reasons);
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> analyze(int days, String sort, String key, boolean refresh, boolean canRevenue) {
        String safeSort = validateParams(days, sort, canRevenue);
        String trimmedKey = key == null ? "" : key.strip();
        if (trimmedKey.length() > 64) {
            throw new ResponseStatusException(BAD_REQUEST, "检索词长度不能超过 64 字");
        }

        Map<String, Object> base = loadOrBuildBase(days, refresh, canRevenue);
        List<Map<String, Object>> allPromoters = (List<Map<String, Object>>) base.getOrDefault("allPromoters", List.of());
        List<Map<String, Object>> filtered = new ArrayList<>();
        String lowKey = trimmedKey.toLowerCase(Locale.ROOT);
        for (var p : allPromoters) {
            if (!lowKey.isEmpty()) {
                String pid = Objects.toString(p.get("promoterId"), "");
                String pname = Objects.toString(p.get("promoterName"), "").toLowerCase(Locale.ROOT);
                if (!pid.contains(lowKey) && !pname.contains(lowKey)) continue;
            }
            filtered.add(p);
        }

        Comparator<Map<String, Object>> cmp = switch (safeSort) {
            case "activated" -> Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("activatedCount"))).reversed()
                    .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("invitees"))).reversed());
            case "played" -> Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("playedCount"))).reversed()
                    .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("invitees"))).reversed());
            case "paidGmv" -> Comparator.comparing((Map<String, Object> r) -> asMoney(r.get("paidGmvYuan")), Comparator.reverseOrder())
                    .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("invitees"))).reversed());
            default -> Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("invitees"))).reversed()
                    .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("playedCount"))).reversed());
        };
        filtered.sort(cmp);
        if (filtered.size() > 50) filtered = new ArrayList<>(filtered.subList(0, 50));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("sort", safeSort);
        out.put("key", trimmedKey);
        out.put("fromDay", base.get("fromDay"));
        out.put("toDay", base.get("toDay"));
        out.put("canViewRevenue", canRevenue);
        out.put("summary", base.get("summary"));
        out.put("promoters", filtered);
        out.put("channelSummary", base.get("channelSummary"));
        out.put("articleChannels", base.get("articleChannels"));
        return out;
    }

    private Map<String, Object> loadOrBuildBase(int days, boolean refresh, boolean canRevenue) {
        String cacheKey = days + ":" + (canRevenue ? "rev" : "norev");
        long nowMs = System.currentTimeMillis();
        if (!refresh) {
            CacheEntry hit = cache.get(cacheKey);
            if (hit != null && hit.expiresAtMs() > nowMs) return hit.baseData();
        }

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        LocalDate untilDay = today.plusDays(1L);
        LocalDateTime fromLocal = fromDay.atStartOfDay();
        LocalDateTime untilLocal = untilDay.atStartOfDay();
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(untilDay);

        List<Map<String, Object>> bindings = safeList(mapper.listRecentBindings(fromLocal, untilLocal, BINDING_SCAN_CAP));
        boolean truncated = bindings.size() >= BINDING_SCAN_CAP;

        // 每个受邀 UID 按窗口内最早一条有效绑定归属唯一推广员，防止重复绑定造成转化率 > 100% 或 GMV 重复统计
        List<Map<String, Object>> orderedBindings = new ArrayList<>(bindings);
        orderedBindings.sort(Comparator.comparingLong(b -> asLong(b.get("id"))));
        Map<Long, Map<String, Object>> bindingByInvitee = new LinkedHashMap<>();
        Map<Long, PromoterAcc> byPromoter = new LinkedHashMap<>();
        for (var b : orderedBindings) {
            long uid = asLong(b.get("user_id"));
            long pid = asLong(b.get("promoter_id"));
            if (uid <= 0L || pid <= 0L) continue;
            if (bindingByInvitee.putIfAbsent(uid, b) != null) continue;
            PromoterAcc pa = byPromoter.computeIfAbsent(pid, PromoterAcc::new);
            if (pa.promoterName.isEmpty()) {
                pa.promoterName = Objects.toString(b.get("promoter_name"), "").strip();
            }
            pa.inviteeUids.add(uid);
            pa.rewardCards += Math.max(0L, asLong(b.get("yaoqing_roomcards")));
            LocalDateTime dt = toLocalDateTime(b.get("date"));
            if (dt != null && (pa.latestBindAt == null || dt.isAfter(pa.latestBindAt))) {
                pa.latestBindAt = dt;
            }
        }

        // 批量 PK/索引补齐受邀玩家活跃、参玩、俱乐部与 IP
        List<Long> inviteeList = new ArrayList<>(bindingByInvitee.keySet());
        Map<Long, Map<String, Object>> profileByUid = new HashMap<>();
        Set<Long> playedUids = new HashSet<>();
        Set<Long> clubUids = new HashSet<>();
        for (int i = 0; i < inviteeList.size(); i += 500) {
            List<Long> batch = inviteeList.subList(i, Math.min(i + 500, inviteeList.size()));
            for (var p : safeList(mapper.lookupInviteeProfiles(batch))) {
                profileByUid.put(asLong(p.get("uid")), p);
            }
            playedUids.addAll(safeList(mapper.lookupFriendPlayedUids(batch)));
            playedUids.addAll(safeList(mapper.lookupHundredPlayedUids(batch)));
            clubUids.addAll(safeList(mapper.lookupClubJoinedUids(batch)));
        }

        // 仅当 canRevenue == true 时查询订单表，严禁在 support 路径触发 ims_tporders 查询
        Map<Long, BigDecimal> paidYuanByUid = new HashMap<>();
        if (canRevenue && !inviteeList.isEmpty()) {
            for (var o : safeList(mapper.listWindowPaidOrders(fromSec, untilSec))) {
                long uid = asLong(o.get("uid"));
                if (bindingByInvitee.containsKey(uid)) {
                    BigDecimal yuan = asMoney(o.get("total_yuan"));
                    if (yuan.signum() > 0) paidYuanByUid.put(uid, yuan);
                }
            }
        }

        // 补齐推广员档案信息
        Map<Long, Map<String, Object>> promoterProfileById = new HashMap<>();
        List<Long> promoterIds = new ArrayList<>(byPromoter.keySet());
        for (int i = 0; i < promoterIds.size(); i += 500) {
            List<Long> batch = promoterIds.subList(i, Math.min(i + 500, promoterIds.size()));
            for (var pu : safeList(mapper.lookupPromoterUsers(batch))) {
                promoterProfileById.put(asLong(pu.get("uid")), pu);
            }
        }

        long totalBindings = bindingByInvitee.size();
        long totalActivated = 0L;
        long totalPlayed = 0L;
        long totalClubJoined = 0L;
        long totalRewardCards = 0L;
        long totalPaidInvitees = 0L;
        BigDecimal totalPaidGmv = BigDecimal.ZERO;
        int farmingSuspects = 0;

        List<Map<String, Object>> allPromoters = new ArrayList<>(byPromoter.size());
        for (var pa : byPromoter.values()) {
            totalRewardCards += pa.rewardCards;
            for (long uid : pa.inviteeUids) {
                Map<String, Object> prof = profileByUid.get(uid);
                Map<String, Object> bind = bindingByInvitee.get(uid);
                boolean activated = isActivated(prof, bind);
                boolean played = playedUids.contains(uid);
                boolean inClub = clubUids.contains(uid);
                boolean banned = prof != null && "0".equals(Objects.toString(prof.get("state"), "1"));
                if (activated) { pa.activatedCount++; totalActivated++; }
                if (played) { pa.playedCount++; totalPlayed++; }
                if (inClub) { pa.clubJoinedCount++; totalClubJoined++; }
                if (banned) pa.bannedCount++;
                String ip = prof == null ? "" : Objects.toString(prof.get("client_ip"), "").strip();
                if (!ip.isEmpty() && !isLoopback(ip)) {
                    pa.ipFreq.merge(ip, 1, Integer::sum);
                }
                if (canRevenue) {
                    BigDecimal gmv = paidYuanByUid.get(uid);
                    if (gmv != null && gmv.signum() > 0) {
                        pa.paidInvitees++;
                        pa.paidGmv = pa.paidGmv.add(gmv);
                        totalPaidInvitees++;
                        totalPaidGmv = totalPaidGmv.add(gmv);
                    }
                }
            }
            int inviteCnt = pa.inviteeUids.size();
            int maxIpCluster = pa.ipFreq.values().stream().mapToInt(Integer::intValue).max().orElse(0);
            double activateRate = pct(pa.activatedCount, inviteCnt);
            double playRate = pct(pa.playedCount, inviteCnt);
            double bannedRate = pct(pa.bannedCount, inviteCnt);
            double topIpShare = pct(maxIpCluster, inviteCnt);
            String riskReason = detectFarmingRisk(inviteCnt, playRate, bannedRate, topIpShare);
            boolean suspect = !riskReason.isEmpty();
            if (suspect) farmingSuspects++;

            Map<String, Object> pUser = promoterProfileById.get(pa.promoterId);
            String nick = pUser != null && !Objects.toString(pUser.get("nick_name"), "").isBlank()
                    ? Objects.toString(pUser.get("nick_name"), "")
                    : pa.promoterName;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("promoterId", pa.promoterId);
            row.put("promoterName", nick);
            row.put("state", pUser == null ? "1" : Objects.toString(pUser.get("state"), "1"));
            row.put("invitees", inviteCnt);
            row.put("activatedCount", pa.activatedCount);
            row.put("activationRatePct", activateRate);
            row.put("playedCount", pa.playedCount);
            row.put("playRatePct", playRate);
            row.put("clubJoinedCount", pa.clubJoinedCount);
            row.put("rewardCards", pa.rewardCards);
            row.put("bannedCount", pa.bannedCount);
            row.put("bannedRatePct", bannedRate);
            row.put("topIpSharePct", topIpShare);
            row.put("suspectedFarming", suspect);
            row.put("riskReason", riskReason);
            row.put("latestBindAt", pa.latestBindAt == null ? "" : TS_FMT.format(pa.latestBindAt));
            if (canRevenue) {
                row.put("paidInvitees", pa.paidInvitees);
                row.put("payConversionPct", pct(pa.paidInvitees, inviteCnt));
                row.put("paidGmvYuan", pa.paidGmv.setScale(2, RoundingMode.HALF_UP).toPlainString());
                row.put("arpuYuan", inviteCnt > 0
                        ? pa.paidGmv.divide(BigDecimal.valueOf(inviteCnt), 2, RoundingMode.HALF_UP).toPlainString()
                        : "0.00");
            }
            allPromoters.add(row);
        }

        // 跨文章分享渠道聚合
        List<Map<String, Object>> rawChannels = safeList(mapper.listArticleChannels(CHANNEL_CAP));
        LocalDateTime sevenDaysAgo = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), BUSINESS_ZONE).minusDays(7);
        long totalChannelVisits = 0L;
        long activeChannels7d = 0L;
        long zeroVisitLinks = 0L;
        Map<String, long[]> byChannelName = new LinkedHashMap<>(); // [links, visits]
        List<Map<String, Object>> articleChannels = new ArrayList<>(rawChannels.size());
        for (var ch : rawChannels) {
            long visits = asLong(ch.get("visits"));
            totalChannelVisits += visits;
            if (visits == 0L) zeroVisitLinks++;
            LocalDateTime lastVis = toLocalDateTime(ch.get("last_visited_at"));
            if (lastVis != null && !lastVis.isBefore(sevenDaysAgo)) activeChannels7d++;
            String channelName = Objects.toString(ch.get("channel"), "");
            long[] agg = byChannelName.computeIfAbsent(channelName, k -> new long[2]);
            agg[0]++;
            agg[1] += visits;

            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("token", Objects.toString(ch.get("token"), ""));
            cm.put("articleId", asLong(ch.get("article_id")));
            cm.put("articleTitle", Objects.toString(ch.get("article_title"), ""));
            cm.put("published", asLong(ch.get("published")) != 0L || Boolean.TRUE.equals(ch.get("published")));
            cm.put("channel", channelName);
            cm.put("visits", visits);
            cm.put("lastVisitedAt", lastVis == null ? "" : TS_FMT.format(lastVis));
            cm.put("createdAt", formatTime(ch.get("created_at")));
            articleChannels.add(cm);
        }

        List<Map<String, Object>> channelRollup = new ArrayList<>();
        byChannelName.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue()[1], a.getValue()[1]))
                .limit(20)
                .forEach(e -> channelRollup.add(Map.of(
                        "channel", e.getKey(),
                        "linkCount", e.getValue()[0],
                        "totalVisits", e.getValue()[1])));

        Map<String, Object> channelSummary = new LinkedHashMap<>();
        channelSummary.put("totalLinks", articleChannels.size());
        channelSummary.put("totalVisits", totalChannelVisits);
        channelSummary.put("active7dLinks", activeChannels7d);
        channelSummary.put("zeroVisitLinks", zeroVisitLinks);
        channelSummary.put("rollup", channelRollup);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalBindings", totalBindings);
        summary.put("activePromoters", byPromoter.size());
        summary.put("activatedInvitees", totalActivated);
        summary.put("activationRatePct", pct(totalActivated, totalBindings));
        summary.put("playedInvitees", totalPlayed);
        summary.put("playRatePct", pct(totalPlayed, totalBindings));
        summary.put("clubJoinedInvitees", totalClubJoined);
        summary.put("rewardCardsIssued", totalRewardCards);
        summary.put("farmingSuspects", farmingSuspects);
        summary.put("totalChannelVisits", totalChannelVisits);
        summary.put("truncated", truncated);
        if (canRevenue) {
            summary.put("paidInvitees", totalPaidInvitees);
            summary.put("payConversionPct", pct(totalPaidInvitees, totalBindings));
            summary.put("paidGmvYuan", totalPaidGmv.setScale(2, RoundingMode.HALF_UP).toPlainString());
            summary.put("arpuYuan", totalBindings > 0L
                    ? totalPaidGmv.divide(BigDecimal.valueOf(totalBindings), 2, RoundingMode.HALF_UP).toPlainString()
                    : "0.00");
        }

        Map<String, Object> baseData = new LinkedHashMap<>();
        baseData.put("fromDay", fromDay.toString());
        baseData.put("toDay", today.toString());
        baseData.put("summary", summary);
        baseData.put("allPromoters", allPromoters);
        baseData.put("channelSummary", channelSummary);
        baseData.put("articleChannels", articleChannels);

        cache.put(cacheKey, new CacheEntry(nowMs + CACHE_TTL_MS, baseData));
        return baseData;
    }

    Map<String, Object> promoterInvitees(long promoterId, int page, boolean canRevenue) {
        if (promoterId <= 0L || page < 0 || page > 200) {
            throw new ResponseStatusException(BAD_REQUEST, "推广员编号或页码参数无效");
        }
        int pageSize = 50;
        List<Map<String, Object>> raw = safeList(mapper.listPromoterInvitees(promoterId, page * pageSize, pageSize + 1));
        boolean hasMore = raw.size() > pageSize;
        if (hasMore) raw = raw.subList(0, pageSize);

        List<Long> uids = new ArrayList<>(raw.size());
        for (var r : raw) {
            long u = asLong(r.get("user_id"));
            if (u > 0L) uids.add(u);
        }
        Map<Long, Map<String, Object>> profileByUid = new HashMap<>();
        Set<Long> played = new HashSet<>();
        if (!uids.isEmpty()) {
            for (var p : safeList(mapper.lookupInviteeProfiles(uids))) profileByUid.put(asLong(p.get("uid")), p);
            played.addAll(safeList(mapper.lookupFriendPlayedUids(uids)));
            played.addAll(safeList(mapper.lookupHundredPlayedUids(uids)));
        }

        Map<Long, BigDecimal> paidByUid = new HashMap<>();
        if (canRevenue && !uids.isEmpty()) {
            LocalDate today = LocalDate.now(BUSINESS_ZONE);
            long fromSec = AgentDailyReports.start(today.minusDays(89));
            long untilSec = AgentDailyReports.start(today.plusDays(1));
            Set<Long> uidSet = new HashSet<>(uids);
            for (var o : safeList(mapper.listWindowPaidOrders(fromSec, untilSec))) {
                long u = asLong(o.get("uid"));
                if (uidSet.contains(u)) paidByUid.put(u, asMoney(o.get("total_yuan")));
            }
        }

        List<Map<String, Object>> rows = new ArrayList<>(raw.size());
        for (var r : raw) {
            long uid = asLong(r.get("user_id"));
            var prof = profileByUid.get(uid);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", asLong(r.get("id")));
            m.put("uid", uid);
            m.put("nickName", prof != null ? Objects.toString(prof.get("nick_name"), "") : Objects.toString(r.get("user_name"), ""));
            m.put("state", prof == null ? "1" : Objects.toString(prof.get("state"), "1"));
            m.put("boundAt", formatTime(r.get("date")));
            m.put("rewardCards", asLong(r.get("yaoqing_roomcards")));
            m.put("activated", isActivated(prof, r));
            m.put("played", played.contains(uid));
            m.put("lastLogin", prof == null ? "" : formatTime(prof.get("last_login")));
            if (canRevenue) {
                BigDecimal gmv = paidByUid.getOrDefault(uid, BigDecimal.ZERO);
                m.put("paid90dYuan", gmv.setScale(2, RoundingMode.HALF_UP).toPlainString());
            }
            rows.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("promoterId", promoterId);
        out.put("page", page);
        out.put("hasMore", hasMore);
        out.put("canViewRevenue", canRevenue);
        out.put("rows", rows);
        return out;
    }

    @SuppressWarnings("unchecked")
    void writeCsv(OutputStream out, String section, Map<String, Object> data, boolean canRevenue) throws IOException {
        validateCsvSection(section);
        if ("channels".equals(section)) {
            CsvExport.writeRow(out, "文章ID", "文章标题", "发布状态", "渠道标识", "累计访问", "最近访问时间", "创建时间");
            for (var r : (List<Map<String, Object>>) data.getOrDefault("articleChannels", List.of())) {
                CsvExport.writeRow(out,
                        r.get("articleId"), r.get("articleTitle"),
                        Boolean.TRUE.equals(r.get("published")) ? "已发布" : "草稿/下架",
                        r.get("channel"), r.get("visits"), r.get("lastVisitedAt"), r.get("createdAt"));
            }
            return;
        }
        List<Map<String, Object>> promoters = (List<Map<String, Object>>) data.getOrDefault("promoters", List.of());
        if (canRevenue) {
            CsvExport.writeRow(out, "推广员UID", "昵称", "新增邀请", "有效激活", "活跃转化率(%)",
                    "开局参玩人数", "参玩转化率(%)", "加入俱乐部", "奖励房卡", "异常/封禁占比(%)",
                    "付费人数", "付费转化率(%)", "归因GMV(元)", "人均ARPU(元)", "风控提示");
            for (var r : promoters) {
                CsvExport.writeRow(out,
                        r.get("promoterId"), r.get("promoterName"), r.get("invitees"),
                        r.get("activatedCount"), r.get("activationRatePct"),
                        r.get("playedCount"), r.get("playRatePct"), r.get("clubJoinedCount"),
                        r.get("rewardCards"), r.get("bannedRatePct"),
                        r.get("paidInvitees"), r.get("payConversionPct"), r.get("paidGmvYuan"),
                        r.get("arpuYuan"), r.get("riskReason"));
            }
        } else {
            CsvExport.writeRow(out, "推广员UID", "昵称", "新增邀请", "有效激活", "活跃转化率(%)",
                    "开局参玩人数", "参玩转化率(%)", "加入俱乐部", "奖励房卡", "异常/封禁占比(%)", "风控提示");
            for (var r : promoters) {
                CsvExport.writeRow(out,
                        r.get("promoterId"), r.get("promoterName"), r.get("invitees"),
                        r.get("activatedCount"), r.get("activationRatePct"),
                        r.get("playedCount"), r.get("playRatePct"), r.get("clubJoinedCount"),
                        r.get("rewardCards"), r.get("bannedRatePct"), r.get("riskReason"));
            }
        }
    }

    private static boolean isActivated(Map<String, Object> prof, Map<String, Object> bind) {
        if (prof == null) return false;
        LocalDateTime bindAt = bind == null ? null : toLocalDateTime(bind.get("date"));
        LocalDateTime last1 = toLocalDateTime(prof.get("last_login"));
        LocalDateTime last2 = toLocalDateTime(prof.get("last_logon_date"));
        LocalDateTime latest = maxTime(last1, last2);
        if (latest == null) return false;
        if (bindAt == null) return true;
        return !latest.isBefore(bindAt.plusMinutes(5));
    }

    private static LocalDateTime maxTime(LocalDateTime a, LocalDateTime b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.isAfter(b) ? a : b;
    }

    private static boolean isLoopback(String ip) {
        return ip.equals("127.0.0.1") || ip.equals("::1") || ip.equals("0:0:0:0:0:0:0:1") || ip.equalsIgnoreCase("localhost");
    }

    private static LocalDateTime toLocalDateTime(Object v) {
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof java.util.Date d) return LocalDateTime.ofInstant(d.toInstant(), BUSINESS_ZONE);
        return null;
    }

    private static String formatTime(Object v) {
        LocalDateTime ldt = toLocalDateTime(v);
        return ldt == null ? "" : TS_FMT.format(ldt);
    }

    private static long asLong(Object v) { return v instanceof Number n ? n.longValue() : 0L; }

    private static BigDecimal asMoney(Object v) {
        if (v instanceof BigDecimal bd) return bd.setScale(2, RoundingMode.HALF_UP);
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue()).setScale(2, RoundingMode.HALF_UP);
        if (v != null) {
            try { return new BigDecimal(v.toString().strip()).setScale(2, RoundingMode.HALF_UP); }
            catch (NumberFormatException ignored) {}
        }
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private static <T> List<T> safeList(List<T> l) { return l == null ? List.of() : l; }
}

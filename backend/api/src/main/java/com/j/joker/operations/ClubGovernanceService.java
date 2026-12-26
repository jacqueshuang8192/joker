package com.j.joker.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.mapper.ClubGovernanceMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;

/**
 * 俱乐部合伙人层级拓扑树、分成上限越界稽核与四方清分对账服务（零新表、零财务订单表）。
 * <p>严格限定在 {@code clubs} 模块权限内，只读俱乐部成员、虚拟积分池、玩法分成与保险箱记录，
 * 绝不触碰任何 RMB 充值订单或代理分佣表，完全满足 {@code support} 财务隔离红线。</p>
 */
@Service
public class ClubGovernanceService {
    private static final ZoneId BUSINESS_ZONE = AgentDailyReports.BUSINESS_ZONE;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 14, 30);
    private static final Set<String> ALLOWED_SECTIONS = Set.of("tree", "violations", "reconciliation");
    private static final int ROSTER_LIMIT = 5_000;
    private static final int CONFIG_SCAN_LIMIT = 10_000;
    private static final int VAULT_SCAN_LIMIT = 20_000;

    private final ClubGovernanceMapper mapper;

    public ClubGovernanceService(ClubGovernanceMapper mapper) {
        this.mapper = mapper;
    }

    public static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section.strip())) {
            throw new ResponseStatusException(BAD_REQUEST, "导出维度仅支持 tree、violations 或 reconciliation");
        }
    }

    private record ConfigCap(int configId, int level, String name, int baseCap, int extraCap) {}

    private static final class MemberNode {
        final long uid;
        final long upUid;
        final int playerType;
        final int bonusPct;
        final long pointCount;
        final long vaultPoint;
        final long roundCount;
        final long consumeTotal;
        final long withdrawTotal;
        final boolean robot;
        String nickName = "";
        boolean banned = false;
        long directProfit = 0L;
        int depth = 0;
        boolean orphan = false;
        boolean cycleBroken = false;
        final List<MemberNode> children = new ArrayList<>();
        // 子树汇总
        int subtreeMembers = 1;
        int subtreePartners = 0;
        long subtreeVaultPoints = 0L;
        long subtreeProfit = 0L;
        int capViolationCount = 0;

        MemberNode(long uid, long upUid, int playerType, int bonusPct, long pointCount,
                   long vaultPoint, long roundCount, long consumeTotal, long withdrawTotal, boolean robot) {
            this.uid = uid;
            this.upUid = upUid;
            this.playerType = playerType;
            this.bonusPct = bonusPct;
            this.pointCount = pointCount;
            this.vaultPoint = vaultPoint;
            this.roundCount = roundCount;
            this.consumeTotal = consumeTotal;
            this.withdrawTotal = withdrawTotal;
            this.robot = robot;
        }
    }

    public Map<String, Object> audit(int requestedClubId, int days) {
        if (requestedClubId <= 0) {
            throw new ResponseStatusException(BAD_REQUEST, "请输入有效的俱乐部编号");
        }
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "对账窗口仅支持 7、14 或 30 天");
        }

        Map<String, Object> meta = mapper.findClubMeta(requestedClubId);
        if (meta == null || meta.isEmpty()) {
            throw new ResponseStatusException(NOT_FOUND, "未找到编号为 " + requestedClubId + " 的俱乐部");
        }
        int clubId = asInt(meta.get("group_id"));
        long ownerUid = asLong(meta.get("ower_id"));

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        LocalDate untilDay = today.plusDays(1L);
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(untilDay);
        LocalDateTime sinceLocal = fromDay.atStartOfDay();
        LocalDateTime untilLocal = untilDay.atStartOfDay();

        // 1. 读取名册并批量补齐玩家昵称/封禁态
        List<Map<String, Object>> rosterRows = safeList(mapper.listClubRoster(clubId, ROSTER_LIMIT));
        boolean rosterTruncated = rosterRows.size() >= ROSTER_LIMIT;
        Map<Long, MemberNode> nodes = new LinkedHashMap<>();
        for (var r : rosterRows) {
            long uid = asLong(r.get("player_id"));
            if (uid <= 0L) continue;
            nodes.put(uid, new MemberNode(
                    uid,
                    asLong(r.get("up_player_id")),
                    asInt(r.get("player_type")),
                    asInt(r.get("bonus")),
                    asLong(r.get("point_count")),
                    asLong(r.get("repository_point")),
                    asLong(r.get("changci_count")),
                    asLong(r.get("xiaohao_count")),
                    asLong(r.get("tixian_count")),
                    asInt(r.get("is_robot")) != 0));
        }
        if (ownerUid > 0L && !nodes.containsKey(ownerUid)) {
            nodes.put(ownerUid, new MemberNode(ownerUid, 0L, 0, 100, 0L, 0L, 0L, 0L, 0L, false));
        }
        if (!nodes.isEmpty()) {
            List<Long> allUids = new ArrayList<>(nodes.keySet());
            for (int i = 0; i < allUids.size(); i += 500) {
                List<Long> batch = allUids.subList(i, Math.min(allUids.size(), i + 500));
                for (var u : safeList(mapper.lookupUserProfiles(batch))) {
                    long uid = asLong(u.get("userid"));
                    MemberNode n = nodes.get(uid);
                    if (n != null) {
                        n.nickName = Objects.toString(u.get("nick_name"), "");
                        n.banned = "0".equals(Objects.toString(u.get("state"), "1"));
                    }
                }
            }
        }

        // 2. 窗口内合伙人分成入账
        long partnerProfitTotal = 0L;
        long partnerProfitRows = 0L;
        for (var p : safeList(mapper.aggregatePartnerProfit(clubId, sinceLocal, untilLocal))) {
            long pid = asLong(p.get("partner_uid"));
            long amt = asLong(p.get("profit_total"));
            long cnt = asLong(p.get("profit_rows"));
            partnerProfitTotal += amt;
            partnerProfitRows += cnt;
            MemberNode n = nodes.get(pid);
            if (n != null) n.directProfit += amt;
        }

        // 3. 构建有根合伙人树，检测环路与孤儿节点
        List<MemberNode> roots = new ArrayList<>();
        int orphanCount = 0;
        int cycleCount = 0;
        for (MemberNode n : nodes.values()) {
            if (n.uid == ownerUid || n.upUid <= 0L || n.upUid == n.uid) {
                roots.add(n);
                continue;
            }
            MemberNode parent = nodes.get(n.upUid);
            if (parent == null) {
                n.orphan = true;
                orphanCount++;
                if (ownerUid > 0L && nodes.containsKey(ownerUid) && n.uid != ownerUid) {
                    nodes.get(ownerUid).children.add(n);
                } else {
                    roots.add(n);
                }
                continue;
            }
            // 精确检测环路：仅当当前节点自身位于环上且为该环最小 UID 时打断一次，避免连坐非环后代节点并重复计数。
            boolean breakHere = false;
            Set<Long> visited = new HashSet<>();
            visited.add(n.uid);
            long minCycleUid = n.uid;
            long cur = parent.uid;
            while (cur > 0L) {
                if (cur == n.uid) {
                    if (n.uid == minCycleUid) breakHere = true;
                    break;
                }
                if (!visited.add(cur)) {
                    // 仅说明上游祖先存在环路，当前节点 n 本身不在环上，继续挂在真实父节点下
                    break;
                }
                if (cur < minCycleUid) minCycleUid = cur;
                MemberNode anc = nodes.get(cur);
                if (anc == null || anc.uid == ownerUid || anc.upUid <= 0L || anc.upUid == anc.uid) break;
                cur = anc.upUid;
            }
            if (breakHere) {
                n.cycleBroken = true;
                cycleCount++;
                roots.add(n);
            } else {
                parent.children.add(n);
            }
        }
        // 将会长置于 roots 首位
        roots.sort((a, b) -> {
            if (a.uid == ownerUid) return -1;
            if (b.uid == ownerUid) return 1;
            return Long.compare(a.uid, b.uid);
        });

        // 4. 固定分成上限稽核（先按分成表收集 config_id 再直接主键回查 t_group_gameconfig，避免全局尾窗漏查老俱乐部）
        Map<Integer, Map<Long, int[]>> sharesByConfig = new HashMap<>();
        for (var d : safeList(mapper.listClubDistributions(clubId))) {
            int cid = asInt(d.get("config_id"));
            long uid = asLong(d.get("uid"));
            sharesByConfig.computeIfAbsent(cid, k -> new HashMap<>())
                    .put(uid, new int[]{asInt(d.get("fixed_share")), asInt(d.get("extra_share"))});
        }
        Map<Integer, ConfigCap> configCaps = new LinkedHashMap<>();
        List<Map<String, Object>> cfgRows = sharesByConfig.isEmpty()
                ? List.of()
                : safeList(mapper.lookupClubGameConfigsByIds(clubId, sharesByConfig.keySet()));
        if (cfgRows.isEmpty() && !sharesByConfig.isEmpty()) {
            cfgRows = safeList(mapper.listClubGameConfigs(clubId, CONFIG_SCAN_LIMIT));
        }
        for (var cfg : cfgRows) {
            int cid = asInt(cfg.get("id"));
            int lvl = asInt(cfg.get("level"));
            String cname = Objects.toString(cfg.get("name"), "玩法#" + cid);
            int[] lim = parseConfigLimits(Objects.toString(cfg.get("config"), "{}"));
            configCaps.put(cid, new ConfigCap(cid, lvl, cname, lim[0], lim[1]));
        }

        List<Map<String, Object>> capViolations = new ArrayList<>();
        for (var entry : sharesByConfig.entrySet()) {
            int configId = entry.getKey();
            ConfigCap cap = configCaps.get(configId);
            int tplBase = cap == null ? Integer.MAX_VALUE : cap.baseCap();
            int tplExtra = cap == null ? Integer.MAX_VALUE : cap.extraCap();
            Map<Long, int[]> cfgShares = entry.getValue();
            for (var ue : cfgShares.entrySet()) {
                long uid = ue.getKey();
                int fixedShare = ue.getValue()[0];
                int extraShare = ue.getValue()[1];
                MemberNode node = nodes.get(uid);
                if (node == null || uid == ownerUid) continue;

                int allowedBase = tplBase;
                int allowedExtra = tplExtra;
                long parentUid = node.upUid;
                Set<Long> seenAnc = new HashSet<>();
                seenAnc.add(uid);
                while (parentUid > 0L && parentUid != ownerUid && seenAnc.add(parentUid)) {
                    MemberNode anc = nodes.get(parentUid);
                    if (anc == null) break;
                    int[] ancShare = cfgShares.get(parentUid);
                    if (ancShare != null) {
                        allowedBase = Math.min(allowedBase, ancShare[0]);
                        allowedExtra = Math.min(allowedExtra, ancShare[1]);
                    } else if (cap != null) {
                        // 与 ClubDistributions.java 对齐：祖先无显式固定分成时，百分比模式亦需按比例继承基础上限且额外分成归零
                        int pct = Math.max(0, Math.min(100, anc.bonusPct));
                        int inherited = (int) ((long) tplBase * pct / 100L);
                        allowedBase = Math.min(allowedBase, inherited);
                        allowedExtra = 0;
                    }
                    parentUid = anc.upUid;
                }
                if (fixedShare > allowedBase || extraShare > allowedExtra) {
                    node.capViolationCount++;
                    Map<String, Object> v = new LinkedHashMap<>();
                    v.put("configId", configId);
                    v.put("configName", cap == null ? ("模板#" + configId) : cap.name());
                    v.put("uid", uid);
                    v.put("nickName", node.nickName);
                    v.put("parentUid", node.upUid);
                    v.put("fixedShare", fixedShare);
                    v.put("allowedBase", allowedBase == Integer.MAX_VALUE ? -1 : allowedBase);
                    v.put("extraShare", extraShare);
                    v.put("allowedExtra", allowedExtra == Integer.MAX_VALUE ? -1 : allowedExtra);
                    v.put("reason", fixedShare > allowedBase ? "基础分成超过上级/模板上限" : "附加分成超过上级/模板上限");
                    capViolations.add(v);
                }
            }
        }

        // 5. DFS 计算深度与子树聚合指标，扁平化为前序拓扑数组（供表格与 CSV 展示）
        int[] maxDepthRef = {0};
        Set<Long> dfsVisited = new HashSet<>();
        for (MemberNode root : roots) {
            rollUp(root, 0, dfsVisited, maxDepthRef);
        }
        List<Map<String, Object>> flatTree = new ArrayList<>(nodes.size());
        Set<Long> emitVisited = new HashSet<>();
        for (MemberNode root : roots) {
            emitPreOrder(root, flatTree, emitVisited);
        }
        // 确保极少数游离节点也能输出
        for (MemberNode n : nodes.values()) {
            if (!emitVisited.contains(n.uid)) emitPreOrder(n, flatTree, emitVisited);
        }

        // 6. 四方清分对账：bill vs debit(含未投影卡单) vs xiaohao_history vs vault_receipt / handle_history
        Map<String, Object> billAgg = mapper.summarizeWindowBills(clubId, fromSec, untilSec);
        Map<String, Object> debitAgg = mapper.summarizeWindowDebits(clubId, fromSec, untilSec);
        Map<String, Object> receiptAgg = mapper.summarizeVaultReceipts(clubId, fromSec, untilSec);
        List<Map<String, Object>> vaultHistRows = safeList(
                mapper.summarizeVaultHistoryByType(clubId, fromSec, untilSec, VAULT_SCAN_LIMIT));

        long billCount = billAgg == null ? 0L : asLong(billAgg.get("bill_count"));
        long billFeeTotal = billAgg == null ? 0L : asLong(billAgg.get("bill_fee_total"));
        long debitCount = debitAgg == null ? 0L : asLong(debitAgg.get("debit_count"));
        long baseFeeTotal = debitAgg == null ? 0L : asLong(debitAgg.get("base_fee_total"));
        long addFeeTotal = debitAgg == null ? 0L : asLong(debitAgg.get("additional_fee_total"));
        long debitFeeTotal = baseFeeTotal + addFeeTotal;
        long unprojectedCount = debitAgg == null ? 0L : asLong(debitAgg.get("unprojected_count"));
        long unprojectedFee = debitAgg == null ? 0L : asLong(debitAgg.get("unprojected_fee"));
        long billDebitDiff = billFeeTotal - debitFeeTotal;

        long receiptCount = receiptAgg == null ? 0L : asLong(receiptAgg.get("receipt_count"));
        long receiptTotal = receiptAgg == null ? 0L : asLong(receiptAgg.get("receipt_total"));

        Map<Integer, Map<String, Object>> vaultByType = new LinkedHashMap<>();
        long vaultClearedHistoryTotal = 0L;
        long vaultDepositTotal = 0L;
        long vaultWithdrawTotal = 0L;
        long vaultHundredTotal = 0L;
        boolean vaultHistoryTruncated = mapper.countVaultHistoryTail(VAULT_SCAN_LIMIT) >= VAULT_SCAN_LIMIT;
        for (var vh : vaultHistRows) {
            int t = asInt(vh.get("handle_type"));
            long cnt = asLong(vh.get("row_count"));
            long pts = asLong(vh.get("point_total"));
            if (t == 0) vaultWithdrawTotal += pts;
            else if (t == 1) vaultDepositTotal += pts;
            else if (t == 2) vaultHundredTotal += pts;
            else if (t == 3) vaultClearedHistoryTotal += pts;
            vaultByType.put(t, Map.of(
                    "type", t,
                    "label", vaultHandleLabel(t),
                    "count", cnt,
                    "points", pts));
        }
        long vaultClearDiff = receiptTotal - vaultClearedHistoryTotal;

        List<Map<String, Object>> reconChecks = List.of(
                reconItem("bill_vs_debit", "斗牛账单总额 vs 扣费明细总额", billFeeTotal, debitFeeTotal, billDebitDiff,
                        billDebitDiff == 0L ? "ok" : "mismatch",
                        billDebitDiff == 0L ? "账单与扣费明细完全一致" : "存在账单与明细差额，请核查对局结算回执"),
                reconItem("unprojected_debits", "未投影卡单（projected=0）", unprojectedCount, 0L, unprojectedFee,
                        unprojectedCount == 0L ? "ok" : "warn",
                        unprojectedCount == 0L ? "所有扣费均已投影入账" : ("有 " + unprojectedCount + " 笔扣费尚未投影")),
                reconItem("bill_vs_profit", "窗口扣费总额 vs 合伙人分成入账", billFeeTotal, partnerProfitTotal, billFeeTotal - partnerProfitTotal,
                        (billFeeTotal == 0L || partnerProfitTotal <= billFeeTotal) ? "ok" : "warn",
                        "含俱乐部留存/跨玩法历史分成口径，仅供参考比对"),
                reconItem("vault_clear_recon", "会长清分回执 vs 存取历史(type=3)", receiptTotal, vaultClearedHistoryTotal, vaultClearDiff,
                        vaultClearDiff == 0L ? "ok" : (vaultHistoryTruncated ? "info" : "warn"),
                        vaultClearDiff == 0L ? "清分回执与历史记录一致"
                                : (vaultHistoryTruncated ? "历史表触达2万条尾窗上限，可能含早期清分差异" : "清分回执与历史流水存在差额"))
        );

        int partnerCount = 0;
        long totalVaultPoints = 0L;
        int bannedCount = 0;
        for (MemberNode n : nodes.values()) {
            if (n.playerType == 2) partnerCount++;
            if (n.banned) bannedCount++;
            totalVaultPoints += Math.max(0L, n.vaultPoint);
        }

        Map<String, Object> clubInfo = new LinkedHashMap<>();
        clubInfo.put("groupId", clubId);
        clubInfo.put("showGroupId", asLong(meta.get("show_group_id")));
        clubInfo.put("groupName", Objects.toString(meta.get("group_name"), ""));
        clubInfo.put("ownerUid", ownerUid);
        clubInfo.put("ownerName", nodes.containsKey(ownerUid) ? nodes.get(ownerUid).nickName : "");
        clubInfo.put("pointPool", asLong(meta.get("point_pool")));
        clubInfo.put("profitClubCount", asLong(meta.get("profit_club_count")));
        clubInfo.put("choushuiCount", asLong(meta.get("choushui_count")));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("days", days);
        summary.put("memberCount", nodes.size());
        summary.put("partnerCount", partnerCount);
        summary.put("maxDepth", maxDepthRef[0]);
        summary.put("orphanCount", orphanCount);
        summary.put("cycleCount", cycleCount);
        summary.put("bannedMembers", bannedCount);
        summary.put("totalVaultPoints", totalVaultPoints);
        summary.put("capViolationCount", capViolations.size());
        summary.put("rosterTruncated", rosterTruncated);
        summary.put("vaultHistoryTruncated", vaultHistoryTruncated);
        summary.put("billCount", billCount);
        summary.put("billFeeTotal", billFeeTotal);
        summary.put("debitCount", debitCount);
        summary.put("debitFeeTotal", debitFeeTotal);
        summary.put("unprojectedCount", unprojectedCount);
        summary.put("partnerProfitTotal", partnerProfitTotal);
        summary.put("partnerProfitRows", partnerProfitRows);
        summary.put("receiptCount", receiptCount);
        summary.put("receiptTotal", receiptTotal);
        summary.put("vaultDepositTotal", vaultDepositTotal);
        summary.put("vaultWithdrawTotal", vaultWithdrawTotal);
        summary.put("vaultHundredTotal", vaultHundredTotal);
        summary.put("vaultClearedHistoryTotal", vaultClearedHistoryTotal);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", fromDay.toString());
        out.put("to", today.toString());
        out.put("days", days);
        out.put("club", clubInfo);
        out.put("summary", summary);
        out.put("treeRows", flatTree);
        out.put("capViolations", capViolations);
        out.put("reconciliation", reconChecks);
        out.put("vaultBreakdown", new ArrayList<>(vaultByType.values()));
        return out;
    }

    @SuppressWarnings("unchecked")
    public void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        if ("violations".equals(section.strip())) {
            CsvExport.writeRow(out, "模板ID", "玩法模板", "成员UID", "昵称", "上级UID",
                    "基础分成", "基础上限", "附加分成", "附加上限", "越界原因");
            for (var r : (List<Map<String, Object>>) data.getOrDefault("capViolations", List.of())) {
                CsvExport.writeRow(out, r.get("configId"), r.get("configName"), r.get("uid"), r.get("nickName"),
                        r.get("parentUid"), r.get("fixedShare"), r.get("allowedBase"),
                        r.get("extraShare"), r.get("allowedExtra"), r.get("reason"));
            }
            return;
        }
        if ("reconciliation".equals(section.strip())) {
            CsvExport.writeRow(out, "核对项编码", "核对维度", "左口径数值", "右口径数值", "差额", "状态", "说明");
            for (var r : (List<Map<String, Object>>) data.getOrDefault("reconciliation", List.of())) {
                CsvExport.writeRow(out, r.get("key"), r.get("label"), r.get("leftValue"), r.get("rightValue"),
                        r.get("diff"), r.get("status"), r.get("note"));
            }
            return;
        }
        CsvExport.writeRow(out, "层级深度", "成员UID", "昵称", "角色", "上级UID", "分成比例(%)",
                "直属成员数", "子树总人数", "子树合伙人数", "个人保险箱积分", "子树保险箱总积分",
                "窗口直属分成", "窗口子树分成", "分成越界数", "结构异常");
        for (var r : (List<Map<String, Object>>) data.getOrDefault("treeRows", List.of())) {
            CsvExport.writeRow(out, r.get("depth"), r.get("uid"), r.get("nickName"), r.get("roleLabel"),
                    r.get("parentUid"), r.get("bonusPct"), r.get("directChildren"), r.get("subtreeMembers"),
                    r.get("subtreePartners"), r.get("vaultPoint"), r.get("subtreeVaultPoints"),
                    r.get("directProfit"), r.get("subtreeProfit"), r.get("capViolationCount"), r.get("anomaly"));
        }
    }

    private void rollUp(MemberNode node, int depth, Set<Long> visited, int[] maxDepthRef) {
        if (!visited.add(node.uid)) return;
        node.depth = depth;
        if (depth > maxDepthRef[0]) maxDepthRef[0] = depth;
        node.subtreeMembers = 1;
        node.subtreePartners = node.playerType == 2 ? 1 : 0;
        node.subtreeVaultPoints = Math.max(0L, node.vaultPoint);
        node.subtreeProfit = node.directProfit;
        node.children.sort((a, b) -> {
            int cmp = Integer.compare(roleSortOrder(a.playerType), roleSortOrder(b.playerType));
            if (cmp != 0) return cmp;
            return Long.compare(b.directProfit, a.directProfit);
        });
        for (MemberNode ch : node.children) {
            rollUp(ch, depth + 1, visited, maxDepthRef);
            node.subtreeMembers += ch.subtreeMembers;
            node.subtreePartners += ch.subtreePartners;
            node.subtreeVaultPoints += ch.subtreeVaultPoints;
            node.subtreeProfit += ch.subtreeProfit;
        }
    }

    private void emitPreOrder(MemberNode node, List<Map<String, Object>> out, Set<Long> visited) {
        if (!visited.add(node.uid)) return;
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("uid", node.uid);
        row.put("nickName", node.nickName);
        row.put("parentUid", node.upUid);
        row.put("playerType", node.playerType);
        row.put("roleLabel", roleLabel(node.playerType));
        row.put("depth", node.depth);
        row.put("bonusPct", node.bonusPct);
        row.put("directChildren", node.children.size());
        row.put("subtreeMembers", node.subtreeMembers);
        row.put("subtreePartners", node.subtreePartners);
        row.put("pointCount", node.pointCount);
        row.put("vaultPoint", node.vaultPoint);
        row.put("subtreeVaultPoints", node.subtreeVaultPoints);
        row.put("directProfit", node.directProfit);
        row.put("subtreeProfit", node.subtreeProfit);
        row.put("roundCount", node.roundCount);
        row.put("banned", node.banned);
        row.put("robot", node.robot);
        row.put("capViolationCount", node.capViolationCount);
        String anomaly = node.cycleBroken ? "环路已打断" : (node.orphan ? "上级缺失(孤儿)" : (node.capViolationCount > 0 ? "分成越界" : ""));
        row.put("anomaly", anomaly);
        out.add(row);
        for (MemberNode ch : node.children) {
            emitPreOrder(ch, out, visited);
        }
    }

    private static Map<String, Object> reconItem(String key, String label, long left, long right, long diff, String status, String note) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("leftValue", left);
        m.put("rightValue", right);
        m.put("diff", diff);
        m.put("status", status);
        m.put("note", note);
        return m;
    }

    private static int[] parseConfigLimits(String config) {
        try {
            JsonNode fields = JSON.readTree(config == null || config.isBlank() ? "{}" : config);
            int mode = parseConfigInt(fields, "rateOrConstant", 1);
            BigDecimal rate = parseConfigDec(fields, "profit", 0);
            int base = 0;
            if (mode == 2) {
                base = rate.movePointRight(2).intValue();
            } else if (mode == 1 && rate.signum() > 0) {
                base = Integer.MAX_VALUE;
            } else if (mode == 3) {
                String sec = readConfigText(fields, "secConstant", "");
                for (String tier : sec.split(",")) {
                    if (!tier.isBlank()) {
                        String[] parts = tier.split("-");
                        if (parts.length >= 3) base = Math.max(base, Integer.parseInt(parts[2].trim()));
                    }
                }
            }
            int extra = Math.max(0, parseConfigInt(fields, "additionalPoint", 0));
            return new int[]{Math.max(0, base), extra};
        } catch (Exception ignored) {
            return new int[]{Integer.MAX_VALUE, Integer.MAX_VALUE};
        }
    }

    private static String readConfigText(JsonNode fields, String key, String fallback) {
        JsonNode n = fields.path(key);
        if (n.isObject()) n = n.path("optionValue");
        String t = n.asText("").trim();
        return t.isEmpty() ? fallback : t;
    }

    private static BigDecimal parseConfigDec(JsonNode fields, String key, int fallback) {
        return new BigDecimal(readConfigText(fields, key, Integer.toString(fallback)));
    }

    private static int parseConfigInt(JsonNode fields, String key, int fallback) {
        return parseConfigDec(fields, key, fallback).intValue();
    }

    private static int roleSortOrder(int t) {
        return switch (t) {
            case 0 -> 0;
            case 1 -> 1;
            case 2 -> 2;
            default -> 3;
        };
    }

    private static String roleLabel(int t) {
        return switch (t) {
            case 0 -> "盟主";
            case 1 -> "管理员";
            case 2 -> "合伙人";
            case 4 -> "原盟主";
            case 5 -> "原管理员";
            default -> "普通成员";
        };
    }

    public static String vaultHandleLabel(int t) {
        return switch (t) {
            case 0 -> "取出/合伙人提现";
            case 1 -> "存入保险箱";
            case 2 -> "提取百人奖池";
            case 3 -> "会长清分";
            default -> "类型#" + t;
        };
    }

    private static int asInt(Object v) {
        if (v instanceof Number n) return n.intValue();
        if (v == null) return 0;
        try { return Integer.parseInt(v.toString().strip()); } catch (NumberFormatException e) { return 0; }
    }

    private static long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v == null) return 0L;
        try { return Long.parseLong(v.toString().strip()); } catch (NumberFormatException e) { return 0L; }
    }

    private static <T> List<T> safeList(List<T> in) {
        return in == null ? List.of() : in;
    }
}

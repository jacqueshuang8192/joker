package com.j.joker.service.player;

import com.j.joker.mapper.TSecUserMapper;
import com.j.joker.mapper.TUserMapper;
import com.j.joker.utils.IDCardUtil;
import com.j.joker.utils.InfServerException;
import org.apache.commons.codec.digest.DigestUtils;
import java.util.List;
import java.util.Objects;
import com.j.joker.datasource.FlexStore;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AgentRegistration {
    public record Status(boolean registered, boolean eligible, String loginName, long boundPlayers) {
        public Status(boolean registered, boolean eligible) {
            this(registered, eligible, "", 0L);
        }
    }

    private final FlexStore db;
    private final TUserMapper users;
    private final TSecUserMapper agents;
    private final boolean pureJava;

    public AgentRegistration(FlexStore db, TUserMapper users, TSecUserMapper agents,
            @Value("${JOKER_PURE_JAVA:false}") boolean pureJava) {
        this.db = db;
        this.users = users;
        this.agents = agents;
        this.pureJava = pureJava;
    }

    private List<Row> agentRows(long uid) {
        // 历史数据有两种关联方式。若已填写 userid，则以明确归属的玩家为准。
        var legacyId = field("id").eq(uid).and(field("userid").isNull().or(field("userid").eq(0)));
        return db.rows(select("ims_tpuser", "id", "username").where(field("userid").eq(uid).or(legacyId)));
    }

    private List<String> agentNames(long uid) {
        return agentRows(uid).stream().map(row -> row.getString("username")).toList();
    }

    private List<Long> paidOrders(long uid) {
        // 使用下单时保存的类别。商品下架、改类或改价均不会改变已付订单的资格。
        return db.rows(select("ims_tporders", "orderid").where(field("player_id").eq(uid))
                        .and(field("good_type").eq(3)).and(field("ordersstatus").eq(1))
                        .orderBy(field("orderid").asc()).limit(1))
                .stream().map(row -> row.getLong("orderid")).toList();
    }

    public boolean registered(long uid) {
        return !agentNames(uid).isEmpty();
    }

    @Transactional(readOnly = true)
    public Status status(long uid) {
        var rows = agentRows(uid);
        boolean registered = !rows.isEmpty();
        String loginName = registered ? Objects.toString(rows.getFirst().getString("username"), "") : "";
        long invitedCount = db.count(QueryWrapper.create().from("t_yaoqing_bangding").where(field("promoter_id").eq(uid)));
        long agentMemberCount = 0L;
        if (registered) {
            List<Long> agentIds = rows.stream().map(r -> r.getLong("id")).filter(Objects::nonNull).toList();
            if (!agentIds.isEmpty()) {
                agentMemberCount = db.count(QueryWrapper.create().from("t_user").where(field("agent_id").in(agentIds)));
            }
        }
        return new Status(registered, !registered && !paidOrders(uid).isEmpty(), loginName, Math.max(invitedCount, agentMemberCount));
    }

    public void checkPurchase(long uid, String category, int count) {
        if (!pureJava) return;
        if (category == null || !List.of("0","1","3").contains(category))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持该商品类型");
        if (!"3".equals(category)) return;
        if (count != 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每次可购买一份代理礼包");
        Status current = status(uid);
        if (current.registered() || current.eligible())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已经取得代理资格");
    }

    @Transactional(rollbackFor = Exception.class)
    public void register(long uid, String loginName, String password, String phone) throws Exception {
        registerInternal(uid, loginName, password, phone, false);
    }

    /** 运营管理员授权直开代理账号（跳过线上礼包订单限制，但保留账号/手机/唯一性校验）。 */
    @Transactional(rollbackFor = Exception.class)
    public void registerByAdmin(long uid, String loginName, String password, String phone) throws Exception {
        registerInternal(uid, loginName, password, phone, true);
    }

    private static final Object[] LOGIN_LOCK_STRIPES = new Object[256];
    static {
        for (int i = 0; i < LOGIN_LOCK_STRIPES.length; i++) LOGIN_LOCK_STRIPES[i] = new Object();
    }

    private void registerInternal(long uid, String loginName, String password, String phone, boolean adminBypassOrder) throws Exception {
        if (loginName == null || password == null || phone == null
                || !loginName.matches("[a-zA-Z0-9_]{3,32}") || password.length()<6 || password.length()>64)
            throw new InfServerException("1","代理账号或密码长度无效");
        if (!IDCardUtil.isChinaPhoneLegal(phone)) throw new InfServerException("1","请输入正确的手机号码");
        String lockKey = loginName.toLowerCase(java.util.Locale.ROOT);
        Object nameLock = LOGIN_LOCK_STRIPES[Math.floorMod(lockKey.hashCode(), LOGIN_LOCK_STRIPES.length)];
        synchronized (nameLock) {
            if (users.lockUser(uid) == null) throw new InfServerException("1","玩家不存在");
            var existing = agentNames(uid);
            if (!existing.isEmpty()) {
                if (existing.contains(loginName)) return;
                throw new InfServerException("1","已登记其他代理账号");
            }
            if (pureJava && !adminBypassOrder) {
                var orders = paidOrders(uid);
                if (orders.isEmpty()) throw new InfServerException("1","请先购买代理礼包并等待支付到账");
                // 与代理账号一起提交。数据库唯一键还会裁决不同玩家同时申请同一登录名的情况。
                try {
                    db.insert("joker_agent_registration", Row.of("uid", uid).set("login_name", loginName)
                            .set("order_id", orders.getFirst()));
                } catch (DuplicateKeyException duplicate) {
                    throw new InfServerException("1","代理资格或登录名已使用");
                }
            } else if (pureJava) {
                if (!db.rows(select("joker_agent_registration", "uid").where(field("login_name").eq(loginName)).limit(1)).isEmpty()) {
                    throw new InfServerException("1","此用户名已经被使用");
                }
            }
            if (!db.rows(select("ims_tpuser", "id").where(field("username").eq(loginName)).limit(1).forUpdate()).isEmpty())
                throw new InfServerException("1","此用户名已经被使用");
            var user = users.findById(uid);
            long parent = user.getAgentId() == null ? 1 : user.getAgentId();
            // 纯 Java 模式直接写入加盐 PBKDF2，避免弱 MD5 落地与时序侧信道；兼容模式保留旧 MD5 格式。
            var digest = pureJava
                    ? ("pbkdf2:" + com.j.joker.operations.OperatorAccounts.encode(password))
                    : DigestUtils.md5Hex(password);
            try {
                agents.insertIntoImsTpUser(uid, uid, loginName, digest, phone, user.getWechat(),
                        user.getSmallIcon(), user.getNickName(), parent);
            } catch (DuplicateKeyException conflict) {
                // 旧后台可独立分配代理主键。如果别人的代理号恰好等于该 UID，保留旧行，
                // 纯 Java 用自增代理号并继续通过 userid 关联。原生按 UID 查主键，保持原业务拒绝。
                var owners = db.rows(select("ims_tpuser", "userid").where(field("id").eq(uid)).forUpdate());
                Long owner = owners.isEmpty() ? null : owners.getFirst().getLong("userid");
                if (owner == null || owner == 0 || owner == uid)
                    throw conflict;
                if (!pureJava) throw new InfServerException("1","该编号已登记代理账号");
                agents.insertIntoImsTpUser(null, uid, loginName, digest, phone, user.getWechat(),
                        user.getSmallIcon(), user.getNickName(), parent);
            }
        }
    }
}

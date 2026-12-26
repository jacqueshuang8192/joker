import com.j.joker.service.player.RegistrationAssets;
import com.j.joker.datasource.FlexStore;
import com.mybatisflex.core.datasource.FlexDataSource;
import com.mybatisflex.spring.FlexSqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 从已运行的 V21 业务库升级，校验工单、总表及分表余额的兼容性。 */
public class FlywayUpgradeCheck {
    private static Flyway target(DriverManagerDataSource source, String version) {
        // 使用镜像 JAR 中的同一套迁移。临时库先停在旧版，再模拟正式升级。
        return Flyway.configure().dataSource(source).target(version).cleanDisabled(true).load();
    }

    public static void main(String[] args) throws Exception {
        var source = new DriverManagerDataSource(
                "jdbc:mysql://upgrade-mysql:3306/joker_upgrade?useSSL=false&characterEncoding=UTF-8",
                "joker_upgrade", System.getenv("MYSQL_PASSWORD"));
        var db = new JdbcTemplate(source);
        var old = target(source, "21");
        require(old.migrate().migrationsExecuted == 21, "旧库未完整启动到 V21");

        db.update("""
                INSERT INTO t_user(userid,nick_name,card_count,point,gift_gold,gift_gold_count,
                yaoqing_roomcards,joker_card_sql) VALUES(731,'历史玩家',11,12,13,14,15,1)""");
        db.update("INSERT INTO bullfight_gameinfo(mid,money,chip) VALUES(731,16,17)");
        db.update("INSERT INTO bullfight_gameinfo1(mid,money,chip,money_repository) VALUES(731,20,21,22)");
        db.update("""
                INSERT INTO joker_ops_case(id,uid,room_code,category,description,state,resolution,opened_by,resolved_by)
                VALUES(41,731,12345678,'结算争议','历史描述','resolved','旧结论','support','admin'),
                      (42,731,NULL,'账号申诉','无房号工单','open',NULL,'support',NULL)""");

        // 历史代理商品订单已付款；升级不能再发一次房卡或将未付款的订单计为资格。
        db.update("""
                INSERT INTO ims_tporders(order_no,player_id,good_type,ordersstatus)
                VALUES('upgrade-agent-paid',731,3,1),('upgrade-agent-pending',731,3,0)""");

        db.update("INSERT INTO ims_tpcard(userid,money,surplus) VALUES(731,225,125),(731,300,150)");
        // 验证扩展回执字段时，过去的兑换仍能按原订单号和期末余额查到。
        db.update("""
                INSERT INTO joker_chip_purchase(game_id,uid,request_id,activity,wanted,bring_amount,accepted,chips_after,money_after)
                VALUES(1,731,'old-chip-purchase',0,10,0,1,25,300)""");
        db.update("INSERT INTO joker_wechat_account(app_id,open_id,uid) VALUES('legacy-app','legacy-open',731)");
        // 旧归档可含相同兑换码、缺失状态以及同一天的多份代理日报。
        db.update("""
                INSERT INTO t_exchange_history(user_id,goods_name,exchange_code,status)
                VALUES(731,'旧待领','legacy-duplicate',0),(731,'旧已发','legacy-duplicate',1),
                      (731,'旧确认',NULL,2),(731,'待核实',NULL,NULL)""");
        db.update("""
                INSERT INTO ims_tpagentgoldreport(agent_id,date,order_count,surplus)
                VALUES(731,'2025-01-09',2,12),(731,'2025-01-09',3,25)""");
        var upgrade = target(source, "latest");
        int pending = upgrade.info().pending().length;
        require(pending > 0 && upgrade.migrate().migrationsExecuted == pending, "未执行全部待升级迁移");
        require(upgrade.validateWithResult().validationSuccessful, "已有迁移的校验和发生变化");
        require(upgrade.migrate().migrationsExecuted == 0, "重复启动不应再次应用迁移");
        require(rows(db, """
                SELECT COUNT(*) FROM joker_ops_case WHERE id=41 AND uid=731 AND room_code='12345678'
                AND room_kind='friend' AND category='结算争议' AND description='历史描述' AND state='resolved'
                AND resolution='旧结论' AND opened_by='support' AND resolved_by='admin'""") == 1, "旧房号工单丢失");
        require(rows(db, """
                SELECT COUNT(*) FROM joker_ops_case WHERE id=42 AND room_code IS NULL AND state='open'
                AND room_kind='friend' AND resolution IS NULL""") == 1, "无房号工单丢失");
        require(rows(db, """
                SELECT COUNT(*) FROM t_user WHERE userid=731 AND card_count=11 AND point=12 AND gift_gold=13
                AND gift_gold_count=14 AND yaoqing_roomcards=15 AND joker_card_sql=1""") == 1, "玩家资产变更");
        require(rows(db, "SELECT COUNT(*) FROM bullfight_gameinfo WHERE mid=731 AND money=16 AND chip=17")==1,
                "游戏总表变更");
        require(rows(db, """
                SELECT COUNT(*) FROM bullfight_gameinfo1 WHERE mid=731 AND money=20 AND chip=21
                AND money_repository=22""") == 1, "玩家分表资产被覆盖");
        require(rows(db, "SELECT COUNT(*) FROM joker_club_distribution") == 0 &&
                rows(db, "SELECT COUNT(*) FROM joker_club_vault_receipt") == 0, "旧联盟应沿用原分成");
        require(rows(db, "SELECT COUNT(*) FROM ims_tpcard WHERE userid=731 AND joker_order_id IS NULL AND (money,surplus) IN ((225,125),(300,150))")==2,
                "历史房卡分销流水被改写或错误关联了新订单");
        require(rows(db, "SELECT COUNT(*) FROM ims_tporders WHERE player_id=731 AND good_type=3 AND ordersstatus=1") == 1,
                "历史代理商品的付款状态变更");
        require(rows(db, """
                SELECT COUNT(*) FROM joker_chip_purchase WHERE uid=731 AND request_id='old-chip-purchase'
                AND chips_after=25 AND money_after=300 AND rebate_activity=0 AND rebate_owner=0
                AND rebate_gold=0 AND rebate_time IS NULL""") == 1, "历史兑换余额或收益归属发生变化");
        require(rows(db, "SELECT COUNT(*) FROM joker_room_owner_rebate_policy WHERE id=1 AND rate_percent=0") == 1,
                "升级后不应自行开启房主返利");
        require(rows(db, "SELECT COUNT(*) FROM joker_wechat_account WHERE app_id='legacy-app' AND open_id='legacy-open' AND uid=731") == 1,
                "升级后微信账号绑定发生变化");
        require(rows(db, "SELECT COUNT(*) FROM joker_wechat_config WHERE id=1 AND mode='official' AND relay_scope='profile'") == 1,
                "升级后微信登录配置未正确初始化");
        require(rows(db, "SELECT COUNT(*) FROM joker_support_config WHERE id=1 AND enabled=1 AND online_chat_enabled=1 AND ticket_enabled=1") == 1,
                "升级后在线客服与工单配置未正确初始化");
        require(rows(db, "SELECT COUNT(*) FROM joker_ops_case WHERE id=41 AND title='' AND player_unread=0 AND staff_unread=0 AND last_activity_at IS NOT NULL") == 1,
                "旧工单升级后扩展字段默认值异常");
        require(rows(db, "SELECT COUNT(*) FROM joker_support_quick_reply") >= 6,
                "升级后默认客服快捷回复未初始化");
        require(rows(db, "SELECT COUNT(*) FROM joker_chip_redemption") == 0,
                "升级后筹码兑回表初始应为空");
        require(rows(db, """
                SELECT COUNT(*) FROM t_exchange_history WHERE user_id=731
                AND fulfilled_by IS NULL AND fulfilled_at IS NULL
                AND ((goods_name='旧待领' AND exchange_code='legacy-duplicate' AND status=0)
                  OR (goods_name='旧已发' AND exchange_code='legacy-duplicate' AND status=1)
                  OR (goods_name='旧确认' AND exchange_code IS NULL AND status=2)
                  OR (goods_name='待核实' AND exchange_code IS NULL AND status IS NULL))""") == 4,
                "历史兑换状态、兑换码或核销记录发生变化");
        require(rows(db, """
                SELECT COUNT(*) FROM ims_tpagentgoldreport WHERE agent_id=731 AND date='2025-01-09'
                AND (order_count,surplus) IN ((2,12),(3,25))""") == 2, "历史代理日报被覆盖");
        var factory = new FlexSqlSessionFactoryBean();
        factory.setDataSource(new FlexDataSource("upgrade", source));
        var assets = new RegistrationAssets(new FlexStore(new SqlSessionTemplate(factory.getObject())));
        require(assets.current().equals(
                new RegistrationAssets.Values(9999,9999,9999,9999,9999,9999)), "新注册默认资产不兼容");
        System.out.printf("已验证 V21 升级至 V%s 和重复启动，旧工单、玩家资产、微信绑定、积分兑换与原代理日报均已保留。%n",
                upgrade.info().current().getVersion());
    }

    private static int rows(JdbcTemplate db, String sql) {
        return db.queryForObject(sql, Integer.class);
    }

    private static void require(boolean valid,String message) {
        if(!valid) throw new AssertionError(message);
    }
}

package com.j.joker.service.player;

import com.j.joker.model.TUser;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 注册时从一条数据库记录读取所有初始值，避免一次注册混用两版配置。 */
@Service
public class RegistrationAssets {
    public record Values(int roomCards, int coins, int accountPoints, int claimableIncome, int totalIncome,
                         int referralCards) {
        void apply(TUser user) {
            user.setCardCount(roomCards);
            user.setPoint(accountPoints);
            user.setGiftGold(claimableIncome);
            user.setGiftGoldCount(totalIncome);
            user.setYaoqingRoomcards(referralCards);
        }
    }

    private final JdbcTemplate db;

    public RegistrationAssets(@Qualifier("flexDataSource") DataSource source) {
        db = new JdbcTemplate(source);
    }

    public Values current() {
        return db.queryForObject("""
                SELECT room_cards,coins,account_points,claimable_income,total_income,referral_cards
                FROM joker_registration_assets WHERE id=1""",
                (row, index) -> new Values(row.getInt(1), row.getInt(2), row.getInt(3), row.getInt(4),
                        row.getInt(5), row.getInt(6)));
    }

    public void save(Values values) {
        db.update("""
                UPDATE joker_registration_assets SET room_cards=?,coins=?,account_points=?,claimable_income=?,
                total_income=?,referral_cards=? WHERE id=1""", values.roomCards(), values.coins(),
                values.accountPoints(), values.claimableIncome(), values.totalIncome(), values.referralCards());
    }
}

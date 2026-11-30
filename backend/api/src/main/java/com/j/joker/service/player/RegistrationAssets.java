package com.j.joker.service.player;

import com.j.joker.model.TUser;
import com.j.joker.datasource.FlexStore;
import com.mybatisflex.core.row.Row;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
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

    private static final String TABLE = "joker_registration_assets";
    private final FlexStore store;

    public RegistrationAssets(FlexStore store) {
        this.store = store;
    }

    public Values current() {
        var row = store.one(select(TABLE, "room_cards", "coins", "account_points", "claimable_income",
                "total_income", "referral_cards").where(field("id").eq(1)));
        return new Values(row.getInt("room_cards", 0), row.getInt("coins", 0), row.getInt("account_points", 0),
                row.getInt("claimable_income", 0), row.getInt("total_income", 0), row.getInt("referral_cards", 0));
    }

    public void save(Values values) {
        var row = Row.of("room_cards", values.roomCards()).set("coins", values.coins())
                .set("account_points", values.accountPoints()).set("claimable_income", values.claimableIncome())
                .set("total_income", values.totalIncome()).set("referral_cards", values.referralCards());
        store.update(TABLE, row, field("id").eq(1));
    }
}

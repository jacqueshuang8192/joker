package com.j.joker.vo.response.gold;

/**
 * Created by muzi on 30/11/2017.
 */
public class pickUpGoldVo {

    private Long playerId;

    private Long goldCount;

    private String date;

    public Long getPlayerId() {
        return playerId;
    }

    public void setPlayerId(Long playerId) {
        this.playerId = playerId;
    }

    public Long getGoldCount() {
        return goldCount;
    }

    public void setGoldCount(Long goldCount) {
        this.goldCount = goldCount;
    }

    public String getDate() {
        return date;
    }

    public void setDate(String date) {
        this.date = date;
    }
}

package com.j.joker.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.session.ResultHandler;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 按行读取联盟报表，避免一次加载整年的牌局和结算明细。 */
public interface ClubManagementMapper {
    record Member(int uid, int parent, Integer role, String nick, String photo, int percent) {}

    record History(long activity, int uid, long points, int wins, LocalDate date) {}

    record BullRound(String roundId, String content, LocalDate date) {}

    record Profit(int payer, int receiver, long amount) {}

    record Debit(int uid, long times) {}

    record Cards(int uid, LocalDate date, long amount) {}

    List<Integer> owners(@Param("club") int club, @Param("writing") boolean writing);

    List<Member> members(@Param("club") int club);

    int setShare(
            @Param("club") int club,
            @Param("config") int config,
            @Param("uid") int uid,
            @Param("base") int base,
            @Param("extra") int extra);

    int debitOwner(@Param("club") int club, @Param("amount") int amount);

    int reduceOwnerCopy(
            @Param("club") int club, @Param("uid") int uid, @Param("amount") int amount);

    int debitMember(@Param("club") int club, @Param("uid") int uid, @Param("amount") int amount);

    int reduceTotal(@Param("club") int club, @Param("amount") int amount);

    int logVault(@Param("club") int club, @Param("uid") int uid, @Param("amount") int amount);

    LocalDate today();

    void history(
            @Param("club") int club,
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end,
            @Param("completeOnly") boolean completeOnly,
            ResultHandler<History> handler);

    void bullRounds(
            @Param("club") int club,
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end,
            @Param("completeOnly") boolean completeOnly,
            ResultHandler<BullRound> handler);

    void profits(
            @Param("club") int club,
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end,
            @Param("completeOnly") boolean completeOnly,
            ResultHandler<Profit> handler);

    void debits(
            @Param("club") int club,
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end,
            @Param("completeOnly") boolean completeOnly,
            ResultHandler<Debit> handler);

    void cards(
            @Param("club") int club,
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end,
            ResultHandler<Cards> handler);
}

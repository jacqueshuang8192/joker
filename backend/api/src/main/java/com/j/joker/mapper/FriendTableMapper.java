package com.j.joker.mapper;

import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface FriendTableMapper {
    /** 在锁内读取房间时钟和投票状态，与超时扫描共用数据库的时限条件。 */
    record LockedRoom(
            int level,
            int owner,
            int version,
            String phase,
            String journal,
            boolean expired,
            int round,
            int roundLimit,
            int next,
            boolean voting,
            boolean voteExpired) {}

    record LockedSeat(int uid, Integer points, boolean ready, boolean voted) {}

    record HistoryRoom(int code, int roundNo, String phase, long endedAt, int points) {}

    record HistoryRound(int round, int points, int deals, String outcome) {}

    record Replay(String journal, String outcome, int level) {}

    LockedRoom lockRoom(@Param("code") int code, @Param("waitingMinutes") int waitingMinutes);

    List<LockedSeat> lockSeats(@Param("code") int code);

    List<Integer> expiredWaitingSeats(
            @Param("uid") int uid,
            @Param("level") int level,
            @Param("code") int code,
            @Param("waitingMinutes") int waitingMinutes);

    int nextPosition(@Param("code") int code);

    int save(
            @Param("code") int code,
            @Param("journal") String journal,
            @Param("phase") String phase);

    Integer unchanged(
            @Param("code") int code,
            @Param("uid") int uid,
            @Param("version") int version,
            @Param("waitingMinutes") int waitingMinutes);

    List<Integer> idleRooms(@Param("waitingMinutes") int waitingMinutes);

    int clearVote(@Param("code") int code);

    int startVote(@Param("code") int code);

    int addScore(@Param("code") int code, @Param("uid") int uid, @Param("points") int points);

    int nextDeal(@Param("code") int code, @Param("round") int round);

    List<HistoryRoom> history(
            @Param("uid") int uid, @Param("level") int level, @Param("before") int before);

    List<HistoryRound> rounds(@Param("uid") int uid, @Param("code") int code);

    record SealedDeal(int roundNo,int dealNo,String outcome) {}
    record SupportRoom(int code,int level,String phase,String lastActivityUtc) {}
    List<SealedDeal> sealedDeals(@Param("code") int code, @Param("offset") int offset);
    Replay sealedReplay(@Param("code") int code, @Param("round") int round, @Param("deal") int deal);
    List<SupportRoom> supportRooms(@Param("uid") int uid,@Param("since") java.time.LocalDateTime since,
                                    @Param("until") java.time.LocalDateTime until,@Param("offset") int offset);

    Replay finishedReplay(
            @Param("uid") int uid,
            @Param("code") int code,
            @Param("round") int round,
            @Param("deal") int deal);

    List<Integer> staleEmptyClosedRooms(@Param("days") int days);

    int deleteEmptyClosedRoom(@Param("code") int code);
}

package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.session.ResultHandler;

/** 只取营业日内的开桌记录和已封存的回执，不查询在玩牌面。 */
public interface GameActivityMapper {
    record Window(long start, long end, LocalDateTime utcStart, LocalDateTime utcEnd, Integer club, Integer level) {}
    record Opened(int level, long code) {}
    record Replay(int level, long code, String outcome, int roundNo, Long uid) {}
    record Receipt(int level, long code, String players, String balances) {}
    record Coverage(String version, long installed) {}

    List<Coverage> coverage();
    void friendOpens(@Param("w") Window window, ResultHandler<Opened> handler);
    void friendReplays(@Param("w") Window window, ResultHandler<Replay> handler);
    void bullOpens(@Param("w") Window window, ResultHandler<Opened> handler);
    void bullRounds(@Param("w") Window window, ResultHandler<Receipt> handler);
    void hundredRounds(@Param("w") Window window, ResultHandler<Receipt> handler);
}

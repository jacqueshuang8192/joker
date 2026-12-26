package com.j.joker.game.niuniu.application;

import com.j.joker.game.niuniu.domain.table.NiuNiuTable;
import java.util.List;
import java.util.Set;

/** 牌桌持久化边界。finish 必须同时保存退桌通知、清理本桌路由和移除快照。 */
public interface RoomRepository {
    record RoomState(int version, int tid, int activity, int owner, String invite, int club, String rules,
                     boolean closing, Set<Long> admitted, NiuNiuTable.Snapshot table,
                     DouniuService.Vote vote, boolean playerClosed,
                     java.util.Map<Long, com.j.joker.game.rooms.domain.SeatRestrictions.Position> positions) {}

    int level();
    int serverId();
    List<RoomState> rooms();
    List<DouniuService.End> pendingEnds();
    void save(RoomState room);
    boolean robotRoom();
    boolean claimRobot(int club,int uid,int tid,int activity);
    boolean ownsActiveRobot(int club,int uid,int tid,int activity);
    void releaseRobot(long uid,int tid,int activity);
    void enableRobot(int club,int uid,int requestedLevel,int status);
    boolean route(int tid, int activity, long uid);
    void leave(int tid, int activity, long uid);
    void finish(DouniuService.End end, Set<Long> admitted);
    void endSent(DouniuService.End end);

    /** 读取玩家当前在 Redis USER_GAME_STATUS 中记录的房间路由（用于识别无活桌的残留路由）。 */
    default com.j.joker.game.rooms.domain.RoomAssignment currentRoute(long uid) { return null; }

    /** 记录实际参与牌局结算的真人玩家，供纯 Java / 混合模式下 AA 制房间关桌扣房卡。 */
    default void recordParticipants(int activity, List<Long> humanUids) {}
}

package com.j.joker.game.niuniu.interfaces.tcp;

import com.j.joker.game.niuniu.application.DouniuService;
import com.j.joker.game.niuniu.proto.*;
import com.j.joker.game.niuniu.util.Json;
import com.j.joker.game.rooms.application.Lobby;
import com.j.joker.game.hundred.interfaces.HundredHall;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;

/** 纯 Java 大厅复用房间协议会话，同一连接从选桌进入牌局。 */
public final class HallProtocol extends DouniuProtocol implements Lobby.Connection {
    private static final java.util.concurrent.Semaphore MEMBERS_QUERY_LIMIT = new java.util.concurrent.Semaphore(16);
    private static final java.util.concurrent.Semaphore QUICK_JOIN_LIMIT = new java.util.concurrent.Semaphore(32);
    private static final java.util.concurrent.Semaphore HALL_RPC_LIMIT = new java.util.concurrent.Semaphore(48);
    private final DouniuService rooms;
    private final Lobby lobby;
    private final String address;
    private final int port, level;
    private final HundredHall hundred;
    private final java.util.concurrent.Executor asyncExecutor;
    private int uid, selected, subscribedClub;
    private String key;
    private volatile ChannelHandlerContext channel;
    private boolean quickJoinPending;
    private boolean membersQueryPending;
    private boolean clubTablesPending;
    private boolean adminActionPending;

    public HallProtocol(DouniuService service, Lobby lobby, String address, int port, int level, HundredHall hundred) {
        this(service, lobby, address, port, level, hundred, java.util.concurrent.ForkJoinPool.commonPool());
    }

    public HallProtocol(DouniuService service, Lobby lobby, String address, int port, int level, HundredHall hundred,
                        java.util.concurrent.Executor asyncExecutor) {
        super(service);
        this.hundred = hundred;
        this.rooms = service;
        this.lobby = lobby;
        this.address = address;
        this.port = port;
        this.level = level;
        this.asyncExecutor = asyncExecutor;
    }

    @Override protected boolean keepOpenOnRoomEnd() {
        return true;
    }

    @Override public void channelActive(ChannelHandlerContext ctx) {
        super.channelActive(ctx);
        channel = ctx;
    }

    @Override public void channelInactive(ChannelHandlerContext ctx) {
        hundred.disconnect(selected,uid,this);
        lobby.logout(uid, this);
        super.channelInactive(ctx);
    }

    @Override public void disconnect() {
        var ctx = channel;
        if (ctx != null) ctx.close();
    }

    @Override public boolean active() {
        var ctx = channel;
        return ctx != null && ctx.channel().isActive();
    }

    @Override public void membershipChanged(int club) {
        var ctx = channel;
        if (ctx == null) return;
        // 在大厅单线程执行器捕获快照，将阻塞 DataClient 成员鉴权卸载到 asyncExecutor，再回切执行器发包
        ctx.executor().execute(() -> {
            if (!ctx.channel().isActive() || uid <= 0 || subscribedClub != club) return;
            final int snapUid = uid;
            if (asyncExecutor != null) {
                if (!HALL_RPC_LIMIT.tryAcquire()) return;
                java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                    try {
                        return rooms.clubRoomCount(snapUid, club);
                    } finally {
                        HALL_RPC_LIMIT.release();
                    }
                }, asyncExecutor).whenComplete((count, err) -> ctx.executor().execute(() -> {
                    if (err == null && count != null && ctx.channel().isActive() && uid == snapUid && subscribedClub == club) {
                        reply(0x178, new BinaryWriter().i32(club).i32(count));
                    }
                }));
            } else {
                reply(0x178, new BinaryWriter().i32(club).i32(rooms.clubRoomCount(snapUid, club)));
            }
        });
    }

    private void selectedRoom(com.j.joker.game.rooms.domain.RoomRoute route,int mode) {
        if (selected != route.tid()) hundred.disconnect(selected, uid, this);
        selected=route.tid();
        reply(0x210,new BinaryWriter().i32(selected).u16(selected >>> 16).string(address).i32(port)
                .i32(1).u16(level).u8(route.seats()).i32(route.activity()).string(route.rules()).string("").u8(mode));
    }

    private void publicTables(int requested) {
        var rows = new BinaryWriter();
        int count = 0;
        if (requested == level) {
            for (var table : rooms.publicTables()) {
                var route = table.route();
                var row = new BinaryWriter().i32(route.tid()).i32(route.activity()).string(route.invite()).string(table.name())
                        .u8(table.seats().size()).i32(table.minimum()).i32(route.base()).u8(route.seats())
                        .i32(route.owner()).string(table.ownerName()).string(table.portrait()).i32(0).u8(table.seats().size());
                table.seats().forEach(row::i32);
                // 老客户端只接受单帧列表。为每行预留空密码字段与整帧头部。
                if (rows.size() + row.size() + (count + 1) * 5 + 32 > 10240) break;
                rows.bytes(row.toByteArray());
                count++;
            }
        }
        boolean hundredLevel = requested==101 || requested==102;
        if (hundredLevel) {
            for (int i=1;i<=2;i++) {
                int tid=requested*65536+i;
                rows.i32(tid).i32(tid).string(Integer.toString(tid)).string(i==1?"经典桌":"拼庄桌")
                        .u8(0).i32(0).i32(1).u8(100).i32(0).string("").string("").i32(0).u8(0);
                count++;
            }
        }
        var body = new BinaryWriter().u8(requested == level || hundredLevel ? 0 : 1).u16(count).bytes(rows.toByteArray());
        for (int i = 0; i < count; i++) body.string("");
        reply(0x151, body);
    }

    private void reply(int cmd, BinaryWriter body) { notice(cmd, body.toByteArray()); }

    @Override public void notice(int cmd, byte[] payload) {
        var ctx = channel;
        if (ctx != null && ctx.channel().isActive()) {
            if (!ctx.channel().isWritable()) {
                ctx.close();
                return;
            }
            ctx.writeAndFlush(Unpooled.wrappedBuffer(PacketCodec.encode(cmd, 1, 0, 0, 0, payload)))
                    .addListener(io.netty.channel.ChannelFutureListener.CLOSE_ON_FAILURE);
        }
    }

    @Override void handleFrame(ChannelHandlerContext ctx, PacketCodec.Frame frame, byte[] wire) {
        int cmd = frame.cmd();
        var in = new BinaryReader(frame.body());
        if (cmd == 0x110 && (in.remaining() == 4 || in.remaining() == 0)) {
            ctx.writeAndFlush(Unpooled.wrappedBuffer(wire));
        } else if (cmd == 0x116) {
            int account = in.i32();
            in.i32(); in.u8();
            Object rawProof = Json.parseObject(in.string()).get("roomKey");
            String proof = rawProof instanceof String s ? s : null;
            if (in.remaining() != 0 || uid != 0 || proof == null || !lobby.login(account, proof, this)) { ctx.close(); return; }
            uid = account;
            key = proof;
            var route = lobby.current(uid);
            var result = new BinaryWriter().i32(1).i32(0).i32(0).i32(route == null ? 0 : route.tid());
            if (route == null) result.string("").i32(0).i16(-1);
            reply(0x201, result.i32(0).i32(0).u8(0));
            String ip = com.j.joker.game.ProxyPeer.observed(ctx.channel());
            if (ip != null) {
                lobby.peer(uid, ip, this);
                reply(0x202, new BinaryWriter().string(ip));
            }
        } else if (uid == 0) {
            ctx.close();
        } else if (cmd == 0x668) {
            var route = lobby.current(uid);
            var result = new BinaryWriter();
            if (route == null) result.u16(0).i32(0).i32(0).i32(0).u8(0);
            else result.u16(level).i32(route.tid()).i32(route.activity()).i32(route.base()).u8(lobby.mode(uid, route));
            reply(cmd, result);
        } else if (cmd == 0x106 || cmd == 0x107) {
            // 旧用户服对这两种场景切换均无回包，实际入座与退座由牌桌确认。
            if (cmd==0x107) subscribedClub=0;
        } else if (cmd == 0x311 && in.remaining()==0) {
            int count=rooms.occupancy().values().stream().mapToInt(Integer::intValue).sum();
            var online=new BinaryWriter().u8(3).i32(level).i32(count);
            for(int hundredLevel:new int[]{101,102}) online.i32(hundredLevel).i32(hundred.count(hundredLevel));
            reply(cmd,online);
        } else if (cmd == 0x1188) {
            String latitude=in.string(), longitude=in.string();
            in.string();
            if (in.remaining()==0) lobby.location(uid,key,this,latitude,longitude);
        } else if (cmd == 0x1189 && in.remaining()==4) {
            if (subscribedClub==in.i32()) subscribedClub=0;
        } else if (cmd == 0x177 && in.remaining()==12) {
            int club=in.i32(),target=in.i32(),status=in.i32();
            if (adminActionPending || !lobby.currentSession(uid,key,this) || !HALL_RPC_LIMIT.tryAcquire()) {
                reply(cmd,new BinaryWriter().i32(0));
                return;
            }
            adminActionPending = true;
            final int actorUid = uid;
            final String actorKey = key;
            java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    return rooms.disableClubPlayer(actorUid, club, target, status);
                } finally {
                    HALL_RPC_LIMIT.release();
                }
            }, asyncExecutor).whenComplete((changed, failure) -> ctx.executor().execute(() -> {
                adminActionPending = false;
                if (!ctx.channel().isActive() || uid != actorUid || !lobby.currentSession(actorUid, actorKey, this)) return;
                reply(cmd, new BinaryWriter().i32(failure == null && Boolean.TRUE.equals(changed) ? 1 : 0));
            }));
        } else if (cmd == 0x179 && in.remaining()==10) {
            int requested = in.u16(), club = in.i32(), template = in.i32();
            if (quickJoinPending || session.uid() != 0 || HundredHall.supports(selected)) return;
            if (requested != level || !lobby.currentSession(uid, key, this) || !QUICK_JOIN_LIMIT.tryAcquire()) {
                reply(cmd, new BinaryWriter().u16(requested).i32(club).i32(template));
                return;
            }
            quickJoinPending = true;
            final int actorUid = uid;
            final String actorKey = key;
            // 将 DataClient 成员/筹码查询与 HTTP /joinFreeGame 校验全部移出单线程牌局执行器，防止阻塞全场牌桌与百人轮询。
            java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    var candidates = rooms.quickJoinCandidates(actorUid, club, template);
                    var granted = new java.util.ArrayList<com.j.joker.game.rooms.domain.RoomRoute>(1);
                    for (var candidate : candidates) {
                        if (lobby.requestInvitation(actorUid, actorKey, this, candidate)) {
                            granted.add(candidate);
                            break;
                        }
                    }
                    return granted;
                } finally {
                    QUICK_JOIN_LIMIT.release();
                }
            }, asyncExecutor).whenComplete((granted, failure) -> ctx.executor().execute(() -> {
                quickJoinPending = false;
                if (!ctx.channel().isActive() || uid != actorUid || session.uid() != 0
                        || HundredHall.supports(selected) || !lobby.currentSession(actorUid, actorKey, this)) return;
                com.j.joker.game.rooms.domain.RoomRoute chosen = null;
                if (failure == null && granted != null) {
                    for (var candidate : granted) {
                        if (rooms.tryQuickJoinSelect(actorUid, candidate.tid(), candidate.activity())) {
                            chosen = rooms.route(candidate.tid());
                            if (chosen != null) break;
                        }
                    }
                }
                if (chosen == null) reply(0x179, new BinaryWriter().u16(requested).i32(club).i32(template));
                else selectedRoom(chosen, 1);
            }));
        } else if (cmd == 0x188 && in.remaining()==12) {
            int club=in.i32(), page=in.i32(), size=in.i32();
            if (membersQueryPending) return;
            if (!lobby.currentSession(uid,key,this) || !MEMBERS_QUERY_LIMIT.tryAcquire()) {
                reply(0x189,new BinaryWriter().i32(uid));
                return;
            }
            membersQueryPending = true;
            final int actorUid = uid;
            final String actorKey = key;
            // 将跨 TCP 分页查询俱乐部在线成员移至异步执行器并限制并发度，防止单客户端刷包耗尽线程与 data 端口
            java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    return rooms.onlineClubMembers(actorUid, club, page, size, lobby::online);
                } finally {
                    MEMBERS_QUERY_LIMIT.release();
                }
            }, asyncExecutor).whenComplete((members, failure) -> ctx.executor().execute(() -> {
                membersQueryPending = false;
                if (!ctx.channel().isActive() || uid != actorUid || !lobby.currentSession(actorUid, actorKey, this)) return;
                if (failure == null && members != null) {
                    for (var member : members) {
                        reply(cmd, new BinaryWriter().i32(club).i32(member.uid()).i32(lobby.current(member.uid()) == null ? 0 : 1)
                                .string(member.name()).string(member.portrait()));
                    }
                }
                reply(0x189, new BinaryWriter().i32(actorUid));
            }));
        } else if (cmd == 0x190) {
            int target=in.i32(), club=in.i32(), tid=in.i32(), activity=in.i32(), requested=in.i32();
            in.string(); in.string(); in.string();
            if (requested!=level || in.remaining()!=0 || adminActionPending || !lobby.currentSession(uid,key,this)
                    || !lobby.online(target) || lobby.current(target)!=null || !HALL_RPC_LIMIT.tryAcquire()) return;
            adminActionPending = true;
            final int actorUid = uid;
            final String actorKey = key;
            java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    return rooms.invitation(actorUid, target, club, tid, activity);
                } finally {
                    HALL_RPC_LIMIT.release();
                }
            }, asyncExecutor).whenComplete((invitation, failure) -> ctx.executor().execute(() -> {
                adminActionPending = false;
                if (failure != null || invitation == null || !ctx.channel().isActive() || uid != actorUid
                        || !lobby.currentSession(actorUid, actorKey, this)
                        || !lobby.online(target) || lobby.current(target) != null) return;
                var message = new BinaryWriter().i32(actorUid).i32(club).i32(tid).i32(activity).i32(level)
                        .string(invitation.sender().name()).string(invitation.sender().portrait()).string(invitation.config());
                lobby.deliver(target, connection -> connection.notice(cmd, message.toByteArray()));
            }));
        } else if (cmd == 0x155 && in.remaining()==4) {
            int tid=in.i32();
            if (adminActionPending || !lobby.currentSession(uid,key,this) || !HALL_RPC_LIMIT.tryAcquire()) {
                if (channel != null && channel.channel().isActive()) reply(0x361,new BinaryWriter().i32(0).i32(-1));
                return;
            }
            adminActionPending = true;
            final int actorUid = uid;
            final String actorKey = key;
            java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    return rooms.dissolveFromHall(actorUid, tid);
                } finally {
                    HALL_RPC_LIMIT.release();
                }
            }, asyncExecutor).whenComplete((result, failure) -> ctx.executor().execute(() -> {
                adminActionPending = false;
                if (!ctx.channel().isActive() || uid != actorUid || !lobby.currentSession(actorUid, actorKey, this)) return;
                reply(0x361, new BinaryWriter().i32(0).i32(failure == null && result != null ? result : -1));
            }));
        } else if (cmd == 0x172) {
            int club = in.i32(), type = in.i32(), page = in.i32(), size = in.i32();
            int game = in.i32(), config = in.i32();
            in.string(); in.string();
            if (in.remaining() != 0 || !lobby.currentSession(uid, key, this)) return;
            if (clubTablesPending || !HALL_RPC_LIMIT.tryAcquire()) {
                reply(0x174, new BinaryWriter().u8(1).u8(0));
                return;
            }
            clubTablesPending = true;
            final int actorUid = uid;
            final String actorKey = key;
            java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    boolean member = rooms.isClubMember(actorUid, club);
                    var tables = member ? rooms.clubTablesChecked(club, type, page, size, game, config) : java.util.List.<DouniuService.ClubTable>of();
                    return java.util.Map.entry(member, tables);
                } finally {
                    HALL_RPC_LIMIT.release();
                }
            }, asyncExecutor).whenComplete((res, failure) -> ctx.executor().execute(() -> {
                clubTablesPending = false;
                if (!ctx.channel().isActive() || uid != actorUid || !lobby.currentSession(actorUid, actorKey, this)) return;
                boolean member = failure == null && res != null && Boolean.TRUE.equals(res.getKey());
                subscribedClub = member ? club : 0;
                if (member) {
                    for (var table : res.getValue()) {
                        var row = new BinaryWriter().i32(club).i32(table.full() ? 1 : 0).i32(table.tid()).i32(level).i32(table.configId())
                                .i32(table.gameType()).i32(table.round()).u8(table.users().size());
                        table.users().forEach(row::string);
                        reply(0x175, row.string(table.name()).string(table.invite()));
                    }
                }
                reply(0x174, new BinaryWriter().u8(1).u8(0));
            }));
        } else if (cmd == 0x113) {
            int requestedLevel = in.u16();
            in.i32(); in.i32();
            int tid = in.i32(), activity = in.i32();
            in.i32();
            int mode = in.u8();
            in.i32(); // 距离阈值取自建桌模板。
            String latitude = in.string(), longitude = in.string();
            if (HundredHall.supports(tid) && tid>>>16==requestedLevel && in.remaining()==0 && (activity==0 || activity==tid)
                    && mode<=1 && session.uid()==0 && lobby.currentSession(uid,key,this)) {
                rooms.releaseIdleRoute(uid);
                if (lobby.current(uid)==null) {
                    if (selected!=tid) hundred.disconnect(selected,uid,this);
                    selected=tid;
                    reply(0x210,new BinaryWriter().i32(tid).u16(requestedLevel).string(address).i32(4700)
                            .i32(1).u16(requestedLevel).u8(100).i32(tid).string("{}").string("").u8(mode));
                    return;
                }
            }
            if (in.remaining() == 0 && requestedLevel == level && mode == 1 && lobby.canCheckSeat(uid,key,tid,activity,this)) {
                lobby.location(uid,key,this,latitude,longitude);
                int refused = rooms.seatRefusal(uid, tid);
                if (refused != 0) { reply(0x212, new BinaryWriter().u16(0).u16(refused)); return; }
            }
            var route = mode <= 1 && in.remaining() == 0
                    ? lobby.select(uid, key, requestedLevel, tid, activity, this) : null;
            if (route == null) { reply(0x212, new BinaryWriter().u16(0).u16(1)); return; }
            hundred.disconnect(selected,uid,this);
            selectedRoom(route,mode);
        } else if (cmd == 0x1001) {
            if (in.i32() != selected || in.i32() != uid) { ctx.close(); return; }
            if (HundredHall.supports(selected)) {
                if (!lobby.currentSession(uid,key,this)) {ctx.close(); return;}
                try { hundred.join(selected,uid,in,this); }
                catch(java.io.IOException | IllegalArgumentException failed) { ctx.close(); }
            } else super.handleFrame(ctx, frame, wire);
        } else if (cmd == 0x151 && in.remaining() == 2 && lobby.currentSession(uid,key,this)) {
            publicTables(in.u16());
        } else if (cmd == 0x153) {
            reply(cmd, new BinaryWriter());
        } else if (HundredHall.supports(selected)) {
            if (!lobby.currentSession(uid,key,this)) {ctx.close(); return;}
            int currentTid = selected;
            if (cmd == 0x1033) selected = 0;
            try {
                hundred.handle(currentTid,uid,this,cmd,in);
            } catch(java.io.IOException unavailable) { ctx.close(); }
        } else if (session.uid() > 0) {
            super.handleFrame(ctx, frame, wire);
        } else if (cmd == 0x1033 && selected != 0) {
            // 终局总战绩面板点击返回大厅时，房间已清理但客户端仍依赖 0x1033 回包切回大厅场景
            reply(0x1033, new BinaryWriter().i32(uid));
            selected = 0;
        }
    }
}

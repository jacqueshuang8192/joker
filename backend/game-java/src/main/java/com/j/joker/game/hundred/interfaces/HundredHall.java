package com.j.joker.game.hundred.interfaces;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.game.hundred.domain.HundredPlayerCards;
import com.j.joker.game.hundred.domain.HundredSettlement.Banker;
import com.j.joker.game.hundred.domain.HundredSettlement.Bet;
import com.j.joker.game.hundred.infrastructure.HundredClient;
import com.j.joker.game.niuniu.proto.*;
import com.j.joker.game.niuniu.util.Json;
import com.j.joker.game.rooms.application.Lobby;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

/** 老大厅选桌后仍使用原认证连接。每桌共用一次轮询，数据服务单独负责时钟和钱包。 */
public final class HundredHall {
    private static final ObjectMapper JSON=new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private static final Map<Integer,Map<Integer,Schema>> SCHEMAS=Map.of(101,schemas(101),102,schemas(102));
    private static final String[] AREAS={"Long","Hu","Que","Gui"};
    private static final java.util.concurrent.Semaphore RPC_LIMIT = new java.util.concurrent.Semaphore(64);
    private final HundredClient client;
    private final java.util.concurrent.Executor ioExecutor;
    private final java.util.concurrent.Executor stateExecutor;
    private final Map<Integer,Table> tables=new LinkedHashMap<>();
    private final Set<Integer> pollingTids=new HashSet<>();
    private final Map<Lobby.Connection,Long> pendingJoins=new IdentityHashMap<>();
    private final Set<Long> leavingBankers=new HashSet<>();
    private long joinSequence;
    private static long leaveKey(int tid, int uid) { return (((long) tid) << 32) | (uid & 0xffffffffL); }

    public HundredHall(HundredClient client) { this(client, null, null); }
    public HundredHall(HundredClient client, java.util.concurrent.Executor ioExecutor,
                       java.util.concurrent.Executor stateExecutor) {
        this.client = client;
        this.ioExecutor = ioExecutor;
        this.stateExecutor = stateExecutor;
    }
    private boolean async() { return ioExecutor != null && stateExecutor != null; }
    public static boolean supports(int tid) {
        int level=tid>>>16,index=tid&65535;
        return (level==101 || level==102) && (index==1 || index==2);
    }
    public static Schema schema(int level,int cmd) { return SCHEMAS.get(level).get(cmd); }
    private static Map<Integer,Schema> schemas(int level) {
        try(var in=HundredHall.class.getResourceAsStream("/hundred-"+level+".json")) {
            var out=new HashMap<Integer,Schema>();
            var defs=Json.parseObject(new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8));
            for(var e:defs.entrySet()) {
                int cmd=Integer.parseInt(e.getKey());
                @SuppressWarnings("unchecked") var fields=(Map<String,Object>)e.getValue();
                out.put(cmd,new Schema(cmd,1,ProtoRegistry.fields(fields)));
            }
            return Map.copyOf(out);
        } catch(IOException e) { throw new IllegalStateException(e); }
    }

    private static final int SYSTEM_BANKER_UID = 999_999_999;
    private record Receipt(int uid,int chips,long turnBlc) {}
    private record State(int level,int tid,int chips,int limit,int minimum,int maxRounds,String phase,String round,
                         long deadline,List<Integer> queue,List<Banker> bankers,List<Integer> totals,List<Bet> positions,
                         List<Integer> cards,List<List<Integer>> history,List<Receipt> receipt,String error) {
        State {
            bankers=bankers==null?List.of():bankers; positions=positions==null?List.of():positions;
            totals=totals==null?List.of():totals; receipt=receipt==null?List.of():receipt;
        }
        boolean open() { return "OPEN".equals(phase); }
    }
    private static final class Peer {
        final int uid,sex;
        final String name,portrait;
        final Lobby.Connection connection;
        int chips,seat=-1;
        int inFlightRpc;
        boolean rankingPending;
        Peer(int uid,int sex,String name,String portrait,Lobby.Connection connection) {
            this.uid=uid;this.sex=sex;this.name=name;this.portrait=portrait;this.connection=connection;
        }
    }
    private static final class Table {
        final int tid;
        final Map<Integer,Peer> peers=new LinkedHashMap<>();
        State observed;
        long dispatchSeq;
        long appliedSeq;
        String settledRound;
        Table(int tid) { this.tid=tid; }
    }
    private record Position(int uid,int area) {}
    private State request(int tid,int uid,int command,String round,String key,int area,int chips) throws IOException {
        return JSON.readValue(client.execute(tid,uid,command,round,key,area,chips),State.class);
    }
    private State snapshot(int tid,int uid,String round) throws IOException {
        var state=request(tid,uid,4,round,"",0,0);
        if(state.error!=null) throw new IOException(state.error);
        return state;
    }

    public int count(int level) {
        return tables.values().stream().filter(t->(t.tid>>>16)==level).mapToInt(t->t.peers.size()).sum();
    }

    public void disconnect(int tid,int uid,Lobby.Connection connection) {
        pendingJoins.remove(connection);
        var t=tables.get(tid);
        if(t==null) return;
        var p=t.peers.get(uid);
        if(p!=null && p.connection==connection) {
            t.peers.remove(uid);
            broadcast(t,0x1033,Map.of("uid",uid));
        }
        if(t.peers.isEmpty()) tables.remove(tid);
    }

    private void disconnectPeer(int tid, int uid, Peer expected) {
        var t = tables.get(tid);
        if (t == null) return;
        if (t.peers.get(uid) == expected) {
            t.peers.remove(uid);
            broadcast(t, 0x1033, Map.of("uid", uid));
            if (t.peers.isEmpty()) tables.remove(tid);
        }
    }

    private static void send(Peer p,int level,int cmd,Map<String,Object> fields) {
        p.connection.notice(cmd,SchemaCodec.encode(schema(level,cmd),fields));
    }
    private static void broadcast(Table t,int cmd,Map<String,Object> fields) {
        var bytes=SchemaCodec.encode(schema(t.tid>>>16,cmd),fields);
        t.peers.values().forEach(p->p.connection.notice(cmd,bytes));
    }
    private static void list(Map<String,Object> m,String count,String key,List<?> rows) {
        m.put(count,rows.size()); m.put(key,rows);
    }

    private static Map<String,Object> profile(Table t,int uid) {
        if(uid == SYSTEM_BANKER_UID) {
            var m=new HashMap<String,Object>();
            m.put("uid",uid); m.put("seat_id",-1); m.put("if_online",1);
            m.put("sex",0); m.put("nickName","系统庄家");
            m.put("portrait",""); m.put("chips",0); m.put("otherInfo","{}");
            return m;
        }
        Peer p=t.peers.get(uid);
        var m=new HashMap<String,Object>();
        m.put("uid",uid); m.put("seat_id",p==null?-1:p.seat); m.put("if_online",p==null?0:1);
        m.put("sex",p==null?0:p.sex); m.put("nickName",p==null?"玩家"+uid:p.name);
        m.put("portrait",p==null?"":p.portrait); m.put("chips",p==null?0:p.chips); m.put("otherInfo","{}");
        return m;
    }
    private static Map<String,Object> banks(Table t,State s) {
        var m=new HashMap<String,Object>();
        var ids=new HashSet<Integer>();
        var bankers=new ArrayList<Map<String,Object>>();
        for(var b:s.bankers) {
            ids.add(b.uid());
            var row=profile(t,b.uid()); row.put("chips",b.chips()); bankers.add(row);
        }
        list(m,"bankerSize","bankerList",bankers);
        list(m,"waitBankerSize","waitBankerList",s.queue.stream().filter(id->!ids.contains(id)).map(id->profile(t,id)).toList());
        return m;
    }
    private static int[] outcome(int level,List<Integer> c) {
        if(level==101) return new int[]{HundredPlayerCards.dragonTiger(c.get(0),c.get(1)).ordinal()+1};
        return HundredPlayerCards.beasts(c.get(0),c.get(1),c.get(2),c.get(3),c.get(4)).stream()
                .mapToInt(r->r.playerWins()?1:-1).toArray();
    }
    private static Map<String,Object> trend(State s) {
        var m=new HashMap<String,Object>();
        var history=s.history.stream().map(c->outcome(s.level,c)).toList();
        if(s.level==101) {
            list(m,"trendSize","trendList",history.stream().map(a->Map.of("openRes",a[0])).toList());
            var runs=new ArrayList<String>();
            int previous=0;
            for(var a:history) {
                if(a[0]==previous) runs.set(runs.size()-1,runs.getLast()+","+a[0]); else runs.add(""+a[0]);
                previous=a[0];
            }
            m.put("paiLuStr",String.join(";",runs));
        } else {
            var names=List.of("longResult","huResult","queResult","wuResult");
            for(int i=0;i<4;i++) {
                final int area=i;
                m.put(names.get(i),history.stream().map(a->""+a[area]).collect(Collectors.joining(",")));
            }
        }
        return m;
    }
    private static Map<String,Object> board(State s) {
        var m=new HashMap<String,Object>();
        long pool=s.bankers.stream().mapToLong(Banker::chips).sum();
        int count=s.level==101?3:4;
        long[] amounts=new long[count];
        for(int i=0;i<count;i++) {
            amounts[i]=i<s.totals.size()?s.totals.get(i):0;
            String area=s.level==101 && i==2?"He":AREAS[i];
            m.put("total"+area+"Score",amounts[i]/100);
        }
        if(s.level==101) {
            long d=amounts[0],t=amounts[1],tie=amounts[2];
            long[] capacity={pool-d+t+tie,pool-t+d+tie,pool/6-tie};
            for(int i=0;i<3;i++) m.put("surp"+List.of("Long","Hu","He").get(i)+"MaxScore",Math.max(0,Math.min(capacity[i],s.limit-amounts[i]))/100);
        } else {
            long minArea = Long.MAX_VALUE;
            long total = 0;
            for (long a : amounts) { minArea = Math.min(minArea, a); total += a; }
            long roomHeadroom = Math.max(0L, s.limit - (minArea == Long.MAX_VALUE ? 0L : minArea));
            m.put("surpMaxScore", Math.max(0, Math.min(roomHeadroom, pool / 13 - total)) / 100);
        }
        m.put("times",Math.max(0,(s.deadline-System.currentTimeMillis()+999)/1000));
        return m;
    }
    private static Map<String,Object> result(State s) {
        var m=new HashMap<String,Object>();
        var c=s.cards;
        int offset=s.level==102?1:0;
        m.put("longCard",c.get(offset)); m.put("huCard",c.get(offset+1));
        int[] win=outcome(s.level,c);
        if(s.level==101) m.put("openRes",win[0]);
        else {
            m.put("bankerCard",c.getFirst());m.put("queCard",c.get(3));m.put("guiCard",c.get(4));
            for(int i=0;i<4;i++) m.put("open"+AREAS[i]+"Res",win[i]);
        }
        list(m,"playerCount","playerList",s.receipt.stream().map(r->Map.of("uid",r.uid,"chips",r.chips,
                "turnBlc",(int)Math.clamp(r.turnBlc,Integer.MIN_VALUE,Integer.MAX_VALUE))).toList());
        return m;
    }
    private static Map<String,Object> player(Table t,State s,int uid) {
        var m=profile(t,uid);
        m.put("isBanker",s.bankers.stream().anyMatch(b->b.uid()==uid)?1:s.queue.contains(uid)?2:0);
        m.put("betStr",s.positions.stream().filter(b->b.uid()==uid).map(b->b.area()+","+b.chips()/100).collect(Collectors.joining(";")));
        return m;
    }

    private record Fetched(State prev, State latest) {}

    private Fetched fetchWithPrevious(int tid, int sampleUid, String openPrevRound) throws IOException {
        State latest = snapshot(tid, sampleUid, "");
        State prev = null;
        if (openPrevRound != null && !Objects.equals(openPrevRound, latest.round)) {
            prev = snapshot(tid, sampleUid, openPrevRound);
        }
        return new Fetched(prev, latest);
    }

    public void join(int tid,int uid,BinaryReader in,Lobby.Connection connection) throws IOException {
        int seat=in.i32(),sex=in.u8();
        String nick=in.string(),portrait=in.string();
        in.string();in.string();in.string();int activity=in.i32();in.string();
        if(in.remaining()!=0 || (activity!=tid && activity!=0) || nick.length()>64 || portrait.length()>256)
            throw new IllegalArgumentException("百人桌登录参数无效");
        var t=tables.computeIfAbsent(tid,Table::new);
        if(t.peers.size()>=100 && !t.peers.containsKey(uid)) {
            if(t.peers.isEmpty()) tables.remove(tid,t);
            throw new IllegalArgumentException("百人桌已满");
        }
        if (leavingBankers.contains(leaveKey(tid, uid))) {
            if (t.peers.isEmpty()) tables.remove(tid, t);
            org.slf4j.LoggerFactory.getLogger(HundredHall.class).warn("百人桌 {} 玩家 {} 上次退庄尚未完成，拒绝并发重入", tid, uid);
            connection.disconnect();
            return;
        }
        String openPrev = (t.observed != null && t.observed.open()) ? t.observed.round : null;
        long refreshSeq = ++t.dispatchSeq;
        if (!async()) {
            final Fetched fetched;
            try {
                fetched = fetchWithPrevious(tid, uid, openPrev);
            } catch(IOException | RuntimeException failure) {
                if(t.peers.isEmpty()) tables.remove(tid,t);
                throw failure;
            }
            completeJoin(t, tid, uid, seat, sex, nick, portrait, connection, fetched, refreshSeq);
            return;
        }
        if (!RPC_LIMIT.tryAcquire()) {
            if (t.peers.isEmpty()) tables.remove(tid, t);
            org.slf4j.LoggerFactory.getLogger(HundredHall.class).warn("百人桌 {} 玩家 {} 入桌被并发限流拒绝", tid, uid);
            connection.disconnect();
            return;
        }
        long token = ++joinSequence;
        pendingJoins.put(connection, token);
        ioExecutor.execute(() -> {
            Fetched fetched = null;
            Throwable failure = null;
            try {
                fetched = fetchWithPrevious(tid, uid, openPrev);
            } catch (Throwable ex) {
                failure = ex;
            } finally {
                RPC_LIMIT.release();
            }
            final Fetched done = fetched;
            final Throwable err = failure;
            stateExecutor.execute(() -> {
                Long current = pendingJoins.get(connection);
                boolean cancelled = (current == null || current != token);
                if (!cancelled) pendingJoins.remove(connection, token);
                if (cancelled || err != null || !connection.active()) {
                    if (t.peers.isEmpty()) tables.remove(tid, t);
                    if (!cancelled && err != null) {
                        org.slf4j.LoggerFactory.getLogger(HundredHall.class).warn("百人桌 {} 玩家 {} 入桌失败", tid, uid, err);
                        connection.disconnect();
                    }
                    return;
                }
                Table live = tables.computeIfAbsent(tid, Table::new);
                if (live.peers.size() >= 100 && !live.peers.containsKey(uid)) {
                    if (live.peers.isEmpty()) tables.remove(tid, live);
                    connection.disconnect();
                    return;
                }
                completeJoin(live, tid, uid, seat, sex, nick, portrait, connection, done, refreshSeq);
            });
        });
    }

    private void completeJoin(Table t, int tid, int uid, int seat, int sex, String nick, String portrait,
                              Lobby.Connection connection, Fetched fetched, long seq) {
        State s = fetched.latest();
        if (t.observed != null) applyRefresh(t, fetched.prev(), s, seq);
        else {
            t.observed = s;
            t.appliedSeq = Math.max(t.appliedSeq, seq);
            if (!s.open() && s.cards != null) t.settledRound = s.round;
        }
        State view = t.observed != null ? t.observed : s;
        Peer previousPeer=t.peers.get(uid);
        var p=new Peer(uid,sex,nick,portrait,connection);
        p.chips=s.chips;
        int requestedSeat = (seat < 0 && previousPeer != null) ? previousPeer.seat : seat;
        boolean inBankerRole = view.queue.contains(uid) || view.bankers.stream().anyMatch(b -> b.uid() == uid);
        if(!inBankerRole && requestedSeat>=0 && requestedSeat<6
                && t.peers.values().stream().noneMatch(other->other.uid!=uid && other.seat==requestedSeat))
            p.seat=requestedSeat;
        t.peers.put(uid,p);
        if(previousPeer==null) {
            broadcast(t,0x100d,Map.of("uid",uid,"seat_id",p.seat,"sex",p.sex,"nickName",nick,"portrait",portrait,"chips",p.chips,"otherInfo","{}"));
        } else if (p.seat != previousPeer.seat) {
            // 重连期间若玩家因上庄/换座导致席位变化，补发退座或坐下广播同步其他客户端视角
            if (p.seat < 0) broadcast(t, 0x1032, Map.of("uid", uid));
            else broadcast(t, 0x1031, player(t, view, uid));
        }
        var m=board(view);
        m.putAll(trend(view));m.putAll(banks(t,view));
        m.put("inviteCode",""+tid);m.put("baseChip",1);m.put("maxPlayerSize",100);m.put("gameStatus",view.open()?1:0);
        m.put("roomConfigStr",Json.write(Map.of("applyBankerScore",view.minimum/100,"bankTimes",view.maxRounds,"dis_agree",3)));
        var shown=new LinkedHashSet<Integer>();
        shown.add(uid);
        t.peers.values().stream().filter(other->other.seat>=0).forEach(other->shown.add(other.uid));
        list(m,"playerCount","playerList",shown.stream().map(id->player(t,view,id)).toList());
        boolean previouslyPlayed=view.positions.stream().anyMatch(b->b.uid()==uid) || view.bankers.stream().anyMatch(b->b.uid()==uid);
        send(p,view.level,previouslyPlayed?0x1009:0x1007,m);
        if(view.open()) send(p,view.level,0x4003,board(view));
    }

    private static long totalPositionChips(State s) {
        long sum = 0L;
        for (var b : s.positions) sum += b.chips();
        return sum;
    }

    private void applyRefresh(Table t, State prevRound, State s, long seq) {
        if (seq > 0 && seq < t.appliedSeq) return;
        if (prevRound != null && t.observed != null && t.observed.open() && Objects.equals(t.observed.round, prevRound.round)) {
            applyRefreshSingle(t, prevRound);
        }
        if (applyRefreshSingle(t, s) && seq > t.appliedSeq) {
            t.appliedSeq = seq;
        }
    }

    private boolean applyRefreshSingle(Table t, State s) {
        var old=t.observed;
        if (old != null) {
            if (s.round != null && Objects.equals(s.round, t.settledRound)) {
                // 该局已完成结算广播：拒绝回退到 OPEN 或重复广播旧结算
                if (!Objects.equals(old.round, s.round) || s.open()) return false;
            }
            if (Objects.equals(old.round, s.round)) {
                if (!old.open() && s.open()) return false;
                if (old.open() && s.open() && totalPositionChips(s) < totalPositionChips(old)) return false;
            } else if (old.deadline > 0 && s.deadline > 0 && s.deadline < old.deadline) {
                return false;
            }
        }
        boolean changed=old==null || !Objects.equals(old.round,s.round);
        // 若玩家通过 HTTP /hundredTable/apply 上庄/排庄，同步释放其 TCP 展示席位，避免同时占座与坐庄
        var bankingUids = new HashSet<Integer>(s.queue);
        for (var b : s.bankers) bankingUids.add(b.uid());
        for (var peer : t.peers.values()) {
            if (peer.seat >= 0 && bankingUids.contains(peer.uid)) {
                peer.seat = -1;
                broadcast(t, 0x1032, Map.of("uid", peer.uid));
            }
        }
        if(changed || !Objects.equals(old.queue,s.queue)) broadcast(t,0x4009,banks(t,s));
        if(changed && s.open()) broadcast(t,0x4003,board(s));
        if(s.round!=null && (changed || !s.positions.equals(old.positions))) {
            var previous=new HashMap<Position,Integer>();
            if(!changed) old.positions.forEach(b->previous.put(new Position(b.uid(),b.area()),b.chips()));
            for(var b:s.positions) {
                int increase=b.chips()-previous.getOrDefault(new Position(b.uid(),b.area()),0);
                if(increase<=0) continue;
                var m=board(s);m.put("uid",b.uid());m.put("betType",b.area());m.put("betScore",increase/100);
                broadcast(t,0x4002,m);
            }
        }
        if(s.cards!=null && !Objects.equals(s.round, t.settledRound) && (changed || (old != null && old.open()))) {
            t.settledRound = s.round;
            var m=result(s);
            broadcast(t,0x4014,m);broadcast(t,0x6008,m);
            for(var row:s.receipt) {
                var p=t.peers.get(row.uid);
                if(p!=null) p.chips=row.chips;
            }
        }
        t.observed=s;
        return true;
    }

    public void poll() {
        for(var t:List.copyOf(tables.values())) {
            if(t.peers.isEmpty()) continue;
            int sampleUid = t.peers.keySet().iterator().next();
            String openPrev = (t.observed != null && t.observed.open()) ? t.observed.round : null;
            long seq = ++t.dispatchSeq;
            if (!async()) {
                try {
                    var fetched = fetchWithPrevious(t.tid, sampleUid, openPrev);
                    applyRefresh(t, fetched.prev(), fetched.latest(), seq);
                } catch(IOException | RuntimeException e) {
                    org.slf4j.LoggerFactory.getLogger(HundredHall.class).warn("百人桌 {} 暂时无法同步",t.tid,e);
                }
                continue;
            }
            if (!pollingTids.add(t.tid)) continue;
            ioExecutor.execute(() -> {
                Fetched fetched = null;
                Throwable failure = null;
                try {
                    fetched = fetchWithPrevious(t.tid, sampleUid, openPrev);
                } catch (Throwable ex) {
                    failure = ex;
                }
                final Fetched done = fetched;
                final Throwable err = failure;
                stateExecutor.execute(() -> {
                    pollingTids.remove(t.tid);
                    if (err != null) {
                        org.slf4j.LoggerFactory.getLogger(HundredHall.class).warn("百人桌 {} 暂时无法同步", t.tid, err);
                        return;
                    }
                    Table live = tables.get(t.tid);
                    if (live == t && !live.peers.isEmpty()) {
                        applyRefresh(live, done.prev(), done.latest(), seq);
                    }
                });
            });
        }
    }

    public void handle(int tid,int uid,Lobby.Connection connection,int cmd,BinaryReader in) throws IOException {
        var t=tables.get(tid);
        var p=t==null?null:t.peers.get(uid);
        if(p==null || p.connection!=connection) {
            if (cmd == 0x1033) {
                pendingJoins.remove(connection);
                connection.notice(0x1033, SchemaCodec.encode(schema(tid >>> 16, 0x1033), Map.of("uid", uid)));
            }
            return;
        }
        var s=t.observed;
        if(cmd==0x1033) {
            int level = s != null ? s.level : (tid >>> 16);
            pendingJoins.remove(connection);
            final Peer departing = p;
            boolean needsWithdraw = p.seat >= 0
                    || (s != null && (s.queue.contains(uid) || s.bankers.stream().anyMatch(b -> b.uid() == uid)));
            if (!async() || s == null || !needsWithdraw) {
                if (s != null && needsWithdraw) request(tid,uid,2,"","",0,0);
                send(departing,level,0x1033,Map.of("uid",uid));
                disconnectPeer(tid,uid,departing);
                return;
            }
            // 先在主状态线程同步解除桌内 Peer 绑定，防止切换至牛牛等其他牌桌前百人广播串线
            disconnectPeer(tid, uid, departing);
            if (!RPC_LIMIT.tryAcquire()) {
                org.slf4j.LoggerFactory.getLogger(HundredHall.class).warn("百人桌 {} 玩家 {} 退庄被并发限流", tid, uid);
                if (connection.active()) connection.disconnect();
                return;
            }
            final long lk = leaveKey(tid, uid);
            leavingBankers.add(lk);
            ioExecutor.execute(() -> {
                Throwable failure = null;
                try {
                    request(tid, uid, 2, "", "", 0, 0);
                } catch (Throwable ex) {
                    failure = ex;
                } finally {
                    RPC_LIMIT.release();
                }
                final Throwable err = failure;
                stateExecutor.execute(() -> {
                    leavingBankers.remove(lk);
                    if (err != null) {
                        org.slf4j.LoggerFactory.getLogger(HundredHall.class).warn("百人桌 {} 玩家 {} 退桌退庄失败", tid, uid, err);
                        if (connection.active()) connection.disconnect();
                        return;
                    }
                    if (connection.active()) {
                        send(departing, level, 0x1033, Map.of("uid", uid));
                    }
                });
            });
            return;
        }
        if(s==null) return;
        if(cmd==0x1101 || (in.remaining()==0 && (cmd==0x1102 || cmd==0x1104 || cmd==0x1105))) {
            int area=0,chips=0;String round="",key="";
            int action=cmd==0x1101?3:cmd==0x1102?1:2;
            if (action == 1 && leavingBankers.contains(leaveKey(tid, uid))) {
                send(p, s.level, 0x5001, Map.of("errorCode", 101));
                return;
            }
            if(action==3) {
                if(in.remaining()!=8 || !s.open()) {send(p,s.level,0x5001,Map.of("errorCode",100));return;}
                area=in.i32();
                int score=in.i32();
                if(score<=0 || score>Integer.MAX_VALUE/100) {send(p,s.level,0x5001,Map.of("errorCode",100));return;}
                chips=score*100;round=s.round;key=UUID.randomUUID().toString();
            }
            if(action==1 && p.seat>=0) {send(p,s.level,0x5001,Map.of("errorCode",101));return;}
            String openPrev = s.open() ? s.round : null;
            long seq = ++t.dispatchSeq;
            if (!async()) {
                var response=request(tid,uid,action,round,key,area,chips);
                if(response.error!=null) {send(p,s.level,0x5001,Map.of("errorCode",action==1?101:100));return;}
                var fetched=fetchWithPrevious(tid,uid,openPrev);
                applyRefresh(t,fetched.prev(),fetched.latest(),seq);
                if(action!=3) send(p,s.level,action==1?0x4005:0x4009,banks(t,t.observed!=null?t.observed:fetched.latest()));
                return;
            }
            if (p.inFlightRpc >= 2 || !RPC_LIMIT.tryAcquire()) {
                send(p, s.level, 0x5001, Map.of("errorCode", action == 1 ? 101 : 100));
                return;
            }
            p.inFlightRpc++;
            final Peer reqPeer = p;
            final int fArea = area, fChips = chips, fAction = action;
            final String fRound = round, fKey = key;
            ioExecutor.execute(() -> {
                State response = null;
                Fetched fetched = null;
                Throwable failure = null;
                try {
                    response = request(tid, uid, fAction, fRound, fKey, fArea, fChips);
                    if (response.error == null) {
                        fetched = fetchWithPrevious(tid, uid, openPrev);
                    }
                } catch (Throwable ex) {
                    failure = ex;
                } finally {
                    RPC_LIMIT.release();
                }
                final State doneResp = response;
                final Fetched doneFetched = fetched;
                final Throwable err = failure;
                stateExecutor.execute(() -> {
                    reqPeer.inFlightRpc = Math.max(0, reqPeer.inFlightRpc - 1);
                    if (err != null) {
                        org.slf4j.LoggerFactory.getLogger(HundredHall.class).warn("百人桌 {} 玩家 {} 操作 {} 异常", tid, uid, fAction, err);
                        connection.disconnect();
                        return;
                    }
                    Table live = tables.get(tid);
                    Peer livePeer = live == null ? null : live.peers.get(uid);
                    if (livePeer == null || livePeer.connection != connection) return;
                    if (doneResp.error != null) {
                        send(livePeer, s.level, 0x5001, Map.of("errorCode", fAction == 1 ? 101 : 100));
                        return;
                    }
                    applyRefresh(live, doneFetched.prev(), doneFetched.latest(), seq);
                    if (fAction != 3) send(livePeer, s.level, fAction == 1 ? 0x4005 : 0x4009, banks(live, live.observed != null ? live.observed : doneFetched.latest()));
                });
            });
        } else if(cmd==0x1103 && in.remaining()==0) send(p,s.level,0x4006,trend(s));
        else if(cmd==0x1107 && in.remaining()==4) {
            int target=in.i32();
            if(t.peers.containsKey(target)) send(p,s.level,0x4011,player(t,s,target));
        } else if(cmd==0x1106 && in.remaining()==0) {
            if (!async()) {
                sendRanking(t, p, s.level, JSON.readTree(client.execute(tid,uid,5,"","",0,0)));
                return;
            }
            if (p.rankingPending || !RPC_LIMIT.tryAcquire()) {
                return;
            }
            p.rankingPending = true;
            final Peer reqPeer = p;
            ioExecutor.execute(() -> {
                com.fasterxml.jackson.databind.JsonNode history = null;
                Throwable failure = null;
                try {
                    history = JSON.readTree(client.execute(tid, uid, 5, "", "", 0, 0));
                } catch (Throwable ex) {
                    failure = ex;
                } finally {
                    RPC_LIMIT.release();
                }
                final var doneHistory = history;
                final var err = failure;
                stateExecutor.execute(() -> {
                    reqPeer.rankingPending = false;
                    if (err != null) {
                        org.slf4j.LoggerFactory.getLogger(HundredHall.class).warn("百人桌 {} 玩家 {} 排行榜查询异常", tid, uid, err);
                        connection.disconnect();
                        return;
                    }
                    Table live = tables.get(tid);
                    Peer livePeer = live == null ? null : live.peers.get(uid);
                    if (livePeer != null && livePeer.connection == connection) {
                        sendRanking(live, livePeer, s.level, doneHistory);
                    }
                });
            });
        } else if(cmd==0x1032 && in.remaining()==0) {
            p.seat=-1;broadcast(t,cmd,Map.of("uid",uid));
        } else if(cmd==0x1031 && (in.remaining()==0 || in.remaining()==4)
                && !s.queue.contains(uid) && s.bankers.stream().noneMatch(b -> b.uid() == uid)) {
            int wanted=in.remaining()==4?in.i32():-1;
            for(int i=0;i<6;i++) {
                final int seat=i;
                if ((wanted<0 || wanted==i) && t.peers.values().stream().noneMatch(other->other.seat==seat)) {
                    p.seat=i;broadcast(t,cmd,player(t,s,uid));break;
                }
            }
        }
    }

    private static void sendRanking(Table t, Peer p, int level, com.fasterxml.jackson.databind.JsonNode history) {
        var m = new HashMap<String, Object>();
        var rows = new ArrayList<Map<String, Object>>();
        for (var r : history.path("ranking")) {
            var row = profile(t, r.path("uid").intValue());
            row.put("totalScore", Math.min(Integer.MAX_VALUE, r.path("totalScore").longValue()));
            row.put("times", r.path("times").intValue());
            rows.add(row);
        }
        list(m, "playerCount", "playerList", rows);
        send(p, level, 0x4008, m);
    }
}

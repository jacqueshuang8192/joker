package com.j.joker.operations;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.mapper.GameActivityMapper;
import com.j.joker.mapper.GameActivityMapper.Window;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

/** 营业日按北京时间划分，开房与结算分别计入事件发生当天。 */
@RestController
@RequestMapping("/ops/activity-days")
public class GameActivityReports {
    private final OperationsController access;
    private final GameActivityMapper source;
    private final ObjectMapper json;
    private final boolean pureJava;
    private static final List<OperationsGameCatalog.Game> GAMES=OperationsGameCatalog.definitions(Map.of());

    GameActivityReports(OperationsController access, GameActivityMapper source, ObjectMapper json,
                        @Value("${JOKER_PURE_JAVA:false}") boolean pureJava) {
        this.access=access;
        this.source=source;
        this.json=json;
        this.pureJava=pureJava;
    }

    /** 空值表示无法从归档确定，部分覆盖但已有正数时返回已知下限。 */
    public record Counts(Integer opened, Integer rounds, Integer players, Integer dissolved, List<String> partial) {}
    public record GameRow(int level,String name,String category,Counts counts) {}
    public record RoomRow(long code,String kind,Counts counts) {}
    public record Report(List<GameRow> games,List<RoomRow> rooms,boolean more) {}

    private static final class Room {
        boolean opened, dissolved, missingPlayers;
        final Set<Integer> friendRounds=new HashSet<>();
        final Set<Long> players=new HashSet<>();
        int receipts;
        int rounds() {return receipts+friendRounds.size();}
    }

    @GetMapping
    @Transactional(readOnly=true)
    public Report report(HttpServletRequest request, HttpServletResponse response, @RequestParam LocalDate day,
                         @RequestParam(required=false) Integer club,@RequestParam(required=false) Integer level,
                         @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="false") boolean summaryOnly) {
        response.setHeader("Cache-Control","no-store");
        access.permit(request,club==null?"rooms":"clubs");
        if (!pureJava) throw new ResponseStatusException(CONFLICT,"经营日报仅适用于纯 Java 服务");
        if (page<0 || (club!=null && club<=0) || day.getYear()<1970 || day.isAfter(LocalDate.now(AgentDailyReports.BUSINESS_ZONE)))
            throw new ResponseStatusException(BAD_REQUEST);
        var games=GAMES.stream().filter(game -> (club==null || game.level()==302) && (level==null || game.level()==level)).toList();
        if(games.isEmpty())throw new ResponseStatusException(BAD_REQUEST,"该场次没有匹配的统计来源");
        long start=AgentDailyReports.start(day), end=AgentDailyReports.start(day.plusDays(1));
        var window=new Window(start,end,utc(start),utc(end),club,level);
        Map<String,Long> installed=new HashMap<>();
        source.coverage().forEach(row->installed.put(row.version(),row.installed()));
        Map<Integer,NavigableMap<Long,Room>> byLevel=new HashMap<>();
        if (games.stream().anyMatch(g->g.category().equals("friend"))) {
            source.friendOpens(window,ctx->{var r=ctx.getResultObject(); room(byLevel,r.level(),r.code()).opened=true;});
            source.friendReplays(window,ctx->{
                var r=ctx.getResultObject();
                var room=room(byLevel,r.level(),r.code());
                if ("DISSOLVED".equals(r.outcome())) room.dissolved=true;
                else {
                    room.friendRounds.add(r.roundNo());
                    if (r.uid()!=null && r.uid()>0) room.players.add(r.uid());
                    else room.missingPlayers=true;
                }
            });
        }
        if (level==null || level==302) {
            source.bullOpens(window,ctx->{var r=ctx.getResultObject(); room(byLevel,r.level(),r.code()).opened=true;});
            source.bullRounds(window,ctx->receipt(byLevel,ctx.getResultObject(),true));
        }
        if (games.stream().anyMatch(g->g.category().equals("hundred"))) {
            source.hundredRounds(window,ctx->receipt(byLevel,ctx.getResultObject(),false));
        }
        List<GameRow> summary=new ArrayList<>();
        List<RoomRow> detail=new ArrayList<>();
        boolean more=false;
        for (var game : games) {
            var rooms=byLevel.getOrDefault(game.level(),Collections.emptyNavigableMap());
            // 迁移当日只覆盖一部分营业日。历史记录有时间证据时仍可追入对应房号。
            var coverage=coverage(game,installed,start);
            summary.add(new GameRow(game.level(),game.name(),game.category(),counts(rooms.values(),coverage)));
            if(level!=null && !summaryOnly) {
                String kind=game.level()==302?"activity":game.category();
                var entries=rooms.descendingMap().entrySet().stream().skip((long)page*50).limit(51).toList();
                more=entries.size()>50;
                for (var row : entries.stream().limit(50).toList())
                    detail.add(new RoomRow(row.getKey(),kind,counts(List.of(row.getValue()),coverage)));
            }
        }
        return new Report(summary,detail,more);
    }

    private static LocalDateTime utc(long seconds) {
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(seconds),ZoneOffset.UTC);
    }
    private static Room room(Map<Integer,NavigableMap<Long,Room>> games,int level,long code) {
        return games.computeIfAbsent(level,unused->new TreeMap<>()).computeIfAbsent(code,unused->new Room());
    }
    private void receipt(Map<Integer,NavigableMap<Long,Room>> games,GameActivityMapper.Receipt row,boolean bull) {
        var room=room(games,row.level(),row.code());
        room.receipts++;
        JsonNode history=null;
        try {
            if(row.players()!=null)history=json.readTree(row.players());
        } catch (JsonProcessingException malformedHistory) {
            // 牛牛有独立的同局入账回执，较早的战绩正文损坏时仍能恢复参与人。
        }
        if(bull) {
            bullPlayers(room,history,row.balances());
        } else if(history!=null && history.isArray()) {
            for(JsonNode member:history) {
                long uid=member.path("uid").asLong(-1);
                if(uid>0)room.players.add(uid);
                else if(uid<0)room.missingPlayers=true;
            }
        } else room.missingPlayers=true;
    }

    private static void bullPlayers(Room room,JsonNode history,String balances) {
        Set<Long> wallets=new HashSet<>();
        boolean validBalances=balances!=null && !balances.isBlank();
        if(validBalances) for(String entry:balances.split(",",-1)) {
            String[] fields=entry.split(":",-1);
            if(fields.length!=3) {validBalances=false; continue;}
            try {
                int uid=Integer.parseInt(fields[0]), before=Integer.parseInt(fields[1]), after=Integer.parseInt(fields[2]);
                if(before<0 || after<0 || uid<0)validBalances=false;
                else if(uid>0)wallets.add((long)uid);
            } catch(NumberFormatException malformedBalance) {validBalances=false;}
        }

        var seats=history==null ? null : history.path("userinfos");
        boolean validHistory=seats!=null && seats.isArray() && !seats.isEmpty();
        Set<Long> roles=new HashSet<>();
        if(validHistory)for(JsonNode seat:seats) {
            long uid=seat.path("uid").asLong(-1);
            if(uid>0)roles.add(uid);
            else validHistory=false;
        }
        boolean hasSide=history!=null && history.has("side");
        var side=hasSide ? history.path("side") : null;
        if(side!=null && !side.isNull()) {
            long dealer=side.path("dealer").asLong(-1);
            if(dealer>0)roles.add(dealer);
            if(dealer<0 || !side.path("positions").isArray())validHistory=false;
            for(JsonNode bet:side.path("positions")) {
                long uid=bet.path("uid").asLong(-1);
                if(uid>0 && bet.path("amount").asLong(0)>0)roles.add(uid);
                else validHistory=false;
            }
        }
        room.players.addAll(roles);
        // 完整的席位/外围记录限定参与角色；旧战绩省略外围时，从该局实际入账的正 UID 补齐。
        if(!hasSide || !validHistory)room.players.addAll(wallets);
        if(!validBalances && !(validHistory && hasSide))room.missingPlayers=true;
    }

    private record Coverage(boolean open, boolean settle, boolean dissolve) {}
    private static Coverage coverage(OperationsGameCatalog.Game game,Map<String,Long> installed,long start) {
        var friend=game.category().equals("friend");
        boolean bull=game.level()==302;
        String settlement=friend?"31":bull?"7":game.level()==9103?"16":"15";
        boolean complete=start>=installed.getOrDefault(settlement,Long.MAX_VALUE);
        boolean opened=(friend || bull) && start>=installed.getOrDefault(friend?"34":"1",Long.MAX_VALUE);
        return new Coverage(opened,complete,friend && complete);
    }
    private static Integer metric(String key,int n,boolean complete,List<String> partial) {
        if(complete)return n;
        partial.add(key);
        return n>0 ? n : null;
    }
    private static Counts counts(Collection<Room> rooms,Coverage coverage) {
        int opens=0,rounds=0,dissolved=0;
        Set<Long> members=new HashSet<>();
        boolean knownPlayers=coverage.settle;
        for(var room:rooms) {
            opens+=room.opened?1:0;
            rounds+=room.rounds();
            dissolved+=room.dissolved?1:0;
            members.addAll(room.players);
            knownPlayers &= !room.missingPlayers;
        }
        List<String> partial=new ArrayList<>();
        return new Counts(metric("opened",opens,coverage.open,partial),metric("rounds",rounds,coverage.settle,partial),
                metric("players",members.size(),knownPlayers,partial),metric("dissolved",dissolved,coverage.dissolve,partial),partial);
    }
}

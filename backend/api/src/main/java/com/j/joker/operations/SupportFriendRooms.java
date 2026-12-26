package com.j.joker.operations;

import static org.springframework.http.HttpStatus.*;

import com.j.joker.mapper.FriendTableMapper;
import com.j.joker.tables.application.FriendTableHistory;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.*;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/ops/workbench/friend-rooms")
@RequiredArgsConstructor
public class SupportFriendRooms {
    private final OperationsController access;
    private final FriendTableMapper queries;
    private final FriendTableHistory history;

    @ModelAttribute
    void noCache(HttpServletResponse res) { res.setHeader("Cache-Control","no-store"); }

    @GetMapping
    public List<FriendTableMapper.SupportRoom> search(HttpServletRequest req,@RequestParam long uid,
            @RequestParam Instant since,@RequestParam Instant until,@RequestParam(defaultValue="0") int offset) {
        access.permit(req,"rooms");
        if (uid<=0||offset<0||offset>500_000||!since.isBefore(until)||until.isAfter(since.plus(Duration.ofDays(31))))
            throw new ResponseStatusException(BAD_REQUEST,"请填写玩家 UID 及 31 天内的查询时段");
        if (uid > Integer.MAX_VALUE) return List.of();
        return queries.supportRooms((int) uid,LocalDateTime.ofInstant(since,ZoneOffset.UTC),LocalDateTime.ofInstant(until,ZoneOffset.UTC),offset);
    }

    @GetMapping("/{code}/deals")
    public List<FriendTableMapper.SealedDeal> deals(HttpServletRequest req,@PathVariable int code,
            @RequestParam(defaultValue="0") int offset) {
        access.permit(req,"rooms");
        if(code<=0 || offset<0 || offset>500_000) throw new ResponseStatusException(BAD_REQUEST);
        return queries.sealedDeals(code,offset);
    }

    @GetMapping("/{code}/replay")
    public Map<String,Object> frame(HttpServletRequest req,@PathVariable int code,@RequestParam int round,
                                    @RequestParam int deal,@RequestParam(defaultValue="0") int step) {
        String who=access.permit(req,"rooms");
        if(code<=0||round<1||deal<1||step< -1) throw new ResponseStatusException(BAD_REQUEST);
        Map<String,Object> frame;
        try { frame=history.review(code,round,deal,step); }
        catch(IllegalArgumentException e) { throw new ResponseStatusException(NOT_FOUND,e.getMessage()); }
        access.audit(who,"复核好友桌牌谱",String.valueOf(code),"第"+round+"局 第"+deal+"次发牌 第"+frame.get("step")+"步");
        return frame;
    }

    @GetMapping("/{code}/replay/full")
    public Map<String, Object> fullDeal(HttpServletRequest req, @PathVariable int code,
                                        @RequestParam int round, @RequestParam int deal) {
        String who = access.permit(req, "rooms");
        if (code <= 0 || round < 1 || deal < 1) throw new ResponseStatusException(BAD_REQUEST);
        Map<String, Object> full;
        try { full = history.reviewFull(code, round, deal); }
        catch (IllegalArgumentException e) { throw new ResponseStatusException(NOT_FOUND, e.getMessage()); }
        access.audit(who, "复核好友桌牌谱", String.valueOf(code),
                "第" + round + "局 第" + deal + "次发牌 全程" + full.get("steps") + "步");
        return full;
    }
}

package com.j.joker.controller.common;

import com.j.joker.mapper.TUserMapper;
import com.j.joker.service.Gold.GoldService;
import com.j.joker.service.common.GameService;
import com.j.joker.service.common.GoodsService;
import com.j.joker.service.game.FreeGameService;
import com.j.joker.service.player.PlayerService;
import com.j.joker.service.wheeloffortune.WheelOfFortuneService;
import com.j.joker.utils.InfServerException;
import com.j.joker.vo.response.Response;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@Transactional(rollbackFor=Exception.class)
public class LegacyHallController {
    private final GameService games;
    private final FreeGameService rooms;
    private final PlayerService players;
    private final GoodsService goods;
    private final GoldService gold;
    private final WheelOfFortuneService adverts;
    private final TUserMapper users;
    private final JdbcTemplate db;

    public LegacyHallController(GameService games, FreeGameService rooms, PlayerService players, GoodsService goods,
            GoldService gold, WheelOfFortuneService adverts, TUserMapper users, @Qualifier("flexDataSource") DataSource source) {
        this.games=games;this.rooms=rooms;this.players=players;this.goods=goods;this.gold=gold;
        this.adverts=adverts;this.users=users;this.db=new JdbcTemplate(source);
    }
    static Response ok(Object value){var r=new Response();r.setData(value);return r;}
    static void require(boolean valid,String message){if(!valid)throw new InfServerException("1",message);}
    @ExceptionHandler(InfServerException.class)
    public Response failure(InfServerException e){var r=new Response();r.setReturnCode("1");r.setError(e.getErrorMsg());return r;}

    @RequestMapping(value="/freeGame/queryFreeGameVersion",method={RequestMethod.GET,RequestMethod.POST})
    public Response version(@RequestParam(required=false) Long gameId,@RequestParam(required=false) String invitationCode)throws Exception{
        require(gameId!=null || invitationCode!=null,"请提供玩法或房号");
        return ok(rooms.queryFreeGameVersion(gameId,invitationCode));
    }
    @RequestMapping(value="/freeGame/queryGroupGameByOwner",method={RequestMethod.GET,RequestMethod.POST})
    public Response owned(@RequestParam("XYUid") long uid,@RequestParam(required=false) Integer roomType)throws Exception{
        return ok(rooms.queryGroupGameByOwner(uid,roomType));
    }
    @RequestMapping(value="/freeGame/queryActivitiesByOwner",method={RequestMethod.GET,RequestMethod.POST})
    public Response history(@RequestParam("XYUid") long uid)throws Exception{return ok(rooms.queryActivitiesByOwner(uid));}
    @PostMapping({"/closeFreeGame","/freeGame/closeGroupGameByOwner"})
    public Response close(@RequestParam("XYUid") long uid,@RequestParam String inviteCode,@RequestParam long activityId)throws Exception{
        var rows=db.queryForList("SELECT status FROM t_activity WHERE activity_id=? AND owner_id=? AND invite_code=? FOR UPDATE",Integer.class,activityId,uid,inviteCode);
        require(!rows.isEmpty(),"房号与房主不匹配");
        if(!Integer.valueOf(2).equals(rows.getFirst())) rooms.closeGroupGameByOwner(inviteCode,activityId);
        return ok("房间已解散");
    }
    @PostMapping("/exitFreeGame")
    public Response exit(@RequestParam("XYUid") long uid,@RequestParam String invitationCode){
        var ids=db.queryForList("SELECT activity_id FROM t_activity WHERE invite_code=? AND COALESCE(status,0)<>2 ORDER BY activity_id DESC LIMIT 1 FOR UPDATE",Long.class,invitationCode);
        require(!ids.isEmpty(),"房间不存在");
        require(db.update("UPDATE t_activity_user SET status=0 WHERE activity_id=? AND userid=?",ids.getFirst(),uid)>0,"没有该房间的席位");
        return ok("已退出");
    }
    @RequestMapping(value="/game/queryGameConfig",method={RequestMethod.GET,RequestMethod.POST})
    public Response config(@RequestParam(required=false) Long provinceId,@RequestParam(required=false) Long agentId)throws Exception{
        return ok(games.queryGameConfig(provinceId,agentId));
    }
    @RequestMapping(value="/game/queryGameTypeByGold",method={RequestMethod.GET,RequestMethod.POST})
    public Response types(@RequestParam(required=false) Long provinceId,@RequestParam(required=false) Long agentId)throws Exception{
        return ok(games.getGametypeByGold(provinceId,agentId));
    }
    @RequestMapping(value="/fortune/getAdvertList",method={RequestMethod.GET,RequestMethod.POST})
    public Response adverts()throws Exception{return ok(adverts.getAdvertList());}
    @PostMapping("/goods/exchange")
    public Response exchange(@RequestParam("XYUid") long uid,@RequestParam long goodsId,@RequestParam String requestId)throws Exception{
        require(requestId.matches("[a-zA-Z0-9_-]{8,64}"),"缺少有效的兑换编号");
        users.lockUser(uid);
        var old=db.queryForList("SELECT arguments,result FROM joker_hall_receipt WHERE uid=? AND action='exchange' AND request_id=?",uid,requestId);
        if(!old.isEmpty()){
            require(Long.toString(goodsId).equals(old.getFirst().get("arguments")),"编号已用于另一件商品");
            return ok(old.getFirst().get("result"));
        }
        String code=goods.exchange(uid,goodsId);
        db.update("INSERT INTO joker_hall_receipt(uid,action,request_id,arguments,result) VALUES(?,'exchange',?,?,?)",uid,requestId,Long.toString(goodsId),code);
        return ok(code);
    }
    @PostMapping("/playerRegister2Agent")
    public Response agent(@RequestParam("XYUid") long uid,@RequestParam String loginName,@RequestParam String passWord,@RequestParam String phone)throws Exception{
        require(loginName.matches("[a-zA-Z0-9_]{3,32}") && passWord.length()>=6 && passWord.length()<=64,"代理账号或密码长度无效");
        users.lockUser(uid);
        require(db.queryForObject("SELECT COUNT(*) FROM ims_tpuser WHERE id=? OR userid=?",Integer.class,uid,uid)==0,"已登记代理账号");
        players.playerRegister2Agent(uid,loginName,passWord,phone);
        return ok("已登记");
    }
    @PostMapping("/queryPromoterList")
    public Response promoters(@RequestParam("XYUid") long uid){
        return ok(db.queryForList("SELECT user_id AS userId,user_name AS userName,is_getRoomcard AS isGetRoomcards,date FROM t_yaoqing_bangding WHERE promoter_id=? ORDER BY id DESC",uid));
    }
    @PostMapping("/queryPlayerWaiWeiHistory")
    public Response outside(@RequestParam("XYUid") int uid,@RequestParam(defaultValue="1") int currentPage,@RequestParam(defaultValue="30") int pageSize){
        require(currentPage>0 && currentPage<=100000 && pageSize>0 && pageSize<=100,"页码无效");
        return players.queryPlayerWaiWeiHistory(uid,""+currentPage,""+pageSize);
    }
    @PostMapping("/gold/getPlayerCommissionList")
    public Response commissions(@RequestParam("XYUid") long uid,@RequestParam long year,@RequestParam long month)throws Exception{
        require(year>=2000 && year<=9999 && month>=1 && month<=12,"年月无效");
        return ok(gold.getPlayerCommissionList(uid,year,month));
    }
    @PostMapping("/game/applyGameAwardPool")
    public Response apply(@RequestParam("XYUid") long uid,@RequestParam long gameId){
        var pools=db.queryForList("SELECT id FROM joker_award_pool WHERE game_id=? AND enabled=1 AND NOW() BETWEEN starts_at AND ends_at ORDER BY starts_at DESC,id DESC LIMIT 1 FOR UPDATE",Long.class,gameId);
        require(!pools.isEmpty(),"当前没有开放报名的奖池活动");
        db.update("INSERT INTO joker_award_pool_entry(pool_id,uid) VALUES(?,?) ON DUPLICATE KEY UPDATE uid=VALUES(uid)",pools.getFirst(),uid);
        return ok("报名成功");
    }
}

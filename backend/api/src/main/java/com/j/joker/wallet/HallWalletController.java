package com.j.joker.wallet;

import com.j.joker.interceptor.PlayerSessionRequired;
import com.j.joker.utils.InfServerException;
import com.j.joker.vo.response.Response;
import java.io.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@ConditionalOnProperty(name="JOKER_PURE_JAVA",havingValue="true")
@PlayerSessionRequired
public class HallWalletController {
    private final HallWalletClient wallet;
    private final RoomCardAccounts accounts;
    private final com.j.joker.datasource.FlexStore db;
    public HallWalletController(HallWalletClient wallet, RoomCardAccounts accounts, com.j.joker.datasource.FlexStore db) {
        this.wallet = wallet;
        this.accounts = accounts;
        this.db = db;
    }

    @ExceptionHandler(InfServerException.class)
    public Response businessError(InfServerException e) {
        var r = new Response();
        r.setReturnCode(e.getErrorCode() != null ? e.getErrorCode() : "1");
        r.setError(e.getErrorMsg());
        return r;
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    public Response badRequest() {
        var r = new Response();
        r.setReturnCode("1");
        r.setError("请求参数无效");
        return r;
    }

    // 通信不确定态返回 HTTP 503 + 非 "1" 码，确保客户端保留幂等 requestId 而不误清除后重复扣款。
    @ExceptionHandler(IOException.class)
    public ResponseEntity<Response> upstreamUnavailable() {
        var r = new Response();
        r.setReturnCode("503");
        r.setError("钱包服务暂时繁忙，请稍后重试");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(r);
    }

    @PostMapping("/wallet/summary")
    public Response summary(@RequestParam("XYUid") long uid) {
        var response = new Response();
        response.setData(accounts.summary(uid));
        return response;
    }

    @PostMapping("/gold/save2repository")
    public Response vault(@RequestParam("XYUid") int uid,@RequestParam int type,@RequestParam int count,@RequestParam String requestId)throws IOException{
        if(type!=0 && type!=1)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST);
        return wallet.execute(uid,type,count,0,requestId);
    }
    @PostMapping("/gold/pickUpGold")
    public Response commission(@RequestParam("XYUid") int uid,@RequestParam int count,@RequestParam String requestId)throws IOException{return wallet.execute(uid,2,count,0,requestId);}

    /** 查询房主收益领取记录与来源牌局返利明细，补齐客户端收益提取对账闭环。 */
    @PostMapping("/gold/getPickUpGoldList")
    public Response pickUpHistory(@RequestParam("XYUid") long uid) {
        // 命中 repository_access_record(player_id, create_time) 复合索引，避免全局尾窗截断历史提取记录。
        var withdrawals = db.list(com.j.joker.datasource.FlexStore.select(
                        "repository_access_record", "id", "gold_count", "create_time")
                .where(com.j.joker.datasource.FlexStore.field("player_id").eq(uid))
                .and(com.j.joker.datasource.FlexStore.field("type").eq(3))
                .orderBy(com.j.joker.datasource.FlexStore.field("create_time").desc(),
                        com.j.joker.datasource.FlexStore.field("id").desc())
                .limit(30));
        var credits = db.list(com.j.joker.datasource.FlexStore.select(
                        "joker_chip_purchase", "request_id", "uid", "wanted", "rebate_activity", "rebate_rate", "rebate_gold", "rebate_time")
                .where(com.j.joker.datasource.FlexStore.field("rebate_owner").eq(uid))
                .and(com.j.joker.datasource.FlexStore.field("accepted").eq(1))
                .and(com.j.joker.datasource.FlexStore.field("rebate_gold").gt(0))
                .orderBy(com.j.joker.datasource.FlexStore.field("rebate_time").desc())
                .limit(30));
        var response = new Response();
        response.setData(java.util.Map.of("withdrawals", withdrawals, "rebates", credits));
        return response;
    }
    @PostMapping("/fortune/giftRoomCard")
    public Response gift(@RequestParam("XYUid") int uid,@RequestParam int toUserId,@RequestParam int roomCard,@RequestParam String requestId)throws IOException{return wallet.execute(uid,3,toUserId,roomCard,requestId);}
    @PostMapping("/userFirstLoginSentCard")
    public Response welcome(@RequestParam("XYUid") int uid)throws IOException{return wallet.execute(uid,4,0,0,"welcome");}
    @PostMapping("/roomCard/giftRoomCardEveryDay")
    public Response daily(@RequestParam("XYUid") int uid)throws IOException{return wallet.execute(uid,5,0,0,"daily");}
    @PostMapping("/task/playerApplyTask")
    public Response task(@RequestParam("XYUid") int uid,@RequestParam int taskId,@RequestParam(defaultValue="0") int squence)throws IOException{return wallet.execute(uid,6,taskId,squence,"task");}
    @PostMapping("/userBindingPromoter")
    public Response bind(@RequestParam("XYUid") int uid,@RequestParam int promoterId)throws IOException{return wallet.execute(uid,7,promoterId,0,"bind");}
    @PostMapping("/getRoomcard")
    public Response referral(@RequestParam("XYUid") int uid,@RequestParam int userId)throws IOException{return wallet.execute(uid,8,userId,0,"referral");}
}

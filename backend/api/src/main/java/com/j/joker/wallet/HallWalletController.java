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
    public HallWalletController(HallWalletClient wallet, RoomCardAccounts accounts) {
        this.wallet = wallet;
        this.accounts = accounts;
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

package com.j.joker.wallet;

import com.j.joker.interceptor.PlayerSessionRequired;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.core.util.ConfigUtil;
import com.j.joker.game.transport.DataRequest;
import com.j.joker.vo.response.Response;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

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

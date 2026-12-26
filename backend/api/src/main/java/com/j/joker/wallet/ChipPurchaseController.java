package com.j.joker.wallet;

import com.j.joker.datasource.FlexStore;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import com.j.joker.interceptor.PlayerSessionRequired;
import com.j.joker.game.wallet.RoomOwnerRebate;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import com.j.joker.core.util.ConfigUtil;
import com.j.joker.vo.response.Response;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name="JOKER_PURE_JAVA", havingValue="true")
@PlayerSessionRequired
public class ChipPurchaseController {
    private final DataSource db;
    private final FlexStore store;

    public ChipPurchaseController(@Qualifier("flexDataSource") DataSource db, FlexStore store) {
        this.db = db;
        this.store = store;
    }

    @ExceptionHandler(IOException.class)
    public ResponseEntity<Response> upstreamUnavailable() {
        var r = new Response();
        r.setReturnCode("503");
        r.setError("钱包服务暂时繁忙，请稍后重试");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(r);
    }

    @PostMapping("/wallet/chipRebateQuote")
    public Response quote(@RequestParam("XYUid") int uid, @RequestParam int chips,
                          @RequestParam(defaultValue="0") int rebateActivityId) throws java.sql.SQLException {
        var response=new Response();
        if (chips>0 && rebateActivityId>=0) {
            try(var connection=db.getConnection()) {
                var quote=RoomOwnerRebate.quote(connection,uid,chips,rebateActivityId,false);
                if(quote!=null) {
                    response.setData(Map.of("enabled",quote.enabled(),"ratePercent",quote.ratePercent(),
                            "feeGold",quote.feeGold(),"rebateGold",quote.rebateGold(),"ownerName",quote.ownerName(),
                            "rebateOwnerId",quote.rebateOwnerId(),"rebateActivityId",quote.rebateActivityId(),
                            "recentRooms",quote.enabled() && rebateActivityId==0
                                    ? RoomOwnerRebate.recentRooms(connection,uid) : java.util.List.of()));
                    return response;
                }
            }
        }
        response.setReturnCode("1");
        response.setError("当前无法为此活动报价，请确认收益已启用，且您与其他玩家担任的房主在同一局 302 牛牛实际结算");
        return response;
    }

    @PostMapping("/wallet/purchaseChips")
    public Response purchase(@RequestParam("XYUid") int uid, @RequestParam int chips,
                             @RequestParam String requestId,
                             @RequestParam(defaultValue="0") int rebateActivityId,
                             @RequestParam(defaultValue="0") int rebateOwnerId,
                             @RequestParam(defaultValue="0") int expectedRebateGold) throws IOException {
        var rebate=new RoomOwnerRebate.Selection(rebateActivityId,rebateOwnerId,expectedRebateGold);
        var response = new Response();
        if (chips <= 0 || !rebate.valid() || !requestId.matches("[a-zA-Z0-9_-]{8,64}")) {
            response.setReturnCode("1");
            response.setError("筹码数量或订单号无效");
            return response;
        }
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress(ConfigUtil.get("game.ip"), Integer.parseInt(ConfigUtil.get("game.port"))),2000);
            socket.setSoTimeout(5000);
            var key = requestId.getBytes(StandardCharsets.US_ASCII);
            var out = new DataOutputStream(socket.getOutputStream());
            out.writeInt(39+key.length+(rebateActivityId>0 ? 12 : 0)); out.writeShort(0x4259); out.writeShort(0);
            out.writeInt(0x301a); out.writeInt(0); out.writeShort(0);
            out.writeInt(uid); out.writeInt(0); out.writeInt(chips); out.writeInt(1200); out.writeInt(0);
            out.writeInt(key.length+1); out.write(key); out.writeByte(0);
            if (rebateActivityId>0) {
                out.writeInt(rebateActivityId); out.writeInt(rebateOwnerId); out.writeInt(expectedRebateGold);
            }
            out.flush();
            var in = new DataInputStream(socket.getInputStream());
            if (in.readInt()!=30 || in.readUnsignedShort()!=0x4259) throw new IOException("筹码购买回执长度错误");
            in.readShort();
            if (in.readInt()!=0x301a) throw new IOException("筹码购买回执命令错误");
            in.skipNBytes(6);
            int accepted=in.readInt(), after=in.readInt();
            in.readInt(); // 旧报文的钱包余额只有 32 位。这里只展示本单筹码。
            if (in.readInt()!=chips) throw new IOException("筹码购买回执数量错误");
            if (accepted==1) response.setData(Map.of("requestId",requestId,"chips",chips,"chipsAfter",after,
                    "rebateActivityId",rebateActivityId,"rebateOwnerId",rebateOwnerId,"rebateGold",expectedRebateGold));
            else {
                response.setReturnCode("1");
                response.setError("购买未执行，请核对余额、在桌状态和订单号；指定房主的订单请重新确认报价");
            }
            return response;
        }
    }

    /**
     * 将玩家可用筹码按 1:1 比例兑回钱包金币：
     * 支持全额兑回（chips=0）或指定数量部分兑回（chips>0），支持 requestId 幂等重试并返回 64 位精确金币余额。
     */
    @PostMapping("/wallet/redeemChips")
    public Response redeem(
            @RequestParam("XYUid") int uid,
            @RequestParam(defaultValue = "0") int chips,
            @RequestParam(defaultValue = "") String requestId) throws IOException {
        var response = new Response();
        String trimmedKey = requestId == null ? "" : requestId.trim();
        if (chips < 0 || (!trimmedKey.isEmpty() && !trimmedKey.matches("[a-zA-Z0-9_-]{8,64}"))) {
            response.setReturnCode("1");
            response.setError("兑回数量或请求编号格式无效");
            return response;
        }
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress(ConfigUtil.get("game.ip"), Integer.parseInt(ConfigUtil.get("game.port"))), 2000);
            socket.setSoTimeout(5000);
            var key = trimmedKey.getBytes(StandardCharsets.US_ASCII);
            var out = new DataOutputStream(socket.getOutputStream());
            // 协议 0x301d v2: 包头 14 字节 + uid(4) + rate(4,1000) + magic(-1,4) + chips(4) + keyLen(4) + key + \0(1)
            out.writeInt(35 + key.length); out.writeShort(0x4259); out.writeShort(0);
            out.writeInt(0x301d); out.writeInt(0); out.writeShort(0);
            out.writeInt(uid); out.writeInt(1000);
            out.writeInt(-1); out.writeInt(chips);
            out.writeInt(key.length + 1); out.write(key); out.writeByte(0);
            out.flush();
            var in = new DataInputStream(socket.getInputStream());
            if (in.readInt() != 34 || in.readUnsignedShort() != 0x4259) throw new IOException("筹码兑回回执长度错误");
            in.readShort();
            if (in.readInt() != 0x301d) throw new IOException("筹码兑回回执命令错误");
            in.skipNBytes(6);
            int status = in.readInt(), redeemedChips = in.readInt(), chipsAfter = in.readInt();
            long goldAfter = in.readLong();
            if (status == 0) {
                response.setData(Map.of(
                        "redeemedChips", redeemedChips,
                        "chipsAfter", chipsAfter,
                        "goldAfter", goldAfter,
                        "requestId", trimmedKey));
            } else {
                response.setReturnCode("1");
                response.setError(chips > 0
                        ? "可兑回筹码不足，或当前正处于对局/百人场占用中"
                        : "暂无可兑回筹码，或当前正处于对局/百人场占用中");
            }
            return response;
        }
    }

    /** 查询玩家本人近期筹码购买与筹码兑回流水（含手续费、关联房主返利及变动后余额）。 */
    @PostMapping("/wallet/chipRecords")
    public Response chipRecords(@RequestParam("XYUid") long uid) {
        var purchases = store.list(select("joker_chip_purchase",
                        "request_id", "wanted", "fee_gold", "accepted", "chips_after", "money_after",
                        "rebate_activity", "rebate_owner", "rebate_gold", "rebate_time")
                .where(field("uid").eq(uid))
                .orderBy(field("rebate_time").desc(), field("request_id").desc())
                .limit(20));
        var redemptions = store.list(select("joker_chip_redemption",
                        "request_id", "wanted", "redeemed_chips", "gold_credited", "accepted",
                        "chips_after", "money_after", "created_at")
                .where(field("uid").eq(uid))
                .orderBy(field("created_at").desc(), field("request_id").desc())
                .limit(20));
        var response = new Response();
        response.setData(Map.of("purchases", purchases, "redemptions", redemptions));
        return response;
    }
}

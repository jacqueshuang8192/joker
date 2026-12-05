package com.j.joker.wallet;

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
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name="JOKER_PURE_JAVA", havingValue="true")
@PlayerSessionRequired
public class ChipPurchaseController {
    private final DataSource db;

    public ChipPurchaseController(@Qualifier("flexDataSource") DataSource db) { this.db=db; }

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

    /** 将玩家当前可用筹码按 1:1 比例全额兑回钱包金币（在桌或百人占用期间拒绝执行）。 */
    @PostMapping("/wallet/redeemChips")
    public Response redeem(@RequestParam("XYUid") int uid) throws IOException {
        var response = new Response();
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress(ConfigUtil.get("game.ip"), Integer.parseInt(ConfigUtil.get("game.port"))), 2000);
            socket.setSoTimeout(5000);
            var out = new DataOutputStream(socket.getOutputStream());
            // 协议 0x301d: 包头 14 字节 + uid(4) + rate(4, 1000 表示 1:1 兑回金币)
            out.writeInt(22); out.writeShort(0x4259); out.writeShort(0);
            out.writeInt(0x301d); out.writeInt(0); out.writeShort(0);
            out.writeInt(uid); out.writeInt(1000);
            out.flush();
            var in = new DataInputStream(socket.getInputStream());
            if (in.readInt() != 22 || in.readUnsignedShort() != 0x4259) throw new IOException("筹码兑回回执长度错误");
            in.readShort();
            if (in.readInt() != 0x301d) throw new IOException("筹码兑回回执命令错误");
            in.skipNBytes(6);
            int status = in.readInt(), goldAfter = in.readInt();
            if (status == 0) {
                response.setData(Map.of("chipsAfter", 0, "goldAfter", goldAfter));
            } else {
                response.setReturnCode("1");
                response.setError("暂无可兑回筹码，或当前正处于对局/百人场占用中");
            }
            return response;
        }
    }
}

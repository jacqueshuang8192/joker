package com.j.joker.game.hundred.infrastructure;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

/** API 与大厅只传递当前会话的账号，钱包由内部 data 端点统一提交。 */
public record HundredClient(String host,int port) {
    public String execute(int tid,int uid,int action,String round,String key,int area,int chips) throws IOException {
        if(round == null || key == null) throw new IllegalArgumentException("局号或订单号不能为空");
        byte[] roundBytes = round.getBytes(StandardCharsets.UTF_8);
        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
        if(roundBytes.length>36 || keyBytes.length>64) throw new IllegalArgumentException("局号或订单号过长");
        var body=new ByteArrayOutputStream();
        var fields=new DataOutputStream(body);
        fields.writeInt(tid); fields.writeInt(uid); fields.writeInt(action);
        string(fields,roundBytes); string(fields,keyBytes); fields.writeInt(area); fields.writeInt(chips);
        return com.j.joker.game.transport.DataRequest.send(host,port,0x101d,body);
    }
    private static void string(DataOutputStream out,byte[] bytes) throws IOException {
        out.writeInt(bytes.length+1); out.write(bytes); out.writeByte(0);
    }
}

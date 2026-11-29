package com.j.joker.wallet;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.core.util.ConfigUtil;
import com.j.joker.game.transport.DataRequest;
import com.j.joker.vo.response.Response;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Service;

@Service
public class HallWalletClient {
    private final ObjectMapper json;
    public HallWalletClient(ObjectMapper json){this.json=json;}

    public Response execute(int uid,int action,int a,int b,String key)throws IOException{
        var result=new Response();
        if(uid<=0 || key==null || !key.matches("[A-Za-z0-9_-]{1,64}")){
            result.setReturnCode("1"); result.setError("请求编号无效");return result;
        }
        var body=new ByteArrayOutputStream();
        var out=new DataOutputStream(body);
        out.writeInt(uid);out.writeInt(action);out.writeInt(a);out.writeInt(b);
        var bytes=key.getBytes(StandardCharsets.US_ASCII);
        out.writeInt(bytes.length+1);out.write(bytes);out.writeByte(0);
        var answer=json.readTree(DataRequest.send(ConfigUtil.get("game.ip"),Integer.parseInt(ConfigUtil.get("game.port")),0x101e,body));
        if(answer.has("error")){result.setReturnCode("1");result.setError(answer.get("error").asText());}
        else result.setData(answer);
        return result;
    }
}

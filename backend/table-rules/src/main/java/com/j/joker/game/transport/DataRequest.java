package com.j.joker.game.transport;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

public final class DataRequest {
    private DataRequest() {}
    public static String send(String host,int port,int command,ByteArrayOutputStream body) throws IOException {
        try(var socket=new Socket()) {
            socket.connect(new InetSocketAddress(host,port),2000);
            socket.setSoTimeout(5000);
            var out=new DataOutputStream(socket.getOutputStream());
            out.writeInt(14+body.size()); out.writeShort(0x4259); out.writeShort(0); out.writeInt(command);
            out.writeInt(0); out.writeShort(0); body.writeTo(out); out.flush();
            var in=new DataInputStream(socket.getInputStream());
            int length=in.readInt();
            if(length<19 || length>256*1024 || in.readUnsignedShort()!=0x4259) throw new IOException("数据服务响应格式错误");
            in.readShort();
            if(in.readInt()!=command+0x1000) throw new IOException("数据服务响应命令错误");
            in.skipNBytes(6);
            int size=in.readInt();
            if(size!=length-18) throw new IOException("数据服务响应长度错误");
            var bytes=new byte[size-1]; in.readFully(bytes);
            if(in.readUnsignedByte()!=0) throw new IOException("数据服务响应缺少结束符");
            return new String(bytes,StandardCharsets.UTF_8);
        }
    }
}

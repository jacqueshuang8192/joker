-- 从实际配置开始，保留同一协议对象跨登录，核对房间凭据与发出的二进制包。
local config, hall, requestPath, typesPath, bytesPath, builderPath, protocolPath = table.unpack(arg)
local function noop() end
function class(_, parent)
    local cls = setmetatable({}, {__index = parent})
    cls.__index = cls
    function cls.new(...)
        local o = setmetatable({}, cls)
        o:ctor(...)
        return o
    end
    return cls
end
local pack = string.pack
package.preload.pack = function()
    string.pack = function(fmt, v)
        if fmt:sub(-1) == "A" then return v end
        return pack(fmt, v)
    end
end
local types = dofile(typesPath)
local protocol, response, pending, seenLogin, tips, wire
function import(name)
    if name:match("PACKET_DATA_TYPE$") then return types end
    if name:match("NiuNiuProtocol$") then return protocol end
    error(name)
end
print, dump = noop, noop
cc = {PACKAGE_NAME="framework", utils={ByteArray=dofile(bytesPath)}}
bm = {PACKET_DATA_TYPE=types, Logger={new=function() return {enabled=noop} end}}
package.loaded["framework.scheduler"] = {}
package.loaded["hall.HALL_PROTOCOL"] = dofile(hall .. "/HALL_PROTOCOL.lua")
CommonTips_filePath, LoginScene_filePath, Request_filePath = "test.tips", "test.login", "test.request"
package.loaded[CommonTips_filePath] = {showTips=function() tips=tips+1 end}
package.loaded["hall.tips.CommonTips"] = package.loaded[CommonTips_filePath]
package.loaded[LoginScene_filePath] = {show=noop}
package.loaded[Request_filePath] = {getGameList=function() seenLogin=seenLogin+1 end}
device = {platform="windows"}
json = {decode=function() return response end, encode=function(v) return v.roomKey or "profile" end}
cct = {createHttRq=function(options) pending=options.callBack end}
local builder = dofile(builderPath)
bm.server = {
    createPacketBuilder=function(_, cmd) return builder.new(cmd, protocol.CONFIG.CLIENT[cmd], "hall", true) end,
    send=function(_, bytes) wire=bytes:setPos(1):readBuf(bytes:getLen()) end
}
local function checkPacket(cmd, value, java)
    local length, magic, ver, opcode, game, biz = string.unpack(">I4c2I2I4I2I2", wire)
    assert(length==#wire-4 and magic=="BY" and ver==1 and opcode==cmd)
    assert(game==(java and 0 or 1) and biz==game)
    assert(wire:sub(19)==(java and pack(">i4",value) or ""))
end
local function complete(pure, key)
    response={returnCode="0", data={mtKey="route",pureJavaHall=pure,douniuKey=key,playerProfile={},hall={ip="127.0.0.1",port=4700}}}
    pending({netData="bootstrap"})
end
for _, manual in ipairs({false,true}) do
    dofile(config)
    assert(CONFIG_JAVA_DOUNIU==false and JAVA_DOUNIU==false)
    if manual then CONFIG_JAVA_DOUNIU, JAVA_DOUNIU = true, true end
    for _, groupMode in ipairs({1,2}) do
        GROUP_MODE, TpackageName = groupMode, "niuniu"
        USER_INFO, token, seenLogin, tips = {uid=123}, "session", 0, 0
        protocol = dofile(protocolPath)
        local sender = dofile((protocolPath:gsub("NiuNiuProtocol.lua$", "NiuNiuSendHandle.lua")))
        local request = dofile(requestPath)
        local descriptor = protocol.CONFIG.CLIENT[protocol.CLI_SIT_DOWN]
        local function begin() request:userLogin(USER_INFO.uid) end
        local function check(java, pure, key)
            assert(JAVA_DOUNIU==java and PURE_JAVA_HALL==pure and DOUNIU_ROOM_KEY==key)
            assert(protocol.CONFIG.CLIENT[protocol.CLI_SIT_DOWN]==descriptor)
            sender:readyNow(0); checkPacket(0x2001,0,java)
            sender:readyNow(1); checkPacket(0x2001,1,java)
            sender:sitDown(3); checkPacket(0x1031,3,java)
            sender:LoginRoom(456,3,8)
            if key then assert(wire:find(key,1,true)) end
            if not java then assert(not wire:find("pure-key",1,true)) end
        end
        begin(); local stale=pending
        begin(); complete(true,"pure-key"); check(true,true,"pure-key")
        stale({netData="stale"}); assert(seenLogin==1)
        begin(); complete(false,"mixed-key"); check(manual,false,manual and "mixed-key" or nil)
        begin(); complete(true,""); assert(tips==1 and seenLogin==2)
        assert(PURE_JAVA_HALL==false and DOUNIU_ROOM_KEY==nil)
        begin(); complete(nil,nil)
        assert(seenLogin==(manual and 2 or 3) and tips==(manual and 2 or 1))
        if not manual then check(false,false,nil) end
    end
end

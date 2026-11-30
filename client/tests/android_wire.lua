-- 在仓库根目录用 LuaJIT 运行，直接调用 APK 内的 pack、ByteArray 和大厅协议。
local assets = "client/platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets"
package.path = assets .. "/?.lua;" .. package.path

function class()
    local cls = {}
    cls.__index = cls
    function cls.new(...)
        local obj = setmetatable({}, cls)
        obj:ctor(...)
        return obj
    end
    return cls
end

local function bytes(hex)
    return (hex:gsub("..", function(pair) return string.char(tonumber(pair, 16)) end))
end

require("pack")
for _, item in ipairs({
    {"h", -32768, "8000"}, {"H", 65535, "ffff"},
    {"i", -2147483648, "80000000"}, {"i", -1, "ffffffff"}, {"i", 0, "00000000"},
    {"i", 513, "00000201"}, {"i", 2147483647, "7fffffff"}, {"I", 4294967295, "ffffffff"},
    {"l", -4294967297, "fffffffeffffffff"}, {"L", 4294967297, "0000000100000001"},
}) do
    for _, endian in ipairs({">", "<"}) do
        local format, value, wire = endian .. item[1], item[2], bytes(item[3])
        if endian == "<" then wire = wire:reverse() end
        assert(string.pack(format, value) == wire, format)
        local used, decoded = string.unpack(wire, format)
        assert(used == #wire and decoded == value, format)
    end
end
assert(string.pack(">P", "ABC") == "\0\3ABC")
assert(string.pack(">a", "ABC") == "\0\0\0\3ABC")

local ByteArray = require("framework.cc.utils.ByteArray")
local input = ByteArray.new(ByteArray.ENDIAN_BIG)
input:writeBuf(bytes("80000000ffffffff7fffffffffffffff"))
input:setPos(1)
assert(input:readInt() == -2147483648 and input:readInt() == -1)
assert(input:readInt() == 2147483647 and input:readUInt() == 4294967295)

cc = {utils = {ByteArray = ByteArray}}
bm = {PACKET_DATA_TYPE = require("src.socket.PACKET_DATA_TYPE"),
      Logger = {new = function() return {enabled = function() end} end}}
import = require
package.loaded["framework.scheduler"] = {}
json = {encode = function() return "{}" end}
JAVA_DOUNIU = true

-- 黄金样本由 Java 的 PacketCodec.encode 和 BinaryWriter 生成。
local protocol = require("hall.HALL_PROTOCOL")
local builder = require("src.socket.PacketBuilder")
local clientLogin = builder.new(protocol.CLI_LOGIN, protocol.CONFIG.CLIENT[protocol.CLI_LOGIN], "hall")
clientLogin:setParameter("uid", 123456):setParameter("storeId", 0):setParameter("kind", 1):setParameter("userInfo", "{}")
assert(clientLogin:build():getPack() == bytes("0000001e42590001000001160000000000e1702f9680707070702f7070705f341770"))
HEART_BEAT_TID = 0x070a0001
assert(require("hall.ScoketGame"):buildHeart():getPack() == bytes("0000001242590001000001100000000000ee452c702f"))

local reply = ByteArray.new(ByteArray.ENDIAN_BIG)
reply:writeBuf(bytes("0000003242590001000002010000000000007070702f7070707070707070707070707070702f70707070700f0f707070707070707070"))
reply:setPos(1)
local parser = require("src.socket.PacketParser").new(protocol.CONFIG.SERVER, "hall", false)
for _, amounts in ipairs({
    {bm.PACKET_DATA_TYPE.LONG, -2^63},
    {bm.PACKET_DATA_TYPE.ULONG, 2^63},
}) do
    local data = ByteArray.new(ByteArray.ENDIAN_BIG)
    data:writeBuf(bytes("8000000000000000"))
    data:setPos(1)
    assert(parser:readData_({}, data, amounts[1], {}) == amounts[2])
end
local ok, decoded = parser:read(reply)
assert(ok and #decoded == 1)
local login = decoded[1]
assert(login.cmd == protocol.SVR_LOGIN_OK and login.Ver == 1 and login.Tid == 0 and login.Serverlevel == -1)
io.write("Android wire format matches the Java heartbeat, hall login and login acknowledgement.\n")

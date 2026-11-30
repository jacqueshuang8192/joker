-- 由主移动工程注册 cocos.md5 后执行，覆盖旧协议使用的十六进制和原始字节。
local assets = "client/platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets"
local crypto = dofile(assets .. "/framework/crypto.lua")
cc = {}
for _, sample in ipairs({
    {"", "d41d8cd98f00b204e9800998ecf8427e"},
    {"abc", "900150983cd24fb0d6963f7d28e17f72"},
    {"千玺", "d324e15c705d4ba35fd9df0386294197"},
    {"a\0b\255", "0dd4df5b5be53b9566c53387ec9a7bac"},
    {123, "202cb962ac59075b964b07152d234b70"},
    {string.rep("a", 55), "ef1772b6dff9a122358552954ad0df65"},
    {string.rep("a", 56), "3b0c8ac703f828b04c6c197006d17218"},
    {string.rep("a", 64), "014842d480b571495a4a0363793f7367"},
    {string.rep("a", 1000000), "7707d6ae4e027c70eea2a935c2296f21"},
}) do
    local raw = sample[2]:gsub("..", function(hex) return string.char(tonumber(hex, 16)) end)
    assert(crypto.md5(sample[1]) == sample[2])
    assert(crypto.md5(sample[1], true) == raw)
end

DEBUG = 0
local files = {
    isFileExist = function(_, path) return path == "fixture" end,
    getStringFromFile = function() return "a\0b\255" end,
}
cc.FileUtils = {getInstance = function() return files end}
assert(crypto.md5file("fixture") == "0dd4df5b5be53b9566c53387ec9a7bac")
assert(crypto.md5file("missing") == nil)
print("Mobile MD5 byte and file fixtures passed.")

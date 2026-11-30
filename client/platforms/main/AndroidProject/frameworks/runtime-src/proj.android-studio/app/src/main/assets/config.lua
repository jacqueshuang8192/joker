-- 同一个域名提供登录 API，以及大厅、游戏的 WebSocket 网关。
local serverDomain = "joker.sk29.pw"
HttpAddr = "https://" .. serverDomain .. "/hbiInterface"
GAME_WSS_URL = "wss://" .. serverDomain
-- 混合部署且牛牛使用 Java 时设为 true。纯 Java 大厅会在登录后自动启用。
JAVA_DOUNIU = false
CONFIG_JAVA_DOUNIU = JAVA_DOUNIU

function resolveGameApiAddress(nativeAddress)
    if type(nativeAddress) == "string" and nativeAddress:match("^https?://") then
        return nativeAddress
    end
    return HttpAddr
end

-- 0 - disable debug info, 1 - less debug info, 2 - verbose debug info
DEBUG = 1

-- display FPS stats on screen
DEBUG_FPS = false

-- dump memory info every 10 seconds
DEBUG_MEM = false

-- load deprecated API
LOAD_DEPRECATED_API = false

-- load shortcodes API
LOAD_SHORTCODES_API = true

-- screen orientation
CONFIG_SCREEN_ORIENTATION = "landscape"
-- design resolution
CONFIG_SCREEN_WIDTH  = 1280
CONFIG_SCREEN_HEIGHT = 720

-- self design resolution
CONFIG_DESIGN_WIDTH  = 1280
CONFIG_DESIGN_HEIGHT = 720

-- win resolution
--CONFIG_WIN_WIDTH  = 2340
--CONFIG_WIN_HEIGHT = 1080

-- win resolution
CONFIG_WIN_WIDTH  = 1280
CONFIG_WIN_HEIGHT = 720


--[[CONFIG_WIN_WIDTH  = 2280
CONFIG_WIN_HEIGHT = 1080--]]
--
--[[
CONFIG_WIN_WIDTH  = 1920
CONFIG_WIN_HEIGHT = 1080--]]


-- CONFIG_WIN_WIDTH  = 2280
-- CONFIG_WIN_WIDTH  = 2340
-- CONFIG_WIN_HEIGHT = 1080 
-- CONFIG_WIN_WIDTH  = 1792
-- CONFIG_WIN_HEIGHT = 828


-- 1792×828
-- auto scale mode
CONFIG_SCREEN_AUTOSCALE = "FIXED_WIDTH"



isVerify = false
-- 当前版本的游戏资源随 APK 分发。
needUpdate = false

ios_class="CocosCaller"

android_class="org/cocos2dx/lib/CocosCaller"

luaJniClass="org/cocos2dx/lib/CocosCaller"
confilg_manager = nil

isShowErrorScene = true

isShowNetLog = false

showDumpData = true



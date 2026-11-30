local M = {}

function M.logout()
    local player = USER_INFO
    if not player or not player.uid then return end
    local base = require("hall.login.ChannelSettings").base()
    if base and player.token then
        -- 退出立即在本机生效。服务端只撤销这次登录使用的令牌。
        local xhr = cc.XMLHttpRequest:new()
        xhr:open("POST",base.."/playerUser/logout")
        xhr:setRequestHeader("Content-Type","application/x-www-form-urlencoded")
        xhr.timeout = 8
        xhr:send("XYUid="..string.urlencode(tostring(player.uid)).."&XYToken="..string.urlencode(player.token))
    end
    bm.checknetworking = false
    if bm.server then bm.server:closeSession() end
    if bm.SchedulerPool then bm.SchedulerPool:clearAll() end
    local prefs = cc.UserDefault:getInstance()
    prefs:setStringForKey("login_phone_in_local","0")
    prefs:setStringForKey("login_pwd_in_local","")
    prefs:setBoolForKey("is_login_keep_pwd",false)
    prefs:flush()
    if device.platform == "android" then
        require("cocos.cocos2d.luaj").callStaticMethod(luaJniClass,"clearPlayerSession",{},"()V")
    end
    UID, token, USER_INFO = nil, nil, {}
    PURE_JAVA_HALL, JAVA_DOUNIU, DOUNIU_ROOM_KEY = false, nil, nil
    g_hallMainLayer = nil
    display_scene("hall.hallScene",1)
end

return M

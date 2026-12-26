local M = {}

function M.base()
    local base = (HttpAddr or ""):gsub("/+$", "")
    if base:match("^https://") then return base end
    local authority = base:match("^http://([^/]+)")
    if authority then
        local host = authority:match("^([^:]+):%d+$") or authority
        if host == "localhost" or host == "127.0.0.1" then return base end
    end
end

function M.readPublic(path,callback)
    local base = M.base()
    if not base then callback({}); return end
    local xhr = cc.XMLHttpRequest:new()
    xhr:open("GET", base .. "/public/" .. path)
    xhr.timeout = 8
    xhr:registerScriptHandler(function()
        if xhr.readyState ~= nil and xhr.readyState ~= 4 then return end
        xhr:unregisterScriptHandler()
        local ok, flags = pcall(json.decode, xhr.response)
        callback(xhr.status == 200 and ok and type(flags) == "table" and flags or {})
    end)
    xhr:send()
end

function M.read(callback)
    M.readPublic("channels",callback)
end

function M.recharge(view, proceed)
    if view.channelCheckPending then return end
    view.channelCheckPending = true
    local scene = SCENENOW["scene"]
    M.read(function(flags)
        view.channelCheckPending = false
        if tolua.isnull(scene) or scene ~= SCENENOW["scene"] then return end
        if flags.recharge == true then proceed() else
            require("hall.tool.viewManager"):showTip({text = "充值暂未开放"})
        end
    end)
end

local paymentMessages = {
    payRoomCardSuccess="支付结果已返回，到账状态请以账户记录为准",
    payRoomCardFail="支付未完成", payRoomCardCancel="已取消支付", payRoomCardInvalid="支付参数无效"
}

function M.paymentEvent(event)
    local text=paymentMessages[event]
    if not text then return false end
    if SCENENOW and SCENENOW.scene and not tolua.isnull(SCENENOW.scene) then
        if event=="payRoomCardSuccess" then
            pcall(function() require("hall.scene.market.AgentEnrollment").refreshOpen() end)
            if USER_INFO and USER_INFO.uid and token and GameScene_filePath then
                pcall(function() require(GameScene_filePath):queryRoomCardCount() end)
            end
        end
        require("hall.tool.viewManager"):showTip({text=text})
    end
    return true
end

return M

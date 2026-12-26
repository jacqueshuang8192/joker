-- 将未确认的账务请求绑定到服务器、玩家和业务参数。设备重启或重新登录后仍可取回原回执。
local fields = {
    ["/playerXXX"] = {"playerId2", "count", "remark"},
    ["/goods/exchange"] = {"goodsId"},
    ["/gold/pickUpGold"] = {"count"},
    ["/gold/save2repository"] = {"type", "count"},
    ["/fortune/giftRoomCard"] = {"toUserId", "roomCard"},
    ["/cleanClubPlayerStorePoint"] = {"groupId", "opeCleanUid", "opeCount"}
}

local function storageKey(url, uid, names, data)
    local parts = {url, tostring(uid)}
    for _,name in ipairs(names) do
        local value = tostring(data[name] or "")
        parts[#parts+1] = #value .. ":" .. value
    end
    return "jokerWalletPending:" .. crypto.md5(table.concat(parts, "|"), false)
end

local function wrap(transport)
    return function(request)
        local base, uid = HttpAddr, USER_INFO and USER_INFO.uid
        local path = base and request.url:sub(1,#base) == base and request.url:sub(#base+1)
        if not PURE_JAVA_HALL or not uid or not fields[path] then return transport(request) end

        local data = request.date or request.data or {}
        local store = cc.UserDefault:getInstance()
        local key = storageKey(request.url, uid, fields[path], data)
        local id = store:getStringForKey(key, "")
        if id == "" then
            local seq = store:getIntegerForKey("diamondGiftSequence", 0) + 1
            store:setIntegerForKey("diamondGiftSequence", seq)
            id = data.requestId or crypto.md5(table.concat({tostring(token), tostring(os.time()), tostring(seq)}, ":"), false)
            store:setStringForKey(key, id)
            store:flush()
        end

        local function pending()
            return HttpAddr == base and USER_INFO and USER_INFO.uid == uid and store:getStringForKey(key, "") == id
        end
        local attempt = {}
        for k,v in pairs(request) do attempt[k] = v end
        attempt.date = {}
        for k,v in pairs(data) do attempt.date[k] = v end
        attempt.date.requestId = id
        attempt.encodeForm = true
        local function uncertain()
            if not pending() then return end
            require(NetworkLoadingView_filePath):removeView(11)
            if request.onUncertain then request.onUncertain() end
            if request.onFailure then request.onFailure(); return end
            require(CommonTips_filePath):showTips({type=2, title="交易结果待确认",
                content="服务器可能已经处理。点确定查询本次结果，也可以稍后重新提交相同操作。",
                callBackSure=function() if pending() then cct.createHttRq(request) end end})
        end
        attempt.onFailure = uncertain
        attempt.callBack = function(result)
            if not pending() then return end
            local raw = result and result.netData or ""
            local ok, body = true, raw
            if type(raw) ~= "table" then
                ok, body = pcall(json.decode, raw)
            end
            local code = ok and type(body) == "table" and tonumber(body.returnCode)
            -- 网关繁忙 (106) 或服务端 5xx 错误同样保留本地 requestId，以便重发时幂等对账
            if not code or code == 106 or code >= 500 then uncertain(); return end
            if store.deleteValueForKey then store:deleteValueForKey(key) else store:setStringForKey(key, "") end
            store:flush()
            if request.callBack then request.callBack(result) end
        end
        return transport(attempt)
    end
end

return {wrap=wrap, tracked=fields}

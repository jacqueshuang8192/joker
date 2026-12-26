local rank_list = class("rank_list")

local _w = nil
local isShow = false
local s = nil
local rankDataCache = nil
local rankDataCacheUid = nil
local rankDataCacheAt = 0

local function safeDecode(raw)
    if type(raw) == "table" then return raw end
    if type(raw) ~= "string" or raw == "" then return nil end
    local ok, res = pcall(json.decode, raw)
    if ok then return res end
    return nil
end

local function clearRankStateOverlay()
    if not s or tolua.isnull(s) then return end
    local old = s:getChildByName("RankStateOverlay")
    if old then old:removeFromParent() end
end

local function showRankStateOverlay(titleText, subtitleText, retryFn)
    if not s or tolua.isnull(s) then return end
    clearRankStateOverlay()
    local target = (_w and _w["rank_list"] and not tolua.isnull(_w["rank_list"])) and _w["rank_list"] or s
    local size = target:getContentSize()
    local w = (size and size.width and size.width > 0) and size.width or 720
    local h = (size and size.height and size.height > 0) and size.height or 420
    local pos = (target == s) and cc.p(0, 0) or cc.p(target:getPositionX(), target:getPositionY())

    local overlay = ccui.Layout:create()
    overlay:setName("RankStateOverlay")
    overlay:setContentSize(cc.size(w, h))
    overlay:setAnchorPoint(target:getAnchorPoint())
    overlay:setPosition(pos)
    overlay:setTouchEnabled(false)

    local okT, theme = pcall(require, "hall.Theme")
    local titleColor = (okT and theme and theme.paper) or cc.c3b(245, 240, 228)
    local subColor = (okT and theme and theme.lightMuted) or cc.c3b(190, 196, 206)
    local accentColor = (okT and theme and theme.gold) or cc.c3b(228, 184, 92)

    local title = ccui.Text:create(titleText or "", "", 24)
    title:setColor(titleColor)
    title:setPosition(cc.p(w / 2, h / 2 + (retryFn and 32 or 12)))
    overlay:addChild(title)

    if subtitleText and subtitleText ~= "" then
        local sub = ccui.Text:create(subtitleText, "", 17)
        sub:setColor(subColor)
        sub:setPosition(cc.p(w / 2, h / 2 + (retryFn and -2 or -20)))
        overlay:addChild(sub)
    end

    if retryFn then
        local btn = ccui.Button:create()
        btn:setTitleText("点击重试")
        btn:setTitleFontSize(22)
        btn:setTitleColor(accentColor)
        btn:setScale9Enabled(true)
        btn:setContentSize(cc.size(160, 44))
        btn:setPosition(cc.p(w / 2, h / 2 - 48))
        btn:addTouchEventListener(function(_, ev)
            if ev == TOUCH_EVENT_ENDED then
                retryFn()
            end
        end)
        overlay:addChild(btn)
    end

    s:addChild(overlay, 20)
end

function rank_list:ctor()
    rank_list.super.ctor(self)
end

function rank_list:show()
    if SCENENOW and SCENENOW["scene"] then
        s = SCENENOW["scene"]:getChildByName("rank_list")
        if s then
            s:removeSelf()
        end

        if device.platform == "ios" then
            if isiOSVerify then
                s = cc.CSLoader:createNode("hall/scene/res/" .. resFolder .. "/rank/rank_list.csb")
            else
                s = cc.CSLoader:createNode(cc.FileUtils:getInstance():getWritablePath() .. "hall/scene/res/" .. resFolder .. "/rank/rank_list.csb")
            end
        else
            s = cc.CSLoader:createNode("hall/scene/res/" .. resFolder .. "/rank/rank_list.csb")
        end
        s:setName("rank_list")
        SCENENOW["scene"]:addChild(s)
        isShow = true

        _w = self:loadChildrenWidget(s)
        if _w["back_bt"] then
            _w["back_bt"]:addTouchEventListener(rank_list.touchEvent)
        end
        self:queryRankList(false)
    end
end

function rank_list:loadChildrenWidget(_node, _childrenTable)
    local function func(node, childrenTable)
        if node ~= nil and node:getChildrenCount() <= 0 then return end
        local cTable = node:getChildren()
        for i, v in ipairs(cTable) do
            childrenTable[v:getName()] = v
            func(v, childrenTable)
        end
    end
    if _childrenTable == nil then _childrenTable = {} end
    func(_node, _childrenTable)
    return _childrenTable
end

function rank_list.touchEvent(sender, event)
    local name = sender:getName()
    if event == TOUCH_EVENT_BEGAN then
        require("hall.GameCommon"):playEffectSound(HallButtonClickVoice_filePath)
        sender:setScale(0.9)
    end
    if event == TOUCH_EVENT_CANCELED then
        sender:setScale(1.0)
    end
    if event == TOUCH_EVENT_ENDED then
        sender:setScale(1.0)
        if name == "back_bt" then
            isShow = false
            if s and not tolua.isnull(s) then
                s:removeSelf()
            end
            s = nil
            _w = nil
        end
    end
end

function rank_list:showRankList(rankList)
    if not _w or not _w["rank_list"] or tolua.isnull(_w["rank_list"]) then
        return
    end
    _w["rank_list"]:removeAllChildren()
    if type(rankList) ~= "table" or #rankList == 0 then
        showRankStateOverlay("暂无排行榜数据", "稍后再来查看最新金币榜", function()
            self:queryRankList(true)
        end)
        return
    end
    clearRankStateOverlay()

    for k, v in ipairs(rankList) do
        if k > 10 then
            break
        end
        if type(v) == "table" then
            local itemLayout = _w["itemLayout"]:clone()
            local _itemW = self:loadChildrenWidget(itemLayout)
            itemLayout:setVisible(true)

            _itemW["rank_txt"]:setString(tostring(k))

            if k == 1 then
                _itemW["rank_txt"]:setTextColor(cc.c3b(0xdc, 0x07, 0x25))
            elseif k == 2 then
                _itemW["rank_txt"]:setTextColor(cc.c3b(0xd0, 0xce, 0xcd))
            elseif k == 3 then
                _itemW["rank_txt"]:setTextColor(cc.c3b(0xd4, 0x8a, 0x0a))
            else
                _itemW["rank_txt"]:setTextColor(cc.c3b(0x9b, 0x59, 0x12))
            end

            _itemW["rank_img"] = display.newSprite("hall/scene/res/" .. resFolder .. "/image/rank/rank_normal.png"):addTo(itemLayout, 0)
            _itemW["rank_img"]:setPosition(cc.p(56, 51))
            _itemW["rank_txt"]:setZOrder(1)

            if k < 4 then
                _itemW["rank_img"]:setVisible(true)
                _itemW["rank_txt"]:setVisible(true)
                _itemW["rank_img"]:setTexture("hall/scene/res/" .. resFolder .. "/image/rank/rank_" .. k .. ".png")
            else
                _itemW["rank_img"]:setVisible(true)
                _itemW["rank_txt"]:setVisible(true)
            end

            local nick = tostring(v["nickNmae"] or v["nickName"] or "")
            require("hall.GameCommon"):getUserHead(v["headURL"], "", "", _itemW["rank_head"], 60, false, nick)
            _itemW["player_id"]:setString(nick)

            local goldNum = tonumber(v["goldCount"]) or 0
            local goldText = tostring(goldNum)
            if goldNum > 10000 then
                goldText = string.format("%0.1f", math.floor(goldNum / 1000) / 10) .. "万"
            end
            _itemW["player_coin"]:setString(goldText)
            _itemW["player_coin"]:setColor(cc.c3b(255, 255, 0))

            if v["sign"] ~= nil and v["sign"] ~= "" and v["sign"] ~= "0" then
                _itemW["player_sign"]:setString(tostring(v["sign"]))
            else
                _itemW["player_sign"]:setString("")
            end

            _w["rank_list"]:pushBackCustomItem(itemLayout)
        end
    end

    _w["rank_list"]:jumpToTop()
    _w["rank_list"]:setScrollBarEnabled(false)
end

-- 查询排行榜（按 UID 与 60 秒 TTL 缓存，支持失败重试与刷新）
function rank_list:queryRankList(forceRefresh)
    local curUid = USER_INFO and USER_INFO["uid"]
    local nowSec = os.time()
    if not forceRefresh and rankDataCache and rankDataCacheUid == curUid and (nowSec - rankDataCacheAt) < 60 then
        self:showRankList(rankDataCache)
        return
    end

    showRankStateOverlay("正在加载排行榜…", "请稍候", nil)
    local params = {}
    params["interfaceType"] = "J"

    cct.createHttRq({
        url = HttpAddr .. "/gold/getGoldRanking",
        date = params,
        type_ = "POST",
        requestMsg = "",
        isshowfailTip = false,
        onFailure = function()
            if not isShow then return end
            showRankStateOverlay("排行榜加载失败", "请检查网络连接后重试", function()
                self:queryRankList(true)
            end)
        end,
        callBack = function(data)
            if not isShow or not _w or tolua.isnull(_w["rank_list"]) then
                return
            end
            if SCENENOW and SCENENOW["name"] ~= GameScene_filePath then
                return
            end
            local responseData = safeDecode(data and data.netData)
            if type(responseData) == "table" and tonumber(responseData.returnCode) == 0 then
                local rawList = responseData.data
                local parsedList = type(rawList) == "table" and rawList or safeDecode(rawList)
                if type(parsedList) == "table" then
                    rankDataCache = parsedList
                    rankDataCacheUid = curUid
                    rankDataCacheAt = os.time()
                    self:showRankList(parsedList)
                    return
                end
            end
            local errMsg = (type(responseData) == "table" and responseData.error) or "服务响应异常，请稍后重试"
            showRankStateOverlay("排行榜加载失败", tostring(errMsg), function()
                self:queryRankList(true)
            end)
        end
    })
end

return rank_list

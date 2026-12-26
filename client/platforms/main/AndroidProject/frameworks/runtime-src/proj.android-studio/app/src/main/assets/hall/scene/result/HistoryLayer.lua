local HistoryLayer = class("HistoryLayer")

local history_cell
local myRecord_cell
local othersRecord_cell

local history_plane
local myRecord_plane

local isShow = false

local okTs, tsMod = pcall(require, "hall.roomPlay.transcribe")
local ts = (okTs and type(tsMod) == "table" and tsMod.new) and tsMod.new() or nil

local selected_level = 0

local _w = nil

local coinData = nil
local friendData = nil

local firstOpen = true
local isDetail = false
local activeMode = "friend"
local lastDetailActivityId = nil

local WinColor = cc.c3b(0x0E, 0xEF, 0x0E)
local LoseColor = cc.c3b(0xf7, 0x07, 0x2e)

local ResultCsb_filePath = "hall/res/csb/history/HistoryLayer.csb"
local ItemDetailCsb = "hall/res/csb/history/item_detail.csb"
local ItemHistoryCsb = "hall/res/csb/history/item_history.csb"

local function safeDecodeTable(raw)
    if type(raw) == "table" then return raw end
    if type(raw) ~= "string" or raw == "" then return nil end
    local ok, res = pcall(json.decode, raw)
    if ok and type(res) == "table" then return res end
    return nil
end

local function formatRecordTime(rawTime)
    local num = tonumber(rawTime)
    if not num or num <= 0 then return "" end
    if num > 100000000000 then num = math.floor(num / 1000) end
    local ok, formatted = pcall(os.date, "%Y-%m-%d %H:%M:%S", num)
    return ok and formatted or ""
end

local function showQuickTip(text)
    if viewMgr and viewMgr.showTip then
        viewMgr:showTip({text = text})
    elseif CommonTips_filePath then
        local ok, ct = pcall(require, CommonTips_filePath)
        if ok and ct and ct.showTips then
            ct:showTips({type = 3, title = "提示", content = text})
        end
    end
end

local function copyRoomNumber(roomNum)
    local text = tostring(roomNum or ""):match("^%s*(.-)%s*$")
    if text == "" then return end
    local copied = false
    local okApi, supApi = pcall(require, "hall.support.SupportApi")
    if okApi and type(supApi) == "table" and type(supApi.copyToClipboard) == "function" then
        local okCall, res = pcall(supApi.copyToClipboard, "战绩房号", "房号已复制：" .. text, text)
        if okCall and res ~= false then copied = true end
    end
    if not copied then
        local gsMod = GameSetting_filePath or "hall.GameSetting"
        local okGs, gs = pcall(require, gsMod)
        if okGs and type(gs) == "table" and type(gs.copyToClipboard) == "function" then
            local okCall, res = pcall(gs.copyToClipboard, gs, text)
            if okCall and res ~= false then copied = true end
        end
    end
    showQuickTip(copied and ("已复制房号：" .. text) or ("房号：" .. text))
end

local function clearStateOverlay()
    if not _w or not history_plane or tolua.isnull(history_plane) then return end
    local old = history_plane:getChildByName("HistoryStateOverlay")
    if old then old:removeFromParent() end
end

local function showStateOverlay(titleText, subtitleText, retryFn)
    if not history_plane or tolua.isnull(history_plane) then return end
    clearStateOverlay()
    local size = history_plane:getContentSize()
    local w = (size and size.width and size.width > 0) and size.width or 960
    local h = (size and size.height and size.height > 0) and size.height or 540
    local overlay = ccui.Layout:create()
    overlay:setName("HistoryStateOverlay")
    overlay:setContentSize(cc.size(w, h))
    overlay:setPosition(cc.p(0, 0))
    overlay:setTouchEnabled(false)

    local okT, theme = pcall(require, "hall.Theme")
    local titleColor = (okT and theme and theme.paper) or cc.c3b(245, 240, 228)
    local subColor = (okT and theme and theme.lightMuted) or cc.c3b(190, 196, 206)
    local accentColor = (okT and theme and theme.gold) or cc.c3b(228, 184, 92)

    local title = ccui.Text:create(titleText or "", "", 26)
    title:setColor(titleColor)
    title:setPosition(cc.p(w / 2, h / 2 + (retryFn and 36 or 14)))
    overlay:addChild(title)

    if subtitleText and subtitleText ~= "" then
        local sub = ccui.Text:create(subtitleText, "", 18)
        sub:setColor(subColor)
        sub:setPosition(cc.p(w / 2, h / 2 + (retryFn and 0 or -22)))
        overlay:addChild(sub)
    end

    if retryFn then
        local btn = ccui.Button:create()
        btn:setTitleText("点击重试")
        btn:setTitleFontSize(22)
        btn:setTitleColor(accentColor)
        btn:setScale9Enabled(true)
        btn:setContentSize(cc.size(164, 46))
        btn:setPosition(cc.p(w / 2, h / 2 - 52))
        btn:addTouchEventListener(function(_, ev)
            if ev == TOUCH_EVENT_ENDED then
                retryFn()
            end
        end)
        overlay:addChild(btn)
    end

    history_plane:addChild(overlay, 20)
end

function HistoryLayer:removeScene()
    isShow = false
    local s = SCENENOW and SCENENOW["scene"] and SCENENOW["scene"]:getChildByName("HistoryLayer")
    if s then
        s:removeFromParent()
    end
    history_plane = nil
    myRecord_plane = nil
    _w = nil
    coinData = nil
    friendData = nil
    lastDetailActivityId = nil
end

function HistoryLayer:showHistoryLayer(currentPlayMode)
    if not SCENENOW or not SCENENOW["scene"] then return end
    self:removeScene()
    isShow = true
    firstOpen = true
    isDetail = false

    local s = cc.CSLoader:createNode(ResultCsb_filePath):addTo(SCENENOW["scene"])
    s:setName("HistoryLayer")

    local layout = s:getChildByName("root_ly")
    history_plane = layout:getChildByName("history_plane")
    myRecord_plane = layout:getChildByName("myRecord_plane")
    local othersRecord_plane = layout:getChildByName("othersRecord_plane")

    _w = self:loadChildrenWidget(s)

    local zhanjiText = s:getChildByName("zhanjiText")
    if zhanjiText then zhanjiText:setString("") end

    local his_coin_btn = s:getChildByName("his_coin_btn")
    local his_friend_btn = s:getChildByName("his_friend_btn")

    if currentPlayMode == 0 then
        activeMode = "coin"
        _w["his_coin_btn"]:setEnabled(false)
        _w["his_friend_btn"]:setEnabled(true)
        self:getCoinData()
    else
        activeMode = "friend"
        firstOpen = false
        _w["his_coin_btn"]:setEnabled(true)
        _w["his_friend_btn"]:setEnabled(false)
        self:getFriendData()
    end

    if onlyHasRoomCardMode == true then
        _w["his_coin_btn"]:setVisible(false)
        _w["his_friend_btn"]:setPosition(_w["his_coin_btn"]:getPosition())
    elseif onlyHasGoldMode == true then
        _w["his_friend_btn"]:setVisible(false)
    end

    if othersRecord_plane then othersRecord_plane:setVisible(false) end

    local back_bt = layout:getChildByName("back_bt")

    local share_action = s:getChildByName("share_action")
    if share_action then
        share_action:setVisible(false)
        share_action:addTouchEventListener(function(sender, event)
            if event == TOUCH_EVENT_BEGAN then
                sender:setScale(0.9)
            elseif event == TOUCH_EVENT_CANCELED then
                sender:setScale(1.0)
            elseif event == TOUCH_EVENT_ENDED then
                sender:setScale(1.0)
                if device.platform == "android" then
                    require("hall.common.ShareLayer"):showShareLayer("分享结果", "", "screen", "")
                elseif device.platform ~= "windows" then
                    require("hall.common.ShareLayer"):shareGroupResultForIOS()
                end
            end
        end)
    end

    local function touchButtonEvent(sender, event)
        if event == TOUCH_EVENT_ENDED then
            require("hall.GameCommon"):playEffectSound(HallButtonClickVoice_filePath)
            if sender == back_bt then
                if isDetail then
                    isDetail = false
                    activeMode = "friend"
                    if friendData ~= nil then
                        self:initFriendTable(friendData)
                    else
                        self:getFriendData()
                    end
                else
                    self:removeScene()
                end
            elseif sender == his_coin_btn then
                isDetail = false
                activeMode = "coin"
                _w["his_coin_btn"]:setEnabled(false)
                _w["his_friend_btn"]:setEnabled(true)
                if coinData == nil then
                    self:getCoinData()
                else
                    self:initCoinTable(coinData)
                end
            elseif sender == his_friend_btn then
                isDetail = false
                activeMode = "friend"
                _w["his_coin_btn"]:setEnabled(true)
                _w["his_friend_btn"]:setEnabled(false)
                if firstOpen or friendData == nil then
                    firstOpen = false
                    self:getFriendData()
                else
                    self:initFriendTable(friendData)
                end
            end
        end
    end

    if back_bt then back_bt:addTouchEventListener(touchButtonEvent) end
    if his_coin_btn then his_coin_btn:addTouchEventListener(touchButtonEvent) end
    if his_friend_btn then his_friend_btn:addTouchEventListener(touchButtonEvent) end
end

-- 请求金币场数据
function HistoryLayer:getCoinData()
    if _w and not tolua.isnull(_w["myRecord_scroll"]) then
        _w["myRecord_scroll_detail"]:setVisible(false)
        _w["myRecord_scroll"]:setVisible(true)
        _w["myRecord_scroll_friend"]:setVisible(false)
    end
    showStateOverlay("正在加载金币场战绩…", "请稍候", nil)
    local params = {}
    params["userId"] = USER_INFO and USER_INFO["uid"]
    params["currentPage"] = 1
    params["pageSize"] = 30
    params["interfaceType"] = "J"
    cct.createHttRq({
        url = HttpAddr .. "/freeGame/queryGoldActivitiesByUserId",
        date = params,
        type_ = "POST",
        isshowfailTip = false,
        onFailure = function()
            if not isShow or activeMode ~= "coin" then return end
            showStateOverlay("金币场战绩加载失败", "请检查网络连接后重试", function()
                self:getCoinData()
            end)
        end,
        callBack = function(data)
            if not isShow or not _w then return end
            local netData = safeDecodeTable(data and data["netData"])
            if netData and tonumber(netData.returnCode) == 0 then
                local sData = type(netData.data) == "table" and netData.data or {}
                coinData = sData
                if activeMode == "coin" then
                    self:initCoinTable(coinData)
                end
            elseif activeMode == "coin" then
                local errMsg = (netData and netData.error) or "服务响应异常，请稍后重试"
                showStateOverlay("金币场战绩加载失败", tostring(errMsg), function()
                    self:getCoinData()
                end)
            end
        end
    })
end

-- 请求好友场数据
function HistoryLayer:getFriendData()
    if _w and not tolua.isnull(_w["myRecord_scroll_friend"]) then
        _w["myRecord_scroll_detail"]:setVisible(false)
        _w["myRecord_scroll"]:setVisible(false)
        _w["myRecord_scroll_friend"]:setVisible(true)
    end
    showStateOverlay("正在加载好友场战绩…", "请稍候", nil)
    local params = {}
    params["userId"] = USER_INFO and USER_INFO["uid"]
    params["currentPage"] = 1
    params["pageSize"] = 150
    params["interfaceType"] = "J"
    cct.createHttRq({
        url = HttpAddr .. "/freeGame/queryCardActivitiesByUserId",
        date = params,
        type_ = "POST",
        isshowfailTip = false,
        onFailure = function()
            if not isShow or activeMode ~= "friend" or isDetail then return end
            showStateOverlay("好友场战绩加载失败", "请检查网络连接后重试", function()
                self:getFriendData()
            end)
        end,
        callBack = function(data)
            if not isShow or not _w then return end
            local netData = safeDecodeTable(data and data["netData"])
            if netData and tonumber(netData.returnCode) == 0 then
                local sData = type(netData.data) == "table" and netData.data or {}
                friendData = sData
                if activeMode == "friend" and not isDetail then
                    self:initFriendTable(friendData)
                end
            elseif activeMode == "friend" and not isDetail then
                local errMsg = (netData and netData.error) or "服务响应异常，请稍后重试"
                showStateOverlay("好友场战绩加载失败", tostring(errMsg), function()
                    self:getFriendData()
                end)
            end
        end
    })
end

-- 获取子控件table
function HistoryLayer:loadChildrenWidget(_node, _childrenTable)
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

-- 创建金币场战绩列表
function HistoryLayer:initCoinTable(data)
    if not _w or tolua.isnull(_w["myRecord_scroll"]) or type(data) ~= "table" then
        return
    end

    _w["myRecord_scroll_detail"]:setVisible(false)
    _w["myRecord_scroll"]:setVisible(true)
    _w["myRecord_scroll_friend"]:setVisible(false)
    local history_background = _w["history_plane"] and _w["history_plane"]:getChildByName("history_background")
    if history_background then history_background:setVisible(true) end

    _w["myRecord_scroll"]:removeAllChildren()
    local rendered = 0
    for k, v in ipairs(data) do
        local parsed = type(v) == "table" and safeDecodeTable(v["content"])
        if parsed and type(parsed["userinfos"]) == "table" then
            local itemLayout = _w["itemLayout"]:clone()
            local _itemW = self:loadChildrenWidget(itemLayout)
            itemLayout:setVisible(true)
            local gameName = tostring(parsed["gameName"] or "")
            local roomNumb = tostring(parsed["roomNumb"] or "")
            _itemW["room_id"]:setString(gameName .. "    房间号：" .. roomNumb)
            for _, p in pairs(parsed["userinfos"]) do
                if type(p) == "table" and tonumber(p["uid"]) == tonumber(USER_INFO and USER_INFO["uid"]) then
                    local nickName = require("hall.GameCommon"):formatNick(p["nickName"] or "", 6)
                    _itemW["player_nick"]:setString(nickName)
                    require("hall.GameCommon"):getUserHead(p["photoUrl"], "", "", _itemW["player_head"], 60, false, p["nickName"])
                    local scoreNum = tonumber(p["score"]) or 0
                    local scoreText = tostring(scoreNum)
                    if scoreNum > 0 then
                        scoreText = "+" .. tostring(require(GameCommon_filePath):formatGold(scoreNum))
                        _itemW["player_score"]:setColor(WinColor)
                    elseif scoreNum < 0 then
                        scoreText = tostring(require(GameCommon_filePath):formatGold(scoreNum))
                        _itemW["player_score"]:setColor(LoseColor)
                    end
                    _itemW["player_score"]:setString(scoreText)
                end
            end
            _w["myRecord_scroll"]:pushBackCustomItem(itemLayout)
            rendered = rendered + 1
            if rendered >= 30 then break end
        end
    end
    _w["myRecord_scroll"]:jumpToTop()
    if rendered == 0 then
        showStateOverlay("暂无金币场战绩", "完成金币场对局后可在此查看历史记录", nil)
    else
        clearStateOverlay()
    end
end

-- 创建好友场战绩列表
function HistoryLayer:initFriendTable(data)
    if not _w or tolua.isnull(_w["myRecord_scroll_friend"]) or type(data) ~= "table" then
        return
    end

    _w["myRecord_scroll_detail"]:setVisible(false)
    _w["myRecord_scroll"]:setVisible(false)
    _w["myRecord_scroll_friend"]:setVisible(true)

    _w["myRecord_scroll_friend"]:removeAllChildren()
    local rendered = 0
    for k, v in ipairs(data) do
        local parsed = type(v) == "table" and safeDecodeTable(v["content"])
        if parsed and type(parsed["userinfos"]) == "table" then
            local historycell = cc.CSLoader:createNode(ItemHistoryCsb)
            local itemLayout = historycell:getChildByName("itemLayout")
            local _itemW = self:loadChildrenWidget(itemLayout)
            itemLayout:removeFromParent()
            _itemW["num_lb"]:setString(tostring(k))
            local gameName = tostring(parsed["gameName"] or "")
            local roomNum = tostring(parsed["roomNum"] or "")
            local time_str = formatRecordTime(parsed["gameTime"])

            _itemW["roomName_lb"]:setString(roomNum ~= "" and (roomNum .. " [复制]") or "")
            _itemW["roomName_yx"]:setString(gameName)
            _itemW["time_lb"]:setString(time_str)

            -- 一键复制好友房房号（便于发给好友或提交客服工单核查）
            if roomNum ~= "" and _itemW["roomName_lb"] then
                _itemW["roomName_lb"]:setTouchEnabled(true)
                _itemW["roomName_lb"]:addTouchEventListener(function(_, ev)
                    if ev == TOUCH_EVENT_ENDED then
                        copyRoomNumber(roomNum)
                    end
                end)
            end

            for i = 1, 10 do
                if _itemW["player_" .. i] then
                    _itemW["player_" .. i]:setVisible(false)
                end
            end

            for o, p in ipairs(parsed["userinfos"]) do
                if o <= 10 and type(p) == "table" and _itemW["player_" .. o] then
                    _itemW["player_" .. o]:setVisible(true)
                    local nickName = require("hall.GameCommon"):formatNick(p["nickName"] or "", 6)
                    _itemW["playername_" .. o]:setString(nickName)
                    local scoreNum = tonumber(p["score"]) or 0
                    local scoreText = tostring(scoreNum)
                    if scoreNum > 0 then
                        scoreText = "+" .. scoreText
                        _itemW["score_" .. o]:setColor(WinColor)
                    elseif scoreNum < 0 then
                        _itemW["score_" .. o]:setColor(LoseColor)
                    end
                    _itemW["score_" .. o]:setString(scoreText)
                end
            end

            _itemW["detail_btn"]:addTouchEventListener(function(_, event)
                if event == TOUCH_EVENT_ENDED then
                    isDetail = true
                    lastDetailActivityId = v["activityId"]
                    self:getRoundDetailTable(v["activityId"])
                end
            end)

            _w["myRecord_scroll_friend"]:pushBackCustomItem(itemLayout)
            rendered = rendered + 1
            if rendered >= 30 then break end
        end
    end
    _w["myRecord_scroll_friend"]:jumpToTop()
    if rendered == 0 then
        showStateOverlay("暂无好友场战绩", "参与好友房对局后可在此查看战绩与回放", nil)
    else
        clearStateOverlay()
    end
end

-- 获取单场游戏每局战绩详情数据
function HistoryLayer:getRoundDetailTable(activityId)
    if _w and not tolua.isnull(_w["myRecord_scroll_detail"]) then
        _w["myRecord_scroll_detail"]:removeAllChildren()
        _w["myRecord_scroll_detail"]:setVisible(true)
        _w["myRecord_scroll"]:setVisible(false)
        _w["myRecord_scroll_friend"]:setVisible(false)
    end
    showStateOverlay("正在加载对局明细…", "请稍候", nil)
    local params = {}
    params["userId"] = USER_INFO and USER_INFO["uid"]
    params["activityId"] = activityId
    params["interfaceType"] = "J"
    cct.createHttRq({
        url = HttpAddr .. "/freeGame/queryCardActivities2RoundByUserId",
        date = params,
        type_ = "POST",
        isshowfailTip = false,
        onFailure = function()
            if not isShow or not isDetail then return end
            showStateOverlay("对局明细加载失败", "请检查网络连接后重试", function()
                self:getRoundDetailTable(activityId)
            end)
        end,
        callBack = function(data)
            if not isShow or not _w or not isDetail then return end
            local netData = safeDecodeTable(data and data["netData"])
            if netData and tonumber(netData.returnCode) == 0 then
                local sData = type(netData.data) == "table" and netData.data or {}
                self:initRoundDetailTable(sData, activityId)
            else
                local errMsg = (netData and netData.error) or "服务响应异常，请稍后重试"
                showStateOverlay("对局明细加载失败", tostring(errMsg), function()
                    self:getRoundDetailTable(activityId)
                end)
            end
        end
    })
end

-- 创建单场游戏每局战绩详情列表
function HistoryLayer:initRoundDetailTable(data, activityId)
    if not _w or tolua.isnull(_w["myRecord_scroll_detail"]) or type(data) ~= "table" then
        return
    end

    _w["myRecord_scroll_detail"]:removeAllChildren()
    _w["myRecord_scroll_detail"]:setVisible(true)
    _w["myRecord_scroll"]:setVisible(false)
    _w["myRecord_scroll_friend"]:setVisible(false)

    local rendered = 0
    for _, v in ipairs(data) do
        local parsed = type(v) == "table" and safeDecodeTable(v["content"])
        if parsed and type(parsed["userinfos"]) == "table" then
            local NickNameTable = {}
            local historycell = cc.CSLoader:createNode(ItemDetailCsb)
            local itemLayout = historycell:getChildByName("itemLayout")
            local _itemW = self:loadChildrenWidget(itemLayout)
            itemLayout:removeFromParent()

            _itemW["num_lb"]:setString("第" .. tostring(v["roundIndex"] or "") .. "局")
            local gameName = tostring(parsed["gameName"] or "")

            for i = 1, 10 do
                if _itemW["player_" .. i] then
                    _itemW["player_" .. i]:setVisible(false)
                end
            end

            for o, p in ipairs(parsed["userinfos"]) do
                if o <= 10 and type(p) == "table" and _itemW["player_" .. o] then
                    _itemW["player_" .. o]:setVisible(true)
                    local nickName = tostring(p["nickName"] or "")
                    if p["uid"] ~= nil then NickNameTable[p["uid"]] = nickName end
                    _itemW["playername_" .. o]:setString(nickName)
                    local scoreNum = tonumber(p["score"]) or 0
                    local scoreText = tostring(scoreNum)
                    if scoreNum > 0 then
                        scoreText = "+" .. scoreText
                        _itemW["score_" .. o]:setColor(WinColor)
                    elseif scoreNum < 0 then
                        _itemW["score_" .. o]:setColor(LoseColor)
                    end
                    _itemW["score_" .. o]:setString(scoreText)
                end
            end

            local itempanel = itemLayout:getChildByName("itempanel")
            local playback_btn = itempanel and itempanel:getChildByName("playback_btn")
            _w["myRecord_scroll_detail"]:pushBackCustomItem(itemLayout)
            rendered = rendered + 1

            if playback_btn then
                if gameName ~= "" and (string.find(gameName, "快乐麻将") or string.find(gameName, "斗地主") or string.find(gameName, "跑得快") or string.find(gameName, "柳州麻将")) then
                    playback_btn:setVisible(true)
                else
                    _itemW["num_lb"]:setPosition(cc.p(9.41, 400.80))
                    playback_btn:setVisible(false)
                end
                playback_btn:addTouchEventListener(function(_, event)
                    if event == TOUCH_EVENT_ENDED then
                        if ts and ts.getData then
                            ts:getData(activityId, v["roundIndex"], NickNameTable)
                        else
                            showQuickTip("当前版本暂不支持该玩法回放")
                        end
                    end
                end)
            end
        end
    end
    _w["myRecord_scroll_detail"]:jumpToTop()
    if rendered == 0 then
        showStateOverlay("暂无单局明细", "本场对局暂无可展示的每局数据", nil)
    else
        clearStateOverlay()
    end
end

return HistoryLayer

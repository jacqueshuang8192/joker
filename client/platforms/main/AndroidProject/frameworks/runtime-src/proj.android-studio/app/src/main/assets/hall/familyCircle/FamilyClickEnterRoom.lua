--[[
* author:   zwm
* date:     2019-03-21
* describe: 进入游戏界面
* explain:  如果要继承 ViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照hallMainLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]
local NewViewBaseLayer = require("hall.NewViewBaseLayer")
local FamilyClickEnterRoom = class("FamilyClickEnterRoom"  , NewViewBaseLayer)
local FamilyData = require("hall.familyCircle.FamilyData")
local GetGameName = require("hall.familyCircle.GetGameName")
local EVENTNAME = {
	SELECT_CLU_HISTORY = "/selectCluHistory",
}

local DISBAND_CONFIRM_WINDOW_SEC = 5

local function isAlive(node)
    return node ~= nil and not (tolua and tolua.isnull and tolua.isnull(node))
end

local function readOptionValue(value)
    if type(value) == "table" then
        return value.optionValue or value.value or value.optionName
    end
    return value
end

local function readOptionText(value)
    if type(value) == "table" then
        return value.optionName or value.optionValue or value.value
    end
    return value
end

local function decodeTableInfo(raw)
    if type(raw) == "table" then
        return raw
    end
    if type(raw) == "string" and raw ~= "" then
        local ok, parsed = pcall(json.decode, raw)
        if ok and type(parsed) == "table" then
            return parsed
        end
    end
    return {}
end

local function sanitizeCode(raw)
    if raw == nil then return "" end
    local s = tostring(raw):gsub("^%s+", ""):gsub("%s+$", "")
    if s == "" or s == "0" or s == "nil" then return "" end
    return s
end

-- 从房间配置或 table_info 中提取有效邀请房号
function FamilyClickEnterRoom.extractRoomCode(gameData)
    if type(gameData) ~= "table" then return "" end
    local cfg = type(gameData.config) == "table" and gameData.config or {}
    local ti = decodeTableInfo(cfg.table_info)
    local candidates = {
        cfg.m_strInviteCode,
        cfg.inviteCode,
        cfg.invite_code,
        ti.inviteCode,
        ti.invite_code,
        ti.m_strInviteCode,
        ti.roomCode,
        gameData.inviteCode,
        gameData.m_strInviteCode,
    }
    for _, c in ipairs(candidates) do
        local s = sanitizeCode(c)
        if s ~= "" then return s end
    end
    return ""
end

-- 统计在座唯一玩家数（兼容 JSON 字符串与表项，按 uid 去重）
function FamilyClickEnterRoom.countUniquePlayers(userList)
    if type(userList) ~= "table" then return 0 end
    local seen = {}
    local count = 0
    for _, info in ipairs(userList) do
        local data = info
        if type(info) == "string" then
            local okI, pi = pcall(json.decode, info)
            data = (okI and type(pi) == "table") and pi or nil
        end
        if type(data) == "table" and data.uid ~= nil then
            local key = tostring(data.uid)
            if not seen[key] then
                seen[key] = true
                count = count + 1
            end
        end
    end
    return count
end

local function setBtnCaption(btn, text)
    if not isAlive(btn) then return end
    local lbl = btn.getChildByName and btn:getChildByName("title_txt_0")
    if isAlive(lbl) and lbl.setString then
        lbl:setString(text)
    end
end

local function showQuickTip(text)
    if not text or text == "" then return end
    if viewMgr and viewMgr.showTip then
        pcall(function() viewMgr:showTip({text = text}) end)
        return
    end
    if CommonTips and CommonTips.showTips and FamilyUntils and FamilyUntils.SetCommTipLabel then
        pcall(function() CommonTips:showTips(FamilyUntils:SetCommTipLabel(text)) end)
    end
end

function FamilyClickEnterRoom:ctor(param, parent, owerId)
    self.param = param
    self.parent = parent
    self.owerId = owerId
    self.roleType = self.param and self.param.roleType or 0
    self._joining = false
    self._disbandArmedAt = nil
    self._canWatch = false

    local csbPath = "hall/res/FriendScircle/clickEnterRoom/clickEnterRoom.csb"
    FamilyClickEnterRoom.super.ctor(self, csbPath)

    self:enableMask(true)

    self:initUI()

    self:initEvent()

    self:initGame()
end

function FamilyClickEnterRoom:getSeatStats()
    local gameData = (type(self.param) == "table" and type(self.param.game_data) == "table") and self.param.game_data or {}
    local cfg = type(gameData.config) == "table" and gameData.config or {}
    local ti = decodeTableInfo(cfg.table_info)
    local isTable = (self.flag == 2) or (gameData.flag == 2) or (cfg.table_id ~= nil) or (cfg.m_strInviteCode ~= nil)
    local level = tonumber(cfg.level) or 0
    local isHundred = (level == 373)
    local seated = FamilyClickEnterRoom.countUniquePlayers(cfg.user_list)
    local maxSeat = tonumber(self.number) or tonumber(readOptionValue(ti.maxSeatCount)) or tonumber(readOptionValue(cfg.maxSeatCount)) or 0
    if isHundred then maxSeat = 0 end
    local remaining = (not isHundred and maxSeat > 0) and math.max(0, maxSeat - seated) or 0
    local isLocked = (tonumber(cfg.isFlag) == 1)
    local isFull = isTable and (not isHundred) and (isLocked or (maxSeat > 0 and seated >= maxSeat))
    local currRound = tonumber(cfg.currRound) or 0
    local totalRound = tonumber(readOptionValue(ti.round)) or tonumber(readOptionValue(cfg.round)) or 0
    return {
        seated = seated,
        maxSeat = maxSeat,
        remaining = remaining,
        isFull = isFull,
        isLocked = isLocked,
        isTable = isTable,
        isHundred = isHundred,
        currRound = currRound,
        totalRound = totalRound,
    }
end

function FamilyClickEnterRoom:isTableFull()
    local stats = self:getSeatStats()
    return stats.isFull == true
end

function FamilyClickEnterRoom:formatSeatStatus(stats)
    stats = stats or self:getSeatStats()
    if not stats.isTable then
        return "预设玩法 · 点击创建新桌"
    end
    if stats.isHundred then
        return string.format("万人场 · 当前 %d 人在桌", stats.seated)
    end
    if stats.isFull then
        if self._canWatch then
            return string.format("已满员 %d/%d · 可观战", stats.seated, stats.maxSeat)
        end
        return string.format("已满员 %d/%d", stats.seated, stats.maxSeat)
    end
    if stats.currRound > 0 and stats.totalRound > 0 and stats.maxSeat > 0 then
        return string.format("进行中 第%d/%d局 · 在座 %d/%d", stats.currRound, stats.totalRound, stats.seated, stats.maxSeat)
    end
    if stats.maxSeat > 0 then
        return string.format("在座 %d/%d 人 · 差 %d 人", stats.seated, stats.maxSeat, stats.remaining)
    end
    return string.format("当前在座 %d 人", stats.seated)
end

function FamilyClickEnterRoom:initDetailWidgets()
    if not isAlive(self.Panel_info) then return end
    if isAlive(self._seatBadge) then return end

    -- 读取主题色（非 p_main 端优雅回退深墨玉+金风格）
    local okT, Theme = pcall(require, "hall.Theme")
    local badgeBg = cc.c3b(32, 58, 76)
    local badgeTxt = cc.c3b(246, 224, 168)
    local copyBg = cc.c3b(44, 118, 92)
    if okT and type(Theme) == "table" and type(Theme.color) == "table" then
        badgeBg = Theme.color.surfaceAlt or badgeBg
        badgeTxt = Theme.color.accentLight or badgeTxt
        copyBg = Theme.color.jade or copyBg
    end

    -- 1. 右上角实时在座状态徽标（[395.8..663.8, 106.0..136.0]，严格零重叠）
    local badge = ccui.Layout:create()
    badge:setName("panelSeatStatusBadge")
    badge:setBackGroundColorType(ccui.LayoutBackGroundColorType and ccui.LayoutBackGroundColorType.solid or 1)
    badge:setBackGroundColor(badgeBg)
    badge:setBackGroundColorOpacity(215)
    badge:setContentSize(cc.size(268, 30))
    badge:setAnchorPoint(cc.p(0, 0.5))
    badge:setPosition(cc.p(395.8, 121.0))
    badge:setTouchEnabled(false)
    local lbl = ccui.Text:create("", "hall/res/font/FZY3JW.TTF", 20)
    lbl:setName("lblSeatStatus")
    lbl:setAnchorPoint(cc.p(0.5, 0.5))
    lbl:setPosition(cc.p(134, 15))
    lbl:setTextColor(badgeTxt)
    badge:addChild(lbl)
    self.Panel_info:addChild(badge, 5)
    self._seatBadge = badge
    self._lblSeatStatus = lbl

    -- 2. 右上角复制房号按钮（[678.0..802.0, 105.0..137.0]）
    local copyBox = ccui.Layout:create()
    copyBox:setName("btnCopyRoomCodeBg")
    copyBox:setBackGroundColorType(ccui.LayoutBackGroundColorType and ccui.LayoutBackGroundColorType.solid or 1)
    copyBox:setBackGroundColor(copyBg)
    copyBox:setBackGroundColorOpacity(235)
    copyBox:setContentSize(cc.size(124, 32))
    copyBox:setAnchorPoint(cc.p(0, 0.5))
    copyBox:setPosition(cc.p(678.0, 121.0))
    copyBox:setTouchEnabled(false)
    local copyBtn = ccui.Button:create()
    copyBtn:setName("btnCopyRoomCode")
    copyBtn:setScale9Enabled(true)
    copyBtn:setContentSize(cc.size(124, 32))
    copyBtn:setAnchorPoint(cc.p(0.5, 0.5))
    copyBtn:setPosition(cc.p(62, 16))
    copyBtn:setTitleText("复制房号")
    copyBtn:setTitleFontName("hall/res/font/FZY3JW.TTF")
    copyBtn:setTitleFontSize(20)
    copyBtn:setTitleColor(cc.c3b(255, 250, 232))
    copyBtn:addTouchEventListener(function(_, evType)
        local ended = ccui.TouchEventType and ccui.TouchEventType.ended or 2
        if evType == ended then
            self:copyRoomCode()
        end
    end)
    copyBox:addChild(copyBtn)
    self.Panel_info:addChild(copyBox, 5)
    self._copyRoomBg = copyBox
    self._btnCopyRoomCode = copyBtn

    -- 3. 右中房号直显标签（[678.0..802.0, 66.2..90.2]）
    local codeLbl = ccui.Text:create("", "hall/res/font/FZY3JW.TTF", 20)
    codeLbl:setName("lblRoomCodeValue")
    codeLbl:setAnchorPoint(cc.p(0.5, 0.5))
    codeLbl:setPosition(cc.p(740.0, 78.2))
    codeLbl:setTextColor(cc.c3b(236, 186, 86))
    self.Panel_info:addChild(codeLbl, 5)
    self._lblRoomCode = codeLbl
end

function FamilyClickEnterRoom:refreshDetailWidgets()
    local stats = self:getSeatStats()
    local statusText = self:formatSeatStatus(stats)
    local roomCode = FamilyClickEnterRoom.extractRoomCode(self.param and self.param.game_data)
    self._roomCode = roomCode

    if isAlive(self._lblSeatStatus) then
        self._lblSeatStatus:setString(statusText)
        if stats.isFull then
            self._lblSeatStatus:setTextColor(cc.c3b(255, 166, 152))
            if isAlive(self._seatBadge) then self._seatBadge:setBackGroundColor(cc.c3b(96, 36, 36)) end
        elseif stats.isTable then
            self._lblSeatStatus:setTextColor(cc.c3b(176, 245, 198))
            if isAlive(self._seatBadge) then self._seatBadge:setBackGroundColor(cc.c3b(26, 74, 58)) end
        else
            self._lblSeatStatus:setTextColor(cc.c3b(246, 224, 168))
            if isAlive(self._seatBadge) then self._seatBadge:setBackGroundColor(cc.c3b(32, 58, 76)) end
        end
    end

    local hasCode = (roomCode ~= "")
    if isAlive(self._copyRoomBg) then
        self._copyRoomBg:setVisible(hasCode)
    end
    if isAlive(self._btnCopyRoomCode) then
        self._btnCopyRoomCode:setTitleText("复制房号")
    end
    if isAlive(self._lblRoomCode) then
        self._lblRoomCode:setVisible(hasCode)
        self._lblRoomCode:setString(hasCode and ("房号: " .. roomCode) or "")
    end

    -- 满员时视觉锁定「进入」按钮，防误点发包
    if isAlive(self.btnSure) then
        if stats.isFull then
            if self.btnSure.setOpacity then self.btnSure:setOpacity(135) end
            setBtnCaption(self.btnSure, "已满员")
        else
            if self.btnSure.setOpacity then self.btnSure:setOpacity(255) end
            setBtnCaption(self.btnSure, "进 入")
        end
    end
end

function FamilyClickEnterRoom:copyRoomCode()
    local code = self._roomCode
    if not code or code == "" then
        code = FamilyClickEnterRoom.extractRoomCode(self.param and self.param.game_data)
        self._roomCode = code
    end
    if not code or code == "" then
        showQuickTip("当前玩法尚未开桌，暂无房号可复制")
        return false
    end
    local copied = false
    local okSup, sup = pcall(require, "hall.support.SupportApi")
    if okSup and type(sup) == "table" and type(sup.copyToClipboard) == "function" then
        local okCall, res = pcall(sup.copyToClipboard, "牌桌房号", "房号已复制：" .. code, code)
        if okCall and res ~= false then copied = true end
    end
    if not copied then
        local gsMod = GameSetting_filePath or "hall.GameSetting"
        local okGs, gs = pcall(require, gsMod)
        if okGs and type(gs) == "table" and type(gs.copyToClipboard) == "function" then
            local okCall, res = pcall(gs.copyToClipboard, gs, code)
            if okCall and res ~= false then copied = true end
        end
    end
    if isAlive(self._btnCopyRoomCode) then
        self._btnCopyRoomCode:setTitleText("✓ 已复制")
    end
    showQuickTip("已复制房号：" .. code)
    return true
end

function FamilyClickEnterRoom:initGame()
    local config = self.param.game_data.config
    local level = config.level
    local gameName = GetGameName:getName(level)
    self.gameName = gameName

    self.title_txt:setString(gameName) --桌子类型名称
    self.showName = self.param.game_name or "" --桌子名称(玩家可编辑的那个)
    self.personNum = 0
    self.jushuNum = 0

    self.number = 4

    local str1 = ""
    local str2 = ""
    local str3 = ""

    local function appendConfigDesc(source)
        local desc = ""
        for k, cfg in pairs(source or {}) do
            if cfg and type(cfg) == "table" and cfg.configName and cfg.optionName then
                desc = desc .. " " .. cfg.configName .. " " .. cfg.optionName
            end
        end
        return desc
    end

    local tableConfig = config
    local GameConfig = self.parent and self.parent.getGameConfigListById and self.parent:getGameConfigListById( config.id ) or nil
    local gameConfig = nil
    if GameConfig and GameConfig.gameConfig then
        gameConfig = GameConfig.gameConfig
        self.param.game_data.config1 = gameConfig
    end

    local isTable = self.param.game_data.flag == 2 or tableConfig.table_info or tableConfig.table_id or tableConfig.m_strInviteCode
    if isTable then --这是具体桌子
        config = tableConfig
        local tableInfo = decodeTableInfo(config.table_info)
        if (not tableInfo or not next(tableInfo)) and gameConfig then
            tableInfo = gameConfig
        end
        tableInfo = tableInfo or {}
        if tableInfo and tableInfo.maxSeatCount then
            local maxSeatCount = readOptionValue(tableInfo.maxSeatCount)
            str1 = tostring(readOptionText(tableInfo.maxSeatCount)).."人"
            self.number = tonumber(maxSeatCount) or self.number

            if config.level == 373 then  --湖南碗碗是百人场 所以不要显示这么多人
                self.number = 7
            end
        end
        if tableInfo and tableInfo.round then
            str2 = tostring(readOptionText(tableInfo.round)).."局"
        end

        if tableInfo and tableInfo.description then
            str3 = tableInfo.description
        end

        --修复非新桌没有进桌玩法提示的BUG
        if str3 == '' then
            if gameConfig then
                str3 = appendConfigDesc(gameConfig)
            elseif self.param.table_data and self.param.table_data[1] and self.param.table_data[1].config then
                str3 = appendConfigDesc(self.param.table_data[1].config)
            end
        end
        self.desc = gameName..str3

        if config.level == 373 then
            self.inScore = 200
            self.outScore = 20
        else
            self.inScore = (tonumber(readOptionValue(tableInfo.joinGamePoint)) or 0)/100
            self.outScore = (tonumber(readOptionValue(tableInfo.readyPoint)) or 0)/100
        end
        self.flag = 2

    else   --这是玩法
        if gameConfig then
            config = gameConfig
        end

        for k,cfg in pairs(config) do
            if cfg and type(cfg) == "table" and cfg.configName and cfg.optionName then
                local flag = true
                if config.gameId == 302 or config.gameId == 303 or config.gameId == 304 or config.gameId == 305 or config.gameId == 368 or config.gameId == 613 or config.gameId == 614 or config.gameId == 615 or config.gameId == 616 then
                    if k == 'speTypeOther' or k == 'pointMode' then
                        if config.gaoji and config.gaoji.optionValue then
                            if not string.find(config.gaoji.optionValue, '7') then
                                flag = false
                            end
                        else
                            flag = false
                        end
                    end
                    if k == 'speType' or k == 'timesRule'  then
                        if config.gaoji and config.gaoji.optionValue then
                            if string.find(config.gaoji.optionValue, '7') then
                                flag = false
                            end
                        end
                    end
                end

                if flag then
                    str3 =  str3.." "..cfg.configName.." "..cfg.optionName
                end
            end
        end

        if config.maxSeatCount then
            str1 = config.maxSeatCount.optionName
            self.number = tonumber(config.maxSeatCount.optionValue)
            if config.level == 373 then
                self.number = 7
            end
        end

        if config.round then
            str2 = config.round.optionName
        end

        if config.level == 373 then
            self.inScore = 200
            self.outScore = 20
        else
            self.inScore = (tonumber(readOptionValue(config.joinGamePoint)) or 0)/100
            self.outScore = (tonumber(readOptionValue(config.readyPoint)) or 0)/100
        end

        self.desc = gameName..str3
        self.flag = 1
    end

    self.personNum = str1
    self.jushuNum = str2

    if config.level == 373 then
        self.personNum = "万人场"
        self.jushuNum = "无限"
    end

    if 368 == config.level then
        self.jushuNum = "无限"
    end

    if config.level == 345 or config.level == 353 then
        self.jushuNum = ""
    end

    self:initListView(self.param.game_data)
    self:initPanel_info()
    self:refreshDetailWidgets()

    if config.level == 373 then
        self.ListView_desc:removeAllItems()
        local list_txt_373 = self.list_txt_373:clone()
        self.ListView_desc:pushBackCustomItem(list_txt_373)
    else
        self:initListView_desc()
    end
end

function FamilyClickEnterRoom:initPanel_info()
    self.txt_name:setString(self.showName)
    self.txt_num:setString(self.personNum)
    self.txt_jushu:setString(self.jushuNum)
    self.txt_inScore:setString(self.inScore)
    self.txt_outScore:setString(self.outScore)
end

function FamilyClickEnterRoom:initListView_desc()
    self.ListView_desc:removeAllItems()

    local content = self.desc or ""
    local txtWidth = 800

    local label = display.newTTFLabel({
        text = "玩法信息："..content,
        font = "hall/res/font/FZY3JW.TTF",
        size = 24,
        color = cc.c3b(128, 136, 166),
        align = cc.TEXT_ALIGNMENT_LEFT,
        valign = cc.VERTICAL_TEXT_ALIGNMENT_TOP,
        dimensions = cc.size(txtWidth, 0)
    })
    label:setAnchorPoint(cc.p(0,0))

    local groupLY = ccui.Layout:create()
    groupLY:setAnchorPoint(cc.p(0,0))
    groupLY:setTouchEnabled(false)
    groupLY:setContentSize(cc.size(txtWidth+10, label:getContentSize().height))
    groupLY:addChild(label)

    self.ListView_desc:pushBackCustomItem(groupLY)
end

function FamilyClickEnterRoom:initListView(game_data)
    self.ListView_1:removeAllItems()
    local user_list = game_data and game_data.config and game_data.config.user_list
    if not user_list then return end
    local tal = {}
    for _, info in ipairs(type(user_list) == "table" and user_list or {}) do
        local data = info
        if type(info) == "string" then
            local okI, pi = pcall(json.decode, info)
            data = (okI and type(pi) == "table") and pi or nil
        end
        if type(data) == "table" and data.uid ~= nil then
            tal[data.uid] = data
        end
    end

    for uid, info in pairs(tal) do
        local node = self.Panel_item:clone()
        local head_img = node:getChildByName("head")
        local photoUrl = info.profit
        local headSize = head_img:getContentSize().width
        require("hall.GameCommon"):getUserHead(photoUrl, "", "", head_img, headSize, false, "", true)
        head_img:setTouchEnabled(false):setVisible(true)
        local name = node:getChildByName("name")
        name:setString(" ")

        self.ListView_1:pushBackCustomItem(node)
    end
end

function FamilyClickEnterRoom:ShowHead(game_data)
    local user_list = game_data and game_data.config and game_data.config.user_list
    if not user_list then return end

    local tal = {}
    for _, info in ipairs(type(user_list) == "table" and user_list or {}) do
        local data = info
        if type(info) == "string" then
            local okI, pi = pcall(json.decode, info)
            data = (okI and type(pi) == "table") and pi or nil
        end
        if type(data) == "table" and data.uid ~= nil then
            tal[data.uid] = data
        end
    end

    local nodes = self.pnl_vw:getChildren()
    local nodeIdx = 1
    for uid, info in pairs(tal) do
        local node = nodes[nodeIdx]
        if not node then break end
        local head_img = node.haed or node.head or (node.getChildByName and (node:getChildByName("haed") or node:getChildByName("head")))
        if head_img then
            local photoUrl = info.profit
            local headSize = head_img:getContentSize().width
            require("hall.GameCommon"):getUserHead(photoUrl, "", "", head_img, headSize, false, "", true)
            head_img:setTouchEnabled(false):setVisible(true)
        end
        if node.name then
            node.name:setString("ID: " .. tostring(info.uid or ""))
        end
        nodeIdx = nodeIdx + 1
    end
end

function FamilyClickEnterRoom:initEvent()
	self.btn_share:onClick(handler(self, self.onClickShare), true)
    self.btnSure:onClick(handler(self, self.onClickEnterRoom), true)
    self.btn_guanzhan:onClick(handler(self, self.onClickGuanzhan), true)
    self.btn_dissolution:onClick(handler(self, self.onClick_dissolution), true)
    self._reqKey = "FamilyClickEnterRoom_" .. tostring(self)
    ReqMgr:addHandle(self._reqKey, EVENTNAME)
end

function FamilyClickEnterRoom:onClickGuanzhan()
    if self._joining then return false end
    self._joining = true
    if self.parent and not (tolua and tolua.isnull and tolua.isnull(self.parent)) and self.param then
        self.parent:CreateGameTable(self.flag , self.param.game_data , self.param.table_data, 0)
    end
    self:removeSelf()
    return true
end

-- 二次点击确认解散牌桌，防会长/盟主误触一键毁桌
function FamilyClickEnterRoom:onClick_dissolution()
    local now = os.time()
    if not self._disbandArmedAt or (now - self._disbandArmedAt) > DISBAND_CONFIRM_WINDOW_SEC then
        self._disbandArmedAt = now
        setBtnCaption(self.btn_dissolution, "确认解散?")
        showQuickTip("再次点击确认解散该牌桌（5秒内有效）")
        return false
    end
    self._disbandArmedAt = nil
    local tid = self.table_id
    require("hall.HallServer"):CLIENT_REMOVE_GROUP(tid)
    self:removeSelf()
    return true
end

function FamilyClickEnterRoom:onClickShare()
    local code = self._roomCode or FamilyClickEnterRoom.extractRoomCode(self.param and self.param.game_data)
    local desc = tostring(self.desc or self.gameName or "")
    if code ~= "" and not string.find(desc, code, 1, true) then
        desc = desc .. " 房号:" .. code
    end
    local level = self.param and self.param.game_data and self.param.game_data.config and self.param.game_data.config.level or nil
    local paras = {}
    paras["desc"] = desc
    paras["imagePath"] = "url"
    paras["name"] = self.gameName
    paras["showType"] = 2
    paras["url"] = appDownLoadAddress
    if code ~= "" or level ~= nil then
        paras["context"] = { invitationCode = code ~= "" and code or nil, level = level }
    end
    local shareLayer = require("hall.share.ShareLayer").new(paras)
    if shareLayer and SCENENOW and SCENENOW["scene"] then
        shareLayer:addTo(SCENENOW["scene"], 9999999)
    end
end

function FamilyClickEnterRoom:onClickEnterRoom()
    if self:isTableFull() then
        showQuickTip(self._canWatch and "当前牌桌已满员，可点击观战进入" or "当前牌桌已满员，请选择其他牌桌")
        return false
    end
    if self._joining then return false end
    self._joining = true
    if self.parent and not (tolua and tolua.isnull and tolua.isnull(self.parent)) and self.param then
        self.parent:CreateGameTable(self.flag , self.param.game_data , self.param.table_data, 1)
    end
    self:removeSelf()
    return true
end

function FamilyClickEnterRoom:initUI()
    self.title_txt:setString("")
    self.txt_name:setString("")
    self.txt_num:setString("")
    self.txt_jushu:setString("")
    self.txt_inScore:setString("")
    self.txt_outScore:setString("")

    self.item1:hide()
    self.item2:hide()
    self.item3:hide()
    self.ListView_1:removeAllItems()
    self.ListView_1:setScrollBarEnabled(false)
    self.ListView_desc:removeAllItems()
    self.ListView_desc:setScrollBarEnabled(false)

    self:initDetailWidgets()

    local vwsize = self.btns:getContentSize()
    local size = self.btn_guanzhan:getContentSize()
    local chils = self.btns:getChildren()
    local width = size.width
    for idx,btn in ipairs(chils) do
        btn:hide()
    end
    local level = self.param.game_data.config.level
	local isOpenGuanZhang = false
	if level == 365 or level == 360 or level == 317 
        or level == 302 or level == 368 
        or level == 303 or level == 304 or level == 305 
        or level == 374 or level == 613 or level == 614 or level == 615 or level == 616 or level == 617 then
        isOpenGuanZhang = true
    end
    local btns = {
        self.btn_share,
        self.btnSure,
    }

    if self.roleType ~= 0 then
        isOpenGuanZhang = false
    end

    self._canWatch = false
    if self.param.game_data.flag == 2 then
        self.table_id = self.param.game_data.config.table_id

        if isOpenGuanZhang then
            self._canWatch = true
            table.insert( btns, self.btn_guanzhan)
        end

        local ownerUid, myUid = tonumber(self.owerId), tonumber(USER_INFO and USER_INFO.uid)
        if ownerUid ~= nil and ownerUid == myUid then --盟主解散
            table.insert( btns, self.btn_dissolution)
        end
    end

    local num = #btns
    local intevalW = (vwsize.width - width * num) / (num+1) + width
    local oriX = intevalW - width / 2

    for idx,node in ipairs(btns) do
        local x = oriX + intevalW * (idx - 1) 
        node:setPositionX(x)
        node:show()
    end
end

function FamilyClickEnterRoom:onExit()
    self._joining = false
    self._disbandArmedAt = nil
    ReqMgr:delHandle(self._reqKey or "FamilyClickEnterRoom", EVENTNAME)
    if FamilyClickEnterRoom.super and FamilyClickEnterRoom.super.onExit then
        FamilyClickEnterRoom.super.onExit(self)
    end
end

function FamilyClickEnterRoom:onClickBtnClose(...)
	self:removeSelf()
end

return FamilyClickEnterRoom

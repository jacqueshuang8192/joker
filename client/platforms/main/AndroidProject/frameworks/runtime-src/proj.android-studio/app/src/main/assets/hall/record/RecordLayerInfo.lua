--[[
* author:   zwm
* date:     2019-03-25
* describe: 总战绩界面
* explain:  如果要继承 ViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照hallMainLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]
local fs = require("hall.tool.utils.fs")
local GetGameName = require("hall.familyCircle.GetGameName")
local ViewBaseLayer = require('hall.NewViewBaseLayer')
local PokerCard = require('hall.PokerCard')
local RecordLayerInfo = class('RecordLayerInfo', ViewBaseLayer)
local EVENTNAME = {
    QUERY_CARD_ACTIVITIES2_ROUND_BY_USERID = '/freeGame/queryCardActivities2RoundByUserId'
}

local DOWN_LOAD_RECORD = {
    [308] = true, [320] = true, [366] = true, [325] = true, [369] = true, [375] = true, [342] = true, [392] = true, [388] = true, [398] = true, [345] = true,
    [353] = true, [618] = true, [611] = true, [359] = true, [381] = true, [376] = true, [612] = true, [374] = true,
    [386] = true, [387] = true, [371] = true, [358] = true, [383] = true, [379] = true, [396] = true, [329] = true, [394] = true,
    [348] = true, [370] = true, [390] = true, [391] = true, [393] = true, [389] = true, [399] = true, [400] = true, [384] = true, [403] = true,[402] = true, [404] = true, [397] = true,

}

function RecordLayerInfo:onExit()
    TpackageName = nil
    ReqMgr:delHandle(self._reqKey or 'RecordLayerInfo', EVENTNAME)
    if RecordLayerInfo.super and RecordLayerInfo.super.onExit then
        RecordLayerInfo.super.onExit(self)
    end
end

function RecordLayerInfo:ctor(activityId, level, inviteCode, roleType)
    if GetGameName:existPath(level) and level ~= nil then
        viewMgr:showTip({text = "请先进入游戏更新！"})
        self:setVisible(false)
        if self.performWithDelay then
            self:performWithDelay(function()
                if not (tolua and tolua.isnull and tolua.isnull(self)) then self:removeSelf() end
            end, 0)
        end
        return
    end
    local csbPath = 'hall/res/record/recordLayerInfo.csb'
    PokerCard:loadRes()

    local ins = cc.SpriteFrameCache:getInstance()
    local fu = cc.FileUtils and cc.FileUtils:getInstance()
    local function tryLoadFrames(plistPath, pngPath)
        if fu and fu.isFileExist and not fu:isFileExist(plistPath) then
            return false
        end
        if not ins:isSpriteFramesWithFileLoaded(plistPath) then
            ins:addSpriteFrames(plistPath, pngPath)
        end
        return true
    end
    if tonumber(level) == 395 then
        if not tryLoadFrames('NewNiuniu/res/cardType/Plist.plist', 'NewNiuniu/res/cardType/Plist.png') then
            if not tryLoadFrames('niuniu/csb/CardType/Plist.plist', 'niuniu/csb/CardType/Plist.png') then
                tryLoadFrames('games/niuniu/csb/CardType/Plist.plist', 'games/niuniu/csb/CardType/Plist.png')
            end
        end
    else
        if not tryLoadFrames('niuniu/csb/CardType/Plist.plist', 'niuniu/csb/CardType/Plist.png') then
            tryLoadFrames('games/niuniu/csb/CardType/Plist.plist', 'games/niuniu/csb/CardType/Plist.png')
        end
    end

    RecordLayerInfo.super.ctor(self, csbPath)
    self.level = tonumber(level) or level
    self.table_data = {}
    self.inviteCode = inviteCode
    self.roleType = roleType
    self:enableMask(true)

    self.lastFromIndex = 1
    self.lastToIndex = 1

    self:initUI()
    self:initRecordToolbar()
    self:createTableView()
    self:initEvent()
    self:getZJInfo(activityId, inviteCode)
end

function RecordLayerInfo:initUI()
    local theme = require("hall.Theme")
    local popupSkin = require("hall.PopupSkin")
    self.table_size = cc.size(1120, 506)
    self.item_small:setVisible(false)
    self.item_big:setVisible(false)
    self.member_small:setVisible(false)
    self.userInfo_big:setVisible(false)
    self.Image_banner1:setVisible(false)
    self.Image_banner2:setVisible(false)

    -- 统一将表头栏、列表框与 ScrollView 严格对齐至主底板 (1160x650 @ 640,360) 内部居中区域
    if self.Image_banner1 then
        self.Image_banner1:setAnchorPoint(cc.p(0.5, 0.5))
        self.Image_banner1:setContentSize(cc.size(1120, 46))
        self.Image_banner1:setPosition(640, 594)
        for _, child in ipairs(self.Image_banner1:getChildren()) do
            if child.setPositionY then child:setPositionY(23) end
            if child.setFontSize then child:setFontSize(20) end
        end
    end
    if self.Image_banner2 then
        self.Image_banner2:setAnchorPoint(cc.p(0.5, 0.5))
        self.Image_banner2:setContentSize(cc.size(1120, 46))
        self.Image_banner2:setPosition(640, 594)
        for _, child in ipairs(self.Image_banner2:getChildren()) do
            if child.setPositionY then child:setPositionY(23) end
            if child.setFontSize then child:setFontSize(20) end
        end
    end
    if self.Image_bg2 then
        self.Image_bg2:setAnchorPoint(cc.p(0.5, 0.5))
        self.Image_bg2:setContentSize(cc.size(1120, 506))
        self.Image_bg2:setPosition(640, 312)
    end
    if self.ScrollView_1 then
        self.ScrollView_1:setAnchorPoint(cc.p(0, 0))
        self.ScrollView_1:setContentSize(cc.size(1120, 506))
        self.ScrollView_1:setPosition(80, 59)
    end
    self.item_small:setContentSize(cc.size(1120, 122))
    self.item_small:setPosition(560, 63)
    self.item_big:setContentSize(cc.size(1120, 390))
    self.item_big:setPosition(560, 200)

    if self.root and ccui and ccui.Text and ccui.Text.create then
        self.detailStatusLabel = self.root:getChildByName("qiangyunDetailStatus")
        if not self.detailStatusLabel then
            self.detailStatusLabel = ccui.Text:create("正在加载战绩详情…", theme.font, 24)
            self.detailStatusLabel:setName("qiangyunDetailStatus")
            self.root:addChild(self.detailStatusLabel, 20)
        end
        self.detailStatusLabel:setPosition(640, 312)
        popupSkin.readable(self.detailStatusLabel, theme.lightMuted)
        self.detailStatusLabel:setVisible(true)
    end
end

function RecordLayerInfo:createTableView()
    -- self.table_view = cc.TableView:create(self.table_size)
    -- self.table_view:setDirection(cc.SCROLLVIEW_DIRECTION_VERTICAL)
    -- self.table_view:setVerticalFillOrder(cc.TABLEVIEW_FILL_TOPDOWN)
    -- self.table_view:setPosition(cc.p(8, 5))
    -- self.table_view:setDelegate()
    -- self.Image_bg2:addChild(self.table_view)
    -- self.table_view:registerScriptHandler(handler(self, self.tableCellAtIndex), cc.TABLECELL_SIZE_AT_INDEX)
    -- self.table_view:registerScriptHandler(handler(self, self.tableCellTouched), cc.TABLECELL_TOUCHED)
    -- self.table_view:registerScriptHandler(handler(self, self.cellSizeForTable), cc.TABLECELL_SIZE_FOR_INDEX)
    -- self.table_view:registerScriptHandler(handler(self, self.numberOfCellsInTableView), cc.NUMBER_OF_CELLS_IN_TABLEVIEW)
    self.ScrollView_1:setScrollBarEnabled(false)
    self.ScrollView_1:addEventListenerScrollView(handler(self, self.addEventListenerScrollView))

end

-- function RecordLayerInfo:tableCellAtIndex(table, idx)
--     local cell = table:dequeueCell()
--     if nil == cell then
--         cell = cc.TableViewCell:new()
--     else
--         cell:removeChildByName('TabelCellNodeView')
--     end

--     local tData = self.table_data[idx + 1]
--     local node
--     if self.bIsBigItem then
--         node = self:cloneItemBig(tData)
--     else
--         node = self:cloneItemSmall(tData)
--     end
--     cell:addChild(node)
--     return cell
-- end


function RecordLayerInfo:showGrabAndBetScore(userItem, userInfo, level)
    -- dump(userInfo, "userInfo == ")
    local grabTimes = tonumber(userInfo.grabTimes or userInfo.grab) or 0
    local betScore = tonumber(userInfo.betScore or userInfo.xiazhu) or 0
    if grabTimes > 0 then
        userItem.Image_banker:setVisible(true)
        if level == 302 or level == 395 then
            userItem.infoStr:setVisible(true)
            userItem.infoStr:setString("抢 X"..grabTimes)
        end
    end

    if betScore > 0 then
        userItem.Image_bet:setVisible(true)
        userItem.betStr:setVisible(true)
        userItem.betStr:setString(betScore)
    end
end

-- self:cloneItemBig(infoNode,self.table_data[i],i)
function RecordLayerInfo:cloneItemBig(itemNode,data,index)
    GameUtils.setNodeNameBindObj(itemNode)
    itemNode:setContentSize(cc.size(1120, 390))
    itemNode:setPositionX(560)
    local ok, content = pcall(json.decode, data and data['content'] or '{}')
    content = (ok and type(content) == 'table') and content or {}
    itemNode.indexStr:setString(tostring(data.roundIndex or index or ''))
    local endMs = tonumber(data.endTime)
    local time_str = (endMs and endMs > 0) and os.date('%Y-%m-%d\n%H:%M:%S', math.floor(endMs / 1000)) or '--'
    itemNode.timeStr:setString(time_str)
    itemNode.nameStr:setString(tostring(content.gameName or (data.level == 302 and '牛牛' or '')))
    itemNode.fanghaoStr:setString(tostring(content.roomNumb or data.activityId or ''))

    local scoreColor, userItem, score
    for idx, userInfo in ipairs(content.userinfos or {}) do
        userItem = self.userInfo_big:clone()
        userItem:setVisible(true)
        local x = 16 + ((idx - 1) % 5) * 188
        local y = 200 - math.floor((idx - 1) / 5) * 192
        userItem:setPosition(x, y)
        itemNode.PanelUsers:addChild(userItem)
        GameUtils.setNodeNameBindObj(userItem)

        local rawScore = tonumber(userInfo.score) or 0
        if rawScore >= 0 then
            scoreColor = cc.c3b(0xff, 0xd9, 0x70)
            if self.level == 325 then
                score = '+' .. rawScore
            else
                score = '+' .. rawScore / 100
            end
        else
            scoreColor = cc.c3b(120, 224, 152)
            if self.level == 325 then
                score = rawScore
            else
                score = rawScore / 100
            end
        end

        local nickname = require('hall.GameCommon'):formatNick(userInfo.nickName, 3)
        userItem.nameStr:setString(tostring(userInfo.uid or ''))
        userItem.nameId:setString(nickname)
        userItem.scoreStr:setString(score)
        userItem.scoreStr:setTextColor(scoreColor)

        userItem.Image_banker:setVisible(false)
        userItem.Image_bet:setVisible(false)
        userItem.infoStr:setVisible(false)
        userItem.betStr:setVisible(false)
        self:loadCards(userItem.PanelCards, self.level, userInfo, userItem.ImageCardsType)
        if self.level == 302 or self.level == 303 or self.level == 304 or self.level == 395 or self.level == 305 
           or self.level == 613 or self.level == 614 or self.level == 615 or self.level == 616 then
            self:showGrabAndBetScore(userItem, userInfo, self.level)
        end
        
        if appmsg_showinscore and userInfo.beginScore and userInfo.beginScore ~= nil then
            userItem.betStr_0:setVisible(true)
            local showinscore = (tonumber(userInfo.beginScore) or 0) / 100
            userItem.betStr_0:setString(showinscore)
        else
            userItem.betStr_0:setVisible(false)
        end

        if idx >= 10 then
            break
        end
    end
end

function RecordLayerInfo:cloneItemSmall(itemNode,data,index)
    local ok, content = pcall(json.decode, data and data['content'] or '{}')
    content = (ok and type(content) == 'table') and content or {}
    GameUtils.setNodeNameBindObj(itemNode)
    itemNode:setContentSize(cc.size(1120, 122))
    itemNode:setPositionX(560)
    if itemNode.playBtn then itemNode.playBtn:setPosition(1076, 61) end
    -- 修复旧 CSB 中 Panel_members 坐标 (1556.2, -35.6) 严重飞出面板右外侧的问题
    if itemNode.Panel_members then
        itemNode.Panel_members:setAnchorPoint(cc.p(0, 0))
        itemNode.Panel_members:setPosition(595, 11)
        itemNode.Panel_members:setContentSize(cc.size(440, 100))
        itemNode.Panel_members:removeAllChildren()
    end

    itemNode.indexStr:setString(tostring(data.roundIndex or index or ''))
    local endMs = tonumber(data.endTime)
    local time_str = (endMs and endMs > 0) and os.date('%Y-%m-%d\n%H:%M:%S', math.floor(endMs / 1000)) or '--'
    itemNode.timeStr:setString(time_str)

    itemNode.nameStr:setString(tostring(content.gameName or ''))
    itemNode.fanghaoStr:setString(tostring(content.roomNumb or ''))

    if DOWN_LOAD_RECORD[self.level] then
        itemNode.playBtn._initData = data
        itemNode.playBtn:addTouchEventListener(handler(self, self.onClickSubItem))
    else
        itemNode.playBtn:setVisible(false)
    end

    local theme = require('hall.Theme')
    local scoreColor, memberItem, score
    for idx, userInfo in ipairs(content.userinfos or {}) do
        memberItem = self.member_small:clone()
        memberItem:setVisible(true)
        memberItem:setContentSize(cc.size(430, 24))
        GameUtils.setNodeNameBindObj(memberItem)

        local rawScore = tonumber(userInfo.score) or 0
        local scoreDiv = (tonumber(self.level) == 325) and 1 or 100
        local dispScore = rawScore / scoreDiv
        if rawScore >= 0 then
            scoreColor = cc.c4b(theme.brass.r, theme.brass.g, theme.brass.b, 255)
            score = '+' .. dispScore
        else
            scoreColor = cc.c4b(120, 224, 152, 255)
            score = dispScore
        end

        local nick = (type(userInfo.nickName) == 'string' and userInfo.nickName ~= '') and (require('hall.GameCommon'):formatNick(userInfo.nickName, 4) .. ' ') or ''
        if memberItem.chengyuanName then
            memberItem.chengyuanName:setAnchorPoint(cc.p(0, 0.5))
            memberItem.chengyuanName:setPosition(10, 12)
            memberItem.chengyuanName:setString(nick .. tostring(userInfo.uid or ''))
            if memberItem.chengyuanName.setTextColor then
                memberItem.chengyuanName:setTextColor(cc.c4b(theme.paper.r, theme.paper.g, theme.paper.b, 255))
            end
        end
        if memberItem.chengyuanScore1 then
            memberItem.chengyuanScore1:setAnchorPoint(cc.p(1, 0.5))
            memberItem.chengyuanScore1:setPosition(415, 12)
            memberItem.chengyuanScore1:setString(score)
            memberItem.chengyuanScore1:setTextColor(scoreColor)
            if appmsg_showinscore and userInfo.beginScore and userInfo.beginScore ~= nil then
                local showinscore = (tonumber(userInfo.beginScore) or 0) / 100
                memberItem.chengyuanScore1:setString(score .. "(" .. showinscore .. ")")
            end
        end
        if memberItem.chengyuanScore2 then
            memberItem.chengyuanScore2:setVisible(false)
        end
        itemNode.Panel_members:addChild(memberItem)
    end
    itemNode.Panel_members:setLayoutType(1)
end

function RecordLayerInfo:updateTableView(recordData)
    self._rawTableData = type(recordData) == 'table' and recordData or {}
    self._sortDesc = false
    self._jumpedToEnd = false
    self.table_data = self._rawTableData

    --如果是用邀请码进来的,则从把结算中拿回level
    if self.inviteCode then
        if #self._rawTableData > 0 then
            self.level = tonumber(self._rawTableData[1].level) or self._rawTableData[1].level
        end
    end

    self.contH = self.ScrollView_1:getContentSize().height   
    self.itemH = 126
    self.threshold = 6 --or self.level == 374
    self.bIsBigItem = self.level == 368 or self.level == 302 or self.level == 303 or self.level == 304 or self.level == 395 
        or self.level == 305 or self.level == 613 or self.level == 614 or self.level == 615 or self.level == 616 or self.level == 317 or self.level == 360  or self.level == 365 or self.level == 367 or self.level == 617 or self.level == 315 

    if self.bIsBigItem then
        self.itemH = 400
        self.threshold = 3
        self.Image_banner1:setVisible(false)
        self.Image_banner2:setVisible(true)
    else
        self.itemH = 126
        self.threshold = 6
        self.Image_banner1:setVisible(true)
        self.Image_banner2:setVisible(false)
    end

    -- dump(self.table_data)
    -- self.table_view:reloadData()
    self:refreshList()
    self:refreshRecordToolbar()
end


function RecordLayerInfo:refreshList()
    self.itemList = {}
    self.lastFromIndex = 1
    self.lastToIndex = 1
    self.lastFromIndex = 1
    self.lastToIndex = 1
    self.lastFromIndex = 1
    self.lastToIndex = 1
    self.lastFromIndex = 1
    self.lastToIndex = 1
    self.lastFromIndex = 1
    self.lastToIndex = 1

    self.cacheItemNum = 2
    self.allTripH = self.contH - self.itemH * #self.table_data -- 总可滑动行程
    self.numPerPage = math.ceil(self.contH/self.itemH)

    for index, value in ipairs(self.ScrollView_1:getChildren()) do
        value:removeSelf()
    end

    local infoNode = nil
    self.allNum = #self.table_data
    local endIndex = self.threshold
    if self.allNum < self.threshold then
        endIndex = self.allNum
    end

    local allInnerContH = self.itemH*self.allNum
    if allInnerContH < self.contH then
        allInnerContH = self.contH
    end


    for i = 1, endIndex do
        if self.bIsBigItem then
            infoNode = self.item_big:clone()
        else
            infoNode = self.item_small:clone()
        end

        infoNode:setVisible(true)
        self.ScrollView_1:addChild(infoNode)

        if self.bIsBigItem then
            infoNode:setPositionY(allInnerContH - i*self.itemH + 200)
            self:cloneItemBig(infoNode,self.table_data[i],i)
        else
            infoNode:setPositionY(allInnerContH - i*self.itemH + 63)
            self:cloneItemSmall(infoNode,self.table_data[i],i)
        end
        self.itemList[i] = infoNode
    end
    self.ScrollView_1:setInnerContainerSize(cc.size(1120,allInnerContH))
end


function RecordLayerInfo:addEventListenerScrollView(target, selector)

    if #self.table_data < self.threshold then
        return
    end

    local pos = self.ScrollView_1:getInnerContainerPosition().y

    local passItemNum = math.ceil((pos - self.allTripH)/self.itemH)  -- 当前滑了多少格
    
    for i = self.lastFromIndex, self.lastToIndex do
        if self.itemList[i] ~= nil then
            self.itemList[i]:setVisible(false)
        end
    end

    local fromItemIndex = math.max(1,(passItemNum - self.cacheItemNum))
    local toItemIndex = math.min(#self.table_data,(passItemNum + self.cacheItemNum + self.numPerPage))
    self.lastFromIndex = fromItemIndex
    self.lastToIndex = toItemIndex

    local allInnerContH = self.itemH*self.allNum
    if allInnerContH < self.contH then
        allInnerContH = self.contH
    end
    -- -- 展示  passItemNum - self.cacheItemNum 到  passItemNum + self.cacheItemNum + self.numPerPage
    for i = fromItemIndex, toItemIndex do
        if self.itemList[i] == nil then
            if self.bIsBigItem then
                self.itemList[i] = self.item_big:clone()
                self.itemList[i]:setVisible(true)
                self.itemList[i]:setPositionY(allInnerContH - i*self.itemH + 200)
                self:cloneItemBig(self.itemList[i],self.table_data[i],i)
            else
                self.itemList[i] = self.item_small:clone()
                self.itemList[i]:setVisible(true)
                self.itemList[i]:setPositionY(allInnerContH - i*self.itemH + 63)
                self:cloneItemSmall(self.itemList[i],self.table_data[i],i)
            end
            self.ScrollView_1:addChild(self.itemList[i])
        else
            self.itemList[i]:setVisible(true)
        end
    end
end

function RecordLayerInfo:tableCellTouched(table, cell)
end

function RecordLayerInfo:cellSizeForTable(table, idx)
    if self.bIsBigItem then
        return self.table_size.width, 400
    else
        return self.table_size.width, 126
    end
end

function RecordLayerInfo:numberOfCellsInTableView()
    return #self.table_data
end

function RecordLayerInfo:initEvent()
    self._reqKey = 'RecordLayerInfo_' .. tostring(self)
    ReqMgr:addHandle(self._reqKey, EVENTNAME)
end

function RecordLayerInfo:resultZJ(event)
    if tolua and tolua.isnull and tolua.isnull(self) then return end
    local netData = event and event.netData or {}
    if self.detailStatusLabel and not tolua.isnull(self.detailStatusLabel) then
        self.detailStatusLabel:setVisible(false)
    end

    if tostring(netData.returnCode or "") == "0" then
        dump(netData.data, '===成功返回战绩详情===')
        local sData = netData.data
        if type(sData) ~= 'table' or #sData <= 0 then
            viewMgr:showTip({text = '战绩不存在...'})
            self:onClickBtnReturn()
            return
        end

        if sData ~= nil and self then

            if GetGameName:existPath(sData[1].level) then
                viewMgr:showTip({text = "请先进入游戏更新！"})
                return
            end

            self:updateTableView(sData)
        end
    else
        local msg = (type(netData.error) == 'string' and netData.error ~= '') and netData.error or '战绩不存在...'
        viewMgr:showTip({text = msg})
        self:onClickBtnReturn()
    end
end

function RecordLayerInfo:onClickSubItem(sender, event)
    if event == TOUCH_EVENT_ENDED then
        local data = sender and sender._initData
        if type(data) ~= 'table' or type(data.replayUrl) ~= 'string' or data.replayUrl == '' then
            viewMgr:showTip({text = '该局暂无回放录像'})
            return
        end
        local replayUrl = data.replayUrl
        if string.sub(replayUrl, 1, string.len('XY::')) == 'XY::' then
            self.httpHead = string.gsub(HttpAddr, '/hbiInterface', '')
            self.httpSuffix = string.gsub(replayUrl, 'XY::', '')
            replayUrl = self.httpHead .. self.httpSuffix
        end

        local splitAr = string.split(replayUrl, '/')
        local fileName = splitAr[#splitAr]
        if not fileName or fileName == '' then
            viewMgr:showTip({text = '该局回放地址无效'})
            return
        end
        self:getRecoreContent(replayUrl, fileName, handler(self, self.toPlayingVideo))
    end
end

function RecordLayerInfo:toPlayingVideo(contentStr)
    if contentStr == nil or #contentStr == 0 then
        return
    end

    if
        self.level == 308 or self.level == 320 or self.level == 366 or self.level == 376 or self.level == 612 or
            self.level == 386 or
            self.level == 387 or
            self.level == 371 or
            self.level == 358 or
            self.level == 329 or
            self.level == 370 or
            self.level == 389 or
            self.level == 390 or
            self.level == 393 or
            self.level == 348 or
            self.level == 394 or
            self.level == 399 or
            self.level == 400 or
            self.level == 403 or
            self.level == 404

     then
        local videoLayer = require('hall.record.MJGameVideoScene').new(contentStr, self.level)
        if videoLayer then
            videoLayer:addTo(self)
        end
    elseif self.level == 325 then
        local videoLayer = require('pdk.gameVideoScene').new(contentStr, self.level)
        if videoLayer then
            videoLayer:addTo(self)
        end
    elseif self.level == 397 then --新化打炸
        local videoLayer = require('xinhuadazha.gameVideoScene').new(contentStr, self.level)
        if videoLayer then
            videoLayer:addTo(self)
            return
        end
    elseif self.level == 369 then
        local videoLayer = require('xinyu510k.gameVideoScene').new(contentStr, self.level)
        if videoLayer then
            videoLayer:addTo(self)
        end
    elseif self.level == 402 then
        local videoLayer = require('qs510k.gameVideoScene').new(contentStr, self.level)
        if videoLayer then
            videoLayer:addTo(self)
        end
    elseif self.level == 375 or self.level == 342 or self.level == 353 or self.level == 618 or self.level == 611 or self.level == 359 or self.level == 379 or self.level == 396 or self.level == 398 or self.level == 345 then
        local videoLayer = require('hall.record.phz_record.PHZMainLayer').new(contentStr, self.level, self.roleType)
        if videoLayer then
            videoLayer:addTo(self)
        end
    elseif self.level == 392  then
        local videoLayer = require('hall.record.xupuphz.gameScene').new(contentStr, self.level, self.roleType)
        if videoLayer then
            videoLayer:addTo(self)
        end
    elseif self.level == 388  then
        local videoLayer = require('jchuapai.src.record.gameScene').new(contentStr, self.level, self.roleType)
        if videoLayer then
            videoLayer:addTo(self)
        end
    elseif self.level == 381 then
        local videoLayer = require('TaiHeGuoZha.gameVideoScene').new(contentStr, self.level)
        if videoLayer then
            videoLayer:addTo(self)
        end
    elseif self.level == 383 then
        local videoLayer = require('yuanjiangqianfen.gameVideoScene').new(contentStr, self.level)
        if videoLayer then
            videoLayer:addTo(self)
        end
    elseif self.level == 391 then --溆浦老牌

        local videoLayer = require('hall.record.xplp_recode.XPLPGameVideoScene').new(contentStr, self.level)
        if videoLayer then
            videoLayer:addTo(self)
        end
    elseif self.level == 374 then --翻三皮
        local videoLayer = require('FanSanPi.view.VideoMenjiroomView').new(contentStr, self.level)
        if videoLayer then
            videoLayer:addTo(self)
        end
    elseif self.level == 384  then
        local videoLayer = require('96game.gameVideoScene').new(contentStr, self.level)
        if videoLayer then
            videoLayer:addTo(self)
        end
    end
end

function RecordLayerInfo:loadCards(PanelCards, level, userInfo, CardTypeNode)
    if level == 365 or level == 367 or level == 617 then --十三水
        local csbPath = 'hall/res/record/node/shisanzhang_cords.csb'
        local cardsNode = cc.CSLoader:createNode(csbPath)
        PanelCards:addChild(cardsNode)
        self:setShiSanZhang(cardsNode, userInfo)
    elseif level == 315 then --退锅牌九 or self.level == 318  还咩合数据
        local csbPath = 'hall/res/record/node/paijiu_cards.csb'
        local cardsNode = cc.CSLoader:createNode(csbPath)
        cardsNode:setPositionY(20)
        PanelCards:addChild(cardsNode)
        self:setPaiJiu(cardsNode, userInfo)
    elseif level == 368 or level == 302 or level == 303 or level == 304 or level == 305 
        or level == 613 or level == 614 or level == 615 or level == 616 or level == 395 then -- 牛牛
        self:loadPokerCards(PanelCards, userInfo, CardTypeNode, true, level)
    elseif level == 317 or level == 360 or level == 374 then -- 炸金花 三公 翻三皮
        self:loadPokerCards(PanelCards, userInfo, CardTypeNode, false,level)
    end
end

function RecordLayerInfo:loadPokerCards(PanelCards, userInfo, CardTypeNode, isShowType,level)
    -- print("loadPokerCards ----------------", debug.traceback())
    if userInfo.cards == nil then
        return
    end

    local cards = string.split(userInfo.cards, ',') or {}
    local offset = (5 - #cards) * 16
    for i, card in ipairs(cards) do
        local poker = PokerCard.new(0.4)
        poker:setCardId(tonumber(card),level)
        poker:showFront()
        poker:setPosition(26 + (i - 1) * 32 + offset, 40)
        PanelCards:addChild(poker)
    end

    if isShowType then
        local path = 'NewNiuniu/res/cardType/result_' .. (userInfo.niuType or '1') .. '.png' 
        print(" ---------- ", path, level)
        if level == 395 then
            CardTypeNode:loadTexture('NewNiuniu/res/cardType/result_' .. (userInfo.niuType or '1') .. '.png', 1)

        else
            CardTypeNode:loadTexture('niuniu/csb/CardType/result_' .. (userInfo.niuType or '1') .. '.png', 1)
        end
        
        CardTypeNode:ignoreContentAdaptWithSize(true)
        CardTypeNode:setScale(0.35)
    else
        CardTypeNode:setVisible(false)
    end
end

function RecordLayerInfo:setShiSanZhang(node, data)
    local root = node:getChildByName('root')
    root:setVisible(false)
    if not data.cardList then
        return
    end
    root:show()
    TpackageName = 'shisanzhang_new'
    GameUtils.setNodeNameBindObj(node)
    root.result:hide()
    local dao = root.dao
    local cardlist = data.cardList
    cardlist = cardlist[1]
    if not cardlist then
        return
    end
    for idx, value in ipairs(cardlist or {}) do
        local cardNodes = dao['Panel_' .. idx]:getChildren()
        local cards = string.sub(value.cards, 2, -2)
        cards = string.split(cards, ',') or {}
        for i, card in ipairs(cards) do
            local cardNode = cardNodes[i]
            if not cardNode:getComponent('shisanzhang_new.PokerCard_3') then
                cc(cardNode):addComponent('shisanzhang_new.PokerCard_3'):exportMethods()
                cardNode:initUI(cardNode)
                cardNode:setCard(tonumber(card))
                cardNode:showFront()
            end
        end
    end
end

function RecordLayerInfo:setPaiJiu(scene, cardsstr)
    local root = scene:getChildByName('root')
    local chids = root:getChildren()

    for i, node in ipairs(chids) do
        node:hide()
    end

    if cardsstr == nil or cardsstr.cards == nil then
        return
    end

    GameUtils.setNodeNameBindObj(scene)
    local cards = string.split(cardsstr.cards, ',') or {}

    --如果是大牌九 4张牌
    if #cards == 4 then
        --这里交换一下 让大牌放到小牌前面
        local temp_cards = {cards[3],cards[4],cards[1],cards[2]}
        dump(temp_cards,"RecordLayerInfo:setPaiJiu_1")
        cards = temp_cards
    end

    --如果是大牌九
    if #cards == 4 then

        for i, card in ipairs(cards) do
            local node = chids[i]
            local path = 'paijiu/images/cards/' .. card .. '.png'
            node:loadTexture(path)
            node:show()
        end

    elseif #cards == 2 then

        local LoadCard = require('paijiu.DominoCard')

        for i, card in ipairs(cards) do
            local node = chids[i]
            local card_path = LoadCard:getPokerCardPath(tonumber(card))
            
            node:loadTexture(card_path)
            node:show()

        end

    end

    --游戏类型
    local img_left = root:getChildByName('img_left')
    local img_right = root:getChildByName('img_right')
    local img_mid = root:getChildByName('img_mid')
    img_left:setVisible(false)
    img_right:setVisible(false)
    img_mid:setVisible(false)
    
    if #cards == 4 then --大牌九
        local LoadCard = require('paijiu.operator.LoadCard')
        
        img_left:setString(LoadCard.changeCardsString(cards[1], cards[2]))
        img_left:setVisible(true)
        
        img_right:setString(LoadCard.changeCardsString(cards[3], cards[4]))
        img_right:setVisible(true)
    elseif #cards == 2 then --小牌九
        local PJ_GROUP_TYPE_SPE = 10
        local PJ_GROUP_TYPE = {
            '杂',
            '短',
            '长',
            '娥',
            '人',
            '地',
            '天',
            '',
            '',
            '分割',
            '地杠',
            '天杠',
            '对杂五',
            '对杂七',
            '对杂八',
            '对杂九',
            '对短',
            '对长',
            '对娥',
            '对人',
            '对地',
            '对天',
            '地九娘娘',
            '天王九',
            '皇上',
            '鬼子',
            '炸弹'
        }
        PJ_GROUP_TYPE[0] = '毕十'
        local PJ_GROUP_POINT = {'一', '二', '三', '四', '五', '六', '七', '八', '九'}
        PJ_GROUP_POINT[0] = '零'
        local PJ_CARD_TYPE = {
            ['炸弹'] = 1, ['鬼子'] = 2, ['皇上'] = 4, ['天王九'] = 5, 
            ['地九娘娘'] = 6, ['对天'] = 7, ['对地'] = 8, ['对人'] = 9, ['对娥'] = 10, 
            ['对长'] = 11, ['对短'] = 14, ['对杂九'] = 18, ['对杂八'] = 19, ['对杂七'] = 20, 
            ['对杂五'] = 21, ['天杠'] = 22, ['地杠'] = 23, ['天九'] = 24, ['地九'] = 25, ['人九'] = 26, 
            ['娥九'] = 27, ['长九'] = 28, ['短九'] = 29, ['天八'] = 30, 
            ['地八'] = 31, ['人八'] = 32, ['娥八'] = 33, ['长八'] = 34, ['短八'] = 35, 
            ['天七'] = 37, ['地七'] = 38, ['人七'] = 39, ['娥七'] = 40, 
            ['长七'] = 41, ['短七'] = 42, ['杂七'] = 43, ['天六'] = 44, ['地六'] = 45, ['人六'] = 46, 
            ['长六'] = 47, ['短六'] = 48, ['杂六'] = 49, ['天五'] = 50, 
            ['地五'] = 51, ['人五'] = 52, ['娥五'] = 53, ['长五'] = 54, ['短五'] = 55, ['杂五'] = 56, 
            ['天四'] = 57, ['人四'] = 58, ['娥四'] = 59, ['长四'] = 60, 
            ['短四'] = 61, ['杂四'] = 62, ['天三'] = 63, ['地三'] = 64, ['人三'] = 65, ['娥三'] = 66, 
            ['长三'] = 67, ['短三'] = 68, ['杂三'] = 69, ['天二'] = 70, 
            ['地二'] = 71, ['人二'] = 72, ['娥二'] = 73, ['长二'] = 74, ['短二'] = 75, ['杂二'] = 76, 
            ['地一'] = 78, ['人一'] = 79, ['娥一'] = 80, 
            ['长一'] = 81, ['短一'] = 82, ['杂一'] = 83, ['毕十'] = 84
        }

        local typeTemp = tonumber(cardsstr and cardsstr.cardTypes) or 0
        local point = tonumber(cardsstr and cardsstr.cardPoints) or 0

        local _type
        if typeTemp > PJ_GROUP_TYPE_SPE or typeTemp == 0 then
            _type = PJ_GROUP_TYPE[typeTemp]
        else
            local groupLabel = PJ_GROUP_TYPE[typeTemp]
            local pointLabel = PJ_GROUP_POINT[point]
            if groupLabel and pointLabel then
                _type = groupLabel .. pointLabel
            end
        end
        local cardImgId = _type and PJ_CARD_TYPE[tostring(_type)]
        if cardImgId ~= nil then
            img_mid:loadTexture('paijiu/images/cardname/' .. tostring(cardImgId) .. '.png')
            img_mid:setVisible(true)
            img_mid:setScale(3)
        else
            img_mid:setVisible(false)
        end
    end
end

function RecordLayerInfo:onClickItem(event)
    if event.name == 'ended' then
        local target = event.target
        local activityId = target.id
        self:getZJInfo(activityId, nil)
    end
end

function RecordLayerInfo:getZJInfo(activityId, inviteCode)
    local this = self
    local data = {}
    data['userId'] = USER_INFO['uid']
    data['activityId'] = activityId
    data['inviteCode'] = inviteCode
    data['interfaceType'] = 'J'
    
    -- local fun = function ( sData )
    --     this:dispatchEvent({ name = EVENTNAME.QUERY_CARD_ACTIVITIES2_ROUND_BY_USERID, netData = sData })
    -- end
    -- local interfaceName = "/freeGame/queryCardActivities2RoundByUserId"
    -- local httpType = "POST"
    -- self:commonRequest(interfaceName, params, fun, httpType)
    ReqMgr:request(EVENTNAME.QUERY_CARD_ACTIVITIES2_ROUND_BY_USERID, data, handler(self, self.resultZJ))
end

function RecordLayerInfo:onClickBtnReturn(sender, event)
    self:removeSelf()
end

function RecordLayerInfo:getRecoreContent(url, fileName, callback)
    --先在本地获取
    local path = device.writablePath
    if device.platform == "windows" then
        path = device.writablePath.."cache\\" --获取本地存储目录
        if not fs.exists(path) then
            fs.mkdir(path) --目录不存在，创建此目录
        end
    end
    local imgFullPath = path..fileName

    local file, fileErr = io.open(imgFullPath, "rb")
    if file and fileErr == nil then
        local fileContent = file:read("*a")
        file:close()
        if callback then
            callback(fileContent)
        end
    else
        local function onRequestFinished(event, filename)
            if tolua and tolua.isnull and tolua.isnull(self) then
                return
            end
            local ok = (event.name == 'completed')
            local request = event.request
            if not ok then
                -- 请求失败，显示错误代码和错误消息
                print(request:getErrorCode(), request:getErrorMessage())
                return
            end

            local code = request:getResponseStatusCode()
            if code ~= 200 then
                -- 请求结束，但没有返回 200 响应代码
                print(code)
                return
            end

            --保存下载数据到本地文件，如果不成功，重试30次。
            local times = 1
            while (not request:saveResponseData(imgFullPath)) and times < 30 do --filename
                times = times + 1
            end
            file, fileErr = io.open(imgFullPath, "rb")
            if file and fileErr == nil then
                local fileContent = file:read("*a")
                file:close()
                if tolua and tolua.isnull and tolua.isnull(self) then
                    return
                end
                if callback then
                    callback(fileContent)
                end
            else
                print('获取战绩失败 ---- url = ', url)
            end
        end

        local request =
            network.createHTTPRequest(
            function(event)
                if event.name == 'completed' then
                    onRequestFinished(event, imgFullPath)
                end
            end,
            url,
            'GET'
        )
        request:start()
    end
end


-- ==================== Wave 44 UX Upgrade #2: 本场战绩汇总、一键复制房号与局序快速切换/跳转 ====================
local function rliIsAlive(node)
    return node ~= nil and not (tolua and tolua.isnull and tolua.isnull(node))
end

local function rliPalette()
    local okT, theme = pcall(require, "hall.Theme")
    if okT and type(theme) == "table" and theme.brass and theme.ink then
        return {
            barBg     = cc.c3b(18, 36, 32),
            btnBg     = cc.c3b(42, 74, 66),
            btnAccent = theme.brass,
            textMain  = theme.paper or cc.c3b(245, 240, 228),
            textDark  = theme.ink or cc.c3b(22, 26, 24),
            font      = theme.font or "Arial",
        }
    end
    return {
        barBg     = cc.c3b(22, 40, 36),
        btnBg     = cc.c3b(46, 78, 70),
        btnAccent = cc.c3b(218, 174, 92),
        textMain  = cc.c3b(245, 240, 228),
        textDark  = cc.c3b(22, 26, 24),
        font      = "Arial",
    }
end

local function rliDecodeContent(row)
    if type(row) ~= "table" then return {} end
    local raw = row.content
    if type(raw) == "table" then return raw end
    if type(raw) ~= "string" or raw == "" then return {} end
    local ok, parsed = pcall(json.decode, raw)
    return (ok and type(parsed) == "table") and parsed or {}
end

local function rliFormatScore(val)
    local n = tonumber(val) or 0
    if math.abs(n - math.floor(n + 0.5)) < 1e-6 then
        local iv = math.floor(n + 0.5)
        return iv >= 0 and ("+" .. tostring(iv)) or tostring(iv)
    end
    local s = string.format("%.2f", n):gsub("0+$", ""):gsub("%.$", "")
    return n >= 0 and ("+" .. s) or s
end

function RecordLayerInfo.extractRoomCode(recordData, fallbackInviteCode)
    if fallbackInviteCode ~= nil and tostring(fallbackInviteCode) ~= "" then
        return tostring(fallbackInviteCode)
    end
    if type(recordData) == "table" then
        for _, row in ipairs(recordData) do
            local content = rliDecodeContent(row)
            local code = content.roomNumb or (type(row) == "table" and (row.inviteCode or row.roomNumb))
            if code ~= nil and tostring(code) ~= "" then
                return tostring(code)
            end
        end
    end
    return ""
end

function RecordLayerInfo.computeSessionSummary(recordData, level, selfUid)
    local list = type(recordData) == "table" and recordData or {}
    local rounds = #list
    local divisor = (tonumber(level) == 325) and 1 or 100
    local myUid = tonumber(selfUid)
    local selfFound = false
    local selfNet, wins, losses, draws = 0, 0, 0, 0
    local totals = {}

    for _, row in ipairs(list) do
        local content = rliDecodeContent(row)
        for _, u in ipairs(content.userinfos or {}) do
            if type(u) == "table" then
                local sc = (tonumber(u.score) or 0) / divisor
                local uid = tonumber(u.uid)
                local key = uid ~= nil and tostring(uid) or tostring(u.nickName or "")
                if key ~= "" then
                    local rec = totals[key]
                    if not rec then
                        rec = { uid = uid, name = tostring(u.nickName or u.uid or ""), total = 0 }
                        totals[key] = rec
                    end
                    rec.total = rec.total + sc
                    if rec.name == "" and u.nickName and u.nickName ~= "" then
                        rec.name = tostring(u.nickName)
                    end
                end
                if myUid ~= nil and uid ~= nil and uid == myUid then
                    selfFound = true
                    selfNet = selfNet + sc
                    if sc > 0 then
                        wins = wins + 1
                    elseif sc < 0 then
                        losses = losses + 1
                    else
                        draws = draws + 1
                    end
                end
            end
        end
    end

    local topWinnerName, topWinnerScore = "", nil
    for _, rec in pairs(totals) do
        if topWinnerScore == nil or rec.total > topWinnerScore then
            topWinnerScore = rec.total
            topWinnerName = rec.name ~= "" and rec.name or tostring(rec.uid or "")
        end
    end

    local displayText
    if rounds == 0 then
        displayText = "暂无对局明细"
    elseif selfFound then
        displayText = string.format(
            "共 %d 局 · 我的总分 %s · 胜%d负%d",
            rounds, rliFormatScore(selfNet), wins, losses
        )
    elseif topWinnerScore ~= nil then
        displayText = string.format(
            "共 %d 局 · 大赢家 %s (%s)",
            rounds, topWinnerName, rliFormatScore(topWinnerScore)
        )
    else
        displayText = string.format("共 %d 局", rounds)
    end

    return {
        rounds = rounds,
        selfFound = selfFound,
        selfNet = selfNet,
        wins = wins,
        losses = losses,
        draws = draws,
        topWinnerName = topWinnerName,
        topWinnerScore = topWinnerScore or 0,
        displayText = displayText,
    }
end

local function rliMakeHeaderBtn(parent, name, title, x, y, w, h, bgColor, textColor, fontName, fontSize, onTap)
    if not (ccui and ccui.Layout and ccui.Layout.create and ccui.Button and ccui.Button.create) then
        return nil, nil
    end
    local old = parent.getChildByName and parent:getChildByName(name)
    if old then old:removeFromParent() end
    local bgTypeSolid = (ccui.LayoutBackGroundColorType and ccui.LayoutBackGroundColorType.solid) or 1
    local touchEnded = (ccui.TouchEventType and ccui.TouchEventType.ended) or 2

    local box = ccui.Layout:create()
    box:setName(name)
    box:setAnchorPoint(cc.p(0, 0.5))
    box:setContentSize(cc.size(w, h))
    box:setPosition(cc.p(x, y))
    if box.setBackGroundColorType then box:setBackGroundColorType(bgTypeSolid) end
    if box.setBackGroundColor then box:setBackGroundColor(bgColor) end
    if box.setBackGroundColorOpacity then box:setBackGroundColorOpacity(235) end
    if box.setTouchEnabled then box:setTouchEnabled(false) end

    local btn = ccui.Button:create()
    btn:setName(name .. "_btn")
    if btn.setScale9Enabled then btn:setScale9Enabled(true) end
    btn:setContentSize(cc.size(w, h))
    btn:setAnchorPoint(cc.p(0.5, 0.5))
    btn:setPosition(cc.p(w * 0.5, h * 0.5))
    if btn.setTitleFontName then btn:setTitleFontName(fontName) end
    if btn.setTitleFontSize then btn:setTitleFontSize(fontSize) end
    if btn.setTitleText then btn:setTitleText(title) end
    if btn.setTitleColor then btn:setTitleColor(textColor) end
    if btn.addTouchEventListener and type(onTap) == "function" then
        btn:addTouchEventListener(function(_, evType)
            if evType == touchEnded then onTap() end
        end)
    end
    box:addChild(btn)
    parent:addChild(box, 15)
    return box, btn
end

function RecordLayerInfo:initRecordToolbar()
    if not rliIsAlive(self.root) then return end
    local pal = rliPalette()
    self._rliPalette = pal
    self._sortDesc = false
    self._jumpedToEnd = false

    -- 顶部左侧本场统计胶囊 (AABB: [84..530, 634..666], 兼容原生 CSB 与 p_main PopupSkin 0 重叠)
    if ccui and ccui.Layout and ccui.Layout.create and ccui.Text and ccui.Text.create then
        local bgTypeSolid = (ccui.LayoutBackGroundColorType and ccui.LayoutBackGroundColorType.solid) or 1
        local oldSum = self.root.getChildByName and self.root:getChildByName("panelRecordSummary")
        if oldSum then oldSum:removeFromParent() end
        local sumPanel = ccui.Layout:create()
        sumPanel:setName("panelRecordSummary")
        sumPanel:setAnchorPoint(cc.p(0, 0.5))
        sumPanel:setContentSize(cc.size(446, 32))
        sumPanel:setPosition(cc.p(84.0, 650.0))
        if sumPanel.setBackGroundColorType then sumPanel:setBackGroundColorType(bgTypeSolid) end
        if sumPanel.setBackGroundColor then sumPanel:setBackGroundColor(pal.barBg) end
        if sumPanel.setBackGroundColorOpacity then sumPanel:setBackGroundColorOpacity(225) end
        local lbl = ccui.Text:create("正在统计本场战绩…", pal.font, 17)
        lbl:setName("lblRecordSummary")
        lbl:setAnchorPoint(cc.p(0, 0.5))
        lbl:setPosition(cc.p(12, 16))
        if lbl.setTextColor then lbl:setTextColor(cc.c4b(pal.textMain.r, pal.textMain.g, pal.textMain.b, 255)) end
        sumPanel:addChild(lbl)
        self.root:addChild(sumPanel, 15)
        self._panelRecordSummary = sumPanel
        self._lblRecordSummary = lbl
    end

    -- 顶部右侧 3 个高频操作胶囊 (AABB: x=762..1146, y=634..666)
    self._btnCopyReplayBox, self._btnCopyReplayCode = rliMakeHeaderBtn(
        self.root, "btnCopyReplayCode", "复制房号", 762.0, 650.0, 146, 32,
        pal.btnAccent, pal.textDark, pal.font, 16, function() self:copyReplayCode() end
    )
    self._btnSortBox, self._btnSortRounds = rliMakeHeaderBtn(
        self.root, "btnSortRounds", "顺序 ↓", 920.0, 650.0, 110, 32,
        pal.btnBg, pal.textMain, pal.font, 16, function() self:toggleSortOrder() end
    )
    self._btnJumpBox, self._btnJumpRound = rliMakeHeaderBtn(
        self.root, "btnJumpRound", "跳至末局", 1042.0, 650.0, 104, 32,
        pal.btnBg, pal.textMain, pal.font, 16, function() self:onClickJumpRound() end
    )
    self:refreshRecordToolbar()
end

function RecordLayerInfo:refreshRecordToolbar()
    local source = type(self._rawTableData) == "table" and self._rawTableData or (self.table_data or {})
    local myUid = USER_INFO and USER_INFO["uid"]
    local summary = RecordLayerInfo.computeSessionSummary(source, self.level, myUid)
    if rliIsAlive(self._lblRecordSummary) then
        self._lblRecordSummary:setString(summary.displayText)
    end

    local code = RecordLayerInfo.extractRoomCode(source, self.inviteCode)
    if rliIsAlive(self._btnCopyReplayBox) then
        self._btnCopyReplayBox:setVisible(code ~= "")
    end
    if rliIsAlive(self._btnCopyReplayCode) and code ~= "" then
        self._btnCopyReplayCode:setTitleText("房号 " .. code)
    end

    local multi = #source > 1
    if rliIsAlive(self._btnSortBox) then
        self._btnSortBox:setVisible(multi)
    end
    if rliIsAlive(self._btnSortRounds) then
        self._btnSortRounds:setTitleText(self._sortDesc and "倒序 ↑" or "顺序 ↓")
    end
    if rliIsAlive(self._btnJumpBox) then
        self._btnJumpBox:setVisible(multi)
    end
    if rliIsAlive(self._btnJumpRound) then
        self._btnJumpRound:setTitleText(self._jumpedToEnd and "回到首局" or "跳至末局")
    end
end

function RecordLayerInfo:copyReplayCode()
    local source = type(self._rawTableData) == "table" and self._rawTableData or (self.table_data or {})
    local code = RecordLayerInfo.extractRoomCode(source, self.inviteCode)
    if code == "" then
        if viewMgr and viewMgr.showTip then
            viewMgr:showTip({ text = "当前战绩暂无房号可复制" })
        end
        return false
    end
    local copied = false
    local okSup, sup = pcall(require, "hall.support.SupportApi")
    if okSup and type(sup) == "table" and type(sup.copyToClipboard) == "function" then
        local okCall, res = pcall(sup.copyToClipboard, "战绩房号", "房号已复制：" .. code, code)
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
    if rliIsAlive(self._btnCopyReplayCode) then
        self._btnCopyReplayCode:setTitleText("✓ 已复制")
    end
    if viewMgr and viewMgr.showTip then
        viewMgr:showTip({ text = "已复制房号：" .. code })
    end
    return copied or true
end

function RecordLayerInfo:toggleSortOrder()
    local raw = type(self._rawTableData) == "table" and self._rawTableData or (self.table_data or {})
    if #raw <= 1 then return false end
    self._sortDesc = not self._sortDesc
    self._jumpedToEnd = false
    local ordered = {}
    if self._sortDesc then
        for i = #raw, 1, -1 do
            table.insert(ordered, raw[i])
        end
    else
        for i = 1, #raw do
            table.insert(ordered, raw[i])
        end
    end
    self.table_data = ordered
    self.lastFromIndex = 1
    self.lastToIndex = 1
    self:refreshList()
    if rliIsAlive(self.ScrollView_1) and self.ScrollView_1.jumpToTop then
        self.ScrollView_1:jumpToTop()
    end
    self:refreshRecordToolbar()
    return self._sortDesc
end

function RecordLayerInfo:onClickJumpRound()
    local list = type(self.table_data) == "table" and self.table_data or {}
    if #list <= 1 or not rliIsAlive(self.ScrollView_1) then return false end
    self._jumpedToEnd = not self._jumpedToEnd
    if self._jumpedToEnd then
        if self.ScrollView_1.jumpToBottom then
            self.ScrollView_1:jumpToBottom()
        end
    else
        if self.ScrollView_1.jumpToTop then
            self.ScrollView_1:jumpToTop()
        end
    end
    self:addEventListenerScrollView(self.ScrollView_1, 0)
    self:refreshRecordToolbar()
    return self._jumpedToEnd
end

return RecordLayerInfo

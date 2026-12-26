local function hmSafeDecode(raw)
    if type(raw) == "table" then return raw end
    if type(raw) ~= "string" or raw == "" then return nil end
    local ok, res = pcall(json.decode, raw)
    if ok and type(res) == "table" then return res end
    return nil
end

--[[
* author:   zwm
* date:     2019-03-11
* describe: 大厅主界面
* explain:  如果要继承 ViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照hallMainLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]
local FamilyData = require("hall.familyCircle.FamilyData")
local FamilyMainLayer = require("hall.familyCircle.FamilyMainLayer")
local ViewBaseLayer = require("hall.ViewBaseLayer")
local HallMainLayer = class("HallMainLayer", ViewBaseLayer)
local CocosUtil = require("hall.util.CocosUtil")
local FamilyCreateTip = require("hall.familyCircle.FamilyCreateTip")
local ItremGame = require("hall.ItremGame")
local addNumber = require("hall.familyCircle.addNumber")

-- local phoneBind = require("hall.phoneBind")

local EVENTNAME = {
	SELECT_PLAYER_GROUP = "/selectPlayerGroup",
    APPLY_FOR_JOIN_PLAYER_GROUP = "/applyForJoinPlayerGroup",
    UPDATE_APPLY_FOR_STATUS = "/updateApplyForStatus",
	GET_MSG_FOR_PLAYER_GROUP = "/getMsgForplayerGroup",

}

function HallMainLayer:ctor()
    print("EVENTNAME",EVENTNAME.SELECT_PLAYER_GROUP)
    self._reqKey = "HallMainLayer_" .. tostring(self)
    ReqMgr:addHandle(self._reqKey, EVENTNAME)
    -- display.addSpriteFrames("hallMainLayer.plist","hallMainLayer.png")
    HallMainLayer.super.ctor(self, "hall/res/hallMain/hallMainLayer.csb")
    --if device.platform ~= "windows" then
    --    --cc.Director:getInstance():getOpenGLView():setDesignResolutionSize(CONFIG_DESIGN_WIDTH, CONFIG_DESIGN_HEIGHT, cc.ResolutionPolicy.FIXED_HEIGHT)--cc.ResolutionPolicy.SHOW_ALL//FIXED_WIDTH
    --    local scaleY=CONFIG_WIN_HEIGHT/CONFIG_DESIGN_HEIGHT
    --    cc.Director:getInstance():getOpenGLView():setDesignResolutionSize(CONFIG_WIN_WIDTH/scaleY, CONFIG_DESIGN_HEIGHT, cc.ResolutionPolicy.SHOW_ALL)--cc.ResolutionPolicy.SHOW_ALL
    --    --cc.Director:getInstance():getOpenGLView():setDesignResolutionSize(CONFIG_DESIGN_WIDTH, CONFIG_DESIGN_HEIGHT, cc.ResolutionPolicy.EXACT_FIT)--cc.ResolutionPolicy.SHOW_ALL
    --    print("MainScene:onEnter() ----------------------------", CONFIG_WIN_WIDTH, CONFIG_WIN_HEIGHT)
    --else
    --    if device.platform=="android" then
    --
    --        local share_content = {}
    --        table.insert(share_content,1)
    --        cct.getDateForApp("changeOrientation", share_content, "V")
    --
    --    else
    --
    --    end
    --    local scaleY=CONFIG_WIN_HEIGHT/CONFIG_DESIGN_HEIGHT
    --    cc.Director:getInstance():getOpenGLView():setFrameSize(CONFIG_WIN_WIDTH, CONFIG_WIN_HEIGHT)
    --    cc.Director:getInstance():getOpenGLView():setDesignResolutionSize(CONFIG_WIN_WIDTH/scaleY, CONFIG_DESIGN_HEIGHT, cc.ResolutionPolicy.SHOW_ALL)--cc.ResolutionPolicy.SHOW_ALL
    --end

    require("hall.HallSkin").apply(self)
    self:setUserInfo()
    self:loadSubGame()
    self:loadClub()
    self._curData = nil
    g_hallMainLayer = self
    self:showAllAni()
    self:setScaleByNode(self.bottomBg)

    --add by zzy hide 2019-7-29
    self.btnYaoQing:setVisible(false)
    self.btnHongBao:setVisible(false)
    self.btnRenZheng:setVisible(false)
    self.btnErWeiMa:setVisible(false)
    dump(USER_INFO["hasReceiveRegisterBonus"],"USER_INFO[hasReceiveRegisterBonus]")

    print(0x16,"00888888")

    self.btnMsgRed:setVisible((tonumber(USER_INFO.msgCount) or 0)>0)
    if PURE_JAVA_HALL then
        self:refreshPendingMessages()
        self:refreshSupportUnread()
        self:checkAccountSecurityStatus()
    end
    self.club_more:setVisible(false)

    self.datas = {}
    self.page = 0
    self.txt_page:setString("0/0")
    self.PageView_1:addEventListenerPageView(function (e,v)
        local getCurrentPageIndex = self.PageView_1:getCurrentPageIndex() + 1
        self.txt_page:setString(getCurrentPageIndex.."/"..self.page)
    end)
    self.item:hide()
end

-- 刷新在线客服与工单未读红点状态。
function HallMainLayer:refreshSupportUnread()
    local okSup, sup = pcall(require, "hall.HallSupport")
    if not (okSup and sup and sup.fetchSummary) then return end
    sup.fetchSummary(self, function(data)
        if not data or (tolua and tolua.isnull and tolua.isnull(self)) then return end
        local unread = tonumber(data.totalUnread) or 0
        if self.btnSupportRed and not (tolua and tolua.isnull and tolua.isnull(self.btnSupportRed)) then
            self.btnSupportRed:setVisible(unread > 0)
        end
    end)
end

-- 同步当前账号的用户名与微信绑定状态；未设置用户名的玩家在每次登录首次进入大厅时引导配置或一键初始化。
function HallMainLayer:checkAccountSecurityStatus()
    local okSec, sec = pcall(require, "hall.login.AccountSecurityView")
    if not (okSec and sec and sec.fetchStatus) then return end
    sec.fetchStatus(self, function(status)
        if not status or tolua.isnull(self) then return end
        if status.hasUsername == false and USER_INFO and not USER_INFO.usernamePromptDismissed
            and not self:getChildByName("setupUsernameSheet") then
            sec.openSetupUsername(self, {
                suggestedUsername = status.suggestedUsername,
                fromLoginPrompt = true,
                onSuccess = function()
                    if not tolua.isnull(self) and self.setUserInfo then self:setUserInfo() end
                end,
            })
        end
    end)
end

-- 申请和邀请分别由服务端按状态查询，两类数据齐全后才更新角标与消息列表。
function HallMainLayer:refreshPendingMessages(onList)
    self.messageRevision = (self.messageRevision or 0) + 1
    local revision, uid, session = self.messageRevision, USER_INFO.uid, token
    local groups, finished = {}, false
    local function current()
        return not finished and g_hallMainLayer == self and not tolua.isnull(self)
            and USER_INFO and USER_INFO.uid == uid and token == session and self.messageRevision == revision
    end
    local function failed(message)
        if not current() then return end
        finished = true
        if onList then onList(nil,message or "消息加载失败，请重新打开重试") end
    end
    for _, status in ipairs({0,5}) do
        cct.createHttRq({url=HttpAddr .. EVENTNAME.GET_MSG_FOR_PLAYER_GROUP, type_="POST",
            date={playerId=uid,status=status}, isshowfailTip=false, onFailure=function() failed() end,
            callBack=function(event)
                if not current() then return end
                local reply=event.netData
                if type(reply)=="string" then
                    local ok, decoded=pcall(json.decode,reply)
                    reply=ok and decoded or nil
                end
                if type(reply)~="table" or tonumber(reply.returnCode)~=0 or type(reply.data)~="table" then
                    failed(type(reply)=="table" and reply.error or nil)
                    return
                end
                groups[status]=reply.data
                if not groups[0] or not groups[5] then return end
                finished=true
                local pending={}
                for _,kind in ipairs({0,5}) do
                    for _,msg in ipairs(groups[kind]) do
                        if type(msg)=="table" and tonumber(msg.status)==kind then
                            msg.status=kind
                            pending[#pending+1]=msg
                        end
                    end
                end
                USER_INFO.msgCount=#pending
                self.btnMsgRed:setVisible(#pending>0)
                if onList then onList(pending) end
            end})
    end
end

function HallMainLayer:openClubGame(level)
    local idx = self.PageView_1:getCurrentPageIndex() + 1
    if idx < 1 then
        idx = 1
    end
    local data = self.datas[idx]
    if data == nil then
        viewMgr:showTip({text = "请先加入联盟！"})
        return
    end
    if self.gameMenu then self.gameMenu:setVisible(false) end
    self.familyMainlayer = FamilyMainLayer.new(data , self, level):addTo(self)
    USER_INFO["family_data"] = data
    FamilyData:SetFamilyId(data.key)
    cc.UserDefault:getInstance():setStringForKey("clubCode", data.key)
end

function HallMainLayer:setItem(key, data, item)
    GameUtils.setNodeNameBindObj(item)
    dump(data,"self.clubList")
    local partner_top = item.partner_top
    if data.roleType == 0 then
        item.txt_sf:setString("身份：盟主")
        partner_top:setVisible(true)
        partner_top:loadTexture("hall/res/hallMain/image/club_create_img.png")
    elseif data.roleType ==2 then
        item.txt_sf:setString("身份：合伙人")
        partner_top:setVisible(true)
    elseif data.roleType ==1 then
        item.txt_sf:setString("身份：管理员")
        partner_top:setVisible(false)
    elseif data.roleType ==3 then
        item.txt_sf:setString("身份：普通人员")
        partner_top:setVisible(false)
    end
    if data.isManager == 1 then
        item.txt_sf:setString("身份：管理员")
        partner_top:setVisible(false)
        partner_top:loadTexture("hall/res/hallMain/image/icon_3.png")
    end
    if data.isManager == 1 and data.roleType ~= 0 then
        partner_top:loadTexture("hall/res/hallMain/image/icon_3.png")
        partner_top:setVisible(true)
    end

    item.txt_name:setString(require("hall.GameCommon"):formatNick(data.groupName,5))
    item.txt_yqm:setString(data.clubCode)
    local playerCount = hallFamilyPlayerNum or data.playerCount
    item.txt_rs:setString("总人数："..playerCount)
    item.txt_qb:setString("钱包："..(tonumber(data.jifenCount) or 0) / 100)
    require("hall.HallSkin").clubItem(item)
    local userHead = item.img_club_one
    require("hall.GameCommon"):getUserHead(data.owerUrl, "", "", userHead, 85 , false, "", true)
    data.key = key
    item.data = data
    item:onClick(function(event)
        local target = event.target
        local data = target.data
        local key = data.key
        self.familyMainlayer = FamilyMainLayer.new(data , self):addTo(self)
        USER_INFO["family_data"] = data
        FamilyData:SetFamilyId(key)
        cc.UserDefault:getInstance():setStringForKey("clubCode", key)
    end)
    table.insert(self.datas, data)
end

function HallMainLayer:setContentSizeByNode( _node )
    --部分适配修复
    SCREEN_WIDTH = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize().width
    dump(SCREEN_WIDTH,"SCREE888N_WIDTH")
    local size = _node:getContentSize()
    local precent = SCREEN_WIDTH/1280
    _node:setContentSize(cc.size(size.width * precent, size.height))
end
--add by zzy 2019-7-10
function HallMainLayer:setScaleByNode( _node )
    SCREEN_WIDTH = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize().width
    local precent = SCREEN_WIDTH/1280
    _node:setScaleX(precent)
end
function HallMainLayer:setUserInfo()
    require("hall.HallHeader").updateProfile(self, USER_INFO)
    self:updateGold()
end

function HallMainLayer:updateGold()
    local numUtil = require(NumberUtil_filePath)
    local label = self.glod
    label:setString(tostring(numUtil:toWan(tonumber(USER_INFO.cardCount) or 0, 99999)))
    label:setScale(math.min(1, 62 / math.max(1, label:getVirtualRendererSize().width)))
    if self.walletGold then
        self.walletGold:setString(tostring(numUtil:toWan(tonumber(USER_INFO.gold) or 0, 99999)))
        self.walletGold:setScale(math.min(1, 62 / math.max(1, self.walletGold:getVirtualRendererSize().width)))
    end
end

function HallMainLayer:showAllAni()
    self:showBroadcast()
end

function HallMainLayer:showBroadcast()
    local allowed = not isiOSVerify and not STATUS_GAME
    require("hall.scene.hall.BraodComponent").show(self.braodPlane, allowed and braodComponentDefaulMessage_hall)
end

function HallMainLayer:showFXBAni()
    local atlasPath = "hall/res/hallMain/ani/fuxiangbi/aniFXB.plist"
    local ani = require("hall.util.CocosUtil"):playAnimation(atlasPath, "aniFXB", 25, -1, 4/25) --require("hall.util.CocosUtil")
    if ani then
        self.glodAni:runAction(ani)--
    end
end

function HallMainLayer:showShopAni()
    local atlasPath = "hall/res/shop/image/shopAni.plist"
    local ani = require("hall.util.CocosUtil"):playAnimation(atlasPath, "shopAni_", 21, -1, 4/21, 0) --require("hall.util.CocosUtil")
    --print("HallMainLayer:showFXBAni() --------------------------------", ani == nil)
    if ani then
        self.shopAni:runAction(ani)--
    end
end

function HallMainLayer:loadSubGame()
    self.GameListView:removeAllChildren()
    self.GameListView:setScrollBarEnabled(false)
    ItremGame.new(self.GameListView,self.gameItem)
    if PURE_JAVA_HALL and not self.gameMenu then self:attachGameMenu() end

    --self.subGameLayer = require("hall.HallGameLayer").new(self)
    --if self.subGameLayer then
    --    self.subGameLayer:addTo(self.gamesNode)
    --    --local pY = self.subGameLayer:getPositionY()
    --    --self.subGameLayer:setPositionY(pY+30)
    --end
end

-- 主场景把旧游戏列表设为不可见。复用同一份列表，关闭再打开时保留滚动位置。
function HallMainLayer:attachGameMenu()
    local theme = require("hall.Theme")
    local skin = require("hall.HallSkin")
    local shortcuts = self.btn_niu:getParent()
    local scW, scH = shortcuts:getContentSize().width, shortcuts:getContentSize().height
    local topY = scH + 45 -- 110 + 416 + 45 = 571，按钮顶沿 593 与左侧大联盟(594)精确平齐

    -- 主展厅左上角会所栏目小标（配暗金玻璃微底板，确保在背景暖灯前清晰可读）
    local titleHost = shortcuts
    local titleX, titleY = 0, topY
    if ccui and ccui.ImageView and ccui.ImageView.create
        and cc and cc.FileUtils and cc.FileUtils.getInstance
        and pcall(function() return cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/table/inset-navy.png") end)
        and cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/table/inset-navy.png") then
        local badge = ccui.ImageView:create("hall/res/qiangyun/table/inset-navy.png")
        badge:ignoreContentAdaptWithSize(false)
        badge:setScale9Enabled(true)
        badge:setCapInsets(cc.rect(20, 14, 56, 68))
        badge:setAnchorPoint(cc.p(0, 0.5))
        badge:setContentSize(cc.size(234, 42))
        badge:setPosition(0, topY)
        badge:setTouchEnabled(false)
        shortcuts:addChild(badge)
        titleHost = badge
        titleX, titleY = 12, 21
    end
    local accentBar = ccui.Layout:create()
    accentBar:setTouchEnabled(false)
    accentBar:setBackGroundColorType(1)
    accentBar:setBackGroundColor(theme.brass)
    accentBar:setContentSize(cc.size(4, 20))
    accentBar:setPosition(titleX, titleY - 10)
    titleHost:addChild(accentBar)
    local secTitle = ccui.Text:create("热门牌桌", theme.titleFont, 22)
    secTitle:setAnchorPoint(cc.p(0, 0.5))
    secTitle:setPosition(titleX + 14, titleY)
    secTitle:setColor(theme.brass)
    titleHost:addChild(secTitle)
    local secSub = ccui.Text:create(" ·  即点即开", theme.font, 14)
    secSub:setAnchorPoint(cc.p(0, 0.5))
    secSub:setPosition(titleX + 112, titleY - 1)
    secSub:setColor(theme.lightMuted)
    titleHost:addChild(secSub)

    local entry = skin.button("更多游戏", 152, 46, true)
    entry:setPosition(scW - entry:getContentSize().width / 2, topY)
    shortcuts:addChild(entry)
    local services = skin.button("大厅服务", 132, 46, false)
    services:setName("btnHallServices")
    services:setPosition(entry:getPositionX() - entry:getContentSize().width / 2 - 12 - services:getContentSize().width / 2, topY)
    shortcuts:addChild(services)
    services:addClickEventListener(function()
        if self.gameMenu then self.gameMenu:setVisible(false) end
        require("hall.FriendTable").openServices(self)
    end)
    local assetsBtn = skin.button("我的资产", 132, 46, false)
    assetsBtn:setName("btnHallAssets")
    assetsBtn:setPosition(services:getPositionX() - services:getContentSize().width / 2 - 12 - assetsBtn:getContentSize().width / 2, topY)
    shortcuts:addChild(assetsBtn)
    assetsBtn:addClickEventListener(function()
        if self.gameMenu then self.gameMenu:setVisible(false) end
        require("hall.FriendTable").openAssets(self)
    end)

    local menu = ccui.Layout:create()
    menu:setBackGroundColorType(1)
    menu:setBackGroundColor(theme.ink)
    menu:setBackGroundColorOpacity(204)
    menu:setTouchEnabled(true)
    self:addChild(menu, 1000)
    self.gameMenu = menu
    menu:setVisible(false)

    local panelW, panelH = 960, 624
    local panel = ccui.Layout:create()
    panel:setContentSize(cc.size(panelW, panelH))
    panel:setAnchorPoint(cc.p(0.5, 0.5))
    panel:setTouchEnabled(true)
    menu:addChild(panel)
    menu:addTouchEventListener(function(_, event)
        if event == ccui.TouchEventType.ended then menu:setVisible(false) end
    end)

    skin.menuPanel(panel)
    local popupSkin = require("hall.PopupSkin")
    local headerY = panelH - 5 - 32
    local title = ccui.Text:create("更多游戏", theme.titleFont, 30)
    title:setAnchorPoint(cc.p(0.5, 0.5))
    title:setPosition(panelW / 2, headerY)
    title:setColor(theme.brass)
    panel:addChild(title)

    local subHint = ccui.Text:create("全站玩法 · 随选即开", theme.font, 15)
    subHint:setAnchorPoint(cc.p(0, 0.5))
    subHint:setPosition(43, headerY)
    subHint:setColor(theme.lightMuted)
    panel:addChild(subHint)

    local close
    if ccui and ccui.Button and ccui.Button.create and popupSkin.closeButton then
        close = ccui.Button:create()
        close:setName("btnCloseMoreGames")
        popupSkin.closeButton(close, 44)
        close:setPosition(panelW - 43, headerY)
        panel:addChild(close, 20)
    else
        close = skin.button("关闭", 100, 42)
        close:setPosition(panelW - 70, headerY)
        panel:addChild(close, 20)
    end
    close:addClickEventListener(function() menu:setVisible(false) end)

    -- 分类筛选标签栏（全部 / 扑克牌 / 麻将类 / 字牌跑胡 / 百人场 / 联盟牌桌）
    local countBadge = ccui.Text:create("", theme.font, 15)
    countBadge:setAnchorPoint(cc.p(1, 0.5))
    countBadge:setPosition(panelW - 43, 528)
    countBadge:setColor(theme.brass)
    panel:addChild(countBadge, 5)

    local categories = {
        {key = "all", label = "全部玩法", w = 104},
        {key = "poker", label = "扑克牌", w = 90},
        {key = "mahjong", label = "麻将类", w = 90},
        {key = "zipai", label = "字牌跑胡", w = 104},
        {key = "hundred", label = "百人场", w = 90},
        {key = "club", label = "联盟牌桌", w = 104},
    }
    local activeCat = "all"
    local pillNodes = {}
    local function refreshPills()
        for _, item in ipairs(categories) do
            local btn = pillNodes[item.key]
            if btn and popupSkin.pill then
                popupSkin.pill(btn, activeCat == item.key, item.label)
            end
        end
    end
    local function selectCategory(catKey)
        activeCat = catKey
        refreshPills()
        if self.gameItem and self.GameListView then
            local total = require("hall.FriendTable").populateFiltered(
                self.GameListView,
                self.gameItem,
                catKey,
                self._clubGameIds,
                self._clubGameEnter
            )
            countBadge:setString("共 " .. tostring(total or 0) .. " 款玩法")
        end
    end
    local pillX = 43
    for _, item in ipairs(categories) do
        local btn = ccui.Button:create()
        btn:setName("btnCat_" .. item.key)
        btn:ignoreContentAdaptWithSize(false)
        btn:setContentSize(cc.size(item.w, 36))
        btn:setPosition(pillX + item.w / 2, 528)
        btn:setPressedActionEnabled(false)
        if popupSkin.pill then
            popupSkin.pill(btn, item.key == activeCat, item.label)
        end
        btn:addClickEventListener(function()
            if activeCat ~= item.key then selectCategory(item.key) end
        end)
        panel:addChild(btn, 5)
        pillNodes[item.key] = btn
        pillX = pillX + item.w + 10
    end

    local list = self.GameListView
    list:retain()
    list:removeFromParentAndCleanup(false)
    panel:addChild(list, 2)
    list:release()
    list:setAnchorPoint(cc.p(0.5, 0))
    list:setPosition(panelW / 2, 22)
    list:setContentSize(cc.size(850, 477))
    list:setVisible(true)
    list:setScrollBarEnabled(true)
    list:setScrollBarColor(theme.brass)
    local function openMoreGames(catKey)
        local size = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
        menu:setContentSize(size)
        panel:setPosition(size.width / 2, size.height / 2)
        panel:setScale(math.min((size.width - 36) / panelW, (size.height - 28) / panelH))
        if catKey and catKey ~= activeCat then
            selectCategory(catKey)
        elseif countBadge:getString() == "" and self.gameItem then
            local total = require("hall.FriendTable").totalCount(self._clubGameIds)
            countBadge:setString("共 " .. tostring(total) .. " 款玩法")
        end
        menu:setVisible(true)
    end
    self.openMoreGames = openMoreGames
    entry:addClickEventListener(function()
        openMoreGames(nil)
    end)
end

function HallMainLayer:onClickBtnQingyouquan(sender, event)
    if self.familyCreateLayer then
        self.familyCreateLayer:setVisible(true)
        self.familyCreateLayer:InitGame()
    else
        self.familyCreateLayer = require("hall.familyCircle.FamilyCreateLayer").new()
        if self.familyCreateLayer then
            self.familyCreateLayer:setName("familyCreateLayer")
            self.familyCreateLayer:addTo(self)
        end 
    end
   
end

function HallMainLayer:onClickBtnCreatRoom(sender, event)
    self.createRoomLayer = require("hall.createAndEnterRoom.CreateRoomLayer").new(bm.gameList_forRoomCard)
    if self.createRoomLayer then
        self.createRoomLayer:addTo(self)
    end
end

function HallMainLayer:onClickBtnEnterRoom(sender, event)
    self.enterRoomLayer = require("hall.createAndEnterRoom.EnterRoomLayer").new()
    if self.enterRoomLayer then
        self.enterRoomLayer:addTo(self)
    end
end

function HallMainLayer:onClickBtnErWeiMa(sender, event)

end

function HallMainLayer:onClickBtnZhanJi(sender, event)
    --查看战绩分两种情况，第一种再大厅中，只显示玩家的个人战绩
    local recordLayer = require("hall.record.RecordLayer").new()
    if recordLayer then
        recordLayer:addTo(self)
    end
end

function HallMainLayer:onClickBtnWanFa(sender, event)
    local PlayerInstructionLayer = require("hall.playerInstruction.PlayerInstructionLayer").new()
    if PlayerInstructionLayer then
        PlayerInstructionLayer:addTo(self)
    end
end

function HallMainLayer:onClickBtnShare(sender, event)
    require("hall.share.ShareLayer").new({showType=1}):addTo(self)
end

function HallMainLayer:onClickBtnKeFu(sender, event)
    if PURE_JAVA_HALL then
        if self.gameMenu then self.gameMenu:setVisible(false) end
        require("hall.FriendTable").openSupport(self, "chat")
        return
    end
    if OPEN_POP800_KeFuURL and #OPEN_POP800_KeFuURL >0  then
        cc.Application:getInstance():openURL(OPEN_POP800_KeFuURL)
    else
        if not isiOSVerify then
            local params = {}
            params["type"] = "4"
            cct.createHttRq({
                url = HttpAddr .. "/baseData/queryAnnouncements",
                date = params,
                type_="POST",
                requestMsg = "",
                isshowfailTip = false,
                callBack = function(data)
                    if STATUS_GAME then
                        return
                    end

                    local okH, parsedH = pcall(json.decode, data and data["netData"])
                    local data_netData = (okH and type(parsedH) == "table") and parsedH or nil
                    if data_netData and tonumber(data_netData.returnCode) == 0 then
                        local sData = data_netData.data
                        if type(sData) == "table" and type(sData[1]) == "table" and type(sData[1][1]) == "table" then
                            local param = {}
                            param.type =  1
                            param.content = sData[1][1]["content"]
                            require("hall.tips.CommonTips"):showTips(param)
                            -- require("hall.scene.hall.BraodComponent"):setDefaultBraodMessage(sData[1][1]["content"])
                        end
                    end
                end
            })
        end
    end
end

function HallMainLayer:onClickBtnMsg(sender, event)
    local ReminderView = require("hall.familyCircle.ReminderView").new(self.family_id)
    if ReminderView then
        ReminderView:addTo(self)
    end
end

function HallMainLayer:onClickBtnSetting(sender, event)
    local enterRoomLayer = require("hall.setting.SettingLayer").new(true)
    if enterRoomLayer then
        enterRoomLayer:addTo(self)
    end
end

function HallMainLayer:onClickBtnShop(sender, event)
    if PURE_JAVA_HALL or Shangcheng == true then
        require("hall.shop.ShopLayer"):showShop()
    end
end


-- function HallMainLayer:FamilyJoinClub()
--     local data = {
--         playerId = USER_INFO["uid"] ,
--     }
--     ReqMgr:request(EVENTNAME.GET_MSG_FOR_PLAYER_GROUP, data, handler(self , self.getMsgForPlayerJoinGroup))
-- end


function HallMainLayer:getMsgForPlayerJoinGroup( event)
    if tolua and tolua.isnull and tolua.isnull(self) then return end
    local netData = event and event.netData or {}
	local returnCode = tonumber(netData.returnCode)
	local data = netData.data
end

function HallMainLayer:FamilyHelpTip()
    -- local typ = 5
    -- local data = {
    --     playerId = USER_INFO["uid"] ,
    --     status = typ ,
    -- }

    local data = {
        playerId = USER_INFO["uid"] ,
    }
    ReqMgr:request(EVENTNAME.GET_MSG_FOR_PLAYER_GROUP, data, handler(self , self.getMsgForPlayerGroup))
end

function HallMainLayer:getMsgForPlayerGroup( event)
    if tolua and tolua.isnull and tolua.isnull(self) then return end
    local netData = event and event.netData or {}
	local returnCode = tonumber(netData.returnCode)
	local data = netData.data

    local function ProcessData(item)
        if type(item) ~= "table" then return end
        local commtip_data = {}
        commtip_data.type = 2
        commtip_data.title = "亲友圈"
        commtip_data.content = "你愿意进入" .. tostring(item.nickName or "") .. "的亲友圈么"

        local function Sure(id)
            if tolua and tolua.isnull and tolua.isnull(self) then return end
            ReqMgr:request(EVENTNAME.UPDATE_APPLY_FOR_STATUS, {
                XYUid = USER_INFO["uid"],
                msgId = id,
                status = 6,
            }, handler(self, self.UPDATE_APPLY_FOR_STATUS))
        end
        local function Cancel(id)
            if tolua and tolua.isnull and tolua.isnull(self) then return end
            ReqMgr:request(EVENTNAME.UPDATE_APPLY_FOR_STATUS, {
                XYUid = USER_INFO["uid"],
                msgId = id,
                status = 7,
            }, handler(self, self.UPDATE_APPLY_FOR_STATUS))
        end

        commtip_data.callBackSure = CocosUtil:Bind(Sure, item.id)
        commtip_data.callBackCancel = CocosUtil:Bind(Cancel, item.id)
        require("hall.tips.CommonTips"):showTips(commtip_data)
    end

    if returnCode == 0 and type(data) == "table" and #data > 0 then
        ProcessData(data[#data])
    end
end

function HallMainLayer:UPDATE_APPLY_FOR_STATUS( event)
    if tolua and tolua.isnull and tolua.isnull(self) then return end
    local netData = event and event.netData or {}
    if tonumber(netData.returnCode) == 0 then
        -- viewMgr:showTip({text = "操作成功"})
    end
end


--公告
function HallMainLayer:onClickBtnGongGao(sender, event)
    self.announcement = require("hall.announcement.announcement").new()
    if self.announcement then
        self.announcement:setName("announcement")
        self.announcement:addTo(self)
    end 
end

function HallMainLayer:onClickBtnRenZheng(sender, event)
end

function HallMainLayer:onClickBtnHongBao(sender, event)
end

function HallMainLayer:onClickBtnYaoQing(sender, event)
end

--function HallMainLayer:onClickBtnJLBLM(sender, event)
--end
--
--function HallMainLayer:onClickBtnKuaiSu(sender, event)
--end

function HallMainLayer:onClickBtnAddGlod(sender, event)
    if PURE_JAVA_HALL or Shangcheng == true then
        require("hall.shop.ShopLayer"):showShop()
    end
end

function HallMainLayer:initBtnSelect(id)
    for k,btn_select in pairs(self.btn_selects or {}) do
        btn_select:setTouchEnabled(true)
        -- btn_select:setColor(cc.c3b(255,255,255))
        btn_select.is_select:setVisible(false)
    end
    if id and self.btn_selects[id] then
        local btn_select = self.btn_selects[id]
        btn_select:setTouchEnabled(false)
        -- btn_select:setColor(cc.c3b(000,000,000))
        btn_select.is_select:setVisible(true)

        cc.UserDefault:getInstance():setStringForKey("clubCode", id)
        self._curData =  btn_select.data
        local curitem = btn_select:getParent()
        local cury = curitem:getPositionY()
        local maxY = 0
        local item
        for i,node in ipairs(self.ScrollView:getChildren()) do
            local y = node:getPositionY()
            if y > maxY then
                item = node
                maxY = y
            end
        end
        curitem:setPositionY(maxY)
        item:setPositionY(cury)
        self.ScrollView:jumpToTop()
    end
end

function HallMainLayer:getCurData()
   return self._curData or nil
end

function HallMainLayer:onClickBtnSelect(event)
    if event.name == "ended" then
        local target = event.target
        self:initBtnSelect(target.data.key)
    end
end

function HallMainLayer:onExit()
    if STATUS_GAME then
        if self.familyCreateLayer then
            self.familyCreateLayer:removeFromParent()
            self.familyCreateLayer = nil
        end
    end
    ReqMgr:delHandle(self._reqKey or "HallMainLayer", EVENTNAME)
    self.familyMainlayer = nil
    if g_hallMainLayer == self then
        g_hallMainLayer = nil
    end
end

function HallMainLayer:loadClub()
    if (self.page or 0) == 0 then
        require("hall.HallSkin").clubCount(self, nil)
    end
    local params = {}
    params["playerId"] = USER_INFO['uid']
    
    ReqMgr:request(EVENTNAME.SELECT_PLAYER_GROUP, params, handler(self, self.select_player_group), nil, nil, false)
    self._curData = nil
     --cct.createHttRq({
     --    url = HttpAddr .. "/selectPlayerGroup",
     --    date = params,
     --    type_="POST",
     --    requestMsg = "",
     --    isshowfailTip = false,
     --    callBack = function(data)
     --        if STATUS_GAME then
     --            return
     --        end
     --        local data_netData = json.decode(data["netData"])
     --        dump(data_netData,"0000000sData")
     --        if data_netData.returnCode == "0" then
     --            local sData = data_netData.data
     --
     --            if table.nums(sData) == 0 then
     --                if  self.showLeftBtnClub1 then
     --                    self:showLeftBtnClub1()
     --                end
     --
     --            elseif  table.nums(sData) == 1 then
     --                if  self.showLeftClubOne then
     --                    self:showLeftClubOne(sData)
     --                end
     --
     --            else
     --                if  self.showLeftClubMore then
     --                    self:showLeftClubMore(sData)
     --                end
     --
     --            end
     --            --self:showLeftClubOne(sData)
     --        end
     --    end
     --})

end

function HallMainLayer:select_player_group(event)
    if STATUS_GAME then
        return
    end
    local netData = event.netData
    local returnCode = netData.returnCode
    local data = netData.data
    local error = netData.error

    -- local data_netData = json.decode(data["netData"])
    if tolua.isnull(self) then return end
    if tonumber(returnCode) == 0 and type(data) == "table" then
        self.configData = data
        self.datas = {}
        self.PageView_1:removeAllPages()
        self.page = 0
        self.txt_page:setString("0/0")
        local count = table.nums(data)
        require("hall.HallSkin").clubCount(self,count)
        if count == 0 then
            if self.showLeftBtnClub1 then
                self:showLeftBtnClub1()
            end
        -- elseif  table.nums(data) == 1 then
        --     if self.showLeftClubOne then
        --         self:showLeftClubOne(data)
        --     end
        else
            if self.showLeftClubMore then
                self:showLeftClubMore(data)
            end
        end
    else
        if (self.page or 0) == 0 then
            require("hall.HallSkin").clubCount(self, false)
        end
        viewMgr:showTip({text = error})
    end
end

function HallMainLayer:createRoom()
    local this = self
    if self.clubLimit == 1 then
        FamilyCreateTip.new(self):addTo(self)
    else
        local function callback(returnCode, data, error)
            if returnCode == 0 then
                dump (data, "角色信息----------")
                local clubLimit = data.playerProfile.clubLimit
                if clubLimit == 1 then
                    this.clubLimit = clubLimit
                    FamilyCreateTip.new(self):addTo(self)
                else
                    viewMgr:showTip({text = "您未获取创建联盟权限！"})
                end
            else
                viewMgr:showTip({text = error})
            end
        end
        local data = {userId = USER_INFO["uid"]}
        require("hall.view.clubView.clubSendData"):RequestGetRoleInfo(data, callback)
    end
end

--显示没人的
function HallMainLayer:showLeftBtnClub1()
    do
        self.leftbtnClub1:setVisible(false)
        self.club_one:setVisible(false)
        self.club_more:setVisible(false)
        self.leftbtnClub2:setVisible(true)
        self:bindCreateJoinBtn()
        return
    end

    self.leftbtnClub1:setVisible(true)

    self.bt_create_club:onClick(function (sender,event)
            self:createRoom()
    end,true)

    self.bt_join_club:onClick(function (sender,event)
            self:addNumber()
    end,true)

    self:hideLeftBtnClub2()

end
---显示多个人
function HallMainLayer:showLeftClubMore(sData)
    self.leftbtnClub2:setVisible(true)
    self:bindCreateJoinBtn()
    -- self.club_more:setVisible(true);
    self:hideLeftBtnClub1()
    self:hideClubOne()
    self:initClubMore(sData)
end
function HallMainLayer:initClubOne(sData)
    for key,value in pairs(sData) do
        local data = hmSafeDecode(value) or {}
        dump(data,"self.clubList")
        local partner_top = self.club_one:getChildByName("partner_top")
        if data.roleType == 0 then
            self.club_one:getChildByName("rank_club_2"):setString("盟主")
            partner_top:setVisible(true)
            partner_top:loadTexture("hall/res/hallMain/image/club_create_img.png")
        elseif data.roleType ==2 then
            self.club_one:getChildByName("rank_club_2"):setString("合伙人")
            partner_top:setVisible(true)
        elseif data.roleType ==1 then
            self.club_one:getChildByName("rank_club_2"):setString("管理员")
            partner_top:setVisible(false)
        elseif data.roleType ==3 then
            self.club_one:getChildByName("rank_club_2"):setString("普通人员")
            partner_top:setVisible(false)
        end
        if data.isManager == 1 then
            self.club_one:getChildByName("rank_club_2"):setString("管理员")
            partner_top:setVisible(false)
            partner_top:loadTexture("hall/res/hallMain/image/icon_3.png")
        end
        data.key = key
        self.club_one:getChildByName("name_club"):setString(require("hall.GameCommon"):formatNick(data.groupName,5))
        self.club_one:getChildByName("code_club_2"):setString(data.clubCode)
        local playerCount = hallFamilyPlayerNum or data.playerCount
        self.club_one:getChildByName("count_club_2"):setString(playerCount)
        local userHead = self.club_one:getChildByName("img_club_one")
        require("hall.GameCommon"):getUserHead(data.owerUrl, "", "", userHead, 85 , false, "", true)
        local function onTouchButton(sender,eventType)
            if sender then
                if eventType == ccui.TouchEventType.ended then
                    self.familyMainlayer = FamilyMainLayer.new(data , self):addTo(self)
                    USER_INFO["family_data"] = data
                    FamilyData:SetFamilyId(key)
                end
            end
        end
        self.club_one:getChildByName("bt_goto_club"):addTouchEventListener(onTouchButton)
        self._curData = data
        return
    end

end
function HallMainLayer:initClubMore(sData)
    local clubCode = cc.UserDefault:getInstance():getStringForKey("clubCode")
    for key, value in pairs(sData) do
        local data = hmSafeDecode(value) or {}
        self.page  = self.page + 1
        if clubCode == key then
            local item = self.item:clone():show()
            self.PageView_1:addPage(item)
            self:setItem( key, data, item )
        end
    end

    for key, value in pairs(sData) do
        local data = hmSafeDecode(value) or {}
        if clubCode ~= key then
            local item = self.item:clone():show()
            self.PageView_1:addPage(item)
            self:setItem( key, data, item )
        end
    end

    local getCurrentPageIndex = 1
    self.txt_page:setString(getCurrentPageIndex.."/"..self.page)
    do
        return
    end
    self.ScrollView = self.club_more:getChildByName("ScrollView"):removeAllChildren()
    self.ScrollView:setScrollBarEnabled(false)

    self.btn_selects = {}
    local clubCode = cc.UserDefault:getInstance():getStringForKey("clubCode")
    local is = false

    local size_1 = self.club_item:getContentSize()
    local size_2 = self.ScrollView:getContentSize()
    local height = 0
    for key,value in pairs(sData) do
        if clubCode == key then is = true end
        height = height + size_1.height
    end
    if height < size_2.height then
        height = size_2.height
    end
    if is == false then clubCode = "" end
    local idx = 0
   
    self.ScrollView:setInnerContainerSize(cc.size(size_2.width, height))

    for key,value in pairs(sData) do
        local data = hmSafeDecode(value) or {}
        data["key"]= key
        local item = self.club_item:clone()
        item:setVisible(true)
        GameUtils.setNodeNameBindObj(item)
        item:getChildByName("club_name"):setString(require("hall.GameCommon"):formatNick(data.groupName,5))
        item:getChildByName("club_code_2"):setString(data.clubCode)
        item:getChildByName("partner_top_more"):setVisible(false)
        local playerCount = hallFamilyPlayerNum or data.playerCount
        item:getChildByName("count_club"):setString("联盟人数:"..playerCount)
        if data.roleType == 0 then
            item:getChildByName("partner_top_more"):setVisible(true)
            item:getChildByName("partner_top_more"):loadTexture("hall/res/hallMain/image/club_create_img.png")
        elseif data.roleType ==2 then
            item:getChildByName("partner_top_more"):loadTexture("hall/res/hallMain/image/partner_top.png")
            item:getChildByName("partner_top_more"):setVisible(true)
        elseif data.roleType ==1 then

            item:getChildByName("partner_top_more"):setVisible(false)
        elseif data.roleType ==3 then
            item:getChildByName("partner_top_more"):setVisible(false)
        end
        --优先显示盟主
        if data.isManager == 1 and data.roleType ~= 0 then
            item:getChildByName("partner_top_more"):loadTexture("hall/res/hallMain/image/icon_3.png")
            item:getChildByName("partner_top_more"):setVisible(true)
        end
        require("hall.GameCommon"):getUserHead(data.owerUrl, "", "", item:getChildByName("img_club_more"), 96 , false, "", true)
        local function onTouchButton(sender,eventType)
            if sender then
                if eventType == ccui.TouchEventType.ended then

                        self.familyMainlayer = FamilyMainLayer.new(data, self):addTo(self)
                    USER_INFO["family_data"] = data
                    FamilyData:SetFamilyId(data.key)
                end
            end
        end
        item:addTouchEventListener(onTouchButton)

        self.ScrollView:addChild(item)
        local initY = height - size_1.height
        local y = initY - idx  * size_1.height
        idx = idx + 1
        item:setPosition(cc.p(0, y))

        item.btn_select.data = data
        item.btn_select:onClick(handler(self, self.onClickBtnSelect))
        self.btn_selects[key] = item.btn_select
        -- dump(cc.UserDefault:getInstance():getStringForKey("clubCode"))
        if not clubCode or clubCode == "" or clubCode == nil then
            clubCode = key
        end
    end

    self:initBtnSelect(clubCode)
end

function HallMainLayer:bindCreateJoinBtn()
    self.bt_create_club:onClick(function (sender,event)
            self:createRoom()
    end,false)

    self.bt_join_club:onClick(function (sender,event)
            self:addNumber()
    end,false)
end

---显示单个人的
function HallMainLayer:showLeftClubOne(data)
    self.leftbtnClub2:setVisible(true)
    self.club_one:setVisible(false);
    
    self:bindCreateJoinBtn()
    self:hideLeftBtnClub1()
    self:hideClubMore()
    self:initClubOne(data)
end
function HallMainLayer:hideLeftBtnClub2()
    self.leftbtnClub2:setVisible(false)
end
function HallMainLayer:hideLeftBtnClub1()
    self.leftbtnClub1:setVisible(false)
end
function HallMainLayer:hideClubMore()
    self.club_more:setVisible(false)
end
function HallMainLayer:hideClubOne()
    self.club_one:setVisible(false)
end

function HallMainLayer:InvitePlayer(callData)
    print(callData,"======InvitePlayer======")
    local number = callData.number
    if not number then
        viewMgr:showTip({text = "操作失败！"})
        return
    end
    local data = {
        playerId = USER_INFO.uid,
        inviteCode = number,
    }
    ReqMgr:request(EVENTNAME.APPLY_FOR_JOIN_PLAYER_GROUP, data, handler(self , self.APPLY_FOR_JOIN_PLAYER_GROUP))
end

function HallMainLayer:APPLY_FOR_JOIN_PLAYER_GROUP(event)
    if tolua and tolua.isnull and tolua.isnull(self) then return end
    local netData = event and event.netData or {}
    local data = netData.data
    local error = netData.error
    if tonumber(netData.returnCode) == 0 then
        self:loadClub()
        local tip = (type(data) == "string" and data ~= "") and data or "加入联盟成功！"
        viewMgr:showTip({text = tip})
    else
        viewMgr:showTip({text = error or "申请加入联盟失败"})
    end
end

function HallMainLayer:addNumber()
    local dialog = addNumber.new(handler(self, self.InvitePlayer), {
        tip = "请输入联盟邀请码",
        placeholder = "请输入联盟邀请码",
        empty_error = "请输入联盟邀请码"
    })
    self:addChild(dialog)
end

function HallMainLayer:onChangeBg()
    local str = cc.UserDefault:getInstance():getIntegerForKey("GameBgType" .. USER_INFO["level"],1)
    -- self.bg:loadTexture("hall/res/hallMain/image/bg_"..str..".png")
end

--function HallMainLayer:onClickBtnPhone()
--    phoneBind.new():addTo(self)
--end
return HallMainLayer
--[[
* author:   zwm
* date:     2019-03-21
* describe: 进入游戏界面
* explain:  如果要继承 ViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照hallMainLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]
local NewViewBaseLayer = require("hall.NewViewBaseLayer")
local FamilyMember = class("FamilyMember", NewViewBaseLayer)
local addNumber = require("hall.familyCircle.addNumber")
local FamilyData = require("hall.familyCircle.FamilyData")
local CocosUtil = require("hall.util.CocosUtil")
local CommonTips = require("hall.tips.CommonTips")
local FamilyUntils = require("hall.familyCircle.FamilyUntils")
local initX = 0;
local initY = 396
local EVENTNAME = {
    -- SELECT_GROUP_PLAYER = "/selectGroupPlayerBydayingjia",
	SELECT_GROUP_PLAYER = "/selectGroupPlayerBydayingjia__FamilyMember",
    
	INVITE_FOR_JOIN_PLAYER_GROUP = "/inviteForJoinPlayerGroup",
}
function FamilyMember:initEvent()
    self._reqKey = "FamilyMember_" .. tostring(self)
    ReqMgr:addHandle(self._reqKey, EVENTNAME)
    self.r_page:onClick(handler(self, self.btn_r_page))
	self.l_page:onClick(handler(self, self.btn_l_page))
	self.search:onClick(handler(self, self.btn_search))
end

function FamilyMember:onExit()
    ReqMgr:delHandle(self._reqKey or "FamilyMember", EVENTNAME)
    if FamilyMember.super and FamilyMember.super.onExit then
        FamilyMember.super.onExit(self)
    end
end

function FamilyMember:ctor(family_id , owerId, parent, roleType)
	--add by zzy 
	self.parent = parent
	self.roleType = tonumber(roleType) or (parent and tonumber(parent.roleType)) or 3
	self.isManager = (parent and parent.data and tonumber(parent.data.isManager) == 1) or false

    --部分适配修复
	SCREEN_WIDTH = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize().width
    SCREEN_HEIGHT = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize().height

 	local csbPath = "hall/res/FriendScircle/PartnerMember/PartnerMember.csb"
    FamilyMember.super.ctor(self, csbPath)
    self.curPage = 1
	self.page_num = 30
	self.tatolPage = 1
    self:initEvent()
    self:enableMask(true)
    self.AllMumberList = {}
	self.AllList = {}
	self.AllListNodes = {}
	self.ListCacheNodes = {}
    --self:createTableView()
	self.family_id = family_id
    self.owerId = owerId
    self:createCacheNodes(15)
	self:InitGame()
    self.ScrollView:removeAllChildren()
    self.ScrollView:setScrollBarEnabled(false)
	--部分适配修复
    -- self:setContentSizeByNode(self.ScrollView)
    -- self:setContentSizeByNode(self.image_di)
    -- self.member_item:hide()
    self.member_item:setVisible(false)
	self.member_head = self.member_item:getChildByName("head")
	self:initMemberToolbar()
	
end

function FamilyMember:btn_search()
	local addNumber = addNumber.new(handler(self, self.setUserId), {allowEmpty = true, tip = "请输入查询ID(留空显示全部)"})
    :addTo(SCENENOW.scene)
end

function FamilyMember:setUserId(callData)
	if tolua and tolua.isnull and tolua.isnull(self) then
		return
	end
	local number = (type(callData) == "table" and callData.number) or ""
	self.txt_search_uid:setString(tostring(number))
end

--add by zzy 2019-7-10
function FamilyMember:setContentSizeByNode( _node )
	local size = _node:getContentSize()
	local precent = SCREEN_WIDTH/1280
	_node:setContentSize(cc.size(size.width * precent, size.height))
end


function FamilyMember:InitGame(page, searchUid)
	page = page or self.curPage
	self.searchUid = searchUid
    local data = { 
        groupId = self.family_id, 
        pageSize = self.page_num, 
        currentPage = page, 
        XYUid = USER_INFO.uid,
        searchUid = searchUid,
    }
    ReqMgr:request(EVENTNAME.SELECT_GROUP_PLAYER, data, handler(self, self.RefushMemberList), {page = page},nil,false)
end
function FamilyMember:tableCellAtIndex(view, idx)
    dump(idx,"tableCellAtIndex")
    local cell = view:dequeueCell()
    local item = nil
    if nil == cell then
        cell = cc.TableViewCell:new()
        local userBar = self:createUser(self.AllMumberList[idx+1], idx + 1)
        cell:addChild(userBar)
    else
        local node = cell:getChildByName("ly"):getChildByName("playerNode")
        self:initCellInfo(node,self.AllMumberList[idx+1], idx + 1)
    end
    return cell
end

function FamilyMember:initCellInfo(_node,userItem,index)
    local name = require("hall.GameCommon"):formatNick(userItem.nickName or " ")
    --local name = string.sub(userItem.nickName , 1 , 12) .. "..."
    _node:getChildByName("text_name"):setString(name)
    _node:getChildByName("text_uid"):setString(userItem.userId)
    local headImg = _node:getChildByName("head")
    headImg:removeAllChildren()
    require("hall.GameCommon"):getUserHead(userItem.photoUrl or "", "", "", headImg, headImg:getWidth() , false, "", true)
end

--test
function FamilyMember:createUser(userItem, index)
    local ly = ccui.Layout:create()
    ly:setContentSize(cc.size(1060, 91.00))
    --local item = self.member_item:clone()
    local node = self.member_item:clone()
    node:setVisible(true)
    node:setName("playerNode")
    self:initCellInfo(node,userItem, index)
    ly:addChild(node)
    ly:setName("ly")
    return ly
end

--test
function FamilyMember:createTableView()
    self.userList = cc.TableView:create(cc.size(1199.42, 488.00))
    self.userList:setDirection(cc.SCROLLVIEW_DIRECTION_VERTICAL)
    self.userList:setVerticalFillOrder(cc.TABLEVIEW_FILL_TOPDOWN)
    self.userList:setAnchorPoint(cc.p(0, 0))
    self.userList:setPosition(cc.p(60.29,77))
    self.userList:setDelegate()
    self.root:addChild( self.userList,99999999999)
    self.userList:registerScriptHandler(handler(self, self.tableCellAtIndex), cc.TABLECELL_SIZE_AT_INDEX)
    self.userList:registerScriptHandler(handler(self, self.tableCellTouched), cc.TABLECELL_TOUCHED)
    self.userList:registerScriptHandler(self.cellSizeForTable, cc.TABLECELL_SIZE_FOR_INDEX)
    self.userList:registerScriptHandler(handler(self, self.numberOfCellsInTableView), cc.NUMBER_OF_CELLS_IN_TABLEVIEW)
    self.userList:reloadData()
end

function FamilyMember:tableCellTouched(view, cell)

end
function FamilyMember:updateNode(userItem,node,index,size, height)
    -- dump(userItem,"---userItem")
    if not next(userItem) then
        return
    end
    local uid = tonumber(userItem.userId)
    local photoUrl = userItem.photoUrl or ""
    print("Head:" .. tostring(index) .. "__" .. tostring(photoUrl) .. "uid:" .. tostring(uid))

    local name = require("hall.GameCommon"):formatNick(userItem.nickName or " ")
    node:getChildByName("text_name"):setString(name)
    node:getChildByName("text_uid"):setString(uid or "")
    local  y = math.ceil(index / 6)
    local size = node:getContentSize()
    local indexY = height - (size.height+9) * y
    if y > 1 then
        index = index % 6
        if index == 0 then
            index = 6
        end 
    end
    local x = (index-1) * (size.width+10)
    node:setPosition(cc.p(x + 60, indexY + 67))
    local headImg = node:getChildByName("head")
    headImg.userId = uid
    headImg:removeAllChildren()
    require("hall.GameCommon"):getUserHead(photoUrl, "", "", headImg, headImg:getWidth() , false, "", true)
    headImg.data = userItem
    node.data = userItem
    node.userId = uid
    node:onClick(handler(self, self.showDelectTip))
    local path = ""
    local icon = node:getChildByName("icon"):hide()
    local rType = tonumber(userItem.roleType)
    if rType == 0 then
        path = "hall/res/FriendScircle/PartnerMember/icon_1.png"
    elseif tonumber(userItem.isManager) == 1 then
        path = "hall/res/FriendScircle/PartnerMember/icon_3.png"
    elseif rType == 2 then
        path = "hall/res/FriendScircle/PartnerMember/icon_2.png"
    end
    if path ~= "" then
        icon:loadTexture(path)
        icon:show()
    end
end

function FamilyMember:showDelectTip( event )
    local target = event.target
    local userId = target.userId
    local myUid = tonumber(USER_INFO and USER_INFO.uid)
    local ownerUid = tonumber(self.owerId or (self.parent and self.parent.owerId))
    local isOwner = (ownerUid ~= nil and ownerUid == myUid) or self.roleType == 0
    local isMgr = self.roleType == 1 or self.isManager == true
    local targetIsOwner = ownerUid ~= nil and tonumber(userId) == ownerUid
    local targetIsMgr = type(target.data) == "table" and tonumber(target.data.isManager) == 1
    if tonumber(userId) ~= myUid and (isOwner or (isMgr and not targetIsOwner and not targetIsMgr)) then
        local MenberInfoView = require("hall.familyCircle.MenberInfoView")
        MenberInfoView.new(self.parent, self, target.data, self.family_id, userId, isOwner and 0 or self.roleType):addTo(self.parent)
    else
        CommonTips:showTips(FamilyUntils:SetCommTipLabel("没有权限对该成员做操作！！！"))
    end
end

function FamilyMember:RefushMemberList(event)
    if tolua and tolua.isnull and tolua.isnull(self) then
        return
    end
    local netData = event and event.netData or {}
    local param = event and event.param or {}
    local returnCode = tonumber(netData.returnCode)
    local data = netData.data
    if returnCode ~= 0 or type(data) ~= "table" then
        viewMgr:showTip({text = netData.error})
        return
    end
    local players = type(data.list) == "table" and data.list or {}
    self.AllList = players
    local filtered = FamilyMember.filterByRole(players, self._roleFilter or "all")
    self:reloadData(filtered)

    local totalCount = tonumber(data.listCount) or tonumber(data.count) or #players
    self._serverTotalCount = totalCount
    self.tatolPage = math.max(1, math.ceil(totalCount / self.page_num))
    self.curPage = tonumber(param.page) or 1
    self.r_text:setString(self.curPage .. "/" .. self.tatolPage)
    self:refreshMemberToolbar()
end

function FamilyMember:createCacheNodes(num)
    for i = 1, num do
        local node = self.member_item:clone()
        self.root:addChild(node)
        node:setVisible(false)
        table.insert(self.ListCacheNodes, node)
    end
end

function FamilyMember:getCacheNode()
    if #self.ListCacheNodes < 1 then
        self:createCacheNodes(15)
    end
    return table.remove(self.ListCacheNodes)
end

function FamilyMember:recycleCacheNode(rNode)
    rNode:setVisible(false)
    table.insert(self.ListCacheNodes,rNode)
end

function FamilyMember:reloadData(players)
    for index, value in ipairs(self.AllListNodes) do
        value:setVisible(false)
        table.insert(self.ListCacheNodes,value)
    end
    -- for index, value in ipairs(self.AllListNodes) do
    --     value:removeSelf()
    -- end
    self.AllListNodes = {}
    local size = table.nums(players)

    for k,datav in ipairs(players) do
        local node = self:getCacheNode()
        -- local node = self.member_item:clone()
        table.insert(self.AllListNodes, node)
        GameUtils.setNodeNameBindObj(node)
        node.makes:setString("")
        node:show()
        -- self:addChild(node)
        self:updateNode(datav, node, k, size, 500)
    end
end

function FamilyMember:numberOfCellsInTableView()

    return #self.AllMumberList or 0
end

function FamilyMember.cellSizeForTable()
    return 187.00, 91
end

function FamilyMember:onClickBtnAdd()
    local addNumber = addNumber.new(handler(self, self.InvitePlayer))
    :addTo(SCENENOW.scene)
end
--add by zzy 
function FamilyMember:onClickBtnSure()
	local str = self.txt_search_uid:getString()
	local searchUid = tonumber(str)
	self.curPage = 1
	self:InitGame(1, searchUid)
end

function FamilyMember:onClickBtnReturn()
    self:removeSelf()
end 

function FamilyMember:btn_r_page()
	local page = self.curPage + 1
	if page <= 0 or page > self.tatolPage or self.curPage == page then
		return
	end
	self:InitGame(page, self.searchUid)
end

function FamilyMember:btn_l_page()
	local page = self.curPage - 1
	if page <= 0 or page > self.tatolPage or self.curPage == page then
		return
	end
	self:InitGame(page, self.searchUid)
end

function FamilyMember:InvitePlayer(callData)
    if tolua and tolua.isnull and tolua.isnull(self) then
        return
    end
    local number = type(callData) == "table" and callData.number or nil
    if not number then
        viewMgr:showTip({text = "操作失败！"})
        return
    end
    local data = {
        playerId1 = USER_INFO.uid,
        playerId2 = number,
        groupId = self.family_id,
        bonus = 0
    }
    ReqMgr:request(EVENTNAME.INVITE_FOR_JOIN_PLAYER_GROUP, data, handler(self , self.INVITE_FOR_JOIN_PLAYER_GROUP))
end

function FamilyMember:INVITE_FOR_JOIN_PLAYER_GROUP(event)
    if tolua and tolua.isnull and tolua.isnull(self) then
        return
    end
    local netData = event and event.netData or {}
    if tonumber(netData.returnCode) == 0 then
        self:InitGame()
        if g_hallMainLayer and not (tolua and tolua.isnull and tolua.isnull(g_hallMainLayer)) then
            g_hallMainLayer:loadClub()
        end
        viewMgr:showTip({text = "操作成功！"})
    else
        viewMgr:showTip({text = netData.error})
    end
end


-- ==================== Wave 44 UX Upgrade #1: 成员统计、角色一键筛选、快速重置搜索与节流刷新 ====================
local FM_REFRESH_COOLDOWN = 3

local function fmIsAlive(node)
    return node ~= nil and not (tolua and tolua.isnull and tolua.isnull(node))
end

local function fmResolvePalette()
    local okT, theme = pcall(require, "hall.Theme")
    if okT and type(theme) == "table" and theme.brass and theme.ink then
        return {
            barBg     = cc.c3b(20, 38, 34),
            chipIdle  = cc.c3b(32, 52, 48),
            chipOn    = theme.brass,
            btnBg     = cc.c3b(42, 74, 66),
            btnText   = theme.paper or cc.c3b(245, 240, 228),
            activeTxt = theme.ink or cc.c3b(20, 24, 22),
            mutedTxt  = theme.lightMuted or cc.c3b(205, 215, 208),
            font      = theme.font or "Arial",
        }
    end
    return {
        barBg     = cc.c3b(24, 42, 38),
        chipIdle  = cc.c3b(36, 58, 54),
        chipOn    = cc.c3b(218, 174, 92),
        btnBg     = cc.c3b(46, 78, 70),
        btnText   = cc.c3b(245, 240, 228),
        activeTxt = cc.c3b(24, 28, 26),
        mutedTxt  = cc.c3b(210, 220, 214),
        font      = "Arial",
    }
end

function FamilyMember.classifyRole(userItem)
    if type(userItem) ~= "table" then return "normal" end
    local rType = tonumber(userItem.roleType)
    if rType == 0 then return "owner" end
    if tonumber(userItem.isManager) == 1 or rType == 1 then return "manager" end
    if rType == 2 then return "partner" end
    return "normal"
end

function FamilyMember.computeRoleStats(players)
    local stats = { total = 0, owner = 0, manager = 0, partner = 0, normal = 0 }
    if type(players) ~= "table" then return stats end
    for _, item in ipairs(players) do
        if type(item) == "table" then
            stats.total = stats.total + 1
            local k = FamilyMember.classifyRole(item)
            stats[k] = (stats[k] or 0) + 1
        end
    end
    return stats
end

function FamilyMember.filterByRole(players, roleKey)
    local out = {}
    if type(players) ~= "table" then return out end
    if not roleKey or roleKey == "all" then
        for _, item in ipairs(players) do
            table.insert(out, item)
        end
        return out
    end
    for _, item in ipairs(players) do
        local k = FamilyMember.classifyRole(item)
        if roleKey == "admin" and (k == "owner" or k == "manager") then
            table.insert(out, item)
        elseif roleKey == "partner" and k == "partner" then
            table.insert(out, item)
        elseif roleKey == "normal" and k == "normal" then
            table.insert(out, item)
        end
    end
    return out
end

local function fmMakePillButton(parent, name, title, x, y, w, h, bgColor, textColor, fontName, fontSize, onTap)
    if not (ccui and ccui.Layout and ccui.Layout.create and ccui.Button and ccui.Button.create) then
        return nil, nil
    end
    local existing = parent.getChildByName and parent:getChildByName(name)
    if existing then existing:removeFromParent() end
    local bgTypeSolid = (ccui.LayoutBackGroundColorType and ccui.LayoutBackGroundColorType.solid) or 1
    local touchEnded = (ccui.TouchEventType and ccui.TouchEventType.ended) or 2

    local box = ccui.Layout:create()
    box:setName(name)
    box:setAnchorPoint(cc.p(0, 0.5))
    box:setContentSize(cc.size(w, h))
    box:setPosition(cc.p(x, y))
    if box.setBackGroundColorType then box:setBackGroundColorType(bgTypeSolid) end
    if box.setBackGroundColor then box:setBackGroundColor(bgColor) end
    if box.setBackGroundColorOpacity then box:setBackGroundColorOpacity(230) end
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
    parent:addChild(box, 10)
    return box, btn
end

function FamilyMember:initMemberToolbar()
    if not fmIsAlive(self.root) then return end
    local pal = fmResolvePalette()
    self._roleFilter = self._roleFilter or "all"
    self._lastRefreshAt = self._lastRefreshAt or 0
    self._fmPalette = pal

    -- 顶部搜索区右侧双快捷按钮 (AABB 经 FlatBuffers CSB 严格校核 0 重叠)
    self._btnResetBox, self._btnResetSearch = fmMakePillButton(
        self.root, "btnResetSearch", "显示全部", 944.0, 607.0, 132, 42,
        pal.btnBg, pal.btnText, pal.font, 20, function() self:onClickResetSearch() end
    )
    self._btnRefreshBox, self._btnRefreshMembers = fmMakePillButton(
        self.root, "btnRefreshMembers", "刷新列表", 1092.0, 607.0, 132, 42,
        pal.btnBg, pal.btnText, pal.font, 20, function() self:onClickRefreshMembers() end
    )

    -- 底部左侧汇总胶囊 (AABB: [40..396, 27..59], 距第 5 行卡片净空 >= 8px)
    if ccui and ccui.Layout and ccui.Layout.create and ccui.Text and ccui.Text.create then
        local bgTypeSolid = (ccui.LayoutBackGroundColorType and ccui.LayoutBackGroundColorType.solid) or 1
        local oldSum = self.root.getChildByName and self.root:getChildByName("panelMemberSummary")
        if oldSum then oldSum:removeFromParent() end
        local sumPanel = ccui.Layout:create()
        sumPanel:setName("panelMemberSummary")
        sumPanel:setAnchorPoint(cc.p(0, 0.5))
        sumPanel:setContentSize(cc.size(356, 32))
        sumPanel:setPosition(cc.p(40.0, 43.0))
        if sumPanel.setBackGroundColorType then sumPanel:setBackGroundColorType(bgTypeSolid) end
        if sumPanel.setBackGroundColor then sumPanel:setBackGroundColor(pal.barBg) end
        if sumPanel.setBackGroundColorOpacity then sumPanel:setBackGroundColorOpacity(220) end
        local lbl = ccui.Text:create("正在加载成员列表…", pal.font, 17)
        lbl:setName("lblMemberSummary")
        lbl:setAnchorPoint(cc.p(0, 0.5))
        lbl:setPosition(cc.p(12, 16))
        if lbl.setTextColor then lbl:setTextColor(cc.c4b(pal.btnText.r, pal.btnText.g, pal.btnText.b, 255)) end
        sumPanel:addChild(lbl)
        self.root:addChild(sumPanel, 10)
        self._panelMemberSummary = sumPanel
        self._lblMemberSummary = lbl

        -- 空态提示（仅筛选/查询结果为空时显示，绝不遮挡成员卡片）
        local oldEmpty = self.root.getChildByName and self.root:getChildByName("lblMemberEmpty")
        if oldEmpty then oldEmpty:removeFromParent() end
        local emptyLbl = ccui.Text:create("当前条件下暂无成员", pal.font, 24)
        emptyLbl:setName("lblMemberEmpty")
        emptyLbl:setAnchorPoint(cc.p(0.5, 0.5))
        emptyLbl:setPosition(cc.p(640.0, 315.0))
        if emptyLbl.setTextColor then emptyLbl:setTextColor(cc.c4b(pal.mutedTxt.r, pal.mutedTxt.g, pal.mutedTxt.b, 255)) end
        emptyLbl:setVisible(false)
        self.root:addChild(emptyLbl, 10)
        self._lblMemberEmpty = emptyLbl
    end

    -- 底部 4 个角色一键筛选胶囊 (AABB: x=412..902, y=27..59, 距分页 l_page 净空 139.4px)
    local chipDefs = {
        { key = "all",     name = "btnFilterAll",     title = "全部",     x = 412.0, w = 100 },
        { key = "admin",   name = "btnFilterAdmin",   title = "管理层",   x = 522.0, w = 116 },
        { key = "partner", name = "btnFilterPartner", title = "合伙人",   x = 648.0, w = 116 },
        { key = "normal",  name = "btnFilterNormal",  title = "普通成员", x = 774.0, w = 128 },
    }
    self._filterChips = {}
    for _, def in ipairs(chipDefs) do
        local box, btn = fmMakePillButton(
            self.root, def.name, def.title, def.x, 43.0, def.w, 32,
            pal.chipIdle, pal.btnText, pal.font, 17, function() self:setRoleFilter(def.key) end
        )
        self._filterChips[def.key] = { box = box, btn = btn, title = def.title }
    end
    self:refreshMemberToolbar()
end

function FamilyMember:refreshMemberToolbar()
    local pal = self._fmPalette or fmResolvePalette()
    local raw = type(self.AllList) == "table" and self.AllList or {}
    local stats = FamilyMember.computeRoleStats(raw)
    local filterKey = self._roleFilter or "all"
    local filtered = FamilyMember.filterByRole(raw, filterKey)
    local totalDisp = tonumber(self._serverTotalCount) or stats.total

    local labels = { all = "全部", admin = "管理层", partner = "合伙人", normal = "普通成员" }
    if fmIsAlive(self._lblMemberSummary) then
        if filterKey == "all" then
            self._lblMemberSummary:setString(string.format(
                "共 %d 人 · 盟主%d 管理%d 合伙人%d",
                totalDisp, stats.owner, stats.manager, stats.partner
            ))
        else
            self._lblMemberSummary:setString(string.format(
                "筛选 %d/%d 人 · %s",
                #filtered, stats.total, labels[filterKey] or filterKey
            ))
        end
    end

    if type(self._filterChips) == "table" then
        for k, chip in pairs(self._filterChips) do
            local active = (k == filterKey)
            if fmIsAlive(chip.box) and chip.box.setBackGroundColor then
                chip.box:setBackGroundColor(active and pal.chipOn or pal.chipIdle)
            end
            if fmIsAlive(chip.btn) and chip.btn.setTitleColor then
                chip.btn:setTitleColor(active and pal.activeTxt or pal.btnText)
            end
        end
    end

    if fmIsAlive(self._lblMemberEmpty) then
        if #filtered == 0 then
            local msg = (self.searchUid ~= nil and tostring(self.searchUid) ~= "")
                and ("未找到玩家 ID：" .. tostring(self.searchUid))
                or (filterKey == "all" and "当前联盟暂无成员" or ("本页暂无" .. (labels[filterKey] or "") .. "成员"))
            self._lblMemberEmpty:setString(msg)
            self._lblMemberEmpty:setVisible(true)
        else
            self._lblMemberEmpty:setVisible(false)
        end
    end
end

function FamilyMember:setRoleFilter(roleKey)
    local valid = { all = true, admin = true, partner = true, normal = true }
    self._roleFilter = valid[roleKey] and roleKey or "all"
    local filtered = FamilyMember.filterByRole(self.AllList or {}, self._roleFilter)
    self:reloadData(filtered)
    self:refreshMemberToolbar()
    return filtered
end

function FamilyMember:onClickResetSearch()
    if fmIsAlive(self.txt_search_uid) and self.txt_search_uid.setString then
        self.txt_search_uid:setString("请输入玩家ID")
    end
    self._roleFilter = "all"
    self.searchUid = nil
    self.curPage = 1
    self:InitGame(1, nil)
    self:refreshMemberToolbar()
end

function FamilyMember:onClickRefreshMembers()
    local now = os.time()
    local last = tonumber(self._lastRefreshAt) or 0
    if now - last < FM_REFRESH_COOLDOWN then
        if viewMgr and viewMgr.showTip then
            viewMgr:showTip({ text = "刷新过于频繁，请稍后再试" })
        end
        return false
    end
    self._lastRefreshAt = now
    self:InitGame(self.curPage or 1, self.searchUid)
    return true
end

return FamilyMember
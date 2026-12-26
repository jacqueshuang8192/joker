--[[
* author:   zwm
* date:     2019-03-21
* describe: 进入游戏界面
* explain:  如果要继承 NewViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照hallMainLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]
local NewViewBaseLayer = require("hall.NewViewBaseLayer")
local IntegralManagement = class("IntegralManagement", NewViewBaseLayer)
local UDScoreRecord = require("hall.familyCircle.UDScoreRecord")
local CocosUtil = require("hall.util.CocosUtil")
local AddNumber = require("hall.familyCircle.addNumber")
--积分管理

local EVENTNAME = {
	CLUCOINSHANDLE = "/cluCoinsHandle",
	SELECT_GROUP_PLAYER_BY_DAYINGJIA = "/selectGroupPlayerBydayingjia",
	INVITE_FOR_JOIN_PLAYER_GROUP = "/inviteForJoinPlayerGroup",
	CLEAN_CLUB_PLAYER_STORE_POINT = "/cleanClubPlayerStorePoint",
}

-- ==================== Wave 46 UX Upgrade #1: 文件顶部声明全部局部常量与纯函数（杜绝前向引用） ====================
local IM_REFRESH_COOLDOWN = 3

local function imIsAlive(node)
	return node ~= nil and not (tolua and tolua.isnull and tolua.isnull(node))
end

local function imPalette()
	local okT, theme = pcall(require, "hall.Theme")
	if okT and type(theme) == "table" and theme.brass and theme.ink then
		return {
			barBg     = cc.c3b(20, 38, 34),
			chipIdle  = cc.c3b(32, 54, 48),
			chipOn    = theme.brass,
			warnOn    = cc.c3b(198, 66, 52),
			btnBg     = cc.c3b(44, 76, 68),
			textMain  = theme.paper or cc.c3b(245, 240, 228),
			textDark  = theme.ink or cc.c3b(22, 26, 24),
			mutedTxt  = theme.lightMuted or cc.c3b(205, 215, 208),
			font      = theme.font or "Arial",
		}
	end
	return {
		barBg     = cc.c3b(24, 42, 38),
		chipIdle  = cc.c3b(36, 58, 54),
		chipOn    = cc.c3b(218, 174, 92),
		warnOn    = cc.c3b(198, 66, 52),
		btnBg     = cc.c3b(46, 78, 70),
		textMain  = cc.c3b(245, 240, 228),
		textDark  = cc.c3b(22, 26, 24),
		mutedTxt  = cc.c3b(210, 220, 214),
		font      = "Arial",
	}
end

local function imFmtNum(v)
	local n = tonumber(v) or 0
	if math.abs(n - math.floor(n + 0.5)) < 1e-6 then
		return tostring(math.floor(n + 0.5))
	end
	return string.format("%.2f", n)
end

local function imMakePillBtn(parent, name, label, x, y, w, h, bgColor, txtColor, fontName, fontSize, onTap)
	local box = ccui.Layout:create()
	box:setName(name .. "_box")
	box:setContentSize(cc.size(w, h))
	box:setAnchorPoint(cc.p(0, 0.5))
	box:setPosition(x, y)
	if box.setBackGroundColorType then
		box:setBackGroundColorType(ccui.LayoutBackGroundColorType and ccui.LayoutBackGroundColorType.solid or 1)
		box:setBackGroundColor(bgColor)
		box:setBackGroundColorOpacity(235)
	end
	parent:addChild(box, 10)

	local btn = ccui.Button:create()
	btn:setName(name)
	if btn.setScale9Enabled then btn:setScale9Enabled(true) end
	if btn.ignoreContentAdaptWithSize then btn:ignoreContentAdaptWithSize(false) end
	btn:setContentSize(cc.size(w, h))
	btn:setAnchorPoint(cc.p(0.5, 0.5))
	btn:setPosition(w * 0.5, h * 0.5)
	btn:setTitleText(label)
	btn:setTitleFontName(fontName or "Arial")
	btn:setTitleFontSize(fontSize or 17)
	btn:setTitleColor(txtColor)
	btn:setTouchEnabled(true)
	if btn.addTouchEventListener then
		btn:addTouchEventListener(function(_, ev)
			if ev == (ccui.TouchEventType and ccui.TouchEventType.ended or 2) then
				if onTap then onTap() end
			end
		end)
	elseif btn.addClickEventListener then
		btn:addClickEventListener(function() if onTap then onTap() end end)
	end
	box:addChild(btn, 1)
	return box, btn
end

function IntegralManagement.isLowScoreMember(item)
	return type(item) == "table" and ((tonumber(item.pointCount) or 0) <= 0)
end

function IntegralManagement.computePageStats(list)
	local out = { count = 0, totalPoint = 0, totalVault = 0, lowCount = 0 }
	if type(list) ~= "table" then return out end
	for _, row in ipairs(list) do
		if type(row) == "table" then
			out.count = out.count + 1
			out.totalPoint = out.totalPoint + (tonumber(row.pointCount) or 0) / 100
			out.totalVault = out.totalVault + (tonumber(row.repositoryPoint) or 0) / 100
			if IntegralManagement.isLowScoreMember(row) then
				out.lowCount = out.lowCount + 1
			end
		end
	end
	return out
end

function IntegralManagement.transformMemberList(list, sortMode, lowOnly)
	local out = {}
	if type(list) ~= "table" then return out end
	for idx, row in ipairs(list) do
		if type(row) == "table" then
			if (not lowOnly) or IntegralManagement.isLowScoreMember(row) then
				out[#out + 1] = { row = row, origIdx = idx }
			end
		end
	end
	if sortMode == "score" then
		table.sort(out, function(a, b)
			local pa = tonumber(a.row.pointCount) or 0
			local pb = tonumber(b.row.pointCount) or 0
			if pa ~= pb then return pa > pb end
			local ua = tonumber(a.row.userId) or 0
			local ub = tonumber(b.row.userId) or 0
			if ua ~= ub then return ua < ub end
			return a.origIdx < b.origIdx
		end)
	elseif sortMode == "vault" then
		table.sort(out, function(a, b)
			local va = tonumber(a.row.repositoryPoint) or 0
			local vb = tonumber(b.row.repositoryPoint) or 0
			if va ~= vb then return va > vb end
			local ua = tonumber(a.row.userId) or 0
			local ub = tonumber(b.row.userId) or 0
			if ua ~= ub then return ua < ub end
			return a.origIdx < b.origIdx
		end)
	end
	local res = {}
	for i, wrap in ipairs(out) do
		res[i] = wrap.row
	end
	return res
end

function IntegralManagement:initEvent()
	self._reqKey = "IntegralManagement_" .. tostring(self)
	ReqMgr:addHandle(self._reqKey, EVENTNAME)
end

function IntegralManagement:onExit()
	self.submitting = false
	ReqMgr:delHandle(self._reqKey or "IntegralManagement", EVENTNAME)
	if IntegralManagement.super and IntegralManagement.super.onExit then
		IntegralManagement.super.onExit(self)
	end
end

function IntegralManagement:ctor(family_id, parent, owerId, ishehuoren, searchUid, roleType)
	--add by zzy 
	self.parent = parent
	self.owerId = owerId or (parent and parent.owerId)
	self.ishehuoren = ishehuoren
	self.searchUid = searchUid
	self.roleType = tonumber(roleType) or (parent and tonumber(parent.roleType)) or 3
	self.isManager = (parent and parent.data and tonumber(parent.data.isManager) == 1) or false
	self._sortMode = "default"
	self._lowOnly = false
	self._lastRefreshAt = 0

	--部分适配修复
	SCREEN_WIDTH = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize().width
	SCREEN_HEIGHT = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize().height
	self.AllList = {}
	self:initEvent()
	local csbPath = "hall/res/FriendScircle/IntegralManagement.csb"
	IntegralManagement.super.ctor(self, csbPath)
	self:enableMask(true)
	self.curPage = 1
	self.page_num = 6
	self.tatolPage = 1
    self.r_page:onClick(handler(self, self.btn_r_page))
	self.l_page:onClick(handler(self, self.btn_l_page))
	self.btnAddMember:onClick(handler(self, self.onClickBtnAdd), true)
	self.r_page:setLocalZOrder(996)
	self.l_page:setLocalZOrder(996)
	self.item:hide()

	self.AllMumberList = {}
	self:initIntegralToolbar()
	self:createTableView()
	self.family_id = family_id
	self:InitGame(self.curPage , self.searchUid)
	self.search:onClick(handler(self, self.btn_search))

	self.ttf_state:setString('头像(点击看流水)')
end

function IntegralManagement:initIntegralToolbar()
	if not imIsAlive(self.root) or not (ccui and ccui.Layout and ccui.Text and ccui.Button) then
		return
	end
	local pal = imPalette()
	self._imPalette = pal

	-- 1. 顶部左侧本页 KPI 摘要胶囊 (48, 668, 482x34) -> [48..530, 651..685]
	local bar = ccui.Layout:create()
	bar:setName("panelIntegralSummary")
	bar:setContentSize(cc.size(482, 34))
	bar:setAnchorPoint(cc.p(0, 0.5))
	bar:setPosition(48.0, 668.0)
	if bar.setBackGroundColorType then
		bar:setBackGroundColorType(ccui.LayoutBackGroundColorType and ccui.LayoutBackGroundColorType.solid or 1)
		bar:setBackGroundColor(pal.barBg)
		bar:setBackGroundColorOpacity(228)
	end
	self.root:addChild(bar, 10)
	self._panelIntegralSummary = bar

	local lblSum = ccui.Text:create("正在加载成员积分…", pal.font, 17)
	lblSum:setName("lblIntegralSummary")
	lblSum:setAnchorPoint(cc.p(0, 0.5))
	lblSum:setPosition(12, 17)
	lblSum:setColor(pal.textMain)
	bar:addChild(lblSum, 1)
	self._lblImSummary = lblSum

	-- 2. 顶部右侧排序与低分筛选芯片（严格与 Text_1 / btnReturn 保持 >= 24px 间距）
	self._imSortChips = {}
	local chipDefs = {
		{ key = "default", name = "btnImSortDefault", label = "默认",    x = 734.0, w = 74 },
		{ key = "score",   name = "btnImSortScore",   label = "积分↓",   x = 818.0, w = 96 },
		{ key = "vault",   name = "btnImSortVault",   label = "保险柜↓", x = 924.0, w = 110 },
	}
	for _, cfg in ipairs(chipDefs) do
		local box, btn = imMakePillBtn(
			self.root, cfg.name, cfg.label, cfg.x, 668.0, cfg.w, 34,
			pal.chipIdle, pal.textMain, pal.font, 17,
			function() self:setSortMode(cfg.key) end
		)
		self._imSortChips[cfg.key] = { box = box, btn = btn }
	end

	self._btnImFilterLowBox, self._btnImFilterLow = imMakePillBtn(
		self.root, "btnImFilterLow", "仅低分", 1044.0, 668.0, 132, 34,
		pal.chipIdle, pal.textMain, pal.font, 17,
		function() self:toggleLowOnly() end
	)

	-- 3. 操作行空隙 A/B：显示全部 (226, 609, 96x42) & 刷新列表 (940, 609, 104x42)
	self._btnImResetBox, self._btnImResetSearch = imMakePillBtn(
		self.root, "btnImResetSearch", "显示全部", 226.0, 609.0, 96, 42,
		pal.btnBg, pal.textMain, pal.font, 18,
		function() self:onClickResetSearch() end
	)
	self._btnImRefreshBox, self._btnImRefresh = imMakePillBtn(
		self.root, "btnImRefresh", "刷新列表", 940.0, 609.0, 104, 42,
		pal.btnBg, pal.textMain, pal.font, 18,
		function() self:onClickRefreshMembers() end
	)

	-- 4. 底部左侧角色与筛选提示 (54, 48, 706x28)
	local lblHint = ccui.Text:create("提示：点击头像查看上下分流水，使用顶部按钮快速按积分/保险柜排序或筛选零分成员", pal.font, 17)
	lblHint:setName("lblImHint")
	lblHint:setAnchorPoint(cc.p(0, 0.5))
	lblHint:setPosition(54.0, 48.0)
	lblHint:setColor(pal.mutedTxt)
	self.root:addChild(lblHint, 10)
	self._lblImHint = lblHint

	-- 5. 列表中心空状态提示 (644.7, 300.0)
	local lblEmpty = ccui.Text:create("", pal.font, 22)
	lblEmpty:setName("lblImEmpty")
	lblEmpty:setAnchorPoint(cc.p(0.5, 0.5))
	lblEmpty:setPosition(644.7, 300.0)
	lblEmpty:setColor(pal.mutedTxt)
	if lblEmpty.setTouchEnabled then lblEmpty:setTouchEnabled(false) end
	lblEmpty:setVisible(false)
	self.root:addChild(lblEmpty, 12)
	self._lblImEmpty = lblEmpty

	self:refreshIntegralToolbar()
end

function IntegralManagement:renderMemberItems(displayList)
	displayList = type(displayList) == "table" and displayList or {}
	if imIsAlive(self.ListView) then
		self.ListView:removeAllItems()
		for idx, row in ipairs(displayList) do
			local item = self.item:clone():show()
			self.ListView:pushBackCustomItem(item)
			self:initCellInfo(item, row, idx)
		end
	end
	if imIsAlive(self._lblImEmpty) then
		if #displayList == 0 then
			local msg = self._lowOnly and "本页暂无零分/负分成员"
				or (self.searchUid ~= nil and ("未找到成员 ID：" .. tostring(self.searchUid)) or "当前暂无俱乐部成员记录")
			self._lblImEmpty:setString(msg)
			self._lblImEmpty:setVisible(true)
		else
			self._lblImEmpty:setVisible(false)
		end
	end
end

function IntegralManagement:refreshIntegralToolbar()
	local pal = self._imPalette or imPalette()
	local raw = type(self.AllMumberList) == "table" and self.AllMumberList or {}
	local st = IntegralManagement.computePageStats(raw)

	if imIsAlive(self._lblImSummary) then
		self._lblImSummary:setString(string.format(
			"本页 %d 人 · 积分 %s · 保险柜 %s · 零分 %d",
			st.count, imFmtNum(st.totalPoint), imFmtNum(st.totalVault), st.lowCount
		))
	end

	if type(self._imSortChips) == "table" then
		local curSort = self._sortMode or "default"
		for k, chip in pairs(self._imSortChips) do
			local active = (k == curSort)
			if imIsAlive(chip.box) and chip.box.setBackGroundColor then
				chip.box:setBackGroundColor(active and pal.chipOn or pal.chipIdle)
			end
			if imIsAlive(chip.btn) and chip.btn.setTitleColor then
				chip.btn:setTitleColor(active and pal.textDark or pal.textMain)
			end
		end
	end

	if imIsAlive(self._btnImFilterLowBox) and self._btnImFilterLowBox.setBackGroundColor then
		self._btnImFilterLowBox:setBackGroundColor(self._lowOnly and pal.warnOn or pal.chipIdle)
	end
	if imIsAlive(self._btnImFilterLow) and self._btnImFilterLow.setTitleText then
		self._btnImFilterLow:setTitleText(st.lowCount > 0 and ("仅低分(" .. tostring(st.lowCount) .. ")") or "仅低分")
	end

	if imIsAlive(self._lblImHint) then
		local roleHint = (tonumber(self.roleType) == 0) and "盟主可点击保险柜积分清分" or "点击头像查看成员上下分流水"
		local filterHint = self.searchUid ~= nil and (" · 正在筛选 ID " .. tostring(self.searchUid)) or ""
		self._lblImHint:setString("提示：" .. roleHint .. filterHint)
	end
end

function IntegralManagement:setSortMode(mode)
	local valid = { default = true, score = true, vault = true }
	self._sortMode = valid[mode] and mode or "default"
	local shown = IntegralManagement.transformMemberList(self.AllMumberList or {}, self._sortMode, self._lowOnly == true)
	self:renderMemberItems(shown)
	self:refreshIntegralToolbar()
	return shown
end

function IntegralManagement:toggleLowOnly()
	self._lowOnly = not (self._lowOnly == true)
	local shown = IntegralManagement.transformMemberList(self.AllMumberList or {}, self._sortMode or "default", self._lowOnly)
	self:renderMemberItems(shown)
	self:refreshIntegralToolbar()
	return self._lowOnly, shown
end

function IntegralManagement:onClickResetSearch()
	if imIsAlive(self.txt_search_uid) and self.txt_search_uid.setString then
		self.txt_search_uid:setString("")
	end
	self.searchUid = nil
	self._sortMode = "default"
	self._lowOnly = false
	self.curPage = 1
	self:InitGame(1, nil)
	return true
end

function IntegralManagement:onClickRefreshMembers()
	local now = os.time()
	local last = tonumber(self._lastRefreshAt) or 0
	if now - last < IM_REFRESH_COOLDOWN then
		if viewMgr and viewMgr.showTip then
			viewMgr:showTip({ text = "刷新过于频繁，请稍后再试" })
		end
		return false
	end
	self._lastRefreshAt = now
	self:InitGame(self.curPage or 1, self.searchUid)
	return true
end

function IntegralManagement:btn_search()
	local addNumber = AddNumber.new(handler(self, self.setUserId), {allowEmpty = true, tip = "请输入查询ID(留空显示全部)"})
    :addTo(SCENENOW.scene)
end

function IntegralManagement:setUserId(callData)
	if not imIsAlive(self) then return end
	local number = (type(callData) == "table" and callData.number) or ""
	if imIsAlive(self.txt_search_uid) then
		self.txt_search_uid:setString(tostring(number))
	end
end

--add by zzy 2019-7-10
function IntegralManagement:setContentSizeByNode( _node )
	if _node then
		_node:setPositionX(SCREEN_WIDTH/2)
	end
end

function IntegralManagement:InitGame(page, searchUid)
	page = page or 1
    local data = { 
        groupId = self.family_id, 
        pageSize = self.page_num, 
        currentPage = page, 
        XYUid = USER_INFO.uid,
        searchUid = searchUid,
	}
	self.searchUid = searchUid
    ReqMgr:request(EVENTNAME.SELECT_GROUP_PLAYER_BY_DAYINGJIA, data, handler(self, self.RefushMemberList), {page = page})
end

function IntegralManagement:RefushMemberList(event)
	if not imIsAlive(self) then
		return
	end
	local netData = event and event.netData or {}
    local param = event and event.param or {}
    local returnCode = tonumber(netData.returnCode)
    local data = netData.data
	local error = netData.error
	if returnCode == 0 and type(data) == "table" then
		self.AllMumberList = {}
		for _, v in ipairs(data.list or {}) do
			if type(v) == "table" and v.userId ~= nil then
				v.changciCount = tonumber(v.changciCount) or 0
				v.photoUrl = v.photoUrl or ""
				v.nickName = v.nickName or ("玩家" .. tostring(v.userId))
				v.pointCount = tonumber(v.pointCount) or 0
				v.repositoryPoint = tonumber(v.repositoryPoint) or 0
				table.insert(self.AllMumberList, v)
			end
		end
		self.AllList = self.AllMumberList
		self.roleType = tonumber(data.myRoleType) or self.roleType or 3
		self.tatolPage = math.max(1, math.ceil((tonumber(data.count) or #self.AllList) / self.page_num))
		self.curPage = param.page or 1
		if imIsAlive(self.r_text) then
			self.r_text:setString(self.curPage.."/"..self.tatolPage)
		end

		local shown = IntegralManagement.transformMemberList(self.AllMumberList, self._sortMode or "default", self._lowOnly == true)
		self:renderMemberItems(shown)
		self:refreshIntegralToolbar()

		if imIsAlive(self.ttf_gamenumber) then
			if self.roleType == 0 then
				self.ttf_gamenumber:setString('保险柜积分(点击清除)')
			else
				self.ttf_gamenumber:setString('保险柜积分')
			end
		end
	else
		self.AllMumberList = {}
		self.AllList = {}
		self:renderMemberItems({})
		self:refreshIntegralToolbar()
		viewMgr:showTip({text = error or "加载成员积分列表失败"})
	end
end

function IntegralManagement:onClickLogInfo(event )
    local target = event.target
	local playerId = target.playerId
	UDScoreRecord.new(self.family_id, playerId):addTo(SCENENOW.scene)
end

function IntegralManagement:createTableView()
end

function IntegralManagement:tableCellAtIndex(view, idx)
end

function IntegralManagement:initCellInfo(tempRoot,data,index)
	local name = require("hall.GameCommon"):formatNick(data.nickName or " ")
	tempRoot:getChildByName("Id"):setString(data.userId)
	tempRoot:getChildByName("txt_name"):setString(name)
	local falg = tonumber(self.owerId) == tonumber(data.userId)
	tempRoot:getChildByName("sign"):setVisible(falg)
	local ptCount = tonumber(data.pointCount) or 0
	tempRoot:getChildByName("total_score"):setString(ptCount / 100)
	if tonumber(data.userId) == tonumber(USER_INFO["uid"]) and imIsAlive(self.parent) and self.parent.updateUserScore then
		self.parent:updateUserScore(ptCount)
	end
	tempRoot:getChildByName("game_numbers"):setString((tonumber(data.repositoryPoint) or 0) / 100)

	local canAdjust = tonumber(USER_INFO["uid"]) == tonumber(self.owerId)
		or self.ishehuoren == true
		or self.roleType == 0
		or self.roleType == 1
		or self.roleType == 2
		or self.isManager == true
	tempRoot:getChildByName("btn_increasean"):setVisible(canAdjust)
	tempRoot:getChildByName("btn_reduce"):setVisible(canAdjust)
	tempRoot:getChildByName("btn_increasean"):onClick(CocosUtil:Bind(self.OnClickIncrease , self , data.userId))
	tempRoot:getChildByName("btn_reduce"):onClick(CocosUtil:Bind(self.OnClickReduce , self , data.userId))
	if self.roleType == 0 then
		tempRoot:getChildByName("game_numbers"):onClick(CocosUtil:Bind(self.OnClickCleanRepository , self , data.userId))
	end
	local headImg = tempRoot:getChildByName("headImg")
	require("hall.GameCommon"):getUserHead(data.photoUrl, "", "", headImg, 70 , false, "", true)
	headImg.playerId = data.userId
	headImg:onClick(handler(self, self.onClickLogInfo))
end

function IntegralManagement:OnClickIncrease(userId)
	local tip = ""
    local AddNumber = AddNumber.new(handler(self, self.addNumberCallback), {type = 1, tip = tip, userId = userId})
    :addTo(SCENENOW.scene)
end

function IntegralManagement:OnClickReduce(userId)
	local tip = ""
    local AddNumber = AddNumber.new(handler(self, self.addNumberCallback), {type = 0, tip = tip, userId = userId})
    :addTo(SCENENOW.scene)
end

function IntegralManagement:OnClickCleanRepository(userId)
	local tip = "清除保险柜积分"
    local AddNumber = AddNumber.new(handler(self, self.cleanRepository), {type = 0, tip = tip, userId = userId})
    :addTo(SCENENOW.scene)
end

function IntegralManagement:addNumberCallback(data)
	if self.submitting then return end
	local rawNum = tonumber(data and data.number) or 0
    local profitOwnerPoint = math.floor(rawNum * 100 + 0.5)
    if rawNum <= 0 or profitOwnerPoint <= 0 or profitOwnerPoint > 2147483647 then
        viewMgr:showTip({text = "请输入有效的积分数量"})
        return
    end
	local intType = tonumber(data.type) or 0
	local operatorId = tonumber(USER_INFO and USER_INFO["uid"]) or tonumber(self.owerId) or 0
	local signStr = crypto.md5(string.format("addCoins%d_%d&%dtype%d%d", tonumber(self.family_id) or 0, operatorId, tonumber(data.userId) or 0, intType, profitOwnerPoint), false)
	local reqData =
	{
		groupId = self.family_id,
		ownerId = operatorId,
		playerId = data.userId,
		type = intType,
		coins = profitOwnerPoint,
		sign = signStr
	}
    self.submitting = true
    ReqMgr:request(EVENTNAME.CLUCOINSHANDLE, reqData, handler(self, self.cluCoinsHandle))
end

function IntegralManagement:cleanRepository(data)
	if self.submitting then return end
	local rawNum = tonumber(data and data.number) or 0
    local profitOwnerPoint = math.floor(rawNum * 100 + 0.5)
    if rawNum <= 0 or profitOwnerPoint <= 0 or profitOwnerPoint > 2147483647 then
        viewMgr:showTip({text = "请输入有效的清分数量"})
        return
    end

	local reqData =
	{
		groupId = self.family_id,
		opeCleanUid = data.userId,
		opeCount = profitOwnerPoint
	}
    self.submitting = true
    ReqMgr:request(EVENTNAME.CLEAN_CLUB_PLAYER_STORE_POINT, reqData, handler(self, self.cluCoinsHandle))
end

function IntegralManagement:cluCoinsHandle(event)
	self.submitting = false
	if tolua and tolua.isnull and tolua.isnull(self) then
		return
	end
	local netData = event and event.netData or {}
    if netData.uncertain then
        return
    end
    local returnCode = tonumber(netData.returnCode)
	local error = netData.error
	if returnCode == 0 then
		viewMgr:showTip({text = "修改成功"})
		if self.parent and not (tolua and tolua.isnull and tolua.isnull(self.parent)) and self.parent.RequestCludScore then
			self.parent:RequestCludScore()
		end
		self:InitGame(self.curPage, self.searchUid)
	else
        viewMgr:showTip({text = error or "操作失败"})
	end
end

function IntegralManagement:createUser(userItem, index)
	local ly = ccui.Layout:create()
	ly:setContentSize(cc.size(1187.38, 82))
	local node = self.item:clone():show()
	node:setName("playerNode")
	node:setPosition(0,0)
	self:initCellInfo(node,userItem, index)
	ly:addChild(node)
	ly:setName("ly")
	ly:setLocalZOrder(-996)
	return ly
end

function IntegralManagement:tableCellTouched(view, cell)
end

function IntegralManagement:cellSizeForTable()
	local size = self.item:getContentSize()
	return size.width, size.height
end

function IntegralManagement:numberOfCellsInTableView()
	return self.AllMumberList and #self.AllMumberList or 0
end

function IntegralManagement:onClickBtnRecord()
	UDScoreRecord.new(self.family_id):addTo(SCENENOW.scene)
end

--add by zzy 
function IntegralManagement:onClickBtnSure()
	local str = imIsAlive(self.txt_search_uid) and self.txt_search_uid:getString() or ""
	local searchUid = tonumber(str)
	self:InitGame(1, searchUid)
end

function IntegralManagement:onClickBtnReturn()
	self:removeSelf()
end

function IntegralManagement:btn_r_page()
	local cur = tonumber(self.curPage) or 1
	local total = tonumber(self.tatolPage) or 1
	local page = cur + 1
	if page <= 0 or page > total or cur == page then
		return
	end
	self:InitGame(page, self.searchUid)
end

function IntegralManagement:btn_l_page()
	local cur = tonumber(self.curPage) or 1
	local total = tonumber(self.tatolPage) or 1
	local page = cur - 1
	if page <= 0 or page > total or cur == page then
		return
	end
	self:InitGame(page, self.searchUid)
end

function IntegralManagement:onClickBtnAdd()
    local addNumber = AddNumber.new(handler(self, self.InvitePlayer))
    :addTo(SCENENOW.scene)
end

function IntegralManagement:InvitePlayer(callData)
    if not imIsAlive(self) then
        return
    end
    if self.submitting then
        viewMgr:showTip({text = "操作处理中，请稍候"})
        return
    end
    local number = type(callData) == "table" and callData.number or nil
    if not number then
        viewMgr:showTip({text = "操作失败！"})
        return
    end
    self.submitting = true
    local data = {
        playerId1 = USER_INFO.uid,
        playerId2 = number,
        groupId = self.family_id,
        bonus = 0
    }
    ReqMgr:request(EVENTNAME.INVITE_FOR_JOIN_PLAYER_GROUP, data, handler(self , self.INVITE_FOR_JOIN_PLAYER_GROUP))
end

function IntegralManagement:INVITE_FOR_JOIN_PLAYER_GROUP(event)
    self.submitting = false
    if not imIsAlive(self) then
        return
    end
    local netData = event and event.netData or {}
    local error = netData.error
    if tonumber(netData.returnCode) == 0 then
		self:InitGame(self.curPage , self.searchUid)
        if g_hallMainLayer and imIsAlive(g_hallMainLayer) then
            g_hallMainLayer:loadClub()
        end
        viewMgr:showTip({text = "操作成功！"})
    else
        viewMgr:showTip({text = error or "操作失败"})
    end
end

return IntegralManagement

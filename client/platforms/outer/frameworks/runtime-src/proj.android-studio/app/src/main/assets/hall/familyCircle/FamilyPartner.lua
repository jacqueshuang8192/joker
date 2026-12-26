--[[
* author:   zwm
* date:     2019-03-21
* describe: 进入游戏界面
* explain:  如果要继承 NewViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照hallMainLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]
local NewViewBaseLayer = require("hall.NewViewBaseLayer")
local FamilyPartner = class("FamilyPartner", NewViewBaseLayer)
local FamilyData = require("hall.familyCircle.FamilyData")
local FamilyUntils = require("hall.familyCircle.FamilyUntils")
local CommonTips = require("hall.tips.CommonTips")
local CocosUtil = require("hall.util.CocosUtil")
local addNumber = require("hall.familyCircle.addNumber")
local SubordinateMembers = require("hall.familyCircle.SubordinateMembers")
local UDScoreRecord = require("hall.familyCircle.UDScoreRecord")


function FamilyPartner:ctor(parents,roleType,family_id,userId,owerId)
 	local csbPath = "hall/res/FriendScircle/PartnerManagement/PartnerManagement.csb"
	FamilyPartner.super.ctor(self, csbPath)
	GameUtils.setNodeNameBindObj(self._csbNode)
	self:enableMask(true)
	self.parents = parents
	self.roleType = roleType
	self.family_id = family_id
	self.userId = userId
	self.owerId = owerId
 	self.seleType = 3
 	self.allPartnerList = {}
 	self.playerCanLQJF = 0
	self.AllHeHuoRenList = {}

	self.curPage = 1
	self.page_num = 5
	self.tatolPage = 1
	self.item:hide()
	self.btns:hide()
    self:initEvent()
	self:initPartnerToolbar()
	self:InitGame()
	if tonumber(userId) ~= tonumber(USER_INFO and USER_INFO["uid"]) then
		self.btnGamePlayer:setVisible(false)
		self.btnAdd:setVisible(false)
	end

	if isHideYjf then
		self.ttf_management_0_1:hide()
	end
end

function FamilyPartner:initEvent()
	local time = tostring(os.now()) .. "_" .. tostring(self)
	self._reqKey = "FamilyPartner_" .. tostring(self)
	self.EVENTNAME = {
		SELECT_HHR_LIST_BY_DAYINGJIA = "/selectHhrListBydayingjia".."__"..time,
		SELECT_MY_SON_CONFIG_DIST = "/selectMySonConfigDist".."__"..time,
		ADDHHR = "/addHhr".."__"..time,
		updateClubThresholdValue = "/updateClubThresholdValue".."__"..time,
	}
    ReqMgr:addHandle(self._reqKey, self.EVENTNAME)
    self.r_page:onClick(handler(self, self.btn_r_page))
	self.l_page:onClick(handler(self, self.btn_l_page))
	self.search:onClick(handler(self, self.btn_search))
	self.btnSure:onClick(handler(self, self.onClickBtnSure))

	self.btns.btn_hhr:onClick(handler(self, self.showNetPartenr), true)
	self.btns.btn_xswj:onClick(handler(self, self.ShowSubordinate), true)
	self.btns.btn_rzxq:onClick(handler(self, self.onClickLogInfo), true)
	self.root:onClick(handler(self, self.onClickRoot))
end

function FamilyPartner:onClickRoot( )
	self.btns:hide()
end

function FamilyPartner:newTextField(node, maxLength, placeholder, func)
    placeholder = placeholder or node:getString()
    maxLength = maxLength or 10
    local params = {
        size = node:getContentSize(),
        fontSize = node:getFontSize(),
        fontColor = node:getTextColor(),
        maxLength = maxLength,
        placeHolder = placeholder,
    }
    node:hide()
    local textField = ccs.textField(params)
    textField:setContentSize(node:getContentSize())
    node:getParent():addChild(textField)
    textField:setAnchorPoint(node:getAnchorPoint())
    textField:setPosition(node:getPosition())
    textField:setTextColor(node:getTextColor())
    textField:setText(node:getString())
    textField:setTouchSize(node:getContentSize())
    textField:setTouchAreaEnabled(true)
    textField:addEventListener(function(sender,event)
        if event == ccui.TextFiledEventType.attach_with_ime then
            --光标进入
        elseif event == ccui.TextFiledEventType.detach_with_ime then
            --光标离开 关闭键盘
            local num = tonumber(sender:getString()) or 0
            num = math.floor(num)
            if num < 0 then
                num = 0
            end
            sender:setText(num)
            node:setString(num)
			if func then
				func(num, sender)
			end
        elseif event == ccui.TextFiledEventType.insert_text then
            --输入
            local num = tonumber(sender:getString()) or 0
            num = math.floor(num)
            if num < 0 then
                num = 0
            end
            sender:setText(num)
            node:setString(num)
        elseif event == ccui.TextFiledEventType.delete_backward then
             --删除
             local num = tonumber(sender:getString()) or 0
            num = math.floor(num)
            if num < 0 then
                num = 0
            end
            sender:setText(num)
            node:setString(num)
        end
    end)
end


function FamilyPartner:initCellInfo(tempRoot,userItem)
	dump(userItem)
	local tempPlayName = userItem.nickName or ""
	local tempPlayID = userItem.playerId or ""
	local xiaohaoYesterday = (tonumber(userItem.xiaohaoYesterday) or 0) / 100
	local gongxianYesterday = (tonumber(userItem.gongxianYesterday) or 0) / 100
	local teamPlayCountYesterday = userItem.teamPlayCountYesterday or 0
	local teamPlayCountToday = userItem.teamPlayCountToday or 0
	local playCountToday = userItem.playCountToday or 0
	local playCountYesterday = userItem.playCountYesterday or 0

	local dayingjiaCountYesterday = tonumber(userItem.dayingjiaCountYesterday) or 0
	local xiaohaoToday = (tonumber(userItem.xiaohaoToday) or 0) / 100
	local gongxianToday = (tonumber(userItem.gongxianToday) or 0) / 100
	local sonPool = (tonumber(userItem.sonPool) or 0) / 100
	local sonCount = tonumber(userItem.sonCount) or 0
	userItem.sonCount = sonCount
	-- sonCount = string.format("%0.2f", sonCount)


	local thresholdValue = (tonumber(userItem.thresholdValue) or 0) / 100
	tempRoot.txt_yjf.color = tempRoot.txt_yjf:getTextColor()
	if sonPool - thresholdValue <= 100 then
		tempRoot.txt_yjf:setTextColor(cc.c3b(255,0,0))
	end
	tempRoot.txt_yjf:setString(thresholdValue)
	tempRoot.txt_yjf:onClick(function()
	end)
	local function_name = function(newThreshold, node)
		local val = tonumber(newThreshold) or 0
		userItem.thresholdValue = val * 100
		local data = {
			hehuorenId = userItem.playerId ,
			XYUid = USER_INFO["uid"] ,
			groupId = self.family_id ,
			thresholdValue = val * 100 ,
		}
		ReqMgr:request(self.EVENTNAME.updateClubThresholdValue, data, handler(self , self.updateClubThresholdValue))

		if (tonumber(sonPool) or 0) - val <= 100 then
			node:setTextColor(cc.c3b(255,0,0))
		else
			node:setTextColor(tempRoot.txt_yjf.color)
		end
		self:refreshPartnerToolbar()
	end
	self:newTextField(tempRoot.txt_yjf, 7, nil, function_name)
	if isHideYjf then
		tempRoot.txt_yjf:hide()
		tempRoot.Image_65:hide()
	end

	xiaohaoToday = string.format("%0.2f", xiaohaoToday)--今日积分
	gongxianToday = string.format("%0.2f", gongxianToday)--今日贡献
	xiaohaoYesterday = string.format("%0.2f", xiaohaoYesterday)--昨日积分
	gongxianYesterday = string.format("%0.2f", gongxianYesterday)--昨日贡献
 	tempRoot:getChildByName("partner_id"):setString(tempPlayID)
	tempRoot:getChildByName("fnt_bigwin"):setString(dayingjiaCountYesterday)--昨日大赢家
	tempRoot:getChildByName("fnt_gamenumber"):setString(tostring(playCountYesterday) .. "/" .. tostring(playCountToday))--昨日/今日个人局数

	tempRoot:getChildByName("fnt_zuori_jifen"):setString(teamPlayCountYesterday)--昨日局数
	tempRoot:getChildByName("fnt_jinri_jifen"):setString(teamPlayCountToday)--个人局数

 	-- tempRoot:getChildByName("fnt_zuori_jifen"):setString(xiaohaoYesterday)--昨日积分
 	-- tempRoot:getChildByName("fnt_jinri_jifen"):setString(xiaohaoToday)--今日积分

 	tempRoot:getChildByName("fnt_zuori_gongxian"):setString(gongxianYesterday)--今日积分
	tempRoot:getChildByName("fnt_jinri_gongxian"):setString(gongxianToday)--今日积分
	 
	sonPool = string.format("%0.2f", sonPool)--积分池
	tempRoot:getChildByName("fnt_jfc"):setString("" .. sonPool)--积分池
	tempRoot:getChildByName("fnt_jfc_2"):setString("" .. sonCount)--积分池
	if self.roleType ~= 0 then
		tempRoot:getChildByName("btnDelect"):setVisible(false)
	end
	tempRoot:getChildByName("btnDelect"):onClick(CocosUtil:Bind(self.showDelectTip , self , userItem.playerId))
	
	tempRoot.data = userItem
	
	tempRoot.btn_cz:onClick(handler(self, self.onClickCz), true)
	tempRoot:onClick(handler(self, self.showPartnerInfo))
	tempRoot:setSwallowTouches(false)
 	local headportrait = tempRoot:getChildByName("headportrait")
 	require("hall.GameCommon"):getUserHead(userItem.photo or "", "", "", headportrait, 54.94 , false, "", true)
end

function FamilyPartner:updateClubThresholdValue(event)
	if tolua and tolua.isnull and tolua.isnull(self) then
		return
	end
	local netData = event and event.netData or {}
	if tonumber(netData.returnCode) ~= 0 then
		viewMgr:showTip({text = netData.error or "修改预警分失败"})
	end
end

function FamilyPartner:onClickCz( event )
	local target = event and event.target
	local parentNode = target and target:getParent()
	if not parentNode or type(parentNode.data) ~= "table" then
		return
	end
	self.click_playerId = parentNode.data.playerId
	self.btns:setPosition(event.x, event.y)
	self.btns:setVisible(not self.btns:isVisible())
end


function FamilyPartner:InitGame(page, searchId)
	self.btns:hide()
	page = page or 1
	self.searchId = searchId
    local data = {
		groupId = self.family_id, 
		playerId = self.userId, 
		currentPage = page, 
		pageSize = self.page_num,
		searchId = searchId
	}
    ReqMgr:request(self.EVENTNAME.SELECT_HHR_LIST_BY_DAYINGJIA, data, handler(self, self.SELECT_HHR_LIST_BY_DAYINGJIA), {page = page})
end

function FamilyPartner:SELECT_HHR_LIST_BY_DAYINGJIA(event)
	if tolua and tolua.isnull and tolua.isnull(self) then
		return
	end
	local netData = event and event.netData or {}
    local param = event and event.param or {}
    local returnCode = tonumber(netData.returnCode)
    local data = netData.data
    local error = netData.error
	if returnCode ~= 0 or type(data) ~= "table" then 
		self.AllHeHuoRenList = {}
		self:renderPartnerItems({})
		self:refreshPartnerToolbar()
		viewMgr:showTip({text = error or "该联盟还没有成员"})
		return
	end

	self.allPartnerList = data
	self.AllHeHuoRenList = data.list or {}

	self.tatolPage = math.ceil((tonumber(data.listCount) or #self.AllHeHuoRenList) / self.page_num)
	if self.tatolPage == 0 then
        self.tatolPage = 1
    end
	self.curPage = param.page or 1
	self.r_text:setString(self.curPage.."/"..self.tatolPage)
	self:FlushPartnerList_new(data)

	self.labelXH:setString("团队昨日/今日局数: "..tostring(data.teamPlayCountYesterday or 0).."/"..tostring(data.teamPlayCountToday or 0))
	self.txt_allXH:hide()
	if data.cardCountTeamYesterday ~= nil then
		self.labelYE:setString("昨日/今日消耗钻石: " .. tostring(data.cardCountTeamYesterday) .. "/" .. tostring(data.cardCountTeamToday or 0))
	elseif not (data.clubFreeGameCountToday and data.clubUseCardCountToday) then
		self.labelYE:setString("我的点位: " .. tostring(data.myBonus or 0))
	end
	self:refreshPartnerToolbar()
end


function FamilyPartner:btn_r_page()
	local cur = tonumber(self.curPage) or 1
	local total = tonumber(self.tatolPage) or 1
	local page = cur + 1
	if page <= 0 or page > total or cur == page then
		return
	end
	self:InitGame(page, self.searchId)
end

function FamilyPartner:btn_l_page()
	local cur = tonumber(self.curPage) or 1
	local total = tonumber(self.tatolPage) or 1
	local page = cur - 1
	if page <= 0 or page > total or cur == page then
		return
	end
	self:InitGame(page, self.searchId)
end

function FamilyPartner:initLQNode()
	self.tempNode:setVisible(false)
	self.tempNode:setLocalZOrder(999)
end

function FamilyPartner:onClickBtnLQ()
	self.tempNode:setVisible(true)
end

function FamilyPartner:onClickBtnTempClose()
	self.tempNode:setVisible(false)
end

function FamilyPartner:setHideLingQuNode()
	self.tempNode:setVisible(false)
	self.btnLQ:setVisible(false)
	-- self.labelXH:setVisible(false)
	-- self.txt_allXH:setVisible(false)
	-- self.labelYE:setVisible(false)
	-- self.txt_YE:setVisible(false)
end

function FamilyPartner:onClickBtnSureLQ()
	--发送post请求，领取
	print("=====领取积分=====")
	local strN = tonumber(self.TextField_money:getString()) or 0 
	if strN <= 0 then return end
	if strN > self.playerCanLQJF then return end
	strN = strN * 100
	self:postLQJIFEN(strN)

end

function FamilyPartner:postLQJIFEN(_tixianJiFen)
	if self._submitting then
		viewMgr:showTip({text = "操作处理中，请稍候"})
		return
	end
	self._submitting = true
	local this = self
	local interfaceName = "/heHuoRenTixian"
    local httpType = "POST"
     local data = {
            groupId = self.family_id or (self.parents and self.parents.family_id),
            playerId = USER_INFO.uid,
            tixianCount = _tixianJiFen
     }
    local function callback(returnCode, respData)
        if tolua and tolua.isnull and tolua.isnull(this) then
            return
        end
        this._submitting = false
        if 0 == returnCode then 
            CommonTips:showTips(FamilyUntils:SetCommTipLabel("领取成功"))
            this.tempNode:setVisible(false)
            this:refreshHhrList()
        else
            local errMsg = (type(respData) == "table" and respData.error) or "领取失败"
            CommonTips:showTips(FamilyUntils:SetCommTipLabel(tostring(errMsg)))
        end
    end
    cct.createHttRq({
        url = HttpAddr .. interfaceName,
        date = data,
        type_= httpType,
        onFailure = function()
            if not (tolua and tolua.isnull and tolua.isnull(this)) then this._submitting = false end
        end,
        callBack = function(resp)
            if not (tolua and tolua.isnull and tolua.isnull(this)) then this._submitting = false end
            local responseData = resp and resp.netData
            if responseData then
                local ok, decoded = pcall(json.decode, responseData)
                if ok and type(decoded) == "table" and callback then
                    callback(tonumber(decoded.returnCode), decoded)
                end
            end
        end})
end

function FamilyPartner:getBegainTimeAndEndTime(nDay)
	local str1 = "00:00:00"
	local str2 = "23:59:59"
    local time = string.split(os.date("%Y-%m-%d %H:%M:%S", os.time() - nDay*24*3600), " ")
    -- local begainT = time[1].." "..str1
    -- local endT = time[1].." "..str2
    --changed by zzy 2019-7-20 只需要发当天，不需要加时分秒
    local begainT = time[1]
    local endT = time[1]
    if nDay == 3 then
    	return nil,nil
    end
    return begainT,endT
end

function FamilyPartner:refreshHhrList()
	local t1,t2 = self:getBegainTimeAndEndTime(self.seleType)
	self:InitGame()
end

function FamilyPartner:FlushPartnerList_new(data)
	local tempData = data
	if tempData.clubFreeGameCountToday and tempData.clubUseCardCountToday then
		local tempStr = '今日局数/今日钻石消耗/昨日钻石消耗: ' .. tempData.clubFreeGameCountToday .. '/' .. tempData.clubUseCardCountToday .. '/' .. (tempData.clubUseCardCountYesterday or '0')
		self.labelYE:setString(tempStr)
	end

	if tempData.myAllSonCount then
		local tempStr = '我的玩家数:' .. tempData.myAllSonCount
		self.labelMyWJ:setString(tempStr)
	end

	if tempData.mySonAllPoint ~= nil then
		local tempStr = '我的积分池:' .. string.format("%0.2f", (tonumber(tempData.mySonAllPoint) or 0) / 100)
		self.labelMyJF:setString(tempStr)
	end

	if not next(tempData) then return end
	data = type(data.list) == "table" and data.list or {}
	self.txt_allXH:setString((tempData.sonPlayerCount or 0) .. "/" .. (tempData.sonTempPlayCount or 0))
	local shown = FamilyPartner.transformPartnerList(data, self._sortMode or "default", self._warnOnly == true)
	self:renderPartnerItems(shown)
end

function FamilyPartner:showNetPartenr( event )
	local playerId = self.click_playerId
	local s = FamilyPartner.new(self, self.roleType, self.family_id, playerId, self.owerId)
	s:addTo(SCENENOW.scene)
	return
end

function FamilyPartner:ShowSubordinate(event)
	local target = event.target
	local playerId = self.click_playerId
	SubordinateMembers.new(self, self.family_id, playerId, self.owerId):addTo(SCENENOW.scene)
end

function FamilyPartner:onClickLogInfo( )
	UDScoreRecord.new(self.family_id, self.click_playerId):addTo(SCENENOW.scene)
end

function FamilyPartner:showDelectTip( _userId,isCanDelect )
	local this = self
	local function callFunc()
		this:delectPlayer(_userId)
	end
	local data = {type = 2, title = "提示", content = "确定移除合伙人？", callBackSure = callFunc} 
	
    require("hall.tips.CommonTips"):showTips(data)
end

function FamilyPartner:showPartnerInfo(event)
	local target = event and event.target
	local data = target and target.data
	if type(data) ~= "table" then
		return
	end
	if isShowDianWei then
		local newdata = {}
		newdata.groupId = self.family_id
		newdata.XYUid = USER_INFO.uid
		newdata.searchUid = data.playerId
		self.curPlayerId = data.playerId
		dump("SELECT_MY_SON_CONFIG_DIST几次")
		ReqMgr:request(self.EVENTNAME.SELECT_MY_SON_CONFIG_DIST, newdata, handler(self, self.SELECT_MY_SON_CONFIG_DIST))
	else
		local PartnerInfo = require("hall.familyCircle.PartnerInfo")
		local view = PartnerInfo.new(self.family_id,data,self)
		view:addTo(SCENENOW.scene)
	end
end

function FamilyPartner:SELECT_MY_SON_CONFIG_DIST(event)
	if tolua and tolua.isnull and tolua.isnull(self) then
		return
	end
	local netData = event and event.netData or {}
	if tonumber(netData.returnCode) ~= 0 then
		viewMgr:showTip({text = netData.error or "读取分成失败"})
		return
	end
	local data = type(netData.data) == "table" and netData.data or {}
	local PointSetView = require("hall.familyCircle.PointSetView")
	local newData = {}
	for k,v in pairs(data) do
		if tonumber(k) then
			newData[tonumber(k)] = v
		end
	end
	local view = PointSetView.new(self.family_id, self.curPlayerId, newData)
	view:addTo(SCENENOW.scene)
end


function FamilyPartner:delectPlayer(_userId)
	if self._submitting then
		viewMgr:showTip({text = "操作处理中，请稍候"})
		return
	end
	self._submitting = true
    local this = self
    local interfaceName = "/removeHhr"
    local httpType = "POST"

     local data = {
		playerId = _userId,
		ownerId = USER_INFO.uid,
		groupId = tonumber(self.family_id or (self.parents and self.parents.family_id)),
     }

    cct.createHttRq({
        url = HttpAddr .. interfaceName,
        date = data,
        type_= httpType,
        onFailure = function()
            if not (tolua and tolua.isnull and tolua.isnull(this)) then this._submitting = false end
        end,
        callBack = function(resp)
            if not (tolua and tolua.isnull and tolua.isnull(this)) then this._submitting = false end
            local ok, body = pcall(json.decode, resp and resp.netData)
            if not ok or type(body) ~= "table" then return end
            local returnCode = tonumber(body.returnCode)
            if 0 == returnCode then
				viewMgr:showTip({text = "移除合伙人成功！"})
            	if not (tolua and tolua.isnull and tolua.isnull(this)) then
            	    this:InitGame()
            	end
            else
            	local strError = tostring(body.error or "移除合伙人失败")
            	CommonTips:showTips(FamilyUntils:SetCommTipLabel(strError))
            end
        end})
end

function FamilyPartner:onClickBtnGamePlayer()
	SubordinateMembers.new(self, self.family_id, USER_INFO["uid"]):addTo(SCENENOW.scene)
end

--add by zzy 
function FamilyPartner:onClickBtnSure()
	local str = self.txt_id:getString()
	local strNum = tonumber(str)
	self.curPage = 1
	self.searchId = strNum
	self:InitGame(1, strNum)
end


function FamilyPartner:FlushPartnerListBySeek( data )
	self:FlushPartnerList(data)
end


function FamilyPartner:onClickBtnPartner(...)
	-- body
	-- print ("添加合伙人")
end

function FamilyPartner:onClickBtnSelectDate(...)
	-- print ("选择日期")
end

function FamilyPartner:onClickBtnMember( ... )
	-- body
	-- print ("成员列表")
	local FamilyMemberLayer =  self.parents:getChildByName("FamilyPartner")
	if FamilyMemberLayer then
		FamilyMemberLayer:setVisible(true)
		FamilyMemberLayer:InitGame(self.parents.family_id)
		self:setVisible(false)
	end
	dump("onClickBtnMember0000000000")
end

function FamilyPartner:onClickBtnReturn(...)
    self:removeSelf()
end

function FamilyPartner:onClickBtnAdd(...)

	print ("添加合伙人")
	--self.family_partner = FamilySearchPartner.new(self.parents,self):addTo(SCENENOW.scene)
	local addNumber = addNumber.new(handler(self, self.InvitePlayer))
    :addTo(SCENENOW.scene)
end

function FamilyPartner:onClickBtnProfit(...)
	
    require("hall.familyCircle.FamilyParnterProfit").new(self.family_id, self):addTo(SCENENOW.scene)
end

function FamilyPartner:InvitePlayer(callData)
	if tolua and tolua.isnull and tolua.isnull(self) then
		return
	end
	if self._submitting then
		viewMgr:showTip({text = "操作处理中，请稍候"})
		return
	end
	local number = type(callData) == "table" and callData.number or nil
    if not number then
        viewMgr:showTip({text = "操作失败！"})
        return
    end
    self._submitting = true
    local data = {
        playerId1 = USER_INFO.uid,
        playerId2 = number,
        groupId = self.family_id,
        bonus = 0
    }
    ReqMgr:request(self.EVENTNAME.ADDHHR, data, handler(self , self.ADDHHR))
end

function FamilyPartner:ADDHHR(event)
    self._submitting = false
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
        viewMgr:showTip({text = netData.error or "操作失败"})
    end
end

function FamilyPartner:btn_search()
	local addNumber = addNumber.new(handler(self, self.setUserId), {allowEmpty = true, tip = "请输入查询ID(留空显示全部)"})
    :addTo(SCENENOW.scene)
end

function FamilyPartner:setUserId(callData)
	if tolua and tolua.isnull and tolua.isnull(self) then
		return
	end
	local number = (type(callData) == "table" and callData.number) or ""
	self.txt_id:setString(tostring(number))
end

function FamilyPartner:onExit()
    self._submitting = false
    ReqMgr:delHandle(self._reqKey or "FamilyPartner", self.EVENTNAME)
    if FamilyPartner.super and FamilyPartner.super.onExit then
        FamilyPartner.super.onExit(self)
    end
end


-- ==================== Wave 45 UX Upgrade #2: 合伙人健康汇总、一键排序、低池预警筛选与搜索重置/刷新 ====================
local FP_REFRESH_COOLDOWN = 3

local function fpIsAlive(node)
    return node ~= nil and not (tolua and tolua.isnull and tolua.isnull(node))
end

local function fpPalette()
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

local function fpFmtNum(v)
    local n = tonumber(v) or 0
    if math.abs(n - math.floor(n + 0.5)) < 1e-6 then
        return tostring(math.floor(n + 0.5))
    end
    return (string.format("%.2f", n):gsub("0+$", ""):gsub("%.$", ""))
end

function FamilyPartner.isLowPoolWarning(item)
    if type(item) ~= "table" then return false end
    local pool = (tonumber(item.sonPool) or 0) / 100
    local thresh = (tonumber(item.thresholdValue) or 0) / 100
    return (pool - thresh) <= 100
end

function FamilyPartner.computePageStats(list)
    local st = { count = 0, totalPool = 0, totalTodayContrib = 0, warnCount = 0 }
    if type(list) ~= "table" then return st end
    for _, item in ipairs(list) do
        if type(item) == "table" then
            st.count = st.count + 1
            st.totalPool = st.totalPool + ((tonumber(item.sonPool) or 0) / 100)
            st.totalTodayContrib = st.totalTodayContrib + ((tonumber(item.gongxianToday) or 0) / 100)
            if FamilyPartner.isLowPoolWarning(item) then
                st.warnCount = st.warnCount + 1
            end
        end
    end
    return st
end

function FamilyPartner.transformPartnerList(list, sortMode, warnOnly)
    local out = {}
    if type(list) ~= "table" then return out end
    for _, item in ipairs(list) do
        if type(item) == "table" then
            if not warnOnly or FamilyPartner.isLowPoolWarning(item) then
                table.insert(out, item)
            end
        end
    end
    if sortMode == "pool" then
        table.sort(out, function(a, b)
            return (tonumber(a.sonPool) or 0) > (tonumber(b.sonPool) or 0)
        end)
    elseif sortMode == "contrib" then
        table.sort(out, function(a, b)
            return (tonumber(a.gongxianToday) or 0) > (tonumber(b.gongxianToday) or 0)
        end)
    end
    return out
end

local function fpMakePillBtn(parent, name, title, x, y, w, h, bgColor, textColor, fontName, fontSize, onTap)
    if not (ccui and ccui.Layout and ccui.Layout.create and ccui.Button and ccui.Button.create) then
        return nil, nil
    end
    local old = parent.getChildByName and parent:getChildByName(name)
    if old then old:removeFromParent() end
    local bgSolid = (ccui.LayoutBackGroundColorType and ccui.LayoutBackGroundColorType.solid) or 1
    local touchEnded = (ccui.TouchEventType and ccui.TouchEventType.ended) or 2

    local box = ccui.Layout:create()
    box:setName(name)
    box:setAnchorPoint(cc.p(0, 0.5))
    box:setContentSize(cc.size(w, h))
    box:setPosition(cc.p(x, y))
    if box.setBackGroundColorType then box:setBackGroundColorType(bgSolid) end
    if box.setBackGroundColor then box:setBackGroundColor(bgColor) end
    if box.setBackGroundColorOpacity then box:setBackGroundColorOpacity(232) end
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

function FamilyPartner:initPartnerToolbar()
    if not fpIsAlive(self.root) then return end
    local pal = fpPalette()
    self._fpPalette = pal
    self._sortMode = self._sortMode or "default"
    self._warnOnly = self._warnOnly == true
    self._lastRefreshAt = self._lastRefreshAt or 0

    -- 顶部左侧本页健康汇总胶囊 (AABB: [50..518, 644..678], 距 Text_1 净空 25.5px)
    if ccui and ccui.Layout and ccui.Layout.create and ccui.Text and ccui.Text.create then
        local bgSolid = (ccui.LayoutBackGroundColorType and ccui.LayoutBackGroundColorType.solid) or 1
        local oldSum = self.root.getChildByName and self.root:getChildByName("panelPartnerSummary")
        if oldSum then oldSum:removeFromParent() end
        local sumPanel = ccui.Layout:create()
        sumPanel:setName("panelPartnerSummary")
        sumPanel:setAnchorPoint(cc.p(0, 0.5))
        sumPanel:setContentSize(cc.size(468, 34))
        sumPanel:setPosition(cc.p(50.0, 661.0))
        if sumPanel.setBackGroundColorType then sumPanel:setBackGroundColorType(bgSolid) end
        if sumPanel.setBackGroundColor then sumPanel:setBackGroundColor(pal.barBg) end
        if sumPanel.setBackGroundColorOpacity then sumPanel:setBackGroundColorOpacity(225) end
        local lbl = ccui.Text:create("正在加载合伙人数据…", pal.font, 16)
        lbl:setName("lblPartnerSummary")
        lbl:setAnchorPoint(cc.p(0, 0.5))
        lbl:setPosition(cc.p(12, 17))
        if lbl.setTextColor then lbl:setTextColor(cc.c4b(pal.textMain.r, pal.textMain.g, pal.textMain.b, 255)) end
        sumPanel:addChild(lbl)
        self.root:addChild(sumPanel, 10)
        self._panelPartnerSummary = sumPanel
        self._lblPartnerSummary = lbl

        -- 列表空态提示（仅列表为空时显示）
        local oldEmpty = self.root.getChildByName and self.root:getChildByName("lblPartnerEmpty")
        if oldEmpty then oldEmpty:removeFromParent() end
        local emptyLbl = ccui.Text:create("当前条件下暂无合伙人", pal.font, 22)
        emptyLbl:setName("lblPartnerEmpty")
        emptyLbl:setAnchorPoint(cc.p(0.5, 0.5))
        emptyLbl:setPosition(cc.p(640.0, 294.0))
        if emptyLbl.setTextColor then emptyLbl:setTextColor(cc.c4b(pal.mutedTxt.r, pal.mutedTxt.g, pal.mutedTxt.b, 255)) end
        emptyLbl:setVisible(false)
        self.root:addChild(emptyLbl, 10)
        self._lblPartnerEmpty = emptyLbl
    end

    -- 顶部右侧排序与预警筛选胶囊 (x=752..1182, y=644..678)
    self._sortChips = {}
    local sortDefs = {
        { key = "default", name = "btnSortDefault", title = "默认",     x = 752.0, w = 82 },
        { key = "pool",    name = "btnSortPool",    title = "积分池↓",   x = 844.0, w = 104 },
        { key = "contrib", name = "btnSortContrib", title = "今日贡献↓", x = 958.0, w = 116 },
    }
    for _, def in ipairs(sortDefs) do
        local box, btn = fpMakePillBtn(
            self.root, def.name, def.title, def.x, 661.0, def.w, 34,
            pal.chipIdle, pal.textMain, pal.font, 16, function() self:setSortMode(def.key) end
        )
        self._sortChips[def.key] = { box = box, btn = btn }
    end
    self._btnFilterWarnBox, self._btnFilterWarn = fpMakePillBtn(
        self.root, "btnFilterWarn", "仅看预警", 1084.0, 661.0, 98, 34,
        pal.chipIdle, pal.textMain, pal.font, 16, function() self:toggleWarnOnly() end
    )

    -- 操作栏中段空隙双快捷按钮 (AABB: x=418..626, y=570..610, 0.00 px 重叠)
    self._btnResetPartnerBox, self._btnResetPartnerSearch = fpMakePillBtn(
        self.root, "btnResetPartnerSearch", "显示全部", 418.0, 590.0, 104, 40,
        pal.btnBg, pal.textMain, pal.font, 18, function() self:onClickResetPartnerSearch() end
    )
    self._btnRefreshPartnersBox, self._btnRefreshPartners = fpMakePillBtn(
        self.root, "btnRefreshPartners", "刷新列表", 532.0, 590.0, 94, 40,
        pal.btnBg, pal.textMain, pal.font, 18, function() self:onClickRefreshPartners() end
    )
    self:refreshPartnerToolbar()
end

function FamilyPartner:renderPartnerItems(displayList)
    displayList = type(displayList) == "table" and displayList or {}
    if fpIsAlive(self.img_hhr_none) then
        self.img_hhr_none:setVisible(#displayList <= 0 and not self._warnOnly and self.searchId == nil)
    end
    if fpIsAlive(self.ListView_1) then
        self.ListView_1:removeAllItems()
        for _, value in ipairs(displayList) do
            local item = self.item:clone()
            item:show()
            GameUtils.setNodeNameBindObj(item)
            self:initCellInfo(item, value)
            self.ListView_1:pushBackCustomItem(item)
        end
    end
end

function FamilyPartner:refreshPartnerToolbar()
    local pal = self._fpPalette or fpPalette()
    local raw = type(self.AllHeHuoRenList) == "table" and self.AllHeHuoRenList or {}
    local st = FamilyPartner.computePageStats(raw)
    local shown = FamilyPartner.transformPartnerList(raw, self._sortMode or "default", self._warnOnly == true)

    if fpIsAlive(self._lblPartnerSummary) then
        local warnStr = st.warnCount > 0 and (" · ⚠预警" .. tostring(st.warnCount)) or " · 预警0"
        self._lblPartnerSummary:setString(string.format(
            "本页 %d 人 · 总池 %s · 今日贡献 %s%s",
            st.count, fpFmtNum(st.totalPool), fpFmtNum(st.totalTodayContrib), warnStr
        ))
    end

    if type(self._sortChips) == "table" then
        for k, chip in pairs(self._sortChips) do
            local active = (k == (self._sortMode or "default"))
            if fpIsAlive(chip.box) and chip.box.setBackGroundColor then
                chip.box:setBackGroundColor(active and pal.chipOn or pal.chipIdle)
            end
            if fpIsAlive(chip.btn) and chip.btn.setTitleColor then
                chip.btn:setTitleColor(active and pal.textDark or pal.textMain)
            end
        end
    end

    if fpIsAlive(self._btnFilterWarnBox) and self._btnFilterWarnBox.setBackGroundColor then
        self._btnFilterWarnBox:setBackGroundColor(self._warnOnly and pal.warnOn or pal.chipIdle)
    end
    if fpIsAlive(self._btnFilterWarn) and self._btnFilterWarn.setTitleColor then
        self._btnFilterWarn:setTitleColor(pal.textMain)
    end

    if fpIsAlive(self._lblPartnerEmpty) then
        local showImgNone = fpIsAlive(self.img_hhr_none) and (#shown == 0) and not self._warnOnly and self.searchId == nil
        if fpIsAlive(self.img_hhr_none) then
            self.img_hhr_none:setVisible(showImgNone)
        end
        if #shown == 0 and not showImgNone then
            local msg = self._warnOnly and "本页暂无低积分池预警合伙人"
                or (self.searchId ~= nil and ("未找到合伙人 ID：" .. tostring(self.searchId)) or "当前暂无合伙人记录")
            self._lblPartnerEmpty:setString(msg)
            self._lblPartnerEmpty:setVisible(true)
        else
            self._lblPartnerEmpty:setVisible(false)
        end
    end
end

function FamilyPartner:setSortMode(mode)
    local valid = { default = true, pool = true, contrib = true }
    self._sortMode = valid[mode] and mode or "default"
    local shown = FamilyPartner.transformPartnerList(self.AllHeHuoRenList or {}, self._sortMode, self._warnOnly == true)
    self:renderPartnerItems(shown)
    self:refreshPartnerToolbar()
    return shown
end

function FamilyPartner:toggleWarnOnly()
    self._warnOnly = not (self._warnOnly == true)
    local shown = FamilyPartner.transformPartnerList(self.AllHeHuoRenList or {}, self._sortMode or "default", self._warnOnly)
    self:renderPartnerItems(shown)
    self:refreshPartnerToolbar()
    return self._warnOnly, shown
end

function FamilyPartner:onClickResetPartnerSearch()
    if fpIsAlive(self.txt_id) and self.txt_id.setString then
        self.txt_id:setString("玩家ID")
    end
    self.searchId = nil
    self._sortMode = "default"
    self._warnOnly = false
    self.curPage = 1
    self:InitGame(1, nil)
    self:refreshPartnerToolbar()
end

function FamilyPartner:onClickRefreshPartners()
    local now = os.time()
    local last = tonumber(self._lastRefreshAt) or 0
    if now - last < FP_REFRESH_COOLDOWN then
        if viewMgr and viewMgr.showTip then
            viewMgr:showTip({ text = "刷新过于频繁，请稍后再试" })
        end
        return false
    end
    self._lastRefreshAt = now
    self:InitGame(self.curPage or 1, self.searchId)
    return true
end

return FamilyPartner
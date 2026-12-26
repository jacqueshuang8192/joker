local NewViewBaseLayer = require("hall.NewViewBaseLayer")
local PartnerInfo = class("PartnerInfo", NewViewBaseLayer)
local AddNumber = require("hall.familyCircle.addNumber")

function PartnerInfo:ctor(family_id,data,parent)
    local time = tostring(os.now()) .. "_" .. tostring(self)
    self._reqKey = "PartnerInfo_" .. tostring(self)
    self.EVENTNAME = {
        SET_BONUS = "/setBonus",
        SELECT_MY_SON_CONFIG_DIST = "/selectMySonConfigDistSpe".."__"..time,
    }
    ReqMgr:addHandle(self._reqKey, self.EVENTNAME)
    self.parent = parent
    self.data = type(data) == "table" and data or {}
    dump(data,"PartnerInfo")
    local csbPath = "hall/res/FriendScircle/PartnerInfo/PartnerInfo.csb"
    PartnerInfo.super.ctor(self, csbPath)
    self:enableMask(true)
    self.family_id = family_id
    self:setData(data)
    self.btn_sure:onClick(handler(self, self.onClickSure), true)
    if self.btn_spe_set then
        if HallIsShowSpecialRatio then
            self.btn_spe_set:setVisible(true)
            self.btn_spe_set:onClick(handler(self, self.onClickSpeSet), true)
        else
            self.btn_spe_set:setVisible(false)
        end
    end

end

function PartnerInfo:onClickSure()
    if self._submitting then return end
    local bonusNum = tonumber(self.bonus)
    if not bonusNum or bonusNum < 0 or bonusNum > 100 then
        viewMgr:showTip({text = "请输入 0 到 100 之间的点位"})
        return
    end
    self._submitting = true
    local data = {
        playerId1 = USER_INFO.uid,
        playerId2 = self.data.playerId,
        groupId = self.data.groupId or self.family_id,
        bonus = bonusNum
    }
    ReqMgr:request(self.EVENTNAME.SET_BONUS, data, handler(self, self.SET_BONUS))
end

function PartnerInfo:onClickSpeSet()
    local newdata = {}
    newdata.groupId = self.data.groupId or self.family_id
    newdata.XYUid = USER_INFO.uid
    newdata.searchUid = self.data.playerId
    self.curPlayerId = self.data.playerId
    ReqMgr:request(self.EVENTNAME.SELECT_MY_SON_CONFIG_DIST, newdata, handler(self, self.SELECT_MY_SON_CONFIG_DIST))
end

function PartnerInfo:SELECT_MY_SON_CONFIG_DIST(event)
    if tolua and tolua.isnull and tolua.isnull(self) then
        return
    end
    local netData = event and event.netData or {}
    if tonumber(netData.returnCode) ~= 0 or type(netData.data) ~= "table" then
        viewMgr:showTip({text = netData.error or "读取分成失败"})
        return
    end
    local data = type(netData.data.distMap) == "table" and netData.data.distMap or {}
    local roleType = tonumber(netData.data.roleType) or 3
    local PointSetView = require("hall.familyCircle.PointSetViewSpe")
    local newData = {}
    for k, v in pairs(data) do
        if tonumber(k) then
            newData[tonumber(k)] = v
        end
    end
    local view = PointSetView.new(self.data.groupId or self.family_id, self.curPlayerId, newData, roleType)
    view:addTo(self)
end


function PartnerInfo:SET_BONUS(event )
    self._submitting = false
    if tolua and tolua.isnull and tolua.isnull(self) then
        return
    end
    local netData = event and event.netData or {}
    local error = netData.error
    if tonumber(netData.returnCode) == 0 then
        self.def_text:setString(self.bonus.."%")
        if self.parent and not (tolua and tolua.isnull and tolua.isnull(self.parent)) and self.parent.InitGame then
            self.parent:InitGame()
        end
        viewMgr:showTip({text = "操作成功！"})
    else
        viewMgr:showTip({text = error or "设置失败"})
    end
end

function PartnerInfo:setData(data)
    data = type(data) == "table" and data or {}
    self.bonus = tonumber(data.bonus) or 0
    self.def_text:setString(self.bonus.."%")
    self.id:setString(data.playerId or "")
    local strName = require("hall.GameCommon"):formatNick(data.nickName or "0")
    self.name:setString(strName)
    
    local xiaohaoToday = string.format("%0.2f", (tonumber(data.xiaohaoToday) or 0) / 100)--今日积分
	local xiaohaoYesterday = string.format("%0.2f", (tonumber(data.xiaohaoYesterday) or 0) / 100)--昨日积分
    self.z_jifen:setString(xiaohaoYesterday)
    self.j_jifen:setString(xiaohaoToday)
    require("hall.GameCommon"):getUserHead(data.photo or "", "", "", self.head, 70 , false, "", true)
end

function PartnerInfo:onClickBtnUpdate()
    local minNum_error = "必须设置大于当前点位！"
    --local minNum = self.bonus or 0
    local minNum = 0
    local maxNum_error = "最大点位为100%！"
    local maxNum = 100
    local tip = "当前点位："..self.bonus.."%   注:降低点位将会重置所有下级的点位为0"
    local param = {
        tip = tip, 
        minNum_error = minNum_error, 
        minNum = minNum, 
        maxNum = maxNum, 
        maxNum_error = maxNum_error
    }
    local addNumber = AddNumber.new(handler(self, self.setBonus), param)
    self:addChild(addNumber)
end

function PartnerInfo:setBonus( callData )
    if tolua and tolua.isnull and tolua.isnull(self) then
        return
    end
    local parsed = type(callData) == "table" and tonumber(callData.number) or nil
    if parsed == nil then return end
    self.bonus = parsed
    self.def_text:setString(tostring(self.bonus) .. "%")
end

function PartnerInfo:onClickBtnReturn()
    self:removeSelf()
end

function PartnerInfo:onExit()
    self._submitting = false
    ReqMgr:delHandle(self._reqKey or "PartnerInfo", self.EVENTNAME)
    if PartnerInfo.super and PartnerInfo.super.onExit then
        PartnerInfo.super.onExit(self)
    end
end

return PartnerInfo
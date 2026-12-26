--[[
	公告弹出框
]]
local ViewBaseLayer = require("hall.NewViewBaseLayer")
local BusinessCard_2 = class("BusinessCard_2", ViewBaseLayer)

local EVENTNAME = {
	GET_MY_ID_CARD = "/getMyIDCard",
}

function BusinessCard_2:onExit()
    ReqMgr:delHandle(self._reqKey or "BusinessCard_2", EVENTNAME)
end

function BusinessCard_2:initGame( )
    local data = {
        ["groupId"] = self.family_id,
        ["playerId"] = USER_INFO.uid,
    }
    ReqMgr:request(EVENTNAME.GET_MY_ID_CARD, data, handler(self, self.GET_MY_ID_CARD))
end

function BusinessCard_2:ctor(data)
    data = type(data) == "table" and data or {}
    self._reqKey = "BusinessCard_2_" .. tostring(self)
    ReqMgr:addHandle(self._reqKey, EVENTNAME)
    self.family_id = data.key
    self.groupName = data.groupName
    self.owerUrl = data.owerUrl

    local csbPath = "hall/res/business_card/business_card_2.csb"
    BusinessCard_2.super.ctor(self, csbPath)
    GameUtils.setNodeNameBindObj(self._csbNode)
	self:enableMask(true)
    self:initUI()
    self:initEvent()
end

function BusinessCard_2:initUI()
    local root = self._csbNode.root
    -- self.urlTxt = root.urlTxt
    self.codeTxt =root.codebg.txt
    self.weixin = root.weixin.txt
    self.qq = root.qq.txt
    self.xianliao = root.xianliao.txt
    self.weixinBtn = root.weixin.btn_copy:hide()
    self.qqBtn = root.qq.btn_copy:hide()
    self.xianliaoBtn = root.xianliao.btn_copy:hide()
    self.codeBtn = root.codebg.btn_copy
    
    self.urlTxt:setString("")
    self.codeTxt:setString("")
    self.weixin:setString("")
    self.qq:setString("")
    self.xianliao:setString("")
    self.lianmeng_txt:setString("")
end

function BusinessCard_2:initEvent()
    
    self.xianliaoBtn:onClick(handler(self, self.onClickCopy), true)
    self.weixinBtn:onClick(handler(self, self.onClickCopy), true)
    self.qqBtn:onClick(handler(self, self.onClickCopy), true)
    self.codeBtn:onClick(handler(self, self.onClickCopy), true)
    self.maskLayout:onClick(handler(self, self.onClickBtnClose), false)
end

function BusinessCard_2:GET_MY_ID_CARD(event)
    if tolua and tolua.isnull and tolua.isnull(self) then
        return
    end
    local netData = event and event.netData or {}
    if tonumber(netData.returnCode) ~= 0 then
        viewMgr:showTip({text = netData.error})
        return
    end
    local data = type(netData.data) == "table" and netData.data or {}
    local upIdCard = type(data.upIdCard) == "table" and data.upIdCard or {}
    local size = self.haed:getSize()
    local inviteCode = upIdCard.inviteCode or ""
    local wxchat = upIdCard.wxchat or ""
    local qq = upIdCard.qq or ""
    local xianliao = upIdCard.xianliao or ""
    if wxchat ~= "" then
        self.weixinBtn:show()
    else
        self.weixinBtn:hide()
        wxchat = "未填写"
    end
    if qq ~= "" then
        self.qqBtn:show()
    else
        self.qqBtn:hide()
        qq = "未填写"
    end
    if xianliao ~= "" then
        self.xianliaoBtn:show()
    else
        self.xianliaoBtn:hide()
        xianliao = "未填写"
    end
    self.urlTxt:setString(data.domain or "")
    self.codeTxt:setString(inviteCode)
    self.weixin:setString(wxchat)
    self.qq:setString(qq)
    self.xianliao:setString(xianliao)
    self.lianmeng_txt:setString(self.groupName or "")
    require("hall.GameCommon"):getUserHead(self.owerUrl or "", "", "", self.haed, size.width , false, "", true)
end

function BusinessCard_2:onClickCopy(event)
    local target = event.target
    local str = target:getParent().txt:getString()
    require(GameSetting_filePath):copyToClipboard(str) 
end

-- 关闭界面
function BusinessCard_2:onClickBtnClose(event)
    self:removeSelf()
end

return BusinessCard_2


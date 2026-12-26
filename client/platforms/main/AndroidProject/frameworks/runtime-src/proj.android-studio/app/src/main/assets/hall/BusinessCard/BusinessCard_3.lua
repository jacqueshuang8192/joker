--[[
	公告弹出框
]]
local ViewBaseLayer = require("hall.NewViewBaseLayer")
local BusinessCard_3 = class("BusinessCard_3", ViewBaseLayer)

local EVENTNAME = {
	GET_MY_ID_CARD = "/getMyIDCard",
}

function BusinessCard_3:onExit()
    if self.unscheduleUpdate then
        pcall(function() self:unscheduleUpdate() end)
    end
    self.time = nil
    ReqMgr:delHandle(self._reqKey or "BusinessCard_3", EVENTNAME)
end

function BusinessCard_3:initGame( )
    local data = {
        ["groupId"] = self.family_id,
        ["playerId"] = USER_INFO.uid,
    }
    ReqMgr:request(EVENTNAME.GET_MY_ID_CARD, data, handler(self, self.GET_MY_ID_CARD))
end

function BusinessCard_3:ctor(family_id, groupName, owerUrl)
    self._reqKey = "BusinessCard_3_" .. tostring(self)
    ReqMgr:addHandle(self._reqKey, EVENTNAME)
    self.family_id = family_id
    self.groupName = groupName
    self.owerUrl = owerUrl
    local csbPath = "hall/res/business_card/business_card_3.csb"
    BusinessCard_3.super.ctor(self, csbPath, false)
    GameUtils.setNodeNameBindObj(self._csbNode)
	self:enableMask(true)
    self:initUI()
    self:initEvent()
    self:initGame( )
    self.time = 0
    self:scheduleUpdateWithPriorityLua(handler(self, self.update), 0)

end

function BusinessCard_3:update(dt)
    if self.time then
        self.time = self.time + dt
        if self.time >= 1 then
            local function afterCaptured(succeed,sp_png)
                if succeed then
                    print("截屏success",sp_png)
                    viewMgr:showTip({text = "图片已经保存到手机相册"})
                end
            end
            -- local writablePath = string.gsub(device.writablePath, "[\\\\/]+$", "")
            display.captureScreen(afterCaptured, "BusinessCard_3.png")
            self.time = nil
        end
    end
end

function BusinessCard_3:initUI()
    local root = self._csbNode.root.bg
    -- display.doLayout(nil, self._csbNode.bg)
    -- self.urlTxt = root.urlTxt
    self.erweima = root.erweima
    self.codeTxt = root.codebg.txt
    self.weixin = root.weixin.txt
    self.qq = root.qq.txt
    self.xianliao = root.xianliao.txt
    self.lianmeng_txt = root.lianmeng_txt
    self.id_txt = root.id_txt
    self.urlTxt = root.urlTxt
    self.haed = root.haed
    self.bg = self._csbNode.bg
    
    self.urlTxt:setString("")
    self.codeTxt:setString("")
    self.weixin:setString("")
    self.qq:setString("")
    self.xianliao:setString("")
    self.lianmeng_txt:setString("")
    self.id_txt:setString(USER_INFO.uid or "")
   
    if g_hallMainLayer and not (tolua and tolua.isnull and tolua.isnull(g_hallMainLayer)) and g_hallMainLayer.bg then
        local okTex, tex = pcall(function() return g_hallMainLayer.bg:getTexture() end)
        local texPath = okTex and tex and tex.getPath and tex:getPath()
        if type(texPath) == "string" and texPath ~= "" then
            self.bg:loadTexture(texPath)
        end
    end
    local size = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
    
end

function BusinessCard_3:initEvent()
    self.maskLayout:onClick(handler(self, self.onClickBtnClose), false)
end

function BusinessCard_3:GET_MY_ID_CARD(event)
    if tolua and tolua.isnull and tolua.isnull(self) then
        return
    end
    local netData = event and event.netData or {}
    local data = netData.data
    if tonumber(netData.returnCode) ~= 0 or type(data) ~= "table" or type(data.myIdCard) ~= "table" then
        viewMgr:showTip({text = netData.error or "没有获得有效的名片数据"})
        return
    end
    local size = self.haed:getSize()

    local inviteCode = data.myIdCard.inviteCode or ""
    local wxchat = data.myIdCard.wxchat or ""
    local qq = data.myIdCard.qq or ""
    local xianliao = data.myIdCard.xianliao or ""
    local inviteIcon = data.myIdCard.inviteIcon or ""
    local domain = data.domain or ""

    self.urlTxt:setString(domain)
    self.codeTxt:setString(inviteCode)
    self.weixin:setString(wxchat)
    self.qq:setString(qq)
    self.xianliao:setString(xianliao)
    self.lianmeng_txt:setString(self.groupName or "")

    require("hall.GameCommon"):getUserHead(self.owerUrl or "", "", "", self.haed, size.width , false, "", true)

    local qrSize = self.erweima:getSize()
    require("hall.GameCommon"):getUserHead(inviteIcon, "", "", self.erweima, qrSize.width , false, "", true)
end

function BusinessCard_3:onClickCopy(event)
    local target = event.target
    local str = target:getParent().txt:getString()
    require(GameSetting_filePath):copyToClipboard(str) 
end

-- 关闭界面
function BusinessCard_3:onClickBtnClose(event)
    self:removeSelf()
end

return BusinessCard_3


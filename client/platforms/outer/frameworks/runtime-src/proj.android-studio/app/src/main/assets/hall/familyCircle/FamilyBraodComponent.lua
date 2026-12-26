local FamilyBraodComponent  = class("FamilyBraodComponent")
local default_braod_message = braodComponentDefaulMessage
local messages = {braodComponentDefaulMessage}
local Timer = require("hall.lib.Timer")

function FamilyBraodComponent:stop()
    if self.queneTimer then
        self.queneTimer:release()
        self.queneTimer = nil
    end
    self.scrollView = nil
end

function FamilyBraodComponent:showBraod(plane)
    if not plane or tolua.isnull(plane) then return end
    local braodWidth = plane:getSize().width --跑马灯的长度   

    if plane:getChildByName("Braod") then
        plane:removeChildByName("Braod")
    end

    if self.scrollView then 
        self.scrollView = nil
    end 
    if self.queneTimer then 
        self.queneTimer:release()
        self.queneTimer = nil
    end

    self.scrollView = cc.ScrollView:create()  
    self.scrollView:setViewSize(cc.size(braodWidth, plane:getSize().height))   
    self.scrollView:setName("Braod")
    self.scrollView:setDirection(cc.SCROLLVIEW_DIRECTION_NONE )   
    self.scrollView:setClippingToBounds(true)   
    self.scrollView:setBounceable(true)  
    self.scrollView:setTouchEnabled(false)   

    plane:addChild(self.scrollView)   

end

function FamilyBraodComponent:setDefaultBraodMessage(msg)
    default_braod_message = msg
    local time = self:showMessage()
    if time then
        self.queneTimer = self.queneTimer or Timer.new()
        self.queneTimer:release()
        self.queneTimer:start(self, self.showMessage, time)
    end
end

function FamilyBraodComponent:showMessage()
    if not self.scrollView or tolua.isnull(self.scrollView) then
        if self.queneTimer then
            self.queneTimer:release()
            self.queneTimer = nil
        end
        return
    end

    local message = tostring(default_braod_message or "")
    if message == "" then return end
    local viewSize = self.scrollView:getViewSize()
    local viewWidth = math.max(1, viewSize.width or 0)
    local fontSize = math.max(16, (viewSize.height or 30) - 10)
    local label = cc.Label:createWithTTF(message, "hall/res/font/FZY3JW.TTF", fontSize)
        :setPosition(cc.p(viewWidth, 0))   
        :setAnchorPoint(cc.p(0,0))
        :addTo(self.scrollView)

    local labelWidth = label:getContentSize().width 
    local time = 5 + labelWidth / viewWidth * 5
    local removeAction = cc.RemoveSelf:create()
    local leftAction = cc.MoveTo:create(time, cc.p(0 - labelWidth ,0))
    local seqAction = cc.Sequence:create(leftAction, removeAction)   
    label:runAction(seqAction)  

    return time
end

return FamilyBraodComponent
local Tip = class("Tip", ccui.Layout)

function Tip:ctor(params)
    local theme = require("hall.Theme")
    local screen = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
    local maxWidth = math.min(820, math.max(180, screen.width - 96))
    local text = display.newTTFLabel({
        text = params.text or "", font = theme.font, size = 24,
        color = theme.paper, align = cc.TEXT_ALIGNMENT_CENTER
    })
    if text:getContentSize().width > maxWidth - 44 then
        text:setDimensions(maxWidth - 44, 0)
    end
    self._labelSize = text:getContentSize()
    local size = cc.size(math.min(maxWidth, math.max(210, self._labelSize.width + 44)),
                         math.max(56, self._labelSize.height + 20))
    self:setAnchorPoint(cc.p(0.5, 0.5))
    self:setContentSize(size)
    self:setTouchEnabled(false)
    self:setCascadeOpacityEnabled(true)

    local bg = ccui.ImageView:create()
    bg:ignoreContentAdaptWithSize(false)
    bg:setContentSize(size)
    require("hall.PopupSkin").surface(bg, "panel")
    bg:setPosition(size.width / 2, size.height / 2)
    bg:setTouchEnabled(false)
    self:addChild(bg)
    text:setPosition(size.width / 2, size.height / 2)
    self:addChild(text, 1)
end

function Tip:close()
    viewMgr:closeTip(self)
end

function Tip:getHeight()
    return self._labelSize.height
end

return Tip

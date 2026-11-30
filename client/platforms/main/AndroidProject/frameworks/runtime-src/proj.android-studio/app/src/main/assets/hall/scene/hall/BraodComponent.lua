-- 广播使用大厅自身节点播放，离开场景时动画随文字销毁，无需常驻定时器。
local theme = require("hall.Theme")
local M = {}

function M.show(plane, value)
    local message = type(value) == "string" and value:gsub("%s+", " "):match("^%s*(.-)%s*$") or ""
    local width = plane:getContentSize().width
    local visible = message ~= "" and width > 0
    plane:getParent():setVisible(visible)
    if plane.currentBulletin == message then return end
    plane.currentBulletin = message
    plane:removeAllChildren()
    if not visible then return end

    local label = cc.Label:createWithTTF(message, theme.font, 19)
    local center = plane:getContentSize().height / 2
    label:setAnchorPoint(cc.p(0, 0.5))
    label:setPosition(0, center)
    label:setColor(theme.paper)
    plane:addChild(label)
    local overflow = label:getContentSize().width - width
    if overflow > 0 then
        -- 先留时间阅读开头，滑到末尾后停顿，再从头开始。短句直接静态显示。
        local sequence = cc.Sequence:create(cc.DelayTime:create(1.6),
            cc.MoveTo:create(overflow / 48, cc.p(-overflow, center)), cc.DelayTime:create(1.6),
            cc.Place:create(cc.p(0, center)))
        label:runAction(cc.RepeatForever:create(sequence))
    end
end

return M

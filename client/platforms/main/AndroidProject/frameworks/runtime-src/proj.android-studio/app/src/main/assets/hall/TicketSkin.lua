-- 登录和邀请共用的车票纸面、站台插图与按钮，所有坐标均为设计分辨率。
local M = {}
local theme = require("hall.Theme")
local path = "hall/res/qiangyun/ticket/"

function M.box(parent, w, h, x, y, color)
    local node = ccui.Layout:create()
    node:setBackGroundColorType(1)
    node:setBackGroundColor(color)
    node:setContentSize(cc.size(w,h))
    node:setAnchorPoint(cc.p(0.5,0.5))
    node:setPosition(x,y)
    parent:addChild(node)
    return node
end

function M.label(parent,text,size,x,y,color)
    local node = ccui.Text:create(text,size >= 25 and theme.titleFont or theme.font,size)
    node:setColor(color or theme.ink)
    node:setPosition(x,y)
    parent:addChild(node)
    return node
end

function M.image(parent, name, w, h, x, y, color)
    local node = ccui.ImageView:create(path .. name .. ".png")
    node:ignoreContentAdaptWithSize(false)
    node:setContentSize(cc.size(w,h))
    node:setPosition(x,y)
    if color then node:setColor(color) end
    parent:addChild(node)
    return node
end

function M.button(parent,caption,w,h,x,y,style,size,icon)
    local node = ccui.Button:create()
    node:setScale9Enabled(true)
    node:loadTextures(path.."button-"..style..".png",path.."button-"..style.."-down.png",path.."button-ink-down.png")
    node:setCapInsets(cc.rect(18,18,92,60))
    node:setContentSize(cc.size(w,h))
    node:setPosition(x,y)
    node:setPressedActionEnabled(false)
    parent:addChild(node)
    local color = style == "cream" and theme.ink or theme.paper
    if icon then
        local d = math.min(34,h*0.52)
        M.image(node,icon,d,d,caption == "" and w/2 or 30,h/2,color)
    end
    return node,M.label(node,caption,size,w/2+(icon and caption ~= "" and 14 or 0),h/2,color)
end

function M.station(parent,w,h,x,y,caption)
    local rail = M.image(parent,"station",w,h,x,y)
    M.label(rail,caption,math.min(26,w*0.19),w/2,h*0.48,theme.paper)
    return rail
end

function M.paper(parent,w,h,x,y)
    if ccui and ccui.ImageView and ccui.ImageView.create then
        local sheet = ccui.ImageView:create("hall/res/qiangyun/popup/page.png")
        sheet:ignoreContentAdaptWithSize(false)
        sheet:setScale9Enabled(true)
        sheet:setCapInsets(cc.rect(24,24,48,48))
        sheet:setContentSize(cc.size(w,h))
        sheet:setAnchorPoint(cc.p(0.5,0.5))
        sheet:setPosition(x,y)
        parent:addChild(sheet)
        M.box(sheet,w-36,2,w/2,h-10,theme.brass)
        M.box(sheet,w-36,1,w/2,10,theme.paperEdge)
        return sheet
    end
    local sheet = M.box(parent,w,h,x,y,theme.line)
    M.box(sheet,w-2,h-2,w/2,h/2,theme.paperEdge)
    M.box(sheet,w-4,h-4,w/2,h/2,theme.paper)
    M.box(sheet,w-18,2,w/2,h-8,theme.brass)
    M.box(sheet,w-18,1,w/2,8,theme.paperEdge)
    return sheet
end

function M.tap(node,action)
    node:setTouchEnabled(true)
    node:addTouchEventListener(function(_,event)
        if event == ccui.TouchEventType.ended then action() end
    end)
end

return M

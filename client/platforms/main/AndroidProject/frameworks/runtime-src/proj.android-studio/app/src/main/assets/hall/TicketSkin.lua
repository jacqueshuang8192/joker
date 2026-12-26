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
    local tBase = "hall/res/qiangyun/table/"
    local hasTableBtn = cc and cc.FileUtils and cc.FileUtils.getInstance
        and pcall(function() return cc.FileUtils:getInstance():isFileExist(tBase .. "btn-primary.png") end)
        and cc.FileUtils:getInstance():isFileExist(tBase .. "btn-primary.png")
    local normalTex, downTex, cap
    if hasTableBtn and style == "red" then
        normalTex, downTex, cap = tBase .. "btn-primary.png", tBase .. "btn-primary-down.png", cc.rect(20, 14, 88, 20)
    elseif hasTableBtn and style == "dark" then
        normalTex, downTex, cap = tBase .. "btn-ghost-navy.png", tBase .. "btn-ghost-navy-down.png", cc.rect(20, 14, 88, 20)
    elseif hasTableBtn and style == "jade" then
        normalTex, downTex, cap = tBase .. "btn-jade.png", tBase .. "btn-jade-down.png", cc.rect(20, 14, 88, 20)
    else
        local s = (style == "dark" and "ink") or (style == "jade" and "green") or style
        normalTex, downTex, cap = path .. "button-" .. s .. ".png", path .. "button-" .. s .. "-down.png", cc.rect(18, 18, 92, 60)
    end
    node:loadTextures(normalTex, downTex, path .. "button-ink-down.png")
    node:setCapInsets(cap)
    node:setContentSize(cc.size(w,h))
    node:setPosition(x,y)
    node:setPressedActionEnabled(false)
    parent:addChild(node)
    local color = style == "cream" and theme.ink or theme.paper
    local iconColor = style == "dark" and theme.brass or color
    if icon then
        local d = math.min(30,h*0.48)
        M.image(node,icon,d,d,caption == "" and w/2 or 30,h/2,iconColor)
    end
    return node,M.label(node,caption,size,w/2+(icon and caption ~= "" and 14 or 0),h/2,color)
end

-- 新中式暗金漆面主弹窗底板（与大厅弹窗和牌桌风格一脉相承，替代刺眼亮白纸板）
function M.lacquerPanel(parent,w,h,x,y)
    if ccui and ccui.ImageView and ccui.ImageView.create then
        local sheet = ccui.ImageView:create("hall/res/qiangyun/popup/panel.png")
        sheet:ignoreContentAdaptWithSize(false)
        sheet:setScale9Enabled(true)
        sheet:setCapInsets(cc.rect(24,24,48,48))
        sheet:setContentSize(cc.size(w,h))
        sheet:setAnchorPoint(cc.p(0.5,0.5))
        sheet:setPosition(x,y)
        parent:addChild(sheet)
        M.box(sheet,w-36,2,w/2,h-10,theme.brass)
        M.box(sheet,w-36,1,w/2,10,theme.line)
        return sheet
    end
    local sheet = M.box(parent,w,h,x,y,theme.brass)
    M.box(sheet,w-4,h-4,w/2,h/2,theme.ink)
    return sheet
end

function M.lacquerInset(parent,w,h,x,y)
    if ccui and ccui.ImageView and ccui.ImageView.create then
        local hasNav = cc and cc.FileUtils and cc.FileUtils.getInstance
            and pcall(function() return cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/table/inset-navy.png") end)
            and cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/table/inset-navy.png")
        local img = ccui.ImageView:create(hasNav and "hall/res/qiangyun/table/inset-navy.png" or "hall/res/qiangyun/popup/inset.png")
        img:ignoreContentAdaptWithSize(false)
        img:setScale9Enabled(true)
        img:setCapInsets(cc.rect(24,24,48,48))
        img:setContentSize(cc.size(w,h))
        img:setAnchorPoint(cc.p(0.5,0.5))
        img:setPosition(x,y)
        parent:addChild(img)
        return img
    end
    return M.box(parent,w,h,x,y,theme.surface)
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

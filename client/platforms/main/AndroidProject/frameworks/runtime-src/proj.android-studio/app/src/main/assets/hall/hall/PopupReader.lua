-- 一行标题/一段正文各占一个列表项，真实测量换行后的高度，避免长规则在手机上被裁切。
local M = {}
local theme = require("hall.Theme")
local skin = require("hall.PopupSkin")

local function line(parent,x,y,w,h,color)
    local node=ccui.Layout:create()
    node:setBackGroundColorType(1)
    node:setBackGroundColor(color)
    node:setPosition(x,y)
    node:setContentSize(cc.size(w,h))
    parent:addChild(node)
    return node
end

function M.tab(button, chosen, label)
    local normal = chosen and "page" or "button"
    skin.button(button,normal,chosen and "page-down" or "selected",chosen and "page" or "disabled")
    skin.readable(label,chosen and theme.ink or theme.paper)
    local bar=button:getChildByName("readerMark")
    if not bar then
        local size=button:getContentSize()
        bar=line(button,1,3,4,size.height-6,theme.accent)
        bar:setName("readerMark")
    end
    bar:setVisible(chosen)
end

local function section(s)
    local first = s:match("^(.-)、") or s:match("^(.-)：") or s:match("^(.-):")
    if not first or first=="" or #first>12 then return false end
    return first:gsub("一",""):gsub("二",""):gsub("三",""):gsub("四",""):gsub("五",""):gsub("六",""):gsub("七",""):gsub("八",""):gsub("九",""):gsub("十","")==""
end

function M.render(list, articles)
    list:removeAllItems()
    local width=list:getContentSize().width
    local margin=29
    local height=0
    local function row(s, kind, top)
        local h1,h2=kind=="title",kind=="section"
        local size=h1 and 32 or h2 and 24 or 22
        local label=display.newTTFLabel({text=s,font=(h1 or h2) and theme.titleFont or theme.font,
            size=size,color=theme.ink,dimensions=cc.size(width-2*margin,0),
            align=cc.TEXT_ALIGNMENT_LEFT,valign=cc.VERTICAL_TEXT_ALIGNMENT_TOP})
        label:setLineHeight(h1 and 45 or h2 and 36 or 34)
        local measured=label:getContentSize().height
        local bottom=h1 and 23 or 7
        local item=ccui.Layout:create()
        local h=top+measured+bottom
        item:setContentSize(cc.size(width,h))
        label:setAnchorPoint(cc.p(0,1))
        label:setPosition(margin,h-top)
        item:addChild(label)
        if h1 then line(item,margin,6,width-2*margin,1,theme.line) end
        list:pushBackCustomItem(item)
        height=height+h
    end
    for i,article in ipairs(articles) do
        local heading = article.title and article.title ~= "" and article.title or nil
        if heading then row(heading,"title",i==1 and 22 or 26) end
        local gap, firstBody = 0, true
        for raw in (article.body:gsub("\r\n","\n"):gsub("\r","\n").."\n"):gmatch("(.-)\n") do
            local s=raw:match("^%s*(.-)%s*$")
            if s=="" then
                gap=8
            elseif firstBody and heading and (s == heading or s == heading .. "玩法介绍") then
                firstBody = false
            elseif section(s) then
                firstBody = false
                row(s,"section",math.max(gap,10)); gap=0
            else
                firstBody = false
                row(s,"body",height==0 and 25 or gap); gap=0
            end
        end
    end
    local foot=ccui.Layout:create()
    foot:setContentSize(cc.size(width,26))
    list:pushBackCustomItem(foot)
    list:setScrollBarEnabled(true)
    list:setScrollBarColor(theme.line)
    list:forceDoLayout()
    list:jumpToTop()
    return height+26
end

return M

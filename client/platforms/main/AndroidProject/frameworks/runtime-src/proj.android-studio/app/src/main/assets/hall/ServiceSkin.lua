-- 大厅服务的旧场景直接加载 CSB。统一圆角漆面底板、顶部标题带、标题居中与精致关闭按钮。
local M = {}
local skin = require("hall.PopupSkin")
local theme = require("hall.Theme")
local white = cc.c3b(255,255,255)
local styles = {
    safebox={config_bg="panel", img_title="button", Image_5="field"},
    income={Image_1="panel", Image_5="field", year_bt="button", month_bt="button"},
    gift={config_bg="panel", img_title="button", Image_p="field", Image_k="field"},
    market={bg_d="panel"},
    mission={Image_1="panel"},
    recommendation={Image_1="panel", Image_17="inset"},
    agent={background="panel", Image_5="field"}
}

local function safeNum(fn, fallback)
    local ok, val = pcall(fn)
    if ok and type(val) == "number" then return val end
    return fallback
end

local function safeSize(node)
    local ok, s = pcall(function() return node:getContentSize() end)
    if ok and type(s) == "table" and type(s.width) == "number" and type(s.height) == "number" then
        return s.width, s.height
    end
    return 0, 0
end

function M.frame(root, baseWidth, baseHeight, onBackdropTap)
    if not (cc and cc.Director and cc.Director.getInstance) then return end
    local director = cc.Director:getInstance()
    if not (director and director.getOpenGLView) then return end
    local glView = director:getOpenGLView()
    if not (glView and glView.getDesignResolutionSize) then return end
    local screen = glView:getDesignResolutionSize()
    local bw, bh = baseWidth or 1280, baseHeight or 720
    local scale = math.min(screen.width / bw, screen.height / bh)
    root:setScale(scale)
    root:setPosition((screen.width - bw * scale) / 2, (screen.height - bh * scale) / 2)
    if ccui and ccui.Layout and ccui.Layout.create then
        local mask = ccui.Layout:create()
        mask:setName("qiangyunServiceBackdrop")
        mask:setAnchorPoint(cc.p(0.5, 0.5))
        mask:setContentSize(cc.size(math.ceil(screen.width / scale) + 4, math.ceil(screen.height / scale) + 4))
        mask:setPosition(bw / 2, bh / 2)
        mask:setBackGroundColorType(1)
        mask:setBackGroundColor(theme.ink)
        mask:setBackGroundColorOpacity(192)
        mask:setTouchEnabled(true)
        if onBackdropTap then
            mask:addTouchEventListener(function(_, event)
                if event == TOUCH_EVENT_ENDED then onBackdropTap() end
            end)
        end
        root:addChild(mask, -1000)
    end
end

local function createCloseInHeader(parent, x, y, sizePx, onClose)
    if not (parent and ccui and ccui.Button and ccui.Button.create) then return nil end
    local existing = parent:getChildByName("qiangyunServiceClose")
    if existing then existing:removeFromParent() end
    local btn = ccui.Button:create()
    btn:setName("qiangyunServiceClose")
    skin.closeButton(btn, sizePx or 44)
    btn:setPosition(x, y)
    btn:setTouchEnabled(true)
    btn:addTouchEventListener(function(_, event)
        if event == TOUCH_EVENT_ENDED and onClose then onClose() end
    end)
    parent:addChild(btn, 40)
    return btn
end

M.createClose = createCloseInHeader

-- 对各个大厅服务旧 CSB 的悬空标题条、旧美术字标题和超大/错位关闭按钮做精准对齐。
local function alignServiceHeader(root, scene)
    if scene == "safebox" then
        local r = root:getChildByName("root_ly")
        if not r then return end
        local bg = r:getChildByName("config_bg")
        local imgTitle = r:getChildByName("img_title")
        local title = r:getChildByName("title_tv")
        if imgTitle then imgTitle:setVisible(false) end
        if bg then
            skin.attachHeader(bg, 68)
            local bw, bh = safeSize(bg)
            local bx = safeNum(function() return bg:getPositionX() end, 0)
            local by = safeNum(function() return bg:getPositionY() end, 0)
            if title and bw > 0 and bh > 0 then
                skin.styleTitle(title, 30)
                title:setPosition(bx, by + bh / 2 - 39)
            end
        end
    elseif scene == "income" then
        local r = root:getChildByName("root_ly")
        if not r then return end
        local bg = r:getChildByName("Image_1")
        local title = r:getChildByName("title_tv")
        if bg then
            skin.attachHeader(bg, 64)
            local bw, bh = safeSize(bg)
            local bx = safeNum(function() return bg:getPositionX() end, 0)
            local by = safeNum(function() return bg:getPositionY() end, 0)
            if title and bw > 0 and bh > 0 then
                skin.styleTitle(title, 28)
                title:setPosition(bx, by + bh / 2 - 37)
            end
        end
    elseif scene == "gift" then
        local bg = root:getChildByName("config_bg")
        local imgTitle = root:getChildByName("img_title")
        local title = root:getChildByName("txt_title")
        local closeBtn = root:getChildByName("btn_close")
        if imgTitle then imgTitle:setVisible(false) end
        if bg then
            skin.attachHeader(bg, 96)
            local bw, bh = safeSize(bg)
            local bx = safeNum(function() return bg:getPositionX() end, 960)
            local by = safeNum(function() return bg:getPositionY() end, 510)
            local headerY = by + bh / 2 - 53
            if title then
                skin.styleTitle(title, 42)
                title:setPosition(bx, headerY)
            end
            if closeBtn then
                skin.closeButton(closeBtn, 66)
                closeBtn:setPosition(bx + bw / 2 - 54, headerY)
            end
        end
    elseif scene == "market" then
        local mbg = root:getChildByName("market_bg")
        if not mbg then return end
        local bgd = mbg:getChildByName("bg_d")
        local oldTitle = mbg:getChildByName("market_title")
        if oldTitle then oldTitle:setVisible(false) end
        if bgd then
            bgd:setContentSize(cc.size(884, 574))
            bgd:setPosition(450, 314)
            skin.surface(bgd, "panel")
            skin.attachHeader(bgd, 62)
            if ccui and ccui.Text and ccui.Text.create then
                local lbl = mbg:getChildByName("qiangyunMarketTitle")
                if not lbl then
                    lbl = ccui.Text:create("积分商城", theme.titleFont, 28)
                    lbl:setName("qiangyunMarketTitle")
                    mbg:addChild(lbl, 25)
                end
                skin.styleTitle(lbl, 28)
                lbl:setPosition(450, 314 + 287 - 36)
            end
        end
    elseif scene == "mission" then
        local r = root:getChildByName("root_ly")
        if not r then return end
        local bg = r:getChildByName("Image_1")
        local title = r:getChildByName("title_tv")
        local closeBtn = r:getChildByName("back_bt")
        if bg then
            skin.attachHeader(bg, 98)
            local bw, bh = safeSize(bg)
            local bx = safeNum(function() return bg:getPositionX() end, 640)
            local by = safeNum(function() return bg:getPositionY() end, 360)
            local headerY = by + bh / 2 - 54
            if title then
                skin.styleTitle(title, 44)
                title:setPosition(bx, headerY)
            end
            if closeBtn then
                closeBtn:setVisible(true)
                skin.closeButton(closeBtn, 66)
                closeBtn:setPosition(bx + bw / 2 - 56, headerY)
            end
        end
    elseif scene == "recommendation" then
        local floor = root:getChildByName("floor")
        if not floor then return end
        local bg = floor:getChildByName("Image_1")
        local oldTitle = floor:getChildByName("Image_3")
        local closeBtn = floor:getChildByName("close_bt")
        if oldTitle then oldTitle:setVisible(false) end
        if bg then
            skin.attachHeader(bg, 64)
            local bw, bh = safeSize(bg)
            local bx = safeNum(function() return bg:getPositionX() end, 633)
            local by = safeNum(function() return bg:getPositionY() end, 314)
            local headerY = by + bh / 2 - 37
            if ccui and ccui.Text and ccui.Text.create then
                local lbl = floor:getChildByName("qiangyunRecommendTitle")
                if not lbl then
                    lbl = ccui.Text:create("好友推荐", theme.titleFont, 28)
                    lbl:setName("qiangyunRecommendTitle")
                    floor:addChild(lbl, 25)
                end
                skin.styleTitle(lbl, 28)
                lbl:setPosition(bx, headerY)
            end
            if closeBtn then
                skin.closeButton(closeBtn, 44)
                closeBtn:setPosition(bx + bw / 2 - 36, headerY)
            end
        end
    elseif scene == "agent" then
        local closeBtn = root:getChildByName("close_bt")
        if closeBtn then
            skin.closeButton(closeBtn, 68)
            closeBtn:setPosition(1852, 1014)
        end
        local form = root:getChildByName("register_plane")
        if form then
            local bg = form:getChildByName("Image_1")
            local title = form:getChildByName("title_tv")
            if bg then
                skin.attachHeader(bg, 88)
                local bw, bh = safeSize(bg)
                local bx = safeNum(function() return bg:getPositionX() end, 960)
                local by = safeNum(function() return bg:getPositionY() end, 520)
                local sy = math.max(0.1, math.abs(safeNum(function() return bg:getScaleY() end, 0.78)))
                if title and bw > 0 and bh > 0 then
                    skin.styleTitle(title, 40)
                    title:setPosition(bx, by + (bh * sy) / 2 - 48)
                end
            end
        end
    end
end

function M.apply(root, scene)
    local surfaces = styles[scene]
    local function visit(node)
        local name, kind = node:getName(), tolua.type(node)
        local parent = node:getParent()
        local owner = parent and parent:getName()
        if kind=="ccui.ImageView" then
            local surface=surfaces[name]
            if name=="Image_6" and (owner=="sure_bt" or owner=="cancel_bt") then
                surface=owner=="sure_bt" and "accent" or "button"
            elseif scene=="agent" and owner=="register_plane" and name=="Image_1" then
                surface="panel"
            elseif scene=="recommendation" and owner=="has_not_binding" and name=="Image_2" then
                surface="field"
            end
            if surface then skin.surface(node,surface) end
        elseif kind=="ccui.Text" then
            skin.readable(node,(name=="title_tv" or name=="txt_title") and theme.brass or theme.paper)
        elseif kind=="ccui.TextField" then
            node:setColor(white)
            node:setTextColor(cc.c4b(theme.ink.r,theme.ink.g,theme.ink.b,255))
            node:setPlaceHolderColor(cc.c4b(theme.muted.r,theme.muted.g,theme.muted.b,255))
        elseif kind=="ccui.Button" then
            if name=="btn_close" or name=="close_bt" or name=="back_bt" then
                skin.closeButton(node, (scene=="gift" or scene=="mission" or scene=="agent") and 66 or 44)
            elseif name=="btn_sure" or name=="binding_bt" or name=="all_bt" then
                skin.button(node,"accent","pressed","disabled")
            elseif name=="market_record" or name=="market_exppain" or name=="search_bt" then
                skin.button(node,"button","selected","disabled")
            elseif name:match("^btn_%d$") or name=="btn_submit" or name=="btn_del" then
                local digit = name:match("%d$") or (name=="btn_del" and "删除" or "重输")
                local childImg = node:getChildByName("Image_2")
                if childImg then childImg:setVisible(false) end
                skin.button(node,"button","selected","disabled",digit)
                node:setTitleFontSize(math.min(28, math.max(20, math.floor(node:getContentSize().height * 0.56))))
            end
        end
        for _, child in ipairs(node:getChildren()) do visit(child) end
    end
    visit(root)
    alignServiceHeader(root, scene)
end

function M.incomeTab(node,selected,title)
    skin.button(node,selected and "accent" or "button","selected","disabled",title)
end

function M.savingsTab(node,selected)
    skin.surface(node,selected and "accent" or "button")
end

function M.recommendTab(node,selected,title)
    skin.button(node,selected and "accent" or "button","selected","disabled",title)
    local legacyTxt = node:getChildByName("txt")
    if legacyTxt then legacyTxt:setVisible(false) end
end

return M

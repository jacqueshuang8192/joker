-- 大厅服务的旧场景直接加载 CSB。只重绘已确认的面板和控件，不替换商品、头像和奖励图标。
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
        mask:setBackGroundColorOpacity(188)
        mask:setTouchEnabled(true)
        if onBackdropTap then
            mask:addTouchEventListener(function(_, event)
                if event == TOUCH_EVENT_ENDED then onBackdropTap() end
            end)
        end
        root:addChild(mask, -1000)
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
                local size = node:getContentSize()
                node:setContentSize(cc.size(math.max(48, size.width), math.max(48, size.height)))
                skin.button(node,"button","selected","disabled","×")
                node:setTitleFontSize(math.max(30, math.min(44, math.floor(math.max(48, size.height) * 0.62))))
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

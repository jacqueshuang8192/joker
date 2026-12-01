-- 只替换已核对的场景外观。按钮仍由 CSB 创建，保留原触控、回调和禁用状态。
local M = {}
local theme = require("hall.Theme")
local base = "hall/res/qiangyun/popup/"
local white = cc.c3b(255, 255, 255)
local insets = cc.rect(12, 12, 40, 40)

local scenes = {
    playerInstructionLayer = {wanfaBg="panel", playerBg="page"},
    announcement = {wanfaBg="panel"},
    hallSettingLayer = {settingBg="panel"},
    recordLayer = {Image_12="panel", Image_1="inset", item="inset"},
    recordNode = {Image_12="panel", Image_1="inset", item="inset"},
    recordLayerInfo = {Image_bg1="panel", Image_bg2="inset", Image_banner1="button", Image_banner2="button"},
    shareLayer = {bg="panel"},
    commonTip = {bg="panel"},
    addNumber = {enter_bg="panel", num_bg="inset"},
    addNumberClub = {wanfaBg="panel", tip_bg2="inset"},
    enterRoomLayer = {enter_bg="panel", num_bg="inset"},
    createFamilyTip = {tip_bg="panel", tip_bg2="field"},
    updateGameNameLayer = {settingBg="panel", tip_bg2="field"},
    noticeTip = {Image_1="panel", btnCreate="accent"},
    ReminderView = {bg="panel", image_di="inset", item="page"},
    selectTheGametip = {tip_bg="panel"}
}

local function texture(name)
    return base .. name .. ".png"
end

local function rgba(color)
    return cc.c4b(color.r, color.g, color.b, 255)
end

local function readable(node, color)
    node:setColor(white)
    node:setTextColor(rgba(color))
    node:disableEffect()
end

local function surface(node, name)
    local size = node:getContentSize()
    local image = node
    if tolua.type(node) == "cc.Sprite" then
        -- 某些场景用普通 Sprite 放大整张旧底图，子九宫格保留原节点尺寸与锚点。
        node:setCascadeOpacityEnabled(false)
        node:setOpacity(0)
        image = ccui.ImageView:create()
        image:setPosition(size.width / 2, size.height / 2)
        node:addChild(image, -1000)
    end
    image:loadTexture(texture(name))
    image:setScale9Enabled(true)
    image:setCapInsets(insets)
    image:setContentSize(size)
    image:setColor(white)
end

-- 选中与禁用分别使用不同材质。重新载入贴图时明确恢复触控区宽高。
local function button(node, normal, down, inactive, caption)
    local size = node:getContentSize()
    node:setScale9Enabled(true)
    node:loadTextures(texture(normal), texture(down), texture(inactive))
    node:setCapInsets(insets)
    node:setContentSize(size)
    node:setColor(white)
    node:setTitleColor(theme.paper)
    if caption then
        node:setTitleFontName(theme.font)
        node:setTitleFontSize(math.min(30, math.floor(size.height * 0.47)))
        node:setTitleText(caption)
    end
end

M.surface = surface
M.button = button
M.readable = readable

function M.tab(node, selected)
    if selected then
        button(node, "page", "page-down", "page")
        node:setTitleColor(theme.ink)
    else
        button(node, "button", "selected", "disabled")
        node:setTitleColor(theme.paper)
    end
    local mark = node:getChildByName("tabAccentMark")
    if not mark then
        local size = node:getContentSize()
        mark = ccui.Layout:create()
        mark:setName("tabAccentMark")
        mark:setTouchEnabled(false)
        mark:setBackGroundColorType(1)
        mark:setBackGroundColor(theme.accent)
        mark:setContentSize(cc.size(math.max(24, size.width - 24), 3))
        mark:setPosition(12, 2)
        node:addChild(mark, 2)
    end
    mark:setVisible(selected == true)
    for _, child in ipairs(node:getChildren()) do
        if tolua.type(child) == "ccui.Text" then
            readable(child, selected and theme.ink or theme.paper)
        end
    end
end

function M.pager(prevBtn, nextBtn, current, total)
    local hasPrev = (current or 1) > 1
    local hasNext = (current or 1) < (total or 1)
    if prevBtn then
        prevBtn:setEnabled(hasPrev)
        prevBtn:setBright(hasPrev)
        prevBtn:setOpacity(hasPrev and 255 or 120)
    end
    if nextBtn then
        nextBtn:setEnabled(hasNext)
        nextBtn:setBright(hasNext)
        nextBtn:setOpacity(hasNext and 255 or 120)
    end
end

local close = {btnClose=true, btnReturn=true, btnCloseGameName=true}
local prevPager = {btn_l=true, l_page=true}
local nextPager = {btn_r=true, r_page=true}
local captions = {
    btnToFriend="微信好友", btnToQuan="朋友圈", btnExchange="退出账号", img_by_invitecode="战绩码回看",
    btnComint="确定", btnAddPartner_All="全部"
}

local function restyleButton(node, name, scene)
    if scene == "hallSettingLayer" and (name == "btn_music" or name == "btn_card" or name == "btn_cuopai"
            or name == "btn_table" or name:match("^btnChoseBg_")) then
        local size=node:getContentSize()
        node:ignoreContentAdaptWithSize(false)
        node:loadTextures(texture("choice-normal"),texture("choice-over"),texture("choice-on"))
        node:setContentSize(size)
        node:setColor(white)
    elseif close[name] then
        local size=node:getContentSize()
        node:ignoreContentAdaptWithSize(false)
        node:setContentSize(cc.size(math.max(48,size.width), math.max(48,size.height)))
        button(node, "button", "selected", "disabled", "×")
        node:setTitleFontSize(32)
    elseif prevPager[name] or nextPager[name] then
        local size=node:getContentSize()
        node:ignoreContentAdaptWithSize(false)
        node:setContentSize(cc.size(math.max(42,size.width), math.max(42,size.height)))
        button(node, "button", "selected", "disabled", prevPager[name] and "‹" or "›")
        node:setTitleFontSize(30)
    elseif name == "btnAddPartner" then
        button(node, "accent", "pressed", "disabled", scene == "addNumberClub" and "加入" or "确定")
    elseif name == "btnCreate" and scene == "createFamilyTip" then
        button(node, "accent", "pressed", "disabled", "创建")
    elseif name == "btnSure" or name == "btnAgree" then
        button(node, "accent", "pressed", "disabled")
    elseif name == "btnCancel" or name == "btn_refuse" or name == "btn_share" then
        button(node, "button", "selected", "disabled")
    elseif captions[name] then
        button(node, "button", "selected", "disabled", captions[name])
    elseif name:match("^btnNum%d$") or name == "btnClear" or name == "btnDelete" then
        -- 旧数字键有的用位图字体，有的直接把数字烘在底图上。保留原节点绑定。
        for _, child in ipairs(node:getChildren()) do
            if tolua.type(child) == "ccui.TextBMFont" then child:setVisible(false) end
        end
        local digit = name:match("%d$") or (name == "btnClear" and "重输" or "删除")
        button(node, "button", "selected", "disabled", digit)
    end
end

local function styleNode(node, scene, backgrounds)
    local name, kind = node:getName(), tolua.type(node)
    if backgrounds[name] and kind == "ccui.Layout" then
        if node.setBackGroundColorType then node:setBackGroundColorType(0) end
        if node.setBackGroundImage then
            node:setBackGroundImage(texture(backgrounds[name]))
            if node.setBackGroundImageScale9Enabled then node:setBackGroundImageScale9Enabled(true) end
            if node.setBackGroundImageCapInsets then node:setBackGroundImageCapInsets(insets) end
        end
    elseif backgrounds[name] and (kind == "cc.Sprite" or kind == "ccui.ImageView") then
        surface(node, backgrounds[name])
        if scene == "noticeTip" and name == "btnCreate" then
            local size = node:getContentSize()
            local title = ccui.Text:create("确定", theme.font, 26)
            title:setPosition(size.width / 2, size.height / 2)
            node:addChild(title)
        end
    elseif kind == "ccui.Text" then
        local color = (name == "title" or name == "titleTxt" or name == "versionTxt") and theme.brass or theme.paper
        readable(node, color)
        if scene == "shareLayer" and name == "Text_1" then node:setString("分享") end
    elseif kind == "ccui.TextField" then
        local light = scene == "createFamilyTip" or scene == "updateGameNameLayer"
        node:setColor(white)
        node:setTextColor(rgba(light and theme.ink or theme.paper))
        node:setPlaceHolderColor(rgba(light and theme.muted or theme.lightMuted))
    elseif kind == "ccui.Button" then
        restyleButton(node, name, scene)
    elseif kind == "ccui.Slider" and scene == "hallSettingLayer" then
        local size = node:getContentSize()
        node:loadBarTexture(texture("volume-track"))
        node:loadProgressBarTexture(texture("volume-level"))
        node:loadSlidBallTextures(texture("volume-knob"), texture("volume-knob-active"), texture("volume-knob-off"))
        node:setContentSize(size)
    end
end

function M.apply(root, path)
    local scene = path:match("^hall/res/.*/([^/]+)%.csb$")
    local backgrounds = scenes[scene]
    if not backgrounds then return end
    local function visit(node)
        -- 先取原场景树，避免再次处理为 Sprite 生成的替代背景。
        local children = node:getChildren()
        styleNode(node, scene, backgrounds)
        for _, child in ipairs(children) do visit(child) end
    end
    visit(root)
end

return M

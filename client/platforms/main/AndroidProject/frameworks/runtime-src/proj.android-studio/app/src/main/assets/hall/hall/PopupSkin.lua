-- 强运统一弹窗皮肤：平滑圆角漆面九宫格、独立标题栏、精致圆形铜边关闭键与全场景标题/关闭对齐。
local M = {}
local theme = require("hall.Theme")
local base = "hall/res/qiangyun/popup/"
local white = cc.c3b(255, 255, 255)
local insets = cc.rect(24, 24, 48, 48)
local headerInsets = cc.rect(24, 16, 48, 32)
local pillInsets = cc.rect(22, 12, 52, 24)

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

-- 每个弹窗的主底板、标题、关闭键及标题栏高度核对表，消除旧 CSB 偏移与贴边裁切。
local layouts = {
    playerInstructionLayer = {panel="wanfaBg", title="title", close="btnClose", headerH=62, closeSize=44, closeInset=36},
    announcement = {panel="wanfaBg", title="title", close="btnClose", headerH=60, closeSize=42, closeInset=36, titleParentOffsetY=360},
    hallSettingLayer = {panel="settingBg", title="Text_1", close="btnClose", headerH=64, closeSize=44, closeInset=38},
    recordLayer = {panel="Image_12", title="Text_1", close="btnReturn", headerH=62, closeSize=44, closeInset=38},
    recordNode = {panel="Image_12", title="Text_1", close="btnReturn", headerH=62, closeSize=44, closeInset=38},
    recordLayerInfo = {panel="Image_bg1", title="Text_title", close="btnReturn", headerH=56, closeSize=42, closeInset=36},
    shareLayer = {panel="bg", title="Text_1", close="btnClose", headerH=60, closeSize=44, closeInset=36},
    commonTip = {panel="bg", title="titleTxt", headerH=58, titleSize=26},
    addNumber = {panel="enter_bg", title="tipStr", close="btnClose", headerH=58, closeSize=40, closeInset=32, titleSize=26},
    addNumberClub = {panel="wanfaBg", title="title", close="btnClose", headerH=60, closeSize=44, closeInset=38},
    enterRoomLayer = {panel="enter_bg", close="btnClose", headerH=64, closeSize=44, closeInset=38, createTitle="加入房间"},
    createFamilyTip = {panel="tip_bg", title="cjqyq_2", close="btnClose", headerH=62, closeSize=44, closeInset=36, titleSize=26},
    updateGameNameLayer = {panel="settingBg", title="Text_1", close="btnCloseGameName", headerH=54, closeSize=40, closeInset=34, titleSize=26},
    noticeTip = {panel="Image_1", title="Text_1", close="btnClose", headerH=60, closeSize=44, closeInset=36, titleSize=26},
    ReminderView = {panel="bg", title="Text_1", close="btnReturn", headerH=66, closeSize=44, closeInset=38, rootOffsetY=2.3},
    selectTheGametip = {panel="tip_bg", close="btnClose", headerH=64, closeSize=44, closeInset=38, hideTitle="font_choose_game", createTitle="选择玩法"},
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

local function safeNum(fn, fallback)
    local ok, val = pcall(fn)
    if ok and type(val) == "number" then return val end
    return fallback
end

local function safeAnchor(node)
    local ok, a = pcall(function() return node:getAnchorPoint() end)
    if ok and type(a) == "table" and type(a.x) == "number" and type(a.y) == "number" then
        return a.x, a.y
    end
    return 0.5, 0.5
end

local function safeSize(node)
    local ok, s = pcall(function() return node:getContentSize() end)
    if ok and type(s) == "table" and type(s.width) == "number" and type(s.height) == "number" then
        return s.width, s.height
    end
    return 0, 0
end

local function panelSurfaceHost(panel)
    if not panel then return nil end
    local replacement = panel:getChildByName("qiangyunPanelSurface")
    if replacement then return replacement end
    return panel
end

local function surface(node, name)
    local size = node:getContentSize()
    local image = node
    if tolua.type(node) == "cc.Sprite" then
        -- 某些场景用普通 Sprite 放大整张旧底图，子九宫格保留原节点尺寸与锚点。
        node:setCascadeOpacityEnabled(false)
        node:setOpacity(0)
        image = node:getChildByName("qiangyunPanelSurface")
        if not image then
            image = ccui.ImageView:create()
            image:setName("qiangyunPanelSurface")
            image:setPosition(size.width / 2, size.height / 2)
            node:addChild(image, -1000)
        end
    end
    image:loadTexture(texture(name))
    image:setScale9Enabled(true)
    image:setCapInsets(insets)
    image:setContentSize(size)
    image:setColor(white)
    return image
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
        node:setTitleFontSize(math.min(28, math.max(16, math.floor(size.height * 0.45))))
        node:setTitleText(caption)
    end
end

local function pill(node, active, caption)
    local size = node:getContentSize()
    pcall(function() node:ignoreContentAdaptWithSize(false) end)
    node:setScale9Enabled(true)
    node:loadTextures(
        texture(active and "pill-active" or "pill-idle"),
        texture("pill-active"),
        texture("pill-idle")
    )
    node:setCapInsets(pillInsets)
    node:setContentSize(size)
    node:setColor(white)
    node:setTitleColor(active and theme.paper or theme.lightMuted)
    if caption then
        node:setTitleFontName(active and theme.titleFont or theme.font)
        node:setTitleFontSize(math.min(22, math.max(15, math.floor(size.height * 0.50))))
        node:setTitleText(caption)
    end
end

local function closeButton(node, sizePx)
    if not node then return end
    local d = sizePx or 44
    pcall(function() node:ignoreContentAdaptWithSize(false) end)
    node:setScale9Enabled(false)
    node:loadTextures(texture("close"), texture("close-down"), texture("close"))
    node:setTitleText("")
    node:setContentSize(cc.size(d, d))
    node:setAnchorPoint(cc.p(0.5, 0.5))
    node:setScale(1)
    node:setColor(white)
end

local function styleTitle(node, fontSize)
    if not node then return end
    if node.setFontName then node:setFontName(theme.titleFont) end
    if node.setFontSize then node:setFontSize(fontSize or 28) end
    node:setAnchorPoint(cc.p(0.5, 0.5))
    readable(node, theme.brass)
end

-- 在面板顶部内侧嵌入统一漆面标题带与细金饰线，不遮挡面板外边框和原有交互节点。
local function attachHeader(panel, headerH)
    if not (panel and ccui and ccui.ImageView and ccui.ImageView.create) then return nil end
    local host = panelSurfaceHost(panel)
    local w, h = safeSize(host)
    if w < 120 or h < 120 then return nil end
    local sx = math.max(0.1, math.abs(safeNum(function() return panel:getScaleX() end, 1)))
    local sy = math.max(0.1, math.abs(safeNum(function() return panel:getScaleY() end, 1)))
    local localH = math.min(h * 0.42, (headerH or 62) / sy)
    local insetX = 7 / sx
    local insetTop = 7 / sy
    local bar = host:getChildByName("qiangyunPopupHeader")
    if not bar then
        bar = ccui.ImageView:create()
        bar:setName("qiangyunPopupHeader")
        bar:setTouchEnabled(false)
        host:addChild(bar, -50)
    end
    bar:loadTexture(texture("header"))
    bar:setScale9Enabled(true)
    bar:setCapInsets(headerInsets)
    bar:setAnchorPoint(cc.p(0.5, 1))
    bar:setContentSize(cc.size(math.max(40, w - insetX * 2), localH))
    bar:setPosition(w / 2, h - insetTop)
    bar:setColor(white)

    local orn = bar:getChildByName("qiangyunTitleOrnament")
    if not orn then
        orn = ccui.ImageView:create()
        orn:setName("qiangyunTitleOrnament")
        orn:setTouchEnabled(false)
        bar:addChild(orn, 2)
    end
    orn:ignoreContentAdaptWithSize(false)
    orn:loadTexture(texture("title-ornament"))
    local ornW = math.min(280 / sx, math.max(120, (w - insetX * 2) * 0.42))
    orn:setContentSize(cc.size(ornW, 14 / sy))
    orn:setPosition(bar:getContentSize().width / 2, 1 / sy)
    orn:setColor(white)
    return bar
end

M.surface = surface
M.button = button
M.pill = pill
M.closeButton = closeButton
M.styleTitle = styleTitle
M.attachHeader = attachHeader
M.readable = readable
M.insets = insets

function M.tab(node, selected)
    if selected then
        button(node, "page", "page-down", "page")
        node:setTitleColor(theme.ink)
    else
        button(node, "button", "selected", "disabled")
        node:setTitleColor(theme.paper)
    end
    local size = node:getContentSize()
    local mark = node:getChildByName("tabAccentMark")
    if not mark then
        mark = ccui.Layout:create()
        mark:setName("tabAccentMark")
        mark:setTouchEnabled(false)
        mark:setBackGroundColorType(1)
        mark:setBackGroundColor(theme.accent)
        node:addChild(mark, 2)
    end
    mark:setContentSize(cc.size(math.max(24, size.width - 28), 3))
    mark:setPosition(14, 4)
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

local closeNames = {btnClose=true, btnReturn=true, btnCloseGameName=true}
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
    elseif closeNames[name] then
        local cfg = layouts[scene]
        closeButton(node, cfg and cfg.closeSize or 44)
    elseif prevPager[name] or nextPager[name] then
        local size=node:getContentSize()
        node:ignoreContentAdaptWithSize(false)
        node:setContentSize(cc.size(math.max(42,size.width), math.max(42,size.height)))
        button(node, "button", "selected", "disabled", prevPager[name] and "‹" or "›")
        node:setTitleFontSize(28)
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
    if scene == "playerInstructionLayer" and name == "wanfaBg" and kind == "cc.Sprite" then
        -- 玩法说明 CSB 同时含同名 Sprite 与 ImageView，隐藏冗余旧底图避免双层叠边。
        node:setVisible(false)
        return
    end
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
            local title = node:getChildByName("qiangyunBtnLabel")
            if not title then
                title = ccui.Text:create("确定", theme.font, 26)
                title:setName("qiangyunBtnLabel")
                node:addChild(title)
            end
            title:setPosition(size.width / 2, size.height / 2)
            readable(title, theme.paper)
        end
    elseif kind == "ccui.Text" then
        local color = (name == "title" or name == "titleTxt" or name == "versionTxt" or name == "Text_title") and theme.brass or theme.paper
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

local function findInTree(root, targetName, matchKind)
    if not root or not targetName then return nil end
    local found = nil
    local function scan(n)
        if found then return end
        if n:getName() == targetName then
            local k = tolua.type(n)
            if not matchKind or k == matchKind then
                if not (n.isVisible and n:isVisible() == false) then
                    found = n
                    return
                end
            end
        end
        for _, child in ipairs(n:getChildren()) do
            scan(child)
        end
    end
    scan(root)
    return found
end

local function alignSceneHeader(root, scene)
    local cfg = layouts[scene]
    if not cfg then return end
    local panel = findInTree(root, cfg.panel)
    if not panel then return end
    local w, h = safeSize(panel)
    if w < 120 or h < 120 then return end

    local sx = math.max(0.1, math.abs(safeNum(function() return panel:getScaleX() end, 1)))
    local sy = math.max(0.1, math.abs(safeNum(function() return panel:getScaleY() end, 1)))
    local px = safeNum(function() return panel:getPositionX() end, 0)
    local py = safeNum(function() return panel:getPositionY() end, 0)
    local ax, ay = safeAnchor(panel)
    local effW, effH = w * sx, h * sy
    local left = px - ax * effW
    local right = left + effW
    local bottom = py - ay * effH
    local top = bottom + effH
    local centerX = left + effW / 2

    local headerH = cfg.headerH or 62
    local headerInsetTop = 7
    local headerCenterWorldY = top - headerInsetTop - headerH / 2
    local headerCenterLocalY = h - (headerInsetTop + headerH / 2) / sy

    attachHeader(panel, headerH)

    -- 隐藏旧位图标题（如 selectTheGametip 的 font_choose_game）
    if cfg.hideTitle then
        local oldArt = findInTree(root, cfg.hideTitle)
        if oldArt then oldArt:setVisible(false) end
    end

    -- 标题居中并统一采用粗圆标题字与古铜金色
    local titleNode = cfg.title and findInTree(root, cfg.title, "ccui.Text") or nil
    if not titleNode and cfg.createTitle and ccui and ccui.Text and ccui.Text.create then
        local parent = panel:getParent() or root
        titleNode = parent:getChildByName("qiangyunDialogTitle")
        if not titleNode then
            titleNode = ccui.Text:create(cfg.createTitle, theme.titleFont, cfg.titleSize or 28)
            titleNode:setName("qiangyunDialogTitle")
            parent:addChild(titleNode, 50)
        end
    end
    if titleNode then
        styleTitle(titleNode, cfg.titleSize or 28)
        local tParent = titleNode:getParent()
        if tParent == panel then
            titleNode:setPosition(w / 2, headerCenterLocalY)
        elseif cfg.titleParentOffsetY then
            local titleX = centerX
            if tParent == root then
                local layoutRoot = root:getChildByName("root")
                if layoutRoot and layoutRoot.getPositionX then
                    titleX = safeNum(function() return layoutRoot:getPositionX() end, centerX)
                end
            end
            titleNode:setPosition(titleX, headerCenterWorldY + cfg.titleParentOffsetY)
        elseif cfg.rootOffsetY then
            titleNode:setPosition(centerX, headerCenterWorldY - cfg.rootOffsetY)
        else
            titleNode:setPosition(centerX, headerCenterWorldY)
        end
    end

    -- 关闭按钮统一尺寸与内边距，水平与标题行精准对齐
    local closeNode = cfg.close and findInTree(root, cfg.close, "ccui.Button") or nil
    if closeNode then
        local closeSize = cfg.closeSize or 44
        local closeInset = cfg.closeInset or 36
        closeButton(closeNode, closeSize)
        local cParent = closeNode:getParent()
        if cParent == panel then
            closeNode:setPosition(w - closeInset / sx, headerCenterLocalY)
        elseif cfg.rootOffsetY then
            closeNode:setPosition(right - closeInset, headerCenterWorldY - cfg.rootOffsetY)
        else
            closeNode:setPosition(right - closeInset, headerCenterWorldY)
        end
    end

    -- commonTip 动态高度居中正文与底部按钮
    if scene == "commonTip" then
        local msg = panel:getChildByName("msgTxt")
        if msg then
            msg:setPosition(w / 2, (98 + (h - headerH - 8)) / 2)
        end
        local sure = panel:getChildByName("btnSure")
        local cancel = panel:getChildByName("btnCancel")
        if sure then
            sure:setContentSize(cc.size(186, 56))
            sure:setPositionY(54)
        end
        if cancel then
            cancel:setContentSize(cc.size(186, 56))
            cancel:setPositionY(54)
        end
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
    alignSceneHeader(root, scene)
end

return M

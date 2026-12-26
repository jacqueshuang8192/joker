-- 皮肤只绘制内容，联盟分页和按钮继续由场景中原有的控件接收点击。
local M = {}
local theme = require("hall.Theme")
local ink, slate, copper = theme.ink, theme.surface, theme.line
local gold, paper, font = theme.brass, theme.paper, theme.font

local function block(parent, x, y, w, h, color, z)
    local node = ccui.Layout:create()
    node:setTouchEnabled(false)
    node:setBackGroundColorType(1)
    node:setBackGroundColor(color)
    node:setContentSize(cc.size(w, h))
    node:setPosition(x, y)
    parent:addChild(node, z or 0)
    return node
end

local function text(parent, value, x, y, points, color)
    local label = ccui.Text:create(value, font, points)
    label:setPosition(x, y)
    label:setColor(color)
    parent:addChild(label)
    return label
end

local function fill(node, edge, face)
    local size = node:getContentSize()
    local backing = block(node, 0, 0, size.width, size.height, edge)
    block(backing, 1, 1, size.width - 2, size.height - 2, face)
    return backing, size
end

function M.button(title, w, h, primary)
    local button = ccui.Button:create()
    button:ignoreContentAdaptWithSize(false)
    button:setContentSize(cc.size(w, h))
    -- 优先使用统一的新中式暗金九宫格按钮材质，保持大厅与牌桌视觉语言一致
    local tBase = "hall/res/qiangyun/table/"
    local hasTableBtn = cc and cc.FileUtils and cc.FileUtils.getInstance
        and pcall(function() return cc.FileUtils:getInstance():isFileExist(tBase .. "btn-primary.png") end)
        and cc.FileUtils:getInstance():isFileExist(tBase .. "btn-primary.png")
    if hasTableBtn then
        button:setScale9Enabled(true)
        button:loadTextures(
            tBase .. (primary and "btn-primary.png" or "btn-ghost-navy.png"),
            tBase .. (primary and "btn-primary-down.png" or "btn-ghost-navy-down.png"),
            "hall/res/qiangyun/popup/disabled.png"
        )
        button:setCapInsets(cc.rect(20, 14, 88, 20))
        button:setContentSize(cc.size(w, h))
    else
        require("hall.PopupSkin").button(button, primary and "accent" or "button",
            primary and "pressed" or "selected", "disabled")
    end
    button:setPressedActionEnabled(false)
    local face = button
    text(face,title,w/2-(primary and 9 or 0),h/2,h > 48 and 22 or 19,paper)
    if primary then
        local arrow = cc.DrawNode:create()
        local tint = cc.c4f(paper.r/255,paper.g/255,paper.b/255,1)
        arrow:drawSegment(cc.p(0,-5),cc.p(5,0),1.4,tint)
        arrow:drawSegment(cc.p(5,0),cc.p(0,5),1.4,tint)
        arrow:setPosition(w-22,h/2)
        face:addChild(arrow)
    end
    return button
end

local games = {
    {"btn_mj", "mahjong", "同城麻将", 308, "红中癞子 · 好友约局"},
    {"btn_niu", "bull", "斗公牛", 368, "无限抢庄"},
    {"btn_sss", "poker13", "十三水", 365, "三道比牌"},
    {"btn_sg", "sangong", "三公", 360, "三张定胜"},
    {"btn_pdk", "runfast", "跑得快", 325, "极速出牌"},
}

local function stageLayoutMetrics(hall)
    local scale2 = (hall and hall._getScaleParam2) and hall:_getScaleParam2() or 1
    local W = (CONFIG_DESIGN_WIDTH or 1280) * scale2
    local leftW, rightW = 292, 736
    local gap = math.max(40, math.min(104, math.floor(W - leftW - rightW - 140)))
    local totalW = leftW + gap + rightW
    local leftStart = math.floor((W - totalW) / 2)
    local rightStart = leftStart + leftW + gap
    return W, leftStart, rightStart, leftW, rightW
end

local function shortcuts(hall)
    local panel = hall.btn_mj:getParent()
    panel:getChildByName("Sprite_1"):setVisible(false)
    local _, _, rightStart, _, rightW = stageLayoutMetrics(hall)
    local gap, tile = 16, 200
    local tallWidth = rightW - 2 * (tile + gap) -- 304
    local height = 2 * tile + gap -- 416
    panel:setContentSize(cc.size(rightW, height))
    panel:setPosition(rightStart, 110)

    local hasCard = function(name)
        return cc and cc.FileUtils and cc.FileUtils.getInstance
            and pcall(function() return cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/hall/card-" .. name .. ".png") end)
            and cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/hall/card-" .. name .. ".png")
    end

    -- 左侧一张跨两行(304x416)，右侧四张(200x200)共用同一组圆角鎏金画廊卡片边界，底边 110 与左侧大联盟严格齐平
    for i, game in ipairs(games) do
        local slot = hall[game[1]]
        local w, h, x, y = tallWidth, height, 0, 0
        if i > 1 then
            w, h = tile, tile
            x = tallWidth + gap + ((i - 2) % 2) * (tile + gap)
            y = (1 - math.floor((i - 2) / 2)) * (tile + gap)
        end
        slot:setAnchorPoint(cc.p(0.5, 0.5))
        slot:setContentSize(cc.size(w, h))
        slot:setPosition(x + w / 2, y + h / 2)
        slot:removeAllChildren()
        if hasCard(game[2]) and ccui and ccui.ImageView and ccui.ImageView.create then
            local cardImg = ccui.ImageView:create("hall/res/qiangyun/hall/card-" .. game[2] .. ".png")
            cardImg:ignoreContentAdaptWithSize(false)
            cardImg:setContentSize(cc.size(w, h))
            cardImg:setPosition(w / 2, h / 2)
            cardImg:setTouchEnabled(false)
            slot:addChild(cardImg, 0)
            local titleLbl = text(slot, game[3], w / 2, i == 1 and 44 or 40, i == 1 and 26 or 22, paper)
            if titleLbl.setFontName then titleLbl:setFontName(theme.titleFont) end
            titleLbl:setLocalZOrder(2)
            local subLbl = text(slot, game[5] or "", w / 2, i == 1 and 19 or 17, i == 1 and 14 or 12, gold)
            subLbl:setLocalZOrder(2)
            slot.setHallPressed = function(pressed)
                cardImg:setColor(pressed and theme.lightMuted or cc.c3b(255, 255, 255))
                cardImg:setScale(pressed and 0.97 or 1)
                titleLbl:setColor(pressed and gold or paper)
            end
        else
            local artwork = cc.Sprite:create("hall/res/hallMain/image/qiangyun/" .. game[2] .. ".png")
            if artwork then
                local face = fill(slot, copper, ink)
                local imageSize = artwork:getContentSize()
                local innerW, innerH = w - 6, h - 6
                local scale = math.max(innerW / imageSize.width, innerH / imageSize.height)
                local cropW, cropH = innerW / scale, innerH / scale
                artwork:setTextureRect(cc.rect((imageSize.width - cropW) / 2, (imageSize.height - cropH) / 2, cropW, cropH))
                artwork:setScale(scale)
                artwork:setPosition(w / 2, h / 2)
                face:addChild(artwork)
                local ribbon = block(face, 3, 3, w - 6, 44, ink)
                ribbon:setBackGroundColorOpacity(212)
                local titleLbl = text(face, game[3], w / 2, 24, 23, paper)
                slot.setHallPressed = function(pressed)
                    artwork:setColor(pressed and theme.lightMuted or cc.c3b(255, 255, 255))
                    ribbon:setBackGroundColor(pressed and theme.accentPressed or ink)
                    titleLbl:setColor(pressed and gold or paper)
                end
            end
        end
        slot.level = game[4]
        slot:onTouch(function(event)
            if slot.setHallPressed then
                slot.setHallPressed(event.name=="began" or (event.name=="moved" and slot:isHighlighted()))
            end
            if event.name=="ended" then
                if PURE_JAVA_HALL then
                    require("hall.FriendTable").open(hall, slot.level)
                else
                    hall:openClubGame(slot.level)
                end
            end
        end,false)
    end
end

-- 先为仍接收触摸的原节点抬高绘制顺序，再用背景遮住旧贴图。
local function replaceBackground(node, edge, color)
    for _, child in ipairs(node:getChildren()) do
        child:setLocalZOrder(child:getLocalZOrder() + 2)
    end
    return fill(node, edge, color)
end

-- CSB 会把字体颜色保存在 Text 渲染器，节点着色会再乘一次，二者需分别设置。
local function readableText(node, color)
    node:setColor(cc.c3b(255, 255, 255))
    node:setTextColor(cc.c4b(color.r, color.g, color.b, 255))
end

function M.clubItem(item)
    for _, name in ipairs({"txt_name", "txt_sf", "txt_rs", "txt_qb", "code_club_1", "txt_yqm"}) do
        local label = item:getChildByName(name)
        readableText(label, (name == "code_club_1" or name == "txt_name") and gold or paper)
    end
end

local function club(hall)
    local list = hall.bg_club_list
    local popupSkin = require("hall.PopupSkin")
    local _, leftStart = stageLayoutMetrics(hall)
    local size = list:getContentSize()
    local cardW, cardH = size.width > 0 and size.width or 214, 484
    list:setContentSize(cc.size(cardW, cardH))
    size = cc.size(cardW, cardH)
    -- 将大联盟侧栏精准对齐主展台网格：底边 110、顶边 594，与右侧主游戏展厅上下严丝合缝
    local host = list:getParent()
    if host then
        host:setPosition(leftStart + cardW / 2, 110 + cardH / 2)
        list:setPosition(0, 0)
    end
    local face
    if ccui and ccui.ImageView and ccui.ImageView.create and popupSkin.surface then
        for _, child in ipairs(list:getChildren()) do
            child:setLocalZOrder(child:getLocalZOrder() + 2)
        end
        local hasNavPanel = cc and cc.FileUtils and cc.FileUtils.getInstance
            and pcall(function() return cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/table/panel-navy.png") end)
            and cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/table/panel-navy.png")
        popupSkin.surface(list, "panel")
        if hasNavPanel and list.loadTexture then
            list:loadTexture("hall/res/qiangyun/table/panel-navy.png")
            list:setScale9Enabled(true)
            list:setCapInsets(cc.rect(24, 24, 48, 48))
            list:setContentSize(size)
        end
        if popupSkin.attachHeader then popupSkin.attachHeader(list, 48) end
        face = ccui.Layout:create()
        face:setTouchEnabled(false)
        face:setBackGroundColorType(0)
        face:setContentSize(size)
        face:setPosition(0, 0)
        list:addChild(face, 1)
    else
        face, size = replaceBackground(list, copper, ink)
        block(face,14,size.height-44,size.width-28,1,copper)
        block(face,size.width/2-28,size.height-45,56,2,gold)
    end
    local titleLbl = text(face, "大联盟", size.width / 2, size.height - 27, 23, gold)
    if titleLbl.setFontName then titleLbl:setFontName(theme.titleFont) end
    local empty = ccui.Layout:create()
    empty:setTouchEnabled(false)
    empty:setBackGroundColorType(0)
    empty:setContentSize(cc.size(size.width-12, 220))
    empty:setPosition(6, 134)
    face:addChild(empty, 1)
    local center = (size.width-12)/2
    local hasEmblem = ccui and ccui.ImageView and ccui.ImageView.create
        and cc and cc.FileUtils and cc.FileUtils.getInstance
        and pcall(function() return cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/hall/club-empty-emblem.png") end)
        and cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/hall/club-empty-emblem.png")
    if hasEmblem then
        local em = ccui.ImageView:create("hall/res/qiangyun/hall/club-empty-emblem.png")
        em:ignoreContentAdaptWithSize(false)
        em:setContentSize(cc.size(92, 92))
        em:setPosition(center, 152)
        em:setTouchEnabled(false)
        empty:addChild(em, 1)
    else
        local back = block(empty,center-26,121,32,43,copper)
        block(back,1,1,30,41,slate)
        back:setRotation(-12)
        local front = block(empty,center-4,118,32,43,paper)
        front:setRotation(7)
        local pip = block(front,12,17,9,9,theme.accent)
        pip:setRotation(45)
    end
    text(empty,"尚未加入联盟",center,76,20,paper)
    text(empty,"可用邀请码加入",center,46,15,theme.lightMuted)
    hall.emptyClub = empty
    empty:setVisible(false)
    local statusPanel = ccui.Layout:create()
    statusPanel:setBackGroundColorType(0)
    statusPanel:setContentSize(cc.size(size.width-12, 120))
    statusPanel:setPosition(6, 174)
    face:addChild(statusPanel, 1)
    local statusLabel = text(statusPanel, "正在加载联盟…", center, 68, 20, theme.lightMuted)
    local retryHint = text(statusPanel, "", center, 36, 16, gold)
    statusPanel:setTouchEnabled(false)
    statusPanel:addTouchEventListener(function(_, event)
        if event == ccui.TouchEventType.ended and hall.loadClub then
            hall:loadClub()
        end
    end)
    hall.clubStatus = statusPanel
    hall.clubStatusLabel = statusLabel
    hall.clubRetryHint = retryHint
    statusPanel:setVisible(false)
    local enter = list:getChildByName("Image_17")
    local enterSize = enter:getContentSize()
    if ccui and ccui.ImageView and ccui.ImageView.create and popupSkin.surface then
        popupSkin.surface(enter, "accent")
        text(enter, "进入", enterSize.width / 2, enterSize.height / 2, 22, paper)
    else
        local enterFace
        enterFace, enterSize = fill(enter, gold, theme.accent)
        block(enterFace, 6, enterSize.height - 4, enterSize.width - 12, 1, theme.paper)
        text(enterFace, "进入", enterSize.width / 2, enterSize.height / 2, 22, paper)
    end
    readableText(list:getChildByName("txt-qb_0"), gold)
    list:getChildByName("Image_17_0"):setVisible(false)
    readableText(hall.txt_page, gold)
    local gap = 12
    local tabHeight = (size.height-gap)/2
    local tBase = "hall/res/qiangyun/table/"
    local hasTableBtn = cc and cc.FileUtils and cc.FileUtils.getInstance
        and pcall(function() return cc.FileUtils:getInstance():isFileExist(tBase .. "btn-ghost-navy.png") end)
        and cc.FileUtils:getInstance():isFileExist(tBase .. "btn-ghost-navy.png")
    for i,entry in ipairs({{"bt_create_club","创\n建\n联\n盟"},{"bt_join_club","加\n入\n联\n盟"}}) do
        local tab = list:getChildByName(entry[1])
        tab:ignoreContentAdaptWithSize(false)
        tab:setAnchorPoint(cc.p(0.5,0.5))
        tab:setContentSize(cc.size(66,tabHeight))
        tab:setPosition(size.width+gap+33,(2-i)*(tabHeight+gap)+tabHeight/2)
        if hasTableBtn then
            tab:setScale9Enabled(true)
            tab:loadTextures(
                tBase .. (i == 1 and "btn-jade.png" or "btn-ghost-navy.png"),
                tBase .. (i == 1 and "btn-jade-down.png" or "btn-ghost-navy-down.png"),
                "hall/res/qiangyun/popup/disabled.png"
            )
            tab:setCapInsets(cc.rect(20, 14, 88, 20))
            tab:setContentSize(cc.size(66, tabHeight))
        else
            require("hall.PopupSkin").button(tab,"button","selected","disabled")
        end
        text(tab,entry[2],33,tabHeight/2,21,paper)
    end
end

-- 首次获取、失败重试、空列表和有联盟四种状态共用侧栏，不显示无目标的进入按钮。
function M.clubCount(hall, count)
    local hasClub = type(count) == "number" and count > 0
    local failed = count == false
    local loading = count == nil
    if hall.clubStatus then
        hall.clubStatus:setVisible(loading or failed)
        hall.clubStatus:setTouchEnabled(failed)
        if hall.clubStatusLabel then
            hall.clubStatusLabel:setString(failed and "联盟加载失败" or "正在加载联盟…")
            hall.clubStatusLabel:setColor(failed and paper or theme.lightMuted)
        end
        if hall.clubRetryHint then
            hall.clubRetryHint:setString(failed and "轻触此处重试" or "")
        end
    end
    hall.emptyClub:setVisible(count == 0)
    hall.PageView_1:setVisible(hasClub == true)
    hall.bg_club_list:getChildByName("Image_17"):setVisible(hasClub == true)
    hall.bg_club_list:getChildByName("txt-qb_0"):setVisible(type(count) == "number" and count > 1)
    hall.txt_page:setVisible(hasClub == true)
end

-- 站牌图标以三倍密度导出，按设计坐标等比显示，子节点不占用按钮的触控事件。
local function navArt(parent, name, x, y, w, h, z)
    local node = cc.Sprite:create("hall/res/hallMain/image/qiangyun/nav-" .. name .. ".png")
    local image = node:getContentSize()
    node:setScaleX(w / image.width)
    node:setScaleY(h / image.height)
    node:setPosition(x,y)
    parent:addChild(node,z or 0)
    return node
end

local function navigation(hall)
    local bar = hall.bg_bottom
    local W = stageLayoutMetrics(hall)
    local navW = math.min(W - 88, 1080)
    local navH = 62
    bar:setContentSize(cc.size(navW, navH))
    bar:setPosition(W / 2, 18)
    local size = bar:getContentSize()
    -- 底部柔和暗角托底，让悬浮导航坞稳重落地
    local navParent = bar:getParent()
    if navParent and ccui and ccui.ImageView and ccui.ImageView.create
        and cc and cc.FileUtils and cc.FileUtils.getInstance
        and pcall(function() return cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/hall/hall-bottom-vignette.png") end)
        and cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/hall/hall-bottom-vignette.png")
        and not navParent:getChildByName("qiangyunBottomVig") then
        local bv = ccui.ImageView:create("hall/res/qiangyun/hall/hall-bottom-vignette.png")
        bv:setName("qiangyunBottomVig")
        bv:ignoreContentAdaptWithSize(false)
        bv:setAnchorPoint(cc.p(0, 0))
        bv:setContentSize(cc.size(W, 124))
        bv:setPosition(0, 0)
        bv:setTouchEnabled(false)
        navParent:addChild(bv, -5)
    end
    -- 原底图本身是 Sprite，也是五个按钮的父节点，只隐去自身的像素。
    bar:setCascadeOpacityEnabled(false)
    bar:setOpacity(0)
    navArt(bar,"rail",size.width/2,size.height/2,size.width,size.height,-1)
    local clear = "hall/res/hallMain/image/qiangyun/nav-clear.png"
    local entries = {{"btnShare","分享","share"},{"btnGongGao","公告","notice"},
        {"btnZhanJi","战绩","records"},{"btnWanFa","玩法","rules"},{"btnSetting","设置","settings"}}
    for i, item in ipairs(entries) do
        local button = hall[item[1]]
        local w,h = size.width/#entries-3,size.height-6
        button:ignoreContentAdaptWithSize(false)
        button:loadTextures(clear,clear,clear)
        button:setTitleText("")
        button:setPressedActionEnabled(false)
        button:setContentSize(cc.size(w,h))
        button:setPosition(size.width*(i-0.5)/#entries,size.height/2)
        local shine = navArt(button,"press",w/2,h/2,w-16,44,-1)
        local mark = navArt(button,item[3],w/2-30,h/2,30,30)
        local caption = text(button,item[2],w/2+17,h/2,22,paper)
        shine:setVisible(false)
        -- 原点按、移出与取消共用一次反馈，位移只作用于图文，不改变命中区域。
        button.setHallPressed = function(pressed)
            shine:setVisible(pressed)
            mark:setPositionY(h/2-(pressed and 1 or 0))
            caption:setPositionY(h/2-(pressed and 1 or 0))
            caption:setColor(pressed and gold or paper)
        end
    end
end

function M.menuPanel(panel)
    local size = panel:getContentSize()
    local w, h = size.width > 0 and size.width or 960, size.height > 0 and size.height or 624
    local skin = require("hall.PopupSkin")
    if ccui and ccui.ImageView and ccui.ImageView.create then
        local bg = ccui.ImageView:create("hall/res/qiangyun/popup/panel.png")
        bg:ignoreContentAdaptWithSize(false)
        bg:setScale9Enabled(true)
        bg:setCapInsets(cc.rect(24, 24, 48, 48))
        bg:setAnchorPoint(cc.p(0, 0))
        bg:setContentSize(cc.size(w, h))
        bg:setPosition(0, 0)
        bg:setTouchEnabled(false)
        panel:addChild(bg, -3)
        if skin.attachHeader then skin.attachHeader(bg, 64) end

        local well = ccui.ImageView:create("hall/res/qiangyun/popup/inset.png")
        well:ignoreContentAdaptWithSize(false)
        well:setScale9Enabled(true)
        well:setCapInsets(cc.rect(24, 24, 48, 48))
        well:setAnchorPoint(cc.p(0.5, 0))
        well:setContentSize(cc.size(874, 488))
        well:setPosition(w / 2, 16)
        well:setTouchEnabled(false)
        panel:addChild(well, -2)
        return
    end
    block(panel,0,0,w,h,copper,-3)
    block(panel,2,2,w-4,h-4,slate,-2)
    block(panel,2,h-70,w-4,68,ink,-1)
    block(panel,12,h-71,w-24,1,copper)
    block(panel,18,h-50,4,28,theme.brass)
    block(panel,18,h-5,w-36,1,theme.brass)
end

function M.apply(hall)
    -- 宽屏背景改等比铺满（防止横向拉扁站台时钟与建筑），并隐藏旧 CSB 遗留遮挡层 Image_16
    if hall.bg then
        local W = stageLayoutMetrics(hall)
        local bsz = hall.bg:getContentSize()
        if bsz and bsz.width > 0 and bsz.height > 0 then
            local cover = math.max(W / bsz.width, 720 / bsz.height)
            hall.bg:setScale(cover)
            hall.bg:setPosition(W / 2, 360)
        end
        local legacy = hall.bg.getChildByName and hall.bg:getChildByName("Image_16")
        if legacy then legacy:setVisible(false) end
    end
    require("hall.HallHeader").apply(hall)
    shortcuts(hall)
    club(hall)
    M.clubCount(hall,nil)
    navigation(hall)
end

return M

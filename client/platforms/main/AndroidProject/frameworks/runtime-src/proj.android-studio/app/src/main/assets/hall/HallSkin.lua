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
    -- 九宫格按钮用引擎的正常/按下/禁用材质，松手或移出时保持点击区域不变。
    require("hall.PopupSkin").button(button, primary and "accent" or "button",
        primary and "pressed" or "selected", "disabled")
    button:setPressedActionEnabled(false)
    local face = button
    text(face,title,w/2-(primary and 10 or 0),h/2,h > 48 and 25 or 21,paper)
    if primary then
        local arrow = cc.DrawNode:create()
        local tint = cc.c4f(paper.r/255,paper.g/255,paper.b/255,1)
        arrow:drawSegment(cc.p(0,-6),cc.p(6,0),1.3,tint)
        arrow:drawSegment(cc.p(6,0),cc.p(0,6),1.3,tint)
        arrow:setPosition(w-26,h/2)
        face:addChild(arrow)
    end
    return button
end

local games = {
    {"btn_mj", "mahjong", "同城麻将", 308}, {"btn_niu", "bull", "斗公牛", 368},
    {"btn_sss", "poker13", "十三水", 365}, {"btn_sg", "sangong", "三公", 360},
    {"btn_pdk", "runfast", "跑得快", 325}
}

local function shortcuts(hall)
    local panel = hall.btn_mj:getParent()
    panel:getChildByName("Sprite_1"):setVisible(false)
    local size = panel:getContentSize()
    local gap, tile = 20, 172
    local tallWidth = size.width - 2*(tile + gap)
    local height = 2*tile + gap
    local bottom = math.floor((size.height-height)/2)
    -- 左侧一张跨两行，右侧四张共用同一组行列边界，图片和触摸区同时定位。
    for i, game in ipairs(games) do
        local slot = hall[game[1]]
        local w,h,x,y = tallWidth,height,0,bottom
        if i > 1 then
            w,h = tile,tile
            x = tallWidth + gap + ((i-2)%2)*(tile+gap)
            y = bottom + (1-math.floor((i-2)/2))*(tile+gap)
        end
        slot:setAnchorPoint(cc.p(0.5,0.5))
        slot:setContentSize(cc.size(w,h))
        slot:setPosition(x+w/2,y+h/2)
        local artwork = cc.Sprite:create("hall/res/hallMain/image/qiangyun/" .. game[2] .. ".png")
        if artwork then
            slot:removeAllChildren()
            local face = fill(slot,theme.darkEdge,ink)
            local imageSize = artwork:getContentSize()
            -- 等比裁到画框。大卡与小卡共用标题基线，不拉长插画。
            local innerW,innerH = w-6,h-6
            local scale = math.max(innerW/imageSize.width,innerH/imageSize.height)
            local cropW,cropH = innerW/scale,innerH/scale
            artwork:setTextureRect(cc.rect((imageSize.width-cropW)/2,(imageSize.height-cropH)/2,cropW,cropH))
            artwork:setScale(scale)
            artwork:setPosition(w/2,h/2)
            face:addChild(artwork)
            block(face,1,h-3,22,2,gold)
            block(face,1,h-22,2,21,gold)
            block(face,w-23,h-3,22,2,copper)
            block(face,w-3,h-22,2,21,copper)
            block(face,w-23,1,22,2,copper)
            block(face,w-3,1,2,21,copper)
            local ribbon = block(face,3,3,w-6,42,ink)
            ribbon:setBackGroundColorOpacity(218)
            block(face,14,44,w-28,1,gold)
            text(face,game[3],w/2,24,23,paper)
            slot.setHallPressed = function(pressed)
                artwork:setColor(pressed and theme.lightMuted or cc.c3b(255,255,255))
                ribbon:setBackGroundColor(pressed and theme.accentPressed or ink)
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
    local face, size = replaceBackground(list, copper, ink)
    block(face,14,size.height-44,size.width-28,1,copper)
    block(face,size.width/2-28,size.height-45,56,2,gold)
    text(face, "大联盟", size.width / 2, size.height - 21, 24, gold)
    local empty = block(face, 6, 154, size.width-12, 180, ink)
    local center = (size.width-12)/2
    local back = block(empty,center-26,111,32,43,copper)
    block(back,1,1,30,41,slate)
    back:setRotation(-12)
    local front = block(empty,center-4,108,32,43,paper)
    front:setRotation(7)
    local pip = block(front,12,17,9,9,theme.accent)
    pip:setRotation(45)
    text(empty,"尚未加入联盟",center,75,22,paper)
    text(empty,"可用邀请码加入",center,43,17,theme.lightMuted)
    hall.emptyClub = empty
    empty:setVisible(false)
    local statusPanel = block(face, 6, 174, size.width-12, 120, ink)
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
    local enterFace, enterSize = fill(enter, gold, theme.accent)
    block(enterFace, 6, enterSize.height - 4, enterSize.width - 12, 1, theme.paper)
    text(enterFace, "进入", enterSize.width / 2, enterSize.height / 2, 22, paper)
    readableText(list:getChildByName("txt-qb_0"), gold)
    list:getChildByName("Image_17_0"):setVisible(false)
    readableText(hall.txt_page, gold)
    local gap = 12
    local tabHeight = (size.height-gap)/2
    for i,entry in ipairs({{"bt_create_club","创\n建\n联\n盟"},{"bt_join_club","加\n入\n联\n盟"}}) do
        local tab = list:getChildByName(entry[1])
        tab:ignoreContentAdaptWithSize(false)
        tab:setAnchorPoint(cc.p(0.5,0.5))
        tab:setContentSize(cc.size(68,tabHeight))
        tab:setPosition(size.width+gap+34,(2-i)*(tabHeight+gap)+tabHeight/2)
        require("hall.PopupSkin").button(tab,"button","selected","disabled")
        text(tab,entry[2],34,tabHeight/2,22,paper)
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
    local size = bar:getContentSize()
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
        local shine = navArt(button,"press",w/2,h/2,w-20,43,-1)
        local mark = navArt(button,item[3],w/2-30,h/2,32,32)
        local caption = text(button,item[2],w/2+17,h/2,24,paper)
        shine:setVisible(false)
        -- 原点按、移出与取消共用一次反馈，位移只作用于图文，不改变命中区域。
        button.setHallPressed = function(pressed)
            shine:setVisible(pressed)
            mark:setPositionY(h/2-(pressed and 1 or 0))
            caption:setPositionY(h/2-(pressed and 1 or 0))
            caption:setColor(pressed and cc.c3b(255,247,225) or paper)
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
    require("hall.HallHeader").apply(hall)
    shortcuts(hall)
    club(hall)
    M.clubCount(hall,nil)
    navigation(hall)
end

return M

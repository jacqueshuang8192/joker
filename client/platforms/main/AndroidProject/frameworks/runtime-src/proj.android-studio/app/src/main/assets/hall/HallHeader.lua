-- 大厅顶栏沿用 CSB 的数据节点和按钮。票面与触摸区分开，换肤后房卡、头像和未读状态仍可独立刷新。
local M = {}
local theme = require("hall.Theme")
local art = "hall/res/hallMain/image/qiangyun/"
local function texture(name) return art .. "header-" .. name .. ".png" end

-- 按目标尺寸缩放放置装饰图元
local function sprite(parent, path, x, y, w, h, order)
    local node = cc.Sprite:create(path)
    local size = node:getContentSize()
    node:setScaleX(w / size.width)
    node:setScaleY(h / size.height)
    node:setPosition(x, y)
    parent:addChild(node, order or 0)
    return node
end

-- 统一设置顶栏文字的字体、字号、纯白乘法底色与真实文本颜色
local function styleText(label, points, color, x, y)
    label:ignoreContentAdaptWithSize(true)
    label:setFontName(theme.font)
    label:setFontSize(points)
    label:setColor(cc.c3b(255, 255, 255))
    label:setTextColor(cc.c4b(color.r, color.g, color.b, 255))
    label:setAnchorPoint(cc.p(0, 0.5))
    label:setPosition(x, y)
end

local function skinButton(node, face, down, w, h)
    node:setScale9Enabled(false)
    node:ignoreContentAdaptWithSize(false)
    node:loadTextures(texture(face), texture(down), texture(face))
    node:setTitleText("")
    node:setContentSize(cc.size(w, h))
    node:setPressedActionEnabled(false)
    -- Cocos 自行切换按下纹理，沿用大厅的点击监听，保证拖出按钮时不会改变热区。
    node.setHallPressed = function() end
end

-- 重构大厅顶栏视觉与布局：一体半透明黑曜漆面顶栏 + 左侧玩家名片与钱包概览 + 右侧消息/客服成对按钮与自适应广播条
function M.apply(hall)
    local user = hall.userName:getParent()
    local width = CONFIG_DESIGN_WIDTH * hall:_getScaleParam2()
    local left = math.max(36, math.min(58, math.floor((width - 1140) / 2)))
    local right, centerY = width - left, 678

    -- 在顶栏最底层铺设贯穿全屏宽度的半透明暗金漆面玻璃顶栏（与牌桌顶栏一脉相承）
    local topHost = user:getParent()
    if topHost and ccui and ccui.ImageView and ccui.ImageView.create
        and cc and cc.FileUtils and cc.FileUtils.getInstance
        and pcall(function() return cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/hall/hall-top-bar.png") end)
        and cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/hall/hall-top-bar.png")
        and not topHost:getChildByName("qiangyunHallTopBar") then
        local bar = ccui.ImageView:create("hall/res/qiangyun/hall/hall-top-bar.png")
        if bar then
            bar:setName("qiangyunHallTopBar")
            bar:ignoreContentAdaptWithSize(false)
            bar:setAnchorPoint(cc.p(0, 1))
            bar:setContentSize(cc.size(width, 98))
            bar:setPosition(0, 720)
            bar:setTouchEnabled(false)
            topHost:addChild(bar, -5)
        end
    end

    user:setPosition(left, centerY)
    user:getChildByName("userinfo_bg"):setVisible(false)
    user:getChildByName("headkuang"):setVisible(false)
    sprite(user, texture("pass"), 218, 0, 436, 70, -2)
    styleText(hall.userName, 24, theme.paper, 76, 10)
    styleText(hall.userID, 17, theme.lightMuted, 77, -14)
    local head = hall.headImg
    head:ignoreContentAdaptWithSize(false)
    head:loadTexture(texture("crest"))
    head:setContentSize(cc.size(48, 48))
    head:setPosition(38, 1)
    head:setTouchEnabled(true)
    head:onClick(function()
        require("hall.GameCommon"):showPlayerInfoForGetHead(USER_INFO.icon_url or "", USER_INFO.uid, USER_INFO.sex, USER_INFO.nick)
    end)

    local wallet = hall.glod:getParent()
    wallet:setPosition(left + 249, centerY)
    wallet:getChildByName("glod_bg"):setVisible(false)
    sprite(wallet, texture("tickets"), 27, 0, 28, 28)
    local unit = ccui.Text:create()
    wallet:addChild(unit)
    styleText(unit, 14, theme.lightMuted, 47, 13)
    unit:setString("房卡")
    styleText(hall.glod, 19, theme.paper, 82, 13)
    local goldUnit = ccui.Text:create()
    wallet:addChild(goldUnit)
    styleText(goldUnit, 14, theme.lightMuted, 47, -12)
    goldUnit:setString("金币")
    local walletGold = ccui.Text:create()
    wallet:addChild(walletGold)
    styleText(walletGold, 18, theme.brass, 82, -12)
    walletGold:setString("0")
    hall.walletGold = walletGold
    if ccui and ccui.Layout and ccui.Layout.create then
        local hit = ccui.Layout:create()
        hit:setName("btnWalletOverview")
        hit:setAnchorPoint(cc.p(0, 0.5))
        hit:setContentSize(cc.size(124, 54))
        hit:setPosition(8, 0)
        hit:setTouchEnabled(true)
        hit:addTouchEventListener(function(_, event)
            if event == ccui.TouchEventType.ended then
                require("hall.FriendTable").openAssets(hall)
            end
        end)
        wallet:addChild(hit, 5)
    end
    local plus = wallet:getChildByName("btnAddGlod")
    skinButton(plus, "add", "add-down", 46, 46)
    plus:setPosition(156, 0)
    plus:setLocalZOrder(10)

    local mail = hall.btnMsg
    skinButton(mail, "mail", "mail-down", 108, 46)
    mail:setPosition(right - 54, centerY)
    local caption = ccui.Text:create()
    mail:addChild(caption)
    styleText(caption, 20, theme.paper, 53, 23)
    caption:setString("消息")
    local dot = hall.btnMsgRed
    dot:ignoreContentAdaptWithSize(false)
    dot:loadTexture(texture("dot"))
    dot:setContentSize(cc.size(14, 14))
    dot:setPosition(95, 37)
    dot:setTouchEnabled(false)
    dot:setLocalZOrder(2)

    -- 顶栏客服按钮与消息按钮同尺寸成对排布，并保留独立红点提醒未读客服回复或工单进展。
    local mailParent = mail:getParent()
    local supportBtn = mailParent and mailParent:getChildByName("btnHallSupport")
    if mailParent and not supportBtn and ccui and ccui.Button and ccui.Button.create then
        supportBtn = ccui.Button:create()
        supportBtn:setName("btnHallSupport")
        skinButton(supportBtn, "support", "support-down", 108, 46)
        supportBtn:setPosition(right - 172, centerY)
        supportBtn:setTouchEnabled(true)
        local sCap = ccui.Text:create()
        supportBtn:addChild(sCap)
        styleText(sCap, 20, theme.paper, 53, 23)
        sCap:setString("客服")
        local sDot = ccui.ImageView:create(texture("dot"))
        if sDot then
            sDot:setName("btnSupportRed")
            sDot:ignoreContentAdaptWithSize(false)
            sDot:setContentSize(cc.size(14, 14))
            sDot:setPosition(95, 37)
            sDot:setTouchEnabled(false)
            sDot:setVisible((tonumber(USER_INFO and USER_INFO.supportUnread) or 0) > 0)
            supportBtn:addChild(sDot, 2)
            hall.btnSupportRed = sDot
        end
        supportBtn:addClickEventListener(function()
            if hall.gameMenu then hall.gameMenu:setVisible(false) end
            require("hall.FriendTable").openSupport(hall, "chat")
        end)
        mailParent:addChild(supportBtn, mail.getLocalZOrder and mail:getLocalZOrder() or 0)
        hall.btnHallSupport = supportBtn
    end

    -- 广播、客服和消息沿右边缘排列，窄屏会先缩短广播，始终给玩家资料留出间距。
    local rightEdgeForNews = supportBtn and (right - 238) or (right - 120)
    local room = math.min(320, rightEdgeForNews - (left + 436 + 16))
    local news = hall.braodPlane:getParent()
    news:ignoreContentAdaptWithSize(false)
    news:loadTexture(texture("bulletin"))
    news:setContentSize(cc.size(math.max(1, room), 42))
    news:setPosition(rightEdgeForNews - room / 2, centerY)
    local plane = hall.braodPlane
    plane:ignoreContentAdaptWithSize(false)
    plane:setAnchorPoint(cc.p(0, 0.5))
    plane:setPosition(49, 21)
    plane:setContentSize(cc.size(math.max(0, room - 64), 30))
    plane:setClippingEnabled(true)
    plane:setTouchEnabled(false)
    sprite(news, art .. "nav-notice.png", 22, 21, 23, 23)
    news:setVisible(false)
end

-- 以真实字宽截断，保留完整的 UTF-8 字符；短昵称和账号能充分利用票面。
local function fitName(label, value)
    label:setString(value)
    if label:getVirtualRendererSize().width <= 161 then return end
    local prefix = ""
    for glyph in value:gmatch("[^\128-\191][\128-\191]*") do
        label:setString(prefix .. glyph .. "…")
        if label:getVirtualRendererSize().width > 161 then break end
        prefix = prefix .. glyph
    end
    label:setString(prefix .. "…")
end

-- 刷新顶栏玩家昵称、数字 ID 与头像缓存展示
function M.updateProfile(hall, info)
    fitName(hall.userName, tostring(info.nick or ""))
    hall.userID:setString("ID  " .. tostring(info.uid or ""))
    hall.userID:setScale(math.min(1, 161 / math.max(1, hall.userID:getVirtualRendererSize().width)))
    require("hall.HallAvatar").set(hall.headImg, info.icon_url, 48)
end

return M

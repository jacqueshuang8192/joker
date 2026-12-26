-- 纯 Java 大厅的玩家服务与奖池活动界面：统一圆角漆面弹窗、双分组质感卡片与精致徽章图标。
local M = {}

-- 创建九宫格弹窗/卡片质感底板
local function createSurface(parent, texName, w, h, x, y, anchor, zOrder)
    if ccui and ccui.ImageView and ccui.ImageView.create then
        local img = ccui.ImageView:create("hall/res/qiangyun/popup/" .. texName .. ".png")
        if img then
            img:ignoreContentAdaptWithSize(false)
            img:setScale9Enabled(true)
            img:setCapInsets(cc.rect(24, 24, 48, 48))
            img:setAnchorPoint(anchor or cc.p(0, 0))
            img:setContentSize(cc.size(w, h))
            img:setPosition(x, y)
            parent:addChild(img, zOrder or 0)
            return img
        end
    end
    return nil
end

-- 构建统一弹窗外壳（含半透明遮罩、自适应缩放主底板、漆面标题带与关闭按钮）
local function modal(parent, name, title, subtitle, ui, panelW, panelH)
    if not parent or parent:getChildByName(name) then return end
    local skin = require("hall.PopupSkin")
    local size = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
    local root = ui.box(parent, size.width, size.height, 0, 0, ui.rail)
    root:setName(name)
    root:setLocalZOrder(1200)
    root:setBackGroundColorOpacity(198)
    root:setTouchEnabled(true)
    local function dismiss()
        if not (tolua and tolua.isnull and tolua.isnull(root)) then root:removeFromParent() end
    end
    root:addTouchEventListener(function(_, event)
        if event == ccui.TouchEventType.ended then dismiss() end
    end)

    local w, h = panelW or 980, panelH or 588
    local scale = math.min((size.width - 36) / w, (size.height - 28) / h)
    local stage = createSurface(root, "panel", w, h, size.width / 2, size.height / 2, cc.p(0.5, 0.5), 2)
    if not stage then
        local frame = ui.box(root, w + 4, h + 4, (size.width - (w + 4) * scale) / 2, (size.height - (h + 4) * scale) / 2, ui.theme.line)
        frame:setScale(scale)
        stage = ui.box(frame, w, h, 2, 2, ui.felt)
    else
        stage:setScale(scale)
    end
    stage:setTouchEnabled(true)

    local headerH = 66
    if skin.attachHeader then skin.attachHeader(stage, headerH) end
    local headerY = h - 5 - headerH / 2
    local titleLbl = ui.label(stage, title, w / 2, headerY, 30, ui.gold)
    if titleLbl.setFontName then titleLbl:setFontName(ui.theme.titleFont) end
    titleLbl:setTouchEnabled(false)
    if subtitle and subtitle ~= "" then
        local sub = ui.label(stage, subtitle, 30, headerY, 15, ui.theme.lightMuted)
        sub:setAnchorPoint(cc.p(0, 0.5))
        sub:setTouchEnabled(false)
    end

    if ccui and ccui.Button and ccui.Button.create and skin.closeButton then
        local closeBtn = ccui.Button:create()
        closeBtn:setName("btnClose")
        skin.closeButton(closeBtn, 44)
        closeBtn:setPosition(w - 38, headerY)
        closeBtn:setTouchEnabled(true)
        closeBtn:addClickEventListener(dismiss)
        stage:addChild(closeBtn, 30)
    else
        ui.button(stage, "返回大厅", 120, 42, w - 82, headerY, dismiss)
    end
    return root, stage, w, h, headerY, dismiss
end

-- 构建单个服务入口卡片（图标 + 主标题 + 副标题 + 右侧指示箭头）
local function serviceCard(tray, ui, x, y, w, h, title, subtitle, iconName, featured, action)
    local skin = require("hall.PopupSkin")
    local card
    if ccui and ccui.Button and ccui.Button.create then
        card = ccui.Button:create()
        card:ignoreContentAdaptWithSize(false)
        card:setContentSize(cc.size(w, h))
        card:setAnchorPoint(cc.p(0, 0))
        card:setPosition(x, y)
        card:setPressedActionEnabled(false)
        skin.button(
            card,
            featured and "card-featured" or "card-dark",
            featured and "card-featured-down" or "card-dark-down",
            "disabled"
        )
        tray:addChild(card, 2)
    else
        card = ui.box(tray, w, h, x, y, ui.theme.darkEdge)
        local fill = ui.box(card, w - 2, h - 2, 1, 1, ui.theme.surface)
        card:setTouchEnabled(true)
        card:addTouchEventListener(function(sender, event)
            local touch = ccui.TouchEventType
            local down = event == touch.began or (event == touch.moved and sender:isHighlighted())
            fill:setBackGroundColor(down and ui.theme.raised or ui.theme.surface)
        end)
    end

    local compact = w < 240 or h < 82
    local iconSize = compact and 44 or 56
    local iconX = compact and 36 or 46
    if ccui and ccui.ImageView and ccui.ImageView.create and iconName then
        local icon = ccui.ImageView:create("hall/res/qiangyun/service/" .. iconName .. ".png")
        if icon then
            icon:ignoreContentAdaptWithSize(false)
            icon:setContentSize(cc.size(iconSize, iconSize))
            icon:setPosition(iconX, h / 2)
            icon:setTouchEnabled(false)
            card:addChild(icon, 3)
        end
    end

    local textX = compact and 72 or 86
    local maxW = w - textX - 24
    local titleLbl = ui.label(card, title, textX, h * 0.63, compact and 19 or 21, ui.theme.paper)
    titleLbl:setAnchorPoint(cc.p(0, 0.5))
    titleLbl:setTouchEnabled(false)
    if titleLbl.getContentSize then
        local mw = titleLbl:getContentSize().width
        if mw > maxW and maxW > 40 then titleLbl:setScale(maxW / mw) end
    end

    if subtitle and subtitle ~= "" then
        local subLbl = ui.label(card, subtitle, textX, h * 0.34, compact and 13 or 14, ui.theme.lightMuted)
        subLbl:setAnchorPoint(cc.p(0, 0.5))
        subLbl:setTouchEnabled(false)
        if subLbl.getContentSize then
            local sw = subLbl:getContentSize().width
            if sw > maxW and maxW > 40 then subLbl:setScale(maxW / sw) end
        end
    end

    local arrow = ui.label(card, "›", w - 16, h / 2 + 1, 24, ui.gold)
    arrow:setTouchEnabled(false)

    card:setTouchEnabled(true)
    card:addClickEventListener(action)
    return card
end

local function formatQty(val)
    local n = math.floor(tonumber(val) or 0)
    local sign = n < 0 and "-" or ""
    local s = tostring(math.abs(n))
    local formatted = s:reverse():gsub("(%d%d%d)", "%1,"):reverse():gsub("^,", "")
    return sign .. formatted
end

local function fitLabelWidth(lbl, maxW)
    if lbl and lbl.getContentSize and maxW and maxW > 30 then
        local w = lbl:getContentSize().width
        if w > maxW then lbl:setScale(maxW / w) end
    end
end

-- 打开「我的资产」弹窗：汇总房卡、钱包金币、保险柜、百人筹码、商城积分与可领收益并支持实时刷新
function M.assets(parent, ui)
    local root, stage, w, h, headerY, dismiss = modal(parent, "assetCenter", "我的资产", "全部账户余额与用途说明", ui, 980, 612)
    if not root then return end

    local alive, loading = true, false
    if root.registerScriptHandler then
        root:registerScriptHandler(function(event)
            if event == "exit" then alive = false end
        end)
    end

    local bodyHost = ui.box(stage, w - 56, 514, 28, 22, ui.felt)
    bodyHost:setBackGroundColorOpacity(0)
    bodyHost:setTouchEnabled(false)

    local statusHint = ui.label(stage, "", w - 196, headerY, 14, ui.theme.lightMuted)
    statusHint:setAnchorPoint(cc.p(1, 0.5))

    local function openSceneModule(modPath, method, arg)
        dismiss()
        if type(modPath) == "function" then
            modPath()
        elseif modPath then
            local view = require(modPath)
            view[method](view, arg)
        end
    end

    local function jumpMoreGames(cat)
        dismiss()
        if parent and parent.openMoreGames then
            parent.openMoreGames(cat)
        elseif g_hallMainLayer and g_hallMainLayer.openMoreGames then
            g_hallMainLayer.openMoreGames(cat)
        end
    end

    local function renderCards()
        bodyHost:removeAllChildren()
        local bw = w - 56 -- 924

        -- 顶部统一术语与汇率说明条
        local banner = createSurface(bodyHost, "inset", bw, 36, 0, 476, cc.p(0, 0), 1)
        if not banner then
            banner = ui.box(bodyHost, bw, 36, 0, 476, ui.rail)
        end
        local noteText = "资产说明：历史界面中的「钻石」即「钱包金币」；百人场筹码按 1,200 金币 = 1,000 筹码（100 筹码 = 1.00 分）兑换"
        local noteLbl = ui.label(banner, noteText, bw / 2, 18, 14, ui.gold)
        fitLabelWidth(noteLbl, bw - 32)

        local cards = tonumber(USER_INFO and USER_INFO.cardCount) or 0
        local gold = tonumber(USER_INFO and USER_INFO.gold) or 0
        local vault = tonumber(USER_INFO and USER_INFO.repositoryMony) or 0
        local chips = tonumber(USER_INFO and USER_INFO.chips) or 0
        local points = tonumber(USER_INFO and USER_INFO.points) or 0
        local income = tonumber(USER_INFO and USER_INFO.owerIncome) or 0
        local totalIncome = tonumber(USER_INFO and USER_INFO.goldCount) or 0
        local refCards = tonumber(USER_INFO and USER_INFO.yaoqingRoomcards) or 0

        local items = {
            {
                title = "房卡",
                tag = "建房凭证",
                icon = "wallet",
                featured = false,
                balance = formatQty(cards) .. " 张",
                subStat = "推荐礼累计 " .. formatQty(refCards) .. " 张",
                desc1 = "用于创建好友积分桌、大联盟房间",
                desc2 = "支持输入好友数字 ID 直接转赠",
                actions = {
                    {"去开房", function() jumpMoreGames("all") end},
                    {"转赠房卡", function() openSceneModule(Gift_filePath, "showGiftScene", 1) end, "primary"},
                },
            },
            {
                title = "钱包金币（原钻石）",
                tag = "通用钱包",
                icon = "chips",
                featured = true,
                balance = formatQty(gold),
                subStat = "可用余额",
                desc1 = "用于牛牛金币场结算与兑换百人筹码",
                desc2 = "可免费存入保险柜，或转赠给好友",
                actions = {
                    {"兑换筹码", function() openSceneModule(function() require("hall.ChipPurchase").open(parent, ui) end) end, "primary"},
                    {"转赠金币", function() openSceneModule(Gift_filePath, "showGiftScene", 2) end},
                },
            },
            {
                title = "保险柜存款",
                tag = "安全金库",
                icon = "safebox",
                featured = false,
                balance = formatQty(vault),
                subStat = "零手续费",
                desc1 = "安全隔离闲置金币，牌桌内不直接扣减",
                desc2 = "需要用款时可随时取出至钱包金币",
                actions = {
                    {"存入 / 取出金币", function() openSceneModule(SafeBoxScene_filePath, "showScene") end, "primary"},
                },
            },
            {
                title = "百人场筹码",
                tag = string.format("折合 %.2f 分", chips / 100),
                icon = "chips",
                featured = true,
                balance = formatQty(chips),
                subStat = "100 筹码 = 1 分",
                desc1 = "专用于百人龙虎、百人神兽、百家乐",
                desc2 = "支持牌桌内下注与申请上庄坐庄",
                actions = {
                    {"兑换筹码", function() openSceneModule(function() require("hall.ChipPurchase").open(parent, ui) end) end, "primary"},
                    {"去百人场", function() jumpMoreGames("hundred") end},
                },
            },
            {
                title = "商城积分",
                tag = "活跃兑礼",
                icon = "market",
                featured = false,
                balance = formatQty(points),
                subStat = "凭码核销",
                desc1 = "参与日常牌局对局自动累积商城积分",
                desc2 = "兑换商品生成唯一兑换码，联系客服发放",
                actions = {
                    {"前往积分商城", function() openSceneModule(Marketce_filePath, "showMarketScene") end, "primary"},
                    {"联系客服", function() openSceneModule(function() require("hall.HallSupport").open(parent, ui, "chat") end) end},
                },
            },
            {
                title = "可领收益",
                tag = "累计 " .. formatQty(totalIncome),
                icon = "income",
                featured = false,
                balance = formatQty(income),
                subStat = "提取入钱包",
                desc1 = "来自 302 牌桌房主手续费分成返利",
                desc2 = "提取后实时转入钱包金币，可查每日账单",
                actions = {
                    {"领取收益", function() openSceneModule(GetMoneyScene_filePath, "showScene") end, "primary"},
                    {"好友推荐", function() openSceneModule(Recommend_filePath, "showView") end},
                },
            },
        }

        local cols, gapX, gapY = 3, 15, 14
        local cardW = math.floor((bw - gapX * (cols - 1)) / cols) -- 298
        local cardH = 224
        for idx, item in ipairs(items) do
            local r = math.floor((idx - 1) / cols)
            local c = (idx - 1) % cols
            local cx = c * (cardW + gapX)
            local cy = (1 - r) * (cardH + gapY) + 4

            local card = createSurface(bodyHost, item.featured and "card-featured" or "card-dark", cardW, cardH, cx, cy, cc.p(0, 0), 2)
            if not card then
                local frame = ui.box(bodyHost, cardW, cardH, cx, cy, ui.theme.darkEdge)
                card = ui.box(frame, cardW - 2, cardH - 2, 1, 1, ui.theme.surface)
            end

            if ccui and ccui.ImageView and ccui.ImageView.create and item.icon then
                local ico = ccui.ImageView:create("hall/res/qiangyun/service/" .. item.icon .. ".png")
                if ico then
                    ico:ignoreContentAdaptWithSize(false)
                    ico:setContentSize(cc.size(40, 40))
                    ico:setPosition(34, cardH - 32)
                    ico:setTouchEnabled(false)
                    card:addChild(ico, 3)
                end
            end

            local tLbl = ui.label(card, item.title, 62, cardH - 32, 19, ui.theme.paper)
            tLbl:setAnchorPoint(cc.p(0, 0.5))
            fitLabelWidth(tLbl, 150)

            local tagLbl = ui.label(card, item.tag, cardW - 18, cardH - 32, 13, ui.gold)
            tagLbl:setAnchorPoint(cc.p(1, 0.5))
            fitLabelWidth(tagLbl, 84)

            local ruleSep = ui.box(card, cardW - 36, 1, 18, cardH - 58, ui.gold)
            if ruleSep.setBackGroundColorOpacity then ruleSep:setBackGroundColorOpacity(105) end
            ruleSep:setTouchEnabled(false)

            local balLbl = ui.label(card, item.balance, 20, cardH - 84, 26, ui.gold)
            balLbl:setAnchorPoint(cc.p(0, 0.5))
            fitLabelWidth(balLbl, 178)

            local subStatLbl = ui.label(card, item.subStat, cardW - 18, cardH - 84, 13, ui.theme.lightMuted)
            subStatLbl:setAnchorPoint(cc.p(1, 0.5))
            fitLabelWidth(subStatLbl, 96)

            local d1 = ui.label(card, item.desc1, 20, 104, 14, ui.theme.lightMuted)
            d1:setAnchorPoint(cc.p(0, 0.5))
            fitLabelWidth(d1, cardW - 36)

            local d2 = ui.label(card, item.desc2, 20, 81, 14, ui.theme.lightMuted)
            d2:setAnchorPoint(cc.p(0, 0.5))
            fitLabelWidth(d2, cardW - 36)

            local acts = item.actions or {}
            if #acts == 1 then
                ui.button(card, acts[1][1], cardW - 40, 38, cardW / 2, 34, acts[1][2], acts[1][3])
            elseif #acts >= 2 then
                local btnW = math.floor((cardW - 40 - 12) / 2)
                ui.button(card, acts[1][1], btnW, 38, 20 + btnW / 2, 34, acts[1][2], acts[1][3])
                ui.button(card, acts[2][1], btnW, 38, cardW - 20 - btnW / 2, 34, acts[2][2], acts[2][3])
            end
        end
    end

    local function fetchLatest()
        if loading or not alive or not cct or not cct.createHttRq or not HttpAddr then return end
        loading = true
        statusHint:setString("正在同步余额…")
        local uid = USER_INFO and USER_INFO.uid
        local endpoint = PURE_JAVA_HALL and "/wallet/summary" or "/roomCard/queryRoomCardCount"
        cct.createHttRq({
            url = HttpAddr .. endpoint,
            date = {userId = uid},
            type_ = "POST",
            isshowfailTip = false,
            onFailure = function()
                loading = false
                if alive then statusHint:setString("网络繁忙，显示本地缓存余额") end
            end,
            callBack = function(reply)
                loading = false
                if not alive or (USER_INFO and USER_INFO.uid ~= uid) then return end
                local ok, body = pcall(json.decode, reply and reply.netData)
                if ok and type(body) == "table" and tostring(body.returnCode) == "0" and type(body.data) == "table" then
                    USER_INFO = USER_INFO or {}
                    for _, key in ipairs({"cardCount", "gold", "repositoryMony", "chips", "owerIncome", "goldCount", "points", "yaoqingRoomcards"}) do
                        if body.data[key] ~= nil then
                            USER_INFO[key] = tonumber(body.data[key]) or 0
                        end
                    end
                    if g_hallMainLayer and g_hallMainLayer.updateGold then
                        pcall(function() g_hallMainLayer:updateGold() end)
                    end
                    statusHint:setString("实时余额已同步")
                    renderCards()
                else
                    statusHint:setString("")
                end
            end,
        })
    end

    ui.button(stage, "刷新", 88, 36, w - 118, headerY, fetchLatest)
    renderCards()
    if PURE_JAVA_HALL then fetchLatest() end
end

-- 打开「大厅服务」聚合入口弹窗：分为「账户与资产」与「活动与客服」两大分组
function M.services(parent, ui)
    local root, stage, w, h = modal(parent, "hallServices", "大厅服务", "账户资产、活动与在线客服", ui, 980, 648)
    if not root then return end

    local groups = {
        {
            title = "账户与资产",
            tag = "8 项资产与安全服务",
            accent = ui.theme.accent,
            y = 270,
            height = 292,
            cols = 4,
            cardH = 92,
            pages = {
                {"我的资产", "全部余额与用途说明", "wallet", true, function() M.assets(parent, ui) end},
                {"兑换筹码", "1200金币兑1000筹码", "chips", true, function() require("hall.ChipPurchase").open(parent, ui) end},
                {"保险柜", "闲置金币免费存取", "safebox", false, SafeBoxScene_filePath, "showScene"},
                {"领取收益", "房主返利提取金币", "income", false, GetMoneyScene_filePath, "showScene"},
                {"房卡转赠", "转赠好友建房房卡", "gift", false, Gift_filePath, "showGiftScene", 1},
                {"金币转赠", "转赠好友钱包金币", "gift", false, Gift_filePath, "showGiftScene", 2},
                {"积分商城", "积分兑礼凭码核销", "market", false, Marketce_filePath, "showMarketScene"},
                {"账号安全", "用户名与微信绑定", "account", false, function() require("hall.login.AccountSecurityView").openAccountCenter(parent) end},
            },
        },
        {
            title = "活动与客服",
            tag = "6 项活动与客服工单入口",
            accent = ui.gold,
            y = 18,
            height = 238,
            cols = 3,
            cardH = 74,
            pages = {
                {"奖池报名", "在线赛事实时报名", "award", false, function() M.awards(parent, ui) end},
                {"任务奖励", "活跃任务领房卡礼", "mission", false, MissionScene_filePath, "showScene"},
                {"好友推荐", "邀约好友绑码领奖", "recommend", false, Recommend_filePath, "showView"},
                {"代理服务", "代理资格查询登记", "agent", false, "hall.scene.market.AgentEnrollment", "showScene"},
                {"在线客服", "实时咨询 · 客服在线解答", "support", true, function() require("hall.HallSupport").open(parent, ui, "chat") end},
                {"提交工单", "问题申诉 · 进度随时查询", "ticket", true, function() require("hall.HallSupport").open(parent, ui, "submit") end},
            },
        },
    }

    local trayW = w - 56 -- 924
    for _, group in ipairs(groups) do
        local tray = createSurface(stage, "inset", trayW, group.height, 28, group.y, cc.p(0, 0), 1)
        if not tray then
            local frame = ui.box(stage, trayW, group.height, 28, group.y, ui.theme.darkEdge)
            tray = ui.box(frame, trayW - 2, group.height - 2, 1, 1, ui.rail)
        end
        local headerY = group.height - 28
        ui.box(tray, 4, 20, 22, headerY - 10, group.accent):setTouchEnabled(false)
        local gTitle = ui.label(tray, group.title, 36, headerY, 21, ui.gold)
        gTitle:setAnchorPoint(cc.p(0, 0.5))
        if gTitle.setFontName then gTitle:setFontName(ui.theme.titleFont) end
        local gTag = ui.label(tray, group.tag, trayW - 24, headerY, 14, ui.theme.lightMuted)
        gTag:setAnchorPoint(cc.p(1, 0.5))
        ui.box(tray, trayW - 44, 1, 22, group.height - 52, ui.theme.darkEdge):setTouchEnabled(false)

        local padX, gapX, gapY = 22, 14, 14
        local cols = group.cols
        local cardW = math.floor((trayW - padX * 2 - gapX * (cols - 1)) / cols)
        local rows = math.ceil(#group.pages / cols)
        local topRowY = group.height - 64 - group.cardH
        for idx, page in ipairs(group.pages) do
            local r = math.floor((idx - 1) / cols)
            local c = (idx - 1) % cols
            local cx = padX + c * (cardW + gapX)
            local cy = rows == 1 and 20 or (topRowY - r * (group.cardH + gapY))
            serviceCard(tray, ui, cx, cy, cardW, group.cardH, page[1], page[2], page[3], page[4], function()
                root:removeFromParent()
                if type(page[5]) == "function" then
                    page[5]()
                else
                    local view = require(page[5])
                    view[page[6]](view, page[7])
                end
            end)
        end
    end
end

-- 打开「奖池活动」弹窗：支持分页浏览在线赛事并实时报名
function M.awards(parent, ui)
    local root, stage, w, h, headerY = modal(parent, "awardPools", "奖池活动", "在线赛事与实时报名", ui, 960, 560)
    if not root then return end
    local content = createSurface(stage, "inset", w - 56, 398, 28, 72, cc.p(0, 0), 1)
    if not content then
        content = ui.box(stage, w - 56, 398, 28, 72, ui.felt)
    end
    local message = ui.label(stage, "", w / 2, 36, 18, ui.gold)
    local cursors = {"0"}
    local alive, busy = true, false
    local refresh, render
    root:registerScriptHandler(function(event) if event == "exit" then alive = false end end)

    local function request(path, form, done)
        if busy or not alive then return end
        busy = true
        cct.createHttRq({url = HttpAddr .. path, date = form, type_ = "POST", isshowfailTip = false,
            onFailure = function()
                busy = false
                if alive then message:setString("网络异常，请刷新查看报名状态") end
            end,
            callBack = function(reply)
                busy = false
                if not alive then return end
                local ok, res = pcall(json.decode, reply and reply.netData)
                if not ok or type(res) ~= "table" then
                    message:setString("回执读取失败，请刷新")
                elseif tostring(res.returnCode) ~= "0" then
                    message:setString(res.error or "请求失败，请刷新")
                else
                    done(res.data)
                end
            end})
    end

    refresh = function(cursor, page)
        message:setString("正在加载活动…")
        request("/game/awardPools", {before = cursor}, function(data)
            cursors[page] = cursor
            while #cursors > page do table.remove(cursors) end
            message:setString("")
            render(data)
        end)
    end

    render = function(data)
        content:removeAllChildren()
        local cw = w - 56
        local pools = (type(data) == "table" and type(data.pools) == "table") and data.pools or {}
        if #pools == 0 then
            ui.label(content, "当前没有开放报名的活动", cw / 2, 220, 22, ui.theme.lightMuted)
        end
        for i, pool in ipairs(pools) do
            local y = 314 - (i - 1) * 78
            local rowBody = createSurface(content, "card-dark", cw - 28, 68, 14, y, cc.p(0, 0), 2)
            if not rowBody then
                local rowFrame = ui.box(content, cw - 28, 68, 14, y, ui.theme.darkEdge)
                rowBody = ui.box(rowFrame, cw - 30, 66, 1, 1, ui.rail)
            end
            ui.box(rowBody, 4, 42, 14, 13, ui.gold):setTouchEnabled(false)
            local title = ui.label(rowBody, tostring(pool.title or "赛事活动"), 30, 44, 22, ui.gold)
            title:setAnchorPoint(cc.p(0, 0.5))
            title:setContentSize(cc.size(610, 30))
            local detail = ui.label(rowBody, "玩法 " .. tostring(pool.gameId or "-") .. "    ·    截止 " .. tostring(pool.endsAt or "待定"), 30, 19, 16, ui.theme.lightMuted)
            detail:setAnchorPoint(cc.p(0, 0.5))
            if tonumber(pool.enrolled) == 1 then
                ui.label(rowBody, "已报名", cw - 110, 34, 19, ui.gold)
            else
                ui.button(rowBody, "报名", 124, 42, cw - 110, 34, function()
                    request("/game/applyGameAwardPool", {poolId = pool.poolId, gameId = pool.gameId}, function()
                        pool.enrolled = 1
                        render(data)
                        message:setString("报名成功")
                    end)
                end, "primary")
            end
        end
        local page = #cursors
        if page > 1 then ui.button(content, "上一页", 112, 38, cw / 2 - 140, 26, function() refresh(cursors[page - 1], page - 1) end) end
        if type(data) == "table" and data.hasMore and #pools > 0 and pools[#pools].poolId then
            ui.button(content, "下一页", 112, 38, cw / 2 + 140, 26, function() refresh(pools[#pools].poolId, page + 1) end)
        end
    end

    ui.button(stage, "刷新", 92, 38, w - 122, headerY, function() refresh(cursors[#cursors], #cursors) end)
    refresh("0", 1)
end

return M

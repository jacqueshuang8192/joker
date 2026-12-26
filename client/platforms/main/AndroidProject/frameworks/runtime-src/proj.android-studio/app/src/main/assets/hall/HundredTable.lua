-- 两种经典/拼庄桌共用同一游戏钱包。请求编号在网络发送前落盘，重开大厅后仍可确认。
local M = {}
local titles={[101]="百人龙虎",[102]="百人神兽",[9103]="百家乐"}
local areas={[101]={"龙","虎","和"},[102]={"青龙","白虎","朱雀","玄武"},[9103]={"庄","闲","和","庄对","闲对"}}
local oddsMap={
    [101]={"1 赔 1","1 赔 1","1 赔 6"},
    [102]={"青龙门","白虎门","朱雀门","玄武门"},
    [9103]={"1 赔 1","1 赔 1","1 赔 8","1 赔 11","1 赔 11"},
}
local matColors={
    [101]={"crimson","sapphire","emerald"},
    [102]={"emerald","slate","crimson","plum"},
    [9103]={"crimson","sapphire","emerald","slate","plum"},
}
local fallbackRGB={
    crimson=cc.c3b(114, 28, 32), sapphire=cc.c3b(24, 54, 96), emerald=cc.c3b(18, 76, 60),
    slate=cc.c3b(54, 62, 74), plum=cc.c3b(64, 34, 76), win=cc.c3b(136, 94, 28),
}
local hundredBase = "hall/res/qiangyun/hundred/"
local serviceBase = "hall/res/qiangyun/service/"
local gameBase = "hall/res/qiangyun/game/"
local crestPath = "hall/res/hallMain/image/qiangyun/header-crest.png"
local insets9 = cc.rect(24, 24, 48, 48)
local function points(n) return string.format("%.2f",(n or 0)/100) end

local function hasFile(path)
    if not (cc and cc.FileUtils and cc.FileUtils.getInstance) then return false end
    local ok, exists = pcall(function() return cc.FileUtils:getInstance():isFileExist(path) end)
    return ok and exists == true
end

local function dragonTigerWinner(cards)
    if not cards or #cards < 2 then return nil end
    local function rank(c)
        if c == 78 then return 14 elseif c == 79 then return 15 end
        local p = c % 16
        return p == 1 and 1 or p
    end
    local a, b = rank(cards[1]), rank(cards[2])
    if a > b then return 1, "龙赢"
    elseif b > a then return 2, "虎赢"
    else return 3, "和局" end
end

-- 百人神兽（102）：cards = {庄, 青龙, 白虎, 朱雀, 玄武}；同点按方<梅<红<黑比花色，严格对齐 HundredPlayerCards.beasts
local function beastWinners(cards)
    if not cards or #cards < 5 then return {}, nil end
    local house = cards[1]
    local hr, hs = house % 16, math.floor(house / 16)
    local wins, labels = {}, {}
    local names4 = {"青龙", "白虎", "朱雀", "玄武"}
    for i = 1, 4 do
        local c = cards[i + 1]
        local r, s = c % 16, math.floor(c / 16)
        local w = (r == hr) and (s > hs) or (r > hr)
        wins[i] = w
        if w then labels[#labels + 1] = names4[i] end
    end
    local verdict
    if #labels == 0 then verdict = "庄家通杀"
    elseif #labels == 4 then verdict = "四门通赢"
    else verdict = table.concat(labels, "、") .. "胜出" end
    return wins, verdict
end

function M.addEntries(list,template,ui)
    local layouts={{101,101,102,102},{9103,9103}}
    for _,levels in ipairs(layouts) do
        local row=ui.menuRow(template)
        for i,level in ipairs(levels) do
            local kind=(i-1)%2+1
            local slot=row:getChildByName("btnGame"..i)
            local subtitle=kind==1 and "经典桌" or "拼庄桌"
            ui.menuTile(slot,titles[level],level==9103 and subtitle.." · 独立规则" or subtitle,function() M.open(g_hallMainLayer,level,kind,ui) end,"hundred")
        end
        list:pushBackCustomItem(row)
    end
end

function M.open(parent,level,kind,ui)
    if not parent or parent:getChildByName("hundredTable") then return end
    local tid=level*65536+kind
    local size=cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
    local root=ui.box(parent,size.width,size.height,0,0,ui.rail)
    root:setName("hundredTable"); root:setLocalZOrder(1200); root:setTouchEnabled(true)
    if ui.attachTableBg then ui.attachTableBg(root, size, "hundred") end

    local scale=math.min(size.width/960,size.height/540)
    local stage=ccui.Layout:create()
    stage:setContentSize(cc.size(960,540))
    stage:setPosition((size.width-960*scale)/2,(size.height-540*scale)/2)
    stage:setScale(scale)
    root:addChild(stage, 2)

    local darkBg = cc.c3b(28, 12, 16)
    local cardTrayBg = cc.c3b(44, 18, 24)
    local activeGold = cc.c3b(246, 210, 126)
    local warmIvory = cc.c3b(252, 242, 222)
    local winGreen = cc.c3b(118, 218, 152)
    local warnRed = cc.c3b(236, 106, 96)
    local paper = ui.theme and ui.theme.paper or cc.c3b(242, 232, 212)
    local lightMuted = ui.theme and ui.theme.lightMuted or cc.c3b(201, 192, 170)
    local hasImg = (ccui and ccui.ImageView and ccui.ImageView.create ~= nil)
    local hasMats = hasImg and hasFile(hundredBase .. "mat-crimson.png")
    local hasChips = hasImg and hasFile(hundredBase .. "chip-1.png")

    local suite = "crimson"
    local sbox = ui.surfaceBox and function(p,w,h,x,y,t,c,o,cap) return ui.surfaceBox(p,w,h,x,y,t,c,o,cap,suite) end
        or function(p,w,h,x,y,_,c,o) return ui.box(p,w,h,x,y,c,o) end
    local hbtn = function(p,t,w,h,x,y,a,st,tc) return ui.button(p,t,w,h,x,y,a,st,tc,suite) end
    local pill = ui.pillBadge or function(p,t,w,h,x,y,a,fs,tc)
        local n=ui.box(p,w,h,x-w/2,y-h/2,a and (ui.theme and ui.theme.accent or ui.rail) or cardTrayBg,235)
        ui.label(n,t,w/2,h/2,fs or 13,tc or activeGold)
        return n
    end

    if ui.fullWidthHeaderBg then
        ui.fullWidthHeaderBg(root, size, scale, darkBg, 50, "hundred")
    else
        ui.stageHeader(stage,titles[level].." · "..(kind==1 and "经典桌" or "拼庄桌"),darkBg)
    end

    local headerLayer = ccui.Layout:create()
    headerLayer:setContentSize(cc.size(960, 56))
    headerLayer:setPosition(0, 484)
    headerLayer:setTouchEnabled(false)
    stage:addChild(headerLayer, 5)

    local function drawHeader(rulesText)
        headerLayer:removeAllChildren()
        local cy = 31
        local titleX = 18
        if hasImg and hasFile(gameBase .. "hundred.png") then
            local icon = ccui.ImageView:create(gameBase .. "hundred.png")
            icon:ignoreContentAdaptWithSize(false)
            icon:setContentSize(cc.size(26, 26))
            icon:setPosition(26, cy)
            icon:setTouchEnabled(false)
            headerLayer:addChild(icon, 2)
            titleX = 46
        else
            ui.box(headerLayer, 3, 20, 14, cy - 10, ui.gold):setTouchEnabled(false)
            titleX = 24
        end
        local gTitle = titles[level] or "百人场"
        local tl = ui.label(headerLayer, gTitle, titleX, cy, 18, activeGold)
        tl:setAnchorPoint(cc.p(0, 0.5))
        local utfW = 0
        for ch in gTitle:gmatch("[%z\1-\127\194-\244][\128-\191]*") do
            utfW = utfW + (#ch >= 3 and 18 or 10)
        end
        local titleEnd = titleX + utfW
        pill(headerLayer, kind == 1 and "经典桌" or "拼庄桌", 58, 20, titleEnd + 36, cy, kind == 1 and "red" or "gold", 11, paper)
        ui.box(headerLayer, 1, 16, titleEnd + 72, cy - 8, ui.gold, 150):setTouchEnabled(false)

        if rulesText and rulesText ~= "" then
            local rx = titleEnd + 82
            local rw = math.max(300, 844 - rx)
            local ruleFs = #rulesText > 150 and 10 or 11
            local rulePill = sbox(headerLayer, rw, 30, rx, cy - 15, "inset", darkBg, 195)
            local terms = ui.label(rulePill, rulesText, rw / 2, 15, ruleFs, activeGold)
            terms:setTextAreaSize(cc.size(rw - 16, 26))
            if terms.setTextHorizontalAlignment and cc.TEXT_ALIGNMENT_CENTER then
                terms:setTextHorizontalAlignment(cc.TEXT_ALIGNMENT_CENTER)
            end
            if terms.setTextVerticalAlignment and cc.VERTICAL_TEXT_ALIGNMENT_CENTER then
                terms:setTextVerticalAlignment(cc.VERTICAL_TEXT_ALIGNMENT_CENTER)
            end
            terms:setTouchEnabled(false)
        end

        hbtn(headerLayer, "返回大厅", 88, 30, 898, cy, function() root:removeFromParent() end, "header")
    end
    drawHeader(nil)

    local panel=ccui.Layout:create()
    panel:setContentSize(cc.size(936,468))
    panel:setPosition(12,16)
    stage:addChild(panel, 2)

    local msgBar = sbox(stage, 440, 24, 260, 1, "inset", darkBg, 225)
    local msg=ui.label(stage,"",480,13,13,activeGold)
    msg:setTouchEnabled(false)
    local function setMsg(text)
        msg:setString(text or "")
        msgBar:setVisible(text ~= nil and text ~= "")
    end
    setMsg("")

    -- 上区阵营徽标（圆润跑道胶囊，色彩与下方对应押注垫呼应且无角花杂线）
    local function sideTag(parent, text, w, h, cx, cy, colorKey, fs)
        local badgeStyle = colorKey == "crimson" and "red"
            or (colorKey == "emerald" and "green"
            or (colorKey == "win" and "gold" or "dark"))
        return pill(parent, text, w, h, cx, cy, badgeStyle, fs or 14, warmIvory)
    end

    -- 圆形筹码选择键（翡翠1分 / 宝蓝10分 / 朱砂金100分，紧致金环不顶底坞边线）
    local function chipButton(parent, value, texName, x, y, selected, onClick)
        local d = 68
        local lift = selected and 2 or 0
        local boxD = d + 14
        local node = ccui.Layout:create()
        node:setContentSize(cc.size(boxD, boxD))
        node:setPosition(x - boxD / 2, y - boxD / 2 + lift)
        parent:addChild(node, selected and 5 or 2)
        local cx, cy = boxD / 2, boxD / 2
        if hasChips and hasFile(hundredBase .. texName) then
            if selected and hasFile(hundredBase .. "chip-glow.png") then
                local halo = ccui.ImageView:create(hundredBase .. "chip-glow.png")
                halo:ignoreContentAdaptWithSize(false)
                halo:setContentSize(cc.size(boxD, boxD))
                halo:setPosition(cx, cy)
                halo:setTouchEnabled(false)
                node:addChild(halo, 0)
            end
            local chipImg = ccui.ImageView:create(hundredBase .. texName)
            chipImg:ignoreContentAdaptWithSize(false)
            chipImg:setContentSize(cc.size(d, d))
            chipImg:setPosition(cx, cy)
            chipImg:setTouchEnabled(false)
            node:addChild(chipImg, 1)
            local shortVal = tostring(math.floor(value / 100))
            local numSize = value >= 10000 and 15 or (value >= 1000 and 17 or 19)
            local numLbl = ui.label(node, shortVal, cx, cy + 5, numSize, warmIvory)
            numLbl:setLocalZOrder(2); numLbl:setTouchEnabled(false)
            local unitLbl = ui.label(node, "分", cx, cy - 11, 11, activeGold)
            unitLbl:setLocalZOrder(2); unitLbl:setTouchEnabled(false)
            node:setTouchEnabled(true)
            node:addTouchEventListener(function(sender, event)
                local touch = ccui.TouchEventType
                local down = event == touch.began or (event == touch.moved and sender:isHighlighted())
                chipImg:setScale(down and 0.93 or 1)
            end)
            node:addClickEventListener(onClick)
        else
            hbtn(parent, points(value) .. " 分", 112, 42, x, y, onClick, selected and "selected")
            node:removeFromParent()
        end
    end

    -- 赌场彩色押注垫（九宫格烫金红/蓝/绿/灰/紫绒垫，支持点击回弹与开牌胜出高亮）
    local function bettingMat(parent, areaIdx, name, oddsText, colorKey, totalVal, ownVal, w, h, cx, cy, clickable, isWinner, onBet)
        local node = ccui.Layout:create()
        node:setContentSize(cc.size(w, h))
        node:setPosition(cx - w / 2, cy - h / 2)
        parent:addChild(node, isWinner and 4 or 2)

        local matImg, normalTex, downTex
        if hasMats then
            local key = isWinner and "win" or colorKey
            normalTex = hundredBase .. "mat-" .. key .. ".png"
            downTex = hundredBase .. "mat-" .. (isWinner and "win" or (colorKey .. "-down")) .. ".png"
            matImg = ccui.ImageView:create(normalTex)
            matImg:setScale9Enabled(true)
            matImg:setCapInsets(insets9)
            matImg:setContentSize(cc.size(w, h))
            matImg:setPosition(w / 2, h / 2)
            matImg:setTouchEnabled(false)
            node:addChild(matImg, 0)
        else
            ui.box(node, w, h, 0, 0, fallbackRGB[isWinner and "win" or colorKey] or darkBg, 235):setTouchEnabled(false)
        end

        -- 顶部大号主称号 + 赔率 + 胜出角标
        local titleY = h - 30
        local titleSize = w >= 240 and 28 or (w >= 200 and 24 or 21)
        local titleLbl = ui.label(node, name, w / 2, titleY, titleSize, isWinner and cc.c3b(255, 253, 246) or activeGold)
        titleLbl:setLocalZOrder(2); titleLbl:setTouchEnabled(false)

        if isWinner then
            local wb = pill(node, "胜出", 48, 20, w - 30, h - 17, true, 12, activeGold)
            wb:setLocalZOrder(3)
        end
        if oddsText and oddsText ~= "" then
            local ob = ui.label(node, oddsText, w / 2, h - 55, 13, isWinner and cc.c3b(255, 246, 214) or lightMuted)
            ob:setLocalZOrder(2); ob:setTouchEnabled(false)
        end

        -- 中间总注额（精确保留 "龙  0.00" 文案以兼容回归测试点击定位）
        local potW = math.min(w - 22, 188)
        local potBar = sbox(node, potW, 30, (w - potW) / 2, 44, "inset", darkBg, 220)
        potBar:setLocalZOrder(2)
        local potLbl = ui.label(potBar, name .. "  " .. points(totalVal), potW / 2, 15, w >= 200 and 16 or 14, warmIvory)
        potLbl:setTouchEnabled(false)

        -- 底部我的下注槽（暖檀嵌槽，彻底消除冷蓝底条）
        local ownW = math.min(w - 26, 176)
        local ownBar = sbox(node, ownW, 26, (w - ownW) / 2, 12, "inset", darkBg, 225)
        ownBar:setLocalZOrder(2)
        if ownVal > 0 and hasChips and hasFile(hundredBase .. "chip-100.png") then
            local miniChip = ccui.ImageView:create(hundredBase .. "chip-100.png")
            miniChip:ignoreContentAdaptWithSize(false)
            miniChip:setContentSize(cc.size(18, 18))
            miniChip:setPosition(16, 13)
            miniChip:setTouchEnabled(false)
            ownBar:addChild(miniChip, 2)
        end
        local ownLbl = ui.label(ownBar, "我已下 " .. points(ownVal), ownW / 2 + (ownVal > 0 and 6 or 0), 13, 13, ownVal > 0 and activeGold or lightMuted)
        ownLbl:setTouchEnabled(false)

        if clickable and onBet then
            node:setTouchEnabled(true)
            node:addTouchEventListener(function(sender, event)
                local touch = ccui.TouchEventType
                local down = event == touch.began or (event == touch.moved and sender:isHighlighted())
                if matImg then
                    matImg:loadTexture(down and downTex or normalTex)
                    matImg:setScale9Enabled(true)
                    matImg:setCapInsets(insets9)
                    matImg:setContentSize(cc.size(w, h))
                    matImg:setScale(down and 0.98 or 1)
                end
            end)
            node:addClickEventListener(onBet)
        end
        return node
    end

    local store=cc.UserDefault:getInstance()
    local cacheKey="hundredOrder."..USER_INFO.uid.."."..tid
    local saved=store:getStringForKey(cacheKey,"")
    local okOrder, decodedOrder = false, nil
    if saved ~= "" then okOrder, decodedOrder = pcall(json.decode, saved) end
    local order = (okOrder and type(decodedOrder) == "table") and decodedOrder or nil
    local alive,busy,pollInFlight,latestSeq,pollFailures,state,stake=true,false,false,0,0,nil,100
    local render,send,history,historyIndex
    historyIndex=1
    local function remember(nextOrder)
        order=nextOrder
        store:setStringForKey(cacheKey,order and json.encode(order) or "")
        store:flush()
    end
    send=function(action,params,isPoll)
        -- 后台 2 秒状态轮询独立使用 pollInFlight，绝不阻塞玩家下注/上下庄，且迟到轮询回包不会覆盖最新操作结果
        if not alive or busy or (isPoll and pollInFlight) then return end
        if isPoll then pollInFlight=true else busy=true end
        latestSeq=latestSeq+1
        local seq=latestSeq
        local function finish()
            if isPoll then pollInFlight=false else busy=false end
            return alive and seq==latestSeq
        end
        local form={tid=tid}
        for k,v in pairs(params or {}) do form[k]=v end
        cct.createHttRq({url=HttpAddr.."/hundredTable/"..action,date=form,type_="POST",encodeForm=true,isshowfailTip=false,
            onFailure=function()
                if finish() then
                    if not isPoll then
                        setMsg("网络中断，请重新确认订单或稍后刷新"); render()
                    else
                        pollFailures = pollFailures + 1
                        if pollFailures >= 2 then setMsg("网络波动，正在自动重连…") end
                    end
                end
            end,
            callBack=function(reply)
                if not finish() then return end
                local ok, res = pcall(json.decode, reply and reply.netData)
                res = (ok and type(res) == "table") and res or {}
                if tostring(res.returnCode)=="0" then
                    pollFailures = 0
                    if isPoll then setMsg("") end
                    if action=="bet" then remember(nil); setMsg("订单已确认") end
                    if action=="history" then
                        history = (type(res.data) == "table" and type(res.data.rounds) == "table") and res.data.rounds or {}
                        historyIndex = 1
                    elseif type(res.data) == "table" then
                        state = res.data
                        if order and type(state) == "table" and state.round ~= nil and order.round ~= nil and tostring(order.round) ~= tostring(state.round) then
                            remember(nil)
                        end
                        if USER_INFO and type(state) == "table" and tonumber(state.chips) then
                            USER_INFO.chips = tonumber(state.chips)
                        end
                    end
                else
                    if action=="bet" and tostring(res.returnCode)=="1" and res.error then remember(nil) end
                    if not isPoll then
                        setMsg(res.error or "请重新登录后查询")
                    end
                end
                render()
            end})
    end
    render=function()
        panel:removeAllChildren()
        if history then
            drawHeader("最近二十局 · 历史开牌与个人结算明细")
            sbox(panel, 916, 452, 10, 8, "panel", darkBg, 245)
            ui.label(panel,"最近二十局",468,432,24,activeGold)
            if #history==0 then ui.label(panel,"本桌还没有已结算的牌局",468,244,20,paper) end
            for i=historyIndex,math.min(historyIndex+5,#history) do
                local r=history[i]
                local rowY = 380 - (i - historyIndex) * 50
                local rowBg = sbox(panel, 864, 42, 36, rowY - 21, "inset", cardTrayBg, 235)
                local note=r.delta and ("净分 "..points(r.delta)) or "未参与"
                local timeLbl = ui.label(rowBg, os.date("%H:%M:%S",math.floor((tonumber(r.closedAt) or 0)/1000)), 16, 21, 15, lightMuted)
                timeLbl:setAnchorPoint(cc.p(0, 0.5))
                if level == 9103 and r.bankerPoints ~= nil and r.playerPoints ~= nil then
                    pill(rowBg, "庄" .. tostring(r.bankerPoints) .. "点 / 闲" .. tostring(r.playerPoints) .. "点", 148, 24, 188, 21, "dark", 13, activeGold)
                    if ui.cardRow and r.cards and #r.cards > 0 then
                        ui.cardRow(rowBg, r.cards, level, 480, 21, 24, 34, 340, true)
                    else
                        ui.label(rowBg, ui.faces(r.cards, level), 480, 21, 15, paper)
                    end
                elseif ui.cardRow and r.cards and #r.cards > 0 then
                    ui.cardRow(rowBg, r.cards, level, 420, 21, 26, 36, 460, true)
                else
                    ui.label(rowBg, ui.faces(r.cards, level), 430, 21, 16, paper)
                end
                local netColor = (r.delta and r.delta > 0) and winGreen or ((r.delta and r.delta < 0) and warnRed or lightMuted)
                local netLbl = ui.label(rowBg, note, 846, 21, 16, netColor)
                netLbl:setAnchorPoint(cc.p(1, 0.5))
            end
            if historyIndex>1 then hbtn(panel,"上一页",115,38,300,38,function() historyIndex=historyIndex-6; render() end) end
            if historyIndex+5<#history then hbtn(panel,"下一页",115,38,630,38,function() historyIndex=historyIndex+6; render() end) end
            hbtn(panel,"返回牌桌",130,38,468,38,function() history=nil; render(); send("state") end,"primary")
            return
        end

        if not state then
            drawHeader(nil)
            ui.label(panel, busy and "正在连接牌桌…" or "牌桌连接失败，请点击重试", 468, 250, 22, gold)
            if not busy then
                hbtn(panel,"重新加载",152,42,468,192,function() send("state") end,"primary")
            end
            hbtn(panel,"近二十局",144,40,468,38,function() send("history") end)
            if order then hbtn(panel,"确认上笔订单",178,40,760,38,function() send("bet",order) end,"primary") end
            return
        end

        -- 1. 赔率规则直接融入顶部漆面顶栏（不再在牌桌内重复叠第二条长黑条）
        if state.rules then
            drawHeader(level == 9103 and state.rules or ("赔率 · " .. state.rules))
        elseif level == 9103 then
            drawHeader(nil)
            ui.label(panel,"等待本桌赔率",468,424,20,activeGold)
            hbtn(panel,"近二十局",144,40,468,38,function() send("history") end)
            return
        else
            drawHeader(nil)
        end

        local names = areas[level]
        local odds = oddsMap[level] or {}
        local colors = matColors[level] or {}
        local stageName = state.phase=="WAITING" and "等待玩家上庄" or state.phase=="SETTLED" and "本局已结算" or "接受下注"

        -- 2. 上区三联核心舞台 (y = 310..450, h = 140)：左庄家框 + 中发牌对决台 + 右我的筹码框
        -- 2a. 左侧庄家人物框 (x = 6..218, w = 212, h = 140，圆形水墨飞鹤金章头像 + 皇冠徽标)
        local bankerBox = sbox(panel, 212, 140, 6, 310, "panel", darkBg, 240)
        local bankerAvatar = hasFile("hall/res/qiangyun/table/avatar-1.png") and "hall/res/qiangyun/table/avatar-1.png" or crestPath
        if hasImg and hasFile(bankerAvatar) then
            local av = ccui.ImageView:create(bankerAvatar)
            av:ignoreContentAdaptWithSize(false); av:setContentSize(cc.size(54, 54)); av:setPosition(40, 99); av:setTouchEnabled(false)
            bankerBox:addChild(av, 2)
        end
        if hasImg and hasFile(gameBase .. "hundred.png") then
            local cr = ccui.ImageView:create(gameBase .. "hundred.png")
            cr:ignoreContentAdaptWithSize(false); cr:setContentSize(cc.size(20, 20)); cr:setPosition(60, 120); cr:setTouchEnabled(false)
            bankerBox:addChild(cr, 3)
        end
        local bTag = ui.label(bankerBox, state.retiring and "本局庄家（本局后下庄）" or "本局庄家", 74, 112, 12, state.retiring and activeGold or lightMuted)
        bTag:setAnchorPoint(cc.p(0, 0.5))
        local bankerNames={}
        for _,b in ipairs(state.bankers or {}) do
            local bNick = (type(b.nickName) == "string" and b.nickName ~= "") and b.nickName or nil
            bankerNames[#bankerNames+1]=(tonumber(b.uid)==999999999 and "系统坐庄" or (bNick or ("玩家 " .. tostring(b.uid))))
        end
        local bName = ui.label(bankerBox, #bankerNames>0 and table.concat(bankerNames,"、") or "待定", 74, 86, 16, activeGold)
        bName:setAnchorPoint(cc.p(0, 0.5))
        local qTray = sbox(bankerBox, 186, 34, 13, 16, "inset", cardTrayBg, 235)
        ui.label(qTray, "上庄队列  " .. tostring(#(state.queue or {})) .. " 人", 93, 17, 14, paper)

        -- 2b. 中央发牌对决台 (x = 226..710, w = 484, h = 140)
        local arena = sbox(panel, 484, 140, 226, 310, "panel", darkBg, 240)
        local winAreaIdx, dtVerdict = nil, nil
        local bacVerdict = nil
        local beastWins, beastVerdict = {}, nil
        if level == 101 then
            local c1 = (state.phase == "SETTLED" and state.cards and state.cards[1]) or 0
            local c2 = (state.phase == "SETTLED" and state.cards and state.cards[2]) or 0
            if state.phase == "SETTLED" and state.cards then
                winAreaIdx, dtVerdict = dragonTigerWinner(state.cards)
            end
            sideTag(arena, "龙", 64, 26, 62, 92, "crimson", 16)
            ui.label(arena, c1 == 0 and "待翻牌" or ui.faces({c1}, level), 62, 52, 13, lightMuted)
            if ui.cardView then
                ui.cardView(arena, c1, level, 72, 98, 152, 70, nil, false)
            end
            -- 中央 VS / 胜负徽章
            if hasImg and hasFile(hundredBase .. "vs-medallion.png") then
                local vsImg = ccui.ImageView:create(hundredBase .. "vs-medallion.png")
                vsImg:ignoreContentAdaptWithSize(false)
                vsImg:setContentSize(cc.size(62, 62))
                vsImg:setPosition(242, 70)
                vsImg:setTouchEnabled(false)
                arena:addChild(vsImg, 2)
            end
            local vsLbl = ui.label(arena, dtVerdict or "VS", 242, 70, dtVerdict and 16 or 20, activeGold)
            vsLbl:setLocalZOrder(3)
            if ui.cardView then
                ui.cardView(arena, c2, level, 72, 98, 332, 70, nil, false)
            end
            sideTag(arena, "虎", 64, 26, 422, 92, "sapphire", 16)
            ui.label(arena, c2 == 0 and "待翻牌" or ui.faces({c2}, level), 422, 52, 13, lightMuted)
        elseif level == 9103 then
            local bCards = (state.phase == "SETTLED" and state.bankerCards) or {0, 0}
            local pCards = (state.phase == "SETTLED" and state.playerCards) or {0, 0}
            local bPts = state.phase == "SETTLED" and state.bankerPoints ~= nil and (" · " .. tostring(state.bankerPoints) .. "点") or ""
            local pPts = state.phase == "SETTLED" and state.playerPoints ~= nil and (" · " .. tostring(state.playerPoints) .. "点") or ""
            if state.phase == "SETTLED" and state.bankerPoints ~= nil and state.playerPoints ~= nil then
                bacVerdict = state.bankerPoints == state.playerPoints and "和局" or (state.bankerPoints > state.playerPoints and "庄赢" or "闲赢")
                winAreaIdx = state.bankerPoints == state.playerPoints and 3 or (state.bankerPoints > state.playerPoints and 1 or 2)
            end
            sideTag(arena, "庄" .. bPts, 108, 24, 104, 118, "crimson", 14)
            if ui.cardRow then ui.cardRow(arena, bCards, level, 104, 56, 54, 76, 184, false) end
            if hasImg and hasFile(hundredBase .. "vs-medallion.png") then
                local vsImg = ccui.ImageView:create(hundredBase .. "vs-medallion.png")
                vsImg:ignoreContentAdaptWithSize(false); vsImg:setContentSize(cc.size(52, 52)); vsImg:setPosition(242, 62); vsImg:setTouchEnabled(false)
                arena:addChild(vsImg, 2)
            end
            local vsLbl = ui.label(arena, bacVerdict or "VS", 242, 62, bacVerdict and 15 or 18, activeGold)
            vsLbl:setLocalZOrder(3)
            sideTag(arena, "闲" .. pPts, 108, 24, 380, 118, "sapphire", 14)
            if ui.cardRow then ui.cardRow(arena, pCards, level, 380, 56, 54, 76, 184, false) end
        else
            -- 百人神兽 5 门牌台（色彩与下方青龙/白虎/朱雀/玄武押注垫一一呼应，结算逐门标注胜负）
            if state.phase == "SETTLED" and state.cards and #state.cards >= 5 then
                beastWins, beastVerdict = beastWinners(state.cards)
            end
            local slotDefs = {
                {title = "庄",   color = nil},
                {title = "青龙", color = "emerald"},
                {title = "白虎", color = "slate"},
                {title = "朱雀", color = "crimson"},
                {title = "玄武", color = "plum"},
            }
            for i, sd in ipairs(slotDefs) do
                local cx = 242 + (i - 3) * 92
                if sd.color then
                    sideTag(arena, sd.title, 66, 22, cx, 118, sd.color, 13)
                else
                    pill(arena, sd.title, 66, 22, cx, 118, true, 13, activeGold)
                end
                local c = (state.phase == "SETTLED" and state.cards and state.cards[i]) or 0
                if ui.cardView then ui.cardView(arena, c, level, 56, 78, cx, 55, nil, false) end
                if i > 1 and state.phase == "SETTLED" and beastWins[i - 1] then
                    local bWin = pill(arena, "胜", 28, 18, cx + 22, 88, "gold", 11, paper)
                    bWin:setLocalZOrder(5)
                end
            end
        end

        -- 2c. 右侧我的筹码与状态框 (x = 718..930, w = 212, h = 140)
        local walletBox = sbox(panel, 212, 140, 718, 310, "panel", darkBg, 240)
        pill(walletBox, stageName, 142, 26, 106, 114, state.phase == "OPEN" and "red" or "gold", 14, warmIvory)
        if hasImg and hasFile(serviceBase .. "chips.png") then
            local ci = ccui.ImageView:create(serviceBase .. "chips.png")
            ci:ignoreContentAdaptWithSize(false); ci:setContentSize(cc.size(30, 30)); ci:setPosition(34, 70); ci:setTouchEnabled(false)
            walletBox:addChild(ci, 2)
        end
        local wl = ui.label(walletBox, points(state.chips), 56, 70, 20, activeGold)
        wl:setAnchorPoint(cc.p(0, 0.5))
        hbtn(walletBox, "补充筹码", 70, 26, 170, 70, function()
            local host = root:getParent() or g_hallMainLayer
            if host then require("hall.ChipPurchase").open(host, ui) end
        end, "header")
        local minTray = sbox(walletBox, 186, 34, 13, 16, "inset", cardTrayBg, 235)
        ui.label(minTray, "上庄门槛  " .. points(state.minimum), 93, 17, 13, lightMuted)

        -- 3. 独立中腰提示 / 结算横幅带 (y = 262..298, 暖檀金边漆面铭牌，与上下区域零遮挡)
        local isOpen = (state.phase == "OPEN")
        if state.phase == "SETTLED" then
            local net = 0
            for _, r in ipairs(state.receipt or {}) do
                if tostring(r.uid) == tostring(USER_INFO.uid) then net = tonumber(r.turnBlc) or 0 end
            end
            local summaryPrefix = dtVerdict
                or beastVerdict
                or (bacVerdict and (bacVerdict .. (state.bankerPair and " · 庄对" or "") .. (state.playerPair and " · 闲对" or "")))
                or "本局已结算"
            local netStr = (net > 0 and "+" or "") .. points(net)
            local resBar = sbox(panel, 580, 36, 178, 262, "card-featured", darkBg, 248)
            ui.label(resBar, "★   " .. summaryPrefix .. "   ·   本局净分  " .. netStr .. "   ★", 290, 18, 17, net > 0 and winGreen or (net < 0 and warnRed or activeGold))
        elseif isOpen then
            if ui.potPlaque then
                ui.potPlaque(panel, "当前筹码  " .. points(stake) .. " 分   ·   点击下方任意押注区即可投注", 520, 30, 468, 280, false, 13, suite)
            else
                local guideBar = sbox(panel, 520, 28, 208, 266, "inset", darkBg, 225)
                ui.label(guideBar, "当前筹码  " .. points(stake) .. " 分   ·   点击下方任意押注区即可投注", 260, 14, 13, activeGold)
            end
        end

        -- 4. 中区彩色赌场押注垫 (y = 102..254, h = 152, cy = 178)
        local function doBet(areaIdx)
            if busy then return end
            if order then
                setMsg("上笔下注待确认，请先点击右下角「确认上笔订单」")
                return
            end
            local key = cacheKey .. ".seq"
            local n = store:getIntegerForKey(key, 0) + 1
            store:setIntegerForKey(key, n)
            local id = crypto.md5(table.concat({tostring(token), state.round, tostring(os.time()), tostring(n)}, ":"), false)
            remember({round = state.round, area = areaIdx, chips = stake, requestId = id})
            send("bet", order)
        end

        if isOpen or state.phase == "SETTLED" then
            if level == 101 then
                -- 龙(左, area=1) - 和(中, area=3) - 虎(右, area=2)，与上方 龙 VS 虎 发牌台精准垂直对齐
                local layout101 = {
                    {idx = 1, w = 324, cx = 170},
                    {idx = 3, w = 246, cx = 468},
                    {idx = 2, w = 324, cx = 766},
                }
                for _, item in ipairs(layout101) do
                    local i = item.idx
                    bettingMat(panel, i, names[i], odds[i], colors[i],
                        (state.totals or {})[i] or 0, (state.own or {})[i] or 0,
                        item.w, 152, item.cx, 178, isOpen, state.phase == "SETTLED" and winAreaIdx == i,
                        function() doBet(i) end)
                end
            else
                local count = #names
                local gap = count >= 5 and 10 or 12
                local matW = math.floor((920 - (count - 1) * gap) / count)
                local step = matW + gap
                for i, name in ipairs(names) do
                    local cx = 468 + (i - (count + 1) / 2) * step
                    local won = state.phase == "SETTLED" and (
                        winAreaIdx == i
                        or (level == 102 and beastWins[i] == true)
                        or (level == 9103 and i == 4 and state.bankerPair)
                        or (level == 9103 and i == 5 and state.playerPair)
                    )
                    bettingMat(panel, i, name, odds[i], colors[i],
                        (state.totals or {})[i] or 0, (state.own or {})[i] or 0,
                        matW, 152, cx, 178, isOpen, won,
                        function() doBet(i) end)
                end
            end
        else
            local waitBox = sbox(panel, 580, 100, 178, 128, "panel", darkBg, 232)
            ui.label(waitBox, "当前等待庄家入座", 290, 64, 21, activeGold)
            ui.label(waitBox, "点击左下角「申请上庄」或稍候系统自动开局", 290, 32, 14, lightMuted)
        end

        -- 5. 底部暖檀黑金操作坞 (y = 4..92, h = 88)：左古铜申请上庄 + 中圆形筹码选择 + 右暖檀近二十局/确认订单
        local dock = sbox(panel, 924, 88, 6, 4, "panel", darkBg, 238)
        local queued=false
        for _,uid in ipairs(state.queue or {}) do if uid==USER_INFO.uid or tostring(uid)==tostring(USER_INFO.uid) then queued=true end end
        hbtn(panel,queued and "申请下庄 / 退出排队" or "申请上庄",196,42,118,48,function()
            send(queued and "withdraw" or "apply")
        end,queued and false or "amber")

        -- 中央圆形筹码
        local chipDefs = {
            {val = 100,   tex = "chip-1.png"},
            {val = 1000,  tex = "chip-10.png"},
            {val = 10000, tex = "chip-100.png"},
        }
        local chipCenterX = order and 428 or 468
        local chipStep = order and 98 or 110
        for i, cd in ipairs(chipDefs) do
            local cx = chipCenterX + (i - 2) * chipStep
            chipButton(panel, cd.val, cd.tex, cx, 47, stake == cd.val, function()
                stake = cd.val
                render()
            end)
        end

        if order then
            hbtn(panel,"近二十局",118,40,680,48,function() send("history") end)
            hbtn(panel,"确认上笔订单",156,40,830,48,function() send("bet",order) end,"primary")
        else
            hbtn(panel,"近二十局",156,42,824,48,function() send("history") end)
        end
    end
    render(); send("state")
    local scheduler=cc.Director:getInstance():getScheduler()
    local timer
    timer=scheduler:scheduleScriptFunc(function()
        if not alive or (tolua and tolua.isnull and tolua.isnull(root)) then
            if timer then scheduler:unscheduleScriptEntry(timer); timer=nil end
            return
        end
        if not history then send("state",nil,true) end
    end,2,false)
    root:registerScriptHandler(function(event)
        if event=="exit" and alive then alive=false; if timer then scheduler:unscheduleScriptEntry(timer); timer=nil end end
    end)
end
return M

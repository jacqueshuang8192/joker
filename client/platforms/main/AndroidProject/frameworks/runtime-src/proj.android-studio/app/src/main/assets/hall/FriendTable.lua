-- 好友桌复用大厅会话。牌的可见范围和操作顺序由服务端决定。
local M = {}
local names = {[324]="斗地主", [325]="跑得快", [308]="红中麻将",[317]="欢乐金花",[360]="快乐三公",[365]="新十三水",
    [9324]="斗地主·明牌加倍",[9325]="双人跑得快",[9425]="三人飘分跑得快",
    [315]="牌九",[318]="推锅牌九",[368]="无限斗公牛",[369]="新余510K",[381]="泰和过炸",[397]="新化打炸",[383]="沅江千分",
    [342]="常德跑胡子",[345]="娄底放炮罚",[501]="汉寿跑胡子",[353]="邵阳剥皮",[359]="八一字牌",[374]="翻三皮",
    [375]="碰碰胡",[379]="沅江鬼胡子",[392]="溆浦跑胡子",[9342]="柳州字牌",[388]="荆楚花牌",[384]="96扑克",
    [329]="柳州麻将",[320]="长沙麻将",[371]="新余麻将",[358]="沅江麻将",[366]="梅州红中宝",[389]="戳虾子麻将",[391]="溆浦老牌"}
local setup = {
    [324]="三人，首局房主首叫，可叫1或3。每席可抢一次，每抢翻倍。本桌约定：火箭最大，只有四张炸弹翻倍。",
    [325]="三人各16张，黑桃三首发，必须跟牌。剩1张免牌分，关门付32分，有效炸弹每家付10分。",
    [308]="四人万条筒，可碰杠、七对及一炮多响。房主选择红中、抓鸟规则后开桌。"
}
local theme = require("hall.Theme")
local font, paper, ink = theme.font, theme.paper, theme.ink
local felt, rail, gold = theme.surface, theme.ink, theme.brass
local cinnabar, copper, mutedBorder = theme.accent, theme.line, theme.raised
local jadeDark = cc.c3b(16, 30, 38)
local jadePanel = cc.c3b(20, 38, 47)
local activeGold = cc.c3b(244, 206, 120)
local warnRed = cc.c3b(232, 102, 92)
local winGreen = cc.c3b(118, 214, 150)
local cardIvory = cc.c3b(250, 244, 232)
local cardRed = cc.c3b(192, 42, 42)
local dominoInk = cc.c3b(26, 28, 34)
local skinBase = "hall/res/qiangyun/popup/"
local tableSkinBase = "hall/res/qiangyun/table/"
local crestPath = "hall/res/hallMain/image/qiangyun/header-crest.png"
local insets9 = cc.rect(24, 24, 48, 48)
local pillInsets9 = cc.rect(22, 12, 52, 24)
local tableBadgeCap = cc.rect(14, 10, 36, 8)
local potPlaqueCap = cc.rect(18, 10, 244, 16)

local independent={{317,360,365,368},{315,318,369,381},{397,383},{9324,9325,9425},{329,320,371,358},{366,389,391},
    {342,345,501,353},{359,374,375,379},{392,9342,388,384}}
local mahjong={[308]=true,[329]=true,[320]=true,[371]=true,[358]=true,[366]=true,[389]=true,[391]=true}
local word={[342]=true,[345]=true,[501]=true,[353]=true,[359]=true,[374]=true,[375]=true,[379]=true,[392]=true,[9342]=true}
local small={"一","二","三","四","五","六","七","八","九","十"}
local large={"壹","贰","叁","肆","伍","陆","柒","捌","玖","拾"}
local flower={"孔","己","化","千","土","子","上","大","人","可","知","礼"}
local domino={"天","地","人","鹅","梅","长三","板凳","斧头","红头","高脚","零霖","杂九","杂八","杂七","杂五","丁三","猴六"}
local phases = {DOUBLE="选择倍率",FLOAT="选择飘分",POT="庄家决定",BET="下注",GRAB="抢庄",REVEAL="亮牌",ARRANGE="摆道",WAITING="等待入座", CALL="叫地主", ROB="抢地主", PLAY="出牌", DISCARD="摸打", CLAIM="响应弃牌", INTERMISSION="局间结算", FINISHED="牌桌结算", CLOSED="牌桌已解散"}
local verbs = {normal="普通",double="暗加倍",openDouble="明牌四倍",float0="不飘",float1="飘1分",float2="飘2分",split="选两张配门",continuePot="留庄",refill="续锅",cut="切锅",sitOut="本手旁观",chi="吃牌",look="看牌",fold="弃牌",call="跟注",raise="加注",allIn="火拼",matchAll="跟火拼",
    compare1="比1座",compare2="比2座",compare3="比3座",grab0="不抢",grab1="抢1倍",grab2="抢2倍",grab3="抢3倍",
    stake1="押1分",stake2="押2分",reveal="亮牌",front="放入头道",middle="放入中道",call1="叫 1 倍", call3="叫 3 倍", rob="抢地主", decline="不叫 / 不抢", play="出牌", pass="过牌",
    auto="代出", discard="打出", win="胡牌", pong="碰", kong="开杠", exposedKong="明杠", skip="过"}
local primaryActions = {play=true,call3=true,rob=true,discard=true,win=true,reveal=true,front=true,middle=true,split=true,raise=true,allIn=true,matchAll=true,openDouble=true}
local passiveActions = {pass=true,decline=true,fold=true,skip=true,auto=true,cut=true,sitOut=true,grab0=true,float0=true,normal=true}
local selectActions = {play=true,discard=true,kong=true,chi=true,front=true,middle=true,split=true}

local function hasRuntimeFile(path)
    if not (cc and cc.FileUtils and cc.FileUtils.getInstance) then return false end
    local ok, exists = pcall(function() return cc.FileUtils:getInstance():isFileExist(path) end)
    return ok and exists == true
end

local skinReady = nil
local function hasSkinAssets()
    if skinReady ~= nil then return skinReady end
    skinReady = (ccui and ccui.ImageView and ccui.ImageView.create ~= nil)
        and hasRuntimeFile(skinBase .. "accent.png")
        and hasRuntimeFile(skinBase .. "button.png")
        and hasRuntimeFile(skinBase .. "panel.png")
    return skinReady
end

local function box(parent,w,h,x,y,color,opacity)
    local node = ccui.Layout:create()
    node:setContentSize(cc.size(w,h))
    node:setBackGroundColorType(1)
    node:setBackGroundColor(color)
    if opacity then node:setBackGroundColorOpacity(opacity) end
    node:setPosition(x,y)
    parent:addChild(node)
    return node
end

local function label(parent,text,x,y,size,color)
    local node = ccui.Text:create(text,size>=25 and theme.titleFont or font,size)
    node:setPosition(x,y)
    node:setColor(color or paper)
    parent:addChild(node)
    return node
end

-- 按玩法房间自动匹配三色温漆面套件：jade（翡翠墨玉）/ crimson（暖檀绯红）/ navy（午夜墨蓝）
local function tableSuiteFor(kind, level)
    if kind == "hundred" or level == 317 or level == 360 then return "crimson" end
    if level and (mahjong[level] or word[level] or level == 388 or level == 315 or level == 318
        or level == 368 or level == 365 or level == 325 or level == 9325 or level == 9425) then
        return "jade"
    end
    return "navy"
end

-- 圆角九宫格底板；传入 suite 时自动选用与当前牌桌同色温的半透明磨砂漆面（告别冷蓝弹窗硬贴红/绿桌）
local function surfaceBox(parent, w, h, x, y, texName, fallbackColor, fallbackOpacity, cap, suite)
    local node = ccui.Layout:create()
    node:setContentSize(cc.size(w, h))
    node:setPosition(x, y)
    node:setTouchEnabled(false)
    parent:addChild(node)
    local resolvedPath, isSuiteTex = nil, false
    if suite and hasSkinAssets() then
        local mapped = nil
        if texName == "panel" or texName == "card-dark" then mapped = "panel-" .. suite .. ".png"
        elseif texName == "inset" then mapped = "inset-" .. suite .. ".png"
        elseif texName == "card-featured" then mapped = "seat-active-" .. suite .. ".png"
        end
        if mapped and hasRuntimeFile(tableSkinBase .. mapped) then
            resolvedPath = tableSkinBase .. mapped
            isSuiteTex = true
        end
    end
    if not resolvedPath and hasSkinAssets() and hasRuntimeFile(skinBase .. texName .. ".png") then
        resolvedPath = skinBase .. texName .. ".png"
    end
    if resolvedPath then
        local img = ccui.ImageView:create(resolvedPath)
        if img then
            img:setScale9Enabled(true)
            img:setCapInsets(cap or insets9)
            img:setContentSize(cc.size(w, h))
            img:setPosition(w / 2, h / 2)
            img:setTouchEnabled(false)
            if isSuiteTex then
                if fallbackOpacity and fallbackOpacity < 210 then img:setOpacity(fallbackOpacity) end
            elseif fallbackOpacity and fallbackOpacity < 255 then
                img:setOpacity(fallbackOpacity)
            end
            node:addChild(img, -1)
            return node
        end
    end
    node:setBackGroundColorType(1)
    node:setBackGroundColor(fallbackColor or jadeDark)
    if fallbackOpacity then node:setBackGroundColorOpacity(fallbackOpacity) end
    return node
end

-- 圆润跑道型微胶囊（绝不挤压变菱形），active 支持 true/"red"/"gold"/"green"/false/"dark"
local function pillBadge(parent, text, w, h, x, y, active, fontSize, textColor)
    local variant = active == true and "red" or (type(active) == "string" and active or "dark")
    local badgePath = tableSkinBase .. "badge-" .. variant .. ".png"
    local node = ccui.Layout:create()
    node:setContentSize(cc.size(w, h))
    node:setPosition(x - w / 2, y - h / 2)
    node:setTouchEnabled(false)
    parent:addChild(node)
    if hasSkinAssets() and hasRuntimeFile(badgePath) then
        local img = ccui.ImageView:create(badgePath)
        if img then
            img:setScale9Enabled(true)
            img:setCapInsets(tableBadgeCap)
            img:setContentSize(cc.size(w, h))
            img:setPosition(w / 2, h / 2)
            img:setTouchEnabled(false)
            node:addChild(img, -1)
        end
    else
        local tex = (variant == "red" or variant == "gold") and "pill-active" or "pill-idle"
        local cap = (w < 48 or h < 22) and cc.rect(14, 10, 68, 28) or pillInsets9
        local fallback = surfaceBox(node, w, h, 0, 0, tex, (variant == "red" or variant == "gold") and theme.accent or jadePanel, 245, cap)
        fallback:setLocalZOrder(-1)
    end
    local defaultColor = (variant == "red" or variant == "green" or variant == "gold") and paper or activeGold
    local t = label(node, text, w / 2, h / 2, fontSize or 13, textColor or defaultColor)
    t:setTouchEnabled(false)
    return node, t
end

-- 赌场底池/锅底核心铭牌（自动匹配三色温漆面，可选左侧真筹码图标）
local function potPlaque(parent, text, w, h, x, y, showChip, fontSize, suite)
    local node = ccui.Layout:create()
    node:setContentSize(cc.size(w, h))
    node:setPosition(x - w / 2, y - h / 2)
    node:setTouchEnabled(false)
    parent:addChild(node)
    local pPath = (suite and hasRuntimeFile(tableSkinBase .. "pot-plaque-" .. suite .. ".png"))
        and (tableSkinBase .. "pot-plaque-" .. suite .. ".png")
        or (tableSkinBase .. "pot-plaque.png")
    if hasSkinAssets() and hasRuntimeFile(pPath) then
        local img = ccui.ImageView:create(pPath)
        if img then
            img:setScale9Enabled(true)
            img:setCapInsets(potPlaqueCap)
            img:setContentSize(cc.size(w, h))
            img:setPosition(w / 2, h / 2)
            img:setTouchEnabled(false)
            node:addChild(img, -1)
        end
    else
        local fb = surfaceBox(node, w, h, 0, 0, "panel", jadeDark, 236, nil, suite)
        fb:setLocalZOrder(-1)
    end
    local hasChip = false
    if showChip and ccui and ccui.ImageView and ccui.ImageView.create then
        local chipTex = "hall/res/qiangyun/hundred/chip-100.png"
        if not hasRuntimeFile(chipTex) then chipTex = "hall/res/qiangyun/service/chips.png" end
        if hasRuntimeFile(chipTex) then
            local ci = ccui.ImageView:create(chipTex)
            if ci then
                local cs = math.min(26, h - 8)
                ci:ignoreContentAdaptWithSize(false)
                ci:setContentSize(cc.size(cs, cs))
                ci:setPosition(22, h / 2)
                ci:setTouchEnabled(false)
                node:addChild(ci, 2)
                hasChip = true
            end
        end
    end
    local t = label(node, text, hasChip and (w / 2 + 10) or (w / 2), h / 2, fontSize or 14, activeGold)
    t:setTouchEnabled(false)
    return node, t
end

-- 装饰层只负责显示；动作仍只由 Cocos 在有效点按结束时派发一次。
-- 牌桌内传入 suite 时启用三级圆润鎏金操作键（朱砂主操 / 翠玉积极次操 / 琥珀古铜高亮 / 同色温半透明玻璃消极键），
-- 彻底淘汰牌桌上刺眼的米白弹窗纸底按钮，同时保留无头测试 fill 颜色断言兼容。
local function button(parent,title,w,h,x,y,action,style,textColor,suite)
    local primary = style == "primary"
    local selected = style == "selected"
    local amberBtn = style == "amber" or (suite ~= nil and selected)
    local jadeBtn = style == "jade" or (suite ~= nil and style == true)
    local entry = style == "entry"
    local headerBtn = style == "header"
    local light = (not suite) and (style == true or selected or entry)
    local face = primary and theme.accent or ((style == true or selected or entry) and paper or theme.raised)
    local edge = primary and theme.brass or ((style == true or selected or entry) and theme.paperEdge or theme.line)
    local node = box(parent,w,h,x-w/2,y-h/2,edge)
    local fill = box(node,w-2,h-2,1,1,face)
    local skinImg, normalTex, pressedTex
    local btnCap = insets9
    local usedTableSkin = false
    if hasSkinAssets() then
        if headerBtn then
            local hBase = (suite == "jade" or suite == "crimson") and ("header-btn-" .. suite) or "header-btn"
            if hasRuntimeFile(tableSkinBase .. hBase .. ".png") then
                normalTex = tableSkinBase .. hBase .. ".png"
                pressedTex = tableSkinBase .. hBase .. "-down.png"
                btnCap = cc.rect(16, 10, 64, 14)
                usedTableSkin = true
            end
        elseif suite and hasRuntimeFile(tableSkinBase .. "btn-primary.png") then
            if primary then
                normalTex = tableSkinBase .. "btn-primary.png"
                pressedTex = tableSkinBase .. "btn-primary-down.png"
            elseif amberBtn and hasRuntimeFile(tableSkinBase .. "btn-amber.png") then
                normalTex = tableSkinBase .. "btn-amber.png"
                pressedTex = tableSkinBase .. "btn-amber-down.png"
            elseif jadeBtn and hasRuntimeFile(tableSkinBase .. "btn-jade.png") then
                normalTex = tableSkinBase .. "btn-jade.png"
                pressedTex = tableSkinBase .. "btn-jade-down.png"
            else
                local gBase = "btn-ghost-" .. suite
                normalTex = tableSkinBase .. gBase .. ".png"
                pressedTex = tableSkinBase .. gBase .. "-down.png"
            end
            btnCap = cc.rect(20, 14, 88, 20)
            usedTableSkin = true
        end
        if not usedTableSkin then
            normalTex = skinBase .. (primary and "accent.png" or (light and "page.png" or "button.png"))
            pressedTex = skinBase .. (primary and "pressed.png" or (light and "page-down.png" or "selected.png"))
        end
        node:setBackGroundColorType(0)
        fill:setBackGroundColorType(0)
        skinImg = ccui.ImageView:create(normalTex)
        skinImg:setScale9Enabled(true)
        skinImg:setCapInsets(btnCap)
        skinImg:setContentSize(cc.size(w, h))
        skinImg:setPosition(w / 2, h / 2)
        skinImg:setTouchEnabled(false)
        node:addChild(skinImg, 0)
    else
        if primary then
            local sheen = box(node,w-14,1,7,h-4,theme.brass)
            sheen:setTouchEnabled(false)
        elseif light then
            local sheen = box(node,w-14,1,7,h-3,theme.field)
            sheen:setTouchEnabled(false)
        end
    end
    local fontSize = headerBtn and 13 or (h <= 34 and 15 or (h <= 40 and 17 or 19))
    local defaultCaptionColor = usedTableSkin and (amberBtn and cc.c3b(255, 249, 232) or paper) or (light and ink or paper)
    local caption = label(node,title,entry and 18 or w/2,h/2,fontSize,textColor or defaultCaptionColor)
    caption:setLocalZOrder(2)
    caption:setTouchEnabled(false)
    if entry then
        caption:setAnchorPoint(cc.p(0,0.5))
        for _,offset in ipairs({-3,3}) do
            local stroke=box(node,8,2,w-23,h/2+offset,theme.muted)
            stroke:setAnchorPoint(cc.p(0.5,0.5))
            stroke:setRotation(offset<0 and -45 or 45)
        end
    elseif selected and not usedTableSkin then
        local accentBar = box(node,math.max(24, w - 34),3,math.min(17, (w - 24) / 2),5,theme.accent)
        accentBar:setLocalZOrder(2)
        accentBar:setTouchEnabled(false)
    end
    node:setTouchEnabled(true)
    node:addTouchEventListener(function(sender,event)
        local touch=ccui.TouchEventType
        local down=event==touch.began or (event==touch.moved and sender:isHighlighted())
        local pressed=primary and theme.accentPressed or ((style == true or selected or entry) and theme.paperAlt or theme.ink)
        fill:setBackGroundColor(down and pressed or face)
        if skinImg then
            skinImg:loadTexture(down and pressedTex or normalTex)
            skinImg:setScale9Enabled(true)
            skinImg:setCapInsets(btnCap)
            skinImg:setContentSize(cc.size(w, h))
            skinImg:setScale(down and 0.96 or 1)
        end
    end)
    node:addClickEventListener(action)
    return node
end

local pokerAtlasReady = nil
local function ensurePokerAtlas()
    if pokerAtlasReady ~= nil then return pokerAtlasReady end
    if not (cc and cc.SpriteFrameCache and cc.SpriteFrameCache.getInstance and ccui and ccui.ImageView and ccui.ImageView.create) then
        pokerAtlasReady = false
        return false
    end
    if not hasRuntimeFile("hall/res/poker_card.plist") or not hasRuntimeFile("hall/res/poker_card.png") then
        pokerAtlasReady = false
        return false
    end
    local ok = pcall(function()
        local cache = cc.SpriteFrameCache:getInstance()
        if not cache:isSpriteFramesWithFileLoaded("hall/res/poker_card.plist") then
            cache:addSpriteFrames("hall/res/poker_card.plist", "hall/res/poker_card.png")
        end
    end)
    pokerAtlasReady = ok == true
    return pokerAtlasReady
end

local phzAtlasPlist = "hall/res/record/phz_record/res/CardBig/PHZCardBig.plist"
local phzAtlasPng = "hall/res/record/phz_record/res/CardBig/PHZCardBig.png"
local phzAtlasPrefix = "hall/res/record/phz_record/res/CardBig/"
local phzAtlasReady = nil
local function ensurePhzAtlas()
    if phzAtlasReady ~= nil then return phzAtlasReady end
    if not (cc and cc.SpriteFrameCache and cc.SpriteFrameCache.getInstance and ccui and ccui.ImageView and ccui.ImageView.create) then
        phzAtlasReady = false
        return false
    end
    if not hasRuntimeFile(phzAtlasPlist) or not hasRuntimeFile(phzAtlasPng) then
        phzAtlasReady = false
        return false
    end
    local ok = pcall(function()
        local cache = cc.SpriteFrameCache:getInstance()
        if not cache:isSpriteFramesWithFileLoaded(phzAtlasPlist) then
            cache:addSpriteFrames(phzAtlasPlist, phzAtlasPng)
        end
    end)
    phzAtlasReady = ok == true
    return phzAtlasReady
end

-- 后端牌九编码 1..17 (天/地/人/鹅/梅/长三/板凳/斧头/红头/高脚/零霖/杂九/杂八/杂七/杂五/丁三/猴六) -> paijiu/images/cards/<id>.png
local paijiuTileId = {
    [0] = "0", [1] = "124", [2] = "98", [3] = "88", [4] = "68", [5] = "58",
    [6] = "54", [7] = "52", [8] = "43", [9] = "42", [10] = "39", [11] = "38",
    [12] = "25", [13] = "24", [14] = "23", [15] = "21", [16] = "19", [17] = "22",
}
local function paijiuAssetPath(code)
    local id = paijiuTileId[code or 0]
    if not id then return nil end
    local path = "paijiu/images/cards/" .. id .. ".png"
    return hasRuntimeFile(path) and path or nil
end

local function phzFrameName(code)
    if code == 0 then return phzAtlasPrefix .. "Card_Big_000.png" end
    if code == 42 then return phzAtlasPrefix .. "Card_Big_30.png" end
    local pip = code % 16
    if pip < 1 or pip > 10 then return nil end
    if code > 16 then
        return phzAtlasPrefix .. "Card_Big_" .. tostring(pip) .. ".png"
    end
    return phzAtlasPrefix .. "Card_Small_" .. tostring(pip) .. ".png"
end

local function isStandardPoker(level)
    return not (mahjong[level] or word[level] or level == 388 or level == 384 or level == 315 or level == 318)
end

local function usesPokerSprites(level)
    return isStandardPoker(level) or level == 384
end

-- 牌码到原始标识（兼容测试定位）；可见文字统一使用 safeCardName，避免字体缺 ♦♣♥♠ 字形显示方块。
local function cardName(code,level)
    if code == 0 then return "暗" end
    if level==315 or level==318 then return domino[code] or tostring(code) end
    if word[level] then
        if code==42 then return "鬼" end
        return (code>16 and large or small)[code%16] or tostring(code)
    end
    if level==388 then
        if code==45 then return "别杠" end
        if code>32 then return flower[code-32] or tostring(code) end
        return (code>16 and "花" or "")..(code%16==1 and "乙" or (small[code%16] or tostring(code)))
    end
    if level==384 then return (code>16 and "红" or "黑")..(({[1]="A",[11]="J",[12]="Q"})[code%16] or tostring(code%16)) end
    if mahjong[level] then
        if code>=49 and code<=55 then return ({"东","南","西","北","中","发","白"})[code-48] end
        if code == 65 then return "红中" end
        return tostring(code%16)..(({"万","条","筒"})[math.floor(code/16)+1] or "")
    end
    if code == 78 then return "小王" end
    if code == 79 then return "大王" end
    local suit = ({"♦","♣","♥","♠"})[math.floor(code/16)+1] or ""
    return suit..(({[1]="A",[11]="J",[12]="Q",[13]="K"})[code%16] or tostring(code%16))
end

local function safeCardName(code,level)
    if code == 0 then return "暗牌" end
    if not isStandardPoker(level) then return cardName(code,level) end
    if code == 78 then return "小王" end
    if code == 79 then return "大王" end
    local suit = ({"方","梅","红","黑"})[math.floor(code/16)+1] or ""
    return suit..(({[1]="A",[11]="J",[12]="Q",[13]="K"})[code%16] or tostring(code%16))
end

local function faces(cards,level)
    local list = {}
    for _,code in ipairs(cards or {}) do list[#list+1]=safeCardName(code,level) end
    return table.concat(list," ")
end

-- 后端麻将编码: 1-9 万, 17-25 条, 33-41 筒, 49-52 东南西北, 53-55 中发白, 65 红中；
-- 2DMahjongCard 素材编码中 17-25 为筒、33-41 为条、65-67 为中发白。
local function mahjongAssetPath(code, compact)
    if code == 0 then
        local back = "hall/2DMahjongCard/res/newImage/last_card/an_back.png"
        return hasRuntimeFile(back) and back or nil
    end
    local mapped = nil
    if code >= 1 and code <= 9 then mapped = code
    elseif code >= 17 and code <= 25 then mapped = code + 16
    elseif code >= 33 and code <= 41 then mapped = code - 16
    elseif code >= 49 and code <= 52 then mapped = code
    elseif code == 53 or code == 65 then mapped = 65
    elseif code == 54 then mapped = 66
    elseif code == 55 then mapped = 67
    end
    if not mapped then return nil end
    local folder = compact and "hall/2DMahjongCard/res/newImage/last_card/" or "hall/2DMahjongCard/res/newImage/down_holds/"
    local path = folder .. tostring(mapped) .. ".png"
    if hasRuntimeFile(path) then return path end
    local fallback = "hall/2DMahjongCard/res/newImage/last_card/" .. tostring(mapped) .. ".png"
    return hasRuntimeFile(fallback) and fallback or nil
end

-- 统一新中式暗金会所四系丝绒桌布（绯红绒 / 翡翠绒 / 青碧墨绒 / 午夜蓝绒），告别历史混杂的刺眼荧光绿与泛白粉红
local function attachTableBg(root, visible, kind, level)
    if not (ccui and ccui.ImageView and ccui.ImageView.create) then return end
    local candidates = {}
    if kind == "hundred" or level == 317 or level == 360 then
        candidates = {tableSkinBase .. "bg-crimson.jpg", "niuniu/images/background_img_2.png", "games/niuniu/images/background_img_2.png"}
    elseif level and (word[level] or level == 388 or level == 315 or level == 318) then
        candidates = {tableSkinBase .. "bg-celadon.jpg", "hall/res/record/xupuphz/bg_1.png", "niuniu/images/background_img_1.png"}
    elseif level and (mahjong[level] or level == 368 or level == 365 or level == 325 or level == 9325 or level == 9425) then
        candidates = {tableSkinBase .. "bg-jade.jpg", "hall/res/record/MJRecordImage/bg_2.png", "niuniu/images/background_img_1.png"}
    else
        candidates = {tableSkinBase .. "bg-navy.jpg", "niuniu/images/background_img_1.png", "games/niuniu/images/background_img_1.png"}
    end
    local path = nil
    for _, candidate in ipairs(candidates) do
        if hasRuntimeFile(candidate) then path = candidate; break end
    end
    if not path then return end
    local bg = ccui.ImageView:create(path)
    if not bg then return end
    bg:setTouchEnabled(false)
    local sz = bg:getContentSize()
    if sz and sz.width > 0 and sz.height > 0 then
        local cover = math.max(visible.width / sz.width, visible.height / sz.height)
        bg:setScale(cover)
    else
        bg:ignoreContentAdaptWithSize(false)
        bg:setContentSize(visible)
    end
    bg:setPosition(visible.width / 2, visible.height / 2)
    root:addChild(bg, 0)
end

-- 人物头像徽章（四神兽差异化强运珐琅圆章 + 轮次态金光环 + 贴合内嵌圆润座号胶囊）
local function attachAvatarMedallion(parent, diameter, x, y, seatNum, active, isSelf)
    local boxSz = diameter + 8
    local node = ccui.Layout:create()
    node:setContentSize(cc.size(boxSz, boxSz))
    node:setPosition(x - boxSz / 2, y - boxSz / 2)
    node:setTouchEnabled(false)
    parent:addChild(node, 2)
    local cx, cy = boxSz / 2, boxSz / 2

    if active and ccui and ccui.ImageView and ccui.ImageView.create and hasRuntimeFile("hall/res/qiangyun/hundred/chip-glow.png") then
        local glow = ccui.ImageView:create("hall/res/qiangyun/hundred/chip-glow.png")
        glow:ignoreContentAdaptWithSize(false)
        glow:setContentSize(cc.size(diameter + 14, diameter + 14))
        glow:setPosition(cx, cy + 2)
        glow:setTouchEnabled(false)
        node:addChild(glow, 0)
    end

    local avatarIdx = ((seatNum - 1) % 4) + 1
    local avatarPath = tableSkinBase .. "avatar-" .. tostring(avatarIdx) .. ".png"
    if not hasRuntimeFile(avatarPath) then avatarPath = crestPath end
    if ccui and ccui.ImageView and ccui.ImageView.create and hasRuntimeFile(avatarPath) then
        local avatar = ccui.ImageView:create(avatarPath)
        if avatar then
            avatar:ignoreContentAdaptWithSize(false)
            avatar:setContentSize(cc.size(diameter, diameter))
            avatar:setPosition(cx, cy + 2)
            avatar:setTouchEnabled(false)
            node:addChild(avatar, 1)
        end
    else
        local inner = box(node, diameter, diameter, 4, 4, jadePanel)
        label(inner, isSelf and "我" or tostring(seatNum), diameter / 2, diameter / 2, 16, activeGold)
    end
    local seatTag = pillBadge(node, tostring(seatNum) .. "座", 36, 16, cx, 7, active and "gold" or (isSelf and "red" or "dark"), 10, paper)
    seatTag:setLocalZOrder(3)
    return node
end

-- 客户端即时牌型评估（斗公牛 / 三公 / 欢乐金花 / 牌九，严格对齐服务端规则）
local dominoPips = {12,2,8,4,10,6,4,11,10,7,6,9,8,7,5,3,6}
local function evalDominoPair(a, b)
    if not a or not b or not dominoPips[a] or not dominoPips[b] then return nil end
    if a > b then a, b = b, a end
    if a == 16 and b == 17 then return "至尊", "gold" end
    if a == b then return "对" .. (domino[a] or ""), "gold" end
    if a == 1 and dominoPips[b] == 9 then return "天王", "gold" end
    if a <= 2 and (dominoPips[b] == 8 or dominoPips[b] == 7) then
        return (a == 1 and "天" or "地") .. (dominoPips[b] == 8 and "杠" or "高九"), "red"
    end
    local pt = (dominoPips[a] + dominoPips[b]) % 10
    return tostring(pt) .. "点", pt >= 8 and "green" or "dark"
end

local function handRankBadge(cards, level)
    if not cards or #cards == 0 then return nil end
    if level == 368 and #cards == 5 then
        local p, sum = {}, 0
        for i = 1, 5 do
            local v = math.min(cards[i] % 16, 10)
            p[i] = v; sum = sum + v
        end
        local rank = 0
        for i = 1, 4 do
            for j = i + 1, 5 do
                if (sum - p[i] - p[j]) % 10 == 0 then
                    rank = (sum % 10 == 0) and 10 or (sum % 10)
                end
            end
        end
        if rank == 10 then return "牛牛×3", "gold"
        elseif rank >= 7 then return "牛" .. ({"一","二","三","四","五","六","七","八","九"})[rank] .. "×2", "red"
        elseif rank > 0 then return "牛" .. ({"一","二","三","四","五","六","七","八","九"})[rank], "green"
        else return "没牛", "dark" end
    elseif level == 360 and #cards == 3 then
        local p1, p2, p3 = cards[1] % 16, cards[2] % 16, cards[3] % 16
        if p1 == p2 and p2 == p3 then return "豹子", "gold" end
        if p1 > 10 and p2 > 10 and p3 > 10 then return "三公", "gold" end
        local pts = (math.min(p1, 10) + math.min(p2, 10) + math.min(p3, 10)) % 10
        return tostring(pts) .. "点", pts >= 8 and "red" or "dark"
    elseif level == 317 and #cards == 3 then
        local r = {}
        local s = {}
        for i = 1, 3 do
            local p = cards[i] % 16
            r[i] = (p == 1) and 14 or p
            s[i] = math.floor(cards[i] / 16)
        end
        table.sort(r)
        local flush = (s[1] == s[2] and s[2] == s[3])
        local straight = (r[1] + 1 == r[2] and r[2] + 1 == r[3]) or (r[1] == 2 and r[2] == 3 and r[3] == 14)
        if r[1] == r[3] then return "豹子", "gold"
        elseif flush and straight then return "顺金", "gold"
        elseif flush then return "金花", "red"
        elseif straight then return "顺子", "red"
        elseif r[1] == r[2] or r[2] == r[3] then return "对子", "green"
        else return "高牌", "dark" end
    elseif (level == 315 or level == 318) and #cards == 2 then
        return evalDominoPair(cards[1], cards[2])
    end
    return nil
end

local function makeCardBackIcon(parent, w, h, x, y, level)
    if level and mahjong[level] and ccui and ccui.ImageView and ccui.ImageView.create then
        local backPath = "hall/2DMahjongCard/res/newImage/last_card/an_back.png"
        if hasRuntimeFile(backPath) then
            local img = ccui.ImageView:create(backPath)
            if img then
                img:ignoreContentAdaptWithSize(false)
                img:setContentSize(cc.size(w, h))
                img:setPosition(x, y)
                img:setTouchEnabled(false)
                parent:addChild(img)
                return img
            end
        end
    elseif level and (level == 315 or level == 318) and ccui and ccui.ImageView and ccui.ImageView.create then
        local backPath = paijiuAssetPath(0)
        if backPath then
            local img = ccui.ImageView:create(backPath)
            if img then
                img:ignoreContentAdaptWithSize(false)
                img:setContentSize(cc.size(math.max(12, math.floor(w * 0.72)), h))
                img:setPosition(x, y)
                img:setTouchEnabled(false)
                parent:addChild(img)
                return img
            end
        end
    elseif level and (word[level] or level == 388) and ensurePhzAtlas() then
        local img = ccui.ImageView:create()
        img:loadTexture(phzAtlasPrefix .. "Card_Big_000.png", 1)
        img:ignoreContentAdaptWithSize(false)
        img:setContentSize(cc.size(math.max(10, math.floor(w * 0.68)), h))
        img:setPosition(x, y)
        img:setTouchEnabled(false)
        parent:addChild(img)
        return img
    end
    if ensurePokerAtlas() then
        local img = ccui.ImageView:create()
        img:loadTexture("poker_card_back.png", 1)
        img:ignoreContentAdaptWithSize(false)
        img:setContentSize(cc.size(w, h))
        img:setPosition(x, y)
        img:setTouchEnabled(false)
        parent:addChild(img)
        return img
    end
    local fallback = box(parent, w, h, x - w / 2, y - h / 2, theme.raised)
    box(fallback, math.max(2, w - 4), math.max(2, h - 4), 2, 2, theme.ink):setTouchEnabled(false)
    fallback:setTouchEnabled(false)
    return fallback
end

-- 创建单张牌视图（扑克图集 / 麻将3D贴图 / 牌九骨牌 / 跑胡子书法图集 / 荆楚花牌）。返回 (container, highlightMark)。
local function createCardView(parent, code, level, w, h, x, y, onClick, compact)
    local node = ccui.Layout:create()
    node:setContentSize(cc.size(w, h))
    node:setPosition(x - w / 2, y - h / 2)
    parent:addChild(node)

    local tagText = cardName(code, level)
    local usedSprite = false
    local hasVisibleTag = false
    local markX, markY, markW, markH = 0, 0, w, h

    if usesPokerSprites(level) and ensurePokerAtlas() then
        local bg = ccui.ImageView:create()
        bg:ignoreContentAdaptWithSize(false)
        bg:setContentSize(cc.size(w, h))
        bg:setPosition(w / 2, h / 2)
        bg:setTouchEnabled(false)
        node:addChild(bg, 1)

        if code == 0 then
            bg:loadTexture("poker_card_back.png", 1)
        elseif level ~= 384 and code == 78 then
            bg:loadTexture("poker_card_small_king.png", 1)
        elseif level ~= 384 and code == 79 then
            bg:loadTexture("poker_card_big_king.png", 1)
        else
            local suit = level == 384 and (code > 16 and 2 or 3) or math.floor(code / 16)
            local pip = code % 16
            if suit >= 0 and suit <= 3 and pip >= 1 and pip <= 13 then
                bg:loadTexture("poker_card_front.png", 1)
                local colorStr = (suit == 0 or suit == 2) and "red" or "black"

                local rankImg = ccui.ImageView:create()
                rankImg:ignoreContentAdaptWithSize(true)
                rankImg:loadTexture(string.format("poker_card_%s_%d.png", colorStr, pip), 1)
                local rankScale = (h * (compact and 0.30 or 0.23)) / 76
                rankImg:setScale(rankScale)
                rankImg:setPosition(w * (compact and 0.28 or 0.21), h * (compact and 0.74 or 0.80))
                rankImg:setTouchEnabled(false)
                node:addChild(rankImg, 2)

                local smallSuit = ccui.ImageView:create()
                smallSuit:ignoreContentAdaptWithSize(true)
                smallSuit:loadTexture(string.format("poker_card_huase_%d.png", suit), 1)
                smallSuit:setScale((h * (compact and 0.20 or 0.16)) / 100)
                smallSuit:setPosition(w * (compact and 0.28 or 0.21), h * (compact and 0.44 or 0.56))
                smallSuit:setTouchEnabled(false)
                node:addChild(smallSuit, 2)

                if not compact or w >= 46 then
                    local bigSuit = ccui.ImageView:create()
                    bigSuit:ignoreContentAdaptWithSize(true)
                    bigSuit:loadTexture(string.format("poker_card_huase_%d.png", suit), 1)
                    bigSuit:setScale((h * 0.35) / 100)
                    bigSuit:setPosition(w * 0.62, h * 0.33)
                    bigSuit:setTouchEnabled(false)
                    node:addChild(bigSuit, 2)
                end
            else
                bg:loadTexture("poker_card_back.png", 1)
            end
        end
        usedSprite = true
    elseif mahjong[level] and ccui and ccui.ImageView and ccui.ImageView.create then
        local tilePath = mahjongAssetPath(code, compact)
        if tilePath then
            local tileImg = ccui.ImageView:create(tilePath)
            if tileImg then
                tileImg:ignoreContentAdaptWithSize(false)
                tileImg:setContentSize(cc.size(w, h))
                tileImg:setPosition(w / 2, h / 2)
                tileImg:setTouchEnabled(false)
                node:addChild(tileImg, 1)
                usedSprite = true
            end
        end
    elseif (level == 315 or level == 318) and ccui and ccui.ImageView and ccui.ImageView.create then
        local pjPath = paijiuAssetPath(code)
        if pjPath then
            local showCaption = (not compact) and h >= 92 and code ~= 0
            local tileH = showCaption and (h - 20) or h
            local tileW = math.min(w, math.max(18, math.floor(tileH * 58 / 148)))
            local tileImg = ccui.ImageView:create(pjPath)
            if tileImg then
                tileImg:ignoreContentAdaptWithSize(false)
                tileImg:setContentSize(cc.size(tileW, tileH))
                tileImg:setPosition(w / 2, showCaption and (20 + tileH / 2) or (h / 2))
                tileImg:setTouchEnabled(false)
                node:addChild(tileImg, 1)
                if showCaption then
                    local capBg = pillBadge(node, tagText, math.max(tileW + 8, 44), 18, w / 2, 9, "dark", 11, activeGold)
                    capBg:setLocalZOrder(2)
                    hasVisibleTag = true
                end
                markX, markY, markW, markH = (w - tileW) / 2, showCaption and 20 or 0, tileW, tileH
                usedSprite = true
            end
        end
    elseif word[level] and ensurePhzAtlas() then
        local frame = phzFrameName(code)
        if frame then
            local img = ccui.ImageView:create()
            img:loadTexture(frame, 1)
            img:ignoreContentAdaptWithSize(false)
            img:setContentSize(cc.size(w, h))
            img:setPosition(w / 2, h / 2)
            img:setTouchEnabled(false)
            node:addChild(img, 1)
            usedSprite = true
        end
    end

    if usedSprite then
        -- 供无头测试通过 cardName 定位并触发手牌点击，真机上完全隐藏避免显示缺字方块。
        if onClick and not hasVisibleTag then
            local hiddenTag = label(node, tagText, w / 2, h / 2, 12, ink)
            hiddenTag:setVisible(false)
            hiddenTag:setTouchEnabled(false)
        end
    elseif level == 315 or level == 318 then
        local outer = surfaceBox(node, w, h, 0, 0, "card-featured", dominoInk, 255)
        local dot = box(outer, 10, 10, (w - 10) / 2, h - 22, cardRed)
        dot:setTouchEnabled(false)
        local title = label(outer, tagText, w / 2, h * 0.44, w >= 60 and 22 or 16, activeGold)
        title:setTouchEnabled(false)
    elseif level == 388 then
        -- 荆楚花牌：传统木版圆角长牌（宣纸底纹 + 朱砂/金边 + 顶部圆润角标印章）
        local isWild = (code == 45)
        local isFlower = (code > 16 and code <= 32)
        local isRedFace = isWild or isFlower
        local hpTex = tableSkinBase .. (isWild and "huapai-wild.png" or (isFlower and "huapai-flower.png" or "huapai-front.png"))
        local inner
        if hasSkinAssets() and hasRuntimeFile(hpTex) then
            local img = ccui.ImageView:create(hpTex)
            img:ignoreContentAdaptWithSize(false)
            img:setContentSize(cc.size(w, h))
            img:setPosition(w / 2, h / 2)
            img:setTouchEnabled(false)
            node:addChild(img, 1)
            inner = node
        else
            local frameColor = isWild and activeGold or (isFlower and cardRed or theme.paperEdge)
            local outer = box(node, w, h, 0, 0, frameColor, 255)
            outer:setTouchEnabled(false)
            inner = box(outer, math.max(4, w - 4), math.max(4, h - 4), 2, 2, isWild and cc.c3b(255, 246, 224) or cardIvory, 255)
            inner:setTouchEnabled(false)
        end
        if h >= 58 then
            local sealText = isWild and "赖" or (isFlower and "花" or (code > 32 and "字" or "素"))
            local sb = pillBadge(inner, sealText, math.min(w - 8, 22), 16, inner == node and (w / 2) or ((w - 4) / 2), h - 16, isRedFace and "red" or "dark", 10, paper)
            sb:setLocalZOrder(2)
        end
        local isTwoChar = (#tagText > 3)
        local chSize
        if w >= 36 then
            chSize = isTwoChar and 14 or 21
        elseif w >= 26 then
            chSize = isTwoChar and 11 or 15
        else
            chSize = isTwoChar and 9 or 13
        end
        local ch = label(inner, tagText, inner == node and (w / 2) or ((w - 4) / 2), h >= 58 and (h * 0.40) or (inner == node and (h / 2) or ((h - 4) / 2)), chSize, isRedFace and cardRed or ink)
        ch:setLocalZOrder(2)
        ch:setTouchEnabled(false)
    elseif word[level] then
        local pip = code % 16
        local isRedWord = (pip == 2 or pip == 7 or pip == 10 or code == 42)
        local outer = surfaceBox(node, w, h, 0, 0, "page", cardIvory, 255)
        local ch = label(outer, tagText, w / 2, h / 2, w >= 48 and 24 or 18, isRedWord and cardRed or ink)
        ch:setTouchEnabled(false)
    else
        local isRed = (level == 384 and code > 16)
            or (isStandardPoker(level) and (code == 79 or math.floor(code / 16) == 0 or math.floor(code / 16) == 2))
        local outer = surfaceBox(node, w, h, 0, 0, "page", cardIvory, 255)
        local display = (cc and cc.SpriteFrameCache) and safeCardName(code, level) or tagText
        local txt = label(outer, display, w / 2, h / 2, h >= 70 and 20 or 15, isRed and cardRed or ink)
        txt:setTouchEnabled(false)
        if display ~= tagText then
            local hiddenTag = label(node, tagText, w / 2, h / 2, 12, ink)
            hiddenTag:setVisible(false)
            hiddenTag:setTouchEnabled(false)
        end
    end

    local mark = nil
    if onClick then
        mark = ccui.Layout:create()
        mark:setContentSize(cc.size(markW, markH))
        mark:setPosition(markX, markY)
        mark:setTouchEnabled(false)
        -- 选中态：纯白牌面零泛黄，仅叠纤细暖金外发光边线
        if hasSkinAssets() and hasRuntimeFile(tableSkinBase .. "card-select-glow.png") then
            local halo = ccui.ImageView:create(tableSkinBase .. "card-select-glow.png")
            if halo then
                halo:setScale9Enabled(true)
                halo:setCapInsets(cc.rect(20, 20, 56, 88))
                halo:setContentSize(cc.size(markW + 8, markH + 8))
                halo:setPosition(markW / 2, markH / 2)
                halo:setTouchEnabled(false)
                mark:addChild(halo, 1)
            end
        else
            box(mark, math.max(8, markW - 8), 4, math.min(4, markW / 4), markH - 5, activeGold, 240):setTouchEnabled(false)
        end
        mark:setVisible(false)
        node:addChild(mark, 10)
        node:setTouchEnabled(true)
        node:addClickEventListener(onClick)
    end
    return node, mark
end

-- 居中扇形排布一组展示牌（出牌区、底牌、亮牌、百人桌开牌等）
local function renderCardRow(parent, cards, level, cx, cy, cardW, cardH, maxSpan, compact)
    local count = #(cards or {})
    if count == 0 then return end
    local defaultStep = usesPokerSprites(level) and math.floor(cardW * 0.56) or (cardW + 4)
    local step = count > 1 and math.min(defaultStep, math.floor((maxSpan - cardW) / (count - 1))) or 0
    step = math.max(14, step)
    local startX = cx - (count - 1) * step / 2
    for i, code in ipairs(cards) do
        local c = createCardView(parent, code, level, cardW, cardH, startX + (i - 1) * step, cy, nil, compact)
        c:setLocalZOrder(i)
    end
end

-- 每行和整张卡都位于列表的滚动范围内，首尾也保留内边距。
local function menuRow(template)
    local row = template:clone()
    row:setContentSize(cc.size(850,119.25))
    row:setTouchEnabled(false)
    for i=1,4 do
        local slot = row:getChildByName("btnGame"..i)
        slot:removeAllChildren()
        slot:ignoreContentAdaptWithSize(false)
        slot:setAnchorPoint(cc.p(0,0))
        slot:setPosition(10+(i-1)*211,10)
        slot:setContentSize(cc.size(197,99))
        slot:setVisible(false)
    end
    return row
end

local function categoryForLevel(level, subtitle)
    if subtitle and (subtitle:find("经典桌") or subtitle:find("拼庄桌")) then return "hundred" end
    if subtitle and subtitle:find("联盟") then return "club" end
    if level == 315 or level == 318 then return "domino" end
    if mahjong[level] then return "mahjong" end
    if word[level] or level == 388 then return "zipai" end
    return "poker"
end

local function menuTile(slot,title,subtitle,activate,category)
    local skin=require("hall.PopupSkin")
    local cat = category or categoryForLevel(nil, subtitle)
    local isHundred = cat == "hundred" or (subtitle and (subtitle:find("经典桌") or subtitle:find("拼庄桌")))
    skin.button(
        slot,
        isHundred and "card-featured" or "card-dark",
        isHundred and "card-featured-down" or "card-dark-down",
        "disabled"
    )
    local size=slot:getContentSize()
    local badgeTextColor = theme.lightMuted
    if isHundred then
        badgeTextColor = theme.brass
    elseif subtitle and subtitle:find("好友桌") then
        badgeTextColor = cc.c3b(166, 206, 178)
    end
    local hasIcon = false
    if ccui and ccui.ImageView and ccui.ImageView.create then
        local icon = ccui.ImageView:create("hall/res/qiangyun/game/" .. cat .. ".png")
        if icon then
            icon:ignoreContentAdaptWithSize(false)
            icon:setContentSize(cc.size(44, 44))
            icon:setPosition(32, size.height / 2)
            icon:setTouchEnabled(false)
            slot:addChild(icon, 2)
            hasIcon = true
        end
    end
    local textX = hasIcon and 60 or 16
    local maxTextW = size.width - textX - 20
    local function textLine(text,y,points,color)
        local node=label(slot,text,textX,y,points,color)
        node:setAnchorPoint(cc.p(0,0.5))
        node:setTouchEnabled(false)
        local measured=node:getContentSize().width
        if measured>maxTextW and maxTextW>30 then node:setScale(maxTextW/measured) end
    end
    textLine(title,65,19,paper)
    textLine(subtitle,34,13,badgeTextColor)
    local chevron = label(slot, "›", size.width - 13, size.height / 2 + 1, 20, gold)
    chevron:setTouchEnabled(false)
    slot:setVisible(true)
    slot:setTouchEnabled(true)
    slot:setPropagateTouchEvents(true)
    -- 引擎处理按下和松开贴图。拖动一旦越过阈值，回到原卡也不会误开房间。
    local dragging=false
    slot:addTouchEventListener(function(sender,event)
        if event==ccui.TouchEventType.began then
            dragging=false
        elseif event==ccui.TouchEventType.moved then
            local start,now=sender:getTouchBeganPosition(),sender:getTouchMovePosition()
            local dx,dy=now.x-start.x,now.y-start.y
            dragging=dragging or dx*dx+dy*dy>12*12
            if dragging then sender:setHighlighted(false) end
        elseif event==ccui.TouchEventType.canceled then
            dragging=true
        end
    end)
    slot:addClickEventListener(function() if not dragging then activate() end end)
end

local function stageHeader(stage,title,barColor)
    box(stage,960,60,0,480,barColor or jadeDark,232)
    box(stage,960,2,0,538,theme.brass)
    box(stage,936,1,12,480,theme.line,180)
    box(stage,4,26,20,497,theme.brass)
    label(stage,title,34,510,24,theme.paper):setAnchorPoint(cc.p(0,0.5))
end

local function fullWidthHeaderBg(root, visible, scale, barColor, headerH, variant)
    local texName = (variant == "hundred" or variant == "crimson") and "header-lacquer-crimson.png"
        or (variant == "jade" and "header-lacquer-jade.png" or "header-lacquer.png")
    local texPath = tableSkinBase .. texName
    local baseH = headerH or 50
    if hasSkinAssets() and hasRuntimeFile(texPath) then
        local totalH = math.ceil((baseH + 10) * scale)
        local img = ccui.ImageView:create(texPath)
        if img then
            img:ignoreContentAdaptWithSize(false)
            img:setContentSize(cc.size(visible.width, totalH))
            img:setAnchorPoint(cc.p(0, 1))
            img:setPosition(0, visible.height)
            img:setTouchEnabled(false)
            root:addChild(img, 1)
            return img
        end
    end
    local h = math.ceil(baseH * scale)
    local bar = box(root, visible.width, h, 0, visible.height - h, barColor or jadeDark, 232)
    box(bar, visible.width, math.max(2, math.ceil(2 * scale)), 0, h - math.max(2, math.ceil(2 * scale)), theme.brass):setTouchEnabled(false)
    box(bar, visible.width, 1, 0, 0, theme.line, 180):setTouchEnabled(false)
    bar:setTouchEnabled(false)
    bar:setLocalZOrder(1)
    return bar
end

local ui={box=box,label=label,button=button,surfaceBox=surfaceBox,pillBadge=pillBadge,potPlaque=potPlaque,
    faces=faces,safeCardName=safeCardName,gold=gold,felt=felt,rail=rail,
    theme=theme,menuRow=menuRow,menuTile=menuTile,stageHeader=stageHeader,fullWidthHeaderBg=fullWidthHeaderBg,
    attachTableBg=attachTableBg,tableSuiteFor=tableSuiteFor,cardView=createCardView,cardRow=renderCardRow,cardBackIcon=makeCardBackIcon,
    avatarMedallion=attachAvatarMedallion}

function M.openAwards(parent)
    require("hall.HallServices").awards(parent,ui)
end

function M.openServices(parent)
    require("hall.HallServices").services(parent,ui)
end

function M.openAssets(parent)
    require("hall.HallServices").assets(parent,ui)
end

function M.openSupport(parent, tab, opts)
    require("hall.HallSupport").open(parent,ui,tab,opts)
end

function M.openWallet(parent)
    require("hall.ChipPurchase").open(parent,ui)
end

-- 复用大厅游戏栏的卡槽和字号；更多游戏只放玩法入口，钱包与大厅服务由独立入口打开。
function M.addEntries(list,template)
    list:setItemsMargin(0)
    local row = menuRow(template)
    for i,level in ipairs({324,325,308}) do
        local slot = row:getChildByName("btnGame"..i)
        menuTile(slot,names[level],"好友桌",function() M.open(g_hallMainLayer,level) end,categoryForLevel(level))
    end
    list:pushBackCustomItem(row)
    require("hall.HundredTable").addEntries(list,template,ui)
    for _,levels in ipairs(independent) do
        local extra=menuRow(template)
        for i,level in ipairs(levels) do
            local slot=extra:getChildByName("btnGame"..i)
            menuTile(slot,names[level],"独立规则 · 好友桌",function() M.open(g_hallMainLayer,level) end,categoryForLevel(level))
        end
        list:pushBackCustomItem(extra)
    end
end

-- 纯 Java 的联盟入口与旧动画卡使用相同玩法编号和进房回调。
function M.addClubEntries(list,template,levels,enter)
    local catalog=require("hall.familyCircle.GetGameName")
    local row
    for i,level in ipairs(levels) do
        local col=(i-1)%4+1
        if col==1 then row=menuRow(template);list:pushBackCustomItem(row) end
        local slot=row:getChildByName("btnGame"..col)
        menuTile(slot,catalog:getName(level),"联盟牌桌",function() enter(level) end,"club")
    end
end

function M.totalCount(clubLevels)
    local total = 3 + 6
    for _, grp in ipairs(independent) do total = total + #grp end
    return total + (clubLevels and #clubLevels or 0)
end

-- 按分类动态筛选更多游戏列表：all / poker / mahjong / zipai / hundred / club。
function M.populateFiltered(list, template, category, clubLevels, clubEnter)
    if list.removeAllItems then
        list:removeAllItems()
    else
        list:removeAllChildren()
    end
    list:setItemsMargin(0)
    if category == "all" then
        M.addEntries(list, template)
        if clubLevels and #clubLevels > 0 and clubEnter then
            M.addClubEntries(list, template, clubLevels, clubEnter)
        end
        local total = 3 + 6
        for _, grp in ipairs(independent) do total = total + #grp end
        total = total + (clubLevels and #clubLevels or 0)
        if list.forceDoLayout then list:forceDoLayout() end
        if list.jumpToTop then list:jumpToTop() end
        return total
    elseif category == "hundred" then
        require("hall.HundredTable").addEntries(list, template, ui)
        if list.forceDoLayout then list:forceDoLayout() end
        if list.jumpToTop then list:jumpToTop() end
        return 6
    elseif category == "club" then
        if clubLevels and #clubLevels > 0 and clubEnter then
            M.addClubEntries(list, template, clubLevels, clubEnter)
        end
        if list.forceDoLayout then list:forceDoLayout() end
        if list.jumpToTop then list:jumpToTop() end
        return clubLevels and #clubLevels or 0
    end

    local matched = {}
    local function maybeAdd(level, sub)
        local cat = categoryForLevel(level)
        if category == "poker" and (cat == "poker" or cat == "domino") then
            matched[#matched + 1] = {level = level, sub = sub, cat = cat}
        elseif category == cat then
            matched[#matched + 1] = {level = level, sub = sub, cat = cat}
        end
    end
    for _, level in ipairs({324, 325, 308}) do maybeAdd(level, "好友桌") end
    for _, levels in ipairs(independent) do
        for _, level in ipairs(levels) do maybeAdd(level, "独立规则 · 好友桌") end
    end
    local row
    for i, entry in ipairs(matched) do
        local col = (i - 1) % 4 + 1
        if col == 1 then row = menuRow(template); list:pushBackCustomItem(row) end
        local slot = row:getChildByName("btnGame" .. col)
        menuTile(slot, names[entry.level], entry.sub, function() M.open(g_hallMainLayer, entry.level) end, entry.cat)
    end
    if list.forceDoLayout then list:forceDoLayout() end
    if list.jumpToTop then list:jumpToTop() end
    return #matched
end

function M.open(parent,level)
    if not parent or parent:getChildByName("friendTable") then return end
    local suite = tableSuiteFor("friend", level)
    local _sbox, _btn, _plaq = surfaceBox, button, potPlaque
    local function surfaceBox(p,w,h,x,y,t,fc,fo,cap) return _sbox(p,w,h,x,y,t,fc,fo,cap,suite) end
    local function button(p,t,w,h,x,y,a,st,tc) return _btn(p,t,w,h,x,y,a,st,tc,suite) end
    local function potPlaque(p,t,w,h,x,y,sc,fs) return _plaq(p,t,w,h,x,y,sc,fs,suite) end

    local visible = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
    local root=box(parent,visible.width,visible.height,0,0,rail)
    root:setName("friendTable")
    root:setLocalZOrder(1200)
    root:setTouchEnabled(true)
    attachTableBg(root, visible, "friend", level)

    local scale=math.min(visible.width/960,visible.height/540)
    fullWidthHeaderBg(root, visible, scale, jadeDark, 50, suite)
    local stage=ccui.Layout:create()
    stage:setContentSize(cc.size(960,540))
    stage:setPosition((visible.width-960*scale)/2,(visible.height-540*scale)/2)
    stage:setScale(scale)
    root:addChild(stage, 2)

    local headerLayer=ccui.Layout:create()
    headerLayer:setContentSize(cc.size(960,56))
    headerLayer:setPosition(0,484)
    headerLayer:setTouchEnabled(false)
    stage:addChild(headerLayer, 5)

    local body=ccui.Layout:create()
    body:setContentSize(cc.size(936,472))
    body:setPosition(12,16)
    stage:addChild(body, 2)

    local messageBar=surfaceBox(stage,420,24,270,0,"pill-idle",jadeDark,215,pillInsets9)
    local message=label(stage,"",480,12,13,activeGold)
    message:setTouchEnabled(false)
    local function setMsg(text)
        message:setString(text or "")
        messageBar:setVisible(text ~= nil and text ~= "")
    end
    setMsg("")

    local cached=cc.UserDefault:getInstance()
    local cacheKey="friendTable."..tostring(USER_INFO.uid).."."..tostring(level)
    local terms
    local state, pending, alive, selected, creationKey = nil,false,true,{},nil
    local rounds,red,birdIndex=1,true,2
    local birdCounts={0,2,4,6,8,999}
    local function birdName(n)
        if n==999 then return "一码全中" end
        return n==0 and "不抓鸟" or "抓"..n.."鸟"
    end
    local render,home,send,openHistory,drawHeader
    local browsing=false
    local deferredHomeAction=nil
    local function openRoomAppeal(roomCode)
        local okSup, hallSup = pcall(require, "hall.HallSupport")
        if okSup and hallSup and hallSup.open then
            hallSup.open(root:getParent() or g_hallMainLayer, nil, "submit", {
                category = "结算争议",
                prefillRoomKind = "friend",
                prefillRoomCode = tostring(roomCode or ""),
                prefillTitle = (names[level] or "好友桌") .. " 房号 " .. tostring(roomCode or "") .. " 结算复核",
            })
        end
    end
    local function remember(code)
        cached:setIntegerForKey(cacheKey,code or 0)
        cached:flush()
    end
    local function show(s)
        if s and s.terms then terms=s.terms end
        if s and s.unchanged then return end
        if not s or not s.code then
            state=nil
            if terms and deferredHomeAction then
                local fn = deferredHomeAction
                deferredHomeAction = nil
                home()
                fn()
                return
            end
            home()
            return
        end
        if state and state.code==s.code and state.version==s.version then return end
        deferredHomeAction = nil
        if s.phase=="FINISHED" or s.phase=="CLOSED" then
            remember(nil)
        else
            remember(s.code)
        end
        state,selected=s,{}
        render()
    end
    local pollInFlight,latestRequest,pollFailures=false,0,0
    send=function(path,params,callback,isPoll,onError)
        if not alive or pending or (isPoll and pollInFlight) then return end
        if isPoll then pollInFlight=true else pending=true end
        latestRequest=latestRequest+1
        local request=latestRequest
        local function finish()
            if isPoll then pollInFlight=false else pending=false end
            -- 玩家点击可以立即发送；较早的刷新回包或网络错误不能覆盖操作结果。
            return alive and request==latestRequest
        end
        cct.createHttRq({url=HttpAddr.."/friendTable/"..path,date=params,type_="POST",isshowfailTip=false,encodeForm=true,
            onFailure=function()
                if finish() then
                    if not isPoll then
                        setMsg("网络暂时中断，可重试或重新进入牌桌")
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
                if tostring(res.returnCode)~="0" then
                    if onError then onError(res) end
                    if not isPoll then setMsg(res.error or "请求失败") end
                    return
                end
                pollFailures = 0
                setMsg("")
                local receive=callback or show
                receive(res.data)
            end})
    end
    local function act(action)
        local cards={}
        local selects=selectActions[action] == true
        for i,code in ipairs(state.hand or {}) do
            if selects and selected[i] then cards[#cards+1]=tostring(code) end
        end
        if (action=="play" or action=="discard" or action=="kong") and #cards==0 then
            setMsg("请先点选手牌"); return
        end
        send("act",{code=state.code,version=state.version,action=action,cards=table.concat(cards,",")},function(s)
            if action=="leave" and (not s or not s.code) then remember(nil) end
            show(s)
        end)
    end

    local function seatLabel(s, seatIdx)
        local uid = s.players and s.players[seatIdx + 1]
        if seatIdx == s.seat then return "我 · " .. (seatIdx + 1) .. "座" end
        local nick = s.playerNames and s.playerNames[seatIdx + 1]
        if nick and nick ~= "" then return (seatIdx + 1) .. "座 · " .. nick end
        return (seatIdx + 1) .. "座 · 玩家" .. tostring(uid or "?")
    end

    local function shortSeat(s, seatIdx)
        if type(seatIdx) ~= "number" or seatIdx < 0 then return "本桌" end
        if seatIdx == s.seat then return "我（" .. (seatIdx + 1) .. "座）" end
        return (seatIdx + 1) .. "座"
    end

    local cursors={}
    local historyPage=1
    local function leaveHistory()
        if pending then return end
        browsing=false
        if state then render() else home() end
    end
    local function historyControls()
        drawHeader(nil)
        body:removeAllChildren()
        surfaceBox(body,920,456,8,6,"panel",jadeDark,242)
        button(body,"返回牌桌",140,38,468,30,leaveHistory)
    end
    local showRounds,showReplay
    showReplay=function(code,item,deal,step,roundPage)
        send("replay",{code=code,round=item.round,deal=deal,step=step},function(frame)
            historyControls()
            label(body,"房号 "..code.." · 第 "..item.round.." 局 · 第 "..deal.." 次发牌",468,434,21,gold)
            local move=frame.move
            local title=move and ((move.seat+1).."座  "..(verbs[move.action] or move.action)) or "开局发牌"
            pillBadge(body, title, 210, 26, move and move.cards and #move.cards > 0 and 220 or 468, 394, true, 14, paper)
            if move and move.cards and #move.cards > 0 then
                renderCardRow(body, move.cards, level, 580, 394, word[level] and 18 or 28, 38, 420, true)
            end
            local isDomino = (level == 315 or level == 318)
            for i,hand in ipairs(frame.hands or {}) do
                local ry = 336 - (i - 1) * 52
                local rowBg = surfaceBox(body, 868, 46, 34, ry - 23, "inset", jadePanel, 232)
                local score = (frame.points and frame.points[i] ~= nil) and string.format(" %+d", tonumber(frame.points[i]) or 0) or ""
                local who = label(rowBg, i .. "座 玩家" .. tostring(frame.players and frame.players[i] or "?") .. score, 16, 23, 14, activeGold)
                who:setAnchorPoint(cc.p(0, 0.5))
                if hand and #hand > 0 then
                    renderCardRow(rowBg, hand, level, 520, 23, isDomino and 16 or (word[level] and 16 or 26), 36, 630, true)
                else
                    label(rowBg, "已出完", 520, 23, 13, theme.lightMuted)
                end
            end
            local board=frame.board or {}
            local note=board.outcome or board.summary
            if not note and board.wall then note="牌墙 "..board.wall.." 张" end
            if not note and board.multiplier then note="当前 "..board.multiplier.." 倍" end
            if note then label(body,note,468,124,15,gold) end
            label(body,"第 "..frame.step.." / "..frame.steps.." 步",468,84,17,gold)
            if frame.step>0 or deal>1 then
                button(body,"上一步",128,38,228,82,function()
                    if frame.step>0 then showReplay(code,item,deal,frame.step-1,roundPage)
                    else showReplay(code,item,deal-1,-1,roundPage) end
                end)
            end
            if frame.step<frame.steps or deal<item.deals then
                button(body,"下一步",128,38,708,82,function()
                    if frame.step<frame.steps then showReplay(code,item,deal,frame.step+1,roundPage)
                    else showReplay(code,item,deal+1,0,roundPage) end
                end,true)
            end
            button(body,"返回局单",136,38,240,30,function() showRounds(code,roundPage) end)
        end)
    end
    showRounds=function(code,page)
        send("rounds",{code=code},function(data)
            historyControls()
            label(body,"房号 "..code.." · 逐局战绩",468,420,24,gold)
            data = type(data) == "table" and data or {}
            local roundsList = type(data.rounds) == "table" and data.rounds or {}
            data.rounds = roundsList
            if #roundsList==0 then label(body,"此桌没有已完成的牌局",468,236,20) end
            for i=page,math.min(page+5,#data.rounds) do
                local item=data.rounds[i]
                local title="第 "..item.round.." 局     "..(item.outcome=="DISSOLVED" and "局中解散" or string.format("我的积分 %+d",tonumber(item.points) or 0))
                if (tonumber(item.deals) or 0)>0 then
                    button(body,title.."     查看牌谱",590,38,468,365-(i-page)*46,function() showReplay(code,item,1,0,page) end)
                else label(body,title.."     仅存积分",468,365-(i-page)*46,19) end
            end
            if page>1 then button(body,"上一页",110,38,281,82,function() showRounds(code,page-6) end) end
            if page+5<#data.rounds then button(body,"下一页",110,38,655,82,function() showRounds(code,page+6) end) end
            button(body,"返回战绩",136,38,240,30,function() openHistory(historyPage) end)
            if PURE_JAVA_HALL then
                button(body,"申诉本桌",136,38,696,30,function() openRoomAppeal(code) end)
            end
        end)
    end
    openHistory=function(page,nextCursor)
        if pending then return end
        local before=nextCursor or (page and cursors[page]) or 0
        send("history",{level=level,before=before},function(data)
            if not page then cursors={}; page=1 end
            historyPage,cursors[page]=page,before
            browsing=true
            historyControls()
            label(body,names[level].." · 我的战绩",468,420,24,gold)
            data = type(data) == "table" and data or {}
            local roomsList = type(data.rooms) == "table" and data.rooms or {}
            data.rooms = roomsList
            if #roomsList==0 then label(body,"暂无已结束的好友桌",468,236,20) end
            for i,item in ipairs(data.rooms) do
                local date=os.date("%Y-%m-%d %H:%M",item.endedAt)
                local phaseLabel=phases[item.phase] or tostring(item.phase or "已结算")
                local text=string.format("%s    房号 %d    %s    累计 %+d",date,tonumber(item.code) or 0,phaseLabel,tonumber(item.points) or 0)
                button(body,text,740,38,468,365-(i-1)*46,function() showRounds(item.code,1) end)
            end
            if page>1 then button(body,"上一页",110,38,280,82,function() openHistory(page-1) end) end
            if data.more and #data.rooms > 0 then button(body,"下一页",110,38,655,82,function()
                openHistory(page+1,data.rooms[#data.rooms].code)
            end) end
        end)
    end
    -- 统一单层烤漆顶栏（玩法徽标 + 烫金名 + 房号/局数/阶段 + 斗地主鎏金底牌挂牌 + 精致胶囊按钮组）
    drawHeader = function(s)
        headerLayer:removeAllChildren()
        local cy = 31
        local catIconPath = "hall/res/qiangyun/game/" .. categoryForLevel(level) .. ".png"
        local titleX = 18
        if hasSkinAssets() and hasRuntimeFile(catIconPath) then
            local gi = ccui.ImageView:create(catIconPath)
            gi:ignoreContentAdaptWithSize(false)
            gi:setContentSize(cc.size(26, 26))
            gi:setPosition(26, cy)
            gi:setTouchEnabled(false)
            headerLayer:addChild(gi, 2)
            titleX = 46
        else
            box(headerLayer, 3, 20, 14, cy - 10, theme.brass):setTouchEnabled(false)
            titleX = 24
        end
        local gTitle = names[level] or "好友桌"
        local tl = label(headerLayer, gTitle, titleX, cy, 18, activeGold)
        tl:setAnchorPoint(cc.p(0, 0.5))
        local utfW = 0
        for ch in gTitle:gmatch("[%z\1-\127\194-\244][\128-\191]*") do
            utfW = utfW + (#ch >= 3 and 18 or 11)
        end
        local titleEnd = titleX + utfW
        box(headerLayer, 1, 16, titleEnd + 10, cy - 8, theme.brass, 150):setTouchEnabled(false)

        if s then
            local board = s.board or {}
            local phaseTitle = phases[s.phase] or s.phase
            local roomText = "房 " .. tostring(s.code) .. " · " .. (s.roundNo or 1) .. "/" .. (s.roundLimit or 1) .. "局"
            local rl = label(headerLayer, roomText, titleEnd + 20, cy, 13, paper)
            rl:setAnchorPoint(cc.p(0, 0.5))
            pillBadge(headerLayer, "当前：" .. phaseTitle, 94, 22, titleEnd + 212, cy, "red", 11, paper)

            if (level == 324 or level == 9324) and s.phase ~= "WAITING" then
                local tabW, tabH = 204, 46
                local tab = ccui.Layout:create()
                tab:setContentSize(cc.size(tabW, tabH))
                tab:setPosition(562 - tabW / 2, 56 - tabH)
                tab:setTouchEnabled(false)
                headerLayer:addChild(tab, 3)
                if hasSkinAssets() and hasRuntimeFile(tableSkinBase .. "header-kitty-tab.png") then
                    local kImg = ccui.ImageView:create(tableSkinBase .. "header-kitty-tab.png")
                    kImg:setScale9Enabled(true)
                    kImg:setCapInsets(cc.rect(24, 10, 172, 24))
                    kImg:setContentSize(cc.size(tabW, tabH))
                    kImg:setPosition(tabW / 2, tabH / 2)
                    kImg:setTouchEnabled(false)
                    tab:addChild(kImg, 0)
                else
                    surfaceBox(tab, tabW, tabH, 0, 0, "inset", jadePanel, 236)
                end
                local mult = board.multiplier or 0
                pillBadge(tab, tostring(mult) .. "倍", 46, 20, 31, 22, "gold", 11, paper)
                label(tab, "底牌", 72, 22, 11, theme.lightMuted):setTouchEnabled(false)
                local bottomCards = (board.bottom and #board.bottom > 0) and board.bottom or {0, 0, 0}
                renderCardRow(tab, bottomCards, level, 144, 22, 22, 30, 90, true)
            end

            if s.phase ~= "WAITING" and s.phase ~= "FINISHED" and s.phase ~= "CLOSED" and s.phase ~= "INTERMISSION" then
                if s.voteCount then
                    pillBadge(headerLayer, "解散 " .. s.voteCount .. "/" .. s.capacity, 82, 24, 715, cy, "gold", 11, paper)
                else
                    button(headerLayer, "提议解散", 82, 30, 715, cy, function() act("dissolveYes") end, "header")
                end
            end
        else
            pillBadge(headerLayer, "好友桌", 56, 20, titleEnd + 48, cy, "dark", 11, paper)
        end

        button(headerLayer, "我的战绩", 82, 30, 807, cy, function() openHistory() end, "header")
        button(headerLayer, "返回大厅", 82, 30, 899, cy, function() root:removeFromParent() end, "header")
    end

    local roomNumber=""
    home=function()
        drawHeader(nil)
        body:removeAllChildren()
        surfaceBox(body,920,458,8,6,"panel",jadeDark,230)
        -- 先按实际字形测量规则：短规则收起，长规则可以在暗金玻璃卡内上下滑动（告别刺眼大白块）。
        local rules=surfaceBox(body,896,1,20,0,"inset",jadePanel,240)
        local info=label(rules,setup[level] or terms or "正在读取本桌的独立规则…",0,0,16,paper)
        info:setAnchorPoint(cc.p(0,1))
        info:setTextAreaSize(cc.size(722,0))
        local textHeight=math.ceil(info:getContentSize().height)
        local ruleHeight=math.max(76,math.min(150,textHeight+32))
        local ruleY=452-ruleHeight
        rules:setContentSize(cc.size(896,ruleHeight))
        rules:setPositionY(ruleY)
        for _, ch in ipairs(rules:getChildren()) do
            if ch.setScale9Enabled then
                ch:setContentSize(cc.size(896, ruleHeight))
                ch:setPosition(448, ruleHeight / 2)
            end
        end
        local catIconPath = "hall/res/qiangyun/game/" .. categoryForLevel(level) .. ".png"
        if hasSkinAssets() and hasRuntimeFile(catIconPath) then
            local gi = ccui.ImageView:create(catIconPath)
            gi:ignoreContentAdaptWithSize(false); gi:setContentSize(cc.size(34, 34)); gi:setPosition(34, ruleHeight / 2); gi:setTouchEnabled(false)
            rules:addChild(gi, 2)
            label(rules,"本桌规则",58,ruleHeight/2,19,activeGold):setAnchorPoint(cc.p(0,0.5))
            box(rules,1,ruleHeight-32,146,16,theme.brass,140)
        else
            label(rules,"本桌规则",22,ruleHeight/2,20,activeGold):setAnchorPoint(cc.p(0,0.5))
            box(rules,1,ruleHeight-32,126,16,theme.brass,140)
        end
        local ruleTextX = (hasSkinAssets() and hasRuntimeFile(catIconPath)) and 160 or 144
        if textHeight>ruleHeight-32 then
            local scroll=ccui.ScrollView:create()
            scroll:setDirection(ccui.ScrollViewDir.vertical)
            scroll:setContentSize(cc.size(726,ruleHeight-32))
            scroll:setInnerContainerSize(cc.size(726,textHeight))
            scroll:setPosition(ruleTextX,16)
            scroll:setTouchEnabled(true)
            rules:addChild(scroll)
            info:retain()
            info:removeFromParent()
            scroll:addChild(info)
            info:release()
            info:setPosition(0,textHeight)
            scroll:jumpToTop()
        else
            info:setPosition(ruleTextX,(ruleHeight+textHeight)/2)
        end

        local code=cached:getIntegerForKey(cacheKey,0)
        local cardY=code~=0 and 62 or 22
        local cardHeight=ruleY-16-cardY
        local function actionCard(x,title)
            local card=surfaceBox(body,440,cardHeight,x,cardY,"card-dark",jadePanel,248)
            label(card,title,22,cardHeight-30,22,gold):setAnchorPoint(cc.p(0,0.5))
            box(card,396,1,22,cardHeight-54,theme.brass,110)
            return card
        end
        local create=actionCard(20,"开桌局数")
        local join=actionCard(476,"加入房号")
        local rowY=level==308 and (cardHeight+68)/2 or cardHeight/2+8
        for i,count in ipairs({1,10,20}) do
            button(create,tostring(count).." 局",124,44,85+(i-1)*135,rowY,function()
                rounds=count; creationKey=nil; home()
            end,count==rounds and "selected")
        end
        if level==308 then
            button(create,red and "红中癞子" or "无红中",190,44,119,rowY-52,function()
                red=not red; creationKey=nil; home()
            end,red and "amber" or false)
            button(create,birdName(birdCounts[birdIndex]),190,44,321,rowY-52,function()
                birdIndex=birdIndex%#birdCounts+1; creationKey=nil; home()
            end,birdCounts[birdIndex] ~= 0 and "amber" or false)
        end
        local fieldBg=surfaceBox(join,396,50,22,rowY-25,"inset",jadeDark,242)
        local field=ccui.EditBox:create(cc.size(368,48),ccui.Scale9Sprite:create())
        field:setInputMode(cc.EDITBOX_INPUT_MODE_NUMERIC)
        field:setPlaceHolder("输入八位房号")
        field:setMaxLength(8)
        field:setFontName(font)
        field:setFontSize(22)
        field:setFontColor(activeGold)
        field:setPlaceholderFontName(font)
        field:setPlaceholderFontSize(18)
        field:setPlaceholderFontColor(theme.lightMuted)
        field:setText(roomNumber)
        field:setPosition(198,25)
        local focus=box(fieldBg,374,2,11,3,activeGold)
        focus:setVisible(false)
        field:registerScriptEditBoxHandler(function(event)
            focus:setVisible(event=="began" or event=="changed")
            roomNumber=field:getText()
        end)
        fieldBg:addChild(field)
        local function doJoinRoom(number)
            if #number~=8 or not number:match("^%d+$") then setMsg("请输入八位房号"); return end
            if not setup[level] and not terms then
                roomNumber=number
                deferredHomeAction=function() doJoinRoom(number) end
                setMsg("正在同步本桌独立规则，稍候自动加入…")
                send("current",{level=level})
                return
            end
            send("join",{level=level,code=number})
        end
        local function doCreateRoom()
            if not setup[level] and not terms then
                deferredHomeAction=doCreateRoom
                setMsg("正在同步本桌独立规则，稍候自动开桌…")
                send("current",{level=level})
                return
            end
            if not creationKey then
                local key="friendCreateSequence"
                local n=cached:getIntegerForKey(key,0)+1
                cached:setIntegerForKey(key,n); cached:flush()
                creationKey=crypto.md5(table.concat({tostring(token),tostring(os.time()),tostring(n)},":"),false)
            end
            send("create",{level=level,requestId=creationKey,rounds=rounds,red=tostring(red),birds=birdCounts[birdIndex]},function(s) creationKey=nil; show(s) end)
        end
        button(join,"凭房号加入",396,48,220,44,function()
            doJoinRoom(field:getText())
        end,"jade")
        button(create,"创建牌桌",396,48,220,44,doCreateRoom,"primary")
        if code~=0 then button(body,"查看上桌",180,40,468,32,function()
            send("state",{code=code},nil,false,function() remember(nil); home() end)
        end) end
    end

    -- 绘制桌面对手人物框（紧致三色温漆面卡 + 水墨暗金纹章头像 + 紧凑余牌槽，彻底消除空黑留白）
    local function drawOpponentSeat(s, seatIdx, roleTag, statusTag, isFolded, x, y, horizontal, phaseTitle)
        local isTurn = (not isFolded) and (s.turn == seatIdx and s.phase ~= "FINISHED" and s.phase ~= "CLOSED" and s.phase ~= "INTERMISSION")
        local w, h = horizontal and 268 or 176, horizontal and 54 or 92
        local frameTex = isTurn and "card-featured" or "panel"
        local frame = surfaceBox(body, w, h, x - w / 2, y - h / 2, frameTex, jadeDark, isFolded and 185 or 244)

        local uid = s.players[seatIdx + 1]
        local cnt = s.counts and s.counts[seatIdx + 1] or 0
        local lowCards = cnt > 0 and cnt <= 2 and isStandardPoker(level) and not isFolded
        local nick = (s.playerNames and s.playerNames[seatIdx + 1])
        local displayName = (nick and nick ~= "") and nick or ("玩家 " .. tostring(uid))

        if horizontal then
            attachAvatarMedallion(frame, 36, 28, h / 2, seatIdx + 1, isTurn, false)
            local nm = label(frame, displayName, 58, h - 16, 15, isFolded and theme.lightMuted or paper)
            nm:setAnchorPoint(cc.p(0, 0.5))
            if roleTag then
                pillBadge(frame, roleTag, 48, 20, w - 32, h - 16, "gold", 11, paper)
            end
            makeCardBackIcon(frame, 14, 19, 65, 16, level)
            local cl = label(frame, tostring(cnt) .. " 张", 78, 16, 14, isFolded and theme.lightMuted or (lowCards and warnRed or activeGold))
            cl:setAnchorPoint(cc.p(0, 0.5))
            if isFolded then
                pillBadge(frame, "已弃牌", 58, 20, w - 38, 16, "dark", 11, warnRed)
            elseif isTurn then
                pillBadge(frame, "思考中", 60, 20, w - 39, 16, "red", 11, paper)
            elseif statusTag then
                pillBadge(frame, statusTag, 66, 20, w - 42, 16, "dark", 11, activeGold)
            end
        else
            attachAvatarMedallion(frame, 44, 31, 48, seatIdx + 1, isTurn, false)
            local nm = label(frame, displayName, 61, 72, 14, isFolded and theme.lightMuted or paper)
            nm:setAnchorPoint(cc.p(0, 0.5))
            if roleTag and (isTurn or statusTag) then
                pillBadge(frame, roleTag, 42, 18, 82, 48, "gold", 10, paper)
                if isTurn then
                    pillBadge(frame, "思考中", 52, 18, 134, 48, "red", 10, paper)
                else
                    pillBadge(frame, statusTag, 54, 18, 135, 48, "dark", 10, activeGold)
                end
            elseif roleTag then
                pillBadge(frame, roleTag, 48, 18, 85, 48, "gold", 10, paper)
            elseif isFolded then
                pillBadge(frame, "已弃牌", 54, 18, 88, 48, "dark", 10, warnRed)
            elseif isTurn then
                pillBadge(frame, "思考中", 54, 18, 88, 48, "red", 10, paper)
            elseif statusTag then
                pillBadge(frame, statusTag, 60, 18, 91, 48, "dark", 10, activeGold)
            end
            -- 右下紧凑余牌槽（消除原大空黑框）
            local tray = surfaceBox(frame, 104, 26, 61, 9, "inset", jadePanel, 240)
            makeCardBackIcon(tray, 14, 19, 15, 13, level)
            local cl = label(tray, tostring(cnt) .. " 张", 29, 13, 14, isFolded and theme.lightMuted or (lowCards and warnRed or activeGold))
            cl:setAnchorPoint(cc.p(0, 0.5))
        end
    end

    render=function()
        body:removeAllChildren()
        local s=state
        local board=s.board or {}
        local phaseTitle = phases[s.phase] or s.phase
        drawHeader(s)

        -- 若正在解散投票，在顶栏右下方展示紧凑悬浮投票确认条
        if s.voteCount and s.phase~="WAITING" and s.phase~="FINISHED" and s.phase~="CLOSED" and s.phase~="INTERMISSION" then
            if not s.voted then button(body,"同意解散",92,30,758,452,function() act("dissolveYes") end,"primary") end
            button(body,s.voted and "撤回提议" or "不同意",92,30,872,452,function() act("dissolveNo") end)
        end

        -- 等候入座界面（四神兽圆章头像 + 房号铭牌）
        if s.phase=="WAITING" then
            local card = surfaceBox(body, 696, 332, 120, 78, "panel", jadeDark, 245)
            label(card, "等待好友入座", 348, 300, 24, activeGold)
            local codePlate = surfaceBox(card, 286, 48, 205, 234, "inset", jadePanel, 250)
            label(codePlate, "房号  " .. tostring(s.code), 143, 24, 24, activeGold)
            label(card, "将房号告诉好友，" .. s.capacity .. " 人到齐后自动发牌", 348, 212, 16, paper)

            local cap = s.capacity or 3
            local slotW = math.min(156, math.floor(624 / cap) - 10)
            for idx = 1, cap do
                local uid = s.players and s.players[idx]
                local sx = 348 + (idx - (cap + 1) / 2) * (slotW + 12)
                local isMe = uid and (idx - 1 == s.seat)
                local seatBox = surfaceBox(card, slotW, 108, sx - slotW / 2, 86, uid and "card-featured" or "inset", jadePanel, 240)
                if uid then
                    attachAvatarMedallion(seatBox, 42, slotW / 2, 70, idx, isMe, isMe)
                    local who = isMe and "我 · 已入座" or ("玩家 " .. tostring(uid))
                    label(seatBox, who, slotW / 2, 22, 14, isMe and activeGold or paper)
                else
                    pillBadge(seatBox, idx .. "座", 44, 20, slotW / 2, 68, "dark", 12, theme.lightMuted)
                    label(seatBox, "等待加入", slotW / 2, 34, 14, theme.lightMuted)
                end
            end

            if s.mahjong then
                label(card, (s.mahjong.red and "红中癞子" or "无红中") .. " · " .. birdName(s.mahjong.birds), 348, 58, 15, activeGold)
            end
            if s.waitingMinutes then
                label(card, s.waitingMinutes .. " 分钟无人加入或退出后，房间自动解散", 348, 30, 13, theme.lightMuted)
            end
            button(body, "复制房号", 156, 44, 376, 38, function()
                local okApi, supApi = pcall(require, "hall.support.SupportApi")
                local copied = okApi and supApi and supApi.copyToClipboard
                    and supApi.copyToClipboard("强运房号", "房号已复制", tostring(s.code))
                setMsg(copied and ("房号 " .. tostring(s.code) .. " 已复制，发送给好友即可入座")
                    or ("本桌房号：" .. tostring(s.code) .. "，请告知好友输入房号加入"))
            end, "jade")
            button(body, "退出等候", 156, 44, 560, 38, function() act("leave") end)
            return
        end

        -- 结算 / 局间结算界面（支持真实小牌与牌型徽章嵌入每席战绩行）
        if s.phase=="FINISHED" or s.phase=="CLOSED" or s.phase=="INTERMISSION" then
            local panel = surfaceBox(body, 884, 404, 26, 16, "panel", jadeDark, 246)
            local headline = board.outcome or (s.phase == "CLOSED" and "牌桌已解散" or (s.phase == "INTERMISSION" and "本局结算" or "牌桌总结算"))
            label(panel, headline, 442, 374, 22, activeGold)
            box(panel, 820, 1, 32, 352, theme.line, 150):setTouchEnabled(false)

            local scoreCount = #(s.points or {})
            local hasInlineHands = board.hands and #board.hands > 0
            local rowH = hasInlineHands and 48 or 40
            local rowStep = hasInlineHands and 54 or 46
            local isDomino = (level == 315 or level == 318)
            if hasInlineHands and level == 365 and #board.hands == 3 then
                label(panel, "头道", 270, 342, 12, theme.lightMuted)
                label(panel, "中道", 376, 342, 12, theme.lightMuted)
                label(panel, "尾道", 506, 342, 12, theme.lightMuted)
            end
            for i,points in ipairs(s.points or {}) do
                local last=s.lastPoints and s.lastPoints[i] or points
                local rowY = (hasInlineHands and level == 365 and 308 or 318) - (i - 1) * rowStep
                local rowBg = surfaceBox(panel, 820, rowH, 32, rowY - rowH / 2, (i - 1 == s.seat) and "card-featured" or "inset", jadePanel, 235)
                local who = label(rowBg, seatLabel(s, i - 1), 16, rowH / 2, 16, (i - 1 == s.seat) and activeGold or paper)
                who:setAnchorPoint(cc.p(0, 0.5))

                if hasInlineHands then
                    if level == 365 and #board.hands == 3 then
                        local fCards = board.hands[1] and board.hands[1][i] or {}
                        local mCards = board.hands[2] and board.hands[2][i] or {}
                        local bCards = board.hands[3] and board.hands[3][i] or {}
                        renderCardRow(rowBg, fCards, level, 238, rowH / 2, 24, 34, 68, true)
                        renderCardRow(rowBg, mCards, level, 344, rowH / 2, 24, 34, 108, true)
                        renderCardRow(rowBg, bCards, level, 474, rowH / 2, 24, 34, 108, true)
                    elseif board.hands[i] and #board.hands[i] > 0 then
                        renderCardRow(rowBg, board.hands[i], level, 334, rowH / 2, isDomino and 18 or 28, 38, 224, true)
                        local rText, rStyle = handRankBadge(board.hands[i], level)
                        if rText then
                            pillBadge(rowBg, rText, 64, 22, 500, rowH / 2, rStyle, 11, paper)
                        end
                    end
                end

                if s.phase ~= "CLOSED" then
                    local lastLbl = label(rowBg, string.format("本局 %+d", last), hasInlineHands and 634 or 500, rowH / 2, 17, last >= 0 and winGreen or warnRed)
                    lastLbl:setAnchorPoint(cc.p(0.5, 0.5))
                end
                local totLbl = label(rowBg, string.format("累计 %+d", points), 802, rowH / 2, 17, points >= 0 and activeGold or warnRed)
                totLbl:setAnchorPoint(cc.p(1, 0.5))
            end

            local extraY = math.min(170, 300 - scoreCount * rowStep)
            if board.winningHand and #board.winningHand > 0 then
                label(panel, "胡牌", 64, extraY, 15, activeGold)
                renderCardRow(panel, board.winningHand, level, 464, extraY, word[level] and 20 or 32, word[level] and 50 or 46, 720, true)
                extraY = extraY - 54
            end
            if board.birds and #board.birds > 0 then
                label(panel, "鸟牌", 64, extraY, 15, activeGold)
                renderCardRow(panel, board.birds, level, 464, extraY, 32, 46, 680, true)
                extraY = extraY - 50
            end

            if s.phase=="INTERMISSION" then
                button(body,"结束此桌",160,44,363,46,function() act("leave") end)
                button(body,s.ready and ("已准备 "..s.readyCount.."/"..s.capacity) or "准备下一局",174,44,570,46,
                    function() if not s.ready then act("next") end end,"primary")
            else
                if PURE_JAVA_HALL then
                    button(body,"申诉本局",152,44,368,46,function() openRoomAppeal(s.code) end)
                    button(body,"返回开桌",170,44,562,46,function() remember(nil); state=nil; home() end,"primary")
                else
                    button(body,"返回开桌",170,44,468,46,function() remember(nil); state=nil; home() end,"primary")
                end
            end
            return
        end

        -- 判定每个座位的身份徽章（地主 / 庄家）与押注/弃牌状态
        local function roleFor(seatIdx)
            if (level == 324 or level == 9324) and board.landlord == seatIdx then return "地主" end
            if board.banker ~= nil and board.banker == seatIdx then return "庄家" end
            return nil
        end
        local function seatStatusFor(seatIdx)
            if board.out and board.out[seatIdx + 1] then return "已弃牌", true end
            if board.stakes and board.stakes[seatIdx + 1] and board.stakes[seatIdx + 1] > 0 then
                return "押 " .. tostring(board.stakes[seatIdx + 1]) .. " 分", false
            end
            if board.paid and board.paid[seatIdx + 1] and board.paid[seatIdx + 1] > 0 then
                return "投 " .. tostring(board.paid[seatIdx + 1]) .. " 分", false
            end
            return nil, false
        end

        -- 按相对座位排布桌面对手人物框（充分利用单层烤漆顶栏释放出的顶部桌布空间）
        local totalSeats = #(s.players or {})
        local mySeat = s.seat or 0
        local hasTopSeat = (totalSeats == 2 or totalSeats >= 4)
        local function placeOpp(seatIdx, x, y, horizontal)
            local st, folded = seatStatusFor(seatIdx)
            drawOpponentSeat(s, seatIdx, roleFor(seatIdx), st, folded, x, y, horizontal, phaseTitle)
        end
        if totalSeats == 2 then
            local opp = (mySeat + 1) % 2
            placeOpp(opp, 468, 434, true)
        elseif totalSeats == 3 then
            local rightSeat = (mySeat + 1) % 3
            local leftSeat = (mySeat + 2) % 3
            placeOpp(leftSeat, 90, 356, false)
            placeOpp(rightSeat, 846, 356, false)
        elseif totalSeats >= 4 then
            local rightSeat = (mySeat + 1) % totalSeats
            local topSeat = (mySeat + 2) % totalSeats
            local leftSeat = (mySeat + 3) % totalSeats
            placeOpp(leftSeat, 90, 342, false)
            placeOpp(rightSeat, 846, 342, false)
            placeOpp(topSeat, 468, 434, true)
        end

        -- 牌九实时配门预览标签引用（供选牌回调动态更新大/小门点数）
        local liveArrangeHintLbl = nil

        -- 中央出牌与局面区（4人桌可用 y=220..402 共182px；3人桌可用 y=220..462 共242px）
        local showedCenterWait = false
        if board.wall then
            local hasChi = (board.chi and #board.chi > 0 and s.actions and s.actions[1] == "chi")
            if totalSeats <= 3 then
                -- 3人跑胡子 / 荆楚花牌 / 96扑克：大尺寸清晰小牌弃牌河
                local compH = hasChi and 52 or 58
                local compY = hasChi and 406 or 398
                local compass = surfaceBox(body, 320, compH, 308, compY, "panel", jadeDark, 232)
                pillBadge(compass, "牌墙 余 " .. tostring(board.wall) .. " 张", 116, 20, 74, compH * 0.70, "gold", 12, paper)
                local dl = label(compass, board.discard ~= 0 and "最新弃牌：" .. safeCardName(board.discard, level) or "尚未弃牌", 16, compH * 0.28, 13, theme.lightMuted)
                dl:setAnchorPoint(cc.p(0, 0.5))
                if board.discard and board.discard ~= 0 then
                    local dw = usesPokerSprites(level) and 32 or (word[level] and 18 or 30)
                    local dh = compH - 10
                    createCardView(compass, board.discard, level, dw, dh, 278, compH / 2, nil, true)
                end

                local panelH = hasChi and 40 or 48
                local stepY = hasChi and 44 or 52
                local topY = hasChi and 354 or 342
                for i, river in ipairs(board.rivers or {}) do
                    local groups = {}
                    if board.groups then
                        for _, g in ipairs(board.groups[i] or {}) do groups[#groups + 1] = faces(g, level) end
                    elseif board.melds then
                        for _, g in ipairs(board.melds[i] or {}) do groups[#groups + 1] = safeCardName(g.tile, level) .. "×" .. g.copies end
                    end
                    local recent = {}
                    for n = math.max(1, #river - 7), #river do recent[#recent + 1] = river[n] end
                    local py = topY - (i - 1) * stepY
                    local rb = surfaceBox(body, 552, panelH, 192, py, "inset", jadeDark, 212)
                    pillBadge(rb, i .. "座", 38, 20, 26, panelH / 2, i - 1 == mySeat and "red" or "dark", 11, paper)
                    if #recent > 0 then
                        local tw = usesPokerSprites(level) and 28 or (word[level] and 19 or 30)
                        local th = panelH - 6
                        local sx = 68
                        for _, rc in ipairs(recent) do
                            createCardView(rb, rc, level, tw, th, sx, panelH / 2, nil, true)
                            sx = sx + tw + 4
                        end
                    else
                        local em = label(rb, "暂无弃牌", 58, panelH / 2, 12, theme.lightMuted)
                        em:setAnchorPoint(cc.p(0, 0.5))
                    end
                    if #groups > 0 then
                        local ml = label(rb, "明组：" .. table.concat(groups, " / "), 540, panelH / 2, 12, activeGold)
                        ml:setAnchorPoint(cc.p(1, 0.5))
                    end
                end
                if hasChi then
                    local choices = {}
                    for _, g in ipairs(board.chi) do choices[#choices + 1] = faces(g, level) end
                    pillBadge(body, "可选吃牌：" .. table.concat(choices, " / "), 552, 24, 468, 238, "red", 12, activeGold)
                end
            else
                -- 4人麻将：中央罗盘牌墙 + 2x2 放大版 3D 麻将弃牌河 (24x36) + 真实 3D 明组牌面
                local compH = hasChi and 48 or 54
                local compY = hasChi and 348 or 342
                local compass = surfaceBox(body, 312, compH, 312, compY, "panel", jadeDark, 232)
                pillBadge(compass, "牌墙 余 " .. tostring(board.wall) .. " 张", 112, 20, 72, compH * 0.68, "gold", 12, paper)
                local dl = label(compass, board.discard ~= 0 and "最新弃牌：" .. safeCardName(board.discard, level) or "尚未弃牌", 16, compH * 0.28, 12, theme.lightMuted)
                dl:setAnchorPoint(cc.p(0, 0.5))
                if board.discard and board.discard ~= 0 then
                    createCardView(compass, board.discard, level, 32, compH - 8, 272, compH / 2, nil, true)
                end

                local panelW = 276
                local panelH = hasChi and 38 or 48
                for i, river in ipairs(board.rivers or {}) do
                    local recent = {}
                    for n = math.max(1, #river - 5), #river do recent[#recent + 1] = river[n] end
                    local col = (i - 1) % 2
                    local row = math.floor((i - 1) / 2)
                    local px = col == 0 and 186 or 474
                    local py = row == 0 and (hasChi and 298 or 284) or (hasChi and 254 or 230)
                    local rb = surfaceBox(body, panelW, panelH, px, py, "inset", jadeDark, 212)
                    pillBadge(rb, i .. "座", 36, 18, 24, panelH / 2, i - 1 == mySeat and "red" or "dark", 10, paper)
                    if #recent > 0 then
                        local tw = hasChi and 20 or 25
                        local th = panelH - 8
                        local sx = 58
                        for _, rc in ipairs(recent) do
                            createCardView(rb, rc, level, tw, th, sx, panelH / 2, nil, true)
                            sx = sx + tw + 2
                        end
                    else
                        local em = label(rb, "无弃牌", 52, panelH / 2, 12, theme.lightMuted)
                        em:setAnchorPoint(cc.p(0, 0.5))
                    end
                    local meldTiles = {}
                    if board.melds and board.melds[i] and #board.melds[i] > 0 then
                        local m = board.melds[i][1]
                        for k = 1, math.min(4, m.copies or 3) do meldTiles[#meldTiles + 1] = m.tile end
                    elseif board.groups and board.groups[i] and #board.groups[i] > 0 then
                        for _, c in ipairs(board.groups[i][1]) do meldTiles[#meldTiles + 1] = c end
                    end
                    if #meldTiles > 0 then
                        local mw = hasChi and 16 or 20
                        local mh = panelH - 12
                        local rightX = panelW - 14
                        for k = #meldTiles, 1, -1 do
                            createCardView(rb, meldTiles[k], level, mw, mh, rightX, panelH / 2, nil, true)
                            rightX = rightX - (mw + 1)
                        end
                    end
                end
                if hasChi then
                    local choices = {}
                    for _, g in ipairs(board.chi) do choices[#choices + 1] = faces(g, level) end
                    pillBadge(body, "可选吃牌：" .. table.concat(choices, " / "), 556, 22, 468, 234, "red", 12, activeGold)
                end
            end
        elseif board.summary then
            local summaryY = hasTopSeat and 382 or 432
            if level == 365 then
                -- 新十三水：顶栏提示 + 宽敞三道（头/中/尾）可视化摆牌台
                potPlaque(body, board.summary, 520, 30, 468, summaryY, false, 14)
                local tray = surfaceBox(body, 558, 118, 189, 238, "panel", jadeDark, 228)
                local headCards = board.head or {}
                local hasHead = #headCards > 0
                local lane1 = surfaceBox(tray, 168, 102, 10, 8, hasHead and "card-featured" or "inset", jadePanel, 235)
                pillBadge(lane1, "头道 · 3张", 88, 20, 84, 86, hasHead and "gold" or "dark", 11, paper)
                if hasHead then
                    renderCardRow(lane1, headCards, level, 84, 38, 40, 56, 146, true)
                else
                    label(lane1, "点选 3 张放入", 84, 40, 13, theme.lightMuted)
                end
                local lane2 = surfaceBox(tray, 182, 102, 188, 8, hasHead and "card-featured" or "inset", jadePanel, 235)
                pillBadge(lane2, "中道 · 5张", 88, 20, 91, 86, hasHead and "red" or "dark", 11, paper)
                for slot = 1, 5 do
                    surfaceBox(lane2, 24, 36, 18 + (slot - 1) * 29, 26, "inset", jadeDark, 150)
                end
                label(lane2, hasHead and "点选 5 张放入" or "待头道完成", 91, 13, 11, hasHead and activeGold or theme.lightMuted)
                local lane3 = surfaceBox(tray, 168, 102, 380, 8, "inset", jadePanel, 235)
                pillBadge(lane3, "尾道 · 5张", 88, 20, 84, 86, "dark", 11, theme.lightMuted)
                for slot = 1, 5 do
                    surfaceBox(lane3, 22, 36, 17 + (slot - 1) * 27, 26, "inset", jadeDark, 140)
                end
                label(lane3, "余 5 张自动入尾道", 84, 13, 11, theme.lightMuted)
            elseif board.lead ~= nil then
                -- 510K / 泰和过炸 / 新化打炸 / 沅江千分
                potPlaque(body, board.summary, 520, 34, 468, summaryY, false, 14)
                if #board.lead > 0 then
                    pillBadge(body, shortSeat(s, board.leader) .. " · 出牌", 148, 22, 468, 344, "dark", 12, activeGold)
                    renderCardRow(body, board.lead, level, 468, 284, 60, 82, 520, false)
                else
                    local turnOwner = s.turn ~= nil and shortSeat(s, s.turn) or ""
                    local statusText = (s.turn == mySeat) and "轮到你领出" or ("等待 " .. turnOwner .. " 领出…")
                    local banner = surfaceBox(body, 296, 46, 320, 272, "panel", jadeDark, 230)
                    label(banner, statusText, 148, 23, 17, activeGold)
                    showedCenterWait = true
                end
            else
                -- 牌九 / 推锅牌九 / 无限斗公牛 / 欢乐金花 / 快乐三公：赌场底池铭牌 + 对手暗牌扇 + 带牌型徽章的亮牌台
                potPlaque(body, board.summary, 444, 34, 468, summaryY, true, 14)

                local nonEmpty = {}
                for i, h in ipairs(board.hands or {}) do
                    if #h > 0 then nonEmpty[#nonEmpty + 1] = {seat = i, cards = h} end
                end
                local isDomino = (level == 315 or level == 318)
                if #nonEmpty >= 4 then
                    for idx, entry in ipairs(nonEmpty) do
                        local col = (idx - 1) % 2
                        local row = math.floor((idx - 1) / 2)
                        local sx = col == 0 and 186 or 474
                        local sy = row == 0 and 298 or 234
                        local slot = surfaceBox(body, 276, 56, sx, sy, entry.seat - 1 == mySeat and "card-featured" or "panel", jadeDark, 234)
                        pillBadge(slot, entry.seat .. "座", 40, 20, 28, 28, entry.seat - 1 == mySeat and "gold" or "dark", 11, paper)
                        local rText, rStyle = handRankBadge(entry.cards, level)
                        renderCardRow(slot, entry.cards, level, rText and 132 or 162, 28, isDomino and 20 or 34, 46, rText and 146 or 198, true)
                        if rText then
                            pillBadge(slot, rText, 60, 22, 238, 28, rStyle, 11, paper)
                        end
                    end
                elseif #nonEmpty > 0 then
                    local slotW = math.min(178, math.floor(552 / #nonEmpty) - 8)
                    local slotH = hasTopSeat and 112 or 124
                    local cy = hasTopSeat and 296 or 334
                    for idx, entry in ipairs(nonEmpty) do
                        local cx = 468 + (idx - (#nonEmpty + 1) / 2) * (slotW + 10)
                        local slot = surfaceBox(body, slotW, slotH, cx - slotW / 2, cy - slotH / 2, entry.seat - 1 == mySeat and "card-featured" or "panel", jadeDark, 234)
                        pillBadge(slot, entry.seat .. "座 亮牌", 82, 20, slotW / 2, slotH - 14, entry.seat - 1 == mySeat and "gold" or "dark", 11, paper)
                        renderCardRow(slot, entry.cards, level, slotW / 2, slotH / 2 + 2, isDomino and 24 or 42, isDomino and 56 or 58, slotW - 14, true)
                        local rText, rStyle = handRankBadge(entry.cards, level)
                        if rText then
                            pillBadge(slot, rText, 64, 20, slotW / 2, 14, rStyle, 11, paper)
                        end
                    end
                else
                    if totalSeats == 3 then
                        local rightSeat = (mySeat + 1) % 3
                        local leftSeat = (mySeat + 2) % 3
                        for _, side in ipairs({{seat = leftSeat, cx = 250}, {seat = rightSeat, cx = 686}}) do
                            local _, folded = seatStatusFor(side.seat)
                            local ocnt = s.counts and s.counts[side.seat + 1] or 0
                            if ocnt > 0 and not folded then
                                local backs = {}
                                for k = 1, math.min(5, ocnt) do backs[k] = 0 end
                                renderCardRow(body, backs, level, side.cx, 356, 36, 50, 96, true)
                            end
                        end
                    end
                    local turnOwner = s.turn ~= nil and shortSeat(s, s.turn) or ""
                    local hint
                    if s.phase == "BET" then
                        hint = (s.turn == mySeat) and "轮到你下注，请选择下方注额" or ("等待 " .. turnOwner .. " 下注…")
                    elseif s.phase == "ARRANGE" then
                        hint = (s.turn == mySeat) and "点选两张骨牌配成大/小门，或点代出" or ("等待 " .. turnOwner .. " 配门…")
                    elseif s.phase == "GRAB" then
                        hint = (s.turn == mySeat) and "轮到你抢庄，请选择倍率" or ("等待 " .. turnOwner .. " 抢庄…")
                    elseif s.phase == "REVEAL" then
                        hint = (s.turn == mySeat) and "已发牌，点击下方「亮牌」摊牌比大小" or ("等待 " .. turnOwner .. " 亮牌…")
                    elseif s.phase == "POT" then
                        hint = (s.turn == mySeat) and "轮到庄家决定留庄、续锅或切锅" or ("等待庄家决定锅底…")
                    else
                        hint = (s.turn == mySeat) and ("轮到你" .. phaseTitle) or ("等待 " .. turnOwner .. " " .. phaseTitle .. "…")
                    end
                    local cy = hasTopSeat and 298 or 314
                    local bw = (level == 315) and 468 or 396
                    local banner = surfaceBox(body, bw, 48, 468 - bw / 2, cy - 24, "panel", jadeDark, 232)
                    liveArrangeHintLbl = label(banner, hint, bw / 2, 24, 15, activeGold)
                    showedCenterWait = true
                end
            end
        else
            -- 斗地主 / 跑得快等标准扑克桌中央区域
            local hasFloats = (board.floats and (level == 9325 or level == 9425))
            if hasFloats then
                pillBadge(body, "各座飘分  " .. table.concat(board.floats, " / "), 300, 24, 468, hasTopSeat and 382 or 432, "dark", 13, activeGold)
            end
            local openList = {}
            if board.openHands then
                for i, h in ipairs(board.openHands) do
                    if #h > 0 and (i - 1) ~= mySeat then
                        openList[#openList + 1] = {seat = i, cards = h}
                    end
                end
            end
            for idx, entry in ipairs(openList) do
                local ohY = 434 - (idx - 1) * 38
                local oh = surfaceBox(body, 548, 34, 194, ohY - 17, "inset", jadeDark, 224)
                pillBadge(oh, entry.seat .. "座明牌", 68, 22, 42, 17, "red", 11, paper)
                renderCardRow(oh, entry.cards, level, 312, 17, 22, 30, 444, true)
            end

            local hasOpen = (#openList > 0)
            local centerY
            if hasTopSeat then
                centerY = hasFloats and 286 or 308
            elseif hasOpen then
                centerY = #openList >= 2 and 282 or 308
            else
                centerY = 342
            end
            if board.lead and #board.lead > 0 then
                local whoPlayed = shortSeat(s, board.leader) .. " · 出牌"
                local compactLead = hasTopSeat or hasOpen
                local leadH = compactLead and 80 or 90
                local leadW = compactLead and 58 or 66
                pillBadge(body, whoPlayed, 148, 22, 468, centerY + leadH / 2 + 12, "dark", 12, activeGold)
                renderCardRow(body, board.lead, level, 468, centerY - 2, leadW, leadH, 520, false)
            else
                local turnOwner = s.turn ~= nil and shortSeat(s, s.turn) or ""
                local statusText
                if s.phase == "CALL" or s.phase == "ROB" then
                    statusText = (s.turn == mySeat) and ("轮到你" .. phaseTitle) or ("等待 " .. turnOwner .. " " .. phaseTitle .. "…")
                elseif s.phase == "PLAY" then
                    statusText = (s.turn == mySeat) and "轮到你领出" or ("等待 " .. turnOwner .. " 领出…")
                else
                    statusText = (s.turn == mySeat) and ("轮到你" .. phaseTitle) or ("等待 " .. turnOwner .. " " .. phaseTitle .. "…")
                end
                local banner = surfaceBox(body, 296, 46, 320, centerY - 18, "panel", jadeDark, 230)
                label(banner, statusText, 148, 23, 18, activeGold)
                showedCenterWait = true
            end
        end

        -- 自己的人物框（左下角，210x56 宽敞排版 + 四神兽朱雀圆章头像 + 圆润徽章）
        local myStatus, myFolded = seatStatusFor(mySeat)
        local myTurn = (not myFolded) and (s.turn == mySeat)
        local myRole = roleFor(mySeat)
        local myCount = s.counts and s.counts[mySeat + 1] or #(s.hand or {})
        local myFrame = surfaceBox(body, 210, 56, 6, 163, myTurn and "card-featured" or "panel", jadeDark, myFolded and 200 or 244)
        attachAvatarMedallion(myFrame, 36, 28, 28, mySeat + 1, myTurn, true)
        local mt = label(myFrame, "我", 56, 39, 15, activeGold)
        mt:setAnchorPoint(cc.p(0, 0.5))
        if myRole then
            pillBadge(myFrame, myRole, 44, 19, 102, 39, "gold", 11, paper)
        end
        if myFolded then
            pillBadge(myFrame, "已弃牌", 54, 19, 174, 39, "dark", 10, warnRed)
        elseif myTurn then
            pillBadge(myFrame, "轮到你", 54, 19, 174, 39, "red", 10, paper)
        end
        local mc = label(myFrame, "手牌 " .. tostring(myCount) .. " 张", 56, 17, 13, myTurn and winGreen or theme.lightMuted)
        mc:setAnchorPoint(cc.p(0, 0.5))
        if myStatus and not myFolded then
            local ms = label(myFrame, myStatus, 200, 17, 12, activeGold)
            ms:setAnchorPoint(cc.p(1, 0.5))
        end

        -- 排序并渲染玩家手牌（真实扑克/麻将/牌九骨牌/跑胡子书法牌/花牌 + 选中上浮 + 牌九实时配门点数预览）
        local hand={}
        for i,c in ipairs(s.hand or {}) do hand[#hand+1]={i=i,code=c} end
        local function rank(c)
            if mahjong[level] or word[level] or level==388 or level==384 or level==315 or level==318 or c>=78 then return c end
            local pip=c%16
            return ((pip<3 and pip+13 or pip)*4)+math.floor(c/16)
        end
        table.sort(hand,function(a,b) return rank(a.code)<rank(b.code) end)

        local isPokerHand = usesPokerSprites(level)
        local isMjHand = mahjong[level] == true
        local isDominoHand = (level == 315 or level == 318)
        local isWordHand = (word[level] == true or level == 388)
        local handWidgets = {}
        local selBadge = nil
        local selTextNode = nil
        local resetBtn = nil
        local function refreshSelectionUi()
            local pickedCodes, restCodes = {}, {}
            for _, item in ipairs(hand) do
                if selected[item.i] then pickedCodes[#pickedCodes + 1] = item.code
                else restCodes[#restCodes + 1] = item.code end
            end
            local picked = #pickedCodes
            if selBadge then
                selBadge:setVisible(picked > 0)
                if selTextNode then selTextNode:setString("已选 " .. picked .. " 张") end
            end
            if resetBtn then resetBtn:setVisible(picked > 0) end
            -- 牌九配门实时预览头门/尾门牌型
            if level == 315 and s.phase == "ARRANGE" and liveArrangeHintLbl then
                if picked == 2 and #restCodes == 2 then
                    local r1 = evalDominoPair(pickedCodes[1], pickedCodes[2]) or ""
                    local r2 = evalDominoPair(restCodes[1], restCodes[2]) or ""
                    liveArrangeHintLbl:setString(
                        "头门：" .. (domino[pickedCodes[1]] or "") .. "+" .. (domino[pickedCodes[2]] or "") .. "(" .. r1 .. ")"
                        .. "  ｜  尾门：" .. (domino[restCodes[1]] or "") .. "+" .. (domino[restCodes[2]] or "") .. "(" .. r2 .. ")"
                    )
                else
                    liveArrangeHintLbl:setString("点选两张骨牌配成大/小门，或点代出")
                end
            end
        end

        local count = #hand
        if isPokerHand then
            local rows = count > 24 and 2 or 1
            local cols = math.max(1, math.ceil(count / rows))
            local cardW = rows == 1 and (cols <= 18 and 86 or 74) or 64
            local cardH = math.floor(cardW * 188 / 138)
            local maxStep = math.floor(cardW * 0.64)
            local step = cols > 1 and math.min(maxStep, math.floor((916 - cardW) / (cols - 1))) or 0
            step = math.max(26, step)
            local lift = rows == 1 and 20 or 14
            for n, item in ipairs(hand) do
                local row = math.floor((n - 1) / cols)
                local col = (n - 1) % cols
                local rowCols = row == rows - 1 and (count - row * cols) or cols
                local startX = 468 - (rowCols - 1) * step / 2
                local cx = startX + col * step
                local baseCy = rows == 1 and (16 + cardH / 2) or (row == 0 and (74 + cardH / 2) or (14 + cardH / 2))
                local card, mark
                card, mark = createCardView(body, item.code, level, cardW, cardH, cx, baseCy, function()
                    selected[item.i] = not selected[item.i]
                    if mark then mark:setVisible(selected[item.i] == true) end
                    card:setPositionY(baseCy - cardH / 2 + (selected[item.i] and lift or 0))
                    refreshSelectionUi()
                end, false)
                card:setLocalZOrder(10 + n)
                handWidgets[#handWidgets + 1] = {card = card, mark = mark, baseY = baseCy - cardH / 2, idx = item.i}
            end
        elseif isMjHand then
            local cols = math.max(1, count)
            local cardW = math.min(58, math.floor(900 / cols) - 2)
            local cardH = math.floor(cardW * 120 / 85)
            local step = cardW + 2
            local startX = 468 - (cols - 1) * step / 2
            local baseCy = 28 + cardH / 2
            for n, item in ipairs(hand) do
                local cx = startX + (n - 1) * step
                local card, mark
                card, mark = createCardView(body, item.code, level, cardW, cardH, cx, baseCy, function()
                    selected[item.i] = not selected[item.i]
                    if mark then mark:setVisible(selected[item.i] == true) end
                    card:setPositionY(baseCy - cardH / 2 + (selected[item.i] and 18 or 0))
                    refreshSelectionUi()
                end, false)
                card:setLocalZOrder(10 + n)
                handWidgets[#handWidgets + 1] = {card = card, mark = mark, baseY = baseCy - cardH / 2, idx = item.i}
            end
        elseif isDominoHand then
            local cardW, cardH = 62, 122
            local step = 88
            local startX = 468 - (count - 1) * step / 2
            local baseCy = 18 + cardH / 2
            for n, item in ipairs(hand) do
                local cx = startX + (n - 1) * step
                local card, mark
                card, mark = createCardView(body, item.code, level, cardW, cardH, cx, baseCy, function()
                    selected[item.i] = not selected[item.i]
                    if mark then mark:setVisible(selected[item.i] == true) end
                    card:setPositionY(baseCy - cardH / 2 + (selected[item.i] and 18 or 0))
                    refreshSelectionUi()
                end, false)
                card:setLocalZOrder(10 + n)
                handWidgets[#handWidgets + 1] = {card = card, mark = mark, baseY = baseCy - cardH / 2, idx = item.i}
            end
        elseif isWordHand then
            -- 跑胡子/字牌(PHZCardBig 1:3书法长牌) & 荆楚花牌：单排 20~21 张一字排开
            local cols = math.max(1, count)
            local cardW = math.min(41, math.floor(912 / cols) - 2)
            local cardH = word[level] and math.min(118, math.floor(cardW * 2.85)) or 110
            local step = cardW + 2
            local startX = 468 - (cols - 1) * step / 2
            local baseCy = 18 + cardH / 2
            for n, item in ipairs(hand) do
                local cx = startX + (n - 1) * step
                local card, mark
                card, mark = createCardView(body, item.code, level, cardW, cardH, cx, baseCy, function()
                    selected[item.i] = not selected[item.i]
                    if mark then mark:setVisible(selected[item.i] == true) end
                    card:setPositionY(baseCy - cardH / 2 + (selected[item.i] and 18 or 0))
                    refreshSelectionUi()
                end, false)
                card:setLocalZOrder(10 + n)
                handWidgets[#handWidgets + 1] = {card = card, mark = mark, baseY = baseCy - cardH / 2, idx = item.i}
            end
        else
            local rows = count > 20 and 2 or 1
            local cols = math.max(1, math.ceil(count / rows))
            local cardW = math.min(54, math.floor(900 / cols) - 2)
            local cardH = rows == 1 and 98 or 64
            local step = cardW + 3
            for n, item in ipairs(hand) do
                local row = math.floor((n - 1) / cols)
                local col = (n - 1) % cols
                local rowCols = row == rows - 1 and (count - row * cols) or cols
                local startX = 468 - (rowCols - 1) * step / 2
                local cx = startX + col * step
                local baseCy = rows == 1 and (22 + cardH / 2) or (row == 0 and (76 + cardH / 2) or (14 + cardH / 2))
                local card, mark
                card, mark = createCardView(body, item.code, level, cardW, cardH, cx, baseCy, function()
                    selected[item.i] = not selected[item.i]
                    if mark then mark:setVisible(selected[item.i] == true) end
                    card:setPositionY(baseCy - cardH / 2 + (selected[item.i] and 16 or 0))
                    refreshSelectionUi()
                end, false)
                card:setLocalZOrder(10 + n)
                handWidgets[#handWidgets + 1] = {card = card, mark = mark, baseY = baseCy - cardH / 2, idx = item.i}
            end
        end

        -- 操作按钮区 (y = 191, 圆角九宫格立体按钮 + 选牌胶囊 + 重选键)
        local actions = s.actions or {}
        local canSelect = false
        for _, name in ipairs(actions) do if selectActions[name] then canSelect = true end end
        if #actions > 0 then
            local maxRowW = #actions >= 4 and 660 or 520
            local step = math.min(132, math.floor(maxRowW / #actions))
            local centerActionX = #actions >= 4 and 564 or 478
            for i, name in ipairs(actions) do
                local style
                if primaryActions[name] then style = "primary"
                elseif passiveActions[name] then style = false
                else style = true end
                local bx = centerActionX + (i - (#actions + 1) / 2) * step
                button(body, verbs[name] or name, step - 10, 44, bx, 191, function() act(name) end, style)
            end
            if canSelect then
                selBadge, selTextNode = pillBadge(body, "已选 0 张", 98, 28, 780, 191, false, 13, activeGold)
                selBadge:setVisible(false)
                resetBtn = button(body, "重选", 76, 36, 882, 191, function()
                    selected = {}
                    for _, wgt in ipairs(handWidgets) do
                        if wgt.mark then wgt.mark:setVisible(false) end
                        wgt.card:setPositionY(wgt.baseY)
                    end
                    refreshSelectionUi()
                end)
                resetBtn:setVisible(false)
            end
        elseif not showedCenterWait then
            local turnWho = s.turn ~= nil and shortSeat(s, s.turn) or "对手"
            pillBadge(body, "● 等待 " .. turnWho .. " " .. phaseTitle .. "…", 276, 36, 472, 191, false, 14, theme.lightMuted)
        end
    end
    home()
    send("current",{level=level})
    local scheduler=cc.Director:getInstance():getScheduler()
    local timer
    timer=scheduler:scheduleScriptFunc(function()
        if not alive or (tolua and tolua.isnull and tolua.isnull(root)) then
            if timer then scheduler:unscheduleScriptEntry(timer); timer=nil end
            return
        end
        if not browsing and state and state.phase~="FINISHED" and state.phase~="CLOSED" then send("state",{code=state.code,version=state.version},nil,true) end
    end,1.5,false)
    root:registerScriptHandler(function(event)
        if event=="exit" and alive then alive=false; if timer then scheduler:unscheduleScriptEntry(timer); timer=nil end end
    end)
end

return M

--[[
* author:   zwm
* date:     2019-04-03
* describe: 游戏说明界面
* explain:  如果要继承 ViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照hallMainLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]
local disclaimer_content = cc.FileUtils:getInstance():getStringFromFile("hall/playerInstruction/PlayerInstructionLayer.json")
local decoded, rules = pcall(json.decode, disclaimer_content)
local disclaimer_config = decoded and type(rules) == "table" and rules or {}

-- 为 JSON 内简略或新增的纯 Java 大厅玩法提供完整中文规则说明
local BUILTIN_RULES = {
    ["百人龙虎"] = "百人龙虎玩法规则\n一：基本规则\n1、百人龙虎分为经典桌与拼庄桌，使用标准 52 张扑克牌（不含大小王），每局向「龙」「虎」各派发 1 张牌比点数大小。\n2、牌面点数从大到小依次为：K > Q > J > 10 > 9 > 8 > 7 > 6 > 5 > 4 > 3 > 2 > A（不比花色，同点即为和局）。\n\n二：下注与赔率\n1、可押注区域为「龙」「虎」「和」三门，100 筹码折合 1.00 分。\n2、龙赢 1 赔 1，虎赢 1 赔 1，开出和局时「和」区 1 赔 6（具体抽水或返还规则以牌桌顶部实时公示为准）。\n\n三：上庄规则\n满足牌桌上庄筹码门槛的玩家可申请排队坐庄；拼庄桌支持多位玩家按比例联合坐庄，无人上庄时由系统坐庄。",
    ["百人神兽"] = "百人神兽玩法规则\n一：基本规则\n1、每局向「庄家」及「青龙」「白虎」「朱雀」「玄武」四门各发牌比大小，闲家可在四神兽门任意押注。\n2、单牌比点与花色：同点数时按 黑桃 > 红桃 > 梅花 > 方块 决出胜负，四门分别独立与庄家牌比大小。\n\n二：结算与坐庄\n1、所押神兽门牌面大于庄家即获胜，小于庄家则由庄家赢取该门注额。\n2、支持经典独庄与多人拼庄模式，所有下注订单均在落盘后幂等确认，断线重连不丢单。",
    ["百家乐"] = "百家乐玩法规则\n一：基本规则\n1、使用标准扑克牌（无大小王），A 计 1 点，2-9 按牌面计点，10/J/Q/K 计 0 点；各家总点数取个位数，9 点最大。\n2、每局先向「闲」「庄」各发 2 张起手牌；任一方起手 8 点或 9 点为「例牌」直接定胜负，否则按国际标准第三张补牌规则自动补牌。\n\n二：押注区域与赔率\n1、闲赢：1 赔 1；庄赢：1 赔 1（具体免佣/抽水约定以桌顶实时规则条为准）。\n2、和局：庄闲最终点数相同时「和」区 1 赔 8。\n3、庄对 / 闲对：庄家或闲家起手前两张牌点数相同时，对应对子区 1 赔 11。",
    ["溆浦老牌"] = "溆浦老牌玩法规则\n一：基本规则\n1、溆浦老牌采用传统万、条、筒三门字牌体系，支持好友桌多人同台对战，首局房主坐庄，胡牌者接庄，流局连庄。\n2、行牌顺序按逆时针依次摸打，可碰、可杠、可吃（仅吃上家弃牌），胡牌优先级高于碰杠，碰杠优先级高于吃牌。\n\n二：计分与结算\n1、自摸由其余在座玩家共同支付底分及门子番数；点炮由放炮方承担对应胡牌积分，杠分按明杠、暗杠独立计入局末总分。\n2、牌墙摸空无人胡牌则判流局，所有逐局手牌与出牌步骤均可在好友桌「我的战绩 -> 查看牌谱」中完整回放。",
    ["溆浦跑胡子"] = "溆浦跑胡子玩法规则\n一：基本规则\n1、使用小写「一」至「十」与大写「壹」至「拾」各 4 张，共 80 张字牌；3 人同玩，庄家起手 21 张，闲家各 20 张，墩上留 19 张。\n2、支持对、坎、提、偎、跑、碰、顺子及大小字绞牌（如两小九配一大玖，或一二三、二七十句话）。\n\n二：行牌与胡息结算\n1、摸牌除提、偎外均须亮张示众，无人胡、跑、碰时方可由本家或下家吃牌，吃牌须遵守过张与比牌规则。\n2、累计达到最低起胡胡息且凑齐 7 方门子即可胡牌，按总胡息折算囤数并结合自摸、红黑胡等名堂番数结算积分。",
}

-- 游戏ID和游戏名字的对应表（覆盖好友桌、牛牛与百人场全部主力玩法）
local GAME_ID_TO_NAME = 
{
    [1]  = {[395]  = {fontS = "font_hzMJ_s.png",    fontN = "font_hzMJ.png",    name="欢乐拼十",   desc="牛牛"}},
    [2]  = {[324]  = {fontS = "font_paohuzi_s.png", fontN = "font_paohuzi.png", name="斗地主",     desc="斗地主"}},
    [3]  = {[325]  = {fontS = "font_paodekuai_s.png", fontN = "font_paodekuai.png", name="跑得快", desc="跑得快"}},
    [4]  = {[308]  = {fontS = "font_hzMJ_s.png",    fontN = "font_hzMJ.png",    name="红中麻将",   desc="红中麻将"}},
    [5]  = {[101]  = {fontS = "font_paijiu_s.png",  fontN = "font_paijiu.png",  name="百人龙虎",   desc="百人龙虎"}},
    [6]  = {[102]  = {fontS = "font_paijiu_s.png",  fontN = "font_paijiu.png",  name="百人神兽",   desc="百人神兽"}},
    [7]  = {[9103] = {fontS = "font_paijiu_s.png",  fontN = "font_paijiu.png",  name="百家乐",     desc="百家乐"}},
    [8]  = {[317]  = {fontS = "font_paohuzi_s.png", fontN = "font_paohuzi.png", name="欢乐金花",   desc="炸金花"}},
    [9]  = {[360]  = {fontS = "font_paohuzi_s.png", fontN = "font_tuiduizi.png", name="快乐三公",  desc="欢乐三公"}},
    [10] = {[365]  = {fontS = "font_paohuzi_s.png", fontN = "font_tuiduizi.png", name="新十三水",  desc="新十三水"}},
    [11] = {[315]  = {fontS = "font_paijiu_s.png",  fontN = "font_paijiu.png",  name="牌九",       desc="牌九"}},
    [12] = {[329]  = {fontS = "font_paohuzi_s.png", fontN = "font_paohuzi.png", name="柳州麻将",   desc="柳州麻将"}},
    [13] = {[366]  = {fontS = "font_paohuzi_s.png", fontN = "font_tuiduizi.png", name="梅州红中宝", desc="梅州红中宝"}},
    [14] = {[342]  = {fontS = "font_paohuzi_s.png", fontN = "font_tuiduizi.png", name="常德跑胡子", desc="常德字牌"}},
    [15] = {[345]  = {fontS = "font_paohuzi_s.png", fontN = "font_paohuzi.png", name="娄底放炮罚", desc="娄底放炮罚"}},
    [16] = {[359]  = {fontS = "font_paohuzi_s.png", fontN = "font_paohuzi.png", name="八一字牌",   desc="八一字牌"}},
    [17] = {[391]  = {fontS = "font_paohuzi_s.png", fontN = "font_tuiduizi.png", name="溆浦老牌",  desc="溆浦老牌"}},
    [18] = {[392]  = {fontS = "font_paohuzi_s.png", fontN = "font_tuiduizi.png", name="溆浦跑胡子", desc="溆浦跑胡子"}},
}


-- local ViewBaseLayer = require("hall.ViewBaseLayer")
local PlayerInstructionLayer = class("PlayerInstructionLayer", NewViewBaseLayer)
local CocosUtil = require("hall.util.CocosUtil")
function PlayerInstructionLayer:ctor()
    local csbPath = "hall/res/playerInstruction/playerInstructionLayer.csb"
    PlayerInstructionLayer.super.ctor(self, csbPath)
    self.gameListView:setContentSize(cc.size(190,550))
    self.gameListView:setPositionX(174)
    self.gameListView:setItemsMargin(12)
    if self.contentListView then
        local contentSize = self.contentListView:getContentSize()
        self.contentListView:setContentSize(cc.size(contentSize.width, math.max(120, contentSize.height - 20)))
        self.contentListView:setPositionY(self.contentListView:getPositionY() + 10)
    end
    self:loadAllGameLst()
    self:enableMask(true)
    self:setClickMaskClose()
    self.btn_item:hide()
end

function PlayerInstructionLayer:loadAllGameLst()
    local index = 1
    for k,v in CocosUtil:pairsByKeys(GAME_ID_TO_NAME or {}) do
    --for k, v in pairs( GAME_ID_TO_NAME or {} ) do
        local state = (index == 1) and 1 or 0
        for k2, v2 in pairs( v or {} ) do
            local button = self:createButtonByGameID(k2, state)
            -- local groupLY = ccui.Layout:create()
            -- groupLY:setAnchorPoint(cc.p(0,1))
            -- groupLY:setTouchEnabled(false)
            -- groupLY:setContentSize(cc.size(176, 62))
            -- groupLY:addChild(button)
            self.gameListView:pushBackCustomItem(button)
            index = index + 1
        end

    end
end

function PlayerInstructionLayer:createButtonByGameID(gameId, state)
    -- local buttonNode = self:loadCSB("hall/res/playerInstruction/gameNode.csb")
    
    local button = self.btn_item:clone()
    button:ignoreContentAdaptWithSize(false)
    button:setScale9Enabled(true)
    button:setContentSize(cc.size(190,66))
    local caption=button:getChildByName("anbtntext")
    caption:setPosition(95,33)
    caption:setFontSize(30)
    button:show()
    button:setName("btn>"..tostring(gameId))
    button:addTouchEventListener(handler(self, self.touchCallBack))
    self["btn>"..tostring(gameId)] = button
    self["game>"..tostring(gameId)] = button

    self:exchangeBtnState(gameId, state)
    if state == 1 then
        self:showInstructionByGameID(gameId)
    end
    
    return button
end

function PlayerInstructionLayer:loadCSB(path)
    local node = nil
    if device.platform == "ios" then
        if isiOSVerify then
            node = cc.CSLoader:createNode(path)
        else
            node = cc.CSLoader:createNode(cc.FileUtils:getInstance():getWritablePath() .. path)
        end
    else
        node = cc.CSLoader:createNode(path)
    end

    return clone(node)
end

function PlayerInstructionLayer:exchangeBtnState(gameId, state)
    local button = self["btn>"..tostring(gameId)]
    require("hall.PopupReader").tab(button, state == 1, button:getChildByName("anbtntext"))
    local info = nil
    for k,v in CocosUtil:pairsByKeys(GAME_ID_TO_NAME or {}) do
        for k2, v2 in pairs( v or {} ) do
            if k2 == gameId then
                info = v2
                break
            end
        end
    end
    if info ==nil then
        return
    end
    --local info = GAME_ID_TO_NAME[gameId]
    local node = self["game>"..tostring(gameId)]
    dump(node:getChildByName("anbtntext"))
     local anbtntext = node:getChildByName("anbtntext") 
     anbtntext:setString(info["name"])
     --[[if (state == nil or state == 0) then
        anbtntext:setFontSize(38)
        anbtntext:setTextColor(cc.c3b(255,255,255))
        anbtntext:enableOutline(cc.c4b(0,88,6,255), 2)
        anbtntext:enableShadow(cc.c3b(92,92,92), cc.size(0,-1), 1)
    else
        anbtntext:setFontSize(38)
        anbtntext:setTextColor(cc.c3b(255,255,255))
        anbtntext:enableOutline(cc.c4b(239,93,24,255), 1)
        anbtntext:enableShadow(cc.c3b(92,92,92), cc.size(0,-1), 1)
    end--]]
    -- local img = self["game>"..tostring(gameId)]:getChildByName("nameImg") 
    -- local imgPath = (state == nil or state == 0) and info.fontN or info.fontS -- 0 表示没选中状态
    -- require("hall.util.CocosUtil"):toReplaceSprImg(img, BASE_PATH..imgPath)
end

function PlayerInstructionLayer:touchCallBack(sender, event)
    if event == TOUCH_EVENT_BEGAN then
        require("hall.GameCommon"):playEffectSound("hall/scene/res/common/music/Audio_Button_Click.mp3")
    elseif event == TOUCH_EVENT_ENDED then
        local gameId = tonumber(string.split(sender:getName(), ">")[2])
        if gameId then
            self:showInstructionByGameID(gameId)
            self:refrashAllBtnState(gameId)
        end
    end
end

function PlayerInstructionLayer:showInstructionByGameID(gameId)
    self.contentListView:removeAllChildren()
    local desc = nil
    --local desc = GAME_ID_TO_NAME[gameId].desc
    for k,v in CocosUtil:pairsByKeys(GAME_ID_TO_NAME or {}) do
        for k2, v2 in pairs( v or {} ) do
            if k2 == gameId then
                desc = v2.desc
                break
            end

        end

    end
    if desc == nil then
        return
    end
    -- dump(disclaimer_content)
    -- dump(disclaimer_config[desc])
    local rawContent = disclaimer_config[desc]
    local content = (type(rawContent) == "string" and #rawContent >= 30) and rawContent or (BUILTIN_RULES[desc] or rawContent or "此玩法的说明暂未加载")

    require("hall.PopupReader").render(self.contentListView, {{title=desc, body=content}})
end

function PlayerInstructionLayer:refrashAllBtnState( gameId )
    for k,v in CocosUtil:pairsByKeys(GAME_ID_TO_NAME or {}) do
        for k2, v2 in pairs( v or {} ) do
            local state = (k2 == gameId) and 1 or 0
            self:exchangeBtnState(k2, state)
            break
        end

    end
end

function PlayerInstructionLayer:onClickBtnClose(sender, event)
    self:removeSelf()
end

return PlayerInstructionLayer
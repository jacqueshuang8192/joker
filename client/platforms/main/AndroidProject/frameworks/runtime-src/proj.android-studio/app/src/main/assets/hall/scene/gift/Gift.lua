local serviceSkin = require("hall.ServiceSkin")

local Gift = class("Gift")
local isShow = false
local reuslt1 = 0
local GiftSceneCsb

function Gift:showGiftScene(typ)	 
	self:removeScene()
	isShow = true
   
	GiftSceneCsb = cc.CSLoader:createNode(GiftCsb_filePath):setScale(1280/1920)
    GiftSceneCsb:setName("GiftScene")
    serviceSkin.apply(GiftSceneCsb,"gift")
    GiftSceneCsb:setPosition(cc.p(0,0))
    if serviceSkin.frame then
        serviceSkin.frame(GiftSceneCsb, 1920, 1080, function()
            isShow = false
            self:removeScene()
        end)
    end
    SCENENOW["scene"]:addChild(GiftSceneCsb, 1200)

    local mask = GiftSceneCsb:getChildByName("mask")
    if mask then
        mask:setTouchEnabled(true)
        mask:addTouchEventListener(function(_, event)
            if event == TOUCH_EVENT_ENDED then
                isShow = false
                self:removeScene()
            end
        end)
    end
    local config_bg = GiftSceneCsb:getChildByName("config_bg")
    if config_bg then config_bg:setTouchEnabled(true) end

    local btn_close = GiftSceneCsb:getChildByName("btn_close")  
    if btn_close and config_bg then
        local okPos, bx, by = pcall(function() return config_bg:getPositionX(), config_bg:getPositionY() end)
        if okPos and bx and by then
            local bgSize = config_bg:getContentSize()
            btn_close:setPosition(bx + bgSize.width / 2 - 54, by + bgSize.height / 2 - 53)
        end
    end
    --按钮
    local btn_sure = GiftSceneCsb:getChildByName("btn_sure") 

    local box_content = GiftSceneCsb:getChildByName("box_content")
    -- 修复旧 CSB 中 gift_p 与 gift_k 垂直坐标互换的问题：gift_p 对齐受赠人框 (y=256)，gift_k 对齐数量框 (y=109)
    local recipientInput = box_content:getChildByName("gift_p")
    recipientInput:setPosition(660, 256)
    recipientInput:setTextHorizontalAlignment(cc.TEXT_ALIGNMENT_CENTER)
    recipientInput:setPlaceHolder("请输入受赠人 ID")
    --赠送房卡或金币数量输入框
    local amountInput = box_content:getChildByName("gift_k")
    amountInput:setPosition(660, 109)
    amountInput:setTextHorizontalAlignment(cc.TEXT_ALIGNMENT_CENTER)
    amountInput:setPlaceHolder("请输入赠送数量")

    local txt_title = GiftSceneCsb:getChildByName("txt_title")

    local txt_title_k = box_content:getChildByName("txt_title_k")

    local currentType = (tonumber(typ) == 2) and 2 or 1
    local okSkin, popupSkin = pcall(require, "hall.PopupSkin")
    local okTheme, theme = pcall(require, "hall.Theme")
    local balanceLabel = nil
    local tabCardBtn, tabGoldBtn = nil, nil

    local bx, by, bw, bh = 960, 510, 1080, 680
    if config_bg then
        local okP, px, py = pcall(function() return config_bg:getPositionX(), config_bg:getPositionY() end)
        if okP and type(px) == "number" and type(py) == "number" then bx, by = px, py end
        local okS, sz = pcall(function() return config_bg:getContentSize() end)
        if okS and type(sz) == "table" and type(sz.width) == "number" and sz.width > 200 then
            bw, bh = sz.width, sz.height
        end
    end
    if btn_sure then btn_sure:setPositionX(bx) end

    if okTheme and ccui and ccui.Text and ccui.Text.create then
        balanceLabel = ccui.Text:create("", theme.font, 24)
        balanceLabel:setName("qiangyunGiftBalance")
        balanceLabel:setColor(theme.brass)
        balanceLabel:setPosition(bx, by - bh / 2 + 190)
        GiftSceneCsb:addChild(balanceLabel, 25)
    end

    local function syncGiftMode()
        if currentType == 1 then
            if txt_title then txt_title:setString("赠送房卡") end
            if txt_title_k then txt_title_k:setString("房卡数") end
            amountInput:setPlaceHolder("请输入赠送房卡数量")
            if balanceLabel then
                local cards = math.floor(tonumber(USER_INFO and USER_INFO.cardCount) or 0)
                balanceLabel:setString("当前可用房卡：" .. tostring(cards) .. " 张  ·  输入好友数字 ID 即时到账")
            end
        else
            if txt_title then txt_title:setString("赠送金币（原钻石）") end
            if txt_title_k then txt_title_k:setString("金币数") end
            amountInput:setPlaceHolder("请输入赠送金币数量")
            if balanceLabel then
                local gold = math.floor(tonumber(USER_INFO and USER_INFO.gold) or 0)
                balanceLabel:setString("当前钱包可用金币：" .. tostring(gold) .. "（不含保险柜存款）· 即时到账")
            end
        end
        if okSkin and popupSkin and popupSkin.pill then
            if tabCardBtn then popupSkin.pill(tabCardBtn, currentType == 1, "赠送房卡") end
            if tabGoldBtn then popupSkin.pill(tabGoldBtn, currentType == 2, "赠送金币(原钻石)") end
        end
    end

    if okSkin and popupSkin and popupSkin.pill and ccui and ccui.Button and ccui.Button.create then
        local tabY = by + bh / 2 - 134
        tabCardBtn = ccui.Button:create()
        tabCardBtn:setName("btnGiftTabCard")
        pcall(function() tabCardBtn:ignoreContentAdaptWithSize(false) end)
        tabCardBtn:setContentSize(cc.size(210, 52))
        tabCardBtn:setPosition(bx - 118, tabY)
        pcall(function() tabCardBtn:setPressedActionEnabled(false) end)
        tabCardBtn:addTouchEventListener(function(_, ev)
            if ev == TOUCH_EVENT_ENDED and currentType ~= 1 then
                currentType = 1
                syncGiftMode()
            end
        end)
        GiftSceneCsb:addChild(tabCardBtn, 25)

        tabGoldBtn = ccui.Button:create()
        tabGoldBtn:setName("btnGiftTabGold")
        pcall(function() tabGoldBtn:ignoreContentAdaptWithSize(false) end)
        tabGoldBtn:setContentSize(cc.size(236, 52))
        tabGoldBtn:setPosition(bx + 118, tabY)
        pcall(function() tabGoldBtn:setPressedActionEnabled(false) end)
        tabGoldBtn:addTouchEventListener(function(_, ev)
            if ev == TOUCH_EVENT_ENDED and currentType ~= 2 then
                currentType = 2
                syncGiftMode()
            end
        end)
        GiftSceneCsb:addChild(tabGoldBtn, 25)
    end

    dump(currentType, "showGiftScene")
    syncGiftMode()

    local sending = false
    local function explain()
        if sending then return end
        local amount = tonumber((amountInput:getString() or ""):match("^%s*(.-)%s*$"))
        local recipient = tonumber((recipientInput:getString() or ""):match("^%s*(.-)%s*$"))
        if not recipient or recipient <= 0 or recipient ~= math.floor(recipient) or recipient > 2147483647 then
            require(CommonTips_filePath):showTips({type=3,content="请输入有效的受赠人 ID"})
            return
        end
        if recipient == tonumber(USER_INFO.uid) then
            require(CommonTips_filePath):showTips({type=3,content="无法赠送给自己"})
            return
        end
        if not amount or amount <= 0 or amount ~= math.floor(amount) or amount > 2147483647 then
            require(CommonTips_filePath):showTips({type=3,content="赠送数量必须是正整数"})
            return
        end

        --赠送房卡或钱包金币接口
        local params = {}
        local _url

        if currentType == 1 then 
            params["userId"] = USER_INFO["uid"]
            params["toUserId"] = recipient
            params["roomCard"] = amount
            _url = HttpAddr .. "/fortune/giftRoomCard"

        else
            params["playerId1"] = USER_INFO["uid"]
            params["playerId2"] = recipient
            params["count"] = amount
            params["remark"] = ""
            if not PURE_JAVA_HALL then
                params["sign"] = crypto.md5(USER_INFO["uid"] .. "&"..recipient.."*"..amount.."-yigelajidemima", false)
            end
            _url = HttpAddr .. "/playerXXX"

        end  

        sending = true
        cct.createHttRq({
            url= _url,
            date= params,
            type_="POST",
            requestMsg = "正在处理赠送",
            isshowfailTip = false,
            onFailure = function()
                sending = false
                if isShow then
                    require(CommonTips_filePath):showTips({type=3,content="网络异常，请稍后重试"})
                end
            end,
            callBack = function(data)
                sending = false
                local ok, data_netData = pcall(json.decode, data and data["netData"])
                data_netData = ok and type(data_netData) == "table" and data_netData or nil

                if  not isShow then
                    return
                end

                if data_netData and tonumber(data_netData.returnCode) == 0 then
                    local msg = {type="roomCard",handle="refresh"}
                    require(HallServer_filePath):SendHallMsg(recipient, json.encode(msg))
                    require("hall.gameScene"):queryRoomCardCount()
                    require(CommonTips_filePath):showTips({type=3,content="赠送成功"})
                    isShow = false
                    self:removeScene()
                else
                    require(CommonTips_filePath):showTips({type=3,content=data_netData and data_netData.error or "赠送失败"})
                end
            end})
    end

    local function touchButtonEvent(sender,event)
        
        --触摸结束
        if event == TOUCH_EVENT_ENDED then

            if  sender == btn_sure then
                explain()
            end

            if  sender == btn_close then
                isShow = false
                self:removeScene()      
            end

        end

    end

    btn_sure:addTouchEventListener(touchButtonEvent)
    btn_close:addTouchEventListener(touchButtonEvent)

end

function Gift:removeScene()    
    if  tolua.isnull(GiftSceneCsb) == false then
        GiftSceneCsb:removeSelf() 
    end
end

return Gift
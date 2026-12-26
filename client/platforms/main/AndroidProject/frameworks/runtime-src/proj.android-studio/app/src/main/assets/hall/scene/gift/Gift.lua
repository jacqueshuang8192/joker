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

    local presetButtons = {}
    local function giftRecentKey()
        return "gift_last_recipient_" .. tostring(USER_INFO and USER_INFO.uid or 0)
    end
    local function readRecentRecipient()
        local okUd, val = pcall(function()
            if cc and cc.UserDefault and cc.UserDefault.getInstance then
                return cc.UserDefault:getInstance():getStringForKey(giftRecentKey(), "")
            end
            return ""
        end)
        val = okUd and type(val) == "string" and val:match("^%s*(%d+)%s*$") or nil
        if val and tonumber(val) and tonumber(val) > 0 and tonumber(val) ~= tonumber(USER_INFO and USER_INFO.uid) then
            return val
        end
        return nil
    end
    local function saveRecentRecipient(uidVal)
        pcall(function()
            if cc and cc.UserDefault and cc.UserDefault.getInstance then
                local ud = cc.UserDefault:getInstance()
                ud:setStringForKey(giftRecentKey(), tostring(uidVal))
                if ud.flush then ud:flush() end
            end
        end)
    end
    local function updateGiftPreview()
        if not balanceLabel then return end
        local unit = currentType == 1 and "张" or "金币"
        local avail = currentType == 1
            and math.max(0, math.floor(tonumber(USER_INFO and USER_INFO.cardCount) or 0))
            or math.max(0, math.floor(tonumber(USER_INFO and USER_INFO.gold) or 0))
        local okRec, recStr = pcall(function() return recipientInput:getString() end)
        local rawRec = ((okRec and type(recStr) == "string") and recStr or ""):match("^%s*(.-)%s*$")
        local recNum = tonumber(rawRec)
        local okAmt, amtStr = pcall(function() return amountInput:getString() end)
        local rawAmt = ((okAmt and type(amtStr) == "string") and amtStr or ""):match("^%s*(.-)%s*$")
        local amtNum = tonumber(rawAmt)
        if recNum and USER_INFO and recNum == tonumber(USER_INFO.uid) then
            balanceLabel:setString("提示：受赠人 ID 不能是自己")
            balanceLabel:setColor(cc.c3b(235, 92, 92))
            return
        end
        if amtNum and amtNum > 0 and amtNum == math.floor(amtNum) then
            if amtNum > avail then
                balanceLabel:setString("余额不足：当前可用 " .. tostring(avail) .. " " .. unit .. "，还差 " .. tostring(amtNum - avail) .. " " .. unit)
                balanceLabel:setColor(cc.c3b(235, 92, 92))
            else
                balanceLabel:setString("当前可用 " .. tostring(avail) .. " " .. unit .. "  ·  赠送 " .. tostring(amtNum) .. " " .. unit .. "后预计剩余：" .. tostring(avail - amtNum) .. " " .. unit)
                if okTheme and theme and theme.brass then balanceLabel:setColor(theme.brass) end
            end
            return
        end
        if currentType == 1 then
            balanceLabel:setString("当前可用房卡：" .. tostring(avail) .. " 张  ·  输入好友数字 ID 即时到账")
        else
            balanceLabel:setString("当前钱包可用金币：" .. tostring(avail) .. "（不含保险柜存款）· 即时到账")
        end
        if okTheme and theme and theme.brass then balanceLabel:setColor(theme.brass) end
    end
    local function syncPresetLabels()
        local defs = currentType == 1
            and { { "+10", 10 }, { "+50", 50 }, { "+100", 100 } }
            or { { "+1000", 1000 }, { "+1万", 10000 }, { "+10万", 100000 } }
        for idx = 1, 3 do
            local entry = presetButtons[idx]
            if entry and entry.btn then
                entry.delta = defs[idx][2]
                if okSkin and popupSkin and popupSkin.pill then
                    popupSkin.pill(entry.btn, false, defs[idx][1])
                else
                    entry.btn:setTitleText(defs[idx][1])
                end
            end
        end
    end
    if ccui and ccui.Button and ccui.Button.create and box_content then
        local xs = { 465, 595, 725 }
        for idx = 1, 3 do
            local pBtn = ccui.Button:create()
            pBtn:setName("btnGiftPreset" .. idx)
            pcall(function() pBtn:ignoreContentAdaptWithSize(false) end)
            pBtn:setContentSize(cc.size(114, 42))
            pBtn:setPosition(xs[idx], 32)
            pcall(function() pBtn:setTitleFontSize(22) end)
            local slot = { btn = pBtn, delta = 10 }
            presetButtons[idx] = slot
            pBtn:addTouchEventListener(function(_, ev)
                if ev == TOUCH_EVENT_ENDED then
                    local okCur, curStr = pcall(function() return amountInput:getString() end)
                    local cur = math.max(0, math.floor(tonumber(((okCur and type(curStr) == "string") and curStr or ""):match("^%s*(.-)%s*$")) or 0))
                    local nextVal = math.min(2147483647, cur + (slot.delta or 0))
                    amountInput:setString(tostring(nextVal))
                    updateGiftPreview()
                end
            end)
            box_content:addChild(pBtn, 25)
        end
        local clearBtn = ccui.Button:create()
        clearBtn:setName("btnGiftClear")
        pcall(function() clearBtn:ignoreContentAdaptWithSize(false) end)
        clearBtn:setContentSize(cc.size(104, 42))
        clearBtn:setPosition(850, 32)
        if okSkin and popupSkin and popupSkin.pill then
            popupSkin.pill(clearBtn, false, "清空")
        else
            clearBtn:setTitleText("清空")
        end
        pcall(function() clearBtn:setTitleFontSize(22) end)
        clearBtn:addTouchEventListener(function(_, ev)
            if ev == TOUCH_EVENT_ENDED then
                amountInput:setString("")
                updateGiftPreview()
            end
        end)
        box_content:addChild(clearBtn, 25)

        local lastRec = readRecentRecipient()
        if lastRec then
            local recBtn = ccui.Button:create()
            recBtn:setName("btnGiftRecent")
            pcall(function() recBtn:ignoreContentAdaptWithSize(false) end)
            recBtn:setContentSize(cc.size(176, 42))
            recBtn:setPosition(930, 256)
            if okSkin and popupSkin and popupSkin.pill then
                popupSkin.pill(recBtn, false, "最近:" .. lastRec)
            else
                recBtn:setTitleText("最近:" .. lastRec)
            end
            pcall(function() recBtn:setTitleFontSize(20) end)
            recBtn:addTouchEventListener(function(_, ev)
                if ev == TOUCH_EVENT_ENDED then
                    recipientInput:setString(lastRec)
                    updateGiftPreview()
                end
            end)
            box_content:addChild(recBtn, 25)
        end
    end
    pcall(function() amountInput:addEventListener(function() updateGiftPreview() end) end)
    pcall(function() recipientInput:addEventListener(function() updateGiftPreview() end) end)
    self._updateGiftPreview = updateGiftPreview

    local function syncGiftMode()
        if currentType == 1 then
            if txt_title then txt_title:setString("赠送房卡") end
            if txt_title_k then txt_title_k:setString("房卡数") end
            amountInput:setPlaceHolder("请输入赠送房卡数量")
        else
            if txt_title then txt_title:setString("赠送金币（原钻石）") end
            if txt_title_k then txt_title_k:setString("金币数") end
            amountInput:setPlaceHolder("请输入赠送金币数量")
        end
        if okSkin and popupSkin and popupSkin.pill then
            if tabCardBtn then popupSkin.pill(tabCardBtn, currentType == 1, "赠送房卡") end
            if tabGoldBtn then popupSkin.pill(tabGoldBtn, currentType == 2, "赠送金币(原钻石)") end
        end
        syncPresetLabels()
        updateGiftPreview()
    end

    local sending = false
    if okSkin and popupSkin and popupSkin.pill and ccui and ccui.Button and ccui.Button.create then
        local tabY = by + bh / 2 - 134
        tabCardBtn = ccui.Button:create()
        tabCardBtn:setName("btnGiftTabCard")
        pcall(function() tabCardBtn:ignoreContentAdaptWithSize(false) end)
        tabCardBtn:setContentSize(cc.size(210, 52))
        tabCardBtn:setPosition(bx - 118, tabY)
        pcall(function() tabCardBtn:setPressedActionEnabled(false) end)
        tabCardBtn:addTouchEventListener(function(_, ev)
            if ev == TOUCH_EVENT_ENDED and not sending and currentType ~= 1 then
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
            if ev == TOUCH_EVENT_ENDED and not sending and currentType ~= 2 then
                currentType = 2
                syncGiftMode()
            end
        end)
        GiftSceneCsb:addChild(tabGoldBtn, 25)
    end

    dump(currentType, "showGiftScene")
    syncGiftMode()

    local function explain()
        if sending then return end
        local submittedType = currentType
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
        self._sending = true
        cct.createHttRq({
            url= _url,
            date= params,
            type_="POST",
            requestMsg = "正在处理赠送",
            isshowfailTip = false,
            onUncertain = function()
                sending = false
                self._sending = false
            end,
            onFailure = not PURE_JAVA_HALL and function()
                sending = false
                self._sending = false
                if isShow then
                    require(CommonTips_filePath):showTips({type=3,content="网络异常，请稍后重试"})
                end
            end or nil,
            callBack = function(data)
                sending = false
                self._sending = false
                local ok, data_netData = pcall(json.decode, data and data["netData"])
                data_netData = ok and type(data_netData) == "table" and data_netData or nil

                if  not isShow then
                    return
                end

                if data_netData and tonumber(data_netData.returnCode) == 0 then
                    if USER_INFO then
                        if submittedType == 1 then
                            USER_INFO.cardCount = math.max(0, math.floor((tonumber(USER_INFO.cardCount) or 0) - amount))
                        else
                            USER_INFO.gold = math.max(0, math.floor((tonumber(USER_INFO.gold) or 0) - amount))
                        end
                    end
                    saveRecentRecipient(recipient)
                    saveRecentRecipient(recipient)
                    local msg = {type="roomCard",handle="refresh"}
                    pcall(function() require(HallServer_filePath):SendHallMsg(recipient, json.encode(msg)) end)
                    pcall(function() require(GameScene_filePath or "hall.gameScene"):queryRoomCardCount() end)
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
    self._sending = false
    if  tolua.isnull(GiftSceneCsb) == false then
        GiftSceneCsb:removeSelf() 
    end
end

return Gift
local safeboxScene = class("safeboxScene")

local state
local gold_tf

local tbNumber = {}
local numPos = 0
local MAX_SAFEBOX_DIGITS = 12

local function formatExactGold(val)
    local n = math.floor(tonumber(val) or 0)
    local sign = ""
    if n < 0 then sign = "-"; n = -n end
    local strVal = tostring(n)
    local formatted = strVal:reverse():gsub("(%d%d%d)", "%1,"):reverse():gsub("^,", "")
    return sign .. formatted
end

function safeboxScene:showScene()
    self.submitting = false

	if SCENENOW["scene"] ~= nil then

        self:removeScene()
        if PURE_JAVA_HALL then require(GameScene_filePath):queryRoomCardCount() end

	    local s = cc.CSLoader:createNode(SafeBoxSceneCsb_filePath)
	    s:setName("safeboxScene")
	    SCENENOW["scene"]:addChild(s)
        local action = cc.CSLoader:createTimeline(SafeBoxSceneCsb_filePath)
        s:runAction(action)
        action:gotoFrameAndPlay(0, 25, false)

        state = 0

	    local Panel_1 = s:getChildByName("Panel_1")
	    Panel_1:setTouchEnabled(true)
	    Panel_1:addTouchEventListener(

            function(sender,event)

                if event == TOUCH_EVENT_BEGAN then
                    sender:setScale(1.0)
                end

                --触摸取消
                if event == TOUCH_EVENT_CANCELED then
                    sender:setScale(1.0)
                end

                --触摸结束
                if event == TOUCH_EVENT_ENDED then
                	sender:setScale(1.0)

                	self:removeScene()

                end

            end
        )

        local root_ly = s:getChildByName("root_ly")

     --    local Image_1 = root_ly:getChildByName("Image_1")
	    -- Image_1:setTouchEnabled(true)
	    -- Image_1:addTouchEventListener(

     --        function(sender,event)

     --            if event == TOUCH_EVENT_BEGAN then
     --                sender:setScale(1.0)
     --            end

     --            --触摸取消
     --            if event == TOUCH_EVENT_CANCELED then
     --                sender:setScale(1.0)
     --            end

     --            --触摸结束
     --            if event == TOUCH_EVENT_ENDED then
     --            	sender:setScale(1.0)

     --            end

     --        end
     --    )

        --保险箱金币数与实时钱包余额预览（精确展示整数金币）
        local gold_tt = root_ly:getChildByName("gold_tt")
        if gold_tt and USER_INFO and USER_INFO["repositoryMony"] ~= nil then
            gold_tt:setString(formatExactGold(USER_INFO["repositoryMony"]))
        end
        if ccui and ccui.Text and ccui.Text.create then
            local previewHint = root_ly:getChildByName("safeboxPreviewHint")
            if not previewHint then
                previewHint = ccui.Text:create("", "", 18)
                previewHint:setName("safeboxPreviewHint")
                previewHint:setColor(cc.c3b(240, 214, 150))
                previewHint:setPosition(0, -220)
                root_ly:addChild(previewHint, 25)
            end
            previewHint:setString("当前钱包可用金币（原钻石）：" .. formatExactGold(USER_INFO and USER_INFO["gold"]) .. "  ·  保险柜随存随取零手续费")
        end

        local save_ly = root_ly:getChildByName("save_ly")
	    save_ly:setTouchEnabled(true)
	    local save_iv = save_ly:getChildByName("Image_3")
	    
        local out_ly = root_ly:getChildByName("out_ly")
        out_ly:setTouchEnabled(true)
        local out_iv = out_ly:getChildByName("Image_3")

        --金额输入框与实时存取后余额预览
        gold_tf = root_ly:getChildByName("gold_tf")

        tbNumber = {}
        numPos = 0
        local str = 1
        local function currentInputAmount()
            if numPos <= 0 then return 0 end
            local buf = {}
            for idx = 1, numPos do
                buf[idx] = tostring(tbNumber[idx] or 0)
            end
            return math.floor(tonumber(table.concat(buf)) or 0)
        end
        local function setDigitsFromAmount(whole)
            tbNumber = {}
            numPos = 0
            whole = math.min(2147483647, math.max(0, math.floor(tonumber(whole) or 0)))
            if whole > 0 then
                local digits = tostring(whole)
                if #digits > MAX_SAFEBOX_DIGITS then digits = digits:sub(1, MAX_SAFEBOX_DIGITS) end
                for idx = 1, #digits do
                    numPos = numPos + 1
                    tbNumber[numPos] = tonumber(digits:sub(idx, idx)) or 0
                end
            end
        end
        local function updatePreviewHint()
            local previewHint = root_ly and root_ly:getChildByName("safeboxPreviewHint")
            if not previewHint then return end
            local wallet = math.floor(tonumber(USER_INFO and USER_INFO["gold"]) or 0)
            local vault = math.floor(tonumber(USER_INFO and USER_INFO["repositoryMony"]) or 0)
            local amt = currentInputAmount()
            if amt <= 0 then
                previewHint:setString("当前钱包可用金币（原钻石）：" .. formatExactGold(wallet) .. "  ·  保险柜随存随取零手续费")
                previewHint:setColor(cc.c3b(240, 214, 150))
                return
            end
            local maxAvail = (state == 0) and wallet or vault
            if amt > maxAvail or amt > 2147483647 then
                local cap = math.min(2147483647, math.max(0, maxAvail))
                local actionLabel = (state == 0) and "存入" or "取出"
                previewHint:setString("超出可" .. actionLabel .. "余额（最多可" .. actionLabel .. " " .. formatExactGold(cap) .. " 金币）")
                previewHint:setColor(cc.c3b(226, 98, 88))
            elseif state == 0 then
                previewHint:setString("存入后预览：钱包 " .. formatExactGold(wallet - amt) .. "  ·  保险柜 " .. formatExactGold(vault + amt))
                previewHint:setColor(cc.c3b(240, 214, 150))
            else
                previewHint:setString("取出后预览：钱包 " .. formatExactGold(wallet + amt) .. "  ·  保险柜 " .. formatExactGold(vault - amt))
                previewHint:setColor(cc.c3b(240, 214, 150))
            end
        end
        local function reFresh()
            if numPos == 0 then
                gold_tf:setString("")
            else
                local buf = {}
                for idx = 1, numPos do
                    buf[idx] = tostring(tbNumber[idx] or 0)
                end
                gold_tf:setString(table.concat(buf))
            end
            updatePreviewHint()
        end
        self._updatePreviewHint = updatePreviewHint

        save_ly:addTouchEventListener(function(sender, event)
            if event == TOUCH_EVENT_BEGAN or event == TOUCH_EVENT_CANCELED then
                sender:setScale(1.0)
            elseif event == TOUCH_EVENT_ENDED then
                sender:setScale(1.0)
                save_iv:loadTexture(SafeBox_Select_S_filePath)
                out_iv:loadTexture(SafeBox_Select_N_filePath)
                state = 0
                updatePreviewHint()
            end
        end)

        out_ly:addTouchEventListener(function(sender, event)
            if event == TOUCH_EVENT_BEGAN or event == TOUCH_EVENT_CANCELED then
                sender:setScale(1.0)
            elseif event == TOUCH_EVENT_ENDED then
                sender:setScale(1.0)
                save_iv:loadTexture(SafeBox_Select_N_filePath)
                out_iv:loadTexture(SafeBox_Select_S_filePath)
                state = 1
                updatePreviewHint()
            end
        end)
        reFresh()

        --按钮
        local tbBtnNumbers = {}
        for i = 1, 10 do

            if i < 10 then
                str = "btn_"..tostring(i)
            else
                str = "btn_0"
            end

            tbBtnNumbers[i] = root_ly:getChildByName(str)

        end

        --重输
        local btn_submit = root_ly:getChildByName("btn_submit")

        --删除
        local btn_del = root_ly:getChildByName("btn_del")

        --一键全部与快捷增量按钮（+1千 / +1万 / +10万）
        local function fillMaxAvailable()
            local sourceVal = (state == 0) and (tonumber(USER_INFO and USER_INFO["gold"]) or 0) or (tonumber(USER_INFO and USER_INFO["repositoryMony"]) or 0)
            setDigitsFromAmount(sourceVal)
            reFresh()
        end
        local function addQuickAmount(delta)
            local sourceVal = (state == 0) and (tonumber(USER_INFO and USER_INFO["gold"]) or 0) or (tonumber(USER_INFO and USER_INFO["repositoryMony"]) or 0)
            local cap = math.min(2147483647, math.max(0, math.floor(sourceVal)))
            setDigitsFromAmount(math.min(cap, currentInputAmount() + delta))
            reFresh()
        end
        if ccui and ccui.Button and ccui.Button.create and gold_tf then
            local okPos, tfX, tfY = pcall(function() return gold_tf:getPositionX(), gold_tf:getPositionY() end)
            local okTfSz, tfSz = pcall(function() return gold_tf:getContentSize() end)
            if okPos and type(tfX) == "number" and type(tfY) == "number" then
                local halfW = (okTfSz and type(tfSz) == "table" and tonumber(tfSz.width) or 260) / 2
                local allBtn = ccui.Button:create()
                allBtn:setName("btnSafeboxAll")
                pcall(function() allBtn:ignoreContentAdaptWithSize(false) end)
                allBtn:setContentSize(cc.size(72, 36))
                allBtn:setTitleText("全 部")
                pcall(function() allBtn:setTitleFontSize(17) end)
                allBtn:setPosition(tfX + halfW - 38, tfY)
                allBtn:addTouchEventListener(function(_, ev)
                    if ev == TOUCH_EVENT_ENDED then fillMaxAvailable() end
                end)
                root_ly:addChild(allBtn, 28)

                local presets = {
                    { name = "btnSafeboxAdd1k", label = "+1千", delta = 1000, dx = -92 },
                    { name = "btnSafeboxAdd10k", label = "+1万", delta = 10000, dx = 0 },
                    { name = "btnSafeboxAdd100k", label = "+10万", delta = 100000, dx = 92 },
                }
                for _, item in ipairs(presets) do
                    local pBtn = ccui.Button:create()
                    pBtn:setName(item.name)
                    pcall(function() pBtn:ignoreContentAdaptWithSize(false) end)
                    pBtn:setContentSize(cc.size(82, 30))
                    pBtn:setTitleText(item.label)
                    pcall(function() pBtn:setTitleFontSize(15) end)
                    pBtn:setPosition(tfX + item.dx, tfY - 38)
                    pBtn:addTouchEventListener(function(_, ev)
                        if ev == TOUCH_EVENT_ENDED then addQuickAmount(item.delta) end
                    end)
                    root_ly:addChild(pBtn, 28)
                end
            end
        end

        --一键全部与快捷增量按钮（+1千 / +1万 / +10万）
        local function fillMaxAvailable()
            local sourceVal = (state == 0) and (tonumber(USER_INFO and USER_INFO["gold"]) or 0) or (tonumber(USER_INFO and USER_INFO["repositoryMony"]) or 0)
            setDigitsFromAmount(sourceVal)
            reFresh()
        end
        local function addQuickAmount(delta)
            local sourceVal = (state == 0) and (tonumber(USER_INFO and USER_INFO["gold"]) or 0) or (tonumber(USER_INFO and USER_INFO["repositoryMony"]) or 0)
            local cap = math.min(2147483647, math.max(0, math.floor(sourceVal)))
            setDigitsFromAmount(math.min(cap, currentInputAmount() + delta))
            reFresh()
        end
        if ccui and ccui.Button and ccui.Button.create and gold_tf then
            local okPos, tfX, tfY = pcall(function() return gold_tf:getPositionX(), gold_tf:getPositionY() end)
            local okTfSz, tfSz = pcall(function() return gold_tf:getContentSize() end)
            if okPos and type(tfX) == "number" and type(tfY) == "number" then
                local halfW = (okTfSz and type(tfSz) == "table" and tonumber(tfSz.width) or 260) / 2
                local allBtn = ccui.Button:create()
                allBtn:setName("btnSafeboxAll")
                pcall(function() allBtn:ignoreContentAdaptWithSize(false) end)
                allBtn:setContentSize(cc.size(72, 36))
                allBtn:setTitleText("全 部")
                pcall(function() allBtn:setTitleFontSize(17) end)
                allBtn:setPosition(tfX + halfW - 38, tfY)
                allBtn:addTouchEventListener(function(_, ev)
                    if ev == TOUCH_EVENT_ENDED then fillMaxAvailable() end
                end)
                root_ly:addChild(allBtn, 28)

                local presets = {
                    { name = "btnSafeboxAdd1k", label = "+1千", delta = 1000, dx = -92 },
                    { name = "btnSafeboxAdd10k", label = "+1万", delta = 10000, dx = 0 },
                    { name = "btnSafeboxAdd100k", label = "+10万", delta = 100000, dx = 92 },
                }
                for _, item in ipairs(presets) do
                    local pBtn = ccui.Button:create()
                    pBtn:setName(item.name)
                    pcall(function() pBtn:ignoreContentAdaptWithSize(false) end)
                    pBtn:setContentSize(cc.size(82, 30))
                    pBtn:setTitleText(item.label)
                    pcall(function() pBtn:setTitleFontSize(15) end)
                    pBtn:setPosition(tfX + item.dx, tfY - 38)
                    pBtn:addTouchEventListener(function(_, ev)
                        if ev == TOUCH_EVENT_ENDED then addQuickAmount(item.delta) end
                    end)
                    root_ly:addChild(pBtn, 28)
                end
            end
        end

        --一键全部与快捷增量按钮（+1千 / +1万 / +10万）
        local function fillMaxAvailable()
            local sourceVal = (state == 0) and (tonumber(USER_INFO and USER_INFO["gold"]) or 0) or (tonumber(USER_INFO and USER_INFO["repositoryMony"]) or 0)
            setDigitsFromAmount(sourceVal)
            reFresh()
        end
        local function addQuickAmount(delta)
            local sourceVal = (state == 0) and (tonumber(USER_INFO and USER_INFO["gold"]) or 0) or (tonumber(USER_INFO and USER_INFO["repositoryMony"]) or 0)
            local cap = math.min(2147483647, math.max(0, math.floor(sourceVal)))
            setDigitsFromAmount(math.min(cap, currentInputAmount() + delta))
            reFresh()
        end
        if ccui and ccui.Button and ccui.Button.create and gold_tf then
            local okPos, tfX, tfY = pcall(function() return gold_tf:getPositionX(), gold_tf:getPositionY() end)
            local okTfSz, tfSz = pcall(function() return gold_tf:getContentSize() end)
            if okPos and type(tfX) == "number" and type(tfY) == "number" then
                local halfW = (okTfSz and type(tfSz) == "table" and tonumber(tfSz.width) or 260) / 2
                local allBtn = ccui.Button:create()
                allBtn:setName("btnSafeboxAll")
                pcall(function() allBtn:ignoreContentAdaptWithSize(false) end)
                allBtn:setContentSize(cc.size(72, 36))
                allBtn:setTitleText("全 部")
                pcall(function() allBtn:setTitleFontSize(17) end)
                allBtn:setPosition(tfX + halfW - 38, tfY)
                allBtn:addTouchEventListener(function(_, ev)
                    if ev == TOUCH_EVENT_ENDED then fillMaxAvailable() end
                end)
                root_ly:addChild(allBtn, 28)

                local presets = {
                    { name = "btnSafeboxAdd1k", label = "+1千", delta = 1000, dx = -92 },
                    { name = "btnSafeboxAdd10k", label = "+1万", delta = 10000, dx = 0 },
                    { name = "btnSafeboxAdd100k", label = "+10万", delta = 100000, dx = 92 },
                }
                for _, item in ipairs(presets) do
                    local pBtn = ccui.Button:create()
                    pBtn:setName(item.name)
                    pcall(function() pBtn:ignoreContentAdaptWithSize(false) end)
                    pBtn:setContentSize(cc.size(82, 30))
                    pBtn:setTitleText(item.label)
                    pcall(function() pBtn:setTitleFontSize(15) end)
                    pBtn:setPosition(tfX + item.dx, tfY - 38)
                    pBtn:addTouchEventListener(function(_, ev)
                        if ev == TOUCH_EVENT_ENDED then addQuickAmount(item.delta) end
                    end)
                    root_ly:addChild(pBtn, 28)
                end
            end
        end

        --按钮事件
        local function touchButtonEvent(sender, event)

            if event == TOUCH_EVENT_ENDED then

                for i=1, 10 do

                    if sender == tbBtnNumbers[i] then
                        local digit = (i >= 10) and 0 or i
                        if numPos == 0 and digit == 0 then
                            return
                        end
                        if numPos >= MAX_SAFEBOX_DIGITS then
                            return
                        end
                        numPos = numPos + 1
                        tbNumber[numPos] = digit
                        reFresh()

                    end

                end

                --重输
                if sender == btn_submit then

                    tbNumber = {}
                    numPos = 0
                    reFresh()

                end

                --删除
                if sender == btn_del then

                    if numPos > 0 then

                        table.remove(tbNumber,numPos)
                        numPos = numPos - 1
                        reFresh()

                    end

                end

            end

        end

        --按钮注册
        for i = 1,10 do
            if tbBtnNumbers[i] then
                tbBtnNumbers[i]:addTouchEventListener(touchButtonEvent)
            end
        end

        --重输，删除
        btn_submit:addTouchEventListener(touchButtonEvent)
        btn_del:addTouchEventListener(touchButtonEvent)

        --确定按钮
        local sure_bt = root_ly:getChildByName("sure_bt")
        sure_bt:setTouchEnabled(true)
        sure_bt:addTouchEventListener(

            function(sender,event)

                if event == TOUCH_EVENT_BEGAN then
                    sender:setScale(0.9)
                end

                --触摸取消
                if event == TOUCH_EVENT_CANCELED then
                    sender:setScale(1.0)
                end

                --触摸结束
                if event == TOUCH_EVENT_ENDED then
                    sender:setScale(1.0)

                    self:save2repository(USER_INFO["uid"], gold_tf:getString(), state)

                end

            end
        )

        --取消按钮
        local cancel_bt = root_ly:getChildByName("cancel_bt")
        cancel_bt:setTouchEnabled(true)
        cancel_bt:addTouchEventListener(

            function(sender,event)

                if event == TOUCH_EVENT_BEGAN then
                    sender:setScale(0.9)
                end

                --触摸取消
                if event == TOUCH_EVENT_CANCELED then
                    sender:setScale(1.0)
                end

                --触摸结束
                if event == TOUCH_EVENT_ENDED then
                    sender:setScale(1.0)

                    self:removeScene()

                end

            end
        )

    end

end

function safeboxScene:save2repository(playerId, count, opType)
    if self.submitting then return end
    local trimmed = tostring(count or ""):match("^%s*(.-)%s*$")
    local amount = tonumber(trimmed)
    if not amount or amount <= 0 or amount ~= math.floor(amount) then
        require(CommonTips_filePath):showTips({type=3,title="提示",content="请输入有效的正整数金额"})
        return
    end
    if amount > 2147483647 then
        require(CommonTips_filePath):showTips({type=3,title="提示",content="单次存取上限为 2,147,483,647 金币"})
        return
    end
    self.submitting = true
    local params = {}
    params["playerId"] = playerId
    params["count"] = tostring(amount)
    params["type"] = opType

    local msg
    if opType == 0 then
        msg = "正在存入金币"
    elseif opType == 1 then
        msg = "正在取出金币"
    end

    cct.createHttRq({
        url = HttpAddr .. "/gold/save2repository",
        date = params,
        type_= "POST",
        requestMsg = msg,
        isshowfailTip = false,
        onUncertain = function()
            self.submitting = false
        end,
        onFailure = not PURE_JAVA_HALL and function()
            self.submitting = false
            require(CommonTips_filePath):showTips({type=3,title="提示",content="网络异常，请稍后重试"})
        end or nil,
        callBack = function(data)
            self.submitting = false
            local raw = data and data.netData
            local ok, parsed = pcall(json.decode, raw)
            local responseData = (ok and type(parsed) == "table") and parsed or nil
            if responseData then
                dump(responseData, "-----存取金币返回-----")
                local returnCode = tostring(responseData.returnCode or "")
                if returnCode == "0" then
                    require(CommonTips_filePath):showTips({type=3,title="提示",content="操作成功！"})
                    if not tolua.isnull(gold_tf) then gold_tf:setString("") end
                    tbNumber = {}
                    numPos = 0
                else
                    if responseData.error ~= nil then
                        require(CommonTips_filePath):showTips({type=3,title="提示",content=responseData.error})
                    else
                        require(CommonTips_filePath):showTips({type=3,title="提示",content="未知错误，操作失败"})
                    end
                end
                require(GameScene_filePath):queryRoomCardCount()
            else
                require(CommonTips_filePath):showTips({type=3,title="提示",content="服务响应异常，请重试"})
            end
        end
    })
end

function safeboxScene:updataGold()

    local s = SCENENOW and SCENENOW["scene"] and SCENENOW["scene"]:getChildByName("safeboxScene")
    if s then
        local root_ly = s:getChildByName("root_ly")
        if not root_ly then return end
        local gold_tt = root_ly:getChildByName("gold_tt")
        if gold_tt and USER_INFO and USER_INFO["repositoryMony"] ~= nil then
            gold_tt:setString(formatExactGold(USER_INFO["repositoryMony"]))
        end
        if self._updatePreviewHint then self._updatePreviewHint() end
    end

end

function safeboxScene:removeScene()
    self.submitting = false

	local s = SCENENOW["scene"] and SCENENOW["scene"]:getChildByName("safeboxScene")
    if s then
        s:removeSelf()
    end

end

return safeboxScene
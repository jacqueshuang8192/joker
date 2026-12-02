local serviceSkin = require("hall.ServiceSkin")
local safeboxScene = class("safeboxScene")

local state
local gold_tf

local tbNumber = {}
local numPos = 0

function safeboxScene:showScene()

	if SCENENOW["scene"] ~= nil then

        self:removeScene()
        if PURE_JAVA_HALL then require(GameScene_filePath):queryRoomCardCount() end

	    local s = cc.CSLoader:createNode(SafeBoxSceneCsb_filePath)
        local legacyBg = s:getChildByName("backGround")
        if legacyBg then legacyBg:setVisible(false) end
        serviceSkin.apply(s,"safebox")
        if serviceSkin.frame then serviceSkin.frame(s, 1280, 720, function() self:removeScene() end) end
	    s:setName("safeboxScene")
	    SCENENOW["scene"]:addChild(s, 1200)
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
        local config_bg = root_ly:getChildByName("config_bg")
        if config_bg then config_bg:setTouchEnabled(true) end
        if serviceSkin.createClose and config_bg then
            local sz = config_bg:getContentSize()
            serviceSkin.createClose(root_ly, sz.width / 2 - 42, sz.height / 2 - 39, 46, function() self:removeScene() end)
        end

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

        --保险箱金币数与当前钱包可用金币提示
        local gold_tt = root_ly:getChildByName("gold_tt")
        if USER_INFO["repositoryMony"] ~= nil then
            gold_tt:setString(require(NumberUtil_filePath):toWan(USER_INFO["repositoryMony"], 99999))
        end
        local okTheme, theme = pcall(require, "hall.Theme")
        if okTheme and ccui and ccui.Text and ccui.Text.create and config_bg then
            local okSz, sz = pcall(function() return config_bg:getContentSize() end)
            if okSz and type(sz) == "table" and type(sz.height) == "number" and sz.height > 200 then
                local walletHint = root_ly:getChildByName("qiangyunSafeboxWalletHint")
                if not walletHint then
                    walletHint = ccui.Text:create("", theme.font, 16)
                    walletHint:setName("qiangyunSafeboxWalletHint")
                    walletHint:setColor(theme.brass)
                    walletHint:setPosition(0, -sz.height / 2 + 24)
                    root_ly:addChild(walletHint, 25)
                end
                local curWallet = require(NumberUtil_filePath):toWan(tonumber(USER_INFO["gold"]) or 0, 99999)
                walletHint:setString("当前钱包可用金币（原钻石）：" .. tostring(curWallet) .. "  ·  保险柜随存随取零手续费")
            end
        end

        local save_ly = root_ly:getChildByName("save_ly")
	    save_ly:setTouchEnabled(true)
	    local save_iv = save_ly:getChildByName("Image_3")
	    
        local out_ly = root_ly:getChildByName("out_ly")
        out_ly:setTouchEnabled(true)
        local out_iv = out_ly:getChildByName("Image_3")
        serviceSkin.savingsTab(save_iv,true)
        serviceSkin.savingsTab(out_iv,false)

        save_ly:addTouchEventListener(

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

                    serviceSkin.savingsTab(save_iv,true)
                    serviceSkin.savingsTab(out_iv,false)

                	state = 0

                end

            end

        )

	    out_ly:addTouchEventListener(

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

                    serviceSkin.savingsTab(save_iv,false)
                    serviceSkin.savingsTab(out_iv,true)

                	state = 1

                end

            end

        )

	    --金额输入框
        gold_tf = root_ly:getChildByName("gold_tf")

        tbNumber = {}
        numPos = 0
        local str = 1
        local function reFresh()
            
            if numPos == 0 then
                gold_tf:setString("")

            else

                gold_tf:setString("")

                for k,v in pairs(tbNumber) do
                    gold_tf:setString(gold_tf:getString() .. tostring(v))
                end

            end

        end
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

        --按钮事件
        local function touchButtonEvent(sender, event)

            if event == TOUCH_EVENT_ENDED then

                for i=1, 10 do

                    if sender == tbBtnNumbers[i] then

                        numPos = numPos + 1
                        tbNumber[numPos] = i

                        if tbNumber[numPos] >= 10 then
                            tbNumber[numPos] = 0
                        end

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

function safeboxScene:save2repository(playerId, count, type)
    if self.submitting then return end
    local trimmed = tostring(count or ""):match("^%s*(.-)%s*$")
    local amount = tonumber(trimmed)
    if not amount or amount <= 0 or amount ~= math.floor(amount) then
        require(CommonTips_filePath):showTips({type=3,title="提示",content="请输入有效的正整数金额"})
        return
    end
    self.submitting = true
    local params = {}
    params["playerId"] = playerId
    params["count"] = count
    params["type"] = type

    local msg
    if type == 0 then
        msg = "正在存入金币"

    elseif type == 1 then
        msg = "正在取出金币"

    end

    cct.createHttRq({
        url = HttpAddr .. "/gold/save2repository",
        date = params,
        type_= "POST",
        requestMsg = msg,
        isshowfailTip = false,
        onFailure = function()
            self.submitting = false
            require(CommonTips_filePath):showTips({type=3,title="提示",content="网络异常，请稍后重试"})
        end,
        callBack = function(data)
            self.submitting = false
            local raw = data and data.netData
            local ok, responseData = pcall(json.decode, raw)
            responseData = ok and type(responseData) == "table" and responseData or nil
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
                        require(CommonTips_filePath):showTips({type=3,title="提示",content="操作失败，请重试"})
                    end

                end

                --更新用户金币数量
                require(GameScene_filePath):queryRoomCardCount()
            else
                require(CommonTips_filePath):showTips({type=3,title="提示",content="服务响应异常，请重试"})
            end

        end

    })

end

function safeboxScene:updataGold()

    local s = SCENENOW["scene"]:getChildByName("safeboxScene")
    if s then
        local root_ly = s:getChildByName("root_ly")
        local gold_tt = root_ly:getChildByName("gold_tt")
        if USER_INFO["repositoryMony"] ~= nil then
            gold_tt:setString(require(NumberUtil_filePath):toWan(USER_INFO["repositoryMony"], 99999))
        end
        local walletHint = root_ly:getChildByName("qiangyunSafeboxWalletHint")
        if walletHint then
            local curWallet = require(NumberUtil_filePath):toWan(tonumber(USER_INFO["gold"]) or 0, 99999)
            walletHint:setString("当前钱包可用金币（原钻石）：" .. tostring(curWallet) .. "  ·  保险柜随存随取零手续费")
        end
    end

end

function safeboxScene:removeScene()

	local s = SCENENOW["scene"]:getChildByName("safeboxScene")
    if s then
        s:removeSelf()
    end

end

return safeboxScene
local serviceSkin = require("hall.ServiceSkin")
local getmoneyScene = class("getmoneyScene")

local state
local gold_tf

local tbNumber = {}
local numPos = 0

local bill_sv
local bill_content_ly
local totalincome_tt

function getmoneyScene:showScene()

	if SCENENOW["scene"] ~= nil then

        self:removeScene()
        if PURE_JAVA_HALL then require(GameScene_filePath):queryRoomCardCount() end

	    local s = cc.CSLoader:createNode(GetMoneySceneCsb_filePath)
        serviceSkin.apply(s,"income")
        if serviceSkin.frame then serviceSkin.frame(s, 1280, 720, function() self:removeScene() end) end
	    s:setName("getmoneyScene")
	    SCENENOW["scene"]:addChild(s, 1200)
        local action = cc.CSLoader:createTimeline(GetMoneySceneCsb_filePath)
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

        local Image_1 = root_ly:getChildByName("Image_1")
        if serviceSkin.createClose and Image_1 then
            local sz = Image_1:getContentSize()
            serviceSkin.createClose(root_ly, sz.width / 2 - 36, sz.height / 2 - 37, 44, function() self:removeScene() end)
        end
        Image_1:setTouchEnabled(true)
        Image_1:addTouchEventListener(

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

                end

            end
        )

        local getmoney_bt = root_ly:getChildByName("getmoney_bt")
        local getmoney_ly = root_ly:getChildByName("getmoney_ly")

        local bill_bt = root_ly:getChildByName("bill_bt")
        local bill_ly = root_ly:getChildByName("bill_ly")

        serviceSkin.incomeTab(getmoney_bt,true,"领取收益")
        serviceSkin.incomeTab(bill_bt,false,"收益账单")

        getmoney_ly:setVisible(true)
        bill_ly:setVisible(false)

        getmoney_bt:setTouchEnabled(true)
        getmoney_bt:addTouchEventListener(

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

                    serviceSkin.incomeTab(getmoney_bt,true,"领取收益")
                    serviceSkin.incomeTab(bill_bt,false,"收益账单")

                    getmoney_ly:setVisible(true)
                    bill_ly:setVisible(false)

                    state = 0
                    local sureBtn = root_ly:getChildByName("sure_bt")
                    local sureLbl = sureBtn and sureBtn:getChildByName("name_tt")
                    if sureLbl then sureLbl:setString("提 取") end

                end

            end
        )
        
        bill_bt:setTouchEnabled(true)
        bill_bt:addTouchEventListener(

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

                    serviceSkin.incomeTab(getmoney_bt,false,"领取收益")
                    serviceSkin.incomeTab(bill_bt,true,"收益账单")

                    getmoney_ly:setVisible(false)
                    bill_ly:setVisible(true)

                    state = 1
                    local sureBtn = root_ly:getChildByName("sure_bt")
                    local sureLbl = sureBtn and sureBtn:getChildByName("name_tt")
                    if sureLbl then sureLbl:setString("关 闭") end

                end

            end
        )

        ----------------------------------------------------提现部分-----------------------------------------------------------
        --总收益
        local gold_tt_0 = getmoney_ly:getChildByName("gold_tt_0")
        if USER_INFO["goldCount"] ~= nil then
            gold_tt_0:setString(require(NumberUtil_filePath):toWan(USER_INFO["goldCount"], 99999))
        end

        --当前收益
        local gold_tt = getmoney_ly:getChildByName("gold_tt")
        if USER_INFO["owerIncome"] ~= nil then
            gold_tt:setString(require(NumberUtil_filePath):toWan(USER_INFO["owerIncome"], 99999))
        end
        local okTheme, theme = pcall(require, "hall.Theme")
        if okTheme and ccui and ccui.Text and ccui.Text.create and Image_1 then
            local okSz, sz = pcall(function() return Image_1:getContentSize() end)
            if okSz and type(sz) == "table" and type(sz.height) == "number" and sz.height > 200 then
                local incomeHint = getmoney_ly:getChildByName("qiangyunIncomeRuleHint")
                if not incomeHint then
                    incomeHint = ccui.Text:create("说明：302 牌桌房主返利提取后，将实时转入您的钱包可用金币", theme.font, 15)
                    incomeHint:setName("qiangyunIncomeRuleHint")
                    incomeHint:setColor(theme.brass)
                    incomeHint:setPosition(0, -170)
                    getmoney_ly:addChild(incomeHint, 25)
                end
            end
        end

	    --金额输入框
        gold_tf = getmoney_ly:getChildByName("gold_tf")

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

            tbBtnNumbers[i] = getmoney_ly:getChildByName(str)

        end

        --重输
        local btn_submit = getmoney_ly:getChildByName("btn_submit")

        --删除
        local btn_del = getmoney_ly:getChildByName("btn_del")

        --全部
        local all_bt = getmoney_ly:getChildByName("all_bt")
        all_bt:addTouchEventListener(

            function(sender,event)

                --触摸结束
                if event == TOUCH_EVENT_ENDED then
                    local avail = math.floor(tonumber(USER_INFO["owerIncome"]) or 0)
                    tbNumber = {}
                    numPos = 0
                    if avail > 0 then
                        local digits = tostring(avail)
                        for idx = 1, #digits do
                            tbNumber[idx] = tonumber(digits:sub(idx, idx))
                        end
                        numPos = #tbNumber
                        gold_tf:setString(digits)
                    else
                        gold_tf:setString("")
                        require(CommonTips_filePath):showTips({type=3,title="提示",content="当前暂无可提取收益"})
                    end

                end

            end

        )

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

        ----------------------------------------------------账单部分-----------------------------------------------------------
        --年
        local year_bt = bill_ly:getChildByName("year_bt")
        year_bt:setTouchEnabled(true)
        local year_tt = year_bt:getChildByName("year_tt")
        local year_ly = year_bt:getChildByName("year_ly")
        local year_sv = year_ly:getChildByName("year_sv")
        local year_content_ly = year_sv:getChildByName("content_ly")
        local year_state = 0
        local year = os.date("%Y")
        local year_list = {}
        for y = tonumber(year), 2017, -1 do year_list[#year_list + 1] = tostring(y) end
        year_tt:setString(year .. "年")

        --月
        local month_bt = bill_ly:getChildByName("month_bt")
        month_bt:setTouchEnabled(true)
        local month_tt = month_bt:getChildByName("month_tt")
        local month_ly = month_bt:getChildByName("month_ly")
        local month_sv = month_ly:getChildByName("month_sv")
        local month_content_ly = month_sv:getChildByName("content_ly")
        local month_state = 0
        local month_list = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12"}
        local month = os.date("%m")
        month_tt:setString(month .. "月")

        year_bt:addTouchEventListener(

            function(sender,event)

                --触摸结束
                if event == TOUCH_EVENT_ENDED then

                    if year_state == 0 then
                        year_ly:setVisible(true)
                        year_state = 1

                    else
                        year_ly:setVisible(false)
                        year_state = 0

                    end

                    month_ly:setVisible(false)
                    month_state = 0

                end

            end

        )

        month_bt:addTouchEventListener(

            function(sender,event)

                --触摸结束
                if event == TOUCH_EVENT_ENDED then

                    if month_state == 0 then
                        month_ly:setVisible(true)
                        month_state = 1

                    else
                        month_ly:setVisible(false)
                        month_state = 0

                    end

                    year_ly:setVisible(false)
                    year_state = 0

                end

            end

        )

        for k,v in ipairs(year_list) do
            
            local DateCell = cc.CSLoader:createNode(DateCellScene_filePath)
            DateCell:setPosition(0, 30 * k * -1 - 15)
            year_content_ly:addChild(DateCell)

            local root_ly = DateCell:getChildByName("root_ly")
            local name_tt = root_ly:getChildByName("name_tt")
            name_tt:setString(v)
            require("hall.PopupSkin").readable(name_tt, require("hall.Theme").paper)

            --定义一个按钮
            local typeButton = ccui.Button:create()
            typeButton:setTouchEnabled(true)
            typeButton:setAnchorPoint(cc.p(0.5, 0.5))
            typeButton:loadTextures(DateCellBlank_filePath, nil, nil)
            typeButton:setPosition(50, 31 * k * -1 + 15)
            typeButton:addTouchEventListener(

                function(sender,event)

                    --触摸结束
                    if event == TOUCH_EVENT_ENDED then

                        year_tt:setString(v .. "年")

                        year = v

                        year_ly:setVisible(false)
                        year_state = 0

                    end

                end

            )
            year_content_ly:addChild(typeButton, 5000)

        end
        year_sv:setCascadeOpacityEnabled(true)
        year_sv:setInnerContainerSize(cc.size(100, 30 * #year_list + 15))
        year_content_ly:setPositionY(30 * #year_list + 15)

        for k,v in pairs(month_list) do
            
            local DateCell = cc.CSLoader:createNode(DateCellScene_filePath)
            DateCell:setPosition(0, 30 * k * -1 - 15)
            month_content_ly:addChild(DateCell)

            local root_ly = DateCell:getChildByName("root_ly")
            local name_tt = root_ly:getChildByName("name_tt")
            name_tt:setString(v)
            require("hall.PopupSkin").readable(name_tt, require("hall.Theme").paper)

            --定义一个按钮
            local typeButton = ccui.Button:create()
            typeButton:setTouchEnabled(true)
            typeButton:setAnchorPoint(cc.p(0.5, 0.5))
            typeButton:loadTextures(DateCellBlank_filePath, nil, nil)
            typeButton:setPosition(50, 31 * k * -1 + 15)
            typeButton:addTouchEventListener(

                function(sender,event)

                    --触摸结束
                    if event == TOUCH_EVENT_ENDED then

                        month_tt:setString(v .. "月")

                        month = v

                        month_ly:setVisible(false)
                        month_state = 0

                    end

                end

            )
            month_content_ly:addChild(typeButton, 5000)

        end
        month_sv:setCascadeOpacityEnabled(true)
        month_sv:setInnerContainerSize(cc.size(100.00, 30 * #month_list + 15))
        month_content_ly:setPosition(0, 30 * #month_list + 15)

        --查询按钮
        local search_bt = bill_ly:getChildByName("search_bt")
        search_bt:setTouchEnabled(true)
        search_bt:addTouchEventListener(

            function(sender,event)

                --触摸结束
                if event == TOUCH_EVENT_ENDED then

                    self:getPlayerCommissionList(USER_INFO["uid"], year, month)

                end

            end

        )

        --返利列表
        bill_sv = bill_ly:getChildByName("bill_sv")
        bill_content_ly = bill_sv:getChildByName("content_ly")
        totalincome_tt = bill_ly:getChildByName("totalincome_tt")

        ----------------------------------------------------底部按钮-----------------------------------------------------------
        --确定按钮
        local sure_bt = root_ly:getChildByName("sure_bt")
        local sureLbl = sure_bt and sure_bt:getChildByName("name_tt")
        if sureLbl then sureLbl:setString("提 取") end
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

                    if state == 0 then
                        self:pickUpGold(USER_INFO["uid"], gold_tf:getString())

                    else
                        self:removeScene()

                    end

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

        --查询返利
        self:getPlayerCommissionList(USER_INFO["uid"], year, month)

    end

end

--提取金币
function getmoneyScene:pickUpGold(playerId, count)
    if self.submitting then return end
    local trimmed = tostring(count or ""):match("^%s*(.-)%s*$")
    local amount = tonumber(trimmed)
    if not amount or amount <= 0 or amount ~= math.floor(amount) then
        require(CommonTips_filePath):showTips({type=3,title="提示",content="请输入有效的提取金额"})
        return
    end
    self.submitting = true
    local params = {}
    params["playerId"] = playerId
    params["count"] = count

    cct.createHttRq({
        url = HttpAddr .. "/gold/pickUpGold",
        date = params,
        type_= "POST",
        requestMsg = "正在提取金币",
        isshowfailTip = false,
        onFailure = function()
            self.submitting = false
            require(CommonTips_filePath):showTips({type=3,title="提示",content="网络异常，请稍后重试"})
        end,
        callBack = function(data)
            self.submitting = false
            local ok, responseData = pcall(json.decode, data and data.netData)
            responseData = ok and type(responseData) == "table" and responseData or nil
            if responseData then
                dump(responseData, "-----提取金币返回-----")

                local returnCode = tostring(responseData.returnCode or "")
                if returnCode == "0" then
                    require(CommonTips_filePath):showTips({type=3,title="提示",content="操作成功！"})
                    if not tolua.isnull(gold_tf) then gold_tf:setString("") end
                    tbNumber = {}
                    numPos = 0
                    USER_INFO["owerIncome"] = math.max(0, (tonumber(USER_INFO["owerIncome"]) or 0) - amount)
                    self:updataGold()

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

--查询返利
function getmoneyScene:getPlayerCommissionList(playerId, year, month)
    local request, panel = {}, bill_content_ly
    self.commissionRequest = request
    
    local params = {}
    params["playerId"] = playerId
    params["year"] = year
    params["month"] = month

    local function showBillStatus(msg)
        if self.commissionRequest ~= request or panel ~= bill_content_ly or tolua.isnull(panel) then return end
        bill_content_ly:removeAllChildren()
        if ccui and ccui.Text and ccui.Text.create then
            pcall(function()
                local theme = require("hall.Theme")
                local lbl = ccui.Text:create(msg, theme.font, 20)
                lbl:setColor(theme.lightMuted)
                lbl:setPosition(375, -72)
                bill_content_ly:addChild(lbl)
            end)
        end
    end

    cct.createHttRq({
        url = HttpAddr .. "/gold/getPlayerCommissionList",
        date = params,
        type_= "POST",
        requestMsg = "",
        isshowfailTip = false,
        onFailure = function()
            showBillStatus("返利账单加载失败，请点击查询重试")
        end,
        callBack = function(data)

            if self.commissionRequest ~= request or panel ~= bill_content_ly or tolua.isnull(panel) then return end
            local responseData = data and data.netData
            if responseData then

                local ok, decoded = pcall(json.decode, responseData)
                responseData = ok and type(decoded) == "table" and decoded or nil
                if not responseData then
                    showBillStatus("返利账单加载失败，请点击查询重试")
                    return
                end
                dump(responseData, "-----查询返利返回-----")

                local returnCode = tostring(responseData.returnCode or "")
                if returnCode == "0" and type(responseData.data) == "table" then

                    bill_content_ly:removeAllChildren()

                    local backdata = responseData.data
                    local count = backdata.count or 0
                    totalincome_tt:setString("总返利：" .. tostring(count))

                    local everyDay = type(backdata.everyDay) == "table" and backdata.everyDay or {}
                    dump(everyDay, "-----everyDay-----")
                    if #everyDay == 0 then
                        showBillStatus("本月暂无返利记录")
                        return
                    end
                    local popupSkin = require("hall.PopupSkin")
                    local theme = require("hall.Theme")
                    for k,v in ipairs(everyDay) do
            
                        local BillCell = cc.CSLoader:createNode(BillCellScene_filePath)
                        BillCell:setPosition(0, 30 * k * -1)
                        bill_content_ly:addChild(BillCell)

                        local root_ly = BillCell:getChildByName("root_ly")
                        local time_tt = root_ly:getChildByName("time_tt")
                        time_tt:setString(tostring(v.date or ""))
                        popupSkin.readable(time_tt, theme.paper)

                        local gold_tt = root_ly:getChildByName("gold_tt")
                        gold_tt:setString(tostring(v.goldCount or 0))
                        popupSkin.readable(gold_tt, theme.brass)

                    end
                    
                    if #everyDay > 5 then
                        bill_sv:setCascadeOpacityEnabled(true)
                        bill_sv:setInnerContainerSize(cc.size(750.00, 30 * #everyDay))
                        bill_content_ly:setPosition(0, 30 * #everyDay)
                    end

                else
                    showBillStatus(responseData.error or "返利账单加载失败，请点击查询重试")
                    if responseData.error ~= nil then
                        require(CommonTips_filePath):showTips({type=3,title="提示",content=responseData.error})
                    else
                        require(CommonTips_filePath):showTips({type=3,title="提示",content="未知错误，操作失败"})
                    end

                end

            else
                showBillStatus("返利账单加载失败，请点击查询重试")
            end

        end

    })

end

--显示剩余收益
function getmoneyScene:updataGold()

    local s = SCENENOW["scene"]:getChildByName("getmoneyScene")
    if s then
        local root_ly = s:getChildByName("root_ly")
        local getmoney_ly = root_ly:getChildByName("getmoney_ly")
        local gold_tt = getmoney_ly:getChildByName("gold_tt")
        if USER_INFO["owerIncome"] ~= nil then
            gold_tt:setString(require(NumberUtil_filePath):toWan(USER_INFO["owerIncome"], 99999))
        end
        if USER_INFO.goldCount ~= nil then
            getmoney_ly:getChildByName("gold_tt_0"):setString(require(NumberUtil_filePath):toWan(USER_INFO.goldCount, 99999))
        end
    end

end

function getmoneyScene:removeScene()
    self.commissionRequest = nil
    self.submitting = false

	local s = SCENENOW["scene"]:getChildByName("getmoneyScene")
    if s then
        s:removeSelf()
    end

end

return getmoneyScene
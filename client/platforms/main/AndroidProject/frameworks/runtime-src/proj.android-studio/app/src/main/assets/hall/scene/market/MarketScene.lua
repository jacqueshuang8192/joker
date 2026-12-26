local serviceSkin = require("hall.ServiceSkin")
local MarketScene = class("MarketScene")

local function copyVoucherCode(voucher)
    if type(voucher) ~= "string" or voucher == "" then return false end
    if device and device.platform == "android" then
        local ok, copied = pcall(function()
            return require("cocos.cocos2d.luaj").callStaticMethod(
                "com/j/joker/mobile/PlayerShare", "send",
                {"copy", "积分商城兑换码", "兑换码已复制，请发送给客服核销", voucher, ""},
                "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V"
            )
        end)
        return ok and copied == true
    end
    return false
end



local isShow = false


function MarketScene:showMarketScene()
    self.exchanging = false
    local existing = SCENENOW["scene"] and SCENENOW["scene"]:getChildByName("MarketScene")
    if existing then existing:removeFromParent() end
    --获取界面
    isShow = true
    local MarketSceneCsb = cc.CSLoader:createNode(MarketCsb_filePath)
    MarketSceneCsb:setName("MarketScene")
    serviceSkin.apply(MarketSceneCsb,"market")
    local function closeMarket()
        isShow = false
        self.exchanging = false
        if not tolua.isnull(MarketSceneCsb) then MarketSceneCsb:removeFromParent() end
    end
    if serviceSkin.frame then serviceSkin.frame(MarketSceneCsb, 1280, 720, closeMarket) end
    SCENENOW["scene"]:addChild(MarketSceneCsb, 1200)
    --获取滚动容器
    local market_list = MarketSceneCsb:getChildByName("market_list")
    --获取兑换记录
    local market_record = MarketSceneCsb:getChildByName("market_record")
    --获取兑换说明 
    local market_exppain = MarketSceneCsb:getChildByName("market_exppain")
    --获取积分
    local market_integral = MarketSceneCsb:getChildByName("market_integral")
    local market_text = market_integral:getChildByName("market_text")
    --获取背景
    local bg = MarketSceneCsb:getChildByName("bg")
    local market_bg = MarketSceneCsb:getChildByName("market_bg")
    local bg_d = market_bg and market_bg:getChildByName("bg_d")
    if bg_d then bg_d:setTouchEnabled(true) end
    local okSkin, popupSkin = pcall(require, "hall.PopupSkin")
    if market_bg and okSkin and ccui and ccui.Button and ccui.Button.create then
        local closeBtn = ccui.Button:create()
        if popupSkin.closeButton then
            popupSkin.closeButton(closeBtn, 44)
        else
            closeBtn:setContentSize(cc.size(48, 48))
            popupSkin.button(closeBtn, "button", "selected", "disabled", "×")
            closeBtn:setTitleFontSize(32)
        end
        closeBtn:setPosition(450 + 884 / 2 - 36, 314 + 574 / 2 - 36)
        closeBtn:addTouchEventListener(function(_, event)
            if event == TOUCH_EVENT_ENDED then closeMarket() end
        end)
        market_bg:addChild(closeBtn, 30)
    end

    self.sene_ = MarketSceneCsb
    local statusLabel = nil
    local okTheme, theme = pcall(require, "hall.Theme")
    if okTheme and ccui and ccui.Text and ccui.Text.create then
        statusLabel = ccui.Text:create("正在加载商品…", theme.font, 24)
        statusLabel:setColor(theme.lightMuted)
        statusLabel:setPosition(640, 350)
        MarketSceneCsb:addChild(statusLabel, 5)
    end

    local function touchButtonEvent(sender,event)
        --触摸结束
        if event == TOUCH_EVENT_ENDED then
            if sender == market_exppain then
                self:Exppain()
            elseif sender == bg then
                closeMarket()
            end
        end
    end
    market_exppain:addTouchEventListener(touchButtonEvent)
    bg:addTouchEventListener(touchButtonEvent)

    market_text:setString("…")        --积分显示
    --商品接口
    local params = {}
    params["type"] = "1"
    params["interfaceType"] = "J"
    cct.createHttRq({
        url=HttpAddr .. "/goods/queryGoods",
        date= params,
        type_="POST",
        isshowfailTip = false,
        onFailure = function()
            if isShow and self.sene_ == MarketSceneCsb and not tolua.isnull(statusLabel) then
                if statusLabel then statusLabel:setString("商品加载失败，请稍后重试") end
                if statusLabel then statusLabel:setVisible(true) end
            end
        end,
        callBack = function(data)
            local ok, data_netData = pcall(json.decode, data and data["netData"])
            data_netData = ok and type(data_netData) == "table" and data_netData or nil
            dump(data_netData,"----dddmarekkd----")
            if not isShow or self.sene_ ~= MarketSceneCsb or tolua.isnull(MarketSceneCsb) then
                return
            end
            if data_netData and tostring(data_netData.returnCode) == "0" then
                local sData = type(data_netData.data) == "table" and data_netData.data or {}
                if #sData > 0 then
                    if statusLabel then statusLabel:setVisible(false) end
                    self:MarketPoint(sData)
                else
                    if statusLabel then statusLabel:setString("暂无上架的积分商品") end
                    if statusLabel then statusLabel:setVisible(true) end
                end
            else
                if statusLabel then statusLabel:setString((data_netData and data_netData.error) or "商品加载失败，请稍后重试") end
                if statusLabel then statusLabel:setVisible(true) end
            end
        end
    })

    --积分 引用房接口
    self:refreshPoints()

    -- 每次打开重新读取，客服刚完成的核销可以立即显示。
    market_record:setTouchEnabled(true)
    local lastHistoryRequest = 0
    market_record:addTouchEventListener(function(_, event)
        if event ~= TOUCH_EVENT_ENDED then return end
        lastHistoryRequest = lastHistoryRequest + 1
        local request = lastHistoryRequest
        cct.createHttRq({
            url = HttpAddr .. "/goods/queryExchangeHistory",
            date = {userId = USER_INFO["uid"], interfaceType = "J"},
            type_ = "POST",
            requestMsg = "正在读取兑换记录",
            isshowfailTip = false,
            onFailure = function()
                if request ~= lastHistoryRequest or not isShow or self.sene_ ~= MarketSceneCsb
                    or tolua.isnull(MarketSceneCsb) then return end
                require(CommonTips_filePath):showTips({type=3, content="网络异常，读取兑换记录失败"})
            end,
            callBack = function(data)
                if request ~= lastHistoryRequest or not isShow or self.sene_ ~= MarketSceneCsb
                    or tolua.isnull(MarketSceneCsb) then return end
                local parsed, result = pcall(json.decode, data and data.netData)
                if parsed and type(result) == "table" and tostring(result.returnCode) == "0" then
                    self:intergra(type(result.data) == "table" and result.data or {})
                else
                    require(CommonTips_filePath):showTips({type=3, content=(parsed and type(result) == "table" and result.error) or "读取兑换记录失败，请重试"})
                end
            end
        })
    end)
end

--兑换商品界面
function MarketScene:MarketPoint(histories)
    local market_list = self.sene_ and self.sene_:getChildByName("market_list")
    local point = market_list and market_list:getChildByName("point")
    if not (self.sene_ and market_list and point) then return end

    pcall(function() point:removeAllChildren() end)
    local totalRows = math.max(1, math.ceil(#histories / 3))
    local okSz, listSz = pcall(function() return market_list:getSize() end)
    local viewW = (okSz and type(listSz) == "table" and tonumber(listSz.width)) or 840
    local viewH = (okSz and type(listSz) == "table" and tonumber(listSz.height)) or 450
    local extraH = math.max(0, totalRows - 2) * 200
    market_list:setCascadeOpacityEnabled(true)
    market_list:setInnerContainerSize(cc.size(viewW, viewH + extraH))
    if extraH > 0 then
        pcall(function()
            local py = point:getPositionY()
            if type(py) == "number" then point:setPositionY(py + extraH) end
        end)
    end

    for k, v in ipairs(histories) do
        local data = v["name"]
        local remark = type(v["remark"]) == "string" and v["remark"]:match("^%s*(.-)%s*$") or ""
        local datas = v["price"]
        local photos = v["photo"]

        --获取商品csb
        local Cell = cc.CSLoader:createNode(boardCsb_filePath)
        local col = (k - 1) % 3
        local row = math.floor((k - 1) / 3)
        Cell:setPosition(10 + col * 280, -240 - row * 200)
        point:addChild(Cell)

        --获取商品版面
        local market_board = Cell:getChildByName("market_board")
        market_board:setTouchEnabled(false)

        --商品名称与简要说明
        local price = market_board:getChildByName("price")
        if data ~= nil then
            local titleStr = tostring(data)
            if remark ~= "" then titleStr = titleStr .. " · " .. remark end
            price:setString(titleStr)
        else
            price:setString("")
        end

        --商品图片的
        local picture = market_board:getChildByName("picture")
        if photos and photos:match("^https?://[^/]+/.+") then
            local cached = require("hall.GameCommon"):downloadNetworkPic(photos)
            if cached then picture:loadTexture(cached) end
        end

        --商品兑换积分
        local prices = market_board:getChildByName("prices")
        local number = prices:getChildByName("number")
        if datas then
            number:setString(tostring(datas))
        else
            number:setString("")
        end

        local sourcePanel = self.sene_
        prices:setTouchEnabled(true)
        prices:addTouchEventListener(function(sender, event)
            if event == TOUCH_EVENT_ENDED then
                if self.exchanging then return end
                self.exchanging = true
                local params = {}
                params["userId"] = USER_INFO["uid"]
                params["goodsId"] = v["goodsId"]
                params["interfaceType"] = "J"
                cct.createHttRq({
                    url = HttpAddr .. "/goods/exchange",
                    date = params,
                    type_ = "POST",
                    requestMsg = "正在兑换商品",
                    isshowfailTip = false,
                    onUncertain = function()
                        self.exchanging = false
                    end,
                    onFailure = not PURE_JAVA_HALL and function()
                        self.exchanging = false
                        if not isShow or self.sene_ ~= sourcePanel or tolua.isnull(sourcePanel) then return end
                        require(CommonTips_filePath):showTips({type=3, content="网络异常，兑换请求未完成"})
                    end or nil,
                    callBack = function(res)
                        self.exchanging = false
                        if not isShow or self.sene_ ~= sourcePanel or tolua.isnull(sourcePanel) then
                            return
                        end
                        local ok, data_netData = pcall(json.decode, res and res["netData"])
                        data_netData = (ok and type(data_netData) == "table") and data_netData or {}
                        local returnCode = tostring(data_netData["returnCode"] or "")
                        local errorjf = data_netData["error"]
                        local data_result = data_netData["data"]
                        self:Exchanger(returnCode, errorjf, data_result, tostring(data or "积分商品"))
                    end
                })
            end
        end)
    end
end

--兑换结果
function MarketScene:refreshPoints()
    local panel = self.sene_
    cct.createHttRq({url=HttpAddr .. (PURE_JAVA_HALL and "/wallet/summary" or "/roomCard/queryRoomCardCount"),
        date={userId=USER_INFO.uid}, type_="POST", isshowfailTip = false, onFailure = function() end,
        callBack=function(reply)
            if not isShow or self.sene_ ~= panel or tolua.isnull(panel) then return end
            local ok, body = pcall(json.decode, reply and reply.netData)
            body = ok and type(body) == "table" and body or nil
            local points = body and tonumber(body.returnCode) == 0 and body.data and tonumber(body.data.points)
            if points then panel:getChildByName("market_integral"):getChildByName("market_text"):setString(tostring(points)) end
        end})
end

function MarketScene:Exchanger(returnCode,errorjf,data_result,goodsName)
       
        local market_integral = self.sene_:getChildByName("market_integral")
        local market_text = market_integral:getChildByName("market_text") 
        local ChangerCsb = cc.CSLoader:createNode(changerCsb_filePath)
        if serviceSkin.frame then serviceSkin.frame(ChangerCsb, 1280, 720, function() if not tolua.isnull(ChangerCsb) then ChangerCsb:removeFromParent() end end) end
        SCENENOW["scene"]:addChild(ChangerCsb, 1210)
        local exchanger = ChangerCsb:getChildByName("exchanger") --背景图
        local extext = ChangerCsb:getChildByName("extext") --文本
        local bg_changer = ChangerCsb:getChildByName("bg_changer")
        local success = ChangerCsb:getChildByName("success")
        local code = success:getChildByName("code")
        local okSkin, popupSkin = pcall(require, "hall.PopupSkin")
        local okTheme, theme = pcall(require, "hall.Theme")
        if okSkin and popupSkin and exchanger then
            pcall(function() popupSkin.surface(exchanger, "panel") end)
        end
        if okSkin and popupSkin and okTheme and theme and extext then
            pcall(function() popupSkin.readable(extext, theme.brass) end)
        end
        success:setVisible(false)
       --触摸
        local function touchButtonEvent(sender, event)
       
            --触摸结束
            if event == TOUCH_EVENT_ENDED then
                --背景触摸
                if sender == bg_changer then
                     ChangerCsb:removeSelf()
                end
          end
    end
    bg_changer:addTouchEventListener(touchButtonEvent) 


        if tostring(returnCode or "") == "0" then
            success:setVisible(true)
            local voucherStr = tostring(data_result or "")
            code:setString(voucherStr)
            copyVoucherCode(voucherStr)
            self:refreshPoints()
            local okSup, hallSupport = pcall(require, "hall.HallSupport")
            if okSup and hallSupport and hallSupport.open and okSkin and popupSkin and popupSkin.button and ccui and ccui.Button and ccui.Button.create then
                local supBtn = ccui.Button:create()
                supBtn:setName("btnRedeemSupport")
                pcall(function() supBtn:ignoreContentAdaptWithSize(false) end)
                supBtn:setContentSize(cc.size(196, 46))
                popupSkin.button(supBtn, "accent", "pressed", "disabled", "联系客服核销")
                pcall(function() supBtn:setTitleFontSize(20) end)
                supBtn:setPosition(640, 214)
                supBtn:addTouchEventListener(function(_, ev)
                    if ev == TOUCH_EVENT_ENDED then
                        if not tolua.isnull(ChangerCsb) then ChangerCsb:removeFromParent() end
                        hallSupport.open(SCENENOW["scene"], nil, "submit", {
                            category = "兑换核销",
                            prefillTitle = "积分商城兑换核销 · " .. tostring(goodsName or "积分商品"),
                            prefillDescription = "兑换商品：" .. tostring(goodsName or "积分商品")
                                .. "\n兑换码：" .. voucherStr .. "\n请客服协助核销发放。",
                        })
                    end
                end)
                ChangerCsb:addChild(supBtn, 25)
            end
        else
            extext:setString(errorjf or "兑换失败")
        end

end


 --规则说明
function MarketScene:Exppain ()
	 --加载csb兑换说明

	  local ExppainCsb = cc.CSLoader:createNode(exppainCsb_filePath)
      if serviceSkin.frame then serviceSkin.frame(ExppainCsb, 1280, 720, function() if not tolua.isnull(ExppainCsb) then ExppainCsb:removeFromParent() end end) end
	  SCENENOW["scene"]:addChild(ExppainCsb, 1210)
	--获取兑换说明bg
    local bg_exppain = ExppainCsb:getChildByName("bg_exppain")
    local exppain_bg = ExppainCsb:getChildByName("exppain_bg")
    --获取兑换记录确定按钮
    local buttn_certain = ExppainCsb:getChildByName("buttn_certain")
    --规则说明文本（默认兜底说明，若后台配置了服务与积分说明公告则自动覆盖）
    local text = ExppainCsb:getChildByName("text")
    local okSkin, popupSkin = pcall(require, "hall.PopupSkin")
    local okTheme, theme = pcall(require, "hall.Theme")
    if okSkin and popupSkin and okTheme and theme then
        pcall(function()
            if exppain_bg then
                popupSkin.surface(exppain_bg, "panel")
                if popupSkin.attachHeader then popupSkin.attachHeader(exppain_bg, 56) end
                local hTxt = exppain_bg:getChildByName("Text_6")
                if hTxt and popupSkin.styleTitle then
                    popupSkin.styleTitle(hTxt, 26)
                    hTxt:setPosition(400, 515 - 7 - 28)
                end
            end
            if buttn_certain then
                popupSkin.button(buttn_certain, "accent", "pressed", "disabled", "确 定")
            end
            if text then popupSkin.readable(text, theme.paper) end
        end)
    end
    if text then
        text:setString("1. 参与日常牌局对局可自动累积商城积分；\n2. 选择上架商品消耗对应积分即可兑换，生成唯一兑换码；\n3. 请凭兑换码联系客服核销发放，可在「兑换记录」实时查看待发放 / 已发放进度。")
    end
     --触摸
     local function touchButtonEvent(sender, event)
       
            --触摸结束
            if event == TOUCH_EVENT_ENDED then
                --背景触摸
                if sender == bg_exppain or sender == buttn_certain then
                     ExppainCsb:removeSelf()
                end

          end
    end
     --启动触摸
    bg_exppain:addTouchEventListener(touchButtonEvent)
    buttn_certain:addTouchEventListener(touchButtonEvent)  	
    --基础接口之商品说明
    local params = {}
    params["type"] = "4"
    params["interfaceType"] = "J"
    cct.createHttRq({
        url = HttpAddr .. "/baseData/queryAnnouncements",
        date = params,
        type_ ="POST",
        isshowfailTip = false,
        callBack = function(data)
            if tolua.isnull(ExppainCsb) or tolua.isnull(text) then return end
            local ok, data_netData = pcall(json.decode, data and data["netData"])
            data_netData = ok and type(data_netData) == "table" and data_netData or nil
            if data_netData and tostring(data_netData.returnCode) == "0" and type(data_netData.data) == "table" then
                local lines = {}
                for _, group in ipairs(data_netData.data) do
                    if type(group) == "table" then
                        local items = group[1] and group or {group}
                        for _, item in ipairs(items) do
                            if type(item) == "table" and type(item.content) == "string" and item.content ~= "" then
                                lines[#lines + 1] = item.content
                            end
                        end
                    end
                end
                if #lines > 0 then text:setString(table.concat(lines, "\n")) end
            end
        end
    })



end  

--兑换记录
function MarketScene:intergra(intergras)
    intergras = intergras or {}

    --加载csb兑换记录
	  local IntergralCsb = cc.CSLoader:createNode(IntergralCsb_filepath)
      if serviceSkin.frame then serviceSkin.frame(IntergralCsb, 1280, 720, function() if not tolua.isnull(IntergralCsb) then IntergralCsb:removeFromParent() end end) end
	  SCENENOW["scene"]:addChild(IntergralCsb, 1210)
	--获取兑换记录bg
    local bg_intergra = IntergralCsb:getChildByName("bg_intergra")
    local integral_bg = IntergralCsb:getChildByName("integral_bg")
    local top_integral = IntergralCsb:getChildByName("top_integral")
    top_integral:getChildByName("palyer2"):setString("发放状态")
    --获取兑换记录确定按钮
    local Button_integral = IntergralCsb:getChildByName("Button_integral")
    --获取兑换滚动容器
    local integral_rocm = IntergralCsb:getChildByName("integral_rocm")
    --获取兑换记录条
    local integral_hell = IntergralCsb:getChildByName("integral_hell")
     --没有兑换记录
    local no_intergara = IntergralCsb:getChildByName("no_intergara")
     no_intergara:setVisible(false)
    local okSkin, popupSkin = pcall(require, "hall.PopupSkin")
    local okTheme, theme = pcall(require, "hall.Theme")
    if okSkin and popupSkin and okTheme and theme then
        pcall(function()
            if integral_bg then
                popupSkin.surface(integral_bg, "panel")
                if popupSkin.attachHeader then popupSkin.attachHeader(integral_bg, 56) end
                local hTxt = integral_bg:getChildByName("Text_1")
                if hTxt and popupSkin.styleTitle then
                    popupSkin.styleTitle(hTxt, 26)
                    hTxt:setPosition(400, 515 - 7 - 28)
                end
            end
            if Button_integral then
                popupSkin.button(Button_integral, "accent", "pressed", "disabled", "确 定")
            end
            for _, hdr in ipairs(top_integral:getChildren()) do
                popupSkin.readable(hdr, theme.brass)
            end
        end)
    end

     --触摸                             
     local function touchButtonEvent(sender, event)
       
            --触摸结束
            if event == TOUCH_EVENT_ENDED then
                 --背景触摸 or 确定按钮触摸
                if sender == bg_intergra or sender == Button_integral then  
                    IntergralCsb:removeFromParent()
                end


          end
    end
    --启动触摸
    bg_intergra:addTouchEventListener(touchButtonEvent)
    Button_integral:addTouchEventListener(touchButtonEvent)
    
     
    if #intergras == 0 then
        no_intergara:setVisible(true)
    else

    --滚动清除一次容器
    integral_rocm:removeAllChildren()
    --设置滚动容器大小 就是滚动内部大小
    integral_rocm:setInnerContainerSize(cc.size(integral_rocm:getSize().width, math.max(integral_rocm:getSize().height, integral_hell:getSize().height * #intergras)))
    for i, v in ipairs(intergras) do
        --克隆记录条

        local cell = integral_hell:clone()
        local scoredl1 = cell:getChildByName("scoredl1")
        local scoredl2 = cell:getChildByName("scoredl2")
        local scoredl3 = cell:getChildByName("scoredl3")
    
        if intergras[i] then
            scoredl1:setString(type(v.goodsName) == "string" and v.goodsName or "积分商品")
            local status = ({[0]="待发放", [1]="已发放", [2]="已确认"})[tonumber(v.status)] or "待核实"
            scoredl2:setString(status)
            cell:setTouchEnabled(true)
            cell:addTouchEventListener(function(_, event)
                if event ~= TOUCH_EVENT_ENDED then return end
                local voucherCode = type(v.exchangeCode) == "string" and v.exchangeCode or "未记录"
                local copied = (type(v.exchangeCode) == "string" and v.exchangeCode ~= "") and copyVoucherCode(v.exchangeCode)
                local details = (type(v.goodsName) == "string" and v.goodsName or "积分商品") .. " · " .. status
                    .. "\n玩家：" .. (type(v.nickname) == "string" and v.nickname or "未记录") .. "\n兑换码：" .. voucherCode
                local fulfilled = tonumber(v.fulfilledAt)
                if fulfilled then
                    details = details .. "\n发放时间：" .. os.date("%Y-%m-%d %H:%M", math.floor(fulfilled / 1000))
                end
                if copied then
                    details = details .. "\n（兑换码已复制到剪贴板）"
                end
                require(CommonTips_filePath):showTips({type=1, content=details})
            end)
            local timestamp = tonumber(intergras[i]["time"])
            local time_str = timestamp and os.date("%Y-%m-%d %H:%M:%S",math.floor(timestamp/1000)) or "时间未知"
            scoredl3:setString(time_str)
        end
        
        --设置锚点 coco中最好设置
        cell:setAnchorPoint(cc.p(0.5,0.5))
        --设置记录条位置
        cell:setPosition(integral_rocm:getSize().width / 2, integral_rocm:getInnerContainerSize().height - cell:getSize().height / 2 - cell:getSize().height * (i-1))
        --把记录条放人滚动容器
        integral_rocm:addChild(cell)
    end

      end
        


end



return MarketScene
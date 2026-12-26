-- 订单在发送前落盘。未收到明确回执时，重新进入大厅仍可确认同一笔。
local M={}
local positiveQuote

function M.showActivityIds()
    return positiveQuote and USER_INFO and positiveQuote.uid==USER_INFO.uid and positiveQuote.token==token
end

function M.open(parent,ui)
    if not parent or parent:getChildByName("chipPurchase") then return end
    local size=cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
    local root=ui.box(parent,size.width,size.height,0,0,ui.rail)
    root:setName("chipPurchase"); root:setLocalZOrder(1200); root:setBackGroundColorOpacity(198); root:setTouchEnabled(true)
    root:addTouchEventListener(function(_,event)
        if event==ccui.TouchEventType.ended and not (tolua and tolua.isnull and tolua.isnull(root)) then root:removeFromParent() end
    end)
    local scale=math.min((size.width-36)/960,(size.height-28)/540)
    local panel
    if ccui and ccui.ImageView and ccui.ImageView.create then
        panel=ccui.ImageView:create("hall/res/qiangyun/popup/panel.png")
        panel:ignoreContentAdaptWithSize(false)
        panel:setScale9Enabled(true)
        panel:setCapInsets(cc.rect(24,24,48,48))
        panel:setAnchorPoint(cc.p(0.5,0.5))
        panel:setContentSize(cc.size(960,540))
        panel:setPosition(size.width/2,size.height/2)
        panel:setScale(scale)
        panel:setTouchEnabled(true)
        root:addChild(panel,2)
    else
        panel=ui.box(root,960,540,(size.width-960*scale)/2,(size.height-540*scale)/2,ui.felt)
        panel:setScale(scale)
        panel:setTouchEnabled(true)
    end
    local uid,loginToken=USER_INFO.uid,token
    local store=cc.UserDefault:getInstance()
    local key="chipPurchase."..tostring(uid)
    local saved=store:getStringForKey(key,"")
    local okOrder, decodedOrder = false, nil
    if saved ~= "" then okOrder, decodedOrder = pcall(json.decode, saved) end
    local order = (okOrder and type(decodedOrder) == "table") and decodedOrder or nil
    local redeemKey="chipRedeem."..tostring(uid)
    local savedRedeem=store:getStringForKey(redeemKey,"")
    local okRedeem, decodedRedeem = false, nil
    if savedRedeem ~= "" then okRedeem, decodedRedeem = pcall(json.decode, savedRedeem) end
    local redeemOrder = (okRedeem and type(decodedRedeem) == "table") and decodedRedeem or nil
    local alive,busy=true,false
    local amount,notice=nil,""
    local redeeming,redeemDraft,chipsHeld=(redeemOrder~=nil and not order),"",false
    local viewingRecords,recordsLoading,chipRecords=false,false,{purchases={},redemptions={}}
    local offer,room,draft,quoting,choosing=nil,nil,"",false,false
    local recent={}
    local quoteId, purchaseAttempt, redeemAttempt=0,0,0
    local render
    local function current()
        return alive and uid==USER_INFO.uid and loginToken==token
    end
    -- 按需查询近期筹码购买与筹码兑回流水（仅在玩家点击「购兑记录」时触发请求，不在弹窗开启时自动请求）
    local function loadChipRecords()
        if recordsLoading or not current() then return end
        recordsLoading=true; notice="正在读取购兑流水…"; render()
        cct.createHttRq({url=HttpAddr.."/wallet/chipRecords",date={},type_="POST",isshowfailTip=false,
            onFailure=function()
                if current() then recordsLoading=false; notice="无法读取购兑记录，请稍后重试"; render() end
            end,
            callBack=function(reply)
                if not current() then return end
                recordsLoading=false
                local ok,res=pcall(json.decode,reply and reply.netData)
                if ok and type(res)=="table" and tostring(res.returnCode)=="0" and type(res.data)=="table" then
                    chipRecords={
                        purchases=type(res.data.purchases)=="table" and res.data.purchases or {},
                        redemptions=type(res.data.redemptions)=="table" and res.data.redemptions or {},
                    }
                    notice=""; render()
                else
                    notice=(ok and type(res)=="table" and res.error) or "购兑记录读取失败"; render()
                end
            end})
    end
    -- 进入兑回面板时同步钱包金币、筹码与外围/坐庄占用状态
    local function refreshSummary()
        if not PURE_JAVA_HALL or not current() then return end
        cct.createHttRq({url=HttpAddr.."/wallet/summary",date={},type_="POST",isshowfailTip=false,
            onFailure=function() end,
            callBack=function(reply)
                if not current() then return end
                local ok,res=pcall(json.decode,reply and reply.netData)
                if ok and type(res)=="table" and tostring(res.returnCode)=="0" and type(res.data)=="table" then
                    local d=res.data
                    chipsHeld=(d.chipsHeld==true)
                    if USER_INFO then
                        if tonumber(d.gold) then USER_INFO.gold=tonumber(d.gold) end
                        if tonumber(d.chips) then USER_INFO.chips=tonumber(d.chips) end
                        if tonumber(d.cardCount) then USER_INFO.cardCount=tonumber(d.cardCount) end
                    end
                    render()
                end
            end})
    end
    -- 幂等兑回筹码：先落盘 requestId，支持指定部分筹码或 0（全部兑回）
    local function submitRedeem(targetChips)
        if busy or not current() then return end
        if not redeemOrder then
            local rSeq=store:getIntegerForKey(redeemKey..".seq",0)+1
            store:setIntegerForKey(redeemKey..".seq",rSeq)
            local entropy={tostring(token),tostring(os.time()),tostring(os.clock()),tostring(math.random()),tostring(rSeq)}
            redeemOrder={chips=targetChips or 0,requestId=crypto.md5(table.concat(entropy,":"),false)}
            store:setStringForKey(redeemKey,json.encode(redeemOrder)); store:flush()
        end
        redeemAttempt=redeemAttempt+1
        local attempt,pending=redeemAttempt,redeemOrder
        local function isPending() return current() and attempt==redeemAttempt and pending==redeemOrder end
        busy=true; notice="正在将筹码按 1:1 兑回钱包金币…"; render()
        cct.createHttRq({url=HttpAddr.."/wallet/redeemChips",
            date={chips=redeemOrder.chips,requestId=redeemOrder.requestId},
            type_="POST",encodeForm=true,isshowfailTip=false,
            onFailure=function()
                if isPending() then busy=false; notice="尚未收到兑回回执，请点击确认原兑回单重试"; render() end
            end,
            callBack=function(reply)
                if not isPending() then return end
                busy=false
                local ok,res=pcall(json.decode,reply and reply.netData)
                res=ok and type(res)=="table" and res or {}
                if tostring(res.returnCode)=="0" and type(res.data)=="table" then
                    local d=res.data
                    local redeemed=tonumber(d.redeemedChips) or tonumber(redeemOrder.chips) or 0
                    chipsHeld=false
                    if USER_INFO then
                        if tonumber(d.chipsAfter) then USER_INFO.chips=tonumber(d.chipsAfter) end
                        if tonumber(d.goldAfter) then USER_INFO.gold=tonumber(d.goldAfter) end
                    end
                    if PURE_JAVA_HALL and GameScene_filePath and SCENENOW and SCENENOW["scene"] then
                        pcall(function() require(GameScene_filePath):queryRoomCardCount() end)
                    end
                    notice=redeemed>0 and string.format("已将 %d 筹码按 1:1 兑回钱包金币",redeemed) or "当前没有可兑回的可用筹码"
                    store:setStringForKey(redeemKey,""); store:flush()
                    redeemOrder,redeemDraft=nil,""; render()
                elseif tostring(res.returnCode)=="1" and res.error then
                    notice=res.error
                    store:setStringForKey(redeemKey,""); store:flush()
                    redeemOrder=nil; render()
                else
                    notice="尚未取得本笔兑回回执，可点击确认原兑回单继续确认"; render()
                end
            end})
    end
    local function quote(activity)
        quoteId=quoteId+1
        local id=quoteId
        local data={chips=amount,rebateActivityId=activity}
        quoting=activity~=nil
        local function valid() return current() and quoteId==id and not order end
        local function failed(message)
            if not valid() then return end
            quoting=false
            if activity then notice=message or "暂时无法核对房主收益，请重试"; render() end
        end
        cct.createHttRq({url=HttpAddr.."/wallet/chipRebateQuote",date=data,type_="POST",isshowfailTip=false,
            onFailure=function() failed() end,callBack=function(reply)
                if not valid() then return end
                local ok,body=pcall(json.decode,reply and reply.netData)
                if not ok or type(body)~="table" or tonumber(body.returnCode)~=0 or type(body.data)~="table" then
                    failed(ok and type(body)=="table" and body.error)
                    return
                end
                local info=body.data
                quoting=false
                local rate,fee=tonumber(info.ratePercent),tonumber(info.feeGold)
                local rebate=tonumber(info.rebateGold)
                if info.enabled~=true or rate==0 then
                    positiveQuote=nil
                    offer,room,choosing=nil,nil,false
                    if activity then notice="房主收益已关闭，请重新核对普通兑换" end
                elseif rate and fee then
                    positiveQuote={uid=uid,token=loginToken}
                    -- 基础报价的 rebateGold 固定为零。按整金币取整后有收益才提供活动选择。
                    if math.floor(fee*rate/100)<1 or (activity and rebate and rebate<1) then
                        offer,room,choosing=nil,nil,false
                        if activity then notice="本笔房主收益为 0 金币，请重新核对普通兑换" end
                        render()
                        return
                    end
                    offer=info
                    if not activity then recent=type(info.recentRooms)=="table" and info.recentRooms or {} end
                    if activity then
                        if tonumber(info.rebateActivityId)~=tonumber(activity) or not tonumber(info.rebateOwnerId) or not rebate then
                            failed("房主收益回执不完整，请重试")
                            return
                        end
                        room={rebateActivityId=activity,rebateOwnerId=info.rebateOwnerId,expectedRebateGold=info.rebateGold,
                            ownerName=info.ownerName,ratePercent=info.ratePercent,feeGold=info.feeGold}
                        choosing=false
                        notice=""
                    end
                end
                render()
            end})
    end
    local function confirm()
        if busy or not current() or (not order and (not amount or choosing)) then return end
        quoteId=quoteId+1
        if not order then
            local seq=store:getIntegerForKey(key..".seq",0)+1
            store:setIntegerForKey(key..".seq",seq)
            local entropy={tostring(token),tostring(os.time()),tostring(os.clock()),tostring(math.random()),tostring(seq)}
            order={chips=amount,requestId=crypto.md5(table.concat(entropy,":"),false)}
            if room then for k,v in pairs(room) do order[k]=v end end
            store:setStringForKey(key,json.encode(order)); store:flush()
        end
        purchaseAttempt=purchaseAttempt+1
        local attempt,pending=purchaseAttempt,order
        local function isPending() return current() and attempt==purchaseAttempt and pending==order end
        local form={chips=order.chips,requestId=order.requestId,rebateActivityId=order.rebateActivityId,
            rebateOwnerId=order.rebateOwnerId,expectedRebateGold=order.expectedRebateGold}
        busy=true; notice="正在确认订单…"; render()
        cct.createHttRq({url=HttpAddr.."/wallet/purchaseChips",date=form,type_="POST",encodeForm=true,isshowfailTip=false,
            onFailure=function()
                if isPending() then busy=false; notice="尚未收到回执，请确认原订单"; render() end
            end,
            callBack=function(reply)
                if not isPending() then return end
                busy=false
                local ok,res=pcall(json.decode,reply and reply.netData)
                res=ok and type(res)=="table" and res or {}
                local receipt=res.data
                if tostring(res.returnCode)=="0" and type(receipt)=="table" and receipt.requestId==order.requestId
                    and tonumber(receipt.chips)==tonumber(order.chips) and (not order.rebateActivityId
                    or (tonumber(receipt.rebateActivityId)==tonumber(order.rebateActivityId)
                    and tonumber(receipt.rebateOwnerId)==tonumber(order.rebateOwnerId)
                    and tonumber(receipt.rebateGold)==tonumber(order.expectedRebateGold))) then
                    if USER_INFO then
                        if tonumber(receipt.chipsAfter) then USER_INFO.chips=tonumber(receipt.chipsAfter) end
                        if tonumber(receipt.goldAfter) then USER_INFO.gold=tonumber(receipt.goldAfter) end
                    end
                    if PURE_JAVA_HALL and GameScene_filePath and SCENENOW and SCENENOW["scene"] then
                        pcall(function() require(GameScene_filePath):queryRoomCardCount() end)
                    end
                    notice=string.format("本笔已兑换 %.0f 筹码",receipt.chips)
                    if order.rebateActivityId then notice=notice.."，房主收益 "..receipt.rebateGold.." 金币" end
                elseif tostring(res.returnCode)=="1" and res.error then
                    notice=res.error
                else
                    notice="尚未取得本笔回执，重新登录后可继续确认"; render(); return
                end
                store:setStringForKey(key,""); store:flush()
                order,amount,room,offer,draft=nil,nil,nil,nil,""; render()
            end})
    end
    local function numberField(hint,value,y)
        local surround=ui.box(panel,317,50,321,y-25,ui.theme.line)
        ui.box(surround,315,48,1,1,ui.theme.field)
        local field=ccui.EditBox:create(cc.size(295,48),ccui.Scale9Sprite:create())
        field:setInputMode(cc.EDITBOX_INPUT_MODE_NUMERIC); field:setMaxLength(10)
        field:setFontColor(ui.theme.ink); field:setPlaceholderFontColor(ui.theme.muted)
        field:setPlaceHolder(hint); field:setFontSize(24); field:setPosition(480,y); panel:addChild(field)
        if value~="" then field:setText(value) end
        return field
    end
    render=function()
        panel:removeAllChildren()
        local skin=require("hall.PopupSkin")
        if ccui and ccui.ImageView and ccui.ImageView.create and skin.attachHeader then
            skin.attachHeader(panel, 64)
            local titleLbl=ui.label(panel,"兑换筹码",480,540-5-32,30,ui.gold)
            if titleLbl.setFontName then titleLbl:setFontName(ui.theme.titleFont) end
            local well=ccui.ImageView:create("hall/res/qiangyun/popup/inset.png")
            well:ignoreContentAdaptWithSize(false); well:setScale9Enabled(true)
            well:setCapInsets(cc.rect(24,24,48,48)); well:setAnchorPoint(cc.p(0.5,0))
            well:setContentSize(cc.size(900,378)); well:setPosition(480,84); well:setTouchEnabled(false)
            panel:addChild(well,-1)
        else
            ui.stageHeader(panel,"兑换筹码")
        end
        if ccui and ccui.Button and ccui.Button.create and skin.closeButton then
            local closeBtn=ccui.Button:create()
            skin.closeButton(closeBtn,44)
            closeBtn:setPosition(960-38,540-5-32)
            closeBtn:addClickEventListener(function() root:removeFromParent() end)
            panel:addChild(closeBtn,30)
        else
            ui.button(panel,"返回大厅",120,42,870,508,function() root:removeFromParent() end)
        end
        if not order and not redeemOrder and not busy then
            ui.button(panel,viewingRecords and "返回购码" or "购兑记录",116,36,88,503,function()
                if busy then return end
                viewingRecords=not viewingRecords
                notice=""
                render()
                if viewingRecords then loadChipRecords() end
            end)
        end
        local curGold=math.floor(tonumber(USER_INFO and USER_INFO.gold) or 0)
        local curChips=math.floor(tonumber(USER_INFO and USER_INFO.chips) or 0)
        ui.label(panel,string.format("钱包可用金币：%d（原钻石）    ·    当前百人筹码：%d（折合 %.2f 分）",curGold,curChips,curChips/100),480,438,16,ui.gold)
        ui.box(panel,844,1,58,416,ui.theme.darkEdge):setTouchEnabled(false)
        if viewingRecords then
            ui.label(panel,"近期筹码购买流水（前 5 笔）",255,392,18,ui.gold)
            ui.label(panel,"近期筹码兑回流水（前 5 笔）",705,392,18,ui.gold)
            ui.box(panel,1,270,480,126,ui.theme.darkEdge):setTouchEnabled(false)
            local pList=chipRecords.purchases or {}
            local rList=chipRecords.redemptions or {}
            if #pList==0 and not recordsLoading then
                ui.label(panel,"暂无购买筹码记录",255,264,16,ui.theme.lightMuted)
            end
            for i=1,math.min(5,#pList) do
                local it=pList[i]
                local okFlag=(tonumber(it.accepted) or 0)==1
                local tm=tostring(it.rebate_time or it.rebateTime or ""):sub(6,16)
                local line=string.format("%s  +%d筹码  费%d金%s",tm~="" and tm or ("#"..i),
                    tonumber(it.wanted) or 0,tonumber(it.fee_gold or it.feeGold) or 0,okFlag and "" or " (拒)")
                ui.label(panel,line,255,356-(i-1)*46,15)
            end
            if #rList==0 and not recordsLoading then
                ui.label(panel,"暂无筹码兑回记录",705,264,16,ui.theme.lightMuted)
            end
            for i=1,math.min(5,#rList) do
                local it=rList[i]
                local okFlag=(tonumber(it.accepted) or 0)==1
                local tm=tostring(it.created_at or it.createdAt or ""):sub(6,16)
                local line=string.format("%s  兑%d筹码 → +%d金%s",tm~="" and tm or ("#"..i),
                    tonumber(it.redeemed_chips or it.redeemedChips) or 0,
                    tonumber(it.gold_credited or it.goldCredited) or 0,okFlag and "" or " (拒)")
                ui.label(panel,line,705,356-(i-1)*46,15)
            end
            ui.button(panel,"刷新记录",146,42,390,104,loadChipRecords,"primary")
            ui.button(panel,"返回购码",146,42,570,104,function() viewingRecords=false; notice=""; render() end)
        elseif choosing then
            ui.label(panel,"选择最近的 302 活动，或输入你与房主共同结算过的活动号",480,384,22)
            for i=1,math.min(#recent,3) do
                local activity=tonumber(recent[i].rebateActivityId)
                if activity then
                    ui.button(panel,"活动 "..activity,238,42,215+(i-1)*265,318,function()
                        if quoting then return end
                        draft=tostring(activity); notice=""; quote(activity); render()
                    end)
                end
            end
            if #recent==0 then ui.label(panel,"可在大厅战绩中查看活动号",480,312,19) end
            local field=numberField("302 活动号",draft,243)
            ui.button(panel,quoting and "正在核对" or "核对房主",160,48,370,155,function()
                if quoting then return end
                draft=field:getText()
                if not draft:match("^%d+$") or tonumber(draft)<1 or tonumber(draft)>2147483647 then
                    notice="请输入有效的活动号"; render(); return
                end
                notice=""; quote(tonumber(draft)); render()
            end,"primary")
            ui.button(panel,"普通兑换",160,48,590,155,function()
                quoteId=quoteId+1; room,choosing,quoting,notice=nil,false,false,""; render()
            end)
        elseif order or amount then
            local chips=order and order.chips or amount
            local selection=order or room
            ui.label(panel,string.format("扣除钱包金币 %.0f，兑换 %.0f 筹码",math.floor((chips*1200+999)/1000),chips),480,380,24)
            ui.label(panel,string.format("百人场计分 %.2f 分（100 筹码 = 1.00 分）",chips/100),480,342,18,ui.theme.lightMuted)
            if selection and selection.rebateActivityId then
                ui.label(panel,"302 活动 "..selection.rebateActivityId.."    房主 "..(selection.ownerName or "").."（"..selection.rebateOwnerId.."）",480,293,21,ui.gold)
                ui.label(panel,string.format("手续费 %.0f 金币的 %d%% 计给房主，本笔收益 %.0f 金币",
                    selection.feeGold,selection.ratePercent,selection.expectedRebateGold),480,255,19)
            elseif offer and not order then
                ui.label(panel,string.format("可指定 302 房主获得手续费 %.0f 金币的 %d%%",offer.feeGold,offer.ratePercent),480,282,19)
            end
            ui.button(panel,order and "确认原订单" or "确认兑换",175,50,480,180,confirm,"primary")
            if not order then
                ui.button(panel,"修改数量",142,40,offer and 330 or 480,110,function()
                    quoteId=quoteId+1; amount,room,offer,notice=nil,nil,nil,""; render()
                end)
                if offer then
                    ui.button(panel,room and "更换活动" or "指定房主",160,40,590,110,function()
                        choosing=true; notice=""; render()
                    end)
                end
            end
        elseif redeeming then
            ui.label(panel,"将闲置百人筹码按 1 : 1 免手续费兑回钱包金币",480,384,22)
            if chipsHeld then
                ui.label(panel,"当前有筹码在牛牛外围或百人场坐庄占用中，结清/下庄后方可兑回",480,348,16,ui.theme.accent or ui.gold)
            else
                ui.label(panel,"比例：1 筹码 = 1 金币  ·  支持输入指定数量部分兑回或一键全部兑回",480,348,15,ui.theme.lightMuted)
            end
            if redeemOrder then
                local desc=tonumber(redeemOrder.chips)==0 and "全部可用筹码" or (tostring(redeemOrder.chips).." 筹码")
                ui.label(panel,"待确认兑回单："..desc,480,282,22,ui.gold)
                ui.button(panel,"确认原兑回单",196,50,390,176,function() submitRedeem(redeemOrder.chips) end,"primary")
                ui.button(panel,"返回购码",152,46,590,176,function()
                    if busy then return end
                    redeeming=false; notice=""; render()
                end)
            else
                local rField=numberField("兑回筹码数",redeemDraft,286)
                for idx,preset in ipairs({1000,5000}) do
                    ui.button(panel,"+"..tostring(preset),112,34,350+(idx-1)*130,228,function()
                        local cur=tonumber(rField:getText()) or 0
                        local cap=curChips>0 and curChips or 2147483647
                        rField:setText(tostring(math.min(cap,cur+preset)))
                    end)
                end
                ui.button(panel,"填入全部",112,34,610,228,function()
                    if curChips>0 then rField:setText(tostring(curChips)) end
                end)
                ui.button(panel,"确认兑回",164,48,298,152,function()
                    if busy then return end
                    local value=rField:getText()
                    redeemDraft=value
                    local n=tonumber(value)
                    if not n or not value:match("^%d+$") or n<1 or n>2147483647 then
                        notice="请输入有效的兑回筹码正整数"; render(); return
                    end
                    if curChips>0 and n>curChips then
                        notice="输入数量超过当前可用筹码（"..tostring(curChips).."）"; render(); return
                    end
                    submitRedeem(n)
                end,"primary")
                ui.button(panel,"全部兑回",164,48,480,152,function()
                    if busy then return end
                    if curChips<=0 and not PURE_JAVA_HALL then
                        notice="当前没有可兑回的筹码"; render(); return
                    end
                    submitRedeem(0)
                end)
                ui.button(panel,"返回购码",148,48,654,152,function()
                    if busy then return end
                    redeeming=false; notice=""; render()
                end)
            end
        else
            ui.label(panel,"输入筹码数量，下一步核对扣款金额",480,382,22)
            ui.label(panel,"比例：1,200 金币 = 1,000 筹码  ·  专用于百人龙虎 / 百人神兽 / 百家乐下注与上庄",480,346,15,ui.theme.lightMuted)
            local field=numberField("筹码数量","",284)
            for idx,preset in ipairs({1000,5000,10000}) do
                ui.button(panel,"+"..tostring(preset),116,34,344+(idx-1)*136,226,function()
                    local cur=tonumber(field:getText()) or 0
                    local nextVal=math.min(2147483647,cur+preset)
                    field:setText(tostring(nextVal))
                end)
            end
            local showRedeemEntry=(curChips>0 or redeemOrder~=nil or PURE_JAVA_HALL==true)
            ui.button(panel,"核对金额",165,50,showRedeemEntry and 380 or 480,152,function()
                local value=field:getText()
                local n=tonumber(value)
                if not n or not value:match("^%d+$") or n<1 or n>2147483647 then
                    notice="请输入有效的正整数"; render(); return
                end
                amount=n; notice=""; render(); quote(nil)
            end,"primary")
            if showRedeemEntry then
                ui.button(panel,"筹码兑回金币",185,50,580,152,function()
                    if busy or not current() then return end
                    redeeming=true; notice=""; render(); refreshSummary()
                end)
            end
        end
        ui.label(panel,notice,480,54,19,ui.gold)
    end
    root:registerScriptHandler(function(event) if event=="exit" then alive=false end end)
    render()
end
return M

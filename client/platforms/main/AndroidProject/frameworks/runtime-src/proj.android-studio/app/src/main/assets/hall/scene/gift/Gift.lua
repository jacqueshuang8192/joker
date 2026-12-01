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
    --受赠人 ID（gift_p 对应 txt_title_p「受赠人ID」）
    local recipientInput = box_content:getChildByName("gift_p")
    recipientInput:setTextHorizontalAlignment(cc.TEXT_ALIGNMENT_CENTER)
    recipientInput:setPlaceHolder("请输入受赠人 ID")
    --赠送房卡数（gift_k 对应 txt_title_k「房卡数」）
    local amountInput = box_content:getChildByName("gift_k")
    amountInput:setTextHorizontalAlignment(cc.TEXT_ALIGNMENT_CENTER)
    amountInput:setPlaceHolder("请输入赠送数量")

    local txt_title = GiftSceneCsb:getChildByName("txt_title")

    local txt_title_k = box_content:getChildByName("txt_title_k")

    dump(typ, "showGiftScene")
    if typ == 1 then
        txt_title:setString("赠送房卡")
        txt_title_k:setString("房卡数")
    end

    local giftName = typ == 1 and "房卡"  or "钻石" 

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

        --赠送房卡接口
        local params = {}
        local _url

        if typ == 1 then 
            params["userId"] = USER_INFO["uid"]
            params["toUserId"] = recipient
            params["roomCard"] = amount
            _url = HttpAddr .. "/fortune/giftRoomCard"

        else
            params["playerId1"] = USER_INFO["uid"]
            params["playerId2"] = recipient
            params["count"] = amount
            params["sign"] = crypto.md5(USER_INFO["uid"] .. "&"..recipient.."*"..amount.."-yigelajidemima", false)
            dump(params["sign"],"xadadwdcaw") 
            _url = HttpAddr .. "/playerXXX"

        end  

        sending = true
        cct.createHttRq({
            url= _url,
            date= params,
            type_="POST",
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
local serviceSkin = require("hall.ServiceSkin")

local Gift = class("Gift")
local isShow = false
local reuslt1 = 0
local GiftSceneCsb

function Gift:showGiftScene(typ)	 
	isShow = true
   
	GiftSceneCsb = cc.CSLoader:createNode(GiftCsb_filePath):setScale(1280/1920)
    serviceSkin.apply(GiftSceneCsb,"gift")
    GiftSceneCsb:setPosition(cc.p(0,0))   --SCREEN_HEIGHT - 650)
    SCENENOW["scene"]:addChild(GiftSceneCsb,999)

    local btn_close = GiftSceneCsb:getChildByName("btn_close")  
    --按钮
    local btn_sure = GiftSceneCsb:getChildByName("btn_sure") 

    local box_content = GiftSceneCsb:getChildByName("box_content")
    --赠送人id
    local amountInput = box_content:getChildByName("gift_p")
    amountInput:setTextHorizontalAlignment(cc.TEXT_ALIGNMENT_CENTER)
    --赠送房卡数
    local recipientInput = box_content:getChildByName("gift_k")
    recipientInput:setTextHorizontalAlignment(cc.TEXT_ALIGNMENT_CENTER)

    local txt_title = GiftSceneCsb:getChildByName("txt_title")

    local txt_title_k = box_content:getChildByName("txt_title_k")

    dump(typ, "showGiftScene")
    if typ == 1 then
        txt_title:setString("赠送房卡")
        txt_title_k:setString("房卡数")
    end

    local giftName = typ == 1 and "房卡"  or "钻石" 

    local function explain()

        local amount = tonumber(amountInput:getString())
        local recipient = tonumber(recipientInput:getString())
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

        cct.createHttRq({
            url= _url,
            date= params,
            type_="POST",
            callBack = function(data)
               
                local data_netData = json.decode(data["netData"])

                if  not isShow then
                    return
                end

                if data_netData and tonumber(data_netData.returnCode) == 0 then
                    local msg = {type="roomCard",handle="refresh"}
                    require(HallServer_filePath):SendHallMsg(recipient, json.encode(msg))
                    require("hall.gameScene"):queryRoomCardCount()
                    require(CommonTips_filePath):showTips({type=3,content="赠送成功"})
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
                self:removeScene()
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
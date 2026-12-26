local serviceSkin = require("hall.ServiceSkin")
--
-- Author: zhang hongpeng
-- Date: 2017-05-06 15:28:11
--
local Recommend = class("Recommend")

local playlistcacheState = 0

local fangka_count_lb

function Recommend:showView()
    self:removeScene()
    playlistcacheState = 0
    dump("加载成功")
  	local s
  	local path = RecommendCsb_filePath
    if device.platform == "ios" then
        if isiOSVerify then
            s = cc.CSLoader:createNode(path)
        else
            s = cc.CSLoader:createNode(cc.FileUtils:getInstance():isFileExist(cc.FileUtils:getInstance():getWritablePath() .. path) and cc.FileUtils:getInstance():getWritablePath() .. path or path)
        end
    else
        s = cc.CSLoader:createNode(path)
    end
    
    serviceSkin.apply(s,"recommendation")
    local function closeRecommend()
        playlistcacheState = 0
        if not tolua.isnull(s) then s:removeFromParent() end
    end
    if serviceSkin.frame then serviceSkin.frame(s, 1280, 720, closeRecommend) end
    s:setName("Recommend")
    SCENENOW["scene"]:addChild(s, 1200)
    local backdrop = s:getChildByName("Panel_1")
    if backdrop then
        backdrop:setTouchEnabled(true)
        backdrop:addTouchEventListener(function(_, event)
            if event == TOUCH_EVENT_ENDED then closeRecommend() end
        end)
    end
    local floor = s:getChildByName("floor")
    local panelBg = floor:getChildByName("Image_1")
    if panelBg then panelBg:setTouchEnabled(true) end
    local close_bt = floor:getChildByName("close_bt")
    close_bt:addTouchEventListener(
        function(sender,event)

            --触摸结束
            if event == TOUCH_EVENT_ENDED then
                closeRecommend()
            end
        end
    )
    

---------------------------------------------控件注册--------------------------------------
          fangka_count_lb = floor:getChildByName("fangka_count_lb")

    local MyRecommender_bt =  floor:getChildByName("MyRecommender_bt") --一级按钮
          local binding = floor:getChildByName("binding")    --一级容器
                local has_not_binding = binding:getChildByName("has_not_binding")    --二级容器
                      local binding_bt = has_not_binding:getChildByName("binding_bt")
                      local binding_input = has_not_binding:getChildByName("binding_input")
              
                local bindingsuccess = binding:getChildByName("bindingsuccess")                    --二级容器
                      local nickname = bindingsuccess:getChildByName("nickname")
                      local uid = bindingsuccess:getChildByName("uid")
                      local head = bindingsuccess:getChildByName("head")
                      local Receive_card_bt = bindingsuccess:getChildByName("Receive_card_bt")
                            Receive_card_bt:setVisible(false)

-----------------------------------------------------------------------------------------------------
    local Recommended_byme_bt = floor:getChildByName("Recommended_byme_bt")  --一级按钮
    -- 修正旧 CSB 两页签 (x=380/560, w=188) 重叠 8px 的问题
    MyRecommender_bt:setContentSize(cc.size(176, 52))
    MyRecommender_bt:setPosition(368, 442)
    Recommended_byme_bt:setContentSize(cc.size(176, 52))
    Recommended_byme_bt:setPosition(560, 442)

    -- 顶部展示玩家自身推广 ID 与一键复制按钮，方便直接告知好友填写绑定
    if ccui and ccui.Text and ccui.Text.create and ccui.Button and ccui.Button.create then
        local theme = require("hall.Theme")
        local popupSkin = require("hall.PopupSkin")
        local myUidStr = tostring((USER_INFO and USER_INFO["uid"]) or "")
        local promoLbl = ccui.Text:create("我的推广ID：" .. myUidStr, theme.font, 18)
        promoLbl:setName("myPromoIdLabel")
        promoLbl:setColor(theme.brass)
        promoLbl:setPosition(760, 442)
        floor:addChild(promoLbl, 10)

        local copyBtn = ccui.Button:create()
        copyBtn:setName("btnCopyPromoId")
        copyBtn:setContentSize(cc.size(116, 36))
        popupSkin.button(copyBtn, "button", "selected", "disabled", "复制推广ID")
        copyBtn:setTitleFontSize(16)
        copyBtn:setPosition(908, 442)
        copyBtn:addClickEventListener(function()
            local idStr = tostring((USER_INFO and USER_INFO["uid"]) or "")
            if idStr == "" then return end
            local copied = false
            local okSup, supApi = pcall(require, "hall.support.SupportApi")
            if okSup and supApi and supApi.copyToClipboard then
                copied = supApi.copyToClipboard("我的推广ID", "推广ID已复制：" .. idStr, idStr)
            end
            if not copied and GameSetting_filePath then
                pcall(function() require(GameSetting_filePath):copyToClipboard(idStr); copied = true end)
            end
            if CommonTips_filePath then
                local okTip, tips = pcall(require, CommonTips_filePath)
                if okTip and tips and tips.showTips then
                    tips:showTips({
                        type = 3,
                        title = "提示",
                        content = copied and ("推广ID已复制：" .. idStr) or ("我的推广ID：" .. idStr),
                    })
                end
            end
        end)
        floor:addChild(copyBtn, 10)
    end

    local binding_to_me =  floor:getChildByName("binding_to_me")  --一级容器

          local playerlist_sv = binding_to_me:getChildByName("playerlist_sv")   --二级滚动容器
          local player  = binding_to_me:getChildByName("player")  

          local txt_has_list =  binding_to_me:getChildByName("txt_has_list")

          local wx_bt = binding_to_me:getChildByName("wx_bt")     --二级按钮     
          local pyq_bt= binding_to_me:getChildByName("pyq_bt")    --二级按钮

-----------------------------------------事件添加--------------------------------------------
        local function btn_state(from)
                if from == "MyRecommender_bt" then 
                    serviceSkin.recommendTab(MyRecommender_bt, true, "我的推荐人")
                    serviceSkin.recommendTab(Recommended_byme_bt, false, "我推荐的")
                    binding:setVisible(true)
                    binding_to_me:setVisible(false)
                elseif from == "Recommended_byme_bt" then 
                    serviceSkin.recommendTab(Recommended_byme_bt, true, "我推荐的")
                    serviceSkin.recommendTab(MyRecommender_bt, false, "我的推荐人")
                    binding:setVisible(false)
                    binding_to_me:setVisible(true)
                end
             end
        btn_state("MyRecommender_bt")
            


        local function getUserInfo()

            local table = {}
            table['userId'] = tonumber(USER_INFO["uid"])

            cct.createHttRq({
            url = HttpAddr .. (PURE_JAVA_HALL and "/wallet/summary" or "/playerUser/getUserInfo4GameServer"),
            date = table,
            type_= "POST",
            isshowfailTip = false,
            onFailure = function() end,
            callBack = function(data)
            local ok, netData = pcall(json.decode, data and data["netData"])
            netData = ok and type(netData) == "table" and netData or nil
            dump(netData,"----------用户数据----------")
            if netData and tostring(netData.returnCode) == "0" and type(netData.data) == "table" then
                local data = netData.data  
                 
                local receive_room_card = data.yaoqingRoomcards or 0

                
                if tolua.isnull(fangka_count_lb) then
                    return
                end

                fangka_count_lb:setString(receive_room_card)
                 
                 if  data.promoterId then
                   local  promoterId = data.promoterId
                   local  promoterName = data.promoterName
                   local  smallIcon = data.smallIcon

                   nickname:setString(promoterName)
                   uid:setString(promoterId)
                   require("hall.view.headView.headView"):addView(head, -40, 30, 80, 80, smallIcon)

                   has_not_binding:setVisible(false)
                   bindingsuccess:setVisible(true)

                 else

                   has_not_binding:setVisible(true)
                   bindingsuccess:setVisible(false)

                 end
            end


            end
            })

        end
        
        getUserInfo()

        MyRecommender_bt:addTouchEventListener(function(sender,event) 

                if  event == TOUCH_EVENT_ENDED then
                    btn_state("MyRecommender_bt")
                    getUserInfo()
                end

          end)
                 

                local bindingBusy = false
                binding_bt:addTouchEventListener(function(sender,event) 

                if  event == TOUCH_EVENT_ENDED then
                    if bindingBusy then return end
                    --绑定接口
                    local table={}
                          table["userId"] = USER_INFO["uid"]
                          table["promoterId"] = (binding_input:getString() or ""):match("^%s*(.-)%s*$")

                          if table["promoterId"] == "" then
                             require(CommonTips_filePath):showTips({type=3,title="提示",content="请输入推荐者ID！"})
                             return
                          end

                        bindingBusy = true
                        cct.createHttRq({
                        url = HttpAddr .. "/userBindingPromoter",
                        date = table,
                        type_= "POST",
                        requestMsg = "正在绑定推荐人",
                        isshowfailTip = false,
                        onFailure = function()
                            bindingBusy = false
                            if not tolua.isnull(s) then
                                require(CommonTips_filePath):showTips({type=3,title="提示",content="网络异常，请稍后重试"})
                            end
                        end,
                        callBack = function(data)
                        bindingBusy = false
                        local ok, netData = pcall(json.decode, data and data["netData"])
                        netData = ok and type(netData) == "table" and netData or {}
                        dump(netData,"----绑定返回------")
                            if tostring(netData.returnCode) == "0" then
                                require(CommonTips_filePath):showTips({type=3,title="提示",content="恭喜您绑定成功！您已成功获得房卡"})
                                require(GameScene_filePath):queryRoomCardCount()
                                if tolua.isnull(s) then return end
                                has_not_binding:setVisible(false)
                                bindingsuccess:setVisible(true)
                                getUserInfo()
                            else
                                require(CommonTips_filePath):showTips({type=3,title="提示",content=(netData and netData.error) or "绑定失败！"})
                            end

                        end
                        })

                end

                end)   --) end addTouchEventListener
------------------------------------------------------------------------------------------
          Recommended_byme_bt:addTouchEventListener(function(sender,event) 

            if  event == TOUCH_EVENT_ENDED then
                btn_state("Recommended_byme_bt")

                if playlistcacheState ==0 then

                txt_has_list:setVisible(true)
                txt_has_list:setString("正在加载推荐列表…")

                local table={}
                      table["userId"] = USER_INFO["uid"]
                   
                    --我推荐的玩家列表接口
                    cct.createHttRq({
                    url = HttpAddr .. "/queryPromoterList",
                    date = table,
                    type_= "POST",
                    isshowfailTip = false,
                    onFailure = function()
                        if not tolua.isnull(txt_has_list) then
                            txt_has_list:setString("推荐列表加载失败，请重试")
                            txt_has_list:setVisible(true)
                        end
                    end,
                    callBack = function(data)
                    dump(data,"----我推荐的玩家列表返回------")
                    local ok, netData = pcall(json.decode, data and data["netData"])
                    netData = ok and type(netData) == "table" and netData or nil
                        if netData and tostring(netData.returnCode) == "0" then
                            
                            local data = netData.data
            
                            if tolua.isnull(playerlist_sv) or (not data) or next(data)==nil then
                                if not tolua.isnull(txt_has_list) then
                                    txt_has_list:setString("暂未邀请好友，快去分享邀请吧")
                                    txt_has_list:setVisible(true)
                                end
                                return
                            end

                            txt_has_list:setVisible(false)

                            if #data>3 then
                               playerlist_sv:setInnerContainerSize(cc.size(702,math.max(270, (#data)*(player:getSize().height+5)+60)))
                            end

                            for i,v in ipairs(data) do
                            local  player = player:clone()

                            if tolua.isnull(player) then 
                                return 
                            end
                                   
                                   playlistcacheState = 1
                                   playerlist_sv:addChild(player)
                                   player:setPositionY(-i*(player:getSize().height+5)+playerlist_sv:getInnerContainerSize().height+50)
                                   self:showBinding_to_me_list(v,player,getUserInfo)
                            end

                        elseif not tolua.isnull(txt_has_list) then
                            txt_has_list:setString((netData and netData.error) or "推荐列表加载失败")
                            txt_has_list:setVisible(true)
                        end

                    end  --end function
                    })

                 end
            end

            end)   --) end addTouchEventListener

            --分享接口
            wx_bt,pyq_bt=require(Share_filePath):showShareLayerForBinding(appName, "", "url", "输入我的推荐号码"..tostring(USER_INFO["uid"])..",即可免费领取房卡！",wx_bt,pyq_bt)

end


function Recommend:showBinding_to_me_list(data,player,refresh)
     
      dump(data, "---------用户单次数据-------")

      local nick_txt = data.userName or ""
      local uid_txt = data.userId  or 0
      -- local has_experience_state = player.has_experience or false
      local Receive_state = data.isGetRoomcards or 0

      local nickname = player:getChildByName("nickname")  
            nickname:setString(nick_txt)
      local uid = player:getChildByName("uid")
            uid:setString(uid_txt)
      local has_experience = player:getChildByName("has_experience")
            has_experience:setString("已绑定")

      local Receive_card_bt = player:getChildByName("Receive_card_bt")
      local Receive_txt = Receive_card_bt:getChildByName("Receive_txt")
            if  Receive_state == 0 then 
                Receive_card_bt:loadTextures("hall/scene/res/"..resFolder.."/image/Recommend/yaoqingyouli_green_bt.png",nil,nil)
                Receive_txt:setString("未领取")
                local claiming = false
                Receive_card_bt:addTouchEventListener(function(sender,event)          

                    if  event == TOUCH_EVENT_ENDED then
                      if claiming then return end
                      claiming = true

                      --领取推荐奖励接口
                      local table={}
                          table["userId"] = uid_txt

                          cct.createHttRq({
                          url = HttpAddr .. "/getRoomcard",
                          date = table,
                          type_= "POST",
                          isshowfailTip = false,
                          onFailure = function()
                              claiming = false
                              require(CommonTips_filePath):showTips({type=3,title="提示",content="网络异常，请稍后重试"})
                          end,
                          callBack = function(data)
                          claiming = false
                          local okNet, parsedNet = pcall(json.decode, data and data["netData"])
                          local netData = (okNet and type(parsedNet) == "table") and parsedNet or {}
                          dump(netData,"----绑定返回------")
                              if tostring(netData.returnCode) == "0" then
                                  require(CommonTips_filePath):showTips({type=3,title="提示",content="成功获得房卡！再接再厉"})
                                  if tolua.isnull(Receive_card_bt) then 
                                      return
                                  end
                                   
                                  local total = type(netData.data) == "table" and tonumber(netData.data.referralTotal) or nil
                                  if total and not tolua.isnull(fangka_count_lb) then
                                      fangka_count_lb:setString(tostring(total))
                                  elseif refresh then
                                      refresh()
                                  end
                                  Receive_card_bt:setTouchEnabled(false)
                                  Receive_card_bt:loadTextures("hall/scene/res/"..resFolder.."/image/Recommend/yaoqingyouli_text_yilingqu.png",nil,nil)
                                  Receive_txt:setString("")
                                  Receive_state = 1
                                  require(GameScene_filePath):queryRoomCardCount()
                              else
                                  require(CommonTips_filePath):showTips({type=3,title="提示",content="领取失败"})
                              end

                          end
                          })

                end
                end)

            elseif Receive_state == 1 then
                Receive_txt:setString("")
                Receive_card_bt:loadTextures("hall/scene/res/"..resFolder.."/image/Recommend/yaoqingyouli_text_yilingqu.png",nil,nil)
                Receive_card_bt:setTouchEnabled(false)
            end

end


function Recommend:removeScene()
   local s =SCENENOW["scene"]:getChildByName("Recommend")  
   if (not tolua.isnull(s)) then
       s:removeSelf()
   end
end

return Recommend
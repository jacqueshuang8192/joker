local NewViewBaseLayer = require("hall.NewViewBaseLayer")
local PointSetView = class("PointSetView", NewViewBaseLayer)
local GetGameName = require("hall.familyCircle.GetGameName")
local EVENTNAME = {
	UPDATE_MY_SON_CONFIG_DIST = "/updateMySonConfigDist",
}
function PointSetView:ctor(groupId, playerId, data )
    local csbPath = "hall/res/FriendScircle/PartnerInfo/PointSetView.csb"
    PointSetView.super.ctor(self, csbPath)
    self:enableMask(true)
    GameUtils.setNodeNameBindObj(self._csbNode)
    self.parents = g_hallMainLayer and g_hallMainLayer.familyMainlayer or nil
    self.family_id = groupId
    self.playerId = playerId
    self.data = type(data) == 'table' and data or {}
    self:initUI()
    self:initEvent()
    self:initGameDataDraw()
end

function PointSetView:initUI()
    self.item:hide()
    self.btn_1:hide()
    self.listViewTal:setScrollBarEnabled(false)
    self.ListView_1:setScrollBarEnabled(false)
end

function PointSetView:initEvent()
    self._reqKey = "PointSetView_" .. tostring(self)
    ReqMgr:addHandle(self._reqKey, EVENTNAME)
  
    self.btnClose:onClick(handler(self, self.onClickBtnClose), true)
    self.btn_sure:onClick(handler(self, self.onClickSure), true)
end

function PointSetView:onClickSure( )
    if self._submitting then return end
    self._submitting = true
    local str = ""
    --词典格式 configId-自己抽取-是否默认 例如 (2-1-0,3-4-1,5-5-0)
    for k,data in pairs(self.data) do
        local configId = data.configId or k or "0"
        local myFixedProfit = data.myFixedProfit or "0"
        local isDefault = data.isDefault or "0"
        str = str .. configId .."-".. myFixedProfit .."-".. isDefault ..","
    end
    
    local data = {}
    data.groupId = self.family_id
    data.XYUid = USER_INFO.uid
    data.searchUid = self.playerId
    data.distStr = str

    dump(data,"familyCircle.PointSetView")
    ReqMgr:request(EVENTNAME.UPDATE_MY_SON_CONFIG_DIST, data, handler(self, self.UPDATE_MY_SON_CONFIG_DIST))
end

function PointSetView:UPDATE_MY_SON_CONFIG_DIST(event )
    if not (tolua and tolua.isnull and tolua.isnull(self)) then
        self._submitting = false
    end
    local netData = event and event.netData or {}
    local error = netData.error
    if tonumber(netData.returnCode) == 0 and not (tolua and tolua.isnull and tolua.isnull(self)) then
        viewMgr:showTip({text = "操作成功！"})
    else
        viewMgr:showTip({text = error or "保存失败"})
    end
end

function PointSetView:onClickBtnClose()
    self:removeSelf()
end

function PointSetView:onClickBtn1( event )

    local target = event.target
    if target == nil then
        viewMgr:showTip({text = "请先定制游戏!"})
        return
    end
    local value = target.value
    local parant = target:getParent()
    dump("onClickBtn1")
    for k,node in ipairs(parant:getChildren()) do
        node:setEnabled(true)
    end
    target:setEnabled(false)
    self:labelLayout(value)
end

function PointSetView:initGameDataDraw()
    local gameNameList = {}
    local firstBtn = nil
    local configListMap = (self.parents and type(self.parents.gameConfigList) == "table") and self.parents.gameConfigList or {}
    for k, value in pairs(configListMap) do
        for k2, v2 in pairs(value) do
            if next(v2) then
                gameNameList[k] = v2.level
                break
            end
        end
    end
    for k, value in pairs(configListMap) do
        if gameNameList[k] then
            local btn_1 = self.btn_1:clone()
            btn_1:show()
            GameUtils.setNodeNameBindObj(btn_1)
            self.listViewTal:pushBackCustomItem(btn_1)
            local name = GetGameName:getName(gameNameList[k])
            btn_1:setTitleText(name)
            btn_1:setEnabled(true)
            btn_1.value = value
            btn_1:onClick(handler(self, self.onClickBtn1))
            if firstBtn == nil then
                firstBtn = btn_1
            end
        end
    end
    self.listViewTal:requestDoLayout()
    self:onClickBtn1( {target = firstBtn} )
end

function PointSetView:labelLayout(list)
    self.ListView_1:removeAllItems()
    if list and next(list) then
        local countList = 0
        for k2, v2 in pairs(list or {}) do
            if v2.name ~= nil and (not PURE_JAVA_HALL or self.data[k2]) then
                countList = countList + 1
            end
        end
        local firstItem = nil
        local btn1Height = 71
        local btn2Height = 73
        local height = btn2Height * countList + btn1Height
        local initY = height - btn1Height / 2

        dump(self.data)

        for k2, v2 in pairs(list or {}) do
            if v2.name ~= nil and (not PURE_JAVA_HALL or self.data[k2]) then
                local item = self.item:clone()
                GameUtils.setNodeNameBindObj(item)
                item:show()
                item.id = k2
                local name = require("hall.GameCommon"):formatNick(v2.name or " ")
                self.data[k2] = self.data[k2] or {}
                self.data[k2].configId = self.data[k2].configId or k2
                self.data[k2].myFixedProfit = self.data[k2].myFixedProfit or 0
                self.data[k2].myFixedMaxProfit = self.data[k2].myFixedMaxProfit or 0
                self.data[k2].isDefault = self.data[k2].isDefault or 1
                self.data[k2].myFixedTatolProfit = self.data[k2].myFixedMaxProfit
                local data = self.data[k2]
                local rawMax = tonumber(data.myFixedMaxProfit) or 0
                local myFixedProfit = (tonumber(data.myFixedProfit) or 0) / 100
                local myFixedMaxProfit = rawMax / 100
                local isDefault = data.isDefault
                item.txt_name:setString(name)
                item.txt_point:setString(myFixedProfit)
                item.txt_remain_point:setString(rawMax >= 2147483647 and "剩余可分  不限" or ("剩余可分  " .. (myFixedMaxProfit - myFixedProfit)))
                if isDefault == 1 then
                    item.btn_default.txt_default:setString("默认")
                else
                    item.btn_default.txt_default:setString("非默认")
                end
                item.btn_default.id = k2
                item.btn_default:onClick(handler(self, self.onClickDefault), true)

                self:newEditBox(item.txt_point, handler(self, self.onEditBox))
                self.ListView_1:pushBackCustomItem(item)
            end
        end
    end
end

function PointSetView:onClickDefault( event )
    local target = event.target
    if not target then return end
    local id = target.id or (target:getParent() and target:getParent().id)
    if id == nil then return end
    self.data[id] = self.data[id] or { configId = id }
    local data = self.data[id]
    local isDefault = data.isDefault or 1
    if isDefault == 1 then
        isDefault = 0
    else
        isDefault = 1
    end
    if isDefault == 1 then
        target.txt_default:setString("默认")
    else
        target.txt_default:setString("非默认")
    end
    self.data[id].isDefault = isDefault
end

function PointSetView:newEditBox(node, handle, maxLength, string)
    if node.editBox then
        return
    end
    node:setSwallowTouches(false)
    string = string or node:getString()
    maxLength = maxLength or 7
    local params = {
        size = node:getContentSize(),
        -- fontSize = node:getFontSize(),
        fontSize = 1,
        fontColor = node:getTextColor(),
        maxLength = maxLength,
        inputMode = cc.EDITBOX_INPUT_MODE_DECIMAL,
        -- placeHolder = string,
    }
    local editBox = ccs.newEditBox(params)
    node:getParent():addChild(editBox)
    editBox:setAnchorPoint(node:getAnchorPoint())
    editBox:setPosition(node:getPosition())
    local idx = editBox:getLocalZOrder()
    editBox:setLocalZOrder(-99)
    editBox:setText(node:getString())
    node.editBox = editBox
    node:getParent().editBox = editBox
    handle = handle or function( strEventName,sender )
        if strEventName == "began" then--光标进入，选中全部内容
        elseif strEventName == "ended" then--当编辑框失去焦点并且键盘消失的时候被调用
        elseif strEventName == "return" then--当用户点击编辑框的键盘以外的区域，或者键盘的Return按钮被点击时所调用
        elseif strEventName == "changed" then--输入内容改变时调用
            node:setString(sender:getText())
        end
    end
    editBox:registerScriptEditBoxHandler(handle)
end

function PointSetView:onEditBox( strEventName,sender )
    dump(strEventName,"-strEventName")
    if strEventName == "began" then--光标进入，选中全部内容
        sender:setText("")
        sender:getParent().txt_point:setString("")
    elseif strEventName == "ended" then--当编辑框失去焦点并且键盘消失的时候被调用
        local text = sender:getText()
        text = tonumber(text) or 0
        if text < 0 then text = 0 end
        if math.floor(text) < text then
            text = string.format("%.2f", text)
        end
        local id = sender:getParent().id
        local myFixedTatolProfit = self.data[id].myFixedTatolProfit or 0
        local textNum = math.floor((tonumber(text) or 0) * 100 + 0.5)
        if myFixedTatolProfit - textNum >= 0 then
            self.data[id] = self.data[id] or {} 
            self.data[id].myFixedProfit = textNum
            sender:setText(text)
            sender:getParent().txt_point:setString(text)
            local myFixedProfit = (myFixedTatolProfit - textNum) / 100
            sender:getParent().txt_remain_point:setString(myFixedTatolProfit >= 2147483647 and "剩余可分  不限" or ("剩余可分  ".. myFixedProfit))
        else
            text = (self.data[id].myFixedProfit or 0) / 100
            local sum = (myFixedTatolProfit - (self.data[id].myFixedProfit or 0)) / 100
            sender:getParent().txt_remain_point:setString(myFixedTatolProfit >= 2147483647 and "剩余可分  不限" or ("剩余可分  ".. sum))
        end
        sender:setText(text)
        sender:getParent().txt_point:setString(text)
       
    elseif strEventName == "return" then--当用户点击编辑框的键盘以外的区域，或者键盘的Return按钮被点击时所调用
    elseif strEventName == "changed" then--输入内容改变时调用
        sender:getParent().txt_point:setString(sender:getText())
    end
end

function PointSetView:onExit()
    ReqMgr:delHandle(self._reqKey or "PointSetView", EVENTNAME)
    if PointSetView.super and PointSetView.super.onExit then
        PointSetView.super.onExit(self)
    end
end

return PointSetView
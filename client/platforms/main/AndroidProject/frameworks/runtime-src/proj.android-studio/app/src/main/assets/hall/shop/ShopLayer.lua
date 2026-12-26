--[[
* author:   zwm
* date:     2019-04-08
* describe: 商城界面
* explain:  如果要继承 ViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照ShopLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]

local GOODS = {
    {goodsId = 1, amount = 50, price = 50, path = "1.png"},
    {goodsId = 2, amount = 100, price = 100, path = "2.png"},
    {goodsId = 3, amount = 200, price = 200, path = "3.png"},
    {goodsId = 4, amount = 500, price = 500, path = "4.png"},
    {goodsId = 5, amount = 1000, price = 1000, path = "5.png"},
}
-- cc.FileUtils:getInstance():addSearchPath("hall/res")
-- cc.FileUtils:getInstance():addSearchPath("hall/res/shop")
-- cc.FileUtils:getInstance():addSearchPath("hall/res/shop/image")

local NewViewBaseLayer = require("hall.NewViewBaseLayer")
local ShopLayer = class("ShopLayer", NewViewBaseLayer)

local EVENTNAME = {
	QUERY_GOODS_LIST = "/goods/queryGoodsList",
}

function ShopLayer:onExit()
    ReqMgr:delHandle(self._reqKey or ShopLayer._reqKey or "ShopLayer", EVENTNAME)
    if ShopLayer.super and ShopLayer.super.onExit then
        ShopLayer.super.onExit(self)
    end
end

function ShopLayer:showShop()
    require("hall.login.ChannelSettings").recharge(self, function() self:loadShop() end)
end

function ShopLayer:loadShop()
    ReqMgr:delHandle(self._reqKey or "ShopLayer", EVENTNAME)
    self._reqKey = "ShopLayer_" .. tostring(os.time()) .. "_" .. tostring(self)
    ReqMgr:addHandle(self._reqKey, EVENTNAME)
    local params = {}
    params["type"] = 1
    params["userId"] = USER_INFO.uid
    ReqMgr:request(EVENTNAME.QUERY_GOODS_LIST, params, handler(self, self.query_goods_list))
end

function ShopLayer:query_goods_list(event)
    local netData = event and event.netData or {}
    local data = netData.data
    local scene = SCENENOW and SCENENOW["scene"]
    if tonumber(netData.returnCode) == 0 then
        if scene and not (tolua and tolua.isnull and tolua.isnull(scene)) and not scene:getChildByName("ShopLayer") then
            local list = type(data) == "table" and data.list or nil
            self.new(list):addTo(scene)
        else
            ReqMgr:delHandle(self._reqKey or "ShopLayer", EVENTNAME)
        end
    else
        ReqMgr:delHandle(self._reqKey or "ShopLayer", EVENTNAME)
        viewMgr:showTip({text = netData.error or "加载商城商品失败，请稍后重试"})
    end
end


function ShopLayer:ctor(data)
    local csbPath = "hall/res/shop/shopLayer.csb"
    ShopLayer.super.ctor(self, csbPath)
    self:enableMask(true)
    self:setName("ShopLayer")
    self.item:hide()
    self.goodsData = (type(data) == "table" and #data > 0) and data or clone(GOODS)
    self:loadAllGoods(self.goodsData)
    self:setUserFXB()
end

function ShopLayer:loadAllGoods(datas)
    if type(datas) ~= "table" then return end
    local dataNum = #datas
    self.ScrollView:removeAllChildren()
    local interval_width = 25
    local interval_height = 20
    local interval = 3
    local itemSize = self.item:getSize()
    local panelSize = self.ScrollView:getContentSize()
    local scale = 1
    local itemHeight = itemSize.height * scale
    local itemWidth = itemSize.width * scale

    local height = math.ceil(dataNum / interval) * (itemSize.height + interval_height)
    if height < panelSize.height then
        height = panelSize.height
    end
    self.ScrollView:setInnerContainerSize(cc.size(panelSize.width, height))
    table.sort(datas, function(a, b)
        return (tonumber(a and a.amount) or 0) < (tonumber(b and b.amount) or 0)
    end)
    for index,data in ipairs(datas) do
        local item = self.item:clone():show()
        GameUtils.setNodeNameBindObj(item)
        local y = math.ceil(index / interval)
        local indexY = height - (itemHeight + interval_height) * y + itemHeight/2
        local colIndex = index
        if y > 1 then
            colIndex = colIndex % interval
            if colIndex == 0 then
                colIndex = interval
            end
        end
        local x = (colIndex - 1) * (itemWidth + interval_width) + itemWidth/2
        item:setPosition(cc.p(x, indexY))

        self.ScrollView:addChild(item)
        local path = data.path or "4.png"
        item.number:setString(tostring(data.amount or ""))
        item.btn.price:setString(tostring(data.price or ""))
        item.goodsId = data.goodsId
        item.icon:loadTexture("hall/res/shop/"..path)
        item.btn:onClick(handler(self, self.onClickItem),true)
    end

end

function ShopLayer:onClickItem( event)
    local parent = event and event.target and event.target:getParent()
    local goodsId = parent and parent.goodsId
    if goodsId == nil then return end
    require("hall.login.ChannelSettings").recharge(self,function()
        if not tolua.isnull(self) and self:getParent() then self:openOrder(goodsId) end
    end)
end

function ShopLayer:openOrder(goodsId)
    local userId = USER_INFO.uid
    local payType = 1
    local params = {}
    params["userId"] = userId
    params["goodsId"] = goodsId
    params["amount"] = "1"
    params["payType"] = "Z"--支付宝
    -- params["payType"] = "W"--微信
    -- params["interfaceType"] = "J"

    local url = HttpAddr .. "/sfPay/rongZhouPayOrder".."?"

    for k,v in pairs(params) do
        url=url..k.."="..v.."&"
    end

    dump(url,"请求支付订单")

    cc.Application:getInstance():openURL(url)

    dump("goodsId = "..goodsId)
end

function ShopLayer:setUserFXB(sender, event)
    -- self.fxbCount:setString(require(NumberUtil_filePath):toWan(USER_INFO["gold"], 99999))
end

function ShopLayer:onClickBtnToProxy(sender, event)
    local data = {type = 1, title = "提示", content = self:getTipsContent()}
    require("hall.tips.CommonTips"):showTips(data)
end

function ShopLayer:getTipsContent()
    return "联系客服微信:123456789,成为代理"
end

function ShopLayer:onClickBtnClose(sender, event)
    self:removeSelf()
end

return ShopLayer
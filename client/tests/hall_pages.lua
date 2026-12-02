local hall = arg[1]
local fixtures, textures = dofile(arg[2])
local function noop() end
function class() return {} end
dump, print = noop, noop
local Node = {}
function Node:getChildren() return self.children end
function Node:getChildrenCount() return #self.children end
function Node:loadTextures(...)
    for i=1,select("#",...) do
        local path=select(i,...)
        if path and path~="" then assert(textures[path], "发行包缺少按钮图片 "..path) end
    end
    return self
end
function Node:loadTexture(path)
    assert(textures[path],"发行包缺少面板图片 "..path)
    self.texture=path
end
function Node:disableEffect() end
function Node:removeAllChildren() self.children={} end
function Node:getName() return self.name end
function Node:setName(name) self.name=name; return self end
function Node:getChildByName(name)
    for _,child in ipairs(self.children) do if child.name==name then return child end end
end
function Node:addChild(child) child.parent=self; self.children[#self.children+1]=child; return self end
function Node:getParent() return rawget(self,"parent") end
function Node:setVisible(v) self.visible=v; return self end
function Node:addClickEventListener(fn) self.tap=fn end
function Node:registerScriptHandler(fn) self.lifecycle=fn end
function Node:removeFromParent()
    if rawget(self,"lifecycle") then self.lifecycle("exit") end
    self.parent=nil
end
function Node:removeSelf() self:removeFromParent() end
function Node:addTo(parent) parent:addChild(self); return self end
function Node:setString(value) self.text=tostring(value); return self end
function Node:getString() return self.text or "" end
function Node:getContentSize() return {width=1280,height=720} end
function Node:getSize() return {width=600,height=100} end
function Node:setInnerContainerSize(size) self.innerSize=size end
function Node:getInnerContainerSize() return self.innerSize end
function Node:addTouchEventListener(fn) self.click=fn; return self end
local nodeMethods = {__index=function(_,key)
    if Node[key] then return Node[key] end
    if key:match("^set") or key:match("^load") or key=="retain" or key=="runAction" or key=="gotoFrameAndPlay" then
        return function(self) return self end
    end
    error("未识别的控件方法 "..key,2)
end}
local function node(tree)
    local obj=setmetatable({name=tree[1],kind=tree.kind,children={}},nodeMethods)
    for i=2,#tree do obj:addChild(node(tree[i])) end
    return obj
end
function Node:clone()
    local copy=node({self.name,kind=self.kind})
    for _,c in ipairs(self.children) do copy:addChild(c:clone()) end
    return copy
end
ccui={Button={create=function(_,png,pressed)
    if png then assert(textures[png] and textures[pressed]) end
    return node({"button"})
end},Text={create=function() return node({"label"}) end}}
local function pair(x,y) return {x=x,y=y,width=x,height=y} end
cc={p=pair,size=pair,rect=noop,c3b=function(r,g,b) return {r=r,g=g,b=b} end,c4b=noop,CSLoader={createNode=function(_,path)
    return node(assert(fixtures[path], "发行包缺少 "..tostring(path)))
end,createTimeline=function() return node({"timeline"}) end}}
local function loadPage(name)
    local relative=name:gsub("^hall%.",""):gsub("%.","/")
    return dofile(hall .. "/" .. relative .. ".lua")
end
dofile(hall .. "/data/AppMessage.lua"):ctor()
dofile(hall .. "/data/Config.lua"):initPath()
package.loaded[GameScene_filePath]={queryRoomCardCount=noop}
package.loaded[Share_filePath]={showShareLayerForBinding=function(_,_,_,_,_,wx,pyq) return wx,pyq end}
package.loaded[NumberUtil_filePath]={toWan=function(_,n) return tostring(n) end}
HttpAddr, PURE_JAVA_HALL, device, USER_INFO="test",true,{platform="windows"},{uid=42}
tolua={isnull=function(p) return not p end,type=function(n) return "ccui."..(rawget(n,"kind") or "Node") end}
for _,name in ipairs({"hall.ServiceSkin","hall.PopupSkin","hall.Theme"}) do
    package.preload[name]=function() return loadPage(name) end
end
local pending = {}
cct={createHttRq=function(request) pending[request.url]=request end}
json={decode=function(value) return value end}
TOUCH_EVENT_ENDED=2
local pages={
    {SafeBoxScene_filePath,"showScene"},{GetMoneyScene_filePath,"showScene"},
    {Gift_filePath,"showGiftScene",1},{Marketce_filePath,"showMarketScene"},
    {MissionScene_filePath,"showScene"},{Recommend_filePath,"showView"}
}
for _,page in ipairs(pages) do
    SCENENOW={scene=node({"stage"})}
    table.getn = table.getn or function(t) return #t end
    local script=loadPage(page[1])
    script[page[2]](script,page[3])
    assert(#SCENENOW.scene.children==1,page[1])
    local opened=SCENENOW.scene.children[1]
    if page[1]==GetMoneyScene_filePath then
        local bill=opened:getChildByName("root_ly"):getChildByName("bill_ly")
        local request=assert(pending[HttpAddr.."/gold/getPlayerCommissionList"])
        assert(tonumber(request.date.year)==tonumber(os.date("%Y")))
        request.callBack({netData={returnCode="0",data={count=23,everyDay={{date="2025-01-01",goldCount=23}}}}})
        assert(bill:getChildByName("totalincome_tt").text=="总返利：23")
        local years=bill:getChildByName("year_bt"):getChildByName("year_ly"):getChildByName("year_sv"):getChildByName("content_ly")
        assert(years:getChildren()[1]:getChildByName("root_ly"):getChildByName("name_tt").text==os.date("%Y"))
    elseif page[1]==Marketce_filePath then
        local button=opened:getChildByName("market_record")
        local function open(status)
            button.click(button,TOUCH_EVENT_ENDED)
            local request=assert(pending[HttpAddr.."/goods/queryExchangeHistory"])
            request.callBack({netData={returnCode="0",data={{goodsName="桌游",nickname="自己",exchangeCode="voucher",status=status}}}})
            local popup=SCENENOW.scene.children[#SCENENOW.scene.children]
            assert(popup:getChildByName("top_integral"):getChildByName("palyer2").text=="发放状态")
            local close=popup:getChildByName("Button_integral")
            local row=popup:getChildByName("integral_rocm").children[1]
            close.click(close,TOUCH_EVENT_ENDED)
            return row
        end
        assert(open(0):getChildByName("scoredl2").text=="待发放")
        local delivered=open(1)
        assert(delivered:getChildByName("scoredl2").text=="已发放")
        local receipt
        package.loaded[CommonTips_filePath]={showTips=function(_,v) receipt=v.content end}
        delivered.click(delivered,TOUCH_EVENT_ENDED)
        assert(receipt:find("voucher",1,true) and receipt:find("已发放",1,true))
        assert(open(2):getChildByName("scoredl2").text=="已确认")
        assert(open(nil):getChildByName("scoredl2").text=="待核实")
    elseif page[1]==Recommend_filePath then
        local floor=opened:getChildByName("floor")
        for _,name in ipairs({"MyRecommender_bt","Recommended_byme_bt"}) do
            local button=floor:getChildByName(name)
            button.click(button,TOUCH_EVENT_ENDED)
        end
    end
end
local agentScript=loadPage("hall.scene.market.AgentEnrollment")
package.loaded["hall.scene.market.AgentEnrollment"]=agentScript
local checkout=loadPage("hall.scene.market.bqMarketScene")
package.loaded["hall.scene.market.bqMarketScene"]=checkout
package.loaded["hall.login.ChannelSettings"]=dofile(hall.."/login/ChannelSettings.lua")
local channels=package.loaded["hall.login.ChannelSettings"]
local open, foreground, openedLink, pendingFlags=false,nil,nil,nil
local latestChannel
function channels.read(cb) latestChannel=cb; if not pendingFlags then cb({recharge=open}) end end
package.loaded["hall.tool.viewManager"]={showTip=function() end}
function channels.base() return "https://local.test" end
cc.Application={getInstance=function() return {openURL=function(_,v) openedLink=v end} end}
cc.EventListenerCustom={create=function(_,name,fn) assert(name=="applicationWillEnterForeground"); return fn end}
cc.Director={getInstance=function() return {getEventDispatcher=function() return {
    addEventListenerWithSceneGraphPriority=function(_,fn) foreground=fn end} end} end}
HttpAddr,token="https://local.test","agent-test-session"
SCENENOW={scene=node({"stage"})}
local function respond(path,data)
    local url=HttpAddr..path
    local request=assert(pending[url],path)
    pending[url]=nil
    request.callBack({netData={returnCode="0",data=data}})
end
agentScript:showScene()
local room=SCENENOW.scene.children[1]
local shop,form=room:getChildByName("buycard_plane"),room:getChildByName("register_plane")
local reload=room:getChildByName("reloadAgent")
respond("/playerAgentStatus",{registered=false,eligible=false})
assert(not shop.visible and not form.visible and not pending[HttpAddr.."/goods/queryGoodsList"])
open=true; reload.tap()
respond("/playerAgentStatus",{registered=false,eligible=false})
respond("/goods/queryGoodsList",{list={{goodsId=7,categoryType=1,price=99,amount=17},
    {goodsId=21,categoryType=3,price=500,amount=60},{goodsId=20,categoryType=3,price=200,amount=24}}})
local list=shop:getChildByName("buycard_list")
local first=list:getChildByName("buycard_item_1")
local buy=first:getChildByName("buy_bt")
assert(shop.visible and first:getChildByName("goods_info").text=="房卡 24 张")
open=false;buy.tap();assert(not openedLink)
open=true;buy.tap();assert(openedLink==HttpAddr.."/sfPay/rongZhouPayOrder?amount=1&payType=Z&goodsId=20&userId=42")
foreground();open=false
respond("/playerAgentStatus",{registered=false,eligible=true})
assert(form.visible and not shop.visible)
local function input(field) return form:getChildByName(field):getChildByName("input_tf") end
input("name_ly"):setString("agent-test")
input("id_ly"):setString("demo-secret")
input("confirm_ly"):setString("demo-secret")
input("phone_ly"):setString("18800000000")
form:getChildByName("sure_bt").tap()
assert(pending[HttpAddr.."/playerRegister2Agent"].date.loginName=="agent-test")
respond("/playerRegister2Agent",{registered=true})
respond("/playerAgentStatus",{registered=true,eligible=false})
assert(not form.visible and not shop.visible)
room:getChildByName("close_bt").tap()
assert(not agentScript.refreshOpen())
USER_INFO.uid=43;token="another-session";SCENENOW={scene=node({"stage"})}
agentScript:showScene()
respond("/playerAgentStatus",{registered=false,eligible=false})
local second=SCENENOW.scene.children[1]
assert(not second:getChildByName("register_plane").visible)

assert(channels.paymentEvent("payRoomCardSuccess") and pending[HttpAddr.."/playerAgentStatus"])
for _,event in ipairs({"payRoomCardFail","payRoomCardInvalid","payRoomCardCancel"}) do assert(channels.paymentEvent(event)) end
assert(not channels.paymentEvent("unrelated"))

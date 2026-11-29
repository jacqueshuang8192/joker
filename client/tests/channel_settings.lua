local flags = dofile(arg[1])
local pending
local response, status, alive
local scene = {}
SCENENOW = {scene = scene}
tolua = {isnull = function(node) return not node or alive == false end}
local tips = 0
package.loaded["hall.tool.viewManager"] = {showTip = function() tips = tips + 1 end}
json = {decode = function(body)
    if body == "on" then return {recharge = true, wechatLogin = true} end
    if body == "off" then return {recharge = false, wechatLogin = false} end
    error("bad response")
end}
cc = {XMLHttpRequest = {new = function()
    local xhr = {readyState = 4}
    function xhr:open(method,url) assert(method=="GET" and url==HttpAddr.."/public/channels") end
    function xhr:registerScriptHandler(handler) pending=function() self.status=status; self.response=response; handler() end end
    function xhr:unregisterScriptHandler() pending=nil end
    function xhr:send() end
    return xhr
end}}
HttpAddr = "http://example.invalid/hbiInterface"
flags.read(function(value) assert(not value.recharge) end)
assert(not pending)
HttpAddr = "https://game.example/hbiInterface"
local shop, orders = {}, 0
local function attempt() flags.recharge(shop,function() orders=orders+1 end) end
status,response=200,"off"
attempt(); attempt(); pending(); assert(orders==0 and tips==1)
status,response=200,"on"
attempt(); pending(); assert(orders==1)
status,response=0,""
attempt(); pending(); assert(orders==1 and tips==2)
status,response=200,"broken"
attempt(); pending(); assert(orders==1 and tips==3)
status,response=200,"on"
attempt(); SCENENOW.scene={}; pending(); assert(orders==1 and tips==3)
HttpAddr="http://127.0.0.1:8080/hbiInterface"; assert(flags.base()==HttpAddr)
print("Verified channel availability, retries, network failures and scene changes")

-- 从实际大厅的两个按钮进入，纯 Java 模式以服务器的充值开关为准。
for _,name in ipairs({"hall.familyCircle.FamilyData","hall.familyCircle.FamilyMainLayer","hall.ViewBaseLayer",
    "hall.util.CocosUtil","hall.familyCircle.FamilyCreateTip","hall.ItremGame","hall.familyCircle.addNumber"}) do
    package.loaded[name]={}
end
class=function() return {} end
local hall=dofile(arg[1]:gsub("login/ChannelSettings.lua$","HallMainLayer.lua"))
local shopEntries=0
package.loaded["hall.shop.ShopLayer"]={showShop=function() shopEntries=shopEntries+1 end}
PURE_JAVA_HALL,Shangcheng=true,nil
hall:onClickBtnShop()
hall:onClickBtnAddGlod()
assert(shopEntries==2)
PURE_JAVA_HALL=false
hall:onClickBtnShop()
assert(shopEntries==2)
Shangcheng=true
hall:onClickBtnShop()
assert(shopEntries==3)

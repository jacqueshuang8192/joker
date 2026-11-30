-- 运行发行版实际 Lua 代码，替换 Cocos 节点、持久化存储和网络。
local hall=assert(arg[1])
local store, requests, callbacks, nodes = {}, {}, {}, {}
local function noop() end
function class() return {} end
function dump() end
-- 这里单测请求幂等，服务页控件和材质由 hall_pages 的真实 CSB 树覆盖。
package.loaded["hall.ServiceSkin"]={apply=noop}
local function node(name)
    local n = {}
    function n:getChildByName(key)
        nodes[key]=nodes[key] or node(key)
        return nodes[key]
    end
    function n:addTouchEventListener(callback) callbacks[name]=callback end
    function n:setString(value) self.text=value end
    return setmetatable(n,{__index=function() return function(self) return self end end})
end
local root=node("root")
cc={CSLoader={createNode=function() return root end}, c3b=noop, UserDefault={getInstance=function()
    return {getStringForKey=function(_,k) return store[k] or "" end, setStringForKey=function(_,k,v) store[k]=v end,
        getIntegerForKey=function(_,k) return store[k] or 0 end, setIntegerForKey=function(_,k,v) store[k]=v end, flush=noop}
end}}
tolua={isnull=function(v) return v==nil end}
USER_INFO, HttpAddr, token, PURE_JAVA_HALL={uid=123}, "https://local.test", "session-1", true
crypto={md5=function(text) return text end}
json={decode=function(value) return value end}
SCENENOW={scene=root}
NetworkLoadingView_filePath, CommonTips_filePath="loading","tips"
local retry
package.loaded.loading={removeView=noop}
package.loaded.tips={showTips=function(_,dialog) retry=dialog.callBackSure end}
package.loaded["hall.GameCommon"]={LabelToRich=noop}
local mod=hall .. "/WalletRequests.lua"
local transport=function(p) requests[#requests+1]=p end
cct={createHttRq=dofile(mod).wrap(transport)}

local function submit(path,data)
    cct.createHttRq({url=HttpAddr..path, date=data})
    return requests[#requests]
end
for path,data in pairs({
    ["/fortune/giftRoomCard"]={toUserId=24,roomCard=3}, ["/goods/exchange"]={goodsId=42},
    ["/gold/pickUpGold"]={count=60}, ["/gold/save2repository"]={type=0,count=7},
    ["/cleanClubPlayerStorePoint"]={groupId=7,opeCleanUid=24,opeCount=9}
}) do
    local first=submit(path,data)
    local id=assert(first.date.requestId)
    first.onFailure()
    cct.createHttRq=dofile(mod).wrap(transport)
    token="refreshed"
    assert(submit(path,data).date.requestId==id)
    local oldRetry=assert(retry)
    local before=#requests
    USER_INFO.uid=999
    oldRetry()
    assert(#requests==before)
    USER_INFO.uid=123
    oldRetry()
    assert(requests[#requests].date.requestId==id)
    requests[#requests].callBack({netData={returnCode="0"}})
    assert(submit(path,data).date.requestId~=id)
    before=#requests
    oldRetry()
    assert(#requests==before)
end

cct.createHttRq=function(p) requests[p.url]=p end
TOUCH_EVENT_ENDED,resFolder,firstLoginBonusRoomCard=2,"singlered",3
local mission=dofile(hall .. "/scene/mission/missionScene.lua")
mission:receiveRegisterBonus({})
callbacks.receive_bt(nodes.receive_bt,TOUCH_EVENT_ENDED)
assert(requests[HttpAddr.."/userFirstLoginSentCard"].type_=="POST")

local market=dofile(hall .. "/scene/market/MarketScene.lua")
market:showMarketScene()
local function deliver(points)
    requests[HttpAddr.."/wallet/summary"].callBack({netData={returnCode="0",data={points=points,cardCount=3}}})
end
deliver(10)
assert(nodes.market_text.text=="10")
market:Exchanger("0",nil,"voucher")
deliver(1)
assert(nodes.market_text.text=="1" and nodes.code.text=="voucher")
print("Verified wallet retry identities, first-login reward and exchange receipt with current points.")

-- 在每个发行副本上驱动实际的触摸回调、手牌选择和断线轮询。
local function noop() end
local Node = {}
Node.__index = function(_, key)
    return rawget(Node,key) or (key:match("^set") and noop)
end
local function node(text)
    return setmetatable({text=text,children={},w=100,h=100},Node)
end
function Node:addChild(child) child.parent=self; self.children[#self.children+1]=child end
function Node:removeFromParent()
    if self.listener then self.listener("exit") end
    for i,child in ipairs(self.parent.children) do
        if child==self then table.remove(self.parent.children,i); return end
    end
end
function Node:setContentSize(size) self.w,self.h=size.width,size.height end
function Node:getContentSize() return {width=self.w,height=self.h} end
function Node:setName(name) self.name=name end
function Node:getChildren() return self.children end
function Node:getChildByName(name)
    for _,child in ipairs(self.children) do if child.name==name then return child end end
end
function Node:removeAllChildren() self.children={} end
function Node:addTouchEventListener(fn) self.touch=fn end
function Node:isHighlighted() return self.highlighted end
function Node:setBackGroundColor(color) self.fill=color end
function Node:addClickEventListener(fn) self.click=fn end
function Node:onClick(fn) self.click=fn end
function Node:registerScriptHandler(fn) self.listener=fn end
function Node:setString(s) self.text=s end
function Node:setText(s) self.text=s end
function Node:getText() return self.text or "" end
function Node:registerScriptEditBoxHandler(fn) self.edit=fn end
function Node:setPlaceHolder(s) self.hint=s end
function Node:pushBackCustomItem(item) self:addChild(item) end
Node.ignoreContentAdaptWithSize=noop
function Node:clone()
    local row=node()
    for i=1,4 do local slot=node();slot.name="btnGame"..i;row:addChild(slot) end
    return row
end
local function find(root,predicate)
    if predicate(root) then return root end
    for _,child in ipairs(root.children) do
        local hit=find(child,predicate)
        if hit then return hit end
    end
end
local function tap(root,title)
    local item=assert(find(root,function(n) return n.text==title end),title)
    while not item.click do item=assert(item.parent) end
    item.click()
end

local defaults={}
function defaults:getIntegerForKey(k,d) return defaults[k] or d end
function defaults:setIntegerForKey(k,v) defaults[k]=v end
function defaults:getStringForKey(k,d) return defaults[k] or d end
function defaults:setStringForKey(k,v) defaults[k]=v end
function defaults:flush() end
local timer
local scheduler={scheduleScriptFunc=function(_,fn) timer=fn;return 1 end,
    unscheduleScriptEntry=function() timer=nil end}
local director={getScheduler=function() return scheduler end,getOpenGLView=function()
    return {getDesignResolutionSize=function() return {width=960,height=540} end} end}
cc={size=function(w,h) return {width=w,height=h} end,p=noop,c3b=function(...) return {...} end,
    Director={getInstance=function() return director end},UserDefault={getInstance=function() return defaults end}}
ccui={TouchEventType={began=0,moved=1,ended=2,canceled=3},Layout={create=function() return node() end},Text={create=function(_,text) return node(text) end},
    EditBox={create=function() return node() end},Scale9Sprite={create=function() return node() end}}
HttpAddr="test";USER_INFO={uid=8}; token="session"; crypto={md5=function(s) return s end}
json={decode=function(data) return data end}
local request
cct={createHttRq=function(r) request=r end}
local function respond(data)
    request.callBack({netData={returnCode="0",data=data}})
end
package.preload["hall.HundredTable"]=function() return dofile(arg[1]:gsub("FriendTable.lua$","HundredTable.lua")) end
package.preload["hall.ChipPurchase"]=function() return dofile(arg[1]:gsub("FriendTable.lua$","ChipPurchase.lua")) end
package.preload["hall.HallServices"]=function() return dofile(arg[1]:gsub("FriendTable.lua$","HallServices.lua")) end
package.preload["hall.Theme"]=function() return dofile(arg[1]:gsub("FriendTable.lua$","Theme.lua")) end
package.preload["hall.PopupSkin"]=function() return dofile(arg[1]:gsub("FriendTable.lua$","PopupSkin.lua")) end
cc.rect=function(x,y,w,h) return {x=x,y=y,width=w,height=h} end
function Node:loadTextures(normal,pressed,disabled) self.textures={normal,pressed,disabled} end
function Node:setPosition(x,y) self.x,self.y=x,y end
local ui=dofile(arg[1])
g_hallMainLayer=node()
local list=node()
ui.addEntries(list,node())
if ui.addClubEntries then
    local kind=ccui.TouchEventType
    local directory=node()
    local targetLevel
    -- 读取旧联盟入口实际显示的玩法和文字，覆盖四列和末行不足四项的情况。
    local function loadHall(path) return dofile(arg[1]:gsub("FriendTable.lua$",path)) end
    class=function() return {} end
    package.preload["hall.familyCircle.GetGameName"]=function() return loadHall("familyCircle/GetGameName.lua") end
    package.preload["hall.familyCircle.FamilyData"]=function() return {} end
    package.preload["hall.familyCircle.FamilyMainLayer"]=function() return {} end
    local legacy=loadHall("ItremGame.lua")
    local catalog=setmetatable({initGame=noop},{__index=legacy})
    catalog:ctor(directory,node())
    ui.addClubEntries(directory,node(),catalog.showSortGameId,function(level) targetLevel=level end)
    assert(#directory.children==math.ceil(#catalog.showSortGameId/4))
    for i,level in ipairs(catalog.showSortGameId) do
        local row=directory.children[math.ceil(i/4)]
        local col=(i-1)%4+1
        local item=row:getChildByName("btnGame"..col)
        assert(row.h*4==477 and item.y>=10 and item.y+item.h<=row.h-10)
        assert(item.x==10+(col-1)*(item.w+14) and item.x+item.w<=row.w-10)
        assert(item.textures[1]~=item.textures[2] and item.textures[2]~=item.textures[3])
        assert(find(item,function(n) return n.text==require("hall.familyCircle.GetGameName"):getName(level) end))
        -- 即使玩家拖动后回到起点，引擎再次送出 click 也不能创建房间。
        item.getTouchBeganPosition=function() return {x=100,y=100} end
        item.getTouchMovePosition=function() return {x=101,y=125} end
        item.touch(item,kind.began);item.touch(item,kind.moved)
        item.getTouchMovePosition=item.getTouchBeganPosition
        item.touch(item,kind.moved);item.click();assert(targetLevel==nil)
        item.touch(item,kind.began);item.click();assert(targetLevel==level)
        targetLevel=nil
    end
end
for i,id in ipairs({324,325,308}) do
    list.children[1]:getChildByName("btnGame"..i).click()
    assert(request.url=="test/friendTable/current" and request.date.level==id)
    respond({})
    local root=g_hallMainLayer:getChildByName("friendTable")
    local create=find(root,function(n) return n.text=="创建牌桌" end).parent
    if create.touch then
        -- Cocos 先发触摸事件，再在有效松手时单独派发 click。拖出和系统取消只还原按钮。
        local previous=request
        local fill=create.children[1]
        local rest=fill.fill
        create.touch(create,ccui.TouchEventType.began)
        local pressed=fill.fill
        assert(pressed~=rest and request==previous)
        create.highlighted=false
        create.touch(create,ccui.TouchEventType.moved)
        assert(fill.fill==rest and request==previous)
        create.highlighted=true
        create.touch(create,ccui.TouchEventType.moved)
        assert(fill.fill==pressed)
        create.touch(create,ccui.TouchEventType.canceled)
        assert(fill.fill==rest and request==previous)
        create.touch(create,ccui.TouchEventType.began)
        create.touch(create,ccui.TouchEventType.ended)
        assert(fill.fill==rest and request==previous)
    end
    tap(root,"创建牌桌")
    local requestId=request.date.requestId
    request.onFailure()
    tap(root,"创建牌桌")
    assert(request.date.requestId==requestId)
    local state={code=10000001,level=id,version=1,seat=0,players={8},capacity=id==308 and 4 or 3,phase="WAITING",waitingMinutes=30}
    respond(state)
    assert(find(root,function(n) return n.text=="30 分钟无人加入或退出后，房间自动解散" end))
    timer()
    assert(request.url=="test/friendTable/state" and request.date.code==state.code)
    state={code=10000001,level=id,version=2,seat=0,turn=0,players={8,9,10},counts={1,1,1},
        phase=id==308 and "DISCARD" or "PLAY",actions={id==308 and "discard" or "play"},hand={3},
        board={lead={},leader=-1,landlord=0,bottom={12,13,1},multiplier=1,
            wall=58,discard=0,rivers={{},{},{},{}},melds={{},{},{},{}}}}
    respond(state)
    tap(root,id==308 and "3万" or "♦3")
    timer()
    local poll=request
    assert(poll.url=="test/friendTable/state" and poll.date.version==2)
    timer(); assert(request==poll,"overlapping polls")
    local play=id==308 and "打出" or "出牌"
    tap(root,play)
    local action=request
    assert(action.url=="test/friendTable/act" and action.date.cards=="3" and action.date.version==2)
    if id==324 then
        -- 刷新先回来，不能放开操作锁或重画选中的手牌。
        poll.callBack({netData={returnCode="0",data={code=state.code,version=3,phase="CLOSED",players={8}}}})
    end
    tap(root,play); timer()
    assert(request==action,"duplicate tap or poll while action in flight")
    respond({code=10000001,level=id,version=3,seat=0,players={8,9,10},phase="FINISHED",points={2,-1,-1},board={}})
    if id==325 then poll.callBack({netData={returnCode="0",data=state}}) end
    if id==308 then
        poll.onFailure()
        assert(not find(root,function(n) return n.text=="网络暂时中断，可重试或重新进入牌桌" end))
    end
    tap(root,"返回开桌")
    local input=find(root,function(n) return n.hint~=nil end);input.text="12345678"
    tap(root,"凭房号加入")
    assert(request.url=="test/friendTable/join" and request.date.code=="12345678")
    tap(root,"返回大厅")
    assert(not timer)
    respond(state) -- 关闭后收到的迟到响应。
end
print("Verified immediate play during polling, duplicate taps, stale poll replies and errors, reconnect and timer cleanup.")

-- 百人桌从当前大厅会话进入。未确认订单退出重开后继续用相同请求编号。
json.encode=function(v) return v end
for i=1,4 do
    local level=i<=2 and 101 or 102
    local button=list.children[2]:getChildByName("btnGame"..i)
    button.click()
    local tid=level*65536+(i-1)%2+1
    assert(request.url=="test/hundredTable/state" and request.date.tid==tid)
    local state={phase="OPEN",round="round",chips=20000,minimum=10000,queue={},bankers={},totals={},own={}}
    respond(state)
    local root=g_hallMainLayer:getChildByName("hundredTable")
    tap(root,level==101 and "龙  0.00" or "青龙  0.00")
    local order=request.date
    assert(request.url=="test/hundredTable/bet" and order.area==1 and order.chips==100)
    request.onFailure()
    tap(root,"返回大厅"); button.click(); respond(state)
    root=g_hallMainLayer:getChildByName("hundredTable")
    tap(root,"确认上笔订单")
    assert(request.date.requestId==order.requestId and request.date.round==order.round)
    respond(state)
    tap(root,"申请上庄"); assert(request.url=="test/hundredTable/apply")
    state.queue={8}; respond(state)
    tap(root,"申请下庄 / 退出排队"); assert(request.url=="test/hundredTable/withdraw")
    respond(state); tap(root,"返回大厅")
    assert(not timer)
end
print("Verified hundred-table selection, wager recovery and banker callbacks.")

local independent={{317,360,365,368},{315,318,369,381},{397,383},{9324,9325,9425},
    {329,320,371,358},{366,389,391},{342,345,501,353},{359,374,375,379},{392,9342,388,384}}
local function hasText(root,value)
    return find(root,function(n) return n.text==value end)
end
for row,levels in ipairs(independent) do
    for slot,level in ipairs(levels) do
        list.children[row+3]:getChildByName("btnGame"..slot).click()
        assert(request.url=="test/friendTable/current" and request.date.level==level)
        local text="独立规则 v1 场次"..level
        respond({terms=text})
        local root=g_hallMainLayer:getChildByName("friendTable")
        assert(hasText(root,text))
        tap(root,"创建牌桌")
        assert(request.url=="test/friendTable/create" and request.date.level==level)
        local s={code=12345678,level=level,version=2,seat=0,turn=0,players={8,9,10},counts={3,3,3},capacity=3}
        if level==342 or level==384 or level==388 or level==329 then
            s.hand=level==388 and {1,33} or {1,2};s.phase="CLAIM";s.actions={"chi","skip"}
            s.board={wall=15,rivers={{3},{},{}},groups={{},{},{}},discard=3,chi={s.hand}}
            respond(s)
            local first=level==329 and "1万" or level==384 and "黑A" or level==388 and "乙" or "一"
            local second=level==329 and "2万" or level==384 and "黑2" or level==388 and "孔" or "二"
            tap(root,first);tap(root,second);tap(root,"吃牌")
            assert(request.date.action=="chi" and request.date.cards==table.concat(s.hand,","))
        elseif level==315 then
            s.hand={1,2,16,17};s.phase="ARRANGE";s.actions={"split","auto"};s.board={summary="配门"}
            respond(s);tap(root,"天");tap(root,"地");tap(root,"选两张配门")
            assert(request.date.cards=="1,2")
        else
            respond({code=12345678,level=level,version=1,seat=0,phase="WAITING",players={8},capacity=3})
        end
        tap(root,"返回大厅")
        assert(not timer)
    end
end
for slot=1,2 do
    list.children[3]:getChildByName("btnGame"..slot).click()
    local root=g_hallMainLayer:getChildByName("hundredTable")
    local s={phase="OPEN",round="b1",chips=20000,minimum=10000,queue={},bankers={},totals={},own={}}
    respond(s);assert(not hasText(root,"庄对  0.00"))
    timer();s.rules="独立规则 v1 · 庄对、闲对净赔11倍";respond(s)
    assert(hasText(root,s.rules));tap(root,"闲对  0.00")
    assert(request.date.area==5 and request.date.tid==9103*65536+slot)
    respond(s);tap(root,"返回大厅")
end
print("Verified independent terms before play, regional tile selection, domino grouping and baccarat pair bets.")


-- 清空设备上的房号也能查看账号战绩、逐局翻页；历史模式不会被后台轮询覆盖。
defaults["friendTable.8.324"]=nil
list.children[1]:getChildByName("btnGame1").click()
respond({}); local root=g_hallMainLayer:getChildByName("friendTable")
tap(root,"我的战绩")
assert(request.url=="test/friendTable/history" and request.date.before==0)
local item={endedAt=1700000000,code=12345678,phase="FINISHED",points=12}
respond({rooms={item},more=true})
local historyRequest=request; timer(); assert(request==historyRequest)
tap(root,"下一页"); assert(request.date.before==12345678); respond({rooms={},more=false})
tap(root,"上一页"); respond({rooms={item},more=true})
tap(root,os.date("%Y-%m-%d %H:%M",item.endedAt).."    房号 12345678    牌桌结算    累计 +12")
assert(request.url=="test/friendTable/rounds")
respond({rounds={{round=1,points=12,outcome="SETTLED",deals=1}}})
tap(root,"第 1 局     我的积分 +12     查看牌谱")
assert(request.url=="test/friendTable/replay" and request.date.step==0)
local frame={hands={{3},{4},{5}},players={8,9,10},steps=1,step=0}
respond(frame); tap(root,"下一步"); assert(request.date.step==1)
frame.step=1; frame.move={seat=0,action="play",cards={3}}; respond(frame)
tap(root,"上一步"); assert(request.date.step==0); frame.step=0; respond(frame)
tap(root,"返回局单"); assert(request.url=="test/friendTable/rounds")
respond({rounds={{round=1,points=12,outcome="SETTLED",deals=1}}})
tap(root,"返回战绩"); assert(request.url=="test/friendTable/history" and request.date.before==0)
respond({rooms={item},more=true})

local older={endedAt=item.endedAt,code=12345677,phase="FINISHED",points=5}
local olderTitle=os.date("%Y-%m-%d %H:%M",older.endedAt).."    房号 12345677    牌桌结算    累计 +5"
tap(root,"下一页"); assert(request.date.before==item.code); respond({rooms={older},more=true})
tap(root,"下一页"); request.onFailure()
tap(root,olderTitle); assert(request.date.code==older.code)
local rounds={}
for i=1,7 do rounds[i]={round=i,points=5,outcome="SETTLED",deals=1} end
respond({rounds=rounds})
tap(root,"下一页"); respond({rounds=rounds})
local lastRound="第 7 局     我的积分 +5     查看牌谱"
tap(root,lastRound); assert(request.date.code==older.code and request.date.round==7); respond(frame)
tap(root,"返回局单"); respond({rounds=rounds}); assert(hasText(root,lastRound))
tap(root,"返回战绩"); assert(request.url=="test/friendTable/history" and request.date.before==item.code)
respond({rooms={older},more=true}); assert(hasText(root,olderTitle))
tap(root,"返回大厅")

list.children[1]:getChildByName("btnGame2").click()
local live={code=19999999,level=325,version=4,seat=0,players={8,9,10},capacity=3,
    phase="PLAY",hand={},actions={},board={summary="出牌"}}
respond(live); root=g_hallMainLayer:getChildByName("friendTable")
tap(root,"提议解散"); assert(request.date.action=="dissolveYes")
local voting={}; for k,v in pairs(live) do voting[k]=v end
voting.version=5; voting.voted=true; voting.voteCount=1; respond(voting)
tap(root,"撤回提议"); assert(request.date.action=="dissolveNo")
tap(root,"返回大厅")

local function openServicesPanel()
    if ui.openServices then
        ui.openServices(g_hallMainLayer)
    else
        list.children[3]:getChildByName("btnGame4").click()
    end
    return assert(g_hallMainLayer:getChildByName("hallServices"))
end

if ui.openServices then
    -- 更多游戏仅保留游戏玩法，非游戏功能统一从大厅服务入口打开。
    assert(not hasText(list,"兑换筹码") and not hasText(list,"奖池报名") and not hasText(list,"大厅服务"))
end

local function openWallet()
    if ui.openServices then
        local services = openServicesPanel()
        tap(services,"兑换筹码")
    else
        list.children[1]:getChildByName("btnGame4").click()
    end
    return g_hallMainLayer:getChildByName("chipPurchase")
end
root=openWallet()
find(root,function(n) return n.hint=="筹码数量" end).text="100"
tap(root,"核对金额"); tap(root,"确认兑换")
local original=request.date.requestId
assert(request.url=="test/wallet/purchaseChips" and request.date.chips==100)
request.onFailure(); tap(root,"返回大厅"); root=openWallet(); tap(root,"确认原订单")
assert(request.date.requestId==original and request.date.chips==100)
respond({requestId=original,chips=100}); tap(root,"返回大厅"); root=openWallet()
assert(find(root,function(n) return n.hint=="筹码数量" end))
tap(root,"返回大厅")
print("Verified account history, replay navigation, dissolution and persistent purchase confirmation.")

-- 后端开户主收益后，只有玩家主动填写且经核实的活动会加入订单；断线重登不重新计算归属。
local function review(chips)
    root=openWallet()
    find(root,function(n) return n.hint=="筹码数量" end).text=tostring(chips)
    tap(root,"核对金额")
    assert(request.url==HttpAddr.."/wallet/chipRebateQuote" and not request.date.rebateActivityId)
end
review(100);respond({enabled=false,ratePercent=0,feeGold=20,rebateGold=0})
assert(not hasText(root,"指定房主"));tap(root,"确认兑换")
assert(not request.date.rebateActivityId and not request.date.expectedRebateGold)
respond({requestId=request.date.requestId,chips=100});tap(root,"返回大厅")
-- 开关开启但 2 金币手续费的 25% 不足一个整金币时，沿用普通兑换。
review(10);respond({enabled=true,ratePercent=25,feeGold=2,rebateGold=0})
assert(not hasText(root,"指定房主"))
tap(root,"确认兑换")
local low=request.date
assert(request.url==HttpAddr.."/wallet/purchaseChips" and not low.rebateOwnerId and not low.rebateActivityId and not low.expectedRebateGold)
request.onFailure();tap(root,"返回大厅");root=openWallet();tap(root,"确认原订单")
assert(request.date.requestId==low.requestId and request.date.chips==10 and not request.date.rebateActivityId)
respond({requestId=low.requestId,chips=10});tap(root,"返回大厅")
-- 基础报价可返利，指定活动的新报价却为零，不能落盘或提交零额归属。
review(20);respond({enabled=true,ratePercent=25,feeGold=4,rebateGold=0,recentRooms={{rebateActivityId=8}}})
tap(root,"指定房主");tap(root,"活动 8")
respond({enabled=true,ratePercent=25,feeGold=4,rebateGold=0,rebateActivityId=8,rebateOwnerId=99})
assert(hasText(root,"本笔房主收益为 0 金币，请重新核对普通兑换") and not hasText(root,"更换活动") and not hasText(root,"指定房主"))
assert(request.url==HttpAddr.."/wallet/chipRebateQuote" and defaults:getStringForKey("chipPurchase.8","")=="")
tap(root,"确认兑换");assert(not request.date.rebateActivityId and not request.date.rebateOwnerId and not request.date.expectedRebateGold)
respond({requestId=request.date.requestId,chips=20});tap(root,"返回大厅")
review(105)
local offer={enabled=true,ratePercent=25,feeGold=21,rebateGold=0,recentRooms={{rebateActivityId=72,rebateOwnerId=123,ownerName="房主甲"}}}
respond(offer);tap(root,"指定房主")
local function enterActivity(id)
    find(root,function(n) return n.hint=="302 活动号" end).text=id
    tap(root,"核对房主")
    assert(request.url==HttpAddr.."/wallet/chipRebateQuote" and request.date.chips==105 and request.date.rebateActivityId==tonumber(id))
end
enterActivity("7");request.callBack({netData={returnCode="1",error="请指定已共同结算的活动"}})
assert(hasText(root,"请指定已共同结算的活动") and not hasText(root,"确认兑换"))
enterActivity("71")
local delayed=request;tap(root,"普通兑换");delayed.callBack({netData={returnCode="0",data=offer}})
assert(hasText(root,"指定房主") and not hasText(root,"更换活动"))
tap(root,"指定房主");tap(root,"活动 72")
assert(request.date.rebateActivityId==72)
respond({enabled=true,ratePercent=25,feeGold=21,rebateGold=5,rebateActivityId=72,rebateOwnerId=123,ownerName="房主甲"})
assert(hasText(root,"手续费 21 金币的 25% 计给房主，本笔收益 5 金币"))
tap(root,"确认兑换")
local selected=request.date
assert(selected.rebateActivityId==72 and selected.rebateOwnerId==123 and selected.expectedRebateGold==5)
request.onFailure();tap(root,"返回大厅");token="session-after-relogin";root=openWallet()
assert(hasText(root,"302 活动 72    房主 房主甲（123）") and not hasText(root,"更换活动"))
tap(root,"确认原订单")
for k,v in pairs(selected) do assert(request.date[k]==v) end
respond({requestId=selected.requestId,chips=105,rebateActivityId=72,rebateOwnerId=123,rebateGold=6})
assert(hasText(root,"确认原订单"))
tap(root,"确认原订单")
respond({requestId=selected.requestId,chips=105,rebateActivityId=72,rebateOwnerId=123,rebateGold=5})
assert(hasText(root,"本笔已兑换 105 筹码，房主收益 5 金币"))
tap(root,"返回大厅")
print("Verified opt-in 302 owner rebate quotes, changed activity, regular purchases and receipt replay.")

-- 驱动实际入口，覆盖同玩法不同活动、断网和返回后迟到的回包。
if ui.openServices then
    local services = openServicesPanel()
    tap(services,"奖池报名")
else
    list.children[3]:getChildByName("btnGame3").click()
end
local awards=assert(g_hallMainLayer:getChildByName("awardPools"))
local pool={poolId="17",gameId="302",title="周末牛牛",endsAt="2026-12-01 12:30",enrolled=0}
respond({pools={pool},hasMore=true})
tap(awards,"报名")
assert(request.url=="test/game/applyGameAwardPool" and request.date.poolId=="17" and request.date.gameId=="302")
request.onFailure()
tap(awards,"刷新")
respond({pools={pool},hasMore=true})
tap(awards,"报名")
respond("报名成功")
assert(find(awards,function(n) return n.text=="已报名" end))
tap(awards,"下一页")
assert(request.date.before=="17")
respond({pools={},hasMore=false})
tap(awards,"上一页")
assert(request.date.before=="0")
tap(awards,"返回大厅")
respond({pools={},hasMore=false})
local opened=0
SafeBoxScene_filePath="test.SafeBox"
package.loaded[SafeBoxScene_filePath]={showScene=function() opened=opened+1 end}
local services=openServicesPanel()
tap(services,"保险柜")
assert(opened==1 and not g_hallMainLayer:getChildByName("hallServices"))
print("Verified award registration, pagination, retry and hall services entry.")

-- 验证百人桌后台 2 秒轮询进行中不阻塞玩家实时下注，且迟到轮询回包不会覆盖下注状态
list.children[2]:getChildByName("btnGame1").click()
local hState={phase="OPEN",round="r-poll-1",chips=50000,minimum=10000,queue={},bankers={},totals={0,0,0},own={0,0,0}}
respond(hState)
local hRoot=assert(g_hallMainLayer:getChildByName("hundredTable"))
timer()
local bgPoll=request
assert(bgPoll.url=="test/hundredTable/state")
tap(hRoot,"龙  0.00")
local liveBet=request
assert(liveBet~=bgPoll and liveBet.url=="test/hundredTable/bet" and liveBet.date.area==1 and liveBet.date.chips==100)
-- 后台旧轮询先报错或迟到回包，不得覆盖正在确认的下注单
bgPoll.onFailure()
bgPoll.callBack({netData={returnCode="0",data={phase="OPEN",round="r-poll-1",chips=50000,minimum=10000,queue={},bankers={},totals={0,0,0},own={0,0,0}}}})
request=liveBet
respond({phase="OPEN",round="r-poll-1",chips=49900,minimum=10000,queue={},bankers={},totals={100,0,0},own={100,0,0}})
assert(USER_INFO.chips==49900)
tap(hRoot,"返回大厅")

-- 验证筹码部分/全额幂等兑回：断网保留同一 requestId 重试并同步金币与筹码余额
USER_INFO.chips=2500; USER_INFO.gold=1000
local wRoot=openWallet()
tap(wRoot,"筹码兑回金币")
find(wRoot,function(n) return n.hint=="兑回筹码数" end).text="800"
tap(wRoot,"确认兑回")
local redeemReqId=assert(request.date.requestId)
assert(request.url=="test/wallet/redeemChips" and request.date.chips==800)
request.onFailure()
tap(wRoot,"返回大厅")
wRoot=openWallet()
tap(wRoot,"确认原兑回单")
assert(request.url=="test/wallet/redeemChips" and request.date.requestId==redeemReqId and request.date.chips==800)
respond({redeemedChips=800,chipsAfter=1700,goldAfter=1800})
assert(USER_INFO.chips==1700 and USER_INFO.gold==1800 and defaults:getStringForKey("chipRedeem.8","")=="")
tap(wRoot,"返回大厅")

-- 验证好友桌牌局结束自动清理本地挂起房号（不残留失效「查看上桌」）以及独立规则延迟到达后自动继续开桌
list.children[4]:getChildByName("btnGame1").click()
assert(request.url=="test/friendTable/current" and request.date.level==317)
respond({}) -- 首次规则暂空
local fRoot=assert(g_hallMainLayer:getChildByName("friendTable"))
tap(fRoot,"创建牌桌")
assert(request.url=="test/friendTable/current" and request.date.level==317)
respond({terms="独立规则 v1 · 金花延迟到达"})
assert(request.url=="test/friendTable/create" and request.date.level==317)
respond({code=87654321,level=317,version=1,seat=0,players={8,9,10},capacity=3,phase="WAITING"})
assert(defaults:getIntegerForKey("friendTable.8.317",0)==87654321)
timer()
respond({code=87654321,level=317,version=2,seat=0,players={8,9,10},capacity=3,phase="FINISHED",points={6,-3,-3},board={}})
assert(defaults:getIntegerForKey("friendTable.8.317",0)==0)
tap(fRoot,"返回开桌")
assert(not hasText(fRoot,"查看上桌"))
tap(fRoot,"返回大厅")
print("Verified hundred-table bet during background poll, idempotent partial chip redemption, finished room cleanup and deferred rule creation.")

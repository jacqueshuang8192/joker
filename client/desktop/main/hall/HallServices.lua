-- 纯 Java 大厅的玩家服务入口，复用已有功能页面和好友桌控件。
local M = {}

local function panel(parent, name, title, ui)
    if not parent or parent:getChildByName(name) then return end
    local size = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
    local root = ui.box(parent,size.width,size.height,0,0,ui.rail)
    root:setName(name)
    root:setLocalZOrder(1200)
    root:setTouchEnabled(true)
    local scale = math.min(size.width / 960, size.height / 540)
    local stage = ui.box(root,960,540,(size.width-960*scale)/2,(size.height-540*scale)/2,ui.felt)
    stage:setScale(scale)
    ui.label(stage,title,160,500,30,ui.gold)
    ui.button(stage,"返回大厅",125,44,866,505,function() root:removeFromParent() end)
    return root, stage
end

function M.services(parent, ui)
    local root, stage = panel(parent,"hallServices","大厅服务",ui)
    if not root then return end
    local pages = {
        {"保险柜",SafeBoxScene_filePath,"showScene"},
        {"领取收益",GetMoneyScene_filePath,"showScene"},
        {"房卡转赠",Gift_filePath,"showGiftScene",1},
        {"积分商城",Marketce_filePath,"showMarketScene"},
        {"任务奖励",MissionScene_filePath,"showScene"},
        {"好友推荐",Recommend_filePath,"showView"},
        {"代理服务","hall.scene.market.AgentEnrollment","showScene"},
        {"在线客服",function() require("hall.HallSupport").open(parent,ui,"chat") end},
        {"提交工单",function() require("hall.HallSupport").open(parent,ui,"submit") end},
    }
    for i,page in ipairs(pages) do
        ui.button(stage,page[1],225,76,196+((i-1)%3)*284,332-math.floor((i-1)/3)*130,function()
            root:removeFromParent()
            if type(page[2]) == "function" then
                page[2]()
            else
                local view = require(page[2])
                view[page[3]](view,page[4])
            end
        end)
    end
end

function M.awards(parent, ui)
    local root, stage = panel(parent,"awardPools","奖池活动",ui)
    if not root then return end
    local content = ui.box(stage,920,385,20,65,ui.felt)
    local message = ui.label(stage,"",480,28,18,ui.gold)
    local cursors = {"0"}
    local alive, busy = true, false
    local refresh, render
    root:registerScriptHandler(function(event) if event=="exit" then alive=false end end)

    local function request(path, form, done)
        if busy or not alive then return end
        busy = true
        cct.createHttRq({url=HttpAddr..path, date=form, type_="POST", isshowfailTip=false,
            onFailure=function()
                busy=false
                if alive then message:setString("网络异常，请刷新查看报名状态") end
            end,
            callBack=function(reply)
                busy=false
                if not alive then return end
                local ok,res=pcall(json.decode,reply and reply.netData)
                if not ok or type(res)~="table" then
                    message:setString("回执读取失败，请刷新")
                elseif tostring(res.returnCode)~="0" then
                    message:setString(res.error or "请求失败，请刷新")
                else
                    done(res.data)
                end
            end})
    end

    refresh=function(cursor,page)
        request("/game/awardPools",{before=cursor},function(data)
            cursors[page]=cursor
            while #cursors>page do table.remove(cursors) end
            message:setString("")
            render(data)
        end)
    end

    render=function(data)
        content:removeAllChildren()
        local pools = (type(data)=="table" and type(data.pools)=="table") and data.pools or {}
        if #pools==0 then ui.label(content,"当前没有开放报名的活动",460,225,23) end
        for i,pool in ipairs(pools) do
            local y=345-(i-1)*78
            local title=ui.label(content,tostring(pool.title or "赛事活动"),12,y,24,ui.gold)
            title:setAnchorPoint(cc.p(0,0.5))
            title:setContentSize(cc.size(630,32))
            local detail=ui.label(content,"玩法 "..tostring(pool.gameId or "-").."    截止 "..tostring(pool.endsAt or "待定"),12,y-30,18)
            detail:setAnchorPoint(cc.p(0,0.5))
            if tonumber(pool.enrolled)==1 then
                ui.label(content,"已报名",820,y-10,21)
            else
                ui.button(content,"报名",128,45,820,y-10,function()
                    request("/game/applyGameAwardPool",{poolId=pool.poolId,gameId=pool.gameId},function()
                        pool.enrolled=1
                        render(data)
                        message:setString("报名成功")
                    end)
                end,true)
            end
        end
        local page=#cursors
        if page>1 then ui.button(content,"上一页",110,38,300,28,function() refresh(cursors[page-1],page-1) end) end
        if type(data)=="table" and data.hasMore and #pools>0 and pools[#pools].poolId then
            ui.button(content,"下一页",110,38,620,28,function() refresh(pools[#pools].poolId,page+1) end)
        end
    end
    ui.button(stage,"刷新",100,42,717,505,function() refresh(cursors[#cursors],#cursors) end)
    refresh("0",1)
end

return M

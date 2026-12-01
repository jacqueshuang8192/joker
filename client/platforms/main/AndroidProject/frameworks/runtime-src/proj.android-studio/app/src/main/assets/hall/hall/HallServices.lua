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
    local frame = ui.box(root,964,544,(size.width-964*scale)/2,(size.height-544*scale)/2,ui.theme.line)
    frame:setScale(scale)
    local stage = ui.box(frame,960,540,2,2,ui.felt)
    ui.stageHeader(stage,title)
    ui.button(stage,"返回大厅",125,44,866,508,function() root:removeFromParent() end)
    return root, stage
end

local function serviceCard(tray, ui, x, y, w, h, title, subtitle, iconName, accentColor, action)
    local card = ui.box(tray, w, h, x, y, ui.theme.paperEdge)
    local fill = ui.box(card, w - 2, h - 2, 1, 1, ui.theme.paper)
    ui.box(card, w - 12, 1, 6, h - 3, ui.theme.field):setTouchEnabled(false)
    ui.box(card, 4, h - 18, 6, 9, accentColor):setTouchEnabled(false)
    if ccui and ccui.ImageView and ccui.ImageView.create and iconName then
        local icon = ccui.ImageView:create("hall/res/qiangyun/service/" .. iconName .. ".png")
        if icon then
            icon:ignoreContentAdaptWithSize(false)
            icon:setContentSize(cc.size(34, 34))
            icon:setPosition(w / 2, h - 28)
            icon:setTouchEnabled(false)
            card:addChild(icon, 2)
        end
    end
    local titleLbl = ui.label(card, title, w / 2, 42, 19, ui.theme.ink)
    titleLbl:setTouchEnabled(false)
    if subtitle and subtitle ~= "" then
        local subLbl = ui.label(card, subtitle, w / 2, 19, 13, ui.theme.muted)
        subLbl:setTouchEnabled(false)
    end
    card:setTouchEnabled(true)
    card:addTouchEventListener(function(sender, event)
        local touch = ccui.TouchEventType
        local down = event == touch.began or (event == touch.moved and sender:isHighlighted())
        fill:setBackGroundColor(down and ui.theme.paperAlt or ui.theme.paper)
    end)
    card:addClickEventListener(action)
    return card
end

function M.services(parent, ui)
    local root, stage = panel(parent,"hallServices","大厅服务",ui)
    if not root then return end
    local groups={
        {title="账户与资产",accent=ui.theme.accent,pages={
            {"兑换筹码","金币换筹码","chips",function() require("hall.ChipPurchase").open(parent,ui) end},
            {"保险柜","资产存取","safebox",SafeBoxScene_filePath,"showScene"},
            {"领取收益","收益与账单","income",GetMoneyScene_filePath,"showScene"},
            {"房卡转赠","好友转房卡","gift",Gift_filePath,"showGiftScene",1},
            {"积分商城","积分兑好礼","market",Marketce_filePath,"showMarketScene"},
            {"账号安全","用户名与微信","account",function() require("hall.login.AccountSecurityView").openAccountCenter(parent) end}
        }},
        {title="活动与服务",accent=ui.theme.line,pages={
            {"奖池报名","赛事活动报名","award",function() M.awards(parent,ui) end},
            {"任务奖励","活跃领福利","mission",MissionScene_filePath,"showScene"},
            {"好友推荐","邀约绑码礼","recommend",Recommend_filePath,"showView"},
            {"代理服务","代理资格申请","agent","hall.scene.market.AgentEnrollment","showScene"}
        }}
    }
    -- 两组服务各占一行卡片槽，附图标与副标题，点击后关闭面板并进入对应服务。
    for i,group in ipairs(groups) do
        local trayFrame = ui.box(stage,906,204,27,246-(i-1)*220,ui.theme.darkEdge)
        local tray = ui.box(trayFrame,904,202,1,1,ui.rail)
        ui.box(tray,4,22,18,158,group.accent):setTouchEnabled(false)
        ui.label(tray,group.title,32,169,22,ui.gold):setAnchorPoint(cc.p(0,0.5))
        ui.label(tray,tostring(#group.pages).." 项服务",884,169,15,ui.theme.lightMuted):setAnchorPoint(cc.p(1,0.5))
        ui.box(tray,864,1,20,144,ui.theme.darkEdge):setTouchEnabled(false)
        local gap=10
        local width=(864-(#group.pages-1)*gap)/#group.pages
        for j,page in ipairs(group.pages) do
            local cx = 20 + (j-1)*(width+gap)
            serviceCard(tray, ui, cx, 18, width, 112, page[1], page[2], page[3], group.accent, function()
                root:removeFromParent()
                if type(page[4]) == "function" then
                    page[4]()
                else
                    local view=require(page[4])
                    view[page[5]](view,page[6])
                end
            end)
        end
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
                local ok,res=pcall(json.decode,reply.netData)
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
        message:setString("正在加载活动…")
        request("/game/awardPools",{before=cursor},function(data)
            cursors[page]=cursor
            while #cursors>page do table.remove(cursors) end
            message:setString("")
            render(data)
        end)
    end

    render=function(data)
        content:removeAllChildren()
        if #data.pools==0 then ui.label(content,"当前没有开放报名的活动",460,225,23) end
        for i,pool in ipairs(data.pools) do
            local y=345-(i-1)*78
            local rowFrame = ui.box(content,904,68,8,y-44,ui.theme.darkEdge)
            local rowBody = ui.box(rowFrame,902,66,1,1,ui.rail)
            ui.box(rowBody,4,46,8,10,ui.gold):setTouchEnabled(false)
            local title=ui.label(rowBody,pool.title,24,44,23,ui.gold)
            title:setAnchorPoint(cc.p(0,0.5))
            title:setContentSize(cc.size(630,30))
            local detail=ui.label(rowBody,"玩法 "..pool.gameId.."    截止 "..pool.endsAt,24,18,17,ui.theme.lightMuted)
            detail:setAnchorPoint(cc.p(0,0.5))
            if tonumber(pool.enrolled)==1 then
                ui.label(rowBody,"已报名",816,33,20,ui.gold)
            else
                ui.button(rowBody,"报名",128,44,816,33,function()
                    request("/game/applyGameAwardPool",{poolId=pool.poolId,gameId=pool.gameId},function()
                        pool.enrolled=1
                        render(data)
                        message:setString("报名成功")
                    end)
                end,"primary")
            end
        end
        local page=#cursors
        if page>1 then ui.button(content,"上一页",110,38,300,28,function() refresh(cursors[page-1],page-1) end) end
        if data.hasMore then
            ui.button(content,"下一页",110,38,620,28,function() refresh(data.pools[#data.pools].poolId,page+1) end)
        end
    end
    ui.button(stage,"刷新",100,42,717,508,function() refresh(cursors[#cursors],#cursors) end)
    refresh("0",1)
end

return M

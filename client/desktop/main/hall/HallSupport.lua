-- 强运客服与工单中心入口壳层：
-- 对外提供 fetchSummary（大厅顶栏未读红点同步）与 open（三页签弹窗调度与轮询生命周期管理）；
-- 具体网络/控件工具、在线客服对话流、工单提交与工单详情已拆分至 hall/support/ 子模块。
local api = require("hall.support.SupportApi")
local chatTabMod = require("hall.support.SupportChatTab")
local ticketTabsMod = require("hall.support.SupportTicketTabs")

local M = {}

-- 供大厅顶栏与服务页拉取客服配置摘要与未读红点计数
function M.fetchSummary(owner, callback)
    api.sendRequest(owner, "GET", "/support/summary", nil, function(data, err)
        if data and USER_INFO then
            USER_INFO.supportUnread = tonumber(data.totalUnread) or 0
            USER_INFO.supportChatUnread = tonumber(data.chatUnread) or 0
            USER_INFO.supportTicketUnread = tonumber(data.ticketUnread) or 0
        end
        if callback then callback(data, err) end
    end)
end

-- 创建客服中心初始会话状态
local function createInitialState(initialTab, opts)
    return {
        tab = (initialTab == "submit" or initialTab == "tickets") and initialTab or "chat",
        config = {
            enabled = true,
            onlineChatEnabled = true,
            ticketEnabled = true,
            serviceTitle = "客服中心",
            serviceHours = "每日 09:00 - 24:00",
            welcomeMessage = "您好，欢迎联系强运在线客服！请直接发送您遇到的问题，或切换至「提交工单」发起正式处理。",
            offlineMessage = "当前在线客服暂忙，请直接留言或提交工单，客服上线后将第一时间回复您。",
            contactHint = "",
            externalUrl = "",
            quickQuestions = {},
        },
        chatUnread = 0,
        ticketUnread = 0,
        timeline = {},
        seenMsgIds = {},
        initialHistoryLoaded = false,
        lastMsgId = 0,
        chatLoading = false,
        chatSending = false,
        sessionStatus = "none",
        tickets = {},
        ticketFilter = "all",
        ticketLoading = false,
        selectedTicket = nil,
        selectedEvents = {},
        scrollTicketBottom = false,
        submitCategory = opts.category or api.CATEGORIES[1],
        submitRoomKind = opts.prefillRoomKind or opts.roomKind or "friend",
        submitBusy = false,
    }
end

-- 打开客服中心弹窗；initialTab 可选 "chat" / "submit" / "tickets"
function M.open(parent, ui, initialTab, opts)
    opts = opts or {}
    local host = parent or (SCENENOW and SCENENOW.scene)
    if not host or host:getChildByName("hallSupportCenter") then return end

    ui = api.ensureUi(ui)
    local skin = api.loadSkin()
    local size = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
    local root = ui.box(host, size.width, size.height, 0, 0, ui.rail)
    root:setName("hallSupportCenter")
    root:setLocalZOrder(1240)
    root:setBackGroundColorOpacity(204)
    root:setTouchEnabled(true)

    -- 弹窗存活标记与在线聊天定时轮询句柄管理
    local alive = true
    local pollTimerId = nil
    local function stopPolling()
        if pollTimerId and cc and cc.Director and cc.Director.getInstance then
            local ok, sched = pcall(function() return cc.Director:getInstance():getScheduler() end)
            if ok and sched and sched.unscheduleScriptEntry then
                pcall(function() sched:unscheduleScriptEntry(pollTimerId) end)
            end
        end
        pollTimerId = nil
    end

    local function dismiss()
        alive = false
        stopPolling()
        if not (tolua and tolua.isnull and tolua.isnull(root)) then
            root:removeFromParent()
        end
        if opts.onClose then opts.onClose() end
        if g_hallMainLayer and g_hallMainLayer.refreshSupportUnread then
            pcall(function() g_hallMainLayer:refreshSupportUnread() end)
        end
    end

    if root.registerScriptHandler then
        root:registerScriptHandler(function(event)
            if event == "exit" then
                alive = false
                stopPolling()
            end
        end)
    end
    root:addTouchEventListener(function(_, event)
        if event == ccui.TouchEventType.ended then dismiss() end
    end)

    -- 主弹窗底板（按设计分辨率等比适配宽屏与小屏）
    local w, h = 980, 616
    local scale = math.min((size.width - 36) / w, (size.height - 28) / h)
    local stage = api.createSurface(root, "panel", w, h, size.width / 2, size.height / 2, cc.p(0.5, 0.5), 2)
    if not stage then
        local frame = ui.box(root, w + 4, h + 4, (size.width - (w + 4) * scale) / 2,
            (size.height - (h + 4) * scale) / 2, ui.theme.line)
        frame:setScale(scale)
        stage = ui.box(frame, w, h, 2, 2, ui.felt)
    else
        stage:setScale(scale)
    end
    stage:setTouchEnabled(true)

    -- 顶部标题栏：人工服务时间、居中标题、刷新按钮与关闭按钮
    local headerH = 66
    if skin.attachHeader then skin.attachHeader(stage, headerH) end
    local headerY = h - 5 - headerH / 2
    local titleLbl = ui.label(stage, "客服中心", w / 2, headerY, 30, ui.gold)
    if titleLbl.setFontName then titleLbl:setFontName(ui.theme.titleFont) end
    titleLbl:setTouchEnabled(false)

    local hoursLbl = ui.label(stage, "人工服务：每日 09:00 - 24:00", 30, headerY, 15, ui.theme.lightMuted)
    hoursLbl:setAnchorPoint(cc.p(0, 0.5))
    hoursLbl:setTouchEnabled(false)

    if ccui and ccui.Button and ccui.Button.create and skin.closeButton then
        local closeBtn = ccui.Button:create()
        closeBtn:setName("btnClose")
        skin.closeButton(closeBtn, 44)
        closeBtn:setPosition(w - 38, headerY)
        closeBtn:setTouchEnabled(true)
        closeBtn:addClickEventListener(dismiss)
        stage:addChild(closeBtn, 30)
    else
        ui.button(stage, "关闭", 96, 40, w - 74, headerY, dismiss)
    end

    local state = createInitialState(initialTab, opts)
    local bodyW, bodyH = w - 56, 464
    local bodyHost = ui.box(stage, bodyW, bodyH, 28, 22, ui.felt)
    bodyHost:setBackGroundColorOpacity(0)
    bodyHost:setTouchEnabled(false)

    -- 三页签导航条（在线客服 / 提交工单 / 我的工单）
    local tabBarY = 514
    local tabButtons = {}
    local tabDefs = {
        {key = "chat", base = "在线客服", x = 114, w = 164},
        {key = "submit", base = "提交工单", x = 290, w = 164},
        {key = "tickets", base = "我的工单", x = 466, w = 164},
    }

    local function updateTabCaptions()
        for _, def in ipairs(tabDefs) do
            local btn = tabButtons[def.key]
            if btn then
                local suffix = ""
                if def.key == "chat" and state.chatUnread > 0 then
                    suffix = " (" .. tostring(state.chatUnread) .. ")"
                elseif def.key == "tickets" and state.ticketUnread > 0 then
                    suffix = " (" .. tostring(state.ticketUnread) .. ")"
                end
                if skin.pill then
                    skin.pill(btn, state.tab == def.key, def.base .. suffix)
                else
                    btn:setTitleText(def.base .. suffix)
                    if btn.setTitleColor then
                        btn:setTitleColor(state.tab == def.key and ui.gold or ui.theme.paper)
                    end
                end
            end
        end
    end

    local globalStatus = ui.label(stage, "", w - 134, tabBarY, 14, ui.theme.lightMuted)
    globalStatus:setAnchorPoint(cc.p(1, 0.5))

    local function setGlobalStatus(text, isError)
        if alive and globalStatus and not (tolua and tolua.isnull and tolua.isnull(globalStatus)) then
            globalStatus:setColor(isError and ui.theme.accent or ui.theme.lightMuted)
            globalStatus:setString(text or "")
        end
    end

    local function applyConfig(cfg)
        if type(cfg) ~= "table" then return end
        state.config = cfg
        titleLbl:setString(state.config.serviceTitle or "客服中心")
        hoursLbl:setString("人工服务：" .. tostring(state.config.serviceHours or "每日 09:00 - 24:00"))
    end

    local switchTab, renderCurrentTab, startSupportPolling, chatTab, ticketTabs

    -- 构造共享上下文注入各业务页签模块
    local ctx = {
        root = root,
        bodyHost = bodyHost,
        bodyWidth = bodyW,
        bodyHeight = bodyH,
        ui = ui,
        skin = skin,
        opts = opts,
        state = state,
        isAlive = function() return alive end,
        setGlobalStatus = setGlobalStatus,
        updateTabCaptions = updateTabCaptions,
        applyConfig = applyConfig,
        switchTab = function(nextTab) switchTab(nextTab) end,
        renderCurrentTab = function() renderCurrentTab() end,
        startSupportPolling = function() if startSupportPolling then startSupportPolling() end end,
    }
    chatTab = chatTabMod.create(ctx)
    ticketTabs = ticketTabsMod.create(ctx)

    local ticketPollTick = 0
    startSupportPolling = function()
        stopPolling()
        ticketPollTick = 0
        if not (cc and cc.Director and cc.Director.getInstance) then return end
        local ok, sched = pcall(function() return cc.Director:getInstance():getScheduler() end)
        if ok and sched and sched.scheduleScriptFunc then
            pollTimerId = sched:scheduleScriptFunc(function()
                if not alive or (tolua and tolua.isnull and tolua.isnull(root)) then stopPolling(); return end
                if state.tab == "chat" then
                    chatTab.load(true)
                elseif state.tab == "tickets" and state.selectedTicket and state.selectedTicket.state == "open" then
                    ticketPollTick = ticketPollTick + 1
                    if ticketPollTick >= 3 then
                        ticketPollTick = 0
                        ticketTabs.loadDetail(state.selectedTicket.id, true)
                    end
                end
            end, 3.5, false)
        end
    end

    renderCurrentTab = function()
        updateTabCaptions()
        if state.tab == "chat" then
            chatTab.render()
            startSupportPolling()
        elseif state.tab == "submit" then
            stopPolling()
            ticketTabs.renderSubmit()
        else
            startSupportPolling()
            if state.selectedTicket then
                ticketTabs.renderDetail()
            else
                ticketTabs.renderList()
            end
        end
    end

    switchTab = function(nextTab)
        if state.tab == nextTab and not (nextTab == "tickets" and state.selectedTicket) then return end
        state.tab = nextTab
        if nextTab ~= "tickets" then
            state.selectedTicket = nil
        end
        setGlobalStatus("")
        renderCurrentTab()
        if nextTab == "chat" then
            chatTab.load(false)
        elseif nextTab == "tickets" then
            ticketTabs.loadList()
        end
    end

    for _, def in ipairs(tabDefs) do
        tabButtons[def.key] = api.makePillButton(stage, "tab_" .. def.key, def.base, def.w, 40,
            def.x, tabBarY, state.tab == def.key, function() switchTab(def.key) end)
    end

    -- 顶栏手动刷新按钮：按当前所处页签定向刷新对应数据，并明确给出状态反馈
    ui.button(stage, "刷新", 88, 36, w - 118, headerY, function()
        setGlobalStatus("正在刷新…")
        if state.tab == "chat" then
            chatTab.load(false)
        elseif state.tab == "tickets" then
            if state.selectedTicket then
                ticketTabs.loadDetail(state.selectedTicket.id)
            else
                ticketTabs.loadList()
            end
        else
            M.fetchSummary(root, function(summary)
                if not alive then return end
                if summary then
                    applyConfig(summary)
                    ticketTabs.renderSubmit()
                    setGlobalStatus("已刷新 " .. os.date("%H:%M:%S"))
                else
                    setGlobalStatus("刷新失败，请稍后重试", true)
                end
            end)
        end
    end)

    -- 首次打开：先渲染首屏骨架，再并发同步摘要配置与当前页业务数据
    renderCurrentTab()
    M.fetchSummary(root, function(summary)
        if not alive or not summary then return end
        local prevTicketEnabled = state.config.ticketEnabled
        applyConfig(summary)
        state.chatUnread = tonumber(summary.chatUnread) or 0
        state.ticketUnread = tonumber(summary.ticketUnread) or 0
        updateTabCaptions()
        if state.tab == "submit" and prevTicketEnabled ~= state.config.ticketEnabled then
            ticketTabs.renderSubmit()
        end
    end)
    if state.tab == "chat" then
        chatTab.load(false)
    elseif state.tab == "tickets" then
        ticketTabs.loadList()
    end
end

return M

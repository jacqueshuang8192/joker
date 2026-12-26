-- 客服中心「提交工单」与「我的工单」页签模块：
-- 负责工单提交表单校验与幂等提单、我的工单状态筛选列表、详情时间线展示以及玩家补充回复。
local api = require("hall.support.SupportApi")

local M = {}

-- 创建工单相关页签控制器，绑定到客服中心弹窗上下文 ctx
function M.create(ctx)
    local state = ctx.state
    local ui = ctx.ui
    local skin = ctx.skin
    local opts = ctx.opts
    local bw, bh = ctx.bodyWidth, ctx.bodyHeight
    local COLORS = api.COLORS

    local renderDetail, renderList, loadList, loadDetail
    local activeReplyField = nil

    -- ==================== Tab 2: 提交工单 ====================
    local function renderSubmit()
        ctx.bodyHost:removeAllChildren()
        local tray = api.createSurface(ctx.bodyHost, "inset", bw, bh - 6, 0, 6, cc.p(0, 0), 1)
        if not tray then tray = ui.box(ctx.bodyHost, bw, bh - 6, 0, 6, ui.rail) end

        if not state.config.ticketEnabled then
            ui.label(tray, "当前暂未开放自助提交工单，请使用在线客服咨询。", bw / 2, bh / 2, 22, ui.gold)
            return
        end

        -- 1. 问题类型选择胶囊
        local catLbl = ui.label(tray, "问题类型 *", 26, bh - 34, 18, ui.gold)
        catLbl:setAnchorPoint(cc.p(0, 0.5))
        local catPills = {}
        local function refreshCatPills()
            for _, cat in ipairs(api.CATEGORIES) do
                local btn = catPills[cat]
                if btn then
                    local isActive = state.submitCategory == cat
                    if skin.pill then
                        skin.pill(btn, isActive, cat)
                    elseif btn.setTitleColor then
                        btn:setTitleColor(isActive and ui.gold or ui.theme.paper)
                    end
                end
            end
        end
        local startX = 136
        for i, cat in ipairs(api.CATEGORIES) do
            local pw = 118
            local px = startX + (i - 1) * (pw + 10) + pw / 2
            catPills[cat] = api.makePillButton(tray, "cat_" .. i, cat, pw, 36, px, bh - 34,
                state.submitCategory == cat, function()
                    state.submitCategory = cat
                    refreshCatPills()
                end)
        end

        -- 2. 工单标题与联系方式
        ui.label(tray, "工单标题", 26, bh - 92, 17, ui.theme.paper):setAnchorPoint(cc.p(0, 0.5))
        local titleField, setTitleText = api.makeEditBox(tray, ui, 118, bh - 114, 336, 44,
            "简述问题（选填，如：兑换码核销）", 100, false)
        if opts.prefillTitle then setTitleText(opts.prefillTitle) end

        ui.label(tray, "联系方式", 478, bh - 92, 17, ui.theme.paper):setAnchorPoint(cc.p(0, 0.5))
        local contactField, setContactText = api.makeEditBox(tray, ui, 570, bh - 114, 328, 44,
            "微信号或手机号（选填，方便回访）", 64, false)

        -- 3. 关联牌桌类型与编号（选填）
        ui.label(tray, "关联牌桌", 26, bh - 156, 17, ui.theme.paper):setAnchorPoint(cc.p(0, 0.5))
        local rkPills = {}
        local function refreshRkPills()
            for _, rk in ipairs(api.ROOM_KINDS) do
                local btn = rkPills[rk.key]
                if btn then
                    local isActive = state.submitRoomKind == rk.key
                    if skin.pill then
                        skin.pill(btn, isActive, rk.label)
                    elseif btn.setTitleColor then
                        btn:setTitleColor(isActive and ui.gold or ui.theme.paper)
                    end
                end
            end
        end
        local rkX = 118
        for _, rk in ipairs(api.ROOM_KINDS) do
            local rw = rk.key == "douniu" and 120 or 98
            rkPills[rk.key] = api.makePillButton(tray, "rk_" .. rk.key, rk.label, rw, 36, rkX + rw / 2, bh - 156,
                state.submitRoomKind == rk.key, function()
                    state.submitRoomKind = rk.key
                    refreshRkPills()
                end)
            rkX = rkX + rw + 8
        end
        local roomField, setRoomText = api.makeEditBox(tray, ui, 478, bh - 178, 420, 44,
            "关联 8 位房号 / 邀请码 / 桌号（选填，纯数字）", 18, true)
        if opts.prefillRoomCode then setRoomText(tostring(opts.prefillRoomCode)) end

        -- 4. 问题描述正文
        ui.label(tray, "问题描述 *", 26, bh - 220, 17, ui.gold):setAnchorPoint(cc.p(0, 0.5))
        ui.label(tray, "请写明发生时间、订单号、兑换码或具体现象（5 至 1000 字）", 128, bh - 220, 14, ui.theme.lightMuted)
            :setAnchorPoint(cc.p(0, 0.5))
        local descField, setDescText = api.makeEditBox(tray, ui, 26, bh - 318, bw - 52, 76,
            "请详细描述您遇到的问题，客服处理后将通过工单回复通知您…", 1000, false)
        if opts.prefillDescription then setDescText(opts.prefillDescription) end

        local formFeedback = ui.label(tray, "", bw / 2, 108, 16, ui.gold)
        local function setFormMsg(msg, isErr)
            if formFeedback and not (tolua and tolua.isnull and tolua.isnull(formFeedback)) then
                formFeedback:setColor(isErr and ui.theme.accent or ui.gold)
                formFeedback:setString(msg or "")
            end
        end

        local resetBtn = ui.button(tray, "清空重填", 154, 48, bw / 2 - 120, 50, function()
            state.pendingTicketReq = nil
            setTitleText("")
            setContactText("")
            setRoomText("")
            setDescText("")
            setFormMsg("")
        end)
        resetBtn:setName("btnResetTicket")

        local submitBtn = ui.button(tray, "提交工单", 220, 48, bw / 2 + 96, 50, function()
            if state.submitBusy then return end
            local title = (titleField:getText() or ""):match("^%s*(.-)%s*$")
            local contact = (contactField:getText() or ""):match("^%s*(.-)%s*$")
            local roomCode = (roomField:getText() or ""):match("^%s*(.-)%s*$")
            local desc = (descField:getText() or ""):match("^%s*(.-)%s*$")
            if api.countUtf8Chars(desc) < 5 then
                setFormMsg("请填写至少 5 个字的问题描述，方便客服核实", true)
                return
            end
            if roomCode ~= "" and not roomCode:match("^[0-9]+$") then
                setFormMsg("关联牌桌编号只能填写数字", true)
                return
            end
            -- 同一表单内容在网络抖动后重提时复用相同 requestId，防止重复创建多张工单
            local sig = table.concat({tostring(state.submitCategory), title, contact, tostring(state.submitRoomKind), roomCode, desc}, "|")
            if not state.pendingTicketReq or state.pendingTicketReq.sig ~= sig then
                state.pendingTicketReq = {sig = sig, id = api.makeRequestId("tkt")}
            end
            state.submitBusy = true
            setFormMsg("正在提交工单…")
            api.sendRequest(ctx.root, "POST", "/support/tickets/create", {
                category = state.submitCategory,
                title = title,
                contact = contact,
                roomKind = state.submitRoomKind,
                roomCode = roomCode ~= "" and roomCode or nil,
                description = desc,
                requestId = state.pendingTicketReq.id,
            }, function(created, err)
                state.submitBusy = false
                if not ctx.isAlive() then return end
                if not created then
                    setFormMsg(err or "提交工单失败，请稍后重试", true)
                    return
                end
                state.pendingTicketReq = nil
                setTitleText("")
                setContactText("")
                setRoomText("")
                setDescText("")
                ctx.setGlobalStatus("工单 #" .. tostring(created.id) .. " 已提交")
                state.selectedTicket = created
                state.selectedEvents = {}
                state.tab = "tickets"
                ctx.updateTabCaptions()
                if ctx.startSupportPolling then ctx.startSupportPolling() end
                loadDetail(created.id)
            end)
        end, "primary")
        submitBtn:setName("btnSubmitTicket")
    end

    -- ==================== Tab 3A: 工单详情与玩家补充说明 ====================
    renderDetail = function()
        local t = state.selectedTicket
        if activeReplyField and activeReplyField.getText and state.ticketReplyCaseId == tostring(t and t.id or "") then
            local okDraft, curDraft = pcall(function() return activeReplyField:getText() end)
            if okDraft and type(curDraft) == "string" then
                state.ticketReplyDraft = curDraft
            end
        end
        activeReplyField = nil
        ctx.bodyHost:removeAllChildren()
        local tray = api.createSurface(ctx.bodyHost, "inset", bw, bh - 6, 0, 6, cc.p(0, 0), 1)
        if not tray then tray = ui.box(ctx.bodyHost, bw, bh - 6, 0, 6, ui.rail) end

        local backBtn = ui.button(tray, "‹ 返回工单列表", 156, 36, 94, bh - 34, function()
            activeReplyField = nil
            state.ticketReplyDraft = ""
            state.ticketReplyCaseId = nil
            state.selectedTicket = nil
            state.selectedEvents = {}
            loadList()
        end)
        backBtn:setName("btnBackTicketList")

        local isResolved = t.state == "resolved"
        local headInfo = "工单 #" .. tostring(t.id) .. "  ·  " .. tostring(t.category or "")
            .. (t.roomCode and t.roomCode ~= "" and ("  ·  牌桌 " .. tostring(t.roomCode)) or "")
        local headLbl = ui.label(tray, headInfo, 188, bh - 34, 18, ui.gold)
        headLbl:setAnchorPoint(cc.p(0, 0.5))
        api.fitLabelWidth(headLbl, 464)

        local copyBtn = ui.button(tray, "复制单号", 88, 30, bw - 160, bh - 34, function()
            local copied = api.copyToClipboard("工单编号", "工单号已复制", "#" .. tostring(t.id))
            ctx.setGlobalStatus(copied and ("已复制工单号 #" .. tostring(t.id)) or ("工单号：#" .. tostring(t.id)))
        end)
        copyBtn:setName("btnCopyTicketId")

        local badge = ui.box(tray, 88, 30, bw - 106, bh - 49, isResolved and COLORS.JADE or ui.theme.accent)
        ui.label(badge, isResolved and "已结单" or "待处理", 44, 15, 15, ui.theme.paper)
        ui.box(tray, bw - 32, 1, 16, bh - 60, ui.theme.darkEdge):setTouchEnabled(false)

        local bottomH = isResolved and 16 or 70
        local scrollH = bh - 70 - bottomH
        local sv = api.makeScroll(tray, 14, bottomH + 4, bw - 28, scrollH, 3)
        local sw = bw - 28

        -- 拼装原始描述、官方结论及公开跟进事件时间线
        local blocks = {}
        local totalH = 12
        local function addBlock(header, body, kind)
            local wrapped, lc = api.wrapText(body, sw - 52, 16)
            local ch = math.max(58, lc * 23 + 38)
            blocks[#blocks + 1] = {header = header, body = wrapped, h = ch, kind = kind}
            totalH = totalH + ch + 10
        end

        local descHeader = "【" .. tostring(t.title or t.category or "工单详情") .. "】  提交于 " .. tostring(t.createdAt or "")
            .. (t.contact and t.contact ~= "" and ("  ·  联系：" .. tostring(t.contact)) or "")
        addBlock(descHeader, t.description or "", "origin")

        if isResolved and t.resolution and t.resolution ~= "" then
            addBlock("官方处理结论  ·  " .. tostring(t.resolvedAt or ""), t.resolution, "resolved")
        end

        for _, ev in ipairs(state.selectedEvents or {}) do
            local tag = tostring(ev.action or "进展") .. "  ·  " .. tostring(ev.operatorName or "")
                .. "  ·  " .. api.shortTime(ev.createdAt)
            local kind = (ev.action == "客服回复" or ev.action == "结单") and "staff" or "player"
            addBlock(tag, ev.detail or "", kind)
        end

        local innerH = math.max(scrollH, totalH + 8)
        sv:setInnerContainerSize(cc.size(sw, innerH))
        local cy = innerH - 8
        for _, b in ipairs(blocks) do
            cy = cy - b.h
            local card
            if b.kind == "resolved" then
                card = ui.box(sv, sw - 12, b.h, 6, cy, COLORS.JADE_BG)
                ui.box(card, 4, b.h - 14, 10, 7, COLORS.JADE):setTouchEnabled(false)
            else
                card = api.createSurface(sv, b.kind == "staff" and "card-featured" or "card-dark",
                    sw - 12, b.h, 6, cy, cc.p(0, 0), 2)
                if not card then card = ui.box(sv, sw - 12, b.h, 6, cy, ui.theme.surface) end
            end
            local hl = ui.label(card, b.header, 22, b.h - 18, 14, b.kind == "resolved" and ui.theme.paper or ui.gold)
            hl:setAnchorPoint(cc.p(0, 0.5))
            api.fitLabelWidth(hl, sw - 54)
            local bl = ui.label(card, b.body, 22, (b.h - 32) / 2, 16, ui.theme.paper)
            bl:setAnchorPoint(cc.p(0, 0.5))
            if bl.setTextAreaSize then bl:setTextAreaSize(cc.size(sw - 52, 0)) end
            cy = cy - 10
        end
        if state.scrollTicketBottom then
            state.scrollTicketBottom = false
            api.pinScrollBottom(sv, ctx.isAlive)
        end

        -- 待处理工单允许玩家继续补充说明（保留后台轮询刷新前已输入的草稿，避免打断输入）
        if not isResolved then
            local replyField, setReplyText = api.makeEditBox(tray, ui, 16, 12, bw - 178, 48, "继续补充说明或回复客服…", 500, false)
            local cidStr = tostring(t.id)
            if state.ticketReplyCaseId == cidStr and type(state.ticketReplyDraft) == "string" and state.ticketReplyDraft ~= "" then
                setReplyText(state.ticketReplyDraft)
            else
                state.ticketReplyCaseId = cidStr
                state.ticketReplyDraft = ""
            end
            activeReplyField = replyField
            local replyBtn = ui.button(tray, "补充说明", 136, 48, bw - 84, 36, function()
                if state.replyBusy then return end
                local text = (replyField:getText() or ""):match("^%s*(.-)%s*$")
                if text == "" then
                    ctx.setGlobalStatus("请输入要补充的说明内容", true)
                    return
                end
                if api.countUtf8Chars and api.countUtf8Chars(text) > 500 then
                    ctx.setGlobalStatus("补充说明内容请控制在 500 字以内", true)
                    return
                end
                state.replyBusy = true
                ctx.setGlobalStatus("正在提交补充说明…")
                api.sendRequest(ctx.root, "POST", "/support/tickets/" .. tostring(t.id) .. "/reply",
                    {content = text}, function(res, err)
                        state.replyBusy = false
                        if not ctx.isAlive() then return end
                        if not res then
                            ctx.setGlobalStatus(err or "补充失败，请重试", true)
                            return
                        end
                        state.ticketReplyDraft = ""
                        activeReplyField = nil
                        setReplyText("")
                        ctx.setGlobalStatus("补充说明已发送")
                        state.scrollTicketBottom = true
                        loadDetail(t.id)
                    end)
            end, "primary")
            replyBtn:setName("btnTicketFollowup")
        end
    end

    -- ==================== Tab 3B: 我的工单列表 ====================
    renderList = function()
        ctx.bodyHost:removeAllChildren()
        local tray = api.createSurface(ctx.bodyHost, "inset", bw, bh - 6, 0, 6, cc.p(0, 0), 1)
        if not tray then tray = ui.box(ctx.bodyHost, bw, bh - 6, 0, 6, ui.rail) end

        -- 顶部状态筛选条与新建工单快捷按钮
        local filters = {
            {key = "all", label = "全部工单"},
            {key = "open", label = "待处理"},
            {key = "resolved", label = "已结单"},
        }
        local fx = 22
        for _, f in ipairs(filters) do
            local fw = 110
            api.makePillButton(tray, "tfilter_" .. f.key, f.label, fw, 34, fx + fw / 2, bh - 34,
                state.ticketFilter == f.key, function()
                    if state.ticketFilter ~= f.key then
                        state.ticketFilter = f.key
                        loadList()
                    end
                end)
            fx = fx + fw + 10
        end

        ui.button(tray, "+ 新建工单", 132, 36, bw - 86, bh - 34, function()
            ctx.switchTab("submit")
        end, "primary")

        ui.box(tray, bw - 32, 1, 16, bh - 58, ui.theme.darkEdge):setTouchEnabled(false)

        local sv = api.makeScroll(tray, 14, 14, bw - 28, bh - 82, 3)
        local sw, sh = bw - 28, bh - 82
        if state.ticketLoading and #state.tickets == 0 then
            ui.label(sv, "正在加载您的工单记录…", sw / 2, sh / 2, 19, ui.theme.lightMuted)
            return
        end
        if state.ticketError and #state.tickets == 0 then
            ui.label(sv, "工单列表加载失败", sw / 2, sh / 2 + 44, 22, ui.theme.paper)
            ui.label(sv, tostring(state.ticketError), sw / 2, sh / 2 + 10, 15, ui.theme.lightMuted)
            ui.button(sv, "点击重试", 148, 42, sw / 2, sh / 2 - 36, function()
                loadList()
            end, "primary")
            return
        end
        if #state.tickets == 0 then
            ui.label(sv, "暂无工单记录", sw / 2, sh / 2 + 24, 22, ui.theme.paper)
            ui.label(sv, "遇到账号、充值、兑换核销或牌局问题，可点击右上角提交工单", sw / 2, sh / 2 - 14, 15, ui.theme.lightMuted)
            return
        end

        local rowH, gap = 88, 10
        local innerH = math.max(sh, #state.tickets * (rowH + gap) + 8)
        sv:setInnerContainerSize(cc.size(sw, innerH))
        for i, t in ipairs(state.tickets) do
            local ry = innerH - i * (rowH + gap) + 4
            local hasUnread = (tonumber(t.playerUnread) or 0) > 0
            local card = api.createSurface(sv, hasUnread and "card-featured" or "card-dark",
                sw - 8, rowH, 4, ry, cc.p(0, 0), 2)
            if not card then card = ui.box(sv, sw - 8, rowH, 4, ry, ui.theme.surface) end
            card:setTouchEnabled(true)

            local isResolved = t.state == "resolved"
            ui.box(card, 4, rowH - 20, 12, 10, isResolved and COLORS.JADE or ui.gold):setTouchEnabled(false)

            local titleText = "#" .. tostring(t.id) .. "  [" .. tostring(t.category or "") .. "]  " .. tostring(t.title or "")
            local tl = ui.label(card, titleText, 28, rowH - 26, 18, ui.theme.paper)
            tl:setAnchorPoint(cc.p(0, 0.5))
            api.fitLabelWidth(tl, sw - 260)

            local descText = api.truncateUtf8(tostring(t.description or ""):gsub("[\r\n]+", " "), 46)
            local dl = ui.label(card, descText, 28, 30, 14, ui.theme.lightMuted)
            dl:setAnchorPoint(cc.p(0, 0.5))
            api.fitLabelWidth(dl, sw - 280)

            local statusBox = ui.box(card, 76, 26, sw - 204, rowH - 38, isResolved and COLORS.JADE or ui.theme.accent)
            ui.label(statusBox, isResolved and "已结单" or "待处理", 38, 13, 13, ui.theme.paper)

            if hasUnread then
                local uBox = ui.box(card, 66, 24, sw - 278, rowH - 37, COLORS.CRIMSON_BADGE)
                ui.label(uBox, "新回复", 33, 12, 12, ui.theme.paper)
            end

            local timeLbl = ui.label(card, api.shortTime(t.createdAt), sw - 124, 24, 13, ui.theme.lightMuted)
            timeLbl:setAnchorPoint(cc.p(1, 0.5))

            local viewLbl = ui.label(card, "查看详情 ›", sw - 26, rowH / 2, 16, ui.gold)
            viewLbl:setAnchorPoint(cc.p(1, 0.5))

            card:addTouchEventListener(function(_, event)
                if event == ccui.TouchEventType.ended then
                    loadDetail(t.id)
                end
            end)
        end
    end

    local detailReqSeq = 0
    local listReqSeq = 0

    -- 拉取单条工单详情与公开回复，并精确扣减该工单已读数（避免静默轮询或切页后旧回调把玩家拉回旧工单）
    loadDetail = function(caseId, silent)
        detailReqSeq = detailReqSeq + 1
        local reqSeq = detailReqSeq
        if not silent then ctx.setGlobalStatus("正在加载工单详情…") end
        api.sendRequest(ctx.root, "GET", "/support/tickets/" .. tostring(caseId), nil, function(data, err)
            if not ctx.isAlive() or reqSeq ~= detailReqSeq then return end
            if not data or type(data.ticket) ~= "table" then
                if not silent then ctx.setGlobalStatus(err or "加载工单详情失败", true) end
                return
            end
            if silent and (state.tab ~= "tickets" or not state.selectedTicket
                    or tostring(state.selectedTicket.id) ~= tostring(caseId)) then
                return
            end
            local prevEventsCount = #(state.selectedEvents or {})
            local prevState = state.selectedTicket and state.selectedTicket.state
            state.selectedTicket = data.ticket
            state.selectedEvents = type(data.events) == "table" and data.events or {}
            local cleared = 0
            local totalU = 0
            local foundInList = false
            for _, item in ipairs(state.tickets) do
                if tostring(item.id) == tostring(caseId) then
                    cleared = tonumber(item.playerUnread) or 0
                    item.playerUnread = 0
                    item.state = data.ticket.state or item.state
                    item.resolution = data.ticket.resolution or item.resolution
                    foundInList = true
                end
                totalU = totalU + (tonumber(item.playerUnread) or 0)
            end
            if state.ticketFilter == "all" and #state.tickets > 0 and foundInList then
                state.ticketUnread = totalU
            elseif cleared > 0 then
                state.ticketUnread = math.max(0, (tonumber(state.ticketUnread) or 0) - cleared)
            end
            ctx.updateTabCaptions()
            if not silent then
                ctx.setGlobalStatus("")
                if state.tab == "tickets" then renderDetail() end
            elseif state.tab == "tickets" and state.selectedTicket
                    and tostring(state.selectedTicket.id) == tostring(caseId)
                    and (#state.selectedEvents ~= prevEventsCount or state.selectedTicket.state ~= prevState) then
                state.scrollTicketBottom = true
                renderDetail()
            end
        end)
    end

    -- 拉取当前筛选条件下的玩家工单列表
    loadList = function()
        listReqSeq = listReqSeq + 1
        local reqSeq = listReqSeq
        local reqFilter = state.ticketFilter
        state.ticketLoading = true
        state.ticketError = nil
        if state.tab == "tickets" and not state.selectedTicket then renderList() end
        api.sendRequest(ctx.root, "GET", "/support/tickets?state=" .. tostring(reqFilter),
            nil, function(data, err)
                if reqSeq ~= listReqSeq then return end
                state.ticketLoading = false
                if not ctx.isAlive() then return end
                if not data then
                    state.ticketError = err or "加载工单列表失败，请检查网络后重试"
                    ctx.setGlobalStatus(state.ticketError, true)
                    if state.tab == "tickets" and not state.selectedTicket then renderList() end
                    return
                end
                state.ticketError = nil
                state.tickets = type(data.tickets) == "table" and data.tickets or {}
                local unreadSum = 0
                for _, item in ipairs(state.tickets) do
                    unreadSum = unreadSum + (tonumber(item.playerUnread) or 0)
                end
                if reqFilter == "all" then state.ticketUnread = unreadSum end
                ctx.updateTabCaptions()
                ctx.setGlobalStatus("")
                if state.tab == "tickets" and not state.selectedTicket then renderList() end
            end)
    end

    return {
        renderSubmit = renderSubmit,
        renderList = renderList,
        renderDetail = renderDetail,
        loadList = loadList,
        loadDetail = loadDetail,
    }
end

return M

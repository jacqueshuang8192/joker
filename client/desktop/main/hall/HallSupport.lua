-- 强运客服与工单中心：在线客服实时对话、常见问题自助解答、自助提交工单与工单进度双向跟进。
local M = {}

local CATEGORIES = {"账号申诉", "结算争议", "充值问题", "兑换核销", "玩法建议", "其他问题"}
local ROOM_KINDS = {
    {key = "friend", label = "好友桌"},
    {key = "douniu", label = "牛牛邀请码"},
    {key = "hundred", label = "百人场"},
}
local JADE = cc.c3b(44, 128, 92)
local JADE_BG = cc.c3b(27, 64, 52)
local CRIMSON_BADGE = cc.c3b(182, 54, 46)

local function safeBaseUrl()
    local ok, ch = pcall(require, "hall.login.ChannelSettings")
    if ok and ch and ch.base then
        local b = ch.base()
        if type(b) == "string" and b ~= "" then return b end
    end
    if type(HttpAddr) == "string" and HttpAddr ~= "" then
        return (HttpAddr:gsub("/+$", ""))
    end
    return nil
end

local function authQuery()
    local uid = USER_INFO and USER_INFO.uid
    local tok = token or (USER_INFO and USER_INFO.token)
    if not uid or not tok or tok == "" then return nil end
    local enc = string.urlencode or function(s) return tostring(s) end
    return "XYUid=" .. enc(tostring(uid)) .. "&XYToken=" .. enc(tostring(tok))
end

local function sendRequest(owner, method, path, payload, callback)
    local base = safeBaseUrl()
    local q = authQuery()
    if not base or not q then
        if callback then callback(nil, "登录状态已失效，请重新登录") end
        return
    end
    local sep = path:find("?", 1, true) and "&" or "?"
    local url = base .. path .. sep .. q
    if not (cc and cc.XMLHttpRequest and cc.XMLHttpRequest.new) then
        if callback then callback(nil, "当前环境不支持网络请求") end
        return
    end
    local xhr = cc.XMLHttpRequest:new()
    xhr:open(method, url)
    if method == "POST" then
        xhr:setRequestHeader("Content-Type", "application/json; charset=utf-8")
    end
    xhr.timeout = 15
    xhr:registerScriptHandler(function()
        if xhr.readyState ~= 4 and xhr.status ~= 0 then return end
        xhr:unregisterScriptHandler()
        if owner and ((tolua and tolua.isnull and tolua.isnull(owner)) or (owner.getParent and owner:getParent() == nil and owner.name ~= "stage")) then
            return
        end
        if xhr.status ~= 200 then
            local okErr, parsedErr = pcall(json.decode, xhr.response or "")
            local errMsg = okErr and type(parsedErr) == "table" and (parsedErr.error or parsedErr.message) or "网络繁忙，请稍后重试"
            if callback then callback(nil, errMsg) end
            return
        end
        local ok, result = pcall(json.decode, xhr.response)
        if not ok or type(result) ~= "table" then
            if callback then callback(nil, "服务响应异常，请刷新重试") end
            return
        end
        if tostring(result.returnCode) ~= "0" then
            if callback then callback(nil, result.error or "操作失败，请重试") end
            return
        end
        if callback then callback(result.data) end
    end)
    xhr:send(method == "POST" and json.encode(payload or {}) or "")
end

local function loadTheme()
    local ok, t = pcall(require, "hall.Theme")
    if ok and type(t) == "table" then return t end
    return {
        ink = cc.c3b(23, 35, 45),
        surface = cc.c3b(36, 51, 62),
        raised = cc.c3b(52, 70, 81),
        paper = cc.c3b(242, 232, 212),
        field = cc.c3b(251, 246, 234),
        muted = cc.c3b(85, 89, 80),
        lightMuted = cc.c3b(201, 192, 170),
        darkEdge = cc.c3b(78, 88, 91),
        paperEdge = cc.c3b(181, 172, 151),
        brass = cc.c3b(218, 186, 131),
        line = cc.c3b(161, 139, 102),
        accent = cc.c3b(144, 62, 49),
        font = "Arial",
        titleFont = "Arial",
    }
end

local function loadSkin()
    local ok, s = pcall(require, "hall.PopupSkin")
    if ok and type(s) == "table" then return s end
    return {}
end

local function createSurface(parent, texName, w, h, x, y, anchor, zOrder)
    local path = "hall/res/qiangyun/popup/" .. texName .. ".png"
    if cc and cc.FileUtils and cc.FileUtils.getInstance then
        local okFu, exists = pcall(function() return cc.FileUtils:getInstance():isFileExist(path) end)
        if okFu and not exists then return nil end
    end
    if ccui and ccui.ImageView and ccui.ImageView.create then
        local img = ccui.ImageView:create(path)
        if img then
            img:ignoreContentAdaptWithSize(false)
            img:setScale9Enabled(true)
            img:setCapInsets(cc.rect(24, 24, 48, 48))
            img:setAnchorPoint(anchor or cc.p(0, 0))
            img:setContentSize(cc.size(w, h))
            img:setPosition(x, y)
            parent:addChild(img, zOrder or 0)
            return img
        end
    end
    return nil
end

local function fitLabelWidth(lbl, maxW)
    if lbl and lbl.getContentSize and maxW and maxW > 24 then
        local w = lbl:getContentSize().width
        if w > maxW then lbl:setScale(maxW / w) end
    end
end

local function wrapText(text, maxWidth, fontSize)
    local raw = tostring(text or ""):gsub("\r\n", "\n"):gsub("\r", "\n")
    local lines = {}
    local limit = math.max(80, maxWidth)
    local maxUsedW = 0
    for paragraph in (raw .. "\n"):gmatch("(.-)\n") do
        if paragraph == "" then
            lines[#lines + 1] = ""
        else
            local cur, curW = "", 0
            for ch in paragraph:gmatch("[^\128-\191][\128-\191]*") do
                local cw = (#ch > 1) and (fontSize * 1.02) or (fontSize * 0.60)
                if cur ~= "" and curW + cw > limit then
                    lines[#lines + 1] = cur
                    if curW > maxUsedW then maxUsedW = curW end
                    cur, curW = ch, cw
                else
                    cur = cur .. ch
                    curW = curW + cw
                end
            end
            if cur ~= "" then
                lines[#lines + 1] = cur
                if curW > maxUsedW then maxUsedW = curW end
            end
        end
    end
    if #lines == 0 then lines[1] = "" end
    return table.concat(lines, "\n"), #lines, maxUsedW
end

local function pinScrollBottom(sv, aliveCheck)
    local function apply()
        if aliveCheck and not aliveCheck() then return end
        if not sv or (tolua and tolua.isnull and tolua.isnull(sv)) then return end
        if sv.forceDoLayout then pcall(function() sv:forceDoLayout() end) end
        if sv.jumpToBottom then pcall(function() sv:jumpToBottom() end) end
        if sv.setInnerContainerPosition then
            pcall(function() sv:setInnerContainerPosition(cc.p(0, 0)) end)
        end
        if sv.getInnerContainer then
            pcall(function()
                local inner = sv:getInnerContainer()
                if inner and inner.setPositionY then inner:setPositionY(0) end
            end)
        end
    end
    apply()
    if sv and sv.runAction and cc and cc.Sequence and cc.DelayTime and cc.CallFunc then
        pcall(function()
            sv:runAction(cc.Sequence:create(cc.DelayTime:create(0), cc.CallFunc:create(apply)))
        end)
    end
end

local function makeEditBox(parent, ui, x, y, w, h, placeholder, maxLen, numeric)
    local frame = createSurface(parent, "field", w, h, x, y, cc.p(0, 0), 2)
    if not frame then
        frame = ui.box(parent, w, h, x, y, ui.theme.paperEdge)
        ui.box(frame, w - 2, h - 2, 1, 1, ui.theme.field)
    end
    local hint = ui.label(frame, placeholder or "", 14, h / 2, 16, ui.theme.muted)
    hint:setAnchorPoint(cc.p(0, 0.5))
    hint:setTouchEnabled(false)
    fitLabelWidth(hint, w - 28)

    local field
    if ccui and ccui.EditBox and ccui.EditBox.create and ccui.Scale9Sprite and ccui.Scale9Sprite.create then
        field = ccui.EditBox:create(cc.size(w - 20, h - 6), ccui.Scale9Sprite:create())
        field:setAnchorPoint(cc.p(0.5, 0.5))
        field:setPosition(w / 2, h / 2)
        if cc.EDITBOX_INPUT_MODE_NUMERIC and numeric then
            field:setInputMode(cc.EDITBOX_INPUT_MODE_NUMERIC)
        elseif cc.EDITBOX_INPUT_MODE_SINGLELINE then
            field:setInputMode(cc.EDITBOX_INPUT_MODE_SINGLELINE)
        end
        if cc.EDITBOX_INPUT_FLAG_SENSITIVE then
            field:setInputFlag(cc.EDITBOX_INPUT_FLAG_SENSITIVE)
        end
        field:setMaxLength(maxLen or 200)
        field:setFontColor(ui.theme.ink)
        field:setFontSize(18)
        field:setFontName(ui.theme.font)
        field:registerScriptEditBoxHandler(function(event)
            local editing = event == "began" or event == "changed"
            local txt = field:getText() or ""
            hint:setVisible(not editing and txt == "")
        end)
        frame:addChild(field, 4)
    else
        field = {
            _val = "",
            getText = function(self) return self._val end,
            setText = function(self, v)
                self._val = tostring(v or "")
                hint:setVisible(self._val == "")
            end,
        }
    end
    local function setText(val)
        field:setText(val or "")
        hint:setVisible((val or "") == "")
    end
    return field, setText, frame
end

local function makePillButton(parent, name, caption, w, h, x, y, active, onClick)
    local skin = loadSkin()
    local btn = ccui.Button:create()
    btn:setName(name)
    btn:ignoreContentAdaptWithSize(false)
    btn:setContentSize(cc.size(w, h))
    btn:setPosition(x, y)
    btn:setPressedActionEnabled(false)
    if skin.pill then
        skin.pill(btn, active, caption)
    else
        btn:setTitleText(caption)
    end
    btn:setTouchEnabled(true)
    btn:addClickEventListener(onClick)
    parent:addChild(btn, 5)
    return btn
end

local function makeScroll(parent, x, y, w, h, z)
    local sv = ccui.ScrollView:create()
    sv:setAnchorPoint(cc.p(0, 0))
    sv:setPosition(x, y)
    sv:setContentSize(cc.size(w, h))
    if ccui.ScrollViewDir and ccui.ScrollViewDir.vertical then
        sv:setDirection(ccui.ScrollViewDir.vertical)
    end
    if sv.setBounceEnabled then sv:setBounceEnabled(true) end
    if sv.setScrollBarEnabled then sv:setScrollBarEnabled(true) end
    parent:addChild(sv, z or 3)
    return sv
end

local function makeRequestId(prefix)
    local uid = tostring((USER_INFO and USER_INFO.uid) or 0)
    local stamp = tostring(os.time())
    local rand = tostring(math.random(100000, 999999))
    return (prefix or "sup") .. "_" .. uid .. "_" .. stamp .. "_" .. rand
end

local function shortTime(ts)
    local s = tostring(ts or "")
    if #s >= 16 then return s:sub(6, 16) end
    return s
end

-- 供大厅顶栏轮询/刷新客服未读红点。
function M.fetchSummary(owner, callback)
    sendRequest(owner, "GET", "/support/summary", nil, function(data, err)
        if data and USER_INFO then
            USER_INFO.supportUnread = tonumber(data.totalUnread) or 0
            USER_INFO.supportChatUnread = tonumber(data.chatUnread) or 0
            USER_INFO.supportTicketUnread = tonumber(data.ticketUnread) or 0
        end
        if callback then callback(data, err) end
    end)
end

function M.open(parent, ui, initialTab, opts)
    opts = opts or {}
    local host = parent or (SCENENOW and SCENENOW.scene)
    if not host or host:getChildByName("hallSupportCenter") then return end

    local theme = (ui and ui.theme) or loadTheme()
    if not ui then
        ui = {
            theme = theme,
            gold = theme.brass,
            felt = theme.surface,
            rail = theme.ink,
            box = function(p, w, h, x, y, color)
                local node = ccui.Layout:create()
                node:setContentSize(cc.size(w, h))
                node:setBackGroundColorType(1)
                node:setBackGroundColor(color)
                node:setPosition(x, y)
                p:addChild(node)
                return node
            end,
            label = function(p, text, x, y, sz, color)
                local node = ccui.Text:create(text, sz >= 25 and theme.titleFont or theme.font, sz)
                node:setPosition(x, y)
                node:setColor(color or theme.paper)
                p:addChild(node)
                return node
            end,
            button = function(p, title, w, h, x, y, action, style)
                local btn = ccui.Button:create()
                btn:ignoreContentAdaptWithSize(false)
                btn:setContentSize(cc.size(w, h))
                btn:setPosition(x, y)
                btn:setPressedActionEnabled(false)
                local sk = loadSkin()
                if sk.button then
                    sk.button(btn,
                        style == "primary" and "accent" or "button",
                        style == "primary" and "pressed" or "selected",
                        "disabled", title)
                    btn:setTitleFontSize(18)
                else
                    btn:setTitleText(title)
                end
                btn:setTouchEnabled(true)
                btn:addClickEventListener(action)
                p:addChild(btn, 6)
                return btn
            end,
        }
    elseif not ui.theme then
        ui = setmetatable({theme = theme}, {__index = ui})
    end

    local skin = loadSkin()
    local size = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
    local root = ui.box(host, size.width, size.height, 0, 0, ui.rail)
    root:setName("hallSupportCenter")
    root:setLocalZOrder(1240)
    root:setBackGroundColorOpacity(204)
    root:setTouchEnabled(true)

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

    local w, h = 980, 616
    local scale = math.min((size.width - 36) / w, (size.height - 28) / h)
    local stage = createSurface(root, "panel", w, h, size.width / 2, size.height / 2, cc.p(0.5, 0.5), 2)
    if not stage then
        local frame = ui.box(root, w + 4, h + 4, (size.width - (w + 4) * scale) / 2, (size.height - (h + 4) * scale) / 2, ui.theme.line)
        frame:setScale(scale)
        stage = ui.box(frame, w, h, 2, 2, ui.felt)
    else
        stage:setScale(scale)
    end
    stage:setTouchEnabled(true)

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

    -- 状态数据
    local state = {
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
        submitCategory = opts.category or CATEGORIES[1],
        submitRoomKind = "friend",
        submitBusy = false,
    }

    local bodyHost = ui.box(stage, w - 56, 464, 28, 22, ui.felt)
    bodyHost:setBackGroundColorOpacity(0)
    bodyHost:setTouchEnabled(false)

    -- 顶部三页签：在线客服 / 提交工单 / 我的工单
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
                end
            end
        end
    end

    local switchTab, renderCurrentTab, loadChat, loadTickets, loadTicketDetail

    for _, def in ipairs(tabDefs) do
        tabButtons[def.key] = makePillButton(stage, "tab_" .. def.key, def.base, def.w, 40, def.x, tabBarY, state.tab == def.key, function()
            switchTab(def.key)
        end)
    end

    local globalStatus = ui.label(stage, "", w - 134, tabBarY, 14, ui.theme.lightMuted)
    globalStatus:setAnchorPoint(cc.p(1, 0.5))

    local function setGlobalStatus(text, isError)
        if alive and globalStatus and not (tolua and tolua.isnull and tolua.isnull(globalStatus)) then
            globalStatus:setColor(isError and ui.theme.accent or ui.theme.lightMuted)
            globalStatus:setString(text or "")
        end
    end

    local function startChatPolling()
        stopPolling()
        if not (cc and cc.Director and cc.Director.getInstance) then return end
        local ok, sched = pcall(function() return cc.Director:getInstance():getScheduler() end)
        if ok and sched and sched.scheduleScriptFunc then
            pollTimerId = sched:scheduleScriptFunc(function()
                if not alive or state.tab ~= "chat" then return end
                loadChat(true)
            end, 3.5, false)
        end
    end

    -- ==================== Tab 1: 在线客服 ====================
    local renderChatMessages, renderFaqPanel, chatScroll, chatStatusLbl

    local function appendTimelineMessage(msg)
        if type(msg) ~= "table" then return false end
        local id = msg.id
        if id ~= nil then
            local existing = state.seenMsgIds[id]
            if existing then
                existing.senderType = msg.senderType or existing.senderType
                existing.senderName = msg.senderName or existing.senderName
                existing.content = msg.content or existing.content
                existing.createdAt = msg.createdAt or existing.createdAt
                return false
            end
            state.seenMsgIds[id] = msg
        end
        state.timeline[#state.timeline + 1] = msg
        return true
    end

    local function mergeServerMessages(incoming, isFullLoad)
        local sorted = {}
        for _, m in ipairs(incoming or {}) do
            if type(m) == "table" then sorted[#sorted + 1] = m end
        end
        table.sort(sorted, function(a, b)
            return (tonumber(a.id) or 0) < (tonumber(b.id) or 0)
        end)
        local added = false
        if isFullLoad and not state.initialHistoryLoaded then
            local prefix = {}
            for _, m in ipairs(sorted) do
                if m.id == nil or not state.seenMsgIds[m.id] then
                    if m.id ~= nil then state.seenMsgIds[m.id] = m end
                    prefix[#prefix + 1] = m
                    added = true
                else
                    appendTimelineMessage(m)
                end
            end
            if #prefix > 0 then
                for _, item in ipairs(state.timeline) do
                    prefix[#prefix + 1] = item
                end
                state.timeline = prefix
            end
            state.initialHistoryLoaded = true
            return added
        end
        state.initialHistoryLoaded = true
        for _, m in ipairs(sorted) do
            if appendTimelineMessage(m) then added = true end
        end
        return added
    end

    local function appendLocalFaq(faq)
        appendTimelineMessage({
            senderType = "player",
            senderName = "我",
            content = faq.question,
            createdAt = "快捷提问",
            _local = true,
        })
        appendTimelineMessage({
            senderType = "staff",
            senderName = "自助问答",
            content = faq.answer,
            createdAt = "即时解答",
            _local = true,
        })
        if renderChatMessages then renderChatMessages() end
    end

    renderChatMessages = function()
        if not chatScroll or (tolua and tolua.isnull and tolua.isnull(chatScroll)) then return end
        chatScroll:removeAllChildren()
        local sw = chatScroll:getContentSize().width
        local sh = chatScroll:getContentSize().height

        -- 统一时间线：欢迎语置顶，后续所有真实聊天与快捷问答严格按产生先后顺次追加在最底部。
        local combined = {}
        combined[#combined + 1] = {
            senderType = "system",
            senderName = "在线客服",
            content = state.config.onlineChatEnabled and state.config.welcomeMessage or state.config.offlineMessage,
            createdAt = "",
        }
        for _, m in ipairs(state.timeline) do combined[#combined + 1] = m end

        local blocks = {}
        local totalH = 16
        local bubbleMaxW = sw - 124
        for _, m in ipairs(combined) do
            local isSystem = m.senderType == "system"
            local fontSize = isSystem and 15 or 17
            local wrapMaxW = isSystem and (sw - 64) or (bubbleMaxW - 36)
            local wrapped, lineCount, maxLineW = wrapText(m.content, wrapMaxW, fontSize)
            local textH = math.max(24, lineCount * (fontSize + 7))
            local bh = isSystem and (textH + 20) or (textH + 22)
            local blockH = isSystem and (bh + 14) or (bh + 34)
            local bubbleW = isSystem and (sw - 36) or math.max(96, math.min(bubbleMaxW, math.ceil(maxLineW) + 44))
            blocks[#blocks + 1] = {
                msg = m,
                wrapped = wrapped,
                lineCount = lineCount,
                bubbleW = bubbleW,
                bh = bh,
                blockH = blockH,
                fontSize = fontSize,
                isSystem = isSystem,
            }
            totalH = totalH + blockH
        end

        local innerH = math.max(sh, totalH + 12)
        chatScroll:setInnerContainerSize(cc.size(sw, innerH))
        local cursorY = innerH - 12

        for _, b in ipairs(blocks) do
            local m = b.msg
            if b.isSystem then
                local cardW = b.bubbleW
                local cardY = cursorY - b.bh
                local card = createSurface(chatScroll, "inset", cardW, b.bh, 18, cardY, cc.p(0, 0), 2)
                if not card then card = ui.box(chatScroll, cardW, b.bh, 18, cardY, ui.rail) end
                local lbl = ui.label(card, b.wrapped, cardW / 2, b.bh / 2, b.fontSize, ui.gold)
                if lbl.setTextHorizontalAlignment and cc.TEXT_ALIGNMENT_CENTER then
                    lbl:setTextHorizontalAlignment(cc.TEXT_ALIGNMENT_CENTER)
                end
                cursorY = cardY - 14
            else
                local isPlayer = m.senderType == "player"
                local metaY = cursorY - 10
                local metaText = (isPlayer and "我" or (m.senderName ~= "" and m.senderName or "在线客服"))
                    .. (m.createdAt ~= "" and ("  ·  " .. shortTime(m.createdAt)) or "")
                local meta = ui.label(chatScroll, metaText, isPlayer and (sw - 18) or 18, metaY, 13, isPlayer and ui.gold or ui.theme.lightMuted)
                meta:setAnchorPoint(cc.p(isPlayer and 1 or 0, 0.5))

                local bubbleW = b.bubbleW
                local bubbleX = isPlayer and (sw - 18 - bubbleW) or 18
                local bubbleY = cursorY - 22 - b.bh
                local card = createSurface(chatScroll, isPlayer and "card-featured" or "card-dark", bubbleW, b.bh, bubbleX, bubbleY, cc.p(0, 0), 2)
                if not card then
                    card = ui.box(chatScroll, bubbleW, b.bh, bubbleX, bubbleY, isPlayer and ui.theme.accent or ui.theme.surface)
                end
                local textLbl = ui.label(card, b.wrapped, 18, b.bh / 2, b.fontSize, ui.theme.paper)
                textLbl:setAnchorPoint(cc.p(0, 0.5))
                if b.lineCount > 1 and textLbl.setTextAreaSize then
                    textLbl:setTextAreaSize(cc.size(bubbleW - 32, 0))
                end
                cursorY = bubbleY - 12
            end
        end
        pinScrollBottom(chatScroll, function() return alive end)
    end

    loadChat = function(incremental)
        if state.chatLoading or not alive then return end
        state.chatLoading = true
        local afterId = incremental and state.lastMsgId or 0
        sendRequest(root, "GET", "/support/chat/messages?afterId=" .. tostring(afterId) .. "&markRead=true", nil, function(data, err)
            state.chatLoading = false
            if not alive then return end
            if not data then
                if not incremental and chatStatusLbl then chatStatusLbl:setString(err or "连接客服失败，请点刷新") end
                return
            end
            if type(data.config) == "table" then
                state.config = data.config
                titleLbl:setString(state.config.serviceTitle or "客服中心")
                hoursLbl:setString("人工服务：" .. tostring(state.config.serviceHours or "每日 09:00 - 24:00"))
            end
            if type(data.session) == "table" then
                state.sessionStatus = data.session.status or "none"
            end
            state.chatUnread = 0
            updateTabCaptions()
            local incoming = type(data.messages) == "table" and data.messages or {}
            local added = mergeServerMessages(incoming, not incremental)
            state.lastMsgId = math.max(state.lastMsgId, tonumber(data.lastId) or state.lastMsgId)
            if state.tab == "chat" then
                if not incremental then
                    if chatScroll and not (tolua and tolua.isnull and tolua.isnull(chatScroll)) then
                        if renderFaqPanel then renderFaqPanel() end
                        renderChatMessages()
                    else
                        renderCurrentTab()
                    end
                elseif added then
                    renderChatMessages()
                end
            end
            setGlobalStatus("在线客服已连接")
        end)
    end

    local function renderChatTab()
        bodyHost:removeAllChildren()
        local bw, bh = w - 56, 464 -- 924 x 464
        local leftW = 638
        local rightX = leftW + 14
        local rightW = bw - rightX -- 272

        -- 左侧对话区
        local chatBox = createSurface(bodyHost, "inset", leftW, bh - 68, 0, 68, cc.p(0, 0), 1)
        if not chatBox then chatBox = ui.box(bodyHost, leftW, bh - 68, 0, 68, ui.rail) end
        chatScroll = makeScroll(chatBox, 4, 6, leftW - 8, bh - 80, 3)

        -- 底部发送栏
        local inputField, setInputText = makeEditBox(bodyHost, ui, 0, 6, leftW - 126, 50,
            state.config.onlineChatEnabled and "请输入咨询内容，发送后客服实时回复…" or "当前在线客服暂忙，请切换提交工单", 500, false)
        chatStatusLbl = ui.label(bodyHost, "", leftW - 134, 60, 12, ui.gold)
        chatStatusLbl:setAnchorPoint(cc.p(1, 0.5))

        local function doSend()
            if state.chatSending then return end
            if not state.config.onlineChatEnabled then
                setGlobalStatus(state.config.offlineMessage or "当前在线客服暂忙，请提交工单", true)
                return
            end
            local text = (inputField:getText() or ""):match("^%s*(.-)%s*$")
            if text == "" then
                setGlobalStatus("请输入要咨询的内容", true)
                return
            end
            if #text > 1500 then
                setGlobalStatus("单条消息请控制在 500 字以内", true)
                return
            end
            state.chatSending = true
            setGlobalStatus("正在发送…")
            sendRequest(root, "POST", "/support/chat/send", {
                content = text,
                clientMsgId = makeRequestId("msg"),
            }, function(res, err)
                state.chatSending = false
                if not alive then return end
                if not res then
                    setGlobalStatus(err or "消息发送失败，请重试", true)
                    return
                end
                setInputText("")
                if type(res.message) == "table" then
                    state.initialHistoryLoaded = true
                    appendTimelineMessage(res.message)
                    state.lastMsgId = math.max(state.lastMsgId, tonumber(res.message.id) or state.lastMsgId)
                end
                setGlobalStatus("已发送，等待客服回复")
                renderChatMessages()
            end)
        end

        local sendBtn = ui.button(bodyHost, "发送", 116, 50, leftW - 58, 31, doSend, "primary")
        sendBtn:setName("btnSendChat")

        -- 右侧信息与常见问题面板（支持配置拉取后原地刷新，不重置左侧输入框）
        local side = createSurface(bodyHost, "inset", rightW, bh - 6, rightX, 6, cc.p(0, 0), 1)
        if not side then side = ui.box(bodyHost, rightW, bh - 6, rightX, 6, ui.rail) end

        renderFaqPanel = function()
            if not side or (tolua and tolua.isnull and tolua.isnull(side)) then return end
            side:removeAllChildren()
            ui.box(side, 4, 18, 16, bh - 36, ui.gold):setTouchEnabled(false)
            local faqTitle = ui.label(side, "自助问答 & 通道", 28, bh - 27, 19, ui.gold)
            faqTitle:setAnchorPoint(cc.p(0, 0.5))
            ui.box(side, rightW - 32, 1, 16, bh - 48, ui.theme.darkEdge):setTouchEnabled(false)

            local yTop = bh - 64
            if state.config.contactHint and state.config.contactHint ~= "" then
                local hintWrapped, hl = wrapText("联系方式：" .. state.config.contactHint, rightW - 36, 14)
                local ch = math.max(36, hl * 20 + 14)
                local boxCard = createSurface(side, "card-dark", rightW - 24, ch, 12, yTop - ch, cc.p(0, 0), 2)
                if not boxCard then boxCard = ui.box(side, rightW - 24, ch, 12, yTop - ch, ui.felt) end
                local cl = ui.label(boxCard, hintWrapped, 12, ch / 2, 14, ui.theme.paper)
                cl:setAnchorPoint(cc.p(0, 0.5))
                yTop = yTop - ch - 10
            end

            -- 常见问题列表
            local faqs = type(state.config.quickQuestions) == "table" and state.config.quickQuestions or {}
            local bottomReserve = (state.config.externalUrl and state.config.externalUrl ~= "") and 118 or 66
            local faqAreaH = math.max(120, yTop - bottomReserve)
            local faqScroll = makeScroll(side, 10, bottomReserve, rightW - 20, faqAreaH, 3)
            if #faqs == 0 then
                ui.label(faqScroll, "点击下方可直接提交正式工单", (rightW - 20) / 2, faqAreaH / 2, 14, ui.theme.lightMuted)
            else
                local itemH, gap = 52, 8
                local innerH = math.max(faqAreaH, #faqs * (itemH + gap) + 6)
                faqScroll:setInnerContainerSize(cc.size(rightW - 20, innerH))
                for i, faq in ipairs(faqs) do
                    local iy = innerH - i * (itemH + gap) + 4
                    local qBtn = createSurface(faqScroll, "card-dark", rightW - 24, itemH, 2, iy, cc.p(0, 0), 2)
                    if not qBtn then qBtn = ui.box(faqScroll, rightW - 24, itemH, 2, iy, ui.felt) end
                    qBtn:setTouchEnabled(true)
                    local ql = ui.label(qBtn, "Q: " .. tostring(faq.question or ""), 12, itemH / 2, 14, ui.theme.paper)
                    ql:setAnchorPoint(cc.p(0, 0.5))
                    fitLabelWidth(ql, rightW - 54)
                    ui.label(qBtn, "›", rightW - 38, itemH / 2, 18, ui.gold)
                    qBtn:addTouchEventListener(function(_, event)
                        if event == ccui.TouchEventType.ended then appendLocalFaq(faq) end
                    end)
                end
            end

            if state.config.externalUrl and state.config.externalUrl ~= "" then
                local extBtn = ui.button(side, "打开外部客服", rightW - 28, 42, rightW / 2, 84, function()
                    if cc.Application and cc.Application.getInstance then
                        cc.Application:getInstance():openURL(state.config.externalUrl)
                        setGlobalStatus("已调用系统打开外部客服链接")
                    end
                end)
                extBtn:setName("btnExternalSupport")
            end

            local toTicketBtn = ui.button(side, "提交正式工单 ›", rightW - 28, 44, rightW / 2, 34, function()
                switchTab("submit")
            end, "primary")
            toTicketBtn:setName("btnGoSubmitTicket")
        end

        renderFaqPanel()
        renderChatMessages()
    end

    -- ==================== Tab 2: 提交工单 ====================
    local function renderSubmitTab()
        bodyHost:removeAllChildren()
        local bw, bh = w - 56, 464
        local tray = createSurface(bodyHost, "inset", bw, bh - 6, 0, 6, cc.p(0, 0), 1)
        if not tray then tray = ui.box(bodyHost, bw, bh - 6, 0, 6, ui.rail) end

        if not state.config.ticketEnabled then
            ui.label(tray, "当前暂未开放自助提交工单，请使用在线客服咨询。", bw / 2, bh / 2, 22, ui.gold)
            return
        end

        -- 1. 问题类型选择
        local catLbl = ui.label(tray, "问题类型 *", 26, bh - 34, 18, ui.gold)
        catLbl:setAnchorPoint(cc.p(0, 0.5))
        local catPills = {}
        local function refreshCatPills()
            for _, cat in ipairs(CATEGORIES) do
                local btn = catPills[cat]
                if btn and skin.pill then
                    skin.pill(btn, state.submitCategory == cat, cat)
                end
            end
        end
        local startX = 136
        for i, cat in ipairs(CATEGORIES) do
            local pw = 118
            local px = startX + (i - 1) * (pw + 10) + pw / 2
            catPills[cat] = makePillButton(tray, "cat_" .. i, cat, pw, 36, px, bh - 34, state.submitCategory == cat, function()
                state.submitCategory = cat
                refreshCatPills()
            end)
        end

        -- 2. 工单标题 + 联系方式
        ui.label(tray, "工单标题", 26, bh - 92, 17, ui.theme.paper):setAnchorPoint(cc.p(0, 0.5))
        local titleField, setTitleText = makeEditBox(tray, ui, 118, bh - 114, 336, 44, "简述问题（选填，如：兑换码核销）", 100, false)
        if opts.prefillTitle then setTitleText(opts.prefillTitle) end

        ui.label(tray, "联系方式", 478, bh - 92, 17, ui.theme.paper):setAnchorPoint(cc.p(0, 0.5))
        local contactField, setContactText = makeEditBox(tray, ui, 570, bh - 114, 328, 44, "微信号或手机号（选填，方便回访）", 64, false)

        -- 3. 关联牌桌类型 + 牌桌编号（选填）
        ui.label(tray, "关联牌桌", 26, bh - 156, 17, ui.theme.paper):setAnchorPoint(cc.p(0, 0.5))
        local rkPills = {}
        local function refreshRkPills()
            for _, rk in ipairs(ROOM_KINDS) do
                local btn = rkPills[rk.key]
                if btn and skin.pill then
                    skin.pill(btn, state.submitRoomKind == rk.key, rk.label)
                end
            end
        end
        local rkX = 118
        for _, rk in ipairs(ROOM_KINDS) do
            local rw = rk.key == "douniu" and 120 or 98
            rkPills[rk.key] = makePillButton(tray, "rk_" .. rk.key, rk.label, rw, 36, rkX + rw / 2, bh - 156, state.submitRoomKind == rk.key, function()
                state.submitRoomKind = rk.key
                refreshRkPills()
            end)
            rkX = rkX + rw + 8
        end
        local roomField, setRoomText = makeEditBox(tray, ui, 478, bh - 178, 420, 44, "关联 8 位房号 / 邀请码 / 桌号（选填，纯数字）", 18, true)

        -- 4. 问题描述
        ui.label(tray, "问题描述 *", 26, bh - 220, 17, ui.gold):setAnchorPoint(cc.p(0, 0.5))
        ui.label(tray, "请写明发生时间、订单号、兑换码或具体现象（5 至 1000 字）", 128, bh - 220, 14, ui.theme.lightMuted):setAnchorPoint(cc.p(0, 0.5))
        local descField, setDescText = makeEditBox(tray, ui, 26, bh - 318, bw - 52, 76, "请详细描述您遇到的问题，客服处理后将通过工单回复通知您…", 1000, false)
        if opts.prefillDescription then setDescText(opts.prefillDescription) end

        local formFeedback = ui.label(tray, "", bw / 2, 108, 16, ui.gold)
        local function setFormMsg(msg, isErr)
            formFeedback:setColor(isErr and ui.theme.accent or ui.gold)
            formFeedback:setString(msg or "")
        end

        local resetBtn = ui.button(tray, "清空重填", 154, 48, bw / 2 - 120, 50, function()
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
            -- 按 UTF-8 字符数估算最少 5 字
            local charCount = 0
            for _ in desc:gmatch("[^\128-\191][\128-\191]*") do charCount = charCount + 1 end
            if charCount < 5 then
                setFormMsg("请填写至少 5 个字的问题描述，方便客服核实", true)
                return
            end
            if roomCode ~= "" and not roomCode:match("^[0-9]+$") then
                setFormMsg("关联牌桌编号只能填写数字", true)
                return
            end
            state.submitBusy = true
            setFormMsg("正在提交工单…")
            sendRequest(root, "POST", "/support/tickets/create", {
                category = state.submitCategory,
                title = title,
                contact = contact,
                roomKind = state.submitRoomKind,
                roomCode = roomCode ~= "" and roomCode or nil,
                description = desc,
                requestId = makeRequestId("tkt"),
            }, function(created, err)
                state.submitBusy = false
                if not alive then return end
                if not created then
                    setFormMsg(err or "提交工单失败，请稍后重试", true)
                    return
                end
                setTitleText("")
                setContactText("")
                setRoomText("")
                setDescText("")
                setGlobalStatus("工单 #" .. tostring(created.id) .. " 已提交")
                state.selectedTicket = created
                state.selectedEvents = {}
                state.tab = "tickets"
                updateTabCaptions()
                loadTicketDetail(created.id)
            end)
        end, "primary")
        submitBtn:setName("btnSubmitTicket")
    end

    -- ==================== Tab 3: 我的工单（列表 + 详情 + 补充回复） ====================
    local function renderTicketDetailTab()
        bodyHost:removeAllChildren()
        local bw, bh = w - 56, 464
        local t = state.selectedTicket
        local tray = createSurface(bodyHost, "inset", bw, bh - 6, 0, 6, cc.p(0, 0), 1)
        if not tray then tray = ui.box(bodyHost, bw, bh - 6, 0, 6, ui.rail) end

        local backBtn = ui.button(tray, "‹ 返回工单列表", 156, 36, 94, bh - 34, function()
            state.selectedTicket = nil
            state.selectedEvents = {}
            loadTickets()
        end)
        backBtn:setName("btnBackTicketList")

        local isResolved = t.state == "resolved"
        local headInfo = "工单 #" .. tostring(t.id) .. "  ·  " .. tostring(t.category or "")
            .. (t.roomCode and t.roomCode ~= "" and ("  ·  牌桌 " .. tostring(t.roomCode)) or "")
        local headLbl = ui.label(tray, headInfo, 188, bh - 34, 18, ui.gold)
        headLbl:setAnchorPoint(cc.p(0, 0.5))
        fitLabelWidth(headLbl, 560)

        local badge = ui.box(tray, 88, 30, bw - 106, bh - 49, isResolved and JADE or ui.theme.accent)
        ui.label(badge, isResolved and "已结单" or "待处理", 44, 15, 15, ui.theme.paper)
        ui.box(tray, bw - 32, 1, 16, bh - 60, ui.theme.darkEdge):setTouchEnabled(false)

        local bottomH = isResolved and 16 or 70
        local scrollH = bh - 70 - bottomH
        local sv = makeScroll(tray, 14, bottomH + 4, bw - 28, scrollH, 3)
        local sw = bw - 28

        -- 拼装详情与时间线块
        local blocks = {}
        local totalH = 12
        local function addBlock(header, body, kind)
            local wrapped, lc = wrapText(body, sw - 52, 16)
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
            local tag = tostring(ev.action or "进展") .. "  ·  " .. tostring(ev.operatorName or "") .. "  ·  " .. shortTime(ev.createdAt)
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
                card = ui.box(sv, sw - 12, b.h, 6, cy, JADE_BG)
                ui.box(card, 4, b.h - 14, 10, 7, JADE):setTouchEnabled(false)
            else
                card = createSurface(sv, b.kind == "staff" and "card-featured" or "card-dark", sw - 12, b.h, 6, cy, cc.p(0, 0), 2)
                if not card then card = ui.box(sv, sw - 12, b.h, 6, cy, ui.theme.surface) end
            end
            local hl = ui.label(card, b.header, 22, b.h - 18, 14, b.kind == "resolved" and ui.theme.paper or ui.gold)
            hl:setAnchorPoint(cc.p(0, 0.5))
            fitLabelWidth(hl, sw - 54)
            local bl = ui.label(card, b.body, 22, (b.h - 32) / 2, 16, ui.theme.paper)
            bl:setAnchorPoint(cc.p(0, 0.5))
            if bl.setTextAreaSize then bl:setTextAreaSize(cc.size(sw - 52, 0)) end
            cy = cy - 10
        end
        if state.scrollTicketBottom then
            state.scrollTicketBottom = false
            pinScrollBottom(sv, function() return alive end)
        end

        if not isResolved then
            local replyField, setReplyText = makeEditBox(tray, ui, 16, 12, bw - 178, 48, "继续补充说明或回复客服…", 500, false)
            local replyBusy = false
            local replyBtn = ui.button(tray, "补充说明", 136, 48, bw - 84, 36, function()
                if replyBusy then return end
                local text = (replyField:getText() or ""):match("^%s*(.-)%s*$")
                if text == "" then
                    setGlobalStatus("请输入要补充的说明内容", true)
                    return
                end
                replyBusy = true
                setGlobalStatus("正在提交补充说明…")
                sendRequest(root, "POST", "/support/tickets/" .. tostring(t.id) .. "/reply", {content = text}, function(res, err)
                    replyBusy = false
                    if not alive then return end
                    if not res then
                        setGlobalStatus(err or "补充失败，请重试", true)
                        return
                    end
                    setReplyText("")
                    setGlobalStatus("补充说明已发送")
                    state.scrollTicketBottom = true
                    loadTicketDetail(t.id)
                end)
            end, "primary")
            replyBtn:setName("btnTicketFollowup")
        end
    end

    local function renderTicketsListTab()
        bodyHost:removeAllChildren()
        local bw, bh = w - 56, 464
        local tray = createSurface(bodyHost, "inset", bw, bh - 6, 0, 6, cc.p(0, 0), 1)
        if not tray then tray = ui.box(bodyHost, bw, bh - 6, 0, 6, ui.rail) end

        -- 顶部筛选条
        local filters = {
            {key = "all", label = "全部工单"},
            {key = "open", label = "待处理"},
            {key = "resolved", label = "已结单"},
        }
        local fx = 22
        for _, f in ipairs(filters) do
            local fw = 110
            makePillButton(tray, "tfilter_" .. f.key, f.label, fw, 34, fx + fw / 2, bh - 34, state.ticketFilter == f.key, function()
                if state.ticketFilter ~= f.key then
                    state.ticketFilter = f.key
                    loadTickets()
                end
            end)
            fx = fx + fw + 10
        end

        ui.button(tray, "+ 新建工单", 132, 36, bw - 86, bh - 34, function()
            switchTab("submit")
        end, "primary")

        ui.box(tray, bw - 32, 1, 16, bh - 58, ui.theme.darkEdge):setTouchEnabled(false)

        local sv = makeScroll(tray, 14, 14, bw - 28, bh - 82, 3)
        local sw, sh = bw - 28, bh - 82
        if state.ticketLoading and #state.tickets == 0 then
            ui.label(sv, "正在加载您的工单记录…", sw / 2, sh / 2, 19, ui.theme.lightMuted)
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
            local card = createSurface(sv, (tonumber(t.playerUnread) or 0) > 0 and "card-featured" or "card-dark", sw - 8, rowH, 4, ry, cc.p(0, 0), 2)
            if not card then card = ui.box(sv, sw - 8, rowH, 4, ry, ui.theme.surface) end
            card:setTouchEnabled(true)

            local isResolved = t.state == "resolved"
            ui.box(card, 4, rowH - 20, 12, 10, isResolved and JADE or ui.gold):setTouchEnabled(false)

            local titleText = "#" .. tostring(t.id) .. "  [" .. tostring(t.category or "") .. "]  " .. tostring(t.title or "")
            local tl = ui.label(card, titleText, 28, rowH - 26, 18, ui.theme.paper)
            tl:setAnchorPoint(cc.p(0, 0.5))
            fitLabelWidth(tl, sw - 260)

            local descText = tostring(t.description or ""):gsub("\n", " ")
            if #descText > 90 then descText = descText:sub(1, 90) .. "…" end
            local dl = ui.label(card, descText, 28, 30, 14, ui.theme.lightMuted)
            dl:setAnchorPoint(cc.p(0, 0.5))
            fitLabelWidth(dl, sw - 280)

            local statusBox = ui.box(card, 76, 26, sw - 204, rowH - 38, isResolved and JADE or ui.theme.accent)
            ui.label(statusBox, isResolved and "已结单" or "待处理", 38, 13, 13, ui.theme.paper)

            if (tonumber(t.playerUnread) or 0) > 0 then
                local uBox = ui.box(card, 66, 24, sw - 278, rowH - 37, CRIMSON_BADGE)
                ui.label(uBox, "新回复", 33, 12, 12, ui.theme.paper)
            end

            local timeLbl = ui.label(card, shortTime(t.createdAt), sw - 124, 24, 13, ui.theme.lightMuted)
            timeLbl:setAnchorPoint(cc.p(1, 0.5))

            local viewLbl = ui.label(card, "查看详情 ›", sw - 26, rowH / 2, 16, ui.gold)
            viewLbl:setAnchorPoint(cc.p(1, 0.5))

            card:addTouchEventListener(function(_, event)
                if event == ccui.TouchEventType.ended then
                    loadTicketDetail(t.id)
                end
            end)
        end
    end

    loadTicketDetail = function(caseId)
        setGlobalStatus("正在加载工单详情…")
        sendRequest(root, "GET", "/support/tickets/" .. tostring(caseId), nil, function(data, err)
            if not alive then return end
            if not data or type(data.ticket) ~= "table" then
                setGlobalStatus(err or "加载工单详情失败", true)
                return
            end
            state.selectedTicket = data.ticket
            state.selectedEvents = type(data.events) == "table" and data.events or {}
            -- 同步清零列表缓存里的未读数
            local totalU = 0
            for _, item in ipairs(state.tickets) do
                if item.id == caseId then item.playerUnread = 0 end
                totalU = totalU + (tonumber(item.playerUnread) or 0)
            end
            state.ticketUnread = totalU
            updateTabCaptions()
            setGlobalStatus("")
            if state.tab == "tickets" then renderTicketDetailTab() end
        end)
    end

    loadTickets = function()
        state.ticketLoading = true
        if state.tab == "tickets" and not state.selectedTicket then renderTicketsListTab() end
        sendRequest(root, "GET", "/support/tickets?state=" .. tostring(state.ticketFilter), nil, function(data, err)
            state.ticketLoading = false
            if not alive then return end
            if not data then
                setGlobalStatus(err or "加载工单列表失败", true)
                return
            end
            state.tickets = type(data.tickets) == "table" and data.tickets or {}
            local unreadSum = 0
            for _, item in ipairs(state.tickets) do
                unreadSum = unreadSum + (tonumber(item.playerUnread) or 0)
            end
            if state.ticketFilter == "all" then state.ticketUnread = unreadSum end
            updateTabCaptions()
            setGlobalStatus("")
            if state.tab == "tickets" and not state.selectedTicket then renderTicketsListTab() end
        end)
    end

    renderCurrentTab = function()
        updateTabCaptions()
        if state.tab == "chat" then
            renderChatTab()
            startChatPolling()
        elseif state.tab == "submit" then
            stopPolling()
            renderSubmitTab()
        else
            stopPolling()
            if state.selectedTicket then
                renderTicketDetailTab()
            else
                renderTicketsListTab()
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
            loadChat(false)
        elseif nextTab == "tickets" then
            loadTickets()
        end
    end

    ui.button(stage, "刷新", 88, 36, w - 118, headerY, function()
        if state.tab == "chat" then
            loadChat(false)
        elseif state.tab == "tickets" then
            if state.selectedTicket then
                loadTicketDetail(state.selectedTicket.id)
            else
                loadTickets()
            end
        else
            M.fetchSummary(root, function(summary)
                if summary and alive then
                    state.config = summary
                    renderSubmitTab()
                end
            end)
        end
    end)

    -- 首次打开：拉取摘要配置与当前页数据
    renderCurrentTab()
    M.fetchSummary(root, function(summary)
        if not alive or not summary then return end
        state.config = summary
        state.chatUnread = tonumber(summary.chatUnread) or 0
        state.ticketUnread = tonumber(summary.ticketUnread) or 0
        titleLbl:setString(state.config.serviceTitle or "客服中心")
        hoursLbl:setString("人工服务：" .. tostring(state.config.serviceHours or "每日 09:00 - 24:00"))
        updateTabCaptions()
        if state.tab == "submit" then renderSubmitTab() end
    end)
    if state.tab == "chat" then
        loadChat(false)
    elseif state.tab == "tickets" then
        loadTickets()
    end
end

return M

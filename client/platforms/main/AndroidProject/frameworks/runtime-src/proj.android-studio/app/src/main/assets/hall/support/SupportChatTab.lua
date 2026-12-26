-- 客服中心「在线客服」页签模块：
-- 负责统一时间线管理（服务端消息 + 本地自助问答按产生先后顺序混合展示）、
-- 实时对话气泡渲染、右侧常见问题/联系方式通道以及底部消息发送。
local api = require("hall.support.SupportApi")

local FALLBACK_QUICK_QUESTIONS = {
    {
        question = "房卡、金币或充值到账异常怎么办？",
        answer = "请先在大厅点击右上角刷新余额；若仍未到账，请切换「提交工单」并附上订单号或充值时间，客服将第一时间为您核查处理。",
    },
    {
        question = "牌局掉线或房间结算有疑问如何反馈？",
        answer = "掉线后重新进入大厅将自动重连原牌局；若对结算有疑问，可在「战绩」页一键复制房号后提交工单，便于快速定位牌谱。",
    },
    {
        question = "提交工单后一般多久回复？",
        answer = "客服会按提交顺序及时处理，回复后「我的工单」页签将显示红点提示，点击对应工单即可查看详情与继续补充。",
    },
}

local M = {}

-- 向统一时间线追加单条消息：已存在的服务端消息按字符串化 id 原地更新，避免改变时间顺序或数字/字符串类型重复
local function appendTimelineMessage(state, msg)
    if type(msg) ~= "table" then return false end
    local id = msg.id
    if id ~= nil then
        local key = tostring(id)
        local existing = state.seenMsgIds[key]
        if existing then
            existing.senderType = msg.senderType or existing.senderType
            existing.senderName = msg.senderName or existing.senderName
            existing.content = msg.content or existing.content
            existing.createdAt = msg.createdAt or existing.createdAt
            return false
        end
        state.seenMsgIds[key] = msg
    end
    state.timeline[#state.timeline + 1] = msg
    return true
end

-- 合并服务端返回的消息列表：
-- 1) 首次全量加载时将历史记录排在首帧内可能触发的本地问答之前；
-- 2) 后续增量轮询或手动刷新时，仅原地更新既有消息并将新消息严格追加在最底部。
local function mergeServerMessages(state, incoming, isFullLoad)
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
            local key = m.id ~= nil and tostring(m.id) or nil
            if key == nil or not state.seenMsgIds[key] then
                if key ~= nil then state.seenMsgIds[key] = m end
                prefix[#prefix + 1] = m
                added = true
            else
                appendTimelineMessage(state, m)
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
        if appendTimelineMessage(state, m) then added = true end
    end
    return added
end

-- 创建「在线客服」页签控制器，绑定到客服中心弹窗上下文 ctx
function M.create(ctx)
    local state = ctx.state
    local ui = ctx.ui
    local bw, bh = ctx.bodyWidth, ctx.bodyHeight
    local chatScroll, chatStatusLbl, renderFaqPanel, sendBtnRef, load

    -- 渲染对话消息流：欢迎语置顶，后续消息按时间先后自上而下排布并自动滚底
    local function renderMessages()
        if not chatScroll or (tolua and tolua.isnull and tolua.isnull(chatScroll)) then return end
        chatScroll:removeAllChildren()
        local sw = chatScroll:getContentSize().width
        local sh = chatScroll:getContentSize().height

        if state.chatLoading and not state.initialHistoryLoaded and #state.timeline == 0 then
            ui.label(chatScroll, "正在连接在线客服…", sw / 2, sh / 2 + 10, 19, ui.gold)
            ui.label(chatScroll, "正在同步历史对话记录，请稍候", sw / 2, sh / 2 - 22, 14, ui.theme.lightMuted)
            return
        end
        if state.chatError and not state.initialHistoryLoaded and #state.timeline == 0 then
            ui.label(chatScroll, "在线客服连接失败", sw / 2, sh / 2 + 44, 21, ui.theme.paper)
            ui.label(chatScroll, tostring(state.chatError), sw / 2, sh / 2 + 12, 14, ui.theme.lightMuted)
            ui.button(chatScroll, "重新连接", 148, 42, sw / 2, sh / 2 - 34, function()
                if load then load(false) end
            end, "primary")
            return
        end

        local combined = {
            {
                senderType = "system",
                senderName = "在线客服",
                content = state.config.onlineChatEnabled and state.config.welcomeMessage or state.config.offlineMessage,
                createdAt = "",
            },
        }
        for _, m in ipairs(state.timeline) do combined[#combined + 1] = m end

        -- 预计算每条气泡的行数、自适应宽度与总内容高度
        local blocks = {}
        local totalH = 16
        local bubbleMaxW = sw - 124
        for _, m in ipairs(combined) do
            local isSystem = m.senderType == "system"
            local fontSize = isSystem and 15 or 17
            local wrapMaxW = isSystem and (sw - 64) or (bubbleMaxW - 36)
            local wrapped, lineCount, maxLineW = api.wrapText(m.content, wrapMaxW, fontSize)
            local textH = math.max(24, lineCount * (fontSize + 7))
            local itemH = isSystem and (textH + 20) or (textH + 22)
            local blockH = isSystem and (itemH + 14) or (itemH + 34)
            local bubbleW = isSystem and (sw - 36) or math.max(96, math.min(bubbleMaxW, math.ceil(maxLineW) + 44))
            blocks[#blocks + 1] = {
                msg = m,
                wrapped = wrapped,
                lineCount = lineCount,
                bubbleW = bubbleW,
                bh = itemH,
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
                local card = api.createSurface(chatScroll, "inset", cardW, b.bh, 18, cardY, cc.p(0, 0), 2)
                if not card then card = ui.box(chatScroll, cardW, b.bh, 18, cardY, ui.rail) end
                local lbl = ui.label(card, b.wrapped, cardW / 2, b.bh / 2, b.fontSize, ui.gold)
                if lbl.setTextHorizontalAlignment and cc.TEXT_ALIGNMENT_CENTER then
                    lbl:setTextHorizontalAlignment(cc.TEXT_ALIGNMENT_CENTER)
                end
                cursorY = cardY - 14
            else
                local isPlayer = m.senderType == "player"
                local metaY = cursorY - 10
                local metaText = (isPlayer and "我" or ((m.senderName and m.senderName ~= "") and m.senderName or "在线客服"))
                    .. ((m.createdAt and m.createdAt ~= "") and ("  ·  " .. api.shortTime(m.createdAt)) or "")
                local meta = ui.label(chatScroll, metaText, isPlayer and (sw - 18) or 18, metaY, 13,
                    isPlayer and ui.gold or ui.theme.lightMuted)
                meta:setAnchorPoint(cc.p(isPlayer and 1 or 0, 0.5))

                local bubbleW = b.bubbleW
                local bubbleX = isPlayer and (sw - 18 - bubbleW) or 18
                local bubbleY = cursorY - 22 - b.bh
                local card = api.createSurface(chatScroll, isPlayer and "card-featured" or "card-dark",
                    bubbleW, b.bh, bubbleX, bubbleY, cc.p(0, 0), 2)
                if not card then
                    card = ui.box(chatScroll, bubbleW, b.bh, bubbleX, bubbleY,
                        isPlayer and ui.theme.accent or ui.theme.surface)
                end
                local textLbl = ui.label(card, b.wrapped, 18, b.bh / 2, b.fontSize, ui.theme.paper)
                textLbl:setAnchorPoint(cc.p(0, 0.5))
                if b.lineCount > 1 and textLbl.setTextAreaSize then
                    textLbl:setTextAreaSize(cc.size(bubbleW - 32, 0))
                end
                cursorY = bubbleY - 12
            end
        end
        api.pinScrollBottom(chatScroll, ctx.isAlive)
    end

    -- 点击右侧常见问题后，将一问一答直接追加至对话时间线末尾
    local function appendLocalFaq(faq)
        appendTimelineMessage(state, {
            senderType = "player",
            senderName = "我",
            content = faq.question,
            createdAt = "快捷提问",
            _local = true,
        })
        appendTimelineMessage(state, {
            senderType = "staff",
            senderName = "自助问答",
            content = faq.answer,
            createdAt = "即时解答",
            _local = true,
        })
        renderMessages()
    end

    -- 拉取在线客服历史记录或按 lastMsgId 增量轮询新消息
    load = function(incremental)
        if state.chatLoading or not ctx.isAlive() then return end
        state.chatLoading = true
        if not incremental then
            state.chatError = nil
            if state.tab == "chat" and not state.initialHistoryLoaded and #state.timeline == 0 then
                renderMessages()
            end
        end
        local afterId = incremental and state.lastMsgId or 0
        api.sendRequest(ctx.root, "GET",
            "/support/chat/messages?afterId=" .. tostring(afterId) .. "&markRead=true",
            nil, function(data, err)
                state.chatLoading = false
                if not ctx.isAlive() then return end
                if not data then
                    if not incremental then
                        state.chatError = err or "连接客服失败，请检查网络后重试"
                        if chatStatusLbl and not (tolua and tolua.isnull and tolua.isnull(chatStatusLbl)) then
                            chatStatusLbl:setString(state.chatError)
                        end
                        ctx.setGlobalStatus(state.chatError, true)
                        if state.tab == "chat" then renderMessages() end
                    end
                    return
                end
                state.chatError = nil
                if chatStatusLbl and not (tolua and tolua.isnull and tolua.isnull(chatStatusLbl)) then
                    chatStatusLbl:setString("")
                end
                if type(data.config) == "table" then
                    ctx.applyConfig(data.config)
                end
                if type(data.session) == "table" then
                    state.sessionStatus = data.session.status or "none"
                end
                state.chatUnread = 0
                ctx.updateTabCaptions()
                local incoming = type(data.messages) == "table" and data.messages or {}
                local added = mergeServerMessages(state, incoming, not incremental)
                state.lastMsgId = math.max(state.lastMsgId, tonumber(data.lastId) or state.lastMsgId)
                if state.tab == "chat" then
                    if not incremental then
                        if chatScroll and not (tolua and tolua.isnull and tolua.isnull(chatScroll)) then
                            if renderFaqPanel then renderFaqPanel() end
                            renderMessages()
                        else
                            ctx.renderCurrentTab()
                        end
                    elseif added then
                        renderMessages()
                    end
                end
                if not incremental then ctx.setGlobalStatus("在线客服已连接") end
            end)
    end

    -- 渲染「在线客服」主界面：左侧消息区 + 底部发送栏 + 右侧自助问答/转工单通道
    local function render()
        ctx.bodyHost:removeAllChildren()
        local leftW = 638
        local rightX = leftW + 14
        local rightW = bw - rightX

        -- 左侧对话滚动框
        local chatBox = api.createSurface(ctx.bodyHost, "inset", leftW, bh - 68, 0, 68, cc.p(0, 0), 1)
        if not chatBox then chatBox = ui.box(ctx.bodyHost, leftW, bh - 68, 0, 68, ui.rail) end
        chatScroll = api.makeScroll(chatBox, 4, 6, leftW - 8, bh - 80, 3)

        -- 底部消息输入与发送按钮
        local inputField, setInputText = api.makeEditBox(ctx.bodyHost, ui, 0, 6, leftW - 126, 50,
            state.config.onlineChatEnabled and "请输入咨询内容，发送后客服实时回复…" or "当前在线客服暂忙，请切换提交工单", 500, false)
        chatStatusLbl = ui.label(ctx.bodyHost, "", leftW - 134, 60, 12, ui.gold)
        chatStatusLbl:setAnchorPoint(cc.p(1, 0.5))

        local function doSend()
            if state.chatSending then return end
            if not state.config.onlineChatEnabled then
                ctx.setGlobalStatus(state.config.offlineMessage or "当前在线客服暂忙，请提交工单", true)
                return
            end
            local text = (inputField:getText() or ""):match("^%s*(.-)%s*$")
            if text == "" then
                ctx.setGlobalStatus("请输入要咨询的内容", true)
                return
            end
            if api.countUtf8Chars(text) > 500 then
                ctx.setGlobalStatus("单条消息请控制在 500 字以内", true)
                return
            end
            -- 同一文本在网络超时重试时复用相同 clientMsgId，确保后端幂等去重不产生重复消息
            if not state.pendingChatReq or state.pendingChatReq.text ~= text then
                state.pendingChatReq = {text = text, id = api.makeRequestId("msg")}
            end
            state.chatSending = true
            if sendBtnRef and not (tolua and tolua.isnull and tolua.isnull(sendBtnRef)) then
                sendBtnRef:setEnabled(false)
                if sendBtnRef.setTitleText then sendBtnRef:setTitleText("发送中…") end
            end
            ctx.setGlobalStatus("正在发送…")
            api.sendRequest(ctx.root, "POST", "/support/chat/send", {
                content = text,
                clientMsgId = state.pendingChatReq.id,
            }, function(res, err)
                state.chatSending = false
                if sendBtnRef and not (tolua and tolua.isnull and tolua.isnull(sendBtnRef)) then
                    sendBtnRef:setEnabled(true)
                    if sendBtnRef.setTitleText then sendBtnRef:setTitleText("发送") end
                end
                if not ctx.isAlive() then return end
                if not res then
                    ctx.setGlobalStatus(err or "消息发送失败，请重试", true)
                    return
                end
                state.pendingChatReq = nil
                setInputText("")
                if type(res.message) == "table" then
                    state.initialHistoryLoaded = true
                    appendTimelineMessage(state, res.message)
                    state.lastMsgId = math.max(state.lastMsgId, tonumber(res.message.id) or state.lastMsgId)
                end
                ctx.setGlobalStatus("已发送，等待客服回复")
                renderMessages()
            end)
        end

        local sendBtn = ui.button(ctx.bodyHost, "发送", 116, 50, leftW - 58, 31, doSend, "primary")
        sendBtn:setName("btnSendChat")
        sendBtnRef = sendBtn

        -- 右侧信息与常见问题面板（支持配置刷新后原地重绘，不打断左侧输入）
        local side = api.createSurface(ctx.bodyHost, "inset", rightW, bh - 6, rightX, 6, cc.p(0, 0), 1)
        if not side then side = ui.box(ctx.bodyHost, rightW, bh - 6, rightX, 6, ui.rail) end

        renderFaqPanel = function()
            if not side or (tolua and tolua.isnull and tolua.isnull(side)) then return end
            side:removeAllChildren()
            ui.box(side, 4, 18, 16, bh - 36, ui.gold):setTouchEnabled(false)
            local faqTitle = ui.label(side, "自助问答 & 通道", 28, bh - 27, 19, ui.gold)
            faqTitle:setAnchorPoint(cc.p(0, 0.5))
            ui.box(side, rightW - 32, 1, 16, bh - 48, ui.theme.darkEdge):setTouchEnabled(false)

            local yTop = bh - 64
            if state.config.contactHint and state.config.contactHint ~= "" then
                local hintWrapped, hl = api.wrapText("联系方式：" .. state.config.contactHint, rightW - 36, 14)
                local ch = math.max(36, hl * 20 + 14)
                local boxCard = api.createSurface(side, "card-dark", rightW - 24, ch, 12, yTop - ch, cc.p(0, 0), 2)
                if not boxCard then boxCard = ui.box(side, rightW - 24, ch, 12, yTop - ch, ui.felt) end
                local cl = ui.label(boxCard, hintWrapped, 12, ch / 2, 14, ui.theme.paper)
                cl:setAnchorPoint(cc.p(0, 0.5))
                yTop = yTop - ch - 10
            end

            -- 常见问题快捷按钮列表
            local rawFaqs = type(state.config.quickQuestions) == "table" and state.config.quickQuestions or {}
            local faqs = (#rawFaqs > 0) and rawFaqs or FALLBACK_QUICK_QUESTIONS
            local bottomReserve = (state.config.externalUrl and state.config.externalUrl ~= "") and 118 or 66
            local faqAreaH = math.max(120, yTop - bottomReserve)
            local faqScroll = api.makeScroll(side, 10, bottomReserve, rightW - 20, faqAreaH, 3)
            if #faqs == 0 then
                ui.label(faqScroll, "点击下方可直接提交正式工单", (rightW - 20) / 2, faqAreaH / 2, 14, ui.theme.lightMuted)
            else
                local itemH, gap = 52, 8
                local innerH = math.max(faqAreaH, #faqs * (itemH + gap) + 6)
                faqScroll:setInnerContainerSize(cc.size(rightW - 20, innerH))
                for i, faq in ipairs(faqs) do
                    local iy = innerH - i * (itemH + gap) + 4
                    local qBtn = api.createSurface(faqScroll, "card-dark", rightW - 24, itemH, 2, iy, cc.p(0, 0), 2)
                    if not qBtn then qBtn = ui.box(faqScroll, rightW - 24, itemH, 2, iy, ui.felt) end
                    qBtn:setTouchEnabled(true)
                    local ql = ui.label(qBtn, "Q: " .. tostring(faq.question or ""), 12, itemH / 2, 14, ui.theme.paper)
                    ql:setAnchorPoint(cc.p(0, 0.5))
                    api.fitLabelWidth(ql, rightW - 54)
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
                        ctx.setGlobalStatus("已调用系统打开外部客服链接")
                    end
                end)
                extBtn:setName("btnExternalSupport")
            end

            local toTicketBtn = ui.button(side, "提交正式工单 ›", rightW - 28, 44, rightW / 2, 34, function()
                ctx.switchTab("submit")
            end, "primary")
            toTicketBtn:setName("btnGoSubmitTicket")
        end

        renderFaqPanel()
        renderMessages()
    end

    return {
        render = render,
        load = load,
        renderMessages = renderMessages,
    }
end

return M

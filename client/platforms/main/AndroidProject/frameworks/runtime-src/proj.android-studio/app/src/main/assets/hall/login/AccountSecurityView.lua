-- 第三方微信回调登录、双模式选择、用户名初始化/配置与微信绑定统一界面。
local M = {}
local theme = require("hall.Theme")
local ticket = require("hall.TicketSkin")
local channels = require("hall.login.ChannelSettings")
local box, label, onTap = ticket.box, ticket.label, ticket.tap
local jade = cc.c3b(32, 92, 65)

local function showTip(message)
    if not message or message == "" then return end
    local ok, vm = pcall(require, "hall.tool.viewManager")
    if ok and vm and vm.showTip then vm:showTip({text = message}) end
end

local function rememberAccount(account)
    if not (cc and cc.UserDefault and type(account) == "string" and account ~= "") then return end
    local prefs = cc.UserDefault:getInstance()
    if prefs and prefs.setStringForKey then
        prefs:setStringForKey("qiangyun_last_account", account)
        if prefs.flush then prefs:flush() end
    end
end

local function screenSize()
    return cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
end

local function authQuery()
    local uid = USER_INFO and USER_INFO.uid
    local tok = token or (USER_INFO and USER_INFO.token)
    if not uid or not tok or tok == "" then return nil end
    local enc = string.urlencode or function(s) return tostring(s) end
    return "XYUid=" .. enc(tostring(uid)) .. "&XYToken=" .. enc(tostring(tok))
end

local function sendJson(view, method, url, payload, callback)
    local xhr = cc.XMLHttpRequest:new()
    xhr:open(method, url)
    if method == "POST" then
        xhr:setRequestHeader("Content-Type", "application/json; charset=utf-8")
    end
    xhr.timeout = 15
    xhr:registerScriptHandler(function()
        if xhr.readyState ~= nil and xhr.readyState ~= 4 then return end
        xhr:unregisterScriptHandler()
        if view and (tolua.isnull(view) or view:getParent() == nil) then return end
        if xhr.status ~= 200 then
            local okErr, parsedErr = pcall(json.decode, xhr.response or "")
            local errMsg = okErr and type(parsedErr) == "table" and (parsedErr.message or parsedErr.error) or nil
            callback(nil, errMsg)
            return
        end
        local ok, result = pcall(json.decode, xhr.response)
        callback(ok and type(result) == "table" and result or {returnCode = "1", error = "服务响应异常"})
    end)
    xhr:send(method == "POST" and json.encode(payload or {}) or "")
end

local function copyToClipboard(title, toastText, text)
    if device and device.platform == "android" then
        local ok = require("cocos.cocos2d.luaj").callStaticMethod(
            "com/j/joker/mobile/PlayerShare", "send",
            {"copy", title or "强运", toastText or "已复制到剪贴板", text or "", ""},
            "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V"
        )
        return ok == true
    end
    return false
end

local function openWechatClient()
    if device and device.platform == "android" then
        local ok, res = require("cocos.cocos2d.luaj").callStaticMethod(
            "com/j/joker/mobile/WechatLogin", "openWechatApp", {}, "()Ljava/lang/String;"
        )
        return ok and res or "error"
    end
    return "unsupported"
end

local function formatRecoveryLines(code)
    local groups = {}
    for group in tostring(code or ""):gmatch("....") do groups[#groups + 1] = group end
    if #groups >= 8 then
        local l1 = table.concat(groups, "-", 1, 4)
        local l2 = table.concat(groups, "-", 5, 8)
        return l1, l2, l1 .. "-" .. l2
    end
    local raw = tostring(code or "")
    return raw, "", raw
end

local function createOverlay(parent, name, zOrder, onBackdrop)
    local host = parent or (SCENENOW and SCENENOW.scene)
    if not host then return nil end
    local prev = host:getChildByName(name)
    if prev then prev:removeFromParent() end
    local size = screenSize()
    local overlay = box(host, size.width, size.height, size.width / 2, size.height / 2, theme.ink)
    overlay:setName(name)
    overlay:setLocalZOrder(zOrder or 1260)
    overlay:setBackGroundColorOpacity(176)
    overlay:setTouchEnabled(true)
    overlay:addTouchEventListener(function(_, event)
        if event == ccui.TouchEventType.ended and onBackdrop then onBackdrop() end
    end)
    return overlay, size
end

local function createInputRow(parent, caption, y, secret, wideWidth)
    local width, height = wideWidth or 366, 50
    label(parent, caption, 20, 44, y, theme.ink):setAnchorPoint(cc.p(0, 0.5))
    local rim = box(parent, width, height, 404, y, theme.paperEdge)
    box(rim, width - 2, height - 2, width / 2, height / 2, theme.field)
    local focusLine = box(rim, width - 2, 3, width / 2, 2, theme.accent)
    focusLine:setVisible(false)
    local field = ccui.EditBox:create(cc.size(width - 26, height - 4), ccui.Scale9Sprite:create())
    field:setPosition(width / 2, height / 2)
    field:setInputMode(cc.EDITBOX_INPUT_MODE_SINGLELINE)
    field:setInputFlag(secret and cc.EDITBOX_INPUT_FLAG_PASSWORD or cc.EDITBOX_INPUT_FLAG_SENSITIVE)
    field:setMaxLength(secret and 64 or 20)
    field:setFontColor(theme.ink)
    field:setFontSize(22)
    field:setFontName(theme.font)
    local hint = label(rim, "", 18, 14, height / 2, theme.muted)
    hint:setAnchorPoint(cc.p(0, 0.5))
    field:registerScriptEditBoxHandler(function(event)
        local editing = event == "began" or event == "changed"
        hint:setVisible(not editing and field:getText() == "")
        focusLine:setVisible(editing)
        rim:setBackGroundColor(editing and theme.accent or theme.paperEdge)
    end)
    rim:addChild(field)
    return field, hint
end

local function renderQrMatrix(container, qrSize, qrBits)
    container:removeAllChildren()
    local boxSize = container:getContentSize().width
    box(container, boxSize, boxSize, boxSize / 2, boxSize / 2, theme.field)
    if not (cc.DrawNode and cc.DrawNode.create) or not qrSize or qrSize <= 0 or type(qrBits) ~= "string" then
        label(container, "请点击右侧按钮\n复制授权链接", 18, boxSize / 2, boxSize / 2, theme.muted)
        return
    end
    local draw = cc.DrawNode:create()
    local margin = 12
    local cell = (boxSize - margin * 2) / qrSize
    local inkColor = cc.c4f(theme.ink.r / 255, theme.ink.g / 255, theme.ink.b / 255, 1)
    for row = 0, qrSize - 1 do
        local rowOffset = row * qrSize
        local yTop = boxSize - margin - row * cell
        local yBot = yTop - cell
        for col = 0, qrSize - 1 do
            if qrBits:byte(rowOffset + col + 1) == 49 then
                local x1 = margin + col * cell
                draw:drawSolidRect(cc.p(x1, yBot), cc.p(x1 + cell, yTop), inkColor)
            end
        end
    end
    container:addChild(draw, 2)
end

function M.fetchStatus(view, callback)
    local base = channels.base()
    local q = authQuery()
    if not base or not q then
        if callback then callback(nil) end
        return
    end
    sendJson(view, "GET", base .. "/playerUser/account/status?" .. q, nil, function(res, err)
        if res and tostring(res.returnCode) == "0" and type(res.data) == "table" then
            local data = res.data
            if USER_INFO then
                USER_INFO.username = data.username or ""
                USER_INFO.hasUsername = data.hasUsername == true
                USER_INFO.suggestedUsername = data.suggestedUsername
                USER_INFO.wechatBound = data.wechatBound == true
                USER_INFO.wechatChannels = {
                    wechatLogin = data.wechatLogin == true,
                    wechatMode = data.wechatMode or "official",
                    wechatOfficial = data.wechatOfficial == true,
                    wechatRelay = data.wechatRelay == true,
                }
            end
            if callback then callback(data) end
        else
            if callback then callback(nil, (res and res.error) or err) end
        end
    end)
end

function M.chooseWechatMethod(parent, title, onOfficial, onRelay)
    local overlay, size
    local function close()
        if overlay and not tolua.isnull(overlay) then overlay:removeFromParent() end
    end
    overlay, size = createOverlay(parent, "wechatMethodPicker", 1270, close)
    if not overlay then return end
    local w, h = 580, 336
    local sheet = ticket.paper(overlay, w, h, size.width / 2, size.height / 2)
    sheet:setScale(math.min(1, (size.width - 40) / w, (size.height - 40) / h))
    sheet:setTouchEnabled(true)
    label(sheet, title or "选择微信授权方式", 30, 38, h - 42, theme.ink):setAnchorPoint(cc.p(0, 0.5))
    box(sheet, w - 76, 1, w / 2, h - 78, theme.paperEdge)
    onTap(ticket.button(sheet, "", 46, 46, w - 48, h - 42, "cream", 20, "close"), close)
    label(sheet, "本服已同时开启官方微信与第三方回调 API，请选择任意一种完成授权：", 18, w / 2, h - 108, theme.muted)

    local officialBtn = ticket.button(sheet, "官方微信一键授权", 488, 60, w / 2, 148, "green", 24, "wechat")
    onTap(officialBtn, function()
        close()
        if onOfficial then onOfficial() end
    end)
    local relayBtn = ticket.button(sheet, "微信扫码 / 授权链接（第三方 API）", 488, 60, w / 2, 70, "red", 22, "qr")
    onTap(relayBtn, function()
        close()
        if onRelay then onRelay() end
    end)
end

function M.openWechatRelay(parent, opts)
    opts = opts or {}
    local isBind = opts.purpose == "bind"
    local base = channels.base()
    if not base then
        showTip("请先配置本服的 HTTPS 接口地址")
        if opts.onCancel then opts.onCancel() end
        return
    end
    local q = isBind and authQuery() or nil
    if isBind and not q then
        showTip("登录状态已失效，请重新登录")
        if opts.onCancel then opts.onCancel() end
        return
    end

    local alive, pollGen = true, 0
    local currentFlowId, currentPollToken, currentUrl
    local overlay, size
    local function close(cancelled)
        alive = false
        pollGen = pollGen + 1
        if overlay and not tolua.isnull(overlay) then overlay:removeFromParent() end
        if cancelled and opts.onCancel then opts.onCancel() end
    end
    overlay, size = createOverlay(parent, "wechatRelaySheet", 1280, function() close(true) end)
    if not overlay then return end
    if overlay.registerScriptHandler then
        overlay:registerScriptHandler(function(event)
            if event == "exit" then
                alive = false
                pollGen = pollGen + 1
            end
        end)
    end
    if overlay.registerScriptHandler then
        overlay:registerScriptHandler(function(event)
            if event == "exit" then
                alive = false
                pollGen = pollGen + 1
            end
        end)
    end
    if overlay.registerScriptHandler then
        overlay:registerScriptHandler(function(event)
            if event == "exit" then
                alive = false
                pollGen = pollGen + 1
            end
        end)
    end
    if overlay.registerScriptHandler then
        overlay:registerScriptHandler(function(event)
            if event == "exit" then
                alive = false
                pollGen = pollGen + 1
            end
        end)
    end

    local w, h = 740, 440
    local sheet = ticket.paper(overlay, w, h, size.width / 2, size.height / 2)
    sheet:setScale(math.min(1, (size.width - 36) / w, (size.height - 36) / h))
    sheet:setTouchEnabled(true)

    label(sheet, isBind and "微信扫码绑定账号" or "微信扫码授权登录", 30, 38, h - 42, theme.ink):setAnchorPoint(cc.p(0, 0.5))
    box(sheet, w - 76, 1, w / 2, h - 78, theme.paperEdge)
    onTap(ticket.button(sheet, "", 46, 46, w - 48, h - 42, "cream", 20, "close"), function() close(true) end)

    local qrFrame = box(sheet, 232, 232, 154, 198, theme.line)
    local qrBox = box(qrFrame, 224, 224, 116, 116, theme.field)
    label(qrBox, "正在生成二维码…", 18, 112, 112, theme.muted)
    label(sheet, "微信扫一扫快速授权", 16, 154, 62, theme.muted)

    local guide1 = label(sheet, "方式一：使用另一部手机微信扫描左侧二维码", 19, 294, 314, theme.ink)
    guide1:setAnchorPoint(cc.p(0, 0.5))
    local guide2 = label(sheet, "方式二：复制链接后在微信内粘贴打开授权", 19, 294, 278, theme.ink)
    guide2:setAnchorPoint(cc.p(0, 0.5))

    local statusText = label(sheet, "正在连接第三方微信授权服务…", 18, 294, 232, theme.muted)
    statusText:setAnchorPoint(cc.p(0, 0.5))
    local function setStatus(text, color)
        statusText:setColor(color or theme.muted)
        statusText:setString(text or "")
    end

    local copyOpenBtn = ticket.button(sheet, "复制链接并打开微信", 404, 54, 496, 166, "green", 21, "wechat")
    local browserBtn = ticket.button(sheet, "浏览器打开", 194, 48, 391, 98, "cream", 19, "link")
    local refreshBtn = ticket.button(sheet, "刷新二维码", 194, 48, 601, 98, "cream", 19, "qr")

    onTap(copyOpenBtn, function()
        if not currentUrl or currentUrl == "" then
            setStatus("授权链接尚未就绪，请稍候…", theme.accent)
            return
        end
        local copied = copyToClipboard("微信登录授权链接", "授权链接已复制，请在微信中粘贴打开", currentUrl)
        local launch = openWechatClient()
        if launch == "ok" then
            setStatus("已复制链接并尝试打开微信，请粘贴链接完成授权", jade)
        elseif copied then
            setStatus("授权链接已复制，请切到微信粘贴打开完成授权", jade)
        else
            setStatus("请用微信扫描左侧二维码完成授权", theme.ink)
        end
    end)

    onTap(browserBtn, function()
        if not currentUrl or currentUrl == "" then return end
        if cc.Application and cc.Application.getInstance then
            cc.Application:getInstance():openURL(currentUrl)
            setStatus("已调用系统打开链接，如提示需在微信内打开请使用复制链接", theme.muted)
        end
    end)

    local startFlow
    local function schedulePoll(gen, remaining)
        if not alive or gen ~= pollGen or (tolua and tolua.isnull and tolua.isnull(overlay)) then return end
        if remaining <= 0 then
            setStatus("授权二维码已超时，请点击「刷新二维码」重试", theme.accent)
            return
        end
        local pollUrl = isBind
            and (base .. "/playerUser/account/wechat/relay/poll?" .. q)
            or (base .. "/playerUser/wechat/relay/poll")
        sendJson(overlay, "POST", pollUrl, {flowId = currentFlowId, pollToken = currentPollToken}, function(res)
            if not alive or gen ~= pollGen then return end
            if not res then
                if bm and bm.SchedulerPool then
                    bm.SchedulerPool:delayCall(function() schedulePoll(gen, remaining - 2) end, 2)
                end
                return
            end
            if tostring(res.returnCode) ~= "0" then
                setStatus(res.error or "授权状态查询失败，请刷新重试", theme.accent)
                return
            end
            local data = type(res.data) == "table" and res.data or {}
            local st = data.status
            if st == "completed" then
                close(false)
                if opts.onSuccess then opts.onSuccess(data) end
                return
            elseif st == "failed" or st == "expired" then
                setStatus(data.error or "微信授权未完成，请刷新重试", theme.accent)
                return
            end
            setStatus("等待微信确认授权…（剩余 " .. tostring(math.max(0, math.floor(remaining + 0.5))) .. " 秒）", theme.muted)
            if bm and bm.SchedulerPool then
                bm.SchedulerPool:delayCall(function() schedulePoll(gen, remaining - 1.5) end, 1.5)
            end
        end)
    end

    startFlow = function()
        pollGen = pollGen + 1
        local gen = pollGen
        currentFlowId, currentPollToken, currentUrl = nil, nil, nil
        setStatus("正在生成微信授权二维码…", theme.muted)
        local startUrl = isBind
            and (base .. "/playerUser/account/wechat/relay/start?" .. q)
            or (base .. "/playerUser/wechat/relay/start")
        local payload = isBind and {} or {device = (device and device.platform == "ios") and 0 or 1}
        sendJson(overlay, "POST", startUrl, payload, function(res, err)
            if not alive or gen ~= pollGen then return end
            if not res or tostring(res.returnCode) ~= "0" or type(res.data) ~= "table" then
                setStatus((res and res.error) or err or "暂时无法发起第三方微信授权，请重试", theme.accent)
                return
            end
            local data = res.data
            currentFlowId = data.flowId
            currentPollToken = data.pollToken
            currentUrl = data.authorizeUrl
            renderQrMatrix(qrBox, tonumber(data.qrSize), data.qrBits)
            local expires = tonumber(data.expiresIn) or 600
            setStatus("二维码已就绪，请用微信扫码或复制链接授权", jade)
            if bm and bm.SchedulerPool then
                bm.SchedulerPool:delayCall(function() schedulePoll(gen, expires) end, 1.5)
            end
        end)
    end

    onTap(refreshBtn, startFlow)
    startFlow()
end

local function showCredentialReceipt(parent, data, onDone)
    local overlay, size
    local function finish()
        if overlay and not tolua.isnull(overlay) then overlay:removeFromParent() end
        if onDone then onDone(data) end
    end
    overlay, size = createOverlay(parent, "usernameReceiptSheet", 1290, nil)
    if not overlay then return end
    local w, h = 620, 420
    local sheet = ticket.paper(overlay, w, h, size.width / 2, size.height / 2)
    sheet:setScale(math.min(1, (size.width - 36) / w, (size.height - 36) / h))
    sheet:setTouchEnabled(true)
    label(sheet, data.receiptTitle or "用户名已配置，请妥善保存", 28, 40, h - 42, theme.ink):setAnchorPoint(cc.p(0, 0.5))
    box(sheet, w - 80, 1, w / 2, h - 76, theme.paperEdge)

    local l1, l2, fullCode = formatRecoveryLines(data.recoveryCode)
    local y = h - 118
    label(sheet, "登录用户名：  " .. tostring(data.username or ""), 23, w / 2, y, theme.ink)
    y = y - 42
    if data.initialPassword and data.initialPassword ~= "" then
        label(sheet, "初始登录密码：  " .. tostring(data.initialPassword), 23, w / 2, y, theme.accent)
        y = y - 44
    end
    label(sheet, "一次性找回密码恢复码（仅显示一次）：", 18, w / 2, y, theme.muted)
    y = y - 34
    label(sheet, l1, 25, w / 2, y, theme.ink)
    if l2 ~= "" then
        y = y - 32
        label(sheet, l2, 25, w / 2, y, theme.ink)
    end
    local tip = label(sheet, "后续可在登录页直接用该用户名和密码登录，无需依赖微信。", 17, w / 2, 114, theme.muted)

    local copyPayload = "强运账号：" .. tostring(data.username or "")
    if data.initialPassword and data.initialPassword ~= "" then
        copyPayload = copyPayload .. "\n初始密码：" .. tostring(data.initialPassword)
    end
    copyPayload = copyPayload .. "\n恢复码：" .. fullCode

    if device and device.platform == "android" then
        local copyBtn = ticket.button(sheet, "复制账号与恢复码", 220, 50, 194, 58, "cream", 19, "copy")
        onTap(copyBtn, function()
            local ok = copyToClipboard("强运账号信息", "账号信息已复制，请妥善保存", copyPayload)
            tip:setColor(ok and jade or theme.accent)
            tip:setString(ok and "已复制到剪贴板，请粘贴保存到安全位置。" or "复制失败，请手动记录以上信息。")
        end)
        onTap(ticket.button(sheet, "已保存，继续", 220, 50, 428, 58, "red", 21), finish)
    else
        onTap(ticket.button(sheet, "已保存，继续", 240, 50, w / 2, 58, "red", 21), finish)
    end
end

function M.openSetupUsername(parent, opts)
    opts = opts or {}
    local host = parent or (SCENENOW and SCENENOW.scene)
    local overlay, size
    local busy = false
    local function dismiss()
        if busy then return end
        if USER_INFO then USER_INFO.usernamePromptDismissed = true end
        if overlay and not tolua.isnull(overlay) then overlay:removeFromParent() end
        if opts.onSkip then opts.onSkip() end
    end
    overlay, size = createOverlay(host, "setupUsernameSheet", 1275, dismiss)
    if not overlay then return end

    local w, h = 640, 468
    local sheet = ticket.paper(overlay, w, h, size.width / 2, size.height / 2)
    sheet:setScale(math.min(1, (size.width - 36) / w, (size.height - 36) / h))
    sheet:setTouchEnabled(true)

    label(sheet, "配置 / 初始化登录用户名", 29, 44, h - 42, theme.ink):setAnchorPoint(cc.p(0, 0.5))
    box(sheet, w - 88, 1, w / 2, h - 76, theme.paperEdge)
    onTap(ticket.button(sheet, "", 46, 46, w - 50, h - 42, "cream", 20, "close"), dismiss)

    local desc = label(sheet, "当前账号尚未配置用户名。配置后即使关闭微信登录，也可直接凭账号密码登录。", 17, w / 2, h - 106, theme.muted)
    desc:setScale(math.min(1, (w - 84) / math.max(1, desc:getContentSize().width)))

    local userField, userHint = createInputRow(sheet, "用户名", 312, false, 412)
    local suggested = opts.suggestedUsername or (USER_INFO and USER_INFO.suggestedUsername) or ""
    userHint:setString("3-20位字母开头，如 " .. (suggested ~= "" and suggested or "qy10001"))
    if suggested ~= "" then
        userField:setText(suggested)
        userHint:setVisible(false)
    end
    local pwdField, pwdHint = createInputRow(sheet, "登录密码", 248, true, 412)
    pwdHint:setString("8 至 64 字节（自动初始化可留空）")
    local confirmField, confirmHint = createInputRow(sheet, "确认密码", 184, true, 412)
    confirmHint:setString("自定义密码时请再次输入")

    local status = label(sheet, "", 18, w / 2, 134, theme.accent)
    local function setStatus(msg, isInfo)
        status:setColor(isInfo and theme.muted or theme.accent)
        status:setString(msg or "")
    end

    local function submitSetup(autoGenerate)
        if busy then return end
        local base = channels.base()
        local q = authQuery()
        if not base or not q then
            setStatus("当前会话已失效，请重新登录")
            return
        end
        local name = (userField:getText() or ""):match("^%s*(.-)%s*$")
        local pwd = pwdField:getText() or ""
        local confirm = confirmField:getText() or ""
        if not autoGenerate then
            if #name < 3 or #name > 20 or not name:match("^[A-Za-z][A-Za-z0-9_]*$") then
                setStatus("用户名须为 3 至 20 位，以英文字母开头，可含字母、数字和下划线")
                return
            end
            if #pwd < 8 or #pwd > 64 or not pwd:find("%S") then
                setStatus("密码长度须为 8 至 64 字节")
                return
            end
            if pwd ~= confirm then
                setStatus("两次输入的密码不一致")
                return
            end
        elseif name ~= "" and (#name < 3 or #name > 20 or not name:match("^[A-Za-z][A-Za-z0-9_]*$")) then
            setStatus("填写的用户名格式无效，或清空后由系统自动生成")
            return
        end
        busy = true
        setStatus(autoGenerate and "正在自动初始化用户名…" or "正在保存用户名与密码…", true)
        sendJson(overlay, "POST", base .. "/playerUser/account/setupUsername?" .. q, {
            username = name,
            password = autoGenerate and "" or pwd,
            autoGenerate = autoGenerate == true,
        }, function(res, err)
            busy = false
            if not res then
                setStatus(err or "网络异常，请稍后重试")
                return
            end
            if tostring(res.returnCode) ~= "0" or type(res.data) ~= "table" then
                setStatus(res.error or "配置用户名失败，请重试")
                return
            end
            local data = res.data
            if USER_INFO then
                USER_INFO.username = data.username or name
                USER_INFO.hasUsername = true
                USER_INFO.account = data.username or USER_INFO.account
                if USER_INFO.nick == "微信玩家" or USER_INFO.nick == "" then
                    USER_INFO.nick = data.username or USER_INFO.nick
                end
            end
            rememberAccount(data.username)
            overlay:removeFromParent()
            showCredentialReceipt(host, data, opts.onSuccess)
        end)
    end

    onTap(ticket.button(sheet, "保存用户名与密码", 252, 52, 186, 72, "red", 20, "user"), function() submitSetup(false) end)
    onTap(ticket.button(sheet, "一键自动初始化", 240, 52, 464, 72, "cream", 20, "shield"), function() submitSetup(true) end)
    local skipHit = box(sheet, 140, 32, w / 2, 24, theme.paper)
    skipHit:setBackGroundColorOpacity(0)
    label(skipHit, "暂不设置，稍后再说", 16, 70, 16, theme.muted)
    onTap(skipHit, dismiss)
end

-- 大厅内直接修改已配置账号密码，换发新恢复码并自动静默续签大厅会话 Token
function M.openChangePassword(parent, uname, opts)
    opts = opts or {}
    local host = parent or (SCENENOW and SCENENOW.scene)
    local account = tostring(uname or (USER_INFO and USER_INFO.username) or "")
    local overlay, size
    local busy = false
    local function dismiss()
        if busy then return end
        if overlay and not tolua.isnull(overlay) then overlay:removeFromParent() end
        if opts.onCancel then opts.onCancel() end
    end
    overlay, size = createOverlay(host, "changePasswordSheet", 1275, dismiss)
    if not overlay then return end

    local w, h = 640, 448
    local sheet = ticket.paper(overlay, w, h, size.width / 2, size.height / 2)
    sheet:setScale(math.min(1, (size.width - 36) / w, (size.height - 36) / h))
    sheet:setTouchEnabled(true)

    label(sheet, "修改登录密码", 29, 44, h - 42, theme.ink):setAnchorPoint(cc.p(0, 0.5))
    box(sheet, w - 88, 1, w / 2, h - 76, theme.paperEdge)
    onTap(ticket.button(sheet, "", 46, 46, w - 50, h - 42, "cream", 20, "close"), dismiss)

    label(sheet, "当前账号：" .. account .. "  ·  修改成功后将自动换发新的一次性恢复码", 17, w / 2, h - 106, theme.muted)

    local oldField, oldHint = createInputRow(sheet, "原密码", 294, true, 412)
    oldHint:setString("请输入当前登录密码")
    local newField, newHint = createInputRow(sheet, "新密码", 230, true, 412)
    newHint:setString("8 至 64 字节新密码")
    local confirmField, confirmHint = createInputRow(sheet, "确认密码", 166, true, 412)
    confirmHint:setString("请再次输入新密码")

    local status = label(sheet, "", 18, w / 2, 118, theme.accent)
    local function setStatus(msg, isInfo)
        status:setColor(isInfo and theme.muted or theme.accent)
        status:setString(msg or "")
    end

    local function submitChange()
        if busy then return end
        local base = channels.base()
        if not base then
            setStatus("接口地址未就绪，请重新登录后再试")
            return
        end
        local oldPwd = oldField:getText() or ""
        local newPwd = newField:getText() or ""
        local confirm = confirmField:getText() or ""
        if #oldPwd < 1 then
            setStatus("请输入当前登录密码")
            return
        end
        if #newPwd < 8 or #newPwd > 64 or not newPwd:find("%S") then
            setStatus("新密码长度须为 8 至 64 字节")
            return
        end
        if newPwd == oldPwd then
            setStatus("新密码不能与原密码相同")
            return
        end
        if newPwd ~= confirm then
            setStatus("两次输入的新密码不一致")
            return
        end
        busy = true
        setStatus("正在校验原密码并更新凭证…", true)
        sendJson(overlay, "POST", base .. "/playerUser/username/changePassword", {
            username = account,
            oldPassword = oldPwd,
            newPassword = newPwd,
        }, function(res, err)
            if not res or tostring(res.returnCode) ~= "0" then
                busy = false
                setStatus((res and res.error) or err or "密码修改失败，请核对原密码")
                return
            end
            local newRecovery = type(res.data) == "table" and res.data.recoveryCode or ""
            local dev = (device and device.platform == "ios") and 0 or ((device and device.platform == "android") and 1 or 3)
            -- 后端改密会撤销旧 TOKEN_<uid>，此处立即用新密码静默换取新会话 Token，避免大厅操作掉线
            sendJson(overlay, "POST", base .. "/playerUser/username/login", {
                username = account,
                password = newPwd,
                device = dev,
                requestRecoveryCode = false,
            }, function(loginRes)
                busy = false
                local refreshed = false
                if loginRes and tostring(loginRes.returnCode) == "0" and type(loginRes.data) == "table" then
                    if type(loginRes.data.token) == "string" and loginRes.data.token ~= "" then
                        token = loginRes.data.token
                        if USER_INFO then USER_INFO.token = loginRes.data.token end
                        refreshed = true
                        if device and device.platform == "android" and luaJniClass then
                            pcall(function()
                                require("cocos.cocos2d.luaj").callStaticMethod(luaJniClass, "setToken", {token}, "(Ljava/lang/String;)V")
                            end)
                        end
                    end
                end
                rememberAccount(account)
                if not refreshed and viewMgr and viewMgr.showTip then
                    viewMgr:showTip({text = "密码已修改，会话刷新失败，请使用新密码重新登录"})
                end
                if not tolua.isnull(overlay) then overlay:removeFromParent() end
                showCredentialReceipt(host, {
                    receiptTitle = refreshed and "密码已更新，请保存新恢复码" or "密码已更新（请重新登录），请保存新恢复码",
                    username = account,
                    recoveryCode = newRecovery,
                }, opts.onSuccess)
            end)
        end)
    end

    onTap(ticket.button(sheet, "确认修改密码", 252, 52, 206, 58, "red", 20, "shield"), submitChange)
    onTap(ticket.button(sheet, "取消", 180, 52, 458, 58, "cream", 20), dismiss)
end

local function startOfficialWechatBind(parent, onSuccess, onFail)
    local base = channels.base()
    local q = authQuery()
    if not base or not q then
        if onFail then onFail("登录状态已失效，请重新登录") end
        return
    end
    local function callNative(method)
        if device and device.platform == "android" then
            return require("cocos.cocos2d.luaj").callStaticMethod("com/j/joker/mobile/WechatLogin", method, {}, "()Ljava/lang/String;")
        elseif device and device.platform == "ios" then
            return require("cocos.cocos2d.luaoc").callStaticMethod("JokerWechat", method)
        end
        return false
    end
    local ok, result = callNative("start")
    if not ok or result ~= "pending" then
        if onFail then onFail(ok and result or "当前客户端暂不支持官方微信授权") end
        return
    end
    local remaining = 120
    local function poll()
        if parent and tolua.isnull(parent) then return end
        local success, value = callNative("takeResult")
        if not success or remaining <= 0 then
            if onFail then onFail("微信授权未完成，请重试") end
            return
        end
        if value == "pending" then
            remaining = remaining - 1
            if bm and bm.SchedulerPool then bm.SchedulerPool:delayCall(poll, 1) end
            return
        end
        local code = type(value) == "string" and value:match("^code:([%w_-]+)$")
        if not code then
            if onFail then onFail(value or "已取消微信授权") end
            return
        end
        sendJson(parent, "POST", base .. "/playerUser/account/bindWechat?" .. q, {code = code}, function(res, err)
            if res and tostring(res.returnCode) == "0" then
                if USER_INFO then USER_INFO.wechatBound = true end
                if onSuccess then onSuccess(res.data or {wechatBound = true}) end
            else
                if onFail then onFail((res and res.error) or err or "微信绑定失败，请重试") end
            end
        end)
    end
    poll()
end

function M.startWechatBind(parent, statusInfo, onSuccess, onFail)
    local host = parent or (SCENENOW and SCENENOW.scene)
    local info = statusInfo or (USER_INFO and USER_INFO.wechatChannels) or {}
    if info.wechatLogin ~= true then
        local msg = "微信渠道暂未开放"
        showTip(msg)
        if onFail then onFail(msg) end
        return
    end
    local mode = info.wechatMode or "official"
    local useOfficial = mode == "official" or mode == "both"
    local useRelay = mode == "relay" or mode == "both"
    local function runOfficial()
        startOfficialWechatBind(host, function(data)
            showTip("微信绑定成功")
            if onSuccess then onSuccess(data) end
        end, function(err)
            showTip(err)
            if onFail then onFail(err) end
        end)
    end
    local function runRelay()
        M.openWechatRelay(host, {
            purpose = "bind",
            onSuccess = function(data)
                if USER_INFO then USER_INFO.wechatBound = true end
                showTip("微信绑定成功")
                if onSuccess then onSuccess(data) end
            end,
        })
    end
    if useOfficial and useRelay then
        M.chooseWechatMethod(host, "选择微信绑定方式", runOfficial, runRelay)
    elseif useRelay then
        runRelay()
    else
        runOfficial()
    end
end

function M.openAccountCenter(parent, onChanged)
    local host = parent or (SCENENOW and SCENENOW.scene)
    local overlay, size
    local function close()
        if overlay and not tolua.isnull(overlay) then overlay:removeFromParent() end
    end
    overlay, size = createOverlay(host, "accountSecurityCenter", 1265, close)
    if not overlay then return end

    local w, h = 650, 424
    local sheet = ticket.paper(overlay, w, h, size.width / 2, size.height / 2)
    sheet:setScale(math.min(1, (size.width - 36) / w, (size.height - 36) / h))
    sheet:setTouchEnabled(true)

    label(sheet, "账号与安全", 30, 42, h - 42, theme.ink):setAnchorPoint(cc.p(0, 0.5))
    box(sheet, w - 84, 1, w / 2, h - 76, theme.paperEdge)
    onTap(ticket.button(sheet, "", 46, 46, w - 48, h - 42, "cream", 20, "close"), close)

    local nick = tostring((USER_INFO and (USER_INFO.nick or USER_INFO.account)) or "玩家")
    local uidStr = tostring((USER_INFO and USER_INFO.uid) or "")
    local profileLbl = label(sheet, nick .. "    ·    ID " .. uidStr, 20, 42, h - 104, theme.muted)
    profileLbl:setAnchorPoint(cc.p(0, 0.5))

    local body = box(sheet, w - 80, 240, w / 2, 166, theme.paper)
    body:setBackGroundColorOpacity(0)
    local statusNote = label(sheet, "正在同步账号安全状态…", 17, w / 2, 28, theme.muted)

    local function renderCards(info)
        body:removeAllChildren()
        local hasUser = info.hasUsername == true
        local uname = tostring(info.username or "")
        local wxBound = info.wechatBound == true
        local wxOpen = info.wechatLogin == true

        -- 卡片 1：用户名密码登录
        local c1 = box(body, 570, 108, 285, 182, theme.paperEdge)
        box(c1, 568, 106, 285, 54, theme.field)
        box(c1, 4, 82, 10, 54, hasUser and jade or theme.accent)
        label(c1, "用户名登录凭证", 22, 28, 76, theme.ink):setAnchorPoint(cc.p(0, 0.5))
        local uDesc = hasUser
            and ("已绑定用户名：" .. uname .. "（可随时用用户名密码登录）")
            or "未设置用户名，建议配置或一键初始化，避免关闭微信后无法登录"
        local uDescLbl = label(c1, uDesc, 16, 28, 34, hasUser and jade or theme.muted)
        uDescLbl:setAnchorPoint(cc.p(0, 0.5))
        if hasUser then
            local badge = box(c1, 82, 30, 504, 76, jade)
            label(badge, "已配置", 15, 41, 15, theme.paper)
            local pwdBtn = ticket.button(c1, "修改密码", 118, 38, 496, 32, "cream", 16)
            pwdBtn:setName("btnChangePassword")
            onTap(pwdBtn, function()
                close()
                M.openChangePassword(host, uname, {
                    onSuccess = function()
                        if onChanged then onChanged() end
                        M.openAccountCenter(host, onChanged)
                    end,
                    onCancel = function()
                        M.openAccountCenter(host, onChanged)
                    end,
                })
            end)
        else
            local setupBtn = ticket.button(c1, "配置用户名", 138, 46, 484, 54, "red", 18)
            onTap(setupBtn, function()
                close()
                M.openSetupUsername(host, {
                    suggestedUsername = info.suggestedUsername,
                    onSuccess = function()
                        if onChanged then onChanged() end
                        M.openAccountCenter(host, onChanged)
                    end,
                })
            end)
        end

        -- 卡片 2：微信账号绑定
        local c2 = box(body, 570, 108, 285, 58, theme.paperEdge)
        box(c2, 568, 106, 285, 54, theme.field)
        box(c2, 4, 82, 10, 54, wxBound and jade or theme.line)
        label(c2, "微信快捷登录绑定", 22, 28, 76, theme.ink):setAnchorPoint(cc.p(0, 0.5))
        local wDesc = wxBound
            and "已绑定微信账号，支持使用微信一键登录当前游戏账号"
            or (wxOpen and "当前账号尚未绑定微信，绑定后可使用微信直接登录" or "当前服务器暂未开放微信登录通道")
        local wDescLbl = label(c2, wDesc, 16, 28, 34, wxBound and jade or theme.muted)
        wDescLbl:setAnchorPoint(cc.p(0, 0.5))
        if wxBound then
            local badge = box(c2, 96, 36, 502, 54, jade)
            label(badge, "已绑定", 17, 48, 18, theme.paper)
        else
            local bindBtn = ticket.button(c2, "绑定微信", 138, 46, 484, 54, wxOpen and "green" or "cream", 18, "wechat")
            bindBtn:setBright(wxOpen)
            onTap(bindBtn, function()
                if not wxOpen then
                    statusNote:setColor(theme.accent)
                    statusNote:setString("当前服务器暂未开放微信通道")
                    return
                end
                close()
                M.startWechatBind(host, info, function()
                    if onChanged then onChanged() end
                    M.openAccountCenter(host, onChanged)
                end)
            end)
        end
    end

    renderCards({
        hasUsername = USER_INFO and USER_INFO.hasUsername == true,
        username = USER_INFO and USER_INFO.username or "",
        suggestedUsername = USER_INFO and USER_INFO.suggestedUsername or "",
        wechatBound = USER_INFO and USER_INFO.wechatBound == true,
        wechatLogin = USER_INFO and USER_INFO.wechatChannels and USER_INFO.wechatChannels.wechatLogin == true,
        wechatMode = USER_INFO and USER_INFO.wechatChannels and USER_INFO.wechatChannels.wechatMode or "official",
    })

    M.fetchStatus(overlay, function(data, err)
        if tolua.isnull(overlay) then return end
        if data then
            statusNote:setColor(theme.muted)
            statusNote:setString("账号状态已同步")
            renderCards(data)
        else
            statusNote:setColor(theme.accent)
            statusNote:setString(err or "暂时无法同步最新状态，请检查网络")
        end
    end)
end

return M

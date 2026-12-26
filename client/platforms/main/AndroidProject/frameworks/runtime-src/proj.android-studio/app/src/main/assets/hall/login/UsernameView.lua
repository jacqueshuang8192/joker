local M = {}
local theme = require("hall.Theme")
local bodyFont, titleFont = theme.font, theme.titleFont
local paper, ink, muted = theme.paper, theme.ink, theme.muted
local brass, lightMuted = theme.brass, theme.lightMuted
local vermilion = theme.accent
local errRed = cc.c3b(236, 114, 102)
local ticket = require("hall.TicketSkin")
local box,label,onTap = ticket.box,ticket.label,ticket.tap

local function sheetSurface(parent,width,height,x,y)
    local sheet = ticket.lacquerPanel(parent,width,height,x,y)
    local line = box(sheet,width-84,1,width/2,height-74,brass)
    line:setBackGroundColorOpacity(130)
    return sheet
end

local function actionButton(parent,caption,w,h,x,y,primary,points,icon)
    return ticket.button(parent,caption,w,h,x,y,primary and "red" or "dark",points,icon)
end

local function textAction(parent, caption, width, x, y, action, primary)
    if primary then
        local button,title = actionButton(parent,caption,width,48,x,y,true,21)
        onTap(button,action)
        return button,title
    end
    local hit=box(parent,width,40,x,y,theme.surface)
    hit:setBackGroundColorOpacity(0)
    hit:setTouchEnabled(true)
    local title=label(hit,caption,18,width/2,20,brass)
    hit:addTouchEventListener(function(sender,event)
        local pressed=event==ccui.TouchEventType.began or (event==ccui.TouchEventType.moved and sender:isHighlighted())
        hit:setBackGroundColorOpacity(pressed and 120 or 0)
        title:setColor(pressed and paper or brass)
        if event==ccui.TouchEventType.ended then action() end
    end)
    return hit,title
end

local function closeButton(parent, x, y)
    local skin = require("hall.PopupSkin")
    if ccui and ccui.Button and ccui.Button.create and skin.closeButton then
        local btn = ccui.Button:create()
        skin.closeButton(btn, 42)
        btn:setPosition(x, y)
        parent:addChild(btn, 10)
        return btn
    end
    return actionButton(parent,"",44,44,x,y,false,20,"close")
end

local function input(parent, caption, y, secret, onEdit, wide)
    local width, height = wide and 380 or 362, 52
    label(parent, caption, 20, wide and 32 or 60, y, lightMuted):setAnchorPoint(cc.p(0, 0.5))
    local rim = ticket.lacquerInset(parent, width, height, wide and 288 or 350, y)
    local focusLine = box(rim,width-16,2,width/2,3,brass)
    focusLine:setVisible(false)
    local field = ccui.EditBox:create(cc.size(width - 28, height - 4), ccui.Scale9Sprite:create())
    field:setPosition(width / 2, height / 2)
    field:setInputMode(cc.EDITBOX_INPUT_MODE_SINGLELINE)
    field:setInputFlag(secret and cc.EDITBOX_INPUT_FLAG_PASSWORD or cc.EDITBOX_INPUT_FLAG_SENSITIVE)
    field:setMaxLength(secret and 255 or 20)
    field:setFontColor(paper)
    field:setFontSize(22)
    field:setFontName(bodyFont)
    local hint = label(rim, "", 18, 16, height / 2, lightMuted)
    hint:setAnchorPoint(cc.p(0, 0.5))
    field:registerScriptEditBoxHandler(function(event)
        if onEdit then onEdit(field:getText()) end
        local editing = event == "began" or event == "changed"
        hint:setVisible(not editing and field:getText() == "")
        focusLine:setVisible(editing)
    end)
    rim:addChild(field)
    return field, hint
end

local function isPhone(account)
    return #account == 11 and account:match("^1[3-9]%d+$") ~= nil
end

local function requestBody(account, pwd, register, profile)
    local devices = {ios = 0, android = 1, windows = 2}
    local deviceId = devices[device.platform] or 3
    if not isPhone(account) then
        local path = register and "/playerUser/username/register" or "/playerUser/username/login"
        return path, "application/json", json.encode({username = account, password = pwd, device = deviceId, requestRecoveryCode = true})
    end
    local params = {phone = account}
    local path = "/userLogin"
    if register then
        path = "/playerUser/quickRegisterByPhone"
        params.passWord = pwd
        params.nickname = profile and profile.nickname or "新玩家"
        params.photo = profile and profile.photo or ""
        params.sex = profile and profile.sex or 1
    else
        params.password = pwd
        params.device = deviceId
    end
    local pairsEncoded = {}
    for key, value in pairs(params) do
        pairsEncoded[#pairsEncoded + 1] = key .. "=" .. string.urlencode(value)
    end
    return path, "application/x-www-form-urlencoded", table.concat(pairsEncoded, "&")
end

local channels = require("hall.login.ChannelSettings")

local function validCode(code)
    return type(code) == "string" and #code == 32 and code:match("^%x+$") ~= nil
end

local function post(view, url, contentType, body, callback)
    local xhr=cc.XMLHttpRequest:new()
    xhr:open("POST",url)
    xhr:setRequestHeader("Content-Type",contentType.."; charset=utf-8")
    xhr.timeout=15
    xhr:registerScriptHandler(function()
        if xhr.readyState~=nil and xhr.readyState~=4 then return end
        xhr:unregisterScriptHandler()
        if tolua.isnull(view) or view:getParent()==nil then return end
        if xhr.status~=200 then callback(nil); return end
        local ok,result=pcall(json.decode,xhr.response)
        callback(ok and type(result)=="table" and result or {error="服务响应异常"})
    end)
    xhr:send(body)
end

local function rememberAccount(account)
    if not (cc and cc.UserDefault and type(account) == "string" and account ~= "") then return end
    local prefs = cc.UserDefault:getInstance()
    if prefs and prefs.setStringForKey then
        prefs:setStringForKey("qiangyun_last_account", account)
        if prefs.flush then prefs:flush() end
    end
end

local function loadLastAccount()
    if not (cc and cc.UserDefault) then return "" end
    local prefs = cc.UserDefault:getInstance()
    if not (prefs and prefs.getStringForKey) then return "" end
    return prefs:getStringForKey("qiangyun_last_account", "") or ""
end

local function enterGame(name,data,method)
    UID, token = tonumber(data.userId), data.token
    local resolvedMethod = method or (isPhone(name) and "phone" or "username")
    USER_INFO = {uid = UID, token = token, account = data.account or name,
                 nick = data.nickName or name, type = "P", phone = data.phone or "",
                 loginMethod = resolvedMethod,
                 username = data.username or (resolvedMethod == "username" and name or ""),
                 hasUsername = data.hasUsername ~= nil and data.hasUsername == true or (resolvedMethod == "username"),
                 suggestedUsername = data.suggestedUsername,
                 wechatBound = data.wechatBound == true or resolvedMethod == "wechat"}
    if method ~= "wechat" then rememberAccount(data.account or name) end
    if device.platform == "android" then
        local bridge = require("cocos.cocos2d.luaj")
        bridge.callStaticMethod(luaJniClass, "setUserID", {UID}, "(I)V")
        bridge.callStaticMethod(luaJniClass, "setToken", {token}, "(Ljava/lang/String;)V")
        bridge.callStaticMethod(luaJniClass, "setNickName", {USER_INFO.nick}, "(Ljava/lang/String;)V")
    end
    display_scene("hall.hallScene", 1)
end


local function open(loginLayer, entry, startWithRegistration)
    if loginLayer:getChildByName("usernameForm") then return end
    local size = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
    local w, h = size.width, size.height
    local overlay = box(loginLayer, w, h, w / 2, h / 2, ink)
    overlay:setName("usernameForm")
    overlay:setLocalZOrder(10)
    overlay:setBackGroundColorOpacity(145)
    overlay:setTouchEnabled(true)

    local panelWidth, panelHeight, stubWidth = 522, 392, 150
    local scale = math.min(1, (w-44)/(panelWidth+stubWidth), (h-86)/panelHeight)
    local folio = ticket.lacquerPanel(overlay,panelWidth+stubWidth,panelHeight,w/2,h*0.48)
    folio:setScale(scale)
    ticket.station(folio,stubWidth-12,panelHeight-20,stubWidth/2+5,panelHeight/2,"强 运")
    local sep = box(folio,1,panelHeight-32,stubWidth+2,panelHeight/2,brass)
    sep:setBackGroundColorOpacity(125)
    local panel = box(folio,panelWidth-8,panelHeight-12,stubWidth+panelWidth/2,panelHeight/2,ink)
    panel:setBackGroundColorOpacity(0)
    local heading = label(panel,"",32,32,340,brass)
    local ruleLine = box(panel,panelWidth-78,1,panelWidth/2-5,304,brass)
    ruleLine:setBackGroundColorOpacity(120)
    heading:setAnchorPoint(cc.p(0, 0.5))
    local wechat = loginLayer.btnLogin
    entry:setVisible(false)
    if loginLayer.loginDock then loginLayer.loginDock:setVisible(false) end
    if loginLayer.loginBrand then loginLayer.loginBrand:setVisible(false) end
    if loginLayer.loginBrandSub then loginLayer.loginBrandSub:setVisible(false) end
    wechat:setVisible(false)
    local pending, registering = false, false
    local close = closeButton(panel,466,342)
    onTap(close, function()
        if pending then return end
        entry:setVisible(true)
        if loginLayer.loginDock then loginLayer.loginDock:setVisible(true) end
        if loginLayer.loginBrand then loginLayer.loginBrand:setVisible(true) end
        if loginLayer.loginBrandSub then loginLayer.loginBrandSub:setVisible(true) end
        wechat:setVisible(loginLayer.wechatOpen == true)
        overlay:removeFromParent()
    end)
    local profileButton,changeLink,forgotLink
    local function updateProfileLink(account)
        if changeLink then
            local available=not registering and not pending
            changeLink:setVisible(available)
            forgotLink:setVisible(available)
        end
        if profileButton then profileButton:setVisible(registering and not pending and isPhone(account)) end
    end
    local username, nameHint = input(panel, "账号", 249, false, updateProfileLink,true)
    local password, passHint = input(panel, "密码", 181, true,nil,true)
    local status = label(panel, "", 16, panelWidth / 2, 134, errRed)
    local function showStatus(message, isHint)
        status:setColor(isHint and lightMuted or errRed)
        status:setString(message or "")
    end
    local primary, primaryText, switchButton, switchText

    local function setMode(register)
        registering = register
        updateProfileLink(username:getText())
        heading:setString(register and "账号注册" or "账号登录")
        nameHint:setString("请输入手机号或用户名")
        passHint:setString(register and "设置登录密码" or "请输入密码")
        primaryText:setString(register and "注册并登录" or "登录游戏")
        switchText:setString(register and "已有账号？去登录" or "没有账号？去注册")
        showStatus(register and "用户名需字母开头3-20位、密码8位起；手机号密码6位起" or "", register)
    end

    local function setBusy(busy, message)
        pending = busy
        updateProfileLink(username:getText())
        primary:setTouchEnabled(not busy)
        switchButton:setTouchEnabled(not busy)
        username:setTouchEnabled(not busy)
        password:setTouchEnabled(not busy)
        primary:setBright(not busy)
        close:setBright(not busy)
        close:setTouchEnabled(not busy)
        primaryText:setString(message or (registering and "注册并登录" or "登录游戏"))
    end

    local function sheet(title,height)
        folio:setVisible(false)
        local view=sheetSurface(overlay,590,height,w/2,h/2)
        view:setScale(math.min(1,(w-36)/590,(h-36)/height))
        local header=label(view,title,28,48,height-39,brass)
        header:setAnchorPoint(cc.p(0,0.5))
        return view
    end

    local function saveCode(name,code,done)
        local view=sheet("保存一次性恢复码",372)
        label(view,"用户名  "..name,20,295,254,paper)
        local groups={}
        for group in code:gmatch("....") do groups[#groups+1]=group end
        local line1,line2=table.concat(groups,"-",1,4),table.concat(groups,"-",5,8)
        local fullCode=line1.."-"..line2
        local codeCard = ticket.lacquerInset(view, 480, 90, 295, 190)
        label(codeCard,line1,26,240,62,brass)
        label(codeCard,line2,26,240,28,brass)
        local tip=label(view,"恢复码只显示一次，请按两行顺序保存，勿交给他人。",16,295,121,lightMuted)
        if device.platform == "android" then
            local copyBtn=actionButton(view,"复制恢复码",196,48,185,57,false,20,"copy")
            onTap(copyBtn,function()
                local ok = require("cocos.cocos2d.luaj").callStaticMethod("com/j/joker/mobile/PlayerShare","send",
                    {"copy","强运恢复码","恢复码已复制，请妥善保存",fullCode,""},
                    "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V")
                tip:setColor(ok and brass or errRed)
                tip:setString(ok and "恢复码已复制到剪贴板，请粘贴保存到安全位置。" or "无法复制到剪贴板，请手动记录以上两行。")
            end)
            textAction(view,"已保存，继续",196,405,57,function()
                view:removeFromParent()
                folio:setVisible(true)
                done()
            end,true)
        else
            textAction(view,"已保存，继续",215,295,57,function()
                view:removeFromParent()
                folio:setVisible(true)
                done()
            end,true)
        end
    end

    local function manage(reset, forcedPhoneMode)
        if pending then return end
        local phoneMode = forcedPhoneMode
        if phoneMode == nil then phoneMode = isPhone(username:getText()) end
        local view=sheet(reset and "找回账号密码" or "修改账号密码",475)
        local account,accountHint=input(view,phoneMode and "手机号" or "用户名",367,false)
        local initialAccount = username:getText()
        if phoneMode == isPhone(initialAccount) then account:setText(initialAccount) end
        accountHint:setString(phoneMode and "输入注册的手机号" or "输入注册的用户名")
        accountHint:setVisible(account:getText()=="")
        local proof,proofHint=input(view,reset and (phoneMode and "验证码" or "恢复码") or "原密码",303,not (reset and phoneMode))
        proofHint:setString(reset and (phoneMode and "输入六位短信验证码" or "输入保存的完整恢复码") or "输入原登录密码")
        local newPwd,newHint=input(view,"新密码",239,true)
        newHint:setString("设置 8 至 64 字节的新密码")
        local confirm,confirmHint=input(view,"确认密码",175,true)
        confirmHint:setString("再次输入新密码")
        local note=label(view,"",17,295,127,errRed)
        local function setNote(text, isInfo)
            note:setColor(isInfo and lightMuted or errRed)
            note:setString(text or "")
        end
        local sending=false
        local back=closeButton(view,540,434)
        onTap(back,function()
            if sending then return end
            view:removeFromParent()
            folio:setVisible(true)
        end)
        textAction(view,phoneMode and "改用用户名" or "改用手机号",124,442,434,function()
            if sending then return end
            view:removeFromParent()
            manage(reset, not phoneMode)
        end)
        if phoneMode and reset then
            local cooldown = 0
            local codeBtn, codeBtnText
            local function tickCooldown()
                if tolua.isnull(view) or not view:getParent() then return end
                if cooldown <= 0 then
                    codeBtn:setTouchEnabled(true)
                    codeBtnText:setString("获取验证码")
                    return
                end
                codeBtnText:setString(cooldown .. "秒后重发")
                cooldown = cooldown - 1
                if bm and bm.SchedulerPool then bm.SchedulerPool:delayCall(tickCooldown, 1) end
            end
            codeBtn, codeBtnText = textAction(view,"获取验证码",180,173,66,function()
                if sending or cooldown > 0 then return end
                local phone = account:getText()
                local base = channels.base()
                if not isPhone(phone) then setNote("请输入有效的11位手机号"); return end
                if not base then setNote("请先配置本服的 HTTPS 接口地址"); return end
                sending=true
                setNote("正在发送验证码…", true)
                post(view,base.."/playerUser/phone/requestCode","application/json",json.encode({phone=phone}),function(result)
                    sending=false
                    if result and tostring(result.returnCode) == "0" then
                        setNote(result.data or "验证码已发送，请查收", true)
                        if bm and bm.SchedulerPool then
                            cooldown = 60
                            codeBtn:setTouchEnabled(false)
                            tickCooldown()
                        end
                    else
                        setNote(result and (result.error or result.data) or "无法连接短信服务")
                    end
                end)
            end)
        end
        textAction(view,reset and "重设密码" or "保存新密码",218,(phoneMode and reset) and 410 or 295,66,function()
            if sending then return end
            local name=account:getText():match("^%s*(.-)%s*$")
            local secret,pwd=proof:getText(),newPwd:getText()
            if phoneMode then
                if not isPhone(name) then setNote("请输入有效的11位手机号"); return end
            elseif #name<3 or #name>20 or not name:match("^[A-Za-z][A-Za-z0-9_]*$") then
                setNote("请输入有效的用户名"); return
            end
            if reset and phoneMode then
                if #secret~=6 or not secret:match("^%d+$") then setNote("请输入六位短信验证码"); return end
            elseif reset then
                secret=secret:gsub("[%s%-]",""):upper()
                if #secret~=32 or not secret:match("^%x+$") then setNote("请输入完整的 32 位恢复码"); return end
            elseif secret=="" then setNote("请输入原密码"); return end
            if #pwd<8 or #pwd>64 or not pwd:find("%S") then setNote("新密码须为 8 至 64 字节"); return end
            if pwd~=confirm:getText() then setNote("两次输入的新密码不一致"); return end
            local base=channels.base()
            if not base then setNote("请先配置本服的 HTTPS 接口地址"); return end
            local payload={newPassword=pwd}
            payload[phoneMode and "phone" or "username"]=name
            payload[reset and (phoneMode and "code" or "recoveryCode") or "oldPassword"]=secret
            sending=true
            setNote("正在保存…", true)
            post(view,base..(phoneMode and "/playerUser/phone/" or "/playerUser/username/")..(reset and "resetPassword" or "changePassword"),
                "application/json",json.encode(payload),function(result)
                    sending=false
                    if not result then setNote("结果待确认，可先用新密码登录"); return end
                    if tostring(result.returnCode) ~= "0" then setNote(result.error or "未能更改密码"); return end
                    view:removeFromParent()
                    setMode(false)
                    username:setText(name); nameHint:setVisible(false)
                    password:setText(""); passHint:setVisible(true)
                    local code = type(result.data) == "table" and result.data.recoveryCode
                    if phoneMode then
                        folio:setVisible(true)
                        showStatus("密码已更新，请用新密码登录", true)
                    elseif validCode(code) then
                        saveCode(name,code,function() showStatus("密码已更新，请用新密码登录", true) end)
                    else
                        folio:setVisible(true)
                        showStatus("未收到恢复码，请用新密码登录后再次改密领取")
                    end
                end)
        end,true)
    end

    local function authenticate(base,name,pwd,register,justRegistered,profile)
        local path,contentType,body=requestBody(name,pwd,register,profile)
        setBusy(true,register and "正在注册…" or "正在登录…")
        showStatus("")
        post(overlay,base..path,contentType,body,function(result)
            setBusy(false)
            if not result then
                if justRegistered then showStatus("账号已创建，连接失败，请重新登录")
                elseif register then showStatus("注册结果未确认，请重试或切换登录")
                else showStatus("无法连接登录服务，请稍后重试") end
                return
            end
            if tostring(result.returnCode) ~= "0" then showStatus(result.error or "登录服务响应异常"); return end
            local data=type(result.data)=="table" and result.data or {}
            local function proceed()
                if register then
                    setMode(false)
                    authenticate(base,name,pwd,false,true)
                elseif tonumber(data.userId) and type(data.token)=="string" and data.token~="" then
                    enterGame(name,data)
                else showStatus("登录响应缺少玩家身份信息") end
            end
            if validCode(data.recoveryCode) then saveCode(name,data.recoveryCode,proceed) else proceed() end
        end)
    end

    local function submit(profile)
        if pending then return end
        local name = username:getText():match("^%s*(.-)%s*$")
        local pwd = password:getText()
        if name == "" then
            showStatus("请输入手机号或用户名")
            return
        end
        if name:match("^%d+$") then
            if not isPhone(name) then
                showStatus("请输入有效的11位手机号")
                return
            end
            if pwd == "" or (registering and #pwd < 6) then
                showStatus(registering and "手机号注册密码至少6位" or "请输入登录密码")
                return
            end
        else
            if #name < 3 or #name > 20 or not name:match("^[A-Za-z][A-Za-z0-9_]*$") then
                showStatus("请输入手机号，或3至20位字母开头的用户名")
                return
            end
            if #pwd < 8 or #pwd > 64 or not pwd:find("%S") then
                showStatus("用户名密码长度须为8至64字节")
                return
            end
        end
        local base=channels.base()
        if not base then
            showStatus("请先配置本服的 HTTPS 接口地址")
            return
        end
        authenticate(base, name, pwd, registering, false, profile)
    end

    primary, primaryText = actionButton(panel,"",446,58,255,88,true,25)
    onTap(primary, submit)
    switchButton, switchText = textAction(panel, "", 184, panelWidth / 2-4, 31,
                                         function() setMode(not registering) end)
    profileButton = textAction(panel, "昵称 / 头像", 126, 421, 31, function()
        local details = require("hall.login.LoginRegView").new(true)
        details.Button_tab1:setVisible(false)
        details.Register_phone:setString(username:getText())
        details.Register_password:setString(password:getText())
        details.Register_name:setString("新玩家")
        details.submitPhoneProfile = function(phone, pwd, profile)
            username:setText(phone)
            password:setText(pwd)
            nameHint:setVisible(phone == "")
            passHint:setVisible(pwd == "")
            details:removeFromParent()
            submit(profile)
        end
        overlay:addChild(details, 20)
    end)
    changeLink=textAction(panel,"修改密码",112,85,31,function() manage(false) end)
    forgotLink=textAction(panel,"忘记密码",112,431,31,function() manage(true) end)
    if not startWithRegistration then
        local savedAccount = loadLastAccount()
        if savedAccount ~= "" then
            username:setText(savedAccount)
            nameHint:setVisible(false)
        end
    end
    setMode(startWithRegistration)
end

function M.attach(layer)
    local phone, wechat = layer.btnPhone, layer.btnLogin
    local screen = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
    local host = phone:getParent()
    local x = (phone:getPositionX() + wechat:getPositionX()) / 2
    if x == 0 and screen and screen.width > 0 then x = screen.width / 2 end
    local y = 148
    if phone:getPositionY() == 0 and wechat:getPositionY() == 0 then y = 148 end

    -- 统一三枚登录键至等高 64px 鎏金圆角语言 + 底部半透明磨砂暗金托盘，彻底消除浮贴感和刺眼白砖
    local primaryWidth, registerWidth, spacing, entryHeight = 224, 178, 16, 64
    local wechatWidth = 212
    local gap = 16

    local hasFile = function(p)
        return cc and cc.FileUtils and cc.FileUtils.getInstance
            and pcall(function() return cc.FileUtils:getInstance():isFileExist(p) end)
            and cc.FileUtils:getInstance():isFileExist(p)
    end
    if wechat and wechat.loadTextures and hasFile("hall/res/qiangyun/table/btn-jade.png") then
        if wechat.ignoreContentAdaptWithSize then wechat:ignoreContentAdaptWithSize(false) end
        if wechat.setScale9Enabled then wechat:setScale9Enabled(true) end
        wechat:loadTextures("hall/res/qiangyun/table/btn-jade.png", "hall/res/qiangyun/table/btn-jade-down.png", "hall/res/qiangyun/ticket/button-ink-down.png")
        if wechat.setCapInsets then wechat:setCapInsets(cc.rect(20, 14, 88, 20)) end
        wechat:setContentSize(cc.size(wechatWidth, entryHeight))
        if wechat.setTitleText then wechat:setTitleText("") end
        if wechat.removeAllChildren then wechat:removeAllChildren() end
        ticket.image(wechat, "wechat", 28, 28, 42, entryHeight / 2, paper)
        label(wechat, "微信登录", 24, wechatWidth / 2 + 14, entryHeight / 2, paper)
    end

    local dock = nil
    if ccui and ccui.ImageView and ccui.ImageView.create and hasFile("hall/res/qiangyun/login/login-dock.png") then
        dock = ccui.ImageView:create("hall/res/qiangyun/login/login-dock.png")
        dock:ignoreContentAdaptWithSize(false)
        dock:setScale9Enabled(true)
        dock:setCapInsets(cc.rect(24, 24, 80, 48))
        dock:setAnchorPoint(cc.p(0.5, 0.5))
        dock:setPosition(x, y)
        dock:setTouchEnabled(false)
        host:addChild(dock, -1)
        layer.loginDock = dock
    end

    local entry = ccui.Layout:create()
    entry:setContentSize(cc.size(primaryWidth + spacing + registerWidth, entryHeight))
    entry:setAnchorPoint(cc.p(0.5, 0.5))
    host:addChild(entry, 2)
    entry:setScaleX(phone:getScaleX())
    entry:setScaleY(phone:getScaleY())
    phone:setVisible(false)
    phone:setTouchEnabled(false)

    local function layoutDock(showWechat)
        local sx = entry:getScaleX()
        local accountW = entry:getContentSize().width * sx
        local wxW = wechatWidth * sx
        local g = gap * sx
        if showWechat then
            local totalW = wxW + g + accountW
            local leftEdge = x - totalW / 2
            wechat:setPosition(leftEdge + wxW / 2, y)
            entry:setPosition(leftEdge + wxW + g + accountW / 2, y)
            if dock then dock:setContentSize(cc.size(totalW + 44, entryHeight + 28)) end
        else
            entry:setPosition(x, y)
            if dock then dock:setContentSize(cc.size(accountW + 44, entryHeight + 28)) end
        end
    end

    layer.wechatOpen = false
    wechat:setVisible(false)
    layoutDock(false)
    if not isiOSVerify and (device.platform == "android" or device.platform == "ios") then
        channels.read(function(flags)
            if tolua.isnull(layer) then return end
            layer.wechatOpen = flags.wechatLogin == true
            layer.wechatMode = flags.wechatMode or "official"
            layer.wechatOfficial = flags.wechatOfficial == true or (layer.wechatOpen and layer.wechatMode ~= "relay")
            layer.wechatRelay = flags.wechatRelay == true or (layer.wechatOpen and (layer.wechatMode == "relay" or layer.wechatMode == "both"))
            local vis = layer.wechatOpen and not layer:getChildByName("usernameForm")
            wechat:setVisible(vis)
            layoutDock(layer.wechatOpen)
        end)
    end

    local login = actionButton(entry, "账号登录", primaryWidth, entryHeight, primaryWidth / 2, entryHeight / 2, true, 24, "enter")
    local register = actionButton(entry, "注册账号", registerWidth, entryHeight, primaryWidth + spacing + registerWidth / 2, entryHeight / 2, false, 23, "add")
    onTap(login, function() open(layer, entry, false) end)
    onTap(register, function() open(layer, entry, true) end)
end

function M.wechat(view)
    if view.wechatPending then return end
    view.wechatPending=true
    local function done(message)
        view.wechatPending=false
        if message then require("hall.tool.viewManager"):showTip({text=message}) end
    end
    local function call(method)
        if device.platform == "android" then
            return require("cocos.cocos2d.luaj").callStaticMethod("com/j/joker/mobile/WechatLogin",method,{},"()Ljava/lang/String;")
        elseif device.platform == "ios" then
            return require("cocos.cocos2d.luaoc").callStaticMethod("JokerWechat",method)
        end
        return false
    end
    local function runOfficial()
        view.wechatPending = true
        local ok, result = call("start")
        if not ok or result ~= "pending" then done(ok and result or "此客户端未配置官方微信登录"); return end
        local remaining=120
        local function poll()
            if tolua.isnull(view) or not view:getParent() then view.wechatPending = false; return end
            local success, value=call("takeResult")
            if not success or remaining<=0 then done("微信授权未完成，请重试"); return end
            if value == "pending" then
                remaining=remaining-1
                bm.SchedulerPool:delayCall(poll,1)
                return
            end
            local code = type(value)=="string" and value:match("^code:([%w_-]+)$")
            if not code then done(value or "微信授权已取消"); return end
            local base = channels.base()
            if not base then done("请先配置本服的 HTTPS 接口地址"); return end
            post(view,base.."/playerUser/wechat/login","application/json",
                json.encode({code=code,device=device.platform=="ios" and 0 or 1}),function(reply)
                    local data=reply and reply.data
                    if reply and tostring(reply.returnCode) == "0" and type(data)=="table" and tonumber(data.userId) and type(data.token)=="string" and data.token~="" then
                        done()
                        enterGame(data.nickName or "微信玩家",data,"wechat")
                    else done(reply and reply.error or "微信登录未完成，请重试") end
                end)
        end
        poll()
    end
    local function runRelay()
        view.wechatPending = false
        require("hall.login.AccountSecurityView").openWechatRelay(view, {
            purpose = "login",
            onSuccess = function(data)
                if type(data) == "table" and tonumber(data.userId) and type(data.token) == "string" and data.token ~= "" then
                    enterGame(data.nickName or "微信玩家", data, "wechat")
                else
                    done("微信登录响应缺少玩家身份信息")
                end
            end,
        })
    end
    channels.read(function(flags)
        if tolua.isnull(view) or not view:getParent() then view.wechatPending = false; return end
        if flags.wechatLogin ~= true then done("微信登录暂未开放"); return end
        local mode = flags.wechatMode or "official"
        local useOfficial = mode == "official" or mode == "both"
        local useRelay = mode == "relay" or mode == "both"
        if useOfficial and useRelay then
            view.wechatPending = false
            require("hall.login.AccountSecurityView").chooseWechatMethod(view, "选择微信登录方式", runOfficial, runRelay)
        elseif useRelay then
            runRelay()
        else
            runOfficial()
        end
    end)
end

return M

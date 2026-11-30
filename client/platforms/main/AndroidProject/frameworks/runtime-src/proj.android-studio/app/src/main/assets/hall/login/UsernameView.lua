local M = {}
local theme = require("hall.Theme")
local bodyFont, titleFont = theme.font, theme.titleFont
local paper, ink, muted = theme.paper, theme.ink, theme.muted
local vermilion = theme.accent
local ticket = require("hall.TicketSkin")
local box,label,onTap = ticket.box,ticket.label,ticket.tap

local function sheetSurface(parent,width,height,x,y)
    local sheet = ticket.paper(parent,width,height,x,y)
    box(sheet,width-90,1,width/2,height-77,theme.paperEdge)
    return sheet
end

local function actionButton(parent,caption,w,h,x,y,primary,points,icon)
    return ticket.button(parent,caption,w,h,x,y,primary and "red" or "cream",points,icon)
end

local function textAction(parent, caption, width, x, y, action, primary)
    if primary then
        local button,title = actionButton(parent,caption,width,48,x,y,true,21)
        onTap(button,action)
        return button,title
    end
    local hit=box(parent,width,44,x,y,theme.paperAlt)
    hit:setBackGroundColorOpacity(0)
    hit:setTouchEnabled(true)
    local title=label(hit,caption,20,width/2,22,ink)
    hit:addTouchEventListener(function(sender,event)
        local pressed=event==ccui.TouchEventType.began or (event==ccui.TouchEventType.moved and sender:isHighlighted())
        hit:setBackGroundColorOpacity(pressed and 255 or 0)
        title:setColor(pressed and vermilion or ink)
        if event==ccui.TouchEventType.ended then action() end
    end)
    return hit,title
end

local function closeButton(parent, x, y)
    return actionButton(parent,"",48,48,x,y,false,20,"close")
end

local function input(parent, caption, y, secret, onEdit, wide)
    local width, height = wide and 380 or 362, 54
    label(parent, caption, 21, wide and 32 or 60, y, ink):setAnchorPoint(cc.p(0, 0.5))
    local rim = box(parent, width, height, wide and 288 or 350, y, theme.paperEdge)
    box(rim, width - 2, height - 2, width / 2, height / 2, theme.field)
    local focusLine = box(rim,width-2,3,width/2,2,vermilion)
    focusLine:setVisible(false)
    local field = ccui.EditBox:create(cc.size(width - 28, height - 4), ccui.Scale9Sprite:create())
    field:setPosition(width / 2, height / 2)
    field:setInputMode(cc.EDITBOX_INPUT_MODE_SINGLELINE)
    field:setInputFlag(secret and cc.EDITBOX_INPUT_FLAG_PASSWORD or cc.EDITBOX_INPUT_FLAG_SENSITIVE)
    field:setMaxLength(secret and 255 or 20)
    field:setFontColor(ink)
    field:setFontSize(23)
    field:setFontName(bodyFont)
    local hint = label(rim, "", 20, 15, height / 2, muted)
    hint:setAnchorPoint(cc.p(0, 0.5))
    field:registerScriptEditBoxHandler(function(event)
        if onEdit then onEdit(field:getText()) end
        local editing = event == "began" or event == "changed"
        hint:setVisible(not editing and field:getText() == "")
        focusLine:setVisible(editing)
        rim:setBackGroundColor(editing and vermilion or theme.paperEdge)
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
        if xhr.readyState~=4 and xhr.status~=0 then return end
        xhr:unregisterScriptHandler()
        if tolua.isnull(view) or view:getParent()==nil then return end
        if xhr.status~=200 then callback(nil); return end
        local ok,result=pcall(json.decode,xhr.response)
        callback(ok and type(result)=="table" and result or {error="服务响应异常"})
    end)
    xhr:send(body)
end

local function enterGame(name,data,method)
    UID, token = tonumber(data.userId), data.token
    USER_INFO = {uid = UID, token = token, account = data.account or name,
                 nick = data.nickName or name, type = "P", phone = data.phone or "",
                 loginMethod = method or (isPhone(name) and "phone" or "username")}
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
    local folio = ticket.paper(overlay,panelWidth+stubWidth,panelHeight,w/2,h*0.47)
    folio:setScale(scale)
    ticket.station(folio,stubWidth-4,panelHeight-4,stubWidth/2+1,panelHeight/2,"强 运")
    local panel = box(folio,panelWidth-4,panelHeight-4,stubWidth+panelWidth/2,panelHeight/2,paper)
    local heading = label(panel,"",35,32,343,ink)
    box(panel,panelWidth-78,1,panelWidth/2-5,305,theme.paperEdge)
    heading:setAnchorPoint(cc.p(0, 0.5))
    local wechat = loginLayer.btnLogin
    entry:setVisible(false)
    if loginLayer.loginBrand then loginLayer.loginBrand:setVisible(false) end
    wechat:setVisible(false)
    local pending, registering = false, false
    local close = closeButton(panel,459,344)
    onTap(close, function()
        if pending then return end
        entry:setVisible(true)
        if loginLayer.loginBrand then loginLayer.loginBrand:setVisible(true) end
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
    local status = label(panel, "", 18, panelWidth / 2, 133, vermilion)
    local primary, primaryText, switchButton, switchText

    local function setMode(register)
        registering = register
        updateProfileLink(username:getText())
        heading:setString(register and "账号注册" or "账号登录")
        nameHint:setString("请输入手机号或用户名")
        passHint:setString(register and "设置登录密码" or "请输入密码")
        primaryText:setString(register and "注册并登录" or "登录游戏")
        switchText:setString(register and "已有账号？去登录" or "没有账号？去注册")
        status:setString("")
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
        local header=label(view,title,30,48,height-41)
        header:setAnchorPoint(cc.p(0,0.5))
        return view
    end

    local function saveCode(name,code,done)
        local view=sheet("保存一次性恢复码",360)
        label(view,"用户名  "..name,22,295,236,ink)
        local groups={}
        for group in code:gmatch("....") do groups[#groups+1]=group end
        label(view,table.concat(groups,"-",1,4),28,295,194,ink)
        label(view,table.concat(groups,"-",5,8),28,295,160,ink)
        label(view,"恢复码只显示一次，请按两行顺序保存，勿交给他人。",18,295,111,muted)
        textAction(view,"已保存，继续",215,295,55,function()
            view:removeFromParent()
            folio:setVisible(true)
            done()
        end,true)
    end

    local function manage(reset)
        if pending then return end
        local phoneMode = isPhone(username:getText())
        local view=sheet(reset and "找回账号密码" or "修改账号密码",475)
        local account,accountHint=input(view,phoneMode and "手机号" or "用户名",367,false)
        account:setText(username:getText())
        accountHint:setString(phoneMode and "输入注册的手机号" or "输入注册的用户名")
        accountHint:setVisible(account:getText()=="")
        local proof,proofHint=input(view,reset and (phoneMode and "验证码" or "恢复码") or "原密码",303,true)
        proofHint:setString(reset and (phoneMode and "输入六位短信验证码" or "输入保存的完整恢复码") or "输入原登录密码")
        local newPwd,newHint=input(view,"新密码",239,true)
        newHint:setString("设置 8 至 64 字节的新密码")
        local confirm,confirmHint=input(view,"确认密码",175,true)
        confirmHint:setString("再次输入新密码")
        local note=label(view,"",18,295,127,muted)
        local sending=false
        local back=closeButton(view,548,431)
        onTap(back,function()
            if sending then return end
            view:removeFromParent()
            folio:setVisible(true)
        end)
        if phoneMode and reset then
            textAction(view,"获取验证码",180,173,66,function()
                if sending then return end
                local phone = account:getText()
                local base = channels.base()
                if not isPhone(phone) then note:setString("请输入有效的11位手机号"); return end
                if not base then note:setString("请先配置本服的 HTTPS 接口地址"); return end
                sending=true
                post(view,base.."/playerUser/phone/requestCode","application/json",json.encode({phone=phone}),function(result)
                    sending=false
                    note:setString(result and (result.error or result.data) or "无法连接短信服务")
                end)
            end)
        end
        textAction(view,reset and "重设密码" or "保存新密码",218,(phoneMode and reset) and 410 or 295,66,function()
            if sending then return end
            local name=account:getText():match("^%s*(.-)%s*$")
            local secret,pwd=proof:getText(),newPwd:getText()
            if phoneMode then
                if not isPhone(name) then note:setString("请输入有效的11位手机号"); return end
            elseif #name<3 or #name>20 or not name:match("^[A-Za-z][A-Za-z0-9_]*$") then
                note:setString("请输入有效的用户名"); return
            end
            if reset and phoneMode then
                if #secret~=6 or not secret:match("^%d+$") then note:setString("请输入六位短信验证码"); return end
            elseif reset then
                secret=secret:gsub("[%s%-]",""):upper()
                if #secret~=32 or not secret:match("^%x+$") then note:setString("请输入完整的 32 位恢复码"); return end
            elseif secret=="" then note:setString("请输入原密码"); return end
            if #pwd<8 or #pwd>64 or not pwd:find("%S") then note:setString("新密码须为 8 至 64 字节"); return end
            if pwd~=confirm:getText() then note:setString("两次输入的新密码不一致"); return end
            local base=channels.base()
            if not base then note:setString("请先配置本服的 HTTPS 接口地址"); return end
            local payload={newPassword=pwd}
            payload[phoneMode and "phone" or "username"]=name
            payload[reset and (phoneMode and "code" or "recoveryCode") or "oldPassword"]=secret
            sending=true
            note:setString("正在保存…")
            post(view,base..(phoneMode and "/playerUser/phone/" or "/playerUser/username/")..(reset and "resetPassword" or "changePassword"),
                "application/json",json.encode(payload),function(result)
                    sending=false
                    if not result then note:setString("结果待确认，可先用新密码登录"); return end
                    if result.returnCode~="0" then note:setString(result.error or "未能更改密码"); return end
                    view:removeFromParent()
                    setMode(false)
                    username:setText(name); nameHint:setVisible(false)
                    password:setText(""); passHint:setVisible(true)
                    local code = type(result.data) == "table" and result.data.recoveryCode
                    if phoneMode then
                        folio:setVisible(true)
                        status:setString("密码已更新，请用新密码登录")
                    elseif validCode(code) then
                        saveCode(name,code,function() status:setString("密码已更新，请用新密码登录") end)
                    else
                        folio:setVisible(true)
                        status:setString("未收到恢复码，请用新密码登录后再次改密领取")
                    end
                end)
        end,true)
    end

    local function authenticate(base,name,pwd,register,justRegistered,profile)
        local path,contentType,body=requestBody(name,pwd,register,profile)
        setBusy(true,register and "正在注册…" or "正在登录…")
        status:setString("")
        post(overlay,base..path,contentType,body,function(result)
            setBusy(false)
            if not result then
                if justRegistered then status:setString("账号已创建，连接失败，请重新登录")
                elseif register then status:setString("注册结果未确认，请重试或切换登录")
                else status:setString("无法连接登录服务，请稍后重试") end
                return
            end
            if result.returnCode~="0" then status:setString(result.error or "登录服务响应异常"); return end
            local data=type(result.data)=="table" and result.data or {}
            local function proceed()
                if register then
                    setMode(false)
                    authenticate(base,name,pwd,false,true)
                elseif tonumber(data.userId) and type(data.token)=="string" and data.token~="" then
                    enterGame(name,data)
                else status:setString("登录响应缺少玩家身份信息") end
            end
            if validCode(data.recoveryCode) then saveCode(name,data.recoveryCode,proceed) else proceed() end
        end)
    end

    local function submit(profile)
        if pending then return end
        local name = username:getText():match("^%s*(.-)%s*$")
        local pwd = password:getText()
        if name == "" then
            status:setString("请输入手机号或用户名")
            return
        end
        if name:match("^%d+$") then
            if not isPhone(name) then
                status:setString("请输入有效的11位手机号")
                return
            end
            if pwd == "" or (registering and #pwd < 6) then
                status:setString(registering and "手机号注册密码至少6位" or "请输入登录密码")
                return
            end
        else
            if #name < 3 or #name > 20 or not name:match("^[A-Za-z][A-Za-z0-9_]*$") then
                status:setString("请输入手机号，或3至20位字母开头的用户名")
                return
            end
            if #pwd < 8 or #pwd > 64 or not pwd:find("%S") then
                status:setString("用户名密码长度须为8至64字节")
                return
            end
        end
        local base=channels.base()
        if not base then
            status:setString("请先配置本服的 HTTPS 接口地址")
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
    setMode(startWithRegistration)
end

function M.attach(layer)
    local phone, wechat = layer.btnPhone, layer.btnLogin
    local x = (phone:getPositionX() + wechat:getPositionX()) / 2
    local y = (phone:getPositionY() + wechat:getPositionY()) / 2
    -- 两个入口各有独立的按钮和按下态，中间留出不可点击的间隔。
    local entry = ccui.Layout:create()
    local primaryWidth,registerWidth,spacing,entryHeight=244,180,18,78
    entry:setContentSize(cc.size(primaryWidth+spacing+registerWidth,entryHeight))
    entry:setAnchorPoint(cc.p(0.5,0.5))
    phone:getParent():addChild(entry)
    -- 沿用场景中微信按钮的基线与缩放。
    entry:setScaleX(phone:getScaleX())
    entry:setScaleY(phone:getScaleY())
    entry:setPosition(x, y)
    phone:setVisible(false)
    phone:setTouchEnabled(false)
    local accountWidth = entry:getContentSize().width * entry:getScaleX()
    local wechatWidth = wechat:getContentSize().width * wechat:getScaleX()
    local gap = 32 * entry:getScaleX()
    wechat:setPosition(x - (accountWidth + gap) / 2, y)
    layer.wechatOpen = false
    wechat:setVisible(false)
    entry:setPosition(x,y)
    if not isiOSVerify and (device.platform == "android" or device.platform == "ios") then
        channels.read(function(flags)
            if tolua.isnull(layer) then return end
            layer.wechatOpen = flags.wechatLogin == true
            wechat:setVisible(layer.wechatOpen and not layer:getChildByName("usernameForm"))
            entry:setPosition(layer.wechatOpen and x + (wechatWidth + gap) / 2 or x, y)
        end)
    end

    local login=actionButton(entry,"账号登录",primaryWidth,entryHeight,primaryWidth/2,entryHeight/2,true,29,"enter")
    local register=actionButton(entry,"注册账号",registerWidth,entryHeight,primaryWidth+spacing+registerWidth/2,entryHeight/2,false,26,"add")
    onTap(login,function() open(layer,entry,false) end)
    onTap(register,function() open(layer,entry,true) end)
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
    channels.read(function(flags)
        if tolua.isnull(view) or not view:getParent() then return end
        if flags.wechatLogin ~= true then done("微信登录暂未开放"); return end
        local ok, result = call("start")
        if not ok or result ~= "pending" then done(ok and result or "此客户端未配置微信登录"); return end
        local remaining=120
        local function poll()
            if tolua.isnull(view) or not view:getParent() then return end
            local success, value=call("takeResult")
            if not success or remaining<=0 then done("微信授权未完成，请重试"); return end
            if value == "pending" then
                remaining=remaining-1
                bm.SchedulerPool:delayCall(poll,1)
                return
            end
            local code = type(value)=="string" and value:match("^code:([%w_-]+)$")
            if not code then done(value or "微信授权已取消"); return end
            post(view,channels.base().."/playerUser/wechat/login","application/json",
                json.encode({code=code,device=device.platform=="ios" and 0 or 1}),function(reply)
                    local data=reply and reply.data
                    if reply and reply.returnCode=="0" and type(data)=="table" and tonumber(data.userId) and type(data.token)=="string" and data.token~="" then
                        done()
                        enterGame(data.nickName or "微信玩家",data,"wechat")
                    else done(reply and reply.error or "微信登录未完成，请重试") end
                end)
        end
        poll()
    end)
end

return M

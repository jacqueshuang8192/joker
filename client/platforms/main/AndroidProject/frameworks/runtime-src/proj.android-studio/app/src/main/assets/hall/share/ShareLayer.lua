local ticket = require("hall.TicketSkin")
local theme = require("hall.Theme")
local content = require("hall.share.ShareContent")
local ShareLayer = class("ShareLayer",function() return display.newLayer() end)

local function paragraph(parent,text,font,size,color)
    local node = cc.Label:createWithTTF(text,font,size)
    node:setColor(color)
    node:setAnchorPoint(cc.p(0,1))
    node:setDimensions(490,0)
    parent:addChild(node)
    return node
end

function ShareLayer:ctor(data)
    data = type(data) == "table" and data or {}
    self:setName("shareLayer")
    self.data = data
    local screen = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
    local shadow = ticket.box(self,screen.width,screen.height,screen.width/2,screen.height/2,theme.ink)
    shadow:setBackGroundColorOpacity(180)
    shadow:setTouchEnabled(true)
    local w,h = 736,388
    local sheet = ticket.paper(shadow,w,h,screen.width/2,screen.height/2)
    local sheetScale = math.min(1,(screen.width-44)/w,(screen.height-40)/h)
    sheet:setScale(sheetScale)
    sheet:setTouchEnabled(true)
    shadow:addTouchEventListener(function(_, event)
        if event == ccui.TouchEventType.ended and not self.capturing then
            self:removeSelf()
        end
    end)
    local isImage = data.imagePath == "screen"
    ticket.station(sheet,151,h-4,77,h/2,isImage and "留 影" or "邀 请 函")
    ticket.label(sheet,isImage and "分享图片" or "发送邀请",34,184,342,theme.ink):setAnchorPoint(cc.p(0,0.5))
    ticket.tap(ticket.button(sheet,"",46,46,688,344,"cream",20,"close"),function() self:removeSelf() end)
    ticket.box(sheet,502,1,434,300,theme.paperEdge)

    -- 按实际文本高度排版；运营配置的长标题、换行正文与链接可以滚动查看。
    local preview = ccui.ScrollView:create()
    preview:setDirection(ccui.ScrollViewDir.vertical)
    preview:setContentSize(cc.size(506,146))
    preview:setPosition(184,140)
    preview:setTouchEnabled(true)
    sheet:addChild(preview)
    local title = paragraph(preview,"正在读取分享内容…",theme.titleFont,27,theme.ink)
    local body = paragraph(preview,"",theme.font,21,theme.muted)
    local address = paragraph(preview,"",theme.font,17,theme.accent)
    local function layout()
        local a,b,c = title:getContentSize().height,body:getContentSize().height,address:getContentSize().height
        local height = math.max(146,a+b+c+24)
        preview:setInnerContainerSize(cc.size(506,height))
        title:setPosition(0,height)
        body:setPosition(0,height-a-8)
        address:setPosition(0,height-a-b-19)
        preview:jumpToTop()
    end
    layout()
    ticket.box(sheet,502,1,434,127,theme.paperEdge)
    local buttons = {}
    local function choice(channel,caption,icon,w,x,y,style)
        local button = ticket.button(sheet,caption,w,51,x,y,style,21,icon)
        ticket.tap(button,function() self:send(channel) end)
        buttons[#buttons+1] = button
        button:setEnabled(false)
    end
    if data.friendOnly then
        choice("wx","微信好友","wechat",320,434,91,"red")
    else
        choice("wx","微信好友","wechat",230,302,91,"red")
        choice("pyq","朋友圈","moments",230,564,91,"ink")
    end
    if device.platform == "android" then
        if isImage then
            choice("system","更多方式","more",320,434,36,"cream")
        else
            choice("copy","复制链接","copy",230,302,36,"cream")
            choice("system","更多方式","more",230,564,36,"cream")
        end
    end
    content.read(data,function(payload)
        if tolua.isnull(self) then return end
        self.payload = payload
        title:setString(payload.title)
        body:setString(isImage and "将截取当前画面发送给好友。" or payload.description)
        address:setString(isImage and "" or payload.url)
        layout()
        for _,button in ipairs(buttons) do button:setEnabled(true) end
        if data.autoChannel then
            -- 兼容直接发送的旧入口，等面板挂到场景后再截取底层画面。
            self:runAction(cc.Sequence:create(cc.DelayTime:create(0.05),cc.CallFunc:create(function() self:send(data.autoChannel) end)))
        end
    end)
end

function ShareLayer:send(channel)
    local payload = self.payload
    if not payload or self.capturing then return end
    local function deliver(path)
        if device.platform == "android" then
            local ok = require("cocos.cocos2d.luaj").callStaticMethod("com/j/joker/mobile/PlayerShare","send",
                {channel,payload.title,payload.description,payload.url,path or ""},
                "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V")
            if not ok then require("hall.tool.viewManager"):showTip({text="当前设备无法启动分享"}) end
        elseif device.platform == "ios" then
            cct.getDateForApp(path and "shareGroupResult" or "share",{channel=channel,title=payload.title,
                desc=payload.description,url=payload.url,imagePath=path or (device.writablePath..iOSShareIcon_filePath)},"V")
        else
            require("hall.tool.viewManager"):showTip({text="请在手机客户端分享"})
        end
    end
    if self.data.imagePath ~= "screen" then deliver(); return end
    self.capturing = true
    self:setVisible(false)
    cc.utils:captureScreen(function(success,path)
        if tolua.isnull(self) then return end
        self:setVisible(true)
        self.capturing = false
        if success then deliver(path) else require("hall.tool.viewManager"):showTip({text="未能截取画面，请重试"}) end
    end,"joker-share.png")
end

return ShareLayer

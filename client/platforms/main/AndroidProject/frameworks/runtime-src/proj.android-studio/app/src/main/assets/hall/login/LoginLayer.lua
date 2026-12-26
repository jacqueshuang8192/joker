--[[
* author:   zwm
* date:     2019-04-01
* describe: 大厅主界面
* explain:  如果要继承 ViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照hallMainLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]
local ViewBaseLayer = require("hall.ViewBaseLayer")
local LoginLayer = class("LoginLayer", ViewBaseLayer)
local LoginRegView = require("hall.login.LoginRegView")
function LoginLayer:show()
    local scene = SCENENOW["scene"]
    if scene:getChildByName("loginLayer") then return end
    bm.checknetworking = false
    USER_INFO, UID, token = {}, nil, nil
    self.new():addTo(scene, 90000)
end

function LoginLayer:ctor()
    LoginLayer.super.ctor(self, "hall/res/login/loginLayer.csb")
    local theme = require("hall.Theme")
    local screen = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize()
    -- 宽屏改用等比裁切铺满背景（消除横向拉伸人物与钟楼）+ 柔和上下暗角托底。
    if self.bg then
        local bsz = self.bg:getContentSize()
        if bsz and bsz.width > 0 and bsz.height > 0 then
            local cover = math.max(screen.width / bsz.width, screen.height / bsz.height)
            self.bg:setScale(cover)
            self.bg:setPosition(screen.width / 2, screen.height / 2)
        end
    end
    if ccui and ccui.ImageView and ccui.ImageView.create
        and cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/login/login-vignette.png") then
        local vig = ccui.ImageView:create("hall/res/qiangyun/login/login-vignette.png")
        vig:ignoreContentAdaptWithSize(false)
        vig:setContentSize(cc.size(screen.width, screen.height))
        vig:setPosition(screen.width / 2, screen.height / 2)
        vig:setTouchEnabled(false)
        self.root:addChild(vig, -2)
    end
    -- 登录页和启动页共用品牌图，并附精致铜金饰线与会所副标题。
    local brandX = screen.width / 2
    local brandY = 562
    local title = cc.Sprite:create("res/loading/image/logo.png")
    title:setPosition(brandX, brandY)
    self.root:addChild(title, 2)
    self.loginBrand = title
    local subNode = ccui.Layout:create()
    subNode:setContentSize(cc.size(500, 52))
    subNode:setAnchorPoint(cc.p(0.5, 0.5))
    subNode:setPosition(brandX, brandY - 102)
    subNode:setTouchEnabled(false)
    if ccui and ccui.ImageView and ccui.ImageView.create
        and cc.FileUtils:getInstance():isFileExist("hall/res/qiangyun/login/login-brand-bar.png") then
        local orn = ccui.ImageView:create("hall/res/qiangyun/login/login-brand-bar.png")
        orn:ignoreContentAdaptWithSize(false)
        orn:setContentSize(cc.size(440, 24))
        orn:setPosition(250, 38)
        orn:setTouchEnabled(false)
        subNode:addChild(orn, 1)
    end
    local subTxt = ccui.Text:create("新 中 式 棋 牌 会 所  ·  好 友 约 局  ·  百 人 对 决", theme.font, 17)
    subTxt:setColor(theme.brass)
    subTxt:setPosition(250, 12)
    subNode:addChild(subTxt, 2)
    self.root:addChild(subNode, 2)
    self.loginBrandSub = subNode
    self.ArmatureNode_1:removeFromParent()
    self.ArmatureNode_1 = nil

    -- 提示独立于背景绘制，在超宽和窄屏上都能显示完整。
    local footer = ccui.Layout:create()
    footer:setContentSize(cc.size(screen.width, 43))
    footer:setBackGroundColorType(1)
    footer:setBackGroundColor(theme.ink)
    footer:setBackGroundColorOpacity(212)
    self.root:addChild(footer)
    local topRule = ccui.Layout:create()
    topRule:setContentSize(cc.size(screen.width, 1))
    topRule:setBackGroundColorType(1)
    topRule:setBackGroundColor(theme.brass)
    topRule:setBackGroundColorOpacity(135)
    topRule:setPosition(0, 42)
    footer:addChild(topRule)
    local notice = ccui.Text:create("抵制不良游戏  拒绝盗版游戏  注意自我保护  谨防受骗上当  适度游戏益脑  沉迷游戏伤身  合理安排时间  享受健康生活",
        theme.font, 18)
    notice:setColor(theme.lightMuted)
    notice:setScale(math.min(1, (screen.width - 48) / math.max(1, notice:getContentSize().width)))
    notice:setPosition(screen.width / 2, 21)
    footer:addChild(notice)
    require("hall.login.UsernameView").attach(self)
    self.isCanLogin = true
    -- 设置 name，方便后续查找和移除
    self:setName("loginLayer")

    --[[
    if is_wechat_login then
        self.btnPhone:setVisible(false)
        self.btnLogin:setVisible(true)
    else
        self.btnPhone:setVisible(true)
        self.btnLogin:setVisible(false)
    end
    local size = self.root:getContentSize()
    self.btnPhone:setPositionX(size.width / 2)
    self.btnLogin:setPositionX(size.width / 2)
    --]]
end

function LoginLayer:onClickBtnLogin(sender, event)
    if device.platform == "windows" and not self.wechatRelay then
        require("hall.tool.viewManager"):showTip({text = "微信登录请使用手机客户端"})
        return
    end
    if self.checkBox:isSelected() then
        if not self.isCanLogin then return end
        require("hall.login.UsernameView").wechat(self)

        self.isCanLogin = false
        bm.SchedulerPool:delayCall(
            function()
                self.isCanLogin = true
            end,
            2
        )
    else
        local paras = {}
        paras.type = 1
        paras.title = "提示"
        paras.content = "请先勾选同意游戏协议"

        require("hall.tips.CommonTips"):showTips(paras)
    end
end
function LoginLayer:onClickBtnPhone(sender, event)
    if self:getChildByName("phoneForm") then return end
    local form = LoginRegView.new()
    form:setName("phoneForm")
    form:addTo(self)
end

return LoginLayer

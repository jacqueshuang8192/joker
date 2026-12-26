-- 验证主版 Android 强运用户端细节优化：恢复码复制、模式切换、弹窗统一皮肤、排版、消息/战绩/设置/联盟与分享细节。
local assets = "client/platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets/"
package.path = assets .. "?.lua;" .. package.path

local function noop() end
local Node = {}
Node.__index = function(self, key)
    return Node[key] or (key:match("^set") and noop) or (key:match("^disable") and noop) or (key:match("^ignore") and noop)
end
local function makeNode(kind, name, text)
    return setmetatable({
        kind = kind or "ccui.Layout",
        name = name or "",
        text = text or "",
        children = {},
        visible = true,
        enabled = true,
        bright = true,
        opacity = 255,
        x = 0, y = 0,
        scale = 1,
        size = {width = 120, height = 48},
        anchor = {x = 0.5, y = 0.5},
        touchEnabled = false,
    }, Node)
end
function Node:getName() return self.name end
function Node:setName(n) self.name = n end
function Node:getLocalZOrder() return self.z or 0 end
function Node:addChild(child, z)
    child.parent = self
    child.z = z or 0
    self.children[#self.children + 1] = child
    return child
end
function Node:addTo(parent, z) parent:addChild(self, z); return self end
function Node:getParent() return self.parent end
function Node:getChildren() return self.children end
function Node:getChildByName(name)
    for _, c in ipairs(self.children) do if c.name == name then return c end end
end
function Node:removeFromParent()
    if not self.parent then return end
    for i, c in ipairs(self.parent.children) do
        if c == self then table.remove(self.parent.children, i); self.parent = nil; return end
    end
end
function Node:removeSelf() self:removeFromParent() end
function Node:removeAllChildren() self.children = {} end
function Node:removeAllItems() self.children = {} end
function Node:pushBackCustomItem(item) self:addChild(item) end
function Node:setVisible(v) self.visible = v end
function Node:isVisible() return self.visible end
function Node:show() self.visible = true; return self end
function Node:hide() self.visible = false; return self end
function Node:setEnabled(v) self.enabled = v end
function Node:setBright(v) self.bright = v end
function Node:setOpacity(v) self.opacity = v end
function Node:setTouchEnabled(v) self.touchEnabled = v end
function Node:setString(s) self.text = s end
function Node:getString() return self.text end
function Node:setText(s) self.text = s end
function Node:getText() return self.text end
function Node:setTitleText(s) self.titleText = s end
function Node:setTitleColor(c) self.titleColor = c end
function Node:setTitleFontSize(s) self.titleFontSize = s end
function Node:setColor(c) self.color = c end
function Node:setTextColor(c) self.textColor = c end
function Node:setBackGroundColor(c) self.bgColor = c end
function Node:setBackGroundColorType(t) self.bgColorType = t end
function Node:setBackGroundImage(img) self.bgImage = img end
function Node:setBackGroundImageScale9Enabled(v) self.bgScale9 = v end
function Node:setBackGroundImageCapInsets(r) self.bgCapInsets = r end
function Node:setContentSize(sz) self.size = sz end
function Node:getContentSize() return self.size end
function Node:getSize() return self.size end
function Node:setPosition(x, y)
    if type(x) == "table" then
        self.x, self.y = x.x or 0, x.y or 0
    else
        self.x, self.y = x, y
    end
end
function Node:setPositionX(x) self.x = x end
function Node:setPositionY(y) self.y = y end
function Node:getPosition() return self.x, self.y end
function Node:getPositionX() return self.x end
function Node:getPositionY() return self.y end
function Node:setAnchorPoint(a) self.anchor = a end
function Node:getAnchorPoint() return self.anchor end
function Node:setScale(s) self.scale = s; return self end
function Node:getScaleX() return self.scale end
function Node:getScaleY() return self.scale end
function Node:setLineHeight(h) self.lineHeight = h end
function Node:setDimensions() end
function Node:setPercent(p) self.percent = p end
function Node:getPercent() return self.percent or 0 end
function Node:getVirtualRendererSize() return {width = #tostring(self.text) * 14, height = 24} end
function Node:loadTextures(a, b, c) self.textures = {a, b, c} end
function Node:loadTexture(a) self.texture = a end
function Node:addTouchEventListener(fn) self.touch = fn end
function Node:addEventListener(fn) self.sliderCb = fn end
function Node:addClickEventListener(fn) self.click = fn end
function Node:onClick(fn) self.click = fn end
function Node:registerScriptEditBoxHandler(fn) self.edit = fn end
function Node:forceDoLayout() end
function Node:jumpToTop() end

tolua = {
    type = function(n) return n and n.kind or "nil" end,
    isnull = function(n) return n == nil end,
}
cc = {
    c3b = function(r, g, b) return {r = r, g = g, b = b} end,
    c4b = function(r, g, b, a) return {r = r, g = g, b = b, a = a} end,
    c4f = function(r, g, b, a) return {r = r, g = g, b = b, a = a} end,
    p = function(x, y) return {x = x, y = y} end,
    size = function(w, h) return {width = w, height = h} end,
    rect = function(x, y, w, h) return {x = x, y = y, width = w, height = h} end,
    TEXT_ALIGNMENT_LEFT = 0,
    VERTICAL_TEXT_ALIGNMENT_TOP = 0,
    EDITBOX_INPUT_MODE_SINGLELINE = 0,
    EDITBOX_INPUT_FLAG_PASSWORD = 0,
    EDITBOX_INPUT_FLAG_SENSITIVE = 1,
    Director = {getInstance = function()
        return {getOpenGLView = function()
            return {getDesignResolutionSize = function() return {width = 1280, height = 720} end}
        end}
    end},
    Label = {createWithTTF = function(_, text, font, size)
        local n = makeNode("cc.Label", "", text)
        n.font, n.fontSize = font, size
        n.size = {width = 200, height = 30}
        return n
    end},
    Sprite = {create = function() return makeNode("cc.Sprite") end},
}
ccui = {
    Layout = {create = function() return makeNode("ccui.Layout") end},
    Text = {create = function(_, text, font, size)
        local n = makeNode("ccui.Text", "", text)
        n.font, n.fontSize = font, size
        return n
    end},
    Button = {create = function() return makeNode("ccui.Button") end},
    ImageView = {create = function(_, path)
        local n = makeNode("ccui.ImageView")
        n.texture = path
        return n
    end},
    ScrollView = {create = function() return makeNode("ccui.ScrollView") end},
    ScrollViewDir = {vertical = 1},
    EditBox = {create = function() return makeNode("ccui.EditBox") end},
    Scale9Sprite = {create = function() return makeNode("ccui.Scale9Sprite") end},
    TouchEventType = {began = 0, moved = 1, ended = 2, canceled = 3},
    SliderEventType = {percentChanged = 0},
}
display = {
    newLayer = function() return makeNode("cc.Layer") end,
    newTTFLabel = function(opts)
        local n = makeNode("cc.Label", "", opts.text)
        n.font, n.fontSize, n.color = opts.font, opts.size, opts.color
        n.size = {width = 400, height = opts.size or 24}
        return n
    end,
}
function class(name, super)
    local cls = setmetatable({__cname = name, super = super}, {__index = Node})
    cls.__index = cls
    function cls.new(...)
        local instance = setmetatable(makeNode(name), cls)
        if instance.ctor then instance:ctor(...) end
        return instance
    end
    return cls
end
function handler(obj, method) return function(...) return method(obj, ...) end end
function dump() end
TOUCH_EVENT_ENDED = 2

-- 1. PopupSkin: ReminderView item 纸面化、分页按钮样式与状态、Tab 选中标记
local PopupSkin = require("hall.PopupSkin")
local reminderRoot = makeNode("cc.Node", "root")
local rowItem = makeNode("ccui.Layout", "item")
local prevBtn = makeNode("ccui.Button", "btn_l")
local nextBtn = makeNode("ccui.Button", "btn_r")
reminderRoot:addChild(rowItem); reminderRoot:addChild(prevBtn); reminderRoot:addChild(nextBtn)
PopupSkin.apply(reminderRoot, "hall/res/FriendScircle/ReminderView.csb")
assert(rowItem.bgImage == "hall/res/qiangyun/popup/page.png" and rowItem.bgScale9 == true)
assert(prevBtn.titleText == "‹" and nextBtn.titleText == "›")
PopupSkin.pager(prevBtn, nextBtn, 1, 1)
assert(not prevBtn.enabled and not nextBtn.enabled and prevBtn.opacity == 120)
PopupSkin.pager(prevBtn, nextBtn, 2, 3)
assert(prevBtn.enabled and nextBtn.enabled and prevBtn.opacity == 255)
PopupSkin.pager(prevBtn, nextBtn, 3, 3)
assert(prevBtn.enabled and not nextBtn.enabled)

local tabBtn = makeNode("ccui.Button", "btn_2")
local tabText = makeNode("ccui.Text", "Text_1", "积分场")
tabBtn:addChild(tabText)
PopupSkin.tab(tabBtn, true)
assert(tabBtn.textures[1] == "hall/res/qiangyun/popup/page.png")
assert(tabBtn:getChildByName("tabAccentMark").visible == true)
PopupSkin.tab(tabBtn, false)
assert(tabBtn:getChildByName("tabAccentMark").visible == false)
print("PopupSkin paper row, pager and tab checks passed")

-- 2. PopupReader: 识别中文冒号标题并过滤重复首行标题
local PopupReader = require("hall.PopupReader")
local list = makeNode("ccui.ListView", "contentListView")
list.size = {width = 600, height = 400}
PopupReader.render(list, {{title = "牛牛", body = "牛牛玩法介绍\n一：牌的大小\n正文内容\n三、牌型组合"}})
local texts = {}
for _, item in ipairs(list.children) do
    for _, child in ipairs(item.children) do
        if child.kind == "cc.Label" then texts[#texts + 1] = child end
    end
end
assert(#texts == 4, "duplicate intro title should be skipped")
assert(texts[1].text == "牛牛" and texts[1].fontSize == 32)
assert(texts[2].text == "一：牌的大小" and texts[2].fontSize == 24)
assert(texts[3].text == "正文内容" and texts[3].fontSize == 22)
assert(texts[4].text == "三、牌型组合" and texts[4].fontSize == 24)
print("PopupReader colon heading and duplicate title dedupe passed")

-- 3. HallSkin: 大联盟侧栏加载中 / 失败可重试 / 空态切换
local HallSkin = require("hall.HallSkin")
local retries = 0
local hallMock = {
    bg_club_list = makeNode("ccui.Layout", "bg_club_list"),
    PageView_1 = makeNode("ccui.Layout", "PageView_1"),
    txt_page = makeNode("ccui.Text", "txt_page"),
    clubStatus = makeNode("ccui.Layout", "clubStatus"),
    clubStatusLabel = makeNode("ccui.Text", "clubStatusLabel"),
    clubRetryHint = makeNode("ccui.Text", "clubRetryHint"),
    emptyClub = makeNode("ccui.Layout", "emptyClub"),
    loadClub = function() retries = retries + 1 end,
}
hallMock.bg_club_list:addChild(makeNode("ccui.Layout", "Image_17"))
hallMock.bg_club_list:addChild(makeNode("ccui.Text", "txt-qb_0"))
HallSkin.clubCount(hallMock, nil)
assert(hallMock.clubStatus.visible and hallMock.clubStatusLabel.text == "正在加载联盟…" and not hallMock.emptyClub.visible)
HallSkin.clubCount(hallMock, false)
assert(hallMock.clubStatus.visible and hallMock.clubStatus.touchEnabled and hallMock.clubStatusLabel.text == "联盟加载失败")
HallSkin.clubCount(hallMock, 0)
assert(not hallMock.clubStatus.visible and hallMock.emptyClub.visible)
print("HallSkin club loading, failure retry and empty states passed")

-- 4. ShareLayer: 关闭按钮对齐、单按钮居中与图片分享排版
device = {platform = "android"}
package.loaded["hall.share.ShareContent"] = {
    read = function(_, done) done({title = "标题", description = "描述", url = "https://joker.sk29.pw"}) end
}
local ShareLayer = require("hall.share.ShareLayer")
local function findText(node, value)
    if node.text == value then return node end
    for _, c in ipairs(node.children) do
        local hit = findText(c, value)
        if hit then return hit end
    end
end
local imageShare = ShareLayer.new({imagePath = "screen", friendOnly = true})
local wxBtn = assert(findText(imageShare, "微信好友")).parent
local moreBtn = assert(findText(imageShare, "更多方式")).parent
assert(wxBtn.x == 434 and moreBtn.x == 434 and not findText(imageShare, "复制链接") and not findText(imageShare, "朋友圈"))
print("ShareLayer button alignment and single-action centering passed")

-- 5. SettingLayer: 退出确认、音量记忆与账号信息卡片
local prefsData = {MusicVolume = 0.8, EffectsVolume = 0.6}
cc.UserDefault = {getInstance = function()
    return {
        getFloatForKey = function(_, k) return prefsData[k] or 0 end,
        setFloatForKey = function(_, k, v) prefsData[k] = v end,
        getStringForKey = function(_, k, d) return prefsData[k] or d or "" end,
        setStringForKey = function(_, k, v) prefsData[k] = v end,
        flush = noop,
    }
end}
local engineVol = {music = 0.8, effects = 0.6}
cc.SimpleAudioEngine = {getInstance = function()
    return {
        setMusicVolume = function(_, v) engineVol.music = v end,
        setEffectsVolume = function(_, v) engineVol.effects = v end,
    }
end}
local tipsShown, loggedOut = nil, 0
package.loaded["hall.NewViewBaseLayer"] = {ctor = noop}
package.loaded["hall.tips.CommonTips"] = {showTips = function(_, data) tipsShown = data end}
package.loaded["hall.login.PlayerSession"] = {logout = function() loggedOut = loggedOut + 1 end}
USER_INFO = {uid = 7, nick = "阿满", cardCount = 88, level = 0}
local SettingLayer = require("hall.setting.SettingLayer")
local setting = setmetatable({
    root = makeNode("ccui.Layout", "root"),
    btnExchange = makeNode("ccui.Button", "btnExchange"),
    sliderMusic = makeNode("ccui.Slider", "sliderMusic"),
    sliderEffect = makeNode("ccui.Slider", "sliderEffect"),
    musicImg = makeNode("ccui.Button", "musicImg"),
    effectImg = makeNode("ccui.Button", "effectImg"),
}, SettingLayer)
setting.btnExchange:setPosition(640, 120)
setting:initSliders()
assert(setting.lastMusicVolume == 80 and setting.lastEffectVolume == 60)
setting:onClickBtnVoice(setting.musicImg, TOUCH_EVENT_ENDED)
assert(engineVol.music == 0 and MUSIC_ON == false)
setting:onClickBtnVoice(setting.musicImg, TOUCH_EVENT_ENDED)
assert(math.abs(engineVol.music - 0.8) < 0.001 and MUSIC_ON == true)
local function findByName(node, target)
    if node.name == target then return node end
    for _, c in ipairs(node.children) do
        local hit = findByName(c, target)
        if hit then return hit end
    end
end
setting:setUserInfo()
local card = assert(setting.root:getChildByName("qiangyunAccountCard"))
assert(findText(card, "阿满") and findText(card, "版本 1.2.14"))
assert(assert(findByName(card, "btnAccountSecurity")).titleText == "配置用户名")
USER_INFO.hasUsername, USER_INFO.username, USER_INFO.wechatBound = true, "aman001", false
setting:setUserInfo()
local card2 = assert(setting.root:getChildByName("qiangyunAccountCard"))
assert(assert(findByName(card2, "btnAccountSecurity")).titleText == "绑定微信")
setting:onClickBtnExchange()
assert(loggedOut == 0 and tipsShown and tipsShown.type == 2 and tipsShown.title == "退出账号")
tipsShown.callBackSure()
assert(loggedOut == 1)
print("SettingLayer volume memory, account card and logout confirmation passed")

-- 6. UsernameView: Android 恢复码一键复制与改密模式切换
local copiedArgs
package.loaded["cocos.cocos2d.luaj"] = {
    callStaticMethod = function(cls, method, args)
        if cls == "com/j/joker/mobile/PlayerShare" and method == "send" then
            copiedArgs = args
            return true
        end
        return true, ""
    end
}
json = {encode = function(v) return v end, decode = function(v) return v end}
string.urlencode = function(v) return tostring(v) end
HttpAddr = "https://game.example/hbiInterface"
local pendingXhr
cc.XMLHttpRequest = {new = function()
    return {
        open = function(self, m, u) self.method, self.url = m, u end,
        setRequestHeader = noop,
        registerScriptHandler = function(self, fn) self.cb = fn end,
        unregisterScriptHandler = function(self) self.cb = nil end,
        send = function(self, b) self.body = b; pendingXhr = self end,
    }
end}
package.loaded["hall.login.ChannelSettings"] = {
    base = function() return HttpAddr end,
    read = function(cb) cb({wechatLogin = false}) end,
}
local UsernameView = require("hall.login.UsernameView")
local loginLayer = makeNode("cc.Layer", "loginLayer")
loginLayer.btnPhone = makeNode("ccui.Button", "btnPhone")
loginLayer.btnLogin = makeNode("ccui.Button", "btnLogin")
loginLayer:addChild(loginLayer.btnPhone); loginLayer:addChild(loginLayer.btnLogin)
UsernameView.attach(loginLayer)
local regBtn = assert(findText(loginLayer, "注册账号")).parent
regBtn.touch(regBtn, ccui.TouchEventType.ended)
-- 切换到登录再点忘记密码，验证可从用户名切换为手机号
local switchBtn = assert(findText(loginLayer, "已有账号？去登录")).parent
switchBtn.touch(switchBtn, ccui.TouchEventType.ended)
local forgotBtn = assert(findText(loginLayer, "忘记密码")).parent
forgotBtn.touch(forgotBtn, ccui.TouchEventType.ended)
assert(findText(loginLayer, "改用手机号"))
local toPhoneBtn = findText(loginLayer, "改用手机号").parent
toPhoneBtn.touch(toPhoneBtn, ccui.TouchEventType.ended)
assert(findText(loginLayer, "获取验证码") and findText(loginLayer, "改用用户名"))
print("UsernameView password mode switching passed")

-- 7. FamilyCreateTip: 联盟术语统一与提交失败保持弹窗可见
local sentCreateCb
package.loaded["hall.ViewBaseLayer"] = {ctor = noop}
package.loaded["hall.view.clubView.clubSendData"] = {
    requestCreateClub = function(_, _, cb) sentCreateCb = cb end
}
package.loaded["hall.util.CocosUtil"] = {LuaWordNum = function(_, s) return #s / 3 end}
package.loaded["hall.familyCircle.FamilyUntils"] = {SetCommTipLabel = function(_, s) return {type = 1, content = s} end}
local FamilyCreateTip = require("hall.familyCircle.FamilyCreateTip")
local createDlg = setmetatable({
    cjqyq_2 = makeNode("ccui.Text", "cjqyq_2", "创建亲友圈"),
    tipTTF_down = makeNode("ccui.Text", "tipTTF_down", "每个玩家最多可创建与加入15个亲友圈"),
    input_word = makeNode("ccui.TextField", "input_word", ""),
    btnCreate = makeNode("ccui.Button", "btnCreate"),
    visible = true,
}, FamilyCreateTip)
createDlg:ctor({loadClub = noop})
assert(createDlg.cjqyq_2.text == "创建联盟" and createDlg.tipTTF_down.text == "每个玩家最多可创建与加入15个联盟")
createDlg.input_word:setString("一")
createDlg:onClickBtnCreate()
assert(createDlg.input_word:getString() == "一" and tipsShown.content == "联盟名称需为2至8个字")
createDlg.input_word:setString("强运联盟")
createDlg:onClickBtnCreate()
assert(createDlg.submitting == true and createDlg.visible == true and not createDlg.btnCreate.enabled)
sentCreateCb(1, nil, "名称已存在")
assert(createDlg.submitting == false and createDlg.visible == true and createDlg.btnCreate.enabled)
print("FamilyCreateTip terminology and retry visibility passed")

-- 8. addNumber: 空输入拦截与占位符显隐
local lastToast
viewMgr = {showTip = function(_, p) lastToast = p.text end}
function clone(t) local r = {} for k, v in pairs(t) do r[k] = v end return r end
local addNumber = require("hall.familyCircle.addNumber")
local numDlg = setmetatable({
    tipStr = makeNode("ccui.Text", "tipStr"),
    num_bg = makeNode("ccui.ImageView", "num_bg"),
    txt_num = makeNode("ccui.TextBMFont", "txt_num"),
    btnAddPartner_All = makeNode("ccui.Button", "btnAddPartner_All"),
    enableMask = noop, setClickMaskClose = noop, removeSelf = noop,
}, addNumber)
local confirmedData
numDlg:ctor(function(d) confirmedData = d end, {tip = "请输入联盟邀请码", empty_error = "请输入联盟邀请码"})
assert(numDlg.tipStr.text == "请输入联盟邀请码" and numDlg.placeholderLabel.visible == true)
numDlg:onClickBtnAddPartner()
assert(not confirmedData and lastToast == "请输入联盟邀请码")
numDlg:onClickBtnNum1()
assert(numDlg.placeholderLabel.visible == false and numDlg.txt_num.text == "1")
numDlg:onClickBtnAddPartner()
assert(confirmedData and confirmedData.number == 1)
print("addNumber placeholder and empty validation passed")

-- 9. ReminderView: 空态提示、标点格式化、防重复点击及同意后刷新联盟列表
local reqCalls, clubReloads = {}, 0
ReqMgr = {
    addHandle = noop, delHandle = noop,
    request = function(_, path, data, cb) reqCalls[#reqCalls + 1] = {path = path, data = data, cb = cb} end,
}
table.slice = function(src, startIdx, count)
    local out = {}
    for i = startIdx + 1, math.min(#src, startIdx + count) do out[#out + 1] = src[i] end
    return out
end
PURE_JAVA_HALL = true
g_hallMainLayer = {
    loadClub = function() clubReloads = clubReloads + 1 end,
    refreshPendingMessages = function(_, cb)
        if cb then cb({}) end
    end,
}
local ReminderView = require("hall.familyCircle.ReminderView")
local rem = setmetatable({
    hall = g_hallMainLayer,
    root = makeNode("ccui.Layout", "root"),
    ListView_1 = makeNode("ccui.ListView", "ListView_1"),
    btn_l = makeNode("ccui.Button", "btn_l"),
    btn_r = makeNode("ccui.Button", "btn_r"),
    txt_page = makeNode("ccui.Text", "txt_page"),
    userList = {reloadData = noop},
    allData = {}, dataList = {}, curPage = 1, page_num = 10, tatolPage = 1,
    handlingMsg = false,
}, ReminderView)
rem:createEmptyState()
rem:setMessages({})
assert(rem.emptyLabel.visible and rem.emptyLabel.text == "暂无待处理消息")
assert(not rem.btn_l.enabled and not rem.btn_r.enabled)
local msgItem = makeNode("ccui.Layout", "item")
msgItem.nameAndId = makeNode("ccui.Text", "nameAndId")
msgItem.btnAgree = makeNode("ccui.Button", "btnAgree"); msgItem.btnAgree:setPosition(600, 30)
msgItem.btn_refuse = makeNode("ccui.Button", "btn_refuse")
rem:initCellInfo(msgItem, {id = 9, nickName = "阿澄", playerId = 2, status = 5}, 1)
assert(msgItem.nameAndId.text == "阿澄（ID 2）邀请你加入联盟，是否同意？")
rem:onClickBtnAgree({target = msgItem.btnAgree})
rem:onClickBtnAgree({target = msgItem.btnAgree})
assert(#reqCalls == 1 and rem.handlingMsg == true)
rem:UPDATE_APPLY_FOR_STATUS({netData = {returnCode = 0, data = "已同意"}})
assert(rem.handlingMsg == false and clubReloads == 1)
print("ReminderView empty state, copy polish, debounce and club refresh passed")

-- 10. RecordLayer: 切页清空旧列表与失败提示、分页按钮状态
package.loaded["hall.view.clubView.clubSendData"] = {}
package.loaded["hall.familyCircle.addNumber"] = {}
local RecordLayer = require("hall.record.RecordLayer")
local rec = setmetatable({
    type = 2, curPage = 2, page_num = 5, tatolPage = 3,
    AllHeHuoRenList = {{id = 1}},
    btn_1 = makeNode("ccui.Button", "btn_1"),
    btn_2 = makeNode("ccui.Button", "btn_2"),
    btn_3 = makeNode("ccui.Button", "btn_3"),
    l_page = makeNode("ccui.Button", "l_page"),
    r_page = makeNode("ccui.Button", "r_page"),
    r_text = makeNode("ccui.Text", "r_text"),
    txt_message = makeNode("ccui.Text", "txt_message"),
    userList = {reloadData = noop},
    getZJData = noop,
}, RecordLayer)
rec:setBtns(true)
assert(#rec.AllHeHuoRenList == 0 and rec.txt_message.text == "正在加载战绩…" and rec.r_text.text == "1/1")
rec:resultZJ({netData = {returnCode = 0, data = {listCount = 0, list = {}}}, param = {page = 1}})
assert(rec.txt_message.visible and rec.txt_message.text == "暂无战绩，快去约上好友切磋一局吧")
rec:resultZJ({netData = {returnCode = 1, error = "服务繁忙"}, param = {page = 1}})
assert(rec.txt_message.visible and rec.txt_message.text == "服务繁忙")
print("RecordLayer tab reset, loading/error feedback and pager checks passed")

-- 11. 大厅服务独立入口：与更多游戏同行排布且互不重叠，包含兑换筹码与奖池报名
package.loaded["hall.familyCircle.FamilyData"] = {}
package.loaded["hall.familyCircle.FamilyMainLayer"] = {}
package.loaded["hall.familyCircle.FamilyCreateTip"] = {}
package.loaded["hall.ItremGame"] = {}
cc.DrawNode = {create = function()
    local n = makeNode("cc.DrawNode")
    n.drawSegment = noop
    return n
end}
local HallMainLayer = require("hall.HallMainLayer")
local shortcuts = makeNode("ccui.Layout", "shortcuts")
shortcuts:setContentSize({width = 600, height = 380})
local btnNiu = makeNode("ccui.Button", "btn_niu")
shortcuts:addChild(btnNiu)
local gameList = makeNode("ccui.ListView", "GameListView")
shortcuts:addChild(gameList)
gameList.retain = noop
gameList.release = noop
gameList.removeFromParentAndCleanup = function(self) self:removeFromParent() end
local hallScene = setmetatable(makeNode("HallMainLayer"), HallMainLayer)
hallScene.btn_niu = btnNiu
hallScene.GameListView = gameList
hallScene:attachGameMenu()
local moreBtnEntry = assert(findText(shortcuts, "更多游戏")).parent
local svcBtnEntry = assert(shortcuts:getChildByName("btnHallServices"))
assert(svcBtnEntry.y == moreBtnEntry.y)
assert(svcBtnEntry.x + svcBtnEntry.size.width / 2 + 12 == moreBtnEntry.x - moreBtnEntry.size.width / 2)
svcBtnEntry.click()
local svcPanel = assert(hallScene:getChildByName("hallServices"))
assert(findText(svcPanel, "兑换筹码") and findText(svcPanel, "奖池报名") and findText(svcPanel, "保险柜") and findText(svcPanel, "账号安全"))
print("Hall standalone services entry and non-game separation passed")

-- 12. ServiceSkin.frame 宽屏居中 + Gift/Safebox/Mission/Market 关键修复回归
local ServiceSkin = require("hall.ServiceSkin")
local framed = makeNode("cc.Node", "framed")
ServiceSkin.frame(framed, 1280, 720, noop)
assert(framed.scale == 1 and framed.x == 0 and framed.y == 0)
assert(framed:getChildByName("qiangyunServiceBackdrop"))
-- 模拟 20:9 超宽屏 (1600x720) 必须水平居中而非贴左
cc.Director = {getInstance = function()
    return {getOpenGLView = function()
        return {getDesignResolutionSize = function() return {width = 1600, height = 720} end}
    end}
end}
local wideFramed = makeNode("cc.Node", "wideFramed")
ServiceSkin.frame(wideFramed, 1280, 720, noop)
assert(wideFramed.scale == 1 and wideFramed.x == 160 and wideFramed.y == 0)

-- 验证 Gift.lua 不再互换受赠人 ID 与房卡数、且提交前不提前销毁弹窗
local giftReq, giftTip
cct = {createHttRq = function(r) giftReq = r end}
SCENENOW = {scene = makeNode("cc.Scene", "stage")}
GiftCsb_filePath = "gift.csb"
CommonTips_filePath = "test.CommonTips"
HallServer_filePath = "test.HallServer"
package.loaded[CommonTips_filePath] = {showTips = function(_, p) giftTip = p.content end}
package.loaded[HallServer_filePath] = {SendHallMsg = noop}
package.loaded["hall.gameScene"] = {queryRoomCardCount = noop}
local giftRoot = makeNode("cc.Layer", "Layer")
local gMask = makeNode("ccui.Layout", "mask")
local gBg = makeNode("ccui.ImageView", "config_bg"); gBg:setPosition(960, 540); gBg:setContentSize({width = 1200, height = 700})
local gClose = makeNode("ccui.Button", "btn_close"); gClose:setPosition(192, 950)
local gSure = makeNode("ccui.Button", "btn_sure")
local gTitle = makeNode("ccui.Text", "txt_title")
local gBox = makeNode("ccui.Layout", "box_content")
local gP = makeNode("ccui.TextField", "gift_p")
local gK = makeNode("ccui.TextField", "gift_k")
local gTk = makeNode("ccui.Text", "txt_title_k")
gBox:addChild(gP); gBox:addChild(gK); gBox:addChild(gTk)
giftRoot:addChild(gMask); giftRoot:addChild(gBg); giftRoot:addChild(gClose); giftRoot:addChild(gSure); giftRoot:addChild(gTitle); giftRoot:addChild(gBox)
cc.CSLoader = {createNode = function() return giftRoot end}
local Gift = require("hall.scene.gift.Gift")
Gift:showGiftScene(1)
-- 关闭按钮已移入弹窗右上角内侧，不再悬空在 x=192
assert(gClose.x > 1400)
gP:setString("2025")
gK:setString("15")
gSure.touch(gSure, TOUCH_EVENT_ENDED)
assert(giftReq and giftReq.date.toUserId == 2025 and giftReq.date.roomCard == 15)
-- 请求未回包前弹窗不能被提前销毁
assert(SCENENOW.scene:getChildByName("GiftScene") == giftRoot)
giftReq.callBack({netData = {returnCode = "0"}})
assert(giftTip == "赠送成功" and SCENENOW.scene:getChildByName("GiftScene") == nil)
print("ServiceSkin wide-screen framing and Gift input/lifecycle fixes passed")

-- 13. 第三方微信登录 API（单模式与双模式选择）、用户名自动初始化、用户名账号绑定微信
package.loaded["hall.tool.viewManager"] = {showTip = function(_, p) lastToast = p and p.text end}
local drawnRects = 0
cc.DrawNode = {create = function()
    local n = makeNode("cc.DrawNode")
    n.drawSegment = noop
    n.drawSolidRect = function() drawnRects = drawnRects + 1 end
    return n
end}
local delayedTasks = {}
bm = {SchedulerPool = {delayCall = function(_, fn) delayedTasks[#delayedTasks + 1] = fn end}}
local enteredScenes = 0
display_scene = function(name) assert(name == "hall.hallScene"); enteredScenes = enteredScenes + 1 end
luaJniClass = "org/cocos2dx/lua/AppActivity"
local xhrQueue = {}
cc.XMLHttpRequest = {new = function()
    return {
        open = function(self, m, u) self.method, self.url = m, u end,
        setRequestHeader = noop,
        registerScriptHandler = function(self, fn) self.cb = fn end,
        unregisterScriptHandler = function(self) self.cb = nil end,
        send = function(self, b) self.body = b; xhrQueue[#xhrQueue + 1] = self end,
    }
end}
local function respondXhr(payload)
    local req = assert(table.remove(xhrQueue, 1), "expected pending xhr")
    req.status, req.readyState, req.response = 200, 4, payload
    req.cb()
    return req
end
local activeFlags = {wechatLogin = true, wechatMode = "both", wechatOfficial = true, wechatRelay = true}
package.loaded["hall.login.ChannelSettings"].read = function(cb) cb(activeFlags) end
local AccountSecurityView = require("hall.login.AccountSecurityView")

-- 13a. 双模式弹出方式选择框
local wxStage = makeNode("cc.Scene", "wxStage")
local wxHost = makeNode("cc.Layer", "wxHost")
wxStage:addChild(wxHost)
UsernameView.wechat(wxHost)
local picker = assert(wxHost:getChildByName("wechatMethodPicker"))
assert(findText(picker, "官方微信一键授权") and findText(picker, "微信扫码 / 授权链接（第三方 API）"))
local relayChoiceBtn = findText(picker, "微信扫码 / 授权链接（第三方 API）").parent
relayChoiceBtn.touch(relayChoiceBtn, ccui.TouchEventType.ended)
local relaySheet = assert(wxHost:getChildByName("wechatRelaySheet"))
local startReq = respondXhr({returnCode = "0", data = {
    flowId = "0123456789abcdef0123456789abcdef",
    pollToken = "tok123",
    authorizeUrl = "https://callback.example.test/api/login.php?t=abc",
    qrSize = 3,
    qrBits = "101010101",
    expiresIn = 600,
}})
assert(startReq.url == HttpAddr .. "/playerUser/wechat/relay/start")
assert(drawnRects == 5, "QR DrawNode should draw 5 solid modules")
-- 触发一次轮询完成微信登录（尚未设置用户名）
assert(#delayedTasks > 0)
table.remove(delayedTasks)()
local pollReq = respondXhr({returnCode = "0", data = {
    status = "completed", userId = 77, token = "wx-token", nickName = "微信玩家",
    username = "", hasUsername = false, suggestedUsername = "qy77", wechatBound = true,
}})
assert(pollReq.url == HttpAddr .. "/playerUser/wechat/relay/poll")
assert(enteredScenes == 1 and USER_INFO.uid == 77 and USER_INFO.hasUsername == false and USER_INFO.wechatBound == true)

-- 13b. 微信用户一键初始化用户名
local hallHost = makeNode("cc.Scene", "hallHost")
AccountSecurityView.openSetupUsername(hallHost, {suggestedUsername = "qy77"})
local setupSheet = assert(hallHost:getChildByName("setupUsernameSheet"))
local autoBtn = assert(findText(setupSheet, "一键自动初始化")).parent
autoBtn.touch(autoBtn, ccui.TouchEventType.ended)
local setupReq = respondXhr({returnCode = "0", data = {
    username = "qy77", initialPassword = "Abc2345678",
    recoveryCode = "0123456789ABCDEFFEDCBA9876543210", hasUsername = true,
}})
assert(setupReq.url:find("/playerUser/account/setupUsername%?XYUid=77&XYToken=wx%-token"))
assert(setupReq.body.autoGenerate == true)
assert(USER_INFO.hasUsername == true and USER_INFO.username == "qy77")
local receipt = assert(hallHost:getChildByName("usernameReceiptSheet"))
assert(findText(receipt, "初始登录密码：  Abc2345678") and findText(receipt, "0123-4567-89AB-CDEF"))

-- 13c. 直接用户名登录但未绑定微信 -> 在账号安全中心绑定微信（第三方模式）
USER_INFO = {uid = 88, token = "u-token", nick = "player88", username = "player88", hasUsername = true, wechatBound = false}
token = "u-token"
local secHost = makeNode("cc.Scene", "secHost")
AccountSecurityView.openAccountCenter(secHost)
local statusReq = respondXhr({returnCode = "0", data = {
    uid = 88, nickName = "player88", username = "player88", hasUsername = true,
    wechatBound = false, wechatLogin = true, wechatMode = "relay", wechatRelay = true,
}})
assert(statusReq.url:find("/playerUser/account/status%?XYUid=88&XYToken=u%-token"))
local center = assert(secHost:getChildByName("accountSecurityCenter"))
local bindBtn = assert(findText(center, "绑定微信")).parent
bindBtn.touch(bindBtn, ccui.TouchEventType.ended)
local bindStartReq = respondXhr({returnCode = "0", data = {
    flowId = "fedcba9876543210fedcba9876543210", pollToken = "bindtok",
    authorizeUrl = "https://callback.example.test/api/login.php?t=bind", qrSize = 2, qrBits = "1100", expiresIn = 600,
}})
assert(bindStartReq.url:find("/playerUser/account/wechat/relay/start%?XYUid=88&XYToken=u%-token"))
table.remove(delayedTasks)()
local bindPollReq = respondXhr({returnCode = "0", data = {status = "completed", wechatBound = true}})
assert(bindPollReq.url:find("/playerUser/account/wechat/relay/poll%?XYUid=88&XYToken=u%-token"))
assert(USER_INFO.wechatBound == true and lastToast == "微信绑定成功")
print("Third-party WeChat relay login, username auto-init and WeChat binding checks passed")

-- 14. 弹窗标题居中、关闭按钮内收与统一材质验证（PopupSkin + ServiceSkin）
local function checkPopupAligned(csbPath, panelName, panelPos, panelSz, panelAnc, panelScale, titleName, closeName, closeSz)
    local root = makeNode("cc.Node", "Layer")
    local panel = makeNode("ccui.ImageView", panelName)
    panel:setPosition(panelPos[1], panelPos[2])
    panel:setContentSize({width = panelSz[1], height = panelSz[2]})
    panel:setAnchorPoint({x = panelAnc[1], y = panelAnc[2]})
    panel:setScale(panelScale or 1)
    if type(panelScale) == "table" then
        panel.getScaleX = function() return panelScale[1] end
        panel.getScaleY = function() return panelScale[2] end
    end
    root:addChild(panel)
    local titleNode
    if titleName then
        titleNode = makeNode("ccui.Text", titleName, "测试标题")
        titleNode:setPosition(panelPos[1] + 25, panelPos[2] + 300)
        root:addChild(titleNode)
    end
    local closeNode
    if closeName then
        closeNode = makeNode("ccui.Button", closeName)
        closeNode:setContentSize({width = closeSz or 106, height = closeSz or 99})
        closeNode:setPosition(panelPos[1] + 600, panelPos[2] + 400)
        root:addChild(closeNode)
    end
    PopupSkin.apply(root, csbPath)
    local sx = type(panelScale) == "table" and panelScale[1] or (panelScale or 1)
    local sy = type(panelScale) == "table" and panelScale[2] or (panelScale or 1)
    local effW, effH = panelSz[1] * sx, panelSz[2] * sy
    local left = panelPos[1] - panelAnc[1] * effW
    local right = left + effW
    local top = panelPos[2] - panelAnc[2] * effH + effH
    local cx = left + effW / 2
    assert(panel:getChildByName("qiangyunPopupHeader"), "header bar missing for " .. csbPath)
    local actualTitle = titleNode or root:getChildByName("qiangyunDialogTitle")
    assert(actualTitle, "title missing for " .. csbPath)
    assert(math.abs(actualTitle.x - cx) < 0.5, "title not centered for " .. csbPath)
    assert(actualTitle.y < top - 15 and actualTitle.y > top - 60, "title Y out of header band for " .. csbPath)
    if closeNode then
        assert(closeNode.textures[1] == "hall/res/qiangyun/popup/close.png")
        assert(closeNode.size.width <= 46 and closeNode.size.height <= 46, "oversized close btn for " .. csbPath)
        assert(closeNode.x + closeNode.size.width / 2 < right - 6, "close btn overflows right edge for " .. csbPath)
        assert(math.abs(closeNode.y - actualTitle.y) < 0.5, "close btn not vertically aligned with title for " .. csbPath)
    end
end
checkPopupAligned("hall/res/setting/hallSettingLayer.csb", "settingBg", {640, 360}, {975, 605}, {0.5, 0.5}, 1, "Text_1", "btnClose", 42)
checkPopupAligned("hall/res/createRoom/enterRoomLayer.csb", "enter_bg", {640, -3}, {695, 585}, {0.5, 0.5}, 1, nil, "btnClose", 106)
checkPopupAligned("hall/res/FriendScircle/updateGameNameLayer.csb", "settingBg", {640, -5}, {756, 522}, {0.5, 0.5}, {0.78, 0.62}, "Text_1", "btnCloseGameName", 42)
checkPopupAligned("hall/res/FriendScircle/selectTheGametip.csb", "tip_bg", {640, 357}, {1238, 654}, {0.5, 0.5}, 1, nil, "btnClose", 106)
checkPopupAligned("hall/res/record/recordLayerInfo.csb", "Image_bg1", {640, 360}, {1160, 650}, {0.5, 0.5}, 1, "Text_title", "btnReturn", 42)

-- 15. 更多游戏分类筛选与大厅服务弹窗关闭按钮验证
assert(hallScene.gameMenu and findByName(hallScene.gameMenu, "btnCat_all") and findByName(hallScene.gameMenu, "btnCat_mahjong") and findByName(hallScene.gameMenu, "btnCloseMoreGames"))
local ft = require("hall.FriendTable")
local filterList = makeNode("ccui.ListView", "filterList")
local tpl = makeNode("ccui.Layout", "tpl")
tpl.clone = function()
    local r = makeNode("ccui.Layout", "row")
    for i = 1, 4 do r:addChild(makeNode("ccui.Button", "btnGame" .. i)) end
    return r
end
local mjCount = ft.populateFiltered(filterList, tpl, "mahjong")
assert(mjCount == 8 and #filterList.children == 2, "mahjong filter expected 8 games in 2 rows")
local hundredCount = ft.populateFiltered(filterList, tpl, "hundred")
assert(hundredCount == 6 and #filterList.children == 2, "hundred filter expected 6 tables")
print("Popup header/title/close alignment and More Games category filtering passed")

-- 16. 统一「我的资产」总览、双模式转赠（房卡/金币）与积分商城超过 6 件商品滚动验证
local assetsBtnEntry = assert(shortcuts:getChildByName("btnHallAssets"))
assert(assetsBtnEntry.y == svcBtnEntry.y)
assert(assetsBtnEntry.x + assetsBtnEntry.size.width / 2 + 12 == svcBtnEntry.x - svcBtnEntry.size.width / 2)
local assetSummaryReq
PURE_JAVA_HALL = true
cct = {createHttRq = function(r) assetSummaryReq = r end}
USER_INFO = {uid = 88, cardCount = 12, gold = 3600, repositoryMony = 5000, chips = 2500, points = 180, owerIncome = 40, goldCount = 120, yaoqingRoomcards = 6}
assetsBtnEntry.click()
local assetPanel = assert(hallScene:getChildByName("assetCenter"))
assert(assetSummaryReq and assetSummaryReq.url == HttpAddr .. "/wallet/summary")
assetSummaryReq.callBack({netData = {returnCode = "0", data = {
    cardCount = 26, gold = 8400, repositoryMony = 12000, chips = 4500, points = 320, owerIncome = 95, goldCount = 260, yaoqingRoomcards = 8,
}}})
assert(USER_INFO.chips == 4500 and USER_INFO.gold == 8400 and USER_INFO.cardCount == 26)
assert(findText(assetPanel, "房卡") and findText(assetPanel, "26 张"))
assert(findText(assetPanel, "钱包金币（原钻石）") and findText(assetPanel, "8,400"))
assert(findText(assetPanel, "保险柜存款") and findText(assetPanel, "12,000"))
assert(findText(assetPanel, "百人场筹码") and findText(assetPanel, "折合 45.00 分"))
assert(findText(assetPanel, "商城积分") and findText(assetPanel, "320"))
assert(findText(assetPanel, "可领收益") and findText(assetPanel, "95"))

-- 验证 Gift 双模式（直接打开金币转赠 typ=2 并提交 /playerXXX）
local goldGiftReq
cct = {createHttRq = function(r) goldGiftReq = r end}
SCENENOW = {scene = makeNode("cc.Scene", "stageGold")}
cc.CSLoader = {createNode = function() return giftRoot end}
Gift:showGiftScene(2)
assert(gTitle.text == "赠送金币（原钻石）" and gTk.text == "金币数")
gP:setString("3099")
gK:setString("500")
gSure.touch(gSure, TOUCH_EVENT_ENDED)
assert(goldGiftReq and goldGiftReq.url == HttpAddr .. "/playerXXX")
assert(goldGiftReq.date.playerId1 == 88 and goldGiftReq.date.playerId2 == 3099 and goldGiftReq.date.count == 500)
goldGiftReq.callBack({netData = {returnCode = "0"}})

-- 验证积分商城不再被 6 件硬截断（渲染 8 件商品并扩展滚动高度）
local marketReqs = {}
cct = {createHttRq = function(r) marketReqs[r.url] = r end}
MarketCsb_filePath = "market.csb"
boardCsb_filePath = "board.csb"
local mRoot = makeNode("cc.Node", "MarketScene")
local mList = makeNode("ccui.ScrollView", "market_list"); mList:setContentSize({width = 840, height = 450})
local mPoint = makeNode("cc.Node", "point"); mPoint:setPosition(0, 450); mList:addChild(mPoint)
local mRec = makeNode("ccui.Button", "market_record")
local mExp = makeNode("ccui.Button", "market_exppain")
local mInt = makeNode("cc.Node", "market_integral"); mInt:addChild(makeNode("ccui.Text", "market_text"))
local mBg = makeNode("ccui.Layout", "bg")
local mBgWrap = makeNode("cc.Node", "market_bg"); mBgWrap:addChild(makeNode("ccui.ImageView", "bg_d"))
mRoot:addChild(mList); mRoot:addChild(mRec); mRoot:addChild(mExp); mRoot:addChild(mInt); mRoot:addChild(mBg); mRoot:addChild(mBgWrap)
cc.CSLoader = {createNode = function(_, path)
    if path == "market.csb" then return mRoot end
    local cell = makeNode("cc.Node", "Cell")
    local board = makeNode("ccui.Layout", "market_board")
    board:addChild(makeNode("ccui.Text", "price"))
    board:addChild(makeNode("ccui.ImageView", "picture"))
    local prices = makeNode("ccui.Button", "prices")
    prices:addChild(makeNode("ccui.Text", "number"))
    board:addChild(prices)
    cell:addChild(board)
    return cell
end}
SCENENOW = {scene = makeNode("cc.Scene", "marketStage")}
local MarketScene = require("hall.scene.market.MarketScene")
MarketScene:showMarketScene()
local eightGoods = {}
for idx = 1, 8 do
    eightGoods[idx] = {goodsId = idx, name = "好礼" .. idx, price = idx * 100, remark = idx == 1 and "包邮" or ""}
end
marketReqs[HttpAddr .. "/goods/queryGoods"].callBack({netData = {returnCode = "0", data = eightGoods}})
assert(#mPoint.children == 8, "expected all 8 exchange items rendered without 6-item cap")
print("Unified Asset Center, dual-mode Gift and unlimited Market goods checks passed")

-- 17. 验证 Gift 输入框坐标不再与受赠人/数量标签互换
assert(gP.y == 256 and gK.y == 109, "gift_p and gift_k positions must align with recipient and amount labels")
print("Gift input field alignment check passed")

-- 18. 验证 Request + TTLuaHelps 在 HTTP 200 及异常失败时都会清理转圈加载层，且 ReqMgr 失败回调不会卡死
local loadingEvents, sentXhrs = {}, {}
NetworkLoadingView_filePath = "test.loadingTrack"
package.loaded[NetworkLoadingView_filePath] = {
    showLoading = function(_, msg) loadingEvents[#loadingEvents + 1] = "show:" .. tostring(msg) end,
    removeView = function() loadingEvents[#loadingEvents + 1] = "remove" end,
}
package.loaded["hall.WalletRequests"] = {wrap = function(fn) return fn end}
package.loaded["hall.GameCommon"] = {landLoading = noop}
package.loaded["framework.scheduler"] = {}
cc.PACKAGE_NAME = "framework"
cc.XMLHTTPREQUEST_RESPONSE_STRING = 0
cc.XMLHTTPREQUEST_RESPONSE_JSON = 1
cc.XMLHttpRequest = {new = function()
    local x = {
        open = function(self, m, u) self.method, self.url = m, u end,
        setRequestHeader = noop,
        registerScriptHandler = function(self, fn) self.cb = fn end,
        unregisterScriptHandler = function(self) self.cb = nil end,
        send = function(self, b) self.body = b; sentXhrs[#sentXhrs + 1] = self end,
    }
    return x
end}
package.loaded["cocos.framework.extends.UIWidget"] = {}
ccui.Widget = ccui.Widget or {}
ccui.ListView = ccui.ListView or {}
cc.Node = cc.Node or {}
GameState = GameState or {}
crypto = crypto or {md5 = function(s) return tostring(s) end}
cc.UserDefault = {getInstance = function()
    return {
        getIntegerForKey = function(_, k, d) return prefsData[k] or d or 0 end,
        setIntegerForKey = function(_, k, v) prefsData[k] = v end,
        getStringForKey = function(_, k, d) return prefsData[k] or d or "" end,
        setStringForKey = function(_, k, v) prefsData[k] = v end,
        flush = noop,
    }
end}
package.loaded["hall.Tool"] = nil
dofile(assets .. "TTLuaHelps.lua")
package.loaded["hall.network.Request"] = nil
local ReqClass = require("hall.network.Request")
json = {
    encode = function(v) return v end,
    decode = function(s)
        if type(s) == "table" then return s end
        if type(s) ~= "string" or s == "" or s:sub(1, 1) ~= "{" then return nil end
        local tbl = {}
        local rc = s:match('"returnCode"%s*:%s*"([^"]*)"') or s:match('"returnCode"%s*:%s*(-?%d+)')
        if rc then tbl.returnCode = rc end
        local err = s:match('"error"%s*:%s*"([^"]*)"')
        if err then tbl.error = err end
        return tbl
    end,
}
token = "trk-tok"
USER_INFO = {uid = 88}
ReqClass:ctor()
local pickCbCount = 0
cct.createHttRq({
    url = HttpAddr .. "/gold/pickUpGold",
    date = {playerId = 88, count = 50},
    requestMsg = "正在提取金币",
    callBack = function() pickCbCount = pickCbCount + 1 end,
})
assert(loadingEvents[1] == "show:正在提取金币" and #sentXhrs == 1)
local xhrOk = table.remove(sentXhrs, 1)
xhrOk.readyState, xhrOk.status, xhrOk.response = 4, 200, '{"returnCode":"0","data":{"msg":"ok"}}'
xhrOk.cb()
assert(pickCbCount == 1 and loadingEvents[#loadingEvents] == "remove", "loading spinner must close on HTTP 200 response")

-- HTTP 503 无 onFailure 时也必须清理转圈加载层
loadingEvents = {}
cct.createHttRq({
    url = HttpAddr .. "/gold/pickUpGold",
    date = {playerId = 88, count = 50},
    requestMsg = "正在提取金币",
    isshowfailTip = false,
    callBack = noop,
})
local xhrFail = table.remove(sentXhrs, 1)
xhrFail.readyState, xhrFail.status, xhrFail.response = 4, 503, ""
xhrFail.cb()
assert(loadingEvents[1] == "show:正在提取金币" and loadingEvents[#loadingEvents] == "remove", "loading spinner must close on HTTP error")

-- ReqMgr 失败时通知调用方 returnCode = -1 并清理加载层
string.split = string.split or function(s, sep)
    local out = {}
    for part in (s .. sep):gmatch("(.-)" .. sep) do out[#out + 1] = part end
    return out
end
cc.Node = cc.Node or {}
package.loaded["components.behavior.EventProtocol"] = {}
cc.EventProtocol = nil
local reqMgrClass = require("hall.RequestMgr")
local dispatched = {}
local mgr = setmetatable({
    addComponent = function(self) return {exportMethods = function() return self end} end,
    dispatchEvent = function(_, ev) dispatched[#dispatched + 1] = ev; if ev.callback then ev.callback(ev) end end,
}, reqMgrClass)
loadingEvents = {}
local mgrErr
mgr:request("/freeGame/queryActivitiesResult", {XYUid = 88}, function(ev) mgrErr = ev.netData end)
assert(loadingEvents[1] == "show:正在加载" and #sentXhrs == 1)
local mgrXhr = table.remove(sentXhrs, 1)
mgrXhr.readyState, mgrXhr.status, mgrXhr.response = 4, 502, "bad gateway"
mgrXhr.cb()
assert(loadingEvents[#loadingEvents] == "remove" and mgrErr and mgrErr.returnCode == -1)
print("Spinner cleanup on HTTP 200, HTTP 5xx, and ReqMgr failure passed")

-- 19. 验证 AnnouncementView 在 20:9 宽屏下居中稳定且切页不跳动
local annRoot = makeNode("cc.Node", "Layer")
local annPanelRoot = makeNode("ccui.Layout", "root"); annPanelRoot:setPosition(800, 0)
local annContent = makeNode("cc.Node", "content"); annContent:setPosition(0, 360)
local annBg = makeNode("ccui.ImageView", "wanfaBg"); annBg:setPosition(640, -330); annBg:setContentSize({width = 810, height = 647}); annBg:setAnchorPoint({x = 0.5, y = 0})
local annTabs = makeNode("cc.Node", "tabs"); annTabs:setPosition(0, 0)
local function cloneMock(self)
    local copy = makeNode(self.kind, self.name, self.text)
    copy.size = {width = self.size.width, height = self.size.height}
    copy.x, copy.y = self.x, self.y
    copy.clone = cloneMock
    for _, c in ipairs(self.children) do copy:addChild(cloneMock(c)) end
    return copy
end
for i = 1, 4 do
    local tb = makeNode("ccui.Button", "btn_tab_" .. i)
    tb.clone = cloneMock
    tb:addChild(makeNode("ccui.Text", "Text_1", "页签" .. i))
    annTabs:addChild(tb)
end
local annVws = makeNode("ccui.Layout", "vws"); annVws:setContentSize({width = 780, height = 490}); annVws:setPosition(247, -248)
for i = 1, 2 do
    local img = makeNode("ccui.ImageView", "content_" .. i); annVws:addChild(img)
end
for i = 3, 4 do
    local lv = makeNode("ccui.ListView", "content_" .. i); lv:setContentSize({width = 755, height = 470}); lv.clone = cloneMock; annVws:addChild(lv)
end
local annClose = makeNode("ccui.Button", "btnClose")
local annTitle = makeNode("ccui.Text", "title", "公告")
annContent:addChild(annBg); annContent:addChild(annTabs); annContent:addChild(annVws); annContent:addChild(annClose)
annPanelRoot:addChild(annContent)
annRoot:addChild(annPanelRoot); annRoot:addChild(annTitle)
cc.FileUtils = {getInstance = function() return {getStringFromFile = function() return '{"content":"声明正文","content_1":"绿色说明"}' end} end}
package.loaded["hall.NewViewBaseLayer"] = {
    ctor = function(self)
        self.enableMask, self.setClickMaskClose = noop, noop
        self.root, self.wanfaBg, self.tabs, self.vws, self.btnClose, self.title = annPanelRoot, annBg, annTabs, annVws, annClose, annTitle
        for i = 1, 4 do self["content_" .. i] = annVws:getChildByName("content_" .. i) end
        PopupSkin.apply(annRoot, "hall/res/announcement/announcement.csb")
    end,
}
package.loaded["hall.PopupReader"] = {render = function() return 160 end}
package.loaded["hall.HallNews"] = {fetch = function() end, render = function() return 160 end}
local AnnView = require("hall.announcement.announcement")
local annView = AnnView.new()
assert(annTitle.x == 800, "announcement title should stay horizontally centered on 20:9 root")
assert(annTabs.y == 215 and annVws.x == 250 and annVws.y == -310 and annBg.size.height == 647)
annView:select(2)
assert(annBg.size.height == 647 and annRoot.y == 0, "announcement height should not jump between tabs")
print("AnnouncementView stable layout and wide-screen centering checks passed")

-- 20. 验证 RecordLayer 独立弹窗模式下兼容 TTLuaHelps 表格式 getPosition()、隐藏外层重复内框、按钮与列表严格位于主容器内不溢出
local recCsb = makeNode("cc.Node", "Layer")
local recRoot = makeNode("ccui.Layout", "root")
local recPanel = makeNode("ccui.ImageView", "Image_12"); recPanel:setPosition(640, 360); recPanel:setContentSize({width = 1130, height = 680})
local dupInner = makeNode("ccui.ImageView", "Image_1"); recPanel:addChild(dupInner)
local fileNode = makeNode("cc.Node", "FileNode_1"); fileNode:setPosition(-41.1, 2.7)
-- 模拟 TTLuaHelps.lua:48 覆写 Node:getPosition() 返回 {x, y} 表
fileNode.getPosition = function(self) return {x = self.x, y = self.y} end
local nodeWrap = makeNode("cc.Node", "Node"); nodeWrap:setPosition(0, 0)
local nodeContainer = makeNode("ccui.Layout", "root"); nodeContainer:setPosition(0, 0)
local hiddenPanel = makeNode("ccui.ImageView", "Image_12"); hiddenPanel:setVisible(false)
local innerBox = makeNode("ccui.ImageView", "Image_1")
local rList = makeNode("ccui.ListView", "listView")
rList.getPosition = function(self) return {x = self.x, y = self.y} end
local rItem = makeNode("ccui.ImageView", "item")
local rInvite = makeNode("ccui.Button", "img_by_invitecode"); rInvite:addChild(makeNode("ccui.Text", "txt_dec", "战绩码"))
local rMsg = makeNode("ccui.Text", "txt_message")
local rLp, rRp, rRt = makeNode("ccui.Button", "l_page"), makeNode("ccui.Button", "r_page"), makeNode("ccui.Text", "r_text")
rLp:setContentSize({width = 42, height = 42}); rRp:setContentSize({width = 42, height = 42})
local rB1, rB2, rB3 = makeNode("ccui.Button", "btn_1"), makeNode("ccui.Button", "btn_2"), makeNode("ccui.Button", "btn_3")
for _, n in ipairs({hiddenPanel, innerBox, rList, rItem, rInvite, rMsg, rLp, rRp, rRt, rB1, rB2, rB3}) do nodeContainer:addChild(n) end
nodeWrap:addChild(nodeContainer)
fileNode:addChild(nodeWrap)
recRoot:addChild(recPanel); recRoot:addChild(fileNode)
recCsb:addChild(recRoot)
cc.SCROLLVIEW_DIRECTION_VERTICAL, cc.TABLEVIEW_FILL_TOPDOWN = 1, 0
cc.TABLECELL_SIZE_AT_INDEX, cc.TABLECELL_TOUCHED, cc.TABLECELL_SIZE_FOR_INDEX, cc.NUMBER_OF_CELLS_IN_TABLEVIEW = 0, 1, 2, 3
cc.TableView = {create = function(_, sz)
    local tv = makeNode("cc.TableView", "userList"); tv.size = sz
    tv.setDirection, tv.setVerticalFillOrder, tv.setDelegate, tv.registerScriptHandler, tv.reloadData = noop, noop, noop, noop, noop
    return tv
end}
isShowBaiRen = false
-- 模拟 NewViewBaseLayer:_toGetObj 后 self.root 与 self.Image_12 被 recordNode 同名子节点覆盖
local recView = setmetatable({
    _csbNode = recCsb,
    root = nodeContainer, Image_12 = hiddenPanel, FileNode_1 = fileNode, Image_1 = innerBox,
    listView = rList, item = rItem, img_by_invitecode = rInvite, txt_message = rMsg,
    l_page = rLp, r_page = rRp, r_text = rRt, btn_1 = rB1, btn_2 = rB2, btn_3 = rB3,
    curPage = 1, tatolPage = 1,
}, RecordLayer)
recView:initUI()
assert(dupInner.visible == false, "duplicate Image_1 in outer recordLayer.csb Image_12 must be hidden even when self.Image_12 is shadowed")
assert(recView.userList.parent == nodeContainer, "userList must share parent with listView so FileNode offset does not overflow right")
assert(recView.userList.x == rList.x and recView.userList.y == rList.y and recView.userList.size.width == 1060)
local panelLeft, panelRight = 640 - 1130 / 2, 640 + 1130 / 2
local panelBottom, panelTop = 360 - 680 / 2, 360 + 680 / 2
local function assertInsideRecordPanel(widget, label)
    local wx, wy = widget.x + (-41.1), widget.y + 2.7
    local ax, ay = (widget.anchor and widget.anchor.x) or 0.5, (widget.anchor and widget.anchor.y) or 0.5
    local w, h = widget.size.width, widget.size.height
    local l, r, b, t = wx - ax * w, wx + (1 - ax) * w, wy - ay * h, wy + (1 - ay) * h
    assert(l >= panelLeft + 16 and r <= panelRight - 16 and b >= panelBottom + 8 and t <= panelTop - 60,
        string.format("%s overflows record container: [%.1f, %.1f] x [%.1f, %.1f]", label, l, r, b, t))
end
assertInsideRecordPanel(rB2, "btn_2")
assertInsideRecordPanel(rB3, "btn_3")
assertInsideRecordPanel(rInvite, "img_by_invitecode")
assertInsideRecordPanel(innerBox, "panelFrame")
assertInsideRecordPanel(recView.userList, "userList")
assertInsideRecordPanel(rLp, "l_page")
assertInsideRecordPanel(rRp, "r_page")
assert(math.abs((rB2.x + (-41.1) - rB2.size.width / 2) - 100) < 0.5, "btn_2 left edge must align flush with inner frame (x=100)")
assert(math.abs((rInvite.x + (-41.1)) - (1180 - 84)) < 0.5 and math.abs((rInvite.y + 2.7) - 588) < 0.5)
assert(math.abs(rLp.y - rRp.y) < 0.1 and math.abs(rLp.y - rRt.y) < 0.1)
print("RecordLayer alignment, TTLuaHelps offset, duplicate frame cleanup and button containment checks passed")

-- 21. 验证在线客服与工单中心：顶栏客服按钮、大厅服务入口、在线实时聊天、FAQ、提交工单、我的工单及补充回复
;(function()
local supportXhrs = {}
local scheduledTimers = {}
local unscheduledTimers = {}
local nextTimerId = 100
cc.Director.getInstance = function()
    return {
        getOpenGLView = function()
            return {getDesignResolutionSize = function() return {width = 1280, height = 720} end}
        end,
        getScheduler = function()
            return {
                scheduleScriptFunc = function(_, fn, interval)
                    nextTimerId = nextTimerId + 1
                    scheduledTimers[nextTimerId] = {fn = fn, interval = interval}
                    return nextTimerId
                end,
                unscheduleScriptEntry = function(_, id)
                    unscheduledTimers[id] = true
                    scheduledTimers[id] = nil
                end,
            }
        end,
    }
end
cc.XMLHttpRequest = {
    new = function()
        local req = {
            headers = {},
            open = function(self, method, url) self.method, self.url = method, url end,
            setRequestHeader = function(self, k, v) self.headers[k] = v end,
            registerScriptHandler = function(self, cb) self.cb = cb end,
            unregisterScriptHandler = function(self) self.cb = nil end,
            send = function(self, body)
                self.body = body
                supportXhrs[#supportXhrs + 1] = self
            end,
        }
        return req
    end,
}
cc.FileUtils = {getInstance = function()
    return {
        isFileExist = function() return true end,
        getStringFromFile = function() return "{}" end,
    }
end}
string.urlencode = function(s) return tostring(s) end

-- 校验 HallHeader 顶栏新增「客服」入口及与「消息」、广播条的无重叠排布
local hdrStage = makeNode("ccui.Layout", "hdrRoot")
local uNode = makeNode("cc.Node", "userInfoNode")
uNode:addChild(makeNode("cc.Sprite", "userinfo_bg"))
uNode:addChild(makeNode("cc.Sprite", "headkuang"))
local uName = makeNode("ccui.Text", "userName", "测试玩家")
local uId = makeNode("ccui.Text", "userID", "ID 88")
local uHead = makeNode("ccui.ImageView", "headImg")
uNode:addChild(uName); uNode:addChild(uId); uNode:addChild(uHead)
local gNode = makeNode("cc.Node", "glodNode")
gNode:addChild(makeNode("cc.Sprite", "glod_bg"))
local gTxt = makeNode("ccui.Text", "glod", "10")
local gAdd = makeNode("ccui.Button", "btnAddGlod")
gNode:addChild(gTxt); gNode:addChild(gAdd)
local bMail = makeNode("ccui.Button", "btnMsg"); bMail.z = 5
local bMailRed = makeNode("ccui.ImageView", "btnMsgRed")
bMail:addChild(bMailRed)
local bNewsWrap = makeNode("ccui.ImageView", "gongGaoNode")
local bNewsPlane = makeNode("ccui.Layout", "braodPlane")
bNewsWrap:addChild(bNewsPlane)
hdrStage:addChild(uNode); hdrStage:addChild(gNode); hdrStage:addChild(bMail); hdrStage:addChild(bNewsWrap)
CONFIG_DESIGN_WIDTH = 1280
USER_INFO = {uid = 88, nick = "测试玩家", token = "tok-support-88", supportUnread = 2}
token = "tok-support-88"
HttpAddr = "https://game.example/hbiInterface"
package.loaded["hall.login.ChannelSettings"] = {base = function() return "https://game.example/hbiInterface" end}
local HallHeader = require("hall.HallHeader")
local hdrHall = {
    userName = uName, userID = uId, headImg = uHead, glod = gTxt,
    btnMsg = bMail, btnMsgRed = bMailRed, braodPlane = bNewsPlane,
    _getScaleParam2 = function() return 1 end,
}
HallHeader.apply(hdrHall)
local supHdrBtn = assert(hdrStage:getChildByName("btnHallSupport"), "HallHeader must create btnHallSupport")
assert(supHdrBtn.x < bMail.x and (bMail.x - bMail.size.width / 2) - (supHdrBtn.x + supHdrBtn.size.width / 2) >= 8, "support button should sit cleanly left of mail button")
assert(bNewsWrap.x + bNewsWrap.size.width / 2 < supHdrBtn.x - supHdrBtn.size.width / 2, "broadcast bar must not overlap support button")
assert(hdrHall.btnSupportRed and hdrHall.btnSupportRed.visible == true, "unread badge should reflect USER_INFO.supportUnread")

-- 校验大厅服务页包含「在线客服」和「提交工单」两个入口
local supTheme = require("hall.Theme")
local svcHost = makeNode("ccui.Layout", "stage")
require("hall.HallServices").services(svcHost, {
    theme = supTheme, gold = supTheme.brass, felt = supTheme.surface, rail = supTheme.ink,
    box = function(p, w, h, x, y, c)
        local n = makeNode("ccui.Layout"); n:setContentSize({width = w, height = h}); n:setPosition(x, y); n:setBackGroundColor(c); p:addChild(n); return n
    end,
    label = function(p, text, x, y, sz, c)
        local n = makeNode("ccui.Text", "", text); n:setPosition(x, y); n:setColor(c); p:addChild(n); return n
    end,
    button = function(p, title, w, h, x, y, fn)
        local n = makeNode("ccui.Button", "", title); n:setContentSize({width = w, height = h}); n:setPosition(x, y); n:addClickEventListener(fn); p:addChild(n); return n
    end,
})
local svcRoot = assert(svcHost:getChildByName("hallServices"))
assert(findText(svcRoot, "在线客服") and findText(svcRoot, "提交工单"), "HallServices must expose Online Customer Service and Submit Ticket cards")

-- 打开客服中心并走通：摘要 -> 在线聊天 -> FAQ 自助问答 -> 发送消息 -> 提交工单 -> 查看工单详情 -> 补充说明 -> 关闭清理轮询
local supportHost = makeNode("ccui.Layout", "stage")
local HallSupport = require("hall.HallSupport")
supportXhrs = {}
HallSupport.open(supportHost, nil, "chat")
local supModal = assert(supportHost:getChildByName("hallSupportCenter"), "HallSupport modal must open")
assert(#supportXhrs == 2, "opening chat tab should request summary and chat messages")
local sumReq, chatReq = supportXhrs[1], supportXhrs[2]
assert(sumReq.url:find("/support/summary?", 1, true))
assert(chatReq.url:find("/support/chat/messages?afterId=0", 1, true))

local function replyXhr(req, payload)
    req.readyState, req.status = 4, 200
    req.response = json.encode({returnCode = "0", data = payload})
    req.cb()
end

replyXhr(sumReq, {
    enabled = true, onlineChatEnabled = true, ticketEnabled = true,
    serviceTitle = "强运客服中心", serviceHours = "09:00 - 24:00",
    welcomeMessage = "您好，欢迎咨询强运客服！", offlineMessage = "暂忙",
    contactHint = "官方微信 qy_help", externalUrl = "",
    quickQuestions = {{question = "兑换码怎么核销？", answer = "在积分商城复制兑换码发给客服即可。"}},
    chatUnread = 1, ticketUnread = 1, openTickets = 1, totalUnread = 2,
})
replyXhr(chatReq, {
    config = {
        enabled = true, onlineChatEnabled = true, ticketEnabled = true,
        serviceTitle = "强运客服中心", serviceHours = "09:00 - 24:00",
        welcomeMessage = "您好，欢迎咨询强运客服！", offlineMessage = "暂忙",
        contactHint = "官方微信 qy_help", externalUrl = "",
        quickQuestions = {{question = "兑换码怎么核销？", answer = "在积分商城复制兑换码发给客服即可。"}},
    },
    session = {exists = true, id = 10, status = "open", assignee = "support", unreadForPlayer = 0},
    messages = {{id = 101, senderType = "staff", senderName = "support", content = "您好，请问有什么可以帮您？", createdAt = "2026-12-04 01:40:00"}},
    lastId = 101,
})
assert(findText(supModal, "您好，请问有什么可以帮您？"), "existing staff message must render in chat")
assert(findText(supModal, "Q: 兑换码怎么核销？"), "FAQ chip must render in side panel")

-- 查找聊天输入框并验证：先点 FAQ 自助问答，再发送真实消息时，新消息必须追加在最底部（Y 坐标更低），且滚动条贴底
local function collectKind(rootNode, targetKind, out)
    out = out or {}
    if rootNode.kind == targetKind then out[#out + 1] = rootNode end
    for _, c in ipairs(rootNode.children or {}) do collectKind(c, targetKind, out) end
    return out
end
local function findNamed(rootNode, targetName)
    if rootNode.name == targetName then return rootNode end
    for _, c in ipairs(rootNode.children or {}) do
        local hit = findNamed(c, targetName)
        if hit then return hit end
    end
end
local function findNodeWithText(rootNode, target)
    if rootNode.text == target then return rootNode end
    for _, c in ipairs(rootNode.children or {}) do
        local hit = findNodeWithText(c, target)
        if hit then return hit end
    end
end

-- 为聊天 ScrollView 补齐 innerContainer 跟踪，验证每次发消息都会滚动至最底部 (y == 0)
local chatScrolls = collectKind(supModal, "ccui.ScrollView")
local chatSv = chatScrolls[1]
assert(chatSv, "chat scrollView must exist")
local svInner = {x = 0, y = -999}
function svInner:setPositionY(y) self.y = y end
function chatSv:setInnerContainerSize(sz)
    self.innerSize = sz
    -- 模拟 Cocos2d-x ScrollView::setInnerContainerSize 默认重置到顶部 (sh - innerH)
    svInner.y = (self.size and self.size.height or 0) - (sz.height or 0)
end
function chatSv:setInnerContainerPosition(p) svInner.x, svInner.y = p.x, p.y end
function chatSv:getInnerContainer() return svInner end
function chatSv:jumpToBottom() self.jumpedBottom = (self.jumpedBottom or 0) + 1 end

-- 先点右侧 FAQ 快捷提问，生成 2 条自助问答气泡
local faqTextNode = assert(findNodeWithText(supModal, "Q: 兑换码怎么核销？"))
assert(faqTextNode.parent and faqTextNode.parent.touch, "FAQ card must be clickable")
faqTextNode.parent.touch(faqTextNode.parent, ccui.TouchEventType.ended)
assert(findText(supModal, "在积分商城复制兑换码发给客服即可。"), "FAQ answer must appear in chat")

-- 再发送玩家真实消息，验证其追加在 FAQ 下方（绝不会插到 FAQ 上面）
local chatEdits = collectKind(supModal, "ccui.EditBox")
assert(#chatEdits == 1, "chat tab should have 1 EditBox composer")
chatEdits[1]:setText("我的兑换码还没发放")
local sendBtn = assert(findNamed(supModal, "btnSendChat"))
sendBtn.click()
local sendReq = supportXhrs[#supportXhrs]
assert(sendReq.method == "POST" and sendReq.url:find("/support/chat/send?", 1, true))
local sendBody = json.decode(sendReq.body)
assert(sendBody.content == "我的兑换码还没发放" and type(sendBody.clientMsgId) == "string" and #sendBody.clientMsgId >= 8)
replyXhr(sendReq, {
    sessionId = 10, duplicate = false,
    message = {id = 102, senderType = "player", senderName = "测试玩家", content = "我的兑换码还没发放", createdAt = "2026-12-04 01:41:00"},
})
local staffBubble = assert(findNodeWithText(supModal, "您好，请问有什么可以帮您？")).parent
local faqQBubble = assert(findNodeWithText(supModal, "兑换码怎么核销？")).parent
local faqABubble = assert(findNodeWithText(supModal, "在积分商城复制兑换码发给客服即可。")).parent
local playerBubble = assert(findNodeWithText(supModal, "我的兑换码还没发放")).parent
assert(staffBubble.y > faqQBubble.y and faqQBubble.y > faqABubble.y and faqABubble.y > playerBubble.y,
    string.format("chat messages must stay strictly chronological top->bottom: staff=%.1f faqQ=%.1f faqA=%.1f player=%.1f",
        staffBubble.y, faqQBubble.y, faqABubble.y, playerBubble.y))
assert(svInner.y == 0 and (chatSv.jumpedBottom or 0) >= 2, "chat scrollView must snap innerContainer to bottom (y=0)")
assert(playerBubble.size.width < chatSv.size.width - 124, "short chat bubble should size compactly to text width")

-- 继续发送第二条消息，验证继续追加在更底部
chatEdits[1]:setText("你好")
sendBtn.click()
replyXhr(supportXhrs[#supportXhrs], {
    sessionId = 10, duplicate = false,
    message = {id = 103, senderType = "player", senderName = "测试玩家", content = "你好", createdAt = "2026-12-04 01:41:30"},
})
local firstSentBubble = assert(findNodeWithText(supModal, "我的兑换码还没发放")).parent
local secondSentBubble = assert(findNodeWithText(supModal, "你好")).parent
assert(firstSentBubble.y > secondSentBubble.y, "newest sent message must be appended below previous messages")
assert(svInner.y == 0, "chat scrollView must remain pinned at bottom after multiple messages")

-- 切换至「提交工单」并提交带类型、标题、房号与描述的新工单
assert(findNamed(supModal, "tab_submit")).click()
local cat4 = assert(findNamed(supModal, "cat_4")) -- 兑换核销
cat4.click()
local submitEdits = collectKind(supModal, "ccui.EditBox")
assert(#submitEdits == 4, "submit tab should have title, contact, roomCode, description inputs")
submitEdits[1]:setText("积分商城兑换核销")
submitEdits[2]:setText("wx_player88")
submitEdits[3]:setText("12345678")
submitEdits[4]:setText("兑换码 ABC12345 申请核销发放")
assert(findNamed(supModal, "btnSubmitTicket")).click()
local createReq = supportXhrs[#supportXhrs]
assert(createReq.method == "POST" and createReq.url:find("/support/tickets/create?", 1, true))
local createBody = json.decode(createReq.body)
assert(createBody.category == "兑换核销" and createBody.title == "积分商城兑换核销" and createBody.roomCode == "12345678" and createBody.contact == "wx_player88")
replyXhr(createReq, {
    id = 501, title = "积分商城兑换核销", category = "兑换核销", state = "open",
    roomCode = "12345678", roomKind = "friend", contact = "wx_player88",
    description = "兑换码 ABC12345 申请核销发放", playerUnread = 0, createdAt = "2026-12-04 01:42:00",
})
-- 提交成功后自动请求详情并进入工单详情页
local detailReq = supportXhrs[#supportXhrs]
assert(detailReq.url:find("/support/tickets/501?", 1, true))
replyXhr(detailReq, {
    ticket = {
        id = 501, title = "积分商城兑换核销", category = "兑换核销", state = "open",
        roomCode = "12345678", roomKind = "friend", contact = "wx_player88",
        description = "兑换码 ABC12345 申请核销发放", resolution = "", playerUnread = 0, createdAt = "2026-12-04 01:42:00",
    },
    events = {
        {id = 1, action = "玩家提交", operatorName = "测试玩家", detail = "【兑换核销】积分商城兑换核销", createdAt = "2026-12-04 01:42:00"},
        {id = 2, action = "客服回复", operatorName = "support", detail = "已核实兑换码，正在为您发放", createdAt = "2026-12-04 01:43:00"},
    },
})
assert(findText(supModal, "已核实兑换码，正在为您发放"), "staff public ticket reply must render in ticket detail")

-- 玩家在待处理工单内发送补充说明
local detailEdits = collectKind(supModal, "ccui.EditBox")
assert(#detailEdits == 1)
detailEdits[1]:setText("感谢客服，收到后我会确认")
assert(findNamed(supModal, "btnTicketFollowup")).click()
local followupReq = supportXhrs[#supportXhrs]
assert(followupReq.method == "POST" and followupReq.url:find("/support/tickets/501/reply?", 1, true))
assert(json.decode(followupReq.body).content == "感谢客服，收到后我会确认")

-- 关闭弹窗并确认轮询定时器已释放
assert(findNamed(supModal, "btnClose")).click()
assert(supportHost:getChildByName("hallSupportCenter") == nil, "HallSupport modal should close cleanly")
assert(next(scheduledTimers) == nil, "closing HallSupport must unschedule chat polling timer")
print("Customer service online chat, FAQ, ticket submission and ticket detail checks passed")
end)()

-- 22. 验证本轮新增玩家体验闭环：UTF-8 安全截断、大厅内修改密码并静默续签 Token、保险柜全部填入与 onUncertain 解锁、商城兑换单跳客服核销、玩法说明补全
;(function()
local supApi = require("hall.support.SupportApi")
local utfSample = "强运客服中心工单结算核销测试"
local cut = supApi.truncateUtf8(utfSample, 6)
assert(cut == "强运客服中心…", "truncateUtf8 must slice on exact UTF-8 codepoint boundaries: got " .. tostring(cut))
assert(supApi.truncateUtf8("短标题", 6) == "短标题")

-- 大厅账号安全中心「修改密码」-> 校验新旧密码 -> 换发恢复码 -> 静默续签 token
xhrQueue = {}
json = {encode = function(v) return v end, decode = function(v) return v end}
cc.XMLHttpRequest = {
    new = function()
        return {
            open = function(self, m, u) self.method, self.url = m, u end,
            setRequestHeader = noop,
            registerScriptHandler = function(self, cb) self.cb = cb end,
            unregisterScriptHandler = function(self) self.cb = nil end,
            send = function(self, body) self.body = body; xhrQueue[#xhrQueue + 1] = self end,
        }
    end,
}
USER_INFO = {uid = 88, token = "old-hall-token", nick = "player88", username = "player88", hasUsername = true, wechatBound = true}
token = "old-hall-token"
local pwdHost = makeNode("cc.Scene", "pwdHost")
local AccountSecurityView = require("hall.login.AccountSecurityView")
AccountSecurityView.openChangePassword(pwdHost, "player88")
local pwdSheet = assert(pwdHost:getChildByName("changePasswordSheet"))
local edits = {}
local function collectEdits(n)
    if n.kind == "ccui.EditBox" then edits[#edits + 1] = n end
    for _, c in ipairs(n.children or {}) do collectEdits(c) end
end
collectEdits(pwdSheet)
assert(#edits == 3, "changePasswordSheet must have old/new/confirm password EditBoxes")
edits[1]:setText("OldPass123")
edits[2]:setText("NewPass456")
edits[3]:setText("NewPass456")
local confirmBtn = assert(findText(pwdSheet, "确认修改密码")).parent
confirmBtn.touch(confirmBtn, ccui.TouchEventType.ended)
assert(#xhrQueue == 1 and xhrQueue[1].url:find("/playerUser/username/changePassword", 1, true))
local chgReq = table.remove(xhrQueue, 1)
chgReq.readyState, chgReq.status = 4, 200
chgReq.response = {returnCode = "0", data = {recoveryCode = "AABBCCDDEEFF00112233445566778899"}}
chgReq.cb()
-- 自动发起静默重登刷新大厅 token
assert(#xhrQueue == 1 and xhrQueue[1].url:find("/playerUser/username/login", 1, true))
local reloginReq = table.remove(xhrQueue, 1)
reloginReq.readyState, reloginReq.status = 4, 200
reloginReq.response = {returnCode = "0", data = {userId = 88, token = "fresh-hall-token", username = "player88", hasUsername = true}}
reloginReq.cb()
assert(token == "fresh-hall-token" and USER_INFO.token == "fresh-hall-token", "hall token must silently refresh after password change")
local pwdReceipt = assert(pwdHost:getChildByName("usernameReceiptSheet"))
assert(findText(pwdReceipt, "密码已更新，请保存新恢复码") and findText(pwdReceipt, "AABB-CCDD-EEFF-0011"))

-- 保险柜「全部」快捷填入与 WalletRequests onUncertain 解除 submitting 锁
local sbReqs = {}
package.loaded["hall.WalletRequests"] = nil
local WalletRequests = require("hall.WalletRequests")
PURE_JAVA_HALL = true
GameScene_filePath = "hall.gameScene"
SafeBoxSceneCsb_filePath = "safebox.csb"
package.loaded[GameScene_filePath] = {
    queryRoomCardCount = function()
        cct.createHttRq({
            url = HttpAddr .. "/wallet/summary",
            date = {},
            callBack = function(res)
                if type(res.netData) == "table" and type(res.netData.data) == "table" then
                    USER_INFO.gold = res.netData.data.gold
                    USER_INFO.repositoryMony = res.netData.data.repositoryMony
                end
            end,
        })
    end,
}
cct = {createHttRq = WalletRequests.wrap(function(r) sbReqs[#sbReqs + 1] = r end)}
Node.runAction = noop
Node.gotoFrameAndPlay = noop
local sbCsb = makeNode("cc.Layer", "SafeboxLayer")
sbCsb:addChild(makeNode("ccui.Layout", "Panel_1"))
local sbRootLy = makeNode("ccui.Layout", "root_ly")
local sbBg = makeNode("ccui.ImageView", "config_bg"); sbBg:setContentSize({width = 920, height = 560})
local sbGoldTt = makeNode("ccui.Text", "gold_tt", "0")
local sbSaveLy = makeNode("ccui.Layout", "save_ly"); sbSaveLy:addChild(makeNode("ccui.ImageView", "Image_3"))
local sbOutLy = makeNode("ccui.Layout", "out_ly"); sbOutLy:addChild(makeNode("ccui.ImageView", "Image_3"))
local sbInput = makeNode("ccui.Text", "gold_tf", ""); sbInput:setPosition(0, 120); sbInput:setContentSize({width = 280, height = 46})
sbRootLy:addChild(sbBg); sbRootLy:addChild(sbGoldTt); sbRootLy:addChild(sbSaveLy); sbRootLy:addChild(sbOutLy); sbRootLy:addChild(sbInput)
for i = 0, 9 do sbRootLy:addChild(makeNode("ccui.Button", "btn_" .. tostring(i))) end
sbRootLy:addChild(makeNode("ccui.Button", "btn_submit"))
sbRootLy:addChild(makeNode("ccui.Button", "btn_del"))
local sbSure = makeNode("ccui.Button", "sure_bt")
sbRootLy:addChild(sbSure)
sbRootLy:addChild(makeNode("ccui.Button", "cancel_bt"))
sbCsb:addChild(sbRootLy)
cc.CSLoader = {
    createNode = function() return sbCsb end,
    createTimeline = function() return makeNode("timeline") end,
}
SCENENOW = {scene = makeNode("cc.Scene", "sbStage")}
USER_INFO = {uid = 88, gold = 3600, repositoryMony = 9800}
local SafeboxScene = require("hall.scene.safebox.safeboxScene")
SafeboxScene:showScene()
assert(sbGoldTt.text == "9,800", "Safebox must format exact vault gold with comma grouping: got " .. tostring(sbGoldTt.text))
-- 切换至「取出」(state = 1) 后点「全部」，验证填入完整保险柜余额 9800
sbOutLy.touch(sbOutLy, TOUCH_EVENT_ENDED)
local btnAll = assert(findByName(sbCsb, "btnSafeboxAll"), "Safebox must render All quick-fill button")
btnAll.touch(btnAll, TOUCH_EVENT_ENDED)
assert(sbInput.text == "9800", "Take mode All button must fill exact vault balance 9800, got " .. tostring(sbInput.text))
sbSure.touch(sbSure, TOUCH_EVENT_ENDED)
local pickReq = sbReqs[#sbReqs]
assert(pickReq.url == HttpAddr .. "/gold/save2repository" and pickReq.date.type == 1 and SafeboxScene.submitting == true)
-- 模拟网络超时触发 WalletRequests 待确认弹窗，onUncertain 必须立即释放 SafeboxScene.submitting
pickReq.onFailure()
assert(SafeboxScene.submitting == false, "onUncertain must unlock SafeboxScene.submitting so player is not stuck")

-- 玩法说明补齐验证：百人龙虎(101)、百家乐(9103)、溆浦老牌(391) 均能渲染非简略完整规则
local renderedDocs = {}
package.loaded["hall.PopupReader"] = {
    tab = noop,
    render = function(_, sections) renderedDocs[#renderedDocs + 1] = sections[1] end,
}
package.loaded["hall.util.CocosUtil"] = {
    pairsByKeys = function(_, tbl)
        local keys = {}
        for k in pairs(tbl) do keys[#keys + 1] = k end
        table.sort(keys)
        local i = 0
        return function()
            i = i + 1
            if keys[i] then return keys[i], tbl[keys[i]] end
        end
    end,
}
NewViewBaseLayer = {ctor = noop}
local InstructionLayer = require("hall.playerInstruction.PlayerInstructionLayer")
local inst = setmetatable({
    gameListView = makeNode("ccui.ListView", "gameListView"),
    contentListView = makeNode("ccui.ListView", "contentListView"),
    btn_item = (function()
        local b = makeNode("ccui.Button", "btn_item")
        b:addChild(makeNode("ccui.Text", "anbtntext"))
        b.clone = function()
            local cp = makeNode("ccui.Button", "btn_item")
            cp:addChild(makeNode("ccui.Text", "anbtntext"))
            return cp
        end
        return b
    end)(),
    enableMask = noop, setClickMaskClose = noop,
}, InstructionLayer)
inst:loadAllGameLst()
for _, gid in ipairs({101, 9103, 391, 392}) do
    renderedDocs = {}
    inst:showInstructionByGameID(gid)
    assert(#renderedDocs == 1 and type(renderedDocs[1].body) == "string" and #renderedDocs[1].body > 120,
        "Instruction for game " .. tostring(gid) .. " must have complete non-stub rules")
end
print("UTF-8 truncation, hall password change + token refresh, Safebox All/onUncertain and full game instructions passed")
end)()

-- 23. 验证本轮联盟崩溃修复、第三方请求凭证隔离、房主提取/返利明细与推广ID复制闭环
;(function()
-- 23.1 Request.lua: 仅向大厅 HttpAddr 注入 XYToken/XYUid，绝不向第三方域名泄露玩家会话凭证
local sentHttp = {}
package.loaded[cc and cc.PACKAGE_NAME and (cc.PACKAGE_NAME .. ".scheduler") or "framework.scheduler"] = {}
cc.PACKAGE_NAME = "framework"
package.loaded["framework.scheduler"] = {}
package.loaded["hall.WalletRequests"] = {wrap = function(fn) return fn end}
NetworkLoadingView_filePath = "hall.NetworkLoadingView"
package.loaded[NetworkLoadingView_filePath] = {showLoading = noop, removeView = noop}
LoginScene_filePath = "hall.LoginScene"
package.loaded[LoginScene_filePath] = {show = noop}
HallServer_filePath = "hall.HallServer"
local syncedIpCount = 0
package.loaded[HallServer_filePath] = {CLIENT_COMMAND_USER_INFO = function() syncedIpCount = syncedIpCount + 1 end}
HttpAddr = "https://game.example/hbiInterface"
token = "secret-player-token"
USER_INFO = {uid = 10086, owerIncome = 500, goldCount = 1200}
cct = {
    httpReq = function(req) sentHttp[#sentHttp + 1] = req end,
}
local RequestCls = require("hall.network.Request")
RequestCls.new()
cct.createHttRq({url = HttpAddr .. "/wallet/summary", date = {foo = "bar"}})
assert(sentHttp[#sentHttp].data.XYToken == "secret-player-token" and sentHttp[#sentHttp].data.XYUid == 10086,
    "hall API requests must carry XYToken and XYUid")
cct.createHttRq({url = "https://api.map.baidu.com/reverse_geocoding/v3/", date = {ak = "demo"}})
assert(sentHttp[#sentHttp].data.XYToken == nil and sentHttp[#sentHttp].data.XYUid == nil,
    "third-party requests must NEVER leak XYToken or XYUid")
-- getIPCallback 面对畸形 HTML / 截断响应不崩溃，合法 JSON 正常提取 cip
getIPCallback(true, "<html>502 Bad Gateway</html>")
getIPCallback(true, "var returnCitySN = {broken-json};")
assert(USER_INFO.ip == nil)
json = {
    encode = function(v) return v end,
    decode = function(v)
        if type(v) == "string" and v:find('"cip"', 1, true) then return {cip = "203.0.113.88"} end
        if type(v) == "table" then return v end
        error("invalid json")
    end,
}
getIPCallback(true, 'var returnCitySN = {"cip": "203.0.113.88", "cname": "CHINA"};')
assert(USER_INFO.ip == "203.0.113.88" and syncedIpCount == 1)

-- 23.2 FamilyLimit.lua: 去除 /selectCluConfigCostPattern 尾部空格并对 nil 数值字段安全兜底
local limitReqs = {}
cct.createHttRq = function(r) limitReqs[#limitReqs + 1] = r end
package.loaded["hall.familyCircle.FamilyData"] = {
    GetGameLimitData = function() return 0 end,
    ChangeStrength = function(_, _, _, _, _, _, okCb) if okCb then okCb() end end,
}
CHECKBOX_STATE_EVENT_SELECTED = 0
local FamilyLimit = require("hall.familyCircle.FamilyLimit")
local fl = setmetatable({
    family_id = 77,
    btnSure = makeNode("ccui.Button", "btnSure"),
    strength_txt = makeNode("ccui.Text", "strength_txt"),
    pump_txt = makeNode("ccui.Text", "pump_txt"),
    win_txt = makeNode("ccui.Text", "win_txt"),
    bigwin_txt = makeNode("ccui.Text", "bigwin_txt"),
    fixed_txt = makeNode("ccui.Text", "fixed_txt"),
    checkBoxWin = makeNode("ccui.CheckBox", "checkBoxWin"),
    checkBoxBigWin = makeNode("ccui.CheckBox", "checkBoxBigWin"),
    checkBoxFixed = makeNode("ccui.CheckBox", "checkBoxFixed"),
}, FamilyLimit)
fl:getLimitInfo()
assert(limitReqs[#limitReqs].url == HttpAddr .. "/selectCluConfigCostPattern",
    "FamilyLimit URL must not contain trailing whitespace: got " .. tostring(limitReqs[#limitReqs].url))
limitReqs[#limitReqs].callBack({netData = {returnCode = 0, data = {cost_pattern = 1, updateCostCount = 0}}})
assert(fl.strength_txt.text == "0.0" or fl.strength_txt.text == "0", "nil strengthLimit should default safely to 0")
assert(fl.btnSure.visible == true)

-- 23.3 FamilyShangxia.lua: 空输入点击完成不崩溃、不隐藏弹窗
local lastTip = nil
viewMgr = {showTip = function(_, t) lastTip = t and t.text end}
local FamilyShangxia = require("hall.familyCircle.FamilyShangxia")
local sxRefreshed = 0
local sx = setmetatable({
    saveEnterNum = {},
    family_id = 77, userId = 200, flag = 1, ownerId = 10086,
    parents = {InitGame = function() sxRefreshed = sxRefreshed + 1 end},
    visible = true,
}, FamilyShangxia)
sx:onClickBtnFinish()
assert(lastTip == "请输入有效积分数值" and sx.visible == true and sxRefreshed == 0,
    "empty score input must show validation toast without crashing or hiding dialog")
sx.saveEnterNum = {"5", "0"}
sx:onClickBtnFinish()
assert(sxRefreshed == 1)

-- 23.4 Safe.lua: 管理员(roleType=1)面板可见，且 setData_2 重复刷新不累加重复记录
local safeHandles = {}
ReqMgr = {
    addHandle = function(_, k) safeHandles[k] = true end,
    delHandle = function(_, k) safeHandles[k] = nil end,
    request = noop,
}
GameUtils = {setNodeNameBindObj = function(node)
    for _, c in ipairs(node.children or {}) do node[c.name] = c end
end}
local Safe = require("hall.familyCircle.Safe")
local function makeSafeRowProto()
    local proto = makeNode("ccui.Layout", "item")
    proto.clone = function()
        local cp = makeNode("ccui.Layout", "item")
        cp:addChild(makeNode("ccui.Text", "id"))
        cp:addChild(makeNode("ccui.Text", "time"))
        cp:addChild(makeNode("ccui.Text", "score"))
        cp:addChild(makeNode("ccui.Text", "Text_19_1"))
        return cp
    end
    return proto
end
local safeMgr = setmetatable({
    roleType = 1, family_id = 77, pageCount = 1, _pageIdx = 1,
    txt_1 = makeNode("ccui.Text"), txt_2 = makeNode("ccui.Text"), txt_3 = makeNode("ccui.Text"),
    txt_4 = makeNode("ccui.Text"), txt_5 = makeNode("ccui.Text"), txt_6 = makeNode("ccui.Text"),
    txt_7 = makeNode("ccui.Text"), txt_8 = makeNode("ccui.Text"), txt_9 = makeNode("ccui.Text"),
    txt_10 = makeNode("ccui.Text"), txt_11 = makeNode("ccui.Text"), txt_12 = makeNode("ccui.Text"),
    txt_13 = makeNode("ccui.Text"), txt_14 = makeNode("ccui.Text"), txt_15 = makeNode("ccui.Text"),
    txt_page = makeNode("ccui.Text"),
    PageView = {removeAllPages = noop, setCurrentPageIndex = noop, getCurrentPageIndex = function() return 0 end},
    ListView_1 = makeNode("ccui.ListView", "ListView_1"),
    ListView_2 = makeNode("ccui.ListView", "ListView_2"),
    item = makeSafeRowProto(),
    vpnl_1 = makeNode("ccui.Layout", "vpnl_1"),
    vpnl_2 = makeNode("ccui.Layout", "vpnl_2"),
    vpnl_3 = makeNode("ccui.Layout", "vpnl_3"),
    parent = {updateUserScore = noop},
}, Safe)
safeMgr:initUi()
assert(safeMgr.vpnl_3.visible == true and not safeMgr.vpnl_1.visible and not safeMgr.vpnl_2.visible,
    "club manager (roleType=1) must see personal safe panel vpnl_3")
local historyPayload = {
    netData = {
        returnCode = 0,
        data = {
            repositoryPoint = 2500,
            list = {{playerId = 10086, point = 500, type = 1, createTime = 1700000000000}},
        },
    },
}
safeMgr:handleRepositoryHandleHistory(historyPayload)
safeMgr:handleRepositoryHandleHistory(historyPayload)
assert(#safeMgr.ListView_2.children == 1 and tostring(safeMgr.txt_13.text) == "25" or tostring(safeMgr.txt_13.text) == "25.0",
    "Safe:setData_2 must clear ListView_2 before repopulating rows")

-- 23.5 IntegralManagement.lua: 无头像账号不被隐藏、合伙人/管理员显示上下分按钮且按当前操作人 UID 签名
local imReqs = {}
ReqMgr.request = function(_, path, data) imReqs[#imReqs + 1] = {path = path, data = data} end
package.loaded["hall.GameCommon"] = {
    formatNick = function(_, s) return tostring(s or "") end,
    getUserHead = noop,
    playEffectSound = noop,
}
package.loaded["hall.util.CocosUtil"].Bind = function(_, fn, selfObj, arg1)
    return function() return fn(selfObj, arg1) end
end
crypto = {md5 = function(s) return "md5:" .. s end}
USER_INFO = {uid = 20002} -- 当前登录的是管理员/合伙人，而非盟主 10001
local IntegralManagement = require("hall.familyCircle.IntegralManagement")
local imProto = makeNode("ccui.Layout", "item")
imProto.clone = function()
    local row = makeNode("ccui.Layout", "item")
    for _, nm in ipairs({"Id", "txt_name", "sign", "total_score", "game_numbers", "btn_increasean", "btn_reduce", "headImg"}) do
        row:addChild(makeNode("ccui.Text", nm))
    end
    return row
end
local im = setmetatable({
    family_id = 88, owerId = 10001, ishehuoren = true, roleType = 2, isManager = false,
    curPage = 1, page_num = 6, tatolPage = 1,
    r_text = makeNode("ccui.Text", "r_text"),
    ttf_gamenumber = makeNode("ccui.Text", "ttf_gamenumber"),
    ListView = makeNode("ccui.ListView", "ListView"),
    item = imProto,
    parent = {updateUserScore = noop, RequestCludScore = noop},
}, IntegralManagement)
im:RefushMemberList({
    param = {page = 1},
    netData = {
        returnCode = 0,
        data = {
            count = 1,
            myRoleType = 2,
            -- photoUrl 和 changciCount 均为 nil（用户名注册玩家典型数据）
            list = {{userId = 30003, nickName = "纯账号玩家", pointCount = 1200, repositoryPoint = 300}},
        },
    },
})
assert(#im.ListView.children == 1, "username-registered member with nil photoUrl/changciCount must NOT be hidden")
local renderedRow = im.ListView.children[1]
assert(renderedRow:getChildByName("btn_increasean").visible == true, "partner/manager must see +/- score buttons")
im:addNumberCallback({number = 15, type = 1, userId = 30003})
local coinCall = assert(imReqs[#imReqs])
assert(coinCall.path == "/cluCoinsHandle" and coinCall.data.ownerId == 20002,
    "cluCoinsHandle must use current operator USER_INFO.uid (XYUid) for ownerId & signature")
assert(coinCall.data.sign == "md5:addCoins88_20002&30003type11500",
    "unexpected cluCoinsHandle signature: " .. tostring(coinCall.data.sign))

-- 23.6 FamilyPartner & FamilyParnterProfit: 实例级 ReqMgr 句柄互不覆盖、昨日大赢家不被个人局数覆盖
os.now = function() return 1700000000 end
local activeHandles = {}
ReqMgr.addHandle = function(_, key, tbl) activeHandles[key] = tbl end
ReqMgr.delHandle = function(_, key) activeHandles[key] = nil end
local FamilyPartner = require("hall.familyCircle.FamilyPartner")
local p1 = setmetatable({
    r_page = makeNode("ccui.Button"), l_page = makeNode("ccui.Button"),
    search = makeNode("ccui.Button"), btnSure = makeNode("ccui.Button"),
    btns = {btn_hhr = makeNode("ccui.Button"), btn_xswj = makeNode("ccui.Button"), btn_rzxq = makeNode("ccui.Button"), hide = noop},
    root = makeNode("ccui.Layout"),
}, FamilyPartner)
local p2 = setmetatable({
    r_page = makeNode("ccui.Button"), l_page = makeNode("ccui.Button"),
    search = makeNode("ccui.Button"), btnSure = makeNode("ccui.Button"),
    btns = {btn_hhr = makeNode("ccui.Button"), btn_xswj = makeNode("ccui.Button"), btn_rzxq = makeNode("ccui.Button"), hide = noop},
    root = makeNode("ccui.Layout"),
}, FamilyPartner)
p1:initEvent(); p2:initEvent()
assert(p1._reqKey ~= p2._reqKey and activeHandles[p1._reqKey] and activeHandles[p2._reqKey],
    "nested FamilyPartner layers must register distinct ReqMgr keys")
p2:onExit()
assert(activeHandles[p1._reqKey] ~= nil, "closing child FamilyPartner must NOT delete parent FamilyPartner ReqMgr handle")

local FamilyParnterProfit = require("hall.familyCircle.FamilyParnterProfit")
activeHandles["FamilyMember"] = {keep = true}
local fpp = setmetatable({}, FamilyParnterProfit)
fpp:initEvent()
assert(fpp._reqKey and activeHandles[fpp._reqKey], "FamilyParnterProfit must actively register its ReqMgr handle")
fpp:onExit()
assert(activeHandles["FamilyMember"] ~= nil, "closing FamilyParnterProfit must NOT delete FamilyMember handle")

-- 23.7 getmoneyScene 提取与返利明细子视图切换 (/gold/getPickUpGoldList)
local gmReqs = {}
cct.createHttRq = function(r) gmReqs[#gmReqs + 1] = r end
GetMoneySceneCsb_filePath = "getmoney.csb"
DateCellScene_filePath = "datecell.csb"
DateCellBlank_filePath = "blank.png"
BillCellScene_filePath = "billcell.csb"
NumberUtil_filePath = "hall.NumberUtil"
package.loaded[NumberUtil_filePath] = {toWan = function(_, n) return tostring(n) end}
local function buildGetMoneyNode(csbPath)
    if csbPath == DateCellScene_filePath then
        local dc = makeNode("cc.Node", "DateCell")
        local r = makeNode("ccui.Layout", "root_ly"); r:addChild(makeNode("ccui.Text", "name_tt"))
        dc:addChild(r)
        return dc
    elseif csbPath == BillCellScene_filePath then
        local bc = makeNode("cc.Node", "BillCell")
        local r = makeNode("ccui.Layout", "root_ly")
        r:addChild(makeNode("ccui.Text", "time_tt"))
        r:addChild(makeNode("ccui.Text", "gold_tt"))
        bc:addChild(r)
        return bc
    end
    local root = makeNode("cc.Layer", "getmoneyScene")
    root:addChild(makeNode("ccui.Layout", "Panel_1"))
    local rl = makeNode("ccui.Layout", "root_ly")
    local bg = makeNode("ccui.ImageView", "Image_1"); bg:setContentSize({width = 960, height = 580})
    rl:addChild(bg)
    rl:addChild(makeNode("ccui.Button", "getmoney_bt"))
    rl:addChild(makeNode("ccui.Button", "bill_bt"))
    local gmLy = makeNode("ccui.Layout", "getmoney_ly")
    for _, nm in ipairs({"gold_tt_0", "gold_tt", "gold_tf", "btn_submit", "btn_del", "all_bt"}) do
        gmLy:addChild(makeNode("ccui.Button", nm))
    end
    for i = 0, 9 do gmLy:addChild(makeNode("ccui.Button", "btn_" .. i)) end
    rl:addChild(gmLy)
    local bLy = makeNode("ccui.Layout", "bill_ly")
    local yBt = makeNode("ccui.Button", "year_bt")
    yBt:addChild(makeNode("ccui.Text", "year_tt"))
    local yLy = makeNode("ccui.Layout", "year_ly"); local ySv = makeNode("ccui.ScrollView", "year_sv"); ySv:addChild(makeNode("ccui.Layout", "content_ly")); yLy:addChild(ySv); yBt:addChild(yLy)
    local mBt = makeNode("ccui.Button", "month_bt")
    mBt:addChild(makeNode("ccui.Text", "month_tt"))
    local mLy = makeNode("ccui.Layout", "month_ly"); local mSv = makeNode("ccui.ScrollView", "month_sv"); mSv:addChild(makeNode("ccui.Layout", "content_ly")); mLy:addChild(mSv); mBt:addChild(mLy)
    bLy:addChild(yBt); bLy:addChild(mBt)
    bLy:addChild(makeNode("ccui.Button", "search_bt"))
    local bSv = makeNode("ccui.ScrollView", "bill_sv"); bSv:addChild(makeNode("ccui.Layout", "content_ly"))
    bLy:addChild(bSv)
    bLy:addChild(makeNode("ccui.Text", "totalincome_tt"))
    rl:addChild(bLy)
    local sure = makeNode("ccui.Button", "sure_bt"); sure:addChild(makeNode("ccui.Text", "name_tt"))
    rl:addChild(sure); rl:addChild(makeNode("ccui.Button", "cancel_bt"))
    root:addChild(rl)
    return root
end
cc.CSLoader = {
    createNode = function(_, p) return buildGetMoneyNode(p) end,
    createTimeline = function() return makeNode("timeline") end,
}
SCENENOW = {scene = makeNode("cc.Scene", "gmStage")}
USER_INFO = {uid = 10086, goldCount = 800, owerIncome = 260}
local getmoneyScene = require("hall.scene.getmoney.getmoneyScene")
getmoneyScene:showScene()
local gmNode = assert(SCENENOW.scene:getChildByName("getmoneyScene"))
local btnDetail = assert(findByName(gmNode, "btnBillDetail"), "getmoneyScene must render detail toggle button")
btnDetail.click()
local detailCall = assert(gmReqs[#gmReqs])
assert(detailCall.url == HttpAddr .. "/gold/getPickUpGoldList")
detailCall.callBack({
    netData = {
        returnCode = "0",
        data = {
            withdrawals = {{id = 1, gold_count = 120, create_time = "2026-12-25 18:00:00"}},
            rebates = {{request_id = "r1", uid = 30009, rebate_activity = 9901, rebate_gold = 45, rebate_time = "2026-12-25 19:30:00"}},
        },
    },
})
assert(findText(gmNode, "提取 1 笔 / 返利 1 笔"), "detail view must summarize withdrawal and rebate counts")
assert(findText(gmNode, "+45") and findText(gmNode, "提取 120"), "detail view must render both rebate credits and withdrawals")
print("Third-party credential isolation, club crash fixes and rebate detail view checks passed")

-- 24. 验证回放慢放倍率、积分空值防护、赠送防自转与浮点取整、百人桌真实庄家昵称及跨局过期未确认单自动清理
local playedSpeeds = {}
package.loaded["hall.record.RecordOptLayer"] = nil
local RecordOptLayer = require("hall.record.RecordOptLayer")
local optLayer = setmetatable({
    _curSpeed = 3,
    speedDes = makeNode("ccui.Text", "speedDes"),
    btnPlayer = makeNode("ccui.Button", "btnPlayer"),
    btnStop = makeNode("ccui.Button", "btnStop"),
    RecordBaseLayer = {
        playUserOptVideo = function(_, sp) playedSpeeds[#playedSpeeds + 1] = sp end,
        stopUserOpt = noop,
    },
}, {__index = RecordOptLayer})
optLayer:onClickBtnSlow()
optLayer:onClickBtnSlow()
assert(math.abs(playedSpeeds[1] - 0.5) < 1e-6 and math.abs(playedSpeeds[2] - (1 / 3)) < 1e-6,
    "RecordOptLayer slow playback must pass numeric 1/2 and 1/3 instead of nil")

-- SelfScoreRecord 空 coins 不崩溃
package.loaded["hall.familyCircle.SelfScoreRecord"] = nil
local SelfScoreRecord = require("hall.familyCircle.SelfScoreRecord")
local mockRecordNode = {
    desc = makeNode("ccui.Text", "desc"),
    time = makeNode("ccui.Text", "time"),
    txt_handType = makeNode("ccui.Text", "txt_handType"),
    score = makeNode("ccui.Text", "score"),
}
USER_INFO = {uid = 10086}
package.loaded["hall.GameCommon"] = {formatNick = function(_, s) return tostring(s or "") end}
SelfScoreRecord.initCellInfo({}, mockRecordNode, {coins = nil, ownerId = 10086, playerId = 20002, createTime = 1700000000000, type = 1, useType = 1}, 1)
assert(mockRecordNode.score.text == "-0" or mockRecordNode.score.text == "-0.0",
    "SelfScoreRecord nil coins must safely format as 0 without string division crash: " .. tostring(mockRecordNode.score.text))

-- GiveScoreView 禁止给自己转分并对 19.99 精确四舍五入为 1999 分
local giveTips, giveSent = {}, nil
viewMgr = {showTip = function(_, t) giveTips[#giveTips + 1] = t and t.text or "" end}
ReqMgr = {
    addHandle = noop,
    delHandle = noop,
    request = function(_, path, body) giveSent = {path = path, body = body} end,
}
package.loaded["hall.familyCircle.GiveScoreView"] = nil
local GiveScoreView = require("hall.familyCircle.GiveScoreView")
local fakeGive = {
    family_id = 77,
    txtID = {getString = function() return "10086" end},
    txtScore = {getString = function() return "10" end},
}
GiveScoreView.onCLickSure(fakeGive)
assert(giveSent == nil and giveTips[#giveTips] == "不可以给自己赠送积分", "GiveScoreView must block self-transfer")
fakeGive.txtID = {getString = function() return "20088" end}
fakeGive.txtScore = {getString = function() return "19.99" end}
GiveScoreView.onCLickSure(fakeGive)
assert(giveSent and giveSent.body.coins == 1999 and giveSent.body.playerId == 20088, "GiveScoreView must round 19.99*100 to exact integer 1999")

-- HundredTable 显示真实庄家昵称并自动清理跨局过期缓存注单（保留同局断线恢复单）
local htReqs = {}
cct.createHttRq = function(r) htReqs[#htReqs + 1] = r end
prefsData["hundredOrder.10086." .. (101 * 65536 + 1)] = {round = "stale-round-1", area = 1, chips = 100, requestId = "req-stale"}
json.decode = function(v) return v end
package.loaded["hall.HundredTable"] = nil
local HundredTable = require("hall.HundredTable")
local htParent = makeNode("cc.Layer", "htHost")
local htUi = {
    rail = {r = 20, g = 20, b = 20},
    gold = {r = 240, g = 200, b = 120},
    stageHeader = noop,
    box = function(p, w, h, x, y) local n = makeNode("ccui.Layout", "box"); n.registerScriptHandler = noop; n:setContentSize({width = w, height = h}); n:setPosition(x, y); p:addChild(n); return n end,
    label = function(p, t, x, y) local n = makeNode("ccui.Text", "lbl"); n:setString(tostring(t or "")); n:setPosition(x, y); p:addChild(n); return n end,
    button = function(p, t, w, h, x, y, fn) local b = makeNode("ccui.Button", t); b:setTitleText(t); b:setPosition(x, y); b:addClickEventListener(fn); p:addChild(b); return b end,
    faces = function() return "♠K ♦8" end,
}
HundredTable.open(htParent, 101, 1, htUi)
local stateReq = assert(htReqs[#htReqs])
stateReq.callBack({
    netData = {
        returnCode = "0",
        data = {
            phase = "OPEN",
            round = "active-round-2",
            chips = 50000,
            minimum = 10000,
            bankers = {{uid = 30012, nickName = "雀神阿杰"}},
            queue = {30015},
            totals = {0, 0, 0},
            own = {0, 0, 0},
        },
    },
})
local htRoot = assert(htParent:getChildByName("hundredTable"))
assert(findText(htRoot, "雀神阿杰"), "HundredTable must render active banker nickName when provided")
assert(not findText(htRoot, "确认上笔订单"), "HundredTable must clear stale cached order from older round")
print("Replay slow-motion, nil-coin guard, self-transfer guard and hundred-table banker nickName checks passed")
end)()

-- 25. 验证 C++ XMLHttpRequest 中间态 (readyState 1/2/3 + status 0) 保护、g_hallMainLayer 未挂载期摘要接收、WalletRequests 5xx 保留幂等单、ChipPurchase 购兑记录与 bqMarketScene 整数分类兼容
;(function()
local stepXhrs = {}
cc.XMLHttpRequest = {
    new = function()
        return {
            open = function(self, m, u) self.method, self.url = m, u end,
            setRequestHeader = noop,
            registerScriptHandler = function(self, cb) self.cb = cb end,
            unregisterScriptHandler = function(self) self.cb = nil end,
            send = function(self, body) self.body = body; stepXhrs[#stepXhrs + 1] = self end,
        }
    end,
}
json.encode = function(v) return v end
json.decode = function(v) return v end
HttpAddr = "https://game.example/hbiInterface"
USER_INFO = {uid = 10086, token = "tok-25", gold = 8000, chips = 1500}
token = "tok-25"

-- 25.1 SupportApi: readyState 1/2/3 且 status == 0 时绝不提前注销回调，且 g_hallMainLayer 未挂载父节点时仍正常接收摘要
local unmountedHall = makeNode("cc.Layer", "HallMainLayer")
g_hallMainLayer = unmountedHall
local supApi = require("hall.support.SupportApi")
local gotSummary = nil
supApi.sendRequest(unmountedHall, "GET", "/support/summary", nil, function(data)
    gotSummary = data
end)
local x1 = assert(stepXhrs[#stepXhrs])
for _, rs in ipairs({1, 2, 3}) do
    x1.readyState, x1.status = rs, 0
    assert(x1.cb, "XHR handler must remain registered before readyState 4")
    x1.cb()
end
assert(x1.cb ~= nil and gotSummary == nil, "intermediate readyStates must not fire callback or unregister")
x1.readyState, x1.status = 4, 200
x1.response = {returnCode = "0", data = {totalUnread = 5}}
x1.cb()
assert(gotSummary and gotSummary.totalUnread == 5 and x1.cb == nil, "readyState 4 must deliver data to unmounted g_hallMainLayer and unregister")

-- 25.2 WalletRequests: HTTP 200 但业务 returnCode == "503" 时触发 uncertain 并保留本地持久化 requestId
package.loaded["hall.WalletRequests"] = nil
local WalletRequests = require("hall.WalletRequests")
PURE_JAVA_HALL = true
local wSent = {}
local uncertainCount = 0
local wrappedSend = WalletRequests.wrap(function(r) wSent[#wSent + 1] = r end)
local giftReq = {
    url = HttpAddr .. "/fortune/giftRoomCard",
    date = {toUserId = 20099, roomCard = 3},
    onUncertain = function() uncertainCount = uncertainCount + 1 end,
    onFailure = noop,
}
wrappedSend(giftReq)
local firstId = assert(wSent[#wSent].date.requestId)
wSent[#wSent].callBack({netData = {returnCode = "503", error = "服务繁忙"}})
assert(uncertainCount == 1, "5xx returnCode must invoke uncertain handler")
wrappedSend(giftReq)
assert(wSent[#wSent].date.requestId == firstId, "retry after 503 must reuse identical persisted requestId")
wSent[#wSent].callBack({netData = {returnCode = "0", data = {}}})
wrappedSend(giftReq)
assert(wSent[#wSent].date.requestId ~= firstId, "completed 0 returnCode must clear persisted requestId for subsequent distinct transfers")

-- 25.3 ChipPurchase: 点击「购兑记录」按需请求 /wallet/chipRecords 并展示购买与兑回流水
local cpReqs = {}
cct = {createHttRq = function(r) cpReqs[#cpReqs + 1] = r end}
package.loaded["hall.ChipPurchase"] = nil
local ChipPurchase = require("hall.ChipPurchase")
local cpHost = makeNode("cc.Layer", "cpHost")
local cpUi = {
    rail = {r = 20, g = 20, b = 20},
    felt = {r = 30, g = 50, b = 45},
    gold = {r = 220, g = 185, b = 120},
    theme = require("hall.Theme"),
    stageHeader = noop,
    box = function(p, w, h, x, y) local n = makeNode("ccui.Layout", "box"); n.registerScriptHandler = noop; n:setContentSize({width = w, height = h}); n:setPosition(x, y); p:addChild(n); return n end,
    label = function(p, t, x, y) local n = makeNode("ccui.Text", "lbl"); n:setString(tostring(t or "")); n:setPosition(x, y); p:addChild(n); return n end,
    button = function(p, t, w, h, x, y, fn) local b = makeNode("ccui.Button", t); b:setTitleText(t); b:setPosition(x, y); b:addClickEventListener(fn); p:addChild(b); return b end,
}
ChipPurchase.open(cpHost, cpUi)
assert(#cpReqs == 0, "ChipPurchase.open must not auto-fire HTTP requests on initial open")
local cpRoot = assert(cpHost:getChildByName("chipPurchase"))
local recBtn = assert(findByName(cpRoot, "购兑记录"))
recBtn.click()
assert(#cpReqs == 1 and cpReqs[1].url == HttpAddr .. "/wallet/chipRecords")
cpReqs[1].callBack({
    netData = {
        returnCode = "0",
        data = {
            purchases = {{wanted = 1000, fee_gold = 200, accepted = 1, rebate_time = "2026-12-25 20:10:00"}},
            redemptions = {{redeemed_chips = 600, gold_credited = 600, accepted = 1, created_at = "2026-12-25 21:05:00"}},
        },
    },
})
assert(findText(cpRoot, "12-25 20:10  +1000筹码  费200金")
    and findText(cpRoot, "12-25 21:05  兑600筹码 → +600金"),
    "ChipPurchase records view must render purchase and redemption entries")

-- 25.4 bqMarketScene: openShop 不因 removeAllChildren 返回 nil 崩溃，且兼容整数 categoryType (0=房卡, 1=钻石) 与精确价格格式化
local mktReqs = {}
cct.createHttRq = function(r) mktReqs[#mktReqs + 1] = r end
NumberUtil_filePath = "hall.NumberUtil"
package.loaded[NumberUtil_filePath] = {toWan = function(_, n) return tostring(n) end}
local function makeMarketCsb(path)
    if path:find("buycardLayer_new", 1, true) then
        local layer = makeNode("cc.Node", "buycardLayer")
        local content = makeNode("ccui.Layout", "content_ly")
        content.removeFromParent = function(self) self.parent = nil; return self end
        content.addTo = function(self, p) p:addChild(self); return self end
        content:addChild(makeNode("ccui.Text", "goodName_tt"))
        content:addChild(makeNode("ccui.ImageView", "bg_iv"))
        local disc = makeNode("ccui.Layout", "discount_ly"); disc:addChild(makeNode("ccui.Text", "discount_tt"))
        content:addChild(disc)
        local buyLy = makeNode("ccui.Layout", "buy_ly"); buyLy:addChild(makeNode("ccui.Text", "goodPrice_tt"))
        content:addChild(buyLy)
        layer:addChild(content)
        return layer
    end
    local root = makeNode("cc.Node", "bqMarket")
    root.addTo = function(self, p) p:addChild(self); return self end
    local menu = makeNode("ccui.Layout", "menu_lv")
    menu:addChild(makeNode("ccui.Button", "buy_gold_bt"))
    menu:addChild(makeNode("ccui.Button", "buy_card_bt"))
    root:addChild(menu)
    local cars = makeNode("ccui.ListView", "my_cars_plane")
    cars.removeAllChildren = function(self) self.children = {}; return nil end
    cars.pushBackCustomItem = function(self, item) self:addChild(item) end
    root:addChild(cars)
    local gp = makeNode("ccui.Layout", "goods_list_plane")
    gp.clone = function() return makeNode("ccui.Layout", "goods_row") end
    root:addChild(gp)
    root:addChild(makeNode("ccui.Button", "close_bt"))
    return root
end
cc.CSLoader = {createNode = function(_, p) return makeMarketCsb(p) end}
SCENENOW = {scene = makeNode("cc.Scene", "mktStage")}
shieldRecharging, onlyHasRoomCardMode, onlyHasGoldMode = false, false, false
package.loaded["hall.scene.market.bqMarketScene"] = nil
local bqMarket = require("hall.scene.market.bqMarketScene")
bqMarket:openShop(1)
assert(bqMarket.my_cars_plane ~= nil, "bqMarket.my_cars_plane must hold node reference, not nil return of removeAllChildren")
assert(#mktReqs == 1 and mktReqs[1].url == HttpAddr .. "/goods/queryGoodsList")
mktReqs[1].callBack({
    netData = {
        returnCode = "0",
        data = {
            list = {
                {goodsId = 101, categoryType = 0, name = "24", amount = 24, price = 1990},
                {goodsId = 102, categoryType = 1, name = "5000", amount = 5000, price = 5000},
            },
        },
    },
})
assert(findText(SCENENOW.scene, "24张") and findText(SCENENOW.scene, "19.9元"),
    "bqMarketScene must render integer categoryType=0 room card goods and clean 19.9元 price")
print("XHR intermediate readyState guard, WalletRequests 5xx retention, ChipPurchase records and bqMarketScene checks passed")
end)()

-- 26. 验证大联盟 table_info 双形态解析、分成比例「不限」与默认切换防护、提取收益 32 位上限与网络不确定态解锁
;(function()
-- 26.1 FamilyMainLayer:getGameNum 同时兼容已解码 table 与原始 JSON 字符串 table_info
json.decode = function(v)
    if type(v) == "string" then
        local seats = v:match('"maxSeatCount"%s*:%s*(%d+)')
        if seats then return {maxSeatCount = tonumber(seats)} end
    end
    return v
end
package.loaded["hall.familyCircle.FamilyMainLayer"] = nil
local FamilyMainLayer = require("hall.familyCircle.FamilyMainLayer")
local seatsFromTable = FamilyMainLayer:getGameNum({
    flag = 2,
    config = {level = 302, table_info = {maxSeatCount = 6}},
})
local seatsFromJson = FamilyMainLayer:getGameNum({
    flag = 2,
    config = {level = 302, table_info = '{"maxSeatCount":8}'},
})
assert(seatsFromTable == 6 and seatsFromJson == 8,
    "FamilyMainLayer:getGameNum must handle both table and JSON string table_info")

-- 26.2 PointSetView:onClickDefault 正确切换默认/非默认，且 myFixedMaxProfit == 2147483647 显示「剩余可分  不限」
PURE_JAVA_HALL = true
GameUtils = GameUtils or {}
GameUtils.setNodeNameBindObj = function(root)
    local function bind(n)
        for _, ch in ipairs(n.children or {}) do
            if ch.name and ch.name ~= "" then root[ch.name] = ch end
            bind(ch)
        end
    end
    bind(root)
end
ccs = ccs or {}
ccs.newEditBox = function()
    local eb = makeNode("ccui.EditBox", "eb")
    eb.setText = function(self, s) self.text = tostring(s or "") end
    eb.getText = function(self) return self.text or "" end
    eb.setLocalZOrder = noop
    eb.registerScriptEditBoxHandler = noop
    return eb
end
package.loaded["hall.familyCircle.PointSetView"] = nil
local PointSetView = require("hall.familyCircle.PointSetView")
local function makePointItem()
    local item = makeNode("ccui.Layout", "item")
    item.clone = makePointItem
    item.show = noop
    local tName = makeNode("ccui.Text", "txt_name"); item:addChild(tName)
    local tPoint = makeNode("ccui.Text", "txt_point"); tPoint.setSwallowTouches = noop; tPoint.getTextColor = function() return {r = 255, g = 255, b = 255} end; item:addChild(tPoint)
    local tRem = makeNode("ccui.Text", "txt_remain_point"); item:addChild(tRem)
    local btnDef = makeNode("ccui.Button", "btn_default")
    local tDef = makeNode("ccui.Text", "txt_default")
    btnDef.txt_default = tDef
    btnDef:addChild(tDef)
    btnDef.onClick = function(self, fn) self._onClick = fn end
    item:addChild(btnDef)
    return item
end
local psvList = makeNode("ccui.ListView", "ListView_1")
psvList.removeAllItems = function(self) self.children = {} end
psvList.pushBackCustomItem = function(self, it) self:addChild(it) end
local fakePsv = setmetatable({
    ListView_1 = psvList,
    item = makePointItem(),
    data = {
        [88] = {configId = 88, myFixedProfit = 150, myFixedMaxProfit = 2147483647, isDefault = 1},
    },
}, {__index = PointSetView})
fakePsv:labelLayout({[88] = {name = "经典六人牛牛"}})
assert(#psvList.children == 1, "PointSetView:labelLayout must render matched config row")
local renderedRow = psvList.children[1]
assert(renderedRow.txt_remain_point.text == "剩余可分  不限",
    "PointSetView must display '剩余可分  不限' for owner 2147483647 cap, got: " .. tostring(renderedRow.txt_remain_point.text))
assert(renderedRow.btn_default.txt_default.text == "默认")
fakePsv:onClickDefault({target = renderedRow.btn_default})
assert(fakePsv.data[88].isDefault == 0 and renderedRow.btn_default.txt_default.text == "非默认",
    "PointSetView:onClickDefault must toggle isDefault 1 -> 0")
fakePsv:onClickDefault({target = renderedRow.btn_default})
assert(fakePsv.data[88].isDefault == 1 and renderedRow.btn_default.txt_default.text == "默认",
    "PointSetView:onClickDefault must toggle isDefault 0 -> 1")

-- 26.3 getmoneyScene:pickUpGold 拦截 >2147483647 溢出输入，且在 WalletRequests 不确定态下解锁 submitting 并弹出待确认框
local pickupTips = {}
CommonTips_filePath = "hall.CommonTips_26"
package.loaded[CommonTips_filePath] = {
    showTips = function(_, opts) pickupTips[#pickupTips + 1] = opts end,
}
package.loaded["hall.WalletRequests"] = nil
local WalletRequests = require("hall.WalletRequests")
local rawHttpSent = {}
cct = {createHttRq = WalletRequests.wrap(function(r) rawHttpSent[#rawHttpSent + 1] = r end)}
local getmoneyScene = require("hall.scene.getmoney.getmoneyScene")
getmoneyScene.submitting = false
getmoneyScene:pickUpGold(10086, "2147483648")
assert(#rawHttpSent == 0 and getmoneyScene.submitting == false,
    "getmoneyScene:pickUpGold must block > 2147483647 before sending HTTP request")
getmoneyScene:pickUpGold(10086, "1500")
assert(#rawHttpSent == 1 and getmoneyScene.submitting == true,
    "getmoneyScene:pickUpGold must lock submitting while request is in flight")
-- 模拟网络超时/503 不确定态：应触发 onUncertain 解锁 submitting，且不因 onFailure 吞掉 WalletRequests 的「交易结果待确认」弹窗
rawHttpSent[1].callBack({netData = {returnCode = "503", error = "网关超时"}})
assert(getmoneyScene.submitting == false,
    "getmoneyScene:pickUpGold must unlock submitting via onUncertain on 503/timeout")
assert(pickupTips[#pickupTips] and pickupTips[#pickupTips].title == "交易结果待确认",
    "getmoneyScene:pickUpGold must preserve WalletRequests idempotent retry prompt in PURE_JAVA_HALL mode")
print("Club table_info dual-format, PointSetView cap/default toggle, and getmoneyScene uncertain-state unlock checks passed")
end)()

-- 27. 验证 RequestMgr + IntegralManagement 联盟清分幂等确认弹窗、CommonTips 四参兼容、statistical_cytj 滚动与大厅外邀请弹窗防崩
;(function()
PURE_JAVA_HALL = true
HttpAddr = "https://game.example/hbiInterface"
USER_INFO = {uid = 10086, token = "tok-27"}
token = "tok-27"

-- 27.1 CommonTips:showTips 兼容旧版 4 参数调用 ("提示", "", 3, "内容")，不因字符串索引崩溃
local toast27 = {}
viewMgr = {showTip = function(_, t) toast27[#toast27 + 1] = t and t.text or "" end}
package.loaded["hall.tips.CommonTips"] = nil
local CommonTips = require("hall.tips.CommonTips")
CommonTips:showTips("提示", "", 3, "四参旧版提示文案")
assert(toast27[#toast27] == "四参旧版提示文案",
    "CommonTips:showTips must forward legacy 4-arg type=3 calls to viewMgr:showTip")

-- 27.2 RequestMgr + WalletRequests + IntegralManagement:cleanRepository:
-- 19.99 精确舍入为 1999，且 503 不确定态下不吞掉 WalletRequests 的「交易结果待确认」弹窗并解锁 submitting
local modalTips27 = {}
CommonTips_filePath = "hall.CommonTips_27"
package.loaded[CommonTips_filePath] = {
    showTips = function(_, opts) modalTips27[#modalTips27 + 1] = opts end,
}
NetworkLoadingView_filePath = "hall.NetLoading_27"
package.loaded[NetworkLoadingView_filePath] = {
    showLoading = noop,
    removeView = noop,
}
package.loaded["hall.WalletRequests"] = nil
package.loaded["hall.RequestMgr"] = nil
local WalletRequests = require("hall.WalletRequests")
local sent27 = {}
cct = {createHttRq = WalletRequests.wrap(function(r) sent27[#sent27 + 1] = r end)}
cc = setmetatable({
    UserDefault = cc.UserDefault,
    CSLoader = cc.CSLoader,
    Director = cc.Director,
    size = cc.size,
    p = cc.p,
    c3b = cc.c3b,
    c4b = cc.c4b,
}, {
    __call = function(_, target)
        local listeners = {}
        return {
            addComponent = function()
                return {
                    exportMethods = function()
                        target.addEventListener = function(_, name, fn)
                            listeners[name] = listeners[name] or {}
                            local h = {name = name, fn = fn}
                            table.insert(listeners[name], h)
                            return h
                        end
                        target.removeEventListener = function(_, h)
                            if h and listeners[h.name] then
                                for idx, item in ipairs(listeners[h.name]) do
                                    if item == h then table.remove(listeners[h.name], idx); break end
                                end
                            end
                        end
                        target.dispatchEvent = function(_, ev)
                            for _, item in ipairs(listeners[ev.name] or {}) do
                                item.fn(ev)
                            end
                        end
                    end,
                }
            end,
        }
    end,
})
ReqMgr = require("hall.RequestMgr").new()
package.loaded["hall.familyCircle.IntegralManagement"] = nil
local IntegralManagement = require("hall.familyCircle.IntegralManagement")
local fakeIm = setmetatable({
    family_id = 501,
    curPage = 1,
    submitting = false,
}, {__index = IntegralManagement})
fakeIm:initEvent()
fakeIm:cleanRepository({userId = 20077, number = "19.99"})
assert(#sent27 == 1 and sent27[1].date.opeCount == 1999 and fakeIm.submitting == true,
    "IntegralManagement:cleanRepository must round '19.99' to 1999 and lock submitting")
local cleanReqId = assert(sent27[1].date.requestId)
-- 返回预解码 table 形态的 503：WalletRequests 必须识别 table、触发 uncertain 弹窗，且 IntegralManagement 解锁 submitting
sent27[1].callBack({netData = {returnCode = 503, error = "服务繁忙"}})
assert(fakeIm.submitting == false,
    "IntegralManagement must unlock submitting when WalletRequests enters uncertain state")
assert(modalTips27[#modalTips27] and modalTips27[#modalTips27].title == "交易结果待确认",
    "RequestMgr must not swallow WalletRequests '交易结果待确认' prompt on /cleanClubPlayerStorePoint")
fakeIm:cleanRepository({userId = 20077, number = "19.99"})
assert(sent27[#sent27].date.requestId == cleanReqId,
    "Retry of /cleanClubPlayerStorePoint must reuse persisted requestId")

-- 27.3 statistical_cytj: >=20 名成员滚动时不因缺少第 3 参数 index 崩溃，且 isManager=1 正确渲染为「管理员」
package.loaded["hall.familyCircle.statistical_cytj"] = nil
local statistical_cytj = require("hall.familyCircle.statistical_cytj")
package.loaded["hall.GameCommon"] = {
    getUserHead = noop,
    formatNick = function(_, s) return tostring(s or "") end,
}
local function makeCytjRow()
    local r = makeNode("ccui.Layout", "info")
    r:setContentSize({width = 1208, height = 90})
    r.clone = makeCytjRow
    r:addChild(makeNode("ccui.Text", "Text_3_0"))
    r:addChild(makeNode("ccui.ImageView", "headImg"))
    r:addChild(makeNode("ccui.Text", "Text_2"))
    r:addChild(makeNode("ccui.Text", "Text_3"))
    r:addChild(makeNode("ccui.Text", "Text_4"))
    r:addChild(makeNode("ccui.Text", "Text_6"))
    return r
end
local cytjSv = makeNode("ccui.ScrollView", "ScrollView_1")
cytjSv:setContentSize({width = 1208, height = 470})
local scrollY = 0
cytjSv.getInnerContainerPosition = function() return {x = 0, y = scrollY} end
cytjSv.setInnerContainerSize = noop
local row0 = makeCytjRow()
cytjSv:addChild(row0)
local members25 = {}
for i = 1, 25 do
    members25[i] = {uid = 30000 + i, nickName = "成员" .. i, roleType = 3, isManager = (i == 23 and 1 or 0), gongXianCount = i * 100}
end
local fakeCytj = setmetatable({
    ScrollView_1 = cytjSv,
    roleInfoPanel = row0,
    infoList = members25,
    itemList = {},
    lastFromIndex = 1,
    lastToIndex = 20,
}, {__index = statistical_cytj})
fakeCytj:refreshList()
scrollY = -200 -- 模拟向下滚动加载第 21..25 项
fakeCytj:addEventListenerScrollView()
assert(fakeCytj.itemList[23] ~= nil, "statistical_cytj scroll must instantiate item 23 without index crash")
assert(findByName(fakeCytj.itemList[23], "Text_4").text == "管理员",
    "statistical_cytj must render isManager=1 member as '管理员'")

-- 27.4 TheInvitationLayer:SetInfo 在大厅主界面（familyMainlayer 未打开）且 data.config 为 table 时不崩溃
SCENENOW = {scene = makeNode("cc.Scene", "mainHallWithoutClub")}
package.loaded["hall.familyCircle.TheInvitationLayer"] = nil
local TheInvitationLayer = require("hall.familyCircle.TheInvitationLayer")
local fakeInv = setmetatable({
    ImageHead = makeNode("ccui.ImageView", "ImageHead"),
    TextName = makeNode("ccui.Text", "TextName"),
    textId = makeNode("ccui.Text", "textId"),
    TextMessage = makeNode("ccui.Text", "TextMessage"),
    TextConfig = makeNode("ccui.Text", "TextConfig"),
}, {__index = TheInvitationLayer})
fakeInv.ImageHead:setContentSize({width = 64, height = 64})
fakeInv:SetInfo({
    uid = 40001,
    nickName = "邀请好友",
    level = 302,
    tid = 19791873,
    activityId = 8801,
    inviteCode = "654321",
    config = {id = 12, clubName = "神兽大联盟"},
})
assert(fakeInv.RoomInfo and fakeInv.RoomInfo.config.groupName == "神兽大联盟",
    "TheInvitationLayer:SetInfo must safely build RoomInfo outside FamilyMainLayer")
print("WalletRequests/RequestMgr cleanRepository prompt, CommonTips 4-arg shim, statistical_cytj scroll and hall invitation checks passed")
end)()

-- 28. Wave 33 俱乐部子视图、抽水设置、名片空值、实名整数码、个人资料防崩与回放分辨率恢复回归
do
local tips28 = {}
viewMgr = {showTip = function(_, p) tips28[#tips28 + 1] = p and p.text end}

-- 28.1 FamilyPartner:updateClubThresholdValue 已定义且正确处理非 0 错误提示
package.loaded["hall.familyCircle.FamilyPartner"] = nil
local FamilyPartner = require("hall.familyCircle.FamilyPartner")
assert(type(FamilyPartner.updateClubThresholdValue) == "function",
    "FamilyPartner:updateClubThresholdValue must be defined")
local fp = setmetatable({}, {__index = FamilyPartner})
fp:updateClubThresholdValue({netData = {returnCode = 1, error = "无权修改预警分"}})
assert(tips28[#tips28] == "无权修改预警分", "FamilyPartner:updateClubThresholdValue must surface backend error")

-- 28.2 ParticipationScore: 持久保存抽水模式(百分比=2)与抽水对象(所有赢家=0)、无 fasle 拼写错误、8 参顺序对齐 clubSendData
local patternArgs = nil
package.loaded["hall.view.clubView.clubSendData"] = {
    requestUpdateMinCoins = noop,
    requestUpdatePattern = function(_, ...) patternArgs = {...} end,
}
package.loaded["hall.GameTips"] = {showTips = noop}
package.loaded["hall.view.clubView.ParticipationScore"] = nil
local ParticipationScore = require("hall.view.clubView.ParticipationScore")
USER_INFO = {uid = 7001}
local ps = setmetatable({
    club_Id = 88,
    myowener = 7001,
    integralNumMode = 1,
    costUserType = 1,
    buttonOneText = makeNode("ccui.Text", "buttonOneText"),
    buttonTwoText = makeNode("ccui.Text", "buttonTwoText"),
    Text_16 = makeNode("ccui.TextField", "Text_16"),
    Text_17 = makeNode("ccui.TextField", "Text_17"),
    Text_6 = makeNode("ccui.Text", "Text_6"),
    gou1 = makeNode("ccui.ImageView", "gou1"),
    gou2 = makeNode("ccui.ImageView", "gou2"),
    closeMake1 = noop,
    closeMake2 = noop,
    removeSelf = noop,
}, {__index = ParticipationScore})
ps.Text_17:setString("15")
local function tapPs(name)
    local btn = makeNode("ccui.Button", name)
    ps:OnTouchEvent(btn, TOUCH_EVENT_ENDED)
end
tapPs("zuoxia")
tapPs("youxia")
tapPs("xuanzhong1")
assert(ps.gou1.visible == true and ps.gou2.visible == false, "xuanzhong1 must set gou2 visible=false (not nil fasle)")
tapPs("xuanzhong2")
assert(ps.gou2.visible == true and ps.gou1.visible == false, "xuanzhong2 must set gou1 visible=false (not nil fasle)")
tapPs("queDing")
assert(patternArgs and patternArgs[1] == 88 and patternArgs[2] == 7001
    and patternArgs[3] == 2 and patternArgs[4] == 0 and patternArgs[5] == 15
    and type(patternArgs[8]) == "function",
    "ParticipationScore must keep integralNumMode=2, costUserType=0 and pass 8 args to requestUpdatePattern")

-- 28.3 BusinessCard_2: 空微信/QQ/闲聊字段正确回显「未填写」并隐藏复制按钮
package.loaded["hall.BusinessCard.BusinessCard_2"] = nil
local BusinessCard_2 = require("hall.BusinessCard.BusinessCard_2")
local bc2 = setmetatable({
    haed = makeNode("ccui.ImageView", "haed"),
    urlTxt = makeNode("ccui.Text", "urlTxt"),
    codeTxt = makeNode("ccui.Text", "codeTxt"),
    weixin = makeNode("ccui.Text", "weixin"),
    qq = makeNode("ccui.Text", "qq"),
    xianliao = makeNode("ccui.Text", "xianliao"),
    lianmeng_txt = makeNode("ccui.Text", "lianmeng_txt"),
    weixinBtn = makeNode("ccui.Button", "weixinBtn"),
    qqBtn = makeNode("ccui.Button", "qqBtn"),
    xianliaoBtn = makeNode("ccui.Button", "xianliaoBtn"),
    groupName = "测试联盟",
    owerUrl = nil,
}, {__index = BusinessCard_2})
bc2.haed.getSize = function() return {width = 64, height = 64} end
bc2:GET_MY_ID_CARD({netData = {returnCode = 0, data = {domain = "https://example.test", upIdCard = {inviteCode = "999", wxchat = "", qq = "12345", xianliao = ""}}}})
assert(bc2.weixin.text == "未填写" and bc2.weixinBtn.visible == false, "BusinessCard_2 must hide empty wx copy button and show 未填写")
assert(bc2.qq.text == "12345" and bc2.qqBtn.visible == true, "BusinessCard_2 must show non-empty qq copy button")
assert(bc2.xianliao.text == "未填写" and bc2.xianliaoBtn.visible == false, "BusinessCard_2 must hide empty xianliao copy button")

-- 28.4 namecheckScene: 后端返回整型 returnCode = 0 时判定实名成功并自动关闭弹窗
local ncReq, ncTip, ncRemoved = nil, nil, false
cct = {createHttRq = function(r) ncReq = r end}
CommonTips_filePath = "test.NCCommonTips"
package.loaded[CommonTips_filePath] = {showTips = function(_, _, _, _, msg) ncTip = msg end}
local ncLayer = makeNode("cc.Layer", "namecheckScene")
ncLayer.removeSelf = function(self) ncRemoved = true; self:removeFromParent() end
SCENENOW = {scene = makeNode("cc.Scene", "ncStage")}
SCENENOW.scene:addChild(ncLayer)
package.loaded["hall.scene.namecheck.namecheckScene"] = nil
local namecheckScene = require("hall.scene.namecheck.namecheckScene")
namecheckScene:authIdCard(7001, "张三", "110101199001011234", "13800138000")
assert(ncReq ~= nil, "namecheckScene must issue /gold/authIdCard")
local origJson28 = json
json = {
    encode = function(v) return v end,
    decode = function(v)
        if type(v) == "table" then return v end
        if type(v) == "string" and v == '{"returnCode":0}' then return {returnCode = 0} end
        error("bad json")
    end,
}
ncReq.callBack({netData = '{"returnCode":0}'})
json = origJson28
assert(ncTip == "身份资料已登记" and ncRemoved == true,
    "namecheckScene must accept numeric returnCode 0 and close dialog")

-- 28.5 userInfoView: SettingLayer 挂载为 userInfoView（无 root_ly）时 updataGold 不崩溃，非 table 参数安全返回
package.loaded["hall.view.userInfoView.userInfoView"] = nil
local userInfoView = require("hall.view.userInfoView.userInfoView")
local fakeSetting = makeNode("cc.Layer", "userInfoView")
SCENENOW = {scene = makeNode("cc.Scene", "uiStage")}
SCENENOW.scene:addChild(fakeSetting)
userInfoView:updataGold()
userInfoView:upDateUserInfo(7001, "not-a-table")
userInfoView:upDateUserInfo(7001, {nickName = "合规昵称"})

-- 28.6 WanFaSettingLayer: nil 列表不崩溃，数字 gameLimits 与字符串节点名正确匹配
import = import or require
package.loaded["hall.familyCircle.WanFaSettingLayer"] = nil
local WanFaSettingLayer = require("hall.familyCircle.WanFaSettingLayer")
local wfChild = makeNode("ccui.Layout", "302")
local wfCheck = makeNode("ccui.ImageView", "Image_check")
wfChild:addChild(wfCheck)
local wfLayer = setmetatable({childs = {wfChild}}, {__index = WanFaSettingLayer})
wfLayer:refreshUI(nil)
assert(wfCheck.visible == false, "WanFaSettingLayer:refreshUI(nil) must clear check without crashing")
wfLayer:refreshUI({302})
assert(wfCheck.visible == true, "WanFaSettingLayer:refreshUI({302}) must match string child name '302'")

-- 28.7 XPLPVideoScene: 零高度防除零且 onExit 恢复原设计分辨率
local restoredDesign = nil
cc.Director = {getInstance = function()
    return {getOpenGLView = function()
        return {
            setDesignResolutionSize = function(_, w, h, p) restoredDesign = {w = w, h = h, p = p} end,
            getDesignResolutionSize = function() return {width = 1280, height = 720} end,
        }
    end}
end}
cc.ResolutionPolicy = {SHOW_ALL = 1}
package.loaded["hall.record.RecordBaseScene"] = {onExit = noop}
package.loaded["hall.record.xplp_recode.VoiceUtils"] = {}
package.loaded["hall.record.xplp_recode.Card"] = {}
package.loaded["hall.record.xplp_recode.XPLPGameVideoScene"] = nil
local XPLPVideoScene = require("hall.record.xplp_recode.XPLPGameVideoScene")
CONFIG_WIN_WIDTH, CONFIG_WIN_HEIGHT, CONFIG_DESIGN_WIDTH, CONFIG_DESIGN_HEIGHT = 1280, 0, 1280, 720
assert(XPLPVideoScene:_getScaleParam2() == 1 and XPLPVideoScene:_getScaleParam() == 1,
    "XPLPVideoScene scale helpers must guard zero dimensions")
local xplpInst = setmetatable({_origDesignSize = {width = 1280, height = 720}, _origResolutionPolicy = 1}, {__index = XPLPVideoScene})
xplpInst:onExit()
assert(restoredDesign and restoredDesign.w == 1280 and restoredDesign.h == 720,
    "XPLPVideoScene:onExit must restore original design resolution size")

print("Wave 33 club subviews, ParticipationScore, BusinessCard_2, namecheckScene, userInfoView, WanFaSettingLayer and XPLPVideoScene checks passed")
end

-- ==================== 29. Wave 34 跨端客户端崩溃、定时器泄漏、在线客服与 Lua 5.5 回归校验 ====================
do
    -- 29.1 DisbandLayer: callBackSure 回调、定时器 clearState 正确释放（非 tolua.isnull(number)）、10 人房间坐标不越界
    local unscheduled = {}
    local origDirector29 = cc.Director
    cc.Director = {
        getInstance = function()
            return {
                getScheduler = function()
                    return {
                        scheduleScriptFunc = function() return 4242 end,
                        unscheduleScriptEntry = function(_, id) unscheduled[#unscheduled + 1] = id end,
                    }
                end,
                getWinSize = function() return {width = 1280, height = 720} end,
            }
        end
    }
    package.loaded["hall.ViewBaseLayer"] = {ctor = noop}
    package.loaded["hall.tips.DisbandLayer"] = nil
    local DisbandLayer = require("hall.tips.DisbandLayer")
    local sureCalled = 0
    local secTxt = makeNode("ccui.Text", "secondTxt")
    secTxt.getString = function() return "0" end
    local disbandInst = setmetatable({
        secondTxt = secTxt,
        secondSchedulerID = 4242,
        userData = {callBackSure = function() sureCalled = sureCalled + 1 end},
    }, {__index = DisbandLayer})
    disbandInst:schedulerCallBack()
    assert(sureCalled == 1, "DisbandLayer timeout must invoke userData.callBackSure (not typo CallBackSure)")
    assert(disbandInst.secondSchedulerID == nil and unscheduled[1] == 4242,
        "DisbandLayer timeout must unschedule numeric scheduler ID without tolua.isnull(number)")

    -- 10 人房间 setAllUserInfo 不因 USER_POS[9..10] 为 nil 崩溃
    local u1 = makeNode("ccui.Layout", "user1")
    u1.clone = function()
        local c = makeNode("ccui.Layout", "userClone")
        c:addChild(makeNode("ccui.ImageView", "headImg"))
        c:addChild(makeNode("ccui.Text", "userName"))
        c:addChild(makeNode("ccui.Text", "stateTxt"))
        return c
    end
    u1:addChild(makeNode("ccui.ImageView", "headImg"))
    u1:addChild(makeNode("ccui.Text", "userName"))
    u1:addChild(makeNode("ccui.Text", "stateTxt"))
    local disband10 = setmetatable({
        user1 = u1,
        content = makeNode("ccui.Layout", "content"),
        btnReject = makeNode("ccui.Button", "btnReject"),
        btnAgree = makeNode("ccui.Button", "btnAgree"),
    }, {__index = DisbandLayer})
    local tenUsers = {}
    for i = 1, 10 do tenUsers[i] = {userId = 1000 + i, userName = "P" .. i, state = 2, userUrl = ""} end
    disband10:setAllUserInfo(tenUsers)
    assert(disband10.user10 ~= nil, "DisbandLayer must support 10-player rooms without nil USER_POS crash")

    -- 29.2 CommonTips: 回调内销毁自身（切场景）后不崩溃
    package.loaded["hall.NewViewBaseLayer"] = {}
    package.loaded["hall.tips.CommonTips"] = nil
    local CommonTips = require("hall.tips.CommonTips")
    local origTolua29 = tolua
    local removedTip = false
    tolua = {isnull = function(obj) return obj and obj._freed == true end}
    local tipInst
    tipInst = setmetatable({
        _freed = false,
        data = {callBackSure = function() tipInst._freed = true end},
        removeSelf = function() removedTip = true end,
    }, {__index = CommonTips})
    tipInst:onClickBtnSure()
    assert(removedTip == false, "CommonTips must skip removeSelf when callback already freed the node")

    -- 29.3 RoomCommonPDKLayer: onExit 清理 10 秒时钟定时器与全局引用
    package.loaded["hall.roomCommonUI.RoomCommonPDKLayer"] = nil
    local RoomCommonPDKLayer = require("hall.roomCommonUI.RoomCommonPDKLayer")
    local pdkInst = setmetatable({clock_key = 7777}, {__index = RoomCommonPDKLayer})
    g_roomCommonLayer = pdkInst
    pdkInst:onExit()
    assert(pdkInst.clock_key == nil and g_roomCommonLayer == nil and unscheduled[#unscheduled] == 7777,
        "RoomCommonPDKLayer:onExit must release 10s clock scheduler and global reference")

    -- 29.4 SupportApi.setText: 节点销毁后调用不崩溃
    cc.rect = cc.rect or function(x, y, w, h) return {x = x, y = y, width = w, height = h} end
    package.loaded["hall.support.SupportApi"] = nil
    local SupportApi = require("hall.support.SupportApi")
    local origEditBox29 = ccui.EditBox
    ccui.EditBox = {create = function()
        local eb = makeNode("ccui.EditBox", "eb")
        eb.setFontSize = noop; eb.setFontColor = noop; eb.setPlaceholderFontSize = noop
        eb.setPlaceholderFontColor = noop; eb.setPlaceHolder = noop; eb.setMaxLength = noop
        eb.setReturnType = noop; eb.setInputMode = noop; eb.registerScriptEditBoxHandler = noop
        eb.setText = function(self) if self._freed then error("freed") end end
        return eb
    end}
    local origCreateSurface29 = SupportApi.createSurface
    SupportApi.createSurface = function() return nil end
    local editParent = makeNode("ccui.Layout", "p")
    local ebField, ebSetText = SupportApi.makeEditBox(editParent, {
        box = function(parent) local n = makeNode("ccui.Layout", "b"); parent:addChild(n); return n end,
        label = function(parent) local n = makeNode("ccui.Text", "l"); parent:addChild(n); return n end,
        theme = {field = cc.c3b(0,0,0), darkEdge = cc.c3b(0,0,0), paper = cc.c3b(255,255,255), lightMuted = cc.c3b(128,128,128)},
    }, 0, 0, 200, 40, "ph", 100, false)
    ebField._freed = true
    ebSetText("after-destroy")
    SupportApi.createSurface = origCreateSurface29
    ccui.EditBox = origEditBox29
    tolua = origTolua29
    cc.Director = origDirector29

    -- 29.5 faceUI & LSuperTools UTF-8 计数（Lua 5.5 兼容且正确按完整多字节字符步进）
    package.loaded["hall.FaceUI.faceUI"] = nil
    local faceUI = require("hall.FaceUI.faceUI")
    assert(math.abs(faceUI:getStringWidth("你好A", 20) - 2.7) < 0.001,
        "faceUI:getStringWidth must advance by full UTF-8 byteCount (2 Chinese + 1 ASCII = 2.7)")
    package.loaded["hall.util.LSuperTools"] = nil
    local lsMod = require("hall.util.LSuperTools")
    local LSuperToolsRef = type(lsMod) == "table" and lsMod or _G.LSuperTools
    local wCn, hCn = LSuperToolsRef:calculateStringLen("你好", 26)
    assert(wCn == 58 and hCn == 34, "LSuperTools:calculateStringLen must count 2 Chinese chars once each (got w=" .. tostring(wCn) .. ")")

    print("Wave 34 DisbandLayer, CommonTips, RoomCommonPDKLayer, SupportApi, faceUI and LSuperTools checks passed")
end

-- 30. Wave 35 五端客户端网络心跳、头像空安全、俱乐部列表与子游戏定时/结算回归校验
do
    local function readAll(path)
        local f = assert(io.open(path, "rb"), "missing file: " .. path)
        local s = f:read("*a")
        f:close()
        return s
    end

    local halls35 = {
        {name = "p_main", root = "client/platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sub = ""},
        {name = "d_main", root = "client/desktop/main", sub = "games/"},
        {name = "d_alt",  root = "client/desktop/alternate", sub = "games/"},
        {name = "p_alt",  root = "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sub = ""},
        {name = "p_out",  root = "client/platforms/outer/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sub = ""},
    }

    for _, h in ipairs(halls35) do
        local sg = readAll(h.root .. "/hall/ScoketGame.lua")
        assert(not sg:find("scheduleHeartBeat%(30%)", 1), h.name .. " ScoketGame must not use 30s heartbeat")
        assert(sg:find("function SocketService:closeSession%(%)", 1), h.name .. " ScoketGame must define closeSession()")
        assert(not sg:find("ByteArray%.ENDIAN_LITTLE", 1), h.name .. " ScoketGame must use ENDIAN_BIG")
        assert(sg:find("if _handle and _handle%.callFunc then", 1), h.name .. " ScoketGame must guard _handle.callFunc")

        local ns = readAll(h.root .. "/hall/network/SocketService.lua")
        assert(not ns:find("ByteArray%.ENDIAN_LITTLE", 1), h.name .. " network/SocketService must use ENDIAN_BIG")
        assert(ns:find("if self%.socket_ then", 1), h.name .. " network/SocketService:reConnect must guard self.socket_")

        local gc = readAll(h.root .. "/hall/GameCommon.lua")
        assert(not gc:find("io%.open%(strIco%)", 1), h.name .. " GameCommon:setCirleHead must not leak io.open(strIco)")
        assert(gc:find("head%.clipnode = clipnode", 1) and gc:find("head%.layerTouch = layerTouch", 1),
            h.name .. " GameCommon:setCirleHead must assign clipnode and layerTouch")
        assert(not gc:find("\n%s*sp:retain%(%)", 1), h.name .. " GameCommon:setPlayerHead must not leak sp:retain()")

        local cr = readAll(h.root .. "/hall/view/clubView/clubRoomListForHall.lua")
        assert(cr:find('type%(friendRoomListCache%) == "table" and next%(friendRoomListCache%)', 1)
            and cr:find('type%(clubRoomsCache%) == "table" and next%(clubRoomsCache%)', 1),
            h.name .. " clubRoomListForHall must guard next(nil) on double-tap")

        local hs = readAll(h.root .. "/hall/HallServices.lua")
        assert(hs:find("HallSupport", 1, true), h.name .. " HallServices must include HallSupport entry")

        local cp = readAll(h.root .. "/hall/ChipPurchase.lua")
        assert(cp:find("USER_INFO%.cardCount", 1), h.name .. " ChipPurchase must sync USER_INFO.cardCount")

        local pdkH = readAll(h.root .. "/" .. h.sub .. "pdk/src/protocol/PDKHandle.lua")
        assert(not pdkH:find('USER_INFO%["invite_code"%]', 1), h.name .. " PDKHandle must not have invite_code typo")

        local pjScene = readAll(h.root .. "/" .. h.sub .. "paijiu/gameScene.lua")
        assert(not pjScene:find("\n%s*data%s*=%s*1%s*\n"), h.name .. " paijiu/gameScene must not overwrite server data=1")
    end

    -- 验证 d_alt HallServer:sendClubData 已取消注释恢复可用
    local dAltHs = readAll("client/desktop/alternate/hall/HallServer.lua")
    assert(not dAltHs:find("临时注释，等待服务器修复 CLUB_DATA 协议", 1, true),
        "d_alt HallServer:sendClubData must be uncommented")

    -- 运行时验证 GameCommon:formatNick*, formatGoldSys, getUrlPicture 边界安全
    local origFs35 = package.loaded["hall.tool.utils.fs"]
    package.loaded["hall.tool.utils.fs"] = { exists = function() return false end, mkdir = function() end }
    package.loaded["hall.GameCommon"] = nil
    local GameCommon = require("hall.GameCommon")
    package.loaded["hall.tool.utils.fs"] = origFs35
    assert(GameCommon:getUrlPicture("plain.png") == "plain.png", "getUrlPicture without slash must not crash")
    assert(GameCommon:formatGoldSys(25000) == "2.5万", "formatGoldSys must use gold parameter (not undefined value)")
    assert(GameCommon:formatNick("abcdefghij", 12) == "abcdefghij", "formatNick must return string instead of nil")
    assert(GameCommon:formatNickToLaction("abcdefghij", 12) == "abcdefghij", "formatNickToLaction must return string instead of nil")
    assert(GameCommon:formatNick_1("", 4) == "", "formatNick_1 empty string must return empty string without crash")

    -- 运行时验证 biji ControlPlaneOperator:playCountDown 场景缺失时自动注销调度器，不无限泄漏
    local unsched35 = {}
    local origPkg35, origTpkg35 = cc.PACKAGE_NAME, TpackageName
    cc.PACKAGE_NAME = "framework"
    TpackageName = "biji"
    package.loaded["framework.scheduler"] = {
        scheduleGlobal = function() return 9001 end,
        unscheduleGlobal = function(id) unsched35[#unsched35 + 1] = id end,
    }
    package.loaded["biji.operator.CardPlaneOperator"] = {}
    package.loaded["biji.handle.BiJiSendHandle"] = {}
    package.loaded["biji.operator.ControlPlaneOperator"] = nil
    local BiJiCtrl = require("biji.operator.ControlPlaneOperator")
    local origScene35 = SCENENOW
    SCENENOW = {scene = nil}
    BiJiCtrl.beginTime = 5
    BiJiCtrl.cardCountDowmHandler = 9001
    BiJiCtrl:playCountDown()
    SCENENOW = origScene35
    cc.PACKAGE_NAME, TpackageName = origPkg35, origTpkg35
    assert(BiJiCtrl.cardCountDowmHandler == nil and unsched35[1] == 9001,
        "biji ControlPlaneOperator:playCountDown must unschedule handler when cardLayer is missing")

    print("Wave 35 ScoketGame, HallServer, GameCommon, clubRoomList, HallServices, ChipPurchase, biji, pdk and paijiu checks passed")
end

-- 31. Wave 36 五端剩余子游戏（麻将/炸金花/十三张）与大厅视图崩溃、定时器泄漏及对齐回归校验
do
    local function readAll(path)
        local f = assert(io.open(path, "rb"), "missing file: " .. path)
        local s = f:read("*a")
        f:close()
        return s
    end

    local halls36 = {
        {name = "p_main", root = "client/platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets"},
        {name = "d_main", root = "client/desktop/main"},
        {name = "d_alt",  root = "client/desktop/alternate"},
        {name = "p_alt",  root = "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets"},
        {name = "p_out",  root = "client/platforms/outer/frameworks/runtime-src/proj.android-studio/app/src/main/assets"},
    }

    for _, h in ipairs(halls36) do
        local hl = readAll(h.root .. "/hall/scene/result/HistoryLayer.lua")
        assert(hl:find('pcall%(require, "hall%.roomPlay%.transcribe"%)', 1) and not hl:find("== nuil", 1, true),
            h.name .. " HistoryLayer must safely pcall transcribe and fix nuil typo")

        local ngh = readAll(h.root .. "/hall/view/clubView/newGamehall.lua")
        assert(ngh:find("function MoreGameslayer:onTouchEvent", 1, true)
            and ngh:find('touchName == "returnButton"', 1, true),
            h.name .. " newGamehall must define MoreGameslayer:onTouchEvent and string returnButton")

        local bqm = readAll(h.root .. "/hall/scene/market/bqMarketScene.lua")
        assert(bqm:find("tolua%.isnull%(self%.buy_gold_bt%)", 1),
            h.name .. " bqMarketScene must guard buy_gold_bt/buy_card_bt with tolua.isnull")

        local mkt = readAll(h.root .. "/hall/scene/market/MarketScene.lua")
        if h.name ~= "p_main" then
            assert(mkt:find('tostring(result.returnCode) == "0"', 1, true),
                h.name .. " MarketScene must coerce returnCode with tostring")
        else
            assert(mkt:find("local items = group%[1%] and group or %{group%}", 1),
                "p_main MarketScene must support flat and nested Exppain groups")
        end

        local ft = readAll(h.root .. "/hall/FriendTable.lua")
        local _, openSupportCount = ft:gsub("function M%.openSupport%(", "")
        assert(openSupportCount == 1, h.name .. " FriendTable must define M.openSupport exactly once, got " .. tostring(openSupportCount))

        local ht = readAll(h.root .. "/hall/HundredTable.lua")
        assert(ht:find("tonumber%(r%.turnBlc%) or 0", 1),
            h.name .. " HundredTable must guard nil r.turnBlc")

        local sgh = readAll(h.root .. "/hall/scene/result/SG_History.lua")
        assert(sgh:find("tolua%.isnull%(self%.listView%)", 1) and sgh:find("pcall%(json%.decode", 1),
            h.name .. " SG_History must guard scene nodes and json.decode")

        local acl = readAll(h.root .. "/hall/view/clubView/AddCludList.lua")
        assert(acl:find("elseif PlaceNum < 0 then", 1, true),
            h.name .. " AddCludList must ignore PlaceNum == 0 instead of indexing nil node")

        local crh = readAll(h.root .. "/hall/view/clubView/clubRoomListForHall.lua")
        assert(crh:find("pcall%(json%.decode, responseData%)", 1),
            h.name .. " clubRoomListForHall must guard json.decode with pcall")

        local ara = readAll(h.root .. "/hall/scene/market/agentRechargeAd.lua")
        assert(ara:find('%(tonumber%(good%["price"%]%) or 0%) %* 0%.01', 1)
            and ara:find('pcall%(json%.decode, data and data%["netData"%]%)', 1),
            h.name .. " agentRechargeAd must guard nil price and json.decode")

        local gr = readAll(h.root .. "/hall/scene/result/GameRecord.lua")
        assert(gr:find("v:removeFromParent%(false%)", 1)
            and gr:find('pcall%(json%.decode, round_data and round_data%["content"%]%)', 1),
            h.name .. " GameRecord must detach cached cards before addChild and pcall round_data JSON")
    end

    local dAltFm = readAll("client/desktop/alternate/hall/familyCircle/FamilyMainLayer.lua")
    assert(not dAltFm:find("%-%- require%(\"hall%.HallServer\"%):sendClubData"),
        "d_alt FamilyMainLayer must uncomment sendClubData")

    for _, desk in ipairs({"client/desktop/main", "client/desktop/alternate"}) do
        for _, mj in ipairs({"gxlz_majiang", "mhxl_majiang"}) do
            local s = readAll(desk .. "/games/" .. mj .. "/gameScene.lua")
            assert(s:find("self%.deviceInfoTimer", 1) and s:find(":onExit%(%)", 1),
                desk .. "/" .. mj .. " must track and clean up deviceInfoTimer in onExit")
        end

        local pm = readAll(desk .. "/games/zhajinhua_jb/src/view/PlayersMgr.lua")
        assert(pm:find("self%._initialized", 1) and not pm:find("local player_2 = self%.players:addChild%(", 1),
            desk .. " zhajinhua_jb PlayersMgr must be idempotent and not assign addChild return value")

        local gsv = readAll(desk .. "/games/zhajinhua_jb/src/view/GameSceneView.lua")
        assert(gsv:find("self:unscheduleUpdate%(%)", 1)
            and gsv:find("allCompare%.plist", 1) < gsv:find('display%.newSprite%("#allCompare1%.png"%)', 1),
            desk .. " zhajinhua_jb GameSceneView must load plist before creating sprite and unscheduleUpdate onExit")

        for _, ssz in ipairs({"shisanzhang", "shisanzhang_new", "shisanzhang_second"}) do
            local mcv = readAll(desk .. "/games/" .. ssz .. "/view/MatchCardView.lua")
            assert(mcv:find("function MatchCardView:onExit%(%)", 1), desk .. "/" .. ssz .. " MatchCardView must define onExit")
            local tpo = readAll(desk .. "/games/" .. ssz .. "/operator/TablePlaneOperator.lua")
            assert(tpo:find("tolua%.isnull%(self%.timeStr%)", 1), desk .. "/" .. ssz .. " TablePlaneOperator must guard timeStr")
            local gpo = readAll(desk .. "/games/" .. ssz .. "/operator/GamePlaneOperator.lua")
            assert(gpo:find("self%.delayHandler", 1) and gpo:find("TablePlaneOperator:unscheduleGlobal%(%)", 1),
                desk .. "/" .. ssz .. " GamePlaneOperator:onExit must clean delayHandler & TablePlaneOperator")
            local ccSrc = readAll(desk .. "/games/" .. ssz .. "/ChoiceCard.lua")
            assert(not ccSrc:find("k=k%-1", 1), desk .. "/" .. ssz .. " ChoiceCard must not mutate pairs loop key k")
        end

        local csmjRh = readAll(desk .. "/games/cs_majiang/handle/CSMJReceiveHandle.lua")
        assert(csmjRh:find('tolua%.isnull%(SCENENOW%["scene"%]%)', 1),
            desk .. " cs_majiang ReceiveHandle must guard destroyed scene in callFunc")
        local hzRh = readAll(desk .. "/games/hz_majiang/src/handle/ReceiveHandle.lua")
        assert(hzRh:find('tolua%.isnull%(SCENENOW%["scene"%]%)', 1),
            desk .. " hz_majiang ReceiveHandle must guard destroyed scene in callFunc")
        local grMj = readAll(desk .. "/games/mzhz_majiang/view/GameResult.lua")
        assert(grMj:find("tolua%.isnull%(self%.root%)", 1) and grMj:find("self%.handle = nil", 1),
            desk .. " mzhz_majiang GameResult must clear self.handle and guard tolua.isnull(self.root)")
        local gsMj = readAll(desk .. "/games/xplp_majiang/gameScene.lua")
        assert(gsMj:find("pcall%(json%.decode, data and data%.netData%)", 1),
            desk .. " xplp_majiang disbandGroup must pcall json.decode")
    end

    print("Wave 36 mahjong, zhajinhua, shisanzhang, FamilyMainLayer, HistoryLayer, MarketScene, GameRecord and club view checks passed")
end

-- 32. Wave 37 五端 type/table 遮蔽崩溃、客服中心同步、定时器泄漏及牌桌重连/复制房号 UX 回归
do
    local function readAll(path)
        local f = assert(io.open(path, "rb"), "missing file: " .. path)
        local s = f:read("*a")
        f:close()
        return s
    end

    -- 32.1 运行时验证 safeboxScene:save2repository 回调不再因参数 type 遮蔽内建 type() 而崩溃
    local sbReq, sbTips = nil, {}
    local origCct37 = cct
    local origTipsPath37 = CommonTips_filePath
    local origJson37 = json
    cct = {createHttRq = function(r) sbReq = r end}
    CommonTips_filePath = "test.SBCommonTips37"
    package.loaded[CommonTips_filePath] = {showTips = function(_, opts) sbTips[#sbTips + 1] = opts end}
    json = {
        decode = function(raw)
            if type(raw) == "table" then return raw end
            return {returnCode = "0"}
        end,
        encode = function(v) return "{}" end,
    }
    package.loaded["hall.scene.safebox.safeboxScene"] = nil
    local sbMod = require("hall.scene.safebox.safeboxScene")
    sbMod.submitting = false
    sbMod:save2repository(10086, "500", 0)
    assert(sbReq ~= nil and sbReq.date.type == 0, "safeboxScene:save2repository must pass opType in params.type")
    sbReq.callBack({netData = '{"returnCode":"0"}'})
    assert(sbMod.submitting == false and sbTips[#sbTips] and sbTips[#sbTips].content == "操作成功！",
        "safeboxScene:save2repository callback must succeed without shadowed-type crash")
    cct, CommonTips_filePath, json = origCct37, origTipsPath37, origJson37

    -- 32.2 运行时验证 cct.tableSplice 不再因参数 table 遮蔽全局 table.insert 而崩溃
    cc.Node = cc.Node or {}
    cc.Sprite = cc.Sprite or {}
    cc.MenuItem = cc.MenuItem or {}
    cc.Layer = cc.Layer or {}
    cc.Scene = cc.Scene or {}
    cct = {}
    dofile(assets .. "TTLuaHelps.lua")
    local sliced = cct.tableSplice({10, 20, 30, 40}, 2, 3)
    assert(#sliced == 2 and sliced[1] == 20 and sliced[2] == 30,
        "cct.tableSplice must slice array cleanly without shadowed table param crash")
    cct = origCct37

    -- 32.3 五端静态结构与玩家体验不变量校验
    local halls37 = {
        {name = "p_main", root = "client/platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sub = "", tt = "TTLuaHelps.lua"},
        {name = "d_main", root = "client/desktop/main", sub = "games/", tt = "src/TTLuaHelps.lua"},
        {name = "d_alt",  root = "client/desktop/alternate", sub = "games/", tt = "src/TTLuaHelps.lua"},
        {name = "p_alt",  root = "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sub = "", tt = "TTLuaHelps.lua"},
        {name = "p_out",  root = "client/platforms/outer/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sub = "", tt = "src/TTLuaHelps.lua"},
    }

    for _, h in ipairs(halls37) do
        local sb = readAll(h.root .. "/hall/scene/safebox/safeboxScene.lua")
        assert(sb:find("save2repository(playerId, count, opType)", 1, true),
            h.name .. " safeboxScene must rename shadowed param type -> opType")

        local gs = readAll(h.root .. "/hall/GameSetting.lua")
        assert(gs:find("local msgType = content.type", 1, true),
            h.name .. " GameSetting must rename shadowed local type -> msgType")

        local sgh = readAll(h.root .. "/hall/scene/result/SG_History.lua")
        assert(sgh:find("function HistoryLayer:queryGold(queryType)", 1, true),
            h.name .. " SG_History must rename shadowed param type -> queryType")

        local hs = readAll(h.root .. "/hall/HallServices.lua")
        assert(not hs:find('"showChat"', 1, true) and hs:find('HallSupport").open(', 1, true),
            h.name .. " HallServices must dispatch HallSupport.open instead of nonexistent showChat/showTickets")

        local hml = readAll(h.root .. "/hall/HallMainLayer.lua")
        assert(hml:find('openSupport(self, "chat")', 1, true),
            h.name .. " HallMainLayer:onClickBtnKeFu must route PURE_JAVA_HALL to FriendTable.openSupport")

        local fn = readAll(h.root .. "/hall/familyCircle/FamilyNews.lua")
        assert(fn:find("if tonumber(msgType) == 5 then", 1, true)
            and fn:find('local path = "hall/res/FriendScircle/image/information/btn_agree.png"', 1, true),
            h.name .. " FamilyNews must fix msgType == 5 and define local path in InitInviteView")

        local lv = readAll(h.root .. "/hall/scene/group/customScrollView/listView.lua")
        assert(lv:find("local createItemTimer = nil", 1, true) and not lv:find("createNodeTimer", 1, true),
            h.name .. " listView must forward-declare createItemTimer and remove createNodeTimer typo")

        local ccsSrc = readAll(h.root .. "/hall/tool/utils/ccs.lua")
        assert(ccsSrc:find("local layoutType", 1, true),
            h.name .. " ccs.lua must rename shadowed local type -> layoutType")

        local ttSrc = readAll(h.root .. "/" .. h.tt)
        assert(ttSrc:find("function cct.tableSplice(tbl,", 1, true),
            h.name .. " TTLuaHelps must rename shadowed param table -> tbl")

        local ft = readAll(h.root .. "/hall/FriendTable.lua")
        assert(ft:find("网络波动，正在自动重连…", 1, true),
            h.name .. " FriendTable must display inline reconnect notice after consecutive poll failures")
        if h.name ~= "p_main" then
            assert(ft:find('"复制房号"', 1, true),
                h.name .. " FriendTable WAITING screen must expose one-tap 复制房号 button")
        end

        local ht = readAll(h.root .. "/hall/HundredTable.lua")
        assert(ht:find("网络波动，正在自动重连…", 1, true)
            and ht:find("正在连接牌桌…", 1, true)
            and ht:find('"重新加载"', 1, true),
            h.name .. " HundredTable must provide inline reconnect notice and initial-load retry button")

        local gt = readAll(h.root .. "/hall/GameTips.lua")
        assert(gt:find("self:DeleteTimer()", 1, true), h.name .. " GameTips:StartClock must release timer when done")

        local sup = readAll(h.root .. "/hall/HallSupport.lua")
        assert(sup:find("tolua.isnull(root)", 1, true), h.name .. " HallSupport poll timer must self-unschedule if root freed")

        local gd = readAll(h.root .. "/hall/GameData.lua")
        assert(not gd:find("100005", 1, true), h.name .. " GameData must not default nil UID to dev 100005")
    end

    print("Wave 37 safebox/GameSetting/SG_History/TTLuaHelps shadowed-builtin fixes, Support Center parity, FamilyNews/listView and FriendTable/HundredTable UX checks passed")
end

-- 33. Wave 38 回归：五端 HallHandle/FamilyMainLayer/Request/clubView/子游戏反崩溃 + 客服中心与战绩/排行榜 UX 升级
do
    local function readAll(path)
        local f = assert(io.open(path, "rb"), "missing file: " .. path)
        local s = f:read("*a")
        f:close()
        return s
    end

    local halls38 = {
        { name = "p_main", root = "client/platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sg = "" },
        { name = "d_main", root = "client/desktop/main", sg = "games/" },
        { name = "d_alt",  root = "client/desktop/alternate", sg = "games/" },
        { name = "p_alt",  root = "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sg = "" },
        { name = "p_out",  root = "client/platforms/outer/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sg = "" },
    }

    for _, h in ipairs(halls38) do
        local hh = readAll(h.root .. "/hall/HallHandle.lua")
        assert(hh:find("local function safeDecodeJson(", 1, true)
            and hh:find("local msgType = msg.type", 1, true)
            and hh:find("pack.table_data", 1, true),
            h.name .. " HallHandle must have safeDecodeJson, msgType rename, and unified TABLE_DATA loop")
        if h.name == "d_alt" then
            assert(not hh:find("HallServer.loginGameTimeoutScheduler", 1, true),
                "d_alt HallHandle must not reference undefined global HallServer.loginGameTimeoutScheduler")
            local hs = readAll(h.root .. "/hall/HallServer.lua")
            assert(hs:find("function HallServer:clearLoginGameTimeout()", 1, true),
                "d_alt HallServer must expose clearLoginGameTimeout()")
        end

        local fm = readAll(h.root .. "/hall/familyCircle/FamilyMainLayer.lua")
        assert(fm:find("local function fmSafeDecode(", 1, true)
            and fm:find("local function fmNormalizeUserList(", 1, true)
            and fm:find("if amaxSeatCount <= 0 then amaxSeatCount = 1 end", 1, true)
            and fm:find("g_hallMainLayer.familyMainlayer == self", 1, true),
            h.name .. " FamilyMainLayer must guard ShowHead, tableSort NaN, and onExit dangling pointer")
        if h.name == "d_alt" then
            assert(not fm:find("\n    self.isTouth = false\n", 1, true),
                "d_alt FamilyMainLayer must not lock UI with uncommented self.isTouth = false")
        end

        local req = readAll(h.root .. "/hall/network/Request.lua")
        assert(req:find("local function reqSafeDecodeTable(", 1, true)
            and req:find("local function isOkCode(", 1, true)
            and req:find("function Request:upLoadAppMessage(msgType, msg)", 1, true),
            h.name .. " Request.lua must guard json.decode, unify isOkCode, and avoid shadowing builtin type")

        local cv = readAll(h.root .. "/hall/view/clubView/clubView.lua")
        assert(not cv:find("not is_config == 0", 1, true)
            and cv:find("tonumber(is_config) ~= 0", 1, true),
            h.name .. " clubView must fix always-false `not is_config == 0` precedence bug")

        local fb = readAll(h.root .. "/hall/familyCircle/FamilyBraodComponent.lua")
        assert(fb:find("function FamilyBraodComponent:stop()", 1, true)
            and fb:find("math.max(1,", 1, true),
            h.name .. " FamilyBraodComponent must expose stop() and prevent divide-by-zero")

        local dc = readAll(h.root .. "/hall/familyCircle/DrawConfig.lua")
        local sc = readAll(h.root .. "/hall/familyCircle/Section.lua")
        assert(dc:find("function DrawView:newTextField(node, maxLength, placeholder, allowDecimal)", 1, true)
            and sc:find("function Section:newTextField(node, handle, maxLength, placeholder)", 1, true),
            h.name .. " DrawConfig & Section must rename shadowed param string -> placeholder")

        local pdkTl = readAll(h.root .. "/" .. h.sg .. "pdk/src/view/TableLayer.lua")
        assert(pdkTl:find("function TableLayer:setWanfaDes(wanfaType)", 1, true),
            h.name .. " pdk TableLayer:setWanfaDes must rename param type -> wanfaType")

        local pjCpo = readAll(h.root .. "/" .. h.sg .. "paijiu/operator/ControlPlaneOperator.lua")
        assert(pjCpo:find("tonumber(netData.returnCode) == 0", 1, true),
            h.name .. " paijiu ControlPlaneOperator must safely decode and accept numeric/string returnCode 0")

        -- UX Upgrade #1: Support Center fallback FAQ, loading/error+retry, busy send button, refresh feedback
        local chatTab = readAll(h.root .. "/hall/support/SupportChatTab.lua")
        assert(chatTab:find("FALLBACK_QUICK_QUESTIONS", 1, true)
            and chatTab:find("正在连接在线客服…", 1, true)
            and chatTab:find("重新连接", 1, true)
            and chatTab:find("发送中…", 1, true),
            h.name .. " SupportChatTab must provide fallback FAQ, loading/retry states, and sending indicator")

        local ticketTab = readAll(h.root .. "/hall/support/SupportTicketTabs.lua")
        assert(ticketTab:find("工单列表加载失败", 1, true)
            and ticketTab:find("点击重试", 1, true),
            h.name .. " SupportTicketTabs must show error + retry button instead of fake empty state")

        local supMain = readAll(h.root .. "/hall/HallSupport.lua")
        assert(supMain:find("正在刷新…", 1, true),
            h.name .. " HallSupport must show refresh status feedback")

        -- UX Upgrade #2: HistoryLayer & rank_list overlays + room-code copy + safebox retain fix
        local hist = readAll(h.root .. "/hall/scene/result/HistoryLayer.lua")
        assert(hist:find("showStateOverlay", 1, true)
            and hist:find("已复制房号：", 1, true)
            and hist:find("暂无好友场战绩", 1, true)
            and hist:find("if ts and ts.getData then", 1, true),
            h.name .. " HistoryLayer must provide loading/empty/retry overlays, room-code copy, and safe replay guard")

        local rank = readAll(h.root .. "/hall/scene/rank/rank_list.lua")
        assert(rank:find("showRankStateOverlay", 1, true)
            and rank:find("rankDataCacheUid", 1, true)
            and rank:find("点击重试", 1, true)
            and not rank:find("local table = {}", 1, true),
            h.name .. " rank_list must remove local table shadowing, scope cache by UID, and show overlays/retry")

        if h.name ~= "p_main" then
            local sb = readAll(h.root .. "/hall/scene/safebox/safeboxScene.lua")
            assert(not sb:find("action:retain()", 1, true),
                h.name .. " safeboxScene must not leak C++ Timeline action via action:retain()")
        end
    end

    print("Wave 38 5-hall HallHandle/FamilyMainLayer/Request/clubView/subgame crash fixes and Support/History/Rank UX checks passed")
end

-- 34. Wave 39: 五端大厅剩余未保护 json.decode 彻底清零、反崩溃与内存泄漏修复，及邀约倒计时/保险箱快捷预览升级
do
    local function readAll(path)
        local f = assert(io.open(path, "rb"), "missing file: " .. path)
        local s = f:read("*a")
        f:close()
        return s
    end

    local halls39 = {
        { name = "p_main", root = "client/platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets" },
        { name = "d_main", root = "client/desktop/main" },
        { name = "d_alt",  root = "client/desktop/alternate" },
        { name = "p_alt",  root = "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets" },
        { name = "p_out",  root = "client/platforms/outer/frameworks/runtime-src/proj.android-studio/app/src/main/assets" },
    }

    for _, h in ipairs(halls39) do
        local gs = readAll(h.root .. "/hall/GameSetting.lua")
        assert(gs:find("local function gsSafeDecode(", 1, true)
            and gs:find("mediaSendMode ~= 1", 1, true)
            and not gs:find("[^r]equire%(")
            and not gs:find("not mediaSendMode == 1", 1, true),
            h.name .. " GameSetting must fix equire typo, mediaSendMode precedence, and wrap json.decode")

        local crr = readAll(h.root .. "/hall/common/CardsRoundRecord.lua")
        assert(crr:find("if type(_data) ~= \"table\" then return end", 1, true)
            and crr:find("(number > 1)", 1, true)
            and crr:find("tonumber(self.curPage) or 1", 1, true),
            h.name .. " CardsRoundRecord must guard nil data, single-card div-by-zero, and curPage")

        local ss = readAll(h.root .. "/hall/scene/setting/settingScene.lua")
        assert(not ss:find("action:retain()", 1, true)
            and ss:find("self:removeScene()", 1, true),
            h.name .. " settingScene must remove action:retain() leak and deduplicate scene")

        local sl = readAll(h.root .. "/hall/setting/SettingLayer.lua")
        assert(sl:find("if not (SCENENOW and SCENENOW[\"scene\"]) then return end", 1, true)
            and sl:find("cc.UserDefault:getInstance():flush()", 1, true),
            h.name .. " SettingLayer must guard SCENENOW.scene and flush UserDefault")

        local fs = readAll(h.root .. "/hall/setting/FamilySettingLayer.lua")
        local pb = readAll(h.root .. "/hall/phoneBind.lua")
        local lv = readAll(h.root .. "/hall/login/LoginRegView.lua")
        assert(fs:find("self._saving", 1, true)
            and pb:find("self._binding", 1, true)
            and pb:find("self._sendingCode", 1, true)
            and lv:find("self._submitting", 1, true),
            h.name .. " FamilySettingLayer/phoneBind/LoginRegView must guard double-submit")

        local gv = readAll(h.root .. "/hall/scene/give/giveScene.lua")
        local dl = readAll(h.root .. "/hall/tips/DisbandLayer.lua")
        local gm = readAll(h.root .. "/hall/util/GameMenu.lua")
        local dc = readAll(h.root .. "/hall/familyCircle/DrawConfig.lua")
        assert(gv:find("function GiveScene:showScene(giveType)", 1, true)
            and dl:find("tonumber(info.userId) == tonumber(v.userId)", 1, true)
            and gm:find("if not strEnd then return nil end", 1, true)
            and dc:find("function DrawView:newEditBox2Float(node, maxLength, placeholder)", 1, true),
            h.name .. " giveScene/DisbandLayer/GameMenu/DrawConfig must apply Wave 39 guards")

        -- UX Upgrade #1: TheInvitationLayer 15s countdown + fallback gameName + room code + HallHandle anti-stack
        local inv = readAll(h.root .. "/hall/familyCircle/TheInvitationLayer.lua")
        local hh = readAll(h.root .. "/hall/HallHandle.lua")
        assert(inv:find("INVITE_AUTO_DISMISS_SEC = 15", 1, true)
            and inv:find("function TheInvitationLayer:clearCountdown()", 1, true)
            and inv:find("房号：", 1, true)
            and hh:find('setName("TheInvitationLayer")', 1, true),
            h.name .. " TheInvitationLayer & HallHandle must support 15s countdown, room code, and anti-stacking")

        -- UX Upgrade #2: safeboxScene quick increments (+1千/+1万/+10万), live preview, tostring(amount)
        local sb = readAll(h.root .. "/hall/scene/safebox/safeboxScene.lua")
        assert(sb:find("btnSafeboxAll", 1, true)
            and sb:find("btnSafeboxAdd1k", 1, true)
            and sb:find("btnSafeboxAdd10k", 1, true)
            and sb:find("btnSafeboxAdd100k", 1, true)
            and sb:find("updatePreviewHint", 1, true)
            and sb:find('params["count"] = tostring(amount)', 1, true),
            h.name .. " safeboxScene must include quick presets, live balance preview, and clean count serialization")

        if h.name ~= "p_main" then
            local sh = readAll(h.root .. "/hall/share/ShareLayer.lua")
            local ms = readAll(h.root .. "/hall/scene/mission/missionScene.lua")
            local rq = readAll(h.root .. "/hall/network/Request.lua")
            assert(sh:find('local NewViewBaseLayer = require("hall.NewViewBaseLayer")', 1, true)
                and not ms:find("action:retain()", 1, true)
                and not rq:find("cct.createHttRqNew(parm)", 1, true),
                h.name .. " non-p_main ShareLayer/missionScene/Request must have Wave 39 parity fixes")
        end
    end

    -- Runtime check: TheInvitationLayer fallback gameName, room code, countdown cancel & double-accept guard
    package.loaded["hall.familyCircle.TheInvitationLayer"] = nil
    local oldGetGameName = _G.GetGameName
    local oldGameCommon = package.loaded["hall.GameCommon"]
    package.loaded["hall.GameCommon"] = { getUserHead = function() end }
    _G.GetGameName = function(lvl) return lvl == 302 and "斗牛经典" or nil end
    local InvCls = require("hall.familyCircle.TheInvitationLayer")
    local cfgText, msgText, removedCount = "", "", 0
    local invInst = setmetatable({
        _fromCtor = true,
        _accepted = false,
        data = { level = 302, tid = 77, activityId = 88, uid = 999, nickName = "阿明", club_id = 5, inviteCode = "654321", config = { id = 1, clubName = "千玺牌馆" } },
        ImageHead = { getContentSize = function() return { width = 80 } end },
        TextName = { setString = function() end },
        textId = { setString = function() end },
        TextMessage = { setString = function(_, s) msgText = s end },
        TextConfig = { setString = function(_, s) cfgText = s end },
        removeSelf = function() removedCount = removedCount + 1 end,
    }, { __index = InvCls })
    invInst:SetInfo(invInst.data)
    assert(cfgText:find("斗牛经典", 1, true) and cfgText:find("654321", 1, true),
        "TheInvitationLayer must show fallback gameName and invite room code")
    assert(msgText:find("千玺牌馆#5", 1, true),
        "TheInvitationLayer must display club name and id")
    invInst:onClickBtnTongYi()
    invInst:onClickBtnTongYi()
    assert(removedCount == 1, "TheInvitationLayer ctor instance must block duplicate accept clicks")
    _G.GetGameName = oldGetGameName
    package.loaded["hall.GameCommon"] = oldGameCommon

    -- Runtime check: CardsRoundRecord handles nil data and single-card without NaN/crash
    package.loaded["hall.common.CardsRoundRecord"] = nil
    local CrrCls = require("hall.common.CardsRoundRecord")
    local crrInst = setmetatable({
        vw = { removeAllChildren = function() end, getContentSize = function() return { width = 400, height = 100 } end },
        item = { getScale = function() return 1 end, getContentSize = function() return { width = 100, height = 80 } end },
        txt_page = { setString = function() end },
        curPage = nil,
        tatolPage = 10,
    }, { __index = CrrCls })
    crrInst:setData(nil)
    crrInst:setData({ gameResult = {} })
    crrInst:btn_l_page()
    crrInst:btn_r_page()

    print("Wave 39 5-hall zero-unguarded-decode, crash/leak fixes, TheInvitationLayer countdown & Safebox quick-preset/preview checks passed")
end

-- 35. Wave 40: 全量五端大厅及子游戏 P0 崩溃/泄漏清零 + 提现快捷预设预览 + 进房智能粘贴与密码自动重置回归校验
do
    local halls40 = {
        { name = "p_main", root = "client/platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets" },
        { name = "d_main", root = "client/desktop/main" },
        { name = "d_alt",  root = "client/desktop/alternate" },
        { name = "p_alt",  root = "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets" },
        { name = "p_out",  root = "client/platforms/outer/frameworks/runtime-src/proj.android-studio/app/src/main/assets" },
    }
    local function readAll40(path)
        local f = assert(io.open(path, "r"), "missing " .. path)
        local s = f:read("*a")
        f:close()
        return s
    end

    for _, h in ipairs(halls40) do
        local vm = readAll40(h.root .. "/hall/tool/viewManager.lua")
        assert(not vm:find("target:release()", 1, true)
            and vm:find("csize.width <= 0", 1, true),
            h.name .. " viewManager must remove UAF target:release() and guard setSceneScale div-by-zero")

        local yy = readAll40(h.root .. "/hall/util/YaYaVoiceServerUtil.lua")
        assert(yy:find("mediaSendMode ~= 1", 1, true)
            and not yy:find("if not mediaSendMode == 1 then", 1, true),
            h.name .. " YaYaVoiceServerUtil must fix Lua operator precedence bug")

        local mc = readAll40(h.root .. "/hall/scene/morra/morra_create.lua")
        assert(not mc:find("action:retain()", 1, true),
            h.name .. " morra_create must remove C++ action:retain() memory leak")

        local hv = readAll40(h.root .. "/hall/view/headView/headView.lua")
        assert(hv:find("mountHeadSprite", 1, true) and hv:find("file:close()", 1, true),
            h.name .. " headView must close file descriptors and guard async clipnode mounting")

        local gm = readAll40(h.root .. "/hall/scene/getmoney/getmoneyScene.lua")
        assert(gm:find("btnGetMoneyAll", 1, true)
            and gm:find("btnGetMoneyAdd1k", 1, true)
            and gm:find("btnGetMoneyAdd10k", 1, true)
            and gm:find("btnGetMoneyAdd100k", 1, true)
            and gm:find("updateWithdrawPreview", 1, true),
            h.name .. " getmoneyScene must include quick withdraw presets and live balance preview")

        local gj = readAll40(h.root .. "/hall/scene/group/join/group_join.lua")
        assert(gj:find("s._resetInput", 1, true)
            and gj:find("剪贴板中未检测到6位房号", 1, true)
            and gj:find("local unlocking = false", 1, true),
            h.name .. " group_join must support smart 6-digit paste, double-submit guard, and PIN auto-reset")

        if h.name ~= "p_main" then
            local tip = readAll40(h.root .. "/hall/tool/tip.lua")
            assert(not tip:find("self:_createAction()", 1, true),
                h.name .. " tip.lua must remove nonexistent self:_createAction() call")
            local nlvPath = h.root .. "/hall/NetworkLoadingView/NetworkLoadingView.lua"
            local nlvFile = io.open(nlvPath, "r")
            if not nlvFile then
                nlvPath = h.root .. "/hall/network/NetworkLoadingView.lua"
            else
                nlvFile:close()
            end
            local nlv = readAll40(nlvPath)
            assert(nlv:find("cc.DelayTime:create(22)", 1, true),
                h.name .. " NetworkLoadingView must include 22s auto-dismiss safeguard")
        end

        if h.name == "p_alt" then
            local tt = readAll40(h.root .. "/TTLuaHelps.lua")
            local rq = readAll40(h.root .. "/hall/network/Request.lua")
            assert(tt:find("local settled = false", 1, true)
                and rq:find("code == 408", 1, true),
                "p_alt TTLuaHelps & Request must guard HTTP timeout and clear loading on 408")
        end

        -- 核查核心子游戏（niuniu/paijiu/sangong/cds/shuiyu）已清零历史拼写破坏 Reheadonse / diheadlay
        for _, sub in ipairs({ "niuniu", "paijiu", "sangong", "cds", "shuiyu" }) do
            for _, prefix in ipairs({ "", "games/" }) do
                local p = h.root .. "/" .. prefix .. sub .. "/operator/UserInfoPlaneOperator.lua"
                local f = io.open(p, "r")
                if f then
                    local txt = f:read("*a")
                    f:close()
                    assert(not txt:find("Reheadonse", 1, true) and not txt:find("diheadlay", 1, true),
                        h.name .. "/" .. sub .. " UserInfoPlaneOperator must not contain Reheadonse/diheadlay typos")
                end
            end
        end
    end

    -- Runtime check: viewManager:setSceneScale 对 0 尺寸节点不得产生 Inf/NaN 或报错
    package.loaded["hall.tool.viewManager"] = nil
    local vmCls = require("hall.tool.viewManager")
    local vmInst = vmCls.new()
    local oldScene = SCENENOW
    local scaleCalled = false
    SCENENOW = { scene = { getContentSize = function() return { width = 1280, height = 720 } end } }
    vmInst:setSceneScale({
        getContentSize = function() return { width = 0, height = 0 } end,
        setScale = function() scaleCalled = true end,
    })
    assert(not scaleCalled, "viewManager:setSceneScale must skip zero-size scenes safely")
    SCENENOW = oldScene

    print("Wave 40 5-hall & subgame crash/leak elimination, getmoneyScene presets/preview & group_join smart paste/PIN reset checks passed")
end

-- 36. Wave 41: 五端 18 项崩溃/泄漏/协议缺陷清零 + Gift 转赠快捷预设与余额预览 + SettingLayer 一键静音与复制ID 回归校验
do
    local halls41 = {
        { name = "p_main", root = "client/platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets", tt = "TTLuaHelps.lua" },
        { name = "d_main", root = "client/desktop/main", tt = "src/TTLuaHelps.lua" },
        { name = "d_alt",  root = "client/desktop/alternate", tt = "src/TTLuaHelps.lua" },
        { name = "p_alt",  root = "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets", tt = "TTLuaHelps.lua" },
        { name = "p_out",  root = "client/platforms/outer/frameworks/runtime-src/proj.android-studio/app/src/main/assets", tt = "src/TTLuaHelps.lua" },
    }
    local function readAll41(path)
        local f = assert(io.open(path, "r"), "missing " .. path)
        local s = f:read("*a")
        f:close()
        return s
    end

    for _, h in ipairs(halls41) do
        local gu = readAll41(h.root .. "/hall/GameUpdate.lua")
        assert(gu:find('msgName == "exit"', 1, true),
            h.name .. " GameUpdate must guard onNodeEvent before releasing assetsManager")

        local pp = readAll41(h.root .. "/hall/network/PacketParser.lua")
        assert(not pp:find("TYPE.ULONG\n            local low = buf:readUInt()\n            local high = buf:readInt()", 1, true)
            and not pp:find("TYPE.ULONG\r\n            local low = buf:readUInt()\r\n            local high = buf:readInt()", 1, true),
            h.name .. " PacketParser TYPE.ULONG must decode high bits with readUInt()")

        local lv = readAll41(h.root .. "/hall/scene/group/customScrollView/listView.lua")
        assert(lv:find("self:stopCreateTimer()", 1, true)
            and lv:find("self.metaItem:clone()", 1, true)
            and lv:find("self.scrollView:removeChildByTag(index)", 1, true),
            h.name .. " listView must track timer and fix metaItem / scrollView typos")

        local gt = readAll41(h.root .. "/hall/GameTips.lua")
        assert(gt:find("scene:unscheduleUpdate()", 1, true),
            h.name .. " GameTips must unschedule update loop and guard nil Text_5")

        local sg = readAll41(h.root .. "/hall/ScoketGame.lua")
        assert(sg:find("if connectTimeTickScheduler then", 1, true),
            h.name .. " ScoketGame:scheduleHeartBeat must unschedule prior heartbeat timer")

        local tl = readAll41(h.root .. "/hall/tool/tip_layer.lua")
        assert(tl:find("tip.tipNode:release()", 1, true),
            h.name .. " tip_layer:onExit must release queued retained tipNodes")

        local tt = readAll41(h.root .. "/" .. h.tt)
        assert(not tt:find("io.output(file)", 1, true),
            h.name .. " TTLuaHelps must not corrupt stdout with io.output(file)")

        local ft = readAll41(h.root .. "/hall/FriendTable.lua")
        assert(ft:find("if timer then scheduler:unscheduleScriptEntry(timer)", 1, true),
            h.name .. " FriendTable must guard timer before unscheduleScriptEntry")

        local st = readAll41(h.root .. "/hall/settlement/settlement.lua")
        assert(st:find("if self.handle then", 1, true) and st:find("tolua.isnull(self.root)", 1, true),
            h.name .. " settlement must clean scheduler handle and guard root node")

        local lr = readAll41(h.root .. "/hall/login/LoginRegView.lua")
        assert(lr:find("self._registering", 1, true) and lr:find("请输入密码！", 1, true),
            h.name .. " LoginRegView must guard register double-submit and toast empty password")

        local gf = readAll41(h.root .. "/hall/scene/gift/Gift.lua")
        assert(gf:find('"btnGiftPreset"', 1, true)
            and gf:find('"btnGiftClear"', 1, true)
            and gf:find("updateGiftPreview", 1, true)
            and gf:find('"btnGiftRecent"', 1, true),
            h.name .. " Gift.lua must include quick presets, live balance preview, and recent recipient recall")

        local sl = readAll41(h.root .. "/hall/setting/SettingLayer.lua")
        assert(sl:find("function SettingLayer:toggleMuteAll()", 1, true)
            and sl:find("function SettingLayer:copyPlayerUid()", 1, true)
            and sl:find('"btnCopyUid"', 1, true)
            and sl:find('"btnMuteAll"', 1, true),
            h.name .. " SettingLayer must include one-tap mute all and one-tap copy Player ID")

        -- 核查核心子游戏 niuniu headSize 修复与 pdk sortForPlane 稀疏 table.remove 修复
        local nnPath = h.root .. "/niuniu/operator/UserInfoPlaneOperator.lua"
        local fNn = io.open(nnPath, "r")
        if not fNn then nnPath = h.root .. "/games/niuniu/operator/UserInfoPlaneOperator.lua" else fNn:close() end
        local nn = readAll41(nnPath)
        assert(nn:find("head:setContentSize(cc.size(headSize, headSize))", 1, true)
            and not nn:find("head:setContentSize(cc.size(size, size))", 1, true),
            h.name .. " niuniu UserInfoPlaneOperator must fix head:setContentSize(cc.size(headSize, headSize))")

        local pdkPath = h.root .. "/pdk/src/view/TableLayer.lua"
        local fPdk = io.open(pdkPath, "r")
        if not fPdk then pdkPath = h.root .. "/games/pdk/src/view/TableLayer.lua" else fPdk:close() end
        local pdk = readAll41(pdkPath)
        assert(not pdk:find("table.remove(tempArr,k)", 1, true),
            h.name .. " pdk TableLayer:sortForPlane must not call sparse table.remove(tempArr,k)")
    end

    -- Runtime check 1: SettingLayer:toggleMuteAll 完整静音与原音量记忆恢复 + copyPlayerUid 剪贴板调用
    local origUd = cc.UserDefault
    local origAudio = cc.SimpleAudioEngine
    local origSup = package.loaded["hall.support.SupportApi"]
    local udStore = { MusicVolume = 0.8, EffectsVolume = 0.6 }
    local audioState = { m = 0.8, e = 0.6 }
    cc.UserDefault = {
        getInstance = function()
            return {
                getFloatForKey = function(_, k) return udStore[k] or 0 end,
                setFloatForKey = function(_, k, v) udStore[k] = v end,
                flush = function() end,
            }
        end,
    }
    cc.SimpleAudioEngine = {
        getInstance = function()
            return {
                setMusicVolume = function(_, v) audioState.m = v end,
                setEffectsVolume = function(_, v) audioState.e = v end,
            }
        end,
    }
    local copiedVal = nil
    package.loaded["hall.support.SupportApi"] = {
        copyToClipboard = function(_, _, val) copiedVal = val; return true end,
    }
    package.loaded["hall.setting.SettingLayer"] = nil
    local SlCls = require("hall.setting.SettingLayer")
    local muteBtn = makeNode("ccui.Button", "btnMuteAll")
    muteBtn:setContentSize({ width = 116, height = 36 })
    local mPct, ePct = 80, 60
    local slInst = setmetatable({
        lastMusicVolume = 80,
        lastEffectVolume = 60,
        sliderMusic = { setPercent = function(_, v) mPct = v end },
        sliderEffect = { setPercent = function(_, v) ePct = v end },
        btnMuteAll = muteBtn,
    }, { __index = SlCls })
    MUSIC_ON, SOUND_ON = true, true
    USER_INFO = USER_INFO or {}
    USER_INFO.uid = 654321
    slInst:toggleMuteAll()
    assert(not MUSIC_ON and not SOUND_ON and audioState.m == 0 and audioState.e == 0 and mPct == 0 and ePct == 0 and muteBtn.titleText == "恢复声音",
        "SettingLayer:toggleMuteAll must mute both music and effects and flip caption")
    slInst:toggleMuteAll()
    assert(MUSIC_ON and SOUND_ON and math.abs(audioState.m - 0.8) < 0.01 and math.abs(audioState.e - 0.6) < 0.01 and mPct == 80 and ePct == 60 and muteBtn.titleText == "一键静音",
        "SettingLayer:toggleMuteAll must restore remembered volumes 80/60 and flip caption")
    assert(slInst:copyPlayerUid() == true and copiedVal == "654321",
        "SettingLayer:copyPlayerUid must copy USER_INFO.uid via SupportApi")
    cc.UserDefault = origUd
    cc.SimpleAudioEngine = origAudio
    package.loaded["hall.support.SupportApi"] = origSup

    print("Wave 41 5-hall & subgame 18-item crash/leak/wire fixes, Gift presets/preview/recent & SettingLayer mute-all/copy-UID checks passed")
end

-- 37. Wave 42 5-hall 20-group crash/leak/parity fixes + FamilyMainLayer table status/filter/refresh & phoneBind 60s countdown
;(function()
    local halls = {
        { name = "p_main", root = assets },
        { name = "d_main", root = "client/desktop/main" },
        { name = "d_alt",  root = "client/desktop/alternate" },
        { name = "p_alt",  root = "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets" },
        { name = "p_out",  root = "client/platforms/outer/frameworks/runtime-src/proj.android-studio/app/src/main/assets" },
    }
    local function readAll(p)
        local f = assert(io.open(p, "rb"), "missing file: " .. p)
        local c = f:read("*a")
        f:close()
        return c
    end

    for _, h in ipairs(halls) do
        local fml = readAll(h.root .. "/hall/familyCircle/FamilyMainLayer.lua")
        assert(fml:find('tostring(netData.returnCode)', 1, true), h.name .. ": FamilyMainLayer must compare tostring(netData.returnCode)")
        assert(fml:find("function FamilyMainLayer:initTableControlBar()", 1, true), h.name .. ": FamilyMainLayer missing initTableControlBar")
        assert(fml:find("function FamilyMainLayer:toggleOnlyJoinable()", 1, true), h.name .. ": FamilyMainLayer missing toggleOnlyJoinable")
        assert(fml:find("FAMILY_REFRESH_COOLDOWN_SEC", 1, true), h.name .. ": FamilyMainLayer missing refresh cooldown")

        local pb = readAll(h.root .. "/hall/phoneBind.lua")
        assert(pb:find('self.Text_1_0:setString("验证码")', 1, true), h.name .. ": phoneBind must fix CSB Text_1_0 label")
        assert(pb:find("function phoneBind:startSmsCountdown(", 1, true) and pb:find("function phoneBind:onExit()", 1, true),
            h.name .. ": phoneBind must implement 60s countdown & onExit cleanup")
        assert(pb:find("self._binding", 1, true) and pb:find("self._sendingCode", 1, true),
            h.name .. ": phoneBind must keep _binding/_sendingCode guards")

        local im = readAll(h.root .. "/hall/tool/utils/icon_mgr.lua")
        local pRemTex = assert(im:find("textureCache:removeTexture(icon)", 1, true), h.name .. ": icon_mgr missing removeTexture")
        local pRel = assert(im:find("icon:release()", 1, true), h.name .. ": icon_mgr missing release")
        assert(pRemTex < pRel, h.name .. ": icon_mgr must removeTexture BEFORE release to avoid UAF")

        local fss = readAll(h.root .. "/hall/tool/utils/fs.lua")
        assert(fss:find("local ok = file:write(content) ~= nil", 1, true), h.name .. ": fs.write must close FD on error")

        local gml = readAll(h.root .. "/hall/roomCommonUI/GameMsgLayer.lua")
        assert(not gml:find("scheduleUpdateWithPriorityLua", 1, true) and gml:find("function GameMsgLayer:onExit()", 1, true),
            h.name .. ": GameMsgLayer must remove dead scheduleUpdate and add onExit")

        local nv = readAll(h.root .. "/hall/NewViewBaseLayer.lua")
        assert(nv:find("if not frameHeight or frameHeight <= 0", 1, true), h.name .. ": NewViewBaseLayer must guard div-by-zero")

        local rl = readAll(h.root .. "/hall/record/RecordLayerInfo.lua")
        assert(rl:find("local cardImgId =", 1, true), h.name .. ": RecordLayerInfo must guard Paijiu nil concat")

        local lt = readAll(h.root .. "/hall/util/LMyTimer.lua")
        assert(lt:find("function LMyTimer:destroy()", 1, true), h.name .. ": LMyTimer must expose destroy()")

        local bijiOpPath = h.root .. ((h.name == "d_main" or h.name == "d_alt") and "/games/biji/operator/UserInfoPlaneOperator.lua" or "/biji/operator/UserInfoPlaneOperator.lua")
        local bijiOp = readAll(bijiOpPath)
        assert(not bijiOp:find("sp:retain", 1, true), h.name .. ": biji UserInfoPlaneOperator must not leak sp:retain")
        assert(not bijiOp:find('if file then file:close() end\r?\n%s*if fileErr == nil'), h.name .. ": biji UserInfoPlaneOperator must not seek closed file")
    end

    -- d_alt parity & FanSanPi + longhu100/shenshou100 checks
    local dAltGs = readAll("client/desktop/alternate/hall/gameScene.lua")
    assert(not dAltGs:find("-- require(HallServer_filePath):CLIENT_COMMAND_USER_INFO()", 1, true)
        and not dAltGs:find("if bm.netdisConnect then", 1, true),
        "d_alt gameScene.lua must restore CLIENT_COMMAND_USER_INFO and unconditional cliUserGameStatus")
    local fanMv = readAll("client/desktop/main/games/FanSanPi/view/MenjiroomView.lua")
    assert(not fanMv:find("btn_ready:retain()", 1, true) and not fanMv:find("seatProgressTimer:retain()", 1, true),
        "FanSanPi MenjiroomView must not leak retain()")
    local lhGs = readAll("client/desktop/main/games/longhu100/src/view/GameSceneView.lua")
    assert(not lhGs:find("for idx, timing in ipairs(self.timing)", 1, true) and lhGs:find("self:unscheduleUpdate()", 1, true),
        "longhu100 GameSceneView must reverse timing loop and unscheduleUpdate onExit")

    -- Runtime unit test A: icon_mgr calls removeTexture BEFORE release
    local origDir = cc.Director
    local callOrder = {}
    cc.Director = {
        getInstance = function()
            return {
                getTextureCache = function()
                    return {
                        addImage = function(_, p)
                            return {
                                _rc = 2,
                                retain = function(self) self._rc = self._rc + 1 end,
                                release = function(self) table.insert(callOrder, "release"); self._rc = self._rc - 1 end,
                                getReferenceCount = function(self) return self._rc end,
                            }
                        end,
                        removeTexture = function() table.insert(callOrder, "removeTexture") end,
                    }
                end,
            }
        end,
    }
    package.loaded["hall.tool.utils.icon_mgr"] = nil
    local imgr = require("hall.tool.utils.icon_mgr")
    imgr:get("test_icon")
    imgr.iconTb["test_icon"]._rc = 2
    imgr:remove("test_icon")
    assert(callOrder[1] == "removeTexture" and callOrder[2] == "release",
        "icon_mgr:remove must call removeTexture before release")
    callOrder = {}
    imgr:get("test_icon2")
    imgr.iconTb["test_icon2"]._rc = 2
    imgr:removeUnused()
    assert(callOrder[1] == "removeTexture" and callOrder[2] == "release",
        "icon_mgr:removeUnused must call removeTexture before release")
    cc.Director = origDir

    -- Runtime unit test B: fs.write closes FD even when write() returns nil
    local origIoOpen, origIoClose, origLfs = io.open, io.close, package.loaded["lfs"]
    local closedOnFail = false
    package.loaded["lfs"] = { attributes = function() return nil end }
    io.open = function()
        return { write = function() return nil end }
    end
    io.close = function() closedOnFail = true end
    local origFu = cc.FileUtils
    cc.FileUtils = { getInstance = function() return { getWritablePath = function() return "/tmp/" end } end }
    package.loaded["hall.tool.utils.fs"] = nil
    local fsMod = require("hall.tool.utils.fs")
    local wOk = fsMod.write("/tmp/w42_fail.bin", "abc")
    io.open, io.close, package.loaded["lfs"], cc.FileUtils = origIoOpen, origIoClose, origLfs, origFu
    assert(wOk == false and closedOnFail == true, "fs.write must return false AND close file handle on write error")

    -- Runtime unit test C: phoneBind trim/normalizePhone, strict validation, 60s countdown tick & onExit cleanup
    local schedCb, schedHandle, unscheduledHandle = nil, 7001, nil
    cc.Director = {
        getInstance = function()
            return {
                getScheduler = function()
                    return {
                        scheduleScriptFunc = function(_, cb) schedCb = cb; return schedHandle end,
                        unscheduleScriptEntry = function(_, h) unscheduledHandle = h end,
                    }
                end,
            }
        end,
    }
    local origCT = package.loaded["hall.tips.CommonTips"]
    local origFU = package.loaded["hall.familyCircle.FamilyUntils"]
    local origNV = package.loaded["hall.NewViewBaseLayer"]
    package.loaded["hall.tips.CommonTips"] = { showTips = function() end }
    package.loaded["hall.familyCircle.FamilyUntils"] = { SetCommTipLabel = function(_, s) return s end }
    package.loaded["hall.NewViewBaseLayer"] = { ctor = function() end }
    package.loaded["hall.phoneBind"] = nil
    local pbCls = require("hall.phoneBind")
    assert(pbCls.normalizePhone(" 138-0013 8000 ") == "13800138000", "phoneBind.normalizePhone must strip spaces/hyphens")
    assert(pbCls.trim("  123456 \t") == "123456", "phoneBind.trim must strip surrounding whitespace")
    local btnSend = makeNode("ccui.Button", "btnSendCode")
    btnSend:setContentSize({ width = 177, height = 67 })
    local lblCode = makeNode("ccui.Text", "Text_1_0")
    local phoneField = makeNode("ccui.TextField", "phoneFild")
    local rootNode = makeNode("ccui.Widget", "root")
    local pbInst = setmetatable({
        root = rootNode,
        btnSendCode = btnSend,
        Text_1_0 = lblCode,
        phoneFild = phoneField,
    }, { __index = pbCls })
    pbInst:ctor()
    assert(lblCode.text == "验证码", "phoneBind:ctor must fix Text_1_0 label to 验证码")
    assert(pbInst:checkPhone("-1234567890") == false, "phoneBind:checkPhone must reject negative number string")
    assert(pbInst:checkPhone("12345.67890") == false, "phoneBind:checkPhone must reject decimal string")
    assert(pbInst:checkPhone(" 138 0013-8000 ") == true and phoneField.text == "13800138000",
        "phoneBind:checkPhone must accept valid spaced mobile and write normalized digits back")
    pbInst:startSmsCountdown(2)
    assert(btnSend.enabled == false and pbInst._smsRemain == 2 and pbInst._smsMask.visible == true and pbInst._smsLabel.text == "2s 后重发",
        "phoneBind:startSmsCountdown must disable send button and show countdown overlay")
    schedCb()
    assert(pbInst._smsRemain == 1 and pbInst._smsLabel.text == "1s 后重发", "first tick must decrement to 1s")
    schedCb()
    assert(pbInst._smsRemain == 0 and btnSend.enabled == true and pbInst._smsMask.visible == false and unscheduledHandle == schedHandle,
        "final tick must re-enable btnSendCode, hide overlay, and unschedule timer")
    unscheduledHandle = nil
    pbInst:startSmsCountdown(60)
    pbInst:onExit()
    assert(unscheduledHandle == schedHandle and pbInst._smsTimer == nil and pbInst._smsRemain == 0,
        "phoneBind:onExit must clean up active SMS countdown scheduler")
    cc.Director = origDir
    package.loaded["hall.tips.CommonTips"] = origCT
    package.loaded["hall.familyCircle.FamilyUntils"] = origFU
    package.loaded["hall.NewViewBaseLayer"] = origNV

    -- Runtime unit test D: FamilyMainLayer table summary, only-joinable filter & 3s refresh cooldown
    local origFmlLoaded = package.loaded["hall.familyCircle.FamilyMainLayer"]
    local fmlSrc = readAll(assets .. "/hall/familyCircle/FamilyMainLayer.lua")
    local env = setmetatable({
        class = function(_, base)
            local c = {}
            c.__index = c
            if base then setmetatable(c, { __index = base }) end
            return c
        end,
        require = function(mod)
            if mod == "hall.familyCircle.levelList" then return { {}, {} } end
            if mod == "hall.familyCircle.GetGameName" or (type(mod) == "string" and mod:find("GetGameName", 1, true)) then
                return { isBidTable = function() return false end }
            end
            return {}
        end,
    }, { __index = _G })
    local fmlChunk = assert(load(fmlSrc, "FamilyMainLayer_w42", "t", env))
    local FmlCls = fmlChunk()
    local rootFml = makeNode("ccui.Widget", "root")
    local openNode = makeNode("ccui.Layout", "tbl_open")
    openNode.data = { flag = 2, config = { table_id = 1, isFlag = 0, table_info = { maxSeatCount = 4 }, user_list = { "u1", "u2" } } }
    local fullNode = makeNode("ccui.Layout", "tbl_full")
    fullNode.data = { flag = 2, config = { table_id = 2, isFlag = 0, table_info = { maxSeatCount = 4 }, user_list = { "u1", "u2", "u3", "u4" } } }
    local scrollMock = makeNode("ccui.ScrollView", "ScrollView_1")
    scrollMock:setContentSize({ width = 1000, height = 460 })
    scrollMock.getInnerContainerSize = function() return { width = 1000, height = 460 } end
    scrollMock.setInnerContainerSize = function() end
    scrollMock.getInnerContainerPosition = function() return { x = 0, y = 0 } end
    scrollMock.setInnerContainerPosition = function() end
    scrollMock:addChild(openNode)
    scrollMock:addChild(fullNode)
    openNode:setContentSize({ width = 342, height = 230 })
    fullNode:setContentSize({ width = 342, height = 230 })
    local sendCalls, tipCalls = 0, 0
    env.viewMgr = { showTip = function() tipCalls = tipCalls + 1 end }
    env.GetGameName = { isBidTable = function() return false end }
    env.table = setmetatable({ nums = function(t) return #t end }, { __index = table })
    local fmlInst = setmetatable({
        root = rootFml,
        ScrollView_1 = scrollMock,
        tableDatas = { openNode.data, fullNode.data },
        initScrollViewData = function() end,
        SendServer = function() sendCalls = sendCalls + 1 end,
    }, { __index = FmlCls })
    fmlInst:initTableControlBar()
    assert(fmlInst._lblTableSummary.text == "共 2 桌 · 1 桌可加入",
        "FamilyMainLayer summary must report 共 2 桌 · 1 桌可加入, got: " .. tostring(fmlInst._lblTableSummary.text))
    fmlInst:toggleOnlyJoinable()
    assert(fmlInst._onlyJoinable == true and openNode.visible == true and fullNode.visible == false,
        "FamilyMainLayer toggleOnlyJoinable must hide full table and keep open table visible")
    assert(fmlInst._btnFilterJoinable.titleText == "✓ 仅看可加入", "active filter button must display check mark")
    assert(fmlInst:onClickRefreshTables() == true and sendCalls == 1, "first refresh tap must invoke SendServer(0)")
    assert(fmlInst:onClickRefreshTables() == false and sendCalls == 1 and tipCalls == 1,
        "rapid second refresh tap within 3s must be throttled with tip")
    package.loaded["hall.familyCircle.FamilyMainLayer"] = origFmlLoaded

    print("Wave 42 5-hall 20-group crash/leak/parity fixes, FamilyMainLayer table status/filter/refresh & phoneBind 60s countdown checks passed")
end)()

-- Section 38: Wave 43 5-hall bug fixes (PacketParser/PacketBuilder ULONG+STRING+ENDIAN, PokerCard2/cuopai/BiJi/giveScene/BusinessCard/InhandCardMgr/FamilyMainLayer/phoneBind) & FamilyClickEnterRoom + DisbandLayer UX upgrades
;(function()
    local function readAll(path)
        local f = assert(io.open(path, "rb"), "cannot open " .. tostring(path))
        local c = f:read("*a")
        f:close()
        return c
    end
    local hallsW43 = {
        assets,
        "client/desktop/main",
        "client/desktop/alternate",
        "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets",
        "client/platforms/outer/frameworks/runtime-src/proj.android-studio/app/src/main/assets",
    }

    -- 1. Static 5-hall parity & safety contracts
    for _, h in ipairs(hallsW43) do
        local fml = readAll(h .. "/hall/familyCircle/FamilyMainLayer.lua")
        local colCount = 0
        for _ in fml:gmatch("local col = 2") do colCount = colCount + 1 end
        assert(colCount == 1, "FamilyMainLayer must not have duplicate local col = 2: " .. h)
        assert(fml:find("if self._onlyJoinable then\n                self:setTableNodesPos(false)", 1, true)
                or fml:find("if self._onlyJoinable then\r\n                self:setTableNodesPos(false)", 1, true),
            "FamilyMainLayer setTableUserImg must re-layout when _onlyJoinable is active: " .. h)
        assert(fml:find("local netData = (event and event.netData) or {}", 1, true),
            "FamilyMainLayer joincallback must guard event.netData: " .. h)

        local pbSrc = readAll(h .. "/hall/phoneBind.lua")
        assert(pbSrc:find("self:checkPhone(rawPhone)", 1, true)
                and not pbSrc:find("self:checkPhone(phone)", 1, true),
            "phoneBind must pass rawPhone into checkPhone so formatted input writes back: " .. h)
        assert(pbSrc:find("phoneBind.super.onExit", 1, true),
            "phoneBind:onExit must invoke super.onExit: " .. h)

        local ppSrc = readAll(h .. "/hall/network/PacketParser.lua")
        local bldSrc = readAll(h .. "/hall/network/PacketBuilder.lua")
        assert(not ppSrc:find("ENDIAN_LITTLE", 1, true) and not bldSrc:find("ENDIAN_LITTLE", 1, true),
            "PacketParser & PacketBuilder must use ENDIAN_BIG across all 5 halls: " .. h)
        assert(ppSrc:find("if len == 0 then", 1, true),
            "PacketParser TYPE.STRING must guard len == 0 against underflow: " .. h)
        assert(bldSrc:find("math.floor(val / 2^32)", 1, true) and bldSrc:find("buf:writeUInt(high)", 1, true),
            "PacketBuilder TYPE.ULONG must floor high bits and writeUInt(high): " .. h)

        local giveSrc = readAll(h .. "/hall/scene/give/giveScene.lua")
        assert(giveSrc:find("onFailure = function()", 1, true)
                and not giveSrc:find("onFailure = not PURE_JAVA_HALL and function()", 1, true),
            "giveScene onFailure must always unlock self.submitting even in PURE_JAVA_HALL: " .. h)

        local bcSrc = readAll(h .. "/hall/BusinessCard/BusinessCard.lua")
        assert(bcSrc:find("ShareLayer:addTo%(SCENENOW%.scene,%s*9999999%)")
                and not bcSrc:find("ShareLayer:onClickBtnToFriend()", 1, true),
            "BusinessCard must mount ShareLayer cleanly across all 5 halls: " .. h)

        local ihSrc = readAll(h .. "/hall/2DMahjongCard/InhandCardMgr.lua")
        assert(ihSrc:find("for idx = #chids, 1, -1 do", 1, true),
            "InhandCardMgr must iterate in reverse when calling table.remove: " .. h)

        local bijiCard = readAll((h:find("desktop", 1, true) and (h .. "/games/biji/PokerCard2.lua") or (h .. "/biji/PokerCard2.lua")))
        assert(bijiCard:find("function PokerCard:releaseRetained_()", 1, true),
            "biji/PokerCard2.lua must release retained C++ objects in onCleanup/dispose: " .. h)

        local bijiScene = readAll((h:find("desktop", 1, true) and (h .. "/games/biji/view/BiJiRoomScene.lua") or (h .. "/biji/view/BiJiRoomScene.lua")))
        assert(bijiScene:find("function BiJiRoomScene:onExit()", 1, true)
                and bijiScene:find("if not file then return end", 1, true),
            "BiJiRoomScene must define onExit() cleanup and nil-safe modifyConfig(): " .. h)

        local fceSrc = readAll(h .. "/hall/familyCircle/FamilyClickEnterRoom.lua")
        assert(fceSrc:find("panelSeatStatusBadge", 1, true) and fceSrc:find("btnCopyRoomCode", 1, true)
                and fceSrc:find("DISBAND_CONFIRM_WINDOW_SEC", 1, true),
            "FamilyClickEnterRoom UX #1 upgrade must be present in all 5 halls: " .. h)

        local dlSrc = readAll(h .. "/hall/tips/DisbandLayer.lua")
        assert(dlSrc:find("秒后自动同意解散", 1, true) and dlSrc:find("panelVoteSummary", 1, true)
                and dlSrc:find("panelCountdownFill", 1, true),
            "DisbandLayer UX #2 upgrade must be present in all 5 halls: " .. h)
    end

    -- 2. Runtime unit test A: PacketBuilder + PacketParser 64-bit ULONG (>= 2^63) & len=0 STRING
    do
        local TYPE = { UBYTE = 1, BYTE = 2, INT = 3, UINT = 4, SHORT = 5, USHORT = 6, LONG = 7, ULONG = 8, STRING = 9, STRINGBYTES = 10, ARRAY = 11 }
        local function makeMockBuf()
            local store = {}
            local pos = 1
            local b = {}
            function b:getPos() return pos end
            function b:setPos(p) pos = p; return self end
            function b:getLen() return #store end
            function b:getAvailable() return #store - pos + 1 end
            function b:writeByte(v) store[pos] = math.floor(v) & 0xFF; pos = pos + 1; return self end
            function b:readByte() local v = store[pos] or 0; pos = pos + 1; return v end
            function b:writeUShort(v)
                v = math.floor(v) & 0xFFFF
                self:writeByte((v >> 8) & 0xFF); self:writeByte(v & 0xFF); return self
            end
            function b:writeInt(v)
                v = math.floor(v)
                if v < 0 then v = v + 2^32 end
                return self:writeUInt(v)
            end
            function b:writeUInt(v)
                v = math.floor(v)
                self:writeByte((v >> 24) & 0xFF); self:writeByte((v >> 16) & 0xFF)
                self:writeByte((v >> 8) & 0xFF); self:writeByte(v & 0xFF); return self
            end
            function b:readUInt()
                local v = (self:readByte() << 24) | (self:readByte() << 16) | (self:readByte() << 8) | self:readByte()
                return v
            end
            function b:readInt()
                local u = self:readUInt()
                if u >= 2^31 then return u - 2^32 end
                return u
            end
            function b:writeStringBytes(s)
                s = tostring(s or "")
                for i = 1, #s do self:writeByte(s:byte(i)) end
                return self
            end
            function b:readStringBytes(n)
                local out = {}
                for i = 1, n do out[i] = string.char(self:readByte()) end
                return table.concat(out)
            end
            return b
        end
        local netEnv = setmetatable({
            import = function() return TYPE end,
            class = function(_) local c = {}; c.__index = c; c.new = function(...) local o = setmetatable({}, c); if o.ctor then o:ctor(...) end; return o end; return c end,
            bm = { Logger = { new = function() return { enabled = function(s) return s end } end } },
            device = { platform = "mac" },
            printf = function() end,
            cc = { utils = { ByteArray = { ENDIAN_BIG = 1, new = function() return makeMockBuf() end, toString = function() return "" end } } },
        }, { __index = _G })
        local ParserCls = assert(load(readAll(assets .. "/hall/network/PacketParser.lua"), "PacketParser_w43", "t", netEnv))()
        local BuilderCls = assert(load(readAll(assets .. "/hall/network/PacketBuilder.lua"), "PacketBuilder_w43", "t", netEnv))()
        local cfg = {
            [0x9001] = {
                fmt = {
                    { name = "bigUlong", type = TYPE.ULONG },
                    { name = "emptyStr", type = TYPE.STRING },
                },
            },
        }
        -- High 32-bit >= 2^31 (0x80000001 * 2^32 + 42) would turn negative under signed readInt/writeInt
        local testHigh = 2147483649
        local testLow = 42
        local expectedVal = testHigh * 2^32 + testLow
        local bld = BuilderCls.new(0x9001, cfg[0x9001], "test", true)
        bld:setParameter("bigUlong", expectedVal)
        bld:setParameter("emptyStr", "")
        local wire = bld:build()
        local parser = ParserCls.new(cfg, "test", true)
        local parsed = parser:parsePacket_(wire)
        assert(parsed and parsed.bigUlong == expectedVal,
            "PacketBuilder/PacketParser must preserve unsigned 64-bit ULONG >= 2^63, got: " .. tostring(parsed and parsed.bigUlong))
        -- Also test raw len == 0 STRING directly via readData_ (without rewinding into len field)
        local zBuf = makeMockBuf()
        zBuf:writeUInt(0)
        zBuf:setPos(1)
        local zStr = parser:readData_({}, zBuf, TYPE.STRING, {})
        assert(zStr == "" and zBuf:getPos() == 5,
            "PacketParser TYPE.STRING len==0 must return empty string without buffer underflow")
    end

    -- 3. Runtime unit test B: FamilyClickEnterRoom UX #1 (seat stats, copy room code, 2-step disband, full-table lock)
    do
        local tipsShown, copiedVal, removedTid, createCalls = {}, nil, nil, 0
        local fceEnv = setmetatable({
            class = function(_, base)
                local c = {}; c.__index = c
                if base then c.super = base; setmetatable(c, { __index = base }) end
                return c
            end,
            require = function(mod)
                if mod == "hall.NewViewBaseLayer" then return { ctor = function() end } end
                if mod == "hall.familyCircle.FamilyData" then return {} end
                if mod == "hall.familyCircle.GetGameName" then return { getName = function() return "房卡牛牛" end } end
                if mod == "hall.support.SupportApi" then return { copyToClipboard = function(title, toast, val) copiedVal = val; return true end } end
                if mod == "hall.HallServer" then return { CLIENT_REMOVE_GROUP = function(_, tid) removedTid = tid end } end
                if mod == "hall.GameCommon" then return { getUserHead = function() end } end
                if mod == "hall.Theme" then return { color = {} } end
                return {}
            end,
            ReqMgr = { addHandle = function() end, delHandle = function() end },
            viewMgr = { showTip = function(_, p) tipsShown[#tipsShown + 1] = p.text end },
            USER_INFO = { uid = 1001 },
            tolua = { isnull = function() return false end },
            handler = function(o, fn) return function(...) return fn(o, ...) end end,
            display = { newTTFLabel = function() local l = makeNode("cc.Label", "desc"); l:setContentSize({ width = 800, height = 28 }); return l end },
        }, { __index = _G })
        local FceCls = assert(load(readAll(assets .. "/hall/familyCircle/FamilyClickEnterRoom.lua"), "FamilyClickEnterRoom_w43", "t", fceEnv))()
        local gameDataOpen = {
            flag = 2,
            config = {
                id = 1, level = 302, table_id = 777, m_strInviteCode = "654321", isFlag = 0, currRound = 2,
                table_info = { maxSeatCount = 6, round = 8, joinGamePoint = 0, readyPoint = 0 },
                user_list = { { uid = 1001 }, { uid = 1002 }, { uid = 1002 } }, -- duplicate uid should dedupe to 2
            },
        }
        assert(FceCls.extractRoomCode(gameDataOpen) == "654321", "extractRoomCode must extract m_strInviteCode")
        assert(FceCls.countUniquePlayers(gameDataOpen.config.user_list) == 2, "countUniquePlayers must dedupe by uid")

        local panelInfo = makeNode("ccui.Layout", "Panel_info")
        local btnSure = makeNode("ccui.ImageView", "btnSure")
        local sureLbl = makeNode("ccui.Text", "title_txt_0"); sureLbl:setString("进 入"); btnSure:addChild(sureLbl)
        local btnDis = makeNode("ccui.ImageView", "btn_dissolution")
        local disLbl = makeNode("ccui.Text", "title_txt_0"); disLbl:setString("解 散"); btnDis:addChild(disLbl)
        local parentMock = { CreateGameTable = function() createCalls = createCalls + 1 end }
        local removedSelf = false
        local inst = setmetatable({
            param = { game_data = gameDataOpen, table_data = {} },
            parent = parentMock,
            flag = 2,
            number = 6,
            table_id = 777,
            _canWatch = true,
            Panel_info = panelInfo,
            btnSure = btnSure,
            btn_dissolution = btnDis,
            removeSelf = function() removedSelf = true end,
        }, { __index = FceCls })
        inst:initDetailWidgets()
        inst:refreshDetailWidgets()
        assert(inst._lblSeatStatus.text == "进行中 第2/8局 · 在座 2/6",
            "open table status text mismatch: " .. tostring(inst._lblSeatStatus.text))
        assert(inst._lblRoomCode.text == "房号: 654321" and inst._copyRoomBg.visible == true,
            "room code label & copy button must be visible")
        assert(inst:copyRoomCode() == true and copiedVal == "654321" and inst._btnCopyRoomCode.titleText == "✓ 已复制",
            "copyRoomCode must copy 654321 and update button caption")
        -- 2-step disband confirmation
        assert(inst:onClick_dissolution() == false and removedTid == nil and disLbl.text == "确认解散?",
            "1st disband tap must arm without invoking CLIENT_REMOVE_GROUP")
        assert(inst:onClick_dissolution() == true and removedTid == 777 and removedSelf == true,
            "2nd disband tap within 5s must invoke CLIENT_REMOVE_GROUP(777)")
        -- Full table lock
        gameDataOpen.config.isFlag = 1
        inst:refreshDetailWidgets()
        assert(inst:isTableFull() == true and sureLbl.text == "已满员" and btnSure.opacity == 135,
            "full table must visually lock btnSure")
        assert(inst:onClickEnterRoom() == false and createCalls == 0,
            "clicking btnSure on full table must not invoke CreateGameTable")
        gameDataOpen.config.isFlag = 0
        inst._joining = false
        assert(inst:onClickEnterRoom() == true and createCalls == 1, "open table join must call CreateGameTable once")
        assert(inst:onClickEnterRoom() == false and createCalls == 1, "double tap while _joining must be blocked")
    end

    -- 4. Runtime unit test C: DisbandLayer UX #2 (unit fix, live tally, exChangeState update, vote-lock, urgency bar)
    do
        local agreeCalls, rejectCalls = 0, 0
        local dlEnv = setmetatable({
            class = function(_, base)
                local c = {}; c.__index = c
                if base then c.super = base; setmetatable(c, { __index = base }) end
                return c
            end,
            require = function(mod)
                if mod == "hall.ViewBaseLayer" then return { ctor = function() end } end
                if mod == "hall.GameCommon" then return { getUserHead = function() end } end
                return {}
            end,
            USER_INFO = { uid = 2002 },
            tolua = { isnull = function() return false end },
            handler = function(o, fn) return function(...) return fn(o, ...) end end,
            dump = function() end,
        }, { __index = _G })
        local DlCls = assert(load(readAll(assets .. "/hall/tips/DisbandLayer.lua"), "DisbandLayer_w43", "t", dlEnv))()
        local content = makeNode("ccui.Layout", "content")
        local txtDes = makeNode("ccui.Text", "txtDes"); txtDes:setString("后自动同意解散")
        local secondTxt = makeNode("ccui.Text", "secondTxt"); secondTxt:setString("180")
        local btnAgree = makeNode("ccui.Button", "btnAgree")
        local btnReject = makeNode("ccui.Button", "btnReject")
        local user1 = makeNode("ccui.Layout", "user1")
        local st1 = makeNode("ccui.Text", "stateTxt"); user1:addChild(st1)
        local dlInst = setmetatable({
            content = content,
            txtDes = txtDes,
            secondTxt = secondTxt,
            btnAgree = btnAgree,
            btnReject = btnReject,
            user1 = user1,
            user2 = makeNode("ccui.Layout", "user2"),
            userData = {
                times = 60,
                userLst = {
                    { userId = 2001, userName = "张三", state = 3 },
                    { userId = 2002, userName = "李四", state = 2 },
                    { userId = 2003, userName = "王五", state = 2 },
                },
                callBackSure = function() agreeCalls = agreeCalls + 1 end,
                callBackReject = function() rejectCalls = rejectCalls + 1 end,
            },
            _maxTimes = 60,
            _voted = false,
        }, { __index = DlCls })
        dlInst:initUxEnhancements()
        assert(txtDes.text == "秒后自动同意解散", "DisbandLayer must fix missing 秒 unit in txtDes")
        local stats, sumText = dlInst:refreshVoteSummary()
        assert(stats.agreed == 1 and stats.pending == 2 and sumText:find("【张三】发起解散", 1, true)
                and sumText:find("已同意 1/3 人", 1, true),
            "initial vote summary mismatch: " .. tostring(sumText))
        -- Peer agrees via exChangeState: must mutate v.state and refresh summary
        dlInst:exChangeState({ userId = 2003, state = 1 })
        assert(dlInst.userData.userLst[3].state == 1 and dlInst._lblVoteSummary.text:find("已同意 2/3 人", 1, true),
            "exChangeState must update v.state and refresh live tally")
        -- Instant vote-lock on agree
        assert(dlInst:onClickBtnAgree() == true and agreeCalls == 1 and dlInst._voted == true
                and btnAgree.enabled == false and dlInst._lblSelfVoteStatus.visible == true,
            "1st agree tap must lock buttons and show self-vote status")
        assert(dlInst:onClickBtnAgree() == false and agreeCalls == 1,
            "2nd agree tap after vote-lock must be ignored")
        -- Countdown visual urgency at <= 15s
        local ratioNormal, urgentNormal = dlInst:updateCountdownVisual(30)
        local ratioLow, urgentLow = dlInst:updateCountdownVisual(12)
        assert(math.abs(ratioNormal - 0.5) < 0.01 and urgentNormal == false, "30/60s must be 50% and non-urgent")
        assert(math.abs(ratioLow - 0.2) < 0.01 and urgentLow == true
                and dlInst._countdownFill.bgColor.r == 236 and secondTxt.textColor.r == 236,
            "<= 15s countdown must switch bar & text to urgent crimson")
    end

    -- 5. Runtime unit test D: FamilyMainLayer tall-table (height=260) visWidth must NOT be half-clipped
    do
        local fmlEnv = setmetatable({
            class = function(_, base)
                local c = {}; c.__index = c
                if base then setmetatable(c, { __index = base }) end
                return c
            end,
            require = function(mod)
                if mod == "hall.familyCircle.levelList" then return { {}, {} } end
                if mod == "hall.familyCircle.GetGameName" or (type(mod) == "string" and mod:find("GetGameName", 1, true)) then
                    return { isBidTable = function() return false end }
                end
                return {}
            end,
        }, { __index = _G })
        local FmlCls = assert(load(readAll(assets .. "/hall/familyCircle/FamilyMainLayer.lua"), "FamilyMainLayer_w43_tall", "t", fmlEnv))()
        local lastInnerW = 0
        local scrollTall = makeNode("ccui.ScrollView", "ScrollView_1")
        scrollTall:setContentSize({ width = 600, height = 460 })
        scrollTall.getInnerContainerSize = function() return { width = 600, height = 460 } end
        scrollTall.setInnerContainerSize = function(_, sz) lastInnerW = sz.width end
        scrollTall.getInnerContainerPosition = function() return { x = 0, y = 0 } end
        scrollTall.setInnerContainerPosition = function() end
        for i = 1, 4 do
            local n = makeNode("ccui.Layout", "tall_" .. i)
            n:setContentSize({ width = 342, height = 260 }) -- tall table (> 230) => col must stay 1
            n.data = { flag = 2, config = { table_id = i, isFlag = 0, level = 302, table_info = { maxSeatCount = 4 }, user_list = {} } }
            scrollTall:addChild(n)
        end
        fmlEnv.GetGameName = { isBidTable = function() return false end }
        fmlEnv.table = setmetatable({ nums = function(t) return #t end }, { __index = table })
        local instTall = setmetatable({
            ScrollView_1 = scrollTall,
            tableDatas = {},
            initScrollViewData = function() end,
        }, { __index = FmlCls })
        instTall:setTableNodesPos(false)
        assert(lastInnerW == 4 * 342,
            "tall tables (height>230) must use col=1 full inner width (1368), got: " .. tostring(lastInnerW))
    end

    print("Wave 43 5-hall 19-group fixes, PacketBuilder/Parser ULONG+STRING, FamilyClickEnterRoom UX #1, DisbandLayer UX #2 & tall-table layout checks passed")
end)()

-- ==================== Section 39: Wave 44 5-Hall Regressions/Systemic Fixes + FamilyMember UX #1 + RecordLayerInfo UX #2 ====================
;(function()
    local function readAll(path)
        local f = assert(io.open(path, "rb"), "missing file: " .. path)
        local s = f:read("*a")
        f:close()
        return s
    end

    local fiveHalls = {
        { name = "p_main", root = assets, isDesktop = false },
        { name = "d_main", root = "client/desktop/main", isDesktop = true },
        { name = "d_alt",  root = "client/desktop/alternate", isDesktop = true },
        { name = "p_alt",  root = "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets", isDesktop = false },
        { name = "p_out",  root = "client/platforms/outer/frameworks/runtime-src/proj.android-studio/app/src/main/assets", isDesktop = false },
    }

    -- 1. Static 5-hall verification for W43-1..W43-6, BUG-1..BUG-9, UX #1 & UX #2
    for _, h in ipairs(fiveHalls) do
        local fce = readAll(h.root .. "/hall/familyCircle/FamilyClickEnterRoom.lua")
        assert(fce:find('pcall(sup.copyToClipboard, "牌桌房号"', 1, true)
            and fce:find("gs.copyToClipboard", 1, true)
            and fce:find("if ownerUid ~= nil and ownerUid == myUid then", 1, true)
            and fce:find("FamilyClickEnterRoom.super.onExit(self)", 1, true),
            h.name .. " FamilyClickEnterRoom must apply W43-1/W43-6 fixes")

        local bijiPfx = h.isDesktop and "/games/biji" or "/biji"
        local pc2 = readAll(h.root .. bijiPfx .. "/PokerCard2.lua")
        assert(pc2:find("self:setNodeEventEnabled(true)", 1, true)
            and pc2:find("self.frontBatch_ ~= self", 1, true),
            h.name .. " biji PokerCard2 must apply W43-2 fixes")

        local bjs = readAll(h.root .. bijiPfx .. "/view/BiJiRoomScene.lua")
        assert(bjs:find("self._bijiCsbNode = BIJI_GAME_SCENE", 1, true)
            and bjs:find("if BIJI_GAME_SCENE == self._bijiCsbNode", 1, true),
            h.name .. " BiJiRoomScene must apply W43-3 _bijiCsbNode cleanup")

        local pb = readAll(h.root .. "/hall/network/PacketBuilder.lua")
        local pp = readAll(h.root .. "/hall/network/PacketParser.lua")
        assert(pb:find('val = (val ~= nil) and tostring(val) or ""', 1, true)
            and pb:find("buf:writeInt(15)", 1, true)
            and pp:find("local len = 0\n        local contentFmt = thisFmt.fmt", 1, true)
                or pp:find("local len = 0\r\n        local contentFmt = thisFmt.fmt", 1, true),
            h.name .. " PacketBuilder/PacketParser must apply W43-4 fixes")

        local enc = readAll(h.root .. "/hall/network/Encrypt.lua")
        assert(enc:find("checkcode = checkcode % 256", 1, true)
            and not enc:find("ENDIAN_LITTLE", 1, true)
            and enc:find("packet:getLen() - 18", 1, true),
            h.name .. " Encrypt.lua must use ENDIAN_BIG, getLen()-18, and % 256")

        local fn = readAll(h.root .. "/hall/familyCircle/FamilyNews.lua")
        assert(fn:find("CocosUtil:Bind(self.BtnAgree , self , list_data.playerId , list_data.groupId , 5)", 1, true)
            and fn:find('isInvite and "invite" or "join"', 1, true)
            and not fn:find('"时间点"', 1, true),
            h.name .. " FamilyNews must apply BUG-3 invite msgType=5 & stale list fixes")

        local csd = readAll(h.root .. "/hall/view/clubView/clubSendData.lua")
        local fd = readAll(h.root .. "/hall/familyCircle/FamilyData.lua")
        assert(csd:find("onUncertain = function()", 1, true)
            and csd:find('callback(-1, nil, "参数异常")', 1, true)
            and fd:find("local function callback(returnCode, data, errMsg)", 1, true),
            h.name .. " clubSendData/FamilyData must apply BUG-4 anti-deadlock & errMsg fixes")

        local fm = readAll(h.root .. "/hall/familyCircle/FamilyMember.lua")
        assert(fm:find("function FamilyMember.classifyRole", 1, true)
            and fm:find("function FamilyMember:initMemberToolbar()", 1, true)
            and fm:find("self:InitGame(1, searchUid)", 1, true)
            and fm:find("self:InitGame(page, self.searchUid)", 1, true),
            h.name .. " FamilyMember must include Wave 44 UX #1 toolbar & search page=1 fix")

        local rli = readAll(h.root .. "/hall/record/RecordLayerInfo.lua")
        assert(rli:find("function RecordLayerInfo.computeSessionSummary", 1, true)
            and rli:find("function RecordLayerInfo:initRecordToolbar()", 1, true)
            and rli:find("itemNode.Panel_members:setPosition(595, 11)", 1, true)
            and rli:find("if tolua and tolua.isnull and tolua.isnull(self) then return end", 1, true),
            h.name .. " RecordLayerInfo must include Wave 44 UX #2 toolbar, Panel_members parity & resultZJ guard")
    end

    -- 2. Runtime test A: EncryptBuffer / DecryptBuffer round-trip with byte sum > 255 under ENDIAN_BIG
    do
        local function makeByteArray(endian)
            local ba = { _bytes = {}, _pos = 1, _endian = endian }
            function ba:setPos(p) self._pos = p end
            function ba:getLen() return #self._bytes end
            function ba:writeRawByte(b) self._bytes[self._pos] = b; self._pos = self._pos + 1 end
            function ba:readRawByte() local b = self._bytes[self._pos] or 0; self._pos = self._pos + 1; return b end
            function ba:writeByte(b) self._bytes[self._pos] = (b % 256); self._pos = self._pos + 1 end
            function ba:readByte() local b = self._bytes[self._pos] or 0; self._pos = self._pos + 1; return b end
            return ba
        end
        local encEnv = setmetatable({
            cc = { utils = { ByteArray = { ENDIAN_BIG = "BIG", ENDIAN_LITTLE = "LITTLE", new = function(e) return makeByteArray(e) end } } },
        }, { __index = _G })
        local Enc = assert(load(readAll(assets .. "/hall/network/Encrypt.lua"), "Encrypt_w44", "t", encEnv))()
        local pkt = makeByteArray("BIG")
        for i = 1, 18 do pkt:writeByte(0) end
        local payload = { 200, 200, 100, 50 } -- sum = 550 (> 255!)
        for _, b in ipairs(payload) do pkt:writeByte(b) end
        local encrypted = Enc:EncryptBuffer(pkt)
        assert(encrypted._endian == "BIG", "EncryptBuffer must return ENDIAN_BIG ByteArray")
        encrypted:setPos(18)
        local csum = encrypted:readByte()
        assert(csum == (256 - (550 % 256)), "EncryptBuffer checksum for sum=550 must equal 256 - (550 % 256)")
        local decrypted = Enc:DecryptBuffer(encrypted)
        assert(decrypted._endian == "BIG", "DecryptBuffer must return ENDIAN_BIG ByteArray")
        decrypted:setPos(19)
        for i, expected in ipairs(payload) do
            assert(decrypted:readByte() == expected, "DecryptBuffer byte " .. i .. " mismatch after round-trip")
        end
    end

    -- 3. Runtime test B: FamilyClickEnterRoom fallback to GameSetting:copyToClipboard when SupportApi returns false
    do
        local gsCopied = nil
        local fceEnv = setmetatable({
            class = function(_, base) local c = {}; c.__index = c; if base then c.super = base; setmetatable(c, { __index = base }) end; return c end,
            require = function(mod)
                if mod == "hall.NewViewBaseLayer" then return { ctor = function() end } end
                if mod == "hall.support.SupportApi" then return { copyToClipboard = function() return false end } end
                if mod == "hall.GameSetting" then return { copyToClipboard = function(_, v) gsCopied = v; return true end } end
                return {}
            end,
            GameSetting_filePath = "hall.GameSetting",
            ReqMgr = { addHandle = function() end, delHandle = function() end },
            viewMgr = { showTip = function() end },
            tolua = { isnull = function() return false end },
            handler = function(o, fn) return function(...) return fn(o, ...) end end,
        }, { __index = _G })
        local FceCls = assert(load(readAll(assets .. "/hall/familyCircle/FamilyClickEnterRoom.lua"), "FCE_w44_fb", "t", fceEnv))()
        local inst = setmetatable({ _roomCode = "987654" }, { __index = FceCls })
        assert(inst:copyRoomCode() == true and gsCopied == "987654",
            "FamilyClickEnterRoom:copyRoomCode must fall back to GameSetting:copyToClipboard")
    end

    -- 4. Runtime test C: PokerCard2 setNodeEventEnabled(true), repeat flip() release, and safe onCleanup()
    do
        local releasedCount, nodeEventSelf = 0, false
        local function makeStubObj(tag)
            local o = { _tag = tag, _parent = nil, _retained = 0 }
            function o:retain() self._retained = self._retained + 1 end
            function o:release() releasedCount = releasedCount + 1; self._retained = self._retained - 1 end
            function o:pos() return self end
            function o:addTo(p) self._parent = p; return self end
            function o:getParent() return self._parent end
            function o:removeFromParent() self._parent = nil end
            function o:setPosition() end
            function o:setScale() return self end
            function o:addNodeEventListener() end
            function o:setNodeEventEnabled(v) if self._tag == "self" then nodeEventSelf = v end end
            function o:runAction() end
            function o:unscheduleUpdate() end
            function o:removeAllNodeEventListeners() end
            return o
        end
        local pcEnv = setmetatable({
            class = function(_, ctorFn)
                local c = {}; c.__index = c
                function c.new(...)
                    local o = ctorFn and ctorFn(...) or {}
                    setmetatable(o, c)
                    if o.ctor then o:ctor(...) end
                    return o
                end
                return c
            end,
            display = {
                newNode = function() return makeStubObj("self") end,
                newSprite = function() return makeStubObj("spr") end,
            },
            cc = {
                PACKAGE_NAME = "framework",
                NODE_ENTER_FRAME_EVENT = "enterFrame",
                DelayTime = { create = function() return makeStubObj("act") end },
                OrbitCamera = { create = function() return makeStubObj("act") end },
                CallFunc = { create = function() return makeStubObj("act") end },
                Sequence = { create = function() return makeStubObj("seq") end },
            },
            require = function(mod)
                if mod == "framework.scheduler" then return { unscheduleGlobal = function() end } end
                return {}
            end,
            scheduler = { unscheduleGlobal = function() end },
            tolua = { isnull = function(x) return x == nil end },
            handler = function(o, fn) return function(...) return fn(o, ...) end end,
            dump = function() end,
        }, { __index = _G })
        local PokerCard2 = assert(load(readAll(assets .. "/biji/PokerCard2.lua"), "PokerCard2_w44", "t", pcEnv))()
        local card = PokerCard2.new()
        assert(nodeEventSelf == true, "PokerCard2:ctor must call self:setNodeEventEnabled(true)")
        card:flip()
        local firstBack, firstFront = card.flipBackAction_, card.flipFrontAction_
        card:flip()
        assert(firstBack._retained == 0 and firstFront._retained == 0,
            "PokerCard2:flip must release previously retained flip actions before re-retaining")
        card:dispose()
        card:onCleanup() -- must not crash when frontBatch_ is already nil
        assert(releasedCount >= 6, "PokerCard2 must release all retained objects cleanly")
    end

    -- 5. Runtime test D: FamilyMember UX #1 (role stats, filter chips, reset search, 3s refresh throttle)
    do
        local reqCalls, tips = {}, {}
        local nowSec = 1700000000
        local fmEnv = setmetatable({
            os = setmetatable({ time = function() return nowSec end }, { __index = os }),
            class = function(_, base) local c = {}; c.__index = c; if base then c.super = base; setmetatable(c, { __index = base }) end; return c end,
            require = function(mod)
                if mod == "hall.NewViewBaseLayer" then return { ctor = function() end, onExit = function() end } end
                if mod == "hall.Theme" then return { brass = { r=218, g=174, b=92 }, ink = { r=20, g=24, b=22 }, paper = { r=245, g=240, b=228 }, lightMuted = { r=200, g=200, b=200 }, font = "Arial" } end
                return {}
            end,
            ReqMgr = { addHandle = function() end, delHandle = function() end, request = function(_, ev, data) reqCalls[#reqCalls + 1] = data end },
            viewMgr = { showTip = function(_, p) tips[#tips + 1] = p.text end },
            USER_INFO = { uid = 1001 },
            tolua = { isnull = function() return false end },
            handler = function(o, fn) return function(...) return fn(o, ...) end end,
        }, { __index = _G })
        local FmCls = assert(load(readAll(assets .. "/hall/familyCircle/FamilyMember.lua"), "FamilyMember_w44", "t", fmEnv))()
        local samplePlayers = {
            { userId = 1, roleType = 0, isManager = 0 },
            { userId = 2, roleType = 3, isManager = 1 },
            { userId = 3, roleType = 2, isManager = 0 },
            { userId = 4, roleType = 3, isManager = 0 },
        }
        assert(FmCls.classifyRole(samplePlayers[1]) == "owner"
            and FmCls.classifyRole(samplePlayers[2]) == "manager"
            and FmCls.classifyRole(samplePlayers[3]) == "partner"
            and FmCls.classifyRole(samplePlayers[4]) == "normal",
            "FamilyMember.classifyRole must classify all 4 club roles")
        local st = FmCls.computeRoleStats(samplePlayers)
        assert(st.total == 4 and st.owner == 1 and st.manager == 1 and st.partner == 1 and st.normal == 1,
            "FamilyMember.computeRoleStats counts mismatch")
        assert(#FmCls.filterByRole(samplePlayers, "admin") == 2 and #FmCls.filterByRole(samplePlayers, "partner") == 1,
            "FamilyMember.filterByRole must filter admin/partner accurately")

        local rootNode = makeNode("ccui.Layout", "root")
        local searchLbl = makeNode("ccui.Text", "txt_search_uid"); searchLbl:setString("4")
        local reloadedWith = nil
        local inst = setmetatable({
            root = rootNode,
            txt_search_uid = searchLbl,
            family_id = 88,
            page_num = 30,
            curPage = 3,
            AllList = samplePlayers,
            _serverTotalCount = 4,
            reloadData = function(_, list) reloadedWith = list end,
        }, { __index = FmCls })
        inst:initMemberToolbar()
        assert(rootNode:getChildByName("btnResetSearch") and rootNode:getChildByName("btnRefreshMembers")
            and rootNode:getChildByName("panelMemberSummary") and rootNode:getChildByName("btnFilterAdmin"),
            "FamilyMember:initMemberToolbar must attach all zero-overlap widgets")
        inst:setRoleFilter("admin")
        assert(#reloadedWith == 2 and inst._lblMemberSummary.text:find("筛选 2/4 人", 1, true),
            "FamilyMember:setRoleFilter must filter list and update summary pill")
        -- Stale page search fix: must pass page = 1
        inst:onClickBtnSure()
        assert(reqCalls[#reqCalls].currentPage == 1 and reqCalls[#reqCalls].searchUid == 4,
            "FamilyMember:onClickBtnSure must reset currentPage to 1")
        -- 3s refresh throttle
        assert(inst:onClickRefreshMembers() == true, "1st refresh must proceed")
        nowSec = nowSec + 1
        assert(inst:onClickRefreshMembers() == false, "2nd refresh within 3s must be throttled")
        nowSec = nowSec + 3
        assert(inst:onClickRefreshMembers() == true, "refresh after 3s cooldown must succeed")
        inst:onClickResetSearch()
        assert(inst._roleFilter == "all" and inst.searchUid == nil and searchLbl.text == "请输入玩家ID",
            "FamilyMember:onClickResetSearch must reset filter, searchUid and placeholder")
    end

    -- 6. Runtime test E: RecordLayerInfo UX #2 (summary, 3-arg copy, sort toggle, jump bottom/top)
    do
        local copied3rd, jumpedTo, scrollHookCalls = nil, nil, 0
        local rliEnv = setmetatable({
            class = function(_, base) local c = {}; c.__index = c; if base then c.super = base; setmetatable(c, { __index = base }) end; return c end,
            require = function(mod)
                if mod == "hall.NewViewBaseLayer" then return { ctor = function() end, onExit = function() end } end
                if mod == "hall.support.SupportApi" then return { copyToClipboard = function(t, m, v) copied3rd = v; return true end } end
                if mod == "hall.Theme" then return { brass = { r=218, g=174, b=92 }, ink = { r=20, g=24, b=22 }, paper = { r=245, g=240, b=228 }, font = "Arial" } end
                return {}
            end,
            json = { decode = function(s) return s end },
            USER_INFO = { uid = 1001 },
            viewMgr = { showTip = function() end },
            tolua = { isnull = function() return false end },
            handler = function(o, fn) return function(...) return fn(o, ...) end end,
        }, { __index = _G })
        local RliCls = assert(load(readAll(assets .. "/hall/record/RecordLayerInfo.lua"), "RecordLayerInfo_w44", "t", rliEnv))()
        local rounds = {
            { roundIndex = 1, content = { roomNumb = "778899", userinfos = { { uid = 1001, nickName = "我", score = 15000 }, { uid = 2002, nickName = "张三", score = -15000 } } } },
            { roundIndex = 2, content = { roomNumb = "778899", userinfos = { { uid = 1001, nickName = "我", score = -2500 }, { uid = 2002, nickName = "张三", score = 2500 } } } },
        }
        assert(RliCls.extractRoomCode(rounds, nil) == "778899", "extractRoomCode must extract roomNumb")
        local sumSelf = RliCls.computeSessionSummary(rounds, 302, 1001)
        assert(sumSelf.rounds == 2 and sumSelf.selfFound == true and sumSelf.wins == 1 and sumSelf.losses == 1
            and math.abs(sumSelf.selfNet - 125) < 0.01 and sumSelf.displayText:find("+125", 1, true),
            "computeSessionSummary for participant (/100) must compute net +125 and 1W1L")
        local sum325 = RliCls.computeSessionSummary(rounds, 325, 1001)
        assert(math.abs(sum325.selfNet - 12500) < 0.01, "computeSessionSummary for level=325 must not divide by 100")
        local sumObs = RliCls.computeSessionSummary(rounds, 302, 9999)
        assert(sumObs.selfFound == false and sumObs.displayText:find("大赢家", 1, true),
            "computeSessionSummary for observer must show top winner")

        local rootNode = makeNode("ccui.Layout", "root")
        local sv = makeNode("ccui.ScrollView", "ScrollView_1")
        sv.jumpToBottom = function() jumpedTo = "bottom" end
        sv.jumpToTop = function() jumpedTo = "top" end
        local inst = setmetatable({
            root = rootNode,
            ScrollView_1 = sv,
            level = 302,
            _rawTableData = rounds,
            table_data = rounds,
            refreshList = function() end,
            addEventListenerScrollView = function() scrollHookCalls = scrollHookCalls + 1 end,
        }, { __index = RliCls })
        inst:initRecordToolbar()
        assert(rootNode:getChildByName("panelRecordSummary") and rootNode:getChildByName("btnCopyReplayCode")
            and rootNode:getChildByName("btnSortRounds") and rootNode:getChildByName("btnJumpRound"),
            "RecordLayerInfo:initRecordToolbar must attach all 4 header widgets")
        assert(inst:copyReplayCode() == true and copied3rd == "778899",
            "RecordLayerInfo:copyReplayCode must invoke 3-arg SupportApi.copyToClipboard")
        assert(inst:toggleSortOrder() == true and inst.table_data[1].roundIndex == 2 and inst.table_data[2].roundIndex == 1,
            "RecordLayerInfo:toggleSortOrder must reverse round order cleanly")
        assert(inst:onClickJumpRound() == true and jumpedTo == "bottom" and scrollHookCalls == 1,
            "RecordLayerInfo:onClickJumpRound must jumpToBottom and materialize lazy items")
        assert(inst:onClickJumpRound() == false and jumpedTo == "top" and scrollHookCalls == 2,
            "2nd onClickJumpRound must jumpToTop and materialize lazy items")
    end

    print("Wave 44 5-hall regression/systemic fixes, Encrypt BIG-ENDIAN %256, PokerCard2 lifecycle, FamilyMember UX #1 & RecordLayerInfo UX #2 checks passed")
end)()

-- 40. Wave 45: 五端 W44 回归修复 + 11 类系统性缺陷（含 46 个 UserInfoPlaneOperator nil 崩）+ Safe.lua UX #1 + FamilyPartner.lua UX #2
;(function()
    local function readAll(path)
        local f = assert(io.open(path, "rb"), "missing file: " .. path)
        local s = f:read("*a")
        f:close()
        return s
    end

    local halls45 = {
        { name = "p_main", root = "client/platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sg = "", tt = "TTLuaHelps.lua" },
        { name = "d_main", root = "client/desktop/main", sg = "games/", tt = "src/TTLuaHelps.lua" },
        { name = "d_alt",  root = "client/desktop/alternate", sg = "games/", tt = "src/TTLuaHelps.lua" },
        { name = "p_alt",  root = "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sg = "", tt = "TTLuaHelps.lua" },
        { name = "p_out",  root = "client/platforms/outer/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sg = "", tt = "src/TTLuaHelps.lua" },
    }

    local function makeNode45(kind, name)
        local n = { kind = kind, name = name, children = {}, visible = true, text = "", pos = { x = 0, y = 0 }, size = { width = 120, height = 40 }, enabled = true }
        function n:setName(v) self.name = v end
        function n:getName() return self.name end
        function n:setVisible(v) self.visible = v end
        function n:isVisible() return self.visible end
        function n:setString(s) self.text = tostring(s or "") end
        function n:getString() return self.text end
        function n:setTitleText(s) self.text = tostring(s or "") end
        function n:getTitleText() return self.text end
        function n:setPosition(x, y) if type(x) == "table" then self.pos = x else self.pos = { x = x or 0, y = y or 0 } end end
        function n:getPosition() return self.pos.x, self.pos.y end
        function n:getPositionX() return self.pos.x end
        function n:getPositionY() return self.pos.y end
        function n:setContentSize(w, h) if type(w) == "table" then self.size = w else self.size = { width = w or 0, height = h or 0 } end end
        function n:getContentSize() return self.size end
        function n:setAnchorPoint() end
        function n:setLocalZOrder() end
        function n:setBackGroundColorType() end
        function n:setBackGroundColor() end
        function n:setBackGroundColorOpacity() end
        function n:setTouchEnabled() end
        function n:setEnabled(v) self.enabled = v end
        function n:setBright() end
        function n:setScale9Enabled() end
        function n:setTitleFontSize() end
        function n:setTitleColor() end
        function n:setTextColor() end
        function n:setFontSize() end
        function n:setTextHorizontalAlignment() end
        function n:setTextVerticalAlignment() end
        function n:ignoreContentAdaptWithSize() end
        function n:setOpacity() end
        function n:stopAllActions() end
        function n:runAction() end
        function n:addClickEventListener(fn) self._click = fn end
        function n:onClick(fn) self._click = fn end
        function n:addChild(c) c.parent = self; self.children[#self.children + 1] = c end
        function n:removeFromParent()
            if self.parent then
                for i, c in ipairs(self.parent.children) do
                    if c == self then table.remove(self.parent.children, i); break end
                end
            end
        end
        function n:removeAllChildren() self.children = {} end
        function n:removeAllItems() self.children = {} end
        function n:pushBackCustomItem(c) self:addChild(c) end
        function n:getChildByName(target)
            for _, c in ipairs(self.children) do
                if c.name == target then return c end
            end
        end
        function n:clone() return makeNode45(self.kind, self.name) end
        return n
    end

    -- 1. 五端静态守卫
    for _, h in ipairs(halls45) do
        local rli = readAll(h.root .. "/hall/record/RecordLayerInfo.lua")
        assert(rli:find("scoreDiv = (tonumber(self.level) == 325) and 1 or 100", 1, true)
            and rli:find("self.itemList[i]:setVisible(true)", 1, true),
            h.name .. " RecordLayerInfo must fix lazy clone setVisible(true) and level=325 scoreDiv")

        local enc = readAll(h.root .. "/hall/network/Encrypt.lua")
        assert(enc:find("packet:getLen() - 18", 1, true),
            h.name .. " Encrypt:DecryptBuffer must use packet:getLen() - 18")

        local fn = readAll(h.root .. "/hall/familyCircle/FamilyNews.lua")
        assert(fn:find('hall/res/FriendScircle/image/information/btn_agree.png', 1, true)
            and fn:find("self._submitting", 1, true),
            h.name .. " FamilyNews must use existing btn_agree.png and _submitting guard")

        local fm = readAll(h.root .. "/hall/familyCircle/FamilyMainLayer.lua")
        assert(fm:find("local function fmNormalizeUserList(", 1, true)
            and not fm:find("fmSafeDecode(v.user_list) or {}", 1, true),
            h.name .. " FamilyMainLayer must unify fmNormalizeUserList")

        local lv = readAll(h.root .. "/hall/scene/group/customScrollView/listView.lua")
        assert(lv:find("local preDataSourceSize = self.dataSourceSize or 0", 1, true),
            h.name .. " listView must default preDataSourceSize to 0")

        local hl = readAll(h.root .. "/hall/scene/result/HistoryLayer.lua")
        assert(hl:find('pcall(supApi.copyToClipboard, "战绩房号"', 1, true),
            h.name .. " HistoryLayer must invoke 3-arg SupportApi.copyToClipboard")

        local fsx = readAll(h.root .. "/hall/familyCircle/FamilyShangxia.lua")
        assert(fsx:find("tolua.isnull(self)", 1, true) and fsx:find("tolua.isnull(self.parents)", 1, true),
            h.name .. " FamilyShangxia must guard delayed callbacks with tolua.isnull")

        local im = readAll(h.root .. "/hall/familyCircle/IntegralManagement.lua")
        assert(im:find("tolua.isnull(self)", 1, true) and im:find("tolua.isnull(self.parent)", 1, true),
            h.name .. " IntegralManagement must guard delayed callbacks with tolua.isnull")

        local sec = readAll(h.root .. "/hall/familyCircle/Section.lua")
        assert(sec:find("local startNum = tonumber", 1, true)
            and sec:find("startNum < startNum_1 and startNum_1 < endNum", 1, true),
            h.name .. " Section must declare locals and check partial range overlap")

        local img = readAll(h.root .. "/hall/ImageManager.lua")
        assert(img:find("pcall(os.remove, filePath)", 1, true),
            h.name .. " ImageManager must remove corrupt cached images")

        local uipo = readAll(h.root .. "/" .. h.sg .. "niuniu/operator/UserInfoPlaneOperator.lua")
        assert(uipo:find("file and file:seek('end') or 0", 1, true) and uipo:find("tolua.isnull(head)", 1, true),
            h.name .. " UserInfoPlaneOperator must eliminate file:seek nil crash and guard head UAF")

        local tt = readAll(h.root .. "/" .. h.tt)
        assert(tt:find("local timeoutSec = tonumber(parm.timeout) or 15", 1, true)
            and tt:find("xhr.responseType = cc.XMLHTTPREQUEST_RESPONSE_STRING", 1, true),
            h.name .. " TTLuaHelps must maintain timeout + STRING response parity across all 5 halls")

        local sf = readAll(h.root .. "/hall/familyCircle/Safe.lua")
        assert(sf:find("function Safe.classifyRecord(", 1, true)
            and sf:find("function Safe:initSafeToolbar(", 1, true)
            and sf:find("function Safe:onClickQuickExtractAll(", 1, true)
            and sf:find("_extractArmedAt", 1, true),
            h.name .. " Safe.lua must include Wave 45 UX #1 toolbar, filters, and 2-step confirm")

        local fp = readAll(h.root .. "/hall/familyCircle/FamilyPartner.lua")
        assert(fp:find("function FamilyPartner.isLowPoolWarning(", 1, true)
            and fp:find("function FamilyPartner:initPartnerToolbar(", 1, true)
            and fp:find("function FamilyPartner:onClickResetPartnerSearch(", 1, true),
            h.name .. " FamilyPartner.lua must include Wave 45 UX #2 toolbar, sorting, and warning triage")
    end

    -- 2. Runtime test A: All 5 halls EncryptBuffer + DecryptBuffer round-trip (uses packet:getLen() - 18)
    for _, h in ipairs(halls45) do
        local function makeBA45(endian)
            local ba = { _bytes = {}, _pos = 1, _endian = endian }
            function ba:setPos(p) self._pos = p end
            function ba:getLen() return #self._bytes end
            function ba:writeRawByte(b) self._bytes[self._pos] = b; self._pos = self._pos + 1 end
            function ba:readRawByte() local b = self._bytes[self._pos] or 0; self._pos = self._pos + 1; return b end
            function ba:writeByte(b) self._bytes[self._pos] = (b % 256); self._pos = self._pos + 1 end
            function ba:readByte() local b = self._bytes[self._pos] or 0; self._pos = self._pos + 1; return b end
            return ba
        end
        local env = setmetatable({
            cc = { utils = { ByteArray = { ENDIAN_BIG = "BIG", ENDIAN_LITTLE = "LITTLE", new = function(e) return makeBA45(e) end } } },
        }, { __index = _G })
        local Enc = assert(load(readAll(h.root .. "/hall/network/Encrypt.lua"), "Enc_" .. h.name, "t", env))()
        local pkt = makeBA45("BIG")
        for i = 1, 18 do pkt:writeByte(0) end
        local payload = { 101, 202, 77, 88, 99 }
        for _, b in ipairs(payload) do pkt:writeByte(b) end
        local encPkt = Enc:EncryptBuffer(pkt)
        local decPkt = Enc:DecryptBuffer(encPkt)
        decPkt:setPos(19)
        for i, expected in ipairs(payload) do
            assert(decPkt:readByte() == expected, h.name .. " Encrypt round-trip byte " .. i .. " mismatch")
        end
    end

    -- 3. Runtime test B: Safe.lua UX #1 (classify, stats, filter, 3s refresh throttle, 2-step confirm)
    do
        local nowSec = 1700001000
        local tips, reqs, initCalls = {}, {}, 0
        local safeEnv = setmetatable({
            os = setmetatable({ time = function() return nowSec end }, { __index = os }),
            class = function(_, base) local c = {}; c.__index = c; if base then c.super = base; setmetatable(c, { __index = base }) end; return c end,
            require = function(mod)
                if mod == "hall.NewViewBaseLayer" then return { ctor = function() end, onExit = function() end } end
                if mod == "hall.Theme" then return { brass = { r=218, g=174, b=92 }, ink = { r=20, g=24, b=22 }, paper = { r=245, g=240, b=228 }, lightMuted = { r=200, g=200, b=200 }, font = "Arial" } end
                return {}
            end,
            cc = {
                p = function(x, y) return { x = x or 0, y = y or 0 } end,
                size = function(w, h) return { width = w or 0, height = h or 0 } end,
                c3b = function(r, g, b) return { r = r, g = g, b = b } end,
                c4b = function(r, g, b, a) return { r = r, g = g, b = b, a = a } end,
                TEXT_ALIGNMENT_LEFT = 0, TEXT_ALIGNMENT_CENTER = 1, VERTICAL_TEXT_ALIGNMENT_CENTER = 1,
                DelayTime = { create = function() return {} end },
                CallFunc = { create = function(fn) return { fn = fn } end },
                Sequence = { create = function(...) return { ... } end },
            },
            ccui = {
                Layout = { create = function() return makeNode45("Layout") end },
                Button = { create = function() return makeNode45("Button") end },
                Text = { create = function(t) local n = makeNode45("Text"); n:setString(t); return n end },
                LayoutBackGroundColorType = { solid = 1 },
                TouchEventType = { ended = 2 },
            },
            EVENTNAME = { HEHUOREN_TIXIAN = "HEHUOREN_TIXIAN" },
            ReqMgr = { addHandle = function() end, delHandle = function() end, request = function(_, ev, data) reqs[#reqs + 1] = { ev = ev, data = data } end },
            viewMgr = { showTip = function(_, p) tips[#tips + 1] = p.text end },
            USER_INFO = { uid = 1001 },
            tolua = { isnull = function() return false end },
            handler = function(o, fn) return function(...) return fn(o, ...) end end,
        }, { __index = _G })
        local SafeCls = assert(load(readAll(assets .. "/hall/familyCircle/Safe.lua"), "Safe_w45", "t", safeEnv))()
        local sampleRows = {
            { type = 0, point = 50000 },
            { type = 1, point = 30000 },
            { type = 2, point = 20000 },
            { type = 3, point = 10000 },
        }
        assert(SafeCls.classifyRecord(sampleRows[1]) == "out"
            and SafeCls.classifyRecord(sampleRows[2]) == "in"
            and SafeCls.classifyRecord(sampleRows[3]) == "other"
            and SafeCls.classifyRecord(sampleRows[4]) == "other",
            "Safe.classifyRecord must classify out/in/other")
        local stats = SafeCls.computeLedgerStats(sampleRows)
        assert(stats.count == 4 and stats.outCount == 1 and stats.totalOut == 500
            and stats.inCount == 1 and stats.totalIn == 300 and stats.otherCount == 2,
            "Safe.computeLedgerStats totals mismatch")
        assert(#SafeCls.filterHistory(sampleRows, "out") == 1
            and #SafeCls.filterHistory(sampleRows, "in") == 1
            and #SafeCls.filterHistory(sampleRows, "other") == 2,
            "Safe.filterHistory must filter each category")

        local rootNode = makeNode45("Layout", "root")
        local renderedCount = -1
        local inst = setmetatable({
            root = rootNode,
            family_id = 88,
            roleType = 2,
            data = { repositoryPoint = 80000 },
            _rawHistoryRows = sampleRows,
            btnExtract = makeNode45("Button", "btnExtract"),
            list = makeNode45("ListView", "list"),
            renderHistoryRows = function(_, rows) renderedCount = #rows end,
            InitGame = function() initCalls = initCalls + 1 end,
        }, { __index = SafeCls })
        inst:initSafeToolbar()
        assert(rootNode:getChildByName("btnSafeRefresh") and rootNode:getChildByName("btnQuickExtractAll")
            and inst._safeFilterChips and inst._safeFilterChips["out"],
            "Safe:initSafeToolbar must attach summary, filters, refresh, and quick extract-all")
        inst:setHistoryFilter("out")
        assert(renderedCount == 1, "Safe:setHistoryFilter('out') must render 1 filtered row")
        -- 3s refresh throttle
        assert(inst:onClickRefreshSafe() == true and initCalls == 1, "1st Safe refresh must proceed")
        nowSec = nowSec + 1
        assert(inst:onClickRefreshSafe() == false and initCalls == 1, "2nd Safe refresh within 3s must be throttled")
        nowSec = nowSec + 3
        assert(inst:onClickRefreshSafe() == true and initCalls == 2, "Safe refresh after 3s must succeed")
        -- 2-step arm-then-confirm on onClickQuickExtractAll
        local beforeReqs = #reqs
        assert(inst:onClickQuickExtractAll() == false and #reqs == beforeReqs and inst._quickAllArmedAt ~= nil,
            "1st quick extract-all click must arm only")
        nowSec = nowSec + 2
        assert(inst:onClickQuickExtractAll() == true and #reqs == beforeReqs + 1 and reqs[#reqs].data.tixianCount == 80000,
            "2nd quick extract-all click within 5s must submit full repositoryPoint=80000")
    end

    -- 4. Runtime test C: FamilyPartner.lua UX #2 (low-pool warning, sorting, reset search, paging searchId)
    do
        local nowSec = 1700002000
        local initCalls = {}
        local fpEnv = setmetatable({
            os = setmetatable({ time = function() return nowSec end }, { __index = os }),
            class = function(_, base) local c = {}; c.__index = c; if base then c.super = base; setmetatable(c, { __index = base }) end; return c end,
            require = function(mod)
                if mod == "hall.NewViewBaseLayer" then return { ctor = function() end, onExit = function() end } end
                if mod == "hall.Theme" then return { brass = { r=218, g=174, b=92 }, ink = { r=20, g=24, b=22 }, paper = { r=245, g=240, b=228 }, lightMuted = { r=200, g=200, b=200 }, font = "Arial" } end
                return {}
            end,
            cc = {
                p = function(x, y) return { x = x or 0, y = y or 0 } end,
                size = function(w, h) return { width = w or 0, height = h or 0 } end,
                c3b = function(r, g, b) return { r = r, g = g, b = b } end,
                c4b = function(r, g, b, a) return { r = r, g = g, b = b, a = a } end,
                TEXT_ALIGNMENT_LEFT = 0, TEXT_ALIGNMENT_CENTER = 1, VERTICAL_TEXT_ALIGNMENT_CENTER = 1,
            },
            ccui = {
                Layout = { create = function() return makeNode45("Layout") end },
                Button = { create = function() return makeNode45("Button") end },
                Text = { create = function(t) local n = makeNode45("Text"); n:setString(t); return n end },
                LayoutBackGroundColorType = { solid = 1 },
                TouchEventType = { ended = 2 },
            },
            ReqMgr = { addHandle = function() end, delHandle = function() end, request = function() end },
            viewMgr = { showTip = function() end },
            USER_INFO = { uid = 1001 },
            tolua = { isnull = function() return false end },
            handler = function(o, fn) return function(...) return fn(o, ...) end end,
        }, { __index = _G })
        local FpCls = assert(load(readAll(assets .. "/hall/familyCircle/FamilyPartner.lua"), "FamilyPartner_w45", "t", fpEnv))()
        local samplePartners = {
            { userId = 11, sonPool = 50000, gongxianToday = 10000, thresholdValue = 20000 },
            { userId = 12, sonPool = 25000, gongxianToday = 40000, thresholdValue = 20000 },
            { userId = 13, sonPool = 90000, gongxianToday = 5000,  thresholdValue = 0 },
        }
        assert(FpCls.isLowPoolWarning(samplePartners[1]) == false
            and FpCls.isLowPoolWarning(samplePartners[2]) == true
            and FpCls.isLowPoolWarning(samplePartners[3]) == false,
            "FamilyPartner.isLowPoolWarning must detect (sonPool - thresholdValue)/100 <= 100")
        local pStats = FpCls.computePageStats(samplePartners)
        assert(pStats.count == 3 and pStats.warnCount == 1 and pStats.totalPool == 1650 and pStats.totalTodayContrib == 550,
            "FamilyPartner.computePageStats mismatch")
        local byPool = FpCls.transformPartnerList(samplePartners, "pool", false)
        assert(byPool[1].userId == 13 and byPool[2].userId == 11 and byPool[3].userId == 12,
            "FamilyPartner sort by pool DESC failed")
        local byContrib = FpCls.transformPartnerList(samplePartners, "contrib", false)
        assert(byContrib[1].userId == 12, "FamilyPartner sort by contrib DESC failed")
        local warnOnly = FpCls.transformPartnerList(samplePartners, "default", true)
        assert(#warnOnly == 1 and warnOnly[1].userId == 12, "FamilyPartner warnOnly filter failed")

        local rootNode = makeNode45("Layout", "root")
        local rendered = nil
        local inst = setmetatable({
            root = rootNode,
            family_id = 88,
            curPage = 1,
            tatolPage = 3,
            searchId = "12",
            AllHeHuoRenList = samplePartners,
            txt_id = makeNode45("Text", "txt_id"),
            renderPartnerItems = function(_, list) rendered = list end,
            InitGame = function(_, page, sid) initCalls[#initCalls + 1] = { page = page, sid = sid } end,
        }, { __index = FpCls })
        inst:initPartnerToolbar()
        assert(rootNode:getChildByName("btnFilterWarn") and rootNode:getChildByName("btnResetPartnerSearch")
            and rootNode:getChildByName("btnRefreshPartners") and inst._sortChips and inst._sortChips["pool"],
            "FamilyPartner:initPartnerToolbar must attach all zero-overlap widgets")
        inst:setSortMode("contrib")
        assert(rendered[1].userId == 12, "FamilyPartner:setSortMode('contrib') must re-render sorted list")
        inst:toggleWarnOnly()
        assert(#rendered == 1 and rendered[1].userId == 12, "FamilyPartner:toggleWarnOnly must filter warnings")
        -- Paging must preserve searchId
        inst:btn_r_page()
        assert(initCalls[#initCalls].page == 2 and initCalls[#initCalls].sid == "12",
            "FamilyPartner:btn_r_page must preserve active searchId")
        -- 3s refresh throttle
        assert(inst:onClickRefreshPartners() == true, "1st partner refresh must proceed")
        nowSec = nowSec + 1
        assert(inst:onClickRefreshPartners() == false, "2nd partner refresh within 3s must be throttled")
        nowSec = nowSec + 3
        assert(inst:onClickRefreshPartners() == true, "partner refresh after 3s must succeed")
        inst:onClickResetPartnerSearch()
        assert(inst.searchId == nil and inst._sortMode == "default" and inst._warnOnly == false,
            "FamilyPartner:onClickResetPartnerSearch must reset searchId, sortMode, and warnOnly")
    end

    print("Wave 45 5-hall regression/systemic fixes (incl. 46 UserInfoPlaneOperator nil crash + TTLuaHelps parity), Safe UX #1 & FamilyPartner UX #2 checks passed")
end)()

-- 41. Wave 46: 5-hall P0 regression fixes (Safe hoist, FamilyData param shadow, p_alt TTLuaHelps, Section decimals, 79 Lua 5.5 compile fixes), B1..B13, IntegralManagement UX #1 & ReminderView UX #2
;(function()
    local function readAll(path)
        local f = assert(io.open(path, "rb"), "missing file: " .. path)
        local s = f:read("*a")
        f:close()
        return s
    end

    local function makeNode46(kind, name)
        local n = {
            _kind = kind, _name = name or "", _text = "", _visible = true, _children = {},
            _pos = { x = 0, y = 0 }, _size = { width = 100, height = 40 }, _anchor = { x = 0.5, y = 0.5 },
        }
        function n:setName(v) self._name = v; return self end
        function n:getName() return self._name end
        function n:setContentSize(sz) self._size = sz; return self end
        function n:getContentSize() return self._size end
        function n:getSize() return self._size end
        function n:setAnchorPoint(p) self._anchor = p; return self end
        function n:getAnchorPoint() return self._anchor end
        function n:setPosition(x, y) self._pos = { x = x or 0, y = y or 0 }; return self end
        function n:getPosition() return self._pos.x, self._pos.y end
        function n:getPositionX() return self._pos.x end
        function n:getPositionY() return self._pos.y end
        function n:setVisible(v) self._visible = not not v; return self end
        function n:isVisible() return self._visible end
        function n:show() self._visible = true; return self end
        function n:hide() self._visible = false; return self end
        function n:setString(s) self._text = tostring(s or ""); return self end
        function n:getString() return self._text end
        function n:setText(s) self._text = tostring(s or ""); return self end
        function n:setTitleText(s) self._text = tostring(s or ""); return self end
        function n:getTitleText() return self._text end
        function n:setTitleFontName() return self end
        function n:setTitleFontSize() return self end
        function n:setTitleColor() return self end
        function n:setColor() return self end
        function n:setTextColor(c) self._color = c; return self end
        function n:getTextColor() return self._color or { r = 255, g = 255, b = 255 } end
        function n:getFontSize() return 20 end
        function n:setScale9Enabled() return self end
        function n:ignoreContentAdaptWithSize() return self end
        function n:setBackGroundColorType() return self end
        function n:setBackGroundColor(c) self._bgColor = c; return self end
        function n:setBackGroundColorOpacity() return self end
        function n:setTouchEnabled() return self end
        function n:setTouchSize() return self end
        function n:setTouchAreaEnabled() return self end
        function n:setLocalZOrder() return self end
        function n:addTouchEventListener(cb) self._touchCb = cb; return self end
        function n:addClickEventListener(cb) self._clickCb = cb; return self end
        function n:addEventListener(cb) self._evCb = cb; return self end
        function n:onClick(cb) self._clickCb = cb; return self end
        function n:removeAllItems() self._items = {}; return self end
        function n:pushBackCustomItem(it) self._items = self._items or {}; self._items[#self._items + 1] = it; return self end
        function n:reloadData() self._reloaded = (self._reloaded or 0) + 1; return self end
        function n:addChild(c) self._children[#self._children + 1] = c; c._parent = self; return c end
        function n:getParent() return self._parent end
        function n:getChildren() return self._children end
        function n:removeSelf() self._removed = true end
        function n:getChildByName(q)
            for _, c in ipairs(self._children) do
                if c._name == q then return c end
                local deep = c:getChildByName(q)
                if deep then return deep end
            end
            return nil
        end
        return n
    end

    local halls46 = {
        { name = "p_main", root = "client/platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sg = "" },
        { name = "d_main", root = "client/desktop/main", sg = "games/" },
        { name = "d_alt",  root = "client/desktop/alternate", sg = "games/" },
        { name = "p_alt",  root = "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sg = "" },
        { name = "p_out",  root = "client/platforms/outer/frameworks/runtime-src/proj.android-studio/app/src/main/assets", sg = "" },
    }

    -- 1. 5-hall static checks across W45-REG-1..6, B1..B13, UX #1 & UX #2
    for _, h in ipairs(halls46) do
        local sf = readAll(h.root .. "/hall/familyCircle/Safe.lua")
        local posDecl = sf:find("local SAFE_EXTRACT_CONFIRM_WINDOW_SEC = 5", 1, true)
        local posUse  = sf:find("function Safe:onClickBtnExtract", 1, true)
        assert(posDecl and posUse and posDecl < posUse,
            h.name .. " Safe.lua must hoist SAFE_EXTRACT_CONFIRM_WINDOW_SEC & safeIsAlive above onClickBtnExtract")

        local fd = readAll(h.root .. "/hall/familyCircle/FamilyData.lua")
        assert(fd:find("function FamilyData:SetPlayerTakeData(parameter_data , family_id ,configType,", 1, true)
            and fd:find('if type(callFunc) == "function" then callFunc(data) end', 1, true),
            h.name .. " FamilyData.lua must rename shadowed param type -> configType and guard callFunc")

        local rx = readAll(h.root .. "/hall/record/RecordXQCell.lua")
        assert(rx:find('hall/res/record/recordXQCell.csb', 1, true),
            h.name .. " RecordXQCell must use lowercase recordXQCell.csb for Android case-sensitive FS")

        local nn = readAll(h.root .. "/" .. h.sg .. "shuiyu/NiuNiuUtils.lua")
        assert(nn:find("(tonumber(v.score) or 0) / 100", 1, true),
            h.name .. " shuiyu/NiuNiuUtils must coerce v.score before division")

        local im = readAll(h.root .. "/hall/familyCircle/IntegralManagement.lua")
        assert(im:find("IntegralManagement.isLowScoreMember", 1, true)
            and im:find("IntegralManagement.computePageStats", 1, true)
            and im:find("IntegralManagement.transformMemberList", 1, true)
            and im:find("panelIntegralSummary", 1, true)
            and im:find("self:InitGame(page, self.searchUid)", 1, true),
            h.name .. " IntegralManagement UX #1 & paging searchUid preservation must be synced")

        local rv = readAll(h.root .. "/hall/familyCircle/ReminderView.lua")
        assert(rv:find("ReminderView.resolveActionStatus", 1, true)
            and rv:find("ReminderView.slicePage", 1, true)
            and rv:find("panelReminderSummary", 1, true)
            and rv:find("btnRemBatchAgree", 1, true)
            and rv:find("btnRemBatchRefuse", 1, true),
            h.name .. " ReminderView UX #2 & B1 fixes must be synced")
        if h.name == "p_main" then
            assert(rv:find("btnSupportUnreadShortcut", 1, true) and rv:find("hall.PopupSkin", 1, true),
                "p_main ReminderView must preserve PopupSkin and btnSupportUnreadShortcut hooks")
        end

        local hm = readAll(h.root .. "/hall/HallMainLayer.lua")
        assert(hm:find('self._reqKey = "HallMainLayer_" .. tostring(self)', 1, true)
            and not hm:find("print(parame1)", 1, true),
            h.name .. " HallMainLayer must use instance-scoped ReqMgr key and drop undeclared parame1")

        local hh = readAll(h.root .. "/hall/HallHandle.lua")
        assert(hh:find("tolua.isnull(fml)", 1, true),
            h.name .. " HallHandle must guard familyMainlayer UAF in updatePoint")

        local imgr = readAll(h.root .. "/hall/ImageManager.lua")
        assert(imgr:find("self:insertCacheData(md5)", 1, true),
            h.name .. " ImageManager:downloadImage must enforce 100-entry eviction via insertCacheData")
    end

    -- 2. Runtime test A (W45-REG-1): Safe:onClickBtnExtract 1st/2nd click + availWhole mismatch fix
    do
        local nowSec = 1700003000
        local reqs, tips = {}, {}
        local safeEnv = setmetatable({
            os = setmetatable({ time = function() return nowSec end }, { __index = os }),
            class = function(_, base) local c = {}; c.__index = c; if base then c.super = base; setmetatable(c, { __index = base }) end; return c end,
            require = function(mod)
                if mod == "hall.NewViewBaseLayer" then return { ctor = function() end, onExit = function() end } end
                if mod == "hall.Theme" then return { brass = { r=218, g=174, b=92 }, ink = { r=20, g=24, b=22 }, paper = { r=245, g=240, b=228 }, lightMuted = { r=200, g=200, b=200 }, font = "Arial" } end
                return {}
            end,
            cc = { p = function(x,y) return {x=x,y=y} end, size = function(w,h) return {width=w,height=h} end, c3b = function(r,g,b) return {r=r,g=g,b=b} end, c4b = function(r,g,b,a) return {r=r,g=g,b=b,a=a} end, TEXT_ALIGNMENT_LEFT = 0, TEXT_ALIGNMENT_CENTER = 1, VERTICAL_TEXT_ALIGNMENT_CENTER = 1 },
            ccui = { Layout = { create = function() return makeNode46("Layout") end }, Button = { create = function() return makeNode46("Button") end }, Text = { create = function(t) return makeNode46("Text"):setString(t) end }, LayoutBackGroundColorType = { solid = 1 }, TouchEventType = { ended = 2 } },
            ReqMgr = { addHandle = function() end, delHandle = function() end, request = function(_, ev, data) reqs[#reqs + 1] = { ev = ev, data = data } end },
            viewMgr = { showTip = function(_, p) tips[#tips + 1] = p.text end },
            USER_INFO = { uid = 1001 },
            tolua = { isnull = function() return false end },
            handler = function(o, fn) return function(...) return fn(o, ...) end end,
        }, { __index = _G })
        local SafeCls = assert(load(readAll(assets .. "/hall/familyCircle/Safe.lua"), "Safe_w46", "t", safeEnv))()
        local rootNode = makeNode46("Layout", "root")
        local inst = setmetatable({
            root = rootNode, family_id = 88, roleType = 0,
            data = { profitOwnerPoint = 12500, repositoryPoint = 50 },
            _rawHistoryRows = {},
            renderHistoryRows = function() end,
        }, { __index = SafeCls })
        inst:initSafeToolbar()
        -- 1st click must arm without crashing on hoisted SAFE_EXTRACT_CONFIRM_WINDOW_SEC / safeIsAlive
        assert(inst:onClickBtnExtract() == false and #reqs == 0 and inst._extractArmedAt == nowSec,
            "Safe:onClickBtnExtract 1st click must arm cleanly")
        nowSec = nowSec + 2
        assert(inst:onClickBtnExtract() == true and #reqs == 1 and reqs[1].data.tixianCount == 12500,
            "Safe:onClickBtnExtract 2nd click within 5s must submit exact profitOwnerPoint")
        -- repositoryPoint = 50 (0.5分, availWhole = 0) must show "全部提取", not "全提 0.5"
        inst.roleType = 2
        inst:refreshSafeToolbar()
        assert(inst._btnQuickExtractAll:getTitleText() == "全部提取",
            "Safe:refreshSafeToolbar must use availWhole so fractional <1分 shows 全部提取")
    end

    -- 3. Runtime test B (W45-REG-2): FamilyData:SetPlayerTakeData must not shadow builtin type()
    do
        local calledWith = nil
        local fdEnv = setmetatable({
            class = function() local c = {}; c.__index = c; return c end,
            require = function(mod)
                if mod == "hall.view.clubView.clubSendData" then
                    return {
                        addGameConfig = function(_, _, cb) cb(0, { id = 99 }) end,
                        createGamTable = function(_, _, cb) cb(0, { roomId = 77 }) end,
                    }
                end
                if mod:find("GetGameName", 1, true) then return { isBidTable = function() return false end } end
                if mod:find("CommonTips", 1, true) then return { showTips = function() end } end
                if mod:find("FamilyUntils", 1, true) then return { SetCommTipLabel = function(_, t) return t end } end
                return {}
            end,
            GetGameName = { isBidTable = function() return false end },
            json = { encode = function() return "{}" end },
            dump = function() end,
            USER_INFO = { uid = 1001 },
        }, { __index = _G })
        local FdCls = assert(load(readAll(assets .. "/hall/familyCircle/FamilyData.lua"), "FamilyData_w46", "t", fdEnv))()
        FdCls:SetPlayerTakeData({ level = 302, name = "牛牛" }, 88, 123, 1, 1, 1, function(tag, d) calledWith = { tag = tag, id = d.id } end)
        assert(calledWith and calledWith.tag == "create" and calledWith.id == 99,
            "FamilyData:SetPlayerTakeData must invoke CallFunc without crashing on shadowed type param")
    end

    -- 4. Runtime test C (W45-REG-3): p_alt/TTLuaHelps.lua encodeForm + timeoutSec + 2 / onError(0)
    do
        local pAltTT = "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets/TTLuaHelps.lua"
        local openedUrl, sentBody, schedDelay, schedFn, errCode
        local ttEnv = setmetatable({
            print = function() end,
            device = { platform = "android" },
            ccui = setmetatable({}, { __index = function(t, k) local v = {}; t[k] = v; return v end }),
            cc = {
                Node = {},
                Layer = {},
                Scene = {},
                Sprite = {},
                XMLHTTPREQUEST_RESPONSE_STRING = 0,
                XMLHTTPREQUEST_RESPONSE_JSON = 4,
                XMLHttpRequest = {
                    new = function()
                        return {
                            open = function(_, _, u) openedUrl = u end,
                            send = function(_, b) sentBody = b end,
                            registerScriptHandler = function() end,
                            unregisterScriptHandler = function() end,
                            abort = function() end,
                        }
                    end,
                },
                Director = {
                    getInstance = function()
                        return {
                            getScheduler = function()
                                return {
                                    scheduleScriptFunc = function(_, fn, delay) schedFn = fn; schedDelay = delay; return 1 end,
                                    unscheduleScriptEntry = function() end,
                                }
                            end,
                        }
                    end,
                },
            },
        }, { __index = _G })
        assert(load(readAll(pAltTT), "pAlt_TTLuaHelps_w46", "t", ttEnv))()
        ttEnv.cct.httpReq({
            url = "https://example.test/api",
            type_ = "GET",
            encodeForm = true,
            timeout = 10,
            date = { ["a b"] = "1+2&3" },
            onError = function(code) errCode = code end,
        })
        assert(openedUrl and openedUrl:find("a%%20b=1%%2B2%%263") and schedDelay == 12,
            "p_alt TTLuaHelps must URL-encode GET keys/values and schedule timeout at timeoutSec + 2")
        schedFn()
        assert(errCode == 0, "p_alt TTLuaHelps timeout callback must invoke onError(0)")
        ttEnv.cct.httpReq({
            url = "https://example.test/post",
            type_ = "POST",
            encodeForm = true,
            date = { ["k=1"] = "v&2" },
        })
        assert(sentBody == "k%3D1=v%262", "p_alt TTLuaHelps POST must URL-encode both keys and values")
    end

    -- 5. Runtime test D (W45-REG-4): Section:newTextField preserves decimal input "1.5"
    do
        local tfNode = nil
        local secEnv = setmetatable({
            class = function(_, base) local c = {}; c.__index = c; if base then c.super = base; setmetatable(c, { __index = base }) end; return c end,
            require = function(mod)
                if mod == "hall.NewViewBaseLayer" then return { ctor = function() end, onExit = function() end } end
                return {}
            end,
            ccui = { TextFiledEventType = { attach_with_ime = 0, detach_with_ime = 1, insert_text = 2, delete_backward = 3 } },
            ccs = { textField = function() tfNode = makeNode46("TextField"); return tfNode end },
            tolua = { isnull = function() return false end },
            viewMgr = { showTip = function() end },
        }, { __index = _G })
        local SecCls = assert(load(readAll(assets .. "/hall/familyCircle/Section.lua"), "Section_w46", "t", secEnv))()
        local parentBox = makeNode46("Layout", "box")
        local lblNode = makeNode46("Text", "lbl"):setString("0")
        parentBox.text = lblNode
        parentBox:addChild(lblNode)
        local secInst = setmetatable({ ListView_1 = makeNode46("ListView") }, { __index = SecCls })
        secInst:newEditBox(lblNode, nil, 7, "0")
        tfNode:setString("1.5abc.2")
        tfNode._evCb(tfNode, 2) -- insert_text
        assert(tfNode:getString() == "1.52" and lblNode:getString() == "1.52",
            "Section:newTextField must preserve decimal input instead of math.floor truncation, got: " .. tostring(tfNode:getString()))
    end

    -- 6. Runtime test E (UX #1): IntegralManagement pure helpers, toolbar, paging searchUid, 3s refresh, reset
    do
        local nowSec = 1700004000
        local initCalls = {}
        local imEnv = setmetatable({
            os = setmetatable({ time = function() return nowSec end }, { __index = os }),
            class = function(_, base) local c = {}; c.__index = c; if base then c.super = base; setmetatable(c, { __index = base }) end; return c end,
            require = function(mod)
                if mod == "hall.NewViewBaseLayer" then return { ctor = function() end, onExit = function() end } end
                if mod == "hall.Theme" then return { brass = { r=218, g=174, b=92 }, ink = { r=20, g=24, b=22 }, paper = { r=245, g=240, b=228 }, lightMuted = { r=200, g=200, b=200 }, font = "Arial" } end
                return {}
            end,
            cc = { p = function(x,y) return {x=x,y=y} end, size = function(w,h) return {width=w,height=h} end, c3b = function(r,g,b) return {r=r,g=g,b=b} end, c4b = function(r,g,b,a) return {r=r,g=g,b=b,a=a} end, TEXT_ALIGNMENT_LEFT = 0, TEXT_ALIGNMENT_CENTER = 1, VERTICAL_TEXT_ALIGNMENT_CENTER = 1 },
            ccui = { Layout = { create = function() return makeNode46("Layout") end }, Button = { create = function() return makeNode46("Button") end }, Text = { create = function(t) return makeNode46("Text"):setString(t) end }, LayoutBackGroundColorType = { solid = 1 }, TouchEventType = { ended = 2 } },
            ReqMgr = { addHandle = function() end, delHandle = function() end, request = function() end },
            viewMgr = { showTip = function() end },
            USER_INFO = { uid = 1001 },
            tolua = { isnull = function() return false end },
            handler = function(o, fn) return function(...) return fn(o, ...) end end,
        }, { __index = _G })
        local ImCls = assert(load(readAll(assets .. "/hall/familyCircle/IntegralManagement.lua"), "IntegralManagement_w46", "t", imEnv))()
        local sampleMembers = {
            { userId = 101, pointCount = 50000, repositoryPoint = 10000 },
            { userId = 102, pointCount = 0,     repositoryPoint = 80000 },
            { userId = 103, pointCount = -500,  repositoryPoint = 0 },
        }
        assert(ImCls.isLowScoreMember(sampleMembers[1]) == false
            and ImCls.isLowScoreMember(sampleMembers[2]) == true
            and ImCls.isLowScoreMember(sampleMembers[3]) == true,
            "IntegralManagement.isLowScoreMember must detect pointCount <= 0")
        local st = ImCls.computePageStats(sampleMembers)
        assert(st.count == 3 and st.lowCount == 2 and st.totalPoint == 495 and st.totalVault == 900,
            "IntegralManagement.computePageStats mismatch")
        local byVault = ImCls.transformMemberList(sampleMembers, "vault", false)
        assert(byVault[1].userId == 102 and byVault[2].userId == 101, "IntegralManagement sort by vault DESC failed")
        local lowOnly = ImCls.transformMemberList(sampleMembers, "score", true)
        assert(#lowOnly == 2 and lowOnly[1].userId == 102 and lowOnly[2].userId == 103, "IntegralManagement lowOnly+score sort failed")

        local rootNode = makeNode46("Layout", "root")
        local rendered = nil
        local inst = setmetatable({
            root = rootNode, family_id = 88, curPage = 1, tatolPage = 3, searchUid = 102, roleType = 0,
            AllMumberList = sampleMembers,
            txt_search_uid = makeNode46("Text", "txt_search_uid"):setString("102"),
            renderMemberItems = function(_, list) rendered = list end,
            InitGame = function(_, p, sid) initCalls[#initCalls + 1] = { page = p, searchUid = sid } end,
        }, { __index = ImCls })
        inst:initIntegralToolbar()
        assert(rootNode:getChildByName("panelIntegralSummary") and rootNode:getChildByName("btnImSortScore")
            and rootNode:getChildByName("btnImFilterLow") and rootNode:getChildByName("btnImResetSearch")
            and rootNode:getChildByName("btnImRefresh") and rootNode:getChildByName("lblImHint"),
            "IntegralManagement:initIntegralToolbar must attach all zero-overlap widgets")
        inst:setSortMode("vault")
        assert(rendered[1].userId == 102, "IntegralManagement:setSortMode('vault') must re-render")
        inst:toggleLowOnly()
        assert(#rendered == 2, "IntegralManagement:toggleLowOnly must filter low-score members")
        inst:btn_r_page()
        assert(initCalls[#initCalls].page == 2 and initCalls[#initCalls].searchUid == 102,
            "IntegralManagement:btn_r_page must preserve active searchUid")
        assert(inst:onClickRefreshMembers() == true, "1st IntegralManagement refresh must succeed")
        nowSec = nowSec + 1
        assert(inst:onClickRefreshMembers() == false, "2nd IntegralManagement refresh within 3s must be throttled")
        nowSec = nowSec + 3
        assert(inst:onClickRefreshMembers() == true, "IntegralManagement refresh after 3s must succeed")
        inst:onClickResetSearch()
        assert(inst.searchUid == nil and inst._sortMode == "default" and inst._lowOnly == false,
            "IntegralManagement:onClickResetSearch must clear searchUid, sortMode, and lowOnly")
    end

    -- 7. Runtime test F (UX #2 + B1): ReminderView resolveActionStatus, slicePage Page 2 boundary, 3s refresh, 2-step batch queue
    do
        local nowSec = 1700005000
        local reqs, tips = {}, {}
        local rvEnv = setmetatable({
            os = setmetatable({ time = function() return nowSec end }, { __index = os }),
            class = function(_, base) local c = {}; c.__index = c; if base then c.super = base; setmetatable(c, { __index = base }) end; return c end,
            require = function(mod)
                if mod == "hall.NewViewBaseLayer" then return { ctor = function() end, onExit = function() end } end
                if mod == "hall.Theme" then return { brass = { r=218, g=174, b=92 }, ink = { r=20, g=24, b=22 }, paper = { r=245, g=240, b=228 }, lightMuted = { r=200, g=200, b=200 }, font = "Arial" } end
                if mod == "hall.PopupSkin" then return { pager = function() end, readable = function() end } end
                return {}
            end,
            cc = { p = function(x,y) return {x=x,y=y} end, size = function(w,h) return {width=w,height=h} end, c3b = function(r,g,b) return {r=r,g=g,b=b} end, c4b = function(r,g,b,a) return {r=r,g=g,b=b,a=a} end, TEXT_ALIGNMENT_LEFT = 0, TEXT_ALIGNMENT_CENTER = 1, VERTICAL_TEXT_ALIGNMENT_CENTER = 1 },
            ccui = { Layout = { create = function() return makeNode46("Layout") end }, Button = { create = function() return makeNode46("Button") end }, Text = { create = function(t) return makeNode46("Text"):setString(t) end }, LayoutBackGroundColorType = { solid = 1 }, TouchEventType = { ended = 2 } },
            ReqMgr = {
                addHandle = function() end, delHandle = function() end,
                request = function(_, ev, data, cb) reqs[#reqs + 1] = { ev = ev, data = data, cb = cb } end,
            },
            viewMgr = { showTip = function(_, p) tips[#tips + 1] = p.text end },
            USER_INFO = { uid = 1001 },
            tolua = { isnull = function() return false end },
            handler = function(o, fn) return function(...) return fn(o, ...) end end,
        }, { __index = _G })
        local RvCls = assert(load(readAll(assets .. "/hall/familyCircle/ReminderView.lua"), "ReminderView_w46", "t", rvEnv))()

        -- B1-a: Refuse must NEVER default to status=6 (ACCEPT)!
        assert(RvCls.resolveActionStatus(0, "agree") == 1
            and RvCls.resolveActionStatus("0", "agree") == 1
            and RvCls.resolveActionStatus(5, "agree") == 6
            and RvCls.resolveActionStatus(0, "refuse") == 3
            and RvCls.resolveActionStatus("0", "refuse") == 3
            and RvCls.resolveActionStatus(5, "refuse") == 7
            and RvCls.resolveActionStatus("5", "refuse") == 7
            and RvCls.resolveActionStatus(99, "refuse") == nil
            and RvCls.resolveActionStatus(nil, "refuse") == nil,
            "ReminderView.resolveActionStatus must map 0/5 accurately and return nil on unknown status")

        -- B1-b: slicePage Page 2 boundary (20 rows, pageSize=10 -> [11..20], no duplicate #10, no dropped #20)
        local twenty = {}
        for i = 1, 20 do twenty[i] = { id = i, status = (i <= 12) and 0 or 5 } end
        local p1 = RvCls.slicePage(twenty, 1, 10)
        local p2 = RvCls.slicePage(twenty, 2, 10)
        assert(#p1 == 10 and p1[1].id == 1 and p1[10].id == 10
            and #p2 == 10 and p2[1].id == 11 and p2[10].id == 20,
            "ReminderView.slicePage must slice 1-based [1..10] and [11..20] without off-by-one")
        local rStats = RvCls.computeMessageStats(twenty)
        assert(rStats.total == 20 and rStats.applyCount == 12 and rStats.inviteCount == 8, "computeMessageStats mismatch")
        assert(#RvCls.filterMessages(twenty, "apply") == 12 and #RvCls.filterMessages(twenty, "invite") == 8, "filterMessages mismatch")

        local rootNode = makeNode46("Layout", "root")
        local initCount = 0
        local inst = setmetatable({
            root = rootNode, curPage = 1, page_num = 10, tatolPage = 1,
            allData = {}, filteredData = {}, dataList = {},
            userList = makeNode46("TableView", "userList"),
            txt_page = makeNode46("Text", "txt_page"),
            emptyLabel = makeNode46("Text", "emptyLabel"),
            hall = { loadClub = function() end },
            InitGame = function() initCount = initCount + 1 end,
        }, { __index = RvCls })
        inst:initReminderToolbar()
        assert(rootNode:getChildByName("panelReminderSummary") and rootNode:getChildByName("btnRemFilterApply")
            and rootNode:getChildByName("btnRemRefresh") and rootNode:getChildByName("btnRemBatchAgree")
            and rootNode:getChildByName("btnRemBatchRefuse") and rootNode:getChildByName("lblRemHint"),
            "ReminderView:initReminderToolbar must attach all zero-overlap widgets")
        inst:setMessages({ { id = 11, status = 0 }, { id = 12, status = 5 } })
        assert(inst:numberOfCellsInTableView() == 2, "numberOfCellsInTableView must return 2")

        -- 3s refresh cooldown
        assert(inst:onClickRefreshMessages() == true and initCount == 1, "1st ReminderView refresh must proceed")
        nowSec = nowSec + 1
        assert(inst:onClickRefreshMessages() == false and initCount == 1, "2nd ReminderView refresh within 3s must be throttled")
        nowSec = nowSec + 3
        assert(inst:onClickRefreshMessages() == true and initCount == 2, "ReminderView refresh after 3s must proceed")

        -- 5s 2-step arm-then-confirm sequential batch refuse queue
        assert(inst:onClickBatchAction("refuse") == false and #reqs == 0 and inst._batchArmed ~= nil,
            "1st batch refuse click must arm only with 0 network requests")
        nowSec = nowSec + 2
        assert(inst:onClickBatchAction("refuse") == true and #reqs == 1 and reqs[1].data.msgId == 11 and reqs[1].data.status == 3,
            "2nd batch refuse click within 5s must dispatch 1st item sequentially with status=3")
        -- Complete 1st item -> dispatches 2nd item (invite status=5 -> refuse status=7)
        inst:UPDATE_APPLY_FOR_STATUS({ netData = { returnCode = 0 } })
        assert(#reqs == 2 and reqs[2].data.msgId == 12 and reqs[2].data.status == 7,
            "Sequential batch queue must advance to 2nd item with status=7")
        -- Complete 2nd item -> finishes queue, unlocks handlingMsg, triggers single InitGame refresh
        inst:UPDATE_APPLY_FOR_STATUS({ netData = { returnCode = 0 } })
        assert(inst._batchQueue == nil and inst.handlingMsg == false and initCount == 3,
            "Completed batch queue must clear state and refresh list once")
    end

    print("Wave 46 5-hall P0 regression/79 Lua 5.5 compile fixes, B1..B13, IntegralManagement UX #1 & ReminderView UX #2 checks passed")
end)()

-- ==================== Section 42: Wave 47 5-Hall Regressions/Systemic Fixes + UDScoreRecord UX #1 + SubordinateMembers UX #2 ====================
;(function()
    local function readAll(path)
        local f = assert(io.open(path, "rb"), "missing file: " .. path)
        local s = f:read("*a")
        f:close()
        return s
    end

    local function makeNode47(kind, name)
        local n = {
            _kind = kind or "Node", _name = name or "", _children = {}, _visible = true,
            _text = "", _title = "", _x = 0, _y = 0, _w = 100, _h = 40, _bg = nil, _color = nil,
            _clickCb = nil,
        }
        function n:setName(v) self._name = v; return self end
        function n:getName() return self._name end
        function n:setContentSize(sz) self._w = sz.width; self._h = sz.height; return self end
        function n:getContentSize() return { width = self._w, height = self._h } end
        function n:getSize() return { width = self._w, height = self._h } end
        function n:setAnchorPoint() return self end
        function n:getAnchorPoint() return { x = 0, y = 0 } end
        function n:setPosition(x, y)
            if type(x) == "table" then self._x, self._y = x.x, x.y else self._x, self._y = x, y end
            return self
        end
        function n:getPosition() return self._x, self._y end
        function n:setBackGroundColorType() return self end
        function n:setBackGroundColor(c) self._bg = c; return self end
        function n:setBackGroundColorOpacity() return self end
        function n:setScale9Enabled() return self end
        function n:ignoreContentAdaptWithSize() return self end
        function n:setTitleFontName() return self end
        function n:setTitleFontSize() return self end
        function n:setTitleColor(c) self._color = c; return self end
        function n:setTitleText(t) self._title = tostring(t); return self end
        function n:setColor(c) self._color = c; return self end
        function n:setTextColor(c) self._color = c; return self end
        function n:setString(s) self._text = tostring(s); return self end
        function n:getString() return self._text end
        function n:setVisible(v) self._visible = not not v; return self end
        function n:isVisible() return self._visible end
        function n:hide() self._visible = false; return self end
        function n:show() self._visible = true; return self end
        function n:onClick(cb) self._clickCb = cb; return self end
        function n:addClickEventListener(cb) self._clickCb = cb; return self end
        function n:reloadData() self._reloaded = (self._reloaded or 0) + 1 end
        function n:addChild(c)
            table.insert(self._children, c)
            return self
        end
        function n:getChildByName(target)
            for _, c in ipairs(self._children) do
                if c._name == target then return c end
                local nested = c:getChildByName(target)
                if nested then return nested end
            end
            return nil
        end
        return n
    end

    local fiveHalls = {
        { name = "p_main", root = assets },
        { name = "d_main", root = "client/desktop/main" },
        { name = "d_alt",  root = "client/desktop/alternate" },
        { name = "p_alt",  root = "client/platforms/alternate/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets" },
        { name = "p_out",  root = "client/platforms/outer/frameworks/runtime-src/proj.android-studio/app/src/main/assets" },
    }

    -- 1. Static 5-hall verification of Part 1, Part 2 & Part 3 upgrades
    for _, h in ipairs(fiveHalls) do
        local ggm = readAll(h.root .. "/hall/groudgamemanager.lua")
        assert(ggm:find("return {}", 1, true) and not ggm:find("local function safeDecodeJson", 1, true),
            h.name .. " groudgamemanager must return {} from ggmSafeDecode and remove duplicate safeDecodeJson")

        local fp = readAll(h.root .. "/hall/familyCircle/FamilyPartner.lua")
        local fc = readAll(h.root .. "/hall/familyCircle/FamilyCreateLayer.lua")
        assert(not fp:find("onError = function()", 1, true) and fp:find("onFailure = function()", 1, true)
            and not fc:find("onError = function()", 1, true) and fc:find("onFailure = function()", 1, true)
            and fc:find("FamilyCreateLayer.super.onExit(self)", 1, true),
            h.name .. " FamilyPartner/FamilyCreateLayer must use onFailure (not onError) to prevent _submitting deadlock")

        local ucu = readAll(h.root .. "/hall/familyCircle/UserClashUpdateView.lua")
        assert(not ucu:find("removeAllChildren()", 1, true)
            and ucu:find("selectUserLst:removeAllItems()", 1, true)
            and ucu:find("_listSearchUsers:removeAllItems()", 1, true)
            and ucu:find("onFailure = function()", 1, true),
            h.name .. " UserClashUpdateView must replace removeAllChildren with removeAllItems and guard _submitting")

        local qzj = readAll(h.root .. "/hall/familyCircle/statistical_qzj.lua")
        local qtj = readAll(h.root .. "/hall/familyCircle/statistical_qtj.lua")
        assert(qzj:find("statistical_qzj.super.onExit(self)", 1, true)
            and not qzj:find('ReqMgr:delHandle("statistical_qzj"', 1, true)
            and qtj:find("self.infoList or {}", 1, true)
            and qtj:find("statistical_qtj.super.onExit(self)", 1, true),
            h.name .. " statistical_qzj/qtj must fix nil sort, tab-switch delHandle leak, and undeclared global data")

        local psvs = readAll(h.root .. "/hall/familyCircle/PointSetViewSpe.lua")
        local psv = readAll(h.root .. "/hall/familyCircle/PointSetView.lua")
        assert(psvs:find("g_hallMainLayer and g_hallMainLayer.familyMainlayer", 1, true)
            and psvs:find("node.editBox = editBox", 1, true)
            and psv:find("g_hallMainLayer and g_hallMainLayer.familyMainlayer", 1, true)
            and psv:find("node.editBox = editBox", 1, true),
            h.name .. " PointSetViewSpe/PointSetView must guard familyMainlayer and bind node.editBox")

        local sgh = readAll(h.root .. "/hall/scene/result/SG_History.lua")
        local rl = readAll(h.root .. "/hall/scene/group/create/room_list.lua")
        local sl = readAll(h.root .. "/hall/shop/ShopLayer.lua")
        assert(sgh:find('tbl["type"] = queryType', 1, true) and sgh:find("elseif queryType == 2 then", 1, true)
            and rl:find('and parsedRl or {}', 1, true)
            and not sl:find("local table = {}", 1, true) and sl:find("local params = {}", 1, true),
            h.name .. " SG_History/room_list/ShopLayer fixes must be applied across all 5 halls")

        local ud = readAll(h.root .. "/hall/familyCircle/UDScoreRecord.lua")
        local sub = readAll(h.root .. "/hall/familyCircle/SubordinateMembers.lua")
        assert(ud:find("function UDScoreRecord.classifyEntry", 1, true)
            and ud:find("function UDScoreRecord:initUdToolbar()", 1, true)
            and ud:find("math.floor((tonumber(userItem.changeTime) or 0) / 1000)", 1, true)
            and sub:find("function SubordinateMembers.transformMemberList", 1, true)
            and sub:find("function SubordinateMembers:initSubToolbar()", 1, true),
            h.name .. " UDScoreRecord UX #1 & SubordinateMembers UX #2 must be synced across all 5 halls")
    end

    -- Verify desktop majiang GameResult.lua instance-scoped ReqMgr key
    local sampleGr = readAll("client/desktop/main/games/hz_majiang/view/GameResult.lua")
    assert(sampleGr:find('self._reqKey = "GameResult_" .. tostring(self)', 1, true)
        and not sampleGr:find('ReqMgr:addHandle("GameResult", EVENTNAME)', 1, true),
        "Majiang GameResult.lua must use instance-scoped self._reqKey")

    -- 2. Runtime unit test A: UDScoreRecord UX #1 (pure helpers, toolbar widgets, filter, 3s refresh, search UID, float os.date)
    do
        local nowSec = 1700010000
        local initCalls = {}
        local udEnv = setmetatable({
            os = setmetatable({ time = function() return nowSec end }, { __index = os }),
            class = function(_, base) local c = {}; c.__index = c; if base then c.super = base; setmetatable(c, { __index = base }) end; return c end,
            require = function(mod)
                if mod == "hall.NewViewBaseLayer" then return { ctor = function() end, onExit = function() end } end
                if mod == "hall.familyCircle.GetGameName" then return { getName = function(_, op) return op == 302 and "房卡牛牛" or "" end } end
                if mod == "hall.familyCircle.addNumber" then return { new = function() return makeNode47("AddNumber") end } end
                if mod == "hall.Theme" then return { brass = { r=218, g=174, b=92 }, ink = { r=20, g=24, b=22 }, paper = { r=245, g=240, b=228 }, lightMuted = { r=200, g=200, b=200 }, font = "Arial" } end
                return {}
            end,
            cc = { p = function(x,y) return {x=x,y=y} end, size = function(w,h) return {width=w,height=h} end, c3b = function(r,g,b) return {r=r,g=g,b=b} end },
            ccui = { Layout = { create = function() return makeNode47("Layout") end }, Button = { create = function() return makeNode47("Button") end }, Text = { create = function(t) return makeNode47("Text"):setString(t) end }, LayoutBackGroundColorType = { solid = 1 } },
            ReqMgr = { addHandle = function() end, delHandle = function() end, request = function() end },
            viewMgr = { showTip = function() end },
            USER_INFO = { uid = 1001 },
            tolua = { isnull = function() return false end },
            handler = function(o, fn) return function(...) return fn(o, ...) end end,
        }, { __index = _G })
        local UdCls = assert(load(readAll(assets .. "/hall/familyCircle/UDScoreRecord.lua"), "UDScoreRecord_w47", "t", udEnv))()

        assert(UdCls.classifyEntry({ type = 1 }) == "adjust"
            and UdCls.classifyEntry({ type = 3 }) == "rake"
            and UdCls.classifyEntry({ type = 4 }) == "vault"
            and UdCls.classifyEntry({ type = 5 }) == "vault"
            and UdCls.classifyEntry({ type = 6 }) == "game"
            and UdCls.classifyEntry({ type = nil }) == "game",
            "UDScoreRecord.classifyEntry mapping mismatch")
        assert(UdCls.formatDeltaScore(1250) == "+12.50"
            and UdCls.formatDeltaScore(-500) == "-5.00"
            and UdCls.formatDeltaScore(0) == "0.00",
            "UDScoreRecord.formatDeltaScore formatting mismatch")

        local sampleEntries = {
            { type = 1, changePoint = 5000,  nowPoint = 15000, changeTime = 1700000000123, uid = 2001 },
            { type = 3, changePoint = -1200, nowPoint = 13800, changeTime = 1700000001456, uid = 2001 },
            { type = 4, changePoint = -2000, nowPoint = 11800, changeTime = 1700000002789, uid = 2001 },
            { type = 6, changePoint = 800,   nowPoint = 12600, changeTime = 1700000003999, uid = 2001 },
        }
        local uStats = UdCls.computeLedgerStats(sampleEntries)
        assert(uStats.count == 4 and uStats.inTotal == 58 and uStats.outTotal == 32 and uStats.netTotal == 26
            and uStats.counts.adjust == 1 and uStats.counts.rake == 1 and uStats.counts.vault == 1 and uStats.counts.game == 1,
            "UDScoreRecord.computeLedgerStats mismatch")
        assert(#UdCls.filterEntries(sampleEntries, "rake") == 1 and #UdCls.filterEntries(sampleEntries, "all") == 4,
            "UDScoreRecord.filterEntries mismatch")

        local rootNode = makeNode47("Layout", "root")
        local uInst = setmetatable({
            root = rootNode, family_id = 12, click_playerId = nil, curPage = 1, tatolPage = 2,
            _rawEntries = sampleEntries, AllHeHuoRenList = sampleEntries, _typeFilter = "all", _lastRefreshAt = 0,
            userList = makeNode47("TableView", "userList"),
            InitGame = function(_, p, uid) initCalls[#initCalls + 1] = { page = p, uid = uid } end,
        }, { __index = UdCls })
        uInst:initUdToolbar()
        assert(rootNode:getChildByName("panelUdSummary") and rootNode:getChildByName("btnUdSearch")
            and rootNode:getChildByName("btnUdRefresh") and rootNode:getChildByName("btnUdFilterAll")
            and rootNode:getChildByName("btnUdFilterAdjust") and rootNode:getChildByName("btnUdFilterRake")
            and rootNode:getChildByName("btnUdFilterVault") and rootNode:getChildByName("btnUdFilterGame")
            and rootNode:getChildByName("lblUdEmpty"),
            "UDScoreRecord:initUdToolbar must attach all 9 zero-overlap widgets")
        -- Test float changeTime does NOT throw in Lua 5.5 os.date
        local cell = {
            txt_gameName = makeNode47("Text"), txt_id = makeNode47("Text"), txt_uid = makeNode47("Text"),
            txt_score = makeNode47("Text"), txt_nowScore = makeNode47("Text"), txt_time = makeNode47("Text"),
        }
        uInst:initCellInfo(cell, sampleEntries[1], 1)
        assert(cell.txt_score:getString() == "+50.00" and cell.txt_time:getString() ~= "",
            "UDScoreRecord:initCellInfo must format float ms timestamp and signed delta cleanly")
        uInst:setTypeFilter("rake")
        assert(#uInst.AllHeHuoRenList == 1 and uInst._udEmptyLbl:isVisible() == false, "UDScoreRecord filter rake failed")
        assert(uInst:onClickRefreshUd() == true and #initCalls == 1, "1st UDScoreRecord refresh must proceed")
        nowSec = nowSec + 1
        assert(uInst:onClickRefreshUd() == false and #initCalls == 1, "2nd UDScoreRecord refresh within 3s must be throttled")
        nowSec = nowSec + 3
        assert(uInst:onClickRefreshUd() == true and #initCalls == 2, "UDScoreRecord refresh after 3s must proceed")
        uInst:onApplySearchUid({ number = 8899 })
        assert(uInst.click_playerId == 8899 and initCalls[#initCalls].uid == 8899 and initCalls[#initCalls].page == 1,
            "UDScoreRecord:onApplySearchUid must update click_playerId and query page 1")
    end

    -- 3. Runtime unit test B: SubordinateMembers UX #2 (pure helpers, toolbar widgets, sort/filter/reset, 3s refresh, setData page fallback)
    do
        local nowSec = 1700020000
        local initCalls = {}
        local subEnv = setmetatable({
            os = setmetatable({ time = function() return nowSec end }, { __index = os }),
            class = function(_, base) local c = {}; c.__index = c; if base then c.super = base; setmetatable(c, { __index = base }) end; return c end,
            require = function(mod)
                if mod == "hall.NewViewBaseLayer" then return { ctor = function() end, onExit = function() end } end
                if mod == "hall.Theme" then return { brass = { r=218, g=174, b=92 }, ink = { r=20, g=24, b=22 }, paper = { r=245, g=240, b=228 }, lightMuted = { r=200, g=200, b=200 }, font = "Arial" } end
                return {}
            end,
            cc = { p = function(x,y) return {x=x,y=y} end, size = function(w,h) return {width=w,height=h} end, c3b = function(r,g,b) return {r=r,g=g,b=b} end },
            ccui = { Layout = { create = function() return makeNode47("Layout") end }, Button = { create = function() return makeNode47("Button") end }, Text = { create = function(t) return makeNode47("Text"):setString(t) end }, LayoutBackGroundColorType = { solid = 1 } },
            ReqMgr = { addHandle = function() end, delHandle = function() end, request = function() end },
            viewMgr = { showTip = function() end },
            USER_INFO = { uid = 9999 }, -- intentionally NOT in page list to verify page-aggregate fallback!
            tolua = { isnull = function() return false end },
            handler = function(o, fn) return function(...) return fn(o, ...) end end,
            dump = function() end,
        }, { __index = _G })
        local SubCls = assert(load(readAll(assets .. "/hall/familyCircle/SubordinateMembers.lua"), "SubordinateMembers_w47", "t", subEnv))()

        local members = {
            { playerId = 301, playCountToday = 0, xiaohaoToday = 0,    gongxianToday = 0,    xiaohaoYesterday = 1000, teamPlayCountYesterday = 4 },
            { playerId = 302, playCountToday = 3, xiaohaoToday = 2500, gongxianToday = 800,  xiaohaoYesterday = 2000, teamPlayCountYesterday = 6 },
            { playerId = 303, playCountToday = 1, xiaohaoToday = 1000, gongxianToday = 1500, xiaohaoYesterday = 500,  teamPlayCountYesterday = 2 },
        }
        assert(SubCls.isActiveToday(members[1]) == false
            and SubCls.isActiveToday(members[2]) == true
            and SubCls.isActiveToday(members[3]) == true,
            "SubordinateMembers.isActiveToday mismatch")
        local pStats = SubCls.computePageStats(members)
        assert(pStats.total == 3 and pStats.activeToday == 2 and pStats.todayCost == 35
            and pStats.yesterdayCost == 35 and pStats.todayContrib == 23 and pStats.yesterdayTeamPlay == 12,
            "SubordinateMembers.computePageStats mismatch")
        local byCost = SubCls.transformMemberList(members, "cost", false)
        assert(byCost[1].playerId == 302 and byCost[2].playerId == 303, "sort by cost DESC failed")
        local byContribActive = SubCls.transformMemberList(members, "contrib", true)
        assert(#byContribActive == 2 and byContribActive[1].playerId == 303 and byContribActive[2].playerId == 302,
            "activeOnly + sort by contrib DESC failed")

        local rootNode = makeNode47("Layout", "root")
        local sInst = setmetatable({
            root = rootNode, family_id = 12, userId = 88, curPage = 2, tatolPage = 3,
            _rawList = members, AllHeHuoRenList = members, _sortMode = "default", _activeOnly = false, _lastRefreshAt = 0,
            userList = makeNode47("TableView", "userList"),
            txt_allXH = makeNode47("Text", "txt_allXH"),
            z_jifen = makeNode47("Text", "z_jifen"),
            InitGame = function(_, p) initCalls[#initCalls + 1] = p end,
        }, { __index = SubCls })
        sInst:initSubToolbar()
        assert(rootNode:getChildByName("panelSubSummary") and rootNode:getChildByName("btnSubSortDefault")
            and rootNode:getChildByName("btnSubSortCost") and rootNode:getChildByName("btnSubSortContrib")
            and rootNode:getChildByName("btnSubFilterActive") and rootNode:getChildByName("lblSubHint")
            and rootNode:getChildByName("btnSubReset") and rootNode:getChildByName("btnSubRefresh")
            and rootNode:getChildByName("lblSubEmpty"),
            "SubordinateMembers:initSubToolbar must attach all 9 zero-overlap widgets")
        -- Verify setData page-aggregate fallback when USER_INFO.uid is not in current page
        sInst:setData()
        assert(sInst.txt_allXH:getString() == "12" and sInst.z_jifen:getString() == "35.00",
            "SubordinateMembers:setData must fallback to page aggregate when self row absent, got: "
                .. tostring(sInst.txt_allXH:getString()) .. "/" .. tostring(sInst.z_jifen:getString()))
        sInst:setSortMode("contrib")
        assert(sInst.AllHeHuoRenList[1].playerId == 303, "setSortMode('contrib') failed")
        sInst:toggleActiveOnly()
        assert(#sInst.AllHeHuoRenList == 2, "toggleActiveOnly failed")
        sInst:onClickResetFilter()
        assert(sInst._sortMode == "default" and sInst._activeOnly == false and #sInst.AllHeHuoRenList == 3,
            "onClickResetFilter must restore default sort and full list")
        assert(sInst:onClickRefreshSub() == true and #initCalls == 1, "1st SubordinateMembers refresh must proceed")
        nowSec = nowSec + 1
        assert(sInst:onClickRefreshSub() == false and #initCalls == 1, "2nd SubordinateMembers refresh within 3s must be throttled")
        nowSec = nowSec + 3
        assert(sInst:onClickRefreshSub() == true and #initCalls == 2, "SubordinateMembers refresh after 3s must proceed")
    end

    -- 4. Runtime unit test C: statistical_qzj nil-safe table.sort & onExit delHandle cleanup
    do
        local delKeys = {}
        local qzjEnv = setmetatable({
            class = function(_, base) local c = {}; c.__index = c; if base then c.super = base; setmetatable(c, { __index = base }) end; return c end,
            require = function(mod)
                if mod == "hall.NewViewBaseLayer" then return { ctor = function() end, onExit = function() end } end
                return {}
            end,
            cc = { p = function(x,y) return {x=x,y=y} end },
            ReqMgr = { addHandle = function() end, delHandle = function(_, k) delKeys[#delKeys + 1] = k end },
        }, { __index = _G })
        local QzjCls = assert(load(readAll(assets .. "/hall/familyCircle/statistical_qzj.lua"), "statistical_qzj_w47", "t", qzjEnv))()
        local pxT = {}
        for i = 1, 7 do pxT[i] = { getPosition = function() return { x = i * 10, y = 20 } end } end
        local qInst = setmetatable({
            _reqKey = "statistical_qzj_unit",
            pxIndexSp = makeNode47("Sprite"),
            pxTexts = pxT,
            lastSortIndex = -1,
            sortUp = true,
            rightListShowInfo = {
                { uid = 1, changePoint = nil, playCount = nil, dyjCount = 2 },
                { uid = 2, changePoint = 500, playCount = 3,   dyjCount = nil },
            },
        }, { __index = QzjCls })
        for _, col in ipairs({ 1, 3, 4, 5, 6, 7 }) do
            qInst:sortRightListShowInfo(col, true)
        end
        qInst:onExit()
        assert(delKeys[1] == "statistical_qzj_unit", "statistical_qzj:onExit must release self._reqKey")
    end

    print("Wave 47 5-hall P0/P1/P2 fixes, statistical_qzj nil-safe sort, UDScoreRecord UX #1 & SubordinateMembers UX #2 checks passed")
end)()

print("ALL ANDROID UI POLISH CHECKS PASSED")

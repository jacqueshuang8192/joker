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
assert(findText(card, "阿满") and findText(card, "版本 1.2.13"))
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

print("ALL ANDROID UI POLISH CHECKS PASSED")

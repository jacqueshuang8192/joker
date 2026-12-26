--[[
* author:   zwm
* date:     2019-03-21
* describe: 设置界面
* explain:  如果要继承 ViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照hallMainLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]

local ViewBaseLayer = require("hall.NewViewBaseLayer")
-- local ViewBaseLayer = require("hall.ViewBaseLayer")
local SettingLayer = class("SettingLayer", ViewBaseLayer)

function SettingLayer:showSetting(isShow, bgData)
    if not (SCENENOW and SCENENOW["scene"]) then return end
    if SCENENOW["scene"]:getChildByTag(1000) ~= nil then
        SCENENOW["scene"]:removeChildByTag(1000)
    end
    self.new(isShow, bgData):addTo(SCENENOW["scene"], 1000)
end

function SettingLayer:ctor(showBtn, bgData)
    self.parentLayer = self:getParent()
    self.bgData = bgData or {}
    local csbPath = "hall/res/setting/hallSettingLayer.csb"
    SettingLayer.super.ctor(self, csbPath)
    GameUtils.setNodeNameBindObj(self._csbNode)
    self:enableMask(true)
    self:setClickMaskClose()
    -- self.versionTxt:hide()
    self:initInfo(showBtn)
    self:initCardNode()
    self:initCuopaiNode()
    self:setTag(1000)

    self:initBgMusicNode()
    -- self:initChoseBg(showBtn)
    -- self:initTableNode()
    self.panel_chosebg:hide()
    self.tableNode:hide()
   
    --[[local SCREEN_WIDTH = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize().width
    self.settingBg:setPositionX(SCREEN_WIDTH/2)--]]

    
end

function SettingLayer:initCuopaiNode( )
    local cuopaiDatas = self.bgData.cuopaiDatas
    local cuopaiPath = cc.UserDefault:getInstance():getIntegerForKey("cuopaiType_"..tostring(USER_INFO and USER_INFO.level or 0), 1)

    for idx = 1, 3 do
        local cuopaiVw = self.cuopaiNode["cuopai"..idx]:hide()
        cuopaiVw.index = idx
        cuopaiVw:onClick(handler(self, self.onClickCuopai))
        cuopaiVw.btn_cuopai:setEnabled(cuopaiPath ~= idx)
    end

    if cuopaiDatas then
        self.cuopaiNode:show()
        for idx, cuopaiData in ipairs(cuopaiDatas) do
            local cuopaiVw = self.cuopaiNode["cuopai"..idx]:show()
            cuopaiVw.txt_cuopai:setString(cuopaiData.txt)
        end
    else
        self.cuopaiNode:hide()
    end
end

function SettingLayer:initCardNode( )
    local cardDatas = self.bgData.cardDatas
    local cardPath = cc.UserDefault:getInstance():getIntegerForKey("cardType_"..tostring(USER_INFO and USER_INFO.level or 0), 1)

    for idx = 1, 3 do
        local cardVw = self.cardNode["card"..idx]:hide()
        cardVw.index = idx
        cardVw:onClick(handler(self, self.onClickCard))
        cardVw.btn_card:setEnabled(cardPath ~= idx)
    end

    if cardDatas then
        self.cardNode:show()
        for idx, cardData in ipairs(cardDatas) do
            local cardVw = self.cardNode["card"..idx]:show()
            cardVw.txt_card:setString(cardData.txt)
            cardVw.img_card:loadTexture(cardData.path)
            cardVw.img_card:setScale(cardData.scale)
            cardVw.img_card:ignoreContentAdaptWithSize(true)
        end
    else
        self.cardNode:hide()
    end
end

function SettingLayer:initTableNode()
    if USER_INFO.level == 0 then  --大厅
        local tablePath = cc.UserDefault:getInstance():getIntegerForKey("tablePath", 1)
        for idx = 1, 2 do
            local tableVw = self.tableNode:getChildByName("table"..idx)
            tableVw.index = idx
            tableVw:onClick(handler(self, self.onClickTable))
            tableVw.btn_table:setEnabled(tablePath ~= idx)
        end
    else
        self.tableNode:setVisible(false)
    end
end

function SettingLayer:onClickTable(event)
    local target = event.target

    for idx = 1, 2 do
        local tableVw = self.tableNode:getChildByName("table"..idx)
        tableVw:setEnabled(true)
        tableVw.btn_table:setEnabled(true)
    end

    target:setEnabled(false)
    target.btn_table:setEnabled(false)
    cc.UserDefault:getInstance():setIntegerForKey("tablePath", target.index)
    cc.UserDefault:getInstance():flush()

    if SCENENOW and SCENENOW["scene"] and SCENENOW["scene"].hallMainLayer and SCENENOW["scene"].hallMainLayer.familyMainlayer and SCENENOW["scene"].hallMainLayer.familyMainlayer.onChangeTableBg then
        SCENENOW["scene"].hallMainLayer.familyMainlayer:onChangeTableBg()
    end 
        
end


function SettingLayer:initBgMusicNode( )
	if HasThreeBgm and  HasThreeBgm > 0  then
		local musicPath = cc.UserDefault:getInstance():getIntegerForKey("bgMusicType_"..tostring(USER_INFO and USER_INFO.level or 0), 1)

		for idx = 1, 3 do
	        local musicVw = self.bgMusicNode:getChildByName("music"..idx)
	        musicVw.index = idx
	        musicVw:onClick(handler(self, self.onClickMusic))
	        musicVw.btn_music:setEnabled(musicPath ~= idx)
	        if musicVw.txt_music and musicVw.btn_music then
	            local minX = musicVw.btn_music:getPositionX() + musicVw.btn_music:getContentSize().width / 2 + 10
	            if musicVw.txt_music:getPositionX() < minX then
	                musicVw.txt_music:setPositionX(minX)
	            end
	        end
    	end
	else
		self.bgMusicNode:setVisible(false)
	end
end

function SettingLayer:onClickMusic(event)
    local target = event.target

    for idx = 1, 3 do
        local musicVw = self.bgMusicNode:getChildByName("music"..idx)
        musicVw:setEnabled(true)
        musicVw.btn_music:setEnabled(true)
    end

    target:setEnabled(false)
    target.btn_music:setEnabled(false)
    cc.UserDefault:getInstance():setIntegerForKey("bgMusicType_"..tostring(USER_INFO and USER_INFO.level or 0), target.index)
    cc.UserDefault:getInstance():flush()
    if SCENENOW and SCENENOW.scene and SCENENOW.scene.ChoseBgMusic then
    	SCENENOW.scene:ChoseBgMusic()
    end
    
end

function SettingLayer:onClickCard(event)
    local target = event.target
    for idx = 1, 3 do
        local cardVw = self.cardNode and self.cardNode["card"..idx]
        if cardVw then
            cardVw:setEnabled(true)
            if cardVw.btn_card then cardVw.btn_card:setEnabled(true) end
        end
    end
    target:setEnabled(false)
    if target.btn_card then target.btn_card:setEnabled(false) end
    local levelKey = tostring(USER_INFO and USER_INFO.level or 0)
    cc.UserDefault:getInstance():setIntegerForKey("cardType_"..levelKey, target.index)
    cc.UserDefault:getInstance():flush()
    if SCENENOW and SCENENOW.scene and SCENENOW.scene.changeCard then
        SCENENOW.scene:changeCard()
    end
end

function SettingLayer:onClickCuopai(event)
    local target = event.target
    for idx = 1, 3 do
        local cuopaiVw = self.cuopaiNode and self.cuopaiNode["cuopai"..idx]
        if cuopaiVw then
            cuopaiVw:setEnabled(true)
            if cuopaiVw.btn_cuopai then cuopaiVw.btn_cuopai:setEnabled(true) end
        end
    end
    target:setEnabled(false)
    if target.btn_cuopai then target.btn_cuopai:setEnabled(false) end
    local levelKey = tostring(USER_INFO and USER_INFO.level or 0)
    cc.UserDefault:getInstance():setIntegerForKey("cuopaiType_"..levelKey, target.index)
    cc.UserDefault:getInstance():flush()
end

function SettingLayer:initInfo(showBtn)
    self.btnQuitGame:setVisible(false)
    self.btnExchange:setVisible(showBtn)

    self.musicImg:addTouchEventListener(handler(self, self.onClickBtnVoice))
    self.effectImg:addTouchEventListener(handler(self, self.onClickBtnVoice))

    self:setUserInfo()
    self:initSliders()
    self:setBtnPos()

    self.versionTxt:setString(self:getVersion())
    self.versionTxt:setTouchEnabled(isShowVerifyBt)
    self.versionTxt:onClick(
            function(event)
                if isShowVerifyBt then
                    --移除自身
                    if isOpenControl then
                        isOpenControl = false
                    else
                        --显示检验界面
                        require(Verify_filePath):showScene()
                    end
                end
            end)
end

function SettingLayer:setUserInfo()
    if not (self.root and self.btnExchange and self.btnExchange:isVisible() and USER_INFO and USER_INFO.uid) then return end
    local existing = self.root:getChildByName("qiangyunAccountCard")
    if existing then existing:removeFromParent() end
    local theme = require("hall.Theme")
    local cardW, cardH = 668, 102
    local cx = self.btnExchange:getPositionX()
    local cy = self.btnExchange:getPositionY() + 108
    local card
    if ccui and ccui.ImageView and ccui.ImageView.create then
        card = ccui.ImageView:create("hall/res/qiangyun/popup/inset.png")
        card:setScale9Enabled(true)
        card:setCapInsets(cc.rect(24, 24, 48, 48))
        card:setName("qiangyunAccountCard")
        card:setAnchorPoint(cc.p(0.5, 0.5))
        card:setContentSize(cc.size(cardW, cardH))
        card:setPosition(cx, cy)
        card:setTouchEnabled(false)
    else
        card = ccui.Layout:create()
        card:setName("qiangyunAccountCard")
        card:setAnchorPoint(cc.p(0.5, 0.5))
        card:setContentSize(cc.size(cardW, cardH))
        card:setPosition(cx, cy)
        card:setBackGroundColorType(1)
        card:setBackGroundColor(theme.line)
        card:setTouchEnabled(false)
    end
    local inner = ccui.Layout:create()
    inner:setContentSize(cc.size(cardW - 2, cardH - 2))
    inner:setPosition(1, 1)
    inner:setBackGroundColorType(0)
    inner:setTouchEnabled(false)
    card:addChild(inner)
    local accent = ccui.Layout:create()
    accent:setContentSize(cc.size(4, cardH - 26))
    accent:setPosition(16, 13)
    accent:setBackGroundColorType(1)
    accent:setBackGroundColor(theme.brass)
    accent:setTouchEnabled(false)
    inner:addChild(accent)
    local nick = ccui.Text:create(tostring(USER_INFO.nick or USER_INFO.account or "玩家"), theme.titleFont, 23)
    nick:setAnchorPoint(cc.p(0, 0.5))
    nick:setPosition(34, 72)
    nick:setColor(theme.paper)
    inner:addChild(nick)
    local meta = "ID  " .. tostring(USER_INFO.uid) .. "    ·    房卡  " .. tostring(tonumber(USER_INFO.cardCount) or 0)
    local detail = ccui.Text:create(meta, theme.font, 17)
    detail:setAnchorPoint(cc.p(0, 0.5))
    detail:setPosition(34, 44)
    detail:setColor(theme.lightMuted)
    inner:addChild(detail)

    local hasUser = USER_INFO.hasUsername == true or (type(USER_INFO.username) == "string" and USER_INFO.username ~= "")
    local wxBound = USER_INFO.wechatBound == true
    local bindLine = (hasUser and ("账号 " .. tostring(USER_INFO.username or USER_INFO.account or "已配置")) or "用户名未配置")
        .. "    ·    " .. (wxBound and "微信已绑定" or "微信未绑定")
    local securityText = ccui.Text:create(bindLine, theme.font, 15)
    securityText:setAnchorPoint(cc.p(0, 0.5))
    securityText:setPosition(34, 19)
    securityText:setColor((hasUser and wxBound) and theme.brass or theme.lightMuted)
    inner:addChild(securityText)

    local ver = ccui.Text:create(self:getVersion(), theme.font, 15)
    ver:setAnchorPoint(cc.p(1, 0.5))
    ver:setPosition(cardW - 20, 76)
    ver:setColor(theme.brass)
    inner:addChild(ver)

    local actionCaption = not hasUser and "配置用户名" or (not wxBound and "绑定微信" or "账号安全")
    local actionBtn = ccui.Button:create()
    actionBtn:setName("btnAccountSecurity")
    actionBtn:ignoreContentAdaptWithSize(false)
    actionBtn:setContentSize(cc.size(132, 38))
    actionBtn:setPosition(cardW - 86, 32)
    local okSkin, popupSkin = pcall(require, "hall.PopupSkin")
    if okSkin and popupSkin and popupSkin.button then
        popupSkin.button(actionBtn, (not hasUser or not wxBound) and "accent" or "button", "pressed", "disabled", actionCaption)
        actionBtn:setTitleFontSize(17)
    else
        actionBtn:setTitleText(actionCaption)
    end
    local function openSecurity()
        local sec = require("hall.login.AccountSecurityView")
        local host = SCENENOW and SCENENOW.scene or self:getParent()
        if not hasUser then
            sec.openSetupUsername(host, {
                suggestedUsername = USER_INFO.suggestedUsername,
                onSuccess = function()
                    if not tolua.isnull(self) then self:setUserInfo() end
                end,
            })
        else
            sec.openAccountCenter(host, function()
                if not tolua.isnull(self) then self:setUserInfo() end
            end)
        end
    end
    actionBtn:setTouchEnabled(true)
    actionBtn:addClickEventListener(openSecurity)
    inner:addChild(actionBtn)

    local copyBtn = ccui.Button:create()
    copyBtn:setName("btnCopyUid")
    pcall(function() copyBtn:ignoreContentAdaptWithSize(false) end)
    copyBtn:setContentSize(cc.size(96, 38))
    copyBtn:setPosition(cardW - 216, 32)
    if okSkin and popupSkin and popupSkin.button then
        popupSkin.button(copyBtn, "button", "pressed", "disabled", "复制ID")
        pcall(function() copyBtn:setTitleFontSize(16) end)
    else
        copyBtn:setTitleText("复制ID")
    end
    copyBtn:setTouchEnabled(true)
    copyBtn:addTouchEventListener(function(_, ev)
        if ev == TOUCH_EVENT_ENDED then self:copyPlayerUid() end
    end)
    inner:addChild(copyBtn)

    self.root:addChild(card, 2)
    if not self._accountStatusFetched and HttpAddr and USER_INFO.token then
        self._accountStatusFetched = true
        local okSec, sec = pcall(require, "hall.login.AccountSecurityView")
        if okSec and sec and sec.fetchStatus then
            sec.fetchStatus(self, function(data)
                if data and not tolua.isnull(self) then self:setUserInfo() end
            end)
        end
    end
end

local function soundButton(button, enabled)
    local base = "hall/res/qiangyun/popup/" .. (enabled and "sound" or "mute")
    local size = button:getContentSize()
    button:ignoreContentAdaptWithSize(false)
    button:loadTextures(base .. ".png", base .. "-down.png", base .. ".png")
    button:setContentSize(size)
    button:setColor(cc.c3b(255,255,255))
end

function SettingLayer:initSliders()
    local musicPrecent = cc.UserDefault:getInstance():getFloatForKey("MusicVolume")*100
    local effectPrecent = cc.UserDefault:getInstance():getFloatForKey("EffectsVolume")*100
    self.lastMusicVolume = musicPrecent > 0 and musicPrecent or 50
    self.lastEffectVolume = effectPrecent > 0 and effectPrecent or 50
    self.sliderMusic:setPercent(musicPrecent)
    self.sliderEffect:setPercent(effectPrecent)
    self.sliderMusic:addEventListener(handler(self, self.callbackSlider))
    self.sliderEffect:addEventListener(handler(self, self.callbackSlider))

    if musicPrecent == 0 then
        MUSIC_ON = false
        soundButton(self.musicImg, MUSIC_ON)
    else
        MUSIC_ON = true
        soundButton(self.musicImg, MUSIC_ON)
    end

    if effectPrecent == 0 then
        SOUND_ON = false
        soundButton(self.effectImg, SOUND_ON)
    else
        SOUND_ON = true
        soundButton(self.effectImg, SOUND_ON)
    end
    self:mountMuteAllButton()
    self:syncMuteAllButton()
end

function SettingLayer:callbackSlider(sender, eventType)
    if eventType == ccui.SliderEventType.percentChanged then
        local amount = sender:getPercent()
        local audioEngine = cc.SimpleAudioEngine:getInstance()
        if sender == self.sliderMusic then
            audioEngine:setMusicVolume(amount / 100)
            cc.UserDefault:getInstance():setFloatForKey("MusicVolume", amount / 100)
            pcall(function() cc.UserDefault:getInstance():flush() end)
            if amount == 0 then
                MUSIC_ON = false
                soundButton(self.musicImg, MUSIC_ON)
            else
                self.lastMusicVolume = amount
                MUSIC_ON = true
                soundButton(self.musicImg, MUSIC_ON)
            end

        elseif sender == self.sliderEffect then
            audioEngine:setEffectsVolume(amount / 100)
            cc.UserDefault:getInstance():setFloatForKey("EffectsVolume", amount / 100)
            if amount == 0 then
                SOUND_ON = false
                soundButton(self.effectImg, SOUND_ON)
            else
                self.lastEffectVolume = amount
                SOUND_ON = true
                soundButton(self.effectImg, SOUND_ON)
            end
        end
        self:syncMuteAllButton()
    end
end

function SettingLayer:initChoseBg(showBtn)
    self.choseBgBtns = {}
    local selectIdx = 1
    if USER_INFO["level"] == 376 or USER_INFO["level"] == 612 or self.bgData.bg or USER_INFO["level"] == 0 then
        selectIdx = cc.UserDefault:getInstance():getIntegerForKey("GameBgType" .. USER_INFO["level"],1)
    elseif USER_INFO["level"] == 395 then
        selectIdx = cc.UserDefault:getInstance():getIntegerForKey("GameBgType" .. USER_INFO["level"],2)
    else
        selectIdx = cc.UserDefault:getInstance():getIntegerForKey("GameBgType",1)
    end
    for i=1,3 do
        table.insert(self.choseBgBtns,self.panel_chosebg:getChildByName("btnChoseBg_"..i))
        self.choseBgBtns[i]:setEnabled(selectIdx ~= i)
        self.choseBgBtns[i]:setTag(i)
        self.choseBgBtns[i]:addTouchEventListener(handler(self , self.onClickChoseBg))
        local image = self.panel_chosebg:getChildByName("Image_bg"..i)
        image:setTag(i)
        image:setTouchEnabled(true)
        image:addTouchEventListener(handler(self , self.onClickChoseBg))

        --换小桌布背景
        if USER_INFO["level"] == 376 or USER_INFO["level"] == 612 then
            self.panel_chosebg:getChildByName("Image_bg"..i):loadTexture("hall/res/setting/image/bg_small"..i.."_376.png")
        elseif USER_INFO["level"] == 391  then
            self.panel_chosebg:getChildByName("Image_bg"..i):loadTexture("xplp_majiang/res/GameScene/show_bg_"..i.."_small.png")
        elseif USER_INFO["level"] == 395 then
            self.panel_chosebg:getChildByName("Image_bg"..i):loadTexture("hall/res/setting/image/bg_small"..i.."_"..USER_INFO["level"]..".png")
        elseif USER_INFO["level"] == 0  then
            --有大厅的 和俱乐部大厅的
            if not showBtn then
                self.panel_chosebg:getChildByName("Image_bg"..i):loadTexture("hall/res/setting/image/friend_bg_small"..i.."_0.png")
            else
                self.panel_chosebg:getChildByName("Image_bg"..i):loadTexture("hall/res/setting/image/bg_small"..i.."_0.png")
            end
        else
            self.panel_chosebg:getChildByName("Image_bg"..i):loadTexture("hall/res/setting/image/bg_small"..i..".png")
        end


        if self.bgData.bg then
            self.panel_chosebg:getChildByName("Image_bg"..i):ignoreContentAdaptWithSize(false)
            self.panel_chosebg:getChildByName("Image_bg"..i):loadTexture(self.bgData.bg[i])
        end
    end

    if USER_INFO["level"] == 376 or USER_INFO["level"] == 612 or USER_INFO["level"] == 391  or USER_INFO["level"] == 395 then
        self.panel_chosebg:getChildByName("Text_zi"):setString("健康绿")
        self.panel_chosebg:getChildByName("Text_lv"):setString("好运蓝")
        self.panel_chosebg:getChildByName("Text_n"):setString("幸运灰")
    end
    if self.bgData.str then
        self.panel_chosebg:getChildByName("Text_zi"):setString(self.bgData.str[1] or "")
        self.panel_chosebg:getChildByName("Text_lv"):setString(self.bgData.str[2] or "")
        self.panel_chosebg:getChildByName("Text_n"):setString(self.bgData.str[3] or "")
    end
end

function SettingLayer:setBtnPos()
    local nameTab = {"musicTxt","effectTxt","musicImg","effectImg","sliderMusic","sliderEffect"}

    if USER_INFO["level"] == 376 or USER_INFO["level"] == 612  
        or USER_INFO["level"] == 391  or self.bgData.bg or USER_INFO["level"] == 0 or USER_INFO["level"] == 395
    then
         self.sound:setPositionY(442)
         self.panel_chosebg:setVisible(true)
    else
        self.panel_chosebg:setVisible(false)
    end

end


function SettingLayer:onClickChoseBg(sender, event)
    local tag = sender:getTag()
    if event == TOUCH_EVENT_BEGAN then
        
    elseif  event == TOUCH_EVENT_CANCELED then
        
    elseif event == TOUCH_EVENT_ENDED then
        for i=1,#self.choseBgBtns do
            if i == tag then
                self.choseBgBtns[i]:setEnabled(false)
                --换背景逻辑
                if USER_INFO["level"] == 376 or USER_INFO["level"] == 612 or USER_INFO["level"] == 391  or self.bgData.bg or USER_INFO["level"] == 0 or USER_INFO["level"] == 395 then
                    cc.UserDefault:getInstance():setIntegerForKey("GameBgType" .. USER_INFO["level"] ,i)
                else
                    cc.UserDefault:getInstance():setIntegerForKey("GameBgType",i)
                end

                if SCENENOW["scene"].onChangeBg then
                    SCENENOW["scene"]:onChangeBg()
                end
            else
                self.choseBgBtns[i]:setEnabled(true)
            end
        end
    end
end


function SettingLayer:getVersion()
    return "版本 1.2.14"
end

function SettingLayer:onClickBtnQuitGame(sender, event)
end

function SettingLayer:onClickBtnExchange(sender, event)
    require("hall.tips.CommonTips"):showTips({
        type = 2,
        title = "退出账号",
        content = "确定退出当前账号并返回登录页吗？",
        callBackSure = function()
            require("hall.login.PlayerSession").logout()
        end
    })
end

function SettingLayer:onClickBtnVoice(sender, event)

    if event == TOUCH_EVENT_ENDED then
        local name = sender:getName()
        local audioEngine = cc.SimpleAudioEngine:getInstance()

        if name == "musicImg" then
            if MUSIC_ON == true then
                local current = cc.UserDefault:getInstance():getFloatForKey("MusicVolume") * 100
                if current > 0 then self.lastMusicVolume = current end
                MUSIC_ON = false
                audioEngine:setMusicVolume(0)
                cc.UserDefault:getInstance():setFloatForKey("MusicVolume", 0)
                soundButton(sender, MUSIC_ON)
            else
                MUSIC_ON = true
                local amount = (self.lastMusicVolume and self.lastMusicVolume > 0) and self.lastMusicVolume or 50
                audioEngine:setMusicVolume(amount / 100)
                cc.UserDefault:getInstance():setFloatForKey("MusicVolume", amount / 100)
                soundButton(sender, MUSIC_ON)
            end

            local musicPrecent = cc.UserDefault:getInstance():getFloatForKey("MusicVolume")*100
            self.sliderMusic:setPercent(musicPrecent)
        elseif name == "effectImg" then

            if SOUND_ON == true then
                local current = cc.UserDefault:getInstance():getFloatForKey("EffectsVolume") * 100
                if current > 0 then self.lastEffectVolume = current end
                SOUND_ON = false
                audioEngine:setEffectsVolume(0)
                cc.UserDefault:getInstance():setFloatForKey("EffectsVolume", 0)
                soundButton(sender, SOUND_ON)
            else
                SOUND_ON = true
                local amount = (self.lastEffectVolume and self.lastEffectVolume > 0) and self.lastEffectVolume or 50
                audioEngine:setEffectsVolume(amount / 100)
                cc.UserDefault:getInstance():setFloatForKey("EffectsVolume", amount / 100)
                soundButton(sender, SOUND_ON)
            end
            local effectPrecent = cc.UserDefault:getInstance():getFloatForKey("EffectsVolume")*100
            self.sliderEffect:setPercent(effectPrecent)
        end
        pcall(function() cc.UserDefault:getInstance():flush() end)
        self:syncMuteAllButton()
    end
end

function SettingLayer:onClickBtnClose(sender, event)
    self:removeSelf()
end


function SettingLayer:copyPlayerUid()
    local uidStr = tostring(USER_INFO and USER_INFO.uid or "")
    if uidStr == "" then return false end
    local okSup, supApi = pcall(require, "hall.support.SupportApi")
    if okSup and supApi and supApi.copyToClipboard then
        return supApi.copyToClipboard("玩家 ID", "已复制玩家 ID：" .. uidStr, uidStr)
    end
    pcall(function()
        require(GameSetting_filePath or "hall.GameSetting"):copyToClipboard(uidStr)
    end)
    pcall(function()
        require("hall.tool.viewManager"):showTip({text = "已复制玩家 ID：" .. uidStr})
    end)
    return true
end

function SettingLayer:mountMuteAllButton()
    if not (self.root and ccui and ccui.Button and ccui.Button.create) then return end
    local old = self.root.getChildByName and self.root:getChildByName("btnMuteAll") or nil
    if old then
        self.btnMuteAll = old
        return
    end
    local btn = ccui.Button:create()
    btn:setName("btnMuteAll")
    pcall(function() btn:ignoreContentAdaptWithSize(false) end)
    btn:setContentSize(cc.size(116, 36))
    local okSkin, popupSkin = pcall(require, "hall.PopupSkin")
    if okSkin and popupSkin and popupSkin.button then
        popupSkin.button(btn, "button", "pressed", "disabled", "一键静音")
        pcall(function() btn:setTitleFontSize(16) end)
    else
        btn:setTitleText("一键静音")
    end
    local rx = (self.btnExchange and self.btnExchange.getPositionX and self.btnExchange:getPositionX() or 420) + 276
    btn:setPosition(rx, 476)
    btn:setTouchEnabled(true)
    btn:addTouchEventListener(function(_, ev)
        if ev == TOUCH_EVENT_ENDED then self:toggleMuteAll() end
    end)
    self.root:addChild(btn, 3)
    self.btnMuteAll = btn
end

function SettingLayer:syncMuteAllButton()
    local btn = self.btnMuteAll
    if not btn then return end
    local allMuted = (not MUSIC_ON) and (not SOUND_ON)
    local caption = allMuted and "恢复声音" or "一键静音"
    local okSkin, popupSkin = pcall(require, "hall.PopupSkin")
    if okSkin and popupSkin and popupSkin.button then
        popupSkin.button(btn, allMuted and "accent" or "button", "pressed", "disabled", caption)
        pcall(function() btn:setTitleFontSize(16) end)
    elseif btn.setTitleText then
        btn:setTitleText(caption)
    end
end

function SettingLayer:toggleMuteAll()
    local audioEngine = cc.SimpleAudioEngine:getInstance()
    local ud = cc.UserDefault:getInstance()
    if MUSIC_ON or SOUND_ON then
        local curM = ud:getFloatForKey("MusicVolume") * 100
        local curE = ud:getFloatForKey("EffectsVolume") * 100
        if curM > 0 then self.lastMusicVolume = curM end
        if curE > 0 then self.lastEffectVolume = curE end
        MUSIC_ON = false
        SOUND_ON = false
        audioEngine:setMusicVolume(0)
        audioEngine:setEffectsVolume(0)
        ud:setFloatForKey("MusicVolume", 0)
        ud:setFloatForKey("EffectsVolume", 0)
        if self.sliderMusic then self.sliderMusic:setPercent(0) end
        if self.sliderEffect then self.sliderEffect:setPercent(0) end
        if self.musicImg then soundButton(self.musicImg, false) end
        if self.effectImg then soundButton(self.effectImg, false) end
    else
        local mAmt = (self.lastMusicVolume and self.lastMusicVolume > 0) and self.lastMusicVolume or 50
        local eAmt = (self.lastEffectVolume and self.lastEffectVolume > 0) and self.lastEffectVolume or 50
        MUSIC_ON = true
        SOUND_ON = true
        audioEngine:setMusicVolume(mAmt / 100)
        audioEngine:setEffectsVolume(eAmt / 100)
        ud:setFloatForKey("MusicVolume", mAmt / 100)
        ud:setFloatForKey("EffectsVolume", eAmt / 100)
        if self.sliderMusic then self.sliderMusic:setPercent(mAmt) end
        if self.sliderEffect then self.sliderEffect:setPercent(eAmt) end
        if self.musicImg then soundButton(self.musicImg, true) end
        if self.effectImg then soundButton(self.effectImg, true) end
    end
    pcall(function() ud:flush() end)
    self:syncMuteAllButton()
end

return SettingLayer
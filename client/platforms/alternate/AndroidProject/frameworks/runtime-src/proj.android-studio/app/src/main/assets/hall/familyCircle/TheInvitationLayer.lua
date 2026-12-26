--[[
* author:   wzw
* date:     2020-12-17
* describe: 邀请进房提示（Wave 39: 补全游戏名/房号回退展示、防重复点击、15 秒自动倒计时关闭）
--]]

local ViewBaseLayer = require("hall.ViewBaseLayer")
local NewViewBaseLayer = require("hall.NewViewBaseLayer")
local HallServer = require("hall.HallServer")
local TheInvitationLayer = class("TheInvitationLayer", ViewBaseLayer)

local INVITE_AUTO_DISMISS_SEC = 15

function TheInvitationLayer:ctor(data)
    TheInvitationLayer.super.ctor(self, "hall/res/FriendScircle/TheInvitationLayer.csb")
    self.data = type(data) == "table" and data or {}
    self._fromCtor = true
    self._accepted = false
    self._remainSec = INVITE_AUTO_DISMISS_SEC
    self._countdownId = nil
    self:SetInfo(self.data)
    self:startCountdown()
end

function TheInvitationLayer:clearCountdown()
    if self._countdownId then
        local ok, dir = pcall(function() return cc and cc.Director and cc.Director:getInstance() end)
        local sched = ok and dir and dir.getScheduler and dir:getScheduler() or nil
        if sched and sched.unscheduleScriptEntry then
            pcall(function() sched:unscheduleScriptEntry(self._countdownId) end)
        end
        self._countdownId = nil
    end
end

function TheInvitationLayer:updateCountdownText()
    local sec = math.max(0, tonumber(self._remainSec) or 0)
    local baseLine = self._baseConfigLine or ""
    if self.TextConfig and self.TextConfig.setString then
        self.TextConfig:setString(baseLine .. "  (" .. tostring(sec) .. "秒后自动关闭)")
    end
end

function TheInvitationLayer:startCountdown()
    self:clearCountdown()
    self._remainSec = INVITE_AUTO_DISMISS_SEC
    self:updateCountdownText()
    local ok, dir = pcall(function() return cc and cc.Director and cc.Director:getInstance() end)
    local sched = ok and dir and dir.getScheduler and dir:getScheduler() or nil
    if not (sched and sched.scheduleScriptFunc) then return end
    self._countdownId = sched:scheduleScriptFunc(function()
        if tolua and tolua.isnull and tolua.isnull(self) then
            self:clearCountdown()
            return
        end
        self._remainSec = (tonumber(self._remainSec) or 1) - 1
        if self._remainSec <= 0 then
            self:clearCountdown()
            if self.removeSelf then self:removeSelf() end
        else
            self:updateCountdownText()
        end
    end, 1, false)
end

function TheInvitationLayer:onExit()
    self:clearCountdown()
end

function TheInvitationLayer:onClickBtnTongYi()
    if self._fromCtor and self._accepted then return end
    if self._fromCtor then self._accepted = true end
    self:clearCountdown()
    if self.btnTongYi and self.btnTongYi.setTouchEnabled then
        self.btnTongYi:setTouchEnabled(false)
    end
    local mode = PURE_JAVA_HALL and tonumber(self.data and self.data.level) == 302 and 1 or 0
    local fm = SCENENOW and SCENENOW['scene'] and SCENENOW['scene'].hallMainLayer and SCENENOW['scene'].hallMainLayer.familyMainlayer
    if fm and fm.CreateGameTable then
        fm:CreateGameTable(2, self.RoomInfo, nil, mode)
    end
    self:removeSelf()
end

function TheInvitationLayer:onClickBtnJuJue()
    self:clearCountdown()
    self:removeSelf()
end

function TheInvitationLayer:onClickBtnClose()
    self:clearCountdown()
    self:removeSelf()
end

function TheInvitationLayer:SetInfo(data)
    data = type(data) == "table" and data or {}
    local fm = SCENENOW and SCENENOW['scene'] and SCENENOW['scene'].hallMainLayer and SCENENOW['scene'].hallMainLayer.familyMainlayer
    local GameConfig = (fm and type(fm.gameConfigList) == "table") and fm.gameConfigList or {}
    local gameName = ""
    local dataC = {}
    if type(data.config) == "table" then
        dataC = data.config
    elseif type(data.config) == "string" and data.config ~= "" then
        local okC, parsedC = pcall(json.decode, data.config)
        if okC and type(parsedC) == "table" then dataC = parsedC end
    end
    for _, v in pairs(GameConfig) do
        if type(v) == "table" then
            for _, k in pairs(v) do
                if type(k) == "table" and tonumber(data.level) == tonumber(k.level) and type(k.gameConfig) == "table" then
                    gameName = k.gameConfig.gameName or ""
                end
            end
        end
    end
    if gameName == "" and type(dataC.gameName) == "string" and dataC.gameName ~= "" then
        gameName = dataC.gameName
    end
    if gameName == "" and type(GetGameName) == "function" then
        local okName, fallback = pcall(GetGameName, tonumber(data.level))
        if okName and type(fallback) == "string" and fallback ~= "" then
            gameName = fallback
        end
    end
    if gameName == "" then
        gameName = "对局房间"
    end

    self.RoomInfo = {}
    self.RoomInfo.config = {}
    self.RoomInfo.config1 = {}
    self.RoomInfo.config.id = dataC["id"]
    self.RoomInfo.config.table_info = {}
    self.RoomInfo.config.level = data.level
    self.RoomInfo.config.table_id = data.tid
    self.RoomInfo.config.table_info.activityId = data.activityId
    self.RoomInfo.config.m_strInviteCode = data.inviteCode or dataC.inviteCode
    self.RoomInfo.config.table_info.inviteCode = self.RoomInfo.config.m_strInviteCode
    self.RoomInfo.config.groupName = dataC.clubName or ""

    -- 设置头像
    local head_img = self.ImageHead
    if head_img then
        local headSize = head_img:getContentSize().width
        require("hall.GameCommon"):getUserHead(data.portrait, "", "", head_img, headSize, false, "", true)
    end

    local nick = tostring(data.nickName or "")
    local clubName = tostring(dataC.clubName or "")
    local clubId = tostring(data.club_id or data.clubId or "")
    local clubDisplay = (clubName ~= "" and clubId ~= "") and (clubName .. "#" .. clubId)
        or (clubName ~= "" and clubName or clubId)
    local inviteCode = tostring(self.RoomInfo.config.m_strInviteCode or "")
    if self.TextName then self.TextName:setString(nick) end
    if self.textId then self.textId:setString(tostring(data.uid or "")) end
    if self.TextMessage then
        self.TextMessage:setString("我是来自(" .. clubDisplay .. ")圈子的" .. nick .. ",\n快来一起玩" .. tostring(gameName) .. "吧！")
    end
    self._baseConfigLine = "游戏名：" .. tostring(gameName) .. (inviteCode ~= "" and ("  ·  房号：" .. inviteCode) or "")
    if self.TextConfig then
        self.TextConfig:setString(self._baseConfigLine)
    end
end

return TheInvitationLayer

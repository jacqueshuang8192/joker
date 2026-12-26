--[[
* author:   zwm
* date:     2019-04-02
* describe: 结束解散房间消息打开的界面
* explain:  如果要继承 ViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照hallMainLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]

local ViewBaseLayer = require("hall.ViewBaseLayer")
local DisbandLayer = class("DisbandLayer", ViewBaseLayer)

local USER_POS = {
                    cc.p(437, 56), cc.p(587, 56), cc.p(737, 56), cc.p(887, 56),
                    cc.p(437, -70), cc.p(587, -70), cc.p(737, -70), cc.p(887, -70)
                }

local BAR_WIDTH = 440
local BAR_HEIGHT = 10
local URGENT_SEC = 15

local function isAlive(node)
    return node ~= nil and not (tolua and tolua.isnull and tolua.isnull(node))
end

-- 统计解散投票实时汇总（state: 0拒绝 1同意 2待表态 3申请人）
function DisbandLayer.computeVoteStats(userLst)
    local stats = {
        total = 0,
        agreed = 0,
        rejected = 0,
        pending = 0,
        applicantName = "",
    }
    if type(userLst) ~= "table" then return stats end
    for _, v in ipairs(userLst) do
        if type(v) == "table" then
            stats.total = stats.total + 1
            local st = tonumber(v.state)
            if st == 3 then
                stats.agreed = stats.agreed + 1
                if stats.applicantName == "" then
                    stats.applicantName = tostring(v.userName or "")
                end
            elseif st == 1 then
                stats.agreed = stats.agreed + 1
            elseif st == 0 then
                stats.rejected = stats.rejected + 1
            else
                stats.pending = stats.pending + 1
            end
        end
    end
    return stats
end

--打开共用提示框 data里面的
-- userLst 桌子里玩家的信息{state = 1,userId = 12345, userName = "asdf", userUrl = "" }, --state 0,拒绝 1,同意 2,未选择 3,申请人
-- callBackReject 点击拒绝的回调函数
-- callBackSure   点击同意的回调函数(type 为2时)
function DisbandLayer:showDisbandLayer(data)
    if not (SCENENOW and SCENENOW["scene"] and not tolua.isnull(SCENENOW["scene"])) then return nil end
    local existing = SCENENOW["scene"]:getChildByTag(99997)
    if existing and not tolua.isnull(existing) then
        if existing.clearState then existing:clearState() end
        existing:removeFromParent()
    end
    local disbandLayer = self.new(data)
    disbandLayer:addTo(SCENENOW["scene"], 99997)
    disbandLayer:setTag(99997)
    disbandLayer:setName("DisbandLayer_tips")

    local director = cc.Director:getInstance()
    local size = director:getWinSize()
    local size1 = disbandLayer:getContentSize()
    disbandLayer:setPosition(cc.p((size.width - size1.width )/ 4, 0))
    dump(disbandLayer:getPosition())
    return disbandLayer
end

function DisbandLayer:ctor(data)
    local csbPath = "hall/res/tips/disbandLayer.csb"
    DisbandLayer.super.ctor(self, csbPath)
    self.userData = type(data) == "table" and data or {}
    self._voted = false
    local initSec = tonumber(self.userData.times or dissolutionTime) or 300
    self._maxTimes = initSec > 0 and initSec or 300

    self:initUxEnhancements()
    self:setTimes(self.userData.times or dissolutionTime)
    self:setAllUserInfo(self.userData.userLst)
end

-- 零重叠补充：修正"秒"单位、顶部实时投票汇总条、中段本人表态反馈、底部倒计时进度条
function DisbandLayer:initUxEnhancements()
    if isAlive(self.txtDes) and self.txtDes.setString then
        self.txtDes:setString("秒后自动同意解散")
    end
    if not isAlive(self.content) then return end

    -- 1. 顶部实时投票汇总条（[320..960, 162.5..186.5]）
    local summaryBar = ccui.Layout:create()
    summaryBar:setName("panelVoteSummary")
    summaryBar:setBackGroundColorType(ccui.LayoutBackGroundColorType and ccui.LayoutBackGroundColorType.solid or 1)
    summaryBar:setBackGroundColor(cc.c3b(28, 42, 56))
    summaryBar:setBackGroundColorOpacity(185)
    summaryBar:setContentSize(cc.size(640, 24))
    summaryBar:setAnchorPoint(cc.p(0.5, 0.5))
    summaryBar:setPosition(cc.p(640, 174.5))
    summaryBar:setTouchEnabled(false)
    local summaryLbl = ccui.Text:create("", "hall/res/font/FZY3JW.TTF", 18)
    summaryLbl:setName("lblVoteSummary")
    summaryLbl:setAnchorPoint(cc.p(0.5, 0.5))
    summaryLbl:setPosition(cc.p(320, 12))
    summaryLbl:setTextColor(cc.c3b(246, 224, 168))
    summaryBar:addChild(summaryLbl)
    self.content:addChild(summaryBar, 4)
    self._summaryBar = summaryBar
    self._lblVoteSummary = summaryLbl

    -- 2. 中段本人即时表态提示（[360..920, -99.5..-75.5]）
    local selfLbl = ccui.Text:create("", "hall/res/font/FZY3JW.TTF", 19)
    selfLbl:setName("lblSelfVoteStatus")
    selfLbl:setAnchorPoint(cc.p(0.5, 0.5))
    selfLbl:setPosition(cc.p(640, -87.5))
    selfLbl:setTextColor(cc.c3b(176, 245, 198))
    selfLbl:setVisible(false)
    self.content:addChild(selfLbl, 4)
    self._lblSelfVoteStatus = selfLbl

    -- 3. 底部倒计时视觉进度条（[420..860, -229..-219]）
    local track = ccui.Layout:create()
    track:setName("panelCountdownTrack")
    track:setBackGroundColorType(ccui.LayoutBackGroundColorType and ccui.LayoutBackGroundColorType.solid or 1)
    track:setBackGroundColor(cc.c3b(32, 42, 54))
    track:setBackGroundColorOpacity(210)
    track:setContentSize(cc.size(BAR_WIDTH, BAR_HEIGHT))
    track:setAnchorPoint(cc.p(0.5, 0.5))
    track:setPosition(cc.p(640, -224))
    track:setTouchEnabled(false)

    local fill = ccui.Layout:create()
    fill:setName("panelCountdownFill")
    fill:setBackGroundColorType(ccui.LayoutBackGroundColorType and ccui.LayoutBackGroundColorType.solid or 1)
    fill:setBackGroundColor(cc.c3b(58, 198, 128))
    fill:setBackGroundColorOpacity(245)
    fill:setContentSize(cc.size(BAR_WIDTH, BAR_HEIGHT))
    fill:setAnchorPoint(cc.p(0, 0))
    fill:setPosition(cc.p(0, 0))
    fill:setTouchEnabled(false)
    track:addChild(fill)

    self.content:addChild(track, 4)
    self._countdownTrack = track
    self._countdownFill = fill
end

function DisbandLayer:refreshVoteSummary()
    local userLst = (type(self.userData) == "table" and type(self.userData.userLst) == "table") and self.userData.userLst or {}
    local stats = DisbandLayer.computeVoteStats(userLst)
    local prefix = stats.applicantName ~= "" and ("【" .. stats.applicantName .. "】发起解散 · ") or "房间解散投票 · "
    local text
    if stats.rejected > 0 then
        text = string.format("%s已拒绝 %d 人 · 已同意 %d/%d 人", prefix, stats.rejected, stats.agreed, stats.total)
    else
        text = string.format("%s已同意 %d/%d 人（待表态 %d 人）", prefix, stats.agreed, stats.total, stats.pending)
    end
    if isAlive(self._lblVoteSummary) and self._lblVoteSummary.setString then
        self._lblVoteSummary:setString(text)
    end
    return stats, text
end

function DisbandLayer:updateCountdownVisual(remain)
    local maxT = math.max(tonumber(self._maxTimes) or 300, 1)
    local r = math.max(0, math.min(maxT, tonumber(remain) or 0))
    local ratio = r / maxT
    local urgent = (r <= URGENT_SEC)
    if isAlive(self._countdownFill) then
        self._countdownFill:setContentSize(cc.size(math.max(0, math.floor(BAR_WIDTH * ratio + 0.5)), BAR_HEIGHT))
        if self._countdownFill.setBackGroundColor then
            self._countdownFill:setBackGroundColor(urgent and cc.c3b(236, 78, 68) or cc.c3b(58, 198, 128))
        end
    end
    if isAlive(self.secondTxt) and self.secondTxt.setTextColor then
        self.secondTxt:setTextColor(urgent and cc.c3b(236, 78, 68) or cc.c3b(255, 224, 128))
    end
    return ratio, urgent
end

function DisbandLayer:setTimes(times)
    local sec = tonumber(times) or 300
    self._maxTimes = math.max(sec, 1)
    self.secondTxt:setString(tostring(sec))
    self:updateCountdownVisual(sec)
    if self.secondSchedulerID then
        cc.Director:getInstance():getScheduler():unscheduleScriptEntry(self.secondSchedulerID)
        self.secondSchedulerID = nil
    end
    self.secondSchedulerID = cc.Director:getInstance():getScheduler():scheduleScriptFunc(handler(self, self.schedulerCallBack), 1, false)
end

function DisbandLayer:schedulerCallBack()
    if tolua.isnull(self.secondTxt) then
        self:clearState()
        return
    end
    local times = tonumber(self.secondTxt:getString()) or 0
    if times <= 0 then
        self:updateCountdownVisual(0)
        self:clearState()
        local cb = self.userData and (self.userData.callBackSure or self.userData.CallBackSure)
        if type(cb) == "function" then
            cb()
        end
    else
        local nextSec = times - 1
        self.secondTxt:setString(tostring(nextSec))
        self:updateCountdownVisual(nextSec)
    end
end

function DisbandLayer:setAllUserInfo(userLst)
    print("DisbandLayer setAllUserInfo ----------------------------")
    local list = type(userLst) == "table" and userLst or {}
    local state = 0
    for i, v in ipairs(list) do
        local itemUid, selfUid = tonumber(v and v.userId), tonumber(USER_INFO and USER_INFO.uid)
        if itemUid ~= nil and itemUid == selfUid then
            state = v.state
        end
        local pos = USER_POS[i] or cc.p(437 + ((i - 1) % 4) * 150, 56 - math.floor((i - 1) / 4) * 126)
        if i == 1 then
            self["user"..i]:setPosition(pos)
            self:setUserInfo(self["user"..i], v)
        else
            self["user"..i] = self.user1:clone()
            self["user"..i]:setPosition(pos)
            self["user"..i]:addTo(self.content)
            self:setUserInfo(self["user"..i], v)
        end
    end

    local canVote = (state == 2)
    self._voted = not canVote
    self:setSelectBtnVisible(canVote)
    self:refreshVoteSummary()
    if isAlive(self._lblSelfVoteStatus) then
        if #list > 8 then
            self._lblSelfVoteStatus:setVisible(false)
        elseif state == 3 then
            self._lblSelfVoteStatus:setString("您已发起解散申请，等待其他玩家表态…")
            self._lblSelfVoteStatus:setVisible(true)
        elseif state == 1 then
            self._lblSelfVoteStatus:setString("您已同意解散，等待其他玩家表态…")
            self._lblSelfVoteStatus:setVisible(true)
        else
            self._lblSelfVoteStatus:setVisible(false)
        end
    end
end

function DisbandLayer:setUserInfo(node, userInfo)
    dump(userInfo,"userInfo=====>>>>")

    local headImg = node:getChildByName("headImg")
    require("hall.GameCommon"):getUserHead(userInfo.userUrl, userInfo.userId, 1, headImg, 100, false, "")
    local userName = node:getChildByName("userName")
    if userName then
        userName:setString(userInfo.userName or "")
    end

    self:setStateTxt(node:getChildByName("stateTxt"), userInfo)
end

function DisbandLayer:exChangeState(info)
    if type(info) ~= "table" then return end
    local userLst = (type(self.userData) == "table" and type(self.userData.userLst) == "table") and self.userData.userLst or {}
    for i, v in ipairs(userLst) do
        if type(v) == "table" and tonumber(info.userId) ~= nil and tonumber(info.userId) == tonumber(v.userId) then
            v.state = info.state
            local cell = self["user"..i]
            if cell and not (tolua and tolua.isnull and tolua.isnull(cell)) then
                self:setStateTxt(cell:getChildByName("stateTxt"), info)
            end
        end
    end
    self:refreshVoteSummary()
    local voteUid, myUid = tonumber(info.userId), tonumber(USER_INFO and USER_INFO.uid)
    if voteUid ~= nil and voteUid == myUid then
        self._voted = true
        self:setSelectBtnVisible(false)
        if isAlive(self._lblSelfVoteStatus) and #userLst <= 8 then
            local st = tonumber(info.state)
            if st == 1 then
                self._lblSelfVoteStatus:setString("已提交【同意】，等待其他玩家表态…")
                self._lblSelfVoteStatus:setVisible(true)
            elseif st == 0 then
                self._lblSelfVoteStatus:setString("已提交【拒绝】，等待房间结果…")
                self._lblSelfVoteStatus:setVisible(true)
            end
        end
    end
end

function DisbandLayer:setStateTxt(ttf, info)
    if ttf == nil then return end
    local state = info.state
    if state == 0 then
        ttf:setString("拒绝")
        ttf:setTextColor(cc.c3b(255, 0, 0))
    elseif state == 1 then
        ttf:setString("同意")
        ttf:setTextColor(cc.c3b(0, 222, 52))
    elseif state == 2 then
        ttf:setString("正在选择")
        ttf:setTextColor(cc.c3b(255, 217, 67))
    elseif state == 3 then
        ttf:setString("申请人")
        ttf:setTextColor(cc.c3b(255, 255, 255))
    end
end

function DisbandLayer:setSelectBtnVisible(b)
    if isAlive(self.btnReject) then
        self.btnReject:setVisible(b)
        if b then
            if self.btnReject.setEnabled then self.btnReject:setEnabled(true) end
            if self.btnReject.setBright then self.btnReject:setBright(true) end
            if self.btnReject.setOpacity then self.btnReject:setOpacity(255) end
        end
    end
    if isAlive(self.btnAgree) then
        self.btnAgree:setVisible(b)
        if b then
            if self.btnAgree.setEnabled then self.btnAgree:setEnabled(true) end
            if self.btnAgree.setBright then self.btnAgree:setBright(true) end
            if self.btnAgree.setOpacity then self.btnAgree:setOpacity(255) end
        end
    end
end

function DisbandLayer:lockVoteButtons_(statusText, isReject)
    for _, btn in ipairs({self.btnReject, self.btnAgree}) do
        if isAlive(btn) then
            if btn.setEnabled then btn:setEnabled(false) end
            if btn.setBright then btn:setBright(false) end
            if btn.setOpacity then btn:setOpacity(150) end
        end
    end
    local listLen = (type(self.userData) == "table" and type(self.userData.userLst) == "table") and #self.userData.userLst or 0
    if isAlive(self._lblSelfVoteStatus) and listLen <= 8 then
        self._lblSelfVoteStatus:setString(statusText)
        if self._lblSelfVoteStatus.setTextColor then
            self._lblSelfVoteStatus:setTextColor(isReject and cc.c3b(255, 166, 152) or cc.c3b(176, 245, 198))
        end
        self._lblSelfVoteStatus:setVisible(true)
    end
end

function DisbandLayer:onClickBtnReject(sender, event)
    if self._voted then return false end
    self._voted = true
    self:lockVoteButtons_("已提交【拒绝】，等待房间结果…", true)
    local cb = type(self.userData) == "table" and (self.userData.callBackReject or self.userData.CallBackReject) or nil
    if type(cb) == "function" then
        cb()
    else
        print("CallBackReject is nil, not define CallBackReject function ...")
    end
    return true
end

function DisbandLayer:onClickBtnAgree(sender, event)
    if self._voted then return false end
    self._voted = true
    self:lockVoteButtons_("已提交【同意】，等待其他玩家表态…", false)
    local cb = type(self.userData) == "table" and (self.userData.callBackSure or self.userData.CallBackSure) or nil
    if type(cb) == "function" then
        cb()
    else
        print("CallBackSure is nil, not define CallBackSure function ...")
    end
    return true
end

function DisbandLayer:clearState()
    if self.secondSchedulerID then
        cc.Director:getInstance():getScheduler():unscheduleScriptEntry(self.secondSchedulerID)
        self.secondSchedulerID = nil
    end
end

function DisbandLayer:onExit()
    self:clearState()
end

return DisbandLayer

--[[
* author:   zwm
* date:     2019-03-21
* describe: 进入游戏界面
* explain:  如果要继承 ViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照hallMainLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]
local ViewBaseLayer = require("hall.ViewBaseLayer")
local FamilyCreateTip = class("FamilyCreateTip", ViewBaseLayer)
local clubSendData = require("hall.view.clubView.clubSendData")
local CommonTips = require("hall.tips.CommonTips")
local FamilyData = require("hall.familyCircle.FamilyData")
local CocosUtil = require("hall.util.CocosUtil")
local FamilyUntils = require("hall.familyCircle.FamilyUntils")

function FamilyCreateTip:ctor(parentes)
    -- dump(USER_INFO)
    local csbPath = "hall/res/FriendScircle/createFamilyTip.csb"
    FamilyCreateTip.super.ctor(self, csbPath)
    if self.cjqyq_2 then self.cjqyq_2:setString("创建联盟") end
    if self.tipTTF_down then self.tipTTF_down:setString("每个玩家最多可创建与加入15个联盟") end
    self.input_word:setString("") 
    self.__parentes = parentes
    self.submitting = false
end

function FamilyCreateTip:onClickBtnCreate(sender , event)
    if self.submitting then return end
    local family_name = (self.input_word:getString() or ""):match("^%s*(.-)%s*$")
    local number = CocosUtil:LuaWordNum(family_name)
    if number < 2 or number > 8 then 
        CommonTips:showTips(FamilyUntils:SetCommTipLabel("联盟名称需为2至8个字"))
        return 
    end 
    self:CreateFamilySucess(family_name)
end

function FamilyCreateTip:CreateFamilySucess(family_name)
    self.submitting = true
    if self.btnCreate then
        self.btnCreate:setEnabled(false)
        self.btnCreate:setBright(false)
    end
    local data =  {
        playerId = USER_INFO["uid"],
        groupName = family_name,
        --changed by zzy 后台数据更改，前端配合
        configArrays = json.encode({SelectGameConfig = "[]", is_config = 0, is_agree = 1, is_invitation = 1})
        -- configArrays = json.encode({SelectGameConfig = {}, is_config = 0, is_agree = 1, is_invitation = 1})
    }  

    local function callback(returnCode, data, error)
        if tolua.isnull(self) then return end
        self.submitting = false
        if self.btnCreate then
            self.btnCreate:setEnabled(true)
            self.btnCreate:setBright(true)
        end
        if 0 == returnCode then
            CommonTips:showTips(FamilyUntils:SetCommTipLabel("创建联盟成功"))
            if self.__parentes and not (tolua and tolua.isnull and tolua.isnull(self.__parentes)) then
                if self.__parentes.loadClub then
                    self.__parentes:loadClub()
                elseif self.__parentes.InitGame then
                    self.__parentes:InitGame()
                end
            end
            self:removeSelf()
            return    
        end
        CommonTips:showTips(FamilyUntils:SetCommTipLabel((type(error) == "string" and error ~= "") and error or "创建联盟失败，请重试"))
    end
    clubSendData:requestCreateClub(data, callback)
end 

function FamilyCreateTip:onClickBtnClose(...)
    self:removeSelf()
end 


return FamilyCreateTip
--[[
* author:   zwm
* date:     2019-03-21
* describe: 进入游戏界面
* explain:  如果要继承 ViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照hallMainLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]
local ViewBaseLayer = require("hall.ViewBaseLayer")
local FamilySearchPartner = class("FamilySearchPartner", ViewBaseLayer)
local CommonTips = require("hall.tips.CommonTips")
local FamilyUntils = require("hall.familyCircle.FamilyUntils")
local FamilyData = require("hall.familyCircle.FamilyData")
local CocosUtil = require("hall.util.CocosUtil")

function FamilySearchPartner:ctor(parents,secondParents)
 	self.parents = parents
 	self.secondParents = secondParents
 	local csbPath = "hall/res/FriendScircle/search.csb"
 	FamilySearchPartner.super.ctor(self, csbPath)
 	self:InitGame()

 	self.btn_creat:onClick(CocosUtil:Bind(self.onClickBtnSure , self))
end

function FamilySearchPartner:InitGame()
	self.input_word:setString("")
	self.bonus_txt:setString("")

end

function FamilySearchPartner:onClickBtnSure()
	if not self.parents or not self.parents.family_id then
		CommonTips:showTips(FamilyUntils:SetCommTipLabel("联盟信息已失效，请重新打开"))
		return
	end
	local uid = tostring(self.input_word:getString() or ""):match("^%s*(.-)%s*$")
	local bonus = tostring(self.bonus_txt:getString() or ""):match("^%s*(.-)%s*$")
	if not tonumber(uid) or tonumber(uid) <= 0 then
		CommonTips:showTips(FamilyUntils:SetCommTipLabel("请输入有效的玩家ID"))
		return
	end
	local bonusNum = tonumber(bonus)
	if not bonusNum or bonusNum < 0 or bonusNum > 100 then
		CommonTips:showTips(FamilyUntils:SetCommTipLabel("请输入 0 至 100 之间的分成比例"))
		return
	end
	local my_uid = USER_INFO["uid"]
	FamilyData:AddHhr(my_uid , uid , self.parents.family_id , bonus , handler(self , self.SetPartner))
end

function FamilySearchPartner:SetPartner(data)
	if tolua.isnull(self) then return end
	CommonTips:showTips(FamilyUntils:SetCommTipLabel("添加合伙人成功"))
	if self.secondParents and not tolua.isnull(self.secondParents) and self.secondParents.refreshHhrList then
		self.secondParents:refreshHhrList()
	end
	self:removeSelf()
end

function FamilySearchPartner:onClickBtnClose()
	self:removeSelf()
end

return FamilySearchPartner
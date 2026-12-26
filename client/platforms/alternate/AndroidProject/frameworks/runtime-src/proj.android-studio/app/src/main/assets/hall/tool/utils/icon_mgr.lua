--[[
	图标加载管理
]]

local textureCache = cc.Director:getInstance():getTextureCache()

local IconMgr = class("IconMgr")

function IconMgr:ctor()
	self.iconTb = {}
end

--[[
	加载Icon资源
	@param path 相对于icon文件加的路径，没有后缀名
	@result 返回完整路径
]]
function IconMgr:get(path)
	local icon = self.iconTb[path]
	local iconPath = "icon/" .. path .. ".png"
	if not icon then
		icon = textureCache:addImage(iconPath)
		if icon then
			icon:retain()
			self.iconTb[path] = icon
		end
	end
	return iconPath
end

--[[
	移除Icon资源
	@param path 相对于icon文件加的路径，没有后缀名
]]
function IconMgr:remove(path)
	local icon = self.iconTb[path]
	if icon then
		self.iconTb[path] = nil
		if icon:getReferenceCount() <= 2 then
			textureCache:removeTexture(icon)
		end
		icon:release()
	end
end

--[[
	移除未使用的Icon资源
]]
function IconMgr:removeUnused()
	for path, icon in pairs(self.iconTb) do
		if icon:getReferenceCount() <= 2 then
			self.iconTb[path] = nil
			textureCache:removeTexture(icon)
			icon:release()
		end
	end
end

return IconMgr.new()
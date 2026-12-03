
local NetworkLoadingView = class("NetworkLoadingView")

function NetworkLoadingView:showLoading(msg, shieldScreen)

	if SCENENOW["scene"] then
        if type(msg) ~= "string" or msg == "" or msg == "..." then
            msg = "正在加载"
        end

		--释放之前的
        local s = SCENENOW["scene"]:getChildByName("loading")
        if s then
            s:removeSelf()
        end

        s = cc.CSLoader:createNode("hall/res/NetworkLoadingLayer/NetworkLoadingLayer.csb")
        self:_initUIView(s)
        s:setName("loading")

        local bg_ly = s:getChildByName("bg")
        if bg_ly then bg_ly:setVisible(shieldScreen) end

        local root = s:getChildByName("root")
        local load_iv = root and root:getChildByName("load_iv")
        local load_tt = root and root:getChildByName("load_tt")

        if root and ccui and ccui.ImageView and ccui.ImageView.create then
            pcall(function()
                local skin = require("hall.PopupSkin")
                local theme = require("hall.Theme")
                local card = ccui.ImageView:create()
                card:setName("qiangyunLoadingCard")
                card:setContentSize(cc.size(240, 160))
                skin.surface(card, "panel")
                local lx = load_iv and load_iv.getPositionX and load_iv:getPositionX() or 640
                local ly = load_iv and load_iv.getPositionY and load_iv:getPositionY() or 360
                card:setPosition(lx, ly - 30)
                root:addChild(card, -1)
                if load_tt and theme then
                    if load_tt.setFontName then load_tt:setFontName(theme.font) end
                    if load_tt.setFontSize then load_tt:setFontSize(22) end
                    if skin.readable then skin.readable(load_tt, theme.paper) end
                end
            end)
        end

        if load_iv then
            load_iv:loadTexture("hall/NetworkLoadingView/image/loading.png")
            local actionBy = cc.RotateBy:create(2 , 360)
            load_iv:runAction(cc.RepeatForever:create(actionBy))
        end

        if load_tt then
            load_tt:setString(msg)
            local x = 1
            load_tt:runAction(cc.RepeatForever:create(
                cc.Sequence:create(cc.DelayTime:create(0.5),cc.CallFunc:create(function()
                    local cur = SCENENOW["scene"] and SCENENOW["scene"]:getChildByName("loading")
                    if cur and cur:getChildByName("root") then
                        local lbl = cur:getChildByName("root"):getChildByName("load_tt")
                        if lbl then
                            if x == 1 then
                                lbl:setString(msg)
                            elseif x == 2 then
                                lbl:setString(msg .. ".")
                            elseif x == 3 then
                                lbl:setString(msg .. "..")
                            elseif x == 4 then
                                lbl:setString(msg .. "...")
                            end
                        end
                    end
                    x = x + 1
                    if x == 5 then x = 1 end
                end))
            ))
        end

        -- 22 秒兜底自动清理，杜绝极端异常下加载层永久锁屏
        pcall(function()
            s:runAction(cc.Sequence:create(cc.DelayTime:create(22), cc.RemoveSelf:create()))
        end)

        SCENENOW["scene"]:addChild(s,99999)
	end
end

function NetworkLoadingView:_getScaleParam()
    local frameHeight = CONFIG_WIN_HEIGHT
    local disHeight = CONFIG_DESIGN_HEIGHT
    return (CONFIG_WIN_WIDTH/CONFIG_DESIGN_WIDTH)*(disHeight/(frameHeight or 0))
end

function NetworkLoadingView:_initUIView(csbNode)
    local bg = csbNode:getChildByName("bg")
    local precent = self:_getScaleParam()
    if bg then
        bg:setScaleX(bg:getScale()*precent)
        local x = bg:getPositionX()
        bg:setPositionX(x*precent)
    end

    local root = csbNode:getChildByName("root")
    if root then
        local child = root:getChildren()
        for i, v in ipairs( child or {} ) do
            local x = v:getPositionX()
            v:setPositionX(x*precent)
            if v:getDescription() == "ListView" then --容器按照比率重新设置大小
                local size = v:getContentSize()
                v:setContentSize(cc.size(size.width * precent, size.height))
            end
        end 
    end
end

function NetworkLoadingView:removeView()

	if not tolua.isnull(SCENENOW["scene"]) then

		--释放之前的
        local s = SCENENOW["scene"]:getChildByName("loading")
        if s then
            s:removeSelf()
        end

	end
	
end

return NetworkLoadingView
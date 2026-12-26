local serviceSkin = require("hall.ServiceSkin")
local M = {}
local active

function M.refreshOpen()
    if active and active.alive() then
        active.refresh()
        return true
    end
    return false
end

function M:showScene()
    if M.refreshOpen() then return end
    local channels = require("hall.login.ChannelSettings")
    local scene, uid, loginToken = SCENENOW.scene, USER_INFO.uid, token
    local root = cc.CSLoader:createNode("hall/scene/res/" .. resFolder .. "/hall/agent_ad.csb")
    serviceSkin.apply(root,"agent")
    root:setScale(1280/1920)
    local bgPanel = root:getChildByName("background")
    if bgPanel then bgPanel:setTouchEnabled(true) end
    scene:addChild(root, 1200)
    local shop = root:getChildByName("buycard_plane")
    local list = shop:getChildByName("buycard_list")
    local form = root:getChildByName("register_plane")
    local account = form:getChildByName("name_ly"):getChildByName("input_tf")
    local password = form:getChildByName("id_ly"):getChildByName("input_tf")
    local confirm = form:getChildByName("confirm_ly"):getChildByName("input_tf")
    local phone = form:getChildByName("phone_ly"):getChildByName("input_tf")
    password:setPasswordEnabled(true)
    confirm:setPasswordEnabled(true)
    local theme = require("hall.Theme")
    local caption = ccui.Text:create("", theme.font, 32)
    caption:setColor(theme.brass)
    caption:setPosition(960, 990)
    root:addChild(caption, 3)
    local function button(name, title, x)
        local node = ccui.Button:create()
        node:setName(name)
        node:setContentSize(cc.size(180, 58))
        require("hall.PopupSkin").button(node, "button", "selected", "disabled", title)
        node:setTitleFontSize(26)
        node:setPosition(x, 65)
        root:addChild(node, 3)
        return node
    end
    local copyPromo = button("copyMyPromoId","复制推广ID",600)
    local reload = button("reloadAgent","刷新资格",840)
    local more = button("moreAgentGoods","下一页",1080)
    local epoch, busy, enrolled, products, page = 0, false, false, {}, 1
    local current = {}
    active = current
    function current.alive()
        return active==current and not tolua.isnull(root) and SCENENOW.scene==scene
            and USER_INFO.uid==uid and token==loginToken
    end
    local function close()
        active=nil
        root:removeFromParent()
    end
    if serviceSkin.frame then serviceSkin.frame(root, 1920, 1080, close) end
    local function request(path, args, finished)
        local seq=epoch
        local function valid() return current.alive() and seq==epoch end
        cct.createHttRq({url=HttpAddr..path, type_="POST", date=args, encodeForm=true, isshowfailTip=false,
            onFailure=function()
                if valid() then busy=false; caption:setString("网络异常，请刷新资格或重试") end
            end,
            callBack=function(reply)
                if not valid() then return end
                local ok, body=pcall(json.decode,reply.netData)
                if ok and type(body)=="table" and tonumber(body.returnCode)==0 then
                    finished(body.data)
                else
                    busy=false
                    caption:setString(ok and type(body)=="table" and body.error or "请求失败，请重试")
                end
            end})
    end
    local function drawProducts()
        shop:setVisible(#products>0)
        more:setVisible(#products>3)
        caption:setString(#products>0 and "购买后返回此页登记代理账号" or "暂无代理商品")
        for i=1,3 do
            local item=list:getChildByName("buycard_item_"..i)
            local goods=products[(page-1)*3+i]
            item:setVisible(goods~=nil)
            if goods then
                item:getChildByName("money"):setString(string.format("￥%.2f",tonumber(goods.price)/100))
                item:getChildByName("goods_info"):setString("房卡 "..goods.amount.." 张")
            end
        end
    end
    for i=1,3 do
        list:getChildByName("buycard_item_"..i):getChildByName("buy_bt"):addClickEventListener(function()
            local goods=products[(page-1)*3+i]
            if not current.alive() or not goods or enrolled or busy then return end
            require("hall.scene.market.bqMarketScene"):openPayPage(goods.goodsId,1,root,function()
                return current.alive() and not enrolled
            end)
        end)
    end
    function current.refresh()
        if not current.alive() or busy then return end
        epoch=epoch+1
        local seq=epoch
        enrolled=false
        products={}
        shop:setVisible(false)
        form:setVisible(false)
        more:setVisible(false)
        caption:setString("正在查询代理资格")
        request("/playerAgentStatus",{},function(status)
            if type(status)~="table" then caption:setString("资格读取失败，请刷新"); return end
            enrolled=status.eligible==true or status.registered==true
            if status.registered==true then
                local summary = "已完成代理登记"
                if type(status.loginName)=="string" and status.loginName~="" then
                    summary = summary .. " · 账号：" .. status.loginName
                end
                if tonumber(status.boundPlayers)~=nil then
                    summary = summary .. " · 已绑定玩家 " .. tostring(tonumber(status.boundPlayers)) .. " 人"
                end
                caption:setString(summary)
                return
            end
            if status.eligible==true then
                caption:setString("已获得资格，请登记代理账号")
                form:setVisible(true)
                return
            end
            channels.read(function(flags)
                if not current.alive() or seq~=epoch then return end
                if flags.recharge~=true then caption:setString("代理商品充值暂未开放"); return end
                request("/goods/queryGoodsList",{type="3",device=device.platform=="ios" and 2 or 1},function(data)
                    for _,item in ipairs(type(data)=="table" and data.list or {}) do
                        if tonumber(item.categoryType)==3 and tonumber(item.goodsId) and tonumber(item.price)
                            and tonumber(item.amount) then products[#products+1]=item end
                    end
                    table.sort(products,function(a,b) return (tonumber(a and a.price) or 0)<(tonumber(b and b.price) or 0) end)
                    page=1
                    drawProducts()
                end)
            end)
        end)
    end
    copyPromo:addClickEventListener(function()
        if not current.alive() then return end
        local promoId = tostring(USER_INFO and USER_INFO.uid or "")
        if promoId == "" then return end
        local copied = false
        local okSup, supApi = pcall(require, "hall.support.SupportApi")
        if okSup and supApi and supApi.copyToClipboard then
            copied = supApi.copyToClipboard("我的推广ID", "推广ID已复制：" .. promoId, promoId)
        end
        if not copied and GameSetting_filePath then
            pcall(function() require(GameSetting_filePath):copyToClipboard(promoId); copied = true end)
        end
        caption:setString(copied and ("已复制我的推广ID：" .. promoId) or ("我的推广ID：" .. promoId .. "（请告知好友绑定）"))
    end)
    more:addClickEventListener(function()
        if #products>3 then page=page%math.ceil(#products/3)+1; drawProducts() end
    end)
    reload:addClickEventListener(current.refresh)
    form:getChildByName("cancel_bt"):addClickEventListener(close)
    root:getChildByName("close_bt"):addClickEventListener(close)
    form:getChildByName("sure_bt"):addClickEventListener(function()
        if not current.alive() or not enrolled or busy then return end
        local name, secret, mobile=account:getString(),password:getString(),phone:getString()
        if name=="" or secret=="" or mobile=="" then caption:setString("请填写代理账号、密码和手机号"); return end
        if secret~=confirm:getString() then caption:setString("两次输入的密码不一致"); return end
        if not channels.base() then caption:setString("请使用 HTTPS 地址登记代理账号"); return end
        busy=true
        request("/playerRegister2Agent",{loginName=name,passWord=secret,phone=mobile},function()
            busy=false
            password:setString("")
            confirm:setString("")
            current.refresh()
        end)
    end)
    local foreground=cc.EventListenerCustom:create("applicationWillEnterForeground",current.refresh)
    cc.Director:getInstance():getEventDispatcher():addEventListenerWithSceneGraphPriority(foreground,root)
    root:registerScriptHandler(function(event) if event=="exit" and active==current then active=nil end end)
    current.refresh()
end

return M

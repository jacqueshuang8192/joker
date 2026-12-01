-- 原生牌桌只给指定的底图和弹窗换色。牌面、输赢图标与按钮的触摸节点由原场景管理。
local theme = require("hall.Theme")
local skin = {}
local material = "hall/res/qiangyun/popup/"
local surfaceName = "qiangyun_game_surface"

local function renderer(node)
    if not node then return end
    return node.getVirtualRenderer and node:getVirtualRenderer() or node
end

local function paintText(node, color)
    if not node then return end
    node:setColor(cc.c3b(255, 255, 255))
    node:setTextColor(cc.c4b(color.r, color.g, color.b, 255))
end

-- 透明渐变保留玩家选的桌布和底纹，也让白牌在不同背景下维持相同的辨识度。
function skin.tabletop(node)
    local host = renderer(node)
    if not host then return end
    local size = host:getContentSize()
    local wash = host:getChildByName(surfaceName)
    if not wash then
        local top, bottom = theme.raised, theme.ink
        wash = cc.LayerGradient:create(cc.c4b(top.r, top.g, top.b, 84),
            cc.c4b(bottom.r, bottom.g, bottom.b, 164), cc.p(0, -1))
        wash:setName(surfaceName)
        host:addChild(wash)
    end
    wash:setContentSize(size)
end

-- 原图仍决定布局和动画。九宫格贴在其渲染节点上，不拦截触摸或覆盖同层控件。
function skin.panel(node, texture)
    local host = renderer(node)
    if not host then return end
    local face = host:getChildByName(surfaceName)
    if not face then
        face = ccui.Scale9Sprite:create(material .. (texture or "panel") .. ".png")
        face:setCapInsets(cc.rect(24, 24, 48, 48))
        face:setAnchorPoint(cc.p(0, 0))
        face:setName(surfaceName)
        host:addChild(face)
    end
    face:setContentSize(host:getContentSize())
end

function skin.roundResult(content)
    skin.panel(content:getChildByName("resultBg"))
    for index = 1, 4 do
        skin.panel(content:getChildByName("light" .. index), index % 2 == 1 and "inset" or "button")
    end
end

function skin.roundPlayer(cell)
    for _, name in ipairs({"name", "surpCard", "recordCard"}) do
        paintText(cell:getChildByName(name), theme.paper)
    end
    paintText(cell:getChildByName("tScore"), theme.brass)
end

function skin.rule(root)
    local rule = root:getChildByName("rule_plane")
    if not rule then return end
    skin.panel(rule)
    paintText(rule:getChildByName("title_txt"), theme.brass)
end

function skin.ruleItem(row)
    skin.panel(row:getChildByName("bottom"), "inset")
    paintText(row:getChildByName("cardType_times"), theme.paper)
end

function skin.moreMenu(view)
    skin.panel(view.moreBtnBg)
    local labels = {btnSetting = "settingDes", btnQuitRoom = "quitDes", btnDisbandRoom = "disbandDes"}
    for name, label in pairs(labels) do
        local button = view[name]
        if button then
            local size = button:getContentSize()
            button:setScale9Enabled(true)
            button:loadTextures(material .. "button.png", material .. "pressed.png", material .. "disabled.png")
            button:setCapInsets(cc.rect(24, 24, 48, 48))
            button:setContentSize(size)
            paintText(button:getChildByName(label), theme.paper)
        end
    end
end

return skin

-- 客服中心底层公共工具与 UI 工厂模块：
-- 负责接口鉴权与 HTTP 请求、UTF-8 文本折行、ScrollView 贴底锁定，以及弹窗内通用控件构建。
local M = {}

-- 玩家自助工单允许提交的问题分类（与后端 PlayerSupportController / SupportText 保持一致）
M.CATEGORIES = {"账号申诉", "结算争议", "充值问题", "兑换核销", "玩法建议", "其他问题"}

-- 工单可关联的牌桌编号类型
M.ROOM_KINDS = {
    {key = "friend", label = "好友桌"},
    {key = "douniu", label = "牛牛邀请码"},
    {key = "hundred", label = "百人场"},
}

-- 客服中心状态语义色：翡翠绿（已结单/成功）、深绿卡片底色、朱红未读角标
M.COLORS = {
    JADE = cc.c3b(44, 128, 92),
    JADE_BG = cc.c3b(27, 64, 52),
    CRIMSON_BADGE = cc.c3b(182, 54, 46),
}

-- 读取当前大厅接口根地址，优先使用渠道配置，其次回退全局 HttpAddr
function M.safeBaseUrl()
    local ok, ch = pcall(require, "hall.login.ChannelSettings")
    if ok and ch and ch.base then
        local b = ch.base()
        if type(b) == "string" and b ~= "" then return b end
    end
    if type(HttpAddr) == "string" and HttpAddr ~= "" then
        return (HttpAddr:gsub("/+$", ""))
    end
    return nil
end

-- 拼接玩家会话鉴权查询参数（XYUid + XYToken）
function M.authQuery()
    local uid = USER_INFO and USER_INFO.uid
    local tok = token or (USER_INFO and USER_INFO.token)
    if not uid or not tok or tok == "" then return nil end
    local enc = string.urlencode or function(s) return tostring(s) end
    return "XYUid=" .. enc(tostring(uid)) .. "&XYToken=" .. enc(tostring(tok))
end

-- 封装客服中心 HTTP 请求：自动附带玩家会话参数、处理异常提示并在宿主节点销毁后忽略迟到回调
function M.sendRequest(owner, method, path, payload, callback)
    local base = M.safeBaseUrl()
    local q = M.authQuery()
    if not base or not q then
        if callback then callback(nil, "登录状态已失效，请重新登录") end
        return
    end
    local sep = path:find("?", 1, true) and "&" or "?"
    local url = base .. path .. sep .. q
    if not (cc and cc.XMLHttpRequest and cc.XMLHttpRequest.new) then
        if callback then callback(nil, "当前环境不支持网络请求") end
        return
    end
    local xhr = cc.XMLHttpRequest:new()
    xhr:open(method, url)
    if method == "POST" then
        xhr:setRequestHeader("Content-Type", "application/json; charset=utf-8")
    end
    xhr.timeout = 15
    xhr:registerScriptHandler(function()
        if xhr.readyState ~= nil and xhr.readyState ~= 4 then return end
        xhr:unregisterScriptHandler()
        -- 弹窗已关闭或宿主节点已脱离场景树时直接丢弃回包，避免操作悬空对象（保留大厅主层初始化期间的摘要请求）
        local ownerName = owner and ((owner.getName and owner:getName()) or owner.name)
        if owner and ((tolua and tolua.isnull and tolua.isnull(owner))
                or (owner.getParent and owner:getParent() == nil
                    and owner ~= g_hallMainLayer and ownerName ~= "stage")) then
            return
        end
        if xhr.status ~= 200 then
            local okErr, parsedErr = pcall(json.decode, xhr.response or "")
            local errMsg = okErr and type(parsedErr) == "table" and (parsedErr.error or parsedErr.message) or "网络繁忙，请稍后重试"
            if callback then callback(nil, errMsg) end
            return
        end
        local ok, result = pcall(json.decode, xhr.response)
        if not ok or type(result) ~= "table" then
            if callback then callback(nil, "服务响应异常，请刷新重试") end
            return
        end
        if tostring(result.returnCode) ~= "0" then
            if callback then callback(nil, result.error or "操作失败，请重试") end
            return
        end
        if callback then callback(result.data) end
    end)
    xhr:send(method == "POST" and json.encode(payload or {}) or "")
end

-- 加载全局主题色板；在单元测试或裁剪环境下回退至默认强运漆金配色
function M.loadTheme()
    local ok, t = pcall(require, "hall.Theme")
    if ok and type(t) == "table" then return t end
    return {
        ink = cc.c3b(23, 35, 45),
        surface = cc.c3b(36, 51, 62),
        raised = cc.c3b(52, 70, 81),
        paper = cc.c3b(242, 232, 212),
        field = cc.c3b(251, 246, 234),
        muted = cc.c3b(85, 89, 80),
        lightMuted = cc.c3b(201, 192, 170),
        darkEdge = cc.c3b(78, 88, 91),
        paperEdge = cc.c3b(181, 172, 151),
        brass = cc.c3b(218, 186, 131),
        line = cc.c3b(161, 139, 102),
        accent = cc.c3b(144, 62, 49),
        font = "Arial",
        titleFont = "Arial",
    }
end

-- 加载弹窗统一皮肤模块
function M.loadSkin()
    local ok, s = pcall(require, "hall.PopupSkin")
    if ok and type(s) == "table" then return s end
    return {}
end

-- 补齐外部未传入 ui 工具集时的默认基础控件工厂（box / label / button）
function M.ensureUi(ui)
    local theme = (ui and ui.theme) or M.loadTheme()
    if not ui then
        return {
            theme = theme,
            gold = theme.brass,
            felt = theme.surface,
            rail = theme.ink,
            box = function(p, w, h, x, y, color)
                local node = ccui.Layout:create()
                node:setContentSize(cc.size(w, h))
                node:setBackGroundColorType(1)
                node:setBackGroundColor(color)
                node:setPosition(x, y)
                p:addChild(node)
                return node
            end,
            label = function(p, text, x, y, sz, color)
                local node = ccui.Text:create(text, sz >= 25 and theme.titleFont or theme.font, sz)
                node:setPosition(x, y)
                node:setColor(color or theme.paper)
                p:addChild(node)
                return node
            end,
            button = function(p, title, w, h, x, y, action, style)
                local btn = ccui.Button:create()
                btn:ignoreContentAdaptWithSize(false)
                btn:setContentSize(cc.size(w, h))
                btn:setPosition(x, y)
                btn:setPressedActionEnabled(false)
                local sk = M.loadSkin()
                if sk.button then
                    sk.button(btn,
                        style == "primary" and "accent" or "button",
                        style == "primary" and "pressed" or "selected",
                        "disabled", title)
                    btn:setTitleFontSize(18)
                else
                    btn:setTitleText(title)
                    if btn.setTitleFontSize then btn:setTitleFontSize(18) end
                    if btn.setTitleColor then btn:setTitleColor(style == "primary" and theme.brass or theme.paper) end
                end
                btn:setTouchEnabled(true)
                btn:addClickEventListener(action)
                p:addChild(btn, 6)
                return btn
            end,
        }
    end
    if not ui.theme then
        return setmetatable({theme = theme}, {__index = ui})
    end
    return ui
end

-- 创建九宫格质感底板（panel / inset / card-dark / card-featured / field 等）
function M.createSurface(parent, texName, w, h, x, y, anchor, zOrder)
    local path = "hall/res/qiangyun/popup/" .. texName .. ".png"
    if cc and cc.FileUtils and cc.FileUtils.getInstance then
        local okFu, exists = pcall(function() return cc.FileUtils:getInstance():isFileExist(path) end)
        if okFu and not exists then return nil end
    end
    if ccui and ccui.ImageView and ccui.ImageView.create then
        local img = ccui.ImageView:create(path)
        if img then
            img:ignoreContentAdaptWithSize(false)
            img:setScale9Enabled(true)
            img:setCapInsets(cc.rect(24, 24, 48, 48))
            img:setAnchorPoint(anchor or cc.p(0, 0))
            img:setContentSize(cc.size(w, h))
            img:setPosition(x, y)
            parent:addChild(img, zOrder or 0)
            return img
        end
    end
    return nil
end

-- 当单行文案超过最大像素宽时等比缩放，防止溢框或与右侧角标重叠
function M.fitLabelWidth(lbl, maxW)
    if lbl and lbl.getContentSize and maxW and maxW > 24 then
        local w = lbl:getContentSize().width
        if w > maxW then lbl:setScale(maxW / w) end
    end
end

-- 统计 UTF-8 字符数（中英文均按 1 字计），用于表单最小/最大字数校验
function M.countUtf8Chars(text)
    local count = 0
    for _ in tostring(text or ""):gmatch("[^\128-\191][\128-\191]*") do
        count = count + 1
    end
    return count
end

-- 按完整 UTF-8 字符边界安全截断文本，杜绝按字节 sub 切碎多字节汉字产生乱码框
function M.truncateUtf8(text, maxChars)
    local s = tostring(text or "")
    local limit = tonumber(maxChars) or 40
    if limit <= 0 or s == "" then return "" end
    local out = {}
    local count = 0
    for ch in s:gmatch("[^\128-\191][\128-\191]*") do
        count = count + 1
        if count > limit then
            return table.concat(out) .. "…"
        end
        out[count] = ch
    end
    return s
end

-- 复制文本至系统剪贴板（Android 原生桥接安全封装）
function M.copyToClipboard(title, toastText, value)
    local str = tostring(value or "")
    if str == "" then return false end
    if device and device.platform == "android" then
        local ok, res = pcall(function()
            return require("cocos.cocos2d.luaj").callStaticMethod(
                "com/j/joker/mobile/PlayerShare", "send",
                {"copy", title or "客服中心", toastText or "已复制到剪贴板", str, ""},
                "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V"
            )
        end)
        return ok and res == true
    end
    return false
end

-- 按 UTF-8 字符估算宽度并手动折行，返回：折行后文本、行数、最长行估算像素宽
function M.wrapText(text, maxWidth, fontSize)
    local raw = tostring(text or ""):gsub("\r\n", "\n"):gsub("\r", "\n")
    local lines = {}
    local limit = math.max(80, maxWidth)
    local maxUsedW = 0
    for paragraph in (raw .. "\n"):gmatch("(.-)\n") do
        if paragraph == "" then
            lines[#lines + 1] = ""
        else
            local cur, curW = "", 0
            for ch in paragraph:gmatch("[^\128-\191][\128-\191]*") do
                local cw = (#ch > 1) and (fontSize * 1.02) or (fontSize * 0.60)
                if cur ~= "" and curW + cw > limit then
                    lines[#lines + 1] = cur
                    if curW > maxUsedW then maxUsedW = curW end
                    cur, curW = ch, cw
                else
                    cur = cur .. ch
                    curW = curW + cw
                end
            end
            if cur ~= "" then
                lines[#lines + 1] = cur
                if curW > maxUsedW then maxUsedW = curW end
            end
        end
    end
    if #lines == 0 then lines[1] = "" end
    return table.concat(lines, "\n"), #lines, maxUsedW
end

-- 锁定垂直 ScrollView 贴底显示：
-- Cocos2d-x 3.x 调用 setInnerContainerSize 后默认回顶，且首帧布局可能覆盖即时 jumpToBottom，
-- 因此同时执行 forceDoLayout + jumpToBottom + innerContainer.y=0 并在下一帧补做一次贴底锁定。
function M.pinScrollBottom(sv, aliveCheck)
    local function apply()
        if aliveCheck and not aliveCheck() then return end
        if not sv or (tolua and tolua.isnull and tolua.isnull(sv)) then return end
        if sv.forceDoLayout then pcall(function() sv:forceDoLayout() end) end
        if sv.jumpToBottom then pcall(function() sv:jumpToBottom() end) end
        if sv.setInnerContainerPosition then
            pcall(function() sv:setInnerContainerPosition(cc.p(0, 0)) end)
        end
        if sv.getInnerContainer then
            pcall(function()
                local inner = sv:getInnerContainer()
                if inner and inner.setPositionY then inner:setPositionY(0) end
            end)
        end
    end
    apply()
    if sv and sv.runAction and cc and cc.Sequence and cc.DelayTime and cc.CallFunc then
        pcall(function()
            sv:runAction(cc.Sequence:create(cc.DelayTime:create(0), cc.CallFunc:create(apply)))
        end)
    end
end

-- 创建带占位提示的原生 EditBox（桌面无 EditBox 环境自动降级为内存 stub）
function M.makeEditBox(parent, ui, x, y, w, h, placeholder, maxLen, numeric)
    local frame = M.createSurface(parent, "field", w, h, x, y, cc.p(0, 0), 2)
    if not frame then
        frame = ui.box(parent, w, h, x, y, ui.theme.paperEdge)
        ui.box(frame, w - 2, h - 2, 1, 1, ui.theme.field)
    end
    local hint = ui.label(frame, placeholder or "", 14, h / 2, 16, ui.theme.muted)
    hint:setAnchorPoint(cc.p(0, 0.5))
    hint:setTouchEnabled(false)
    M.fitLabelWidth(hint, w - 28)

    local field
    if ccui and ccui.EditBox and ccui.EditBox.create and ccui.Scale9Sprite and ccui.Scale9Sprite.create then
        field = ccui.EditBox:create(cc.size(w - 20, h - 6), ccui.Scale9Sprite:create())
        field:setAnchorPoint(cc.p(0.5, 0.5))
        field:setPosition(w / 2, h / 2)
        if cc.EDITBOX_INPUT_MODE_NUMERIC and numeric then
            field:setInputMode(cc.EDITBOX_INPUT_MODE_NUMERIC)
        elseif cc.EDITBOX_INPUT_MODE_SINGLELINE then
            field:setInputMode(cc.EDITBOX_INPUT_MODE_SINGLELINE)
        end
        if cc.EDITBOX_INPUT_FLAG_SENSITIVE then
            field:setInputFlag(cc.EDITBOX_INPUT_FLAG_SENSITIVE)
        end
        field:setMaxLength(maxLen or 200)
        field:setFontColor(ui.theme.ink)
        field:setFontSize(18)
        field:setFontName(ui.theme.font)
        field:registerScriptEditBoxHandler(function(event)
            local editing = event == "began" or event == "changed"
            local txt = field:getText() or ""
            hint:setVisible(not editing and txt == "")
        end)
        frame:addChild(field, 4)
    else
        field = {
            _val = "",
            getText = function(self) return self._val end,
            setText = function(self, v)
                self._val = tostring(v or "")
                hint:setVisible(self._val == "")
            end,
        }
    end
    local function setText(val)
        if field and not (tolua and tolua.isnull and tolua.isnull(field)) then
            field:setText(val or "")
        end
        if hint and not (tolua and tolua.isnull and tolua.isnull(hint)) then
            hint:setVisible((val or "") == "")
        end
    end
    return field, setText, frame
end

-- 创建统一胶囊风格筛选/页签按钮
function M.makePillButton(parent, name, caption, w, h, x, y, active, onClick)
    local skin = M.loadSkin()
    local btn = ccui.Button:create()
    btn:setName(name)
    btn:ignoreContentAdaptWithSize(false)
    btn:setContentSize(cc.size(w, h))
    btn:setPosition(x, y)
    btn:setPressedActionEnabled(false)
    if skin.pill then
        skin.pill(btn, active, caption)
    else
        btn:setTitleText(caption)
        if btn.setTitleFontSize then btn:setTitleFontSize(17) end
        if btn.setTitleColor then
            local theme = M.loadTheme()
            btn:setTitleColor(active and theme.brass or theme.paper)
        end
    end
    btn:setTouchEnabled(true)
    btn:addClickEventListener(onClick)
    parent:addChild(btn, 5)
    return btn
end

-- 创建垂直方向滚动容器
function M.makeScroll(parent, x, y, w, h, z)
    local sv = ccui.ScrollView:create()
    sv:setAnchorPoint(cc.p(0, 0))
    sv:setPosition(x, y)
    sv:setContentSize(cc.size(w, h))
    if ccui.ScrollViewDir and ccui.ScrollViewDir.vertical then
        sv:setDirection(ccui.ScrollViewDir.vertical)
    end
    if sv.setBounceEnabled then sv:setBounceEnabled(true) end
    if sv.setScrollBarEnabled then sv:setScrollBarEnabled(true) end
    parent:addChild(sv, z or 3)
    return sv
end

-- 生成用于后端幂等去重的客户端请求号（如 msg_88_1700000000_123456）
function M.makeRequestId(prefix)
    local uid = tostring((USER_INFO and USER_INFO.uid) or 0)
    local stamp = tostring(os.time())
    local rand = tostring(math.random(100000, 999999))
    return (prefix or "sup") .. "_" .. uid .. "_" .. stamp .. "_" .. rand
end

-- 格式化时间戳为「MM-DD HH:MM」简短展示形式
function M.shortTime(ts)
    local s = tostring(ts or "")
    if #s >= 16 then return s:sub(6, 16) end
    return s
end

return M

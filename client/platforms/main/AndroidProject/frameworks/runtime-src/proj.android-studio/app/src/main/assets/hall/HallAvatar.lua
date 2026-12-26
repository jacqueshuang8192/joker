-- 大厅使用引擎自带的 XMLHttpRequest 读取图片；头像缓存以完整 URL 命名，避免不同玩家的同名文件互串。
local M = {}
local crest = "hall/res/hallMain/image/qiangyun/header-crest.png"

local function showPhoto(head, path, size)
    local sprite = cc.Sprite:create(path)
    if not sprite then return false end
    local bounds = sprite:getContentSize()
    local side = math.min(bounds.width, bounds.height)
    if side <= 0 then return false end
    sprite:setTextureRect(cc.rect((bounds.width-side)/2, (bounds.height-side)/2, side, side))
    sprite:setScale(size / side)
    -- 徽章和照片共享同一个圆形轮廓，裁剪时保留照片中心且不拉伸五官。
    local mask = cc.Sprite:create(crest)
    if not mask or mask:getContentSize().width <= 0 then return false end
    mask:setScale(size / mask:getContentSize().width)
    local clip = cc.ClippingNode:create()
    clip:setStencil(mask)
    clip:setAlphaThreshold(0.5)
    clip:addChild(sprite)
    clip:setPosition(size/2, size/2)
    head:addChild(clip)
    return true
end

function M.set(head, url, size)
    url = type(url) == "string" and url or ""
    if url:match("^XY::/") then
        url = (HttpAddr or ""):gsub("/hbiInterface/?$", "") .. url:sub(5)
    end
    if head.profileURL == url then return end
    head.profileURL = url
    head:removeAllChildren()
    if not url:match("^https?://") then return end

    local files = cc.FileUtils:getInstance()
    local path = files:getWritablePath() .. "hall-avatar-" .. crypto.md5(url, false) .. ".img"
    if files:isFileExist(path) then
        if showPhoto(head, path, size) then return end
        files:removeFile(path)
    end

    local xhr = cc.XMLHttpRequest:new()
    xhr.responseType = cc.XMLHTTPREQUEST_RESPONSE_STRING
    xhr:open("GET", url)
    xhr.timeout = 10
    xhr:registerScriptHandler(function()
        if xhr.readyState ~= nil and xhr.readyState ~= 4 then return end
        xhr:unregisterScriptHandler()
        if tolua.isnull(head) or head.profileURL ~= url or xhr.status ~= 200 then return end
        -- 此绑定以实际长度返回 Lua 字符串，图片中的零字节可以原样写入磁盘。
        local bytes = xhr.response
        if type(bytes) ~= "string" or #bytes == 0 or #bytes > 5*1024*1024 then return end
        local isImage = bytes:sub(1,8) == "\137PNG\r\n\26\n" or bytes:sub(1,3) == "\255\216\255"
            or (bytes:sub(1,4) == "RIFF" and bytes:sub(9,12) == "WEBP")
        if not isImage then return end
        local temp = path .. ".part"
        local file = io.open(temp, "wb")
        if not file then return end
        local wrote = file:write(bytes)
        local closed = file:close()
        if not (wrote and closed and os.rename(temp, path)) then
            os.remove(temp)
            return
        end
        if not showPhoto(head, path, size) then files:removeFile(path) end
    end)
    xhr:send()
end

return M

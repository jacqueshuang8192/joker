local M = {}
local channels = require("hall.login.ChannelSettings")

-- 将房号等参数插在片段之前，保留运营链接原有的查询串。
local function roomLink(url,context)
    local base,fragment = url:match("^([^#]*)(.*)$")
    local extras, replaced = {}, {}
    for _,key in ipairs({"invitationCode","activityId","level"}) do
        local value = context[key]
        if value ~= nil and tostring(value) ~= "" and tostring(value) ~= "0" then
            extras[#extras+1] = key .. "=" .. string.urlencode(tostring(value))
            replaced[key] = true
        end
    end
    if #extras == 0 then return url end
    local path,query = base:match("^([^?]*)%??(.*)$")
    local parts = {}
    for param in query:gmatch("[^&]+") do
        local key = param:match("^([^=]+)")
        if not replaced[key] then parts[#parts+1] = param end
    end
    for _,param in ipairs(extras) do parts[#parts+1] = param end
    return path .. "?" .. table.concat(parts,"&") .. fragment
end

function M.read(data,done)
    local function build(settings)
        local config = type(settings.url)=="string" and settings.url:match("^https://") and
            type(settings.title)=="string" and type(settings.description)=="string" and settings
        local share = config or {title="强运 · 好友邀约",description="来强运和我一起开一局。",url="https://joker.sk29.pw"}
        if data.showType == 1 then done(share); return end
        local user = USER_INFO or {}
        local context = data.context or {invitationCode=user.invote_code,activityId=user.activity_id,level=user.GroupLevel}
        done({title=(data.name and data.name ~= "") and data.name or share.title,description=(data.desc and data.desc ~= "") and data.desc or share.description,url=roomLink(share.url,context)})
    end
    if data.imagePath == "screen" then build({}) else channels.readPublic("hall-share",build) end
end

return M

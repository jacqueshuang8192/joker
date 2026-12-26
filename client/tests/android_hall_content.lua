-- 从仓库根目录用 LuaJIT 或 Lua 5.1~5.5 运行，使用 Android 实际加载的 JSON4Lua。
local assets = "client/platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets/"
package.path = assets .. "?.lua;" .. package.path
if module then
    require("cocos.cocos2d.json")
else
    loadstring = loadstring or load
    local env = setmetatable({module = function() end, loadstring = loadstring}, {__index = _G})
    assert(loadfile(assets .. "cocos/cocos2d/json.lua", "t", env))()
    json = env
    package.loaded["cocos.cocos2d.json"] = env
end

local function document(path)
    local file = assert(io.open(assets .. path, "rb"))
    local text = file:read("*a")
    file:close()
    return assert(json.decode(text))
end

for _, folder in ipairs({"hall/"}) do
    local rules = document(folder .. "playerInstruction/PlayerInstructionLayer.json")
    assert(rules["牛牛"]:find("\n") and rules["跑得快"]:find("\n"))
    local docs = document(folder .. "announcement/disclaimer_config.json")
    assert(#docs.content > 0 and #docs.content_1 > 0)
end

-- 用服务端的真实分组结构验证空公告、已发布正文和断网后的反馈。
package.loaded["hall.NewViewBaseLayer"] = {}
function class() return {} end
tolua = {isnull = function() return false end}
HttpAddr = "https://example.invalid/hbiInterface"
local pending
cct = {createHttRq = function(request) pending = request end}
local view = require("hall.announcement.announcement")
view.news = {}
function view:showText(list, text, articles)
    assert(list == self.news)
    self.message, self.articles = text, articles
end
local function request()
    view:loadNews()
    assert(pending.date.type == "3" and pending.type_ == "POST")
    assert(view.loadingNews and pending.url == HttpAddr .. "/baseData/queryAnnouncements")
end
request()
pending.callBack({netData = '{"returnCode":"0","data":[]}'})
assert(not view.loadingNews and view.message == "暂无已发布公告")
request()
pending.callBack({netData = {returnCode = 0, data = {{{name = "维护通知", content = "大厅已开放"}}}}})
assert(not view.loadingNews and view.articles[1].title == "维护通知" and view.articles[1].body == "大厅已开放")
request()
local doc='{"type":"doc","content":[{"type":"heading","content":[{"type":"text","text":"公告"}]}]}'
pending.callBack({netData = {returnCode="0",data={{{name="格式",content="公告",richContent=doc}}}}})
assert(view.articles[1].doc.content[1].type=="heading")
request()
pending.callBack({netData = {returnCode="0",data={{{name="格式",content="普通正文",richContent="?"}}}}})
assert(not view.articles[1].doc and view.articles[1].body=="普通正文")
request()
pending.onFailure()
assert(not view.loadingNews and view.message:find("公告加载失败"))
print("Android rules and announcements passed")

-- 顶栏的空广播、短句和长文各有不同的显示方式。换公告时移除旧文字及其动作。
package.loaded["hall.Theme"] = {font="test", paper={}}
local marquee = require("hall.scene.hall.BraodComponent")
local function action(kind)
    return {create=function(_, ...) return {kind=kind, ...} end}
end
cc = {p=function(x,y) return {x=x,y=y} end, RepeatForever=action("repeat"),
    DelayTime=action("hold"), Sequence=action("sequence"), MoveTo=action("move"), Place=action("place")}
cc.Label = {createWithTTF=function(_, value)
    return {value=value, setAnchorPoint=function() end, setColor=function() end,
        setPosition=function(self, x) self.x=x end,
        getContentSize=function() return {width=#value * 10} end,
        runAction=function(self, sequence) self.action=sequence end}
end}
local box = {setVisible=function(self, visible) self.visible=visible end}
local plane = {getParent=function() return box end, getContentSize=function() return {width=90,height=30} end,
    addChild=function(self, node) self.label=node end, removeAllChildren=function(self) self.label=nil end}
marquee.show(plane, "  ")
assert(not box.visible and not plane.label)
marquee.show(plane, "  Hi\nthere ")
assert(box.visible and plane.label.value == "Hi there" and plane.label.x == 0 and not plane.label.action)
local previous = plane.label
marquee.show(plane, "Hi there")
assert(plane.label == previous)
marquee.show(plane, "long announcement")
assert(plane.label ~= previous and plane.label.x == 0)
local cycle = plane.label.action[1]
assert(cycle.kind == "sequence" and cycle[1].kind=="hold" and cycle[2].kind=="move")
assert(cycle[2][2].x==-80 and cycle[3].kind=="hold" and cycle[4].kind=="place")
marquee.show(plane, nil)
assert(not box.visible and not plane.label)

-- 自定义昵称按像素宽度省略，短名称和长 UID 都能完整保留字符边界。
local function label(pixelWidth)
    return {setString=function(self,v) self.value=v end, setScale=function(self,v) self.scale=v end,
        getVirtualRendererSize=function(self)
            local glyphs=0
            for _ in self.value:gmatch("[^\128-\191][\128-\191]*") do glyphs=glyphs+1 end
            return {width=glyphs*pixelWidth}
        end}
end
local header=require("hall.HallHeader")
local hall={userName=label(20),userID=label(16),headImg={removeAllChildren=function() end}}
header.updateProfile(hall, {nick="北城阿七",uid=123})
assert(hall.userName.value=="北城阿七" and hall.userID.value=="ID  123" and hall.userID.scale==1)
header.updateProfile(hall, {nick="北城阿七与雨夜列车同行",uid="123456789012345"})
assert(hall.userName.value=="北城阿七与雨夜…" and hall.userID.scale<1)
print("Android hall header, nickname fitting and bulletin states passed")

-- 真实 APK 没有 Quick 的 HTTPRequest 扩展。模拟引擎的 XHR，验证切账号及下载失败时保留徽章。
local avatar=require("hall.HallAvatar")
local xhr
cc.FileUtils={getInstance=function()
    return {getWritablePath=function() return "/tmp/" end,isFileExist=function() return false end}
end}
cc.XMLHttpRequest={new=function()
    xhr={open=function(self, method, url) self.method,self.url=method,url end,send=function() end,
        registerScriptHandler=function(self, callback) self.callback=callback end,
        unregisterScriptHandler=function(self) self.callback=nil end}
    return xhr
end}
crypto={md5=function() return "test-avatar" end}
local head={removeAllChildren=function(self) self.resets=(self.resets or 0)+1 end}
avatar.set(head,"https://fixture.invalid/test.png",48)
assert(xhr.method=="GET" and xhr.url==head.profileURL)
avatar.set(head,"",48)
xhr.readyState,xhr.status,xhr.response=4,200,"stale"
xhr.callback()
assert(head.profileURL=="" and head.resets==2 and not xhr.callback)
HttpAddr="https://fixture.invalid/hbiInterface"
avatar.set(head,"XY::/user/photo.png",48)
assert(xhr.url=="https://fixture.invalid/user/photo.png")
xhr.readyState,xhr.status=4,404
xhr.callback()
assert(head.resets==3 and not xhr.callback)
print("Android avatar request, late response and offline fallback passed")

-- 大厅原样使用运营链接，代开房替换专属参数，并保留推广参数和片段。
local share = require("hall.share.ShareContent")
string.urlencode = function(s) return (s:gsub(" ", "%%20")) end
local function loadInvite(input, response)
    local result
    share.read(input,function(data) result=data end)
    assert(xhr.method=="GET" and xhr.url==HttpAddr.."/public/hall-share")
    xhr.readyState,xhr.status,xhr.response=4,response and 200 or 404,response or ""
    xhr.callback()
    return result
end
local configured = '{"title":"后台邀请","description":"本轮正文","url":"https://example.invalid/room?src=hall&level=9#join"}'
local invite = loadInvite({showType=1},configured)
assert(invite.title=="后台邀请" and invite.description=="本轮正文" and invite.url=="https://example.invalid/room?src=hall&level=9#join")
local room = loadInvite({showType=2,name="房间邀请",desc="房号 8001",context={invitationCode="A B",level=302}},configured)
assert(room.title=="房间邀请" and room.description=="房号 8001" and room.url=="https://example.invalid/room?src=hall&invitationCode=A%20B&level=302#join")
assert(loadInvite({showType=1},nil).url=="https://joker.sk29.pw")
print("Android hall sharing preserves operator content and room context")

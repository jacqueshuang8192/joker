-- 富文本只接收后台约定的段落与文字样式。旧公告以及格式缺失的回执使用原正文。
local M = {}

function M.fetch(done)
    cct.createHttRq({
        url=HttpAddr.."/baseData/queryAnnouncements", date={type="3"}, type_="POST", isshowfailTip=false,
        onFailure=function() done(nil,"公告加载失败，请重新打开重试") end,
        callBack=function(event)
            local result=event and event.netData
            if type(result)=="string" then
                local ok, decoded=pcall(json.decode,result)
                result=ok and decoded or nil
            end
            if type(result)~="table" or tonumber(result.returnCode)~=0 or type(result.data)~="table" then
                done(nil,"公告加载失败，请重新打开重试")
                return
            end
            local articles={}
            for _,group in ipairs(result.data) do
                for _,item in ipairs(group) do
                    if type(item)=="table" then
                        local doc
                        if type(item.richContent)=="string" then
                            local ok,value=pcall(json.decode,item.richContent)
                            if ok and type(value)=="table" and value.type=="doc" and type(value.content)=="table" then doc=value end
                        end
                        articles[#articles+1]={title=item.name,body=item.content or "",doc=doc}
                    end
                end
            end
            done(articles,#articles==0 and "暂无已发布公告" or nil)
        end
    })
end

local function plainBlocks(body)
    local blocks={}
    for text in (body:gsub("\r\n","\n"):gsub("\r","\n").."\n"):gmatch("(.-)\n") do
        blocks[#blocks+1]={type="paragraph",content={{type="text",text=text}}}
    end
    return blocks
end

local function appendBlock(list, block, title)
    local width=list:getContentSize().width
    local margin=29
    local heading=block.type=="heading"
    local size=title and 32 or heading and 27 or 22
    local step=size+10
    local indent=block.type=="bullet" and 26 or 0
    local left=margin+indent
    local x,line=left,0
    local item=ccui.Layout:create()
    local fragments={}
    local function labelFor(text,bold)
        return display.newTTFLabel({text=text,font=(heading or bold) and "hall/res/font/fzcy.ttf" or "hall/res/font/wryh.ttf",
            size=size,color=cc.c3b(23,35,45)})
    end
    local function put(label, at)
        fragments[#fragments+1]={node=label,x=at,line=line}
        item:addChild(label)
    end
    if indent>0 then put(labelFor("•",false),margin) end
    for _,run in ipairs(block.content or {}) do
        local text=run.text or ""
        local bold=run.marks and run.marks[1] and run.marks[1].type=="bold"
        -- 在实际字体中测量每一段，跨行时按 UTF-8 字符边界切开，保留加粗区间。
        local starts={}
        for byte in text:gmatch("()[%z\1-\127\194-\244]") do starts[#starts+1]=byte end
        starts[#starts+1]=#text+1
        local first=1
        while first<#starts do
            local node=labelFor(text:sub(starts[first]),bold)
            local room=width-margin-x
            local last=#starts-1
            if node:getContentSize().width>room then
                local lo,hi=first-1,last
                while lo<hi do
                    local mid=math.floor((lo+hi+1)/2)
                    node:setString(text:sub(starts[first],starts[mid+1]-1))
                    if node:getContentSize().width<=room then lo=mid else hi=mid-1 end
                end
                last=lo
                if last<first and x==left then last=first end
            end
            if last>=first then
                node:setString(text:sub(starts[first],starts[last+1]-1))
                put(node,x)
                x=x+node:getContentSize().width
                first=last+1
            end
            if first<#starts then x=left; line=line+1 end
        end
    end
    local top=title and 16 or 5
    local height=top+(line+1)*step+5
    item:setContentSize(cc.size(width,height))
    for _,part in ipairs(fragments) do
        part.node:setAnchorPoint(cc.p(0,1));part.node:setPosition(part.x,height-top-part.line*step)
    end
    list:pushBackCustomItem(item)
    return height
end

function M.render(list, articles, fallback)
    list:removeAllItems()
    if not articles or #articles==0 then articles={{body=fallback or "暂无已发布公告"}} end
    local height=0
    for _,article in ipairs(articles) do
        if article.title and article.title~="" then
            height=height+appendBlock(list,{type="heading",content={{text=article.title}}},true)
        end
        for _,block in ipairs(article.doc and article.doc.content or plainBlocks(article.body)) do
            height=height+appendBlock(list,block)
        end
    end
    list:setScrollBarEnabled(true)
    list:forceDoLayout()
    list:jumpToTop()
    return height
end

-- 旧版皮肤只有四个静态页签，纯 Java 大厅在同一行增加公告入口，并保留原页签。
function M.attach(view)
    local buttons,pages={},{}
    for i=1,4 do
        buttons[i+1]=view.tabs:getChildByName("btn_tab_"..i)
        pages[i+1]=view.vws:getChildByName("content_"..i)
    end
    local first,last=buttons[2],buttons[5]
    local span=last:getPositionX()-first:getPositionX()
    local pitch=span/3
    local start=first:getPositionX()-pitch/2
    buttons[1]=first:clone()
    buttons[1]:getChildByName("Text_1"):setString("系统公告")
    view.tabs:addChild(buttons[1])
    pages[1]=pages[4]:clone()
    pages[1]:removeAllItems()
    view.vws:addChild(pages[1])
    local loading=false
    local function select(index)
        for i,button in ipairs(buttons) do
            button:setTouchEnabled(i~=index)
            button:setBright(i~=index)
            pages[i]:setVisible(i==index)
        end
        if index~=1 or loading then return end
        loading=true
        M.render(pages[1],nil,"正在加载公告…")
        M.fetch(function(articles,message)
            if tolua.isnull(view) then return end
            loading=false
            M.render(pages[1],articles,message)
        end)
    end
    for i,button in ipairs(buttons) do
        button:setPositionX(start+(i-0.5)*pitch*4/5)
        button:setScaleX(button:getScaleX()*4/5)
        button:addTouchEventListener(function(_,event)
            if event==ccui.TouchEventType.ended then select(i) end
        end)
    end
    select(1)
end

return M

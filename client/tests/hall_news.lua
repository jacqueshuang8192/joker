-- 对七份安装资源执行同一份排版测试，保留跨行文字与局部加粗。
local hall=assert(arg[1])
local news=assert(loadfile(hall.."/HallNews.lua"))()
cc={size=function(w,h)return {width=w,height=h} end,p=function(x,y)return {x=x,y=y} end,c3b=function() return {} end}
local function nothing() end
ccui={Layout={create=function() return {nodes={},setContentSize=function(self,s)self.height=s.height end,
    addChild=function(self,node)table.insert(self.nodes,node) end} end}}
display={newTTFLabel=function(spec)
    return {font=spec.font,text=spec.text,setString=function(self,s)self.text=s end,
        setAnchorPoint=nothing,setPosition=function(self,x,y)self.x,self.y=x,y end,
        getContentSize=function(self)
            local _,count=self.text:gsub("[%z\1-\127\194-\244]","")
            return {width=count*18,height=24}
        end}
end}
local list={rows={},getContentSize=function()return cc.size(164,300) end,
    removeAllItems=function(self)self.rows={} end,pushBackCustomItem=function(self,item)table.insert(self.rows,item) end,
    setScrollBarEnabled=nothing,forceDoLayout=nothing,jumpToTop=nothing}
local text="保留跨行的中文与😀emoji"
local height=news.render(list,{{title="大厅",body="错误的纯文本回退",doc={type="doc",content={
    {type="heading",content={{text="公告"}}},{type="bullet",content={
        {text="提醒"},{text=text,marks={{type="bold"}}}}},{type="paragraph"}
}}}})
assert(height>100 and #list.rows==4 and list.rows[3].nodes[1].text=="•")
local strings={}
for _,node in ipairs(list.rows[3].nodes) do
    if node.font:find("fzcy.ttf",1,true) then table.insert(strings,node.text) end
    assert(node.x>=0 and node.y>=0 and node.y<=list.rows[3].height)
end
assert(table.concat(strings)==text and #strings>1)
news.render(list,{{body="旧公告\n完整保留"}})
assert(#list.rows==2 and list.rows[2].nodes[1].text=="完整保留")
news.render(list,nil,"暂无公告")
assert(list.rows[1].nodes[1].text=="暂无公告")

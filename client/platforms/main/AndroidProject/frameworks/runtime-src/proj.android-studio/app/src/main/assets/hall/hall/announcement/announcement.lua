local ViewBaseLayer = require("hall.NewViewBaseLayer")
local AnnouncementView = class("AnnouncementView", ViewBaseLayer)

function AnnouncementView:ctor()
    AnnouncementView.super.ctor(self, "hall/res/announcement/announcement.csb")
    self:enableMask(true)
    self:setClickMaskClose()
    local path = "hall/announcement/disclaimer_config.json"
    local ok, docs = pcall(json.decode, cc.FileUtils:getInstance():getStringFromFile(path))
    if not ok or type(docs) ~= "table" then docs = {} end
    self.pageHeights = {}
    self.originalRootY = self.root:getPositionY()
    self.originalTitleY = self.title:getPositionY()
    self.tabs:setPositionY(511)
    -- 阅读容器只承载内容；短公告收起时，容器原来的空白区域也不会拦截上方页签。
    self.vws:setTouchEnabled(false)
    self.paper = ccui.ImageView:create()
    self.paper:ignoreContentAdaptWithSize(false)
    self.paper:setContentSize(self.vws:getContentSize())
    self.paper:setAnchorPoint(cc.p(0, 0))
    require("hall.PopupSkin").surface(self.paper, "page")
    self.vws:addChild(self.paper,-1)
    self:showText(self.content_3, docs.content or "官方声明暂未加载", nil, "官方声明")
    self:showText(self.content_4, docs.content_1 or "绿色说明暂未加载", nil, "绿色说明")

    self.tabButtons, self.pages = {}, {}
    for i = 1, 4 do
        self.tabButtons[i] = self.tabs:getChildByName("btn_tab_" .. i)
        self.pages[i] = self.vws:getChildByName("content_" .. i)
    end
    if PURE_JAVA_HALL then self:addNewsTab() end
    -- 页签和阅读纸面共用左右边缘，五栏与四栏模式都保留真正的间隙。
    local gap=10
    local width=(self.vws:getContentSize().width-gap*(#self.tabButtons-1))/#self.tabButtons
    local left=self.vws:getPositionX()
    for i, button in ipairs(self.tabButtons) do
        button:ignoreContentAdaptWithSize(false)
        button:setScale9Enabled(true)
        button:setContentSize(cc.size(width,50))
        button:setPositionX(left+(i-1)*(width+gap)+width/2)
        local label=button:getChildByName("Text_1")
        label:setFontSize(22)
        label:setPosition(width/2,25)
        -- 覆盖 CSB 的通用触摸回调，标签切换后保留当前弹窗。
        button:addTouchEventListener(function(_, event)
            if event == ccui.TouchEventType.ended then self:select(i) end
        end)
    end
    self:select(1)
end

-- 新版后台发布的消息排在首栏，原有下载说明和平台声明仍可切换。
function AnnouncementView:addNewsTab()
    local first = self.tabButtons[1]
    local newsTab = first:clone()
    newsTab:setName("systemNewsTab")
    newsTab:getChildByName("Text_1"):setString("系统公告")
    self.tabs:addChild(newsTab)
    table.insert(self.tabButtons, 1, newsTab)
    self.news = self.content_3:clone()
    self.news:removeAllChildren()
    self.news:setName("systemNewsContent")
    self.vws:addChild(self.news)
    table.insert(self.pages, 1, self.news)
end

function AnnouncementView:select(index)
    if self.selected == index then return end
    self.selected = index
    for i, button in ipairs(self.tabButtons) do
        button:setTouchEnabled(i ~= index)
        require("hall.PopupReader").tab(button, i == index, button:getChildByName("Text_1"))
        button:setBright(i ~= index)
        self.pages[i]:setVisible(i == index)
    end
    self:fitPage(self.pages[index])
    if self.pages[index] == self.news and not self.loadingNews then self:loadNews() end
end

function AnnouncementView:loadNews()
    self.loadingNews = true
    self:showText(self.news, "正在加载公告…")
    local function finish(message, articles)
        if tolua.isnull(self) then return end
        self.loadingNews = false
        self:showText(self.news, message, articles, "系统公告")
    end
    local function failed() finish("公告加载失败，请切换标签或重新打开重试") end
    cct.createHttRq({
        url = HttpAddr .. "/baseData/queryAnnouncements",
        date = {type = "3"},
        type_ = "POST",
        isshowfailTip = false,
        onFailure = failed,
        callBack = function(event)
            if tolua.isnull(self) then return end
            local result = event.netData
            if type(result) == "string" then
                local ok, decoded = pcall(json.decode, result)
                result = ok and decoded or nil
            end
            if type(result) ~= "table" or tonumber(result.returnCode) ~= 0 or type(result.data) ~= "table" then
                failed()
                return
            end
            -- 接口按公告类型分组，即使只请求一种类型也返回二维数组。
            local entries, articles = {}, {}
            for _, group in ipairs(result.data) do
                for _, item in ipairs(group) do
                    local lines = {}
                    if type(item.name) == "string" and item.name ~= "" then lines[#lines + 1] = item.name end
                    if type(item.content) == "string" and item.content ~= "" then lines[#lines + 1] = item.content end
                    if #lines > 0 then
                        entries[#entries + 1] = table.concat(lines, "\n")
                        articles[#articles+1]={title=type(item.name)=="string" and item.name or nil,
                            body=type(item.content)=="string" and item.content or ""}
                    end
                end
            end
            finish(#entries > 0 and table.concat(entries, "\n\n") or "暂无已发布公告", #articles>0 and articles or nil)
        end
    })
end

-- 短公告按实际文字高度收起整张弹窗；长文和两张原版图解共用完整阅读区域。
function AnnouncementView:fitPage(page)
    local height=self.pageHeights[page] or 470
    local paperHeight=height+20
    self.vws:setPositionY(179-paperHeight)
    self.paper:setContentSize(cc.size(780,paperHeight))
    local panelHeight=317-(179-paperHeight)+15
    self.wanfaBg:setContentSize(cc.size(810,panelHeight))
    self.wanfaBg:setPositionY(317-panelHeight)
    local headerBar=self.wanfaBg:getChildByName("qiangyunPopupHeader")
    if headerBar then headerBar:setPositionY(panelHeight-7) end
    local offset=(panelHeight-647)/2
    self.root:setPositionY(self.originalRootY+offset)
    self.title:setPositionY(self.originalTitleY+offset)
end

function AnnouncementView:showText(list, content, articles, heading)
    local actual=require("hall.PopupReader").render(list, articles or {{title=heading or "系统公告",body=content}})
    local height=math.min(470,math.max(134,actual))
    list:setContentSize(cc.size(list:getContentSize().width,height))
    list:forceDoLayout()
    list:jumpToTop()
    self.pageHeights[list]=height
    if self.selected and self.pages[self.selected]==list then self:fitPage(list) end
end

function AnnouncementView:onClickBtnClose()
    self:removeSelf()
end

return AnnouncementView

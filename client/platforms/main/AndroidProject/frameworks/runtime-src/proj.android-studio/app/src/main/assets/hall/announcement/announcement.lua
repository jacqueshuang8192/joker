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
    -- 宽屏设备下标题与 root 保持同中心对齐；背景保持 810x647 稳定尺寸避免切页跳动
    self.title:setPositionX(self.root:getPositionX())
    self.wanfaBg:setContentSize(cc.size(810, 647))
    self.wanfaBg:setPosition(640, -330)

    -- 顶部 46px 页签行置于标题带下方 12px，与下方 780x490 阅读区域保持 12px 间距并严格齐平左右边
    self.tabs:setPosition(0, 215)
    self.vws:setTouchEnabled(false)
    self.vws:setContentSize(cc.size(780, 490))
    self.vws:setPosition(250, -310)
    self.paper = ccui.ImageView:create()
    self.paper:ignoreContentAdaptWithSize(false)
    self.paper:setContentSize(cc.size(780, 490))
    self.paper:setAnchorPoint(cc.p(0, 0))
    self.paper:setPosition(0, 0)
    require("hall.PopupSkin").surface(self.paper, "page")
    self.vws:addChild(self.paper, -1)

    for _, imgPage in ipairs({self.content_1, self.content_2}) do
        if imgPage then
            imgPage:ignoreContentAdaptWithSize(false)
            imgPage:setContentSize(cc.size(776, 486))
            imgPage:setPosition(390, 245)
        end
    end
    for _, listPage in ipairs({self.content_3, self.content_4}) do
        if listPage then
            listPage:setPosition(12, 10)
            listPage:setContentSize(cc.size(756, 470))
        end
    end

    self:showText(self.content_3, docs.content or "官方声明暂未加载", nil, "官方声明")
    self:showText(self.content_4, docs.content_1 or "绿色说明暂未加载", nil, "绿色说明")

    self.tabButtons, self.pages = {}, {}
    for i = 1, 4 do
        self.tabButtons[i] = self.tabs:getChildByName("btn_tab_" .. i)
        self.pages[i] = self.vws:getChildByName("content_" .. i)
    end
    if PURE_JAVA_HALL then self:addNewsTab() end

    -- 页签和阅读纸面共用左右边缘，五栏与四栏模式均匀分栏且不遮挡文字
    local gap = 10
    local count = #self.tabButtons
    local width = (self.vws:getContentSize().width - gap * (count - 1)) / count
    local left = self.vws:getPositionX()
    local tabFontSize = count >= 5 and 20 or 22
    for i, button in ipairs(self.tabButtons) do
        button:ignoreContentAdaptWithSize(false)
        button:setScale9Enabled(true)
        button:setContentSize(cc.size(width, 46))
        button:setPosition(left + (i - 1) * (width + gap) + width / 2, 0)
        local label = button:getChildByName("Text_1")
        if label then
            label:setAnchorPoint(cc.p(0.5, 0.5))
            label:setFontSize(tabFontSize)
            label:setPosition(width / 2, 23)
        end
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
    self.news:setPosition(12, 10)
    self.news:setContentSize(cc.size(756, 470))
    self.vws:addChild(self.news)
    table.insert(self.pages, 1, self.news)
end

function AnnouncementView:select(index)
    if self.selected == index then
        if self.pages[index] == self.news and self.newsFailed and not self.loadingNews then
            self:loadNews()
        end
        return
    end
    self.selected = index
    local skin = require("hall.PopupSkin")
    for i, button in ipairs(self.tabButtons) do
        local active = (i == index)
        -- 保持「系统公告」激活态可再次点击，以便断网失败后轻触原页签即可重新拉取
        button:setTouchEnabled((not active) or (self.pages[i] == self.news))
        skin.tab(button, active)
        self.pages[i]:setVisible(active)
    end
    self:fitPage(self.pages[index])
    if self.pages[index] == self.news and not self.loadingNews and not self.newsLoaded then
        self:loadNews()
    end
end

function AnnouncementView:loadNews()
    self.loadingNews = true
    self.newsFailed = false
    self:showText(self.news, "正在加载公告…")
    require("hall.HallNews").fetch(function(articles, message)
        if tolua.isnull(self) then return end
        self.loadingNews = false
        if articles then
            self.newsLoaded = true
            self.newsFailed = false
        else
            self.newsFailed = true
        end
        self:showText(self.news, message or "", articles, "系统公告")
    end)
end

-- 保持 810x647 稳定面板尺寸与头部/关闭按钮居中，消除切换页签时的整体上下跳动。
function AnnouncementView:fitPage(page)
    self.vws:setPosition(250, -310)
    self.vws:setContentSize(cc.size(780, 490))
    self.paper:setContentSize(cc.size(780, 490))
    self.wanfaBg:setContentSize(cc.size(810, 647))
    self.wanfaBg:setPosition(640, -330)
    local headerBar = self.wanfaBg:getChildByName("qiangyunPopupHeader")
    if headerBar then headerBar:setPositionY(647 - 7) end
    self.root:setPositionY(self.originalRootY)
    self.title:setPositionY(self.originalTitleY)
end

function AnnouncementView:showText(list, content, articles, heading)
    local actual
    if list == self.news then
        actual = require("hall.HallNews").render(list, articles, content)
    else
        actual = require("hall.PopupReader").render(list, {{title = heading or "系统公告", body = content}})
    end
    local height = 470
    list:setContentSize(cc.size(list:getContentSize().width, height))
    list:forceDoLayout()
    list:jumpToTop()
    self.pageHeights[list] = actual or height
    if self.selected and self.pages[self.selected] == list then self:fitPage(list) end
end

function AnnouncementView:onClickBtnClose()
    self:removeSelf()
end

return AnnouncementView

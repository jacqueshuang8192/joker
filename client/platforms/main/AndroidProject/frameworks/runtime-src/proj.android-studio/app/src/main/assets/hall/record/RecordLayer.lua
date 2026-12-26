--[[
* author:   zwm
* date:     2019-03-25
* describe: 总战绩界面
* explain:  如果要继承 NewViewBaseLayer 这个基类，子类要加载的csb文件，如果需要适配全屏。
            如果有背景图片，要命名为"bg"。界面里面的节点则放到节点"root"下。(具体请参照hallMainLayer.csd, 这个界面)
            如果没这两个节点这不会适配。
--]]


local NewViewBaseLayer = require("hall.NewViewBaseLayer")
local RecordLayer = class("RecordLayer", NewViewBaseLayer)
local clubSendData = require("hall.view.clubView.clubSendData")
local AddNumber = require("hall.familyCircle.addNumber")
SCREEN_WIDTH = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize().width
SCREEN_HEIGHT = cc.Director:getInstance():getOpenGLView():getDesignResolutionSize().height
local EVENTNAME = {
	QUERY_ACTIVITIES_RESULT = "/freeGame/queryActivitiesResult",
	SELECT_POINT_CHANGE_HISTORY = "/selectPointChangeHistory",
}
local type_bairen = 1
function RecordLayer:ctor(family_id, searchId, roleType)
    local csbPath = "hall/res/record/recordLayer.csb"
    if family_id then
        csbPath = "hall/res/record/recordNode.csb"
        RecordLayer.super.ctor(self, csbPath, nil, false)
    else
        RecordLayer.super.ctor(self, csbPath)
        self:enableMask(true)
        self:setClickMaskClose()
    end
   
    self.type = 2 --type =2 => 积分 type =3 => 房卡  1:百人场
    self.curPage = 1
	self.page_num = 5
    self.tatolPage = 1
    self.roleType = roleType
    self.family_id = family_id or 0
    self.searchId = searchId
    self.r_text:setString(self.curPage.."/"..self.tatolPage)

    self:initUI()
    self:initEvent()
    self:setBtns( )
end

function RecordLayer:onExit()
    ReqMgr:delHandle(self._reqKey or "RecordLayer", EVENTNAME)
end

function RecordLayer:initEvent()
    self._reqKey = "RecordLayer_" .. tostring(self)
    ReqMgr:addHandle(self._reqKey, EVENTNAME)
    self.r_page:onClick(handler(self, self.btn_r_page))
    self.l_page:onClick(handler(self, self.btn_l_page))
    self.img_by_invitecode:onClick(handler(self, self.selectGameResultByInviteCode))
    for i=1,3 do
        local flag = i == self.type
        local btn = self["btn_"..i]
        btn._type = i
        btn:onClick(handler(self, self.onClickType))
    end
end
-- 安全读取节点位置：兼容 TTLuaHelps 覆写 getPosition() 返回 {x, y} 表与原生双值返回
local function readNodePos(node)
    if not node then return 0, 0 end
    if node.getPositionX and node.getPositionY then
        local okX, x = pcall(function() return node:getPositionX() end)
        local okY, y = pcall(function() return node:getPositionY() end)
        if okX and okY and type(x) == "number" and type(y) == "number" then
            return x, y
        end
    end
    if node.getPosition then
        local ok, a, b = pcall(function() return node:getPosition() end)
        if ok then
            if type(a) == "table" then
                return tonumber(a.x) or 0, tonumber(a.y) or 0
            elseif type(a) == "number" then
                return a, tonumber(b) or 0
            end
        end
    end
    return 0, 0
end

-- 沿父链累加子节点相对指定祖先节点的累计偏移（用于抵消 ProjectNode / FileNode_1 的坐标系偏移）
local function offsetBetween(node, ancestor)
    local ox, oy = 0, 0
    local cur = node
    local guard = 0
    while cur and cur ~= ancestor and guard < 16 do
        local x, y = readNodePos(cur)
        ox = ox + x
        oy = oy + y
        if not cur.getParent then break end
        cur = cur:getParent()
        guard = guard + 1
    end
    if cur == ancestor then
        return ox, oy
    end
    return nil, nil
end

-- 初始化战绩弹窗界面：计算外层容器边界、对齐页签/列表/分页栏并隐藏冗余双层底框
function RecordLayer:initUI(  )
    local theme = require("hall.Theme")
    local popupSkin = require("hall.PopupSkin")
    local outerRoot = (self._csbNode and self._csbNode.getChildByName and self._csbNode:getChildByName("root")) or nil
    local outerPanel = (outerRoot and outerRoot.getChildByName and outerRoot:getChildByName("Image_12")) or self.Image_12
    local container = (self.listView and self.listView:getParent()) or self.root
    local ox, oy = 0, 0
    if self.FileNode_1 then
        -- TTLuaHelps 覆写 Node:getPosition() 返回 {x, y} 表而非双值；优先用 getPositionX/Y 沿父链累加偏移。
        local fileParent = (self.FileNode_1.getParent and self.FileNode_1:getParent()) or outerRoot
        local chainX, chainY = offsetBetween(container, fileParent)
        if chainX ~= nil then
            ox, oy = chainX, chainY
        else
            ox, oy = readNodePos(self.FileNode_1)
        end
    end
    local function toLocal(rx, ry)
        return rx - ox, ry - oy
    end

    local centerX = self.FileNode_1 and 640 or 680
    local panelHalfW = 540
    if self.FileNode_1 and outerPanel and outerPanel.getContentSize then
        local pw = outerPanel:getContentSize().width or 0
        if pw >= 600 then
            local px = readNodePos(outerPanel)
            local anc = outerPanel.getAnchorPoint and outerPanel:getAnchorPoint() or {x = 0.5, y = 0.5}
            local panelLeft = px - (anc.x or 0.5) * pw
            centerX = panelLeft + pw / 2
            panelHalfW = math.min(540, math.floor((pw - 50) / 2))
        end
    end
    local leftEdge = centerX - panelHalfW
    local rightEdge = centerX + panelHalfW
    local frameW = panelHalfW * 2
    local listW = frameW - 20

    -- 消除 recordLayer.csb 主底板自带的冗余内框 Image_1，避免与 recordNode 内框双层重影错位；
    -- 注意 _toGetObj 会被 recordNode 内隐藏的 Image_12 覆盖 self.Image_12，故优先从外层 outerPanel 查找。
    local innerBox = container and container:getChildByName("Image_1")
    if self.FileNode_1 then
        for _, candidate in ipairs({outerPanel, self.Image_12}) do
            if candidate and candidate.getChildByName then
                local dupFrame = candidate:getChildByName("Image_1")
                if dupFrame and dupFrame ~= innerBox then
                    dupFrame:setVisible(false)
                end
            end
        end
    end

    -- 统一规范内衬底框与列表区域，确保 TableView 与列表卡片四周留白对称且绝不溢出边框
    local panelFrame = innerBox or self.Image_1
    if panelFrame then
        panelFrame:setAnchorPoint(cc.p(0.5, 1.0))
        panelFrame:setContentSize(cc.size(frameW, 464))
        panelFrame:setPosition(toLocal(centerX, 550))
    end

    if self.listView then
        self.listView:removeAllItems()
        self.listView:hide()
        self.listView:setScrollBarEnabled(false)
        self.listView:setAnchorPoint(cc.p(0, 0))
        self.listView:setContentSize(cc.size(listW, 444))
        self.listView:setPosition(toLocal(leftEdge + 10, 96))
    end
    if self.item then
        self.item:setContentSize(cc.size(listW, 92))
        self.item:hide()
    end

    -- 工具栏行 (Y = 588)：左侧显示类型页签（积分场 / 房卡场 / 可选百人场），右侧「战绩码回看」对齐右缘
    self.btn_1:hide()
    local visibleTabs = {}
    if self.btn_2 then visibleTabs[#visibleTabs + 1] = self.btn_2 end
    if self.btn_3 then visibleTabs[#visibleTabs + 1] = self.btn_3 end
    if isShowBaiRen and self.btn_1 then
        self.btn_1:show()
        visibleTabs[#visibleTabs + 1] = self.btn_1
    end
    local tabW, tabH, tabGap = 148, 48, 12
    for idx, btn in ipairs(visibleTabs) do
        pcall(function() btn:ignoreContentAdaptWithSize(false) end)
        btn:setScale9Enabled(true)
        btn:setContentSize(cc.size(tabW, tabH))
        btn:setAnchorPoint(cc.p(0.5, 0.5))
        btn:setPosition(toLocal(leftEdge + (idx - 1) * (tabW + tabGap) + tabW / 2, 588))
        btn:setTitleFontName(theme.font)
        btn:setTitleFontSize(21)
    end

    if self.img_by_invitecode then
        pcall(function() self.img_by_invitecode:ignoreContentAdaptWithSize(false) end)
        self.img_by_invitecode:setScale9Enabled(true)
        self.img_by_invitecode:setContentSize(cc.size(168, 48))
        self.img_by_invitecode:setAnchorPoint(cc.p(0.5, 0.5))
        self.img_by_invitecode:setPosition(toLocal(rightEdge - 84, 588))
        if self.img_by_invitecode.txt_dec then
            self.img_by_invitecode.txt_dec:setVisible(false)
        else
            local dec = self.img_by_invitecode:getChildByName("txt_dec")
            if dec then dec:setVisible(false) end
        end
        popupSkin.button(self.img_by_invitecode, "accent", "pressed", "disabled", "战绩码回看")
        self.img_by_invitecode:setTitleFontSize(20)
    end

    -- 底部分页栏 (Y = 53)：左侧提示语 + 右侧上一页/页码/下一页统一基线
    if container and ccui and ccui.Text and ccui.Text.create then
        local hint = container:getChildByName("qiangyunRecordHint")
        if not hint then
            hint = ccui.Text:create("提示：点击单条战绩可查看每局详情", theme.font, 16)
            hint:setName("qiangyunRecordHint")
            container:addChild(hint, 20)
        end
        hint:setAnchorPoint(cc.p(0, 0.5))
        hint:setPosition(toLocal(leftEdge + 4, 53))
        popupSkin.readable(hint, theme.lightMuted)
    end
    if self.r_page then
        self.r_page:setPosition(toLocal(rightEdge - 21, 53))
    end
    if self.r_text then
        self.r_text:setPosition(toLocal(rightEdge - 86, 53))
        if self.r_text.setFontSize then self.r_text:setFontSize(22) end
        popupSkin.readable(self.r_text, theme.paper)
    end
    if self.l_page then
        self.l_page:setPosition(toLocal(rightEdge - 151, 53))
    end

    if self.txt_message then
        self.txt_message:setAnchorPoint(cc.p(0.5, 0.5))
        self.txt_message:setPosition(toLocal(centerX, 318))
        if self.txt_message.setFontSize then self.txt_message:setFontSize(24) end
        popupSkin.readable(self.txt_message, theme.lightMuted)
        self.txt_message:setString("暂无战绩，快去约上好友切磋一局吧")
    end

    self:createTableView()
    popupSkin.pager(self.l_page, self.r_page, self.curPage, self.tatolPage)
end

function RecordLayer:setBtns( isInit )
    if isInit == nil then isInit = true end
    for i=1,3 do
        local flag = i == self.type
        local btn = self["btn_"..i]
        require("hall.PopupSkin").tab(btn, flag)
        btn:setEnabled(not flag)
    end
    if isInit then
        self.AllHeHuoRenList = {}
        self.curPage = 1
        self.tatolPage = 1
        self.r_text:setString("1/1")
        if self.userList then self.userList:reloadData() end
        require("hall.PopupSkin").pager(self.l_page, self.r_page, 1, 1)
        self.txt_message:setString("正在加载战绩…")
        self.txt_message:show()
        self:getZJData()
    end
end

function RecordLayer:getZJData(page)
    page = page or 1
    local data = {}
    if self.type == type_bairen then
        data["XYUid"] = USER_INFO["uid"]
        data["searchId"] = self.searchId
        data["groupId"] = self.family_id
        data["currentPage"] = page
        data["pageSize"] = self.page_num
        data["type"] = 6
        data["interfaceType"] = "J"
        ReqMgr:request(EVENTNAME.SELECT_POINT_CHANGE_HISTORY, data, handler(self, self.resultZJ), {page = page, type = self.type})
    else
        data["XYUid"] = USER_INFO["uid"]
        data["currentPage"] = page
        data["pageSize"] = self.page_num
        data["type"] = self.type
        data["searchId"] = self.searchId
        data["interfaceType"] = "J"
        local fid = tonumber(self.family_id)
        if fid and fid > 0 then
            data["groupId"] = self.family_id
        end
        ReqMgr:request(EVENTNAME.QUERY_ACTIVITIES_RESULT, data, handler(self, self.resultZJ), {page = page, type = self.type})
    end
end

function RecordLayer:resultZJ( event )
    if tolua and tolua.isnull and tolua.isnull(self) then return end
    local netData = event.netData or {}
    local param = event.param or {}
    if param.type ~= nil and self.type ~= nil and param.type ~= self.type then return end
    local data = netData and netData.data
    local error = netData and netData.error
    if netData and tonumber(netData.returnCode) == 0 and type(data) == "table" then
        local count = tonumber(data.listCount) or 0
        if count >= 1 then
            self.txt_message:hide()
        else
            self.txt_message:setString("暂无战绩，快去约上好友切磋一局吧")
            self.txt_message:show()
        end
        self.tatolPage = math.max(1, math.ceil(count / self.page_num))
        self.curPage = (param and param.page) or 1
        self.AllHeHuoRenList = type(data.list) == "table" and data.list or {}
        self.userList:reloadData()
        self.r_text:setString(self.curPage.."/"..self.tatolPage)
        require("hall.PopupSkin").pager(self.l_page, self.r_page, self.curPage, self.tatolPage)
    else
        self.AllHeHuoRenList = {}
        if self.userList then self.userList:reloadData() end
        self.txt_message:setString((type(error) == "string" and error ~= "") and error or "战绩加载失败，请稍后重试")
        self.txt_message:show()
        require("hall.PopupSkin").pager(self.l_page, self.r_page, self.curPage, self.tatolPage)
    end
end

function RecordLayer:onClickItem( event )
    if event.name == "ended" then
        local target = event.target
        local activityId = target.id
        require("hall.record.RecordLayerInfo").new(activityId, nil,  nil, self.roleType):addTo(SCENENOW.scene)
    end
end

--test
function RecordLayer:createTableView()
    local listView = self.listView
    local size = listView:getContentSize()
    local lx, ly = readNodePos(listView)
    local anchor = listView:getAnchorPoint()
    local parent = listView:getParent() or self.root

    self.userList = cc.TableView:create(size)
    self.userList:setDirection(cc.SCROLLVIEW_DIRECTION_VERTICAL)
    self.userList:setVerticalFillOrder(cc.TABLEVIEW_FILL_TOPDOWN)
    self.userList:setAnchorPoint(anchor)
    self.userList:setPosition(lx, ly)
    self.userList:setDelegate()
    self.userList:addTo(parent, 99)
    self.userList:registerScriptHandler(handler(self, self.tableCellAtIndex), cc.TABLECELL_SIZE_AT_INDEX)
    self.userList:registerScriptHandler(handler(self, self.tableCellTouched), cc.TABLECELL_TOUCHED)
    self.userList:registerScriptHandler(handler(self, self.cellSizeForTable), cc.TABLECELL_SIZE_FOR_INDEX)
    self.userList:registerScriptHandler(handler(self, self.numberOfCellsInTableView), cc.NUMBER_OF_CELLS_IN_TABLEVIEW)
    self.userList:reloadData()
end

--test
function RecordLayer:tableCellAtIndex(view, idx)
    local cell = view:dequeueCell()
    local item = nil
    if nil == cell then
        cell = cc.TableViewCell:new()
        local node = self:createUser(self.AllHeHuoRenList[idx+1], idx + 1)
        node.item:setAnchorPoint(cc.p(0, 0))
        node.item:setPosition(cc.p(0, 4))
        cell:addChild(node)
    else
        local node = cell:getChildByName("ly")
        self:initCellInfo(node,self.AllHeHuoRenList[idx+1], idx + 1)
    end
	self.userList._getContentSize = self.userList:getContentSize()
    return cell
end

local function formatRecordTimestamp(ms)
    local n = tonumber(ms)
    if not n or n <= 0 then return "--" end
    return os.date("%Y-%m-%d %H:%M", math.floor(n / 1000))
end

function RecordLayer:initCellInfo(ly, data, index)
    local item = ly.item
    data = type(data) == "table" and data or {}
    local state = false
    local time_str = "--"
    local score = 0
    local theme = require("hall.Theme")
    local scoreColor = theme.paper

    -- 统一行高 92px 内各列坐标与字号，避免战绩码、游戏名与时间戳挤叠
    item:setContentSize(cc.size(1060, 92))
    if item.state then
        item.state:setPosition(52, 46)
        item.state:setScale(0.56)
    end
    if item.txt_score then
        item.txt_score:setAnchorPoint(cc.p(0.5, 0.5))
        item.txt_score:setPosition(174, 46)
        if item.txt_score.setFontSize then item.txt_score:setFontSize(28) end
    end
    if item.gameTypeStr then
        item.gameTypeStr:setAnchorPoint(cc.p(0, 0.5))
        item.gameTypeStr:setPosition(272, 46)
        if item.gameTypeStr.setFontSize then item.gameTypeStr:setFontSize(23) end
        item.gameTypeStr:setScale(1)
    end
    if item.roomIdStr then
        item.roomIdStr:setAnchorPoint(cc.p(0.5, 0.5))
        item.roomIdStr:setPosition(585, 46)
        if item.roomIdStr.setFontSize then item.roomIdStr:setFontSize(20) end
    end
    if item.tiemStr then
        item.tiemStr:setAnchorPoint(cc.p(0, 0.5))
        item.tiemStr:setPosition(742, 46)
        if item.tiemStr.setFontSize then item.tiemStr:setFontSize(20) end
    end
    if item.state_0 then
        item.state_0:setPosition(1024, 46)
        item.state_0:setScale(0.85)
    end

    if self.type == type_bairen then
        item.roomIdStr:hide()
        item.state_0:hide()
        score = (tonumber(data.changePoint) or 0) / 100
        time_str = formatRecordTimestamp(data.changeTime)
        local ok, remarkInfo = pcall(json.decode, data["remarkInfo"] or "{}")
        remarkInfo = ok and type(remarkInfo) == "table" and remarkInfo or {}
        item.gameTypeStr:setString(remarkInfo.gameName or "百人场")
    else
        time_str = formatRecordTimestamp(data.endDate)
        item.id = data.activityId
        item.level = data.level
        local ok, content = pcall(json.decode, data["content"] or "{}")
        content = ok and type(content) == "table" and content or {}
        item.gameTypeStr:setString(content.gameName or "牌局战绩")
        local roomCode = "战绩码："..tostring(content.roomNum or "-")
        if PURE_JAVA_HALL and tonumber(data.level)==302 and data.activityId and require("hall.ChipPurchase").showActivityIds() then
            roomCode = roomCode.."\n活动号："..data.activityId
        end
        item.roomIdStr:setString(roomCode)
        item.roomIdStr:show()
        item.state_0:show()
        local targetUid = (self.searchId ~= nil and tonumber(self.searchId)) or tonumber(USER_INFO and USER_INFO.uid)
        for k, userInfo in ipairs(content.userinfos or {}) do
            if targetUid ~= nil and tonumber(userInfo and userInfo.uid) == targetUid then
                score = (tonumber(userInfo.score) or 0) / 100
                break
            end
        end
    end

    if item.gameTypeStr and item.gameTypeStr.getContentSize then
        local gw = item.gameTypeStr:getContentSize().width
        if type(gw) == "number" and gw > 190 then
            item.gameTypeStr:setScale(190 / gw)
        end
    end

    if score >= 0 then
        scoreColor = theme.brass
        score = "+"..score
        state = true
    else
        scoreColor = cc.c3b(120, 224, 152)
    end
    item.tiemStr:setString(time_str)
    item.txt_score:setString(score)
    item.txt_score:setTextColor(cc.c4b(scoreColor.r, scoreColor.g, scoreColor.b, 255))
    local path = "hall/res/record/icon_1.png"
    if state then
         path = "hall/res/record/icon_2.png"
    end
    item.state:loadTexture(path)
end

--test
function RecordLayer:createUser(userItem, index)
    local item = self.item:clone()
    item:show()
    item:setName("item")
    item:setContentSize(cc.size(1060, 92))
   
    local width, height = self:cellSizeForTable()
    local ly = ccui.Layout:create()
    ly:setContentSize(cc.size(width,height))
    ly:setTouchEnabled(false)
    ly:addChild(item)
    ly:setName("ly")
    GameUtils.setNodeNameBindObj(ly)
    self:initCellInfo(ly, userItem, index)
    return ly
end

function RecordLayer:tableCellTouched(view, cell)
    local ly = cell and cell:getChildByName("ly")
    local target = ly and ly.item
    if not target then return end
    local activityId = target.id
    local level = target.level
	--娄底放炮罚不需要打开详细界面(统一结算的，没有单局详细信息)
	if self.type == type_bairen then
		return
	end
    require("hall.record.RecordLayerInfo").new(activityId, level, nil, self.roleType):addTo(SCENENOW.scene)
    dump(cell:getIdx())
end

function RecordLayer:cellSizeForTable()
    return 1060, 100
end

function RecordLayer:numberOfCellsInTableView()
    if not (self and self.AllHeHuoRenList) then return 0 end
    return #self.AllHeHuoRenList or 0
end

function RecordLayer:btn_r_page()
	local page = self.curPage + 1
	if page <= 0 or page > self.tatolPage or self.curPage == page then
		return
	end
	self:getZJData(page)
end

function RecordLayer:btn_l_page()
    local page = self.curPage - 1
	if page <= 0 or page > self.tatolPage or self.curPage == page then
		return
	end
	self:getZJData(page)
end

function RecordLayer:onClickType(event)
    local target = event.target
    self.type = target._type
    if self.type == 3 then
        dump()
    end
    self:setBtns()
    
end

function RecordLayer:onClickBtnReturn(event)
    self:removeSelf()
end

function RecordLayer:selectGameResultByInviteCode(event)
    dump('selectGameResultByInviteCode')
    local tip = "请输入战绩码:"
    local AddNumber = AddNumber.new(handler(self, self.addNumberCallback), {tip = tip})
    self:addChild(AddNumber,9999)
end

function RecordLayer:addNumberCallback(data)
    if tolua and tolua.isnull and tolua.isnull(self) then return end
    dump(data,'addNumberCallback----')
    local inviteCode = type(data) == "table" and tostring(data.strNumber or "") or ""
    if string.len(inviteCode) < 6 then
        viewMgr:showTip({text = "请输入有效的战绩码..."})
        return
    end
    if SCENENOW and SCENENOW.scene then
        require("hall.record.RecordLayerInfo").new(nil, nil, inviteCode, self.roleType):addTo(SCENENOW.scene)
    end
end

return RecordLayer
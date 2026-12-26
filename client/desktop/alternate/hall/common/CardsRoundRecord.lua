
local NewViewBaseLayer = require("hall.NewViewBaseLayer")
local CardsRoundRecord = class("CardsRoundRecord", NewViewBaseLayer)

function CardsRoundRecord:ctor( _data )
    local csbPath = "hall/res/commom/CardsRoundRecord/CardsRoundRecord.csb"
    CardsRoundRecord.super.ctor(self, csbPath)
    ccui.Helper:doLayout(self)
    self.curPage = 1
    self.tatolPage = 50
    self:enableMask(true)
    self:initUI()
    self:initEvent()
    self:setData(_data)
end

function CardsRoundRecord:initUI( )
    if self.item then self.item:hide() end
end

function CardsRoundRecord:initEvent( )
    if self.btn_l then self.btn_l:onClick(handler(self,self.btn_l_page), true) end
    if self.btn_r then self.btn_r:onClick(handler(self,self.btn_r_page), true) end
    if self.maskLayout then self.maskLayout:onClick(handler(self,self.btn_close)) end
end

function CardsRoundRecord:setHandler( handler )
    self.handler = handler
end

function CardsRoundRecord:setData( _data )
    if self.vw then self.vw:removeAllChildren() end
    if type(_data) ~= "table" then return end
    local results = type(_data.gameResult) == "table" and _data.gameResult or {}
    local number = #results
    local scale = self.item and self.item:getScale() or 1
    local vwsize = self.vw and self.vw:getContentSize() or cc.size(0, 0)
    local size = self.item and self.item:getContentSize() or cc.size(0, 0)
    local width = size.width * scale
    local oriX = vwsize.width / 2 - width * (number / 2) + width / 2
    local oriY = vwsize.height / 2

    if number > 0 and self.item and self.vw then
        for idx, data in ipairs(results) do
            if type(data) == "table" then
                local item = self.item:clone()
                GameUtils.setNodeNameBindObj(item)
                item:show()
                local x = oriX + width * (idx - 1)
                item:addTo(self.vw)
                item:setPosition(cc.p(x, oriY))

                if _data.gameName and _data.gameName == "paijiu" then
                    self:setItemForPaiJiu(item, data)
                else
                    self:setItem(item, data)
                end
            end
        end
    end

    self.curPage = tonumber(_data.resultIndex) or 1
    if self.txt_page then
        self.txt_page:setString(tostring(self.curPage))
    end
end

function CardsRoundRecord:setItem( item, data )
    if not item or type(data) ~= "table" then return end
    local headSize = item.head and item.head:getContentSize() or cc.size(64, 64)
    local value = (tonumber(data.changeChip) or 0) / 100
    local str = ""
    if item.score then
        if math.abs(value) > 1000 then
            item.score:setScale(0.7)
        end
        if value > 0 then
            str = "+" .. tostring(value)
            item.score:setFntFile("hall/res/commom/CardsRoundRecord/win_num.fnt")
        else
            str = tostring(value)
            item.score:setFntFile("hall/res/commom/CardsRoundRecord/lose_num.fnt")
        end
        item.score:setString(str)
    end
    if item.isZhuang then item.isZhuang:setVisible(tonumber(data.isZhuang) == 1) end
    if item.name then item.name:setString(tostring(data.nickName or "")) end
    if item.xiazhuScore then item.xiazhuScore:setString(tostring(data.xiazhu or "")) end
    if item.cardType and data.cardType then
        item.cardType:loadTexture(data.cardType, data.cardType_plist)
        item.cardType:ignoreContentAdaptWithSize(true)
    end

    local grabNum = tonumber(data.grab)
    local grabStr
    if grabNum == 0 then
        grabStr = "不抢"
    elseif grabNum == nil then
        grabStr = ""
    else
        grabStr = "X" .. tostring(grabNum)
    end
    if item.zhuangScore then item.zhuangScore:setString(grabStr) end

    if item.cardType and item.cardType.getWidth and item.getWidth then
        local cardScale = 1
        local cw = tonumber(item.cardType:getWidth()) or 0
        local iw = tonumber(item:getWidth()) or 0
        if cw > 0 and iw > 0 and cw > iw then
            cardScale = iw / cw
        end
        item.cardType:setScale(cardScale)
    end
    if item.head then
        require("hall.GameCommon"):getUserHead(data.smallPhoto, "", "", item.head, headSize.width, false, "", true)
    end

    local cards = type(data.cards) == "table" and data.cards or {}
    local number = #cards
    local firstCard = cards[1]
    if number == 0 or not firstCard or not item.cards_vw then return end

    local vwsize = item.cards_vw:getContentSize()
    local cardSize = firstCard:getContentSize()
    if (not cardSize or cardSize.width == 0 or cardSize.height == 0) and firstCard.getCardSize then
        cardSize = firstCard:getCardSize()
    end
    if not cardSize or not cardSize.height or cardSize.height <= 0 then return end

    local cardScale = vwsize.height / cardSize.height
    local width = cardSize.width * cardScale
    local oriX = width / 2
    local oriY = vwsize.height / 2
    local intervalW = (number > 1) and ((vwsize.width - width) / (number - 1)) or 0

    for idx, cardNode in ipairs(cards) do
        if cardNode then
            cardNode:addTo(item.cards_vw)
            cardNode:setScale(cardScale)
            cardNode:setAnchorPoint(cc.p(0.5, 0.5))
            if cardNode.font_pai_ then
                cardNode.font_pai_:setAnchorPoint(cc.p(0.5, 0.5))
            end
            local x = oriX + intervalW * (idx - 1)
            cardNode:setPosition(cc.p(x, oriY))
        end
    end
end

function CardsRoundRecord:setItemForPaiJiu( item, data )
    if not item or type(data) ~= "table" then return end
    local headSize = item.head and item.head:getContentSize() or cc.size(64, 64)
    local value = (tonumber(data.changeChip) or 0) / 100
    local str = ""
    if item.score then
        if math.abs(value) > 1000 then
            item.score:setScale(0.7)
        end
        if value > 0 then
            str = "+" .. tostring(value)
            item.score:setFntFile("hall/res/commom/CardsRoundRecord/win_num.fnt")
        else
            str = tostring(value)
            item.score:setFntFile("hall/res/commom/CardsRoundRecord/lose_num.fnt")
        end
        item.score:setString(str)
    end
    if item.isZhuang then item.isZhuang:setVisible(tonumber(data.isZhuang) == 1) end
    if item.name then item.name:setString(tostring(data.nickName or "")) end
    if item.xiazhuScore then item.xiazhuScore:setString(tostring(data.xiazhu or "")) end
    if item.cardType then item.cardType:setVisible(false) end

    local grabVal = tonumber(data.grab) or 0
    if item.zhuangScore then
        item.zhuangScore:setString(grabVal == 0 and "不抢" or ("X" .. tostring(grabVal)))
        item.zhuangScore:setVisible(false)
    end

    if item.head then
        require("hall.GameCommon"):getUserHead(data.smallPhoto, "", "", item.head, headSize.width, false, "", true)
    end

    local cardNode = data.cardNode
    if not cardNode or not item.cards_vw then return end
    cardNode:addTo(item.cards_vw)
    cardNode:setPosition(10, -10)
end

function CardsRoundRecord:btn_r_page()
    local cur = tonumber(self.curPage) or 1
    local total = tonumber(self.tatolPage) or 50
    local page = cur + 1
    if page <= 0 or page > total or cur == page then
        return
    end
    if self.handler then
        self.handler(page)
    end
end

function CardsRoundRecord:btn_l_page()
    local cur = tonumber(self.curPage) or 1
    local total = tonumber(self.tatolPage) or 50
    local page = cur - 1
    if page <= 0 or page > total or cur == page then
        return
    end
    if self.handler then
        self.handler(page)
    end
end

function CardsRoundRecord:btn_close()
    self:removeSelf()
end

return CardsRoundRecord

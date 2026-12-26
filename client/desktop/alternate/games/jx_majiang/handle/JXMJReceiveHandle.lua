local function _w40SafeJsonDecode(raw, ...)
    if type(raw) == "table" then return raw end
    if type(raw) ~= "string" or raw == "" then return nil end
    local ok, parsed = pcall(json.decode, raw, ...)
    return ok and parsed or nil
end
local function _w40SafeJsonDecodeTable(raw, ...)
    local t = _w40SafeJsonDecode(raw, ...)
    return type(t) == "table" and t or {}
end


-- --加载麻将设置类（麻将公共方法类）
-- require("majiang.setting_help")

--加载框架初始化类
require("framework.init")

local GamePlaneOperator = require(TpackageName..".operator.GamePlaneOperator")

local cardUtils = require(TpackageName..".utils.cardUtils")

--加载大厅请求处理
local hallHandle = require("hall.HallHandle")

local voiceUtils = require(TpackageName..".utils.VoiceUtils")

--大厅套接字请求类
local hallPa = require("hall.HALL_PROTOCOL")

--麻将套接字请求类
local PROTOCOL = import(TpackageName..".handle.JXMJProtocol")
setmetatable(PROTOCOL, {
		__index=hallPa
	})

local sendHandle = require(TpackageName..".handle.JXMJSendHandle")

--定义麻将游戏处理类
local JXMJReceiveHandle = class("JXMJReceiveHandle",hallHandle)

local aniUtils = require(TpackageName..".utils.AniUtils")

--定义登录超时时间
local LOGIN_OUT_TIMER = 20

--定义麻将游戏界面名称
local run_scene_name = TpackageName..".gameScene"

--扣除台费百分数
local percent_base = 0.20

local item_ly_list = {}

local liujuFlag = true

local LocaArrayByPlayerType = {}

local is_End = false

local tbErrorCode = {
    [0] = "成功创建新连接",
    [1] = "无效的操作",
    [10] = "游戏进行中",
    [11] = "无效的座位",
    [12] = "您已经准备过了",
    [13] = "请先准备",
    [14] = "您已经坐下",
    [15] = "您已经站起",
    [16] = "请先坐下",
    [17] = "不存在的用户",
    [18] = "要求携带钻石不足",
    [19] = "已经购买过奖池",
    [20] = "桌子状态不正确",
    [21] = "值超出范围",
    [22] = "要求携带积分不足",
    [100] = "战绩不存在",

}

local loginErrorCode = {
    [3] = "玩家密匙错误",
    [4] = "数据库连接错误",
    [5] = "无此房间",
    [7] = "房间已满人",
    [8] = "没有多余座位",
    [9] = "金币不足",
    [11] = "未知错误",
    [12] = "相同IP",
    [13] = "钱太多",
    [14] = "缓存错误",
    [15] = "VIP错误",
    [16] = "密码错误",
    [17] = "要求携带不满足",
    [18] = "组局已开始",
    [19] = "积分不足",
}



function JXMJReceiveHandle:ctor()

	JXMJReceiveHandle.super.ctor(self);

	--定义麻将游戏请求
	local  func_ = {

		--用户自己退出成功
        [PROTOCOL.SVR_QUICK_SUC] = {handler(self, JXMJReceiveHandle.SVR_QUICK_SUC)},
        --广播用户准备
        [PROTOCOL.SVR_USER_READY_BROADCAST] = {handler(self, JXMJReceiveHandle.SVR_USER_READY_BROADCAST)},
        --登陆房间广播
        [PROTOCOL.SVR_LOGIN_ROOM_BROADCAST] = {handler(self, JXMJReceiveHandle.SVR_LOGIN_ROOM_BROADCAST)},
        --广播玩家退出返回
        [PROTOCOL.SVR_QUIT_ROOM] = {handler(self, JXMJReceiveHandle.SVR_QUIT_ROOM)},
        --发牌
        [PROTOCOL.SVR_SEND_USER_CARD] = {handler(self, JXMJReceiveHandle.SVR_SEND_USER_CARD)},
        --开始选择缺一门
        [PROTOCOL.SVR_START_QUE_CHOICE] = {handler(self, JXMJReceiveHandle.SVR_START_QUE_CHOICE)},
        --广播缺一门选择
        [PROTOCOL.SVR_BROADCAST_QUE] = {handler(self, JXMJReceiveHandle.SVR_BROADCAST_QUE)},
        --当前抓牌用户广播
        [PROTOCOL.SVR_PLAYING_UID_BROADCAST] = {handler(self, JXMJReceiveHandle.SVR_PLAYING_UID_BROADCAST)},
        --广播用户出牌
        [PROTOCOL.SVR_SEND_MAJIANG_BROADCAST] = {handler(self, JXMJReceiveHandle.SVR_SEND_MAJIANG_BROADCAST)},
        --svr通知我抓的牌
        [PROTOCOL.SVR_OWN_CATCH_BROADCAST] = {handler(self, JXMJReceiveHandle.SVR_OWN_CATCH_BROADCAST)},
        --广播用户进行了什么操作
        [PROTOCOL.SVR_PLAYER_USER_BROADCAST] = {handler(self, JXMJReceiveHandle.SVR_PLAYER_USER_BROADCAST)},
        --广播胡
    	[PROTOCOL.SVR_HUPAI_BROADCAST]       = {handler(self, JXMJReceiveHandle.SVR_HUPAI_BROADCAST)},
    	--结算
    	[PROTOCOL.SVR_ENDDING_BROADCAST] = {handler(self, JXMJReceiveHandle.SVR_ENDDING_BROADCAST)},
    	--请求托管
    	[PROTOCOL.SVR_ROBOT] = {handler(self, JXMJReceiveHandle.SVR_ROBOT)},
    	--出牌错误返回
    	-- [PROTOCOL.SVR_CHUPAI_ERROR] = {handler(self, JXMJReceiveHandle.SVR_CHUPAI_ERROR)},
    	--海底牌 SVR_HAIDI_CARD
    	-- [PROTOCOL.SVR_HAIDI_CARD] = {handler(self, JXMJReceiveHandle.SVR_HAIDI_CARD)},
    	--亮倒提示
    	-- [PROTOCOL.SVR_LIANGDAO_REMAID] = {handler(self, JXMJReceiveHandle.SVR_LIANGDAO_REMAID)},
    	[PROTOCOL.SVR_MSG_FACE]={handler(self, JXMJReceiveHandle.SVR_MSG_FACE)},

    	[PROTOCOL.BROADCAST_USER_IP]={handler(self, JXMJReceiveHandle.BROADCAST_USER_IP)},

    	-- [PROTOCOL.SVR_HUIPAI]={handler(self, JXMJReceiveHandle.SVR_HUIPAI)},

    	-- [PROTOCOL.SVR_JIAPIAO]={handler(self, JXMJReceiveHandle.SVR_JIAPIAO)},
    	-- [PROTOCOL.SVR_JIAPIAO_BROADCAST]={handler(self, JXMJReceiveHandle.SVR_JIAPIAO_BROADCAST)},

    	--获取房间id结果
    	--[PROTOCOL.SVR_GET_ROOM_OK]     = {handler(self, JXMJReceiveHandle.SVR_GET_ROOM_OK)},
    	--登陆房间返回
        [PROTOCOL.SVR_LOGIN_ROOM]      = {handler(self, JXMJReceiveHandle.SVR_LOGIN_ROOM)},
        --登陆错误
     	[PROTOCOL.SVR_ERROR]      = {handler(self, JXMJReceiveHandle.SVR_ERROR)},
     	--用户重新登录普通房间的消息返回（4105(10进制s)）
     	[PROTOCOL.SVR_REGET_ROOM]      = {handler(self, JXMJReceiveHandle.SVR_REGET_ROOM)},--重登
     	--服务器告知客户端可以进行的操作
     	[PROTOCOL.SVR_NORMAL_OPERATE]      = {handler(self, JXMJReceiveHandle.SVR_NORMAL_OPERATE)},--广播可以进行的操作
     	--服务器告知客户端游戏结束
     	[PROTOCOL.SVR_GAME_OVER]      = {handler(self, JXMJReceiveHandle.SVR_GAME_OVER)},
     	--广播刮风下雨（返回）杠
     	[PROTOCOL.SVR_GUFENG_XIAYU]      = {handler(self, JXMJReceiveHandle.SVR_GUFENG_XIAYU)},

     	--用户聊天消息
     	[PROTOCOL.CHAT_MSG]      = {handler(self, JXMJReceiveHandle.CHAT_MSG)},

     	--组局
     	--请求获取筹码返回
     	[PROTOCOL.SVR_GET_CHIP]     = {handler(self, JXMJReceiveHandle.SVR_GET_CHIP)},
     	--请求兑换筹码返回
     	[PROTOCOL.SVR_CHANGE_CHIP]     = {handler(self, JXMJReceiveHandle.SVR_CHANGE_CHIP)},
     	--组局时长
     	[PROTOCOL.SVR_GROUP_TIME]     = {handler(self, JXMJReceiveHandle.SVR_GROUP_TIME)},
     	--组局排行榜
     	[PROTOCOL.SVR_GROUP_BILLBOARD]     = {handler(self, JXMJReceiveHandle.SVR_GROUP_BILLBOARD)},
     	--组局历史记录
     	[PROTOCOL.SVR_GET_HISTORY]     = {handler(self, JXMJReceiveHandle.SVR_GET_HISTORY)},
     	--漫游
     	-- [PROTOCOL.SVR_MANYOU] = {handler(self, JXMJReceiveHandle.SVR_MANYOU)},

     	--没有此房间，解散房间失败
     	[PROTOCOL.G2H_CMD_DISSOLVE_FAILED]     = {handler(self, JXMJReceiveHandle.G2H_CMD_DISSOLVE_FAILED)},
     	--广播桌子用户请求解散组局
     	[PROTOCOL.SERVER_BROADCAST_REQUEST_DISSOLVE_GROUP]     = {handler(self, JXMJReceiveHandle.SERVER_BROADCAST_REQUEST_DISSOLVE_GROUP)},
     	--广播当前组局解散情况
     	[PROTOCOL.G2H_CMD_REFRESH_DISSOLVE_LIST]     = {handler(self, JXMJReceiveHandle.G2H_CMD_REFRESH_DISSOLVE_LIST)},
     	--广播桌子用户成功解散组局
     	[PROTOCOL.SERVER_BROADCAST_DISSOLVE_GROUP]     = {handler(self, JXMJReceiveHandle.SERVER_BROADCAST_DISSOLVE_GROUP)},
     	--广播桌子用户解散组局 ，解散组局失败
     	[PROTOCOL.SERVER_BROADCAST_FORBIT_DISSOLVE_GROUP]     = {handler(self, JXMJReceiveHandle.SERVER_BROADCAST_FORBIT_DISSOLVE_GROUP)},

     	--换牌
     	--服务器告诉客户端，可以换牌
     	[PROTOCOL.SERVER_COMMAND_NEED_CHANGE_CARD]     = {handler(self, JXMJReceiveHandle.SERVER_COMMAND_NEED_CHANGE_CARD)},
     	--//服务器广播换牌的结果 zsw
     	[PROTOCOL.SERVER_COMMAND_CHANGE_CARD_RESULT]     = {handler(self, JXMJReceiveHandle.SERVER_COMMAND_CHANGE_CARD_RESULT)},

        --录音
        [PROTOCOL.SERVER_CMD_MESSAGE] = {handler(self, JXMJReceiveHandle.SERVER_CMD_MESSAGE)},
        --接收服务器发来的距离
        [PROTOCOL.SERVER_CMD_FORWARD_MESSAGE] = {handler(self, JXMJReceiveHandle.SERVER_CMD_FORWARD_MESSAGE)},

     	--比赛场相关
     	--用户请求进入比赛场的返回值
     	[PROTOCOL.s2c_JOIN_MATCH_RETURN]     = {handler(self, JXMJReceiveHandle.s2c_JOIN_MATCH_RETURN)},
     	--进入比赛失败
     	[PROTOCOL.s2c_JOIN_MATCH_FAIL]     = {handler(self, JXMJReceiveHandle.s2c_JOIN_MATCH_FAIL)},
     	-- 进入比赛成功
		[PROTOCOL.s2c_JOIN_MATCH_SUCCESS]     = {handler(self, JXMJReceiveHandle.s2c_JOIN_MATCH_SUCCESS)},
		--同时，已经报名的玩家会收到其他玩家进入的消息
     	[PROTOCOL.s2c_OTHER_PEOPLE_JOINT_IN]     = {handler(self, JXMJReceiveHandle.s2c_OTHER_PEOPLE_JOINT_IN)},
     	--返回退出比赛结果
     	[PROTOCOL.s2c_QUIT_MATCH_RETURN]     = {handler(self, JXMJReceiveHandle.s2c_QUIT_MATCH_RETURN)},
     	--比赛开始逻辑0x7104//牌局，开始发送其他玩家信息
     	[PROTOCOL.s2c_GAME_BEGIN_LOGIC]     = {handler(self, JXMJReceiveHandle.s2c_GAME_BEGIN_LOGIC)},
     	--每轮打完之后 会给玩家发送比赛状态信息0x7106
     	[PROTOCOL.s2c_GAME_STATE_MSG]     = {handler(self, JXMJReceiveHandle.s2c_GAME_STATE_MSG)},
     	-- 比赛的过程中会收到比赛的排名信息  0x7114
     	[PROTOCOL.s2c_PAI_MING_MSG]     = {handler(self, JXMJReceiveHandle.s2c_PAI_MING_MSG)},
     	--发送用户重连回比赛开赛后的等待界面
     	-- [PROTOCOL.s2c_SVR_MATCH_WAIT]     = {handler(self, JXMJReceiveHandle.s2c_SVR_MATCH_WAIT)},
     	--用户重新登录比赛场房间的消息返回
     	-- [PROTOCOL.s2c_SVR_REGET_MATCH_ROOM] = {handler(self, JXMJReceiveHandle.s2c_SVR_REGET_MATCH_ROOM)},
        --错误提示5001
        [PROTOCOL.BROADCAST_ERROR_TIPS] = {handler(self, JXMJReceiveHandle.BROADCAST_ERROR_TIPS)},

        --4800扣台费协议
        [PROTOCOL.BROADCAST_CHANGE_COINS] = {handler(self, JXMJReceiveHandle.BROADCAST_CHANGE_COINS)},

        --111 广播玩家充值
        [PROTOCOL.SVR_CHARGE_BROADCAST]       = {handler(self, JXMJReceiveHandle.SVR_CHARGE_BROADCAST)},
        -- 1108
        [PROTOCOL.SERVER_SEND_LAST_RECORD] = {handler(self, JXMJReceiveHandle.SERVER_SEND_LAST_RECORD)},
        --广播其他用户坐下（金币场） 1031
        [PROTOCOL.BROADCAST_USER_SIT_DOWN] = {handler(self, JXMJReceiveHandle.BROADCAST_USER_SIT_DOWN)},
        --广播用户站起 1032
        [PROTOCOL.BROADCAST_USER_STAND_UP] = {handler(self, JXMJReceiveHandle.BROADCAST_USER_STAND_UP)},
        --1033
        [PROTOCOL.BROADCAST_USER_QUIT_ROOM] = {handler(self, JXMJReceiveHandle.BROADCAST_USER_QUIT_ROOM)},

        [PROTOCOL.SVR_REQ_TEST_CARDS]={handler(self, JXMJReceiveHandle.SVR_REQ_TEST_CARDS)},
        [PROTOCOL.SVR_TEST_CARD]={handler(self, JXMJReceiveHandle.SVR_TEST_CARD)},

         --开始选漂
        [PROTOCOL.BROADCAST_BEGIN_CHOSE_PIAO]={handler(self, JXMJReceiveHandle.BROADCAST_BEGIN_CHOSE_PIAO)},

        --玩家选漂的结果
        [PROTOCOL.BROADCAST_CHOSE_PIAO_RESULT]={handler(self, JXMJReceiveHandle.BROADCAST_CHOSE_PIAO_RESULT)},

        [PROTOCOL.SVR_REFRESH_HAND_CARD]={handler(self, JXMJReceiveHandle.SVR_REFRESH_HAND_CARD)},

        [PROTOCOL.BROADCAST_SHAIZI]={handler(self, JXMJReceiveHandle.BROADCAST_SHAIZI)},

        [PROTOCOL.BROADCAST_CHOICE_GENDA]={handler(self, JXMJReceiveHandle.BROADCAST_CHOICE_GENDA)},

        [PROTOCOL.BROADCAST_GENDA_RESULT]={handler(self, JXMJReceiveHandle.BROADCAST_GENDA_RESULT)},

        [PROTOCOL.SVR_OWN_CATCH_BROADCAST_AFTER_GENDA]={handler(self, JXMJReceiveHandle.SVR_OWN_CATCH_BROADCAST_AFTER_GENDA)},

        [PROTOCOL.SVR_PLAYING_UID_BROADCAST_AFTER_GENDA]={handler(self, JXMJReceiveHandle.SVR_PLAYING_UID_BROADCAST_AFTER_GENDA)},

        [PROTOCOL.SVR_BROADCAST_BAIDA_CARD]={handler(self, JXMJReceiveHandle.SVR_BROADCAST_BAIDA_CARD)},
        
        --接收服务器放回的指定用户信息pack168
        -- [PROTOCOL.SERVER_CMD_HALL_GET_MESSAGE] = {handler(self, JXMJReceiveHandle.SERVER_CMD_HALL_GET_MESSAGE)},
    }
    table.merge(self.func_, func_)

end

function JXMJReceiveHandle:SERVER_SEND_LAST_RECORD(pack)
    dump(pack, "--------- 2016, 查看上局战绩")
    if pack then
        isShowRecord = true
        require(TpackageName..".RoundEndingLayer"):showZhuaniao(pack, false)
    end
end


--5001
function JXMJReceiveHandle:BROADCAST_ERROR_TIPS(pack)

    dump(pack, "-----返回错误提示5001-----")

    local errorCode = pack.errorCode
    if tbErrorCode[errorCode] then

        if errorCode == 18 then
            -- local sure_fuc = function ()
            --     require("hall.BuyRoomCard.BuyRoomCardScene"):showScene(isNotShowBuyCard, 1)
            -- end
            -- require("hall.GameTips"):showTips("提示", "", 3, tbErrorCode[errorCode], "", sure_fuc)
            require("hall.GameTips"):showTips("提示", "", 2, "有玩家积分不足，已解散！")
        else
            require("hall.GameTips"):showTips("提示", "", 3, tbErrorCode[errorCode])
        end
    else
        require("hall.GameTips"):showTips("提示", "", 3, "未知的错误")
    end
end

function JXMJReceiveHandle:showExpression(msg)
    local uid_from = tonumber(msg["uid_from"]) or 1
    local uid_to = tonumber(msg["uid_to"]) or 1
    local expressionType = tonumber(msg["expressionType"]) or 1

    local positionTable_BySeatId = JXMJ_ROOM.positionTable
    ------------------------------------------------------------------------------------
    local from_x = positionTable_BySeatId[uid_from ].x
    local from_y = positionTable_BySeatId[uid_from ].y

    local to_x   = positionTable_BySeatId[uid_to ].x
    local to_y   = positionTable_BySeatId[uid_to ].y
    require("hall.view.animView.animView"):ShowAnimationByPosition(from_x, from_y, to_x, to_y, expressionType)
end

function JXMJReceiveHandle:showTextMessage(pack)

    local s = SCENENOW["scene"]:getChildByName("faceUI")
    local seatId = JXMJ_SEAT_TABLE[pack.uid ]
    local sex = 1
    if pack.uid == USER_INFO["uid"] then
        sex = JXMJ_MY_USERINFO.sex
    else
        sex = JXMJ_USERINFO_TABLE[seatId ].sex or 0
    end

    local playerType = cardUtils:getPlayerType(seatId)
    local node_head = GamePlaneOperator:getHeadNode(playerType)

    s:showGetText(pack.uid, pack.textMessage, tonumber(sex), node_head, false)
end

--接收服务器返回的组局信息
function JXMJReceiveHandle:SERVER_CMD_MESSAGE(pack)

    if bm.isInGame == false then
        return
    end

    local msg = _w40SafeJsonDecode(pack.msg)
    dump(msg, "-----NiuniuroomHandle 接收服务器返回的组局信息-----")
    if msg ~= nil then
        local msgType = msg.msgType
        if msgType ~= nil and msgType ~= "" then
			if msgType == "expression" then   --表情
                self:showExpression(msg)
			elseif msgType == "text" then
                self:showTextMessage(msg)
            elseif msgType == "emoji" then
                local emojiPack = {}
                emojiPack["uid"] = msg.uid
                emojiPack["type"] = msg.type
				self:SVR_MSG_FACE(emojiPack)
			elseif  msgType == "EmojiArmatureView" then   --文字聊天
                self:SVR_MSG_EMOJI_ARMATURE(msg)
           end

            if device.platform == "ios" then

                if msgType == "voice" then
                    dump("voice", "-----接收服务器返回的组局信息-----")

                     --require("hall.view.voicePlayView.voiceListView"):addVoiceMsg(msg.url, msg.uid, msg.voiceTime)
					require("hall.view.voicePlayView.voicePlayView"):showView(msg.uid, msg.voiceTime)
					--通知本地播放录音

                    --通知本地播放录音
                     local arr = {}
                     arr["url"] = msg.url
                     cct.getDateForApp("playVoice", arr, "V")

                elseif msgType == "video" then
                    dump("video", "-----接收服务器返回的组局信息-----")

                    local arr = {}
                    arr["url"] = msg.url
                    cct.getDateForApp("playVideo", arr, "V")

                end

            elseif device.platform == "android" then


                if msgType == "voice" then
                    dump("voice", "-----接收服务器返回的组局信息-----")

                    --require("hall.view.voicePlayView.voiceListView"):addVoiceMsg(msg.url, msg.uid, msg.voiceTime)
					require("hall.view.voicePlayView.voicePlayView"):showView(msg.uid, msg.voiceTime)
                    --通知本地播放录音

                     local data = {}
                     data["url"] = msg.url

                     local arr = {}
                     table.insert(arr, json.encode(data))
                     cct.getDateForApp("playVoice", arr, "V")

                elseif msgType == "video" then
                    dump("video", "-----接收服务器返回的组局信息-----")

                    local data = {}
                    data["url"] = msg.url

                    local arr = {}
                    table.insert(arr, json.encode(data))
                    cct.getDateForApp("playVideo", arr, "V")

                end

            end

        end
    end

end

function JXMJReceiveHandle:SVR_MSG_EMOJI_ARMATURE(pack)
    local EmojiArmatureView = SCENENOW.scene:getChildByName("EmojiArmatureView")
    if not EmojiArmatureView then
        return
    end
    local from_id = pack.uid
    local to_uid = pack.to_uid
    local emojiType = pack.type
    local toPos = JXMJ_ROOM.positionTable[to_uid]
    local fromPos = JXMJ_ROOM.positionTable[from_id]
	
    EmojiArmatureView:showAnimi(toPos, fromPos, emojiType)
end

--接收服务器发来的距离数据
function JXMJReceiveHandle:SERVER_CMD_FORWARD_MESSAGE(pack)

    dump(pack,"-------距离数据---------")

    local msgList = pack.msgList
    --存放距离数据的数组

    local LocaArrayByPlayerType = {}

    for k,v in pairs(msgList) do
    	if v ~= nil and v ~= "" then
    		local msg = _w40SafeJsonDecode(v)
            if msg ~= nil then
                if msg.uid ~= nil then
                    if JXMJ_SEAT_TABLE and next(JXMJ_SEAT_TABLE)~=nil then
                    local seatId = JXMJ_SEAT_TABLE[msg.uid] or 1
                    local playerType = cardUtils:getPlayerType(seatId)
                    LocaArrayByPlayerType[playerType] = {[1] = tonumber(msg.longitude) ,[2] = tonumber(msg.latitude)}
                    end
                    require("hall.view.userInfoView.userInfoView"):upDateUserInfo(msg.uid,msg)

                end
            end
    	end
    end

    --[[if #LocaArrayByPlayerType>JX_PLAYER_COUNT-1 then
       if JXMJ_GAME_STATUS ~= 1 then
         GamePlaneOperator:showDistance(LocaArrayByPlayerType,true)
       else
         GamePlaneOperator:showDistance(LocaArrayByPlayerType,false)
       end
    end--]]

end

--会牌协议
function JXMJReceiveHandle:SVR_HUIPAI(pack)

	HUIPAI=pack.PrivateHuipai or {}
    local PublicHuipai=pack.Huipai
    table.insert(HUIPAI,PublicHuipai)

    GamePlaneOperator:HuiPai(CARD_PLAYERTYPE_MY,pack.Huipai)
end

--加注协议
function JXMJReceiveHandle:SVR_JIAPIAO(pack)

	local scenes  = SCENENOW['scene']

	if SCENENOW["name"] ~= run_scene_name then
		return
	end

	scenes:hideCloseRoomButton()
	scenes:ShowSettingButton()
	scenes:hideShareButton()

	GamePlaneOperator:showCenterPlane()

	GamePlaneOperator:showJiapiaoPlane(true)
end

--加注协议
function JXMJReceiveHandle:SVR_JIAPIAO_BROADCAST(pack)
	local playerType = cardUtils:getPlayerType(pack.seatId)
	GamePlaneOperator:showPiaoImg(playerType, pack.jiapiao, true)
	GamePlaneOperator:showPiaoPlane(playerType, pack.jiapiao, true)
end

--广播用户IP
function JXMJReceiveHandle:BROADCAST_USER_IP(pack)

    dump(pack,"-------广播用户IP---------")
	 local playeripdata = pack.playeripdata or {}
     local new_ip_table={}
    for _,ip_data in pairs(playeripdata) do
      local ip_ = ip_data.ip or ""
      local uid_ = ip_data.uid or 0
      if uid_ ~= 0 then
        local seatId = JXMJ_SEAT_TABLE[uid_ ]
        new_ip_table[uid_] = ip_
	    if seatId then
	        --todo

	        if JXMJ_USERINFO_TABLE[seatId ] then
	            --todo
	            JXMJ_USERINFO_TABLE[seatId ].ip = ip_


	        end
	    end
      end
    end

    			local myIp = ""

	            if JXMJ_MY_USERINFO.seat_id and JXMJ_USERINFO_TABLE[JXMJ_MY_USERINFO.seat_id ] then
	            	--todo
	            	myIp = JXMJ_USERINFO_TABLE[JXMJ_MY_USERINFO.seat_id ].ip
	            end


	            local ipTable = {}
	            for k,v in pairs(JXMJ_USERINFO_TABLE) do
	            	if v.ip and v.ip ~= myIp and v.ip~="" then
	            		--todo
	            		if not ipTable[v.ip] then
	            			--todo
	            			ipTable[v.ip] = {}
	            		end
	            		table.insert(ipTable[v.ip], v.nick)
	            	end
	            end

	            local msg = ""
	            for k,v in pairs(ipTable) do
	            	if table.getn(v) > 1 then
	            		--todo
	            		for i=1,table.getn(v) do
	            			msg = msg .. v[i] .. " "
	            		end
	            	end
	            end

                if  JXMJ_ROUND and JXMJ_ROUND < 2  then    --重连时GDMJ_ROUND也会重置，所以自己重连时也会生效

    	            if msg ~= "" then
    	            	--todo
    	            	require("hall.GameCommon"):showAlert(false, "提示：" .. msg .. "ip地址相同，谨防作弊", 300)
    	            	require("hall.GameCommon"):showAlert(true, "提示：" .. msg .. "ip地址相同，谨防作弊", 300)
    	            end


                    local ip = new_ip_table[USER_INFO["uid"] ] or ""
                    sendHandle:CLIENT_CMD_FORWARD_MESSAGE(ip)

                end


end

--表情协议
function JXMJReceiveHandle:SVR_MSG_FACE(pack)
	if SCENENOW["name"] == run_scene_name then
		local seatId = JXMJ_SEAT_TABLE[pack.uid ] or 0

		local sex = 1

        if  JXMJ_USERINFO_TABLE[seatId ] then
            sex = JXMJ_USERINFO_TABLE[seatId ].sex
        end

		local playerType = cardUtils:getPlayerType(seatId)

		local isLeft = false
		if playerType == CARD_PLAYERTYPE_RIGHT then
			--todo
			isLeft = true
		end

		local node_head = GamePlaneOperator:getHeadNode(playerType)

        SCENENOW["scene"]:SVR_MSG_FACE(pack.uid, pack.type, sex, node_head, isLeft)
    end
end

--海底牌
function JXMJReceiveHandle:SVR_HAIDI_CARD(pack)
	JXMJ_REMAIN_CARDS_COUNT = 0
	GamePlaneOperator:showRemainCardsCount()
	manyouPlaneOperator:show(pack.card, pack.uid)
end

function JXMJReceiveHandle:SVR_LIANGDAO_REMAID(pack)
	JXMJ_ROOM.dianpao_card = pack.card

	local desc = "不能点炮，请重新出牌\n\n"

	desc = desc .. "接炮的玩家："

	for k,v in pairs(pack.winSeats) do
		desc = desc .. JXMJ_USERINFO_TABLE[v ].nick .. "  "
	end

	require("hall.GameCommon"):showAlert(true, desc, 300)

	D3_CHUPAI = 1
end

--出牌错误返回
function JXMJReceiveHandle:SVR_CHUPAI_ERROR(pack)
	local errorCode = pack.errorCode

	if errorCode == 1 then
		--todo
		D3_CHUPAI = 1
	elseif errorCode == 2 then
		D3_CHUPAI = 1
		require("hall.GameCommon"):showAlert(true, "正在等待自己或者其他玩家操作", 200)
	elseif errorCode == 3 then
		D3_CHUPAI = 0
	elseif errorCode == 4 then
		D3_CHUPAI = 1
	end
end

--获取玩家显示的位置号 0自己，1左边玩家，2对家，3右边玩家
function JXMJReceiveHandle:getIndex(uid)

	if tonumber(uid) == tonumber(USER_INFO["uid"]) then
		return 0
	end
	local other_seat  = JXMJ_ROOM.User[uid]
	--dump( JXMJ_ROOM.User, " JXMJ_ROOM.User")

	--print(other_seat,bm.User.Seat,"2")
	local other_index = other_seat - bm.User.Seat
	if other_index < 0 then
		other_index = other_index + 4
	end
	--print(other_index,"3")

	if other_index == 1 then
    	other_index = 3
    elseif other_index == 3 then
    	other_index = 1
    end

	return other_index
end

--漫游
function JXMJReceiveHandle:SVR_MANYOU(pack)
	manyouPlaneOperator:show()
end

--显示倒计时器
function JXMJReceiveHandle:showTimer(uid,time)

	local scenes = SCENENOW['scene']

	if SCENENOW['name'] ~= run_scene_name then
		return
	end

	--设置显示计时器
	scenes:show_timer_visible(true)

	--初始化计时器
	scenes:init_clock()

	if JXMJ_ROOM.timerid then
		bm.SchedulerPool:clear(JXMJ_ROOM.timerid)
	end

	local index = self:getIndex(uid)
	scenes:show_timer_index(index)
	JXMJ_ROOM.timer   = time
	self.timecount_ = 0
	JXMJ_ROOM.timerid = nil

	JXMJ_ROOM.timerid = bm.SchedulerPool:loopCall(function()

		self.timecount_ = self.timecount_ + 1

		if JXMJ_ROOM.timer and self.timecount_ % 5 == 0 then
			JXMJ_ROOM.timer  = JXMJ_ROOM.timer - 1
		end

		if JXMJ_ROOM.timer and JXMJ_ROOM.timer >= 0 and JXMJ_ROOM.timer <= 9 then
			local scenes  = SCENENOW['scene']
			if SCENENOW['name'] == run_scene_name and scenes.show_timer_num then
				--显示时间数字
				scenes:show_timer_num(JXMJ_ROOM.timer)
				--
				scenes:showClock(index,JXMJ_ROOM.timer,true)
			end
		end

		return true

	end,0.2)
end

--清理界面
function JXMJReceiveHandle:clearUserView(index)

	--dump(index, "-----清理界面-----")

	-- local index   = self:getIndex(uid)
	local scenes  = SCENENOW['scene']

	if SCENENOW["name"] ~= run_scene_name then
		return
	end

	if index == 0 then
		local node = scenes._scene:getChildByName("layer_card"):getChildByName("owncard")
		if node then
			node:removeSelf()
		end

		local node = scenes:getChildByName("play_info")
		if node then
			node:removeSelf()
		end


	else
		local node = scenes._scene:getChildByName("layer_card"):getChildByName("othercard"..index)
		if node then
			node:removeSelf()
		end

		local node = scenes:getChildByName("play_info"..index)
		if node then
			node:removeSelf()
		end
	end

	local node = scenes:getChildByName("cardout"..index)
	if node then
		node:removeSelf()
	end

	if JXMJ_ROOM.timerid then
		bm.SchedulerPool:clear(JXMJ_ROOM.timerid)
	end

	local node = scenes:getChildByName("timer")
	if node then
		node:removeSelf()
	end

	local node = scenes:getChildByName("zhuang")
	if node then
		node:removeSelf()
	end

	local node = scenes:getChildByName("has_xuan_que")
	if node then
		node:removeSelf()
	end

	local node    = scenes:getChildByName("user"..index)
	if node ~= nil then
		node:removeSelf()
	end

	scenes:show_tuoguan_layout(false)
	scenes:set_left_card_num_visible(false)

	bm.palying = false
end
-------------------------------------------------------------------------------------------------------------------

--协议相关
--麻将游戏加载请求方法
function JXMJReceiveHandle:callFunc(pack)

    if SCENENOW['name'] ~= run_scene_name then
        return
    end

	if self.func_[pack.cmd] and self.func_[pack.cmd][1] then
        self.func_[pack.cmd][1](pack)
    end

end
-------------------------------------------------------------------------------------------------------------------

--进出房间相关
--用户进入房间 100D
function JXMJReceiveHandle:SVR_LOGIN_ROOM_BROADCAST(pack)
    --[[
	--dump(pack ,"-----用户进入房间-----")
	if pack ~= nil then
		self:showPlayer(pack)

		local uid_arr = {}

		for k,v in pairs(JXMJ_USERINFO_TABLE) do
			table.insert(uid_arr, v.uid)
		end

		require("hall.GameSetting"):setPlayerUid(uid_arr)

        if #LocaArrayByPlayerType>3 then
           if JXMJ_GAME_STATUS ~= 1 then
             GamePlaneOperator:showDistance(LocaArrayByPlayerType,true)
           else
             GamePlaneOperator:showDistance(LocaArrayByPlayerType,false)
           end
           -- LocaArrayByPlayerType ={}
        end

        self:remaidIP()
	end
    --]]
    dump(pack ,"----- 100D 用户进入房间-----")

    if pack ~= nil and pack.seat_id > -1 then
        local playerType = cardUtils:getPlayerType(pack.seat_id)
        if playerType then
			GamePlaneOperator:showNetworkImg(playerType, false)
			if not JXMJ_USERINFO_TABLE[pack.seat_id ] then
				JXMJ_USERINFO_TABLE[pack.seat_id ] = {}
			end
			if not JXMJ_PLAYERS_INFOS[pack.uid ] then
				JXMJ_PLAYERS_INFOS[pack.uid ] = {}
			end
            JXMJ_USERINFO_TABLE[pack.seat_id ].is_online = 1
            JXMJ_PLAYERS_INFOS[pack.uid].is_online = 1
			JXMJ_PLAYERS_INFOS[pack.uid].nick = pack.nick
			JXMJ_PLAYERS_INFOS[pack.uid].photoUrl = pack.photoUrl
			JXMJ_PLAYERS_INFOS[pack.uid].latitude = pack.latitude
			JXMJ_PLAYERS_INFOS[pack.uid].longitude = pack.longitude
			JXMJ_PLAYERS_INFOS[pack.uid].otherInfoJson = pack.otherInfoJson
			JXMJ_PLAYERS_INFOS[pack.uid].ip = pack.ip
			JXMJ_PLAYERS_INFOS[pack.uid].if_ready = pack.if_ready
			JXMJ_PLAYERS_INFOS[pack.uid].coins = pack.coins
			JXMJ_PLAYERS_INFOS[pack.uid].seat_id = pack.seat_id

            --gps显示
            SCENENOW['scene']:showGPSButton()
        end
    end
end

--处理进入房间
--function JXMJReceiveHandle:SVR_GET_ROOM_OK(pack_data)
--	--print("---------------------------SVR_GET_ROOM_OK----------------------------------")
--	--dump(pack_data)
--	--print("denglusuccess table id is ",pack_data['tid'],bm.isGroup,USER_INFO["activity_id"])
--
--	--print("group test")
--	-- if not bm.isGroup  then
--
--    if pack_data.tid == 0 then
--        --todo
--        display_scene(GameScene_filePath, 1)
--
--        require("hall.GameTips"):showTips("提示", "", 2, "游戏已结束!")
--
--        return
--    end
--
--    if require("hall.gameSettings"):getGameMode() ~= "group" then
--		--todo
--		local pack = bm.server:createPacketBuilder(PROTOCOL.CLI_LOGIN_ROOM_GROUP)
--        :setParameter("tableid", pack_data['tid'])
--        :setParameter("nUserId", USER_INFO["uid"])
--        :setParameter("strkey", "")
--        :setParameter("strinfo", USER_INFO["user_info"])
--        :setParameter("iflag", 2)
--        :setParameter("version", 1)
--        :setParameter("activity_id","")
--        :build()
--    	bm.server:send(pack)
--    	--print("sending----------------1001............")
--	else
--		--print("group test ok")
--
--		local pack = bm.server:createPacketBuilder(PROTOCOL.CLI_LOGIN_ROOM_GROUP)
--        :setParameter("tableid", pack_data['tid'])
--        :setParameter("nUserId", USER_INFO["uid"])
--        :setParameter("strkey", json.encode("kadlelala"))
--        :setParameter("strinfo", USER_INFO["user_info"])
--      	:setParameter("iflag", 2)
--        :setParameter("version", 1)
--        :setParameter("activity_id", USER_INFO["activity_id"])
--        :build()
--    	bm.server:send(pack)
--    	--print("sending----------------1001............")
--	end
--end

--登录房间成功  1007
function JXMJReceiveHandle:SVR_LOGIN_ROOM(pack)
	require(NetworkLoadingView_filePath):removeView(888)
	dump(pack,"1007登入")
	G_game.laiziCount = pack.laiziCount

	SCENENOW['scene']:removeChildByName("loading")
	if SCENENOW['name'] ~= run_scene_name then
		return
	end
    USER_INFO["configData"]=pack.gameConfigJson
    is_End = false
	local gameConfigtbl = _w40SafeJsonDecode(pack["gameConfigJson"])
    isGoldGame = pack.isGoldGame
    dump(pack, "------------ 1007 -----------")
    USER_INFO["activity_id"] = pack.activityId
    USER_INFO["invote_code"] = pack.inviteCode
	if pack.club_id >0 then
		CLUB_ID = pack.club_id
		USER_INFO["family_id"] = pack.club_id
	end
    SCENENOW['scene']:showInviteCode()
    HEART_BEAT_TID = USER_INFO["tid"]

    TableState = 0
	JX_PLAYER_COUNT = gameConfigtbl.maxSeatCount
	OnSeatCount = JX_PLAYER_COUN

    JXMJ_CARDS_LESS_INIT =  pack.card_less
    -- JX_PLAYER_COUNT = 4
	JXMJ_GAME_STATUS = 0

	JXMJ_USERINFO_TABLE = {}
	JXMJ_SEAT_TABLE = {}
    JXMJ_PLAYERS_INFOS = {}

	--dump(pack, "-----登录房间成功-----")

	JXMJ_GROUP_ENDING_DATA = nil

	bm.User = {}

    initialChip = pack.baseChip
    -- if isGoldGame == 0 then
    if isGoldGame ~= 1 then
        initialChip = 0
    end

    BASE_CHIP = pack.base
    JXMJ_ROOM.base = pack.base

    MY_SEAT_ID = pack.seat_id
    if MY_SEAT_ID >= 0 then
        RELATIVE_SEAT_ID = MY_SEAT_ID
    else
        RELATIVE_SEAT_ID = 0
    end

    --绘制自己的信息
    JXMJ_MY_USERINFO.uid = pack.uid
	JXMJ_MY_USERINFO.seat_id = pack.seat_id
    JXMJ_MY_USERINFO.nick = pack.nick
	JXMJ_MY_USERINFO.coins = pack.coins
	JXMJ_MY_USERINFO.photoUrl = pack.photoUrl
	JXMJ_MY_USERINFO.sex = pack.sex

    JXMJ_REMAIN_CARDS_COUNT = pack.card_less
    SCENENOW['scene']:showGameConfig(gameConfigtbl)
   
    --[[
	JXMJ_SEAT_TABLE_BY_TYPE[CARD_PLAYERTYPE_MY ] = pack.seat_id
	JXMJ_SEAT_TABLE[USER_INFO["uid"] ] = pack.seat_id

	JXMJ_USERINFO_TABLE[pack.seat_id ] = {}
	JXMJ_USERINFO_TABLE[pack.seat_id ].photoUrl = USER_INFO["icon_url"]
	JXMJ_USERINFO_TABLE[pack.seat_id ].uid = USER_INFO["uid"]
	JXMJ_USERINFO_TABLE[pack.seat_id ].nick = USER_INFO["nick"]
	JXMJ_USERINFO_TABLE[pack.seat_id ].coins = pack["gold"]
	JXMJ_USERINFO_TABLE[pack.seat_id ].sex = USER_INFO["sex"]

    JXMJ_USERINFO_TABLE[pack.seat_id ].ip = pack.ip
    JXMJ_USERINFO_TABLE[pack.seat_id ].latitude = pack.latitude
    JXMJ_USERINFO_TABLE[pack.seat_id ].longitude = pack.longitude


	local infoPlane = GamePlaneOperator:showPlayerInfo(CARD_PLAYERTYPE_MY, JXMJ_MY_USERINFO)
	local point = cc.p(infoPlane:getAnchorPoint().x * infoPlane:getSize().width, infoPlane:getAnchorPoint().y * infoPlane:getSize().height)

	JXMJ_ROOM.positionTable[USER_INFO["uid"] ] = infoPlane:convertToWorldSpace(point)
	local position = JXMJ_ROOM.positionTable[USER_INFO["uid"] ]
    require("hall.view.voicePlayView.voicePlayView"):updateUserPosition(tonumber(USER_INFO["uid"]),position)
     ]]

    --设置自己已准备
    -- GamePlaneOperator:setReadyStatus(CARD_PLAYERTYPE_MY)
	--绘制其他玩家
	if pack.user_mount > 0  then
		for i,v in pairs(pack.users_info) do
			--dump(pack, "player test")
			-- JXMJReceiveHandle:showPlayer(v)
            JXMJReceiveHandle:collectPlayerData(v)
		end
	end

	--SCENENOW["scene"]:ShowRecordButton()

	local uid_arr = {}

	for k,v in pairs(JXMJ_USERINFO_TABLE) do
		table.insert(uid_arr, v.uid)
	end

	require("hall.GameSetting"):setPlayerUid(uid_arr)
    local playerType = cardUtils:getPlayerType(pack.seat_id)
    LocaArrayByPlayerType[playerType] = {[1] = tonumber(pack.longitude) ,[2] = tonumber(pack.latitude)}

    --[[
    local dict = {}

    dict.uid = USER_INFO["uid"]
    dict.nickName = USER_INFO["nick"]
    dict.longitude = pack.longitude
    dict.latitude = pack.latitude
    dict.ip = pack.ip
    dict.invote_code = USER_INFO["invote_code"]
    dump("---------10007 ------ ")
    require("hall.view.userInfoView.userInfoView"):upDateUserInfo(USER_INFO["uid"], dict)

    JXMJ_USERINFO_TABLE[pack.seat_id ].ip = pack.ip

	-- sendHandle:readyNow()
    --]]

	SCENENOW["scene"]:ShowChatButton()
    --[[dump(LocaArrayByPlayerType, "LocaArrayByPlayerType")
    LocaArrayByPlayerType = {}
    if #LocaArrayByPlayerType>3 then
           if JXMJ_GAME_STATUS ~= 1 then
             GamePlaneOperator:showDistance(LocaArrayByPlayerType,true)
           else
             GamePlaneOperator:showDistance(LocaArrayByPlayerType,false)
           end
           -- LocaArrayByPlayerType ={}
    end--]]

    self:remaidIP()

--[[    ------------------------------绘制玩家的漂信息，房间属性的漂----------------------------------
    if gameConfigtbl.piaoType and (gameConfigtbl.piaoType == 2 or gameConfigtbl.piaoType == 3) then
        for i,v in pairs(pack.users_info) do
            local seatId = JXMJ_SEAT_TABLE[v.uid]
            local playerType = cardUtils:getPlayerType(seatId)
            GamePlaneOperator:showPiaoImg(playerType, gameConfigtbl.piaoType, true)
        end
    end--]]

end

function JXMJReceiveHandle:collectPlayerData(data)
    dump(data, "------- collectPlayerData ----")
    if SCENENOW['name'] ~= run_scene_name then
        return
    end

    local userInfo = {}

    userInfo.uid = data.uid
    userInfo.seat_id = data.seat_id
    userInfo.nick = data.nick
    userInfo.coins = data.coins 
    userInfo.photoUrl = data.photoUrl
    userInfo.sex = data.sex
    userInfo.if_ready = data.if_ready or 0
    userInfo.latitude = data.latitude
    userInfo.longitude = data.longitude
    userInfo.is_online = data.is_online or 1
	--IP
	userInfo.ip = "0.0.0.0"
	userInfo.otherInfo = data.otherInfoJson

    -- 城市
    local otherInfo = _w40SafeJsonDecode(data.otherInfoJson)
    userInfo.city = otherInfo.city
	if otherInfo.ip then
		userInfo.ip = otherInfo.ip
		dump(userInfo.ip,"userInfo.ip")
	end

    -- 这个用来存所有玩家信息：在座玩家+围观玩家
    JXMJ_PLAYERS_INFOS[data.uid] = userInfo
    JXMJ_SEAT_TABLE[data.uid ] = data.seat_id

	dump(userInfo, "------- collectPlayerData ----")
	
    if not userInfo.addres or userInfo.addres == "" then
        ReqMgr:getAddress( userInfo.latitude, userInfo.longitude, userInfo.uid)
    end
    local seat_id = data.seat_id
    if  seat_id < 0 then
        return
    else
        JXMJReceiveHandle:showPlayer(userInfo)
    end

end

--登陆错误
function JXMJReceiveHandle:SVR_ERROR(pack)

	dump(pack, "----- 1005 登陆错误-----")

	local errcode = "error"
	local showBtn = 2
	if pack["type"] == 9 then
		errcode = "change_money"
		showBtn = 1
	end

    require("hall.GameTips"):showTips("提示", "tohall", 3, loginErrorCode[pack["type"]])

    local callFuncAc = cc.CallFunc:create(
        function ()
            require("hall.GameCommon"):gExitGroupGame(USER_INFO["enter_mode"],CLUB_ID)
        end)
    SCENENOW['scene']:runAction(cc.Sequence:create(cc.DelayTime:create(3), callFuncAc))
	-- require("hall.GameTips"):showTips(tbErrorCode[pack["type"]],errcode,showBtn)

end


---------------------------------------------------重连--------------------------------------------------------
--用户重登房间   1107
function JXMJReceiveHandle:SVR_REGET_ROOM(pack)
	require(NetworkLoadingView_filePath):removeView(888)
	SCENENOW['scene']:setDefine()
	
	dump(pack, "-----1107 重连房间成功-----")
	G_game.laiziCount = pack.laiziCount
    is_End = false
    USER_INFO["configData"]=pack.gameConfigJson
	local gameConfigtbl = _w40SafeJsonDecode(pack["gameConfigJson"])
	JXMJ_GROUP_ENDING_DATA = nil
    JX_is_GenDa = {0,0,0,0}

	SCENENOW['scene']:removeChildByName("loading")

	local scenes  = SCENENOW['scene']
	if SCENENOW['name'] ~= run_scene_name then
		return
	end
	if pack.club_id >0 then
		CLUB_ID = pack.club_id
		USER_INFO["family_id"] = pack.club_id
	end
    JXMJ_USERINFO_TABLE = {}
    JXMJ_SEAT_TABLE = {}
    JXMJ_PLAYERS_INFOS = {}
	JXMJ_AI = pack.m_bAI
    isGoldGame = pack.isGoldGame
    
    if pack.tgTime > 0 then
        PLAY_CARD_TIME_MAX = pack.tgTime
    end

    USER_INFO["activity_id"] = pack.activityId
    USER_INFO["invote_code"] = pack.inviteCode

    BASE_CHIP = pack.base
    JXMJ_ROOM.base = pack.base

    initialChip = pack.baseChip

    -- if isGoldGame == 0 then
    if isGoldGame ~= 1 then
        initialChip = 0
    end

    scenes:showInviteCode()

    HEART_BEAT_TID = USER_INFO["tid"]

	JXMJ_GAME_STATUS = pack.TableState

	-- JX_PLAYER_COUNT = 4
	JX_PLAYER_COUNT = gameConfigtbl.maxSeatCount
    local TableState = pack.TableState


    scenes:ShowSettingButton()
	--scenes:ShowRecordButton()
	scenes:ShowChatButton()

	GamePlaneOperator:clearGameDatas()

	GamePlaneOperator:showCenterPlane()
    -- GamePlaneOperator:rotateTimer(playerTyp)

    MY_SEAT_ID = pack.seat_id
    if MY_SEAT_ID >= 0 then
        RELATIVE_SEAT_ID = MY_SEAT_ID
    else
        RELATIVE_SEAT_ID = 0
    end

	JXMJ_REMAIN_CARDS_COUNT = pack.card_less
	if JXMJ_GAME_STATUS == 1 then
		JXMJ_CARDS_LESS_INIT = pack.cardCount
		GamePlaneOperator:initUI_CardBackMgr(pack.card_less, pack.m_nShaiZi)
	end

	JXMJ_MY_USERINFO.seat_id = pack.seat_id
	------------------------------------------------绘制杂项信息-----------------------------------------
	--绘制自己的信息
	JXMJ_MY_USERINFO.photoUrl = pack.photoUrl
	JXMJ_MY_USERINFO.nick = pack.nick
	JXMJ_MY_USERINFO.coins = pack.coins
	JXMJ_MY_USERINFO.uid = pack.uid
	JXMJ_MY_USERINFO.sex = pack.sex

	SCENENOW['scene']:showGameConfig(gameConfigtbl)
	SCENENOW['scene']:showCopyInviteBtn(true)
    if  TableState ~= 0 then
        scenes:hideCloseRoomButton()
        scenes:hideShareButton()
    end


	if MY_SEAT_ID < 0 and OnSeatCount == JX_PLAYER_COUNT  then
		-- 隐藏坐下按钮，相当于准备状态
		SCENENOW['scene']:showBtnByUserStatus("ready")
	end

	--绘制其他玩家
	if pack.nPlayerCount > 0  then
		for i,v in pairs(pack.users_info) do
			self:collectPlayerData(v)
            if gameConfigtbl.piaoType == 1 and (JXMJ_GAME_STATUS == 1 or JXMJ_GAME_STATUS == 4) and pack.piaoStatus == 0 then
                --自由选漂的话 显示选漂结果
                local tempPack ={}
                tempPack.uid = v.uid
                tempPack.piaoNum = v.piaoNum
                self:BROADCAST_CHOSE_PIAO_RESULT(tempPack)
            end
		end
	end

    self:remaidIP()

	local uid_arr = {}

	for k,v in pairs(JXMJ_USERINFO_TABLE) do
		table.insert(uid_arr, v.uid)
	end
	require("hall.GameSetting"):setPlayerUid(uid_arr)

    if pack.m_bAI == 1 then
        JXMJ_ROOM.tuoguan_ing = 1
        scenes:TgState(true)
    else
        JXMJ_ROOM.tuoguan_ing = 0
        scenes:TgState(false)
    end

    if TableState == 0 then
        return
    end

    Jx_BaiDa_Card = pack.baidaCard
    GamePlaneOperator:initBaidaPai(Jx_BaiDa_Card)

	JXMJ_ZHUANG_UID = JXMJ_USERINFO_TABLE[pack.m_nBankSeatId ].uid
	local zhuangPlayerType = cardUtils:getPlayerType(pack.m_nBankSeatId)
	GamePlaneOperator:showZhuang(zhuangPlayerType)

    if require("hall.gameSettings"):getGameMode() == "group" then
		USER_INFO["base_chip"] = JXMJ_ROOM.base
	else
		SCENENOW["scene"]:gameReady()
	end


    ------------------------------绘制玩家的漂信息，房间属性的漂----------------------------------
--[[    if gameConfigtbl.piaoType and (gameConfigtbl.piaoType == 2 or gameConfigtbl.piaoType == 3) then
        for i,v in pairs(pack.users_info) do
            local seatId = JXMJ_SEAT_TABLE[v.uid]
            local playerType = cardUtils:getPlayerType(seatId)
            GamePlaneOperator:showPiaoImg(playerType, gameConfigtbl.piaoType, true)
        end
    end--]]
    ------------------------------------------------------------------------------------------------
   
    ------------------------------------- --当前漂阶段(此游戏无漂)------------------------------
    --[[if pack.piaoStatus == 1 and pack.chosePiao[1].userPiaoInfo then  
        for i,v in ipairs(pack.chosePiao[1].userPiaoInfo or {}) do
            if v.uid == USER_INFO['uid'] then
                if v.feedback == -1 then  --未操作
                    GamePlaneOperator:showJiapiaoPlane(true)
                    local centerPlane = JXMJ_SCENE.players:getChildByName("center_plane")
                    centerPlane:setVisible(false)
                else
                    local tempPack ={}
                    tempPack.uid = v.uid
                    tempPack.piaoNum = v.piaoNum
                    self:BROADCAST_CHOSE_PIAO_RESULT(tempPack)
                end
            else
                if v.feedback == 1 then
                    local tempPack ={}
                    tempPack.uid = v.uid
                    tempPack.piaoNum = v.piaoNum
                    self:BROADCAST_CHOSE_PIAO_RESULT(tempPack)
                else
                    local centerPlane = JXMJ_SCENE.players:getChildByName("center_plane")
                    centerPlane:setVisible(false)
                end
            end
        end
    end--]]

	-----------------------------------------绘制其他玩家手牌-----------------------------------------------
	if pack.nPlayerCount > 0  then
		for i,v in pairs(pack.users_info) do
            if v.uid ~= USER_INFO['uid'] then
                local gameInfo = {}
                gameInfo.porg = {}
                gameInfo.hand = {}
                for i=1,pack.users_info[i].countHandCards do
                    table.insert(gameInfo.hand, 0)
                end
                gameInfo.out = {}
                JXMJ_GAMEINFO_TABLE[pack.users_info[i].seat_id ] = gameInfo
                local playerType = cardUtils:getPlayerType(pack.users_info[i].seat_id)
                GamePlaneOperator:redrawGameInfo(playerType, pack.users_info[i])
            end
		end
	end

    -----------------------------------显示色子-----------------------------
    if pack.handCards and #pack.handCards > 0 then
        GamePlaneOperator:showShaiziAnimationByChongLian(pack.shaizi_1,pack.shaizi_2)
    end

	------------------------------------------绘制自己的手牌和操作-----------------------------------------------
    	local myCards = pack.handCards
        table.sort(myCards)

		local myGameInfo = {}
		myGameInfo.porg = {}
		myGameInfo.hand = myCards
		myGameInfo.out = {}

		JXMJ_GAMEINFO_TABLE[JXMJ_MY_USERINFO.seat_id ] = myGameInfo
        --在听状态的话创建听牌数组
		if pack.tingHuCount>0 then
			--todo
			JXMJ_GAMEINFO_TABLE[JXMJ_MY_USERINFO.seat_id ].ting = 1
			JXMJ_GAMEINFO_TABLE[JXMJ_MY_USERINFO.seat_id ].tingHuCards = pack.tingHuCards
		end
        -------------------------------------------新抓的牌移到右侧及绘制手牌----------------------------------
        if pack.handCount%3  == 2 then     --手牌数量对3取余数为2

            D3_CHUPAI = 1
            local newCard = myCards[#myCards]
            local isGrep = false

            for k,v in pairs(myCards) do
                if v == newCard then
                    --todo
                    table.remove(myCards, k)
                    isGrep = true
                    break
                end
            end

            -- 重绘桌面信息
            GamePlaneOperator:redrawGameInfo(CARD_PLAYERTYPE_MY, pack)
            --手里有新抓到的牌
            if isGrep then
				GamePlaneOperator:getNewCard(CARD_PLAYERTYPE_MY, newCard,pack.tingCards)
				
				--听牌 蓝色提示点点
				GamePlaneOperator:setDianNodeBytingpai()
			end
        else
             GamePlaneOperator:redrawGameInfo(CARD_PLAYERTYPE_MY, pack)
        end


		local controlTable = {}
		controlTable = cardUtils:getControlTable(pack.handle, pack.handleCard, 3, pack.ableGangCards)

		GamePlaneOperator:showControlPlane(controlTable)

	-----------------------------------------------------------------------------------------------
	
	local playerTyp = 0
	if pack.handle ~= 0 then   --重连后自己有操作的情况下
		playerTyp = cardUtils:getPlayerType(pack.currentPlayerId-1)
   
	    D3_CHUPAI = 2
	else
		playerTyp = cardUtils:getPlayerType(pack.currentPlayerId)
	end
	GamePlaneOperator:beginPlayCard(playerTyp)
    GamePlaneOperator:rotateTimer(playerTyp)
    D3_WAIT_OPRATE_CARD = 1

	if playerTyp ~= CARD_PLAYERTYPE_MY then
		GamePlaneOperator:hideDianNodeBytingpai()
	end

    --gps显示
    scenes:showGPSButton()

    --显示跟打

    if pack.gendaInfo == 1 then   --表示此时至少已经选跟打了
        local chenBaoRelationship = pack.chenBaoRelationship
        chenBaoRelationship = chenBaoRelationship[1]

        local ConTractSeatId = chenBaoRelationship.ConTractSeatId
        local forConTractSeatId = chenBaoRelationship.forConTractSeatId

        for i,v in ipairs(chenBaoRelationship.userGendaInfo) do
            if v.seatId == ConTractSeatId  then   --选择了
                GamePlaneOperator:showChenBao(cardUtils:getPlayerType(v.seatId), 2, true)
            elseif v.seatId == forConTractSeatId then  --放弃跟打
                GamePlaneOperator:showChenBao(cardUtils:getPlayerType(v.seatId), 1, true)
            else
                if v.isGenDa == 1 then
                    GamePlaneOperator:showChenBao(cardUtils:getPlayerType(v.seatId), 4, true)
                elseif v.isGenDa == 2 then
                    JX_is_GenDa[v.seatId+1] = 1
                    GamePlaneOperator:showChenBao(cardUtils:getPlayerType(v.seatId), 3, true)
                end
            end
        end

        if TableState == 5 then  --此时正在选

            local status = 1
            if JXMJ_MY_USERINFO.seat_id == ConTractSeatId or JXMJ_MY_USERINFO.seat_id == forConTractSeatId then
                status = 2
            end

            for i,v in ipairs(chenBaoRelationship.userGendaInfo) do
                if v.seatId == MY_SEAT_ID then
                    if v.isGenDa == 1 then   --选择了
                        status = 2
                    elseif v.isGenDa == 2 then  --放弃跟打
                        JX_is_GenDa[v.seatId+1] = 1
                        status = 2
                    elseif v.isGenDa == 0 then  --还没有
                        status = 1
                    end
                end
            end

            local name1 = JXMJ_USERINFO_TABLE[ConTractSeatId].nick
            local name2 = JXMJ_USERINFO_TABLE[forConTractSeatId].nick

            name1 = require("hall.GameCommon"):formatNick(name1 or " ")
            name2 = require("hall.GameCommon"):formatNick(name2 or " ")

            GamePlaneOperator:showPanelchoiceGZ(true,name1,name2,status)
        end
    end

end
----------------------------------------------------------------------------------------------------------------


--显示其他玩家
function JXMJReceiveHandle:showPlayer(data)
	dump(data,"showPlayer-----data")
	local scenes = SCENENOW['scene']
	if SCENENOW['name'] ~= run_scene_name then
		return
	end

    local seat_id = data.seat_id
    if  seat_id < 0 then
        return
    end

    dump(data, "---- JXMJReceiveHandle:showPlayer ----")

    JXMJ_SEAT_TABLE[data.uid ] = seat_id

    JXMJ_USERINFO_TABLE[seat_id ] = {}
    JXMJ_USERINFO_TABLE[seat_id ].uid = data.uid
    JXMJ_USERINFO_TABLE[seat_id ].seat_id = data.seat_id
    JXMJ_USERINFO_TABLE[seat_id ].nick = data.nick

    JXMJ_USERINFO_TABLE[seat_id ].coins = data.coins

    JXMJ_USERINFO_TABLE[seat_id ].photoUrl = data.photoUrl
    JXMJ_USERINFO_TABLE[seat_id ].sex = data.sex
    JXMJ_USERINFO_TABLE[seat_id ].if_ready = data.if_ready
    JXMJ_USERINFO_TABLE[seat_id ].latitude = data.latitude
    JXMJ_USERINFO_TABLE[seat_id ].longitude = data.longitude
    JXMJ_USERINFO_TABLE[seat_id ].ip = data.ip
    JXMJ_USERINFO_TABLE[seat_id ].city = data.city
    JXMJ_USERINFO_TABLE[seat_id ].is_online = data.is_online
	JXMJ_USERINFO_TABLE[seat_id ].otherInfo = data.otherInfo
    local playerType = cardUtils:getPlayerType(seat_id)
    JXMJ_SEAT_TABLE_BY_TYPE[playerType ] = seat_id
    local userInfo = JXMJ_USERINFO_TABLE[seat_id ]
    LocaArrayByPlayerType[playerType] = {[1] = tonumber(data.longitude) ,[2] = tonumber(data.latitude)}

    local headNode = GamePlaneOperator:showPlayerInfo(playerType, userInfo)
   -- local point = cc.p(headNode:getAnchorPoint().x, headNode:getAnchorPoint().y)

    JXMJ_ROOM.positionTable[data.uid ] = (headNode:getParent()):convertToWorldSpace(headNode:getPosition())

    local position = JXMJ_ROOM.positionTable[data.uid ]

    if position then
        require("hall.view.voicePlayView.voicePlayView"):updateUserPosition(tonumber(data.uid), position)
    end

    local dict = {}
    dict.uid = userInfo.uid
    dict.nickName = userInfo.nick
    dict.longitude = userInfo.longitude
    dict.latitude = userInfo.latitude
    dict.ip = userInfo.ip
    dict.city = userInfo.city
    dict.invote_code = USER_INFO["invote_code"]

    -- if isGoldGame == 0 then
    if isGoldGame ~= 1 then
        dict.gold = userInfo.coins
    end

    dump(dict, "------------ showPlayer  upDateUserInfo ---------")
    require("hall.view.userInfoView.userInfoView"):upDateUserInfo(dict.uid, dict)

    if data.uid == USER_INFO["uid"] then
        -- 显示按钮
        if JXMJ_GAME_STATUS == 0 then
            if data.if_ready == 0 then
                SCENENOW['scene']:showBtnByUserStatus("sit")
            else
                SCENENOW['scene']:showBtnByUserStatus("ready")
            end
        end
        -- 显示语音和聊天表情
        SCENENOW['scene']:ShowRecordButton()
        -- 显示玩家距离
    end

    if JXMJ_GAME_STATUS == 0 and data.if_ready == 1 then
        GamePlaneOperator:setReadyStatus(playerType)
    end

    OnSeatCount = JX_PLAYER_COUNT

    --[[if JX_PLAYER_COUNT > 3 then
        if #LocaArrayByPlayerType>3 then
            if JXMJ_GAME_STATUS ~= 1 then
                GamePlaneOperator:showDistance(LocaArrayByPlayerType, true)
            else
                GamePlaneOperator:showDistance(LocaArrayByPlayerType, false)
            end
        end
    end--]]

    self:remaidIP()

end

--用户退出房间
function JXMJReceiveHandle:SVR_QUIT_ROOM(pack)

	dump(pack,"-----100E 用户退出房间-----")

	if SCENENOW['name'] ~= run_scene_name then
		return
	end

	local uid = pack.uid
	local seatId = JXMJ_SEAT_TABLE[uid ]

	if seatId < 0 then
		return
	end

    local playerType = cardUtils:getPlayerType(seatId)

	GamePlaneOperator:showNetworkImg(playerType, true)

    JXMJ_USERINFO_TABLE[seatId].is_online = 0
    JXMJ_PLAYERS_INFOS[pack.uid].is_online = 0

	local uid_arr = {}

	for k,v in pairs(JXMJ_USERINFO_TABLE) do
		table.insert(uid_arr, v.uid)
	end

	require("hall.GameSetting"):setPlayerUid(uid_arr)
end

--用户退出游戏成功 1008
function JXMJReceiveHandle:SVR_QUICK_SUC(pack)
	--dump(pack,"-----玩家退出游戏成功-----")
	--audio.stopMusic(true)
    if SCENENOW['name'] ~= run_scene_name then
        return
    end
    if not is_End then
        --SCENENOW["scene"]:reConnect()
        require("hall.HallServer"):loginGameNew(USER_INFO["GroupLevel"], USER_INFO["tid"], USER_INFO["activity_id"], 1)
        --require("hall.HallServer"):loginGameNew(USER_INFO["GroupLevel"], USER_INFO["tid"], USER_INFO["activity_id"], 1)
    end
end

--用户准备相关
--广播用户准备
function JXMJReceiveHandle:SVR_USER_READY_BROADCAST(pack)
    local seatId = JXMJ_SEAT_TABLE[pack.uid ]
	local playerType = cardUtils:getPlayerType(seatId)
	if JXMJ_USERINFO_TABLE[seatId] then
		JXMJ_USERINFO_TABLE[seatId].if_ready = 1
		JXMJ_USERINFO_TABLE[seatId].userInfo = nil
		JXMJ_USERINFO_TABLE[seatId].userInfo = JXMJ_USERINFO_TABLE[seatId]
		if pack.uid == USER_INFO["uid"] then
			SCENENOW['scene']:showBtnByUserStatus("ready")
			local GameResult = SCENENOW["scene"]:getChildByName("GameResult")
			if tolua.isnull(GameResult) == false then
				GameResult:removeSelf()
			end

		end
		GamePlaneOperator:setReadyStatus(playerType)
	end
end
------------------------------------------------------------------------------------------------------

--用户操作相关
--服务器告知客户端可以进行的操作   3005
function JXMJReceiveHandle:SVR_NORMAL_OPERATE(pack)

	--dump(pack, "-----服务器告知客户端可以进行的操作-----")
	local controlTable = cardUtils:getControlTable(pack.handle, pack.card, 1)
	GamePlaneOperator:showControlPlane(controlTable)
end

--广播用户进行了什么操作   4005
function JXMJReceiveHandle:SVR_PLAYER_USER_BROADCAST(pack)

	dump(pack,"-----广播用户进行了什么操作-----")
    Jx_PengCard = 0

	local scenes = SCENENOW['scene']
	if SCENENOW["name"] ~= run_scene_name then
		return
	end

	local handle = pack.handle
	local value = bit.band(pack.card, 0xFF)
	local seatId = JXMJ_SEAT_TABLE[pack.uid]
	local playerType = cardUtils:getPlayerType(seatId)
	local tingSeq = pack.tingCards
          TINGSEQ = tingSeq

    if playerType == 1 then
        --是自己操作 同事还是碰的情况下  不能出碰的那张牌
        if handle == PENG_TYPE_P then
            Jx_PengCard = value
        end
    end

	local progCards,removeCards = cardUtils:processControl(seatId, handle, value)

    local reloginFlage = false
     --牌的来源玩家
    local fromplayerType = cardUtils:getPlayerType(pack.lid)
    if  D3_WAIT_OPRATE_CARD == 1  then
        reloginFlage = true
        if fromplayerType~=playerType  then
            D3_WAIT_OPRATE_CARD = GamePlaneOperator:removeLatestOutCard(fromplayerType,value)
            dump(D3_WAIT_OPRATE_CARD,"D3_WAIT_OPRATE_CARD")
        else
            D3_WAIT_OPRATE_CARD = nil
        end
	end
	dump(progCards,"-------------碰")
	dump(D3_WAIT_OPRATE_CARD)
    --5个参数
	GamePlaneOperator:control(playerType, progCards, handle, tingSeq,removeCards,fromplayerType,reloginFlage)
	--播放音效
	voiceUtils:playControlSound(seatId, handle)

	if playerType == CARD_PLAYERTYPE_MY then D3_CHUPAI = 1

	else GamePlaneOperator:hideControlPlane(playerType) --取消其他玩家的操作

	end

    if playerType == CARD_PLAYERTYPE_MY then 
        GamePlaneOperator:setDianNodeBytingpai()
    end

end
---------------------------------------------------------------------------------------------------------------
--托管相关
--广播用户托管
function JXMJReceiveHandle:SVR_ROBOT(pack)

	--dump(pack,"-----广播用户托管-----")

	local scenes = SCENENOW['scene']
	if SCENENOW["name"] ~= run_scene_name then
		return
	end

	if pack.uid == USER_INFO["uid"] then
		JXMJ_AI = pack.m_bAI
		local scenes  = SCENENOW['scene']
		if  pack.m_bAI  == 1 then
			JXMJ_ROOM.tuoguan_ing = 1
			-- scenes:show_tuoguan_layout(true)
		else
			JXMJ_ROOM.tuoguan_ing = 0
			-- scenes:show_tuoguan_layout(false)
		end
	end
end
-------------------------------------------------------------------------------------------------------------------

--发牌相关
--发牌协议
function JXMJReceiveHandle:SVR_SEND_USER_CARD(pack)

	dump(pack, "-----1100 发牌协议-----")

	local scenes  = SCENENOW['scene']
	if SCENENOW['name'] ~= run_scene_name then
		return
	end
    JXMJ_ENDING_DATA = nil
	local GameResult = SCENENOW["scene"]:getChildByName("GameResult")
	if GameResult then
		GameResult:removeSelf()
	end
    GamePlaneOperator:clearAllReadyStatus()
	--GamePlaneOperator:clearPiaoImg()
	GamePlaneOperator:clearGameDatas()

	JXMJ_CARDS_LESS_INIT = pack.maxCardCount
	JXMJ_REMAIN_CARDS_COUNT = pack.m_nCardOffset
	GamePlaneOperator:initUI_CardBackMgr(pack.m_nCardOffset, pack.nShaizi)
	GamePlaneOperator:showRemainCardsCount()

	JXMJ_GAME_STATUS = 1

	scenes:hideCloseRoomButton()
	scenes:ShowSettingButton()
	scenes:hideShareButton()

	GamePlaneOperator:showCenterPlane()

	-- if table.getn(JXMJ_SEAT_TABLE_BY_TYPE) < 4 then
	-- 	--todo
	-- 	return
	-- end

	bm.palying = true
	bm.isRun=true

	JXMJ_ENDING_DATA = nil

	--记录庄家的座位
	bm.zuan_seat = pack.seat

	zhuangPlayerType = cardUtils:getPlayerType(bm.zuan_seat)
	GamePlaneOperator:rotateTimer(zhuangPlayerType)

	-- if bm.isGroup then
    if require("hall.gameSettings"):getGameMode() == "group" then
        --todo
        JXMJ_STATE = 2
    end
	--scenes:set_basescole_txt_visible(false)

	--隐藏解散房间按钮
	-- scenes:hidendisband()

	--隐藏用户准备标志
	-- scenes:hideAllSelect()

	--显示设置按钮
	-- scenes:ShowSettingButton()

	--开始游戏时需要移动其他玩家的信息显示位置

	--移动自己
	-- scenes:hide_self_info()

	--移动其他用户
	-- scenes:hide_otherplayer_info(1)--false表示隐藏
	-- scenes:hide_otherplayer_info(2)--false表示隐藏
	-- scenes:hide_otherplayer_info(3)--false表示隐藏

	--骰子动画
	-- aniUtils:shuaiZi(pack.shai)

	self:SchedulerSendCard(pack)
	-- bm.SchedulerPool:delayCall(JXMJReceiveHandle.SchedulerSendCard,2,pack)
end

--发牌
function JXMJReceiveHandle:SchedulerSendCard(pack)

	JXMJReceiveHandle:initCardForUser(pack)
	local count = JX_PLAYER_COUNT -1
	for i=0, count do
		JXMJReceiveHandle:showPlayerCards(i)
	end

	--显示庄家
	-- JXMJReceiveHandle:showZhuang(pack.seat)
	local playerType = cardUtils:getPlayerType(pack.seat)

	JXMJ_ZHUANG_UID = JXMJ_USERINFO_TABLE[pack.seat ].uid

	GamePlaneOperator:showZhuang(playerType)
end

--牌库初始化
function JXMJReceiveHandle:initCardForUser(pack)

	for i=0,3 do
		local gameInfo = {}
		gameInfo.porg = {}
		gameInfo.hand = {0,0,0,0,0,0,0,0,0,0,0,0,0}
		gameInfo.out = {}
		gameInfo.ting = 0
		-- JXMJ_ROOM.Gang[i]         = {}

		JXMJ_GAMEINFO_TABLE[i ] = gameInfo
	end

	local myCards = pack.cards

	table.sort(myCards)

	JXMJ_GAMEINFO_TABLE[JXMJ_MY_USERINFO.seat_id ].hand = myCards	--0号玩家的手牌

	--dump(JXMJ_GAMEINFO_TABLE, "cards test ")
end

--显示玩家的牌
function JXMJReceiveHandle:showPlayerCards( seatId )
	local playerType = cardUtils:getPlayerType(seatId)
	GamePlaneOperator:showCards(playerType)
end

--显示庄家
-- function JXMJReceiveHandle:showZhuang(seat)

-- 	local uid = USER_INFO["uid"]

-- 	if seat ~= bm.User.Seat then
-- 		uid = JXMJ_ROOM.seat_uid[seat]
-- 	end

-- 	local index = self:getIndex(uid)
-- 	local scenes = SCENENOW['scene']
-- 	if SCENENOW['name'] ~= run_scene_name then
-- 		return
-- 	end

-- 	scenes:show_widget_tip(index,true,"zuan_tip")
-- end
----------------------------------------------------------------------------------------------------------------

--换牌相关
--服务器告诉客户端，可以换牌
function JXMJReceiveHandle:SERVER_COMMAND_NEED_CHANGE_CARD(pack)

	--dump(pack, "-----可以换牌-----")

	local scenes = SCENENOW['scene']

	if SCENENOW['name'] ~= run_scene_name then
		return
	end

	JXMJ_ROOM.change_card_over = false
	--dump(pack, "SERVER_COMMAND_NEED_CHANGE_CARD")
	JXMJ_ROOM.cardHuan={};
	bm.huanCardsStart = true

	scenes:show_Text_18(true)

	local txtTimer = display.newBMFontLabel({
	    text = 10,
	    font = "majiang/res/image/num2.fnt",
	})
	scenes._scene:getChildByName("layer_card"):addChild(txtTimer, 100000)
	txtTimer:setPositionX(487)
	txtTimer:setPositionY(185)

	--换牌倒计时
	local timer = 10
	local ac = cc.RepeatForever:create(cc.Sequence:create(cc.DelayTime:create(1),cc.CallFunc:create(function()
			timer=timer-1
			txtTimer:setString(timer)
			if timer==0 then

				txtTimer:stopAllActions();
				txtTimer:removeFromParent();

				scenes:show_Text_18(false)

			end
		end)))
	txtTimer:runAction(ac)
end

--服务器广播换牌的结果
function JXMJReceiveHandle:SERVER_COMMAND_CHANGE_CARD_RESULT(pack)

	--dump(pack, "-----服务器广播换牌的结果-----")

	local scenes  = SCENENOW['scene']

	if SCENENOW['name'] ~= run_scene_name then
		return
	end

	scenes:show_Text_18(false)

	JXMJ_ROOM.change_card_over = true
	--JXMJ_ROOM.cardHuan = JXMJ_ROOM.cardHuan or {} -- 可能存在没有换的状况

	local old_hand_card = JXMJ_ROOM.Card[0]['hand']
	--dump(old_hand_card,"old_hand_card")
	if pack.mount > 0 then
		--0号玩家的手牌
		JXMJ_ROOM.Card[0]['hand'] = pack.cards
		self:drawHandCard(0)
	end

	--dump(JXMJ_ROOM.Card[0]['hand'],"-----当前用户换牌后的新手牌-----")

	JXMJ_ROOM.Card[0]['hand'] = MajiangcardHandle:sortCards(JXMJ_ROOM.Card[0]['hand'])

	local gang_num  = 0
	local scenes = SCENENOW['scene']
	local card_node = scenes._scene:getChildByName("layer_card"):getChildByName("owncard")
	if card_node  then card_node:removeSelf() end
	card_node = display.newNode()
	card_node:addTo(scenes._scene:getChildByName("layer_card"))
	card_node:setName("owncard")
	card_node:setLocalZOrder(50)

	local s_point  = 119.00
	local y_ponit  = 44.00

	local start = 119.00
	local pi    = 1

	local time_index  = 1
	for i,v in pairs(JXMJ_ROOM.Card[0]['hand']) do

		local tmp = Majiangcard.new()
		tmp:setCard(v)
		tmp:setMyHandCard()
		-- tmp:setScale(0.8,0.8383)
		-- tmp:dark()
		local find_index = table.indexof(old_hand_card,v)
		if find_index == false then
			-- tmp:pos(start+(pi-1)*(74*0.8 - 6),y_ponit + 40)
			tmp:pos(start + (pi-1) * 54, y_ponit + 40)
			tmp:moveBy(1, 0, -40)
		else
			table.remove(old_hand_card,find_index)
			-- tmp:pos(start+(pi-1)*(74*0.8 - 6),y_ponit)
			tmp:pos(start+(pi-1) * 54, y_ponit)
		end

		tmp:setName(i)
		tmp:addTo(card_node)
		--huase[tmp.cardVariety_] = huase[tmp.cardVariety_] + 1
		pi = pi + 1

	end

	SCENENOW['scene']._scene:getChildByName("Button_11"):hide()
	SCENENOW['scene']._scene:getChildByName("Button_11_0"):hide()

	bm.huanCardsStart = false;
end
----------------------------------------------------------------------------------------------------------------------------------

--选缺相关
--开始选择缺门
function  JXMJReceiveHandle:SVR_START_QUE_CHOICE(pack)

	--dump(pack,"-----开始选择缺门-----")

	local scenes  = SCENENOW['scene']


	if SCENENOW['name'] ~= run_scene_name then
		return
	end

	scenes:show_other_xuanqueing(true)
	scenes:show_choosing_que(true)
end

--广播缺一门  通知用户选缺选了哪一门,这时游戏还没有开始，
function JXMJReceiveHandle:SVR_BROADCAST_QUE(pack)

	--dump(pack,"-----广播缺一门-----")


	bm.User.Que = nil
	JXMJ_ROOM.Que = true

	for i,v in pairs(pack.content) do
		self:hasChoiceQue(v.uid,v.que)
	end
end

--设置已经选缺
function JXMJReceiveHandle:hasChoiceQue(uid,que)

	--dump(uid,"-----设置已经选缺-----")

	local scenes  = SCENENOW['scene']
	if SCENENOW['name'] ~= run_scene_name then
		return
	end

	if uid == USER_INFO["uid"] then
		--print("uid------------------que",que)
		bm.User.Que = que
	end

	local index  = self:getIndex(uid)
	local str = CARD_PATH_MANAGER:get_que_tip(que)
	scenes:show_widget_tip(index,true,"que_tip",str,cc.rect(0,0,36,36),1.0)

	scenes:show_other_xuanqueing_index(index,false)

	--que是0，1,2万筒条

	scenes:show_hasselect(index,true)
	if scenes:check_all_select() == true then
		scenes:showwaitingotherchoose(false)

		scenes:show_hasselect(0,false)  --隐藏所有的已选“筒”，“条”
		scenes:show_hasselect(1,false)
		scenes:show_hasselect(2,false)
		scenes:show_hasselect(3,false)
	end

	scenes:hideAllSelect()
end
----------------------------------------------------------------------------------------------------------------

--抓牌相关
--广播抓牌用户   4006
function JXMJReceiveHandle:SVR_PLAYING_UID_BROADCAST(pack)

	dump(pack,"-----广播抓牌用户-----")

	local scenes  = SCENENOW['scene']
	if SCENENOW['name'] ~= run_scene_name then
		return
	end

    if pack.tgTime > 0 then
        PLAY_CARD_TIME_MAX = pack.tgTime
    end

	local playerType = cardUtils:getPlayerType(JXMJ_SEAT_TABLE[pack.uid])
	local seatId = JXMJ_SEAT_TABLE[pack.uid ]

	if playerType ~= CARD_PLAYERTYPE_MY then
		GamePlaneOperator:getNewCard(playerType, 0)
        GamePlaneOperator:hideControlPlane()
	end

	JXMJ_REMAIN_CARDS_COUNT = pack.simplNum
	GamePlaneOperator:showRemainCardsCount()
end

--通知我抓的牌   3002
function JXMJReceiveHandle:SVR_OWN_CATCH_BROADCAST(pack)

	dump(pack,"-----通知我抓的牌-----")

	local scenes = SCENENOW['scene']

	if SCENENOW['name'] ~= run_scene_name then
		return
	end

    if pack.tgTime > 0 then
        PLAY_CARD_TIME_MAX = pack.tgTime
    end
    

    Jx_PengCard = 0
    --显示剩余牌数
	JXMJ_REMAIN_CARDS_COUNT = JXMJ_REMAIN_CARDS_COUNT - 1
	GamePlaneOperator:showRemainCardsCount()

    --刷新手牌以显示听牌队列
	local tingSeq = pack.tingCards
          TINGSEQ = tingSeq
	local value = bit.band(pack.card, 0xFF)


        -- 重绘自己手牌的数据
    GamePlaneOperator:redrawGameInfoForOperate(CARD_PLAYERTYPE_MY, pack, value)

	local controlTable = cardUtils:getControlTable(pack.handle, pack.card, 2, pack.cards)

	if controlTable.type == CONTROL_TYPE_NONE or controlTable.type == CONTROL_TYPE_TING then
		--todo
		D3_CHUPAI = 1
	else
		D3_CHUPAI = 2
	end

	GamePlaneOperator:showControlPlane(controlTable)

	GamePlaneOperator:setDianNodeBytingpai()

end
---------------------------------------------------------------------------------------------------------------
--广播用户出牌
function JXMJReceiveHandle:SVR_SEND_MAJIANG_BROADCAST(pack)

	dump(pack,"-----广播用户出牌-----")

	local scenes    = SCENENOW['scene']
	if SCENENOW['name'] ~= run_scene_name then
		return
	end
	local uid = pack.uid
	if uid == USER_INFO["uid"] then
		D3_CHUPAI = 0
	end
	--移除用户准备标志
	GamePlaneOperator:setReadyStatus(CARD_PLAYERTYPE_MY, false)
	GamePlaneOperator:setReadyStatus(CARD_PLAYERTYPE_LEFT, false)
	GamePlaneOperator:setReadyStatus(CARD_PLAYERTYPE_RIGHT, false)
	GamePlaneOperator:setReadyStatus(CARD_PLAYERTYPE_TOP, false)

	local value = bit.band(pack.card, 0xFF)

	local handleResult = cardUtils:getControlTable(pack.handle, value, 1)

	--if JXMJ_ROOM.tuoguan_ing == 1 then

		if uid ~= USER_INFO["uid"] then
			GamePlaneOperator:showControlPlane(handleResult)
		end

		local seatId = JXMJ_SEAT_TABLE[uid]
		local playerType = cardUtils:getPlayerType(seatId)
		GamePlaneOperator:showNetworkImg(playerType, false)
		local tag = cardUtils:playCard(seatId, value)
		GamePlaneOperator:playCard(playerType, tag, value)
		voiceUtils:playCardSound(seatId,pack.card)
		if playerType == CARD_PLAYERTYPE_MY then
			GamePlaneOperator:hideDianNodeBytingpai()
		end

	--[[else
		if uid ~= USER_INFO["uid"] then
			GamePlaneOperator:showControlPlane(handleResult)
			local seatId = JXMJ_SEAT_TABLE[uid ]
			local playerType = cardUtils:getPlayerType(seatId)
			GamePlaneOperator:showNetworkImg(playerType, false)
			local tag = cardUtils:playCard(seatId, value)
			GamePlaneOperator:playCard(playerType, tag, value)
			voiceUtils:playCardSound(seatId,pack.card)
			if playerType == CARD_PLAYERTYPE_MY then
				GamePlaneOperator:hideDianNodeBytingpai()
			end
		end
	end--]]
	
end
---------------------------------------------------------------------------------------------------------------
--游戏广播相关
--广播结束游戏 没用
function JXMJReceiveHandle:SVR_GAME_OVER(pack)




end

---------------------------------------------------------------------------------------------------------------

--胡牌
--胡牌协议 1106
function JXMJReceiveHandle:SVR_HUPAI_BROADCAST(pack)

	--dump(pack,"-----胡牌协议-----")

	require("hall.recordUtils.RecordUtils"):closeRecordFrame()
	JXMJ_GAME_STATUS = 0

    -- for i,v in pairs(pack.hucontent) do

	-- 	local seatId = JXMJ_SEAT_TABLE[pack.hucontent[i].uid ]
	-- 	local playerType = cardUtils:getPlayerType(seatId)
		
	-- 	GamePlaneOperator:showCardsForHu(playerType, pack.hucontent[i].remainCards,pack.hucontent[i].card)
	-- end


    liujuFlag = false

end


--显示自摸
function JXMJReceiveHandle:show_zimo_tip(index,hu_type)

	--dump(index,"-----显示自摸-----")
	--dump(hu_type,"-----显示自摸-----")

	local config = {
		[0] = {['x'] = 480,['y'] = 185},
		[1] = {['x'] = 320,['y'] = 306},
		[2] = {['x'] = 480,['y'] = 380},
		[3] = {['x'] = 610,['y'] = 306}
		}

	local scenes  = SCENENOW['scene']

	if SCENENOW["name"]~= run_scene_name then
		return
	end

	local object    = scenes:getChildByName("hashu"..index)
	if object then
		object:removeSelf()
	end

	local pos_x,pos_y = scenes:gettimerpos()
	if hu_type == 1 then
		local path_hu = CARD_PATH_MANAGER:get_card_path("path_hu")
	 	local object  = display.newSprite(path_hu)
		object:addTo(scenes)
		object:pos(config[index]['x'],config[index]['y'])

		 if index == 0 then
		 	show_zimo_effect(scenes,pos_x,pos_y,hu_type)
		 end
	end

	if hu_type == 2 then
		 local path_zimo = CARD_PATH_MANAGER:get_card_path("path_zimo")
		 local object  = display.newSprite(path_zimo)
		 object:addTo(scenes)
		 object:pos(config[index]['x'],config[index]['y'])

		 if index == 0 then
		 	show_zimo_effect(scenes,pos_x,pos_y,hu_type)
		 end
	end

end
------------------------------------------------------------------------------------------------------------------
--红中游戏结束时协议顺序   胡了4013---4008    (最后一局)4008---5100     (解散组局) 5100
--结算相关
--结算协议  6008
function JXMJReceiveHandle:SVR_ENDDING_BROADCAST(pack)

	dump(pack,"----一盘结束，进行结算-----")

	JXMJ_ENDING_DATA = pack

    --流局与否判断
	JXMJ_ENDING_DATA['type'] = 0

    local flag = false
    if --[[isGoldGame == 1 and--]] JXMJ_ROUND == JXMJ_TOTAL_ROUNDS then
        flag = true
    end
    -- require(TpackageName..".RoundEndingLayer"):showZhuaniao(JXMJ_ENDING_DATA, flag)
	-- end,0.5)
    JX_is_GenDa = {0,0,0,0}
		
	local time = GamePlaneOperator:setAndShow_zhama_vw(pack.birdCards)
	SCENENOW["scene"]:stopAllActions()
	SCENENOW["scene"]:performWithDelay(function()
        local GameResult = require(TpackageName..".view.GameResult").new(pack)
        GameResult:setName("GameResult")
		SCENENOW["scene"]:addChild(GameResult)

		for k,player in pairs(pack.players) do
			local playerType = cardUtils:getPlayerType(player.seat_id)
			GamePlaneOperator:updateUserCoins(playerType, player.coins)
		end
	end, time+1)

	for k,player in pairs(pack.players) do
		local playerType = cardUtils:getPlayerType(player.seat_id)
		local huCard = 0
		if player.hucontent then
			local hucontent = player.hucontent[1]
			local hutype = hucontent.hutype
			if hutype == 1 then 
				huCard = hucontent.pinghu[1].huCard
			else
				huCard = hucontent.zimo[1].huCard
			end
		end
		GamePlaneOperator:showCardsForHu(playerType, player.remainCards, huCard)
	end
end
-------------------------------------------------------------------------------------------------------------------

--组局相关
--请求获取筹码返回
function JXMJReceiveHandle:SVR_GET_CHIP(pack)
	-- if bm.isGroup then
    if require("hall.gameSettings"):getGameMode() == "group" then
		--todo
		require("majiang.gameScene"):onNetGetChip(pack)
	end
end

--请求兑换筹码返回
function JXMJReceiveHandle:SVR_CHANGE_CHIP(pack)

	--dump(pack, "-----请求兑换筹码返回------")
	-- if bm.isGroup  then
    if require("hall.gameSettings"):getGameMode() == "group" then

		require("majiang.gameScene"):onChipSuccess(pack)
	end
end

--组局时长
function JXMJReceiveHandle:SVR_GROUP_TIME(pack)
	dump(pack, "-----组局时长-----")

	--  加入当前游戏模式是组局 if bm.isGroup then
    if require("hall.gameSettings"):getGameMode() == "group" then
    	--记录当前局数
		JXMJ_ROUND = pack.round
		--记录总局数
		JXMJ_TOTAL_ROUNDS = pack.round_total
    end

    if JXMJ_TOTAL_ROUNDS == 0 then
        SCENENOW['scene']:hideInviteCode()
    end
    
    GamePlaneOperator:showRemainCardsCount()
    --add by JXy 2019-7-17 游戏没有开始屏蔽解散房间
	SCENENOW["scene"].GameRound = pack.round
	SCENENOW["scene"]:showCopyInviteBtn(true)
end

--组局排行榜（一局结算之后返回的数据）    正常情况下解散才走这边  0x5100
function JXMJReceiveHandle:SVR_GROUP_BILLBOARD(pack)
	dump(pack,"----5100 ----")
    is_End = true
    if pack then
        local disaband_flag = false
        if  JXMJ_ROUND <=1  then
             disaband_flag =true
        end
    	JXMJ_GROUP_ENDING_DATA = pack
		--if not JXMJ_ENDING_DATA then--没有单局结算的话
		--	if JXMJ_GROUP_ENDING_DATA then --总结算
		--		dump("-----333")
		--		dump(JXMJ_GROUP_ENDING_DATA, "--JXMJ_GROUP_ENDING_DATA")
		--		require(TpackageName ..".GroupEndingLayer"):showGroupResult(JXMJ_GROUP_ENDING_DATA)
		--	end
		--end
    end
end

--组局历史记录
function JXMJReceiveHandle:SVR_GET_HISTORY(pack)

	--dump(pack, "-----组局历史记录-----")

    if pack then
        -- if bm.isGroup then
    	if require("hall.gameSettings"):getGameMode() == "group" then
            require("majiang.gameScene"):onNetHistory(pack)
        end
    end
end
-----------------------------------------------------------------------------------------------------------------------------

--组局解散相关
--没有此房间，解散房间失败
function JXMJReceiveHandle:G2H_CMD_DISSOLVE_FAILED(pack)

	--dump("", "没有此房间，解散房间失败")

	require("hall.GameTips"):showTips("解散房间失败","disbandGroup_fail",2)
end

--广播桌子用户请求解散组局
function JXMJReceiveHandle:SERVER_BROADCAST_REQUEST_DISSOLVE_GROUP(pack)

	--dump("", "广播桌子用户请求解散组局")

	-- require("hall.GameTips"):showTips("确认解散房间","cs_request_disbandGroup",1)
end

--广播桌子用户成功解散组局 103a
function JXMJReceiveHandle:SERVER_BROADCAST_DISSOLVE_GROUP(pack)
	dump(pack, "广播桌子用户成功解散组局")
	-- require("hall.GameTips"):showTips("解散房间成功","cs_disbandGroup_success",3)
    SCENENOW["scene"]:showBtnByUserStatus(false)
	if SCENENOW["scene"]:getChildByName("layer_tips") then
        SCENENOW["scene"]:removeChildByName("layer_tips")
	end
	if not JXMJ_ENDING_DATA then--没有单局结算的话
		if JXMJ_GROUP_ENDING_DATA then --总结算
			dump("-----333")
			require(TpackageName ..".GroupEndingLayer"):showGroupResult(JXMJ_GROUP_ENDING_DATA)
		else
			dump("----444")
			--require("hall.GameCommon"):gExitGroupGame(USER_INFO["enter_mode"],CLUB_ID)
		end
	end

end

--广播桌子用户解散组局 ，解散组局失败
function JXMJReceiveHandle:SERVER_BROADCAST_FORBIT_DISSOLVE_GROUP(pack)

	--dump("", "广播桌子用户解散组局 ，解散组局失败")
	if SCENENOW["scene"]:getChildByName("layer_tips") then
        SCENENOW["scene"]:removeChildByName("layer_tips")
	end
	require("hall.GameTips"):showTips("解散房间失败", "disbandGroup_fail", 2, "用户拒绝解散房间")
end

--广播当前组局解散情况
function JXMJReceiveHandle:G2H_CMD_REFRESH_DISSOLVE_LIST(pack)

	--dump(pack, "-----广播当前组局解散情况-----")
	--dump(bm.Room, "-----广播当前房间情况-----")

	local applyId = pack.applyId
	local agreeNum = pack.agreeNum
	local agreeMember_arr = pack.agreeMember_arr

	local disband_table = {}

	--申请解散者信息
	local applyer_info = {}
	if applyId == USER_INFO["uid"] then
        local player_table = {}
        player_table["playerName"] = "我"
        player_table["state"] = "申请"
        table.insert(disband_table, player_table)
		-- showMsg = "您申请解散房间，请等待其他玩家同意（超过5分钟未做选择，则默认同意）" .. "\n"
	else
        local player_table = {}
		local seatId = JXMJ_SEAT_TABLE[applyId ]
		if seatId then
			--todo
			local userInfo = JXMJ_USERINFO_TABLE[seatId ]

			if userInfo then
				--todo
				local nickName = userInfo.nick

                player_table["playerName"] = nickName
                player_table["state"] = "申请"
                table.insert(disband_table, player_table)

				-- showMsg = "玩家【" .. nickName .. "】申请解散房间，请等待其他玩家同意（超过5分钟未做选择，则默认同意）" .. "\n"
			end

		end

	end

	local isMyAgree = 0
	if applyId ~= USER_INFO["uid"] then
		--假如申请者不是自己，添加自己的选择情况
		if agreeNum > 0 then
			for k,v in pairs(agreeMember_arr) do
				if v == USER_INFO["uid"] then
					isMyAgree = 1
					break
				end
			end
		end

        local player_table = {}
        player_table["playerName"] = "我"

        if isMyAgree == 1 then
            player_table["state"] = "同意"
        else
            player_table["state"] = "等待选择"
        end

        player_table["icon"] = USER_INFO["icon_url"]

        table.insert(disband_table, player_table)

		-- if isMyAgree == 1 then
		-- 	showMsg = showMsg .. "  【我】已同意" .. "\n"
		-- else
		-- 	showMsg = showMsg .. "  【我】等待选择" .. "\n"
		-- end

	end

	--显示其他人情况
		if JXMJ_USERINFO_TABLE then
			for k,v in pairs(JXMJ_USERINFO_TABLE) do
				local uid = v.uid
				--排除掉申请者，申请者不需要显示到这里
				if uid ~= applyId and uid ~= USER_INFO["uid"] then

					--记录当前用户是否已经同意
					local isAgree = 0
					if agreeNum > 0 then
						for k,v in pairs(agreeMember_arr) do
							if uid == v then
								--当前用户已经同意
								isAgree = 1
								break
							end
						end
					end

                    local player_table = {}

					local nickName = v.nick
					if nickName ~= nil then

                        player_table["playerName"] = nickName

                        if isAgree == 1 then
                            player_table["state"] = "同意"
                        else
                            player_table["state"] = "等待选择"
                        end

                        player_table["icon"] = v.photoUrl

                        table.insert(disband_table, player_table)

						-- if isAgree == 1 then
						-- 	showMsg = showMsg .. "  【" .. nickName .. "】已同意" .. "\n"
						-- else
						-- 	showMsg = showMsg .. "  【" .. nickName .. "】等待选择" .. "\n"
						-- end

					end

				end
			end
		end


	local function agree_disband(value)
		sendHandle:C2G_CMD_REPLY_DISSOLVE_ROOM(value)
	end

	if applyId == USER_INFO["uid"] then
		--假如申请者是自己，则直接显示其他用户的选择情况
		require("hall.GameTips"):showDisbandNewTips("提示", "agree_disbandGroup", 4, disband_table)
	else
		--申请者不是自己，根据自己的同意情况进行界面显示
		if isMyAgree == 1 then
			require("hall.GameTips"):showDisbandNewTips("提示", "agree_disbandGroup", 4, disband_table)
		else
			require("hall.GameTips"):showDisbandNewTips("提示", "new_request_disbandGroup", 1, disband_table,agree_disband)
		end
	end

	--if applyId == USER_INFO["uid"] then
	--	--假如申请者是自己，则直接显示其他用户的选择情况
	--	require("hall.GameTips"):showDisbandNewTips("提示", "agree_disbandGroup", 4, disband_table)
	--else
	--	--申请者不是自己，根据自己的同意情况进行界面显示
	--	if isMyAgree == 1 then
	--		require("hall.GameTips"):showDisbandNewTips("提示", "agree_disbandGroup", 4, disband_table)
	--	else
	--		require("hall.GameTips"):showDisbandNewTips("提示", "JXMJ_request_disbandGroup", 1, disband_table)
	--	end
	--end
end

---------------------------------------------------------------------------------------------------------------
--聊天相关
--收到聊天消息
function JXMJReceiveHandle:CHAT_MSG( pack )
	--dump(pack, "================CHAT_MSG========================")
	local scenes         = SCENENOW['scene']

	if SCENENOW['name'] ~= run_scene_name then
		return
	end

	local config = {[0]={['x'] = 480,['y'] = 200,},
					[1]={['x'] = 300,['y'] = 250,},--左
					[2]={['x'] = 480,['y'] = 450,},--上
					[3]={['x'] = 750,['y'] = 300,},--右
	}

	local msg = pack.msg or "nothing to get"
	local index = self:getIndex(pack.uid or USER_INFO["uid"])

	local niu_txt = scenes:getChildByName("chat_msg"..tostring(index))
	if niu_txt ~= nil then niu_txt:removeSelf() end

	local params =
    {
        text = msg,
        font = "res/res/fonts/fzcy.ttf",
        size = 25,
        color = cc.c3b(255,0,0),
        align = cc.TEXT_ALIGNMENT_CENTER,
        valign = cc.VERTICAL_TEXT_ALIGNMENT_TOP,
    }
    niu_txt =  display.newTTFLabel(params)
    niu_txt:enableShadow(cc.c4b(255,0,0,255), cc.size(1,0))
    scenes:addChild(niu_txt, "3000", "chat_msg"..tostring(index))
    niu_txt:setPositionX(config[index].x)
    niu_txt:setPositionY(config[index].y)

    local action_deley = cc.DelayTime:create(0.5)
    local action_move = cc.MoveBy:create(0.5,cc.p(0,-80))
    local action_reself = cc.RemoveSelf:create()
    local action_seq = cc.Sequence:create(action_deley,action_move,action_reself)
    niu_txt:runAction(action_seq)
end
---------------------------------------------------------------------------------------------------------------
--比赛相关
function JXMJReceiveHandle:s2c_JOIN_MATCH_RETURN(pack)
	--print("===recieve====0x211====================")
	--dump(pack)
	--print("UID------------------",UID)
    USER_INFO["match_id"] = pack["Matched"]
	local pack = bm.server:createPacketBuilder(PROTOCOL.CLI_LOGIN_ROOM_GROUP)
    :setParameter("tableid", pack.Matched)
    :setParameter("nUserId", USER_INFO["uid"])
    :setParameter("strkey", json.encode("kadlelala"))
    :setParameter("strinfo", USER_INFO["user_info"])
    :setParameter("iflag", 1)
    :setParameter("version", 1)
    :setParameter("activity_id","")
    :build()
	bm.server:send(pack)
	--print("sending ------------------1001-------------")
end

function JXMJReceiveHandle:s2c_JOIN_MATCH_FAIL(pack)
	--print("0x7109==========return==========")
	--dump(pack)
	USER_INFO["match_fee"] = 0
    require("majiang.MatchSetting"):setJoinMatch(false)
end

function JXMJReceiveHandle:s2c_JOIN_MATCH_SUCCESS(pack)
	--print("0x7101==========return==========")
	--dump(pack)

	--重设玩家的金币数，这个是扣除了报名费
	USER_INFO["gold"] = pack.Score
	local scenes         = SCENENOW['scene']

	if SCENENOW['name'] =="majiang.MJselectChip"  then
		scenes:goldUpdate()
	end
	 require("majiang.MatchSetting"):setJoinMatch(true)


    if USER_INFO["match_fee"] then
        if USER_INFO["match_fee"] > 0 then
            bMatchJoin = true
            require("majiang.MatchSetting"):showMatchSignup(true,pack["MatchUserCount"],pack["totalCount"],pack["Costformatch"],"majiang",USER_INFO["curr_match_level"])
        end
    end

    USER_INFO["match_fee"] = pack["Costformatch"]

    --进入比赛模式
    --进入比赛模式
    require("hall.GameData"):enterMatch(4)
end

function JXMJReceiveHandle:s2c_OTHER_PEOPLE_JOINT_IN(pack)
	--print("0x7103==========return==========")
	--dump(pack)
	require("majiang.MatchSetting"):setJoinMatch(true)
	require("majiang.MatchSetting"):joinMatch(pack.Usercount,pack.Totalcount)
end

function JXMJReceiveHandle:s2c_QUIT_MATCH_RETURN(pack)
	--print(" 0x7110==========return==========")
	--dump(pack)
	-- require("majiang.MatchSetting"):setJoinMatch(false)

    if pack then
        local flag = pack["Flag"]
        -- 成功退赛
        if flag == 1 or flag == 2 then
            --退回报名费
			local scenes         = SCENENOW['scene']
            USER_INFO["gold"] = USER_INFO["gold"] + pack["nCostForMatch"]
			if SCENENOW['name'] =="majiang.MJselectChip"  then
				scenes:goldUpdate()
			end

            require("majiang.MatchSetting"):setJoinMatch(false)
            MajiangroomServer:quickRoom()

            local layer_sign = scenes:getChildByName("layer_sign")

            if layer_sign then
                local txt = layer_sign:getChildByName("layout_join"):getChildByName("txt_playercount")
                if txt then
                    local str = "退赛成功"
                    txt:setString(str)
                end
            end
            USER_INFO["match_fee"] = 0
            bMatchJoin = false


        else
            --失败原因
            --print("match logout failed,error type:"..pack["Errortype"])
            require("majiang.MatchSetting"):setJoinMatch(true)
        end

    end
end

function JXMJReceiveHandle:s2c_GAME_BEGIN_LOGIC(pack)
	--print("0x7104==========return==========")
	--dump(pack)

	bm.User={}
	bm.User.Seat      = pack.seat_id
	bm.User.Golf      = pack.gold or pack.Matchpoint
	bm.User.Pque      = nil

	JXMJ_ROOM={}
	JXMJ_ROOM.User      = {}
    JXMJ_ROOM.UserInfo  = {}
    JXMJ_ROOM.seat_uid  = {}
	JXMJ_ROOM.Card      = {}
	JXMJ_ROOM.Gang      = {}
	JXMJ_ROOM.base      = pack.base

	JXMJ_ROOM.tuoguan_ing = 0

	--bm.display_scenes("majiang.scenes.MajiangroomScenes")

	SCENENOW["scene"]:removeSelf()
	SCENENOW["scene"]=nil;

	local sc=require("majiang.scenes.MajiangroomScenes").new()
	SCENENOW["scene"] = sc
    --SCENENOW["scene"]:retain();
    SCENENOW["name"]  = "majiang.scenes.MajiangroomScenes";
	display.replaceScene(sc)
	local scenes   = sc

	--绘制自己的信息
	scenes:set_ower_info(USER_INFO["icon_url"],USER_INFO["nick"],pack["Matchpoint"],USER_INFO["sex"])

	--绘制其他玩家
	if pack.Usercount > 0  then
		for i,v in pairs(pack.other_players) do
			JXMJReceiveHandle:showPlayer(v)
		end
	end

	--绘制其他内容
	scenes:set_basescole_txt(JXMJ_ROOM.base)

	-- if bm.isGroup  then --
    if require("hall.gameSettings"):getGameMode() == "group" then
		USER_INFO["base_chip"]=JXMJ_ROOM.base;
		require("majiang.gameScene"):showTimer(bm.GroupTimer)

		require("majiang.gameScene"):checkChip(scenes)

	else
		SCENENOW["scene"]:gameReady();

	end
	majiangGameMode = 2
	require("hall.gameSettings"):setGameMode("match")
	require("majiang.MatchSetting"):setCurrentRound(pack["Round"],pack["Sheaves"])

    if scenes:getChildByName("match_win") then
        scenes:removeChildByName("match_win")
    end
    if scenes:getChildByName("match_lose") then
        scenes:removeChildByName("match_lose")
    end
    if scenes:getChildByName("match_wait") then
        scenes:removeChildByName("match_wait")
    end
    if scenes:getChildByName("match_result") then
        scenes:removeChildByName("match_result")
    end

end

function JXMJReceiveHandle:s2c_PAI_MING_MSG(pack)
	--print("0x7114==========return==========")
	--dump(pack)
end

function JXMJReceiveHandle:s2c_SVR_MATCH_WAIT(pack)
	--print("0x7113==========return==========")
	--dump(pack)
	SCENENOW["scene"]:removeSelf()
	SCENENOW["scene"]=nil;

	local sc=require("majiang.scenes.MajiangroomScenes").new()
	SCENENOW["scene"] = sc
    --SCENENOW["scene"]:retain();
    SCENENOW["name"]  = "majiang.scenes.MajiangroomScenes";
	display.replaceScene(sc)
	local scenes   = sc
	if tolua.isnull(scenes) == false then
	    USER_INFO["match_gold"] = pack["Matchpoint"]
		scenes:set_ower_info(USER_INFO["icon_url"],USER_INFO["nick"],pack["Matchpoint"],USER_INFO["sex"])
	    require("majiang.HallHttpNet"):MatchloadBattles(4)
	    require("majiang.MatchSetting"):setMatchState(1)
	end

	if pack["table_count"]>0 then
        require("majiang.MatchSetting"):showMatchWait(true,"majiang")
        return
    end
end

function JXMJReceiveHandle:s2c_GAME_STATE_MSG(pack)
	--print("0x7106==========return==========")
	--dump(pack)
	local scenes         = SCENENOW['scene']

	if SCENENOW['name'] ~= run_scene_name then
		return
	end
	if pack == nil then
		return
	end

    if pack["Tablecount"]>0 then
        require("majiang.MatchSetting"):showMatchWait(true,"majiang")
        return
    end

	local status = pack["Status"]
    if status==0 then --晋级
        if USER_INFO["match_rank"] == nil then
            USER_INFO["match_rank"] = 0
        end
        if USER_INFO["match_rank"] == 0 then
            USER_INFO["match_rank"] = pack["Maxnumber"]
        end
        -- self:showMatchWin(pack["Rank"],USER_INFO["match_rank"],currentRound)
        if pack["Tablecount"] == 0 then
            require("majiang.MatchSetting"):showMatchWin(pack["Rank"],USER_INFO["match_rank"],require("majiang.MatchSetting"):getCurrentRank(),"majiang")
        end
    elseif status==1 then --淘汰后显示结果
        require("majiang.MatchSetting"):setMatchResult(pack["Rank"],pack["Maxnumber"],pack["Strtime"],"majiang",require("majiang.MatchSetting"):getIncentive(pack["Level"],pack["Rank"]))
        require("majiang.MatchSetting"):showMatchLose(pack["Rank"],pack["Maxnumber"],require("majiang.MatchSetting"):getCurrentRank(),"majiang")
        bMatchStatus = 2
        local sp = display.newSprite():addTo(scenes)
        sp:performWithDelay(function()
            require("majiang.MatchSetting"):showMatchResult()
        end,5)
        audio.stopMusic(true)
    elseif status==2 then --赢了显示结果
    	audio.stopMusic(true)

        bMatchStatus = 2

        require("majiang.MatchSetting"):setMatchResult(pack["Rank"],pack["Maxnumber"],pack["Strtime"],"majiang",require("majiang.MatchSetting"):getIncentive(pack["Level"],pack["Rank"]))
		require("majiang.MatchSetting"):showMatchResult()
	end
end

function JXMJReceiveHandle:s2c_SVR_REGET_MATCH_ROOM(pack)

	----dump(pack)
	--重新调用1009部分的功能
	self:SVR_REGET_ROOM(pack)
	majiangGameMode = 2
	require("hall.gameSettings"):setGameMode("match")
	data_manager:set_game_mode(2)

	-- --print("recieve msg ----------7112--------------------------")
 --    --print("pack.m_nMatchRank--------------",pack.m_nMatchRank)--当前排名
 --    --print("pack.m_nPoint--------------",pack.m_nPoint)--当前积分
 --    --print("pack.m_strUserInfo--------------",pack.m_strUserInfo)--用户信息
    --pack.m_nplayecount

	--for index,user_data in pairs(pack.other_point) do
		-- --print("index.............",index)
		-- --print("user_data.m_userid--------------",user_data.m_userid)
		-- --print("user_data.m_nMatchRank--------------",user_data.m_nMatchRank)
		-- --print("user_data.m_nPoint--------------",user_data.m_nMatchRank)
	--end

	-- --print("index............over")
 --    --print("pack.m_nLevel--------------",pack.m_nLevel)
    USER_INFO["curr_match_level"] = pack.m_nLevel
    USER_INFO["match_fee"] = 100

    -- --print("pack.m_nSheaves--------------",pack.m_nSheaves)--第几局`
    -- --print("pack.m_nRound--------------",pack.m_nRound)--第几轮
    -- require("majiang.MatchSetting"):setCurrentRound(pack["m_nRound"],pack["m_nSheaves"])

    -- --print("pack.m_nLowPoint--------------",pack.m_nLowPoint)
    -- --print("pack.m_nNuber--------------",pack.m_nNuber)
    -- --print("pack.m_nCurrentCount--------------",pack.m_nCurrentCount)
    -- --print("pack.m_nstr--------------",pack.m_nstr)
    -- --print("pack.m_nFinalplayTimesInTable--------------",pack.m_nFinalplayTimesInTable)

    --require("majiang.HallHttpNet"):MatchloadBattles(4)

    data_manager:match_game_http(pack.m_nLevel)
    require("majiang.HallHttpNet"):requestIncentive(pack.m_nLevel)

 --    if pack.pHuSeatId == 1 then
	-- 	require("majiang.MatchSetting"):showMatchWait(true,"majiang")
	-- end
end
---------------------------------------------------------------------------------------------------------------
function JXMJReceiveHandle:remaidIP()
    local myIp = ""

    if JXMJ_MY_USERINFO.seat_id and JXMJ_USERINFO_TABLE[JXMJ_MY_USERINFO.seat_id ] then
        --todo
        myIp = JXMJ_USERINFO_TABLE[JXMJ_MY_USERINFO.seat_id ].ip
    end


    local ipTable = {}

    for k,v in pairs(JXMJ_USERINFO_TABLE) do
        if v.ip and v.ip ~= myIp then
            --todo
            if not ipTable[v.ip] then
                --todo
                ipTable[v.ip] = {}
            end
            table.insert(ipTable[v.ip], v.nick)
        end
    end

                local msg = ""
                for k,v in pairs(ipTable) do
                    if table.getn(v) > 1 then
                        --todo
                        for i=1,table.getn(v) do
                            msg = msg .. v[i] .. " "
                        end
                    end
                end

                if msg ~= "" then
                    --todo
                    require("hall.GameCommon"):showAlert(false, "提示：" .. msg .. "ip地址相同，谨防作弊", 300)
                    require("hall.GameCommon"):showAlert(true, "提示：" .. msg .. "ip地址相同，谨防作弊", 300)
                end
end

--获取当前坐下的玩家数量
function JXMJReceiveHandle:getOnSeatCount()

    local JX_PLAYER_COUNT = 0
    local audienceNum = 0

    for uid, seat_id in pairs(JXMJ_SEAT_TABLE) do
        if  seat_id >= 0 then
            JX_PLAYER_COUNT = JX_PLAYER_COUNT + 1
        else
            audienceNum = audienceNum + 1
        end
    end

    return JX_PLAYER_COUNT, audienceNum

end

--广播用户坐下 1031   其他用户进入房间
function  JXMJReceiveHandle:BROADCAST_USER_SIT_DOWN(pack)
    dump(pack, "1031_BROADCAST_USER_SIT_DOWN")


	if  USER_INFO["uid"] == pack.uid then
		--重定位逻辑
		MY_SEAT_ID = pack.seat_id
		JXMJ_MY_USERINFO.seat_id = MY_SEAT_ID
	end
	self:collectPlayerData(pack)
    if  USER_INFO["uid"] == pack.uid then
        --重定位逻辑
        --游戏过程中加入不会重定位
        if  JXMJ_GAME_STATUS == 0 then
            RELATIVE_SEAT_ID = MY_SEAT_ID
            dump(RELATIVE_SEAT_ID, "RELATIVE_SEAT_ID -- 1031")
            self:relocatePlayer()
            --self:collectPlayerData(pack)
        end
        SCENENOW['scene']:showCopyInviteBtn(true)
	else
		dump("")
		JXMJ_USERINFO_TABLE[pack.seat_id ].is_online = 1
		JXMJ_PLAYERS_INFOS[pack.uid].is_online = 1
		JXMJ_PLAYERS_INFOS[pack.uid].nick = pack.nick
		JXMJ_PLAYERS_INFOS[pack.uid].photoUrl = pack.photoUrl
		JXMJ_PLAYERS_INFOS[pack.uid].latitude = pack.latitude
		JXMJ_PLAYERS_INFOS[pack.uid].longitude = pack.longitude
		JXMJ_PLAYERS_INFOS[pack.uid].otherInfoJson = pack.otherInfoJson
		JXMJ_PLAYERS_INFOS[pack.uid].ip = pack.ip
		JXMJ_PLAYERS_INFOS[pack.uid].if_ready = pack.if_ready
		JXMJ_PLAYERS_INFOS[pack.uid].coins = pack.coins
		JXMJ_PLAYERS_INFOS[pack.uid].seat_id = pack.seat_id
		self:showPlayer(JXMJ_PLAYERS_INFOS[pack.uid])
    end

    if MY_SEAT_ID < 0 and OnSeatCount == JX_PLAYER_COUNT  then
        -- 隐藏坐下按钮，相当于准备状态
        SCENENOW['scene']:showBtnByUserStatus("ready")
    end

    --gps显示
    SCENENOW['scene']:showGPSButton()
end

--广播玩家站起 1032
function JXMJReceiveHandle:BROADCAST_USER_STAND_UP(pack)
    dump(pack, "------广播玩家站起1032------")
    local uid = pack.uid

    local seat_id = JXMJ_SEAT_TABLE[uid ]
    local playerType = cardUtils:getPlayerType(seat_id)
    if  playerType and not is_End then
        -- true表示不清出牌界面
        GamePlaneOperator:removePlayer(playerType, true)

        -- 将准备文本清空
        GamePlaneOperator:setReadyStatus(playerType, false)

        if isGoldGame == 0 then
            if pack.uid == USER_INFO["uid"] then
                JXMJ_MY_USERINFO.seat_id = -1
                SCENENOW['scene']:showBtnByUserStatus("stand")
                MY_SEAT_ID = -1
                JXMJ_MY_USERINFO.seat_id = MY_SEAT_ID
                if JXMJ_GAME_STATUS == 0 then
                    RELATIVE_SEAT_ID = 0
                    self:relocatePlayer()
                end
            elseif  MY_SEAT_ID < 0 and OnSeatCount < JX_PLAYER_COUNT then
                SCENENOW['scene']:showBtnByUserStatus("stand")
            end
        end

        if not is_End then
            JXMJ_SEAT_TABLE_BY_TYPE[playerType ] = nil
            JXMJ_SEAT_TABLE[pack.uid] = nil
            require("hall.view.userInfoView.userInfoView"):upDateUserInfo(uid, {}, "reset")
        end
    end
    -- 在座玩家信息表
    if not is_End then
        JXMJ_USERINFO_TABLE[seat_id] = nil
    end

    SCENENOW['scene']:showGPSButton()  
end

--广播玩家退出返回（离开房间） 1033
function JXMJReceiveHandle:BROADCAST_USER_QUIT_ROOM(pack)

    dump(pack, "------广播玩家退出返回1033------")
    dump(JXMJ_SEAT_TABLE, "----xx-----")
    local seat_id = JXMJ_SEAT_TABLE[pack.uid]

    -- if seat_id and seat_id >= 0 then
    --     local playerType = cardUtils:getPlayerType(seat_id)
    --     -- 最后一把，先不清界面，等待摊牌操作完成
    --     if  playerType and not is_End then
    --         GamePlaneOperator:removePlayer(playerType)
    --     end
    --     if not is_End then
    --         JXMJ_USERINFO_TABLE[seat_id ] = nil
    --         JXMJ_SEAT_TABLE_BY_TYPE[playerType ] = nil
    --     end
    -- end

    if not is_End then
        JXMJ_PLAYERS_INFOS[pack.uid ] = nil
        -- JXMJ_SEAT_TABLE[pack.uid] = nil
    end
    --[[    local dict = {}
        dict.uid = pack.uid
        require("hall.view.userInfoView.userInfoView"):upDateUserInfo(pack.uid, {}, "reset")]]

    if  pack.uid == USER_INFO["uid"] and not is_End and not JXMJ_GROUP_ENDING_DATA then
        HEART_BEAT_TID = 0
        require("hall.GameCommon"):gExitGroupGame(USER_INFO["enter_mode"],CLUB_ID)
    end

end

--重新显示游戏桌面（坐下之后）
function JXMJReceiveHandle:relocatePlayer()
    dump(JXMJ_SEAT_TABLE, "-------- JXMJ_SEAT_TABLE:")
    GamePlaneOperator:reSetPlayerPlane()
    for uid, seat_id in pairs(JXMJ_SEAT_TABLE) do
		dump(seat_id,"seat_id-relocatePlayer")
        if seat_id >= 0 then
            local userInfo =  JXMJ_PLAYERS_INFOS[uid]
            if userInfo then
                self:showPlayer(userInfo)
            end
        end
    end
end

function JXMJReceiveHandle:BROADCAST_CHANGE_COINS(pack)
    dump(pack, "--- 4800 扣台费 -----")
    local myChangeCoins = 0
    for _, v in pairs(pack.changeCoinsInfo) do
        local uid = v.uid
        local seat_id = JXMJ_SEAT_TABLE[uid ]
        local coins = JXMJ_USERINFO_TABLE[seat_id ].coins
        local new_coins = coins + v.changeChip
        JXMJ_USERINFO_TABLE[seat_id ].coins = new_coins
        JXMJ_PLAYERS_INFOS[uid ].coins = new_coins

        local playerType = cardUtils:getPlayerType(seat_id)
        GamePlaneOperator:updateUserCoins(playerType, new_coins)

        local dict = {}
        dict.uid = uid
        dict.gold = JXMJ_USERINFO_TABLE[seat_id ].coins
        dump(dict, "------------ showPlayer  upDateUserInfo ---------")
        require("hall.view.userInfoView.userInfoView"):upDateUserInfo(dict.uid, dict, "gold")

        if uid == USER_INFO["uid"] then
            myChangeCoins = v.changeChip
        end
    end

    -- 展示扣台费文本
    --GamePlaneOperator:showTaiFeiTxt(myChangeCoins)
end


function JXMJReceiveHandle:SVR_TEST_CARD(pack)

    if SCENENOW["name"] ~= run_scene_name then
        return
    end
	local text = "成功"
    if pack.res == 1 then
        -- require("hall.GameTips"):showTips("提示", "", 3, "成功")
    else
		-- require("hall.GameTips"):showTips("提示", "", 3, "失败")
		text = "失败"
	end
	viewMgr:showTip({text = text})
end

function JXMJReceiveHandle:SVR_REQ_TEST_CARDS(pack)
    dump(pack, "---- SVR_REQ_TEST_CARDS ------")
    local scenes  = SCENENOW['scene']

    if SCENENOW["name"] ~= run_scene_name then
        return
    end

    if pack.cardCount > 0 then

        local ConfigPanel = SCENENOW["scene"]:getChildByName("ConfigPanel")
        if ConfigPanel then
            ConfigPanel:removeSelf()
        end

        local cardDict = {}
        for i,v in ipairs(pack.cards) do
            cardDict[v] = 1
        end

        local ableCards = {}
        for i,v in pairs(cardDict) do
            table.insert(ableCards, i)
        end

        local function CLI_SEND_TEST_CARD_FUNC(card)
            local pack = bm.server:createPacketBuilder(PROTOCOL.CLI_TEST_CARD)
            :setParameter("card", card)
            :build()
            bm.server:send(pack)
        end

	local maPath = TpackageName .. "/2DMahjongCard/res/newImage/down_holds/"
	require("hall.scene.verify.testConfig"):chooseCard(ableCards, maPath, CLI_SEND_TEST_CARD_FUNC, "快乐麻将")
    end
end

--接收服务器放回的指定用户信息pack111
function JXMJReceiveHandle:SVR_CHARGE_BROADCAST(pack)
    dump(pack,"pack111")
   
    local uid = pack.uid	
	local seatId = JXMJ_SEAT_TABLE[uid ]
    if not (seatId) then return end
	local playerType = cardUtils:getPlayerType(seatId)
	
    local userInfo = JXMJ_PLAYERS_INFOS[uid ]
    userInfo.coins = userInfo.coins + pack.chargeCoins
	GamePlaneOperator:updateUserCoins(playerType, userInfo.coins)
	
end

--托管相关
--广播用户托管
function JXMJReceiveHandle:SVR_ROBOT(pack)
	dump(pack,"-----广播用户托管-----")
	local scenes = SCENENOW['scene']
	if SCENENOW["name"] ~= run_scene_name then
		return
	end
	if pack.uid == USER_INFO["uid"] then
		local scenes  = SCENENOW['scene']
		if  pack.m_bAI  == 1 then
			scenes:TgState(true)
			JXMJ_ROOM.tuoguan_ing = 1
			-- scenes:show_tuoguan_layout(true)
		else
			scenes:TgState(false)
			JXMJ_ROOM.tuoguan_ing = 0
			-- scenes:show_tuoguan_layout(false)
		end
	end

end


--通知开始选漂 --0x110B
function JXMJReceiveHandle:BROADCAST_BEGIN_CHOSE_PIAO(pack)
    dump(pack,"BROADCAST_BEGIN_CHOSE_PIAO--pack--0x110B")
    if pack then
        --移除用户准备标志
        local scenes  = SCENENOW['scene']
        if SCENENOW['name'] ~= run_scene_name then
            return
        end

        JXMJ_ENDING_DATA = nil

        GamePlaneOperator:clearGameTableCards()
        
        GamePlaneOperator:clearAllReadyStatus()
        GamePlaneOperator:clearGameDatas()

        JXMJ_GAME_STATUS = 1
        scenes:hideCloseRoomButton()
        scenes:ShowSettingButton()
        scenes:hideShareButton()
        GamePlaneOperator:clearPiaoImg()

        GamePlaneOperator:showJiapiaoPlane(true)
    end
end

--广播选漂结果 --0x110C
function JXMJReceiveHandle:BROADCAST_CHOSE_PIAO_RESULT(pack)
    dump(pack,"广播选漂结果--BROADCAST_CHOSE_PIAO_RESULT--pack--0x110C")

    if pack then
        local uid = pack.uid    
        local seatId = JXMJ_SEAT_TABLE[uid]

        if not (seatId) then
            return 
        end

        if not pack.piaoNum then
            return
        end

        local playerType = cardUtils:getPlayerType(seatId)
        GamePlaneOperator:showPiaoImg(playerType, pack.piaoNum, true)
    end

end

function JXMJReceiveHandle:SVR_REFRESH_HAND_CARD(pack)
    dump(pack,"SVR_BROADCAST_ASK_HAIDI_CARD") 
    if pack then
        -- 重绘自己手牌的数据
        GamePlaneOperator:redrawGameInfoForOperate(CARD_PLAYERTYPE_MY, pack, 0)  --吃碰后手上没有牌的
    end
end

--广播色子 0x1111
function JXMJReceiveHandle:BROADCAST_SHAIZI(pack)
    dump(pack,"--广播色子 0x1110--BROADCAST_SHAIZI")
    if pack then

        local GameResult = SCENENOW["scene"]:getChildByName("GameResult")
        if GameResult then
            GameResult:removeSelf()
        end

        JXMJ_ENDING_DATA = nil
        GamePlaneOperator:clearAllReadyStatus()
        GamePlaneOperator:clearGameDatas()

        GamePlaneOperator:showShaiziAnimation(pack.shaizi_1,pack.shaizi_2)
    end
end

function JXMJReceiveHandle:BROADCAST_CHOICE_GENDA(pack)
    dump(pack,"--广播选择跟打 0x1111--BROADCAST_CHOICE_GENDA")
    if pack then

        local ConTractSeatId = pack.ConTractSeatId
        local forConTractSeatId = pack.forConTractSeatId

        local status = 1
        if JXMJ_MY_USERINFO.seat_id == ConTractSeatId or JXMJ_MY_USERINFO.seat_id == forConTractSeatId then
            status = 2
        end

        local name1 = JXMJ_USERINFO_TABLE[ConTractSeatId].nick
        local name2 = JXMJ_USERINFO_TABLE[forConTractSeatId].nick

        name1 = require("hall.GameCommon"):formatNick(name1 or " ")
        name2 = require("hall.GameCommon"):formatNick(name2 or " ")

        GamePlaneOperator:showPanelchoiceGZ(true,name1,name2,status)

        --如果是自己的承包 或者 被承包 
        GamePlaneOperator:showChenBao(cardUtils:getPlayerType(ConTractSeatId), 2, true)
        GamePlaneOperator:showChenBao(cardUtils:getPlayerType(forConTractSeatId), 1, true)
    end
end


function JXMJReceiveHandle:BROADCAST_GENDA_RESULT(pack)
    if pack then
        dump(pack,"----广播跟打结果 BROADCAST_GENDA_RESULT--")

        JX_is_GenDa[JXMJ_MY_USERINFO.seat_id+1] = 1

        if pack.chooseFlag == 2 then  --放弃跟打
            GamePlaneOperator:showChenBao(cardUtils:getPlayerType(pack.seatId), 3, true)
        else
            GamePlaneOperator:showChenBao(cardUtils:getPlayerType(pack.seatId), 4, true)
        end

        if JXMJ_MY_USERINFO.seat_id == pack.seatId then
            name1 = require("hall.GameCommon"):formatNick(name1 or " ")
            name2 = require("hall.GameCommon"):formatNick(name2 or " ")
            GamePlaneOperator:showPanelchoiceGZ(true,name1,name2,2)
        end
    end
end


--通知我抓的牌   3002
function JXMJReceiveHandle:SVR_OWN_CATCH_BROADCAST_AFTER_GENDA(pack)

    dump(pack,"-----跟打后通知我出牌-----")

    local scenes = SCENENOW['scene']

    if SCENENOW['name'] ~= run_scene_name then
        return
    end

    GamePlaneOperator:showPanelchoiceGZ(false,"","",2)

    --刷新手牌以显示听牌队列
    local tingSeq = pack.tingCards
          TINGSEQ = tingSeq
    local value = bit.band(pack.card, 0xFF)

    -- 重绘自己手牌的数据
    GamePlaneOperator:redrawGameInfoForOperate(CARD_PLAYERTYPE_MY, pack, value)

    local controlTable = cardUtils:getControlTable(pack.handle, pack.card, 2, pack.cards)

    if controlTable.type == CONTROL_TYPE_NONE or controlTable.type == CONTROL_TYPE_TING then
        D3_CHUPAI = 1
    else
        D3_CHUPAI = 2
    end

    GamePlaneOperator:showControlPlane(controlTable)

    GamePlaneOperator:setDianNodeBytingpai()
end


--抓牌相关
--广播抓牌用户   4006
function JXMJReceiveHandle:SVR_PLAYING_UID_BROADCAST_AFTER_GENDA(pack)
    dump(pack,"--1114---SVR_PLAYING_UID_BROADCAST_AFTER_GENDA-----")
    GamePlaneOperator:showPanelchoiceGZ(false,"","",2)
end

function JXMJReceiveHandle:SVR_BROADCAST_BAIDA_CARD(pack)
    dump(pack,"--1115---SVR_BROADCAST_BAIDA_CARD-----")
    if pack then
        Jx_BaiDa_Card = pack.baidaCard
        GamePlaneOperator:initBaidaPai(Jx_BaiDa_Card)
    end
end

return JXMJReceiveHandle

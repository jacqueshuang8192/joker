-- 旧玩法仍调用这些入口；大厅、代开房和分享战绩共用同一份预览与发送实现。
local ShareLayer = class("ShareLayer")
local function show(data)
    local scene = SCENENOW.scene
    if scene:getChildByName("shareLayer") then return end
    require("hall.share.ShareLayer").new(data):addTo(scene,9999999)
end

function ShareLayer:showShareLayerInHall()
    show({showType=1})
end

function ShareLayer:showShareLayer(title,url,imagePath,desc)
    show({showType=2,name=title,desc=desc,imagePath=imagePath,friendOnly=isShareFriend})
end

function ShareLayer:showShareLayerWithDaiKai(title,code,activity,level,imagePath,desc)
    show({showType=2,name=title,desc=desc,imagePath=imagePath,
        context={invitationCode=code,activityId=activity,level=level}})
end

function ShareLayer:captureScreenAndShare(pngName,channel,title,desc)
    show({showType=2,name=title,desc=desc,imagePath="screen",autoChannel=channel})
end

function ShareLayer:shareGroupResultForIOS()
    show({showType=2,name="我的战果",imagePath="screen"})
end

function ShareLayer:showShareLayerForBinding(title,url,imagePath,desc,wx,pyq)
    local function bind(button,channel)
        require("hall.TicketSkin").tap(button,function()
            local context = {}
            if USER_INFO.agentId and USER_INFO.agentName and USER_INFO.agentName ~= "" then
                context = {invitationCode="agent",activityId=USER_INFO.agentId,level=USER_INFO.agentName}
            end
            show({showType=2,name=title,desc=desc,imagePath=imagePath,autoChannel=channel,context=context})
        end)
    end
    bind(wx,"wx")
    bind(pyq,"pyq")
    return wx,pyq
end

function hideShareLayer()
    local layer = SCENENOW.scene:getChildByName("shareLayer")
    if layer then layer:removeSelf() end
end

--按照传入的分隔符，切割字符串
function LuaSplit(str, split_char)  
    if str == "" or str == nil then   
        return {};  
    end  
    local split_len = string.len(split_char)  
    local sub_str_tab = {};  
    local i = 0;  
    local j = 0;  
    while true do  
        j = string.find(str, split_char,i+split_len);--从目标串str第i+split_len个字符开始搜索指定串  
        if string.len(str) == i then   
            break;  
        end  
  
  
        if j == nil then  
            table.insert(sub_str_tab,string.sub(str,i));  
            break;  
        end;  
  
  
        table.insert(sub_str_tab,string.sub(str,i,j-1));  
        i = j+split_len;  
    end  
    return sub_str_tab;  
end
    
return ShareLayer
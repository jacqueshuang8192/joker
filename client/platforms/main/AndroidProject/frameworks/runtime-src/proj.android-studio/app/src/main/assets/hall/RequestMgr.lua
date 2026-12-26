local ReqMgr = class("RequestMgr")

function ReqMgr:ctor()
    cc(self):addComponent("components.behavior.EventProtocol"):exportMethods()
    self._eventHandles = {}
end

------------------------------------------------------------

function ReqMgr:addHandle(key, eventNames) --监听事件
    if not eventNames or not key then return end
    for k,eventName in pairs(eventNames) do
        local name = key..eventName
        local eventHandle = self._eventHandles[name]
        if not eventHandle then
            self._eventHandles[name] = self:addEventListener(eventName, handler(self, self.handleEvent))
        end
    end
    dump(self._eventHandles, "当前事件-------------")
end

function ReqMgr:delHandle(key, eventNames)   --删除事件
    if not eventNames or not key then return end
    for k,eventName in pairs(eventNames) do
        local name = key..eventName
        local eventHandle = self._eventHandles[name]
        if eventHandle then
            self:removeEventListener(eventHandle)
            self._eventHandles[name] = nil
        end
    end
    dump(eventNames, "删除事件当前文件夹:"..key.."---------")
end

function ReqMgr:addOneHandle(key, eventName) --监听事件
end

function ReqMgr:delOneHandle(key, eventName)   --删除事件
end

function ReqMgr:handleEvent(event) --接收事件
    -- 同一事件名若挂载了多模块监听句柄，保证单次请求分发仅执行一次业务回调
    if not event or event._handled then return end
    event._handled = true
    local callback = event.callback
    if callback then
        callback(event)
    end
end

function ReqMgr:dispatchHandle(name, sData, callback, param) --发送事件
    local raw = sData and sData.netData
    local ok, netData = true, raw
    if type(raw) ~= "table" then
        ok, netData = pcall(json.decode, raw)
    end
    if not ok or type(netData) ~= "table" then
        netData = { returnCode = -1, error = "服务响应异常，请稍后重试" }
    end
    local net = sData and sData.net
    netData.returnCode = tonumber(netData.returnCode) or -1
    param = param or {}
    self:dispatchEvent({ name = name, netData = netData, callback = callback , param = param , net = net })
end

function ReqMgr:request(interfaceName, data, callback, param, httpType, isLoading, http)
    if isLoading == nil then
        isLoading = true
    end
    if http == nil then
        http = HttpAddr
    end
    local this = self
    if not httpType then httpType = "POST" end
    if isLoading == true then
        require(NetworkLoadingView_filePath):showLoading("正在加载")
    end
    local interfaceName1 = string.split(interfaceName, "__")
    interfaceName1 = interfaceName1[1]
    local okWr, wr = pcall(require, "hall.WalletRequests")
    local isWalletTracked = PURE_JAVA_HALL and okWr and type(wr) == "table" and type(wr.tracked) == "table" and wr.tracked[interfaceName1] ~= nil
	cct.createHttRq({
        url = http .. interfaceName1,
        date = data,
        type_= httpType,
        isshowfailTip = false,
        onUncertain = isWalletTracked and function()
            if isLoading == true then
                require(NetworkLoadingView_filePath):removeView(11)
            end
            this:dispatchEvent({
                name = interfaceName,
                netData = { returnCode = -1, error = "交易结果待确认", uncertain = true },
                callback = callback,
                param = param or {},
            })
        end or nil,
        onFailure = (not isWalletTracked) and function()
            if isLoading == true then
                require(NetworkLoadingView_filePath):removeView(11)
            end
            this:dispatchEvent({
                name = interfaceName,
                netData = { returnCode = -1, error = "网络异常，请稍后重试" },
                callback = callback,
                param = param or {},
            })
        end or nil,
        callBack = function(res)
            if isLoading == true then
                require(NetworkLoadingView_filePath):removeView(11)
            end
            this:dispatchHandle(interfaceName, res, callback, param)
        end 
    })
end

function ReqMgr:getAddress( latitude, longitude, uid )
    if latitude and longitude and uid and g_hall_addresss and not g_hall_addresss[uid] then
        local tab = {}
        tab.ak = BAIDU_AK
        tab.output = "json"
        tab.coordtype = "wgs84ll"
        tab.location = latitude..","..longitude
        local http = "https://api.map.baidu.com/reverse_geocoding/v3/"
        cct.createHttRq({
            url = http,
            date = tab,
            isshowfailTip = false,
            onFailure = function() end,
            callBack = function(data)
                local ok, decodeData = pcall(json.decode, data and data.netData)
                if ok and type(decodeData) == "table" and decodeData.status == 0 and type(decodeData.result) == "table" then
                    local result = decodeData.result
                    local country = type(result.addressComponent) == "table" and (result.addressComponent.country or "") or ""
                    local address = country .. (result.formatted_address or "")
                    if address ~= "" then
                        g_hall_addresss[uid] = address
                    end
                    print(latitude,longitude)
                end
            end 
        })
    end
end

return ReqMgr
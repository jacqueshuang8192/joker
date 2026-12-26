<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" import="java.util.Map,org.springframework.web.util.HtmlUtils" %>
<!doctype html>
<html lang="zh-CN">
<head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>充值收银台</title></head>
<body>
<% Map<?,?> fields=(Map<?,?>)request.getAttribute("fields"); if(fields!=null) { %>
<form id="checkout" action="<%=HtmlUtils.htmlEscape((String)request.getAttribute("address"))%>" method="<%="get".equals(request.getAttribute("method"))?"get":"post"%>">
    <% for (Map.Entry<?,?> entry : fields.entrySet()) { if(entry.getValue()!=null) { %>
    <input type="hidden" name="<%=HtmlUtils.htmlEscape(entry.getKey().toString())%>" value="<%=HtmlUtils.htmlEscape(entry.getValue().toString())%>">
    <% }} %>
    <button type="submit">前往收银台</button>
</form>
<script>document.getElementById('checkout').submit();</script>
<% } else { %><p>请从游戏商城选择充值商品。</p><% } %>
</body></html>

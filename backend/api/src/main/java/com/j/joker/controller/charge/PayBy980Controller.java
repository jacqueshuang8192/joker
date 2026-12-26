package com.j.joker.controller.charge;

import com.alibaba.fastjson.JSON;
import com.j.joker.core.util.ConfigUtil;
import com.j.joker.core.util.StringUtil;
import com.j.joker.constants.Constants;
import com.j.joker.service.charge.PayBy980Service;
import com.j.joker.utils.InfServerException;
import com.j.joker.utils.XMLUtil;
import com.j.joker.utils.XmlUtils;
import com.j.joker.vo.response.Response;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.Parameter;
import org.apache.log4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.ModelAndView;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.util.*;

@Tag(name = "sf支付接口")
@RequestMapping(value = "/sfPay")
@Controller
public class  PayBy980Controller {
    @org.springframework.beans.factory.annotation.Autowired
    private com.j.joker.operations.Channels channels;

    private void requireMerchant(String... properties) {
        for(String property:properties) {
            String value=ConfigUtil.get(property);
            if(value==null || value.isBlank()) throw unavailable();
        }
    }

    private static org.springframework.web.server.ResponseStatusException unavailable() {
        return new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"充值渠道尚未完整配置");
    }

    private String checkoutAddress(String property) {
        requireMerchant(property);
        try {
            var address=java.net.URI.create(ConfigUtil.get(property));
            String host=address.getHost();
            if(host!=null && address.getUserInfo()==null && ("https".equalsIgnoreCase(address.getScheme()) ||
                    ("http".equalsIgnoreCase(address.getScheme()) && Set.of("127.0.0.1","localhost").contains(host))))
                return address.toASCIIString();
        } catch(IllegalArgumentException ignored) { }
        throw unavailable();
    }

    private ModelAndView checkout(String address,String method,Map<String,String> fields) {
        return new ModelAndView("checkout",Map.of("address",address,"method",method,"fields",fields));
    }

    private static final Logger log = Logger.getLogger(PayBy980Controller.class);

    @Autowired
    private PayBy980Service payBy980Service;

    @ResponseBody
    @RequestMapping(value = "/payOrder", method = { RequestMethod.POST, RequestMethod.GET})
//    @Operation(summary = "sf订单支付接口", responses = @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Response.class))))
    public ModelAndView payOrder(
            @Parameter(required = false, name = "XYUid", description = "XYUid") @RequestParam(value = "XYUid", required = false) Long xyUid,
            @Parameter(required = true, name = "userId", description = "用户id") @RequestParam(value = "userId") Long userId,
            @Parameter(required = true, name = "goodsId", description = "商品id") @RequestParam(value = "goodsId") Long goodsId,
            @Parameter(required = true, name = "amount", description = "商品数量") @RequestParam(value = "amount") Integer amount,
            @Parameter(name = "payType", description = "支付类型 wei_qr:微信支付   qq_qr:QQ支付", required = false) @RequestParam(value = "payType") String payType,
            @Parameter(required = false, name = "interfaceType", description = "接口类型，JSON传J，JSONP传P") @RequestParam(required = false, value = "interfaceType") String interfaceType,
            HttpServletRequest request,Model model) {
        if (xyUid != null && !Objects.equals(xyUid, userId)) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "禁止代他人创建支付订单");
        }
        checkOrderRateLimit(request, userId);
        channels.requireOpen("recharge");
        requireMerchant("pay.980.id","pay.980.key","pay.980.callBack","pay.980.tongdao");
        String address=checkoutAddress("pay.980.url");
        return checkout(address,"post",payBy980Service.payOrder(userId,goodsId,amount,payType));
    }

    @ResponseBody
    @RequestMapping(value = "payOrderCallback", method = { RequestMethod.GET, RequestMethod.POST }, produces = "application/json; charset=utf-8")
    @Operation(summary = "sf支付回调接口", responses = @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Response.class))))
    public String payOrderCallback(
            @Parameter(required = false, name = "memberid", description = "商户Id") @RequestParam(required = false,value = "memberid") String memberid,
            @Parameter(required = false, name = "orderid", description = "orderid") @RequestParam(required = false,value = "orderid") String orderid,
            @Parameter(required = false, name = "amount", description = "amount") @RequestParam(required = false,value = "amount") String amount,
            @Parameter(required = false, name = "datetime", description = "datetime") @RequestParam(required = false,value = "datetime") String datetime,
            @Parameter(required = false, name = "returncode", description = "returncode") @RequestParam(required = false,value = "returncode") String returncode,
            @Parameter(required = false, name = "sign", description = "sign") @RequestParam(required = false,value = "sign") String sign,


            HttpServletRequest request) {
        requireMerchant("pay.980.id", "pay.980.key");
        try {

            String result = payBy980Service.payOrderCallback(memberid,orderid,datetime,returncode,amount,sign);
            return result;

        } catch (InfServerException ie) {
            log.warn("980支付回调接口inf失败 [" + ie.getClass().getSimpleName() + "]");
            return "false";
        } catch (Exception e) {
            log.warn("980支付回调接口失败 [" + e.getClass().getSimpleName() + "]");
            return "false";
        }

    }



    private static final int ORDER_RATE_WINDOW_MS = 60_000;
    private static final int ORDER_IP_LIMIT = 40;
    private static final int ORDER_UID_LIMIT = 20;

    private void checkOrderRateLimit(HttpServletRequest request, Long userId) {
        com.j.joker.utils.RateLimiter.check(
                "pay:order",
                request,
                userId == null ? null : String.valueOf(userId),
                ORDER_IP_LIMIT,
                ORDER_UID_LIMIT,
                ORDER_RATE_WINDOW_MS,
                "下单过于频繁，请稍后再试");
    }

    //多个支付的渠道
    @ResponseBody
    @RequestMapping(value = "/rongZhouPayOrder", method = { RequestMethod.POST, RequestMethod.GET})
    @Operation(summary = "荣舟订单支付接口", responses = @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Response.class))))
    public ModelAndView rongZhouPayOrder(
            @Parameter(required = false, name = "XYUid", description = "XYUid") @RequestParam(value = "XYUid", required = false) Long xyUid,
            @Parameter(required = true, name = "userId", description = "用户id") @RequestParam(value = "userId") Long userId,
            @Parameter(required = true, name = "goodsId", description = "商品id") @RequestParam(value = "goodsId") Long goodsId,
            @Parameter(required = true, name = "amount", description = "商品数量") @RequestParam(value = "amount") Integer amount,
            @Parameter(name = "payType", description = "W : 微信支付 ， Z ： 支付宝支付 ， Y ： 银联支付", required = false) @RequestParam(value = "payType") String payType,
            @Parameter(required = false, name = "interfaceType", description = "接口类型，JSON传J，JSONP传P") @RequestParam(required = false, value = "interfaceType") String interfaceType,
            HttpServletRequest request,Model model) {
        if (xyUid != null && !Objects.equals(xyUid, userId)) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "禁止代他人创建支付订单");
        }
        checkOrderRateLimit(request, userId);
        channels.requireOpen("recharge");
        String channel=Objects.toString(ConfigUtil.get("payChannel"),"").toLowerCase(Locale.ROOT);
        String property=switch(channel){
            case "qilin" -> {requireMerchant("qilin.uid","qilin.Token","qilin.notify_url","qilin.return_url");yield "qilin.postUrl";}
            case "shanyun" -> {requireMerchant("shanyun.merchantId","shanyun.byuer","shanyun.secretKey","shanyun.notifyUrl","shanyun.returnUrl");yield "shanyun.postUrl";}
            case "mazhifu" -> {requireMerchant("mazhifu.codepayId","mazhifu.tongxunkey","mazhifu.token","mazhifu.notify_url","mazhifu.return_url");yield "mazhifu.postUrl";}
            case "junfutong" -> {requireMerchant("jft.pay.yingyongnum","jft.pay.key");yield "jft.pay.postUrl";}
            case "rongzhou" -> {requireMerchant("rong.zhou.parterId","rong.zhou.key","rong.zhou.callBack","rong.zhou.refbackurl");yield "rong.zhou.url";}
            default -> throw unavailable();
        };
        String address=checkoutAddress(property);
        String type=payType==null || payType.isBlank()?"W":payType;
        try {
            Map<String,String> fields=switch(channel){
                case "qilin" -> payBy980Service.qilinPayOrder(userId,goodsId,amount,type);
                case "shanyun" -> payBy980Service.shanyunPayOrder(userId,goodsId,amount,type);
                case "mazhifu" -> payBy980Service.maZhiFuPayOrder(userId,goodsId,amount,type);
                case "junfutong" -> payBy980Service.junfutongPayOrder(userId,goodsId,amount,type);
                default -> payBy980Service.rongZhouPayOrder(userId,goodsId,amount,type);
            };
            return checkout(address,channel.equals("mazhifu")?"get":"post",fields);
        } catch(java.io.UnsupportedEncodingException e){throw new IllegalStateException(e);}
    }

    @ResponseBody
    @RequestMapping(value = "/biqiPayOrder", method = { RequestMethod.POST, RequestMethod.GET})
    @Operation(summary = "比奇订单支付接口", responses = @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Response.class))))
    public String biqiPayOrder(
            @Parameter(required = false, name = "XYUid", description = "XYUid") @RequestParam(value = "XYUid", required = false) Long xyUid,
            @Parameter(required = true, name = "userId", description = "用户id") @RequestParam(value = "userId") Long userId,
            @Parameter(required = true, name = "goodsId", description = "商品id") @RequestParam(value = "goodsId") Long goodsId,
            @Parameter(required = true, name = "amount", description = "商品数量") @RequestParam(value = "amount") Integer amount,
            @Parameter(name = "payType", description = "W : 微信支付 ， Z ： 支付宝支付 ， Y ： 银联支付", required = false) @RequestParam(value = "payType") String payType,
            @Parameter(required = false, name = "interfaceType", description = "接口类型，JSON传J，JSONP传P") @RequestParam(required = false, value = "interfaceType") String interfaceType,
            HttpServletRequest request,Model model) {
        if (xyUid != null && !Objects.equals(xyUid, userId)) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "禁止代他人创建支付订单");
        }
        checkOrderRateLimit(request, userId);
        channels.requireOpen("recharge");
        requireMerchant("niu.key","niu.serverId","niu.channelNum","niu.NotifyUrl");
        checkoutAddress("niu.PostUrl");
        Response response = new Response();
        try {
            return JSON.toJSONString(payBy980Service.payOrderNiu(userId, goodsId, amount, payType));
        } catch (org.springframework.web.server.ResponseStatusException rejected) {
            throw rejected;
        } catch (InfServerException ie) {
            log.warn("比奇订单支付接口失败 [" + ie.getClass().getSimpleName() + "]");
            response.setReturnCode(ie.getErrorCode());
            response.setError(ie.getErrorMsg());
        } catch (Exception e) {
            log.warn("比奇订单支付接口失败 [" + e.getClass().getSimpleName() + "]");
            response.setReturnCode(Constants.RETURN_CODE_FAIL);
            response.setError("支付渠道暂不可用");
        }
        return JSON.toJSONString(response);
    }

    @ResponseBody
    @RequestMapping(value = "/payOrderCallbackBiQi", method = { RequestMethod.POST, RequestMethod.GET})
    @Operation(summary = "比奇支付回调", responses = @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Response.class))))
    public String payOrderCallbackBiQi(HttpServletRequest request,
                                       HttpServletResponse response) throws Exception {
        requireMerchant("niu.key");

        String s = "false";

        try {
            return payBy980Service.payOrderCallbackBiQi(request, response);
        } catch (InfServerException ie) {
            log.warn("比奇订单支付接口失败 [" + ie.getClass().getSimpleName() + "]");
        } catch (Exception e) {
            log.warn("比奇订单支付接口失败 [" + e.getClass().getSimpleName() + "]");
        }
        return "false";
    }




    @ResponseBody
    @RequestMapping(value = "payOrderCallbackRongZhou", method = { RequestMethod.GET, RequestMethod.POST }, produces = "application/json; charset=utf-8")
    @Operation(summary = "比奇支付回调接口", responses = @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Response.class))))
    public String payOrderCallbackRongZhou(
            @Parameter(required = false, name = "orderid", description = "orderid") @RequestParam(required = false,value = "orderid") String orderid,
            @Parameter(required = false, name = "ovalue", description = "ovalue") @RequestParam(required = false,value = "ovalue") String ovalue,
            @Parameter(required = false, name = "completiontime", description = "completiontime") @RequestParam(required = false,value = "completiontime") String completiontime,
            @Parameter(required = false, name = "opstate", description = "opstate") @RequestParam(required = false,value = "opstate") String opstate,
            @Parameter(required = false, name = "sign", description = "sign") @RequestParam(required = false,value = "sign") String sign,
            @Parameter(required = false, name = "attach", description = "attach") @RequestParam(required = false,value = "attach") String attach,
            @Parameter(required = false, name = "msg", description = "msg") @RequestParam(required = false,value = "msg") String msg,

            HttpServletRequest request) {
        requireMerchant("rong.zhou.key");
        try {

            String result = payBy980Service.payOrderCallbackRongZhou(orderid,ovalue,completiontime,opstate,sign,attach,msg);
            return result;

        } catch (InfServerException ie) {
            log.warn("980支付回调接口inf失败 [" + ie.getClass().getSimpleName() + "]");
            return "false";
        } catch (Exception e) {
            log.warn("980支付回调接口失败 [" + e.getClass().getSimpleName() + "]");
            return "false";
        }

    }

    @ResponseBody
    @RequestMapping(value = "payOrderCallbackShanyun", method = { RequestMethod.POST, RequestMethod.GET }, produces = "text/plain; charset=utf-8")
    @Operation(summary = "闪云支付回调接口", responses = @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Response.class))))
    public String payOrderCallbackShanyun(
            HttpServletRequest request,
            HttpServletResponse response) {
        requireMerchant("shanyun.merchantId", "shanyun.secretKey");
        try {
            request.setCharacterEncoding("UTF-8");
            Map<String, String[]> map = request.getParameterMap();
            return payBy980Service.payOrderCallbacShanyun(map) ? "success" : "fail";
        } catch (InfServerException ie) {
            log.warn("闪云支付回调接口失败 [" + ie.getClass().getSimpleName() + "]");
            return "fail";
        } catch (Exception e) {
            log.warn("闪云支付回调接口失败 [" + e.getClass().getSimpleName() + "]");
            return "fail";
        }
    }

    @ResponseBody
    @RequestMapping(value = "payOrderCallbackJFT", method = { RequestMethod.GET,RequestMethod.POST }, produces = "application/json; charset=utf-8")
    @Operation(summary = "竣付通回调接口", responses = @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Response.class))))
    public String payOrderCallbackJFT(
            @Parameter(required = false, name = "p1_yingyongnum", description = "p1_yingyongnum") @RequestParam(required = false,value = "p1_yingyongnum") String p1_yingyongnum,
            @Parameter(required = false, name = "p2_ordernumber", description = "p2_ordernumber") @RequestParam(required = false,value = "p2_ordernumber") String p2_ordernumber,
            @Parameter(required = false, name = "p3_money", description = "p3_money") @RequestParam(required = false,value = "p3_money") String p3_money,
            @Parameter(required = false, name = "p4_zfstate", description = "p4_zfstate") @RequestParam(required = false,value = "p4_zfstate") String p4_zfstate,
            @Parameter(required = false, name = "p5_orderid", description = "p5_orderid") @RequestParam(required = false,value = "p5_orderid") String p5_orderid,
            @Parameter(required = false, name = "p6_productcode", description = "p6_productcode") @RequestParam(required = false,value = "p6_productcode") String p6_productcode,
            @Parameter(required = false, name = "p10_sign", description = "p10_sign") @RequestParam(required = false,value = "p10_sign") String p10_sign,
            @Parameter(required = false, name = "p11_pdesc", description = "p11_pdesc") @RequestParam(required = false,value = "p11_pdesc") String p11_pdesc,
            @Parameter(required = false, name = "p12_remark", description = "p12_remark") @RequestParam(required = false,value = "p12_remark") String p12_remark,
            @Parameter(required = false, name = "p13_zfmoney", description = "p13_zfmoney") @RequestParam(required = false,value = "p13_zfmoney") String p13_zfmoney,

            HttpServletRequest request) {
        requireMerchant("jft.pay.yingyongnum", "jft.pay.key");
        try {

            String result = payBy980Service.payOrderCallbackJFT(p1_yingyongnum,p2_ordernumber,p3_money,p4_zfstate,p5_orderid,p6_productcode,p10_sign,p11_pdesc,p12_remark,p13_zfmoney);
            return result;

        } catch (InfServerException ie) {
            log.warn("980支付回调接口inf失败 [" + ie.getClass().getSimpleName() + "]");
            return "false";
        } catch (Exception e) {
            log.warn("980支付回调接口失败 [" + e.getClass().getSimpleName() + "]");
            return "false";
        }

    }

    @ResponseBody
    @RequestMapping(value = "payOrderCallbackMZF", method = { RequestMethod.GET,RequestMethod.POST }, produces = "application/json; charset=utf-8")
    @Operation(summary = "码支付通回调接口", responses = @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Response.class))))
    public String payOrderCallbackMZF(
            HttpServletRequest request) {
        requireMerchant("mazhifu.codepayId", "mazhifu.tongxunkey");
        try {

            String result = payBy980Service.payOrderCallbackMZF(request);
            return result;

        } catch (InfServerException ie) {
            log.warn("980支付回调接口inf失败 [" + ie.getClass().getSimpleName() + "]");
            return "false";
        } catch (Exception e) {
            log.warn("980支付回调接口失败 [" + e.getClass().getSimpleName() + "]");
            return "false";
        }

    }

    @ResponseBody
    @RequestMapping(value = "payOrderCallbackQilin", method = { RequestMethod.GET,RequestMethod.POST }, produces = "application/json; charset=utf-8")
    @Operation(summary = "麒麟支付回调接口", responses = @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Response.class))))
    public String payOrderCallbackQilin(
            @Parameter(required = false, name = "paysapi_id", description = "paysapi_id") @RequestParam(required = false,value = "paysapi_id") String paysapi_id,
            @Parameter(required = false, name = "orderid", description = "orderid") @RequestParam(required = false,value = "orderid") String orderid,
            @Parameter(required = false, name = "price", description = "price") @RequestParam(required = false,value = "price") String price,
            @Parameter(required = false, name = "realprice", description = "realprice") @RequestParam(required = false,value = "realprice") String realprice,
            @Parameter(required = false, name = "orderuid", description = "orderuid") @RequestParam(required = false,value = "orderuid") String orderuid,
            @Parameter(required = false, name = "key", description = "key") @RequestParam(required = false,value = "key") String key,

            HttpServletRequest request) {
        requireMerchant("qilin.Token");
        try {

            String result = payBy980Service.payOrderCallbackQilin(paysapi_id,orderid,price,realprice,orderuid,key);
            return result;

        } catch (InfServerException ie) {
            log.warn("980支付回调接口inf失败 [" + ie.getClass().getSimpleName() + "]");
            return "false";
        } catch (Exception e) {
            log.warn("980支付回调接口失败 [" + e.getClass().getSimpleName() + "]");
            return "false";
        }

    }


}

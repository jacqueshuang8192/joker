package com.j.joker.service.charge;

import java.util.Set;

/** 能由服务端校验付款通知、进入渠道对账的商户通道。 */
public final class PaymentChannels {
    private static final Set<String> VERIFIED = Set.of("980","biqi","rongzhou","qilin","mazhifu","junfutong","shanyun");
    private PaymentChannels() {}
    public static boolean supports(String channel) { return channel != null && VERIFIED.contains(channel); }
}

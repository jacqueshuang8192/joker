package com.j.joker.mobile;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import com.tencent.mm.opensdk.modelbase.BaseResp;
import com.tencent.mm.opensdk.modelmsg.SendAuth;
import com.tencent.mm.opensdk.openapi.IWXAPI;
import com.tencent.mm.opensdk.openapi.WXAPIFactory;
import org.cocos2dx.lib.Cocos2dxHelper;
import java.util.UUID;

public final class WechatLogin {
    private static String state;
    private static long expires;
    private static String result;
    private WechatLogin() {}

    public static IWXAPI api(Context context) {
        int id = context.getResources().getIdentifier("joker_wechat_app_id", "string", context.getPackageName());
        String appId = id == 0 ? "" : context.getString(id).trim();
        if (appId.isEmpty()) return null;
        IWXAPI api = WXAPIFactory.createWXAPI(context.getApplicationContext(), appId, true);
        return api.registerApp(appId) ? api : null;
    }

    public static synchronized String start() {
        final Activity activity = Cocos2dxHelper.getActivity();
        if (activity == null || activity.isFinishing()) return "微信登录暂不可用";
        final String nonce = UUID.randomUUID().toString();
        state = nonce;
        result = null;
        expires = SystemClock.elapsedRealtime() + 120000;
        activity.runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    IWXAPI client = api(activity);
                    if (client == null) { finish(nonce, "尚未配置微信应用"); return; }
                    if (!client.isWXAppInstalled()) { finish(nonce, "请先安装微信"); return; }
                    SendAuth.Req req = new SendAuth.Req();
                    req.scope = "snsapi_userinfo";
                    req.state = nonce;
                    if (!client.sendReq(req)) finish(nonce, "无法启动微信授权");
                } catch (RuntimeException e) { finish(nonce, "无法启动微信授权"); }
            }
        });
        return "pending";
    }

    public static synchronized void receive(BaseResp response) {
        if (!(response instanceof SendAuth.Resp)) return;
        SendAuth.Resp auth = (SendAuth.Resp)response;
        finish(auth.state, auth.errCode == BaseResp.ErrCode.ERR_OK && auth.code != null
                && auth.code.matches("[A-Za-z0-9_-]{4,256}") ? "code:" + auth.code : "微信授权未完成");
    }

    private static synchronized void finish(String nonce, String value) {
        if (state != null && state.equals(nonce) && SystemClock.elapsedRealtime() <= expires) {
            result = value;
            state = null;
        }
    }

    public static synchronized String takeResult() {
        if (result != null) {
            String value = result;
            result = null;
            return value;
        }
        if (SystemClock.elapsedRealtime() > expires) { state = null; return "微信授权已过期"; }
        return "pending";
    }

    public static String openWechatApp() {
        final Activity activity = Cocos2dxHelper.getActivity();
        if (activity == null || activity.isFinishing()) return "error";
        try {
            final Intent launch = activity.getPackageManager().getLaunchIntentForPackage("com.tencent.mm");
            if (launch == null) return "not_installed";
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.runOnUiThread(new Runnable() {
                @Override public void run() {
                    try { activity.startActivity(launch); } catch (RuntimeException ignored) {}
                }
            });
            return "ok";
        } catch (RuntimeException ex) {
            return "error";
        }
    }
}

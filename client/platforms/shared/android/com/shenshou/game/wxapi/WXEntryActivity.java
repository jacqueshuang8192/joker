package com.shenshou.game.wxapi;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import com.j.joker.mobile.WechatLogin;
import com.tencent.mm.opensdk.modelbase.BaseReq;
import com.tencent.mm.opensdk.modelbase.BaseResp;
import com.tencent.mm.opensdk.openapi.IWXAPI;
import com.tencent.mm.opensdk.openapi.IWXAPIEventHandler;

public final class WXEntryActivity extends Activity implements IWXAPIEventHandler {
    @Override protected void onCreate(Bundle saved) { super.onCreate(saved); handle(getIntent()); }
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); setIntent(intent); handle(intent); }
    private void handle(Intent intent) {
        try {
            IWXAPI api = WechatLogin.api(this);
            if (api != null && intent != null) api.handleIntent(intent, this);
        } finally { finish(); }
    }
    @Override public void onReq(BaseReq request) {}
    @Override public void onResp(BaseResp response) {
        if (response instanceof com.tencent.mm.opensdk.modelmsg.SendMessageToWX.Resp) {
            String message = response.errCode == BaseResp.ErrCode.ERR_OK ? "分享已返回"
                    : response.errCode == BaseResp.ErrCode.ERR_USER_CANCEL ? "已取消分享" : "微信分享未完成";
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
        } else {
            WechatLogin.receive(response);
        }
    }
}

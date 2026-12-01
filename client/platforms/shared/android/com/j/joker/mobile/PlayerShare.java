package com.j.joker.mobile;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.widget.Toast;
import com.tencent.mm.opensdk.modelmsg.SendMessageToWX;
import com.tencent.mm.opensdk.modelmsg.WXImageObject;
import com.tencent.mm.opensdk.modelmsg.WXMediaMessage;
import com.tencent.mm.opensdk.modelmsg.WXWebpageObject;
import com.tencent.mm.opensdk.openapi.IWXAPI;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.cocos2dx.lib.Cocos2dxHelper;

/** 大厅链接、房间邀请和战绩图片共用一个平台出口。 */
public final class PlayerShare {
    private PlayerShare() {}

    public static void send(String channel, String title, String description, String url, String imagePath) {
        Activity activity = Cocos2dxHelper.getActivity();
        if (activity == null || activity.isFinishing()) return;
        activity.runOnUiThread(new Runnable() {
            @Override public void run() { deliver(activity, channel, title, description, url, imagePath); }
        });
    }

    private static void deliver(Activity activity, String channel, String title, String description, String url, String imagePath) {
        try {
            if ("copy".equals(channel)) {
                ClipboardManager clip = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                clip.setPrimaryClip(ClipData.newPlainText(title, url));
                notice(activity, description != null && !description.isEmpty() ? description : "邀请链接已复制");
            } else if ("system".equals(channel)) {
                Intent intent = new Intent(Intent.ACTION_SEND);
                intent.putExtra(Intent.EXTRA_SUBJECT, title);
                if (imagePath.isEmpty()) {
                    intent.setType("text/plain");
                    intent.putExtra(Intent.EXTRA_TEXT, title + "\n" + description + "\n" + url);
                } else {
                    Uri uri = ShareImageProvider.publish(activity, imagePath);
                    intent.setType("image/png");
                    intent.putExtra(Intent.EXTRA_STREAM, uri);
                    intent.setClipData(ClipData.newRawUri("战绩图片", uri));
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                }
                activity.startActivity(Intent.createChooser(intent, "分享到"));
            } else {
                IWXAPI api = WechatLogin.api(activity);
                if (api == null || !api.isWXAppInstalled()) {
                    notice(activity, "微信分享暂不可用，请选择「更多方式」");
                    return;
                }
                WXMediaMessage media = new WXMediaMessage();
                media.title = title;
                media.description = description;
                if (imagePath.isEmpty()) {
                    WXWebpageObject page = new WXWebpageObject();
                    page.webpageUrl = url;
                    media.mediaObject = page;
                } else {
                    Bitmap bitmap = BitmapFactory.decodeFile(imagePath);
                    if (bitmap == null) throw new IOException("无法读取截屏");
                    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, bytes);
                        media.mediaObject = new WXImageObject(bytes.toByteArray());
                    } finally { bitmap.recycle(); }
                }
                SendMessageToWX.Req req = new SendMessageToWX.Req();
                req.transaction = "share-" + System.nanoTime();
                req.message = media;
                req.scene = "pyq".equals(channel) ? SendMessageToWX.Req.WXSceneTimeline : SendMessageToWX.Req.WXSceneSession;
                if (!api.sendReq(req)) notice(activity, "微信未能接收分享，请选择「更多方式」");
            }
        } catch (IOException | RuntimeException ex) {
            notice(activity, "分享未完成，请重试");
        }
    }

    private static void notice(Activity activity, String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }
}

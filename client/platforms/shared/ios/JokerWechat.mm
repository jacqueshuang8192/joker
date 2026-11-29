#import <UIKit/UIKit.h>
#if __has_include(<WechatOpenSDK/WXApi.h>)
#import <WechatOpenSDK/WXApi.h>
@interface JokerWechat : NSObject <WXApiDelegate>
#else
@interface JokerWechat : NSObject
#endif
@property(nonatomic,copy) NSString *nonce;
@property(nonatomic,copy) NSString *reply;
@property(nonatomic) NSTimeInterval deadline;
@end

@implementation JokerWechat
+ (instancetype)shared {
    static JokerWechat *instance;
    static dispatch_once_t once;
    dispatch_once(&once, ^{ instance = [[JokerWechat alloc] init]; });
    return instance;
}
+ (BOOL)configure {
#if __has_include(<WechatOpenSDK/WXApi.h>)
    NSDictionary *info = NSBundle.mainBundle.infoDictionary;
    NSString *app = info[@"JokerWechatAppID"];
    NSString *link = info[@"JokerWechatUniversalLink"];
    return [app hasPrefix:@"wx"] && [link hasPrefix:@"https://"] && [WXApi registerApp:app universalLink:link];
#else
    return NO;
#endif
}
+ (NSString *)start {
#if __has_include(<WechatOpenSDK/WXApi.h>)
    if (![self configure]) return @"尚未配置微信应用";
    if (![WXApi isWXAppInstalled]) return @"请先安装微信";
    JokerWechat *session = [self shared];
    NSString *nonce = [NSUUID UUID].UUIDString;
    @synchronized(session) {
        session.nonce = nonce;
        session.reply = nil;
        session.deadline = NSProcessInfo.processInfo.systemUptime + 120;
    }
    dispatch_async(dispatch_get_main_queue(), ^{
        SendAuthReq *request = [[SendAuthReq alloc] init];
        request.scope = @"snsapi_userinfo";
        request.state = nonce;
        [WXApi sendReq:request completion:^(BOOL sent) {
            @synchronized(session) {
                if (!sent && [session.nonce isEqualToString:nonce]) { session.nonce = nil; session.reply = @"无法启动微信授权"; }
            }
        }];
#if !__has_feature(objc_arc)
        [request release];
#endif
    });
    return @"pending";
#else
    return @"此安装包未集成微信 SDK";
#endif
}
+ (NSString *)takeResult {
    JokerWechat *s = [self shared];
    @synchronized(s) {
        if (s.reply) {
            NSString *result = [NSString stringWithString:s.reply]; s.reply = nil; return result;
        }
        if (NSProcessInfo.processInfo.systemUptime > s.deadline) { s.nonce=nil; return @"微信授权已过期"; }
        return @"pending";
    }
}
#if __has_include(<WechatOpenSDK/WXApi.h>)
- (void)onResp:(BaseResp *)response {
    if (![response isKindOfClass:SendAuthResp.class]) return;
    SendAuthResp *auth=(SendAuthResp *)response;
    @synchronized(self) {
        if (!self.nonce || ![self.nonce isEqualToString:auth.state] || NSProcessInfo.processInfo.systemUptime>self.deadline) return;
        self.nonce=nil;
        self.reply=auth.errCode==WXSuccess && auth.code.length>0 ? [@"code:" stringByAppendingString:auth.code] : @"微信授权未完成";
    }
}
#endif
+ (BOOL)handleURL:(NSURL *)url {
#if __has_include(<WechatOpenSDK/WXApi.h>)
    return [WXApi handleOpenURL:url delegate:[self shared]];
#else
    return NO;
#endif
}
+ (BOOL)handleActivity:(NSUserActivity *)activity {
#if __has_include(<WechatOpenSDK/WXApi.h>)
    return [WXApi handleOpenUniversalLink:activity delegate:[self shared]];
#else
    return NO;
#endif
}
@end

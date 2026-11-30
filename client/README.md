# 千玺游戏客户端

`desktop/main/` 来自外层 ClientHall，`desktop/alternate/` 来自另一份 ClientHall。两份均包含大厅、玩法脚本和对应资源。先从 [主版启动入口](desktop/main/src/main.lua)、[大厅](desktop/main/hall/) 或 [玩法](desktop/main/games/) 开始阅读。Android、iOS 和其他原生项目在 [platforms/](platforms/) 中。

## 主版常用入口

| 要修改的内容 | 源码位置 |
|---|---|
| 登录与注册界面 | [hall/login](desktop/main/hall/login/) |
| 启动流程 | [main.lua](desktop/main/src/main.lua)、[MainScene.lua](desktop/main/src/app/scenes/MainScene.lua) |
| 登录 API 域名 | Windows 修改[桌面配置](desktop/main/src/config.lua)中的 `HttpAddr`。主版 Android 在[打包资源](platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/app/src/main/assets/config.lua)中修改 `serverDomain`，HTTPS 登录和 WSS 大厅、游戏共用这个域名。 |
| 游戏玩法与公共资源 | [games](desktop/main/games/)、[assets](desktop/main/assets/) |
| 客户端网络回归测试 | [tests](tests/) |

主版移动端的 WSS 会校验服务端证书和域名。更新根证书时，从 [curl 的 Mozilla CA 证书包](https://curl.se/docs/caextract.html) 下载并核对 SHA-256，在 `assets/certs/` 中按日期命名，同时更新 `WebSocketTransport.lua` 的文件名，确保旧版引擎刷新缓存。

## 移动端工程

| 工程 | 入口 |
|---|---|
| 主版 Android | [Gradle 工程](platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio/) |
| 主版 iOS | [HelloLua.xcodeproj](platforms/main/AndroidProject/frameworks/runtime-src/proj.ios_mac/HelloLua.xcodeproj/) |
| 另一版移动工程 | [alternate](platforms/alternate/AndroidProject/frameworks/runtime-src/) |
| 外层 Android 工程 | [outer](platforms/outer/frameworks/runtime-src/proj.android-studio/) |

两份桌面源码按 `src/`、`hall/`、`games/` 和 `assets/` 整理。要还原运行时的相对路径，在仓库根目录执行：

```sh
python3 client/tools/export_desktop.py --variant main build/main/ClientHall
```

Windows 运行还需要从本地配套运行包补入 EXE、DLL，并使用自己的测试账号配置。仓库含启动批处理，历史账号、用户设置、签名材料、日志、APK 和本机编译输出保存在仓库之外。发布副本中以 `LOCAL_` 开头的历史第三方凭据替代值须按自己的服务配置；涉及服务端密钥的流程应由自己的后端提供。

移动工程各自使用自己的资源集。Android 可通过 `COCOS2DX_ROOT` 指定完整引擎位置，旧项目还依赖包含 GNU STL 的相应 NDK。iOS 工程通过 CocoaPods 引入微信 SDK，构建阶段从相邻 Android 工程复制同版大厅资源。GitHub Actions 构建的是后端 Java 和 C++ 镜像。

纯 Java 部署中，客户端登录后根据 API 返回的 `pureJavaHall` 启用 Java 牛牛协议。将 `HttpAddr` 配为实际 API 地址，重新导出同一提交的整套大厅与玩法资源。混合部署仍按发行配置 `JAVA_DOUNIU` 选择牛牛协议，原生默认值为 `false`。[纯 Java 部署](../DEPLOYMENT.md#纯-java-牛牛部署) · [混合版切换](../deploy/java/README.md#在测试环境切换牛牛房间)

纯 Java 大厅提供 35 个好友积分场次和三种百人桌。带“独立规则”标记的入口会在开桌或加入前显示本服规则，百家乐在下注前显示赔率。好友凭八位房号加入，重新登录后从服务端恢复。点“我的战绩”按账号查看已结束的房间、逐局积分和操作回放，换设备后也可查看。游戏栏的“兑换筹码”先显示扣款金额；遇到断网，重新进入并点“确认原订单”即可。[场次清单](../backend/game-java/README.md#其他游戏的-java-实现范围) · [部署与查分](../DEPLOYMENT.md#部署好友积分桌)

### 主版 Android 安装包体积

从 1.2.3 起，主版 Android 源码构建会在打包阶段合并字节完全相同的图片、字体和声音。每个旧文件名都保留在包里，Cocos 按原搜索顺序找到它后，从同一包中的完整副本读取内容。首次启动无需下载或解压游戏资源。场景、图集描述和脚本保留原目录，以便正确加载相邻文件。

继续在 `app/src/main/assets` 修改原素材即可。两张相同图片中的一张发生变化时，下次构建会自动将它单独打包。Gradle 源码构建会自动调用[发布资源整理工具](tools/stage_android_assets.py)，需要 Python 3。使用旧的预编译引擎并设置 `PROP_NDK_MODE=none` 时，Gradle 会使用完整资源。

需要生成带签名的双 ARM 安装包和微信传输 ZIP 时，运行 `python3 client/tools/build_android_apk.py --help` 查看 SDK、签名和原生库参数。传入的原生库应通过当前工程的 `app/jni/Android.mk` 构建，使其支持包内索引。保留既有签名即可覆盖安装。

### 移动端微信登录

Android 在对应工程的 `app/res/values/strings.xml` 设置 `joker_wechat_app_id`。微信开放平台登记的应用包名和签名需与实际安装包一致。首次配置后重打包发布，之后运营人员可以直接在后台开关入口。

iOS 主版和备版均在各自的 `proj.ios_mac` 下运行 `pod install`，然后打开 `HelloLua.xcworkspace`。将含外部依赖的 Cocos2d-x 3.16 引擎放在该目录的 `../../cocos2d-x`。配置 Bundle ID、签名团队、`JOKER_WECHAT_APP_ID` 和 `JOKER_WECHAT_UNIVERSAL_LINK`。在 Associated Domains 添加对应的 `applinks:域名`，在域名部署匹配的 apple-app-site-association 文件，并在微信开放平台登记该 Universal Link。服务端密钥只填在 1Panel。当前在 Xcode 27 beta 的无签名整包构建中，旧引擎的 `CCFontAtlas.cpp` 与系统 `iconv` 接口类型不兼容。微信桥已按 SDK 编译检查，发布 IPA 仍需兼容引擎、签名和真机回跳验收。

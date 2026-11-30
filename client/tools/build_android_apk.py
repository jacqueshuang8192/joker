"""用 Android SDK 构建双 ARM 测试 APK 和微信传输 ZIP。运行 --help 查看输入。"""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import sys
import zlib
import xml.etree.ElementTree as ET
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile, ZipInfo

CLIENT = Path(__file__).resolve().parents[1]
STUDIO = CLIENT / "platforms/main/AndroidProject/frameworks/runtime-src/proj.android-studio"
APP = STUDIO / "app"
ABIS = ("arm64-v8a", "armeabi-v7a")
# MediaPlayer、SoundPool、VideoView 和原生 AudioEngine 会直接打开 APK 内资源的文件描述符。
MEDIA = {".mp3", ".wav", ".ogg", ".m4a", ".aac", ".flac", ".mp4", ".webm", ".3gp"}
ANDROID = "{http://schemas.android.com/apk/res/android}"


def run(*args):
    subprocess.run([str(arg) for arg in args], check=True)


def put(archive, name, data, method):
    # 固定时间、权限和排序，使源码检出时间和打包机器的时区不影响校验值。
    entry = ZipInfo(name, (1980, 1, 1, 0, 0, 0))
    entry.create_system = 3
    entry.external_attr = (0o40755 if name.endswith("/") else 0o100644) << 16
    archive.writestr(entry, data, compress_type=method, compresslevel=9)


def asset_method(path, data):
    if path.suffix.lower() in MEDIA:
        return ZIP_STORED
    # ZIP 使用无 zlib 头的 DEFLATE 流；图片已有压缩，小资源直接存储往往更短。
    compressor = zlib.compressobj(9, zlib.DEFLATED, -zlib.MAX_WBITS)
    if len(compressor.compress(data)) + len(compressor.flush()) < len(data):
        return ZIP_DEFLATED
    return ZIP_STORED


def asset_paths(root):
    for directory, subdirs, filenames in os.walk(root):
        subdirs[:] = sorted(name for name in subdirs if not name.startswith("."))
        folder = Path(directory)
        relative = folder.relative_to(root)
        # 保留资源目录条目，兼容旧引擎枚举游戏目录的行为。
        yield folder, "assets/" + (relative.as_posix() + "/" if relative.parts else "")
        for name in sorted(filenames):
            if not name.startswith("."):
                yield folder / name, "assets/" + (relative / name).as_posix()


def build_code(args, work, bt, platform):
    gen, classes, dex = [work / name for name in ("gen", "classes", "dex")]
    for folder in (gen, classes, dex):
        folder.mkdir()
    cocos_java = STUDIO / "libcocos2dx/java/src"
    run(bt / "aidl", "-p" + str(platform / "framework.aidl"), "-I" + str(cocos_java),
        "-o" + str(gen), cocos_java / "com/enhance/gameservice/IGameTuningService.aidl")
    config = gen / "org/cocos2dx/lib/BuildConfig.java"
    config.parent.mkdir(parents=True, exist_ok=True)
    config.write_text("package org.cocos2dx.lib; public final class BuildConfig {public static final boolean DEBUG=false;}\n")
    run(bt / "aapt2", "compile", "--dir", APP / "res", "-o", work / "resources.zip")
    run(bt / "aapt2", "link", "-I", platform / "android.jar", "--manifest",
        APP / "AndroidManifest.xml", "-o", work / "base.apk", work / "resources.zip")
    wechat = work / "wechat.jar"
    with ZipFile(args.wechat_aar) as aar:
        wechat.write_bytes(aar.read("classes.jar"))
    libs = [wechat, *sorted((args.engine / "cocos/platform/android/java/libs").glob("*.jar"))]
    source_roots = (cocos_java, CLIENT / "platforms/shared/android", APP / "src/org", gen)
    sources = sorted(path for root in source_roots for path in root.rglob("*.java"))
    run(args.jdk / "bin/javac", "-encoding", "UTF-8", "-source", "8", "-target", "8",
        "-bootclasspath", platform / "android.jar", "-classpath", os.pathsep.join(map(str, libs)),
        "-d", classes, *sources)
    with ZipFile(work / "app.jar", "w") as jar:
        for path in sorted(classes.rglob("*.class")):
            put(jar, path.relative_to(classes).as_posix(), path.read_bytes(), ZIP_STORED)
    run(bt / "d8", "--min-api", "19", "--lib", platform / "android.jar", "--output", dex,
        work / "app.jar", *libs)


def assemble(args, work):
    root = args.assets
    if root is None:
        root = work / "assets"
        run(sys.executable, Path(__file__).with_name("stage_android_assets.py"), APP / "src/main/assets", root)
    assets = list(asset_paths(root))
    if not (root / "main.lua").is_file():
        raise ValueError("资源目录缺少 main.lua")
    binaries = {"classes.dex": work / "dex/classes.dex"}
    for abi in ABIS:
        binaries["lib/" + abi + "/libcocos2dlua.so"] = args.native_libs / abi / "libcocos2dlua.so"
    with ZipFile(work / "base.apk") as base, ZipFile(work / "unsigned.apk", "w") as apk:
        for entry in sorted(base.infolist(), key=lambda i: i.filename):
            put(apk, entry.filename, base.read(entry), entry.compress_type)
        for path, name in assets:
            if name.endswith("/"):
                put(apk, name, b"", ZIP_STORED)
            else:
                data = path.read_bytes()
                put(apk, name, data, asset_method(path, data))
        for name, path in binaries.items():
            data = path.read_bytes()
            if name.endswith(".so"):
                abi = path.parent.name
                machine, elf_class = (183, 2) if abi == ABIS[0] else (40, 1)
                if data[:6] != b"\x7fELF" + bytes([elf_class, 1]) or int.from_bytes(data[18:20], "little") != machine:
                    raise ValueError(f"本地库的 ELF 架构与 ABI 不匹配: {abi}")
                if (root / "qiangyun-asset-aliases.tsv").exists() and b"qiangyun-asset-aliases.tsv" not in data:
                    raise ValueError(f"{abi} 的原生库缺少资源别名支持，请重新编译")
            put(apk, name, data, ZIP_STORED if name.endswith(".so") else ZIP_DEFLATED)
    return assets, binaries


def check_content(apk_path, assets, binaries):
    with ZipFile(apk_path) as apk:
        names = apk.namelist()
        if len(names) != len(set(names)):
            raise ValueError("APK 有重名条目")
        # apksigner 会省略显式目录条目；保留下来的文件（含逻辑目录占位）决定 Android 枚举的结果。
        bundled = {n for n in names if n.startswith("assets/") and not n.endswith("/")}
        if {name for _, name in assets if not name.endswith("/")} != bundled:
            raise ValueError("安装包的资源路径与打包输入不符")
        for path, name in assets + [(path, name) for name, path in binaries.items()]:
            if name.endswith("/"):
                continue
            if apk.read(name) != path.read_bytes():
                raise ValueError(f"安装包内容与打包输入不符: {name}")
            if (name.endswith(".so") or path.suffix.lower() in MEDIA) and apk.getinfo(name).compress_type != ZIP_STORED:
                raise ValueError(f"此资源需要未压缩的文件描述符: {name}")


def delivery(apk, transfer):
    # 安装包本身已对内容压缩；传输 ZIP 仅包装一次，并确认解出的是同一个签名文件。
    entry = ZipInfo(apk.name, (1980, 1, 1, 0, 0, 0))
    entry.create_system = 3
    entry.external_attr = 0o100644 << 16
    with ZipFile(transfer, "w") as dest, dest.open(entry, "w") as raw, apk.open("rb") as src:
        shutil.copyfileobj(src, raw, length=1024 * 1024)
    with ZipFile(transfer) as archive, archive.open(entry.filename) as extracted, apk.open("rb") as disk:
        for chunk in iter(lambda: disk.read(1024 * 1024), b""):
            if chunk != extracted.read(len(chunk)):
                raise ValueError("微信 ZIP 内的 APK 字节不一致")
        if archive.namelist() != [apk.name] or extracted.read(1):
            raise ValueError("微信 ZIP 内容不符")


def main():
    parser = argparse.ArgumentParser(description=__doc__, epilog="需要 JDK 17、Android SDK 平台 28、Build Tools 35.0.0、Cocos2d-x 3.16 和微信 SDK 6.8.40。传入与客户端匹配的双 ARM 库和原测试签名。")
    parser.add_argument("--sdk", type=Path, required=True, help="Android SDK 目录")
    parser.add_argument("--jdk", type=Path, required=True, help="JDK 17 目录")
    parser.add_argument("--engine", type=Path, required=True, help="Cocos2d-x 3.16 目录")
    parser.add_argument("--wechat-aar", type=Path, required=True, help="微信 SDK 6.8.40 AAR")
    parser.add_argument("--native-libs", type=Path, required=True, help="含两个 ABI 子目录的 libcocos2dlua.so 根目录")
    parser.add_argument("--assets", type=Path, help="复用已经准备好的资源树；默认从源码自动生成")
    parser.add_argument("--keystore", type=Path, required=True, help="原签名文件")
    parser.add_argument("--key-alias", required=True, help="密钥别名；使用 APK_STORE_PASSWORD 和 APK_KEY_PASSWORD 环境变量提供口令")
    parser.add_argument("--output-dir", type=Path, required=True, help="APK 和微信 ZIP 的目标目录")
    args = parser.parse_args()
    if args.assets and (args.assets.resolve() == args.output_dir.resolve() or args.assets.resolve() in args.output_dir.resolve().parents):
        parser.error("输出目录不能放在输入资源树内")
    os.environ["JAVA_HOME"] = str(args.jdk.resolve())
    manifest = ET.parse(APP / "AndroidManifest.xml").getroot()
    version = manifest.attrib[ANDROID + "versionName"]
    bt = args.sdk / "build-tools/35.0.0"
    args.output_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".build-", dir=args.output_dir) as scratch:
        work = Path(scratch).resolve()
        build_code(args, work, bt, args.sdk / "platforms/android-28")
        assets, binaries = assemble(args, work)
        apk = work / f"Qiangyun-{version}.apk"
        transfer = work / f"Qiangyun-{version}-WeChat.zip"
        run(bt / "zipalign", "-P", "16", "-f", "4", work / "unsigned.apk", work / "aligned.apk")
        run(bt / "apksigner", "sign", "--ks", args.keystore, "--ks-key-alias", args.key_alias,
            "--ks-pass", "env:APK_STORE_PASSWORD", "--key-pass", "env:APK_KEY_PASSWORD",
            "--v4-signing-enabled", "false", "--out", apk, work / "aligned.apk")
        run(bt / "apksigner", "verify", "--verbose", "--print-certs", apk)
        run(bt / "zipalign", "-c", "-P", "16", "4", apk)
        check_content(apk, assets, binaries)
        delivery(apk, transfer)
        for output in (apk, transfer):
            digest = hashlib.sha256()
            with output.open("rb") as stream:
                for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                    digest.update(chunk)
            print(f"{output.name}  {output.stat().st_size} B  SHA-256 {digest.hexdigest()}", flush=True)
            os.replace(output, args.output_dir / output.name)
        print("已逐字节核验资源文件", sum(not n.endswith("/") for _, n in assets), flush=True)


if __name__ == "__main__":
    main()

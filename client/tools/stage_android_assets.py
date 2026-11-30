#!/usr/bin/env python3
"""生成主版 Android 的发布资源。开发素材和 iOS 使用的原目录始终保留。"""

import argparse
import hashlib
import os
import shutil
import tempfile
from pathlib import Path

from android_media import optimize_image


INDEX = "qiangyun-asset-aliases.tsv"
# 场景、图集描述、位图字体描述、脚本等依赖同目录文件，必须保留原位置的内容。
MEDIA = {".png", ".jpg", ".jpeg", ".ttf", ".ttc", ".mp3", ".wav"}


def prepare(source, dest):
    paths = []
    for parent, dirs, names in os.walk(source):
        dirs[:] = sorted(d for d in dirs if not d.startswith("."))
        relative_dir = Path(parent).relative_to(source)
        (dest / relative_dir).mkdir(exist_ok=True)
        for name in names:
            if not name.startswith("."):
                paths.append((relative_dir / name).as_posix())

    # 优先使用层数浅的文件，不依赖文件系统遍历顺序。新素材若只改了其中一份，下一次构建会自动分开。
    paths.sort(key=lambda p: (p.count("/"), p))
    originals = {}
    aliases = {}
    image_savings = 0
    for path in paths:
        src, dst = source / path, dest / path
        if src.suffix.lower() not in MEDIA or not src.stat().st_size:
            shutil.copyfile(src, dst)
            continue
        data = src.read_bytes()
        key = (src.suffix.lower(), len(data), hashlib.sha256(data).digest())
        other = originals.get(key)
        if other is not None:
            if data != (source / other).read_bytes():
                raise ValueError(f"媒体摘要相同但字节不同：{path} 与 {other}")
            if any(ch in path or ch in other for ch in "\t\r\n"):
                raise ValueError(f"索引不支持包含制表符或换行的文件名：{path!r}")
            aliases[path] = other
            # AssetManager 仍能枚举旧目录。实际数据由 Android FileUtils 转到已有的完整文件。
            dst.touch()
            continue
        originals[key] = path
        result = optimize_image(path, data)
        dst.write_bytes(result)
        image_savings += len(data) - len(result)
    with (dest / INDEX).open("w", encoding="utf-8", newline="\n") as out:
        for path, other in sorted(aliases.items()):
            out.write(f"{path}\t{other}\n")
    return len(paths), len(aliases), image_savings


def stage(source, dest, replace=False):
    source, dest = Path(source).resolve(), Path(dest).resolve()
    if not (source / "main.lua").is_file() or (source / INDEX).exists():
        raise ValueError("输入应为主版 Android 原始 assets 目录")
    if source == dest or source in dest.parents or dest in source.parents:
        raise ValueError("输入和输出目录不能相同或互相包含")
    if dest.exists() and (not dest.is_dir() or
                          (any(dest.iterdir()) and not (replace and (dest / INDEX).is_file()))):
        raise ValueError("目标目录包含已有文件；--replace 仅用于更新上次生成的目录")
    dest.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".qiangyun-assets-", dir=dest.parent) as tmp:
        fresh, previous = Path(tmp) / "new", Path(tmp) / "previous"
        fresh.mkdir()
        summary = prepare(source, fresh)
        if dest.exists():
            dest.rename(previous)
        try:
            fresh.rename(dest)
        except OSError:
            if previous.exists():
                previous.rename(dest)
            raise
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--replace", action="store_true", help="更新上次生成的资源目录")
    args = parser.parse_args()
    count, aliases, image_savings = stage(args.source, args.output, args.replace)
    print(f"{count} 个原始路径，{aliases} 个共用媒体文件的路径。"
          f"独立图片无损重排节约 {image_savings / 2**20:.2f} MiB。")


if __name__ == "__main__":
    main()

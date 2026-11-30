#pragma once

// Android 已设置 AssetManager 后、首次加载 Lua 或字体前安装。普通资源包无需索引。
void installPackedAssetFiles();

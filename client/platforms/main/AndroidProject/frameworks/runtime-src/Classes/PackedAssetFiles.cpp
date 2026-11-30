#include "PackedAssetFiles.h"

#include "base/ZipUtils.h"
#include "platform/android/CCFileUtils-android.h"
#include <android/asset_manager.h>
#include <android/log.h>
#include <memory>
#include <sstream>
#include <unordered_map>

namespace {
const char assetRoot[] = "assets/";
const size_t prefixSize = sizeof(assetRoot) - 1;
using Aliases = std::unordered_map<std::string, std::string>;

class PackedAssetFiles final : public cocos2d::FileUtilsAndroid {
public:
    static void install() {
        auto manager = getAssetManager();
        if (!manager || dynamic_cast<PackedAssetFiles*>(s_sharedFileUtils)) return;
        std::unique_ptr<AAsset, decltype(&AAsset_close)> asset(
            AAssetManager_open(manager, "qiangyun-asset-aliases.tsv", AASSET_MODE_BUFFER),
            AAsset_close);
        if (!asset) return;
        const char* bytes = static_cast<const char*>(AAsset_getBuffer(asset.get()));
        if (!bytes) return;

        Aliases aliases;
        std::istringstream stream(std::string(bytes, AAsset_getLength(asset.get())));
        std::string line;
        while (std::getline(stream, line)) {
            const auto tab = line.find('\t');
            if (tab == std::string::npos || tab == 0 || tab + 1 >= line.size()) return;
            aliases.emplace(assetRoot + line.substr(0, tab), assetRoot + line.substr(tab + 1));
        }
        if (aliases.empty()) return;

        // OBB 句柄由 FileUtilsAndroid 静态持有。先释放原实例，再由新实例 init 建立自己的句柄。
        auto delegate = new PackedAssetFiles();
        delegate->_aliases.swap(aliases);
        setDelegate(delegate);
        if (!delegate->init()) {
            setDelegate(nullptr);
            return;
        }
        __android_log_print(ANDROID_LOG_INFO, "QiangyunAssets", "Loaded %zu media aliases",
                            delegate->_aliases.size());
    }

    std::string fullPathForFilename(const std::string& filename) const override {
        // 先完成引擎原有的搜索，包括可写目录、相对路径、分辨率与热更新；磁盘覆盖文件直接返回。
        auto path = FileUtilsAndroid::fullPathForFilename(filename);
        if (path.compare(0, prefixSize, assetRoot) != 0) return path;
        const auto found = _aliases.find(path);
        if (found == _aliases.end()) return path;
        // 单独部署的扩展包可在同名原路径提供新素材。
        auto expansion = getObbFile();
        if (expansion && expansion->fileExists(path.substr(prefixSize))) return path;
        return found->second;
    }

    long getFileSize(const std::string& filename) override {
        // Android 的长度查询直接打开 AssetManager，需传入完整副本而非原路径上的占位项。
        auto path = fullPathForFilename(filename);
        return FileUtilsAndroid::getFileSize(path.empty() ? filename : path);
    }

private:
    Aliases _aliases;
};
}

void installPackedAssetFiles() {
    PackedAssetFiles::install();
}

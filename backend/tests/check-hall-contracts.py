"""用正在运行的 Spring API 描述核对俱乐部客户端的 POST 路由。"""
import json
import re
import sys
from pathlib import Path


def club_routes(folder):
    # ReqMgr 在发送前会去掉 "__" 加时间戳的本地事件后缀。
    routes = {}
    for source in sorted(folder.glob("*.lua")):
        body = source.read_text(encoding="utf-8")
        body = re.sub(r"--\[(=*)\[.*?\]\1\]", "", body, flags=re.S)
        body = re.sub(r"(?m)^\s*--[^\n]*", "", body)
        for group in re.finditer(r"\bEVENTNAME\s*=\s*\{([^{}]*)\}", body):
            for match in re.finditer(r"""\w+\s*=\s*["'](/[\w/]+)["']""", group[1]):
                routes.setdefault(match[1].split("__")[0], source.name)
    return routes


if __name__ == "__main__":
    paths = json.load(sys.stdin)["paths"]
    folder = Path(__file__).resolve().parents[2] / "client/desktop/main/hall/familyCircle"
    required = club_routes(folder)
    if "/selectMySonConfigDist" not in required:
        sys.exit("缺少待核对的联盟客户端脚本")
    missing = [f"{file}  POST {route}" for route, file in required.items()
               if "post" not in paths.get(route, {})]
    if missing:
        sys.exit("Java API 缺少大厅调用的路由\n" + "\n".join(missing))
    print(f"Verified {len(required)} club client routes against the running Java API.")

"""按实际 CSB 控件树执行五份大厅服务页，核对资源文件名的大小写。"""
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import tempfile


client = Path(__file__).resolve().parents[1]
repo = client.parent
manifest = set(subprocess.check_output(["git", "ls-files", "--", "client"], cwd=repo, text=True).splitlines())
directories = ("getmoney", "gift", "market", "mission", "recommend", "safebox")
resource_name = re.compile(rb"([A-Za-z][\w./ -]*\.(?:png|jpg|ttf|TTF|plist|csb))\x00")


def scene_tree(data):
    def number(fmt, pos):
        return struct.unpack_from("<" + fmt, data, pos)[0]

    def field(table, index):
        vtable = table - number("i", table)
        entry = 4 + index * 2
        assert entry < number("H", vtable)
        offset = number("H", vtable + entry)
        assert offset
        return table + offset

    def target(pos):
        return pos + number("I", pos)

    def string(pos):
        length = number("I", pos)
        if length < 512 and data[pos + length + 4:pos + length + 5] == b"\x00":
            try:
                return data[pos + 4:pos + 4 + length].decode()
            except UnicodeDecodeError:
                return None

    def node(table):
        kind = string(target(field(table, 0)))
        children = target(field(table, 1))
        options = target(field(target(field(table, 2)), 0))
        # Text、Button 等控件的 Cocos Option 逐层继承 WidgetOptions。
        for _ in range(8):
            options = target(field(options, 0))
            name = string(options)
            if name and name.isprintable():
                break
        else:
            raise ValueError("CSB 控件缺少名称")
        descendants = [node(target(children + 4 + 4 * i)) for i in range(number("I", children))]
        return "{" + ",".join([json.dumps(name, ensure_ascii=False), "kind=" + json.dumps(kind), *descendants]) + "}"

    return node(target(field(number("I", 0), 3)))


def check(hall):
    theme = hall / "scene/res/singlered"
    fixtures = []
    for directory in (*directories, "hall"):
        pattern = "agent_ad.csb" if directory == "hall" else "*.csb"
        for path in sorted((theme / directory).glob(pattern)):
            if path.stem.endswith("_1") or path.stem == "bqMarketScene":
                continue
            data = path.read_bytes()
            for match in resource_name.finditer(data):
                name = match[1]
                if match.start() < 4 or struct.unpack_from("<I", data, match.start() - 4)[0] != len(name):
                    continue
                relative = Path(name.decode()).relative_to("hall")
                assert str((hall / relative).relative_to(repo)) in manifest, (path, name)
            fixtures.append('["hall/' + str(path.relative_to(hall)) + '"]=' + scene_tree(data))
    assert len(fixtures) == 16, hall
    with tempfile.NamedTemporaryFile("w", suffix=".lua", encoding="utf-8") as fixture:
        base = str(hall.relative_to(repo)) + "/"
        textures = sorted("hall/" + path[len(base):] for path in manifest if path.startswith(base + "scene/res/") and path.endswith(".png"))
        popup = hall / "res/qiangyun/popup"
        textures.extend("hall/res/qiangyun/popup/" + path.name for path in popup.glob("*.png"))
        fixture.write("return {" + ",\n".join(fixtures) + "},{" +
                      ",".join("[" + json.dumps(t, ensure_ascii=False) + "]=true" for t in textures) + "}")
        fixture.flush()
        subprocess.run([os.getenv("HALL_LUA", "lua"), client / "tests/hall_pages.lua", hall, fixture.name],
                       check=True)


if __name__ == "__main__":
    halls = sorted(p.parent for p in client.rglob("ScoketGame.lua") if "archive" not in p.parts)
    assert len(halls) == 5, halls
    for hall in halls:
        check(hall)
        subprocess.run([os.getenv("HALL_LUA", "lua"), client / "tests/hall_news.lua", hall], check=True)
    print("Verified five hall service screens and all 16 scene resources in each of five client packages.")

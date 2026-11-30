"""从仓库根目录运行，核对各打包目录实际使用的心跳、大厅登录和密码房脚本。"""
import os
from pathlib import Path
import subprocess


tests = Path(__file__).resolve().parent
client = tests.parent
lua = os.environ.get("LUA", "lua")
sockets = [p for p in sorted(client.rglob("ScoketGame.lua")) if "archive" not in p.parts]
assert sockets, "缺少打包的大厅脚本"
for socket in sockets:
    root = next(p for p in socket.parents if p.name in {"assets", "main", "alternate"})
    source = root / "src"
    byte_array = source / "framework/cc/utils/ByteArray.lua"
    if not byte_array.is_file():
        byte_array = root / "framework/cc/utils/ByteArray.lua"
    if 'require("hall.network.Encrypt")' in socket.read_text():
        cipher = socket.parent / "network/Encrypt.lua"
    else:
        cipher = source / "socket/Encrypt.lua"
        if not cipher.is_file():
            cipher = root / "socket/Encrypt.lua"
    subprocess.run([lua, tests / "douniu_heartbeat.lua", socket, byte_array, cipher], check=True)
    keypad = socket.parent / "scene/group/join/group_join.lua"
    subprocess.run([lua, tests / "douniu_password.lua", keypad], check=True)
    subprocess.run([lua, tests / "hall_login.lua", socket.parent / "HallServer.lua"], check=True)
    subprocess.run([lua, tests / "hall_gold_list.lua", socket.parent, byte_array], check=True)
    friend = socket.parent / "FriendTable.lua"
    directory = (socket.parent / "ItremGame.lua").read_text()
    if 'local directory=require("hall.FriendTable")' in directory:
        assert "directory.addEntries(self.listView,self.item)" in directory
        assert "directory.addClubEntries(self.listView,self.item," in directory
    else:
        assert 'require("hall.FriendTable").addEntries(self.listView,self.item)' in directory
    subprocess.run([lua, tests / "friend_table.lua", friend], check=True)
    subprocess.run([lua, tests / "username_password.lua", socket.parent / "login/UsernameView.lua"], check=True)
    subprocess.run([lua, tests / "channel_settings.lua", socket.parent / "login/ChannelSettings.lua"], check=True)
    subprocess.run([lua, tests / "hall_wallet.lua", socket.parent], check=True)
    bootstrap = root / "hall/network/Request.lua"
    invitation = socket.parent / "familyCircle/TheInvitationLayer.lua"
    xhr = root / "TTLuaHelps.lua"
    args = [xhr] if xhr.is_file() else []
    subprocess.run([lua, tests / "douniu_gift.lua", bootstrap, invitation, *args], check=True)
    config = source / "config.lua" if (source / "config.lua").is_file() else root / "config.lua"
    types = socket.parent / "network/PACKET_DATA_TYPE.lua"
    if not types.is_file():
        types = root / "hall/network/PACKET_DATA_TYPE.lua"
    builder = cipher.with_name("PacketBuilder.lua")
    protocols = [p for p in (root / "games" if (root / "games").is_dir() else root).rglob("NiuNiuProtocol.lua")
                 if "niuniu" in {part.lower() for part in p.parts} or "NewNiuniu" in p.parts]
    assert protocols, root
    for protocol in protocols:
        subprocess.run([lua, tests / "douniu_bootstrap.lua", config, socket.parent, bootstrap,
                        types, byte_array, builder, protocol], check=True)
print(f"Verified username recovery, history navigation, heartbeat, room PIN, hall login, gift retries, invitations and gold table lists in {len(sockets)} packaged halls.")

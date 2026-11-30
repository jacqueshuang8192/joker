#pragma once

#include <climits>
#include "md5/md5.h"

extern "C" {
#include "lauxlib.h"
}

// 使用引擎自带的 MD5，按 Lua 字符串的实际字节数计算，保留内嵌的零字节。
inline int luaMd5Digest(lua_State* state)
{
    size_t size = 0;
    const char* input = luaL_checklstring(state, 1, &size);
    luaL_argcheck(state, size <= INT_MAX, 1, "input too long");
    md5_state_t context;
    md5_byte_t digest[16];
    md5_init(&context);
    md5_append(&context, reinterpret_cast<const md5_byte_t*>(input), static_cast<int>(size));
    md5_finish(&context, digest);
    lua_pushlstring(state, reinterpret_cast<const char*>(digest), sizeof(digest));
    return 1;
}

inline void registerLuaMd5(lua_State* state)
{
    lua_getglobal(state, "package");
    lua_getfield(state, -1, "loaded");
    lua_pushcfunction(state, luaMd5Digest);
    lua_setfield(state, -2, "cocos.md5");
    lua_pop(state, 2);
}

"""精简 Android 游戏图片中的编码冗余和 Photoshop 编辑历史，不解码或有损转码图片。"""

import hashlib
import re
import struct
import zlib

_PNG = b"\x89PNG\r\n\x1a\n"
_XMP = b"http://ns.adobe.com/xap/1.0/\0"
_EXT = b"http://ns.adobe.com/xmp/extension/\0"


def _png_chunk(kind, value):
    payload = kind + value
    return struct.pack(">I", len(value)) + payload + struct.pack(">I", zlib.crc32(payload))


def _compact_png_text(kind, value):
    # 文字仍保留在 PNG 中，包括作者、版权、方向及色彩描述，仅用格式自带的 zlib 编码。
    key, sep, rest = value.partition(b"\0")
    # 部分 PNG 解码器对解压后的单条文本限制为 1 MiB，超出时保留原未压缩块。
    if not sep or not 128 <= len(rest) <= 1024 * 1024:
        return None
    if kind == b"tEXt":
        return _png_chunk(b"zTXt", key + b"\0\0" + zlib.compress(rest, 9))
    if kind == b"iTXt" and rest.startswith(b"\0\0"):
        fields = rest[2:].split(b"\0", 2)
        if len(fields) == 3:
            language, translated_key, text = fields
            return _png_chunk(kind, key + b"\0\x01\0" + language + b"\0" + translated_key
                              + b"\0" + zlib.compress(text, 9))
    return None


def _png(data):
    parts = [_PNG]
    idat = []
    slot = None
    pos = len(_PNG)
    while pos + 12 <= len(data):
        size, kind = struct.unpack_from(">I4s", data, pos)
        end = pos + size + 12
        if end > len(data) or kind == b"acTL":  # 动画 PNG 保留原帧布局。
            return data
        raw = data[pos:end]
        value = raw[8:-4]
        if kind == b"IDAT":
            if slot is None:
                slot = len(parts)
                parts.append(b"")
            idat.append(value)
        else:
            compact = _compact_png_text(kind, value) if kind in (b"iTXt", b"tEXt") else None
            parts.append(compact if compact and len(compact) < len(raw) else raw)
        pos = end
        if kind == b"IEND":
            break
    else:
        return data
    if slot is None:
        return data

    # 保留相同的 PNG 滤波行、调色板、透明度、色彩块与文件尾部。只重压 IDAT 的无损流。
    stream = b"".join(idat)
    inflater = zlib.decompressobj()
    try:
        pixels = inflater.decompress(stream, 64 * 1024 * 1024)
    except zlib.error:
        return data
    if inflater.eof and not inflater.unused_data:
        packed = zlib.compress(pixels, 9)
        if len(packed) < len(stream):
            stream = packed
    parts[slot] = _png_chunk(b"IDAT", stream)
    return b"".join(parts) + data[pos:]


# Adobe 会将数万条历史文档 ID 拆成连续的 APP1 扩展段。只清理这个列表中的普通条目；
# 包含其他编辑器属性、署名或未知嵌套结构的 XML 按原样保留。
_ANCESTORS = re.compile(rb"<photoshop:DocumentAncestors>\s*<rdf:Bag>(.*?)</rdf:Bag>\s*"
                        rb"</photoshop:DocumentAncestors>", re.DOTALL)
_DOCUMENT_ID = re.compile(rb"<rdf:li>(?:[0-9a-fA-F_-]+|(?:uuid:|xmp\.(?:iid|did):|adobe:docid:)"
                          rb"[A-Za-z0-9_: .-]+)</rdf:li>\s*", re.IGNORECASE)


def _drop_ancestor_ids(match):
    body = match.group(1)
    return match.group().replace(body, _DOCUMENT_ID.sub(b"", body), 1) if body else match.group()


def _jpeg(data):
    if _EXT not in data:
        return data
    # JPEG 扫描数据中的 0xff 需要特殊转义。仅处理首个 SOS 之前的标准长度段。
    parts = [data[:2]]
    pos = 2
    main = None
    pieces = []
    guid = length = None
    while pos + 4 <= len(data):
        marker = data[pos:pos+2]
        if marker == b"\xff\xda":
            break
        if marker[0] != 0xff:
            return data
        size = int.from_bytes(data[pos+2:pos+4], "big")
        end = pos + 2 + size
        if size < 2 or end > len(data):
            return data
        value = data[pos+4:end]
        if marker == b"\xff\xe1" and value.startswith(_XMP):
            if main is not None:
                return data
            main = len(parts)
        if marker == b"\xff\xe1" and value.startswith(_EXT):
            header = value[len(_EXT):]
            if len(header) < 40:
                return data
            chunk_guid, total, offset = struct.unpack_from(">32sII", header)
            if guid is not None and (guid, length) != (chunk_guid, total):
                return data
            guid, length = chunk_guid, total
            pieces.append((offset, len(parts), header[40:]))
        parts.append(data[pos:end])
        pos = end
    else:
        return data
    if main is None or not pieces or parts[main].count(guid) != 1:
        return data
    pieces.sort()
    size = 0
    for offset, _, chunk in pieces:
        if offset != size:
            return data
        size += len(chunk)
    if size != length:
        return data
    packet = b"".join(chunk for _, _, chunk in pieces)
    if hashlib.md5(packet).hexdigest().upper().encode() != guid:
        return data
    # 不重新序列化 XML，保留原命名空间、文本图层和其余元数据的原始字节。
    compact = _ANCESTORS.sub(_drop_ancestor_ids, packet)
    if len(compact) >= len(packet):
        return data
    new_guid = hashlib.md5(compact).hexdigest().upper().encode()
    parts[main] = parts[main].replace(guid, new_guid)
    for _, index, _ in pieces:
        parts[index] = b""
    segments = []
    max_chunk = 65533 - len(_EXT) - 40
    for offset in range(0, len(compact), max_chunk):
        value = _EXT + struct.pack(">32sII", new_guid, len(compact), offset) + compact[offset:offset+max_chunk]
        segments.append(b"\xff\xe1" + struct.pack(">H", len(value)+2) + value)
    parts[pieces[0][1]] = b"".join(segments)
    return b"".join(parts) + data[pos:]


def optimize_image(relative_path, data):
    """返回相同像素的较小图片，其他格式或无收益文件直接沿用原始字节。"""
    if not str(relative_path).lower().endswith((".png", ".jpg", ".jpeg")):
        return data
    if data.startswith(_PNG):
        result = _png(data)
    elif data.startswith(b"\xff\xd8"):
        result = _jpeg(data)
    else:
        return data
    return result if len(result) < len(data) else data

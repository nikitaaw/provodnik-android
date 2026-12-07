#!/usr/bin/env python3
"""Собирает минимальный resources.arsc: один drawable-файл в пакете app.folders.

Нужен, потому что aapt2 под arm64 нет, а android:icon требует ресурс.
"""
import struct
import sys

RES_STRING_POOL = 0x0001
RES_TABLE = 0x0002
RES_TABLE_PACKAGE = 0x0200
RES_TABLE_TYPE = 0x0201
RES_TABLE_TYPE_SPEC = 0x0202

TYPE_REFERENCE = 0x01
TYPE_STRING = 0x03

PACKAGE_ID = 0x7F
TYPE_DRAWABLE = 1
ENTRY_ICON = 0
ICON_ID = (PACKAGE_ID << 24) | (TYPE_DRAWABLE << 16) | ENTRY_ICON

PACKAGE_HEADER_SIZE = 284          # 8 + id(4) + name(256) + 4*4
TYPE_HEADER_BASE = 20              # chunk + id/res0/res1 + entryCount + entriesStart
CONFIG_SIZE = 28                   # size + imsi + locale + screenType + input + screenSize + version


class Pool:
    def __init__(self, items):
        self.items = items

    def encode(self):
        offsets = []
        data = bytearray()
        for s in self.items:
            offsets.append(len(data))
            units = s.encode("utf-16-le")
            data += struct.pack("<H", len(units) // 2) + units + b"\x00\x00"
        while len(data) % 4:
            data += b"\x00"
        n = len(self.items)
        header_size = 28
        strings_start = header_size + 4 * n
        size = strings_start + len(data)
        out = struct.pack("<HHIIIIII", RES_STRING_POOL, header_size, size,
                          n, 0, 0, strings_start, 0)
        for off in offsets:
            out += struct.pack("<I", off)
        return out + bytes(data)


def type_spec(type_id, entry_count):
    size = 16 + 4 * entry_count
    out = struct.pack("<HHIBBH", RES_TABLE_TYPE_SPEC, 16, size, type_id, 0, 0)
    out += struct.pack("<I", entry_count)
    for _ in range(entry_count):
        out += struct.pack("<I", 0)
    return out


def type_chunk(type_id, entry_count, value_data, data_type):
    header_size = TYPE_HEADER_BASE + CONFIG_SIZE
    entries_start = header_size + 4 * entry_count
    entry = struct.pack("<HHI", 8, 0, 0)             # ResTable_entry: size, flags, key
    entry += struct.pack("<HBBI", 8, 0, data_type, value_data)  # Res_value
    size = entries_start + len(entry)
    out = struct.pack("<HHIBBH", RES_TABLE_TYPE, header_size, size, type_id, 0, 0)
    out += struct.pack("<II", entry_count, entries_start)
    out += struct.pack("<I", CONFIG_SIZE) + b"\x00" * (CONFIG_SIZE - 4)  # default config
    for _ in range(entry_count):                      # offsets: entry 0 сразу после массива
        out += struct.pack("<I", 0)
    return out + entry


def build(package="app.files", icon_path="res/drawable/icon.png"):
    global_pool = Pool([icon_path]).encode()
    type_pool = Pool(["drawable"]).encode()
    key_pool = Pool(["icon"]).encode()

    body = type_pool + key_pool
    body += type_spec(TYPE_DRAWABLE, 1)
    body += type_chunk(TYPE_DRAWABLE, 1, 0, TYPE_STRING)   # 0 — индекс пути в global pool

    name = package.encode("utf-16-le")
    name = name + b"\x00" * (256 - len(name))
    package_header = struct.pack("<HHII", RES_TABLE_PACKAGE, PACKAGE_HEADER_SIZE,
                                 PACKAGE_HEADER_SIZE + len(body), PACKAGE_ID)
    package_header += name
    package_header += struct.pack("<IIII",
                                  PACKAGE_HEADER_SIZE,          # typeStrings
                                  1,                            # lastPublicType
                                  PACKAGE_HEADER_SIZE + len(type_pool),  # keyStrings
                                  1)                            # lastPublicKey
    package_chunk = package_header + body

    payload = global_pool + package_chunk
    table = struct.pack("<HHII", RES_TABLE, 12, 12 + len(payload), 1)
    return table + payload


def dump(data):
    kind, hsz, size = struct.unpack_from("<HHI", data, 0)
    assert kind == RES_TABLE, "не ResTable"
    assert size == len(data), (size, len(data))
    count = struct.unpack_from("<I", data, 8)[0]
    off = hsz
    print("ResTable: %d байт, пакетов %d" % (len(data), count))

    # global string pool
    k, hs, sz = struct.unpack_from("<HHI", data, off)
    assert k == RES_STRING_POOL, k
    n, styles, flags, sstart, _ = struct.unpack_from("<IIIII", data, off + 8)
    gstrings = []
    for i in range(n):
        so = struct.unpack_from("<I", data, off + 28 + 4 * i)[0]
        p = off + sstart + so
        ln = struct.unpack_from("<H", data, p)[0]
        gstrings.append(data[p + 2:p + 2 + 2 * ln].decode("utf-16-le"))
    print("  global strings:", gstrings)
    off += sz

    k, hs, sz = struct.unpack_from("<HHI", data, off)
    assert k == RES_TABLE_PACKAGE, k
    pkg_id = struct.unpack_from("<I", data, off + 8)[0]
    pname = data[off + 12:off + 12 + 256].decode("utf-16-le").split("\x00")[0]
    type_strings, last_pub_type, key_strings, last_pub_key = struct.unpack_from("<IIII", data, off + 268)
    print("  package 0x%02x %s, headerSize %d" % (pkg_id, pname, hs))
    if pkg_id != PACKAGE_ID:
        raise SystemExit("неверный package id")

    def read_pool(base):
        kk, hhs, ssz = struct.unpack_from("<HHI", data, base)
        assert kk == RES_STRING_POOL, "ожидался string pool"
        nn, _, _, ss, _ = struct.unpack_from("<IIIII", data, base + 8)
        out = []
        for i in range(nn):
            so = struct.unpack_from("<I", data, base + 28 + 4 * i)[0]
            p = base + ss + so
            ln = struct.unpack_from("<H", data, p)[0]
            out.append(data[p + 2:p + 2 + 2 * ln].decode("utf-16-le"))
        return out, ssz

    types, _ = read_pool(off + type_strings)
    keys, _ = read_pool(off + key_strings)
    print("  types:", types, "keys:", keys)

    base = off + hs
    while base < off + sz:
        kk, hhs, ssz = struct.unpack_from("<HHI", data, base)
        if kk == RES_TABLE_TYPE_SPEC:
            tid = data[base + 8]
            cnt = struct.unpack_from("<I", data, base + 12)[0]
            print("  typeSpec id=%d entries=%d" % (tid, cnt))
        elif kk == RES_TABLE_TYPE:
            tid = data[base + 8]
            cnt, estart = struct.unpack_from("<II", data, base + 12)
            cfg_size = struct.unpack_from("<I", data, base + 20)[0]
            print("  type id=%d entries=%d entriesStart=%d config=%d (%s)"
                  % (tid, cnt, estart, cfg_size, types[tid - 1]))
            eoff = struct.unpack_from("<I", data, base + hhs + 0)[0]
            ep = base + estart + eoff
            esize, eflags, ekey = struct.unpack_from("<HHI", data, ep)
            vsize, res0, vtype, vdata = struct.unpack_from("<HBBI", data, ep + esize)
            print("    %s = %s" % (keys[ekey],
                                   gstrings[vdata] if vtype == TYPE_STRING else ("0x%08x" % vdata)))
        base += ssz
    assert base == off + sz
    print("ok")


if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else "resources.arsc"
    blob = build()
    open(out, "wb").write(blob)
    print("written %s: %d байт" % (out, len(blob)))
    dump(blob)

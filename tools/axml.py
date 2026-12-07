#!/usr/bin/env python3
"""Собирает бинарный AndroidManifest.xml (AXML) без aapt2.

Поддерживает ровно то, что нужно этому приложению: строковые/целочисленные/
булевы атрибуты пространства android, вложенные элементы, <queries>.
"""
import struct
import sys

STRING_POOL = 0x0001
XML = 0x0003
RESOURCE_MAP = 0x0180
START_NS = 0x0100
END_NS = 0x0101
START_EL = 0x0102
END_EL = 0x0103

ANDROID_NS = "http://schemas.android.com/apk/res/android"
NO_ENTRY = 0xFFFFFFFF

TYPE_STRING = 0x03
class Ref:
    """Ссылка на ресурс приложения, например android:icon="@drawable/icon"."""

    def __init__(self, rid):
        self.rid = rid
TYPE_INT_DEC = 0x10
TYPE_INT_BOOLEAN = 0x12
TYPE_REFERENCE = 0x01

# android.R.attr.* (значения из android.jar, API 35)
ATTR = {
    "theme": 16842752,
    "label": 16842753,
    "icon": 16842754,
    "name": 16842755,
    "exported": 16842768,
    "versionCode": 16843291,
    "versionName": 16843292,
    "minSdkVersion": 16843276,
    "targetSdkVersion": 16843376,
    "allowBackup": 16843392,
    "supportsRtl": 16843695,
    "largeHeap": 16843610,
    "authorities": 16842776,
    "grantUriPermissions": 16842779,
    "maxSdkVersion": 16843377,
    "mimeType": 16842790,
    "requestLegacyExternalStorage": 16844291,
    "debuggable": 16842767,
}


class El:
    def __init__(self, name, attrs=None, children=None):
        self.name = name
        # attrs: список (android_attr_name, value) где value: str | int | bool
        self.attrs = attrs or []
        self.children = children or []


class Pool:
    def __init__(self):
        self.items = []
        self.index = {}

    def add(self, s):
        if s not in self.index:
            self.index[s] = len(self.items)
            self.items.append(s)
        return self.index[s]


def typed(v):
    if isinstance(v, Ref):
        return TYPE_REFERENCE, v.rid, None
    if isinstance(v, bool):
        return TYPE_INT_BOOLEAN, 1 if v else 0, "true" if v else "false"
    if isinstance(v, int):
        return TYPE_INT_DEC, v, str(v)
    return TYPE_STRING, None, v


def collect_attrs(el, out):
    for a in el.attrs:
        name = a[1] if len(a) == 3 else a[0]
        if len(a) == 2 or a[0] == "android":
            out[name] = ATTR[name]
    for c in el.children:
        collect_attrs(c, out)


def build_string_pool(strings):
    n = len(strings)
    offsets = []
    data = bytearray()
    for s in strings:
        offsets.append(len(data))
        units = s.encode("utf-16-le")
        count = len(units) // 2
        data += struct.pack("<H", count)
        data += units
        data += b"\x00\x00"
    while len(data) % 4:
        data += b"\x00"
    header_size = 28
    strings_start = header_size + 4 * n
    size = strings_start + len(data)
    out = struct.pack("<HHIIIIII", STRING_POOL, header_size, size,
                      n, 0, 0, strings_start, 0)
    for off in offsets:
        out += struct.pack("<I", off)
    out += bytes(data)
    return out


def build_resource_map(res_ids):
    if not res_ids:
        return b""
    size = 8 + 4 * len(res_ids)
    out = struct.pack("<HHI", RESOURCE_MAP, 8, size)
    for rid in res_ids:
        out += struct.pack("<I", rid)
    return out


def attr_chunk(pool, name, value, ns="android"):
    dtype, data, raw = typed(value)
    ns_idx = pool.index[ANDROID_NS] if ns == "android" else NO_ENTRY
    name_idx = pool.index[name]
    if dtype == TYPE_STRING:
        data = pool.index[raw]
        raw_idx = data
    else:
        raw_idx = NO_ENTRY
        if dtype == TYPE_INT_BOOLEAN:
            raw_idx = pool.index["true"] if data else pool.index["false"]
        elif dtype == TYPE_INT_DEC:
            raw_idx = pool.index[str(value)]
    return struct.pack("<IIIHBBI", ns_idx, name_idx, raw_idx, 8, 0, dtype, data)


def node_header(kind, body_len, header_size=16, line=1):
    chunk_size = header_size + body_len
    return struct.pack("<HHI", kind, header_size, chunk_size) + struct.pack("<II", line, NO_ENTRY)


def build_el(pool, el):
    def sort_key(a):
        if len(a) == 2 or a[0] == "android":
            name = a[0] if len(a) == 2 else a[1]
            return ATTR[name]
        return 0xFFFFFFFF

    attrs = sorted(el.attrs, key=sort_key)
    ext = struct.pack("<IIHHHHHH", NO_ENTRY, pool.index[el.name], 20, 20,
                      len(attrs), 0, 0, 0)
    chunks = b""
    for a in attrs:
        if len(a) == 2:
            chunks += attr_chunk(pool, a[0], a[1])
        else:
            chunks += attr_chunk(pool, a[1], a[2], a[0] if a[0] else None)
    payload = ext + chunks
    out = node_header(START_EL, len(payload)) + payload
    for c in el.children:
        out += build_el(pool, c)
    end_payload = struct.pack("<II", NO_ENTRY, pool.index[el.name])
    out += node_header(END_EL, len(end_payload)) + end_payload
    return out


def build(root):
    # 1. порядок строк: имена атрибутов по возрастанию resId, затем всё остальное
    res = {}
    collect_attrs(root, res)
    attr_names = sorted(res.keys(), key=lambda k: res[k])
    res_ids = [res[k] for k in attr_names]

    pool = Pool()
    for n in attr_names:
        pool.add(n)

    pool.add(ANDROID_NS)
    pool.add("android")
    pool.add("true")
    pool.add("false")

    def add_value(v):
        if isinstance(v, Ref):
            return
        pool.add(v if isinstance(v, str) else str(v))

    def add_el_strings(el):
        pool.add(el.name)
        for a in el.attrs:
            if len(a) == 2:
                add_value(a[1])
            else:
                pool.add(a[1])
                add_value(a[2])
        pool.add(el.name)
        for c in el.children:
            add_el_strings(c)

    add_el_strings(root)

    ns = struct.pack("<HHII", START_NS, 16, 24, 1) + struct.pack("<I", NO_ENTRY) + \
        struct.pack("<II", pool.index["android"], pool.index[ANDROID_NS])
    ns_end = struct.pack("<HHII", END_NS, 16, 24, 1) + struct.pack("<I", NO_ENTRY) + \
        struct.pack("<II", pool.index["android"], pool.index[ANDROID_NS])

    parts = [build_string_pool(pool.items), build_resource_map(res_ids), ns]
    parts.append(build_el(pool, root))
    parts.append(ns_end)
    body = b"".join(parts)
    header = struct.pack("<HHI", XML, 8, 8 + len(body))
    return header + body, len(pool.items), len(res_ids)


def manifest():
    return El("manifest", [(None, "package", "app.files"),
                           ("versionCode", 1), ("versionName", "1.0")], [
        El("uses-sdk", [("minSdkVersion", 26), ("targetSdkVersion", 34)]),
        El("uses-permission", [("name", "android.permission.READ_EXTERNAL_STORAGE"),
                               ("maxSdkVersion", 32)]),
        El("uses-permission", [("name", "android.permission.WRITE_EXTERNAL_STORAGE"),
                               ("maxSdkVersion", 29)]),
        El("uses-permission", [("name", "android.permission.MANAGE_EXTERNAL_STORAGE")]),
        El("uses-permission", [("name", "android.permission.REQUEST_INSTALL_PACKAGES")]),
        El("queries", [], [
            El("intent", [], [
                El("action", [("name", "android.intent.action.VIEW")]),
                El("data", [("mimeType", "*/*")]),
            ]),
        ]),
        El("application", [
            ("label", "Проводник"),
            ("icon", Ref(0x7f010000)),
            ("allowBackup", True),
            ("supportsRtl", True),
            ("largeHeap", True),
            ("requestLegacyExternalStorage", True),
        ], [
            El("activity", [("name", ".MainActivity"), ("exported", True),
                            ("label", "Проводник")], [
                El("intent-filter", [], [
                    El("action", [("name", "android.intent.action.MAIN")]),
                    El("category", [("name", "android.intent.category.LAUNCHER")]),
                ]),
            ]),
            El("provider", [
                ("name", ".sys.FilesProvider"),
                ("authorities", "app.files.files"),
                ("exported", False),
                ("grantUriPermissions", True),
            ]),
        ]),
    ])


def dump(path):
    """Печать чанков — для проверки структуры."""
    data = open(path, "rb").read()
    kind, hsz, size = struct.unpack_from("<HHI", data, 0)
    assert kind == XML and size == len(data), (kind, size, len(data))
    off = hsz
    strings = []
    while off < len(data):
        k, hs, sz = struct.unpack_from("<HHI", data, off)
        if k == STRING_POOL:
            count, _, flags, sstart, _ = struct.unpack_from("<IIIII", data, off + 8)
            assert flags == 0, "ожидался UTF-16 пул"
            for i in range(count):
                so = struct.unpack_from("<I", data, off + 28 + 4 * i)[0]
                p = off + sstart + so
                n = struct.unpack_from("<H", data, p)[0]
                strings.append(data[p + 2:p + 2 + 2 * n].decode("utf-16-le"))
        elif k == RESOURCE_MAP:
            n = (sz - hs) // 4
            ids = struct.unpack_from("<%dI" % n, data, off + hs)
            print("resource map:", ["0x%08x" % i for i in ids])
        elif k == START_EL:
            ns, nm, astart, asize, acount, _i, _c, _s = struct.unpack_from("<IIHHHHHH", data, off + 16)
            attrs = []
            for a in range(acount):
                ao = off + 16 + astart + a * asize
                ans, anm, araw, vsz, _r, vtype, vdata = struct.unpack_from("<IIIHBBI", data, ao)
                if vtype == TYPE_STRING:
                    val = strings[vdata]
                elif vtype == TYPE_REFERENCE:
                    val = "@0x%08x" % vdata
                elif vtype == TYPE_INT_BOOLEAN:
                    val = "true" if vdata else "false"
                else:
                    val = str(vdata)
                attrs.append("%s=%s" % (strings[anm], val))
            print("  <" + strings[nm], " ".join(attrs) + ">")
        elif k == END_EL:
            nm = struct.unpack_from("<I", data, off + 20)[0]
            print("  </" + strings[nm] + ">")
        off += sz
    print("ok: %d bytes, %d strings, разобрано до %d" % (len(data), len(strings), off))
    assert off == len(data), "хвост не разобран"


if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else "AndroidManifest.xml"
    blob, nstr, nres = build(manifest())
    open(out, "wb").write(blob)
    print("written %s: %d bytes, %d strings, %d attrs" % (out, len(blob), nstr, nres))
    dump(out)

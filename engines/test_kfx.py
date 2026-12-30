"""Makes a tiny KFX book for the tests, since real ones belong to somebody."""
import io
import struct
import sys

NAMES = ["t1", "s1", "s2", "st1", "st2", "bold", "note", "web", "pic", "pic-ad", "body", "toc"]
FIRST = 1000


def num(n):
    out = [n & 0x7F | 0x80]
    while n > 0x7F:
        n >>= 7
        out.insert(0, n & 0x7F)
    return bytes(out)


def sym(s):
    return FIRST + NAMES.index(s) if s in NAMES else int(s[1:]) if s.startswith("$") else ["name", "version", "imports", "symbols", "max_id"].index(s) + 4


class S(str):
    pass


def wrap(kind, body):
    return bytes([kind << 4 | len(body)]) + body if len(body) < 14 else bytes([kind << 4 | 14]) + num(len(body)) + body


def ion(v):
    if isinstance(v, bool):
        return bytes([0x11 if v else 0x10])
    if isinstance(v, int):
        return wrap(2, v.to_bytes((v.bit_length() + 7) // 8, "big"))
    if isinstance(v, float):
        return wrap(4, struct.pack(">d", v))
    if isinstance(v, S):
        n = sym(v)
        return wrap(7, n.to_bytes((n.bit_length() + 7) // 8, "big"))
    if isinstance(v, str):
        return wrap(8, v.encode())
    if isinstance(v, list):
        return wrap(11, b"".join(map(ion, v)))
    body = b"".join(num(sym(k)) + ion(x) for k, x in v.items())
    return b"\xd1" + num(len(body)) + body if len(body) == 1 else wrap(13, body)


def noted(label, v):
    body = ion(v)
    n = num(label)
    return wrap(14, num(len(n)) + n + body)


START = b"\xe0\x01\x00\xea"


def book(locked):
    from PIL import Image
    png = io.BytesIO()
    Image.new("RGB", (40, 30), "red").save(png, "PNG")
    text = lambda i, **k: {"$159": S("$269"), "$145": {"name": S("t1"), "$403": i}, **{a.replace("_", "$"): b for a, b in k.items()}}
    things = [
        ("$145", "t1", {"name": S("t1"), "$146": ["Chapter Öne", "Some bold words & a note1 and a link.", "Chapter Two", "The end of it all.", "1 This is the note."]}),
        ("$157", "bold", {"$173": S("bold"), "$13": S("$361")}),
        ("$259", "st1", {"$176": S("st1"), "$146": [
            text(0, _155=1, _790=1),
            text(1, _155=2, _142=[{"$143": 5, "$144": 4, "$157": S("bold")}, {"$143": 24, "$144": 1, "$179": S("note"), "$616": S("$617")}, {"$143": 32, "$144": 4, "$179": S("web")}]),
            {"$159": S("$271"), "$155": 3, "$175": S("pic")}]}),
        ("$259", "st2", {"$176": S("st2"), "$146": [text(2, _155=4, _790=1), text(3, _155=5), text(4, _155=6, _615=S("$281"))]}),
        ("$260", "s1", {"$174": S("s1"), "$141": [{"$155": 10, "$176": S("st1"), "$159": S("$270")}]}),
        ("$260", "s2", {"$174": S("s2"), "$141": [{"$155": 11, "$176": S("st2"), "$159": S("$270")}]}),
        ("$266", "note", {"$180": S("note"), "$183": {"$155": 6, "$143": 0}}),
        ("$266", "web", {"$180": S("web"), "$186": "https://example.com"}),
        ("$164", "pic", {"$161": S("$284"), "$175": S("pic")}),
        ("$417", "pic-ad", png.getvalue()),
        ("$419", "$348", {"$253": [{"$155": S("pic"), "$254": [S("pic-ad")]}]}),
        ("$391", "toc", {"$235": S("$212"), "$247": [{"$241": {"$244": "Chapter Öne"}, "$246": {"$155": 1, "$143": 0}}, {"$241": {"$244": "Chapter Two"}, "$246": {"$155": 4, "$143": 0}}]}),
        ("$490", "$348", {"$491": [{"$495": "kindle_title_metadata", "$258": [{"$492": "title", "$307": "A Test"}, {"$492": "author", "$307": "Zoë"}]}]}),
        ("$538", "$348", {"$169": [{"$178": S("$351"), "$170": [S("s1"), S("s2")]}]}),
    ]
    body, table = b"", b""
    for kind, name, v in things:
        piece = v if isinstance(v, bytes) else START + noted(sym(kind), v)
        entity = b"ENTY" + struct.pack("<HI", 1, 10) + piece
        table += struct.pack("<IIQQ", sym(name), sym(kind), len(body), len(entity))
        body += entity
    # The names that this book adds, after all of Amazon's.
    names = START + noted(3, {"imports": [{"name": "YJ_symbols", "version": 10, "max_id": FIRST - 10}], "symbols": NAMES})
    at = 18
    info = START + ion({"$411": 1 if locked else 0, "$413": at, "$414": len(table), "$415": at + len(table), "$416": len(names)})
    size = at + len(table) + len(names) + len(info)
    return b"CONT" + struct.pack("<HIII", 2, size, size - len(info), len(info)) + table + names + info + body


with open(sys.argv[2], "wb") as f:
    f.write(b"\xeaDRMION\xee" + bytes(500) if sys.argv[1] == "shop" else book(sys.argv[1] == "locked"))

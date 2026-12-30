"""Reads Kindle's KFX books, the ones that aren't locked, such as documents that were sent to a Kindle.

A KFX is a container of small pieces written in Ion, Amazon's binary cousin of JSON. The names of things are numbers
from a list that Amazon keeps, so they're known here by number, with what each means beside it.
"""
import datetime
import decimal
import struct


class Sym(str):
    """The name of something, as opposed to a piece of text."""


class Noted:
    """A value with labels on it."""
    def __init__(self, labels, value):
        self.labels, self.value = labels, value


def bare(v):
    return v.value if isinstance(v, Noted) else v


class Ion:
    """Just enough of Ion's binary form to read a book. Names below 10 are Ion's own."""
    OWN = ["$0", "$ion", "$ion_1_0", "$ion_symbol_table", "name", "version", "imports", "symbols", "max_id", "$ion_shared_symbol_table"]

    def __init__(self, data, names=None):
        self.b, self.names = data, names or {}

    def name(self, n):
        return Sym(self.OWN[n] if n < len(self.OWN) else self.names.get(n) or f"${n}")

    def uint(self, i):
        v = 0
        while True:
            c = self.b[i]
            i += 1
            v = v << 7 | c & 0x7F
            if c & 0x80:
                return v, i

    def sint(self, i):
        c = self.b[i]
        i += 1
        sign, v = -1 if c & 0x40 else 1, c & 0x3F
        while not c & 0x80:
            c = self.b[i]
            i += 1
            v = v << 7 | c & 0x7F
        return sign * v, i

    def number(self, a, z):
        if a >= z:
            return 0
        v = int.from_bytes(self.b[a:z], "big")
        top = 1 << (8 * (z - a) - 1)
        return -(v & ~top) if v & top else v

    def all(self, i=0, end=None):
        end = len(self.b) if end is None else end
        out = []
        while i < end:
            if self.b[i:i + 4] == b"\xe0\x01\x00\xea":
                i += 4
                continue
            v, i = self.value(i)
            if v is not Ion:  # Padding
                out.append(v)
        return out

    def value(self, i):
        c = self.b[i]
        i += 1
        kind, n = c >> 4, c & 15
        if kind == 1:
            return (None if n == 15 else n == 1), i
        if n == 15:
            return None, i
        if n == 14 or kind == 13 and n == 1:
            n, i = self.uint(i)
        z = i + n
        if z > len(self.b):
            raise ValueError("cut short")
        b = self.b
        if kind == 0:
            return Ion, z
        if kind in (2, 3):
            v = int.from_bytes(b[i:z], "big")
            return (-v if kind == 3 else v), z
        if kind == 4:
            return (0.0 if not n else struct.unpack(">f" if n == 4 else ">d", b[i:z])[0]), z
        if kind == 5:
            if not n:
                return decimal.Decimal(0), z
            e, i = self.sint(i)
            return decimal.Decimal(self.number(i, z)).scaleb(e), z
        if kind == 6:
            _, i = self.sint(i)
            parts = []
            while i < z and len(parts) < 6:
                p, i = self.uint(i)
                parts.append(p)
            return "-".join(map(str, parts[:3])), z
        if kind == 7:
            return self.name(int.from_bytes(b[i:z], "big")), z
        if kind == 8:
            return b[i:z].decode("utf-8", "replace"), z
        if kind in (9, 10):
            return bytes(b[i:z]), z
        if kind in (11, 12):
            return self.all(i, z), z
        if kind == 13:
            out = {}
            while i < z:
                k, i = self.uint(i)
                v, i = self.value(i)
                if v is not Ion:
                    out[self.name(k)] = v
            return out, z
        if kind == 14:
            size, i = self.uint(i)
            stop, labels = i + size, []
            while i < stop:
                k, i = self.uint(i)
                labels.append(self.name(k))
            v, i = self.value(i)
            return Noted(labels, v), z
        raise ValueError("not Ion")


def pieces(data, Known):
    """Every piece in the file, as {kind: {name: value}}."""
    if data[:8] == b"\xeaDRMION\xee":
        raise Known("locked")
    if data[:4] != b"CONT":
        raise Known("This KFX is damaged, or only part of a book")
    out, names, at = {}, {}, 0
    found = []
    # A few files hold several containers, one after another.
    while data[at:at + 4] == b"CONT":
        version, size, info_at, info_size = struct.unpack_from("<HIII", data, at + 4)
        info = bare(Ion(data[at + info_at:at + info_at + info_size]).all()[0])
        if info.get("$411"):  # How it's locked, where 0 is not at all
            raise Known("locked")
        a, n = info.get("$415", 0), info.get("$416", 0)  # The names that this book adds to Amazon's
        if n:
            for t in Ion(data[at + a:at + a + n]).all():
                t = bare(t)
                first = 10 + sum(bare(x).get("max_id", 0) for x in t.get("imports", []) if isinstance(bare(x), dict))
                for k, s in enumerate(t.get("symbols", [])):
                    names[first + k] = s
        a, n = info.get("$413", 0), info.get("$414", 0)  # Where each piece is
        last = size
        for k in range(at + a, at + a + n, 24):
            who, kind, off, length = struct.unpack_from("<IIQQ", data, k)
            found.append((who, kind, at + size + off, length))
            last = max(last, size + off + length)
        at += last
    ion = Ion(b"", names)
    for who, kind, off, length in found:
        b = data[off:off + length]
        if b[:4] != b"ENTY":
            continue
        head = struct.unpack_from("<I", b, 6)[0]
        body = b[head:]
        kind = ion.name(kind)
        value = bytes(body) if kind in ("$417", "$418") else bare(Ion(body, names).all()[0])
        out.setdefault(kind, {})[ion.name(who)] = value
    return out


# ---------------------------------------------------------------- Into an ebook

UNITS = {"$308": ("em", 1), "$310": ("em", 1.2), "$314": ("%", 1), "$318": ("pt", 1), "$319": ("px", 1), "$505": ("rem", 1)}
ALIGN = {"$59": "left", "$58": "left", "$61": "right", "$320": "center", "$321": "justify"}
LENGTHS = {"$36": "text-indent", "$47": "margin-top", "$49": "margin-bottom", "$48": "margin-left", "$50": "margin-right",
           "$52": "padding-top", "$53": "padding-left", "$54": "padding-bottom", "$55": "padding-right"}
WEIGHT = {"$361": "bold", "$362": "bold", "$363": "bold", "$360": "bold", "$350": "normal"}
BULLETS = {"$343": "decimal", "$344": "lower-roman", "$345": "upper-roman", "$346": "lower-alpha", "$347": "upper-alpha", "$340": "disc", "$341": "square", "$342": "circle"}
INLINE = {"$11", "$12", "$13", "$16", "$23", "$27", "$44", "$583", "$41"}


def length(v):
    v = bare(v)
    if not isinstance(v, dict) or "$307" not in v:
        return None
    unit = UNITS.get(v.get("$306"))
    return f"{round(float(v['$307']) * unit[1], 3):g}{unit[0]}" if unit else None


def look(style, inline=False):
    """A style as a web page would say it. Sizes, places and slants are kept. Colours and fonts are left to the reader."""
    out = {}
    for k, v in style.items():
        v = bare(v)
        if inline and k not in INLINE:
            continue
        if k in LENGTHS and length(v):
            out[LENGTHS[k]] = length(v)
        elif k == "$16" and length(v) and length(v) != "1rem":
            out["font-size"] = length(v)
        elif k == "$34" and v in ALIGN:
            out["text-align"] = ALIGN[v]
        elif k == "$13" and v in WEIGHT:
            out["font-weight"] = WEIGHT[v]
        elif k == "$12":
            out["font-style"] = "italic" if v in ("$382", "$381") else "normal"
        elif k == "$23" and v not in ("$349", None):
            out["text-decoration"] = "underline"
        elif k == "$27" and v not in ("$349", None):
            out["text-decoration"] = "line-through"
        elif k == "$44" and v in ("$370", "$371"):
            out["vertical-align"] = "super" if v == "$370" else "sub"
            out["line-height"] = "0"
        elif k == "$583" and v == "$369":
            out["font-variant"] = "small-caps"
        elif k == "$41" and v in ("$372", "$373", "$374"):
            out["text-transform"] = {"$372": "uppercase", "$373": "lowercase", "$374": "capitalize"}[v]
        elif k == "$56" and length(v) and not inline:
            out["width"] = length(v)
    return "; ".join(f"{a}: {b}" for a, b in out.items())


class Reader:
    def __init__(self, p):
        self.p = p
        self.styles = p.get("$157", {})
        self.classes, self.css = {}, []
        self.pictures, self.names, self.missing = {}, {}, 0
        self.home, self.now, self.read = {}, None, set()
        self.notes = set()
        self.raw = {}
        for m in p.get("$419", {}).values():
            for d in bare(m).get("$253", []):
                d = bare(d)
                self.raw[d.get("$155")] = [x for x in d.get("$254", []) if x in p.get("$417", {})]
        self.anchors = {a.get("$180", n): a for n, a in ((n, bare(a)) for n, a in p.get("$266", {}).items())}

    def klass(self, name, inline=False):
        key = (name, inline)
        if key not in self.classes:
            css = look(bare(self.styles.get(name, {})), inline)
            self.classes[key] = f"s{len(self.classes) + 1}" if css else ""
            if css:
                self.css.append(f".{self.classes[key]} {{ {css} }}")
        return self.classes[key]

    def picture(self, name):
        if name not in self.names:
            r = bare(self.p.get("$164", {}).get(name, {}))
            raw = self.p.get("$417", {})
            data = next((raw[x] for x in self.raw.get(name, [])), None) or raw.get(r.get("$165")) or raw.get(name)
            ext = None
            if data:
                ext = "jpg" if data[:2] == b"\xff\xd8" else "png" if data[:4] == b"\x89PNG" else "gif" if data[:4] == b"GIF8" else None
                if data[:3] == b"II\xbc":  # JPEG XR, which nothing but Kindles and old Windows programs can show
                    import io
                    import imagecodecs
                    from PIL import Image
                    try:
                        made = io.BytesIO()
                        Image.fromarray(imagecodecs.jpegxr_decode(data)).save(made, "PNG")
                        data, ext = made.getvalue(), "png"
                    except Exception:
                        ext = None
                if data[:4] == b"%PDF":
                    import pymupdf
                    data, ext = pymupdf.open(stream=data, filetype="pdf")[0].get_pixmap(dpi=300).tobytes("png"), "png"
            if ext:
                self.names[name] = f"image{len(self.pictures) + 1}.{ext}"
                self.pictures[self.names[name]] = data
            else:
                self.names[name] = None
                self.missing += 1
        return self.names[name]

    def link(self, name):
        a = self.anchors.get(name)
        if not a:
            return None
        if a.get("$186"):
            return a["$186"] if a["$186"].startswith(("http:", "https:", "mailto:")) else None
        at = bare(a.get("$183", {})).get("$155")
        return f"@@{at}@@" if at is not None else None

    def words(self, n):
        """The text of a paragraph, cut wherever a style or link begins or ends."""
        import html
        c = bare(n.get("$145"))
        if isinstance(c, str):
            text = c
        else:
            pool = bare(self.p.get("$145", {}).get(c.get("name"), {})).get("$146", [])
            i = c.get("$403", 0)
            text = pool[i] if i < len(pool) else ""
            self.read.add((c.get("name"), i))
        events = [bare(e) for e in n.get("$142", [])]
        cuts = sorted({0, len(text), *(max(0, min(len(text), x)) for e in events for x in (e.get("$143", 0), e.get("$143", 0) + e.get("$144", 0)))})
        out, open_link = [], None
        for a, z in zip(cuts, cuts[1:]):
            here = [e for e in events if e.get("$143", 0) <= a and a < e.get("$143", 0) + e.get("$144", 0)]
            # The longest first, so that whatever is inside has the last word.
            here.sort(key=lambda e: -e.get("$144", 0))
            t = html.escape("".join(c for c in text[a:z] if c >= " " or c in "\n\t"), quote=False).replace("\u2028", "<br/>").replace("\n", "<br/>")
            for e in reversed(here):
                k = self.klass(e["$157"], True) if "$157" in e else ""
                if k:
                    t = f'<span class="{k}">{t}</span>'
            e = next((e for e in here if "$179" in e and self.link(e["$179"])), None)
            if e is not open_link:
                if open_link is not None:
                    out.append("</a>")
                if e is not None:
                    note = ' epub:type="noteref"' if e.get("$616") == "$617" else ""
                    out.append(f'<a{note} href="{html.escape(self.link(e["$179"]))}">')
                open_link = e
            out.append(t)
        if open_link is not None:
            out.append("</a>")
        return "".join(out)

    def node(self, n, inside=None):
        import html
        n = bare(n)
        if isinstance(n, str) and not isinstance(n, Sym):
            return html.escape(n, quote=False)
        if not isinstance(n, dict):
            return ""
        kind, who = n.get("$159"), n.get("$155")
        ident = ""
        if who is not None and who not in self.home:
            self.home[who] = self.now
            ident = f' id="p{who}"'
        k = self.klass(n["$157"]) if "$157" in n else ""
        extra = ident + (f' class="{k}"' if k else "")
        if kind == "$271":
            name = self.picture(n.get("$175"))
            if not name:
                return ""
            img = f'<img src="images/{name}" alt="{html.escape(n.get("$584") or "")}"/>'
            return img if inside == "text" else f"<div{extra}>{img}</div>"
        if kind == "$596":
            return f"<hr{extra}/>"
        body = self.words(n) if "$145" in n else ""
        kids = n.get("$146", [])
        mixed = any(isinstance(bare(c), str) for c in kids)
        body += "".join(self.node(c, "text" if mixed else kind) for c in kids)
        if "$176" in n:
            body += self.story(n["$176"])
        level = n.get("$790")
        tag = {"$276": "ul", "$277": "li", "$278": "table", "$454": "tbody", "$151": "thead", "$455": "tfoot"}.get(kind)
        if kind == "$276" and BULLETS.get(n.get("$100"), "disc") not in ("disc", "square", "circle"):
            tag = "ol"
        if kind == "$276" and n.get("$100") in BULLETS:
            extra += f' style="list-style-type: {BULLETS[n["$100"]]}"'
        if kind == "$279":
            cells = []
            for c in kids:
                c = bare(c)
                span = "".join(f' {a}="{c[b]}"' for a, b in (("colspan", "$148"), ("rowspan", "$149")) if isinstance(c.get(b), int) and c[b] > 1)
                cells.append(f"<td{span}>{self.node(c)}</td>")
            return f"<tr{ident}>{''.join(cells)}</tr>"
        if not tag:
            tag = f"h{min(6, max(1, level))}" if isinstance(level, int) and "$145" in n else "p" if "$145" in n and not kids else "div"
        if "$615" in n and n["$615"] in ("$281", "$618", "$619"):
            extra += ' epub:type="footnote"'
        if not body and tag != "p":
            return f"<a{ident}></a>" if ident and kind != "$278" else ""
        return f"<{tag}{extra}>{body}</{tag}>"

    def story(self, name):
        if name in self.read:
            return ""
        self.read.add(name)
        return "\n".join(self.node(c) for c in bare(self.p.get("$259", {}).get(name, {})).get("$146", []))


class Place:
    def __init__(self, who):
        self.id = f"p{who}"


CSS = """
img { max-width: 100%; max-height: 95vh; }
table { border-collapse: collapse; } td { vertical-align: top; }
h1, h2, h3, h4, h5, h6 { page-break-after: avoid; break-after: avoid; }
.cover { margin: 0; text-align: center; } .cover img { height: 95vh; }
"""


def load(path, Known):
    import zipfile
    if zipfile.is_zipfile(path):
        whole = {}
        with zipfile.ZipFile(path) as z:
            for n in z.namelist():
                data = z.read(n)
                if data[:4] == b"CONT" or data[:8] == b"\xeaDRMION\xee":
                    for kind, some in pieces(data, Known).items():
                        whole.setdefault(kind, {}).update(some)
        return whole
    with open(path, "rb") as f:
        return pieces(f.read(), Known)


def convert(a, say, Known):
    import re
    import book
    p = load(a["in"], Known)
    r = Reader(p)
    about = {}
    for m in p.get("$490", {}).values():
        for group in bare(m).get("$491", []):
            group = bare(group)
            if group.get("$495") == "kindle_title_metadata":
                for x in map(bare, group.get("$258", [])):
                    about.setdefault(x.get("$492"), []).append(x.get("$307"))
    first = next(iter(p.get("$538", {}).values()), None) or next(iter(p.get("$258", {}).values()), {})
    order = [s for o in bare(first).get("$169", []) for s in bare(o).get("$170", [])] or list(p.get("$260", {}))
    parts, cover = [], None
    for k, name in enumerate(order):
        section = bare(p.get("$260", {}).get(name))
        if not section:
            continue
        r.now = f"part{len(parts) + 1:03}.xhtml"
        body = "\n".join(r.node(t) for t in section.get("$141", []))
        if k == 0 and cover is None and len(re.findall("<img", body)) == 1 and not re.sub(r"<[^>]+>|\s", "", body):
            # The first page is only a picture, so it's the cover.
            file = re.search(r'images/([^"]+)', body).group(1)
            cover = r.pictures[file]
            if not file.endswith("jpg"):
                import pymupdf
                cover = pymupdf.Pixmap(pymupdf.csRGB, pymupdf.Pixmap(cover)).tobytes("jpg") if file.endswith("png") else None
            if cover:
                for who, at in r.home.items():
                    if at == r.now:
                        r.home[who] = "cover.xhtml"
                r.pictures.pop(file)
                continue
        if body.strip():
            parts.append((r.now, body))
        say(progress=0.9 * (k + 1) / len(order))
    if not parts:
        raise Known("There are no words in this book")

    def where(m):
        at = int(m.group(1))
        file = r.home.get(at)
        return "cover.xhtml" if file == "cover.xhtml" else f"{file}#p{at}" if file else "#"
    parts = [(n, re.sub(r"@@(\d+)@@", where, b)) for n, b in parts]

    nav, places = [], []

    def contents(entries, level):
        for e in map(bare, entries):
            label = bare(e.get("$241", {})).get("$244", "")
            at = bare(e.get("$246", {})).get("$155")
            if label and at in r.home and r.home[at] != "cover.xhtml":
                nav.append((level, label.strip(), len(places)))
                places.append(Place(at))
            contents(e.get("$247", []), level + 1)
    for c in p.get("$391", {}).values():
        if c.get("$235") == "$212":
            contents(c.get("$247", []), 1)
    home = {f"p{k}": v for k, v in r.home.items()}

    title = (about.get("title") or [None])[0] or a.get("title") or "Untitled"
    author = " & ".join(x for x in about.get("author", []) if x)
    lang = (about.get("language") or ["en"])[0] or "en"
    pool = {(n, i): s for n, v in p.get("$145", {}).items() for i, s in enumerate(bare(v).get("$146", [])) if isinstance(s, str)}
    count = lambda s: len(re.findall(r"\w+", s))
    book.write(a["out"], title.strip(), author, lang, cover, parts, nav, places, home, r.pictures, "\n".join(r.css) + CSS)
    say(progress=1.0, words=sum(count(s) for k, s in pool.items() if k in r.read), missing=sum(count(s) for k, s in pool.items() if k not in r.read), chapters=len(nav), pictures=r.missing)

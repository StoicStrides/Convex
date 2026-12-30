"""The conversions that need more than a ready-made program: PDFs, tables, fonts, 3D models, maps, comics.

Started by Convex as `helper.py <what>`, with the details as JSON on standard input, so that passwords are never
written down. Says how it's going on standard output, one JSON object to a line. Never uses the network.
"""
import base64
import csv
import io
import json
import os
import re
import sys
import zipfile
from pathlib import Path


class Known(Exception):
    """Something the person can understand and maybe do something about."""


def say(**what):
    sys.stdout.write(json.dumps(what, ensure_ascii=True) + "\n")
    sys.stdout.flush()


def note(text):
    say(note=text)


def natural(name):
    return [int(p) if p.isdigit() else p.lower() for p in re.split(r"(\d+)", str(name))]


# ---------------------------------------------------------------- PDFs

def open_pdf(path, password=None):
    import pymupdf
    pymupdf.TOOLS.mupdf_display_errors(False)
    try:
        doc = pymupdf.open(path)
    except Exception:
        raise Known("This PDF is damaged and can't be opened")
    if doc.needs_pass and not doc.authenticate(password or ""):
        raise Known("wrong-password" if password else "needs-password")
    return doc


def pdf_info(a):
    doc = open_pdf(a["in"], a.get("password"))
    text = sum(len(doc[i].get_text().strip()) for i in range(min(5, len(doc))))
    say(pages=len(doc), text=text > 20)


def pdf_unlock(a):
    import pymupdf
    doc = open_pdf(a["in"], a.get("password"))
    doc.save(a["out"], encryption=pymupdf.PDF_ENCRYPT_NONE)


def pdf_pages(a):
    """Every page as a picture. Scans come out at the size they were scanned at."""
    doc = open_pdf(a["in"], a.get("password"))
    out = Path(a["out"])
    out.mkdir(parents=True, exist_ok=True)
    digits = len(str(len(doc)))
    for i, page in enumerate(doc):
        dpi = a.get("dpi", 300)
        w = max(1.0, page.rect.width)
        for image in page.get_images(full=True):
            for spot in page.get_image_rects(image[0]):
                if spot.width > w * 0.8:
                    dpi = max(dpi, min(600, round(image[2] / spot.width * 72)))
        # A poster at 300 dots an inch wouldn't fit in memory.
        longest = max(page.rect.width, page.rect.height) / 72 * dpi
        if longest > 12000:
            dpi = int(dpi * 12000 / longest)
        page.get_pixmap(dpi=dpi, alpha=False).save(out / f"{i + 1:0{digits}}.png")
        say(progress=(i + 1) / len(doc))


def pdf_svg(a):
    doc = open_pdf(a["in"], a.get("password"))
    out = Path(a["out"])
    out.mkdir(parents=True, exist_ok=True)
    digits = len(str(len(doc)))
    for i, page in enumerate(doc):
        (out / f"{i + 1:0{digits}}.svg").write_text(page.get_svg_image(), encoding="utf-8")
        say(progress=(i + 1) / len(doc))


def pdf_text(a):
    doc = open_pdf(a["in"], a.get("password"))
    pages = []
    for i, page in enumerate(doc):
        pages.append(page.get_text(sort=True).rstrip())
        say(progress=(i + 1) / len(doc))
    if not "".join(pages).strip():
        raise Known("This PDF is made of pictures of pages, so there's no text in it to take out")
    Path(a["out"]).write_text("\n\n".join(pages).strip() + "\n", encoding="utf-8")


def pdf_docx(a):
    import logging
    logging.disable(logging.CRITICAL)
    from pdf2docx import Converter
    doc = open_pdf(a["in"], a.get("password"))
    pages = len(doc)
    source = a["in"]
    if doc.is_encrypted or a.get("password"):
        source = a["out"] + ".open.pdf"
        doc.save(source, encryption=1)
    doc.close()
    with quiet():
        c = Converter(source)
        try:
            c.convert(a["out"], start=0, end=pages)
        finally:
            c.close()


def pdf_tables(a):
    """Each table that's found becomes a sheet."""
    from openpyxl import Workbook
    doc = open_pdf(a["in"], a.get("password"))
    book = Workbook()
    book.remove(book.active)
    for i, page in enumerate(doc):
        with quiet():
            tables = page.find_tables().tables
        for t in tables:
            rows = t.extract()
            sheet = book.create_sheet(f"Page {i + 1}" if len(tables) == 1 else f"Page {i + 1} table {len(book.sheetnames) + 1}"[:31])
            for r, row in enumerate(rows, 1):
                for c, value in enumerate(row, 1):
                    put(sheet.cell(r, c), value or "")
        say(progress=(i + 1) / len(doc))
    if not book.sheetnames:
        raise Known("No tables were found in this PDF")
    book.save(a["out"])


def pictures_pdf(a):
    """Pictures into one PDF. JPEGs go in exactly as they are."""
    import pymupdf
    doc = pymupdf.open()
    for i, f in enumerate(a["in"]):
        picture = pymupdf.open(f)
        size = picture[0].rect
        # Page size only matters when printing. Kept sensible for photos, which are often marked 72 dpi.
        scale = min(1.0, 842 / max(size.width, size.height)) if a.get("fit", True) else 1.0
        page = doc.new_page(width=size.width * scale, height=size.height * scale)
        page.insert_image(page.rect, filename=f)
        say(progress=(i + 1) / len(a["in"]))
    doc.save(a["out"], garbage=3)


def heic(a):
    """A picture into HEIC, with its colour profile. More than 8 bits becomes 10."""
    import warnings
    warnings.simplefilter("ignore")
    import cv2
    import numpy
    import pillow_heif
    from PIL import Image
    Image.MAX_IMAGE_PIXELS = None
    with Image.open(a["in"]) as picture:
        info = dict(picture.info)
    pixels = cv2.imdecode(numpy.fromfile(a["in"], dtype=numpy.uint8), cv2.IMREAD_UNCHANGED | cv2.IMREAD_IGNORE_ORIENTATION)
    if pixels.ndim == 2:
        pixels = cv2.cvtColor(pixels, cv2.COLOR_GRAY2BGR)
    alpha = pixels.shape[2] == 4
    if pixels.dtype == numpy.uint16:
        mode = "BGRA;16" if alpha else "BGR;16"
    else:
        pixels = cv2.cvtColor(pixels, cv2.COLOR_BGRA2RGBA if alpha else cv2.COLOR_BGR2RGB)
        mode = "RGBA" if alpha else "RGB"
    pixels = numpy.ascontiguousarray(pixels)
    made = pillow_heif.from_bytes(mode, (pixels.shape[1], pixels.shape[0]), pixels.tobytes())
    if info.get("icc_profile"):
        made[0].info["icc_profile"] = info["icc_profile"]
        made[0].info["icc_profile_type"] = "prof"
    made.save(a["out"], quality=a["quality"])


def to_pdf(a):
    """XPS and Illustrator files, which are close relatives of PDF."""
    import pymupdf
    doc = open_pdf(a["in"], a.get("password"))
    if doc.is_pdf:
        doc.save(a["out"], garbage=3)
    else:
        Path(a["out"]).write_bytes(doc.convert_to_pdf())


class quiet:
    """Some libraries print whatever they like."""

    def __enter__(self):
        self.was = sys.stdout
        sys.stdout = io.StringIO()

    def __exit__(self, *_):
        sys.stdout = self.was


# ---------------------------------------------------------------- Office files

def office_unlock(a):
    import msoffcrypto
    with open(a["in"], "rb") as f:
        try:
            office = msoffcrypto.OfficeFile(f)
            if not office.is_encrypted():
                raise Known("not-locked")
            if not a.get("password"):
                raise Known("needs-password")
            office.load_key(password=a["password"])
            with open(a["out"], "wb") as out:
                office.decrypt(out)
        except Known:
            raise
        except Exception as e:
            if type(e).__name__ in ("InvalidKeyError", "DecryptionError"):
                raise Known("wrong-password")
            raise


def put(cell, value):
    """Puts in what's written, without guessing: 007 stays 007, and a long card number keeps its last digits."""
    if not isinstance(value, str):
        cell.value = value
        return
    value = re.sub(r"[\x00-\x08\x0b\x0c\x0e-\x1f]", "", value)
    if re.fullmatch(r"-?(0|[1-9]\d{0,14})(\.\d{1,14})?", value) and len(value.replace("-", "").replace(".", "")) <= 15:
        number = float(value) if "." in value else int(value)
        cell.value = number
        if "." in value:
            cell.number_format = "0." + "0" * len(value.split(".")[1])
        return
    cell.value = value
    cell.data_type = "s"  # So that text beginning with = isn't run as a formula.
    if value[:1].isdigit():
        cell.number_format = "@"


def read_text(path):
    raw = Path(path).read_bytes()
    for bom, enc in ((b"\xef\xbb\xbf", "utf-8-sig"), (b"\xff\xfe", "utf-16"), (b"\xfe\xff", "utf-16")):
        if raw.startswith(bom):
            return raw.decode(enc)
    try:
        return raw.decode("utf-8")
    except UnicodeDecodeError:
        return raw.decode("cp1252", errors="replace")


def read_rows(path, kind):
    csv.field_size_limit(2 ** 31 - 1)
    text = read_text(path)
    if kind == "tsv":
        return [r for r in csv.reader(io.StringIO(text, newline=""), delimiter="\t")]
    first = text[:65536]
    # The separator is whichever one splits the first lines most evenly. Semicolons are common in Europe.
    best, score = ",", 0
    for d in ",;\t|":
        rows = [len(r) for r in list(csv.reader(io.StringIO(first, newline=""), delimiter=d))[:20] if r]
        if rows and min(rows) > 1 and rows.count(rows[0]) / len(rows) * min(rows) > score:
            best, score = d, rows.count(rows[0]) / len(rows) * min(rows)
    return [r for r in csv.reader(io.StringIO(text, newline=""), delimiter=best)]


def write_rows(path, rows, kind):
    # The mark at the start is how Excel knows that accents and symbols are in there.
    with open(path, "w", newline="", encoding="utf-8-sig" if kind == "csv" else "utf-8") as f:
        csv.writer(f, delimiter="\t" if kind == "tsv" else ",").writerows(rows)


# ---------------------------------------------------------------- Data

def plain(value):
    """Dates and such, as text, for the formats that only know about text and numbers."""
    import datetime
    import decimal
    if isinstance(value, dict):
        return {str(k): plain(v) for k, v in value.items()}
    if isinstance(value, (list, tuple, set)):
        return [plain(v) for v in value]
    if isinstance(value, (datetime.date, datetime.datetime, datetime.time)):
        return value.isoformat()
    if isinstance(value, bytes):
        return base64.b64encode(value).decode()
    if isinstance(value, decimal.Decimal):
        return float(value)
    return value


def table_from(value):
    """Rows and columns out of a list of things. Whatever is nested gets a name like address.town."""
    if isinstance(value, dict):
        lists = [v for v in value.values() if isinstance(v, list) and v and isinstance(v[0], dict)]
        value = lists[0] if len(lists) == 1 and len(value) == 1 else [value]
    if not isinstance(value, list):
        value = [value]

    def flat(v, at=""):
        if isinstance(v, dict) and v:
            out = {}
            for k, x in v.items():
                out.update(flat(x, f"{at}.{k}" if at else str(k)))
            return out
        if isinstance(v, list):
            if all(not isinstance(x, (dict, list)) for x in v):
                return {at or "value": ", ".join(cell_text(x) for x in v)}
            return {at or "value": json.dumps(v, ensure_ascii=False)}
        return {at or "value": v}

    if value and all(isinstance(r, list) for r in value):
        return [[cell_text(c) for c in r] for r in value]
    rows = [flat(r) for r in value]
    names = list(dict.fromkeys(k for r in rows for k in r))
    return [names] + [[r.get(n, "") for n in names] for r in rows]


def cell_text(x):
    return "" if x is None else "true" if x is True else "false" if x is False else str(x)


def things_from(rows):
    if not rows:
        return []
    names, seen = [], {}
    for i, n in enumerate(rows[0]):
        n = str(n).strip() or f"column {i + 1}"
        seen[n] = seen.get(n, 0) + 1
        names.append(n if seen[n] == 1 else f"{n} {seen[n]}")
    out = []
    for r in rows[1:]:
        if not any(str(c) if c is not None else "" for c in r):
            continue
        out.append({n: (r[i] if i < len(r) else "") for i, n in enumerate(names)})
    return out


def xml_to(node):
    kids = [k for k in node if isinstance(k.tag, str)]
    text = (node.text or "").strip()
    if not kids and not node.attrib:
        return text or None
    out = {"@" + local(k): v for k, v in node.attrib.items()}
    for k in kids:
        name, v = local(k.tag), xml_to(k)
        if name in out:
            if not isinstance(out[name], list):
                out[name] = [out[name]]
            out[name].append(v)
        else:
            out[name] = v
    if text:
        out["#text"] = text
    return out


def local(tag):
    return tag.rsplit("}", 1)[-1]


def to_xml(value, name="root"):
    from lxml import etree
    name = re.sub(r"[^\w.\-]", "_", str(name)) or "item"
    if not re.match(r"[A-Za-z_]", name):
        name = "_" + name
    node = etree.Element(name)
    if isinstance(value, dict):
        for k, v in value.items():
            k = str(k)
            if k.startswith("@") and not isinstance(v, (dict, list)):
                node.set(re.sub(r"[^\w.\-]", "_", k[1:]), clean(cell_text(v)))
            elif k == "#text":
                node.text = clean(cell_text(v))
            elif isinstance(v, list):
                for x in v:
                    node.append(to_xml(x, k))
            else:
                node.append(to_xml(v, k))
    elif isinstance(value, list):
        for x in value:
            node.append(to_xml(x, "item"))
    elif value is not None:
        node.text = clean(cell_text(value))
    return node


def clean(text):
    return re.sub(r"[\x00-\x08\x0b\x0c\x0e-\x1f]", "", text)


def data_read(path, kind):
    if kind in ("csv", "tsv"):
        return things_from(read_rows(path, kind))
    if kind == "xlsx":
        from openpyxl import load_workbook
        book = load_workbook(path, data_only=True, read_only=True)
        sheets = {s.title: things_from([list(r) for r in s.iter_rows(values_only=True)]) for s in book.worksheets}
        sheets = {k: v for k, v in sheets.items() if v} or sheets
        return next(iter(sheets.values())) if len(sheets) == 1 else sheets
    text = read_text(path)
    try:
        if kind == "json":
            return json.loads(text)
        if kind == "jsonl":
            return [json.loads(line) for line in text.splitlines() if line.strip()]
        if kind == "yaml":
            import yaml
            all_of_it = list(yaml.safe_load_all(text))
            return all_of_it[0] if len(all_of_it) == 1 else all_of_it
        if kind == "toml":
            import tomllib
            return tomllib.loads(text)
        if kind == "ini":
            import configparser
            c = configparser.RawConfigParser(strict=False, allow_no_value=True)
            c.optionxform = str
            c.read_string(text)
            return {**({"DEFAULT": dict(c.defaults())} if c.defaults() else {}), **{s: dict(c._sections[s]) for s in c.sections()}}
        if kind == "plist":
            import plistlib
            return plistlib.loads(Path(path).read_bytes())
        if kind == "xml":
            from lxml import etree
            root = etree.fromstring(Path(path).read_bytes(), etree.XMLParser(resolve_entities=False, no_network=True))
            return {local(root.tag): xml_to(root)}
        if kind == "vcf":
            return cards(text, "VCARD")
        if kind == "ics":
            return cards(text, "VEVENT")
    except Known:
        raise
    except Exception as e:
        raise Known(f"This isn't valid {kind.upper()}: {str(e).splitlines()[0][:140]}")
    raise Known(f"Can't read {kind}")


def cards(text, what):
    """Contacts and calendar events."""
    text = re.sub(r"\r?\n[ \t]", "", text)
    out, now, inside = [], None, []
    for line in text.splitlines():
        if ":" not in line:
            continue
        name, value = line.split(":", 1)
        parts = name.split(";")
        key = parts[0].split(".")[-1].upper()
        if key == "BEGIN":
            inside.append(value.strip().upper())
            if inside[-1] == what:
                now = {}
        elif key == "END":
            if inside and inside.pop() == what and now is not None:
                out.append(now)
                now = None
        elif now is not None and inside and inside[-1] == what:
            if "QUOTED-PRINTABLE" in name.upper():
                import quopri
                value = quopri.decodestring(value.encode()).decode("utf-8", "replace")
            if key == "PHOTO":
                continue
            value = re.sub(r"\\([,;\\])", r"\1", value.replace("\\n", "\n").replace("\\N", "\n")).strip(";")
            kinds = [p.split("=")[-1].lower() for p in parts[1:] if p.upper().startswith("TYPE=") or "=" not in p]
            label = key.capitalize() + (f" ({', '.join(kinds)})" if kinds else "")
            n, base = 2, label
            while label in now:
                label, n = f"{base} {n}", n + 1
            now[label] = value
    if not out:
        raise Known("There's nothing in this file")
    return out


def data_write(value, path, kind):
    if kind == "json":
        Path(path).write_text(json.dumps(plain(value), ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    elif kind == "jsonl":
        rows = value if isinstance(value, list) else [value]
        Path(path).write_text("".join(json.dumps(plain(r), ensure_ascii=False) + "\n" for r in rows), encoding="utf-8")
    elif kind == "yaml":
        import yaml
        Path(path).write_text(yaml.safe_dump(plain(value), allow_unicode=True, sort_keys=False, width=120), encoding="utf-8")
    elif kind == "toml":
        import tomli_w

        def without_nothing(v):
            if isinstance(v, dict):
                return {str(k): without_nothing(x) for k, x in v.items() if x is not None}
            return [without_nothing(x) for x in v if x is not None] if isinstance(v, list) else v
        Path(path).write_text(tomli_w.dumps(without_nothing(value if isinstance(value, dict) else {"item": value})), encoding="utf-8")
    elif kind == "xml":
        from lxml import etree
        root = to_xml(next(iter(value.values())), next(iter(value))) if isinstance(value, dict) and len(value) == 1 and not isinstance(
            next(iter(value.values())), list) else to_xml(value)
        Path(path).write_bytes(etree.tostring(root, encoding="utf-8", xml_declaration=True, pretty_print=True))
    elif kind == "plist":
        import plistlib

        def fits(v):
            if isinstance(v, dict):
                return {str(k): fits(x) for k, x in v.items() if x is not None}
            return [fits(x) for x in v if x is not None] if isinstance(v, list) else v
        Path(path).write_bytes(plistlib.dumps(fits(value), sort_keys=False))
    elif kind in ("csv", "tsv"):
        write_rows(path, [[cell_text(plain(c)) for c in r] for r in table_from(value)], kind)
    elif kind == "xlsx":
        from openpyxl import Workbook
        from openpyxl.styles import Font
        book = Workbook()
        book.remove(book.active)
        many = isinstance(value, dict) and value and all(isinstance(v, list) and v and isinstance(v[0], dict) for v in value.values())
        for name, part in (value.items() if many else [("Sheet1", value)]):
            sheet = book.create_sheet(re.sub(r"[\[\]:*?/\\]", " ", str(name))[:31] or "Sheet")
            for r, row in enumerate(table_from(part), 1):
                for c, v in enumerate(row, 1):
                    put(sheet.cell(r, c), plain(v))
                    if r == 1:
                        sheet.cell(r, c).font = Font(bold=True)
            sheet.freeze_panes = "A2"
        book.save(path)
    else:
        raise Known(f"Can't write {kind}")


def data(a):
    if a["from"] in ("csv", "tsv") and a["to"] in ("csv", "tsv"):
        return write_rows(a["out"], read_rows(a["in"], a["from"]), a["to"])
    if a["from"] in ("csv", "tsv") and a["to"] == "xlsx":
        # Straight across, so that rows of different lengths and repeated headings all survive.
        from openpyxl import Workbook
        book = Workbook()
        for r, row in enumerate(read_rows(a["in"], a["from"]), 1):
            if r > 1048576 or len(row) > 16384:
                raise Known("This table is bigger than Excel files can be")
            for c, v in enumerate(row, 1):
                if v != "":
                    put(book.active.cell(r, c), v)
        return book.save(a["out"])
    data_write(data_read(a["in"], a["from"]), a["out"], a["to"])


# ---------------------------------------------------------------- Maps

def maps(a):
    from lxml import etree
    safe = etree.XMLParser(resolve_entities=False, no_network=True)
    things = []  # (kind, name, notes, [[lon, lat, height, time]...]), rings as a list of lists for areas
    kind = a["from"]

    def spot(text):
        return [float(x) for x in text.strip().split(",")[:3]] + [None]

    if kind == "gpx":
        root = etree.parse(a["in"], safe).getroot()

        def child(n, name):
            return next((k.text.strip() for k in n if isinstance(k.tag, str) and local(k.tag) == name and k.text), None)

        def point(n):
            h = child(n, "ele")
            return [float(n.get("lon")), float(n.get("lat")), float(h) if h else None, child(n, "time")]
        for n in root:
            if not isinstance(n.tag, str):
                continue
            t = local(n.tag)
            if t == "wpt":
                things.append(("Point", child(n, "name"), child(n, "desc"), [point(n)]))
            elif t == "rte":
                things.append(("LineString", child(n, "name"), child(n, "desc"), [point(p) for p in n if local(p.tag) == "rtept"]))
            elif t == "trk":
                for seg in n:
                    if local(seg.tag) == "trkseg":
                        things.append(("LineString", child(n, "name"), child(n, "desc"), [point(p) for p in seg if local(p.tag) == "trkpt"]))
    elif kind in ("kml", "kmz"):
        raw = Path(a["in"]).read_bytes()
        if kind == "kmz":
            with zipfile.ZipFile(a["in"]) as z:
                raw = z.read(next(n for n in z.namelist() if n.lower().endswith(".kml")))
        for mark in etree.fromstring(raw, safe).iter("{*}Placemark"):
            name = mark.findtext("{*}name")
            notes = mark.findtext("{*}description")
            for g in mark.iter("{*}Point", "{*}LineString", "{*}Polygon"):
                shape = local(g.tag)
                lists = [[spot(x) for x in c.text.split()] for c in g.iter("{*}coordinates") if c.text]
                if lists:
                    things.append((shape, name, notes, lists if shape == "Polygon" else lists[0]))
    else:
        got = json.loads(read_text(a["in"]))

        def add(g, props):
            if not g:
                return
            t, c = g["type"], g.get("coordinates")
            name, notes = props.get("name") or props.get("title"), props.get("description") or props.get("desc")
            times = props.get("coordTimes") or props.get("times") or []

            def four(p, i=0):
                return [p[0], p[1], p[2] if len(p) > 2 else None, times[i] if i < len(times) else None]
            if t == "GeometryCollection":
                for x in g["geometries"]:
                    add(x, props)
            elif t.startswith("Multi"):
                for x in c:
                    add({"type": t[5:], "coordinates": x}, props)
            elif t == "Point":
                things.append((t, name, notes, [four(c)]))
            elif t == "LineString":
                things.append((t, name, notes, [four(p, i) for i, p in enumerate(c)]))
            elif t == "Polygon":
                things.append((t, name, notes, [[four(p) for p in ring] for ring in c]))
        for f in got.get("features", [got]):
            add(f.get("geometry", f), f.get("properties") or {})
    if not things:
        raise Known("There are no places or tracks in this file")

    def pos(p):
        return p[:3] if p[2] is not None else p[:2]

    if a["to"] == "geojson":
        features = []
        for shape, name, notes, pts in things:
            props = {k: v for k, v in (("name", name), ("description", notes)) if v}
            if shape == "LineString" and any(p[3] for p in pts):
                props["coordTimes"] = [p[3] for p in pts]
            elif shape == "Point" and pts[0][3]:
                props["time"] = pts[0][3]
            c = pos(pts[0]) if shape == "Point" else [pos(p) for p in pts] if shape == "LineString" else [[pos(p) for p in ring] for ring in pts]
            features.append({"type": "Feature", "properties": props, "geometry": {"type": shape, "coordinates": c}})
        Path(a["out"]).write_text(json.dumps({"type": "FeatureCollection", "features": features}, ensure_ascii=False), encoding="utf-8")
    elif a["to"] == "gpx":
        root = etree.Element("gpx", version="1.1", creator="Convex", nsmap={None: "http://www.topografix.com/GPX/1/1"})

        def tell(n, name, value):
            if value is not None:
                etree.SubElement(n, name).text = clean(str(value))

        def place(parent, tag, p):
            n = etree.SubElement(parent, tag, lat=repr(p[1]), lon=repr(p[0]))
            tell(n, "ele", p[2])
            tell(n, "time", p[3])
            return n
        for shape, name, notes, pts in sorted(things, key=lambda t: t[0] != "Point"):
            if shape == "Point":
                n = place(root, "wpt", pts[0])
                tell(n, "name", name)
                tell(n, "desc", notes)
            else:
                n = etree.SubElement(root, "trk")
                tell(n, "name", name)
                tell(n, "desc", notes)
                for ring in pts if shape == "Polygon" else [pts]:
                    seg = etree.SubElement(n, "trkseg")
                    for p in ring:
                        place(seg, "trkpt", p)
        Path(a["out"]).write_bytes(etree.tostring(root, encoding="utf-8", xml_declaration=True, pretty_print=True))
    else:
        root = etree.Element("kml", nsmap={None: "http://www.opengis.net/kml/2.2"})
        doc = etree.SubElement(root, "Document")

        def write(pts):
            return " ".join(",".join(repr(x) for x in pos(p)) for p in pts)
        for shape, name, notes, pts in things:
            m = etree.SubElement(doc, "Placemark")
            if name:
                etree.SubElement(m, "name").text = clean(name)
            if notes:
                etree.SubElement(m, "description").text = clean(notes)
            g = etree.SubElement(m, shape)
            if shape == "Polygon":
                for i, ring in enumerate(pts):
                    edge = etree.SubElement(etree.SubElement(g, "innerBoundaryIs" if i else "outerBoundaryIs"), "LinearRing")
                    etree.SubElement(edge, "coordinates").text = write(ring)
            else:
                etree.SubElement(g, "coordinates").text = write(pts)
        text = etree.tostring(root, encoding="utf-8", xml_declaration=True, pretty_print=True)
        if a["to"] == "kmz":
            with zipfile.ZipFile(a["out"], "w", zipfile.ZIP_DEFLATED) as z:
                z.writestr("doc.kml", text)
        else:
            Path(a["out"]).write_bytes(text)


# ---------------------------------------------------------------- Fonts and 3D models

def font(a):
    import logging
    logging.disable(logging.CRITICAL)
    from fontTools.ttLib import TTFont
    f = TTFont(a["in"], fontNumber=0)
    curves = "CFF " in f or "CFF2" in f
    to = a["to"]
    if to == "ttf" and curves:
        from fontTools.pens.cu2quPen import Cu2QuPen
        from fontTools.pens.ttGlyphPen import TTGlyphPen
        from fontTools.ttLib import newTable
        glyphs, shapes = f.getGlyphSet(), {}
        for name in f.getGlyphOrder():
            pen = TTGlyphPen(None)
            glyphs[name].draw(Cu2QuPen(pen, f["head"].unitsPerEm / 1000, reverse_direction=True))
            shapes[name] = pen.glyph()
        f["loca"], f["glyf"] = newTable("loca"), newTable("glyf")
        f["glyf"].glyphOrder = f.getGlyphOrder()
        f["glyf"].glyphs = shapes
        for t in ("CFF ", "CFF2", "VORG"):
            if t in f:
                del f[t]
        m = f["maxp"]
        m.tableVersion = 0x00010000
        for k in ("maxZones", "maxTwilightPoints", "maxStorage", "maxFunctionDefs", "maxInstructionDefs", "maxStackElements",
                  "maxSizeOfInstructions", "maxComponentElements", "maxPoints", "maxContours", "maxCompositePoints", "maxCompositeContours", "maxComponentDepth"):
            setattr(m, k, 1 if k == "maxZones" else 0)
        f["post"].formatType = 2.0
        f["post"].extraNames, f["post"].mapping = [], {}
        f.sfntVersion = "\x00\x01\x00\x00"
    f.flavor = to if to in ("woff", "woff2") else None
    f.save(a["out"])


def mesh(a):
    import logging
    logging.disable(logging.CRITICAL)
    import trimesh
    to = a["to"]
    if a["from"] == "step":
        try:
            import cascadio  # noqa: F401
        except ImportError:
            raise Known("STEP files can only be opened by Convex on an Intel or AMD computer")
    try:
        scene = trimesh.load_scene(a["in"], file_type=a["from"])
    except Known:
        raise
    except Exception as e:
        raise Known(f"This model can't be read: {str(e).splitlines()[0][:120] if str(e) else type(e).__name__}")
    if not scene.geometry:
        raise Known("There are no shapes in this file")
    if to in ("stl", "ply", "off", "obj"):
        whole = scene.to_mesh()
        if not len(whole.faces):
            raise Known("There are no surfaces in this file")
        whole.export(a["out"], file_type=to)
    elif to == "dae":
        from trimesh.exchange.dae import export_collada
        Path(a["out"]).write_bytes(export_collada(scene.to_mesh()))
    elif to == "gltf":
        parts = trimesh.exchange.gltf.export_gltf(scene, embed_buffers=True)
        Path(a["out"]).write_bytes(parts["model.gltf"])
    else:
        got = scene.export(file_type=to)
        Path(a["out"]).write_bytes(got if isinstance(got, bytes) else got.encode())


def mesh_count(a):
    import trimesh
    m = trimesh.load_scene(a["in"], file_type=a["from"]).to_mesh()
    say(faces=len(m.faces), size=[round(float(x), 4) for x in m.extents])


# ---------------------------------------------------------------- Subtitles, comics, locks

def subs_text(a):
    lines = []
    for block in re.split(r"\r?\n\s*\r?\n", read_text(a["in"]).strip()):
        words = [x for x in block.splitlines() if "-->" not in x]
        if words and words[0].strip().isdigit():
            words = words[1:]
        text = re.sub(r"<[^>]+>|\{\\[^}]*\}", "", "\n".join(words)).strip()
        if text:
            lines.append(text)
    Path(a["out"]).write_text("\n".join(lines) + "\n", encoding="utf-8")


def locked(a):
    """Whether a shop has locked this file, which no converter can do anything about."""
    path = a["in"]
    ext = path.lower().rsplit(".", 1)[-1]
    lock = None
    if ext in ("epub", "kepub", "ibooks"):
        try:
            with zipfile.ZipFile(path) as z:
                names = z.namelist()
                if "META-INF/rights.xml" in names or "META-INF/sinf.xml" in names or "rights.xml" in names:
                    lock = "shop"
                if "META-INF/encryption.xml" in names:
                    # Fonts are often scrambled in books that are otherwise open, in one of these two ways.
                    ways = re.findall(rb'EncryptionMethod[^>]*Algorithm="([^"]+)"', z.read("META-INF/encryption.xml"))
                    if any(b"obfuscation" not in w and b"RC" not in w for w in ways):
                        lock = "shop"
        except (zipfile.BadZipFile, OSError):
            pass
    elif ext in ("mobi", "azw", "azw3", "prc", "azw4"):
        raw = Path(path).read_bytes()[:400000]
        if raw[:4] == b"TPZ0" or raw[:8] == b"\xeaDRMION\xee":
            lock = "shop"
        elif raw[60:68] == b"BOOKMOBI":
            start = int.from_bytes(raw[78:82], "big")
            if int.from_bytes(raw[start + 12:start + 14], "big") != 0:
                lock = "shop"
    elif ext == "acsm":
        lock = "ticket"
    with open(path, "rb") as f:
        begins = f.read(8)
    if begins == b"\xeaDRMION\xee":
        lock = "shop"
    elif begins[:4] == b"CONT" or ext in ("kfx", "kfx-zip"):
        import kfx
        try:
            kfx.load(path, Known)
        except Known as e:
            if str(e) != "locked":
                raise
            lock = "shop"
    say(lock=lock)


# ---------------------------------------------------------------- PDFs into books

def pdf_book(a):
    import book
    book.convert(a, open_pdf, say, Known)


def kindle_book(a):
    import kfx
    kfx.convert(a, say, Known)


def scan_text(a):
    """The words on scanned pages, one page after another."""
    import book
    doc = open_pdf(a["in"], a.get("password"))
    read, _ = book.read_scans(a["in"], a.get("password"), list(range(len(doc))), lambda p: say(progress=p))
    pages = ["\n".join("".join(s["text"] for s in l["spans"]).strip() for b in read.get(n, []) for l in b["lines"]) for n in range(len(doc))]
    if not "".join(pages).strip():
        raise Known("There are no words on these pages")
    Path(a["out"]).write_text("\n\n".join(pages).strip() + "\n", encoding="utf-8")


# ---------------------------------------------------------------- Taking the background away

def cutout(a):
    """Leaves only what the picture is of. The model looks at it small, and its answer is fitted back to every pixel."""
    import cv2
    import numpy as np
    import onnxruntime
    from PIL import Image
    Image.MAX_IMAGE_PIXELS = None
    model = os.environ.get("CONVEX_CUTOUT") or str(Path(__file__).parent / "cutout.onnx")
    if not Path(model).is_file():
        raise Known("Part of Convex is missing. Installing it again will fix that")
    with Image.open(a["in"]) as p:
        info, exif = dict(p.info), p.getexif()
        was = np.asarray(p.convert("RGBA")) if "A" in p.getbands() or "transparency" in p.info else None
        rgb = np.asarray(p.convert("RGB"))
    say(progress=0.1)
    options = onnxruntime.SessionOptions()
    options.log_severity_level = 3
    session = onnxruntime.InferenceSession(model, options, providers=["CPUExecutionProvider"])
    say(progress=0.3)
    side = session.get_inputs()[0].shape[-1]
    side = side if isinstance(side, int) else 1024
    small = cv2.resize(rgb, (side, side), interpolation=cv2.INTER_AREA if max(rgb.shape[:2]) > side else cv2.INTER_CUBIC).astype(np.float32) / 255
    small = (small - np.array([0.485, 0.456, 0.406], np.float32)) / np.array([0.229, 0.224, 0.225], np.float32)
    out = session.run(None, {session.get_inputs()[0].name: small.transpose(2, 0, 1)[None]})[-1].reshape(side, side).astype(np.float32)
    del session
    say(progress=0.75)
    if out.min() < 0 or out.max() > 1:
        out = 1 / (1 + np.exp(-out))
    if (out > 0.5).mean() < 0.0005:
        raise Known("Convex couldn't tell what's in front of the background in this picture")
    h, w = rgb.shape[:2]
    alpha = np.clip(cv2.resize(out, (w, h), interpolation=cv2.INTER_CUBIC if max(h, w) > side else cv2.INTER_AREA), 0, 1)
    alpha = follow(rgb, alpha, max(2, round(max(h, w) / side * 1.5)))
    alpha[alpha < 0.02] = 0
    alpha[alpha > 0.98] = 1
    if was is not None:
        alpha *= was[..., 3].astype(np.float32) / 255
    say(progress=0.85)
    clean = unmix(rgb, alpha)
    result = Image.fromarray(np.dstack([clean, np.round(alpha * 255).astype(np.uint8)]))
    keep = {k: info[k] for k in ("icc_profile", "dpi") if info.get(k)}
    if len(exif):
        exif[0x0112] = 1
        keep["exif"] = exif.tobytes()
    result.save(a["out"], compress_level=3, **keep)


def follow(rgb, alpha, r):
    """Makes the edge follow the edges in the picture itself, such as hair, instead of the small version's."""
    import cv2
    import numpy as np
    soft = (alpha > 0.01) & (alpha < 0.99)
    near = cv2.dilate(soft.astype(np.uint8), np.ones((3, 3), np.uint8), iterations=max(1, r)) > 0
    if not near.any():
        return alpha
    grey = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY).astype(np.float32) / 255
    k = (2 * r + 1, 2 * r + 1)

    def mean(x):
        return cv2.blur(x, k)
    mi, mp = mean(grey), mean(alpha)
    a = (mean(grey * alpha) - mi * mp) / (mean(grey * grey) - mi * mi + 1e-4)
    b = mp - a * mi
    fitted = np.clip(mean(a) * grey + mean(b), 0, 1)
    return np.where(near, 0.5 * alpha + 0.5 * fitted, alpha).astype(np.float32)


def unmix(rgb, alpha):
    """Where the edge is half see-through, some of the old background is mixed into its colour. This takes that out."""
    import cv2
    import numpy as np
    clean = rgb.copy()
    h, w = alpha.shape
    step, room = 1536, 96
    for y in range(0, h, step):
        for x in range(0, w, step):
            part = alpha[y:y + step, x:x + step]
            if not ((part > 0) & (part < 1)).any():
                continue
            y0, x0, y1, x1 = max(0, y - room), max(0, x - room), min(h, y + step + room), min(w, x + step + room)
            i = rgb[y0:y1, x0:x1].astype(np.float32) / 255
            al = alpha[y0:y1, x0:x1, None]
            f, b = i, i
            for r in (91, 7):
                ma = cv2.blur(al, (r, r))[..., None]
                bf = cv2.blur(f * al, (r, r)) / (ma + 1e-5)
                bb = cv2.blur(b * (1 - al), (r, r)) / (1 - ma + 1e-5)
                f = np.clip(bf + al * (i - al * bf - (1 - al) * bb), 0, 1)
                b = bb
            piece = np.round(f * 255).astype(np.uint8)[y - y0:y - y0 + part.shape[0], x - x0:x - x0 + part.shape[1]]
            edge = (part > 0) & (part < 1)
            clean[y:y + step, x:x + step][edge] = piece[edge]
    clean[alpha == 0] = 0
    return clean


DO = {
    "pdf-book": pdf_book, "kindle-book": kindle_book, "scan-text": scan_text, "cutout": cutout,
    "pdf-info": pdf_info, "pdf-unlock": pdf_unlock, "pdf-pages": pdf_pages, "pdf-svg": pdf_svg, "pdf-text": pdf_text,
    "pdf-docx": pdf_docx, "pdf-tables": pdf_tables, "pictures-pdf": pictures_pdf, "heic": heic, "to-pdf": to_pdf, "office-unlock": office_unlock, "data": data,
    "map": maps, "font": font, "mesh": mesh, "mesh-count": mesh_count, "subs-text": subs_text, "locked": locked,
}

if __name__ == "__main__":
    try:
        DO[sys.argv[1]](json.loads(sys.stdin.buffer.read().decode("utf-8")))
        say(done=True)
    except Known as e:
        say(error=str(e))
        sys.exit(3)
    except MemoryError:
        say(error="There isn't enough memory for a file this big")
        sys.exit(3)
    except Exception as e:
        import traceback
        sys.stderr.write(traceback.format_exc())
        say(error="", detail=f"{type(e).__name__}: {e}")
        sys.exit(4)

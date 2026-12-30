"""Turns a PDF into a proper ebook.

A PDF only knows where each letter goes on the page. This works out what the page means: which lines make up a
paragraph, what's a heading, what's only there because of the paper (page numbers, running headers, hyphens at the ends
of lines), and which column comes first. Then it writes a clean EPUB 3 with chapters, a contents list and a cover.
"""
import collections
import datetime
import hashlib
import html
import os
import re
import statistics
import sys
import uuid
import zipfile
from pathlib import Path

BOLD, ITALIC, SUPER, MONO = 16, 2, 1, 8
ENDS = re.compile(r"""[.!?:;…。！？]["'”’»)\]]*\d{0,3}$""")
BULLET = re.compile(r"^\s*[•◦°▪■●‣⁃∙·–—*\uf0b7\uf0a7]\s+")
NUMBERED = re.compile(r"^\s*(\(?\d{1,3}[.)]|\(?[a-z][.)])\s+")
CHAPTER = re.compile(r"^\s*(chapter|part|book|prologue|epilogue|appendix|introduction|preface|foreword|afterword|conclusion|acknowledge?ments|references|bibliography|abstract"
                     r"|kapitel|teil|chapitre|partie|capítulo|parte|capitolo|hoofdstuk)\b", re.I)
PAGE_NUMBER = re.compile(r"^\W*(page\s+)?(\d{1,4}|[ivxlcdm]{1,8})(\s*(of|/)\s*\d{1,4})?\W*$", re.I)
NOTE = re.compile(r"^\W{0,2}(\d{1,3}|[*†‡§]{1,2})[.):\]]?\s*\S")

# What an ebook may not contain at all, and marks that only mean something to a printer.
ILLEGAL = re.compile("[\x00-\x08\x0b-\x1f\x7f\u200b\ufeff\ufffe\uffff\ud800-\udfff]")

COMMON = {
    "en": "the of and to in is that it was for with as his her be at on by this had not are but from or have an they which you were",
    "fr": "le la les de des et en un une du que qui dans pour pas sur est au plus par il elle avec ce sont se ne mais son sa ses",
    "de": "der die das und in zu den von mit ist des sich nicht ein eine als auch es an auf für dem im war er sie dass wie so aber",
    "es": "el la los las de que y en un una por con no para es se del al lo como más su sus pero fue ha era si ya este",
    "it": "il la le di che e in un una per non con del della sono si da al dei gli lo è come più ma suo sua nel alla era",
    "pt": "o a os as de que e em um uma para com não do da por mais no na se dos das como foi ao ele ela mas seu sua é",
    "nl": "de het een en van in is dat op te zijn met voor niet aan er om ook als bij maar door hij ze was naar dan nog wel",
}
TESSERACT = {"en": "eng", "fr": "fra", "de": "deu", "es": "spa", "it": "ita", "pt": "por", "nl": "nld"}


def tongue(text):
    """Which language something is in, going by its smallest words."""
    words = collections.Counter(re.findall(r"[^\W\d_]+", text.lower()))
    scores = {k: sum(words[w] for w in v.split()) for k, v in COMMON.items()}
    best = max(scores, key=scores.get)
    return best if scores[best] > 3 else "en"


def garbled(text):
    """Some PDFs draw their letters without saying which letters they are."""
    letters = [c for c in text if not c.isspace()]
    return len(letters) > 30 and sum(c == "\ufffd" or "\ue000" <= c <= "\uf8ff" or ord(c) < 32 for c in letters) / len(letters) > 0.15


# ---------------------------------------------------------------- Reading scans

def read_scan(job):
    """One scanned page, in a process of its own so that several can be read at once."""
    import pymupdf
    path, password, number, language, tessdata = job
    pymupdf.TOOLS.mupdf_display_errors(False)
    doc = pymupdf.open(path)
    if doc.needs_pass:
        doc.authenticate(password or "")
    page = doc[number]
    page.remove_rotation()
    tp = page.get_textpage_ocr(flags=0, language=language, dpi=300, full=True, tessdata=tessdata)
    got = page.get_text("dict", textpage=tp, flags=0)
    return number, [b for b in got["blocks"] if b["type"] == 0]


def tessdata():
    return os.environ.get("CONVEX_TESSDATA") or str(Path(__file__).parent / "tessdata")


def read_scans(path, password, numbers, tell):
    from concurrent.futures import ProcessPoolExecutor
    where = tessdata()
    have = {p.stem for p in Path(where).glob("*.traineddata")}
    if "eng" not in have:
        return {}, "en"
    # A few pages from the middle are enough to tell the language. English is close enough to read its small words.
    tries = [numbers[len(numbers) // 2], numbers[len(numbers) // 3]][:len(numbers)]
    sample = " ".join(s["text"] for n in tries for b in read_scan((path, password, n, "eng", where))[1] for l in b["lines"] for s in l["spans"])
    speaks = tongue(sample)
    language = TESSERACT.get(speaks, "eng")
    if language not in have:
        language = "eng"
    jobs = [(path, password, n, language, where) for n in numbers]
    out = {}
    workers = max(1, min(8, (os.cpu_count() or 2) // 2, len(jobs)))
    if workers == 1:
        for j in jobs:
            n, blocks = read_scan(j)
            out[n] = blocks
            tell(len(out) / len(jobs))
        return out, speaks
    with ProcessPoolExecutor(workers) as pool:
        for n, blocks in pool.map(read_scan, jobs):
            out[n] = blocks
            tell(len(out) / len(jobs))
    return out, speaks


# ---------------------------------------------------------------- What's on a page

class Line:
    __slots__ = ("x0", "y0", "x1", "y1", "spans", "size", "page")

    def __init__(self, box, spans, page):
        self.x0, self.y0, self.x1, self.y1 = box
        self.spans = spans  # (text, flags, link)
        self.page = page
        sizes = collections.Counter()
        for text, _, _, size in spans:
            sizes[round(size * 2) / 2] += len(text.strip())
        self.size = sizes.most_common(1)[0][0] if sizes else 0

    @property
    def text(self):
        return "".join(s[0] for s in self.spans)

    @property
    def bold(self):
        return all(s[1] & BOLD for s in self.spans if s[0].strip())


class Figure:
    __slots__ = ("x0", "y0", "x1", "y1", "name", "page")

    def __init__(self, box, name, page):
        self.x0, self.y0, self.x1, self.y1 = box
        self.name, self.page = name, page


class Table:
    __slots__ = ("x0", "y0", "x1", "y1", "rows", "page")

    def __init__(self, box, rows, page):
        self.x0, self.y0, self.x1, self.y1 = box
        self.rows, self.page = rows, page


def inside(a, box, part=0.6):
    """Whether most of [a] lies in [box]."""
    w = min(a.x1, box[2]) - max(a.x0, box[0])
    h = min(a.y1, box[3]) - max(a.y0, box[1])
    return w > 0 and h > 0 and w * h >= part * max(0.01, (a.x1 - a.x0) * (a.y1 - a.y0))


def lines_of(blocks, number, links, scanned):
    out = []
    for b in blocks:
        if b["type"] != 0:
            continue
        for l in b["lines"]:
            # Sideways words are watermarks and labels in the margin.
            if abs(l["dir"][1]) > 0.1 or l["dir"][0] < 0:
                continue
            spans = []
            for s in l["spans"]:
                text = ILLEGAL.sub("", s["text"]).replace("\u00a0", " ").replace("\t", " ")
                if not text:
                    continue
                x, y = (s["bbox"][0] + s["bbox"][2]) / 2, (s["bbox"][1] + s["bbox"][3]) / 2
                link = next((u for r, u in links if r[0] <= x <= r[2] and r[1] <= y <= r[3]), None)
                name = s["font"].lower()
                flags = 0 if scanned else s["flags"] | (BOLD if re.search("bold|black|heavy|semibold|-bd|demi", name) else 0) | (ITALIC if re.search("ital|obli", name) else 0)
                spans.append((text, flags, link, s["size"]))
            if any(s[0].strip() for s in spans):
                out.append(Line(l["bbox"], spans, number))
    return out


def join_pieces(lines):
    """Pieces of the same printed line, which some PDFs keep apart, put back into one."""
    out = []
    for l in sorted(lines, key=lambda l: (round(l.y0 / 2), l.x0)):
        p = out[-1] if out else None
        if p and min(p.y1, l.y1) - max(p.y0, l.y0) > 0.55 * min(p.y1 - p.y0, l.y1 - l.y0) and l.x0 >= p.x1 - 2 and l.x0 - p.x1 < 3 * max(l.size, p.size):
            gap = l.x0 - p.x1 > 0.12 * l.size and not p.text.endswith(" ") and not l.text.startswith(" ")
            out[-1] = Line((p.x0, min(p.y0, l.y0), l.x1, max(p.y1, l.y1)), p.spans + ([(" ", 0, None, l.size)] if gap else []) + l.spans, p.page)
        else:
            out.append(l)
    return out


def tabled(lines, body):
    """Tables without any lines around them: rows whose pieces stand under each other, with room in between."""
    rows = []
    for l in lines:
        if rows and min(rows[-1][0].y1, l.y1) - max(rows[-1][0].y0, l.y0) > 0.5 * (l.y1 - l.y0):
            rows[-1].append(l)
        else:
            rows.append([l])
    out, run = [], []

    def flush():
        cells = [r for r in run if len(r) > 1]
        starts = collections.Counter(round(c.x0 / 6) for r in cells for c in r)
        ends = collections.Counter(round(c.x1 / 6) for r in cells for c in r)
        lined = sum(any(k[round(v / 6) + d] >= 0.6 * len(cells) for d in (-1, 0, 1)) for r in cells for c in r for k, v in ((starts, c.x0), (ends, c.x1))) if cells else 0
        if len(cells) >= 2 and lined >= sum(map(len, cells)):
            # Each piece goes in the column that it overlaps with most.
            spans = []
            for c in sorted((c for r in cells for c in r), key=lambda c: c.x0):
                if spans and c.x0 < spans[-1][1] - 1:
                    spans[-1][1] = max(spans[-1][1], c.x1)
                else:
                    spans.append([c.x0, c.x1])
            grid = []
            for r in run:
                row = [""] * len(spans)
                for c in r:
                    k = min(range(len(spans)), key=lambda k: abs(spans[k][0] + spans[k][1] - c.x0 - c.x1))
                    row[k] = (row[k] + " " + c.text.strip()).strip()
                grid.append(row)
            every = [c for r in run for c in r]
            if len(spans) > 1:
                out.append(Table((min(c.x0 for c in every), min(c.y0 for c in every), max(c.x1 for c in every), max(c.y1 for c in every)), grid, every[0].page))
                run.clear()
                return
        out.extend(c for r in run for c in r)
        run.clear()
    for r in rows:
        if len(r) > 1:
            if run and r[0].y0 - max(c.y1 for c in run[-1]) > 2.2 * body:
                flush()
            run.append(r)
        else:
            flush()
            out.append(r[0])
    flush()
    return out


def gutter(items, body):
    """The empty strip between two columns, if there is one: things that cross it are headings and wide pictures."""
    text = [i for i in items if isinstance(i, Line)]
    if len(text) < 10:
        return None
    left, right = min(i.x0 for i in text), max(i.x1 for i in text)
    best = None
    x = left + (right - left) * 0.18
    while x < right - (right - left) * 0.18:
        a = [i for i in text if i.x1 <= x + 1]
        b = [i for i in text if i.x0 >= x - 1]
        cross = len(text) - len(a) - len(b)
        if len(a) >= 4 and len(b) >= 4 and cross <= 0.3 * len(text):
            wide = min(i.x0 for i in b) - max(i.x1 for i in a)
            tall = min(max(i.y1 for i in a), max(i.y1 for i in b)) - max(min(i.y0 for i in a), min(i.y0 for i in b))
            least = min(max(i.y1 for i in a) - min(i.y0 for i in a), max(i.y1 for i in b) - min(i.y0 for i in b))
            # Numbers down the right of a contents page aren't a column.
            real = min(statistics.median(i.x1 - i.x0 for i in a), statistics.median(i.x1 - i.x0 for i in b)) > 7 * body
            if wide > 0.5 * body and tall > 0.35 * least and real:
                score = (cross, -wide)
                if best is None or score < best[0]:
                    best = (score, x)
        x += 2
    return best[1] if best else None


def columns(items, body, deep=0):
    """Everything on the page in the order that it's read, as a list of columns."""
    if not items:
        return []
    g = gutter(items, body) if deep < 3 else None
    if g is None:
        text = tabled(join_pieces([i for i in items if isinstance(i, Line)]), body)
        return [sorted(text + [i for i in items if not isinstance(i, Line)], key=lambda i: (i.y0, i.x0))]
    out, part = [], []

    def flush():
        if part:
            out.extend(columns([i for i in part if (i.x0 + i.x1) / 2 < g], body, deep + 1))
            out.extend(columns([i for i in part if (i.x0 + i.x1) / 2 >= g], body, deep + 1))
            part.clear()
    for i in sorted(items, key=lambda i: i.y0):
        if i.x0 < g - 3 and i.x1 > g + 3:
            flush()
            if out and isinstance(i, Line) and out[-1] and getattr(out[-1], "wide", False):
                out[-1].append(i)
            else:
                out.append(Wide([i]))
        else:
            part.append(i)
    flush()
    return out


class Wide(list):
    """Something that goes across both columns."""
    wide = True


# ---------------------------------------------------------------- Paragraphs

class Para:
    def __init__(self, kind, page, size=0.0):
        self.kind = kind  # p, h, li, figure, table, note, centre
        self.page = page
        self.size = size
        self.spans = []
        self.level = 0
        self.mark = None
        self.what = None
        self.id = None
        self.bold = False
        self.start, self.hangs = 0.0, 0.0  # Where a point in a list begins, and where its next lines do.

    @property
    def text(self):
        return re.sub(r"\s+", " ", "".join(s[0] for s in self.spans)).strip()


class Words:
    """Every word in the book, for telling a hyphen that belongs from one that's only there because the line ran out."""

    def __init__(self, lines):
        self.all = collections.Counter()
        for l in lines:
            self.all.update(re.findall(r"[^\W\d_]+(?:-[^\W\d_]+)*", l.text.lower()))

    def drops(self, before, after):
        a = re.search(r"([^\W\d_]+(?:-[^\W\d_]+)*)[-\u00ad\u2010]$", before)
        b = re.match(r"([^\W\d_]+)", after)
        if not a or not b:
            return False
        if before[-1] == "\u00ad":
            return True
        if not after[0].islower():
            return False
        first, second = a.group(1).lower(), b.group(1).lower()
        whole, kept = self.all[first + second], self.all[f"{first}-{second}"]
        return whole >= kept if whole or kept else True


def add_line(p, l, words):
    if p.spans:
        before = "".join(s[0] for s in p.spans).rstrip()
        after = l.text.lstrip()
        if re.search(r"[-\u00ad\u2010]$", before) and re.search(r"[^\W\d_][-\u00ad\u2010]$", before):
            while p.spans and not p.spans[-1][0].strip():
                p.spans.pop()
            t = p.spans[-1]
            tail = t[0].rstrip()
            p.spans[-1] = (tail[:-1] if words.drops(before, after) else tail, *t[1:])
        elif not (before.endswith(("—", "/")) or p.spans[-1][0].endswith(" ")):
            p.spans.append((" ", p.spans[-1][1] & ~SUPER, None, l.size))
    spans = l.spans
    if p.spans and spans and spans[0][0].startswith(" "):
        spans = [(spans[0][0].lstrip(), *spans[0][1:])] + spans[1:]
    p.spans.extend(spans)


def running(pages, body):
    """Sizes that are used for whole paragraphs. However big they are, they aren't headings."""
    total, long = collections.Counter(), collections.Counter()
    for cols in pages:
        for col in cols:
            run = []
            for i in col + [None]:
                if run and (i is None or not isinstance(i, Line) or i.size != run[-1].size or i.y0 - run[-1].y0 > 2.2 * i.size):
                    size = run[-1].size
                    total[size] += len(run)
                    wide = max(l.x1 - l.x0 for l in run)
                    if len(run) >= 4 and sum(l.x1 - l.x0 > 0.85 * wide for l in run) >= 0.6 * len(run):
                        long[size] += len(run)
                    run = []
                if isinstance(i, Line):
                    run.append(i)
    return {s for s in total if long[s] >= 0.3 * total[s]}


def paragraphs(pages, body, words, scanned):
    """[pages] is the columns of each page. Gives back the whole book as one run of paragraphs."""
    out, held = [], []
    open_ = None
    drop = None  # A big first letter, waiting for its word.

    def close():
        nonlocal open_
        if open_ is not None and open_.spans:
            out.append(open_)
        open_ = None
        out.extend(held)
        held.clear()

    step = 1.32 if scanned else 1.16
    text_sizes = running(pages, body)
    for cols in pages:
        for col in cols:
            text = [i for i in col if isinstance(i, Line)]
            shapes = {}

            def shape(size):
                """Where lines of this size begin and end in this column, and how far apart they are."""
                k = round(size)
                if k not in shapes:
                    some = [l for l in text if abs(l.size - size) <= 0.12 * size]
                    plain = some if len(some) >= 3 else [l for l in text if abs(l.size - body) <= 0.12 * body] or text
                    edges = collections.Counter(round(l.x0 / 2) * 2 for l in plain)
                    gaps = [b.y0 - a.y0 for a, b in zip(plain, plain[1:]) if 0 < b.y0 - a.y0 < 3 * size]
                    shapes[k] = (edges.most_common(1)[0][0], sorted(l.x1 for l in plain)[int(len(plain) * 0.9)], statistics.median(gaps) if gaps else size * 1.25)
                return shapes[k]
            before = None
            for i in col:
                if not isinstance(i, Line):
                    p = Para("figure" if isinstance(i, Figure) else "table", i.page)
                    p.what = i
                    # A picture at the top of a page often lands in the middle of a sentence. The sentence goes first.
                    if open_ is not None and open_.kind == "p" and not ENDS.search(open_.text):
                        held.append(p)
                    else:
                        close()
                        out.append(p)
                    continue
                t = i.text.strip()
                left, right, pitch = shape(i.size)
                wide = max(1, right - left)
                if len(t) <= 2 and t[:1].isalpha() and i.size > 1.8 * body:
                    close()
                    drop = (t, i)
                    continue
                if drop is not None:
                    i = Line((left, i.y0, i.x1, i.y1), [(drop[0], 0, None, i.size)] + [(i.spans[0][0].lstrip(), *i.spans[0][1:])] + i.spans[1:], i.page)
                    drop = None
                    t = i.text.strip()
                big = i.size >= step * body and i.size not in text_sizes
                bold = i.bold and not scanned
                # Set in the middle, with room on both sides.
                a, b = i.x0 - left, right - i.x1
                middle = a > 0.08 * wide and b > 0.08 * wide and abs(a - b) < 0.12 * wide
                head = big and len(t) < 220 and not (scanned and (len(t) > 80 or re.search(r"[.,;]$|^\W", t))) or CHAPTER.match(t) and len(t) < 70 and (middle or bold) and i.size >= body * 0.95
                bullet = BULLET.match(t)
                fresh = open_ is None
                if not fresh:
                    q = open_
                    if head or q.kind == "h":
                        dy = i.y0 - before.y0 if before is not None and before.page == i.page else 1e9
                        fresh = not (head and q.kind == "h" and abs(q.size - i.size) < 0.09 * body and dy < 1.9 * max(i.size, pitch) and len(q.text) < 200)
                    elif before is None:
                        # The top of a column or a page: does the sentence carry on from the last one?
                        same = abs(q.size - i.size) <= 0.12 * body
                        fresh = not (same and q.kind in ("p", "li") and not bullet and (t[:1].islower() or not ENDS.search(q.text) and i.x0 <= left + 0.6 * i.size))
                    else:
                        dy = i.y0 - before.y0
                        short = before.x1 < right - max(0.12 * wide, 2.5 * body)
                        fresh = (
                            dy > 1.42 * max(pitch, i.size * 1.05) or dy < -2
                            or abs(q.size - i.size) > 0.14 * body
                            or bool(bullet)
                            or i.x0 > left + 0.55 * i.size and before.x0 <= left + 0.3 * i.size and not (q.kind == "li") and not middle
                            or i.x0 < left - 0.8 * i.size <= before.x0 - 0.8 * i.size
                            or short and (bool(ENDS.search(before.text.strip())) or bool(NUMBERED.match(t)))
                            or q.kind != "li" and middle != (q.kind == "centre")
                            or q.kind == "li" and (i.x0 < q.start - 1 or q.hangs and i.x0 < q.hangs - 2)
                            or bold != q.bold and short
                            or before.x1 < right - 0.3 * wide and t[:1].isupper()
                        )
                if fresh:
                    close()
                    open_ = Para("h" if head else "li" if bullet else "centre" if middle else "p", i.page, i.size)
                    open_.bold = bold
                    open_.start, open_.hangs = i.x0, 0.0
                    if bullet:
                        first = i.spans[0]
                        rest = BULLET.sub("", i.text, count=1)
                        cut = len(i.text) - len(rest)
                        spans = []
                        for s in i.spans:
                            take = s[0][cut:] if cut < len(s[0]) else ""
                            cut = max(0, cut - len(s[0]))
                            if take:
                                spans.append((take, *s[1:]))
                        i = Line((i.x0, i.y0, i.x1, i.y1), spans or [first], i.page)
                    add_line(open_, i, words)
                elif open_.kind == "centre":
                    open_.spans.append(("\n", 0, None, i.size))
                    open_.spans.extend(i.spans)
                else:
                    if i.x0 > open_.start + 2:
                        open_.hangs = open_.hangs or i.x0
                    add_line(open_, i, words)
                before = i
    close()
    return out


# ---------------------------------------------------------------- Taking the paper away

def furniture(pages, heights, body):
    """Page numbers, and words that come back at the top or bottom of page after page."""
    seen, numbers, spots = collections.Counter(), collections.Counter(), {}
    for n, lines in pages.items():
        h = heights[n]
        edge = [l for l in lines if (l.y1 < 0.115 * h or l.y0 > 0.885 * h) and l.size <= 1.7 * body]
        # Often the header sits a little lower, but it's always the first or last thing on the page.
        if lines:
            top, low = min(lines, key=lambda l: l.y0), max(lines, key=lambda l: l.y1)
            edge += [l for l in (top, low) if l not in edge and l.size <= 1.7 * body and (l.y1 < 0.17 * h or l.y0 > 0.83 * h)]
        for l in edge:
            t = l.text.strip()
            zone = l.y0 > h / 2
            if PAGE_NUMBER.match(t):
                numbers[zone] += 1
                spots[id(l)] = (zone, None)
            else:
                key = (zone, re.sub(r"\W+", " ", re.sub(r"\d+", "#", t.lower())).strip())
                spots[id(l)] = key
                seen[key] += 1
    gone = set()
    for n, lines in pages.items():
        for l in lines:
            k = spots.get(id(l))
            if k and (numbers[k[0]] >= min(3, len(pages)) if k[1] is None else seen[k] >= 3 and len(k[1]) > 0):
                gone.add(id(l))
    return gone


def notes_at_foot(lines, height, body):
    """Footnotes: a run of smaller lines at the bottom, that begins with a number or a star."""
    low = sorted((l for l in lines), key=lambda l: l.y0)
    run = []
    for l in reversed(low):
        if l.size <= 0.93 * body and l.y0 > 0.45 * height:
            run.append(l)
        else:
            break
    run.reverse()
    while run and not NOTE.match(run[0].text.strip()):
        run.pop(0)
    notes = []
    for l in run:
        m = NOTE.match(l.text.strip())
        if m and (not notes or not m.group(1).isdigit() or not notes[-1].mark.isdigit() or int(m.group(1)) == int(notes[-1].mark) + 1):
            p = Para("note", l.page, l.size)
            p.mark = m.group(1)
            notes.append(p)
        notes[-1].spans.append(l)
    return notes, {id(l) for l in run}


# ---------------------------------------------------------------- Pictures and tables

class Pictures:
    def __init__(self):
        self.files = {}
        self.seen = collections.Counter()
        self.names = {}

    def keep(self, data, ext):
        key = hashlib.sha1(data).hexdigest()[:16]
        if key not in self.names:
            self.names[key] = f"image{len(self.names) + 1}.{ext}"
            self.files[self.names[key]] = data
        self.seen[self.names[key]] += 1
        return self.names[key]


def usable(block):
    """The picture as it is when an ebook can hold it, and otherwise as a PNG."""
    import pymupdf
    data, ext = block["image"], block["ext"].lower()
    if ext in ("jpeg", "jpg") and block.get("colorspace", 3) in (1, 3):
        return data, "jpg"
    if ext in ("png", "gif") and block.get("colorspace", 3) in (0, 1, 3):
        return data, ext
    pix = pymupdf.Pixmap(data)
    if pix.colorspace is None or pix.colorspace.n > 3:
        pix = pymupdf.Pixmap(pymupdf.csRGB, pix)
    return pix.tobytes("png"), "png"


def extras(page, blocks, lines, pictures, number, whole_scan):
    """Pictures, drawings and tables. Also says which areas they cover, so that their labels aren't read as text."""
    area = page.rect.width * page.rect.height
    found, covered = [], []
    if whole_scan:
        return found, covered
    try:
        drawings = len(page.get_cdrawings())
    except Exception:
        drawings = 0
    if 3 < drawings < 1500:
        try:
            for t in page.find_tables().tables:
                rows = [[ILLEGAL.sub("", c or "").strip() for c in r] for r in t.extract()]
                cells = [c for r in rows for c in r]
                if len(rows) >= 2 and max(map(len, rows)) >= 2 and sum(map(bool, cells)) >= 0.4 * len(cells) and (t.bbox[2] - t.bbox[0]) * (t.bbox[3] - t.bbox[1]) < 0.9 * area:
                    found.append(Table(t.bbox, rows, number))
                    covered.append(t.bbox)
        except Exception:
            pass
    if 8 < drawings < 3000:
        try:
            clusters = page.cluster_drawings()
        except Exception:
            clusters = []
        for r in clusters:
            box = (r.x0, r.y0, r.x1, r.y1)
            size = r.width * r.height
            here = [l for l in lines if inside(l, box)]
            if r.width < 60 or r.height < 50 or not 0.02 * area < size < 0.85 * area or any(inside(Figure(box, "", 0), c, 0.5) for c in covered):
                continue
            # A box around some text isn't a drawing.
            if sum(len(l.text) for l in here) > 0.35 * sum(len(l.text) for l in lines) + 40:
                continue
            clip = r + (-4, -4, 4, 4)
            name = pictures.keep(page.get_pixmap(dpi=220, clip=clip & page.rect, alpha=False).tobytes("png"), "png")
            found.append(Figure(box, name, number))
            covered.append(box)
    written = sum(len(l.text) for l in lines)
    for b in blocks:
        if b["type"] != 1 or not b.get("image"):
            continue
        x0, y0, x1, y1 = b["bbox"]
        size = (x1 - x0) * (y1 - y0)
        f = Figure((x0, y0, x1, y1), None, number)
        if min(x1 - x0, y1 - y0) < 18 or size < 0.003 * area or any(inside(f, c, 0.7) for c in covered):
            continue
        # A picture behind a whole page of words is the paper itself.
        if size > 0.7 * area and written > 60:
            continue
        try:
            data, ext = usable(b)
        except Exception:
            continue
        f.name = pictures.keep(data, ext)
        found.append(f)
    return found, covered


# ---------------------------------------------------------------- Writing it down

def marked(spans, all_bold, notes=None, page=0):
    """Words with their bold, italics and links, as they'd be written in a web page."""
    runs = []
    for text, flags, link, _ in spans:
        f = flags & (BOLD | ITALIC | SUPER)
        if all_bold:
            f &= ~BOLD
        if not text.strip() and runs:
            runs[-1][0] += text
        elif runs and runs[-1][1] == f and runs[-1][2] == link:
            runs[-1][0] += text
        else:
            runs.append([text, f, link])
    out = []
    for text, f, link in runs:
        core = text.strip()
        lead, tail = text[:len(text) - len(text.lstrip())], text[len(text.rstrip()):]
        t = html.escape(re.sub(r"[ \u2009\u202f]+", " ", core), quote=False).replace("\n", "<br/>")
        if f & SUPER and notes and core in notes:
            nid = notes[core]
            t = f'<a epub:type="noteref" id="r{nid}" href="#{nid}">{t}</a>'
        elif link:
            t = f'<a href="{html.escape(link)}">{t}</a>'
        if core:
            for bit, tag in ((SUPER, "sup"), (ITALIC, "i"), (BOLD, "b")):
                if f & bit:
                    t = f"<{tag}>{t}</{tag}>"
        out.append((lead and " ") + t + (tail and " "))
    return re.sub(r" {2,}", " ", "".join(out)).strip()


STYLE = """body { margin: 5%; line-height: 1.45; }
p { margin: 0; text-indent: 1.3em; }
h1 + p, h2 + p, h3 + p, .first, figure + p, table + p, ul + p { text-indent: 0; }
p.centre { text-align: center; text-indent: 0; margin: 0.8em 0; }
p.gap { margin-top: 1em; }
h1, h2, h3 { line-height: 1.2; text-align: left; margin: 1.6em 0 0.7em; page-break-after: avoid; break-after: avoid; }
h1 { font-size: 1.6em; } h2 { font-size: 1.3em; } h3 { font-size: 1.1em; }
ul { margin: 0.6em 0; padding-left: 1.4em; }
figure { margin: 1.2em 0; text-align: center; page-break-inside: avoid; break-inside: avoid; }
img { max-width: 100%; max-height: 95vh; }
table { border-collapse: collapse; margin: 1.2em 0; font-size: 0.9em; }
td, th { border: 1px solid #888; padding: 0.3em 0.5em; vertical-align: top; text-align: left; }
.notes { margin-top: 2em; border-top: 1px solid #888; padding-top: 0.8em; font-size: 0.85em; }
.notes p { text-indent: 0; margin-bottom: 0.4em; }
.cover { margin: 0; text-align: center; } .cover img { height: 95vh; }
"""

PAGE = """<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="{lang}" lang="{lang}">
<head><title>{title}</title><link rel="stylesheet" type="text/css" href="style.css"/></head>
<body{extra}>
{body}
</body>
</html>
"""


def rows_html(rows):
    wide = max(map(len, rows))
    out = ["<table>"]
    for i, r in enumerate(rows):
        tag = "th" if i == 0 else "td"
        out.append("<tr>" + "".join(f"<{tag}>{html.escape(c, quote=False).replace(chr(10), ' ')}</{tag}>" for c in r + [""] * (wide - len(r))) + "</tr>")
    return "\n".join(out + ["</table>"])


def same(a, b):
    a, b = (re.sub(r"[\W_]+", "", x.lower()) for x in (a, b))
    return bool(a and b) and (a == b or len(min(a, b, key=len)) > 5 and (a in b or b in a))


def convert(a, open_pdf, say, Known):
    import pymupdf
    # It can guess at tables with a small model of its own, which is slow and guesses differently each version.
    pymupdf._layout_enabled = False
    doc = open_pdf(a["in"], a.get("password"))
    count = len(doc)
    pictures = Pictures()
    title = ILLEGAL.sub("", doc.metadata.get("title") or "").strip()
    # Programs like to put their own name, or the name of a file, where the title should be.
    if len(title) < 3 or re.search(r"\.(docx?|pdf|indd|qxd|tex|rtf)$|^(untitled|microsoft word|document\d*)\b", title, re.I):
        title = a.get("title") or "Untitled"
    author = ILLEGAL.sub("", doc.metadata.get("author") or "").strip()

    # First look: what's there as text, and which pages are only pictures of text.
    raw, scans, heights, linked = {}, [], {}, {}
    flags = pymupdf.TEXT_PRESERVE_WHITESPACE | pymupdf.TEXT_PRESERVE_IMAGES | pymupdf.TEXT_MEDIABOX_CLIP
    for n in range(count):
        page = doc[n]
        page.remove_rotation()
        heights[n] = page.rect.height
        got = page.get_text("dict", flags=flags)["blocks"]
        text = "".join(s["text"] for b in got if b["type"] == 0 for l in b["lines"] for s in l["spans"])
        area = page.rect.width * page.rect.height
        cover = sum((b["bbox"][2] - b["bbox"][0]) * (b["bbox"][3] - b["bbox"][1]) for b in got if b["type"] == 1)
        if len(text.strip()) < 25 and (cover > 0.45 * area or not cover and len(page.get_cdrawings()) > 150) or garbled(text):
            scans.append(n)
        linked[n] = [(tuple(k["from"]), k["uri"]) for k in page.get_links() if k.get("uri", "").startswith(("http", "mailto:"))]
        raw[n] = got
        say(progress=0.15 * (n + 1) / count)

    speaks = None
    read = {}
    if scans:
        many = len(scans) > 0.5 * count
        read, speaks = read_scans(a["in"], a.get("password"), scans, lambda p: say(progress=0.15 + 0.6 * p))
        if many and not read:
            raise Known("This PDF is a scan, and the part of Convex that reads scans is missing. Installing it again will fix that")

    pages, whole = {}, set()
    for n in range(count):
        if n in read and sum(len(s["text"].strip()) for b in read[n] for l in b["lines"] for s in l["spans"]) > 25:
            pages[n] = lines_of(read[n], n, [], True)
            whole.add(n)
        else:
            pages[n] = lines_of(raw[n], n, linked[n], False) if n not in read else []
    mostly_scanned = len(whole) > 0.5 * count

    sizes = collections.Counter()
    for ls in pages.values():
        for l in ls:
            sizes[l.size] += len(l.text)
    if not sizes and not any(b["type"] == 1 for bs in raw.values() for b in bs):
        raise Known("There's nothing in this PDF that can go into an ebook")
    if mostly_scanned and sizes:
        spread = sorted(s for s, c in sizes.items() for _ in range(max(1, c // 20)))
        body = statistics.median(spread)
    else:
        body = sizes.most_common(1)[0][0] if sizes else 11
    body = max(body, 4)
    before = sum(len(re.findall(r"\w+", l.text)) for ls in pages.values() for l in ls)

    gone = furniture(pages, heights, body)
    for n in whole:
        # Specks of dirt, and page numbers that were misread.
        gone |= {id(l) for l in pages[n] if len(re.findall(r"\w", l.text)) < 2 or len(l.text.strip()) <= 3 and (l.y1 < 0.12 * heights[n] or l.y0 > 0.88 * heights[n])}
    lost = sum(len(re.findall(r"\w+", l.text)) for ls in pages.values() for l in ls if id(l) in gone)
    toc = [(lv, re.sub(r"\s+", " ", ILLEGAL.sub("", t)).strip(), p - 1) for lv, t, p in doc.get_toc(simple=True) if t.strip() and p > 0]
    words = Words([l for ls in pages.values() for l in ls])

    cover = doc[0].get_pixmap(dpi=max(72, int(1600 / max(doc[0].rect.height, 1) * 72)), alpha=False).tobytes("jpg", jpg_quality=92) if count else None
    first_is_cover = count > 1 and sum(len(l.text) for l in pages[0]) < 350

    flow, notes = [], collections.defaultdict(list)
    for n in range(count):
        if n == 0 and first_is_cover:
            lost += sum(len(re.findall(r"\w+", l.text)) for l in pages[0] if id(l) not in gone)
            continue
        lines = [l for l in pages[n] if id(l) not in gone]
        # The printed contents list, with its rows of dots, makes way for a real one.
        dots = [l for l in lines if re.search(r"(\.\s?){4,}\s*\w{0,5}\s*$", l.text)]
        if len(dots) >= 4:
            lost += sum(len(re.findall(r"\w+", l.text)) for l in dots)
            lines = [l for l in lines if l not in dots]
        page = doc[n]
        more, covered = extras(page, raw[n], lines, pictures, n, n in whole)
        lines = [l for l in lines if not any(inside(l, c) for c in covered)]
        foot, used = notes_at_foot(lines, heights[n], body) if n not in whole else ([], set())
        for p in foot:
            ls, p.spans = p.spans, []
            for l in ls:
                add_line(p, l, words)
            notes[n].append(p)
        lines = [l for l in lines if id(l) not in used]
        flow.append(columns(lines + more, body))
        say(progress=0.75 + 0.2 * (n + 1) / count)

    # A logo on every page is furniture too.
    often = {name for name, c in pictures.seen.items() if c >= 4 and c > 0.1 * count}
    flow = [[type(c)(i for i in c if not (isinstance(i, Figure) and i.name in often)) for c in cols] for cols in flow]
    book = paragraphs(flow, body, words, mostly_scanned)

    # Headings: bigger is more important.
    for p in book:
        if p.kind in ("p", "centre") and p.bold and len(p.text) < 90 and not re.search(r"[.,;:]$", p.text) and re.search(r"[^\W\d_]", p.text) and not mostly_scanned:
            p.kind, p.level = "h", 3
        if p.kind == "h" and not re.search(r"\w", p.text):
            p.kind = "centre"
    ranks = sorted({round(p.size) for p in book if p.kind == "h" and p.size >= 1.1 * body}, reverse=True)
    for p in book:
        if p.kind == "h" and not p.level:
            r = round(p.size)
            p.level = 1 if CHAPTER.match(p.text) else min(3, ranks.index(r) + 1) if r in ranks else 2
    for i, p in enumerate(book):
        p.id = f"p{i + 1}"

    # Where the chapters begin. The PDF's own contents list knows best.
    starts, nav = {}, []
    if len(toc) >= 2:
        for lv, t, n in toc:
            here = [i for i, p in enumerate(book) if p.page == n]
            i = next((i for i in here if p_matches(book[i], t)), None)
            if i is None:
                i = here[0] if here else next((i for i, p in enumerate(book) if p.page >= n), None)
            if i is None:
                continue
            nav.append((lv, t, i))
        least = min((lv for lv, _, _ in nav), default=1)
        if sum(lv == least for lv, _, _ in nav) < 3 and any(lv > least for lv, _, _ in nav):
            least += 1
        starts = {i for lv, _, i in nav if lv <= least}
    if not nav:
        heads = [(i, p) for i, p in enumerate(book) if p.kind == "h"]
        named = [(i, p) for i, p in heads if CHAPTER.match(p.text) or re.fullmatch(r"\W*(\d{1,3}|[IVXLC]{1,7})\W*", p.text)]
        for lv in (1, 2, 3):
            some = [(i, p) for i, p in heads if p.level <= lv]
            if len(some) >= 2:
                break
        chosen = named if len(named) >= 3 else some
        # A number on a line of its own, followed by the name of the chapter, is one heading.
        starts = {i for i, _ in chosen}
        for i, p in chosen:
            t = p.text
            if i + 1 < len(book) and book[i + 1].kind in ("h", "centre") and i + 1 not in starts and len(book[i + 1].text) < 90 and len(t) < 14:
                t = f"{t} {book[i + 1].text}"
            nav.append((1, t[:120], i))
        for i, p in heads:
            if i not in starts and p.level <= 2 and named:
                nav.append((2, p.text[:120], i))
        nav.sort(key=lambda x: x[2])
    # A chapter that begins with a title right after its number doesn't begin twice.
    for i in sorted(starts):
        if i - 1 in starts and len(book[i - 1].text) < 14:
            starts.discard(i)

    # Into files, none of them so big that an old reader chokes on it.
    files, now, weight = [], [], 0
    for i, p in enumerate(book):
        size = sum(len(s[0]) for s in p.spans) + (400 if p.kind == "table" else 0)
        if now and (i in starts or weight > 220_000):
            files.append(now)
            now, weight = [], 0
        now.append(p)
        weight += size
    if now:
        files.append(now)
    if not files:
        raise Known("There's nothing in this PDF that can go into an ebook")

    everything = " ".join(p.text for p in book)
    speaks = speaks or tongue(everything[:200_000])
    home, used, kept, out = {}, set(), 0, []
    for k, ps in enumerate(files, 1):
        name = f"part{k:03}.xhtml"
        own = [x for n in sorted({p.page for p in ps}) for x in notes.pop(n, [])] if notes else []
        parts, bullets = [], False
        for j, p in enumerate(ps):
            home[p.id] = name
            marks = {x.mark: f"n{x.page}-{x.mark}" for x in own if x.page == p.page and x.mark.isalnum()}
            if bullets and p.kind != "li":
                parts.append("</ul>")
                bullets = False
            if p.kind == "figure":
                used.add(p.what.name)
                parts.append(f'<figure id="{p.id}"><img src="images/{p.what.name}" alt=""/></figure>')
                continue
            if p.kind == "table":
                parts.append(rows_html(p.what.rows).replace("<table>", f'<table id="{p.id}">', 1))
                kept += sum(len(re.findall(r"\w+", c)) for r in p.what.rows for c in r)
                continue
            t = marked(p.spans, p.bold and p.kind == "h", marks, p.page)
            if not t:
                continue
            kept += len(re.findall(r"\w+", p.text))
            if p.kind == "h":
                parts.append(f'<h{p.level} id="{p.id}">{t}</h{p.level}>')
            elif p.kind == "li":
                if not bullets:
                    parts.append("<ul>")
                    bullets = True
                parts.append(f'<li id="{p.id}">{t}</li>')
            else:
                parts.append(f'<p id="{p.id}"{" class=" + chr(34) + "centre" + chr(34) if p.kind == "centre" else ""}>{t}</p>')
        if bullets:
            parts.append("</ul>")
        if own:
            parts.append('<section class="notes" epub:type="footnotes">')
            for x in own:
                kept += len(re.findall(r"\w+", x.text))
                t = marked(x.spans, False)
                back = f'<a href="#rn{x.page}-{x.mark}">{html.escape(x.mark)}</a>'
                t = re.sub(r"^(<sup>)?" + re.escape(html.escape(x.mark)) + r"(</sup>)?", lambda m: back if f'id="rn{x.page}-{x.mark}"' in "".join(parts) else m.group(0), t, count=1)
                parts.append(f'<p id="n{x.page}-{html.escape(x.mark)}">{t}</p>' if x.mark.isalnum() else f"<p>{t}</p>")
            parts.append("</section>")
        out.append((name, "\n".join(parts)))
    write(a["out"], title, author, speaks, cover, out, nav, book, home, {k: v for k, v in pictures.files.items() if k in used})
    say(progress=1.0, words=kept, missing=max(0, before - lost - kept), chapters=len([1 for lv, _, _ in nav if lv == min(x[0] for x in nav)]) if nav else 0, scanned=len(whole), pages=count)


def p_matches(p, title):
    return p.kind in ("h", "centre", "p") and len(p.text) < 250 and same(p.text, re.sub(r"^[\dIVXivx.]+\s+", "", title))


COVER = """<item id="cover" href="cover.xhtml" media-type="application/xhtml+xml"/>
<item id="cover-image" href="images/cover.jpg" media-type="image/jpeg" properties="cover-image"/>"""


def write(path, title, author, lang, cover, parts, nav, book, home, pictures, style=STYLE):
    esc = html.escape
    uid = "urn:uuid:" + str(uuid.uuid4())
    places = [(lv, t, f"{home[book[i].id]}#{book[i].id}") for lv, t, i in nav if book[i].id in home] or [(1, title, parts[0][0])]
    # Each level sits inside the one above, and never skips one.
    low = min(lv for lv, _, _ in places)
    tree, depth = [], 0
    ncx, order = [], 0
    for lv, t, h in places:
        lv = min(lv - low + 1, depth + 1, 4)
        if lv > depth:
            tree.append("<ol>")
        else:
            tree.append("</li>" + "</ol></li>" * (depth - lv))
            ncx.append("</navPoint>" * (depth - lv + 1))
        depth = lv
        order += 1
        tree.append(f'<li><a href="{esc(h)}">{esc(t, quote=False)}</a>')
        ncx.append(f'<navPoint id="nav{order}" playOrder="{order}"><navLabel><text>{esc(t, quote=False)}</text></navLabel><content src="{esc(h)}"/>')
    tree.append("</li>" + "</ol></li>" * (depth - 1) + "</ol>")
    ncx.append("</navPoint>" * depth)
    kinds = {"jpg": "image/jpeg", "png": "image/png", "gif": "image/gif"}
    items = [f'<item id="{n[:-6]}" href="{n}" media-type="application/xhtml+xml"/>' for n, _ in parts]
    items += [f'<item id="{n.replace(".", "-")}" href="images/{n}" media-type="{kinds[n.rsplit(".", 1)[1]]}"/>' for n in pictures]
    now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    opf = f"""<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid" xml:lang="{lang}">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="uid">{uid}</dc:identifier><dc:title>{esc(title, quote=False)}</dc:title><dc:language>{lang}</dc:language>
{f"<dc:creator>{esc(author, quote=False)}</dc:creator>" if author else ""}
<meta property="dcterms:modified">{now}</meta>{'<meta name="cover" content="cover-image"/>' if cover else ""}
</metadata>
<manifest>
<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
<item id="css" href="style.css" media-type="text/css"/>
{COVER if cover else ""}
{chr(10).join(items)}
</manifest>
<spine toc="ncx">{'<itemref idref="cover"/>' if cover else ""}{"".join(f'<itemref idref="{n[:-6]}"/>' for n, _ in parts)}</spine>
</package>"""
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr(zipfile.ZipInfo("mimetype"), "application/epub+zip")
        z.writestr("META-INF/container.xml", '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>'
                   '<rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
        z.writestr("OEBPS/content.opf", opf)
        z.writestr("OEBPS/style.css", style)
        if cover:
            z.writestr("OEBPS/cover.xhtml", PAGE.format(lang=lang, title=esc(title), extra=' class="cover" epub:type="cover"', body='<div><img src="images/cover.jpg" alt="Cover"/></div>'))
            z.writestr("OEBPS/images/cover.jpg", cover, zipfile.ZIP_STORED)
        z.writestr("OEBPS/nav.xhtml", PAGE.format(lang=lang, title="Contents", extra="", body=f'<nav epub:type="toc" id="toc"><h1>Contents</h1>{"".join(tree)}</nav>'))
        z.writestr("OEBPS/toc.ncx", f'<?xml version="1.0" encoding="utf-8"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head><meta name="dtb:uid" content="{uid}"/></head>'
                   f"<docTitle><text>{esc(title, quote=False)}</text></docTitle><navMap>{''.join(ncx)}</navMap></ncx>")
        for n, body in parts:
            z.writestr(f"OEBPS/{n}", PAGE.format(lang=lang, title=esc(title), extra="", body=body))
        for n, data in pictures.items():
            z.writestr(f"OEBPS/images/{n}", data, zipfile.ZIP_STORED if n.endswith("jpg") else zipfile.ZIP_DEFLATED)

"""AI-08 local, review-only intake. No database, network or model-provider calls."""
from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import os
import re
import stat
import subprocess
import sys
import tempfile
import time
import unicodedata
import zipfile
from dataclasses import asdict, dataclass
from pathlib import Path
from xml.etree import ElementTree as ET

VERSION = "ai08-local-v1"
MAX_INPUT = 25 * 1024 * 1024
MAX_EXPANDED = 64 * 1024 * 1024
MAX_ENTRY = 12 * 1024 * 1024
MAX_ENTRIES = 512
MAX_RATIO = 100
MAX_PAGES = 100
MAX_OCR_PAGES = 10
MAX_PARSE_SECONDS = 180
MAX_TEXT = 500_000
MAX_PIXELS = 12_000_000
MAX_FIELDS = 1000
MAX_SEGMENTS = 1500
MIME = {".pdf": "application/pdf", ".txt": "text/plain",
        ".docx": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        ".png": "image/png", ".jpg": "image/jpeg", ".jpeg": "image/jpeg"}
W = "{http://schemas.openxmlformats.org/wordprocessingml/2006/main}"
DIGITS = str.maketrans("۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩", "01234567890123456789")
MEASURE = re.compile(r"(?<![\w.,٬٫/+-])([0-9۰-۹٠-٩]+(?:[٫.][0-9۰-۹٠-٩]+)?)\s*(متر\s*مربع|سانتی\s*متر|متر|درصد|طبقه|ریال|تومان)(?![\w])")
LEGAL = re.compile(r"(?:ماده|تبصره|بند)\s+[0-9۰-۹٠-٩]+")
CATEGORIES = {"OWNERSHIP": ("سند مالکیت", "پلاک ثبتی"), "CONTRACT": ("قرارداد", "متعهد"),
              "EDUCATION": ("جزوه", "آموزشی", "تمرین"), "LAW": ("قانون", "آیین‌نامه", "مصوبه"),
              "PROPERTY": ("ملک", "مساحت"), "ENGINEERING": ("سازه", "بتن", "نقشه"),
              "FINANCE": ("هزینه", "مبلغ", "تومان")}

class IntakeError(Exception):
    """Fixed non-sensitive error code only."""

@dataclass(frozen=True)
class Page:
    page: int | None
    method: str
    raw: str
    normalized: str
    confidence: float | None
    flags: tuple[str, ...]


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def normalize(raw: str) -> str:
    # Conservative normalization for search only; no speculative glyph repair.
    return unicodedata.normalize("NFC", raw).translate(DIGITS).replace("ي", "ی").replace("ى", "ی").replace("ك", "ک")


def signature(data: bytes, suffix: str) -> None:
    if not data or len(data) > MAX_INPUT or suffix not in MIME:
        raise IntakeError("UNSUPPORTED_OR_SIZE")
    expected = {".pdf": b"%PDF-", ".docx": b"PK\x03\x04", ".png": b"\x89PNG\r\n\x1a\n",
                ".jpg": b"\xff\xd8\xff", ".jpeg": b"\xff\xd8\xff"}
    if suffix in expected and not data.startswith(expected[suffix]):
        raise IntakeError("MIME_SIGNATURE_MISMATCH")
    if suffix == ".txt":
        try:
            text = data.decode("utf-8-sig", errors="strict")
        except UnicodeError:
            raise IntakeError("INVALID_UTF8") from None
        if not text.strip() or any(ord(c) < 32 and c not in "\r\n\t" for c in text):
            raise IntakeError("INVALID_TEXT")


def read_source(path: Path) -> bytes:
    if path.is_symlink() or not path.is_file():
        raise IntakeError("SOURCE_NOT_REGULAR")
    with path.open("rb") as stream:
        if not stat.S_ISREG(os.fstat(stream.fileno()).st_mode):
            raise IntakeError("SOURCE_NOT_REGULAR")
        data = stream.read(MAX_INPUT + 1)
    signature(data, path.suffix.lower())
    return data


def executable(path: str) -> str:
    p = Path(path)
    if not p.is_absolute() or not p.is_file():
        raise IntakeError("LOCAL_EXECUTABLE_REQUIRED")
    return str(p.resolve())


def scan(data: bytes, scanner: str) -> None:
    """ClamAV clamscan-compatible operator-configured executable; only exit 0 accepted."""
    exe = executable(scanner)
    with tempfile.TemporaryDirectory(prefix="sakhtyar-ai08-scan-") as temp:
        sample = Path(temp) / "sample.bin"
        sample.write_bytes(data)
        try:
            r = subprocess.run([exe, "--no-summary", "--alert-exceeds-max=yes", "--", str(sample)], stdin=subprocess.DEVNULL,
                               stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=60, check=False)
        except (OSError, subprocess.TimeoutExpired):
            raise IntakeError("QUARANTINE_SCANNER_UNAVAILABLE") from None
        if r.returncode != 0:
            raise IntakeError("QUARANTINE_MALWARE_OR_SCAN_FAILURE")


def office_parts(data: bytes) -> dict[str, bytes]:
    """Read bounded OOXML members in memory; never extract archive to filesystem."""
    result = {}
    seen = set()
    total = 0
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            infos = archive.infolist()
            if not 1 <= len(infos) <= MAX_ENTRIES:
                raise IntakeError("ARCHIVE_ENTRY_LIMIT")
            for entry in infos:
                name = entry.filename
                parts = name.rstrip("/").split("/")
                mode = entry.external_attr >> 16
                if (not name or name.startswith("/") or "\\" in name or ":" in name
                    or any(p in ("", ".", "..") for p in parts) or any(ord(c) < 32 for c in name)
                    or entry.orig_filename != name or name.casefold() in seen
                    or stat.S_ISLNK(mode) or entry.flag_bits & 1
                    or (stat.S_IFMT(mode) not in (0, stat.S_IFREG, stat.S_IFDIR))):
                    raise IntakeError("UNSAFE_ARCHIVE_MEMBER")
                seen.add(name.casefold())
                if any(x in name.casefold() for x in ("vbaproject", "activex/", "embeddings/", "altchunk")):
                    raise IntakeError("ACTIVE_OFFICE_CONTENT")
                if entry.file_size > MAX_ENTRY or entry.file_size > MAX_RATIO * max(1, entry.compress_size):
                    raise IntakeError("ARCHIVE_EXPANSION_LIMIT")
                total += entry.file_size
                if total > MAX_EXPANDED:
                    raise IntakeError("ARCHIVE_EXPANSION_LIMIT")
                if entry.is_dir():
                    continue
                with archive.open(entry) as stream:
                    content = stream.read(MAX_ENTRY + 1)
                if len(content) != entry.file_size:
                    raise IntakeError("ARCHIVE_SIZE_MISMATCH")
                if name.lower().endswith((".xml", ".rels")):
                    # Reject non-UTF8 XML and all DTDs/entities, including UTF16 obfuscation.
                    xml = content.decode("utf-8-sig", errors="strict")
                    if "\x00" in xml or re.search(r"<!\s*(?:DOCTYPE|ENTITY)", xml, re.I):
                        raise IntakeError("UNSAFE_XML")
                    root = ET.fromstring(xml)
                    if name.lower().endswith(".rels") and any(e.get("TargetMode", "").lower() == "external" for e in root.iter()):
                        raise IntakeError("EXTERNAL_OFFICE_RELATIONSHIP")
                    if name in ("[Content_Types].xml", "word/document.xml"):
                        result[name] = content
    except (zipfile.BadZipFile, RuntimeError, NotImplementedError, UnicodeError, ET.ParseError, OSError):
        raise IntakeError("INVALID_OFFICE_ARCHIVE") from None
    if not {"[Content_Types].xml", "word/document.xml"} <= result.keys():
        raise IntakeError("NOT_DOCX")
    types = ET.fromstring(result["[Content_Types].xml"])
    if not any(x.get("PartName") == "/word/document.xml" and x.get("ContentType") == "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml" for x in types):
        raise IntakeError("NOT_DOCX")
    return result


def make_page(number, method, raw, confidence=None, flags=()):
    if len(raw) > MAX_TEXT:
        raise IntakeError("TEXT_LIMIT")
    if "\x00" in raw:
        raise IntakeError("INVALID_EXTRACTED_TEXT")
    return Page(number, method, raw, normalize(raw), confidence, tuple(flags))


def ocr(image: bytes, engine: str | None, number: int | None) -> Page:
    if not engine:
        return make_page(number, "OCR_REQUIRED", "", flags=("MANUAL_REVIEW",))
    try:
        exe = executable(engine)
        with tempfile.TemporaryDirectory(prefix="sakhtyar-ai08-ocr-") as temp:
            p = Path(temp) / "page.png"
            p.write_bytes(image)
            result = subprocess.run([exe, str(p), "stdout", "-l", "fas+eng", "--psm", "6", "tsv"],
                                    stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                    timeout=25, check=False)
            if result.returncode or len(result.stdout) > 4_000_000:
                raise IntakeError("OCR_FAILED")
            words, scores, last = [], [], None
            for row in csv.DictReader(io.StringIO(result.stdout.decode("utf-8")), delimiter="\t"):
                if row.get("level") != "5" or not row.get("text", "").strip():
                    continue
                score = float(row["conf"])
                if not 0 <= score <= 100:
                    continue
                line = tuple(row[k] for k in ("block_num", "par_num", "line_num"))
                if words and line != last:
                    words.append("\n")
                elif words:
                    words.append(" ")
                words.append(row["text"])
                scores.append(score)
                last = line
            if not scores:
                raise IntakeError("OCR_EMPTY")
            return make_page(number, "OCR", "".join(words), round(sum(scores) / len(scores) / 100, 4), ("MANUAL_REVIEW", "OCR_UNVERIFIED"))
    except (OSError, ValueError, KeyError, IntakeError, subprocess.TimeoutExpired):
        return make_page(number, "OCR_FAILED", "", flags=("MANUAL_REVIEW",))


def parse(data: bytes, suffix: str, engine: str | None = None) -> list[Page]:
    signature(data, suffix)
    if suffix == ".txt":
        return [make_page(1, "UTF8_TEXT", data.decode("utf-8-sig"), flags=("LOGICAL_PAGE",))]
    if suffix == ".docx":
        root = ET.fromstring(office_parts(data)["word/document.xml"])
        if root.tag != W + "document":
            raise IntakeError("NOT_DOCX")
        paragraphs = ["".join(t.text or "" for t in p.iter(W+"t")) for p in root.iter(W+"p")]
        return [make_page(None, "DOCX_TEXT", "\n".join(paragraphs), flags=("PAGINATION_UNKNOWN", "MANUAL_REVIEW", "LAYOUT_NOT_PRESERVED"))]
    if suffix in (".png", ".jpg", ".jpeg"):
        from PIL import Image
        try:
            with Image.open(io.BytesIO(data)) as image:
                if image.width * image.height > MAX_PIXELS or getattr(image, "n_frames", 1) != 1:
                    raise IntakeError("IMAGE_LIMIT")
                if image.format != ("PNG" if suffix == ".png" else "JPEG"):
                    raise IntakeError("MIME_SIGNATURE_MISMATCH")
                out = io.BytesIO()
                image.convert("RGB").save(out, format="PNG")
            return [ocr(out.getvalue(), engine, 1)]
        except (OSError, ValueError, Image.DecompressionBombError):
            raise IntakeError("INVALID_IMAGE") from None
    import pymupdf
    pages = []
    started = time.monotonic()
    ocr_attempts = 0
    with pymupdf.open(stream=data, filetype="pdf") as doc:
        if doc.needs_pass or not 1 <= doc.page_count <= MAX_PAGES or doc.embfile_count():
            raise IntakeError("PDF_ENCRYPTED_EMBEDDED_OR_PAGE_LIMIT")
        for i, page in enumerate(doc, 1):
            if time.monotonic() - started > MAX_PARSE_SECONDS:
                raise IntakeError("PARSE_DEADLINE")
            raw = page.get_text("text")
            if len(raw.strip()) >= 12 and "\ufffd" not in raw and not any(unicodedata.category(c) == "Co" for c in raw):
                pages.append(make_page(i, "PDF_NATIVE", raw, flags=("LAYOUT_REVIEW",)))
            elif engine:
                if ocr_attempts >= MAX_OCR_PAGES:
                    pages.append(make_page(i, "OCR_REQUIRED", "", flags=("OCR_PAGE_LIMIT", "MANUAL_REVIEW")))
                    continue
                ocr_attempts += 1
                if page.rect.width * page.rect.height * 4 > MAX_PIXELS:
                    pages.append(make_page(i, "OCR_FAILED", "", flags=("IMAGE_LIMIT", "MANUAL_REVIEW")))
                else:
                    pix = page.get_pixmap(matrix=pymupdf.Matrix(2, 2), alpha=False)
                    pages.append(ocr(pix.tobytes("png"), engine, i))
            else:
                pages.append(make_page(i, "OCR_REQUIRED", raw, flags=("MANUAL_REVIEW",)))
            if sum(len(p.raw) for p in pages) > MAX_TEXT:
                raise IntakeError("TEXT_LIMIT")
    return pages


def draft(data: bytes, suffix: str, pages: list[Page]) -> dict:
    fields, refs = [], []
    for p in pages:
        for pattern, output in ((MEASURE, fields), (LEGAL, refs)):
            for match in pattern.finditer(p.raw):
                if len(fields) + len(refs) >= MAX_FIELDS:
                    raise IntakeError("FIELD_LIMIT")
                e = {"page": p.page, "start": match.start(), "end": match.end(), "quote": match.group(),
                     "method": p.method, "status": "PROPOSED"}
                if pattern is MEASURE:
                    e.update(value=match.group(1).translate(DIGITS).replace("٫", "."), unit=match.group(2))
                output.append(e)
    normalized = "\n".join(p.normalized for p in pages)
    suggestions = [key for key, terms in CATEGORIES.items() if any(term in normalized for term in terms)]
    return {"schema": VERSION, "source_sha256": digest(data), "mime": MIME[suffix], "status": "HUMAN_REVIEW_REQUIRED",
            "verified": False, "category": None, "category_suggestions": suggestions,
            "owner": None, "date": None, "pages": [asdict(p) for p in pages], "measurements": fields, "references": refs}


def json_bytes(obj) -> bytes:
    return json.dumps(obj, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")


def bundle(result: dict, title: str, reference: str, category: str) -> bytes:
    """Existing KnowledgeAiImportService contract. Only public, native PDF passages.
    No inferred rules, no OCR or fabricated DOCX page numbers, no publication.
    """
    if category not in ("UNCLASSIFIED", "EDUCATION", "TECHNICAL", "REFERENCE", "OTHER", "LAW"):
        raise IntakeError("INVALID_CATEGORY")
    if not title.strip() or not reference.strip() or len(title) > 700 or len(reference) > 1800 or "\x00" in title+reference:
        raise IntakeError("INVALID_PUBLIC_SOURCE_METADATA")
    if result["mime"] != MIME[".pdf"] or any(p["method"] != "PDF_NATIVE" for p in result["pages"]):
        raise IntakeError("PUBLIC_BUNDLE_REQUIRES_NATIVE_PDF_ALL_PAGES")
    key = "doc-" + result["source_sha256"]
    segments = []
    for p in result["pages"]:
        for block in re.split(r"\n[ \t]*\n", p["raw"]):
            text = block.strip()
            if len(text) < 12:
                continue
            if len(text.encode("utf-16-le")) // 2 > 20000:
                raise IntakeError("PASSAGE_LIMIT_MANUAL_SPLIT")
            if len(segments) >= MAX_SEGMENTS:
                raise IntakeError("SEGMENT_LIMIT")
            label = LEGAL.match(text)
            segments.append({"doc_key": key, "item_key": f"seg-{p['page']}-{len(segments)+1}",
                             "segment_type": "PASSAGE", "article_label": label.group() if label else None,
                             "full_text": text, "evidence_quote": text[:min(1500, len(text))].rstrip(),
                             "page_from": p["page"], "page_to": p["page"]})
    if not segments:
        raise IntakeError("NO_REVIEWABLE_PASSAGES")
    files = {"manifest.json": json_bytes({"schema_version":"sakhtyar-ai-knowledge-v1", "instruction_version": VERSION,
              "source_ai":"LOCAL_DETERMINISTIC", "language":"fa", "review_policy":"HUMAN_REQUIRED"}),
             "documents.jsonl": json_bytes({"doc_key":key,"title":title,"category":category,"source_reference":reference,
                  "authority":None,"source_sha256":result["source_sha256"]})+b"\n", "rules.jsonl": b"",
             "legal_segments.jsonl": b"".join(json_bytes(s)+b"\n" for s in segments)}
    if any(len(x)>6*1024*1024 for x in files.values()) or sum(map(len,files.values()))>16*1024*1024:
        raise IntakeError("IMPORT_BUNDLE_LIMIT")
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", compression=zipfile.ZIP_DEFLATED) as z:
        for name, value in files.items():
            info = zipfile.ZipInfo(name, (1980,1,1,0,0,0))
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, value)
    return out.getvalue()


def write_once(path: Path, data: bytes) -> None:
    # Atomic create without overwrite; require a private, operator-controlled directory.
    with tempfile.TemporaryDirectory(prefix=".ai08-", dir=path.parent) as temp:
        temp_path = Path(temp) / "result"
        with temp_path.open("xb") as stream:
            stream.write(data)
            stream.flush()
            os.fsync(stream.fileno())
        try:
            os.link(temp_path, path)
        except FileExistsError:
            if path.is_symlink() or not path.is_file() or path.stat().st_size != len(data) or path.read_bytes() != data:
                raise IntakeError("OUTPUT_CONFLICT") from None


def main() -> int:
    p = argparse.ArgumentParser(description="Local document review draft; trusted operator only")
    p.add_argument("source", type=Path)
    p.add_argument("--scanner", required=True, help="Absolute path to approved clamscan executable")
    p.add_argument("--expected-sha256", help="Optional independently recorded source SHA-256")
    p.add_argument("--ocr", help="Absolute path to local Tesseract with fas+eng")
    p.add_argument("--output", type=Path, required=True, help="Existing private operator-controlled directory")
    p.add_argument("--public-source", action="store_true", help="Attest public, nonconfidential, non-case source; enables manual review ZIP")
    p.add_argument("--title", default="")
    p.add_argument("--reference", default="")
    p.add_argument("--category", default="UNCLASSIFIED")
    a = p.parse_args()
    try:
        if not a.output.is_dir() or a.output.is_symlink():
            raise IntakeError("PRIVATE_OUTPUT_DIRECTORY_REQUIRED")
        data = read_source(a.source)
        if a.expected_sha256 and (not re.fullmatch(r"[0-9a-fA-F]{64}", a.expected_sha256) or digest(data) != a.expected_sha256.lower()):
            raise IntakeError("SOURCE_CHECKSUM_MISMATCH")
        print("[1/4] Source signature and size checked", flush=True)
        scan(data, a.scanner)
        print("[2/4] Local scanner returned clean", flush=True)
        result = draft(data, a.source.suffix.lower(), parse(data, a.source.suffix.lower(), a.ocr))
        print("[3/4] Review draft assembled", flush=True)
        payload = json_bytes(result)
        name = VERSION + "-" + digest(payload)
        archive = bundle(result, a.title, a.reference, a.category) if a.public_source else None
        write_once(a.output / (name+".json"), payload)
        if archive is not None:
            write_once(a.output / (VERSION+"-"+digest(archive)+".zip"), archive)
        print("[4/4] Local review artifacts ready; no import or publication performed", flush=True)
        return 0
    except IntakeError as exc:
        print("[BLOCKED] " + str(exc), file=sys.stderr)
        return 2
    except Exception:
        print("[FAILED] DOCUMENT_PROCESSING_FAILED", file=sys.stderr)
        return 3

if __name__ == "__main__":
    raise SystemExit(main())

"""Bounded local worker for AI-08. All extracted values are review proposals, never facts."""
from __future__ import annotations

import argparse
import base64
import io
import re
import sys
import time
from pathlib import Path
from xml.etree import ElementTree as ET

# Java invokes this exact file with -I -B; resolve only the trusted sibling module.
if __package__ in (None, ""):
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import document_intelligence as core
else:
    from . import document_intelligence as core

VERSION = "ai08-review-v2"
MAX_OUTPUT = 4 * 1024 * 1024
MAX_LAYOUT_BLOCKS = 600
MAX_TABLE_CELLS = 1200
MAX_ADDITIONAL_TEXT = 100_000
MAX_CONTRACT_FINDINGS = 200
CONTRACT_TOPICS = {
    "OBLIGATION": ("متعهد", "تعهد", "موظف", "مکلف"),
    "GUARANTEE": ("تضمین", "ضمانت", "وجه التزام", "وجه‌التزام"),
    "PAYMENT": ("پرداخت", "مبلغ", "اقساط"),
    "TERM": ("مدت قرارداد", "مهلت", "تاریخ تحویل"),
    "TERMINATION": ("فسخ", "انفساخ", "خاتمه"),
    "DISPUTE": ("حل اختلاف", "داوری", "مرجع صالح"),
}
DATE = re.compile(r"(?<![\w/\-])([۱۲۳۴۵۶۷۸۹۰١٢٣٤٥٦٧٨٩٠0-9]{4})[/\-]([۱۲۳۴۵۶۷۸۹۰١٢٣٤٥٦٧٨٩٠0-9]{1,2})[/\-]([۱۲۳۴۵۶۷۸۹۰١٢٣٤٥٦٧٨٩٠0-9]{1,2})(?![\w/\-])")
REGISTRATION = re.compile(r"پلاک\s+ثبتی\s*[:：]?\s*([۰-۹٠-٩0-9]+(?:\s*[/\-]\s*[۰-۹٠-٩0-9]+)?)")


def evidence(page, start, end, kind):
    return {"kind": kind, "page": page.page, "start": start, "end": end,
            "quote": page.raw[start:end], "method": page.method,
            "status": "PROPOSED", "confidence": page.confidence}


def proposals(pages, contract: bool):
    fields, clauses = [], []
    found = set()
    for p in pages:
        for pattern, kind in ((DATE, "DATE_LITERAL"), (REGISTRATION, "REGISTRATION_LITERAL")):
            for m in pattern.finditer(p.raw):
                if len(fields) >= core.MAX_FIELDS:
                    raise core.IntakeError("FIELD_LIMIT")
                item = evidence(p, m.start(), m.end(), kind)
                item.update(value=m.group(0), calendar=None, verified=False)
                fields.append(item)
        if not contract:
            continue
        for m in re.finditer(r"[^\n]+", p.raw):
            # Keep source offsets and exact quotes; do not generate or infer contractual obligations.
            if len(m.group()) > 2000:
                continue
            normalized = core.normalize(m.group())
            for topic, terms in CONTRACT_TOPICS.items():
                if any(term in normalized for term in terms):
                    if len(clauses) >= MAX_CONTRACT_FINDINGS:
                        raise core.IntakeError("CONTRACT_FINDING_LIMIT")
                    clauses.append(evidence(p, m.start(), m.end(), topic))
                    found.add(topic)
    return fields, clauses, sorted(set(CONTRACT_TOPICS) - found) if contract else []


def layout(data, suffix, pages, *, include_tables=True):
    blocks, tables = [], []
    cells = text_chars = 0
    start = time.monotonic()
    def add_table(page, rows):
        nonlocal cells, text_chars
        rows = [[str(c or "") for c in row] for row in rows]
        cells += sum(len(r) for r in rows)
        text_chars += sum(len(c) for r in rows for c in r)
        if cells > MAX_TABLE_CELLS or text_chars > MAX_ADDITIONAL_TEXT:
            raise core.IntakeError("LAYOUT_LIMIT")
        tables.append({"page": page, "rows": rows, "status": "UNVERIFIED_LAYOUT"})
    if suffix == ".docx" and include_tables:
        root = ET.fromstring(core.office_parts(data)["word/document.xml"])
        for tbl in root.iter(core.W+"tbl"):
            rows = []
            for row in tbl.findall(core.W+"tr"):
                rows.append(["\n".join("".join(t.text or "" for t in p.iter(core.W+"t"))
                            for p in c.findall(core.W+"p")) for c in row.findall(core.W+"tc")])
            add_table(None, rows)
    if suffix == ".pdf":
        import pymupdf
        with pymupdf.open(stream=data, filetype="pdf") as doc:
            for index, p in enumerate(doc):
                if time.monotonic() - start > 45:
                    raise core.IntakeError("LAYOUT_DEADLINE")
                if pages[index].method != "PDF_NATIVE":
                    continue
                for b in p.get_text("blocks"):
                    if b[6] != 0:
                        continue
                    text = b[4]
                    text_chars += len(text)
                    if len(blocks) >= MAX_LAYOUT_BLOCKS or text_chars > MAX_ADDITIONAL_TEXT:
                        raise core.IntakeError("LAYOUT_LIMIT")
                    offset = pages[index].raw.find(text)
                    blocks.append({"page": index+1, "bbox": [round(float(v), 3) for v in b[:4]],
                                   "text": text, "start": offset if offset >= 0 else None,
                                   "end": offset+len(text) if offset >= 0 else None,
                                   "status": "UNVERIFIED_LAYOUT"})
                if include_tables:
                    for table in p.find_tables().tables:
                        if table.row_count * table.col_count + cells > MAX_TABLE_CELLS:
                            raise core.IntakeError("LAYOUT_LIMIT")
                        add_table(index+1, table.extract())
    return blocks, tables


def previews(data, suffix):
    """Only rasterized JPEGs from the actual source; bounded, no active PDF content."""
    from PIL import Image
    result = []
    def add(image, number):
        image = image.convert("RGB")
        image.thumbnail((720, 1000))
        out = io.BytesIO(); image.save(out, format="JPEG", quality=68, optimize=True)
        content = out.getvalue()
        if len(content) <= 100_000:
            result.append({"page": number, "media_type": "image/jpeg", "base64": base64.b64encode(content).decode("ascii")})
    if suffix == ".pdf":
        import pymupdf
        with pymupdf.open(stream=data, filetype="pdf") as doc:
            for i in range(min(doc.page_count, 8)):
                p=doc[i];scale=min(720/max(1,p.rect.width),1000/max(1,p.rect.height),2)
                pix=p.get_pixmap(matrix=pymupdf.Matrix(scale,scale),alpha=False)
                if pix.width*pix.height<=720_000:
                    with Image.open(io.BytesIO(pix.tobytes("png"))) as img:add(img,i+1)
    elif suffix in (".png", ".jpg", ".jpeg"):
        with Image.open(io.BytesIO(data)) as img:add(img,1)
    return result


def build(data, suffix, ocr=None):
    pages = core.parse(data, suffix, ocr)
    result = core.draft(data, suffix, pages)
    fields, clauses, not_detected = proposals(pages, "CONTRACT" in result["category_suggestions"])
    result.update(worker_version=VERSION, typed_fields=fields, contract_candidates=clauses,
                  contract_topics_not_detected=not_detected,
                  legal_conclusion=None, authenticity=None, publication_allowed=False,
                  vision_status="UNSUPPORTED_BY_CURRENT_CENTRAL_PORT")
    try:
        blocks, tables = layout(data, suffix, pages)
        result.update(layout_blocks=blocks, tables=tables, layout_status="HUMAN_REVIEW_REQUIRED")
    except Exception:
        # Failure must not invent table contents or erase original page evidence.
        result.update(layout_blocks=[], tables=[], layout_status="MANUAL_LAYOUT_REVIEW_REQUIRED")
    try: result["page_previews"] = previews(data, suffix)
    except Exception: result["page_previews"] = []
    return result


def main():
    p = argparse.ArgumentParser(description="Isolated local case document worker")
    p.add_argument("--source", type=Path, required=True)
    p.add_argument("--sha256", required=True)
    p.add_argument("--scanner", required=True)
    p.add_argument("--ocr")
    p.add_argument("--result", type=Path, required=True)
    a = p.parse_args()
    try:
        data = core.read_source(a.source)
        if core.digest(data) != a.sha256:
            raise core.IntakeError("SOURCE_CHECKSUM_MISMATCH")
        core.scan(data, a.scanner)
        result = build(data, a.source.suffix.lower(), a.ocr)
        encoded = core.json_bytes(result)
        if len(encoded) > MAX_OUTPUT:
            raise core.IntakeError("RESULT_LIMIT")
        # The caller provides a new private job directory. No output overwrite.
        core.write_once(a.result, encoded)
        return 0
    except core.IntakeError:
        return 2
    except Exception:
        return 3

if __name__ == "__main__":
    raise SystemExit(main())

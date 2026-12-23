import hashlib
import io
import re
import unicodedata
import zipfile
from pathlib import PurePosixPath

from defusedxml import ElementTree as ET
from pypdf import PdfReader

from cskb_ai.core.errors import ServiceError

MAX_SOURCE = 20 * 1024 * 1024
MAX_TEXT = 5 * 1024 * 1024
NS = {"w": "http://schemas.openxmlformats.org/wordprocessingml/2006/main"}


def clean(text):
    text = unicodedata.normalize("NFC", text.replace("\r\n", "\n").replace("\r", "\n"))
    if any(ord(c) < 32 and c not in "\t\n" for c in text):
        raise ServiceError("BINARY_CONTENT")
    return text


def parse_document(data: bytes, media_type: str | None = None, file_name: str = ""):
    if not data or len(data) > MAX_SOURCE:
        raise ServiceError("SOURCE_SIZE_LIMIT" if data else "EMPTY_SOURCE")
    blocks, warnings, page_count = [], [], None
    text_bytes = 0

    def add(text, kind="PARAGRAPH", heading=(), page=None, **location):
        nonlocal text_bytes
        text = clean(text).strip()
        if text:
            blocks.append({"text": text, "blockType": kind, "headingPath": list(heading),
                           "page": page, "sourceLocation": location,
                           "sourceQuality": "TABLE_DEGRADED" if location.get("degraded") else "NORMAL"})
            text_bytes += len(text.encode("utf-8"))
            if text_bytes > MAX_TEXT:
                raise ServiceError("NORMALIZED_TEXT_LIMIT")

    is_pdf = data.startswith(b"%PDF-")
    is_zip = data.startswith(b"PK\x03\x04")
    if file_name.lower().endswith((".docm", ".dotm")):
        raise ServiceError("MACRO_DOCUMENT_UNSUPPORTED")
    if media_type == "application/pdf" and not is_pdf:
        raise ServiceError("FILE_TYPE_MISMATCH")
    if media_type == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" and not is_zip:
        raise ServiceError("FILE_TYPE_MISMATCH")
    if is_pdf:
        try:
            reader = PdfReader(io.BytesIO(data), strict=True)
            if reader.is_encrypted:
                raise ServiceError("ENCRYPTED_DOCUMENT_UNSUPPORTED")
            page_count = len(reader.pages)
            if page_count > 500:
                raise ServiceError("PAGE_LIMIT")
            if reader.trailer.get("/Root", {}).get("/OpenAction"):
                raise ServiceError("ACTIVE_DOCUMENT_UNSUPPORTED")
            for number, page in enumerate(reader.pages, 1):
                for annotation in page.get("/Annots", []):
                    action = annotation.get_object().get("/A")
                    if action and action.get("/S") in {"/JavaScript", "/Launch", "/GoToR", "/URI"}:
                        raise ServiceError("EXTERNAL_RESOURCE_UNSUPPORTED")
                text = page.extract_text() or ""
                if not text.strip():
                    raise ServiceError("UNSUPPORTED_SCAN")
                if len(text.strip()) < 30:
                    warnings.append("LOW_TEXT")
                add(text, page=number, physicalPage=number)
                if len(text.strip()) < 30:
                    blocks[-1]["sourceQuality"] = "LOW_TEXT"
        except ServiceError:
            raise
        except Exception:
            raise ServiceError("MALFORMED_PDF") from None
    elif is_zip:
        try:
            with zipfile.ZipFile(io.BytesIO(data)) as archive:
                infos = archive.infolist()
                if len(infos) > 4096 or sum(i.file_size for i in infos) > 100 * 1024 * 1024:
                    raise ServiceError("ARCHIVE_EXPANSION_LIMIT")
                for info in infos:
                    name = info.filename
                    path = PurePosixPath(name)
                    if path.is_absolute() or ".." in path.parts or "\\" in name or ":" in name:
                        raise ServiceError("ARCHIVE_PATH_TRAVERSAL")
                    if info.flag_bits & 1 or (info.external_attr >> 16) & 0o170000 == 0o120000:
                        raise ServiceError("ARCHIVE_ENTRY_UNSUPPORTED")
                    if info.file_size / max(1, info.compress_size) > 100:
                        raise ServiceError("ARCHIVE_COMPRESSION_LIMIT")
                    if any(marker in name.lower() for marker in ("vba", "activex", "embeddings/")):
                        raise ServiceError("ACTIVE_DOCUMENT_UNSUPPORTED")
                    if name.endswith(".rels"):
                        rels = ET.fromstring(archive.read(info))
                        if any(r.get("TargetMode") == "External" for r in rels):
                            raise ServiceError("EXTERNAL_RESOURCE_UNSUPPORTED")
                if len({i.filename for i in infos}) != len(infos):
                    raise ServiceError("DUPLICATE_ARCHIVE_ENTRY")
                if "word/document.xml" not in archive.namelist() or "[Content_Types].xml" not in archive.namelist():
                    raise ServiceError("FILE_TYPE_MISMATCH")
                if b"macroEnabled" in archive.read("[Content_Types].xml"):
                    raise ServiceError("MACRO_DOCUMENT_UNSUPPORTED")
                root = ET.fromstring(archive.read("word/document.xml"))
                headings = []
                paragraph = 0
                for element in root.find("w:body", NS):
                    if element.tag == "{" + NS["w"] + "}p":
                        paragraph += 1
                        text = "".join(t.text or "" for t in element.findall(".//w:t", NS))
                        style = element.find("w:pPr/w:pStyle", NS)
                        match = re.search(r"(?:Heading|标题)\s*([1-9])", style.get("{" + NS["w"] + "}val", ""), re.I) if style is not None else None
                        if match:
                            level = int(match[1]); headings = headings[:level - 1] + [text[:255]]
                        add(text, "HEADING" if match else "PARAGRAPH", headings, paragraph=paragraph)
                    elif element.tag == "{" + NS["w"] + "}tbl":
                        rows = element.findall("w:tr", NS)
                        header = None
                        degraded = bool(element.findall(".//w:vMerge", NS) or element.findall(".//w:gridSpan", NS))
                        for row_number, row in enumerate(rows):
                            cells = [" ".join(t.text or "" for t in c.findall(".//w:t", NS)) for c in row.findall("w:tc", NS)]
                            line = " | ".join(cells)
                            if header is None:
                                header = line
                            add(line if row_number == 0 else header + "\n" + line, "TABLE", headings,
                                tableRowStart=row_number, tableRowEnd=row_number, degraded=degraded)
                        if degraded:
                            warnings.append("TABLE_DEGRADED")
        except ServiceError:
            raise
        except Exception:
            raise ServiceError("MALFORMED_DOCX") from None
    else:
        if media_type and media_type not in {"text/plain", "text/markdown", "application/octet-stream"}:
            raise ServiceError("UNSUPPORTED_FILE_TYPE")
        try:
            encoding = "utf-16" if data.startswith((b"\xff\xfe", b"\xfe\xff")) else "utf-8-sig"
            text = clean(data.decode(encoding, errors="strict"))
        except UnicodeError:
            raise ServiceError("INVALID_TEXT_ENCODING") from None
        if len(text.encode()) > MAX_TEXT:
            raise ServiceError("NORMALIZED_TEXT_LIMIT")
        markdown = media_type == "text/markdown" or file_name.lower().endswith(".md") or bool(re.search(r"^#{1,6} ", text, re.M))
        headings, code, pending, start_line = [], False, [], 1

        def flush(end_line):
            nonlocal pending
            if pending:
                kind = "CODE" if code else "LIST" if markdown and re.match(r"^\s*(?:[-*+] |\d+[.)] )", pending[0]) else "PARAGRAPH"
                add("\n".join(pending), kind, headings,
                    lineStart=start_line, lineEnd=end_line)
                pending = []

        for number, line in enumerate(text.splitlines(), 1):
            match = re.match(r"^(#{1,6})\s+(.+)$", line) if markdown and not code else None
            if markdown and line.startswith(("```", "~~~")):
                flush(number - 1);code = not code;start_line = number
                continue
            if match:
                flush(number - 1);headings = headings[:len(match[1]) - 1] + [match[2][:255]]
                add(line, "HEADING", headings, lineStart=number, lineEnd=number)
            elif not line.strip() and not code:
                flush(number - 1)
            else:
                if not pending:
                    start_line = number
                pending.append(line)
        flush(len(text.splitlines()))
    if not blocks:
        raise ServiceError("EMPTY_SOURCE")
    normalized, cursor = [], 0
    for block in blocks:
        block["charStart"] = cursor
        cursor += len(block["text"])
        block["charEnd"] = cursor
        normalized.append(block["text"])
        cursor += 2
    value = "\n\n".join(normalized)
    if len(value.encode()) > MAX_TEXT:
        raise ServiceError("NORMALIZED_TEXT_LIMIT")
    return {"text": value, "blocks": blocks, "sourceSha256": hashlib.sha256(data).hexdigest(),
            "sourceBytes": len(data), "pageCount": page_count, "warnings": sorted(set(warnings))}

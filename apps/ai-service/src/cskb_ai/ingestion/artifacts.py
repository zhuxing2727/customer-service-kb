import hashlib
import json
import re

from cskb_ai.core import contracts
from cskb_ai.core.errors import ServiceError


def digest(data):
    return hashlib.sha256(data if isinstance(data, (bytes, bytearray, memoryview)) else data.encode("utf-8")).hexdigest()


def encoded(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")


def token_bound(text):
    """UTF-8 byte count: conservative upper bound for byte-backed model tokenizers."""
    return len(text.encode("utf-8"))


def split_document(document, target=500, maximum=800, overlap=80):
    if not 0 <= overlap < target <= maximum <= 800:
        raise ServiceError("INVALID_CHUNK_PROFILE")
    text, pieces = document["text"], []
    for block in document["blocks"]:
        start, end = block["charStart"], block["charEnd"]
        while start < end:
            stop = start
            budget = 0
            while stop < end and budget + token_bound(text[stop]) <= maximum:
                budget += token_bound(text[stop]);stop += 1
                if budget >= target and text[stop - 1] in "\n。！？.!?;；":
                    break
            if stop < end:
                boundaries = list(re.finditer(r"[\n。！？.!?;；]", text[start:stop]))
                if boundaries and boundaries[-1].end() > (stop - start) // 2:
                    stop = start + boundaries[-1].end()
            if stop <= start:
                raise ServiceError("CHUNK_SPLIT_FAILED")
            piece = {**block, "charStart": start, "charEnd": stop, "text": text[start:stop]}
            if (pieces and pieces[-1]["headingPath"] == piece["headingPath"]
                    and pieces[-1]["page"] == piece["page"]
                    and pieces[-1]["blockType"] == piece["blockType"]
                    and piece["blockType"] not in {"TABLE", "HEADING", "CODE"}
                    and pieces[-1]["charEnd"] <= start
                    and token_bound(text[pieces[-1]["charStart"]:stop]) <= target):
                pieces[-1]["charEnd"] = stop
                pieces[-1]["text"] = text[pieces[-1]["charStart"]:stop]
                pieces[-1]["sourceLocations"].append(block["sourceLocation"])
            else:
                piece["sourceLocations"] = [block["sourceLocation"]]
                pieces.append(piece)
            if len(pieces) > 2000:
                raise ServiceError("CHUNK_COUNT_LIMIT")
            if stop == end:
                break
            next_start, size = stop, 0
            while next_start > start + 1 and size + token_bound(text[next_start - 1]) <= overlap:
                next_start -= 1;size += token_bound(text[next_start])
            start = next_start
    if not pieces:
        raise ServiceError("EMPTY_SOURCE")
    return pieces


def assign_chunks(pieces, identifiers, work):
    if len(pieces) != len(identifiers) or len(set(identifiers)) != len(identifiers):
        raise ServiceError("INVALID_CHUNK_ALLOCATION")
    chunks = []
    for ordinal, (piece, identifier) in enumerate(zip(pieces, identifiers, strict=True)):
        location = piece["sourceLocation"]
        anchor = {"schemaVersion": 1, "kind": "PDF_PAGE" if piece["page"] else
                  "TABLE_ROWS" if piece["blockType"] == "TABLE" else
                  "DOCX_HEADING" if "paragraph" in location else "TEXT_RANGE",
                  "startChar": piece["charStart"], "endChar": piece["charEnd"],
                  "pageStart": piece["page"], "pageEnd": piece["page"],
                  "headingPath": piece["headingPath"][:16], "blockType": piece["blockType"],
                  "tableRowStart": location.get("tableRowStart"), "tableRowEnd": location.get("tableRowEnd")}
        chunk = {key: work[key] for key in ("tenantId", "kbId", "documentId", "versionId", "manifestId")}
        chunk.update(schemaVersion=1, chunkId=identifier, chunkOrdinal=ordinal,
                     content=piece["text"], contentSha256=digest(piece["text"]),
                     tokenCount=token_bound(piece["text"]), charStart=piece["charStart"],
                     charEnd=piece["charEnd"], pageStart=piece["page"], pageEnd=piece["page"],
                     headingPath=" / ".join(piece["headingPath"])[:1024] or None,
                     blockType=piece["blockType"], anchor=anchor, sourceQuality=piece["sourceQuality"])
        contracts.artifact("chunk", chunk)
        if len(chunk["content"].encode()) > 16384:
            raise ServiceError("CHUNK_BYTE_LIMIT")
        chunks.append(chunk)
    return chunks


async def persist_artifacts(store, document, chunks, work, job, created_at):
    prefix = f"artifacts/{work['tenantId']}/{work['versionId']}/{work['manifestId']}/"
    if work["artifactsWriteScope"].rstrip("/") + "/" != prefix:
        raise ServiceError("ARTIFACT_SCOPE_MISMATCH", 403)
    normalized = encoded({"schemaVersion": 1, "text": document["text"], "blocks": document["blocks"]})
    await store.put_immutable(prefix + "normalized", normalized, "application/json")
    files = []
    for offset in range(0, len(chunks), 100):
        group = chunks[offset:offset + 100]
        blob = b"".join(encoded(chunk) + b"\n" for chunk in group)
        reference = await store.put_immutable(prefix + f"chunks/{offset // 100:04d}.ndjson", blob, "application/x-ndjson")
        files.append({"objectKey": reference["objectKey"], "sha256": digest(blob), "chunkCount": len(group)})
    manifest = {key: work[key] for key in ("tenantId", "kbId", "documentId", "versionId", "manifestId", "parserSignature", "chunkSignature")}
    manifest.update(schemaVersion=1, jobId=job["jobId"], attempt=job["attempt"], fencingToken=job["fencingToken"],
                    sourceSha256=document["sourceSha256"], contentSignature=digest(encoded({
                        "source": document["sourceSha256"], "parser": work["parserSignature"],
                        "chunk": work["chunkSignature"], "contents": [c["contentSha256"] for c in chunks]})),
                    chunkCount=len(chunks), chunkFiles=files,
                    normalizedTextSha256=digest(document["text"]), createdAt=created_at,
                    processingStats={"sourceBytes": document["sourceBytes"], "normalizedCharacters": len(document["text"]),
                                     "pageCount": document["pageCount"], "warnings": document["warnings"]},
                    indexBuilds=[{k: a[k] for k in ("generation", "indexBuildId", "embeddingSignature", "dimension")}
                                 for a in work["indexBuildAllocations"]])
    contracts.artifact("manifest", manifest)
    blob = encoded(manifest)
    reference = await store.put_immutable(prefix + "manifest", blob, "application/json")
    return manifest, reference


def load_existing_chunks(blob, work):
    if len(blob) > 40 * 1024 * 1024:
        raise ServiceError("CHUNK_ARTIFACT_LIMIT")
    try:
        chunks = [json.loads(line) for line in blob.splitlines() if line.strip()]
        if not 0 < len(chunks) <= 2000:
            raise ValueError()
        seen = set()
        for ordinal, chunk in enumerate(chunks):
            contracts.artifact("chunk", chunk)
            if chunk["chunkOrdinal"] != ordinal or chunk["chunkId"] in seen:
                raise ValueError()
            seen.add(chunk["chunkId"])
            if any(chunk[k] != work[k] for k in ("tenantId", "kbId", "documentId", "versionId", "manifestId")):
                raise ValueError()
            if digest(chunk["content"]) != chunk["contentSha256"] or len(chunk["content"].encode()) > 16384:
                raise ValueError()
        return chunks
    except (ValueError, KeyError):
        raise ServiceError("INVALID_CHUNK_ARTIFACT") from None

import asyncio
import copy
import io
import json
import time
import uuid
import zipfile
from datetime import datetime, timezone
from pathlib import Path
from types import SimpleNamespace

import jwt
from pypdf import PdfWriter
from pypdf.generic import DictionaryObject, NameObject, DecodedStreamObject

from cskb_ai.ingestion.artifacts import digest, encoded
from cskb_ai.providers.models import ModelProfile
from cskb_ai.providers.synthetic import SyntheticProvider
from cskb_ai.providers.governed import GovernedModels
from cskb_ai.rag.generation import GenerationService
from cskb_ai.rag.retrieval import RetrievalService
from cskb_ai.runtime import Runtime

SECRET = "local-tests-only-0123456789abcdef0123456789abcdef"
SIGNATURE = "a" * 64
CHAT_SIGNATURE = "b" * 64
TRACE = "00-" + "1" * 32 + "-" + "2" * 16 + "-01"


def expiry(seconds=50):
    return datetime.fromtimestamp(time.time() + seconds, timezone.utc).isoformat()


def scope():
    return {"tenantId": "1", "kbIds": ["2"], "turnId": "3", "authzEpoch": 1,
            "generation": "g1", "expiresAt": expiry()}


def headers(permission, signature=SIGNATURE, **extra):
    now = int(time.time())
    claims = {**scope(), "iss": "cskb-control", "aud": "cskb-ai", "sub": "cskb-java",
              "iat": now, "nbf": now, "exp": now + 60, "jti": str(uuid.uuid4()), "scope": [permission],
              "modelProfileSignature": signature, "maxCandidates": 80, "maxOutputTokens": 1000,
              "callId": "call.reserved-test", "modelProfileId": "10", "profileRevision": 1, **extra}
    claims.pop("expiresAt", None)
    return {"Authorization": "Bearer " + jwt.encode(claims, SECRET, algorithm="HS256"),
            "X-Request-Id": "test-request", "traceparent": TRACE}


def evidence():
    return [{"evidenceId": "E1", "chunkId": "11", "content": "Product X100 is refundable within 7 days, except damaged goods.",
             "contentHash": digest("Product X100 is refundable within 7 days, except damaged goods."),
             "title": "Refund policy", "versionId": "5", "location": {"pageStart": 1}}]


def generation_body():
    return {"scope": scope(), "question": "When is X100 refundable?", "history": [],
            "approvedEvidence": evidence(), "chatProfileSignature": CHAT_SIGNATURE, "promptVersion": "rag-v1", "maxTokens": 200}


def pdf_bytes(text="Product X100: 7 days, except damaged goods."):
    writer = PdfWriter();page = writer.add_blank_page(width=500, height=500)
    font = DictionaryObject({NameObject("/Type"): NameObject("/Font"), NameObject("/Subtype"): NameObject("/Type1"),
                             NameObject("/BaseFont"): NameObject("/Helvetica")})
    page[NameObject("/Resources")] = DictionaryObject({NameObject("/Font"): DictionaryObject({NameObject("/F1"): writer._add_object(font)})})
    stream = DecodedStreamObject();stream.set_data(f"BT /F1 12 Tf 20 450 Td ({text}) Tj ET".encode())
    page[NameObject("/Contents")] = writer._add_object(stream)
    output = io.BytesIO();writer.write(output);return output.getvalue()


def docx_bytes(extra=None, document=None):
    content = document or '''<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>退款政策</w:t></w:r></w:p>
<w:p><w:r><w:t>X100在7天内可退款，但不包括损坏商品。</w:t></w:r></w:p>
<w:tbl><w:tr><w:tc><w:p><w:r><w:t>型号</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>期限</w:t></w:r></w:p></w:tc></w:tr>
<w:tr><w:tc><w:p><w:r><w:t>X100</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>7天</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
</w:body></w:document>'''
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("[Content_Types].xml", '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"/>')
        archive.writestr("word/document.xml", content)
        for key, value in (extra or {}).items():
            archive.writestr(key, value)
    return output.getvalue()


class LocalControl:
    def __init__(self):
        self.calls, self.dispatched, self.settlements = [], set(), []
        self.claim_result = None
        self.heartbeat_fail = False

    async def reserve(self, request):
        self.calls.append(("reserve", request))
        return {"callId": request["callId"], "reservationState": "RESERVED", "maxOutputTokens": request["maxOutputTokens"], "expiresAt": expiry()}

    async def dispatch(self, call_id, revision, signature):
        allowed = call_id not in self.dispatched
        self.dispatched.add(call_id);self.calls.append(("dispatch", call_id))
        return {"callId": call_id, "dispatchAllowed": allowed, "reservationState": "IN_FLIGHT"}

    async def settle(self, call_id, request):
        self.settlements.append((call_id, request));self.calls.append(("settle", call_id))
        return {"callId": call_id, "reservationState": "UNKNOWN" if request["usageStatus"] == "UNKNOWN" else "SETTLED", "cost": None, "currency": "USD"}

    async def claim(self, job, attempt, fence, worker):
        return copy.deepcopy(self.claim_result)

    async def heartbeat(self, job, attempt, fence, worker, stage, progress):
        self.calls.append(("heartbeat", stage))
        return {"jobId": job, "attempt": attempt, "fencingToken": fence + int(self.heartbeat_fail),
                "leaseExpiresAt": expiry(), "cancelRequested": False, "stage": stage}

    async def allocate(self, job, attempt, fence, count):
        return {"jobId": job, "attempt": attempt, "fencingToken": fence, "chunkIds": [str(100 + i) for i in range(count)]}


class LocalStore:
    def __init__(self, source=b"Product X100 refundable in 7 days, except damage."):
        self.source, self.objects = source, {}

    async def read_restricted(self, reference, max_bytes):
        if reference["sha256"] != digest(self.source):
            raise AssertionError("wrong source reference")
        return self.source

    async def put_immutable(self, key, data, content_type):
        from cskb_ai.core.errors import ServiceError
        if key in self.objects and self.objects[key] != data:
            raise ServiceError("IMMUTABLE_ARTIFACT_CONFLICT", 409)
        self.objects[key] = data
        return {"objectKey": key, "versionId": None, "sha256": digest(data), "byteLength": len(data)}


class LocalSearch:
    def __init__(self):
        self.builds = []
        self.fail_build = False

    async def ready(self):
        return True

    async def hybrid(self, generation, signature, tenant_id, kb_ids, query, vector, limit):
        def hit(identifier):
            return {"_source": {"document_id": "4", "chunk_id": identifier, "manifest_id": "6", "index_build_id": "7", "version_id": "5"}}
        return [hit("11"), hit("12")], [hit("12"), hit("11")]

    async def build(self, allocation, chunks, vectors):
        from cskb_ai.core.errors import ServiceError
        if self.fail_build:
            raise ServiceError("INDEX_BULK_PARTIAL_FAILURE", 502, True)
        self.builds.append((allocation, chunks, vectors))
        return {**allocation, "expectedChunks": len(chunks), "indexedChunks": len(chunks), "checksum": digest(encoded(chunks))}


def runtime(mode="normal"):
    control, search, store = LocalControl(), LocalSearch(), LocalStore()
    profiles = {SIGNATURE: ModelProfile("9", 1, SIGNATURE, "EMBEDDING", "synthetic", dimension=3, synthetic=True),
                CHAT_SIGNATURE: ModelProfile("10", 1, CHAT_SIGNATURE, "CHAT", "synthetic", max_input=16384, synthetic=True)}
    providers = {key: SyntheticProvider(p, "test", True, mode if p.kind == "CHAT" else "normal") for key, p in profiles.items()}
    models = GovernedModels(control, profiles, providers)
    return Runtime(control, search, models, GenerationService(models), RetrievalService(models, search), store)


def command_and_claim(current):
    work = {"jobType": "INGEST", "tenantId": "1", "kbId": "2", "documentId": "4", "versionId": "5", "manifestId": "6",
            "source": {"url": "https://storage.invalid/bucket/quarantine/1/8/original", "expiresAt": expiry(), "sha256": digest(current.store.source), "mediaType": "text/plain"},
            "artifactsWriteScope": "artifacts/1/5/6/", "parserSignature": "parser-v1", "chunkSignature": "chunk-v1",
            "indexBuildAllocations": [{"generation": "g1", "indexBuildId": "7", "embeddingSignature": SIGNATURE, "dimension": 3}]}
    payload = {k: work[k] for k in ("jobType", "kbId", "documentId", "versionId", "parserSignature", "chunkSignature", "indexBuildAllocations")}
    payload.update(jobId="8", attempt=1, fencingToken=2, targetGenerations=["g1"], inputObject={
        "objectKey": "quarantine/1/8/original", "sha256": digest(current.store.source), "byteLength": len(current.store.source)})
    command = {"eventId": str(uuid.uuid4()), "eventType": "document.ingest.v1", "schemaVersion": 1,
               "occurredAt": "2026-12-07T00:00:00Z", "producer": "business-api", "tenantId": "1", "aggregateId": "8",
               "correlationId": "test-ingest", "causationId": None, "traceparent": TRACE, "payload": payload}
    current.control.claim_result = {"jobId": "8", "disposition": "CLAIMED", "messageDisposition": "ACK_AFTER_RESULT_CONFIRM",
        "attempt": 1, "fencingToken": 2, "leaseExpiresAt": expiry(), "cancelRequested": False, "terminalStatus": None, "work": work}
    return command


class Delivery:
    def __init__(self, command, timeline):
        self.body, self.timeline, self.acked, self.rejected = encoded(command), timeline, False, False

    async def ack(self):
        self.acked = True;self.timeline.append("ACK")

    async def reject(self, requeue):
        assert not requeue
        self.rejected = True;self.timeline.append("REJECT")


class Publisher:
    def __init__(self, timeline, fail=False):
        self.timeline, self.fail, self.events = timeline, fail, []

    async def publish_confirmed(self, event):
        from cskb_ai.core.errors import ServiceError
        self.timeline.append("PUBLISH")
        if self.fail:
            raise ServiceError("RESULT_PUBLISH_NOT_CONFIRMED", 503)
        self.events.append(event);self.timeline.append("CONFIRMED")

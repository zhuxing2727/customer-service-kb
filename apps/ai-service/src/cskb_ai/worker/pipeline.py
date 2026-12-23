import asyncio
import contextlib
import json
import uuid
from datetime import datetime, timezone

from cskb_ai.clients.control import context
from cskb_ai.core import contracts
from cskb_ai.core.errors import ServiceError
from cskb_ai.ingestion.artifacts import (digest, encoded, assign_chunks, load_existing_chunks,
                                         persist_artifacts, split_document, token_bound)
from cskb_ai.ingestion.sandbox import parse_isolated


def result_event(command, event_type, payload):
    # Stable result event ID makes publish-confirm/ACK crashes deduplicable by Java Inbox.
    identifier = uuid.uuid5(uuid.NAMESPACE_URL, command["eventId"] + ":" + event_type)
    result = {"eventId": str(identifier), "eventType": event_type, "schemaVersion": 1,
              "occurredAt": command["occurredAt"], "producer": "cskb-worker",
              "tenantId": command["tenantId"], "aggregateId": command["aggregateId"],
              "correlationId": command["correlationId"], "causationId": command["eventId"],
              "traceparent": command["traceparent"], "payload": payload}
    contracts.artifact("event", result)
    if len(encoded(result)) > 262144:
        raise ServiceError("RESULT_EVENT_LIMIT")
    return result


def java_failure(error):
    """Keep detailed parser/provider diagnostics while honoring Java's accepted failure codes."""
    code = error.code
    if code.startswith(("INDEX_", "SEARCH_")):
        return "SEARCH_UPSTREAM_ERROR"
    if code in {"MODEL_TIMEOUT", "INGESTION_TIMEOUT"}:
        return "MODEL_TIMEOUT"
    if error.retryable or code in {"MODEL_RATE_LIMITED", "CONTROL_PLANE_UNAVAILABLE", "ARTIFACT_WRITE_FAILED"}:
        return "DEPENDENCY_UNAVAILABLE"
    if code in {"SOURCE_SIZE_LIMIT", "NORMALIZED_TEXT_LIMIT", "ARCHIVE_EXPANSION_LIMIT", "CHUNK_COUNT_LIMIT", "PAGE_LIMIT"}:
        return "FILE_TOO_LARGE"
    if "UNSUPPORTED" in code or code == "UNSUPPORTED_SCAN":
        return "UNSUPPORTED_FILE"
    if code.startswith(("MALFORMED_", "PARSER_")) or code in {"EMPTY_SOURCE", "BINARY_CONTENT", "INVALID_TEXT_ENCODING"}:
        return "DOCUMENT_UNPARSABLE"
    if any(marker in code for marker in ("MISMATCH", "FENCE", "DIGEST", "ARTIFACT", "ARCHIVE_")):
        return "EVIDENCE_INVALID"
    return "VALIDATION_ERROR"


class IngestionWorker:
    def __init__(self, runtime, publisher, worker_id, parse=parse_isolated, heartbeat_interval=20):
        self.runtime, self.publisher, self.worker_id = runtime, publisher, worker_id
        self.parse, self.heartbeat_interval = parse, heartbeat_interval
        self.stage, self.progress = "PARSING", 0
        self.heartbeat_lock = asyncio.Lock()

    async def handle(self, message):
        try:
            if len(message.body) > 262144:
                raise ServiceError("COMMAND_SIZE_LIMIT")
            command = json.loads(message.body)
            contracts.artifact("event", command)
            if command["eventType"] != "document.ingest.v1":
                raise ServiceError("UNSUPPORTED_COMMAND")
        except (ServiceError, ValueError, KeyError, UnicodeError):
            await message.reject(requeue=False)
            return "DEAD_LETTER"
        payload = command["payload"]
        token = context.set({"requestId": command["correlationId"], "traceparent": command["traceparent"],
                             "resourceClaims": {"tenantId": command["tenantId"], "jobId": payload["jobId"],
                                                "kbIds": [payload["kbId"]]}})
        try:
            claim = await self.runtime.control.claim(payload["jobId"], payload["attempt"], payload["fencingToken"], self.worker_id)
            contracts.component("ClaimResult", claim)
            disposition = claim["disposition"]
            expected = {"ALREADY_RUNNING": "ACK_DUPLICATE_WITH_RESCUE_SCAN", "TERMINAL": "ACK_TERMINAL", "STALE": "ACK_STALE"}
            if disposition in expected:
                if claim["jobId"] != payload["jobId"] or claim["messageDisposition"] != expected[disposition]:
                    raise ServiceError("INVALID_CLAIM_DISPOSITION", 502)
                await message.ack()
                return disposition
            self._check_fence(claim, payload)
            self.stage, self.progress = "PARSING", 0
            try:
                result = await self._guarded(command, claim)
                event = result_event(command, "document.ingest.completed.v1", result)
            except ServiceError as exc:
                event = result_event(command, "document.ingest.failed.v1", {
                    "jobId": payload["jobId"], "jobType": payload["jobType"], "documentId": payload["documentId"],
                    "attempt": payload["attempt"], "fencingToken": payload["fencingToken"],
                    "stage": self.stage, "errorCode": java_failure(exc), "retryable": exc.retryable,
                    "safeSummary": exc.code, "diagnosticCode": exc.code, "traceRef": command["traceparent"]})
            await self.publisher.publish_confirmed(event)
            await message.ack()
            return event["eventType"]
        finally:
            context.reset(token)

    @staticmethod
    def _check_fence(value, payload):
        if any(value[k] != payload[k] for k in ("jobId", "attempt", "fencingToken")):
            raise ServiceError("STALE_FENCE", 409)
        if value.get("cancelRequested"):
            raise ServiceError("JOB_CANCELLED", 409)
        if value.get("leaseExpiresAt"):
            expires = datetime.fromisoformat(value["leaseExpiresAt"].replace("Z", "+00:00"))
            if expires <= datetime.now(timezone.utc):
                raise ServiceError("LEASE_EXPIRED", 409)

    async def _heartbeat(self, payload):
        async with self.heartbeat_lock:
            result = await self.runtime.control.heartbeat(payload["jobId"], payload["attempt"], payload["fencingToken"],
                                                          self.worker_id, self.stage, self.progress)
            contracts.component("HeartbeatResult", result)
            self._check_fence(result, payload)

    async def _guarded(self, command, claim):
        async def renew():
            while True:
                await self._heartbeat(command["payload"])
                await asyncio.sleep(self.heartbeat_interval)
        operation = asyncio.create_task(self._execute(command, claim))
        renewer = asyncio.create_task(renew())
        try:
            async with asyncio.timeout(15 * 60):
                done, _ = await asyncio.wait((operation, renewer), return_when=asyncio.FIRST_COMPLETED)
                if renewer in done:
                    await renewer
                return await operation
        except TimeoutError:
            raise ServiceError("INGESTION_TIMEOUT", 504, True) from None
        finally:
            for task in (operation, renewer):
                if not task.done():
                    task.cancel()
            for task in (operation, renewer):
                with contextlib.suppress(asyncio.CancelledError, Exception):
                    await task

    async def _execute(self, command, claim):
        job, work = command["payload"], claim["work"]
        if claim["messageDisposition"] != "ACK_AFTER_RESULT_CONFIRM":
            raise ServiceError("INVALID_CLAIM_DISPOSITION", 502)
        for key in ("jobType", "kbId", "documentId", "versionId", "parserSignature", "chunkSignature", "indexBuildAllocations"):
            if work[key] != job[key]:
                raise ServiceError("ASSIGNMENT_MISMATCH", 409)
        if work["tenantId"] != command["tenantId"] or work["manifestId"] is None:
            raise ServiceError("ASSIGNMENT_MISMATCH", 409)
        if work["parserSignature"] != "parser-v1" or work["chunkSignature"] != "chunk-v1":
            raise ServiceError("UNSUPPORTED_PROCESSING_PROFILE")
        source = {**work["source"], "allowedPrefixes": [f"quarantine/{work['tenantId']}/", f"originals/{work['tenantId']}/",
                                                          f"artifacts/{work['tenantId']}/{work['versionId']}/{work['manifestId']}/"]}
        if job["jobType"] == "INGEST":
            if source["sha256"] != job["inputObject"]["sha256"]:
                raise ServiceError("SOURCE_DIGEST_MISMATCH")
            blob = await self.runtime.store.read_restricted(source, 20 * 1024 * 1024)
            if len(blob) != job["inputObject"]["byteLength"] or digest(blob) != source["sha256"]:
                raise ServiceError("SOURCE_DIGEST_MISMATCH")
            document = await self.parse(blob, source.get("mediaType"), source.get("fileName", ""))
            self.stage, self.progress = "CHUNKING", 20
            await self._heartbeat(job)
            pieces = split_document(document)
            allocation = await self.runtime.control.allocate(job["jobId"], job["attempt"], job["fencingToken"], len(pieces))
            contracts.component("ChunkAllocation", allocation)
            self._check_fence(allocation, job)
            chunks = assign_chunks(pieces, allocation["chunkIds"], work)
            await self._heartbeat(job)
            manifest, manifest_ref = await persist_artifacts(self.runtime.store, document, chunks, work, job, command["occurredAt"])
            original_ref = await self.runtime.store.put_immutable(
                f"originals/{work['tenantId']}/{work['documentId']}/{work['versionId']}/source", blob, source.get("mediaType", "application/octet-stream"))
        else:
            if job["manifestId"] != work["manifestId"] or source["sha256"] != job["chunkArtifact"]["sha256"]:
                raise ServiceError("ASSIGNMENT_MISMATCH", 409)
            blob = await self.runtime.store.read_restricted(source, 40 * 1024 * 1024)
            chunks = load_existing_chunks(blob, work)
            manifest_ref = work.get("existingManifestObject")
            if manifest_ref is None:
                raise ServiceError("EXISTING_MANIFEST_REFERENCE_REQUIRED", 409)
            contracts.component("RestrictedObject", work.get("existingManifestSource", {}))
            manifest_bytes = await self.runtime.store.read_restricted({**work["existingManifestSource"],
                "allowedPrefixes": [f"artifacts/{work['tenantId']}/{work['versionId']}/{work['manifestId']}/"]}, 1024 * 1024)
            manifest = json.loads(manifest_bytes)
            contracts.artifact("manifest", manifest)
            if digest(manifest_bytes) != manifest_ref["sha256"] or manifest["chunkCount"] != len(chunks):
                raise ServiceError("EXISTING_MANIFEST_MISMATCH")
            original_ref = None
        self.stage, self.progress = "EMBEDDING", 40
        builds, call_ids = [], []
        for build in work["indexBuildAllocations"]:
            profile = self.runtime.models.profile(build["embeddingSignature"], "EMBEDDING")
            if profile.dimension != build["dimension"]:
                raise ServiceError("EMBEDDING_DIMENSION_MISMATCH", 409)
            vectors, batch, tokens = [], [], 0
            async def embed_batch():
                await self._heartbeat(job)
                result = await self.runtime.models.operation(profile.signature, "EMBEDDING", {"jobId": job["jobId"]},
                    "DOCUMENT_EMBEDDING", [c["content"] for c in batch], sum(token_bound(c["content"]) for c in batch))
                call_ids.append(result["callId"])
                if len(call_ids) > 100:
                    raise ServiceError("MODEL_CALL_COUNT_LIMIT")
                vectors.extend(result["vectors"])
            for chunk in chunks:
                size = token_bound(chunk["content"])
                if batch and (len(batch) >= 100 or tokens + size > profile.max_input):
                    await embed_batch();batch, tokens = [], 0
                batch.append(chunk);tokens += size
            if batch:
                await embed_batch()
            self.stage, self.progress = "INDEXING", 70
            await self._heartbeat(job)
            builds.append(await self.runtime.search.build(build, chunks, vectors))
        # Java owns VALIDATING; its worker control intentionally accepts only earlier stages.
        self.stage, self.progress = "INDEXING", 95
        await self._heartbeat(job)
        result = {key: job[key] for key in ("jobId", "jobType", "kbId", "documentId", "versionId", "attempt", "fencingToken")}
        result.update(manifestId=work["manifestId"], manifestObject=manifest_ref, manifestSha256=manifest_ref["sha256"],
                      chunkCount=len(chunks), sourceByteLength=manifest["processingStats"]["sourceBytes"],
                      readyIndexBuilds=builds, callIds=call_ids)
        if original_ref:
            result["promotedOriginal"] = original_ref
        return result

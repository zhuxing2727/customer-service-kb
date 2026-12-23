import asyncio
import io
import json
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

import httpx
import jwt
from botocore.exceptions import ClientError

from cskb_ai.clients.control import JavaControlClient, TokenSigner, context
from cskb_ai.clients.search import OpenSearchIndex
from cskb_ai.clients.storage import S3ObjectStore
from cskb_ai.core import contracts
from cskb_ai.core.errors import ServiceError
from cskb_ai.ingestion.artifacts import assign_chunks, digest, encoded, split_document
from cskb_ai.ingestion.parsers import parse_document
from cskb_ai.providers.models import HttpModelProvider, ModelProfile
from cskb_ai.worker.rabbit import RabbitResultPublisher
from support import (SECRET, SIGNATURE, CHAT_SIGNATURE, command_and_claim, expiry, headers, runtime,
                     TRACE, generation_body)


class BytesStream(httpx.AsyncByteStream):
    def __init__(self, chunks):
        self.chunks, self.closed = chunks, False

    async def __aiter__(self):
        for chunk in self.chunks:
            await asyncio.sleep(0)
            yield chunk

    async def aclose(self):
        self.closed = True


class HttpAdaptersTest(unittest.IsolatedAsyncioTestCase):
    async def test_control_exact_reserve_dispatch_settle_wire_and_signed_identity(self):
        calls = []
        async def handle(request):
            token = request.headers["authorization"][7:]
            claims = jwt.decode(token, SECRET, algorithms=["HS256"], audience="cskb-java", issuer="cskb-control")
            self.assertEqual("cskb-worker", claims["sub"])
            self.assertEqual(["model:call"], claims["scope"])
            self.assertEqual("1", claims["tenantId"])
            self.assertEqual("3", claims["turnId"])
            body = json.loads(request.content);calls.append(request.url.path)
            if request.url.path.endswith("reservations"):
                contracts.component("ReservationRequest", body)
                data = {"callId": body["callId"], "reservationState": "RESERVED", "expiresAt": expiry(), "maxOutputTokens": 10}
            elif request.url.path.endswith("dispatch"):
                contracts.component("DispatchRequest", body)
                data = {"callId": "call.test-wire", "dispatchAllowed": True, "reservationState": "IN_FLIGHT"}
            else:
                contracts.component("SettleRequest", body)
                data = {"callId": "call.test-wire", "reservationState": "SETTLED", "cost": "0.00000000", "currency": "USD"}
            return httpx.Response(200, json={"code": "OK", "data": data})
        token = context.set({"resourceClaims": {"tenantId": "1", "turnId": "3"}, "traceparent": TRACE})
        try:
            async with httpx.AsyncClient(transport=httpx.MockTransport(handle), base_url="https://control") as client:
                control = JavaControlClient(client, TokenSigner(SECRET))
                await control.reserve({"callId": "call.test-wire", "turnId": "3", "purpose": "CHAT", "modelProfileId": "10",
                                       "profileRevision": 1, "modelSignature": CHAT_SIGNATURE, "estimatedInputTokens": 20, "maxOutputTokens": 10})
                await control.dispatch("call.test-wire", 1, CHAT_SIGNATURE)
                await control.settle("call.test-wire", {"usageHash": "c" * 64, "providerRequestId": "request-id", "usageStatus": "ACTUAL",
                    "inputTokens": 20, "outputTokens": 5, "profileRevision": 1, "modelSignature": CHAT_SIGNATURE})
        finally:
            context.reset(token)
        self.assertEqual(3, len(calls))

    async def test_real_embedding_adapter_validates_dimensions_and_rate_limits(self):
        responses = [httpx.Response(200, json={"data": [{"index": 0, "embedding": [0.1, 0.2, 0.3]}], "usage": {"total_tokens": 5}}),
                     httpx.Response(200, json={"data": [{"index": 0, "embedding": [0.1]}]}), httpx.Response(429)]
        def handle(request):
            self.assertEqual("/v1/embeddings", request.url.path)
            self.assertEqual(["X100"], json.loads(request.content)["input"])
            return responses.pop(0)
        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            profile = ModelProfile("9", 1, SIGNATURE, "EMBEDDING", "model", 3, base_url="http://localhost/v1", api_key="local-only")
            adapter = HttpModelProvider(profile, client, allow_private=True)
            result = await adapter.embed(["X100"])
            self.assertEqual("ACTUAL", result["usage"]["usageStatus"])
            for code in ("EMBEDDING_DIMENSION_MISMATCH", "MODEL_RATE_LIMITED"):
                with self.assertRaisesRegex(ServiceError, code):
                    await adapter.embed(["X100"])

    async def test_real_chat_adapter_parses_sse_and_closes_response(self):
        frames = [b'data: {"choices":[{"delta":{"content":"Answer [1]"},"finish_reason":null}]}\n\n',
                  b'data: {"choices":[{"delta":{},"finish_reason":"stop"}],"usage":{"prompt_tokens":20,"completion_tokens":4}}\n\n',
                  b'data: [DONE]\n\n']
        stream = BytesStream(frames)
        async with httpx.AsyncClient(transport=httpx.MockTransport(lambda _: httpx.Response(200, stream=stream))) as client:
            profile = ModelProfile("10", 1, CHAT_SIGNATURE, "CHAT", "model", base_url="http://localhost/v1", api_key="local-only")
            adapter = HttpModelProvider(profile, client, allow_private=True)
            result = [item async for item in adapter.chat([{"role": "user", "content": "question"}], 100)]
            self.assertEqual("Answer [1]", result[0]["text"])
            self.assertEqual("STOP", result[-1]["finishReason"])
            self.assertEqual(20, result[1]["usage"]["inputTokens"])
        self.assertTrue(stream.closed)

    async def test_chat_disconnect_no_implicit_retry(self):
        count = 0
        def handle(request):
            nonlocal count
            count += 1
            return httpx.Response(200, stream=BytesStream([b'data: {"choices":[{"delta":{"content":"partial"}}]}\n\n']))
        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            profile = ModelProfile("10", 1, CHAT_SIGNATURE, "CHAT", "model", base_url="http://localhost/v1", api_key="local-only")
            with self.assertRaisesRegex(ServiceError, "MODEL_STREAM_INTERRUPTED"):
                _ = [frame async for frame in HttpModelProvider(profile, client, True).chat([], 100)]
        self.assertEqual(1, count)

    async def test_public_model_provider_rejects_private_network_and_redirect(self):
        profile = ModelProfile("9", 1, SIGNATURE, "EMBEDDING", "model", 3, base_url="https://127.0.0.1/v1")
        async with httpx.AsyncClient(transport=httpx.MockTransport(lambda _: httpx.Response(200))) as client:
            adapter = HttpModelProvider(profile, client)
            with self.assertRaisesRegex(ServiceError, "MODEL_EGRESS_DENIED"):
                await adapter.embed(["X100"])
            local = ModelProfile("9", 1, SIGNATURE, "EMBEDDING", "model", 3, base_url="http://localhost/v1")
            async with httpx.AsyncClient(transport=httpx.MockTransport(lambda _: httpx.Response(302, headers={"Location": "http://169.254.169.254/"}))) as redirect_client:
                with self.assertRaisesRegex(ServiceError, "MODEL_UNAVAILABLE"):
                    await HttpModelProvider(local, redirect_client, True).embed(["X100"])

    async def test_storage_reads_bound_url_hash_limit_and_denies_ssrf(self):
        data = b"X100 source document"
        def handle(request):
            return httpx.Response(200, content=data)
        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
            store = S3ObjectStore(None, "bucket", client, ["https://storage.invalid"])
            reference = {"url": "https://storage.invalid/bucket/quarantine/1/8/original", "expiresAt": expiry(), "sha256": digest(data), "allowedPrefixes": ["quarantine/1/"]}
            self.assertEqual(data, await store.read_restricted(reference, 100))
            with self.assertRaisesRegex(ServiceError, "SOURCE_SIZE_LIMIT"):
                await store.read_restricted(reference, 1)
            for override, code in [({"sha256": "0" * 64}, "SOURCE_DIGEST_MISMATCH"),
                                   ({"url": "http://169.254.169.254/quarantine/1/x"}, "STORAGE_ORIGIN_DENIED"),
                                   ({"url": "https://storage.invalid/bucket/quarantine/2/x"}, "SOURCE_SCOPE_MISMATCH"),
                                   ({"url": "https://storage.invalid/bucket/quarantine/1/%2e%2e/x"}, "INVALID_STORAGE_REFERENCE")]:
                with self.assertRaisesRegex(ServiceError, code):
                    await store.read_restricted({**reference, **override}, 100)

    async def test_s3_immutable_conditional_put_and_retry_compares_actual_content(self):
        class S3Transport:
            data = None
            def put_object(inner, **kwargs):
                self.assertEqual("*", kwargs["IfNoneMatch"])
                if inner.data is not None:
                    raise ClientError({"Error": {"Code": "PreconditionFailed"}}, "PutObject")
                inner.data = kwargs["Body"]
                return {"VersionId": "v1"}
            def get_object(inner, **kwargs):
                return {"Body": io.BytesIO(inner.data), "VersionId": "v1"}
        async with httpx.AsyncClient(transport=httpx.MockTransport(lambda _: httpx.Response(500))) as client:
            store = S3ObjectStore(S3Transport(), "bucket", client, ["https://storage.invalid"])
            first = await store.put_immutable("artifacts/1/5/6/manifest", b"manifest", "application/json")
            self.assertEqual(first, await store.put_immutable("artifacts/1/5/6/manifest", b"manifest", "application/json"))
            with self.assertRaisesRegex(ServiceError, "IMMUTABLE_ARTIFACT_CONFLICT"):
                await store.put_immutable("artifacts/1/5/6/manifest", b"changed", "application/json")

    async def test_search_both_queries_have_filters_and_validate_bulk_refresh_count(self):
        generation = {"g1": {"physicalIndex": "kb_chunks_gtest", "embeddingSignature": SIGNATURE, "dimension": 3}}
        paths, queries = [], []
        fail_bulk = False
        def handle(request):
            path = request.url.path;paths.append(path)
            if path.endswith("_mapping"):
                return httpx.Response(200, json={"kb_chunks_gtest": {"mappings": {"_meta": {"embedding_signature": SIGNATURE}, "properties": {"embedding": {"dimension": 3}}}}})
            if path.endswith("_search"):
                body = json.loads(request.content);queries.append(body)
                document = {"tenant_id": "1", "kb_id": "2", "document_id": "4", "chunk_id": "100",
                            "manifest_id": "6", "index_build_id": "7", "version_id": "5",
                            "embedding_signature": SIGNATURE}
                hit = {"_source": {key: document[key] for key in body["_source"]}}
                return httpx.Response(200, json={"hits": {"hits": [hit]}, "_shards": {"failed": 0}})
            if path == "/_bulk":
                rows = request.content.splitlines();items = []
                for index in range(0, len(rows), 2):
                    meta = json.loads(rows[index])["index"]
                    items.append({"index": {"_id": meta["_id"], "status": 500 if fail_bulk else 201}})
                return httpx.Response(200, json={"errors": fail_bulk, "items": items})
            if path.endswith("_refresh"):
                return httpx.Response(200, json={"_shards": {"failed": 0}})
            if path.endswith("_count"):
                return httpx.Response(200, json={"count": 1})
            raise AssertionError(path)
        async with httpx.AsyncClient(transport=httpx.MockTransport(handle), base_url="https://search") as client:
            index = OpenSearchIndex(client, generation)
            hits = await index.hybrid("g1", SIGNATURE, "1", ["2"], "X100", [0.1, 0.2, 0.3], 40)
            for query, source_hits in zip(queries, hits, strict=True):
                self.assertIn("document_id", query["_source"])
                self.assertEqual("4", source_hits[0]["_source"]["document_id"])
            bm_filters = queries[0]["query"]["bool"]["filter"]
            vec_filters = queries[1]["query"]["knn"]["embedding"]["filter"]["bool"]["filter"]
            self.assertEqual(bm_filters, vec_filters)
            self.assertIn({"term": {"tenant_id": "1"}}, vec_filters)
            self.assertIn({"terms": {"kb_id": ["2"]}}, vec_filters)
            current = runtime();command_and_claim(current);work = current.control.claim_result["work"]
            chunks = assign_chunks(split_document(parse_document(current.store.source)), ["100"], work)
            result = await index.build(work["indexBuildAllocations"][0], chunks, [[0.1, 0.2, 0.3]])
            self.assertEqual(1, result["indexedChunks"])
            self.assertLess(paths.index("/_bulk"), paths.index("/kb_chunks_gtest/_refresh"))
            self.assertLess(paths.index("/kb_chunks_gtest/_refresh"), paths.index("/kb_chunks_gtest/_count"))
            paths.clear();fail_bulk = True
            with self.assertRaisesRegex(ServiceError, "INDEX_BULK_PARTIAL_FAILURE"):
                await index.build(work["indexBuildAllocations"][0], chunks, [[0.1, 0.2, 0.3]])
            self.assertNotIn("/kb_chunks_gtest/_refresh", paths)

    async def test_dispatch_response_loss_records_unknown_and_does_not_call_provider(self):
        current = runtime()
        async def lost(*args):
            raise ServiceError("CONTROL_PLANE_UNAVAILABLE", 503)
        current.control.dispatch = lost
        with self.assertRaisesRegex(ServiceError, "CONTROL_PLANE_UNAVAILABLE"):
            await current.models.operation(SIGNATURE, "EMBEDDING", {"turnId": "3"}, "QUERY_EMBEDDING", ["X100"], 4)
        self.assertEqual("UNKNOWN", current.control.settlements[0][1]["usageStatus"])

    async def test_rabbit_requires_positive_publisher_confirm(self):
        from pamqp.commands import Basic
        from cskb_ai.worker.pipeline import result_event
        class Exchange:
            confirmation = None
            async def publish(inner, message, **kwargs):
                self.assertTrue(kwargs["mandatory"])
                self.assertEqual(2, message.delivery_mode)
                return inner.confirmation
        current = runtime();command = command_and_claim(current)
        event = result_event(command, "document.ingest.failed.v1", {"jobId": "8", "jobType": "INGEST", "attempt": 1,
            "fencingToken": 2, "stage": "PARSING", "errorCode": "DOCUMENT_UNPARSABLE", "retryable": False, "safeSummary": "TEST"})
        exchange = Exchange();publisher = RabbitResultPublisher(exchange)
        with self.assertRaisesRegex(ServiceError, "RESULT_PUBLISH_NOT_CONFIRMED"):
            await publisher.publish_confirmed(event)
        exchange.confirmation = Basic.Ack(delivery_tag=1)
        await publisher.publish_confirmed(event)

    def test_bundled_contracts_are_exact_frozen_copies(self):
        root = Path(__file__).resolve().parents[3]
        for frozen, bundled in (("internal/openapi.json", "internal.openapi.json"),
                                 ("manifests/v1/manifest.schema.json", "manifest.schema.json"),
                                 ("manifests/v1/chunk.schema.json", "chunk.schema.json"),
                                 ("events/v1/envelope.schema.json", "event.schema.json"),
                                 ("sse/internal.schema.json", "sse.schema.json")):
            self.assertEqual((root / "contracts" / frozen).read_bytes(), (contracts.ROOT / bundled).read_bytes())


if __name__ == "__main__":
    unittest.main(verbosity=2)

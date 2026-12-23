import asyncio
import copy
import io
import json
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

import httpx
import jwt
from pypdf import PdfWriter

from cskb_ai.api.app import create_app
from cskb_ai.core import contracts
from cskb_ai.core.errors import ServiceError
from cskb_ai.core.security import ServiceIdentity
from cskb_ai.core.settings import Settings
from cskb_ai.ingestion.artifacts import assign_chunks, digest, encoded, load_existing_chunks, persist_artifacts, split_document
from cskb_ai.ingestion.parsers import parse_document
from cskb_ai.ingestion.sandbox import parse_isolated
from cskb_ai.providers.synthetic import SyntheticProvider
from cskb_ai.rag.generation import CitationFilter
from cskb_ai.worker.pipeline import IngestionWorker
from support import (SECRET, SIGNATURE, CHAT_SIGNATURE, Delivery, Publisher, command_and_claim,
                     docx_bytes, evidence, generation_body, headers, pdf_bytes, runtime, scope)


class ParsersTest(unittest.IsolatedAsyncioTestCase):
    def test_saved_golden_files_match_expected_text_and_locations(self):
        folder = Path(__file__).parent / "fixtures"
        for name in ("policy.txt", "policy.md", "policy.pdf", "policy.docx"):
            actual = parse_document((folder / name).read_bytes(), file_name=name)
            self.assertEqual(json.loads((folder / (name + ".expected.json")).read_text(encoding="utf-8")), actual)

    async def test_four_parsers_in_sandbox_and_exact_locations(self):
        samples = [(b"X100 refundable in 7 days, except damage.\nSecond line.", "text/plain", "policy.txt"),
                   ("# 退款政策\n\nX100在7天内可退款，但不包括损坏商品。".encode(), "text/markdown", "policy.md"),
                   (pdf_bytes(), "application/pdf", "policy.pdf"),
                   (docx_bytes(), "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "policy.docx")]
        for data, media, name in samples:
            with self.subTest(format=name):
                document = await parse_isolated(data, media, name)
                self.assertIn("X100", document["text"])
                self.assertEqual(digest(data), document["sourceSha256"])
                for block in document["blocks"]:
                    self.assertEqual(block["text"], document["text"][block["charStart"]:block["charEnd"]])
                if name.endswith(".pdf"):
                    self.assertEqual(1, document["blocks"][0]["page"])
                if name.endswith(".docx"):
                    self.assertTrue(all(b["page"] is None for b in document["blocks"]))
                    self.assertTrue(any("paragraph" in b["sourceLocation"] for b in document["blocks"]))
                    self.assertTrue(any(b["blockType"] == "TABLE" and "型号" in b["text"] and "7天" in b["text"] for b in document["blocks"]))

    def test_reject_malformed_empty_encoding_binary_and_mime(self):
        samples = [(b"", None, "EMPTY_SOURCE"), (b"   \n", None, "EMPTY_SOURCE"),
                   (b"%PDF-broken", None, "MALFORMED_PDF"), (b"PK\x03\x04broken", None, "MALFORMED_DOCX"),
                   (b"\xffinvalid", "text/plain", "INVALID_TEXT_ENCODING"),
                   (b"binary\x00content", "text/plain", "BINARY_CONTENT"),
                   (b"plain text", "application/pdf", "FILE_TYPE_MISMATCH")]
        for data, media, code in samples:
            with self.subTest(code=code), self.assertRaisesRegex(ServiceError, code):
                parse_document(data, media)

    def test_docx_traversal_bomb_macro_external_and_xml_entity(self):
        for extra, expected in [({"../evil.xml": "bad"}, "ARCHIVE_PATH_TRAVERSAL"),
                                ({"huge.txt": "x" * 200000}, "ARCHIVE_COMPRESSION_LIMIT"),
                                ({"word/vbaProject.bin": "bad"}, "ACTIVE_DOCUMENT_UNSUPPORTED"),
                                ({"word/_rels/document.xml.rels": '<Relationships><Relationship TargetMode="External" Target="http://169.254.169.254/"/></Relationships>'}, "EXTERNAL_RESOURCE_UNSUPPORTED")]:
            with self.subTest(expected=expected), self.assertRaisesRegex(ServiceError, expected):
                parse_document(docx_bytes(extra))
        with self.assertRaisesRegex(ServiceError, "MALFORMED_DOCX"):
            parse_document(docx_bytes(document='<!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]><x>&e;</x>'))

    def test_scan_and_encrypted_pdf(self):
        for encrypted, expected in [(False, "UNSUPPORTED_SCAN"), (True, "ENCRYPTED_DOCUMENT_UNSUPPORTED")]:
            writer = PdfWriter();writer.add_blank_page(width=100, height=100)
            if encrypted:
                writer.encrypt("password")
            out = io.BytesIO();writer.write(out)
            with self.assertRaisesRegex(ServiceError, expected):
                parse_document(out.getvalue())

    async def test_parser_timeout_kills_child(self):
        with self.assertRaisesRegex(ServiceError, "PARSER_TIMEOUT"):
            await parse_isolated(b"valid text", timeout=0.001)

    def test_chunk_boundaries_keep_conditions_and_reproduce(self):
        text = "# 政策\n\n" + ("X100在2026年12月7日后7天内可退款，但不包括损坏商品。\n" * 90)
        doc = parse_document(text.encode(), "text/markdown")
        pieces = split_document(doc)
        self.assertEqual(pieces, split_document(doc))
        self.assertTrue(all(len(p["text"].encode()) <= 800 for p in pieces))
        self.assertTrue(all(p["text"] == doc["text"][p["charStart"]:p["charEnd"]] for p in pieces))
        self.assertIn("但不包括损坏商品", "".join(p["text"] for p in pieces))
        self.assertGreater(len(pieces), 2)


class WorkerTest(unittest.IsolatedAsyncioTestCase):
    async def test_complete_pipeline_manifest_and_confirm_before_ack(self):
        current = runtime();command = command_and_claim(current)
        timeline = [];delivery = Delivery(command, timeline);publisher = Publisher(timeline)
        worker = IngestionWorker(current, publisher, "worker-test")
        await worker.handle(delivery)
        self.assertEqual(["PUBLISH", "CONFIRMED", "ACK"], timeline)
        event = publisher.events[0]
        self.assertEqual("document.ingest.completed.v1", event["eventType"])
        contracts.artifact("event", event)
        manifest_key = event["payload"]["manifestObject"]["objectKey"]
        manifest = json.loads(current.store.objects[manifest_key])
        contracts.artifact("manifest", manifest)
        self.assertEqual(1, manifest["chunkCount"])
        self.assertEqual(1, len(current.search.builds))
        self.assertEqual(["reserve", "dispatch", "settle"], [k for k, _ in current.control.calls if k != "heartbeat"])
        self.assertEqual("ESTIMATED", current.control.settlements[0][1]["usageStatus"])

    async def test_no_ack_when_result_confirmation_fails(self):
        current = runtime();command = command_and_claim(current)
        timeline = [];delivery = Delivery(command, timeline)
        with self.assertRaisesRegex(ServiceError, "RESULT_PUBLISH_NOT_CONFIRMED"):
            await IngestionWorker(current, Publisher(timeline, fail=True), "worker-test").handle(delivery)
        self.assertFalse(delivery.acked)
        self.assertEqual(["PUBLISH"], timeline)

    async def test_bulk_failure_only_confirms_failed_result(self):
        current = runtime();command = command_and_claim(current);current.search.fail_build = True
        timeline = [];delivery = Delivery(command, timeline);publisher = Publisher(timeline)
        await IngestionWorker(current, publisher, "worker-test").handle(delivery)
        self.assertEqual("document.ingest.failed.v1", publisher.events[0]["eventType"])
        self.assertEqual("SEARCH_UPSTREAM_ERROR", publisher.events[0]["payload"]["errorCode"])
        self.assertEqual("INDEX_BULK_PARTIAL_FAILURE", publisher.events[0]["payload"]["diagnosticCode"])
        self.assertTrue(delivery.acked)

    async def test_stale_fence_stops_before_side_effects(self):
        current = runtime();command = command_and_claim(current);current.control.heartbeat_fail = True
        timeline = [];delivery = Delivery(command, timeline);publisher = Publisher(timeline)
        async def slow_parse(*args):
            await asyncio.sleep(10)
        await IngestionWorker(current, publisher, "worker-test", parse=slow_parse, heartbeat_interval=0.01).handle(delivery)
        self.assertEqual("STALE_FENCE", publisher.events[0]["payload"]["diagnosticCode"])
        self.assertEqual({}, current.store.objects)
        self.assertEqual([], current.search.builds)

    async def test_terminal_duplicate_claim_ack_without_processing(self):
        current = runtime();command = command_and_claim(current)
        current.control.claim_result.update(disposition="TERMINAL", messageDisposition="ACK_TERMINAL", work=None)
        timeline = [];delivery = Delivery(command, timeline);publisher = Publisher(timeline)
        await IngestionWorker(current, publisher, "worker-test").handle(delivery)
        self.assertEqual(["ACK"], timeline)
        self.assertEqual({}, current.store.objects)

    async def test_malformed_command_goes_to_dead_letter(self):
        current = runtime();timeline = [];delivery = Delivery({"eventType": "unknown"}, timeline)
        await IngestionWorker(current, Publisher(timeline), "worker-test").handle(delivery)
        self.assertTrue(delivery.rejected);self.assertFalse(delivery.acked)

    async def test_assignment_mismatch_and_empty_source_have_no_completion(self):
        for mode in ("assignment", "empty"):
            current = runtime()
            if mode == "empty":
                current.store.source = b""
            command = command_and_claim(current)
            if mode == "assignment":
                current.control.claim_result["work"]["tenantId"] = "99"
            timeline = [];publisher = Publisher(timeline)
            await IngestionWorker(current, publisher, "worker-test").handle(Delivery(command, timeline))
            self.assertEqual("document.ingest.failed.v1", publisher.events[0]["eventType"])
            self.assertEqual({}, current.store.objects)

    async def test_immutable_artifact_retry_and_collision(self):
        current = runtime();command = command_and_claim(current)
        doc = parse_document(current.store.source);work = current.control.claim_result["work"]
        pieces = split_document(doc);chunks = assign_chunks(pieces, ["100"], work)
        first = await persist_artifacts(current.store, doc, chunks, work, command["payload"], command["occurredAt"])
        second = await persist_artifacts(current.store, doc, chunks, work, command["payload"], command["occurredAt"])
        self.assertEqual(first, second)
        with self.assertRaisesRegex(ServiceError, "IMMUTABLE_ARTIFACT_CONFLICT"):
            await current.store.put_immutable(first[1]["objectKey"], b"different", "application/json")
        bad = copy.deepcopy(chunks);bad[0]["content"] += "changed"
        with self.assertRaisesRegex(ServiceError, "INVALID_CHUNK_ARTIFACT"):
            load_existing_chunks(b"\n".join(encoded(c) for c in bad), work)


class ApiTest(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.runtime = runtime()
        self.app = create_app(Settings.from_env({"APP_ENV": "test", "CSKB_SERVICE_JWT_SECRET": SECRET}, "api"), self.runtime)
        self.client = httpx.AsyncClient(transport=httpx.ASGITransport(app=self.app), base_url="http://test")

    async def asyncTearDown(self):
        await self.client.aclose()

    def retrieval_body(self):
        return {"scope": scope(), "query": "X100 refund", "kbIds": ["2"], "generation": "g1",
                "embeddingProfileSignature": SIGNATURE, "topK": 40}

    async def test_auth_scope_unknown_field_and_expired_identity(self):
        path = "/internal/v1/retrieval/search";body = self.retrieval_body()
        self.assertEqual(401, (await self.client.post(path, json=body, headers={"traceparent": headers("retrieval:search")["traceparent"], "X-Request-Id": "a"})).status_code)
        self.assertEqual(403, (await self.client.post(path, json=body, headers=headers("generation:stream"))).status_code)
        self.assertEqual(401, (await self.client.post(path, json=body, headers=headers("retrieval:search", exp=1))).status_code)
        forged = copy.deepcopy(body);forged["scope"]["tenantId"] = "99"
        self.assertEqual(403, (await self.client.post(path, json=forged, headers=headers("retrieval:search"))).status_code)
        forged = copy.deepcopy(body);forged["kbIds"] = ["99"]
        self.assertEqual(403, (await self.client.post(path, json=forged, headers=headers("retrieval:search"))).status_code)
        forged = copy.deepcopy(body);forged["baseUrl"] = "http://169.254.169.254/"
        self.assertEqual(422, (await self.client.post(path, json=forged, headers=headers("retrieval:search"))).status_code)
        self.assertEqual([], self.runtime.control.calls)

    async def test_retrieval_rrf_and_no_index_content(self):
        response = await self.client.post("/internal/v1/retrieval/search", json=self.retrieval_body(), headers=headers("retrieval:search"))
        self.assertEqual(200, response.status_code, response.text)
        result = response.json()["data"]
        contracts.component("RetrievalResult", result)
        self.assertAlmostEqual(1 / 61 + 1 / 62, result["candidates"][0]["fusedScore"])
        self.assertEqual(["4", "4"], [candidate["documentId"] for candidate in result["candidates"]])
        self.assertEqual(1, len(result["modelCallIds"]))
        self.assertNotIn("content", result["candidates"][0])

    async def test_generation_exact_sse_and_reuses_reservation(self):
        response = await self.client.post("/internal/v1/generation/stream", json=generation_body(), headers=headers("generation:stream", CHAT_SIGNATURE))
        self.assertEqual(200, response.status_code, response.text)
        frames = []
        for frame in response.text.strip().split("\n\n"):
            lines = frame.splitlines()
            item = {"event": lines[0][7:], "data": json.loads(lines[1][6:])}
            contracts.artifact("sse", item);frames.append(item)
        self.assertEqual(["delta", "delta", "usage", "end"], [f["event"] for f in frames])
        self.assertEqual(["dispatch", "settle"], [k for k, _ in self.runtime.control.calls])
        self.assertEqual("call.reserved-test", frames[-2]["data"]["callId"])

    async def test_empty_evidence_no_model_call_and_content_hash_rejected(self):
        for bad in ([], [{**evidence()[0], "contentHash": "0" * 64}]):
            body = generation_body();body["approvedEvidence"] = bad
            response = await self.client.post("/internal/v1/generation/stream", json=body, headers=headers("generation:stream", CHAT_SIGNATURE))
            self.assertEqual(422, response.status_code)
        self.assertEqual([], self.runtime.control.calls)

    async def test_disabled_optional_endpoints_are_explicit_and_free(self):
        response = await self.client.post("/internal/v1/query/rewrite", json={"scope": scope(), "question": "What about X100?", "history": []}, headers=headers("query:rewrite"))
        self.assertEqual("REWRITE_DISABLED", response.json()["data"]["reasonCode"])
        response = await self.client.post("/internal/v1/rerank", json={"scope": scope(), "query": "X100", "approvedEvidence": evidence()}, headers=headers("rerank"))
        self.assertEqual("E1", response.json()["data"]["items"][0]["evidenceId"])
        self.assertEqual([], self.runtime.control.calls)


class GenerationFailureTest(unittest.IsolatedAsyncioTestCase):
    async def test_disconnect_missing_usage_and_bad_citation(self):
        for mode, expected in (("disconnect", "MODEL_STREAM_INTERRUPTED"), ("bad-citation", "INVALID_CITATION"), ("missing-usage", None)):
            with self.subTest(mode=mode):
                current = runtime(mode);body = generation_body()
                claims = {"callId": "call.reserved-test", "modelProfileId": "10", "profileRevision": 1}
                prepared = current.generation.prepare(body, claims)
                events = [item async for item in current.generation.stream(body, prepared)]
                for event in events:
                    contracts.artifact("sse", event)
                if expected:
                    self.assertEqual("error", events[-1]["event"])
                    self.assertEqual(expected, events[-1]["data"]["code"])
                    self.assertFalse(any(e["event"] == "end" for e in events))
                else:
                    self.assertEqual("UNKNOWN", next(e["data"]["usageStatus"] for e in events if e["event"] == "usage"))
                self.assertTrue(current.models.providers[CHAT_SIGNATURE].closed)
                self.assertEqual(1, len(current.control.dispatched))

    async def test_cancel_closes_waiting_provider_and_preserves_unknown_usage(self):
        current = runtime("delay");body = generation_body()
        prepared = current.generation.prepare(body, {"callId": "call.reserved-test", "modelProfileId": "10", "profileRevision": 1})
        stream = current.generation.stream(body, prepared)
        pending = asyncio.create_task(anext(stream))
        for _ in range(100):
            if current.generation.active and next(iter(current.generation.active.values())).pending:
                break
            await asyncio.sleep(0.001)
        self.assertTrue(current.generation.cancel("1", "3"))
        events = [await pending] + [item async for item in stream]
        self.assertEqual("CANCELLED", events[-1]["data"]["finishReason"])
        self.assertTrue(current.models.providers[CHAT_SIGNATURE].closed)
        self.assertEqual("UNKNOWN", current.control.settlements[0][1]["usageStatus"])
        self.assertFalse(current.generation.cancel("1", "3"))

    def test_citation_split_across_chunks_and_illegal_reference(self):
        parser = CitationFilter(1)
        self.assertEqual("Text ", parser.feed("Text ["))
        self.assertEqual("", parser.feed("1"))
        self.assertEqual("[1]", parser.feed("]"))
        with self.assertRaisesRegex(ServiceError, "INVALID_CITATION"):
            parser.feed("[2]")

    def test_synthetic_cannot_be_enabled_in_production(self):
        profile = runtime().models.profiles[CHAT_SIGNATURE]
        with self.assertRaisesRegex(ServiceError, "SYNTHETIC_PROVIDER_DISABLED"):
            SyntheticProvider(profile, "production", True)


if __name__ == "__main__":
    unittest.main(verbosity=2)

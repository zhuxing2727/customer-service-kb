import asyncio
import time

from cskb_ai.core import contracts
from cskb_ai.core.errors import ServiceError
from cskb_ai.ingestion.artifacts import token_bound


def owner(scope):
    keys = [key for key in ("turnId", "jobId") if key in scope]
    if len(keys) != 1:
        raise ServiceError("MODEL_OWNER_REQUIRED", 403)
    return {keys[0]: scope[keys[0]]}


class RetrievalService:
    def __init__(self, models, search):
        self.models, self.search = models, search

    async def search_candidates(self, body):
        started = time.monotonic()
        try:
            async with asyncio.timeout(10):
                signature = body["embeddingProfileSignature"]
                result = await self.models.operation(signature, "EMBEDDING", owner(body["scope"]),
                                                     "QUERY_EMBEDDING", [body["query"]], token_bound(body["query"]))
                bm25, vector = await self.search.hybrid(body["generation"], signature, body["scope"]["tenantId"],
                                                        body["kbIds"], body["query"], result["vectors"][0],
                                                        80 if body["topK"] > 40 else 40)
                fused = {}
                for source, rank_field in ((bm25, "bm25Rank"), (vector, "vectorRank")):
                    seen = set()
                    for rank, hit in enumerate(source, 1):
                        row = hit["_source"]
                        key = tuple(row[k] for k in ("chunk_id", "manifest_id", "index_build_id", "version_id"))
                        if key in seen:
                            continue
                        seen.add(key)
                        candidate = fused.setdefault(key, {"documentId": row["document_id"], "chunkId": key[0], "manifestId": key[1],
                            "indexBuildId": key[2], "versionId": key[3], "bm25Rank": None, "vectorRank": None, "fusedScore": 0.0})
                        candidate[rank_field] = rank;candidate["fusedScore"] += 1 / (60 + rank)
                candidates = sorted(fused.values(), key=lambda c: (-c["fusedScore"], c["chunkId"], c["indexBuildId"]))[:min(body["topK"], 40)]
                return contracts.component("RetrievalResult", {"candidates": candidates,
                    "elapsedMs": int((time.monotonic() - started) * 1000), "modelCallIds": [result["callId"]]})
        except TimeoutError:
            raise ServiceError("SEARCH_TIMEOUT", 504, True) from None

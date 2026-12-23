import asyncio
import json
import re

import httpx

from cskb_ai.core.errors import ServiceError
from cskb_ai.ingestion.artifacts import digest, encoded
from cskb_ai.providers.models import validate_vectors


class OpenSearchIndex:
    def __init__(self, client: httpx.AsyncClient, generations):
        self.client, self.generations = client, generations
        for value in generations.values():
            if not re.fullmatch(r"kb_chunks_g[a-z0-9_-]+", value["physicalIndex"]):
                raise ServiceError("INVALID_PHYSICAL_INDEX", 503)

    async def call(self, method, path, **kwargs):
        try:
            response = await self.client.request(method, path, **kwargs)
            if response.status_code >= 300:
                raise ServiceError("SEARCH_UNAVAILABLE", 502, True)
            if len(response.content) > 32 * 1024 * 1024:
                raise ServiceError("SEARCH_RESPONSE_LIMIT", 502)
            return response.json()
        except (httpx.HTTPError, ValueError):
            raise ServiceError("SEARCH_UNAVAILABLE", 502, True) from None

    async def ready(self):
        result = await self.call("GET", "/_cluster/health")
        return result.get("status") in {"yellow", "green"}

    async def index(self, generation, signature, dimension):
        value = self.generations.get(generation)
        if not value or value["embeddingSignature"] != signature or value["dimension"] != dimension:
            raise ServiceError("GENERATION_PROFILE_MISMATCH", 409)
        name = value["physicalIndex"]
        mapping = await self.call("GET", f"/{name}/_mapping")
        try:
            fields = mapping[name]["mappings"]
            if fields["properties"]["embedding"]["dimension"] != dimension or fields["_meta"]["embedding_signature"] != signature:
                raise ValueError()
        except (KeyError, ValueError):
            raise ServiceError("SEARCH_MAPPING_MISMATCH", 409) from None
        return name

    @staticmethod
    def filters(tenant, kb_ids, signature):
        return [{"term": {"tenant_id": tenant}}, {"terms": {"kb_id": list(kb_ids)}},
                {"term": {"embedding_signature": signature}}]

    async def hybrid(self, generation, signature, tenant_id, kb_ids, query, vector, limit):
        name = await self.index(generation, signature, len(vector))
        filters = self.filters(tenant_id, kb_ids, signature)
        source = ["tenant_id", "kb_id", "document_id", "chunk_id", "manifest_id", "index_build_id", "version_id", "embedding_signature"]
        bm25 = {"size": limit, "_source": source,
                "query": {"bool": {"filter": filters, "must": [{"multi_match": {
                    "query": query, "fields": ["content", "title^2", "heading_path^2"]}}]}}}
        vector_query = {"size": limit, "_source": source, "query": {"knn": {"embedding": {
            "vector": vector, "k": limit, "filter": {"bool": {"filter": filters}}}}}}
        async def search(body):
            result = await self.call("POST", f"/{name}/_search", json=body)
            if result.get("timed_out") or result.get("_shards", {}).get("failed", 0):
                raise ServiceError("SEARCH_PARTIAL_FAILURE", 502)
            hits = result["hits"]["hits"]
            for hit in hits:
                row = hit["_source"]
                if row["tenant_id"] != tenant_id or row["kb_id"] not in kb_ids or row["embedding_signature"] != signature:
                    raise ServiceError("SEARCH_SCOPE_VIOLATION", 502)
            return hits
        return tuple(await asyncio.gather(search(bm25), search(vector_query)))

    async def build(self, allocation, chunks, vectors):
        validate_vectors(vectors, len(chunks), allocation["dimension"])
        name = await self.index(allocation["generation"], allocation["embeddingSignature"], allocation["dimension"])
        for offset in range(0, len(chunks), 100):
            lines, expected_ids = [], []
            for chunk, vector in zip(chunks[offset:offset + 100], vectors[offset:offset + 100], strict=True):
                identifier = ":".join([chunk["tenantId"], chunk["manifestId"], allocation["indexBuildId"], chunk["chunkId"]])
                expected_ids.append(identifier)
                body = {"tenant_id": chunk["tenantId"], "kb_id": chunk["kbId"], "document_id": chunk["documentId"],
                        "version_id": chunk["versionId"], "manifest_id": chunk["manifestId"],
                        "index_build_id": allocation["indexBuildId"], "chunk_id": chunk["chunkId"],
                        "chunk_ordinal": chunk["chunkOrdinal"], "content": chunk["content"],
                        "content_hash": chunk["contentSha256"], "embedding_signature": allocation["embeddingSignature"],
                        "embedding": vector, "heading_path": chunk["headingPath"], "title": "",
                        "page_start": chunk["pageStart"], "page_end": chunk["pageEnd"], "schema_revision": "1"}
                lines.extend([encoded({"index": {"_index": name, "_id": identifier}}), encoded(body)])
            result = await self.call("POST", "/_bulk", content=b"\n".join(lines) + b"\n",
                                     headers={"Content-Type": "application/x-ndjson"})
            items = result.get("items", [])
            if result.get("errors") or len(items) != len(expected_ids):
                raise ServiceError("INDEX_BULK_PARTIAL_FAILURE", 502, True)
            for item, identifier in zip(items, expected_ids, strict=True):
                entry = item.get("index", {})
                if entry.get("status") not in {200, 201} or entry.get("_id") != identifier or entry.get("error"):
                    raise ServiceError("INDEX_BULK_PARTIAL_FAILURE", 502, True)
        refreshed = await self.call("POST", f"/{name}/_refresh")
        if refreshed.get("_shards", {}).get("failed", 0):
            raise ServiceError("INDEX_REFRESH_FAILED", 502, True)
        first = chunks[0]
        filters = [{"term": {"tenant_id": first["tenantId"]}}, {"term": {"manifest_id": first["manifestId"]}},
                   {"term": {"index_build_id": allocation["indexBuildId"]}},
                   {"term": {"embedding_signature": allocation["embeddingSignature"]}}]
        count = await self.call("POST", f"/{name}/_count", json={"query": {"bool": {"filter": filters}}})
        if count.get("count") != len(chunks) or count.get("_shards", {}).get("failed", 0):
            raise ServiceError("INDEX_VISIBILITY_MISMATCH", 502, True)
        return {**allocation, "expectedChunks": len(chunks), "indexedChunks": len(chunks),
                "checksum": digest(encoded([[c["chunkId"], c["contentSha256"]] for c in chunks]))}

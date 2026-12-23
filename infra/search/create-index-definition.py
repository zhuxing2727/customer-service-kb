"""Emit an exact dimension/signature-bound OpenSearch create-index request body."""

import argparse
import json
import re


def definition(signature, dimension, replicas=1):
    if not re.fullmatch(r"[a-f0-9]{64}", signature) or not 1 <= dimension <= 65536:
        raise ValueError("INVALID_EMBEDDING_PROFILE")
    properties = {key: {"type": "keyword"} for key in (
        "tenant_id", "kb_id", "document_id", "version_id", "manifest_id", "index_build_id", "chunk_id",
        "content_hash", "embedding_signature", "schema_revision")}
    properties.update({key: {"type": "text", "analyzer": "cskb_zh"} for key in ("title", "heading_path", "content")})
    properties.update({key: {"type": "integer"} for key in ("chunk_ordinal", "page_start", "page_end")})
    properties["created_at"] = {"type": "date"}
    properties["embedding"] = {"type": "knn_vector", "dimension": dimension,
        "method": {"name": "hnsw", "engine": "faiss", "space_type": "cosinesimil"}}
    return {"settings": {"number_of_shards": 1, "number_of_replicas": replicas, "index.knn": True,
                          "analysis": {"analyzer": {"cskb_zh": {"type": "cjk"}}}},
            "mappings": {"dynamic": "strict", "_meta": {"embedding_signature": signature, "schema_revision": "1"},
                         "properties": properties}}


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--signature", required=True)
    parser.add_argument("--dimension", type=int, required=True)
    parser.add_argument("--replicas", type=int, default=1)
    args = parser.parse_args()
    print(json.dumps(definition(args.signature, args.dimension, args.replicas), indent=2))

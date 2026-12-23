"""Explicit local/test adapter. Usage is labeled ESTIMATED, never billed as real."""

import asyncio
import hashlib

from cskb_ai.core.errors import ServiceError


class SyntheticProvider:
    def __init__(self, profile, environment, enabled, mode="normal"):
        if environment not in {"local", "test"} or not enabled:
            raise ServiceError("SYNTHETIC_PROVIDER_DISABLED", 503)
        self.profile, self.mode = profile, mode
        self.closed = False

    def measured(self, inputs, outputs=0):
        return {"inputTokens": inputs, "outputTokens": outputs, "usageStatus": "ESTIMATED",
                "providerRequestId": "synthetic-local"}

    async def embed(self, texts):
        if self.mode == "429":
            raise ServiceError("MODEL_RATE_LIMITED", 429, True)
        vectors = []
        for text in texts:
            raw = hashlib.sha256(text.encode()).digest()
            vectors.append([(raw[i % 32] + 1) / 256 for i in range(self.profile.dimension)])
        return {"vectors": vectors, "usage": self.measured(sum(len(t.encode()) for t in texts))}

    async def chat(self, messages, max_tokens):
        try:
            if self.mode == "429":
                raise ServiceError("MODEL_RATE_LIMITED", 429, True)
            if self.mode == "delay":
                await asyncio.sleep(120)
            text = "Synthetic local answer [1]"
            if self.mode == "bad-citation":
                text = "Synthetic local answer [99]"
            for part in (text[:10], text[10:]):
                await asyncio.sleep(0)
                yield {"text": part}
                if self.mode == "disconnect":
                    raise ServiceError("MODEL_STREAM_INTERRUPTED", 502)
            if self.mode != "missing-usage":
                yield {"usage": self.measured(sum(len(m["content"].encode()) for m in messages), len(text))}
            yield {"finishReason": "STOP"}
        finally:
            self.closed = True

    async def rerank(self, query, evidence):
        terms = set(query.lower().split())
        return {"items": [{"evidenceId": e["evidenceId"], "score": float(len(terms & set(e["content"].lower().split())))} for e in evidence],
                "usage": self.measured(sum(len(e["content"].encode()) for e in evidence))}

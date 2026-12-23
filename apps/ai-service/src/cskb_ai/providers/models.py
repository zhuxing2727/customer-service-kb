import asyncio
import ipaddress
import json
import math
import socket
from dataclasses import dataclass
from urllib.parse import urlsplit

import httpx

from cskb_ai.core.errors import ServiceError


@dataclass(frozen=True)
class ModelProfile:
    profile_id: str
    revision: int
    signature: str
    kind: str
    model: str
    dimension: int = 0
    max_input: int = 16384
    max_output: int = 2000
    base_url: str = ""
    api_key: str = ""
    synthetic: bool = False


def validate_vectors(vectors, count, dimension):
    if len(vectors) != count or any(len(v) != dimension for v in vectors):
        raise ServiceError("EMBEDDING_DIMENSION_MISMATCH", 502)
    if any(not isinstance(x, (float, int)) or isinstance(x, bool) or not math.isfinite(x) for v in vectors for x in v):
        raise ServiceError("INVALID_EMBEDDING_VALUES", 502)
    if any(not any(x != 0 for x in v) for v in vectors):
        raise ServiceError("ZERO_EMBEDDING_VECTOR", 502)
    return vectors


class HttpModelProvider:
    def __init__(self, profile: ModelProfile, client: httpx.AsyncClient, allow_private=False):
        self.profile, self.client, self.allow_private = profile, client, allow_private
        parsed = urlsplit(profile.base_url)
        if parsed.scheme not in {"https", "http"} or not parsed.hostname or parsed.username or parsed.password or parsed.query or parsed.fragment:
            raise ServiceError("INVALID_MODEL_ENDPOINT", 503)
        if not allow_private and parsed.scheme != "https":
            raise ServiceError("MODEL_TLS_REQUIRED", 503)

    async def egress(self):
        parsed = urlsplit(self.profile.base_url)
        addresses = await asyncio.to_thread(socket.getaddrinfo, parsed.hostname, parsed.port or 443, type=socket.SOCK_STREAM)
        if not self.allow_private and any(not ipaddress.ip_address(addr[4][0]).is_global for addr in addresses):
            raise ServiceError("MODEL_EGRESS_DENIED", 403)

    @property
    def headers(self):
        return {"Authorization": "Bearer " + self.profile.api_key}

    async def post(self, path, payload):
        await self.egress()
        try:
            response = await self.client.post(self.profile.base_url.rstrip("/") + path,
                                              json=payload, headers=self.headers, follow_redirects=False)
            if response.status_code == 429:
                raise ServiceError("MODEL_RATE_LIMITED", 429, True)
            if response.status_code != 200:
                raise ServiceError("MODEL_UNAVAILABLE", 502, False)
            if len(response.content) > 16 * 1024 * 1024:
                raise ServiceError("MODEL_RESPONSE_LIMIT", 502)
            return response.json(), response.headers.get("x-request-id")
        except (httpx.HTTPError, ValueError):
            raise ServiceError("MODEL_UNAVAILABLE", 502) from None

    async def embed(self, texts):
        if len(texts) > 100 or sum(len(t.encode()) for t in texts) > self.profile.max_input:
            raise ServiceError("MODEL_INPUT_LIMIT")
        payload, request_id = await self.post("/embeddings", {"model": self.profile.model, "input": list(texts)})
        try:
            rows = sorted(payload["data"], key=lambda row: row["index"])
            if [r["index"] for r in rows] != list(range(len(texts))):
                raise ValueError()
            vectors = validate_vectors([row["embedding"] for row in rows], len(texts), self.profile.dimension)
            return {"vectors": vectors, "usage": usage(payload.get("usage"), request_id)}
        except (KeyError, ValueError, TypeError):
            raise ServiceError("INVALID_EMBEDDING_RESPONSE", 502) from None

    async def chat(self, messages, max_tokens):
        await self.egress()
        payload = {"model": self.profile.model, "messages": list(messages), "max_tokens": max_tokens,
                   "stream": True, "stream_options": {"include_usage": True}, "temperature": 0}
        try:
            async with self.client.stream("POST", self.profile.base_url.rstrip("/") + "/chat/completions",
                                          json=payload, headers=self.headers, follow_redirects=False) as response:
                if response.status_code == 429:
                    raise ServiceError("MODEL_RATE_LIMITED", 429, True)
                if response.status_code != 200:
                    raise ServiceError("MODEL_UNAVAILABLE", 502)
                request_id = response.headers.get("x-request-id")
                done, finish = False, None
                data_lines = []
                async for line in response.aiter_lines():
                    if len(line.encode()) > 131072:
                        raise ServiceError("MODEL_FRAME_LIMIT", 502)
                    if line:
                        if line.startswith("data:"):
                            data_lines.append(line[5:].lstrip())
                        continue
                    if not data_lines:
                        continue
                    data = "\n".join(data_lines);data_lines = []
                    if data == "[DONE]":
                        done = True;break
                    frame = json.loads(data)
                    if "error" in frame:
                        raise ServiceError("MODEL_UNAVAILABLE", 502)
                    for choice in frame.get("choices", []):
                        delta = choice.get("delta", {})
                        if delta.get("tool_calls") or delta.get("function_call"):
                            raise ServiceError("MODEL_TOOL_OUTPUT_REJECTED", 502)
                        if delta.get("content"):
                            yield {"text": delta["content"]}
                        if choice.get("finish_reason"):
                            finish = choice["finish_reason"]
                    if frame.get("usage"):
                        yield {"usage": usage(frame["usage"], request_id)}
                if not done or finish not in {"stop", "length"}:
                    raise ServiceError("MODEL_STREAM_INTERRUPTED", 502)
                yield {"finishReason": "LENGTH" if finish == "length" else "STOP"}
        except (httpx.HTTPError, ValueError, KeyError, TypeError):
            raise ServiceError("MODEL_STREAM_INTERRUPTED", 502) from None

    async def rerank(self, query, evidence):
        payload, request_id = await self.post("/rerank", {"model": self.profile.model, "query": query,
                                                          "documents": [e["content"] for e in evidence]})
        try:
            rows = payload["results"]
            if len(rows) != len(evidence) or {r["index"] for r in rows} != set(range(len(evidence))):
                raise ValueError()
            items = [{"evidenceId": evidence[r["index"]]["evidenceId"], "score": r["relevance_score"]} for r in rows]
            if any(not math.isfinite(i["score"]) for i in items):
                raise ValueError()
            return {"items": items, "usage": usage(payload.get("usage"), request_id)}
        except (KeyError, IndexError, ValueError, TypeError):
            raise ServiceError("INVALID_RERANK_RESPONSE", 502) from None


def usage(value, request_id=None):
    if not value or not isinstance(value.get("prompt_tokens", value.get("total_tokens")), int):
        return {"inputTokens": None, "outputTokens": None, "usageStatus": "UNKNOWN", "providerRequestId": request_id}
    inputs = value.get("prompt_tokens", value.get("total_tokens"))
    outputs = value.get("completion_tokens", 0)
    if inputs < 0 or not isinstance(outputs, int) or outputs < 0:
        raise ServiceError("INVALID_MODEL_USAGE", 502)
    return {"inputTokens": inputs, "outputTokens": outputs, "usageStatus": "ACTUAL", "providerRequestId": request_id}

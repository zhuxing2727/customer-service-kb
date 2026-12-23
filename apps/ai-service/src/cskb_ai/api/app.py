import json
import os
from contextlib import asynccontextmanager
from datetime import datetime, timezone

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse, StreamingResponse

from cskb_ai.clients.control import context
from cskb_ai.core import contracts
from cskb_ai.core.errors import ServiceError
from cskb_ai.core.security import ServiceIdentity, authorize
from cskb_ai.core.settings import Settings
from cskb_ai.rag.generation import approved
from cskb_ai.rag.retrieval import owner
from cskb_ai.runtime import build_runtime

PERMISSIONS = {"/internal/v1/retrieval/search": "retrieval:search",
               "/internal/v1/generation/stream": "generation:stream",
               "/internal/v1/query/rewrite": "query:rewrite", "/internal/v1/rerank": "rerank",
               "/internal/v1/turns/{turnId}/cancel": "turn:cancel"}


def envelope(data, request_id="health", code="OK", message="OK"):
    return {"code": code, "message": message, "data": data, "requestId": request_id,
            "timestamp": datetime.now(timezone.utc).isoformat()}


def create_app(settings=None, runtime=None, identity=None):
    config = settings or Settings.from_env(os.environ, "api")
    env = config.options
    verifier = identity or ServiceIdentity(env.get("CSKB_SERVICE_JWT_SECRET"), require_mtls=env.get("SERVICE_REQUIRE_MTLS") == "true")

    @asynccontextmanager
    async def lifespan(app):
        if app.state.runtime is None:
            app.state.runtime = build_runtime(config)
        try:
            yield
        finally:
            if app.state.runtime:
                await app.state.runtime.close()

    app = FastAPI(title="Customer service KB AI", docs_url=None, redoc_url=None, openapi_url=None, lifespan=lifespan)
    app.state.runtime, app.state.settings = runtime, config

    @app.exception_handler(ServiceError)
    async def failure(request, error):
        return JSONResponse(envelope(None, request.headers.get("x-request-id", "unknown"), error.code, error.code), status_code=error.status)

    async def input_body(request, path, profile_field=None):
        if config.environment in {"staging", "production"} and request.url.scheme != "https":
            raise ServiceError("SERVICE_TLS_REQUIRED", 401)
        claims = verifier.verify(request.headers.get("authorization"), request.headers.get("traceparent"),
                                 request.headers.get("x-request-id"), request.scope.get("extensions", {}).get("tls"),
                                 permission=PERMISSIONS[path])
        raw = bytearray()
        async for part in request.stream():
            raw.extend(part)
            if len(raw) > 1024 * 1024:
                raise ServiceError("REQUEST_BODY_LIMIT", 413)
        try:
            body = json.loads(raw)
        except (ValueError, UnicodeError):
            raise ServiceError("INVALID_JSON", 400) from None
        contracts.request(path, body)
        authorize(body, claims, profile_field)
        context.set({"resourceClaims": {k: claims[k] for k in ("tenantId", "kbIds", "jobId", "turnId", "generation", "authzEpoch") if k in claims},
                     "requestId": request.headers["x-request-id"], "traceparent": request.headers["traceparent"]})
        if app.state.runtime is None:
            raise ServiceError("DEPENDENCY_UNAVAILABLE", 503)
        return body, claims, app.state.runtime

    @app.get("/health/live")
    async def live():
        return envelope({"status": "UP"})

    @app.get("/health/ready")
    async def ready():
        try:
            current = app.state.runtime
            if current is None or not current.ready_config or not verifier.key or not await current.search.ready():
                raise ServiceError("DEPENDENCY_UNAVAILABLE", 503)
            return envelope({"status": "UP"})
        except ServiceError as exc:
            return JSONResponse(envelope({"status": "DOWN"}, code=exc.code, message=exc.code), status_code=503)

    @app.post("/internal/v1/retrieval/search")
    async def retrieval(request: Request):
        body, _, current = await input_body(request, "/internal/v1/retrieval/search", "embeddingProfileSignature")
        result = await current.retrieval.search_candidates(body)
        return envelope(result, request.headers["x-request-id"])

    @app.post("/internal/v1/generation/stream")
    async def generation(request: Request):
        body, claims, current = await input_body(request, "/internal/v1/generation/stream", "chatProfileSignature")
        prepared = current.generation.prepare(body, claims)
        async def frames():
            async for item in current.generation.stream(body, prepared):
                contracts.artifact("sse", item)
                yield "event: " + item["event"] + "\ndata: " + json.dumps(item["data"], ensure_ascii=False, separators=(",", ":")) + "\n\n"
        return StreamingResponse(frames(), media_type="text/event-stream", headers={"Cache-Control": "no-store", "X-Accel-Buffering": "no"})

    @app.post("/internal/v1/turns/{turnId}/cancel", status_code=202)
    async def cancel(turnId: str, request: Request):
        body, _, current = await input_body(request, "/internal/v1/turns/{turnId}/cancel")
        if turnId != body["scope"].get("turnId"):
            raise ServiceError("TURN_SCOPE_MISMATCH", 403)
        return envelope({"accepted": current.generation.cancel(body["scope"]["tenantId"], turnId)}, request.headers["x-request-id"])

    @app.post("/internal/v1/query/rewrite")
    async def rewrite(request: Request):
        body, _, _ = await input_body(request, "/internal/v1/query/rewrite")
        return envelope(contracts.component("RewriteResult", {"query": body["question"], "reasonCode": "REWRITE_DISABLED", "callId": ""}), request.headers["x-request-id"])

    @app.post("/internal/v1/rerank")
    async def rerank(request: Request):
        body, claims, current = await input_body(request, "/internal/v1/rerank")
        approved(body["approvedEvidence"])
        if env.get("RERANK_ENABLED") == "true":
            result = await current.models.operation(claims.get("modelProfileSignature"), "RERANK", owner(body["scope"]), "RERANK",
                (body["query"], body["approvedEvidence"]), sum(len(e["content"].encode()) for e in body["approvedEvidence"]))
        else:
            result = {"items": [{"evidenceId": e["evidenceId"], "score": 1 / (61 + i)} for i, e in enumerate(body["approvedEvidence"])], "callId": ""}
        return envelope(contracts.component("RerankResult", {"items": result["items"], "callId": result["callId"]}), request.headers["x-request-id"])

    return app


app = create_app()

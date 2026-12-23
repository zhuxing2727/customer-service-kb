import time
import uuid
from contextvars import ContextVar

import httpx
import jwt

from cskb_ai.core import contracts
from cskb_ai.core.errors import ServiceError

context: ContextVar[dict] = ContextVar("service_request_context", default={})


class TokenSigner:
    def __init__(self, key, algorithm="HS256", subject="cskb-worker"):
        self.key, self.algorithm, self.subject = key, algorithm, subject

    def __call__(self, permission):
        if not self.key:
            raise ServiceError("CONTROL_IDENTITY_UNCONFIGURED", 503)
        now = int(time.time())
        if len(self.key.encode() if isinstance(self.key, str) else self.key) < 32:
            raise ServiceError("CONTROL_IDENTITY_UNCONFIGURED", 503)
        return jwt.encode({**context.get().get("resourceClaims", {}),
                           "iss": "cskb-control", "aud": "cskb-java", "sub": self.subject,
                           "iat": now, "nbf": now, "exp": now + 60, "jti": str(uuid.uuid4()),
                           "scope": [permission]}, self.key, algorithm=self.algorithm)


class JavaControlClient:
    def __init__(self, client: httpx.AsyncClient, signer):
        self.client, self.signer = client, signer

    async def post(self, path, body, response_type):
        ctx = context.get()
        permission = "model:call" if "/model-calls/" in path else "ingest:control"
        headers = {"Authorization": "Bearer " + self.signer(permission),
                   "X-Request-Id": ctx.get("requestId", str(uuid.uuid4())),
                   "traceparent": ctx.get("traceparent", "00-" + uuid.uuid4().hex + "-" + uuid.uuid4().hex[:16] + "-01")}
        try:
            response = await self.client.post(path, json=body, headers=headers)
            if response.status_code >= 400:
                code = "STALE_FENCE" if response.status_code in {404, 409} else "CONTROL_PLANE_UNAVAILABLE"
                raise ServiceError(code, response.status_code, response.status_code >= 500)
            envelope = response.json()
            if envelope.get("code") != "OK":
                raise ServiceError("CONTROL_PLANE_REJECTED", 409)
            return contracts.component(response_type, envelope["data"])
        except (httpx.HTTPError, ValueError, KeyError):
            raise ServiceError("CONTROL_PLANE_UNAVAILABLE", 503, True) from None

    async def claim(self, job_id, attempt, fence, worker_id):
        return await self.post(f"/internal/v1/ingest-jobs/{job_id}/claim",
                               {"attempt": attempt, "fencingToken": fence, "workerId": worker_id}, "ClaimResult")

    async def heartbeat(self, job_id, attempt, fence, worker_id, stage, progress):
        return await self.post(f"/internal/v1/ingest-jobs/{job_id}/heartbeat",
                               {"attempt": attempt, "fencingToken": fence, "workerId": worker_id,
                                "stage": stage, "progress": progress}, "HeartbeatResult")

    async def allocate(self, job_id, attempt, fence, count):
        return await self.post(f"/internal/v1/ingest-jobs/{job_id}/chunk-id-allocation",
                               {"attempt": attempt, "fencingToken": fence, "chunkCount": count}, "ChunkAllocation")

    async def reserve(self, request):
        contracts.component("ReservationRequest", request)
        return await self.post("/internal/v1/model-calls/reservations", request, "Reservation")

    async def dispatch(self, call_id, revision, signature):
        return await self.post(f"/internal/v1/model-calls/{call_id}/dispatch",
                               {"profileRevision": revision, "modelSignature": signature}, "DispatchResult")

    async def settle(self, call_id, request):
        contracts.component("SettleRequest", request)
        return await self.post(f"/internal/v1/model-calls/{call_id}/settle", request, "SettleResult")

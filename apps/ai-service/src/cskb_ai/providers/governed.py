import asyncio
import contextlib
import uuid

from cskb_ai.core.errors import ServiceError
from cskb_ai.ingestion.artifacts import digest, encoded

UNKNOWN = {"inputTokens": None, "outputTokens": None, "usageStatus": "UNKNOWN", "providerRequestId": None}


class GovernedModels:
    def __init__(self, control, profiles, providers):
        self.control, self.profiles, self.providers = control, profiles, providers

    def profile(self, signature, kind):
        profile = self.profiles.get(signature)
        if profile is None or profile.kind != kind:
            raise ServiceError("MODEL_PROFILE_UNAVAILABLE", 503)
        return profile

    async def start(self, profile, owner, purpose, estimate, maximum=0, call_id=None):
        if estimate > profile.max_input or maximum > profile.max_output:
            raise ServiceError("MODEL_CONTEXT_LIMIT")
        existing = call_id is not None
        call_id = call_id or "call." + uuid.uuid4().hex
        if not existing:
            reservation = await self.control.reserve({"callId": call_id, **owner, "purpose": purpose,
                "modelProfileId": profile.profile_id, "profileRevision": profile.revision,
                "modelSignature": profile.signature, "estimatedInputTokens": estimate, "maxOutputTokens": maximum})
            if reservation["reservationState"] != "RESERVED" or reservation["maxOutputTokens"] < maximum:
                raise ServiceError("MODEL_RESERVATION_DENIED", 429)
        try:
            dispatch = await self.control.dispatch(call_id, profile.revision, profile.signature)
        except (ServiceError, TimeoutError):
            # Dispatch may have committed before its response was lost; never dispatch again.
            with contextlib.suppress(Exception):
                await asyncio.shield(self.settle(profile, call_id, UNKNOWN.copy()))
            raise
        if not dispatch["dispatchAllowed"] or dispatch["reservationState"] != "IN_FLIGHT":
            raise ServiceError("MODEL_ALREADY_DISPATCHED", 409)
        return call_id

    async def settle(self, profile, call_id, usage):
        body = {**usage, "profileRevision": profile.revision, "modelSignature": profile.signature}
        body["usageHash"] = digest(encoded(body))
        await self.control.settle(call_id, body)

    async def operation(self, signature, kind, owner, purpose, inputs, estimate):
        profile = self.profile(signature, kind)
        call_id = await self.start(profile, owner, purpose, estimate)
        measured = UNKNOWN.copy()
        try:
            async with asyncio.timeout(10 if kind == "EMBEDDING" else 3):
                if kind == "EMBEDDING":
                    result = await self.providers[signature].embed(inputs)
                else:
                    result = await self.providers[signature].rerank(inputs[0], inputs[1])
                measured = result["usage"]
                return {**result, "callId": call_id}
        finally:
            # IN_FLIGHT remains durable even when settlement transport fails.
            await asyncio.shield(self.settle(profile, call_id, measured))

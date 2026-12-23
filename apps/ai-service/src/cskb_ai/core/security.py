import re
import time
from datetime import datetime, timezone

import jwt

from cskb_ai.core.errors import ServiceError

TRACE = re.compile(r"00-[a-f0-9]{32}-[a-f0-9]{16}-[a-f0-9]{2}\Z")


class ServiceIdentity:
    def __init__(self, key, issuer="cskb-control", audience="cskb-ai", algorithm="HS256",
                 subjects=("cskb-java",), require_mtls=False):
        self.key = key
        self.issuer = issuer
        self.audience = audience
        self.algorithm = algorithm
        self.subjects = subjects
        self.require_mtls = require_mtls

    def verify(self, authorization, traceparent, request_id, tls=None, permission=None, scheme="https"):
        if not TRACE.fullmatch(traceparent or "") or not request_id or len(request_id) > 128:
            raise ServiceError("INVALID_CORRELATION_HEADERS", 400)
        if not self.key or not authorization or not authorization.startswith("Bearer "):
            raise ServiceError("SERVICE_AUTH_REQUIRED", 401)
        if self.require_mtls and not (tls and tls.get("client_cert_name") and tls.get("client_cert_error") is None):
            raise ServiceError("SERVICE_MTLS_REQUIRED", 401)
        try:
            claims = jwt.decode(authorization[7:], self.key, algorithms=[self.algorithm],
                                issuer=self.issuer, audience=self.audience,
                                options={"require": ["iss", "aud", "sub", "iat", "nbf", "exp", "jti", "tenantId", "scope"]})
            now = time.time()
            if claims["sub"] not in self.subjects or not 0 < claims["exp"] - claims["iat"] <= 60:
                raise ValueError()
            if claims["iat"] > now or not isinstance(claims["scope"], list):
                raise ValueError()
            if not claims["scope"] or any(not isinstance(p, str) for p in claims["scope"]):
                raise ValueError()
            identifier = claims["tenantId"]
            if not isinstance(identifier, str) or not re.fullmatch(r"[1-9][0-9]{0,19}", identifier) or int(identifier) > 18446744073709551615:
                raise ValueError()
            if "kbIds" in claims and (not isinstance(claims["kbIds"], list) or
                    any(not isinstance(k, str) or not re.fullmatch(r"[1-9][0-9]{0,19}", k) or int(k) > 18446744073709551615 for k in claims["kbIds"])):
                raise ValueError()
            for field in ("maxCandidates", "maxOutputTokens", "profileRevision", "authzEpoch"):
                if field in claims and (type(claims[field]) is not int or claims[field] < 0):
                    raise ValueError()
            import uuid
            uuid.UUID(claims["jti"])
            if self.algorithm == "HS256" and len(self.key.encode() if isinstance(self.key, str) else self.key) < 32:
                raise ValueError()
            if permission and permission not in claims["scope"]:
                raise ServiceError("SERVICE_SCOPE_DENIED", 403)
            return claims
        except (jwt.PyJWTError, ValueError, TypeError, KeyError):
            raise ServiceError("INVALID_SERVICE_IDENTITY", 401) from None


def authorize(body, claims, profile_field=None):
    scope, signed = body["scope"], claims
    for key in ("tenantId", "authzEpoch", "turnId", "jobId", "generation"):
        if scope.get(key) != signed.get(key):
            raise ServiceError("SCOPE_MISMATCH", 403)
    if not set(scope["kbIds"]).issubset(set(signed.get("kbIds", []))):
        raise ServiceError("KB_SCOPE_MISMATCH", 403)
    try:
        expires = datetime.fromisoformat(scope["expiresAt"].replace("Z", "+00:00"))
        if expires.tzinfo is None or not datetime.now(timezone.utc).timestamp() < expires.timestamp() < claims["exp"] + 1:
            raise ValueError()
    except (ValueError, TypeError):
        raise ServiceError("SCOPE_EXPIRED", 401) from None
    if profile_field and body[profile_field] != signed.get("modelProfileSignature"):
        raise ServiceError("MODEL_SCOPE_MISMATCH", 403)
    if "kbIds" in body and not set(body["kbIds"]).issubset(scope["kbIds"]):
        raise ServiceError("KB_SCOPE_MISMATCH", 403)
    if "generation" in body and body["generation"] != signed.get("generation"):
        raise ServiceError("GENERATION_SCOPE_MISMATCH", 403)
    if body.get("topK", 0) > signed.get("maxCandidates", 0):
        raise ServiceError("CANDIDATE_SCOPE_LIMIT", 403)
    if body.get("maxTokens", 0) > signed.get("maxOutputTokens", 0):
        raise ServiceError("OUTPUT_SCOPE_LIMIT", 403)

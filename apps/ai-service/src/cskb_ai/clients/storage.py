import asyncio
from datetime import datetime, timezone
from urllib.parse import unquote, urlsplit

import httpx
from botocore.exceptions import ClientError

from cskb_ai.core.errors import ServiceError
from cskb_ai.ingestion.artifacts import digest


def origin(url):
    parsed = urlsplit(url)
    if parsed.scheme not in {"http", "https"} or not parsed.hostname or parsed.username or parsed.password or parsed.fragment:
        raise ServiceError("INVALID_STORAGE_REFERENCE", 403)
    return parsed.scheme, parsed.hostname.lower(), parsed.port or (443 if parsed.scheme == "https" else 80)


class S3ObjectStore:
    def __init__(self, client, bucket, http: httpx.AsyncClient, allowed_origins):
        self.client, self.bucket, self.http = client, bucket, http
        self.origins = {origin(value) for value in allowed_origins}

    async def read_restricted(self, reference, max_bytes):
        try:
            expiry = datetime.fromisoformat(reference["expiresAt"].replace("Z", "+00:00"))
            if expiry.tzinfo is None or expiry <= datetime.now(timezone.utc):
                raise ServiceError("SOURCE_REFERENCE_EXPIRED", 403)
            url = reference["url"]
            if origin(url) not in self.origins:
                raise ServiceError("STORAGE_ORIGIN_DENIED", 403)
            path = unquote(urlsplit(url).path)
            if ".." in path.split("/") or "\\" in path or "%" in path:
                raise ServiceError("INVALID_STORAGE_REFERENCE", 403)
            prefixes = reference.get("allowedPrefixes", [])
            if not prefixes or not any(path.lstrip("/").startswith(p) or path.lstrip("/").startswith(self.bucket + "/" + p) for p in prefixes):
                raise ServiceError("SOURCE_SCOPE_MISMATCH", 403)
            data = bytearray()
            async with self.http.stream("GET", url, follow_redirects=False) as response:
                if response.status_code != 200:
                    raise ServiceError("SOURCE_READ_FAILED", 502, True)
                if int(response.headers.get("content-length", 0)) > max_bytes:
                    raise ServiceError("SOURCE_SIZE_LIMIT")
                async for part in response.aiter_bytes():
                    data.extend(part)
                    if len(data) > max_bytes:
                        raise ServiceError("SOURCE_SIZE_LIMIT")
            if digest(data) != reference["sha256"]:
                raise ServiceError("SOURCE_DIGEST_MISMATCH")
            return bytes(data)
        except (httpx.HTTPError, ValueError, KeyError):
            raise ServiceError("SOURCE_READ_FAILED", 502, True) from None

    async def put_immutable(self, key, data, content_type):
        if not key.startswith(("artifacts/", "originals/")) or ".." in key.split("/") or "\\" in key:
            raise ServiceError("INVALID_OBJECT_KEY", 403)
        def write():
            try:
                result = self.client.put_object(Bucket=self.bucket, Key=key, Body=data,
                                                ContentType=content_type, IfNoneMatch="*",
                                                Metadata={"sha256": digest(data)}, ServerSideEncryption="AES256")
                version = result.get("VersionId")
            except ClientError as exc:
                if exc.response["Error"]["Code"] not in {"PreconditionFailed", "412"}:
                    raise ServiceError("ARTIFACT_WRITE_FAILED", 502, True) from None
                existing = self.client.get_object(Bucket=self.bucket, Key=key)
                body = existing["Body"]
                try:
                    if digest(body.read(len(data) + 1)) != digest(data):
                        raise ServiceError("IMMUTABLE_ARTIFACT_CONFLICT", 409)
                finally:
                    body.close()
                version = existing.get("VersionId")
            return {"objectKey": key, "versionId": version, "sha256": digest(data), "byteLength": len(data)}
        return await asyncio.to_thread(write)

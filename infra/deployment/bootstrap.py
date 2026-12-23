"""Initialize local storage, queue topology, search index and shared model configuration."""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import secrets
import urllib.parse

import boto3
from botocore.config import Config
import httpx


def main():
    env = os.environ
    if env.get("APP_ENV") != "local":
        raise RuntimeError("LOCAL_SETUP_ONLY")
    config = Path("/config")
    config.mkdir(exist_ok=True)
    mode = env.get("MODEL_MODE", "demo")
    if mode not in {"demo", "openai-compatible"}:
        raise ValueError("MODEL_MODE must be demo or openai-compatible")
    real = mode == "openai-compatible"
    if real and not env.get("MODEL_API_KEY"):
        raise ValueError("MODEL_API_KEY is required in openai-compatible mode")
    profiles = []
    catalog = []
    for kind, pid, name, dimension in (
        ("EMBEDDING", "1900", env.get("EMBEDDING_MODEL", "text-embedding-3-small") if real else "synthetic-sha256-v1", int(env.get("EMBEDDING_DIMENSION", "1536")) if real else 3),
        ("CHAT", "1910", env.get("CHAT_MODEL", "gpt-4o-mini") if real else "synthetic-chat-v1", None),
    ):
        profile = {"profileId": pid, "profileRevision": 1, "kind": kind, "model": name,
                   "maxInputTokens": 16384, "maxOutputTokens": 2000 if kind == "CHAT" else 0,
                   "synthetic": not real}
        if dimension:
            if not 1 <= dimension <= 65536:
                raise ValueError("INVALID_EMBEDDING_DIMENSION")
            profile["dimension"] = dimension
        if real:
            profile.update(baseUrl=env.get("MODEL_BASE_URL", "https://api.openai.com/v1"), apiKeyEnv="MODEL_API_KEY")
        signature = hashlib.sha256(json.dumps(profile, sort_keys=True).encode()).hexdigest()
        profile["signature"] = signature
        profiles.append(profile)
        catalog.append({"tenantId": "1000", "profileId": pid, "revision": 1,
                        "configSignature": signature, "modelType": kind, "dimension": dimension,
                        "currency": "USD", "inputPerMillion": 0, "outputPerMillion": 0,
                        "pricingRevision": "local-unpriced-v1"})
    generation = {"local-v1": {"physicalIndex": "kb_chunks_glocal_v1", "embeddingSignature": profiles[0]["signature"], "dimension": profiles[0]["dimension"]}}
    # Never replace a live dataset's model configuration under an existing physical index.
    model_file = config / "models.json"
    if model_file.exists() and json.loads(model_file.read_text()) != profiles:
        raise RuntimeError("MODEL_CONFIGURATION_CHANGED: start a new Compose project for a fresh dataset")
    for name, value in (("models.json", profiles), ("catalog.json", catalog), ("generations.json", generation)):
        (config / name).write_text(json.dumps(value, indent=2), encoding="utf-8")
    if not (config / "cursor.key").exists():
        import base64
        (config / "cursor.key").write_text(base64.b64encode(secrets.token_bytes(32)).decode())
    Path("/ledger").mkdir(exist_ok=True)
    os.chown("/ledger", 10001, 10001)

    with httpx.Client(timeout=30, trust_env=False) as client:
        vhost = urllib.parse.quote(env["RABBITMQ_VHOST"], safe="")
        rabbit = "http://rabbitmq:15672/api"
        auth = (env["RABBITMQ_USERNAME"], env["RABBITMQ_PASSWORD"])
        def put(path, body):
            response = client.put(rabbit + path, json=body, auth=auth)
            response.raise_for_status()
        for exchange in ("kb.commands", "kb.events", "kb.dlx"):
            put(f"/exchanges/{vhost}/{exchange}", {"type": "direct", "durable": True, "auto_delete": False, "arguments": {}})
        for short in ("ingest", "cleanup", "ingest-result", "cleanup-result"):
            for suffix in ("q", "dlq"):
                queue = f"kb.{short}.{suffix}"
                arguments = {"x-queue-type": "quorum"}
                if suffix == "q":
                    arguments.update({"x-dead-letter-exchange": "kb.dlx", "x-dead-letter-routing-key": f"kb.{short}.dlq"})
                put(f"/queues/{vhost}/{queue}", {"durable": True, "auto_delete": False, "arguments": arguments})
        bindings = [("kb.commands", "kb.ingest.q", "document.ingest.v1"),
                    ("kb.commands", "kb.cleanup.q", "document.cleanup.v1")]
        for kind in ("ingest", "cleanup"):
            for outcome in ("completed", "failed"):
                bindings.append(("kb.events", f"kb.{kind}-result.q", f"document.{kind}.{outcome}.v1"))
        for short in ("ingest", "cleanup", "ingest-result", "cleanup-result"):
            bindings.append(("kb.dlx", f"kb.{short}.dlq", f"kb.{short}.dlq"))
        for exchange, queue, key in bindings:
            response = client.post(f"{rabbit}/bindings/{vhost}/e/{exchange}/q/{queue}", auth=auth, json={"routing_key": key, "arguments": {}})
            response.raise_for_status()

        spec = importlib.util.spec_from_file_location("index_definition", "/search/create-index-definition.py")
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        target = "http://opensearch:9200/kb_chunks_glocal_v1"
        expected = module.definition(profiles[0]["signature"], profiles[0]["dimension"], 0)
        exists = client.head(target)
        if exists.status_code == 404:
            client.put(target, json=expected).raise_for_status()
        else:
            exists.raise_for_status()
            mapping = client.get(target + "/_mapping")
            mapping.raise_for_status()
            actual = mapping.json()["kb_chunks_glocal_v1"]["mappings"]
            if actual.get("_meta") != expected["mappings"]["_meta"] or actual["properties"]["embedding"]["dimension"] != profiles[0]["dimension"]:
                raise RuntimeError("EXISTING_INDEX_CONFIGURATION_MISMATCH")

    s3 = boto3.client("s3", endpoint_url=env["S3_ENDPOINT_URL"], region_name="us-east-1",
                      aws_access_key_id=env["S3_ACCESS_KEY_ID"], aws_secret_access_key=env["S3_SECRET_ACCESS_KEY"],
                      config=Config(s3={"addressing_style": "path"}))
    from botocore.exceptions import ClientError
    try:
        s3.head_bucket(Bucket="cskb-local")
    except ClientError as exc:
        if exc.response["ResponseMetadata"]["HTTPStatusCode"] != 404:
            raise
        s3.create_bucket(Bucket="cskb-local")
    s3.put_bucket_versioning(Bucket="cskb-local", VersioningConfiguration={"Status": "Enabled"})
    print(f"Local infrastructure initialized. Model mode: {mode}", flush=True)


if __name__ == "__main__":
    main()

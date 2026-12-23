import json
from dataclasses import dataclass
from pathlib import Path

import boto3
import httpx
from botocore.config import Config

from cskb_ai.clients.control import JavaControlClient, TokenSigner
from cskb_ai.clients.search import OpenSearchIndex
from cskb_ai.clients.storage import S3ObjectStore, origin
from cskb_ai.core.errors import ServiceError
from cskb_ai.providers.governed import GovernedModels
from cskb_ai.providers.models import HttpModelProvider, ModelProfile
from cskb_ai.providers.synthetic import SyntheticProvider
from cskb_ai.rag.generation import GenerationService
from cskb_ai.rag.retrieval import RetrievalService


@dataclass
class Runtime:
    control: object
    search: object
    models: GovernedModels
    generation: GenerationService
    retrieval: RetrievalService
    store: object = None
    clients: tuple = ()
    ready_config: bool = True

    async def close(self):
        for run in list(self.generation.active.values()):
            run.cancel()
        for client in self.clients:
            await client.aclose()


def build_runtime(settings):
    env = settings.options
    required = [settings.java_control_url, settings.opensearch_url, env.get("CSKB_SERVICE_JWT_SECRET"),
                env.get("MODEL_PROFILES_FILE"), env.get("SEARCH_GENERATIONS_FILE")]
    if not all(required):
        return None
    verify = env.get("SERVICE_CA_FILE", True)
    cert = (env["SERVICE_CLIENT_CERT"], env["SERVICE_CLIENT_KEY"]) if env.get("SERVICE_CLIENT_CERT") else None
    options = {"timeout": httpx.Timeout(30, connect=2, pool=2), "verify": verify,
               "trust_env": False, "follow_redirects": False, "limits": httpx.Limits(max_connections=30, max_keepalive_connections=20)}
    if cert:
        options["cert"] = cert
    control_http = httpx.AsyncClient(base_url=settings.java_control_url, **options)
    search_http = httpx.AsyncClient(base_url=settings.opensearch_url,
        auth=(env["OPENSEARCH_USERNAME"], env["OPENSEARCH_PASSWORD"]) if env.get("OPENSEARCH_USERNAME") else None, **options)
    object_http = httpx.AsyncClient(**options)
    provider_http = httpx.AsyncClient(timeout=httpx.Timeout(30, connect=2, pool=2), trust_env=False,
                                     follow_redirects=False, limits=httpx.Limits(max_connections=20))
    clients = (control_http, search_http, object_http, provider_http)
    control = JavaControlClient(control_http, TokenSigner(env["CSKB_SERVICE_JWT_SECRET"]))
    generations = json.loads(Path(env["SEARCH_GENERATIONS_FILE"]).read_text(encoding="utf-8"))
    search = OpenSearchIndex(search_http, generations)
    profiles, providers = {}, {}
    for value in json.loads(Path(env["MODEL_PROFILES_FILE"]).read_text(encoding="utf-8")):
        signature = value["signature"]
        if signature in profiles:
            raise ServiceError("DUPLICATE_MODEL_PROFILE", 503)
        base_url = value.get("baseUrl", "")
        if settings.environment in {"staging", "production"} and base_url and origin(base_url)[0] != "https":
            raise ServiceError("MODEL_TLS_REQUIRED", 503)
        profile = ModelProfile(profile_id=value["profileId"], revision=value["profileRevision"],
            signature=signature, kind=value["kind"], model=value["model"], dimension=value.get("dimension", 0),
            max_input=value.get("maxInputTokens", 16384), max_output=value.get("maxOutputTokens", 2000),
            base_url=base_url, api_key=env.get(value.get("apiKeyEnv", ""), ""), synthetic=value.get("synthetic", False))
        if profile.synthetic:
            provider = SyntheticProvider(profile, settings.environment, env.get("ALLOW_SYNTHETIC_MODELS") == "true",
                                         value.get("syntheticMode", "normal"))
        else:
            if not profile.api_key:
                raise ServiceError("MODEL_CREDENTIAL_UNCONFIGURED", 503)
            provider = HttpModelProvider(profile, provider_http,
                allow_private=settings.environment in {"local", "test"} and env.get("ALLOW_LOCAL_MODEL_TRANSPORT") == "true")
        profiles[signature], providers[signature] = profile, provider
    models = GovernedModels(control, profiles, providers)
    generation = GenerationService(models, env.get("PROMPT_VERSIONS", "rag-v1").split(","))
    store = None
    if settings.role == "worker":
        if not env.get("S3_BUCKET") or not env.get("S3_ENDPOINT_URL"):
            raise ServiceError("STORAGE_UNCONFIGURED", 503)
        if settings.environment in {"staging", "production"} and origin(env["S3_ENDPOINT_URL"])[0] != "https":
            raise ServiceError("STORAGE_TLS_REQUIRED", 503)
        s3 = boto3.client("s3", endpoint_url=env["S3_ENDPOINT_URL"],
                          region_name=env.get("AWS_REGION", "us-east-1"),
                          config=Config(connect_timeout=2, read_timeout=30, retries={"max_attempts": 1},
                                        s3={"addressing_style": "path"}), verify=verify)
        store = S3ObjectStore(s3, env["S3_BUCKET"], object_http,
                              env.get("OBJECT_STORAGE_ALLOWED_ORIGINS", env["S3_ENDPOINT_URL"]).split(","))
    return Runtime(control, search, models, generation, RetrievalService(models, search), store, clients)

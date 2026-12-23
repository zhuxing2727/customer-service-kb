from dataclasses import dataclass, field
from collections.abc import Mapping
from urllib.parse import urlsplit


@dataclass(frozen=True)
class Settings:
    environment: str
    role: str
    java_control_url: str | None
    opensearch_url: str | None
    rabbitmq_url: str | None
    options: Mapping[str, str] = field(default_factory=dict, repr=False)

    @classmethod
    def from_env(cls, env: Mapping[str, str], role: str):
        environment = env.get("APP_ENV", "local")
        if environment not in {"local", "test", "staging", "production"} or role not in {"api", "worker"}:
            raise ValueError("INVALID_RUNTIME_PROFILE")
        names = ("JAVA_CONTROL_URL", "OPENSEARCH_URL", "RABBITMQ_URL")
        values = [env.get(name) for name in names]
        if environment in {"staging", "production"} and not all(values):
            raise ValueError("MISSING_REQUIRED_SERVICE_CONFIGURATION")
        for name, value in zip(names, values):
            if value:
                parsed = urlsplit(value)
                allowed = {"amqp", "amqps"} if name == "RABBITMQ_URL" else {"http", "https"}
                if parsed.scheme not in allowed or not parsed.hostname:
                    raise ValueError("INVALID_SERVICE_URL: " + name)
                if environment in {"staging", "production"} and parsed.scheme not in {"https", "amqps"}:
                    raise ValueError("TLS_REQUIRED: " + name)
        secret = env.get("CSKB_SERVICE_JWT_SECRET", "")
        if secret and len(secret.encode()) < 32:
            raise ValueError("SERVICE_JWT_SECRET_TOO_SHORT")
        return cls(environment, role, *values, dict(env))

    @property
    def configured(self):
        return bool(self.java_control_url and self.opensearch_url and self.rabbitmq_url)

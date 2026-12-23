"""Validate exact frozen wire schemas, including formats and unsigned ID bounds."""

import json
from pathlib import Path

from jsonschema import Draft202012Validator, FormatChecker, RefResolver

from cskb_ai.core.errors import ServiceError

ROOT = Path(__file__).resolve().parent.parent / "resources"
OPENAPI = json.loads((ROOT / "internal.openapi.json").read_text(encoding="utf-8"))


def validate(value, schema, document=None):
    try:
        validator = Draft202012Validator(
            schema, resolver=RefResolver.from_schema(document or schema),
            format_checker=FormatChecker(),
        )
        validator.validate(value)
        _ids(value)
    except Exception as exc:
        if isinstance(exc, ServiceError):
            raise
        raise ServiceError("CONTRACT_VALIDATION_FAILED") from None
    return value


def _ids(value):
    if isinstance(value, dict):
        for key, item in value.items():
            if key.endswith("Id") and isinstance(item, str) and item.isdecimal():
                if not 0 < int(item) <= 18446744073709551615:
                    raise ServiceError("INVALID_RESOURCE_ID")
            if key in {"kbIds", "chunkIds"} and isinstance(item, list):
                if any(not isinstance(i, str) or not i.isascii() or not i.isdecimal() or not 0 < int(i) <= 18446744073709551615 for i in item):
                    raise ServiceError("INVALID_RESOURCE_ID")
            _ids(item)
    elif isinstance(value, list):
        for item in value:
            _ids(item)


def request(path, body):
    schema = OPENAPI["paths"][path]["post"]["requestBody"]["content"]["application/json"]["schema"]
    return validate(body, schema, OPENAPI)


def component(name, value):
    return validate(value, OPENAPI["components"]["schemas"][name], OPENAPI)


def artifact(name, value):
    schema = json.loads((ROOT / (name + ".schema.json")).read_text(encoding="utf-8"))
    return validate(value, schema)

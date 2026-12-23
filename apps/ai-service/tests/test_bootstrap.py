import ast
import json
from pathlib import Path
import unittest
import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))
from cskb_ai.api.app import create_app
from cskb_ai.core.settings import Settings


class BootstrapTest(unittest.IsolatedAsyncioTestCase):
    async def test_liveness_and_readiness_through_asgi(self):
        app = create_app(Settings.from_env({}, "api"))
        for path, expected in [("/health/live", 200), ("/health/ready", 503)]:
            messages = []
            async def receive():
                return {"type": "http.request", "body": b"", "more_body": False}
            async def send(message):
                messages.append(message)
            await app({"type": "http", "asgi": {"version": "3.0"}, "http_version": "1.1",
                       "method": "GET", "scheme": "http", "path": path, "raw_path": path.encode(),
                       "query_string": b"", "headers": [], "server": ("test", 80), "client": ("test", 123)}, receive, send)
            self.assertEqual(expected, next(m["status"] for m in messages if m["type"] == "http.response.start"))
            body = b"".join(m.get("body", b"") for m in messages if m["type"] == "http.response.body")
            self.assertIn("code", json.loads(body))

    def test_production_missing_configuration_fails(self):
        with self.assertRaisesRegex(ValueError, "MISSING_REQUIRED"):
            Settings.from_env({"APP_ENV": "production"}, "worker")

    def test_production_plaintext_endpoint_fails(self):
        with self.assertRaisesRegex(ValueError, "TLS_REQUIRED"):
            Settings.from_env({"APP_ENV": "production", "JAVA_CONTROL_URL": "http://java:8080",
                               "OPENSEARCH_URL": "https://search:9200", "RABBITMQ_URL": "amqps://mq:5671"}, "api")

    def test_online_api_does_not_import_worker(self):
        api = Path(__file__).resolve().parents[1] / "src/cskb_ai/api"
        for source in api.rglob("*.py"):
            for node in ast.walk(ast.parse(source.read_text())):
                if isinstance(node, ast.ImportFrom):
                    self.assertNotIn("worker", node.module or "")
                elif isinstance(node, ast.Import):
                    for alias in node.names:
                        self.assertNotIn("worker", alias.name)


if __name__ == "__main__":
    unittest.main(verbosity=2)

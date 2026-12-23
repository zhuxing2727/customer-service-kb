"""Exercise the real web proxy -> Java -> worker -> search -> SSE path."""
import json
import os
import time
import urllib.parse
import uuid
import httpx


def main():
    base = os.getenv("BASE_URL", "http://127.0.0.1:18080").rstrip("/")
    origin = os.getenv("PUBLIC_ORIGIN", base)
    with httpx.Client(base_url=base, timeout=180, trust_env=False) as client:
        response = client.get("/")
        response.raise_for_status()
        assert '<div id="root">' in response.text, "Web application was not served"
        csrf = ""
        tenant = ""

        def api(path, body=None, method="GET", key=None):
            headers = {"Origin": origin}
            if csrf:
                headers["X-CSRF-Token"] = csrf
            if tenant:
                headers["X-Tenant-Id"] = tenant
            if key:
                headers["Idempotency-Key"] = key
            response = client.request(method, "/api/v1" + path, json=body, headers=headers)
            if not response.is_success:
                raise AssertionError(f"{method} {path}: {response.status_code} {response.text}")
            envelope = response.json()
            assert envelope["code"] == "OK", envelope
            return envelope["data"]

        csrf = api("/auth/csrf")["token"]
        api("/auth/login", {"loginName": os.getenv("DEMO_LOGIN", "admin"), "password": os.getenv("DEMO_PASSWORD", "LocalDemo123!")}, "POST")
        csrf = api("/auth/csrf")["token"]
        me = api("/auth/me")
        assert not me["passwordChangeRequired"]
        tenant = me["tenants"][0]["tenantId"]
        existing = os.getenv("VERIFY_SESSION_ID")
        if existing:
            messages = api(f"/chat/sessions/{existing}/messages")["items"]
            cited = [m for m in messages if m.get("citations") and m.get("content")]
            assert cited, messages
            source = api(f"/chat/messages/{cited[-1]['messageId']}/citations/{cited[-1]['citations'][0]['citationNo']}")
            assert source.get("excerpt"), source
            print(json.dumps({"result": "PASS", "checks": ["restart-login", "persisted-message", "persisted-citation"], "sessionId": existing}), flush=True)
            return
        tag = uuid.uuid4().hex[:10]
        kb = api("/knowledge-bases", {"name": "smoke-" + tag, "description": "Deployment integration check"}, "POST")
        kb_id = kb["kbId"]
        content = ("# 退款政策\n\n退款政策：客户在购买后七天内可以申请退款。请提供订单号。\nRefunds are available within seven days of purchase. Provide your order number.\n" + tag).encode()
        upload = api("/uploads", {"kbId": kb_id, "fileName": "refund-policy.md", "size": len(content), "mime": "text/markdown"}, "POST", str(uuid.uuid4()))
        public = urllib.parse.urlsplit(upload["uploadUrl"])
        # Use Compose DNS while preserving the exact signed public Host.
        path = public.path + "?" + public.query
        headers = dict(upload["requiredHeaders"], Host=public.netloc)
        with httpx.Client(timeout=30, trust_env=False) as object_client:
            put = object_client.put(base + path, content=content, headers=headers)
            assert put.is_success, f"Presigned upload failed: {put.status_code} {put.text}"
        accepted = api(f"/uploads/{upload['fileObjectId']}/complete", {"title": "退款政策"}, "POST", str(uuid.uuid4()))
        job_id = accepted["jobId"]
        deadline = time.monotonic() + 180
        while True:
            job = api(f"/jobs/{job_id}")
            if job["status"] == "SUCCEEDED":
                break
            assert job["status"] not in {"FAILED", "CANCELLED", "SUPERSEDED"}, job
            if time.monotonic() > deadline:
                raise AssertionError(f"Ingestion timeout: {job}")
            time.sleep(2)
        docs = api(f"/knowledge-bases/{kb_id}/documents")["items"]
        document = next(d for d in docs if d["documentId"] == job["documentId"])
        doc_id = document["documentId"]
        versions = api(f"/documents/{doc_id}/versions")["items"]
        version = next(v for v in versions if v["processingStatus"] == "INDEX_READY")
        api(f"/documents/{doc_id}/publish", {"versionId": version["versionId"], "expectedRowVersion": document["rowVersion"]}, "POST", str(uuid.uuid4()))
        time.sleep(2)
        session = api("/chat/sessions", {"kbIds": [kb_id], "title": "Deployment check"}, "POST")
        session_id = session["sessionId"]
        key = str(uuid.uuid4())
        headers = {"Origin": origin, "X-CSRF-Token": csrf, "X-Tenant-Id": tenant, "Idempotency-Key": key, "Accept": "text/event-stream"}
        events = []
        with client.stream("POST", f"/api/v1/chat/sessions/{session_id}/turns", json={"question": "退款政策是什么？Refunds within seven days?"}, headers=headers) as response:
            assert response.is_success, response.read().decode()
            assert "text/event-stream" in response.headers.get("content-type", "")
            event, data = "message", []
            for line in response.iter_lines():
                if line.startswith("event:"):
                    event = line[6:].strip()
                elif line.startswith("data:"):
                    data.append(line[5:].strip())
                elif not line and data:
                    payload = json.loads("\n".join(data))
                    events.append((event, payload))
                    assert event != "error", payload
                    if event == "done":
                        break
                    event, data = "message", []
        done = [p for e, p in events if e == "done"]
        assert done and done[-1].get("persisted") is True and done[-1]["status"] == "COMPLETED", events
        assert any(e == "answer_delta" for e, _ in events), events
        messages = api(f"/chat/sessions/{session_id}/messages")["items"]
        cited = [m for m in messages if m.get("citations")]
        assert cited, messages
        citation = cited[-1]["citations"][0]
        source = api(f"/chat/messages/{cited[-1]['messageId']}/citations/{citation['citationNo']}")
        assert source, "Citation could not be read"
        recovered = api(f"/chat/sessions/{session_id}/turns/by-idempotency-key", key=key)
        assert recovered["status"] == "COMPLETED", recovered
        print(json.dumps({"result": "PASS", "checks": ["web", "login", "kb-create", "presigned-upload", "async-ingestion", "index", "publish", "SSE-delta", "persisted-done", "citation", "idempotency-lookup"], "kbId": kb_id, "sessionId": session_id}, ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()
